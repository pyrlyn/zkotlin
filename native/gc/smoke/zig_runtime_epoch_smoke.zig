//! Smoke: ZKotlin runtime.c + Zig libgc-epoch.a, API via `@import("zgc_c")` (translate-c).
const std = @import("std");
const zgc_c = @import("zgc_c");

pub fn main() u8 {
    if (zgc_c.ZGC_API_VERSION != 1) {
        std.debug.print("ZIG-RT-SMOKE FAILED: API {d}\n", .{zgc_c.ZGC_API_VERSION});
        return 1;
    }
    const name = zgc_c.rt_gc_name();
    std.debug.print("zig-rt-smoke gc={s}\n", .{std.mem.span(name)});
    var i: i32 = 0;
    while (i < 1000) : (i += 1) {
        const p: ?*anyopaque = zgc_c.rt_alloc(48);
        if (p == null) return 1;
        const slots: [*]i64 = @ptrCast(@alignCast(p.?));
        slots[5] = i;
        if (slots[5] != i) return 1;
        zgc_c.rt_free(p, 48);
    }
    var st: zgc_c.ZgcStats = std.mem.zeroes(zgc_c.ZgcStats);
    zgc_c.rt_gc_stats(&st);
    std.debug.print("collections={d}\n", .{st.collections});
    std.debug.print("ZIG-RT-SMOKE OK\n", .{});
    return 0;
}
