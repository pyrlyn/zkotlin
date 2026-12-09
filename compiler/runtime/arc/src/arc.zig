//! ZKotlin ARC runtime (zkotlinc --memory=arc): the memory manager behind kxgc.h with plain reference
//! counting, plus weak references and thread-safe handles (include/zkarc.h).
//!
//! No collector, no background thread: generated code decrements the count inline and destroys an object
//! as soon as it is zero. This file only sees the slow paths: allocation, the death of an object that has
//! a control block, and the handle / weak API.
//!
//! Object header (shared with NativeBackend.kt): word 0 = strong count in the low 32 bits, CB_BIT set
//! once the object has a control block; word 1 = vtable (KxVTab).
//!
//! Threads: an object and its count belong to the owner thread. A control block carries the counts that
//! other threads may touch (strong handles, weak references), so no object count is ever atomic.
const std = @import("std");
const host = @import("host");

pub const ABI_VERSION: u32 = 1;

pub const CNT_MASK: u64 = 0xffff_ffff;
/// Header bit: the object has a control block (a weak reference or a handle was made for it).
pub const CB_BIT: u64 = 1 << 32;

const VisitFn = *const fn (?*anyopaque) callconv(.c) void;
/// kxgc.h KxVTab: the prefix of every class vtable.
pub const VTab = extern struct {
    rel: ?*const fn (?*anyopaque) callconv(.c) void,
    trav: ?*const fn (?*anyopaque, VisitFn) callconv(.c) void,
    relo: ?*const fn (?*anyopaque) callconv(.c) void,
    freemem: ?*const fn (?*anyopaque) callconv(.c) void,
    cyclic: ?*anyopaque,
};

inline fn header(obj: *anyopaque) *u64 {
    return @ptrCast(@alignCast(obj));
}

inline fn vtab(obj: *anyopaque) *VTab {
    const p: [*]u8 = @ptrCast(obj);
    const slot: **VTab = @ptrCast(@alignCast(p + @sizeOf(u64)));
    return slot.*;
}

// ---- lock ---------------------------------------------------------------------------------------------
// Guards the control-block table, the inbox and every 0 <-> 1 change of a strong handle count. Sections are
// a few loads and stores, so a spin lock that yields is enough, and it needs nothing from the OS (Zig 0.17
// has no std.Thread.Mutex outside std.Io).
var lock_state = std.atomic.Value(u32).init(0);

fn lock() void {
    var spins: u32 = 0;
    while (lock_state.swap(1, .acquire) != 0) {
        spins += 1;
        if (spins < 64) std.atomic.spinLoopHint() else std.Thread.yield() catch {};
    }
}

fn unlock() void {
    lock_state.store(0, .release);
}

// ---- control blocks -----------------------------------------------------------------------------------
/// One per object that ever had a weak reference or a handle. zk_arc_handle and zk_arc_weak both point here.
pub const Cb = struct {
    /// Strong handles. 0 <-> 1 only under the lock; while it is non-zero the handles together hold one `weak`.
    strong: std.atomic.Value(u32),
    /// Weak references, plus one while the object is alive (the table's), plus one for the strong handles,
    /// plus one while queued in the inbox. The block is freed at zero.
    weak: std.atomic.Value(u32),
    /// The object; null once destroyed. Written by the owner thread under the lock.
    obj: ?*anyopaque,
    /// The object's own count reached zero while a strong handle held it. Under the lock.
    zero_pending: bool,
    /// In the inbox. Under the lock.
    queued: bool,
    /// Table chain, then inbox chain. Under the lock.
    next: ?*Cb,
    inbox_next: ?*Cb,
};

var buckets: [*]?*Cb = undefined;
var bucket_count: usize = 0;
var table_len: usize = 0;
var inbox: ?*Cb = null;

var stat_live = std.atomic.Value(u64).init(0);
var stat_total = std.atomic.Value(u64).init(0);
var stat_weak_cleared = std.atomic.Value(u64).init(0);
var stat_kept = std.atomic.Value(u64).init(0);
var stat_deferred = std.atomic.Value(u64).init(0);

inline fn bucketOf(obj: *anyopaque, n: usize) usize {
    // Objects are at least 16 bytes apart; Fibonacci hashing spreads the rest.
    const h = (@intFromPtr(obj) >> 4) *% 0x9E37_79B9_7F4A_7C15;
    return @intCast((h >> 32) & (n - 1));
}

/// Under the lock.
fn tableFind(obj: *anyopaque) ?*Cb {
    if (bucket_count == 0) return null;
    var cb = buckets[bucketOf(obj, bucket_count)];
    while (cb) |c| : (cb = c.next) if (c.obj == obj) return c;
    return null;
}

/// Under the lock.
fn tableGrow() void {
    const n: usize = if (bucket_count == 0) 64 else bucket_count * 2;
    const fresh: [*]?*Cb = @ptrCast(@alignCast(host.calloc(n * @sizeOf(?*Cb))));
    var i: usize = 0;
    while (i < bucket_count) : (i += 1) {
        var cb = buckets[i];
        while (cb) |c| {
            cb = c.next;
            const b = bucketOf(c.obj.?, n);
            c.next = fresh[b];
            fresh[b] = c;
        }
    }
    if (bucket_count != 0) host.free(@ptrCast(buckets));
    buckets = fresh;
    bucket_count = n;
}

/// Under the lock.
fn tableInsert(cb: *Cb) void {
    if (table_len >= bucket_count) tableGrow();
    const b = bucketOf(cb.obj.?, bucket_count);
    cb.next = buckets[b];
    buckets[b] = cb;
    table_len += 1;
}

/// Under the lock. `cb.obj` must still be set.
fn tableRemove(cb: *Cb) void {
    var link = &buckets[bucketOf(cb.obj.?, bucket_count)];
    while (link.*) |c| : (link = &c.next) {
        if (c == cb) {
            link.* = cb.next;
            cb.next = null;
            table_len -= 1;
            return;
        }
    }
}

fn weakDrop(cb: *Cb) void {
    if (cb.weak.fetchSub(1, .acq_rel) != 1) return;
    _ = stat_live.fetchSub(1, .monotonic);
    host.free(cb);
}

/// Owner thread: the control block of `obj`, made on first use.
fn cbFor(obj: *anyopaque) *Cb {
    lock();
    defer unlock();
    if ((header(obj).* & CB_BIT) != 0) {
        if (tableFind(obj)) |cb| return cb;
    }
    const cb: *Cb = @ptrCast(@alignCast(host.malloc(@sizeOf(Cb))));
    cb.* = .{
        .strong = .init(0),
        .weak = .init(1), // the table's
        .obj = obj,
        .zero_pending = false,
        .queued = false,
        .next = null,
        .inbox_next = null,
    };
    tableInsert(cb);
    header(obj).* |= CB_BIT;
    _ = stat_live.fetchAdd(1, .monotonic);
    _ = stat_total.fetchAdd(1, .monotonic);
    return cb;
}

// ---- owner thread -------------------------------------------------------------------------------------
// 0 = unset, 1 = being claimed, 2 = set: a thread id is not guaranteed to fit an atomic, so the id is
// published by the state instead.
var owner_state = std.atomic.Value(u8).init(0);
var owner_id: std.Thread.Id = undefined;

/// `zk_arc_init` claims the owner thread; failing that, the first thread to call an owner-only function does.
fn ownerEnter() void {
    if (owner_state.load(.acquire) == 2) return;
    if (owner_state.cmpxchgStrong(0, 1, .acq_rel, .acquire) == null) {
        owner_id = std.Thread.getCurrentId();
        owner_state.store(2, .release);
    } else while (owner_state.load(.acquire) != 2) std.atomic.spinLoopHint();
}

fn isOwner() bool {
    return owner_state.load(.acquire) == 2 and owner_id == std.Thread.getCurrentId();
}

/// Owner thread: destroys `obj` if nothing took it back since its count reached zero. A count of 1 handed
/// to the class's release function is the path into its destructor (as runtime.c's rt_rel_defer does).
fn finish(cb: *Cb) void {
    lock();
    const obj = cb.obj;
    var go = obj != null and cb.zero_pending and cb.strong.load(.acquire) == 0;
    if (go and (header(arg(obj)).* & CNT_MASK) != 0) {
        cb.zero_pending = false; // retained again since: not dying
        go = false;
    }
    unlock();
    if (!go) return;
    const o = arg(obj);
    header(o).* = (header(o).* & ~CNT_MASK) | 1;
    vtab(o).rel.?(o);
}

fn drain() void {
    while (true) {
        lock();
        const cb = inbox orelse {
            unlock();
            return;
        };
        inbox = cb.inbox_next;
        cb.inbox_next = null;
        cb.queued = false;
        unlock();
        finish(cb);
        weakDrop(cb); // the inbox's
    }
}

// ---- zkarc.h ------------------------------------------------------------------------------------------
pub export fn zk_arc_abi_version() u32 {
    return ABI_VERSION;
}

/// A null object or handle from C is a caller bug; it is reported the same way in every build mode, since the
/// archive is built without Zig's safety checks.
inline fn arg(p: anytype) @typeInfo(@TypeOf(p)).optional.child {
    return p orelse host.panic("zkarc: null object or handle passed to the ARC runtime");
}

pub export fn zk_arc_init() void {
    ownerEnter();
}

pub export fn zk_arc_is_owner_thread() i32 {
    return @intFromBool(isOwner());
}

pub export fn zk_arc_retain(obj: ?*anyopaque) void {
    const o = obj orelse return;
    header(o).* += 1;
}

pub export fn zk_arc_release(obj: ?*anyopaque) void {
    const o = obj orelse return;
    vtab(o).rel.?(o);
}

pub export fn zk_arc_on_zero(obj: ?*anyopaque) i32 {
    const o = arg(obj);
    lock();
    const cb = tableFind(o) orelse {
        unlock();
        return 1;
    };
    if (cb.strong.load(.acquire) != 0) {
        cb.zero_pending = true;
        unlock();
        _ = stat_kept.fetchAdd(1, .monotonic);
        return 0;
    }
    tableRemove(cb);
    cb.obj = null;
    unlock();
    _ = stat_weak_cleared.fetchAdd(1, .monotonic);
    weakDrop(cb); // the table's
    return 1;
}

pub export fn zk_arc_handle_new(obj: ?*anyopaque) ?*Cb {
    ownerEnter();
    drain();
    const cb = cbFor(arg(obj));
    lock();
    if (cb.strong.fetchAdd(1, .acq_rel) == 0) _ = cb.weak.fetchAdd(1, .monotonic);
    unlock();
    return cb;
}

pub export fn zk_arc_handle_get(h: ?*Cb) ?*anyopaque {
    return arg(h).obj;
}

pub export fn zk_arc_handle_retain(h: ?*Cb) ?*Cb {
    _ = arg(h).strong.fetchAdd(1, .monotonic);
    return h;
}

pub export fn zk_arc_handle_release(h: ?*Cb) void {
    const cb = arg(h);
    // Not the last handle: no lock.
    var s = cb.strong.load(.monotonic);
    while (s > 1) s = cb.strong.cmpxchgWeak(s, s - 1, .acq_rel, .monotonic) orelse return;
    lock();
    if (cb.strong.fetchSub(1, .acq_rel) != 1) { // another thread retained meanwhile
        unlock();
        return;
    }
    const dying = cb.zero_pending and cb.obj != null;
    const mine = dying and isOwner();
    if (dying and !mine and !cb.queued) {
        cb.queued = true;
        _ = cb.weak.fetchAdd(1, .monotonic); // the inbox's
        cb.inbox_next = inbox;
        inbox = cb;
        _ = stat_deferred.fetchAdd(1, .monotonic);
    }
    unlock();
    if (mine) finish(cb);
    weakDrop(cb); // the strong handles'
}

pub export fn zk_arc_weak_new(obj: ?*anyopaque) ?*Cb {
    ownerEnter();
    drain();
    const cb = cbFor(arg(obj));
    _ = cb.weak.fetchAdd(1, .monotonic);
    return cb;
}

pub export fn zk_arc_weak_from_handle(h: ?*Cb) ?*Cb {
    _ = arg(h).weak.fetchAdd(1, .monotonic);
    return h;
}

pub export fn zk_arc_weak_get(w: ?*Cb) ?*anyopaque {
    const o = arg(w).obj orelse return null;
    header(o).* += 1;
    return o;
}

pub export fn zk_arc_weak_upgrade(w: ?*Cb) ?*Cb {
    const cb = arg(w);
    lock();
    defer unlock();
    if (cb.obj == null) return null;
    if (cb.strong.fetchAdd(1, .acq_rel) == 0) _ = cb.weak.fetchAdd(1, .monotonic);
    return cb;
}

pub export fn zk_arc_weak_retain(w: ?*Cb) ?*Cb {
    _ = arg(w).weak.fetchAdd(1, .monotonic);
    return w;
}

pub export fn zk_arc_weak_release(w: ?*Cb) void {
    weakDrop(arg(w));
}

pub export fn zk_arc_drain() void {
    ownerEnter();
    drain();
}

pub const Stats = extern struct {
    control_blocks_live: u64,
    control_blocks_total: u64,
    weak_cleared: u64,
    kept_by_handle: u64,
    deferred_destroys: u64,
};

pub export fn zk_arc_stats(out: *Stats) void {
    out.* = .{
        .control_blocks_live = stat_live.load(.monotonic),
        .control_blocks_total = stat_total.load(.monotonic),
        .weak_cleared = stat_weak_cleared.load(.monotonic),
        .kept_by_handle = stat_kept.load(.monotonic),
        .deferred_destroys = stat_deferred.load(.monotonic),
    };
}

var leak_reported: i64 = 0;

// ---- --leak-check: which classes are still alive ---------------------------------------------------------
// runtime.c counts live objects by kind. With no collector, a cycle is the usual reason for a non-zero count,
// and the class is what the reader needs, so a --leak-check build links every object into a list (two words in
// front of it, owner thread only) and names the classes of what is left at exit.
const Live = extern struct { prev: ?*Live, next: ?*Live };
var live_objects: ?*Live = null;

/// One vtable and the class name to print for it; several vtables may share a name (every closure is "lambda").
pub const ClassName = extern struct { vtable: ?*const anyopaque, name: [*:0]const u8 };
var class_names: [*]const ClassName = undefined;
var class_count: usize = 0;

extern fn atexit(f: *const fn () callconv(.c) void) c_int;

/// Generated `main` of a --leak-check build: registers the program's classes. The report runs at exit, before
/// runtime.c's own (handlers registered during `main` run before the ones of load time).
pub export fn zk_arc_leak_classes(table: [*]const ClassName, n: usize) void {
    class_names = table;
    class_count = n;
    if (host.leakcheck) _ = atexit(leakReport);
}

pub fn leakReport() callconv(.c) void {
    const counts: [*]u64 = @ptrCast(@alignCast(host.calloc((class_count + 1) * @sizeOf(u64))));
    defer host.free(counts);
    var hit: usize = 0; // most objects in a row share a class
    var l = live_objects;
    while (l) |live| : (l = live.next) {
        const vt: *const anyopaque = vtab(@ptrCast(@as([*]Live, @ptrCast(live)) + 1));
        if (hit >= class_count or class_names[hit].vtable != vt) {
            hit = 0;
            while (hit < class_count and class_names[hit].vtable != vt) hit += 1;
        }
        counts[hit] += 1;
    }
    var i: usize = 0;
    while (i < class_count) : (i += 1) {
        if (counts[i] == 0) continue;
        var j = i + 1;
        while (j < class_count) : (j += 1) {
            if (class_names[j].name == class_names[i].name) {
                counts[i] += counts[j];
                counts[j] = 0;
            }
        }
        host.leakLine("class ", class_names[i].name, counts[i]);
    }
    if (counts[class_count] != 0) host.leakLine("class ", "(not registered)", counts[class_count]);
    const records = stat_live.load(.monotonic);
    if (records != 0) host.leakLine("", "weak reference or handle", records);
}

// ---- kxgc.h: the memory manager interface runtime.c and generated code link against ---------------------
pub export fn rt_alloc(size: i64) ?*anyopaque {
    host.leak(1);
    const n: usize = @intCast(size);
    if (!host.leakcheck) return host.malloc(n);
    const l: *Live = @ptrCast(@alignCast(host.malloc(n + @sizeOf(Live))));
    l.* = .{ .prev = null, .next = live_objects };
    if (live_objects) |head| head.prev = l;
    live_objects = l;
    return @ptrCast(@as([*]Live, @ptrCast(l)) + 1);
}

pub export fn rt_free(p: ?*anyopaque, size: i64) void {
    _ = size;
    host.leak(-1);
    if (!host.leakcheck) return host.free(p);
    const l: *Live = &(@as([*]Live, @ptrCast(@alignCast(p.?))) - 1)[0];
    if (l.prev) |prev| prev.next = l.next else live_objects = l.next;
    if (l.next) |next| next.prev = l.prev;
    host.free(l);
}

// ARC has one region: generated code never asks for the tracing one, runtime.c may.
pub export fn rt_alloc_trace(size: i64) ?*anyopaque {
    return rt_alloc(size);
}

pub export fn rt_free_trace(p: ?*anyopaque, size: i64) void {
    rt_free(p, size);
}

pub export fn rt_gc_mem_alloc(n: usize) ?*anyopaque {
    return host.malloc(n);
}

pub export fn rt_gc_mem_calloc(n: usize) ?*anyopaque {
    return host.calloc(n);
}

pub export fn rt_gc_mem_realloc(p: ?*anyopaque, n: usize) ?*anyopaque {
    if (n == 0) {
        host.free(p);
        return null;
    }
    return host.realloc(p, n);
}

pub export fn rt_gc_mem_free(p: ?*anyopaque) void {
    host.free(p);
}

pub export fn rt_cc_possible_root(p: ?*anyopaque) void {
    _ = p;
}

pub export fn rt_cc_dead(p: ?*anyopaque) void {
    const o = p orelse return;
    if (vtab(o).freemem) |f| f(o);
}

pub export fn rt_gc_root_hint(p: ?*anyopaque) void {
    _ = p;
}

/// runtime.c calls this at exit: nothing to collect, but an object whose last handle another thread
/// released is still destroyed before the program ends.
pub export fn rt_gc_collect() void {
    if (isOwner()) drain();
    // --leak-check: a control block still live here is a handle or weak reference that was never released.
    // Reported through the runtime's object counter, on this thread only (its counters are not atomic,
    // and another thread may free a block).
    const live: i64 = @intCast(stat_live.load(.monotonic));
    host.leak(live - leak_reported);
    leak_reported = live;
}

pub export fn rt_gc_name() [*:0]const u8 {
    return "arc";
}

const GcStats = extern struct { collections: i64 = 0, reclaimed: i64 = 0, pause_ns_total: i64 = 0, pause_ns_max: i64 = 0 };

pub export fn rt_gc_stats(out: *GcStats) void {
    out.* = .{};
}

// Deferred reference counting belongs to collectors; ARC code generation never emits these.
pub export fn rt_gc_log_inc(p: ?*anyopaque) void {
    _ = p;
    host.panic("rt_gc_log_inc in --memory=arc");
}

pub export fn rt_gc_log_dec(p: ?*anyopaque) void {
    _ = p;
    host.panic("rt_gc_log_dec in --memory=arc");
}

pub export fn rt_gc_write_barrier(o: ?*anyopaque) void {
    _ = o;
}

pub export fn rt_gc_free_later(p: ?*anyopaque) void {
    _ = p;
    host.panic("rt_gc_free_later in --memory=arc");
}
