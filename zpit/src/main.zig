//! zpit CLI: parses flags and runs zpit.analyze on one .ll file.
const std = @import("std");
const zpit = @import("zpit");
const mem = std.mem;

const default_timeout_s: f64 = 10.0;
const millis_per_second: f64 = 1000.0;

const usage =
    \\usage: zpit <ll> [ll ...] [--harness lli|link] [--runtime runtime.c] [--gc-dir compiler/gc] [--gc NAME]
    \\            [--ops icmp-flip,arith-swap,const-step,remove-store,remove-call,br-swap,select-swap,negate]
    \\            [--skip-functions PATTERNS] [--all-functions]
    \\            [--timeout SECONDS] [--jobs N] [--json OUT]
    \\            [--suite] [--post-opt] [--score-min N]
    \\
    \\  --ops defaults to every implemented operator.
    \\  --suite treats every input .ll as one PIT-style suite (shared-function mutants,
    \\         first kill wins, tests that already killed a function are tried first).
    \\  --post-opt mutates IR after LLVM opt (default<O1>).
    \\  --score-min N exits 1 when the score is below N, or when there is no score.
    \\
;

pub fn main(init: std.process.Init) !u8 {
    const a = init.arena.allocator();
    const io = init.io;
    const args = try init.minimal.args.toSlice(a);
    var stdout_buf: [4096]u8 = undefined;
    var stdout_w = std.Io.File.stdout().writer(io, &stdout_buf);
    const out = &stdout_w.interface;
    var stderr_buf: [1024]u8 = undefined;
    var stderr_w = std.Io.File.stderr().writer(io, &stderr_buf);
    const err = &stderr_w.interface;
    defer out.flush() catch {};
    defer err.flush() catch {};

    var harness: []const u8 = "lli";
    var runtime: ?[]const u8 = null;
    var gc_dir: ?[]const u8 = null;
    var gc: []const u8 = "perceus";
    var ops_arg: ?[]const u8 = null;
    var skip: ?[]const u8 = null;
    var all_functions = false;
    var timeout_s: f64 = default_timeout_s;
    var jobs: usize = 1;
    var json_out: ?[]const u8 = null;
    var suite = false;
    var post_opt = false;
    var score_min: ?f64 = null;
    var files: std.ArrayList([]const u8) = .empty;

    var i: usize = 1;
    while (i < args.len) : (i += 1) {
        var arg: []const u8 = args[i];
        var inline_val: ?[]const u8 = null;
        if (mem.startsWith(u8, arg, "--")) if (mem.indexOfScalar(u8, arg, '=')) |eq| {
            inline_val = arg[eq + 1 ..];
            arg = arg[0..eq];
        };
        if (mem.eql(u8, arg, "-h") or mem.eql(u8, arg, "--help")) {
            try out.writeAll(usage);
            return 0;
        }
        if (mem.eql(u8, arg, "--all-functions")) {
            all_functions = true;
            continue;
        }
        if (mem.eql(u8, arg, "--suite")) {
            suite = true;
            continue;
        }
        if (mem.eql(u8, arg, "--post-opt")) {
            post_opt = true;
            continue;
        }
        if (!mem.startsWith(u8, arg, "--")) {
            try files.append(a, arg);
            continue;
        }
        const v: []const u8 = inline_val orelse blk: {
            i += 1;
            if (i >= args.len) {
                try err.print("zpit: {s} needs a value\n", .{arg});
                return 2;
            }
            break :blk args[i];
        };
        if (mem.eql(u8, arg, "--harness")) harness = v
        else if (mem.eql(u8, arg, "--runtime")) runtime = v
        else if (mem.eql(u8, arg, "--gc-dir")) gc_dir = v
        else if (mem.eql(u8, arg, "--gc")) gc = v
        else if (mem.eql(u8, arg, "--ops")) ops_arg = v
        else if (mem.eql(u8, arg, "--skip-functions")) skip = v
        else if (mem.eql(u8, arg, "--timeout")) timeout_s = try std.fmt.parseFloat(f64, v)
        else if (mem.eql(u8, arg, "--jobs")) jobs = try std.fmt.parseInt(usize, v, 10)
        else if (mem.eql(u8, arg, "--json")) json_out = v
        else if (mem.eql(u8, arg, "--score-min")) score_min = try std.fmt.parseFloat(f64, v)
        else {
            try err.print("zpit: unknown option {s}\n{s}", .{ arg, usage });
            return 2;
        }
    }
    if (files.items.len == 0 or (files.items.len > 1 and !suite)) {
        try err.writeAll(usage);
        return 2;
    }
    if (files.items.len > 1) suite = true;

    var ops: std.ArrayList(zpit.Operator) = .empty;
    if (ops_arg) |list| {
        var oi = mem.splitScalar(u8, list, ',');
        while (oi.next()) |name| try ops.append(a, zpit.operatorByName(name) orelse {
            try err.print("zpit: unknown operator {s}\n", .{name});
            return 2;
        });
    } else {
        try ops.appendSlice(a, &zpit.all_operators);
    }

    const timeout_ms: i64 = @intFromFloat(timeout_s * millis_per_second);
    const h: zpit.Harness = if (mem.eql(u8, harness, "lli"))
        .{ .lli = .{ .timeout_ms = timeout_ms } }
    else if (mem.eql(u8, harness, "link"))
        .{ .link = .{ .runtime = runtime orelse return usageErr(err, "--runtime"), .gc_dir = gc_dir orelse return usageErr(err, "--gc-dir"), .gc = gc, .timeout_ms = timeout_ms } }
    else {
        try err.print("zpit: --harness must be lli or link\n", .{});
        return 2;
    };

    const ctx = try zpit.Ctx.init(a, io, init.environ_map);
    var diag: zpit.AnalyzeError = .{};
    const opts = zpit.AnalyzeOptions{
        .enum_opts = .{ .ops = ops.items, .skip = if (skip) |s| .{ .patterns = s } else null, .only_reachable = !all_functions },
        .jobs = jobs,
        .post_opt = post_opt,
    };
    const rep = if (suite) blk: {
        const tests = try a.alloc(zpit.SuiteInput, files.items.len);
        for (files.items, tests) |path, *slot| slot.* = .{ .path = path, .harness = h };
        break :blk zpit.analyzeSuite(a, ctx, tests, opts, &diag);
    } else zpit.analyze(a, ctx, files.items[0], h, opts, &diag);
    const report = rep catch |e| switch (e) {
        error.InvalidInput => {
            try err.print("zpit: invalid input IR: {s}\n", .{diag.invalid_input});
            return 2;
        },
        else => return e,
    };
    try out.print("{s}\n", .{try zpit.textReport(a, report)});
    if (json_out) |path| try std.Io.Dir.cwd().writeFile(io, .{ .sub_path = path, .data = try zpit.jsonReport(a, report) });
    if (score_min) |min| {
        const s = report.score orelse return 1;
        if (s < min) return 1;
    }
    return 0;
}

fn usageErr(err: *std.Io.Writer, flag: []const u8) u8 {
    err.print("zpit: --harness link needs {s}\n", .{flag}) catch {};
    return 2;
}
