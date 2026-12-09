//! Host of the ARC runtime inside a ZKotlin program: compiler/runtime/runtime.c provides these symbols.
const std = @import("std");
const options = @import("arc_options");

extern fn rt_panic(msg: [*:0]const u8) noreturn;
extern fn rt_leak_obj(delta: i64) void;
extern fn rt_leak_line(what: [*:0]const u8, name: [*:0]const u8, live: i64) void;

pub fn panic(msg: [*:0]const u8) noreturn {
    rt_panic(msg);
}

/// Built for --leak-check: the runtime then also tracks which objects are alive, to name their classes at exit.
pub const leakcheck = options.leakcheck;

/// One line of the --leak-check report; runtime.c prints it next to its own.
pub fn leakLine(what: [*:0]const u8, name: [*:0]const u8, count: u64) void {
    if (options.leakcheck) rt_leak_line(what, name, @intCast(count));
}

/// --leak-check live object counter (runtime.c defines rt_leak_obj only under RT_LEAKCHECK). Owner thread only.
pub inline fn leak(delta: i64) void {
    if (options.leakcheck and delta != 0) rt_leak_obj(delta);
}

pub fn malloc(n: usize) *anyopaque {
    return std.c.malloc(n) orelse rt_panic("OutOfMemoryError");
}

pub fn calloc(n: usize) *anyopaque {
    return std.c.calloc(1, n) orelse rt_panic("OutOfMemoryError");
}

pub fn realloc(p: ?*anyopaque, n: usize) *anyopaque {
    return std.c.realloc(p, n) orelse rt_panic("OutOfMemoryError");
}

pub fn free(p: ?*anyopaque) void {
    std.c.free(p);
}
