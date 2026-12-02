#!/usr/bin/env python3
"""kxbindgen (prototype): one C header -> a Kotlin file of `external fun` declarations for ZKotlin FFI.

Usage: kxbindgen.py <header.h> -o <out.kt> [--link <arg>]... [--cc clang] [--kn | --combined]
                    [--strings] [--structs] [--callbacks] [-- <extra clang args>]
       kxbindgen.py --extract-zk|--extract-kn <file.kt>

The header is parsed by clang itself (`-Xclang -ast-dump=json -fsyntax-only`), so there is no hand-written C
parser and no new dependency. Only declarations from <header.h> are bound (not from its #includes).
Emitted: functions with C-scalar/pointer signatures, enum constants and integer #define macros as `const val`.
Unsupported declarations (struct by value, varargs, function pointers, ...) are listed as comments.
The link arguments are written to the file header (`// kx-link:`) for `zkotlinc --link`.

`--kn` is stock Kotlin/Native (`@SymbolName`, `COpaquePointer`, opt-in imports). The default ZKotlin text
does not change in that mode. `--combined` writes one file: every ZKotlin line prefixed with `//@zk `
(empty lines as `//@zk`) and the Kotlin/Native text between `// kx:kn-begin` and `// kx:kn-end`.
`--extract-zk` / `--extract-kn` print one half of such a file to stdout.

Opt-in features (off by default, so existing output is unchanged):
- `--strings`: a `const char *` parameter is a Kotlin `String` (UTF-8, NUL-terminated, borrowed for the call)
  and a `const char *` result is `String?` (copied; C keeps its memory). `char *` stays a pointer.
- `--structs`: each struct in the header becomes a view class over a pointer, with field get/set, nested
  structs as views into the parent, and fixed arrays with a checked index. Structs by value go through a
  generated C shim (`<out>.shim.c`), so clang does the C ABI. The view's `free()` releases what `alloc_<S>()`
  or a by-value result allocated.
- `--callbacks`: a C function-pointer parameter with scalar/pointer types becomes a Kotlin function type.
  The lambda may capture; it is valid only while the C call runs (synchronous callbacks).

The Kotlin port (compiler/tools/kxbindgen.kt) matches this output. Both walk the AST once and call a
BindingBackend: ZKotlinBackend and KnBackend only override pointer type, function declaration, file
imports, and how strings cross. Everything else (file header, link and shim hints, const val, type walk,
struct views, callback trampolines, C shim) lives on the base class, so both targets get each feature.

Three fixes are shared with that port: a leading minus on a probed constant is kept, a return type is
followed through typedefs, and function and constant names that are Kotlin keywords are back-quoted
(parameter names already were).
"""
import json, os, re, subprocess, sys

INT_MIN = -2**31
INT_LIMIT = 2**31  # exclusive upper bound of a Kotlin Int
TYPEDEF_CHAIN_MAX = 16
PROBE_PREFIX = "__kx_"
TOOL_NAME = "compiler/tools/kxbindgen.py"
# Combined-mode markers. Must match compiler/tools/kxbindgen.kt and the zkotlinc stripper.
ZK_LINE_PREFIX = "//@zk "
ZK_EMPTY_LINE = "//@zk"
KN_BEGIN = "// kx:kn-begin"
KN_END = "// kx:kn-end"
SHIM_SUFFIX = ".shim.c"
KT_SUFFIX = ".kt"
FN_PTR_MARK = "(*)"
# Struct field names that would clash with the view's own members.
VIEW_MEMBERS = {"ptr", "free"}

SCALARS = {
    "int": "Int", "signed int": "Int", "int32_t": "Int", "long long": "Long", "int64_t": "Long", "long": "Long",
    "unsigned int": "UInt", "uint32_t": "UInt", "unsigned long long": "ULong", "uint64_t": "ULong", "unsigned long": "ULong",
    "size_t": "ULong", "ssize_t": "Long", "intptr_t": "Long", "uintptr_t": "ULong",
    "signed char": "Byte", "int8_t": "Byte", "char": "Byte",
    "_Bool": "Boolean", "bool": "Boolean", "float": "Float", "double": "Double", "void": "Unit",
}
KEYWORDS = {"as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is",
            "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "val", "var", "when", "while"}

def clean(t):
    t = re.sub(r"\b(const|volatile|restrict|__restrict)\b", "", t).strip()
    return re.sub(r"\s+", " ", t)

def squash(t): return re.sub(r"\s+", " ", t).strip()

def ident(n): return f"`{n}`" if n in KEYWORDS else n

def is_const_char_ptr(raw):
    t = squash(raw)
    return t in ("const char *", "char const *")

def drop_cr(line):
    """A CRLF combined file keeps `\\r` on the marker line."""
    return line[:-1] if line.endswith("\r") else line

class Arg:
    """One parameter or result: kind is plain, str, struct or cb."""
    def __init__(self, kind, kt=None, struct=None, cb_ret=None, cb_args=None, c_type=None, name=None):
        self.kind, self.kt, self.struct, self.cb_ret, self.cb_args = kind, kt, struct, cb_ret, cb_args or []
        self.c_type, self.name = c_type, name

class StructInfo:
    def __init__(self, name, c_type):
        self.name, self.c_type, self.fields = name, c_type, []

class Field:
    """kind: plain (kt), struct (nested view), array (kt element, count)."""
    def __init__(self, name, kind, kt=None, struct=None, count=0, c_elem=None):
        self.name, self.kind, self.kt, self.struct, self.count, self.c_elem = name, kind, kt, struct, count, c_elem

class BindingBackend:
    """Contract every target implements. The driver walks the AST and calls these methods."""

    def pointer_type(self): raise NotImplementedError
    def fun_decl(self, c_name, params, ret): raise NotImplementedError
    def imports(self): raise NotImplementedError
    # How a String crosses: the raw parameter / result type of the C symbol, whether a Kotlin wrapper must
    # convert, and the conversion text.
    def string_param_raw(self): raise NotImplementedError
    def string_ret_raw(self): raise NotImplementedError
    def strings_need_wrapper(self): raise NotImplementedError
    def string_arg(self, name): raise NotImplementedError
    def string_ret(self, expr): raise NotImplementedError
    def arg_scope_begin(self): raise NotImplementedError
    def arg_scope_end(self): raise NotImplementedError
    def feature_imports(self): raise NotImplementedError

    def map_type(self, t):
        if not t: return None
        if t.endswith("*") and "(" not in t: return self.pointer_type()
        return SCALARS.get(t)

    def link_hint(self, links):
        return "// kx-link: " + " ".join(links) if links else "// kx-link:"

    def file_header_lines(self, tool_name, header_base, links, shim_base, features):
        lines = [f"// Generated by {tool_name} from {header_base}. Do not edit.", self.link_hint(links)]
        if shim_base: lines.append(f"// kx-shim: {shim_base}")
        extra = self.imports()
        if extra: lines.extend(extra.splitlines())
        if features:
            fi = self.feature_imports()
            if fi: lines.extend(fi.splitlines())
        return lines

    def const_decl(self, name, v):
        return f"const val {ident(name)}: Int = {v}" if INT_MIN <= v < INT_LIMIT else f"const val {ident(name)}: Long = {v}L"

    # Wording is fixed, including "CPointer", so --kn output stays byte-identical.
    def skipped_struct(self, name):
        return f"struct {name}: structs are opaque (pass as CPointer)"

    def fn_type(self, ret, args):
        return "(" + ", ".join(args) + ") -> " + ret

    # --- structs ---
    def struct_view(self, s):
        """Raw accessor externs, the view class, its allocator and array sizes (Kotlin lines)."""
        p = self.pointer_type()
        out = [self.fun_decl(f"kx_{s.name}_alloc", "", p), self.fun_decl(f"kx_{s.name}_free", f"p: {p}", "Unit")]
        for f in s.fields:
            if f.kind == "plain":
                out.append(self.fun_decl(f"kx_{s.name}_get_{f.name}", f"p: {p}", f.kt))
                out.append(self.fun_decl(f"kx_{s.name}_set_{f.name}", f"p: {p}, value: {f.kt}", "Unit"))
            elif f.kind == "struct":
                out.append(self.fun_decl(f"kx_{s.name}_addr_{f.name}", f"p: {p}", p))
            else:
                out.append(self.fun_decl(f"kx_{s.name}_at_{f.name}", f"p: {p}, index: Int", f.kt))
                out.append(self.fun_decl(f"kx_{s.name}_put_{f.name}", f"p: {p}, index: Int, value: {f.kt}", "Unit"))
        out.append(f"class {ident(s.name)}(val ptr: {p}) {{")
        for f in s.fields:
            fid = ident(f.name)
            if f.kind == "plain":
                out.append(f"    var {fid}: {f.kt}")
                out.append(f"        get() = kx_{s.name}_get_{f.name}(ptr)")
                out.append(f"        set(value) {{ kx_{s.name}_set_{f.name}(ptr, value) }}")
            elif f.kind == "struct":
                out.append(f"    val {fid}: {ident(f.struct)}")
                out.append(f"        get() = {ident(f.struct)}(kx_{s.name}_addr_{f.name}(ptr))")
            else:
                size = f"{s.name}_{f.name}_SIZE"
                check = f'        if (index < 0 || index >= {size}) throw IndexOutOfBoundsException("{s.name}.{f.name}[" + index + "]")'
                out.append(f"    fun get_{f.name}(index: Int): {f.kt} {{")
                out.append(check)
                out.append(f"        return kx_{s.name}_at_{f.name}(ptr, index)")
                out.append("    }")
                out.append(f"    fun set_{f.name}(index: Int, value: {f.kt}) {{")
                out.append(check)
                out.append(f"        kx_{s.name}_put_{f.name}(ptr, index, value)")
                out.append("    }")
        out.append(f"    fun free() {{ kx_{s.name}_free(ptr) }}")
        out.append("}")
        out.append(f"fun alloc_{s.name}(): {ident(s.name)} = {ident(s.name)}(kx_{s.name}_alloc())")
        for f in s.fields:
            if f.kind == "array": out.append(f"const val {s.name}_{f.name}_SIZE: Int = {f.count}")
        return out

    def struct_shim(self, s):
        c = s.c_type
        out = [f"void *kx_{s.name}_alloc(void) {{ return calloc(1, sizeof({c})); }}",
               f"void kx_{s.name}_free(void *p) {{ free(p); }}"]
        for f in s.fields:
            if f.kind == "plain":
                out.append(f"{f.c_elem} kx_{s.name}_get_{f.name}(const void *p) {{ return ((const {c} *)p)->{f.name}; }}")
                out.append(f"void kx_{s.name}_set_{f.name}(void *p, {f.c_elem} value) {{ (({c} *)p)->{f.name} = value; }}")
            elif f.kind == "struct":
                out.append(f"void *kx_{s.name}_addr_{f.name}(void *p) {{ return &(({c} *)p)->{f.name}; }}")
            else:
                out.append(f"{f.c_elem} kx_{s.name}_at_{f.name}(const void *p, int index) {{ return ((const {c} *)p)->{f.name}[index]; }}")
                out.append(f"void kx_{s.name}_put_{f.name}(void *p, int index, {f.c_elem} value) {{ (({c} *)p)->{f.name}[index] = value; }}")
        return out

    # --- functions that need a wrapper (structs by value, callbacks, strings on --kn) ---
    def raw_type(self, a):
        if a.kind == "plain": return a.kt
        if a.kind == "str": return self.string_param_raw()
        return self.pointer_type()

    def kotlin_type(self, a):
        if a.kind == "plain": return a.kt
        if a.kind == "str": return "String"
        if a.kind == "struct": return ident(a.struct)
        return self.fn_type(a.cb_ret, a.cb_args)

    def wrapper(self, fn, args, ret):
        """Callback slots and trampolines, the raw shim extern, and the Kotlin wrapper (Kotlin lines)."""
        out = []
        for i, a in enumerate(args):
            if a.kind != "cb": continue
            slot, tramp = f"kx_slot_{fn}_{i}", f"kx_tramp_{fn}_{i}"
            ps = ", ".join(f"p{k}: {t}" for k, t in enumerate(a.cb_args))
            call = f"{slot}!!(" + ", ".join(f"p{k}" for k in range(len(a.cb_args))) + ")"
            out.append(f"var {slot}: ({self.fn_type(a.cb_ret, a.cb_args)})? = null")
            if a.cb_ret == "Unit": out.append(f"fun {tramp}({ps}): Unit {{ {call} }}")
            else: out.append(f"fun {tramp}({ps}): {a.cb_ret} {{ return {call} }}")
        raw_ps = []
        if ret.kind == "struct": raw_ps.append(f"kx_out: {self.pointer_type()}")
        raw_ps += [f"{ident(a.name)}: {self.raw_type(a)}" for a in args]
        raw_ret = "Unit" if ret.kind == "struct" else (self.string_ret_raw() if ret.kind == "str" else ret.kt)
        out.append(self.fun_decl(f"kx_w_{fn}", ", ".join(raw_ps), raw_ret))
        k_ret = ident(ret.struct) if ret.kind == "struct" else ("String?" if ret.kind == "str" else ret.kt)
        k_ps = ", ".join(f"{ident(a.name)}: {self.kotlin_type(a)}" for a in args)
        out.append(f"fun {ident(fn)}({k_ps}): {k_ret} {{")
        has_str = any(a.kind == "str" for a in args)
        if has_str: out += ["    " + l for l in self.arg_scope_begin()]
        for i, a in enumerate(args):
            if a.kind == "cb":
                out.append(f"    val kx_prev_{i} = kx_slot_{fn}_{i}")
                out.append(f"    kx_slot_{fn}_{i} = {ident(a.name)}")
        call_args = []
        if ret.kind == "struct":
            out.append(f"    val kx_r = alloc_{ret.struct}()")
            call_args.append("kx_r.ptr")
        for i, a in enumerate(args):
            if a.kind == "str": call_args.append(self.string_arg(ident(a.name)))
            elif a.kind == "struct": call_args.append(f"{ident(a.name)}.ptr")
            elif a.kind == "cb": call_args.append(f"staticCFunction(::kx_tramp_{fn}_{i})")
            else: call_args.append(ident(a.name))
        call = f"kx_w_{fn}(" + ", ".join(call_args) + ")"
        if ret.kind == "struct" or ret.kt == "Unit": out.append("    " + call)
        elif ret.kind == "str": out.append(f"    val kx_res = {self.string_ret(call)}")
        else: out.append(f"    val kx_res = {call}")
        for i, a in enumerate(args):
            if a.kind == "cb": out.append(f"    kx_slot_{fn}_{i} = kx_prev_{i}")
        if has_str: out += ["    " + l for l in self.arg_scope_end()]
        if ret.kind == "struct": out.append("    return kx_r")
        elif ret.kt != "Unit" or ret.kind == "str": out.append("    return kx_res")
        out.append("}")
        return out

    def wrapper_shim(self, fn, args, ret, ret_c):
        ps = []
        if ret.kind == "struct": ps.append(f"{ret_c} *kx_out")
        call_args = []
        for a in args:
            n = a.name
            if a.kind == "struct":
                ps.append(f"const {a.c_type} *{n}")
                call_args.append(f"*{n}")
            elif a.kind == "cb":
                ps.append(a.c_type.replace(FN_PTR_MARK, f"(*{n})", 1))
                call_args.append(n)
            else:
                ps.append(f"{a.c_type} {n}")
                call_args.append(n)
        call = f"{fn}(" + ", ".join(call_args) + ")"
        sig = ", ".join(ps) if ps else "void"
        if ret.kind == "struct": return [f"void kx_w_{fn}({sig}) {{ *kx_out = {call}; }}"]
        if ret.kind == "plain" and ret.kt == "Unit": return [f"void kx_w_{fn}({sig}) {{ {call}; }}"]
        return [f"{ret_c} kx_w_{fn}({sig}) {{ return {call}; }}"]

    def shim_header(self, tool_name, header_base, header_path):
        return [f"/* Generated by {tool_name} from {header_base}. Do not edit. */",
                "#include <stdlib.h>",
                f'#include "{header_path}"']

class ZKotlinBackend(BindingBackend):
    def pointer_type(self): return "CPointer"
    def fun_decl(self, c_name, params, ret): return f"external fun {ident(c_name)}({params}): {ret}"
    def imports(self): return ""
    def string_param_raw(self): return "String"
    def string_ret_raw(self): return "String?"
    def strings_need_wrapper(self): return False
    def string_arg(self, name): return name
    def string_ret(self, expr): return expr
    def arg_scope_begin(self): return []
    def arg_scope_end(self): return []
    def feature_imports(self): return ""

class KnBackend(BindingBackend):
    def pointer_type(self): return "COpaquePointer"
    def fun_decl(self, c_name, params, ret):
        return f'@SymbolName("{c_name}")\nexternal fun {ident(c_name)}({params}): {ret}'
    def imports(self):
        return (
            '@file:Suppress("OPT_IN_USAGE_ERROR")\n'
            '@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)\n'
            "import kotlin.native.SymbolName\n"
            "import kotlinx.cinterop.COpaquePointer\n"
            "import kotlinx.cinterop.ExperimentalForeignApi\n"
        )
    def string_param_raw(self): return "COpaquePointer"
    def string_ret_raw(self): return "COpaquePointer?"
    def strings_need_wrapper(self): return True
    def string_arg(self, name): return f"{name}.cstr.getPointer(kx_arena)"
    def string_ret(self, expr): return f"{expr}?.reinterpret<ByteVar>()?.toKString()"
    def arg_scope_begin(self): return ["val kx_arena = Arena()"]
    def arg_scope_end(self): return ["kx_arena.clear()"]
    def feature_imports(self): return "import kotlinx.cinterop.*\n"

def kt_type(qual, desugared, backend, typedefs=None, depth=0):
    if depth > TYPEDEF_CHAIN_MAX: return None
    cleaned = []
    for t in (qual, desugared):
        if t is None: continue
        t = clean(t)
        cleaned.append(t)
        mapped = backend.map_type(t)
        if mapped is not None: return mapped
    if typedefs:
        for t in cleaned:
            if t in typedefs: return kt_type(typedefs[t], None, backend, typedefs, depth + 1)
    return None

class Driver:
    def __init__(self, backend, typedefs, opts):
        self.backend, self.typedefs, self.opts = backend, typedefs, opts
        self.structs = {}   # C spelling (struct tag or typedef name) -> StructInfo

    def struct_of(self, qual, desugared):
        for t in (qual, desugared):
            if t is None: continue
            t = clean(t)
            if t.startswith("struct "): t = t[len("struct "):]
            if t in self.structs: return self.structs[t]
        return None

    def resolve(self, t, depth=0):
        """Follow typedefs to the underlying C spelling."""
        while depth <= TYPEDEF_CHAIN_MAX and clean(t) in self.typedefs:
            t = self.typedefs[clean(t)]; depth += 1
        return t

    def fn_ptr(self, qual, desugared):
        for t in (desugared, qual):
            if t is None: continue
            t = squash(self.resolve(t))
            i = t.find(FN_PTR_MARK)
            if i < 0 or not t.endswith(")"): continue
            ret = kt_type(t[:i].strip(), None, self.backend, self.typedefs)
            inner = t[i + len(FN_PTR_MARK):].strip()
            if not (inner.startswith("(") and inner.endswith(")")): return None
            inner = inner[1:-1].strip()
            parts = [] if inner in ("", "void") else [p.strip() for p in inner.split(",")]
            args = []
            for p in parts:
                if FN_PTR_MARK in p or "..." in p: return None
                k = kt_type(p, None, self.backend, self.typedefs)
                if k is None or k == "Unit": return None
                args.append(k)
            if ret is None: return None
            return ret, args, t
        return None

    def _const_char(self, t):
        if not t: return False
        if is_const_char_ptr(t): return True
        return is_const_char_ptr(self.resolve(t))

    def classify(self, qual, desugared, is_param):
        # A typedef of `const char *` is often only visible in desugaredQualType, or only after TypedefDecl.
        if self.opts["strings"] and (self._const_char(qual) or self._const_char(desugared)):
            return Arg("str", c_type="const char *")
        t = kt_type(qual, desugared, self.backend, self.typedefs)
        if t is not None: return Arg("plain", kt=t, c_type=squash(qual))
        if self.opts["structs"]:
            s = self.struct_of(qual, desugared)
            if s is not None: return Arg("struct", struct=s.name, c_type=s.c_type)
        if self.opts["callbacks"] and is_param:
            fp = self.fn_ptr(qual, desugared)
            if fp is not None: return Arg("cb", cb_ret=fp[0], cb_args=fp[1], c_type=fp[2])
        return None

    def field_of(self, f):
        name = f.get("name")
        ty = f.get("type") or {}
        q, dq = ty.get("qualType"), ty.get("desugaredQualType")
        if not name: return None, "unnamed field"
        if name in VIEW_MEMBERS or name in KEYWORDS: return None, f"field name {name}"
        if q is None: return None, "no type"
        qq = squash(q)
        if qq.endswith("]") and "[" in qq:
            elem, count = qq[:qq.index("[")].strip(), qq[qq.index("[") + 1:-1].strip()
            if not count.isdigit(): return None, f"array {qq}"
            k = kt_type(elem, None, self.backend, self.typedefs)
            if k is None or k == "Unit": return None, f"array element {elem}"
            return Field(name, "array", kt=k, count=int(count), c_elem=elem), None
        k = kt_type(q, dq, self.backend, self.typedefs)
        if k is not None and k != "Unit": return Field(name, "plain", kt=k, c_elem=qq), None
        s = self.struct_of(q, dq)
        if s is not None: return Field(name, "struct", struct=s.name), None
        return None, f"type {qq}"

def prefix_zk_line(line):
    return ZK_EMPTY_LINE if line == "" else ZK_LINE_PREFIX + line

def prefix_zk(text):
    parts = []
    i, n = 0, len(text)
    while i < n:
        j = text.find("\n", i)
        if j < 0:
            parts.append(prefix_zk_line(text[i:]))
            break
        parts.append(prefix_zk_line(text[i:j]))
        parts.append("\n")
        i = j + 1
    return "".join(parts)

def combine_bindings(zk, kn):
    z = prefix_zk(zk)
    if z and not z.endswith("\n"):
        z += "\n"
    if kn and not kn.endswith("\n"):
        kn += "\n"
    return z + KN_BEGIN + "\n" + kn + KN_END + "\n"

def strip_zk_prefix(line):
    if line == ZK_EMPTY_LINE:
        return ""
    if line.startswith(ZK_LINE_PREFIX):
        return line[len(ZK_LINE_PREFIX):]
    return line

def _each_line(text):
    i, n = 0, len(text)
    while i < n:
        j = text.find("\n", i)
        if j < 0:
            yield drop_cr(text[i:]), False
            return
        yield drop_cr(text[i:j]), True
        i = j + 1

def extract_zk(text):
    out = []
    in_kn = False
    for line, has_nl in _each_line(text):
        if in_kn:
            if line == KN_END:
                in_kn = False
        elif line == KN_BEGIN:
            in_kn = True
        else:
            out.append(strip_zk_prefix(line))
            if has_nl:
                out.append("\n")
    if in_kn:
        sys.exit(f"kxbindgen: unclosed {KN_BEGIN}")
    return "".join(out)

def extract_kn(text):
    out = []
    in_kn = False
    for line, has_nl in _each_line(text):
        if not in_kn:
            if line == KN_BEGIN:
                in_kn = True
        elif line == KN_END:
            in_kn = False
        else:
            out.append(line)
            if has_nl:
                out.append("\n")
    if in_kn:
        sys.exit(f"kxbindgen: unclosed {KN_BEGIN}")
    return "".join(out)


def load_ast(cc, extra, hpath):
    return json.loads(subprocess.run([cc, "-x", "c", "-Xclang", "-ast-dump=json", "-fsyntax-only", *extra, hpath],
                                    check=True, capture_output=True, text=True).stdout)

def main():
    a = sys.argv[1:]
    extra = a[a.index("--") + 1:] if "--" in a else []; a = a[:a.index("--")] if "--" in a else a
    header, out, links, cc, kn, combined, extract = None, None, [], os.environ.get("CC", "clang"), False, False, None
    opts = {"strings": False, "structs": False, "callbacks": False}
    i = 0
    while i < len(a):
        if a[i] == "-o": out = a[i + 1]; i += 1
        elif a[i] == "--link": links.append(a[i + 1]); i += 1
        elif a[i] == "--cc": cc = a[i + 1]; i += 1
        elif a[i] == "--kn": kn = True
        elif a[i] == "--combined": combined = True
        elif a[i] in ("--extract-zk", "--extract-kn"):
            extract = a[i][len("--extract-"):]
            if i + 1 >= len(a): sys.exit(f"kxbindgen: {a[i]} needs a file")
            header = a[i + 1]; i += 1
        elif a[i] in ("--strings", "--structs", "--callbacks"): opts[a[i][2:]] = True
        else: header = a[i]
        i += 1
    if extract:
        src = open(header, newline="").read()
        sys.stdout.write(extract_zk(src) if extract == "zk" else extract_kn(src))
        return
    if not header or not out: sys.exit(__doc__)
    if combined and kn: sys.exit("kxbindgen: --combined and --kn cannot be used together")
    hpath = os.path.realpath(header)
    ast = load_ast(cc, extra, hpath)
    if combined:
        zk_text, zk_shim, nf, nc, nskip = emit_bindings(ZKotlinBackend(), ast, hpath, out, links, cc, extra, opts)
        kn_text, kn_shim, _, _, _ = emit_bindings(KnBackend(), ast, hpath, out, links, cc, extra, opts)
        open(out, "w", newline="\n").write(combine_bindings(zk_text, kn_text))
        shim = zk_shim or kn_shim
        if shim:
            shim_path = (out[:-len(KT_SUFFIX)] if out.endswith(KT_SUFFIX) else out) + SHIM_SUFFIX
            open(shim_path, "w", newline="\n").write(shim)
        print(f"{out}: {nf} functions, {nc} constants, {nskip} skipped")
        return
    backend = KnBackend() if kn else ZKotlinBackend()
    text, shim, nf, nc, nskip = emit_bindings(backend, ast, hpath, out, links, cc, extra, opts)
    open(out, "w", newline="\n").write(text)
    if shim:
        shim_path = (out[:-len(KT_SUFFIX)] if out.endswith(KT_SUFFIX) else out) + SHIM_SUFFIX
        open(shim_path, "w", newline="\n").write(shim)
    print(f"{out}: {nf} functions, {nc} constants, {nskip} skipped")

def emit_bindings(backend, ast, hpath, out, links, cc, extra, opts):
    typedefs = {}
    for d in ast.get("inner", []):
        if d.get("kind") != "TypedefDecl": continue
        name = d.get("name"); ty = d.get("type") or {}
        u = ty.get("desugaredQualType") or ty.get("qualType")
        if name and u: typedefs[name] = u
    drv = Driver(backend, typedefs, opts)
    lines, skipped, cur, enum_vals = [], [], None, {}
    shim = []
    pending_anon = None
    for d in ast.get("inner", []):
        loc = d.get("loc", {})
        f = loc.get("file") or loc.get("spellingLoc", {}).get("file")
        if f: cur = f                         # clang omits "file" while it is unchanged
        if loc.get("includedFrom") or (cur and os.path.realpath(cur) != hpath) or d.get("isImplicit"): continue
        kind, name = d.get("kind"), d.get("name")
        if kind == "TypedefDecl" and pending_anon is not None:
            rec, pending_anon = pending_anon, None
            if opts["structs"]:
                emit_struct(drv, rec, name, name, lines, skipped, shim)
            continue
        pending_anon = None
        if kind == "FunctionDecl":
            ty = d["type"]["qualType"]
            if "..." in ty: skipped.append(f"{name}: variadic"); continue
            ps = [p for p in d.get("inner", []) if p.get("kind") == "ParmVarDecl"]
            ret_q = ty.split("(")[0].strip()
            ret = drv.classify(ret_q, None, False)
            args, bad = [], None
            for k, p in enumerate(ps):
                a_ = drv.classify(p["type"]["qualType"], p["type"].get("desugaredQualType"), True)
                if a_ is None or (a_.kind == "plain" and a_.kt == "Unit"):
                    bad = f"parameter {p.get('name', k)}: {p['type']['qualType']}"; break
                a_.name = p.get("name") or f"p{k}"
                args.append(a_)
            if ret is None: bad = bad or f"return type {ret_q}"
            if bad: skipped.append(f"{name}: unsupported {bad}"); continue
            special = any(x.kind in ("struct", "cb") for x in args) or ret.kind == "struct"
            strs = any(x.kind == "str" for x in args) or ret.kind == "str"
            if special or (strs and backend.strings_need_wrapper()):
                lines.append("\n".join(backend.wrapper(name, args, ret)))
                shim += backend.wrapper_shim(name, args, ret, ret_q)
            else:
                ps_text = ", ".join(f"{ident(x.name)}: {backend.raw_type(x)}" for x in args)
                r_text = backend.string_ret_raw() if ret.kind == "str" else ret.kt
                lines.append(backend.fun_decl(name, ps_text, r_text))
        elif kind == "EnumDecl":
            nxt = 0
            for e in d.get("inner", []):
                if e.get("kind") != "EnumConstantDecl": continue
                v = find_value(e)
                nxt = nxt if v is None else v
                enum_vals[e["name"]] = nxt; lines.append(("ENUM", e["name"])); nxt += 1
        elif kind == "RecordDecl" and d.get("completeDefinition"):
            if d.get("tagUsed", "struct") == "struct" and opts["structs"]:
                if name: emit_struct(drv, d, name, f"struct {name}", lines, skipped, shim)
                else: pending_anon = d
            else:
                skipped.append(backend.skipped_struct(name or "<anon>"))
                if not name: pending_anon = None
    # Enum values and integer macros come from clang too: the preprocessor (-dM) and a constant probe.
    macros = []
    src = open(hpath).read()
    for m in re.finditer(r"^\s*#\s*define\s+([A-Za-z_]\w*)\s+(.+?)\s*$", src, re.M):
        if re.fullmatch(r"\(?-?(0x[0-9a-fA-F]+|\d+)[uUlL]*\)?", m.group(2)): macros.append(m.group(1))
    values = dict(enum_vals)
    if macros:
        probe = "".join(f'long long {PROBE_PREFIX}{n} = (long long)({n});\n' for n in macros)
        r = subprocess.run([cc, "-x", "c", "-include", hpath, *extra, "-Xclang", "-ast-dump=json", "-fsyntax-only", "-"],
                           input=probe, capture_output=True, text=True, check=True)
        for d in json.loads(r.stdout).get("inner", []):
            if d.get("kind") == "VarDecl" and str(d.get("name", "")).startswith(PROBE_PREFIX):
                v = find_value(d)
                if v is not None: values[d["name"][len(PROBE_PREFIX):]] = v
    body = []
    for l in lines:
        if isinstance(l, tuple): body.append(const(l[1], values, backend))
        else: body.append(l)
    body += [const(n, values, backend) for n in macros]
    shim_path = (out[:-len(KT_SUFFIX)] if out.endswith(KT_SUFFIX) else out) + SHIM_SUFFIX
    features = any(opts.values())
    hdr = backend.file_header_lines(TOOL_NAME, os.path.basename(hpath), links,
                                    os.path.basename(shim_path) if shim else None, features)
    hdr += [f"// skipped: {s}" for s in skipped]
    text = "\n".join(hdr + [b for b in body if b]) + "\n"
    shim_text = None
    if shim:
        shim_text = "\n".join(backend.shim_header(TOOL_NAME, os.path.basename(hpath), hpath) + shim) + "\n"
    nf = sum(1 for b in body if b and "external fun" in b)
    nc = sum(1 for b in body if b and b.startswith("const"))
    return text, shim_text, nf, nc, len(skipped)

def emit_struct(drv, rec, name, c_type, lines, skipped, shim):
    s = StructInfo(name, c_type)
    for f in rec.get("inner", []):
        if f.get("kind") != "FieldDecl": continue
        fld, why = drv.field_of(f)
        if fld is None: skipped.append(f"field {name}.{f.get('name') or '<anon>'}: unsupported {why}")
        else: s.fields.append(fld)
    drv.structs[name] = s
    lines.append("\n".join(drv.backend.struct_view(s)))
    shim.extend(drv.backend.struct_shim(s))

def find_value(n):
    if "value" in n and n.get("kind") in ("IntegerLiteral", "ConstantExpr"): return int(n["value"])
    # `#define N -3` is a unary minus around a positive literal, with no ConstantExpr value of its own.
    if n.get("kind") == "UnaryOperator" and n.get("opcode") == "-":
        for c in n.get("inner", []):
            v = find_value(c)
            if v is not None: return -v
        return None
    for c in n.get("inner", []):
        v = find_value(c)
        if v is not None: return v
    return None

def const(n, values, backend):
    v = values.get(n)
    if v is None: return None
    return backend.const_decl(n, v)

if __name__ == "__main__": main()
