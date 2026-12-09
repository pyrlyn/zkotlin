//! Host of the ARC runtime inside a ZKotlin program: compiler/runtime/runtime.c provides these symbols.
const std = @import("std");
const options = @import("arc_options");

extern fn rt_panic(msg: [*:0]const u8) noreturn;
extern fn rt_leak_obj(delta: i64) void;

pub fn panic(msg: [*:0]const u8) noreturn {
    rt_panic(msg);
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
