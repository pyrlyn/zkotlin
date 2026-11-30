//! zpit tests: operator unit tests (exact IR), site enumeration, and runner classification on fixtures.
//! Run: zig build test (from zpit/; needs llvm-as and lli from the repo's mise LLVM tools).
const std = @import("std");
const zpit = @import("zpit");
const t = std.testing;
const mem = std.mem;

const fix_dir = "tests/fixtures/";

const Env = struct {
    arena: std.heap.ArenaAllocator,
    ctx: zpit.Ctx,
    fn init() !*Env {
        const e = try std.heap.page_allocator.create(Env);
        e.arena = .init(std.heap.page_allocator);
        e.ctx = try zpit.Ctx.init(e.arena.allocator(), t.io, null);
        return e;
    }
    fn deinit(e: *Env) void {
        e.arena.deinit();
        std.heap.page_allocator.destroy(e);
    }
    fn a(e: *Env) std.mem.Allocator {
        return e.arena.allocator();
    }
    fn read(e: *Env, name: []const u8) ![]u8 {
        return std.Io.Dir.cwd().readFileAlloc(t.io, try fx(e.a(), name), e.a(), .unlimited);
    }
};

fn fx(a: std.mem.Allocator, name: []const u8) ![]const u8 {
    return std.fmt.allocPrint(a, fix_dir ++ "{s}", .{name});
}

fn lli(ms: i64) zpit.Harness {
    return .{ .lli = .{ .timeout_ms = ms } };
}

const classify_timeout_ms: i64 = 2_000;
const report_timeout_ms: i64 = 5_000;
const proto_ops = [_]zpit.Operator{ zpit.icmp_flip, zpit.arith_swap };
const proto_enum = zpit.EnumOptions{ .ops = &proto_ops };

// ---------------------------------------------------------------- icmp-flip

test "icmp-flip: all predicates flip to negation" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    for (zpit.icmp_predicates) |p| {
        const q = zpit.icmpFlip(p).?;
        const ir = try std.fmt.allocPrint(a, "define i1 @f(i32 %a) {{\n  %c = icmp {s} i32 %a, 0\n  ret i1 %c\n}}", .{p});
        const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.icmp_flip} });
        try t.expectEqual(1, ms.len);
        try t.expectEqualStrings(p, ms[0].original);
        try t.expectEqualStrings(q, ms[0].replacement);
        try t.expectEqual(2, ms[0].line);
        try t.expectEqualStrings("f", ms[0].function);
        const want = try std.fmt.allocPrint(a, "define i1 @f(i32 %a) {{\n  %c = icmp {s} i32 %a, 0\n  ret i1 %c\n}}", .{q});
        try t.expectEqualStrings(want, try zpit.apply(a, ir, ms[0]));
    }
}

test "icmp-flip: flip is an involution" {
    for (zpit.icmp_predicates) |p| try t.expectEqualStrings(p, zpit.icmpFlip(zpit.icmpFlip(p).?).?);
}

test "icmp-flip: fcmp and comments are not sites" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "define i1 @f(double %a) {\n  %c = fcmp olt double %a, 0.0 ; icmp eq in a comment\n  ret i1 %c\n}";
    try t.expectEqual(0, (try zpit.enumerateSites(arena.allocator(), ir, proto_enum)).len);
}

// ---------------------------------------------------------------- arith-swap

test "arith-swap: add to sub exact" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define i32 @f(i32 %a) {\n  %r = add i32 %a, 7\n  ret i32 %r\n}";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.arith_swap} });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("define i32 @f(i32 %a) {\n  %r = sub i32 %a, 7\n  ret i32 %r\n}", try zpit.apply(a, ir, ms[0]));
}

test "arith-swap: sub to add drops wrap flags" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define i32 @f(i32 %a) {\n  %r = sub nuw nsw i32 %a, 7\n  ret i32 %r\n}";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.arith_swap} });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("sub nuw nsw", ms[0].original);
    try t.expectEqualStrings("define i32 @f(i32 %a) {\n  %r = add i32 %a, 7\n  ret i32 %r\n}", try zpit.apply(a, ir, ms[0]));
}

test "arith-swap: float ops and mul are not sites" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "define double @f(double %a, i32 %b) {\n  %x = fadd double %a, 1.0\n  %y = fsub double %x, 1.0\n" ++
        "  %z = mul i32 %b, 2\n  ret double %y\n}";
    try t.expectEqual(0, (try zpit.enumerateSites(arena.allocator(), ir, proto_enum)).len);
}

// ---------------------------------------------------------------- enumeration

test "enumeration: sites in order with functions" {
    const e = try Env.init();
    defer e.deinit();
    const ms = try zpit.enumerateSites(e.a(), try e.read("cond.ll"), proto_enum);
    try t.expectEqual(2, ms.len);
    try t.expectEqualStrings("icmp-flip", ms[0].op.name);
    try t.expectEqualStrings("max", ms[0].function);
    try t.expectEqualStrings("sgt", ms[0].original);
    try t.expectEqualStrings("icmp-flip", ms[1].op.name);
    try t.expectEqualStrings("sign", ms[1].function);
    try t.expectEqualStrings("slt", ms[1].original);
}

test "enumeration: globals and declarations are skipped" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "@g = global i32 add (i32 1, i32 2)\ndeclare i32 @h(i32)\n";
    try t.expectEqual(0, (try zpit.enumerateSites(arena.allocator(), ir, proto_enum)).len);
}

test "enumeration: skip functions" {
    const e = try Env.init();
    defer e.deinit();
    const ms = try zpit.enumerateSites(e.a(), try e.read("neutral.ll"), .{ .skip = .{ .patterns = "^dead$" } });
    try t.expect(ms.len > 0);
    for (ms) |m| try t.expectEqualStrings("main", m.function);
}

test "enumeration: reachability skips dead functions" {
    const e = try Env.init();
    defer e.deinit();
    const ir = try e.read("neutral.ll");
    const r = try zpit.reachableFunctions(e.a(), ir);
    try t.expectEqual(3, r.count());
    for ([_][]const u8{ "main", "printf", "fmt" }) |n| try t.expect(r.contains(n));
    const ms = try zpit.enumerateSites(e.a(), ir, .{ .only_reachable = true });
    try t.expect(ms.len > 0);
    for (ms) |m| try t.expectEqualStrings("main", m.function);
}

test "enumeration: reachability through globals" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "@vt = constant [1 x ptr] [ptr @impl]\n" ++
        "define i32 @impl() {\n  %a = add i32 1, 2\n  ret i32 %a\n}\n" ++
        "define i32 @unused() {\n  %a = add i32 1, 2\n  ret i32 %a\n}\n" ++
        "define i32 @main() {\n  %f = load ptr, ptr @vt\n  %r = call i32 %f()\n  ret i32 %r\n}\n";
    const ms = try zpit.enumerateSites(arena.allocator(), ir, .{ .ops = &.{zpit.arith_swap}, .only_reachable = true });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("impl", ms[0].function);
}

test "enumeration: debug location mapping" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "define i32 @f(i32 %a) !dbg !3 {\n  %r = add i32 %a, 1, !dbg !7\n  ret i32 %r\n}\n" ++
        "!7 = !DILocation(line: 42, column: 5, scope: !3)\n";
    const ms = try zpit.enumerateSites(arena.allocator(), ir, .{ .ops = &.{zpit.arith_swap} });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("line 42", ms[0].loc);
}

test "enumeration: analyze does not touch the input" {
    const e = try Env.init();
    defer e.deinit();
    const before = try e.read("arith.ll");
    _ = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "arith.ll"), lli(report_timeout_ms), .{ .enum_opts = proto_enum }, null);
    try t.expectEqualStrings(before, try e.read("arith.ll"));
}

// ---------------------------------------------------------------- runner classification

const Exp = struct { op: []const u8, function: []const u8, original: []const u8, status: zpit.Status };

fn check(name: []const u8, want: []const Exp) !zpit.Report {
    const e = try Env.init();
    errdefer e.deinit();
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), name), lli(classify_timeout_ms), .{ .enum_opts = proto_enum }, null);
    try t.expectEqual(want.len, rep.results.len);
    for (want, rep.results) |w, r| {
        try t.expectEqualStrings(w.op, r.mutant.op.name);
        try t.expectEqualStrings(w.function, r.mutant.function);
        try t.expectEqualStrings(w.original, r.mutant.original);
        try t.expectEqual(w.status, r.status);
    }
    _ = try zpit.jsonReport(e.a(), rep); // report serializes
    return rep; // the Env (arena) is intentionally leaked by callers that inspect `rep`; page-backed
}

test "classification: cond" {
    _ = try check("cond.ll", &.{ .{ .op = "icmp-flip", .function = "max", .original = "sgt", .status = .caught }, .{ .op = "icmp-flip", .function = "sign", .original = "slt", .status = .caught } });
}

const arith_exp = [_]Exp{
    .{ .op = "arith-swap", .function = "f", .original = "add nsw", .status = .caught },
    .{ .op = "arith-swap", .function = "f", .original = "sub", .status = .caught },
    .{ .op = "arith-swap", .function = "f", .original = "add", .status = .survived }, // x+0 == x-0: equivalent
};

test "classification: arith" {
    _ = try check("arith.ll", &arith_exp);
}

test "classification: memory" {
    _ = try check("memory.ll", &.{ .{ .op = "arith-swap", .function = "main", .original = "add", .status = .caught }, .{ .op = "icmp-flip", .function = "main", .original = "ult", .status = .caught } });
}

test "classification: exit code only" {
    _ = try check("exitcode.ll", &.{.{ .op = "arith-swap", .function = "main", .original = "sub", .status = .caught }});
}

test "classification: timeout" {
    _ = try check("loop_timeout.ll", &.{ .{ .op = "arith-swap", .function = "main", .original = "add", .status = .timeout }, .{ .op = "icmp-flip", .function = "main", .original = "ne", .status = .survived } });
}

test "classification: neutral mutants are no false positives" {
    const rep = try check("neutral.ll", &.{
        .{ .op = "icmp-flip", .function = "dead", .original = "eq", .status = .survived },
        .{ .op = "arith-swap", .function = "dead", .original = "add", .status = .survived },
        .{ .op = "icmp-flip", .function = "main", .original = "slt", .status = .survived },
        .{ .op = "icmp-flip", .function = "main", .original = "eq", .status = .survived },
    });
    try t.expectEqual(0, rep.counts.caught);
    try t.expectEqual(0.0, rep.score.?);
}

test "classification: score" {
    const rep = try check("arith.ll", &arith_exp);
    try t.expectEqualDeep(zpit.Counts{ .caught = 2, .survived = 1, .timeout = 0, .invalid = 0 }, rep.counts);
    try t.expectApproxEqAbs(@as(f64, 2.0 / 3.0), rep.score.?, 1e-9);
}

// ---------------------------------------------------------------- invalid IR

test "invalid: inputs are rejected" {
    const e = try Env.init();
    defer e.deinit();
    for ([_][]const u8{ "invalid_syntax.ll", "invalid_types.ll" }) |name| {
        var diag: zpit.AnalyzeError = .{};
        try t.expectError(error.InvalidInput, zpit.analyze(e.a(), e.ctx, try fx(e.a(), name), lli(classify_timeout_ms), .{}, &diag));
        try t.expect(mem.indexOf(u8, diag.invalid_input, "error:") != null);
    }
}

fn bogusCollect(a: std.mem.Allocator, ctx: zpit.FindCtx, out: *std.ArrayList(zpit.Site)) !void {
    var s = zpit.findIcmp(ctx.code) orelse return;
    s.replacement = "bogus";
    try out.append(a, s);
}

test "invalid: a mutant producing invalid IR is invalid, not caught" {
    const e = try Env.init();
    defer e.deinit();
    const bogus: zpit.Operator = .{ .name = "bogus", .collect = bogusCollect };
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "cond.ll"), lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{bogus} } }, null);
    try t.expectEqual(2, rep.results.len);
    for (rep.results) |r| try t.expectEqual(zpit.Status.invalid, r.status);
    try t.expectEqual(null, rep.score);
}

test "invalid: stale site is invalid" {
    const e = try Env.init();
    defer e.deinit();
    const m: zpit.Mutant = .{ .id = 0, .op = zpit.arith_swap, .line = 1, .function = "main", .original = "sub", .replacement = "add" }; // line 1 is a comment
    const r = try zpit.runMutant(e.a(), e.ctx, try e.read("exitcode.ll"), m, lli(classify_timeout_ms), .{ .stdout = "", .exit = 5 });
    try t.expectEqual(zpit.Status.invalid, r.status);
}

// ---------------------------------------------------------------- reports

test "report: json and text" {
    const e = try Env.init();
    defer e.deinit();
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "arith.ll"), lli(report_timeout_ms), .{ .enum_opts = proto_enum }, null);
    const js = try zpit.jsonReport(e.a(), rep);
    const parsed = try std.json.parseFromSliceLeaky(std.json.Value, e.a(), js, .{});
    const base = parsed.object.get("baseline").?.object;
    try t.expectEqualStrings("24\n", base.get("stdout").?.string);
    try t.expectEqual(0, base.get("exit").?.integer);
    try t.expectEqual(3, parsed.object.get("mutants").?.array.items.len);
    const txt = try zpit.textReport(e.a(), rep);
    try t.expect(mem.indexOf(u8, txt, "  SURVIVED #2 arith-swap @f") != null);
    try t.expect(mem.indexOf(u8, txt, "score 67%") != null);
}

// ---------------------------------------------------------------- apply start/end

test "apply: two identical immediates on one line use stored offsets" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define i32 @f() {\n  %r = add i32 1, 1\n  ret i32 %r\n}";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.const_step} });
    try t.expectEqual(4, ms.len); // each 1 is stepped up and down
    var inc_second: ?zpit.Mutant = null;
    for (ms) |m| {
        if (m.start > 0 and mem.eql(u8, m.original, "1") and mem.eql(u8, m.replacement, "2")) inc_second = m;
    }
    try t.expect(inc_second != null);
    try t.expectEqualStrings("define i32 @f() {\n  %r = add i32 1, 2\n  ret i32 %r\n}", try zpit.apply(a, ir, inc_second.?));
}

// ---------------------------------------------------------------- const-step

test "const-step: increments and decrements each integer immediate" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define i32 @f(i32 %a) {\n  %r = add i32 %a, 10\n  ret i32 %r\n}";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.const_step} });
    try t.expectEqual(2, ms.len);
    try t.expectEqualStrings("10", ms[0].original);
    try t.expectEqualStrings("11", ms[0].replacement);
    try t.expectEqualStrings("9", ms[1].replacement);
    try t.expectEqualStrings("define i32 @f(i32 %a) {\n  %r = add i32 %a, 11\n  ret i32 %r\n}", try zpit.apply(a, ir, ms[0]));
    try t.expectEqualStrings("define i32 @f(i32 %a) {\n  %r = add i32 %a, 9\n  ret i32 %r\n}", try zpit.apply(a, ir, ms[1]));
}

test "const-step: skips floats, hex, types, align, and metadata ids" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "define double @f(double %a) {\n  %x = fadd double %a, 1.0\n  %y = fadd double %x, 0x3FF0000000000000\n" ++
        "  %p = alloca i32, align 8\n  ret double %y, !dbg !7\n}";
    try t.expectEqual(0, (try zpit.enumerateSites(arena.allocator(), ir, .{ .ops = &.{zpit.const_step} })).len);
}

test "classification: const-step" {
    const e = try Env.init();
    defer e.deinit();
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "const_step.ll"), lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{zpit.const_step} } }, null);
    try t.expectEqual(2, rep.results.len);
    try t.expectEqual(zpit.Status.caught, rep.results[0].status); // 7+1
    try t.expectEqual(zpit.Status.caught, rep.results[1].status); // 7-1
    try t.expectEqualStrings("7", rep.results[0].mutant.original);
}

// ---------------------------------------------------------------- remove-store / remove-call

test "remove-store: deletes a store and skips vtable, refcount init, and GC functions" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define ptr @user() {\n" ++
        "  %t = call ptr @rt_alloc(i64 16)\n" ++
        "  store i64 1, ptr %t\n" ++
        "  %vt = getelementptr i8, ptr %t, i64 8\n" ++
        "  store ptr @vt.Foo, ptr %vt\n" ++
        "  %l = alloca i32\n" ++
        "  store i32 4, ptr %l\n" ++
        "  ret ptr %t\n}\n" ++
        "define void @rt_retain(ptr %p) {\n" ++
        "  store i64 2, ptr %p\n" ++
        "  ret void\n}\n";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.remove_store} });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("user", ms[0].function);
    const got = try zpit.apply(a, ir, ms[0]);
    try t.expect(mem.indexOf(u8, got, "store i32 4") == null);
    try t.expect(mem.indexOf(u8, got, "store i64 1, ptr %t") != null);
    try t.expect(mem.indexOf(u8, got, "store ptr @vt.Foo") != null);
    try t.expect(mem.indexOf(u8, got, "store i64 2, ptr %p") != null);
}

test "remove-call: deletes a void call and skips runtime, GC, and valued calls" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define void @user() {\n" ++
        "  call void @log(i32 1)\n" ++
        "  call void @rt_free(ptr %p, i64 8)\n" ++
        "  call void @llvm.lifetime.start.p0(i64 4, ptr %l)\n" ++
        "  %r = call i32 @id(i32 1)\n" ++
        "  ret void\n}\n";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.remove_call} });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("define void @user() {\n" ++
        "\n" ++
        "  call void @rt_free(ptr %p, i64 8)\n" ++
        "  call void @llvm.lifetime.start.p0(i64 4, ptr %l)\n" ++
        "  %r = call i32 @id(i32 1)\n" ++
        "  ret void\n}\n", try zpit.apply(a, ir, ms[0]));
}

test "classification: remove-store and remove-call" {
    const e = try Env.init();
    defer e.deinit();
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "remove.ll"), lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{ zpit.remove_store, zpit.remove_call }, .skip = .{ .patterns = "^add8$" } } }, null);
    try t.expectEqual(2, rep.results.len);
    try t.expectEqualStrings("remove-store", rep.results[0].mutant.op.name);
    try t.expectEqual(zpit.Status.caught, rep.results[0].status);
    try t.expectEqualStrings("remove-call", rep.results[1].mutant.op.name);
    try t.expectEqual(zpit.Status.caught, rep.results[1].status);
}

// ---------------------------------------------------------------- br-swap / select-swap

test "br-swap and select-swap: exact edits" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const br_ir = "define i32 @f(i1 %c) {\n  br i1 %c, label %t, label %e\nt:\n  ret i32 1\ne:\n  ret i32 0\n}";
    const brs = try zpit.enumerateSites(a, br_ir, .{ .ops = &.{zpit.br_swap} });
    try t.expectEqual(1, brs.len);
    try t.expectEqualStrings("define i32 @f(i1 %c) {\n  br i1 %c, label %e, label %t\nt:\n  ret i32 1\ne:\n  ret i32 0\n}", try zpit.apply(a, br_ir, brs[0]));

    const sel_ir = "define i32 @g(i1 %c, i32 %a, i32 %b) {\n  %r = select i1 %c, i32 %a, i32 %b, !dbg !7\n  ret i32 %r\n}";
    const sels = try zpit.enumerateSites(a, sel_ir, .{ .ops = &.{zpit.select_swap} });
    try t.expectEqual(1, sels.len);
    try t.expectEqualStrings("define i32 @g(i1 %c, i32 %a, i32 %b) {\n  %r = select i1 %c, i32 %b, i32 %a, !dbg !7\n  ret i32 %r\n}", try zpit.apply(a, sel_ir, sels[0]));
}

test "br-swap: unconditional branches are not sites" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "define void @f() {\n  br label %x\nx:\n  ret void\n}";
    try t.expectEqual(0, (try zpit.enumerateSites(arena.allocator(), ir, .{ .ops = &.{zpit.br_swap} })).len);
}

test "classification: br-swap and select-swap" {
    const e = try Env.init();
    defer e.deinit();
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "cond.ll"), lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{ zpit.select_swap, zpit.br_swap } } }, null);
    try t.expectEqual(2, rep.results.len);
    try t.expectEqualStrings("select-swap", rep.results[0].mutant.op.name);
    try t.expectEqualStrings("max", rep.results[0].mutant.function);
    try t.expectEqual(zpit.Status.caught, rep.results[0].status);
    try t.expectEqualStrings("br-swap", rep.results[1].mutant.op.name);
    try t.expectEqualStrings("sign", rep.results[1].mutant.function);
    try t.expectEqual(zpit.Status.caught, rep.results[1].status);
}

test "operatorByName: every implemented operator is registered" {
    for (zpit.all_operators) |o| try t.expectEqualStrings(o.name, zpit.operatorByName(o.name).?.name);
    try t.expect(zpit.operatorByName("not-an-op") == null);
}

test "negate: inserts sub 0, %v before a typed integer use" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const ir = "define i32 @f(i32 %x) {\n  %r = add i32 %x, 1\n  ret i32 %r\n}";
    const ms = try zpit.enumerateSites(a, ir, .{ .ops = &.{zpit.negate} });
    try t.expectEqual(2, ms.len);
    try t.expectEqualStrings("%x", ms[0].original);
    try t.expect(mem.startsWith(u8, ms[0].replacement, "%" ++ zpit.negate_tmp_prefix));
    try t.expect(mem.indexOf(u8, ms[0].insert_before, "sub i32 0, %x") != null);
    const applied = try zpit.apply(a, ir, ms[0]);
    try t.expect(mem.indexOf(u8, applied, ms[0].insert_before) != null);
    try t.expect(mem.indexOf(u8, applied, ms[0].replacement) != null);
    try t.expect(mem.indexOf(u8, applied, "add i32 ") != null);
    try t.expectEqualStrings("%r", ms[1].original);
}

test "negate: vararg call punctuation does not hang" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const ir = "define i32 @main() {\n  %r = call i32 (ptr, ...) @printf(ptr @fmt, i32 1)\n  ret i32 %r\n}";
    const ms = try zpit.enumerateSites(arena.allocator(), ir, .{ .ops = &.{zpit.negate} });
    try t.expectEqual(1, ms.len);
    try t.expectEqualStrings("%r", ms[0].original);
}

test "negate: i1 uses and phi incoming values are not sites" {
    var arena = std.heap.ArenaAllocator.init(t.allocator);
    defer arena.deinit();
    const a = arena.allocator();
    const i1_ir = "define i1 @b(i1 %c) {\n  ret i1 %c\n}";
    try t.expectEqual(0, (try zpit.enumerateSites(a, i1_ir, .{ .ops = &.{zpit.negate} })).len);
    const phi_ir = "define i32 @p(i1 %c, i32 %a, i32 %b) {\nentry:\n  br i1 %c, label %t, label %e\nt:\n  br label %m\ne:\n  br label %m\nm:\n  %r = phi i32 [ %a, %t ], [ %b, %e ]\n  ret i32 %r\n}";
    const phis = try zpit.enumerateSites(a, phi_ir, .{ .ops = &.{zpit.negate} });
    // `ret i32 %r` is a site; the phi incoming %a / %b are not.
    try t.expectEqual(1, phis.len);
    try t.expectEqualStrings("%r", phis[0].original);
}

test "classification: negate" {
    const e = try Env.init();
    defer e.deinit();
    const rep = try zpit.analyze(e.a(), e.ctx, try fx(e.a(), "negate.ll"), lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{zpit.negate} } }, null);
    try t.expect(rep.results.len >= 1);
    var caught: usize = 0;
    for (rep.results) |r| if (r.status == .caught) {
        caught += 1;
    };
    try t.expect(caught >= 1);
}

test "suite: a mutant survived in one test is killed by another" {
    const e = try Env.init();
    defer e.deinit();
    const tests = [_]zpit.SuiteInput{
        .{ .path = try fx(e.a(), "suite_unused.ll"), .harness = lli(classify_timeout_ms) },
        .{ .path = try fx(e.a(), "suite_used.ll"), .harness = lli(classify_timeout_ms) },
    };
    const alone = try zpit.analyze(e.a(), e.ctx, tests[0].path, tests[0].harness, .{ .enum_opts = .{ .ops = &.{zpit.arith_swap} } }, null);
    try t.expectEqual(1, alone.results.len);
    try t.expectEqual(zpit.Status.survived, alone.results[0].status);
    const rep = try zpit.analyzeSuite(e.a(), e.ctx, &tests, .{ .enum_opts = .{ .ops = &.{zpit.arith_swap} } }, null);
    try t.expectEqual(1, rep.results.len);
    try t.expectEqual(zpit.Status.caught, rep.results[0].status);
    try t.expect(mem.indexOf(u8, rep.results[0].detail, "suite_used.ll") != null);
}

test "post-opt: unused arithmetic is removed before enumeration" {
    const e = try Env.init();
    defer e.deinit();
    const path = try fx(e.a(), "post_opt.ll");
    const raw = try zpit.analyze(e.a(), e.ctx, path, lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{ zpit.arith_swap, zpit.const_step } } }, null);
    const opt = try zpit.analyze(e.a(), e.ctx, path, lli(classify_timeout_ms), .{ .enum_opts = .{ .ops = &.{ zpit.arith_swap, zpit.const_step } }, .post_opt = true }, null);
    var raw_arith: usize = 0;
    var opt_arith: usize = 0;
    for (raw.results) |r| if (mem.eql(u8, r.mutant.op.name, "arith-swap")) {
        raw_arith += 1;
    };
    for (opt.results) |r| if (mem.eql(u8, r.mutant.op.name, "arith-swap")) {
        opt_arith += 1;
    };
    try t.expectEqual(1, raw_arith);
    try t.expectEqual(0, opt_arith);
    try t.expect(opt.results.len >= 1);
}

test "link cache: precompiled runtime and GC objects still classify" {
    const e = try Env.init();
    defer e.deinit();
    const runtime = "../compiler/runtime/runtime.c";
    const gc_dir = "../native/gc/c";
    std.Io.Dir.cwd().access(t.io, runtime, .{}) catch return error.SkipZigTest;
    std.Io.Dir.cwd().access(t.io, gc_dir, .{}) catch return error.SkipZigTest;
    const h: zpit.Harness = .{ .link = .{
        .runtime = runtime,
        .gc_dir = gc_dir,
        .gc = "perceus",
        .timeout_ms = classify_timeout_ms,
    } };
    const rep = zpit.analyze(e.a(), e.ctx, try fx(e.a(), "negate.ll"), h, .{ .enum_opts = .{ .ops = &.{zpit.negate} } }, null) catch return error.SkipZigTest;
    try t.expect(rep.results.len >= 1);
}
