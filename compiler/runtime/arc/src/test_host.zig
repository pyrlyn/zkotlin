//! Host of the ARC runtime in `zig build test`: what runtime.c provides, with a live-object counter the tests read.
const std = @import("std");

/// Objects allocated minus freed (rt_alloc / rt_free), plus control blocks reported by rt_gc_collect.
pub var live: i64 = 0;

pub fn panic(msg: [*:0]const u8) noreturn {
    std.debug.panic("{s}", .{std.mem.span(msg)});
}

pub fn leak(delta: i64) void {
    live += delta;
}

pub fn malloc(n: usize) *anyopaque {
    return std.c.malloc(n) orelse @panic("OutOfMemoryError");
}

pub fn calloc(n: usize) *anyopaque {
    return std.c.calloc(1, n) orelse @panic("OutOfMemoryError");
}

pub fn realloc(p: ?*anyopaque, n: usize) *anyopaque {
    return std.c.realloc(p, n) orelse @panic("OutOfMemoryError");
}

pub fn free(p: ?*anyopaque) void {
    std.c.free(p);
}
