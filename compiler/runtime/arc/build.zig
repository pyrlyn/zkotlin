//! ZKotlin ARC runtime (zkotlinc --memory=arc). Requires Zig 0.17.1.
//!
//!   zig build            # zig-out/lib/libzkarc.a and libzkarc-lc.a (--leak-check)
//!   zig build test       # runtime tests
//!   zig build test -Dtsan  # the same under ThreadSanitizer
//!   zig build test-bin -Dtarget=aarch64-linux-musl  # zig-out/bin/zkarc-tests, to run on that target
const std = @import("std");

pub fn build(b: *std.Build) void {
    const target = b.standardTargetOptions(.{});
    const tsan = b.option(bool, "tsan", "Build the tests with ThreadSanitizer") orelse false;

    // One archive per --leak-check setting, both always built: builds with different options never
    // replace each other's archive.
    inline for (.{ .{ "zkarc", false }, .{ "zkarc-lc", true } }) |v| {
        const options = b.addOptions();
        options.addOption(bool, "leakcheck", v[1]);
        const host = b.createModule(.{ .root_source_file = b.path("src/runtime_host.zig"), .target = target, .optimize = .safe, .link_libc = true });
        host.addImport("arc_options", options.createModule());
        const mod = b.createModule(.{ .root_source_file = b.path("src/arc.zig"), .target = target, .optimize = .safe, .link_libc = true });
        mod.addImport("host", host);
        const lib = b.addLibrary(.{ .name = v[0], .linkage = .static, .root_module = mod });
        // Machine code only: clang links the archive with runtime.c and the program.
        lib.lto = .none;
        b.installArtifact(lib);
    }

    const test_host = b.createModule(.{ .root_source_file = b.path("src/test_host.zig"), .target = target, .optimize = .debug, .link_libc = true, .sanitize_thread = tsan });
    const arc = b.createModule(.{ .root_source_file = b.path("src/arc.zig"), .target = target, .optimize = .debug, .link_libc = true, .sanitize_thread = tsan });
    arc.addImport("host", test_host);
    const tests_mod = b.createModule(.{ .root_source_file = b.path("src/tests.zig"), .target = target, .optimize = .debug, .link_libc = true, .sanitize_thread = tsan });
    tests_mod.addImport("arc", arc);
    tests_mod.addImport("host", test_host);
    const tests = b.addTest(.{ .root_module = tests_mod });
    const run = b.addRunArtifact(tests);
    run.has_side_effects = true;
    b.step("test", "Run the ARC runtime tests").dependOn(&run.step);
    // The test executable on its own, for a target this machine cannot run (copy it to one that can).
    b.step("test-bin", "Install the test executable as bin/zkarc-tests").dependOn(&b.addInstallArtifact(tests, .{ .dest_sub_path = "zkarc-tests" }).step);
}
