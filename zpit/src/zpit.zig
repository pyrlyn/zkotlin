//! zpit: mutation testing on LLVM IR emitted by the ZKotlin compiler (PIT-style, IR instead of JVM bytecode).
//!
//! Library + CLI (src/main.zig). Works only on copies of IR text; never touches sources. Zig std only.
//! See DESIGN.md.
const std = @import("std");
const Io = std.Io;
const Allocator = std.mem.Allocator;
const mem = std.mem;

// ---------------------------------------------------------------- operators

/// One textual mutation site inside a line (offsets into the comment-stripped code).
pub const Site = struct { start: usize, end: usize, original: []const u8, replacement: []const u8, insert_before: []const u8 = "" };

/// An operator reports every site it finds in one instruction line.
/// `collect` may allocate replacement text in `a` (an arena).
pub const FindCtx = struct {
    code: []const u8,
    function: []const u8 = "",
    /// Comment-stripped previous instruction in the same function, if any.
    prev_code: []const u8 = "",
    /// 1-based IR line, used to name SSA temporaries (e.g. `negate`).
    line: usize = 0,
};

pub const Operator = struct {
    name: []const u8,
    collect: *const fn (a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) anyerror!void,
};

/// Amount by which `const-step` raises and lowers an integer immediate.
pub const const_step_delta: i128 = 1;

/// Function-name patterns for GC and refcount glue (same shape as `--skip-functions`).
pub const gc_function_patterns: []const u8 = "^rt_,^rel,^free.,^trav.";

/// Callee-name patterns skipped by `remove-call` (runtime, GC, LLVM intrinsics).
pub const gc_callee_patterns: []const u8 = "^rt_,^rel,^free.,^trav.,^llvm.";

const icmp_preds = [_][2][]const u8{
    .{ "eq", "ne" },   .{ "ne", "eq" },   .{ "slt", "sge" }, .{ "sge", "slt" }, .{ "sgt", "sle" },
    .{ "sle", "sgt" }, .{ "ult", "uge" }, .{ "uge", "ult" }, .{ "ugt", "ule" }, .{ "ule", "ugt" },
};

/// Negated icmp predicate, or null if `p` is not an icmp predicate.
pub fn icmpFlip(p: []const u8) ?[]const u8 {
    for (icmp_preds) |e| if (mem.eql(u8, e[0], p)) return e[1];
    return null;
}

pub const icmp_predicates = blk: {
    var out: [icmp_preds.len][]const u8 = undefined;
    for (icmp_preds, 0..) |e, i| out[i] = e[0];
    break :blk out;
};

fn isWord(c: u8) bool {
    return std.ascii.isAlphanumeric(c) or c == '_';
}
fn isSpace(c: u8) bool {
    return c == ' ' or c == '\t' or c == '\r' or c == '\n' or c == 0x0b or c == 0x0c;
}
fn skipSpace(s: []const u8, i: usize) usize {
    var j = i;
    while (j < s.len and isSpace(s[j])) j += 1;
    return j;
}
fn wordEnd(s: []const u8, i: usize) usize {
    var j = i;
    while (j < s.len and isWord(s[j])) j += 1;
    return j;
}

/// `= icmp <pred>`: flip the predicate.
pub fn findIcmp(code: []const u8) ?Site {
    return findIcmpFrom(code, 0);
}

fn findIcmpFrom(code: []const u8, from: usize) ?Site {
    var i = from;
    while (i < code.len) : (i += 1) {
        const c = code[i];
        if (c != '=') continue;
        const j = skipSpace(code, i + 1);
        if (!mem.startsWith(u8, code[j..], "icmp")) continue;
        const k = j + 4;
        const p = skipSpace(code, k);
        if (p == k) continue; // needs at least one space
        const e = wordEnd(code, p);
        if (icmpFlip(code[p..e])) |q| return .{ .start = p, .end = e, .original = code[p..e], .replacement = q };
    }
    return null;
}

/// `= add|sub [nuw] [nsw]`: integer add<->sub. Wrap flags are dropped (poison for the swapped op).
/// fadd/fsub never match: the word after `=` must be exactly add or sub.
pub fn findArith(code: []const u8) ?Site {
    return findArithFrom(code, 0);
}

fn findArithFrom(code: []const u8, from: usize) ?Site {
    var i = from;
    while (i < code.len) : (i += 1) {
        const c = code[i];
        if (c != '=') continue;
        const s = skipSpace(code, i + 1);
        const w = wordEnd(code, s);
        const word = code[s..w];
        const repl: []const u8 = if (mem.eql(u8, word, "add")) "sub" else if (mem.eql(u8, word, "sub")) "add" else continue;
        var end = w;
        while (true) {
            const f = skipSpace(code, end);
            if (f == end) break;
            const fe = wordEnd(code, f);
            const flag = code[f..fe];
            if (!mem.eql(u8, flag, "nuw") and !mem.eql(u8, flag, "nsw")) break;
            end = fe;
        }
        return .{ .start = s, .end = end, .original = code[s..end], .replacement = repl };
    }
    return null;
}

fn collectIcmp(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    var from: usize = 0;
    while (findIcmpFrom(ctx.code, from)) |s| {
        try out.append(a, s);
        from = s.end;
    }
}

fn collectArith(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    var from: usize = 0;
    while (findArithFrom(ctx.code, from)) |s| {
        try out.append(a, s);
        from = s.end;
    }
}

pub const icmp_flip: Operator = .{ .name = "icmp-flip", .collect = collectIcmp };
pub const arith_swap: Operator = .{ .name = "arith-swap", .collect = collectArith };
pub const const_step: Operator = .{ .name = "const-step", .collect = collectConstStep };
pub const remove_store: Operator = .{ .name = "remove-store", .collect = collectRemoveStore };
pub const remove_call: Operator = .{ .name = "remove-call", .collect = collectRemoveCall };
pub const br_swap: Operator = .{ .name = "br-swap", .collect = collectBrSwap };
pub const select_swap: Operator = .{ .name = "select-swap", .collect = collectSelectSwap };
pub const negate: Operator = .{ .name = "negate", .collect = collectNegate };
pub const all_operators = [_]Operator{ icmp_flip, arith_swap, const_step, remove_store, remove_call, br_swap, select_swap, negate };

fn opcodeStart(code: []const u8) usize {
    const s = skipSpace(code, 0);
    if (s < code.len and code[s] == '%') {
        const eq = mem.indexOfScalarPos(u8, code, s, '=') orelse return s;
        return skipSpace(code, eq + 1);
    }
    return s;
}

fn opcode(code: []const u8) []const u8 {
    const s = opcodeStart(code);
    return code[s..wordEnd(code, s)];
}

fn skipHexOrFloatToken(code: []const u8, i: usize) ?usize {
    var j = i;
    if (j < code.len and code[j] == '-') j += 1;
    if (j >= code.len or !std.ascii.isDigit(code[j])) return null;
    if (j + 1 < code.len and code[j] == '0' and (code[j + 1] == 'x' or code[j + 1] == 'X')) {
        j += 2;
        while (j < code.len and std.ascii.isHex(code[j])) j += 1;
        return j;
    }
    var k = j;
    while (k < code.len and std.ascii.isDigit(code[k])) k += 1;
    if (k < code.len and (code[k] == '.' or code[k] == 'e' or code[k] == 'E')) {
        k += 1;
        while (k < code.len and (std.ascii.isAlphanumeric(code[k]) or code[k] == '+' or code[k] == '-' or code[k] == '.')) k += 1;
        return k;
    }
    return null;
}

fn isLiteralBoundaryLeft(code: []const u8, i: usize) bool {
    if (i == 0) return true;
    const c = code[i - 1];
    return !isWord(c) and c != '.' and c != '!' and c != '%' and c != '@' and c != '#';
}

fn precededByAlign(code: []const u8, i: usize) bool {
    var j = i;
    while (j > 0 and isSpace(code[j - 1])) j -= 1;
    const word = "align";
    if (j < word.len) return false;
    if (!mem.eql(u8, code[j - word.len .. j], word)) return false;
    return j - word.len == 0 or !isWord(code[j - word.len - 1]);
}

/// Next decimal integer immediate at or after `from`, or null.
pub fn nextIntImmediate(code: []const u8, from: usize) ?struct { start: usize, end: usize } {
    var i = from;
    while (i < code.len) {
        if (skipHexOrFloatToken(code, i)) |e| {
            i = e;
            continue;
        }
        var s = i;
        if (code[s] == '-') s += 1;
        if (s < code.len and std.ascii.isDigit(code[s]) and isLiteralBoundaryLeft(code, i) and !precededByAlign(code, i)) {
            var e = s;
            while (e < code.len and std.ascii.isDigit(code[e])) e += 1;
            const next_ok = e == code.len or (!isWord(code[e]) and code[e] != '.' and code[e] != 'x' and code[e] != 'X');
            if (e > s and next_ok) return .{ .start = i, .end = e };
        }
        i += 1;
    }
    return null;
}

fn stepLiteral(a: Allocator, lit: []const u8, delta: i128) ![]const u8 {
    const n = std.fmt.parseInt(i128, lit, 10) catch return error.SiteNotFound;
    return std.fmt.allocPrint(a, "{d}", .{n + delta});
}

fn collectConstStep(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    var from: usize = 0;
    while (nextIntImmediate(ctx.code, from)) |span| {
        const lit = ctx.code[span.start..span.end];
        try out.append(a, .{ .start = span.start, .end = span.end, .original = lit, .replacement = try stepLiteral(a, lit, const_step_delta) });
        try out.append(a, .{ .start = span.start, .end = span.end, .original = lit, .replacement = try stepLiteral(a, lit, -const_step_delta) });
        from = span.end;
    }
}

fn gcFunctions() SkipFilter {
    return .{ .patterns = gc_function_patterns };
}

fn gcCallees() SkipFilter {
    return .{ .patterns = gc_callee_patterns };
}

fn definedName(line: []const u8) ?[]const u8 {
    const s = skipSpace(line, 0);
    if (s >= line.len or line[s] != '%') return null;
    var e = s + 1;
    while (e < line.len and isNameChar(line[e], false)) e += 1;
    const eq = skipSpace(line, e);
    if (eq >= line.len or line[eq] != '=') return null;
    return line[s + 1 .. e];
}

fn lastPtrOperand(code: []const u8) ?[]const u8 {
    const key = "ptr";
    var from: usize = 0;
    var last: ?[]const u8 = null;
    while (mem.indexOfPos(u8, code, from, key)) |i| {
        from = i + key.len;
        if (i > 0 and isWord(code[i - 1])) continue;
        if (from < code.len and isWord(code[from])) continue;
        const s = skipSpace(code, from);
        if (s >= code.len) continue;
        if (code[s] == '%' or code[s] == '@') {
            var e = s + 1;
            if (e < code.len and code[e] == '"') {
                e = (mem.indexOfScalarPos(u8, code, e + 1, '"') orelse continue) + 1;
            } else {
                while (e < code.len and isNameChar(code[e], false)) e += 1;
            }
            last = code[s..e];
        }
    }
    return last;
}

fn isRefcountInitStore(code: []const u8, prev: []const u8) bool {
    if (!mem.eql(u8, opcode(code), "store")) return false;
    const ptr = lastPtrOperand(code) orelse return false;
    const def = definedName(prev) orelse return false;
    if (ptr.len < 2 or ptr[0] != '%' or !mem.eql(u8, ptr[1..], def)) return false;
    const rhs = opcodeStart(prev);
    if (!mem.startsWith(u8, prev[rhs..], "call")) return false;
    return mem.indexOf(u8, prev, "@rt_alloc") != null;
}

fn storeValueLooksLikeVtable(code: []const u8) bool {
    return mem.indexOf(u8, code, "@vt.") != null;
}

fn collectRemoveStore(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    if (!mem.eql(u8, opcode(ctx.code), "store")) return;
    if (gcFunctions().matches(ctx.function)) return;
    if (storeValueLooksLikeVtable(ctx.code)) return;
    if (isRefcountInitStore(ctx.code, ctx.prev_code)) return;
    try out.append(a, .{ .start = 0, .end = ctx.code.len, .original = ctx.code, .replacement = "" });
}

fn callCallee(code: []const u8) ?[]const u8 {
    const at = mem.indexOfScalar(u8, code, '@') orelse return null;
    return if (refAt(code, at)) |r| r.name else null;
}

fn isVoidCall(code: []const u8) bool {
    const s = opcodeStart(code);
    var i = s;
    // optional tail markers: tail / musttail / notail
    const w = code[i..wordEnd(code, i)];
    if (mem.eql(u8, w, "tail") or mem.eql(u8, w, "musttail") or mem.eql(u8, w, "notail")) i = skipSpace(code, wordEnd(code, i));
    if (!mem.startsWith(u8, code[i..], "call")) return false;
    // An assigned call (`%r = call ...`) has a result and cannot be deleted.
    if (skipSpace(code, 0) < code.len and code[skipSpace(code, 0)] == '%') return false;
    const after = skipSpace(code, i + 4);
    return mem.startsWith(u8, code[after..], "void") and (after + 4 == code.len or !isWord(code[after + 4]));
}

fn collectRemoveCall(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    if (!isVoidCall(ctx.code)) return;
    if (callCallee(ctx.code)) |name| if (gcCallees().matches(name)) return;
    try out.append(a, .{ .start = 0, .end = ctx.code.len, .original = ctx.code, .replacement = "" });
}

fn collectBrSwap(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    if (!mem.eql(u8, opcode(ctx.code), "br")) return;
    const code = ctx.code;
    const key = "label";
    var from: usize = opcodeStart(code);
    var first: ?struct { start: usize, end: usize, name: []const u8 } = null;
    while (mem.indexOfPos(u8, code, from, key)) |i| {
        from = i + key.len;
        if (i > 0 and isWord(code[i - 1])) continue;
        if (from < code.len and isWord(code[from])) continue;
        const s = skipSpace(code, from);
        if (s >= code.len or code[s] != '%') continue;
        var e = s + 1;
        if (e < code.len and code[e] == '"') {
            e = (mem.indexOfScalarPos(u8, code, e + 1, '"') orelse continue) + 1;
        } else {
            while (e < code.len and isNameChar(code[e], false)) e += 1;
        }
        if (first == null) {
            first = .{ .start = s, .end = e, .name = code[s..e] };
        } else {
            const a0 = first.?;
            const b0 = .{ .start = s, .end = e, .name = code[s..e] };
            const repl = try std.fmt.allocPrint(a, "{s}{s}{s}", .{ b0.name, code[a0.end..b0.start], a0.name });
            try out.append(a, .{ .start = a0.start, .end = b0.end, .original = code[a0.start..b0.end], .replacement = repl });
            return;
        }
    }
}

fn collectSelectSwap(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    if (!mem.eql(u8, opcode(ctx.code), "select")) return;
    const code = ctx.code;
    // Arms start after the first comma that follows `select` at depth 0: `select i1 %c, TY A, TY B`.
    const start = opcodeStart(code);
    var depth: i32 = 0;
    var commas: [2]usize = undefined;
    var n: usize = 0;
    var i = start;
    while (i < code.len) : (i += 1) {
        const c = code[i];
        if (c == '(' or c == '{' or c == '[') depth += 1
        else if (c == ')' or c == '}' or c == ']') depth -= 1
        else if (c == '!' and depth == 0) break
        else if (c == ',' and depth == 0) {
            if (n == commas.len) break;
            commas[n] = i;
            n += 1;
        }
    }
    if (n != 2) return;
    const a_start = skipSpace(code, commas[0] + 1);
    const b_start = skipSpace(code, commas[1] + 1);
    var b_end = b_start;
    var d: i32 = 0;
    while (b_end < code.len) : (b_end += 1) {
        const c = code[b_end];
        if (c == '(' or c == '{' or c == '[') d += 1
        else if (c == ')' or c == '}' or c == ']') d -= 1
        else if ((c == ',' or c == '!') and d == 0) break;
    }
    const a_arm = mem.trimEnd(u8, code[a_start..commas[1]], " \t");
    const b_arm = mem.trimEnd(u8, code[b_start..b_end], " \t");
    if (a_arm.len == 0 or b_arm.len == 0) return;
    const site_end = b_start + b_arm.len;
    const repl = try std.fmt.allocPrint(a, "{s}, {s}", .{ b_arm, a_arm });
    try out.append(a, .{ .start = a_start, .end = site_end, .original = code[a_start..site_end], .replacement = repl });
}


/// Prefix of SSA temporaries inserted by `negate` (the full name is `%` + prefix + line + `_` + start).
pub const negate_tmp_prefix: []const u8 = "zpit.neg.";

/// `sub i1 0, %c` is the identity (mod 2); only wider integers are negated.
pub const negate_min_bitwidth: u32 = 2;

fn intBitwidth(tok: []const u8) ?u32 {
    if (tok.len < 2 or tok[0] != 'i') return null;
    var w: u32 = 0;
    for (tok[1..]) |c| {
        if (!std.ascii.isDigit(c)) return null;
        w = w * 10 + (c - '0');
    }
    return w;
}

fn skipToken(code: []const u8, start: usize) usize {
    var i = skipSpace(code, start);
    if (i >= code.len) return i;
    if (code[i] == '%' or code[i] == '@' or code[i] == '!') {
        i += 1;
        if (i < code.len and code[i] == '"') {
            i += 1;
            i = (mem.indexOfScalarPos(u8, code, i, '"') orelse code.len - 1) + 1;
        } else {
            while (i < code.len and isNameChar(code[i], false)) i += 1;
        }
        return i;
    }
    if (code[i] == '"' ) {
        i = (mem.indexOfScalarPos(u8, code, i + 1, '"') orelse code.len - 1) + 1;
        return i;
    }
    if (code[i] == '-' or std.ascii.isDigit(code[i]) or std.ascii.isAlphabetic(code[i]) or code[i] == '.') {
        if (skipHexOrFloatToken(code, i)) |e| return if (e > i) e else i + 1;
        const e = wordEnd(code, i);
        // `.` and similar are not `isWord`, so wordEnd would not advance (e.g. `...` in a call type).
        return if (e > i) e else i + 1;
    }
    return i + 1;
}

fn collectNegate(a: Allocator, ctx: FindCtx, out: *std.ArrayList(Site)) !void {
    const code = ctx.code;
    var i = opcodeStart(code);
    // The defined local, if any, is not a use.
    const def_end: usize = blk: {
        const s = skipSpace(code, 0);
        if (s < code.len and code[s] == '%') {
            const e = wordEnd(code, s + 1);
            const eq = skipSpace(code, e);
            if (eq < code.len and code[eq] == '=') break :blk eq + 1;
        }
        break :blk 0;
    };
    while (i < code.len) {
        i = skipSpace(code, i);
        if (i >= code.len or code[i] == '!') break;
        if (code[i] == '[') {
            // Phi incoming values are typed in predecessor blocks. Inserting `sub` before the
            // phi would be illegal SSA, so those uses are not sites.
            i += 1;
            i = skipToken(code, i);
            i = skipSpace(code, i);
            if (i < code.len and code[i] == ',') i += 1;
            i = skipToken(code, i);
            i = skipSpace(code, i);
            if (i < code.len and code[i] == ']') i += 1;
            continue;
        }
        const e = wordEnd(code, i);
        if (intBitwidth(code[i..e])) |w| {
            if (w < negate_min_bitwidth) {
                i = e;
                continue;
            }
            const ty = code[i..e];
            i = skipSpace(code, e);
            while (i < code.len) {
                i = skipSpace(code, i);
                if (i >= code.len or code[i] == '!') break;
                if (code[i] == '[') break;
                const w2 = wordEnd(code, i);
                if (intBitwidth(code[i..w2]) != null or mem.eql(u8, code[i..w2], "ptr") or mem.eql(u8, code[i..w2], "label") or mem.eql(u8, code[i..w2], "to") or mem.eql(u8, code[i..w2], "align") or mem.eql(u8, code[i..w2], "unwind")) break;
                if (code[i] == '%' and i >= def_end) try maybeNegateUseTyped(a, ctx, i, ty, out);
                i = skipToken(code, i);
                i = skipSpace(code, i);
                if (i < code.len and code[i] == ',') {
                    i += 1;
                    continue;
                }
                break;
            }
            continue;
        }
        i = skipToken(code, i);
    }
}

fn maybeNegateUseTyped(a: Allocator, ctx: FindCtx, i: usize, ty: []const u8, out: *std.ArrayList(Site)) !void {
    const code = ctx.code;
    if (i >= code.len or code[i] != '%') return;
    var e = i + 1;
    if (e < code.len and code[e] == '"') {
        e = (mem.indexOfScalarPos(u8, code, e + 1, '"') orelse return) + 1;
    } else {
        while (e < code.len and isNameChar(code[e], false)) e += 1;
    }
    const name = code[i..e];
    if (mem.startsWith(u8, name, "%" ++ negate_tmp_prefix)) return;
    const tmp = try std.fmt.allocPrint(a, "%{s}{d}_{d}", .{ negate_tmp_prefix, ctx.line, i });
    const insert = try std.fmt.allocPrint(a, "  {s} = sub {s} 0, {s}", .{ tmp, ty, name });
    try out.append(a, .{ .start = i, .end = e, .original = name, .replacement = tmp, .insert_before = insert });
}

pub fn operatorByName(name: []const u8) ?Operator {
    for (all_operators) |o| if (mem.eql(u8, o.name, name)) return o;
    return null;
}

// ---------------------------------------------------------------- IR scanning

pub const Mutant = struct {
    id: usize,
    op: Operator,
    line: usize, // 1-based line in the IR
    start: usize = 0, // offsets into the comment-stripped line
    end: usize = 0,
    function: []const u8,
    original: []const u8,
    replacement: []const u8,
    loc: []const u8 = "", // Kotlin source location via !dbg, if any
    insert_before: []const u8 = "",
};

fn stripComment(line: []const u8) []const u8 {
    return line[0 .. mem.indexOfScalar(u8, line, ';') orelse line.len];
}

fn isNameChar(c: u8, quote: bool) bool {
    return isWord(c) or c == '.' or c == '$' or c == '-' or (quote and c == '"');
}

/// `define ... @name(`: the defined function's name.
pub fn defineName(line: []const u8) ?[]const u8 {
    if (!mem.startsWith(u8, line, "define")) return null;
    if (line.len > 6 and isWord(line[6])) return null;
    var i: usize = 6;
    while (i < line.len) : (i += 1) {
        if (line[i] != '@') continue;
        var j = i + 1;
        while (j < line.len and isNameChar(line[j], true)) j += 1;
        if (j > i + 1 and j < line.len and line[j] == '(') return line[i + 1 .. j];
    }
    return null;
}

/// `@name` / `@"quoted name"` at `i` (line[i] == '@'): returns name and end offset.
fn refAt(s: []const u8, i: usize) ?struct { name: []const u8, end: usize } {
    if (i + 1 >= s.len) return null;
    if (isNameChar(s[i + 1], false)) {
        var j = i + 1;
        while (j < s.len and isNameChar(s[j], false)) j += 1;
        return .{ .name = s[i + 1 .. j], .end = j };
    }
    if (s[i + 1] == '"') {
        const close = mem.indexOfScalarPos(u8, s, i + 2, '"') orelse return null;
        if (close == i + 2) return null;
        return .{ .name = s[i + 1 .. close + 1], .end = close + 1 };
    }
    return null;
}

fn addRefs(gpa: Allocator, set: *std.StringHashMapUnmanaged(void), s: []const u8) !void {
    var i: usize = 0;
    while (i < s.len) {
        if (s[i] == '@') if (refAt(s, i)) |r| {
            try set.put(gpa, r.name, {});
            i = r.end;
            continue;
        };
        i += 1;
    }
}

pub const NameSet = std.StringHashMapUnmanaged(void);

/// Functions transitively referenced from @main (calls, function pointers, and globals such as vtables
/// referenced by reachable code). Conservative: any textual @ref counts as an edge. `a` should be an arena.
pub fn reachableFunctions(a: Allocator, ir: []const u8) !NameSet {
    var refs: std.StringHashMapUnmanaged(NameSet) = .empty;
    var cur: ?[]const u8 = null;
    var it = mem.splitScalar(u8, ir, '\n');
    while (it.next()) |line| {
        const code = stripComment(line);
        if (defineName(code)) |d| {
            cur = d;
            const g = try refs.getOrPut(a, d);
            if (!g.found_existing) g.value_ptr.* = .empty;
            continue;
        }
        if (cur) |c| {
            if (mem.startsWith(u8, line, "}")) cur = null else try addRefs(a, refs.getPtr(c).?, code);
            continue;
        }
        if (code.len > 0 and code[0] == '@') if (refAt(code, 0)) |r| {
            const eq = skipSpace(code, r.end);
            if (eq < code.len and code[eq] == '=') {
                const g = try refs.getOrPut(a, r.name);
                if (!g.found_existing) g.value_ptr.* = .empty;
                try addRefs(a, g.value_ptr, code[eq + 1 ..]);
            }
        };
    }
    var seen: NameSet = .empty;
    var todo: std.ArrayList([]const u8) = .empty;
    if (refs.contains("main")) try todo.append(a, "main");
    while (todo.pop()) |n| {
        if (seen.contains(n)) continue;
        try seen.put(a, n, {});
        if (refs.get(n)) |rs| {
            var ki = rs.keyIterator();
            while (ki.next()) |k| if (!seen.contains(k.*)) try todo.append(a, k.*);
        }
    }
    return seen;
}

/// Function-name filter for --skip-functions: comma-separated patterns, `^x` prefix, `x$` suffix,
/// `^x$` exact, otherwise substring.
pub const SkipFilter = struct {
    patterns: []const u8,
    pub fn matches(f: SkipFilter, name: []const u8) bool {
        var it = mem.splitScalar(u8, f.patterns, ',');
        while (it.next()) |raw| {
            if (raw.len == 0) continue;
            var p = raw;
            const pre = p[0] == '^';
            if (pre) p = p[1..];
            const suf = p.len > 0 and p[p.len - 1] == '$';
            if (suf) p = p[0 .. p.len - 1];
            const hit = if (pre and suf) mem.eql(u8, name, p) else if (pre) mem.startsWith(u8, name, p) else if (suf) mem.endsWith(u8, name, p) else mem.indexOf(u8, name, p) != null;
            if (hit) return true;
        }
        return false;
    }
};

pub const EnumOptions = struct {
    ops: []const Operator = &all_operators,
    skip: ?SkipFilter = null,
    /// Skip functions not reachable from @main (e.g. the unused stdlib prelude of every ZKotlin module).
    only_reachable: bool = false,
};

fn dbgRef(line: []const u8) ?[]const u8 {
    var from: usize = 0;
    while (mem.indexOfPos(u8, line, from, "!dbg")) |i| {
        from = i + 1;
        const j = skipSpace(line, i + 4);
        if (j == i + 4 or j >= line.len or line[j] != '!') continue;
        var k = j + 1;
        while (k < line.len and std.ascii.isDigit(line[k])) k += 1;
        if (k > j + 1) return line[j..k];
    }
    return null;
}

/// `!N = ... DILocation(line: L` -> (N, L)
fn diLocation(line: []const u8) ?struct { id: []const u8, line: []const u8 } {
    if (line.len < 2 or line[0] != '!') return null;
    var k: usize = 1;
    while (k < line.len and std.ascii.isDigit(line[k])) k += 1;
    if (k == 1) return null;
    const eq = skipSpace(line, k);
    if (eq >= line.len or line[eq] != '=') return null;
    const key = "DILocation(line:";
    const d = mem.lastIndexOf(u8, line[eq..], key) orelse return null;
    const s = skipSpace(line, eq + d + key.len);
    var e = s;
    while (e < line.len and std.ascii.isDigit(line[e])) e += 1;
    if (e == s) return null;
    return .{ .id = line[0..k], .line = line[s..e] };
}

/// All mutation sites in function bodies, in IR order. Slices point into `ir`; `a` should be an arena.
pub fn enumerateSites(a: Allocator, ir: []const u8, opts: EnumOptions) ![]Mutant {
    var reach: ?NameSet = if (opts.only_reachable) try reachableFunctions(a, ir) else null;
    _ = &reach;
    var diloc: std.StringHashMapUnmanaged([]const u8) = .empty;
    var it = mem.splitScalar(u8, ir, '\n');
    while (it.next()) |l| if (diLocation(l)) |d| try diloc.put(a, d.id, d.line);
    var out: std.ArrayList(Mutant) = .empty;
    var fn_name: ?[]const u8 = null;
    var prev_code: []const u8 = "";
    var n: usize = 0;
    it = mem.splitScalar(u8, ir, '\n');
    while (it.next()) |line| : (n += 1) {
        if (defineName(line)) |d| {
            fn_name = d;
            prev_code = "";
            continue;
        }
        if (mem.startsWith(u8, line, "}")) {
            fn_name = null;
            prev_code = "";
            continue;
        }
        const f = fn_name orelse continue;
        if (opts.skip) |s| if (s.matches(f)) continue;
        if (reach) |r| if (!r.contains(f)) continue;
        const code = stripComment(line);
        defer prev_code = code;
        var loc: []const u8 = "";
        if (dbgRef(line)) |ref| if (diloc.get(ref)) |ln| {
            loc = try std.fmt.allocPrint(a, "line {s}", .{ln});
        };
        for (opts.ops) |op| {
            var sites: std.ArrayList(Site) = .empty;
            try op.collect(a, .{ .code = code, .function = f, .prev_code = prev_code, .line = n + 1 }, &sites);
            for (sites.items) |site| {
                try out.append(a, .{ .id = out.items.len, .op = op, .line = n + 1, .start = site.start, .end = site.end, .function = f, .original = site.original, .replacement = site.replacement, .loc = loc, .insert_before = site.insert_before });
            }
        }
    }
    return out.toOwnedSlice(a);
}

/// A copy of `ir` with mutant `m` applied (exactly one textual site).
pub fn apply(a: Allocator, ir: []const u8, m: Mutant) ![]u8 {
    var line_start: usize = 0;
    var n: usize = 1;
    while (n < m.line) : (n += 1) {
        line_start = (mem.indexOfScalarPos(u8, ir, line_start, '\n') orelse return error.SiteNotFound) + 1;
    }
    const line_end = mem.indexOfScalarPos(u8, ir, line_start, '\n') orelse ir.len;
    const code = stripComment(ir[line_start..line_end]);
    if (m.end > code.len or m.start > m.end) return error.SiteNotFound;
    if (!mem.eql(u8, code[m.start..m.end], m.original)) return error.SiteNotFound;
    const mid = try mem.concat(a, u8, &.{ ir[0 .. line_start + m.start], m.replacement, ir[line_start + m.end ..] });
    if (m.insert_before.len == 0) return mid;
    return mem.concat(a, u8, &.{ mid[0..line_start], m.insert_before, "\n", mid[line_start..] });
}

// ---------------------------------------------------------------- runner

pub const Status = enum { caught, survived, timeout, invalid };

pub const Result = struct { mutant: Mutant, status: Status, detail: []const u8 = "" };

/// Observable behaviour of one run: stdout and exit code (negative signal number if killed).
pub const Outcome = struct { stdout: []const u8, exit: i32 };

pub const RunOutcome = union(enum) { ok: Outcome, timeout, invalid: []const u8 };

pub const Ctx = struct {
    io: Io,
    llvm_as: []const u8,
    lli: []const u8,
    opt: []const u8,

    /// Tool lookup: $ZPIT_LLVM_AS / $ZPIT_LLI / $ZPIT_OPT, else next to `mise which opt` (the repo's pinned LLVM),
    /// else PATH.
    pub fn init(a: Allocator, io: Io, env: ?*const std.process.Environ.Map) !Ctx {
        return .{
            .io = io,
            .llvm_as = try findTool(a, io, env, "llvm-as", "ZPIT_LLVM_AS"),
            .lli = try findTool(a, io, env, "lli", "ZPIT_LLI"),
            .opt = try findTool(a, io, env, "opt", "ZPIT_OPT"),
        };
    }
};

/// New-pass-manager pipeline used by `--post-opt` (models a lightly optimized shipping module).
pub const post_opt_pipeline: []const u8 = "default<O1>";

/// Run LLVM `opt` on [src_ll] and write the result to [dst_ll].
pub fn optimizeIr(a: Allocator, ctx: Ctx, src_ll: []const u8, dst_ll: []const u8) !void {
    const r = try std.process.run(a, ctx.io, .{ .argv = &.{ ctx.opt, "-S", "-passes", post_opt_pipeline, src_ll, "-o", dst_ll } });
    if (!r.term.success()) return error.OptimizeFailed;
}

fn findTool(a: Allocator, io: Io, env: ?*const std.process.Environ.Map, name: []const u8, key: []const u8) ![]const u8 {
    if (env) |e| if (e.get(key)) |v| if (v.len > 0) return a.dupe(u8, v);
    const r = std.process.run(a, io, .{ .argv = &.{ "mise", "which", "opt" } }) catch return name;
    const opt = mem.trim(u8, r.stdout, " \r\n");
    if (opt.len > 0 and r.term.success()) {
        const d1 = std.fs.path.dirname(opt) orelse "";
        const d2 = try std.fs.path.join(a, &.{ std.fs.path.dirname(d1) orelse "", "bin" });
        for ([_][]const u8{ d1, d2 }) |d| {
            const p = try std.fs.path.join(a, &.{ d, name });
            Io.Dir.cwd().access(io, p, .{ .execute = true }) catch continue;
            return p;
        }
    }
    return name;
}

fn exitCode(t: std.process.Child.Term) i32 {
    return switch (t) {
        .exited => |c| c,
        .signal => |s| -@as(i32, @intCast(@intFromEnum(s))),
        else => -1000,
    };
}

/// llvm-as parses and runs the verifier. Returns null if valid, else its stderr.
pub fn verify(a: Allocator, ctx: Ctx, path: []const u8) !?[]const u8 {
    const r = try std.process.run(a, ctx.io, .{ .argv = &.{ ctx.llvm_as, path, "-o", "/dev/null" } });
    if (r.term.success()) return null;
    const e = mem.trim(u8, r.stderr, " \r\n");
    return if (e.len > 0) e else "verifier failed";
}

/// Cap on captured stdout/stderr per run.
pub const output_limit = 64 << 20;

fn runTimed(a: Allocator, io: Io, argv: []const []const u8, timeout_ms: i64) !RunOutcome {
    const r = std.process.run(a, io, .{
        .argv = argv,
        .timeout = .{ .duration = .{ .raw = .fromMilliseconds(timeout_ms), .clock = .awake } },
        .stdout_limit = .limited(output_limit),
        .stderr_limit = .limited(output_limit),
    }) catch |e| switch (e) {
        // A runaway mutant that floods output is treated like one that hangs (it would hit the timeout).
        error.Timeout, error.StreamTooLong => return .timeout,
        else => return e,
    };
    return .{ .ok = .{ .stdout = r.stdout, .exit = exitCode(r.term) } };
}

pub const Harness = union(enum) {
    /// Run a standalone IR module with `lli`.
    lli: struct { timeout_ms: i64 = 10_000 },
    /// Link a ZKotlin-emitted module with the runtime + GC via clang (as the driver does) and run it.
    link: struct {
        runtime: []const u8,
        gc_dir: []const u8,
        gc: []const u8 = "perceus",
        cc: []const u8 = "/usr/bin/clang",
        cflags: []const u8 = "-O1",
        timeout_ms: i64 = 30_000,
        /// Precompiled runtime object; when set, the link step does not recompile [runtime].
        runtime_obj: ?[]const u8 = null,
        /// Precompiled GC object; when set, the link step does not recompile `gc.c`.
        gc_obj: ?[]const u8 = null,
    },

    pub fn run(h: Harness, a: Allocator, ctx: Ctx, ll: []const u8, workdir: []const u8) !RunOutcome {
        switch (h) {
            .lli => |l| return runTimed(a, ctx.io, &.{ ctx.lli, ll }, l.timeout_ms),
            .link => |l| {
                const exe = try std.fs.path.join(a, &.{ workdir, "a.out" });
                var argv: std.ArrayList([]const u8) = .empty;
                try argv.append(a, l.cc);
                var fl = mem.tokenizeScalar(u8, l.cflags, ' ');
                while (fl.next()) |f| try argv.append(a, f);
                const runtime_in = l.runtime_obj orelse l.runtime;
                const gc_in = l.gc_obj orelse try std.fs.path.join(a, &.{ l.gc_dir, l.gc, "gc.c" });
                try argv.appendSlice(a, &.{ "-DRT_PLAIN_MALLOC", "-Wno-override-module", "-I", l.gc_dir, ll, runtime_in, gc_in, "-o", exe });
                const r = try std.process.run(a, ctx.io, .{ .argv = argv.items });
                if (!r.term.success()) return .{ .invalid = r.stderr[r.stderr.len -| 500..] };
                return runTimed(a, ctx.io, &.{exe}, l.timeout_ms);
            },
        }
    }
};

/// Scratch directories for mutant runs (no libc `getenv`; `/tmp` is writable on the CI images and macOS).
pub const scratch_dir: []const u8 = "/tmp";

fn makeTempDir(a: Allocator, io: Io, prefix: []const u8) ![]const u8 {
    var rnd: [8]u8 = undefined;
    io.random(&rnd);
    const p = try std.fmt.allocPrint(a, "{s}/{s}{x}", .{ scratch_dir, prefix, rnd });
    try Io.Dir.cwd().createDirPath(io, p);
    return p;
}

pub fn runMutant(a: Allocator, ctx: Ctx, ir: []const u8, m: Mutant, h: Harness, expected: Outcome) !Result {
    const wd = try makeTempDir(a, ctx.io, "zpit-");
    defer Io.Dir.cwd().deleteTree(ctx.io, wd) catch {};
    const mutated = apply(a, ir, m) catch return .{ .mutant = m, .status = .invalid, .detail = "site not found" };
    const path = try std.fs.path.join(a, &.{ wd, "m.ll" });
    try Io.Dir.cwd().writeFile(ctx.io, .{ .sub_path = path, .data = mutated });
    if (try verify(a, ctx, path)) |err| {
        const first = err[0 .. mem.indexOfScalar(u8, err, '\n') orelse err.len];
        return .{ .mutant = m, .status = .invalid, .detail = first };
    }
    switch (try h.run(a, ctx, path, wd)) {
        .timeout => return .{ .mutant = m, .status = .timeout },
        .invalid => |e| return .{ .mutant = m, .status = .invalid, .detail = e },
        .ok => |got| {
            if (got.exit != expected.exit)
                return .{ .mutant = m, .status = .caught, .detail = try std.fmt.allocPrint(a, "exit {d} (expected {d})", .{ got.exit, expected.exit }) };
            if (!mem.eql(u8, got.stdout, expected.stdout)) return .{ .mutant = m, .status = .caught, .detail = "output differs" };
            return .{ .mutant = m, .status = .survived };
        },
    }
}

pub const Counts = struct { caught: usize = 0, survived: usize = 0, timeout: usize = 0, invalid: usize = 0 };

pub const Report = struct {
    input: []const u8,
    baseline: Outcome,
    counts: Counts,
    score: ?f64,
    results: []Result,
};

pub const AnalyzeOptions = struct {
    enum_opts: EnumOptions = .{},
    jobs: usize = 1,
    /// Mutate IR after `opt` with [post_opt_pipeline], modelling what a linked binary ships.
    post_opt: bool = false,
};

pub const AnalyzeError = struct { invalid_input: []const u8 = "" };

/// Verify the input, record the baseline, run every mutant. Returns error.InvalidInput (details in
/// `diag.invalid_input`) for bad IR. `a` should be an arena; worker threads use their own arenas.
fn compileToObj(a: Allocator, ctx: Ctx, cc: []const u8, cflags: []const u8, gc_dir: []const u8, src: []const u8, dst: []const u8) !void {
    var argv: std.ArrayList([]const u8) = .empty;
    try argv.append(a, cc);
    var fl = mem.tokenizeScalar(u8, cflags, ' ');
    while (fl.next()) |f| try argv.append(a, f);
    try argv.appendSlice(a, &.{ "-DRT_PLAIN_MALLOC", "-Wno-override-module", "-I", gc_dir, "-c", src, "-o", dst });
    const r = try std.process.run(a, ctx.io, .{ .argv = argv.items });
    if (!r.term.success()) return error.CacheCompileFailed;
}

fn prepareHarness(a: Allocator, ctx: Ctx, h: Harness, cache_dir: []const u8) !Harness {
    switch (h) {
        .lli => return h,
        .link => |l| {
            if (l.runtime_obj != null and l.gc_obj != null) return h;
            try Io.Dir.cwd().createDirPath(ctx.io, cache_dir);
            const rt_o = try std.fs.path.join(a, &.{ cache_dir, "runtime.o" });
            const gc_c = try std.fs.path.join(a, &.{ l.gc_dir, l.gc, "gc.c" });
            const gc_o = try std.fs.path.join(a, &.{ cache_dir, "gc.o" });
            try compileToObj(a, ctx, l.cc, l.cflags, l.gc_dir, l.runtime, rt_o);
            try compileToObj(a, ctx, l.cc, l.cflags, l.gc_dir, gc_c, gc_o);
            var prepared = l;
            prepared.runtime_obj = rt_o;
            prepared.gc_obj = gc_o;
            return .{ .link = prepared };
        },
    }
}

pub fn analyze(a: Allocator, ctx: Ctx, ll: []const u8, h: Harness, opts: AnalyzeOptions, diag: ?*AnalyzeError) !Report {
    var work_ll = ll;
    var opt_dir: ?[]const u8 = null;
    if (opts.post_opt) {
        const d = try makeTempDir(a, ctx.io, "zpit-opt-");
        opt_dir = d;
        const out_ll = try std.fs.path.join(a, &.{ d, "opt.ll" });
        optimizeIr(a, ctx, ll, out_ll) catch |e| {
            if (diag) |g| g.invalid_input = "opt failed";
            return e;
        };
        work_ll = out_ll;
    }
    defer if (opt_dir) |d| Io.Dir.cwd().deleteTree(ctx.io, d) catch {};
    if (try verify(a, ctx, work_ll)) |err| {
        if (diag) |g| g.invalid_input = err;
        return error.InvalidInput;
    }
    const ir = try Io.Dir.cwd().readFileAlloc(ctx.io, work_ll, a, .unlimited);
    const cache_dir = try makeTempDir(a, ctx.io, "zpit-cache-");
    defer Io.Dir.cwd().deleteTree(ctx.io, cache_dir) catch {};
    const prepared = try prepareHarness(a, ctx, h, cache_dir);
    const expected = blk: {
        const wd = try makeTempDir(a, ctx.io, "zpit-base-");
        defer Io.Dir.cwd().deleteTree(ctx.io, wd) catch {};
        break :blk switch (try prepared.run(a, ctx, work_ll, wd)) {
            .ok => |o| o,
            else => return error.BaselineFailed,
        };
    };
    const mutants = try enumerateSites(a, ir, opts.enum_opts);
    const results = try a.alloc(Result, mutants.len);
    if (opts.jobs <= 1 or mutants.len <= 1) {
        // One scratch arena per mutant: a mutant's output can be large; only the detail string is kept.
        var scratch = std.heap.ArenaAllocator.init(std.heap.page_allocator);
        defer scratch.deinit();
        for (mutants, 0..) |m, i| {
            _ = scratch.reset(.retain_capacity);
            const r = try runMutant(scratch.allocator(), ctx, ir, m, prepared, expected);
            results[i] = .{ .mutant = r.mutant, .status = r.status, .detail = try a.dupe(u8, r.detail) };
        }
    } else {
        var next = std.atomic.Value(usize).init(0);
        var failed = std.atomic.Value(bool).init(false);
        const W = struct {
            fn work(ctx_: Ctx, arena: *std.heap.ArenaAllocator, ir_: []const u8, ms: []const Mutant, rs: []Result, h_: Harness, exp: Outcome, nx: *std.atomic.Value(usize), fl: *std.atomic.Value(bool)) void {
                while (true) {
                    const i = nx.fetchAdd(1, .monotonic);
                    if (i >= ms.len) return;
                    rs[i] = runMutant(arena.allocator(), ctx_, ir_, ms[i], h_, exp) catch {
                        fl.store(true, .monotonic);
                        return;
                    };
                }
            }
        };
        const n = @min(opts.jobs, mutants.len);
        const threads = try a.alloc(std.Thread, n);
        const arenas = try a.alloc(std.heap.ArenaAllocator, n);
        for (arenas) |*ar| ar.* = .init(std.heap.page_allocator);
        defer for (arenas) |*ar| ar.deinit();
        for (threads, arenas) |*t, *ar| t.* = try std.Thread.spawn(.{}, W.work, .{ ctx, ar, ir, mutants, results, prepared, expected, &next, &failed });
        for (threads) |t| t.join();
        if (failed.load(.monotonic)) return error.WorkerFailed;
        for (results) |*r| r.detail = try a.dupe(u8, r.detail);
    }
    var c: Counts = .{};
    for (results) |r| switch (r.status) {
        .caught => c.caught += 1,
        .survived => c.survived += 1,
        .timeout => c.timeout += 1,
        .invalid => c.invalid += 1,
    };
    const scored = c.caught + c.survived + c.timeout;
    const score: ?f64 = if (scored == 0) null else @as(f64, @floatFromInt(c.caught + c.timeout)) / @as(f64, @floatFromInt(scored));
    return .{ .input = ll, .baseline = expected, .counts = c, .score = score, .results = results };
}

// ---------------------------------------------------------------- reports

pub fn textReport(a: Allocator, rep: Report) ![]u8 {
    var w: Io.Writer.Allocating = .init(a);
    const o = &w.writer;
    const c = rep.counts;
    try o.print("zpit {s}: {d} mutants, caught {d}, survived {d}, timeout {d}, invalid {d}, score ", .{ rep.input, rep.results.len, c.caught, c.survived, c.timeout, c.invalid });
    if (rep.score) |s| try o.print("{d}%", .{@as(i64, @intFromFloat(@round(s * 100)))}) else try o.writeAll("n/a");
    for (rep.results) |r| {
        if (r.status == .caught) continue;
        const m = r.mutant;
        var st: [8]u8 = @splat(' ');
        const name = @tagName(r.status);
        for (name, 0..) |ch, i| st[i] = std.ascii.toUpper(ch);
        var line: Io.Writer.Allocating = .init(a);
        try line.writer.print("  {s} #{d} {s} @{s}:{d} '{s}' -> '{s}' {s} {s}", .{ &st, m.id, m.op.name, m.function, m.line, m.original, m.replacement, m.loc, r.detail });
        try o.print("\n{s}", .{mem.trimEnd(u8, line.written(), " \t\r\n")});
    }
    return w.toOwnedSlice();
}

const JsonMutant = struct { id: usize, op: []const u8, line: usize, function: []const u8, original: []const u8, replacement: []const u8, loc: []const u8, status: Status, detail: []const u8 };
const JsonReport = struct {
    input: []const u8,
    baseline: struct { stdout: []const u8, exit: i32 },
    counts: Counts,
    score: ?f64,
    mutants: []JsonMutant,
};

pub fn jsonReport(a: Allocator, rep: Report) ![]u8 {
    const ms = try a.alloc(JsonMutant, rep.results.len);
    for (rep.results, ms) |r, *j| {
        const m = r.mutant;
        j.* = .{ .id = m.id, .op = m.op.name, .line = m.line, .function = m.function, .original = m.original, .replacement = m.replacement, .loc = m.loc, .status = r.status, .detail = r.detail };
    }
    return std.json.Stringify.valueAlloc(a, JsonReport{ .input = rep.input, .baseline = .{ .stdout = rep.baseline.stdout, .exit = rep.baseline.exit }, .counts = rep.counts, .score = rep.score, .mutants = ms }, .{ .whitespace = .indent_2 });
}


// ---------------------------------------------------------------- suite (PIT-style multi-test runner)

pub const SuiteInput = struct {
    path: []const u8,
    harness: Harness,
};

fn mutantKey(a: Allocator, m: Mutant) ![]u8 {
    return std.fmt.allocPrint(a, "{s}\x00{s}\x00{s}\x00{s}\x00{s}", .{ m.op.name, m.function, m.original, m.replacement, m.insert_before });
}

const PreparedTest = struct {
    path: []const u8,
    ir: []const u8,
    work_ll: []const u8,
    harness: Harness,
    baseline: Outcome,
    mutants: []Mutant,
};

/// Run a suite of modules as PIT does: a mutant of a function that appears in several tests
/// is killed by the first test that notices it. Tests that have already killed a mutant of
/// the same function are tried first (test prioritisation).
pub fn analyzeSuite(a: Allocator, ctx: Ctx, tests: []const SuiteInput, opts: AnalyzeOptions, diag: ?*AnalyzeError) !Report {
    if (tests.len == 0) return error.EmptySuite;
    const cache_dir = try makeTempDir(a, ctx.io, "zpit-suite-");
    defer Io.Dir.cwd().deleteTree(ctx.io, cache_dir) catch {};

    var prepared_tests: std.ArrayList(PreparedTest) = .empty;
    var names: std.ArrayList([]const u8) = .empty;
    for (tests, 0..) |t, ti| {
        var work_ll = t.path;
        if (opts.post_opt) {
            const out_ll = try std.fmt.allocPrint(a, "{s}/t{d}.opt.ll", .{ cache_dir, ti });
            optimizeIr(a, ctx, t.path, out_ll) catch |e| {
                if (diag) |g| g.invalid_input = "opt failed";
                return e;
            };
            work_ll = out_ll;
        }
        if (try verify(a, ctx, work_ll)) |err| {
            if (diag) |g| g.invalid_input = err;
            return error.InvalidInput;
        }
        const ir = try Io.Dir.cwd().readFileAlloc(ctx.io, work_ll, a, .unlimited);
        const h = try prepareHarness(a, ctx, t.harness, try std.fmt.allocPrint(a, "{s}/c{d}", .{ cache_dir, ti }));
        const expected = blk: {
            const wd = try makeTempDir(a, ctx.io, "zpit-sbase-");
            defer Io.Dir.cwd().deleteTree(ctx.io, wd) catch {};
            break :blk switch (try h.run(a, ctx, work_ll, wd)) {
                .ok => |o| o,
                else => return error.BaselineFailed,
            };
        };
        try prepared_tests.append(a, .{
            .path = t.path,
            .ir = ir,
            .work_ll = work_ll,
            .harness = h,
            .baseline = expected,
            .mutants = try enumerateSites(a, ir, opts.enum_opts),
        });
        try names.append(a, t.path);
    }

    const SiteRef = struct { test_i: usize, mutant: Mutant };
    const Group = struct { key: []const u8, items: std.ArrayList(SiteRef) };
    var groups: std.ArrayList(Group) = .empty;
    var index: std.StringHashMapUnmanaged(usize) = .empty;
    for (prepared_tests.items, 0..) |pt, ti| {
        for (pt.mutants) |m| {
            const key = try mutantKey(a, m);
            if (index.get(key)) |gi| {
                try groups.items[gi].items.append(a, .{ .test_i = ti, .mutant = m });
            } else {
                var items: std.ArrayList(SiteRef) = .empty;
                try items.append(a, .{ .test_i = ti, .mutant = m });
                try index.put(a, key, groups.items.len);
                try groups.append(a, .{ .key = key, .items = items });
            }
        }
    }

    // function name -> test indices that have already killed a mutant of that function, in order
    var killers: std.StringHashMapUnmanaged(std.ArrayList(usize)) = .empty;
    var results: std.ArrayList(Result) = .empty;
    var scratch = std.heap.ArenaAllocator.init(std.heap.page_allocator);
    defer scratch.deinit();

    for (groups.items) |g| {
        const fn_name = g.items.items[0].mutant.function;
        var order: std.ArrayList(usize) = .empty;
        if (killers.get(fn_name)) |prev| {
            for (prev.items) |ti| {
                for (g.items.items) |it| {
                    if (it.test_i == ti) {
                        try order.append(a, ti);
                        break;
                    }
                }
            }
        }
        for (g.items.items) |it| {
            var seen = false;
            for (order.items) |ti| {
                if (ti == it.test_i) {
                    seen = true;
                    break;
                }
            }
            if (!seen) try order.append(a, it.test_i);
        }

        var best: Result = .{ .mutant = g.items.items[0].mutant, .status = .invalid, .detail = "no test reached this site" };
        var decided = false;
        for (order.items) |ti| {
            var inst: ?Mutant = null;
            for (g.items.items) |it| {
                if (it.test_i == ti) {
                    inst = it.mutant;
                    break;
                }
            }
            const m = inst orelse continue;
            _ = scratch.reset(.retain_capacity);
            const pt = prepared_tests.items[ti];
            const r = try runMutant(scratch.allocator(), ctx, pt.ir, m, pt.harness, pt.baseline);
            const detail = try a.dupe(u8, r.detail);
            if (r.status == .invalid) {
                if (!decided) best = .{ .mutant = m, .status = .invalid, .detail = detail };
                continue;
            }
            decided = true;
            if (r.status == .caught or r.status == .timeout) {
                const msg = try std.fmt.allocPrint(a, "{s} by {s}{s}{s}", .{ @tagName(r.status), pt.path, if (detail.len > 0) ": " else "", detail });
                best = .{ .mutant = m, .status = r.status, .detail = msg };
                const gop = try killers.getOrPut(a, fn_name);
                if (!gop.found_existing) gop.value_ptr.* = .empty;
                var already = false;
                for (gop.value_ptr.items) |x| {
                    if (x == ti) {
                        already = true;
                        break;
                    }
                }
                if (!already) try gop.value_ptr.append(a, ti);
                break;
            }
            best = .{ .mutant = m, .status = .survived, .detail = detail };
        }
        try results.append(a, best);
    }

    var c: Counts = .{};
    for (results.items) |r| switch (r.status) {
        .caught => c.caught += 1,
        .survived => c.survived += 1,
        .timeout => c.timeout += 1,
        .invalid => c.invalid += 1,
    };
    const scored = c.caught + c.survived + c.timeout;
    const score: ?f64 = if (scored == 0) null else @as(f64, @floatFromInt(c.caught + c.timeout)) / @as(f64, @floatFromInt(scored));
    const input = try mem.join(a, ",", names.items);
    return .{ .input = input, .baseline = prepared_tests.items[0].baseline, .counts = c, .score = score, .results = try results.toOwnedSlice(a) };
}
