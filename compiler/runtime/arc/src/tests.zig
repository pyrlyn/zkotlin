//! ARC runtime tests. `Node` follows the protocol of generated code (NativeBackend.genClass under --memory=arc):
//! release decrements and stores the count; at zero an object with a control block asks zk_arc_on_zero first,
//! then releases its fields and frees itself.
const std = @import("std");
const arc = @import("arc");
const host = @import("host");
const testing = std.testing;

const Node = extern struct {
    hdr: u64,
    vt: *const arc.VTab,
    child: ?*Node,
};

var destroyed: u64 = 0;

fn nodeRel(p: ?*anyopaque) callconv(.c) void {
    const o: *Node = @ptrCast(@alignCast(p orelse return));
    o.hdr -= 1;
    if ((o.hdr & arc.CNT_MASK) != 0) return;
    if (o.hdr != 0 and arc.zk_arc_on_zero(o) == 0) return;
    nodeRel(o.child);
    destroyed += 1;
    arc.rt_free(o, @sizeOf(Node));
}

const node_vt: arc.VTab = .{ .rel = nodeRel, .trav = null, .relo = null, .freemem = null, .cyclic = null };

fn newNode(child: ?*Node) *Node {
    const o: *Node = @ptrCast(@alignCast(arc.rt_alloc(@sizeOf(Node)).?));
    o.* = .{ .hdr = 1, .vt = &node_vt, .child = child };
    return o;
}

fn stats() arc.Stats {
    var s: arc.Stats = undefined;
    arc.zk_arc_stats(&s);
    return s;
}

/// Live objects plus control blocks, as --leak-check reports them at exit.
fn liveAtExit() i64 {
    arc.rt_gc_collect();
    return host.live;
}

test "abi version" {
    try testing.expectEqual(@as(u32, 1), arc.zk_arc_abi_version());
}

test "release frees a nested graph exactly once" {
    const before = destroyed;
    const leaf = newNode(null);
    const mid = newNode(leaf);
    const root = newNode(mid);
    arc.zk_arc_retain(root);
    arc.zk_arc_release(root);
    try testing.expectEqual(before, destroyed);
    arc.zk_arc_release(root);
    try testing.expectEqual(before + 3, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "weak reference: get retains, death clears it" {
    const o = newNode(null);
    const w = arc.zk_arc_weak_new(o).?;
    try testing.expect((o.hdr & arc.CB_BIT) != 0);
    const got = arc.zk_arc_weak_get(w);
    try testing.expectEqual(@as(?*anyopaque, o), got);
    try testing.expectEqual(@as(u64, 2), o.hdr & arc.CNT_MASK);
    arc.zk_arc_release(got);
    const before = destroyed;
    arc.zk_arc_release(o);
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(?*anyopaque, null), arc.zk_arc_weak_get(w));
    try testing.expectEqual(@as(?*arc.Cb, null), arc.zk_arc_weak_upgrade(w));
    // The weak handle itself is still live: --leak-check would report it.
    try testing.expectEqual(@as(i64, 1), liveAtExit());
    arc.zk_arc_weak_release(w);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "weak references to one object share a control block; the object may outlive them" {
    const o = newNode(null);
    const total = stats().control_blocks_total;
    const w1 = arc.zk_arc_weak_new(o).?;
    const w2 = arc.zk_arc_weak_new(o).?;
    try testing.expectEqual(w1, w2);
    try testing.expectEqual(total + 1, stats().control_blocks_total);
    arc.zk_arc_weak_release(w1);
    arc.zk_arc_weak_release(w2);
    // A later weak reference finds the same record.
    const w3 = arc.zk_arc_weak_new(o).?;
    try testing.expectEqual(total + 1, stats().control_blocks_total);
    arc.zk_arc_weak_release(w3);
    arc.zk_arc_release(o);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "a parent/child pair with a weak back reference is freed" {
    // child -> (weak) parent, parent -> child: no strong cycle.
    const child = newNode(null);
    const parent = newNode(child);
    const back = arc.zk_arc_weak_new(parent).?;
    const before = destroyed;
    arc.zk_arc_release(parent);
    try testing.expectEqual(before + 2, destroyed);
    try testing.expectEqual(@as(?*anyopaque, null), arc.zk_arc_weak_get(back));
    arc.zk_arc_weak_release(back);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "a strong cycle is not freed (documented limitation), and is visible as live objects" {
    const a = newNode(null);
    arc.zk_arc_retain(a); // b.child owns a
    const b = newNode(a);
    arc.zk_arc_retain(b); // a.child owns b
    a.child = b;
    const before = destroyed;
    arc.zk_arc_release(a);
    arc.zk_arc_release(b);
    try testing.expectEqual(before, destroyed);
    try testing.expectEqual(@as(i64, 2), liveAtExit());
    // Breaking the cycle by hand frees both.
    const bb = a.child;
    a.child = null;
    arc.zk_arc_release(bb);
    try testing.expectEqual(before + 2, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "a strong handle keeps the object after the owner drops it; owner release destroys at once" {
    const o = newNode(null);
    const h = arc.zk_arc_handle_new(o).?;
    try testing.expectEqual(@as(?*anyopaque, o), arc.zk_arc_handle_get(h));
    const before = destroyed;
    const kept = stats().kept_by_handle;
    arc.zk_arc_release(o);
    try testing.expectEqual(before, destroyed);
    try testing.expectEqual(kept + 1, stats().kept_by_handle);
    // Taken back and dropped again: still alive.
    arc.zk_arc_retain(arc.zk_arc_handle_get(h));
    arc.zk_arc_release(arc.zk_arc_handle_get(h));
    try testing.expectEqual(before, destroyed);
    _ = arc.zk_arc_handle_retain(h);
    arc.zk_arc_handle_release(h);
    try testing.expectEqual(before, destroyed);
    arc.zk_arc_handle_release(h);
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "a handle released while the owner still holds the object destroys nothing" {
    const o = newNode(null);
    const h = arc.zk_arc_handle_new(o).?;
    const before = destroyed;
    arc.zk_arc_handle_release(h);
    try testing.expectEqual(before, destroyed);
    arc.zk_arc_release(o);
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "an object taken back from a handle survives the handle" {
    const o = newNode(null);
    const h = arc.zk_arc_handle_new(o).?;
    arc.zk_arc_release(o); // count 0, kept by the handle
    const again = arc.zk_arc_handle_get(h);
    arc.zk_arc_retain(again); // count 1 again
    const before = destroyed;
    arc.zk_arc_handle_release(h);
    try testing.expectEqual(before, destroyed);
    arc.zk_arc_release(again);
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

fn releaseHandle(h: *arc.Cb) void {
    arc.zk_arc_handle_release(h);
}

test "last handle released on another thread: destroyed by the owner's next drain" {
    const o = newNode(null);
    const h = arc.zk_arc_handle_new(o).?;
    arc.zk_arc_release(o);
    const before = destroyed;
    const deferred = stats().deferred_destroys;
    const t = try std.Thread.spawn(.{}, releaseHandle, .{h});
    t.join();
    try testing.expectEqual(before, destroyed);
    try testing.expectEqual(deferred + 1, stats().deferred_destroys);
    arc.zk_arc_drain();
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "upgrade from a weak handle on another thread keeps the object" {
    const o = newNode(null);
    const w = arc.zk_arc_weak_new(o).?;
    const Ctx = struct {
        fn run(wk: *arc.Cb, out: *?*arc.Cb) void {
            out.* = arc.zk_arc_weak_upgrade(wk);
        }
    };
    var h: ?*arc.Cb = null;
    const t = try std.Thread.spawn(.{}, Ctx.run, .{ w, &h });
    t.join();
    try testing.expect(h != null);
    const before = destroyed;
    arc.zk_arc_release(o);
    try testing.expectEqual(before, destroyed);
    arc.zk_arc_handle_release(h.?);
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(?*arc.Cb, null), arc.zk_arc_weak_upgrade(w));
    arc.zk_arc_weak_release(w);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "memory reused at the same address gets its own control block" {
    var i: usize = 0;
    while (i < 1000) : (i += 1) {
        const o = newNode(null);
        const w = arc.zk_arc_weak_new(o).?;
        arc.zk_arc_release(o);
        const o2 = newNode(null); // often the block just freed
        try testing.expectEqual(@as(u64, 1), o2.hdr);
        try testing.expectEqual(@as(?*anyopaque, null), arc.zk_arc_weak_get(w));
        arc.zk_arc_weak_release(w);
        arc.zk_arc_release(o2);
    }
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

test "many objects with control blocks (table growth)" {
    const n = 5000;
    const objs = try testing.allocator.alloc(*Node, n);
    defer testing.allocator.free(objs);
    const weaks = try testing.allocator.alloc(*arc.Cb, n);
    defer testing.allocator.free(weaks);
    for (objs, weaks) |*o, *w| {
        o.* = newNode(null);
        w.* = arc.zk_arc_weak_new(o.*).?;
    }
    for (objs, weaks) |o, w| {
        const got = arc.zk_arc_weak_get(w);
        try testing.expectEqual(@as(?*anyopaque, o), got);
        arc.zk_arc_release(got);
    }
    for (objs, 0..) |o, i| if (i % 2 == 0) arc.zk_arc_release(o);
    for (objs, weaks, 0..) |o, w, i| {
        const got = arc.zk_arc_weak_get(w);
        if (i % 2 == 0) try testing.expectEqual(@as(?*anyopaque, null), got) else {
            try testing.expectEqual(@as(?*anyopaque, o), got);
            arc.zk_arc_release(got);
            arc.zk_arc_release(o);
        }
        arc.zk_arc_weak_release(w);
    }
    try testing.expectEqual(@as(i64, 0), liveAtExit());
}

// ---- threads --------------------------------------------------------------------------------------------
const Shared = struct {
    weak: std.atomic.Value(?*arc.Cb) = .init(null),
    stop: std.atomic.Value(bool) = .init(false),
    upgraded: std.atomic.Value(u64) = .init(0),
    missed: std.atomic.Value(u64) = .init(0),
};

/// Upgrades whatever weak handle the owner currently publishes, then drops the strong handle again.
fn upgrader(s: *Shared) void {
    while (!s.stop.load(.acquire)) {
        const w = s.weak.swap(null, .acq_rel) orelse {
            std.atomic.spinLoopHint();
            continue;
        };
        if (arc.zk_arc_weak_upgrade(w)) |h| {
            _ = s.upgraded.fetchAdd(1, .monotonic);
            _ = arc.zk_arc_handle_retain(h);
            arc.zk_arc_handle_release(h);
            arc.zk_arc_handle_release(h);
        } else _ = s.missed.fetchAdd(1, .monotonic);
        arc.zk_arc_weak_release(w);
    }
}

test "weak upgrade races with the owner dropping the object" {
    var s: Shared = .{};
    var threads: [4]std.Thread = undefined;
    for (&threads) |*t| t.* = try std.Thread.spawn(.{}, upgrader, .{&s});
    const before = destroyed;
    const rounds: u64 = 20000;
    var i: u64 = 0;
    while (i < rounds) : (i += 1) {
        const o = newNode(newNode(null));
        const w = arc.zk_arc_weak_new(o).?;
        // Hand one weak reference to whichever thread takes it; if the previous one was not taken, drop it.
        if (s.weak.swap(arc.zk_arc_weak_retain(w), .acq_rel)) |old| arc.zk_arc_weak_release(old);
        arc.zk_arc_release(o); // may be kept by a handle another thread just made
        arc.zk_arc_weak_release(w);
        arc.zk_arc_drain();
    }
    s.stop.store(true, .release);
    for (threads) |t| t.join();
    if (s.weak.swap(null, .acq_rel)) |old| arc.zk_arc_weak_release(old);
    arc.zk_arc_drain();
    try testing.expectEqual(before + 2 * rounds, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
    try testing.expectEqual(@as(u64, 0), stats().control_blocks_live);
}

fn handleStorm(h: *arc.Cb, n: usize) void {
    var i: usize = 0;
    while (i < n) : (i += 1) {
        _ = arc.zk_arc_handle_retain(h);
        const w = arc.zk_arc_weak_from_handle(h).?;
        const up = arc.zk_arc_weak_upgrade(w).?;
        arc.zk_arc_handle_release(up);
        arc.zk_arc_weak_release(w);
        arc.zk_arc_handle_release(h);
    }
    arc.zk_arc_handle_release(h); // the reference this thread was given
}

test "handle retain/release from many threads" {
    const o = newNode(null);
    const h = arc.zk_arc_handle_new(o).?;
    arc.zk_arc_release(o); // only handles keep it now
    var threads: [8]std.Thread = undefined;
    for (&threads) |*t| t.* = try std.Thread.spawn(.{}, handleStorm, .{ arc.zk_arc_handle_retain(h).?, 20000 });
    const before = destroyed;
    arc.zk_arc_handle_release(h);
    for (threads) |t| t.join();
    arc.zk_arc_drain();
    try testing.expectEqual(before + 1, destroyed);
    try testing.expectEqual(@as(i64, 0), liveAtExit());
    try testing.expectEqual(@as(u64, 0), stats().control_blocks_live);
}

test "leak report names the classes of live objects" {
    const other_vt: arc.VTab = .{ .rel = nodeRel, .trav = null, .relo = null, .freemem = null, .cyclic = null };
    const table = [_]arc.ClassName{
        .{ .vtable = &node_vt, .name = "Node" },
        .{ .vtable = &other_vt, .name = "Other" },
    };
    arc.zk_arc_leak_classes(&table, table.len);
    const a = newNode(null);
    const b = newNode(null);
    const c = newNode(null);
    c.vt = &other_vt;
    arc.zk_arc_release(b);
    host.line_count = 0;
    arc.leakReport();
    try testing.expectEqual(@as(usize, 2), host.line_count);
    try testing.expectEqualStrings("Node", std.mem.span(host.lines[0].name));
    try testing.expectEqual(@as(u64, 1), host.lines[0].live);
    try testing.expectEqualStrings("Other", std.mem.span(host.lines[1].name));
    arc.zk_arc_release(a);
    arc.zk_arc_release(c);
    host.line_count = 0;
    arc.leakReport();
    try testing.expectEqual(@as(usize, 0), host.line_count);
}
