//! Zig entry for the C epoch smoke. Verifies `@import("zgc_c")` (translate-c of zgc.h).
const std = @import("std");
const zgc_c = @import("zgc_c");

extern fn c_epoch_smoke_main() c_int;

pub fn main() u8 {
    // translate-c exposes the preprocessor macro as a constant.
    if (zgc_c.ZGC_API_VERSION != 1) {
        std.debug.print("C-SMOKE FAILED: ZGC_API_VERSION={d}\n", .{zgc_c.ZGC_API_VERSION});
        return 1;
    }
    if (@sizeOf(zgc_c.ZgcStats) != 32) {
        std.debug.print("C-SMOKE FAILED: ZgcStats size={d}\n", .{@sizeOf(zgc_c.ZgcStats)});
        return 1;
    }
    return @intCast(c_epoch_smoke_main());
}
