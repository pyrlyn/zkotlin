//! Thin ZKotlin wrapper around the pinned pyrlyn/zgc (`kxgc`) package.
//! `zig build prepare` materializes that package under the install prefix's `pkg/`.
//! Collector builds (`gc-libs`, `gc-bc`) run in the materialized package; see ensure_pkg.sh.
const std = @import("std");

pub fn build(b: *std.Build) void {
    const target = b.standardTargetOptions(.{});
    const optimize = b.standardOptimizeOption(.{});
    const dep = b.dependency("kxgc", .{ .target = target, .optimize = optimize });

    const install_pkg = b.addInstallDirectory(.{
        .source_dir = dep.path("."),
        .install_dir = .{ .custom = "pkg" },
        .install_subdir = "",
    });
    const prepare = b.step("prepare", "Materialize the pinned kxgc (pyrlyn/zgc) package");
    prepare.dependOn(&install_pkg.step);

    const kxgc_c_tc = b.addTranslateC(.{
        .root_source_file = b.path("smoke/kxgc_c_root.h"),
        .target = target,
        .optimize = optimize,
        .link_libc = true,
    });
    kxgc_c_tc.addIncludePath(dep.path("."));
    const kxgc_c = kxgc_c_tc.addModule("kxgc_c");

    const zig_smoke = b.addExecutable(.{ .name = "zig-epoch-smoke", .root_module = b.createModule(.{
        .root_source_file = b.path("smoke/zig_epoch_smoke.zig"),
        .target = target,
        .optimize = optimize,
        .link_libc = true,
        .imports = &.{
            .{ .name = "kxgc", .module = dep.module("kxgc") },
            .{ .name = "host", .module = dep.module("host") },
            .{ .name = "epoch", .module = dep.module("epoch") },
        },
    }) });
    b.installArtifact(zig_smoke);
    const run_zig = b.addRunArtifact(zig_smoke);
    run_zig.has_side_effects = true;
    const zig_step = b.step("zig-smoke", "Run Zig epoch smoke");
    zig_step.dependOn(&run_zig.step);

    const runtime_c = b.path("../../compiler/runtime/runtime.c");
    const c_flags = [_][]const u8{ "-std=c11", "-DRT_PLAIN_MALLOC", "-Wno-unused-parameter" };
    const c_smoke = b.addExecutable(.{ .name = "c-epoch-smoke", .root_module = b.createModule(.{
        .root_source_file = b.path("smoke/c_entry.zig"),
        .target = target,
        .optimize = optimize,
        .link_libc = true,
        .imports = &.{.{ .name = "kxgc_c", .module = kxgc_c }},
    }) });
    c_smoke.root_module.addCSourceFile(.{ .file = b.path("smoke/c_epoch_smoke.c"), .flags = &c_flags });
    c_smoke.root_module.addCSourceFile(.{ .file = dep.path("epoch/gc.c"), .flags = &c_flags });
    c_smoke.root_module.addCSourceFile(.{ .file = runtime_c, .flags = &c_flags });
    c_smoke.root_module.addIncludePath(dep.path("."));
    b.installArtifact(c_smoke);
    const run_c = b.addRunArtifact(c_smoke);
    run_c.has_side_effects = true;
    const c_step = b.step("c-smoke", "Run C epoch smoke");
    c_step.dependOn(&run_c.step);

    const smoke = b.step("smoke", "Run C and Zig module smokes");
    smoke.dependOn(c_step);
    smoke.dependOn(zig_step);
    // zig-runtime-smoke needs libgc-epoch.a; run it after `bin/newkotlinc --gc-libs-only`.
}
