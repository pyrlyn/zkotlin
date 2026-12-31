// The Kotlin backend lowers instructions; this package-free SDK utility serializes
// CIL, metadata and a portable managed PE using System.Reflection.Metadata.
using System.Collections.Immutable;
using System.Globalization;
using System.Reflection;
using System.Security.Cryptography;
using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;
using System.Reflection.PortableExecutable;
using System.Text;

static class CilAssembler
{
    record NamedSlot(int Index, string Name);
    record Method(int Id, string Visibility, string Name, string Ret, string[] Args, string[] Locals, List<string[]> Code, List<NamedSlot> Parameters, List<NamedSlot> LocalNames);
    record Module(bool UsesMemory, string? DocumentPath, byte[]? DocumentHash, List<string> Klasses, List<string> Fields, List<Method> Methods);
    record RuntimeCall(string Name, string Ret, params string[] Args);
    static readonly Dictionary<string, RuntimeCall> MemoryCalls = new() {
        ["memalloc"] = new("Allocate", "ptr", "i8"),
        ["memglobal"] = new("AllocateGlobal", "ptr", "i8"),
        ["memarraynew"] = new("AllocateArray", "ptr", "i8", "i8"),
        ["memretainheader"] = new("RetainHeader", "void", "ptr"),
        ["memarrayrelease"] = new("ReleaseArray", "void", "ptr"),
        ["memarrayoob"] = new("ArrayBounds", "void", "i8", "i8"),
        ["memmarkstr"] = new("MarkStringLiteral", "void", "ptr"),
        ["memstrlen"] = new("StringLength", "i8", "ptr"),
        ["memstrfromc"] = new("StringFromC", "ptr", "ptr"),
        ["memstrrelease"] = new("ReleaseString", "void", "ptr"),
        ["memstreq"] = new("StringEquals", "i4", "ptr", "ptr"),
        ["memstrcmp"] = new("StringCompare", "i4", "ptr", "ptr"),
        ["memcstrcmp"] = new("CStringCompare", "i4", "ptr", "ptr"),
        ["memstrhash"] = new("StringHash", "i4", "ptr"),
        ["memretainplain"] = new("RetainPlain", "void", "ptr"),
        ["mempackstring"] = new("PackString", "i8", "ptr"),
        ["memunpackstring"] = new("UnpackString", "ptr", "i8"),
        ["mempackref"] = new("PackReference", "i8", "ptr"),
        ["memunpackref"] = new("UnpackReference", "ptr", "i8"),
        ["memlistnewscalar"] = new("ListNewScalar", "ptr"),
        ["memlistnewstring"] = new("ListNewString", "ptr"),
        ["memlistaddscalar"] = new("ListAddScalar", "void", "ptr", "i8"),
        ["memlistaddstring"] = new("ListAddString", "void", "ptr", "i8"),
        ["memlistgetscalar"] = new("ListGetScalar", "i8", "ptr", "i8"),
        ["memlistgetstring"] = new("ListGetString", "i8", "ptr", "i8"),
        ["memlistsetscalar"] = new("ListSetScalar", "i8", "ptr", "i8", "i8"),
        ["memlistsetstring"] = new("ListSetString", "i8", "ptr", "i8", "i8"),
        ["memlistsize"] = new("ListSize", "i8", "ptr"),
        ["memlistrelease"] = new("ListRelease", "void", "ptr"),
        ["memlistnewobject"] = new("ListNewObject", "ptr"),
        ["memlistnewlist"] = new("ListNewList", "ptr"),
        ["memlistnewmap"] = new("ListNewMap", "ptr"),
        ["memlistremoveat"] = new("ListRemoveAt", "i8", "ptr", "i8"),
        ["memmapnew"] = new("MapNew", "ptr"),
        ["memsmapnew"] = new("MapNewString", "ptr"),
        ["memmapvalues"] = new("MapSetValues", "ptr", "ptr", "i4"),
        ["memmapput"] = new("MapPut", "void", "ptr", "i8", "i8"),
        ["memmapget"] = new("MapGet", "i8", "ptr", "i8"),
        ["memmapgetor"] = new("MapGetOr", "i8", "ptr", "i8", "i8"),
        ["memmapcontains"] = new("MapContains", "i4", "ptr", "i8"),
        ["memmapsize"] = new("MapSize", "i8", "ptr"),
        ["memmapremove"] = new("MapRemove", "i8", "ptr", "i8", "i8"),
        ["memmapclear"] = new("MapClear", "void", "ptr"),
        ["memmapend"] = new("MapEnd", "i8", "ptr"),
        ["memmaplive"] = new("MapLive", "i4", "ptr", "i8"),
        ["memmapkeyat"] = new("MapKeyAt", "i8", "ptr", "i8"),
        ["memmapvalat"] = new("MapValAt", "i8", "ptr", "i8"),
        ["memmaprelease"] = new("MapRelease", "void", "ptr"),
        ["memsbnew"] = new("BuilderNew", "ptr"),
        ["memsbstr"] = new("BuilderString", "void", "ptr", "ptr"),
        ["memsbi64"] = new("BuilderInt", "void", "ptr", "i8"),
        ["memsbr4"] = new("BuilderR4", "void", "ptr", "r4"),
        ["memsbr8"] = new("BuilderR8", "void", "ptr", "r8"),
        ["membitsofr4"] = new("BitsOfR4", "i4", "r4"),
        ["membitsofr8"] = new("BitsOfR8", "i8", "r8"),
        ["memr4ofbits"] = new("R4OfBits", "r4", "i4"),
        ["memr8ofbits"] = new("R8OfBits", "r8", "i8"),
        ["memsbu64"] = new("BuilderUInt", "void", "ptr", "i8"),
        ["memsbbool"] = new("BuilderBool", "void", "ptr", "i4"),
        ["memsbchar"] = new("BuilderChar", "void", "ptr", "i4"),
        ["memsblen"] = new("BuilderLength", "i8", "ptr"),
        ["memsbbyte"] = new("BuilderByte", "i4", "ptr", "i8"),
        ["memsbsetlen"] = new("BuilderSetLength", "void", "ptr", "i8"),
        ["memsbtostr"] = new("BuilderToString", "ptr", "ptr"),
        ["memsbdone"] = new("BuilderDone", "ptr", "ptr"),
        ["memsbrelease"] = new("BuilderRelease", "void", "ptr"),
        ["memprintstr"] = new("PrintString", "void", "ptr"),
        ["memthrowknown"] = new("ThrowKnown", "void", "str", "ptr"),
        ["memexcnew"] = new("ExceptionNew", "ptr", "i8", "ptr", "ptr"),
        ["memexcflow"] = new("ExceptionFlow", "ptr", "ptr", "ptr"),
        ["memexcretain"] = new("ExceptionRetain", "void", "ptr"),
        ["memexcrelease"] = new("ExceptionRelease", "void", "ptr"),
        ["memexcis"] = new("ExceptionIs", "i4", "i8", "i8"),
        ["memexcthrow"] = new("ThrowException", "void", "ptr"),
        ["mempanic"] = new("Panic", "void", "ptr"),
        ["mempanictext"] = new("PanicText", "void", "str"),
        ["membadstep"] = new("BadStep", "void", "i8"),
        ["memprintchar"] = new("PrintChar", "void", "i4"),
        ["memprintbool"] = new("PrintBool", "void", "i4"),
        ["memprintu64"] = new("PrintUInt", "void", "i8"),
        ["memprintr4"] = new("PrintR4", "void", "r4"),
        ["memprintr8"] = new("PrintR8", "void", "r8"),
        ["membeginframe"] = new("BeginFrame", "i8"),
        ["memstack"] = new("AllocateStack", "ptr", "i8", "i8"),
        ["memendframe"] = new("EndFrame", "void", "i8"),
        ["memfreeze"] = new("FreezeGlobal", "void", "ptr"),
        ["meminitbytes"] = new("InitBytes", "void", "ptr", "str"),
        ["memfree"] = new("Free", "void", "ptr", "i8"),
        ["memoffset"] = new("Offset", "ptr", "ptr", "i8"),
        ["memread_i8"] = new("ReadI8", "i4", "ptr"),
        ["memread_i16"] = new("ReadI16", "i4", "ptr"),
        ["memread_i32"] = new("ReadI32", "i4", "ptr"),
        ["memread_i64"] = new("ReadI64", "i8", "ptr"),
        ["memread_r4"] = new("ReadR4", "r4", "ptr"),
        ["memread_r8"] = new("ReadR8", "r8", "ptr"),
        ["memread_ptr"] = new("ReadPointer", "ptr", "ptr"),
        ["memwrite_i8"] = new("WriteI8", "void", "ptr", "i4"),
        ["memwrite_i16"] = new("WriteI16", "void", "ptr", "i4"),
        ["memwrite_i32"] = new("WriteI32", "void", "ptr", "i4"),
        ["memwrite_i64"] = new("WriteI64", "void", "ptr", "i8"),
        ["memwrite_r4"] = new("WriteR4", "void", "ptr", "r4"),
        ["memwrite_r8"] = new("WriteR8", "void", "ptr", "r8"),
        ["memwrite_ptr"] = new("WritePointer", "void", "ptr", "ptr")
    };

    static string[] Types(string s) => s == "-" ? [] : s.Split(',');
    static int N(string s) => int.Parse(s, CultureInfo.InvariantCulture);
    static long L(string s) => long.Parse(s, CultureInfo.InvariantCulture);
    static void Type(SignatureTypeEncoder t, string type)
    {
        switch(type) {
            case "i4": t.Int32(); break;
            case "i8": case "ptr": t.Int64(); break;
            case "r4": t.Single(); break;
            case "r8": t.Double(); break;
            case "str": t.String(); break;
            default: throw new InvalidDataException("unsupported signature type " + type);
        }
    }
    static BlobHandle Sig(MetadataBuilder md, string ret, string[] args)
    {
        var b = new BlobBuilder();
        new BlobEncoder(b).MethodSignature().Parameters(args.Length,
            r => { if (ret == "void") r.Void(); else Type(r.Type(), ret); },
            p => { foreach (string a in args) Type(p.AddParameter().Type(), a); });
        return md.GetOrAddBlob(b);
    }
    static Module Read(string path)
    {
        var lines = File.ReadAllLines(path);
        if (lines.Length == 0 || lines[0] != "zkotlin-cil-v1") throw new InvalidDataException("bad IR version");
        bool memory = false;
        string? documentPath = null;
        byte[]? documentHash = null;
        var klasses = new List<string>();
        var fields = new List<string>();
        var methods = new List<Method>();
        Method? cur = null;
        foreach (var line in lines.Skip(1)) {
            var w = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (w.Length == 0) continue;
            if (w[0] == "document") {
                if (documentPath != null || klasses.Count != 0 || fields.Count != 0 || methods.Count != 0 || cur != null || w.Length != 3)
                    throw new InvalidDataException("bad document header");
                documentPath = Encoding.UTF8.GetString(Convert.FromHexString(w[1]));
                documentHash = Convert.FromHexString(w[2]);
                if (documentPath.Length == 0 || documentPath.Any(c => c < ' ') || documentHash.Length != 32)
                    throw new InvalidDataException("invalid source document");
            } else if (w[0] == "memory") {
                if (memory || klasses.Count != 0 || fields.Count != 0 || methods.Count != 0 || cur != null || w.Length != 1)
                    throw new InvalidDataException("bad memory header");
                memory = true;
            } else if (w[0] == "klass") {
                if (fields.Count != 0 || methods.Count != 0 || cur != null || w.Length != 2)
                    throw new InvalidDataException("bad klass header");
                klasses.Add(w[1]);
            } else if (w[0] == "field") {
                if (cur != null || methods.Count != 0 || w.Length != 3 || N(w[1]) != fields.Count)
                    throw new InvalidDataException("bad field header");
                if (w[2] is not ("i4" or "i8" or "r4" or "r8" or "ptr")) throw new InvalidDataException("bad field type");
                fields.Add(w[2]);
            } else if (w[0] == "method") {
                if (cur != null || w.Length != 7 || N(w[1]) != methods.Count) throw new InvalidDataException("bad method header");
                if (w[2] is not ("public" or "assembly")) throw new InvalidDataException("bad method visibility " + w[2]);
                cur = new Method(N(w[1]), w[2], w[3], w[4], Types(w[5]), Types(w[6]), [], [], []);
            } else if (w[0] == "param" || w[0] == "local") {
                if (cur == null || w.Length != 3 || !IsName(w[2])) throw new InvalidDataException("bad " + w[0] + " name");
                int index = N(w[1]);
                var list = w[0] == "param" ? cur.Parameters : cur.LocalNames;
                int limit = w[0] == "param" ? cur.Args.Length : cur.Locals.Length;
                if (index < 0 || index >= limit || list.Any(s => s.Index == index || s.Name == w[2]))
                    throw new InvalidDataException("bad " + w[0] + " " + w[2] + " in " + cur.Name);
                list.Add(new NamedSlot(index, w[2]));
            } else if (w[0] == "end") {
                methods.Add(cur ?? throw new InvalidDataException("orphan end"));
                cur = null;
            } else (cur ?? throw new InvalidDataException("orphan instruction")).Code.Add(w);
        }
        if (cur != null || methods.Count == 0 || methods[0].Id != 0 || methods[0].Visibility != "public" ||
            methods[0].Name != "Main" || methods[0].Ret != "void" || methods[0].Args.Length != 0)
            throw new InvalidDataException("bad entry point");
        var seen = new HashSet<string>();
        foreach (var m in methods) {
            if (m.Visibility != "public") continue;
            if (!seen.Add(m.Name + "\0" + string.Join(",", m.Args.Select(t => t == "ptr" ? "i8" : t))))
                throw new InvalidDataException("duplicate public method " + m.Name);
        }
        foreach (var m in methods) if (m.Parameters.Count != 0 && m.Parameters.Count != m.Args.Length)
            throw new InvalidDataException("partial parameter names in " + m.Name);
        return new Module(memory, documentPath, documentHash, klasses, fields, methods);
    }
    static bool IsName(string s) => s.Length != 0 && (char.IsAsciiLetter(s[0]) || s[0] == '_') && s.All(c => char.IsAsciiLetterOrDigit(c) || c == '_');
    // The lowering deliberately has an empty evaluation stack at every label and
    // transfer. Validate this invariant and track the true maximum per method.
    static int StackDepth(Method m, List<Method> methods, List<string> fields)
    {
        var stack = new List<string>();
        int maximum = 0;
        // Main and the initializer set Console.OutputEncoding before any print. That call holds one reference.
        if (m.Name is "Main" or ".cctor") maximum = 1;
        void Push(string t) { stack.Add(t); maximum = Math.Max(maximum, stack.Count); }
        string Pop()
        {
            if (stack.Count == 0) throw new InvalidDataException("CIL stack underflow in " + m.Name);
            string t = stack[^1]; stack.RemoveAt(stack.Count - 1); return t;
        }
        void Expect(string t) { if (Pop() != t) throw new InvalidDataException("CIL stack type mismatch in " + m.Name); }
        void Empty() { if (stack.Count != 0) throw new InvalidDataException("nonempty stack at control edge in " + m.Name); }
        bool IsInt(string t) => t is "i4" or "i8";
        bool IsFloat(string t) => t is "r4" or "r8";
        void Binary(bool compare, bool floating = false)
        {
            string t = Pop();
            if (!(compare ? IsInt(t) || IsFloat(t) : floating ? IsFloat(t) : IsInt(t)))
                throw new InvalidDataException("invalid arithmetic type in " + m.Name);
            Expect(t); Push(compare ? "i4" : t);
        }
        foreach (var w in m.Code) {
            switch (w[0]) {
                case "ldloc": Push(m.Locals[N(w[1])]); break;
                case "ldglob": Push(fields[N(w[1])]); break;
                case "stglob": Expect(fields[N(w[1])]); break;
                case "stloc": Expect(m.Locals[N(w[1])]); break;
                case "ldarg": Push(m.Args[N(w[1])]); break;
                case "ldc4": Push("i4"); break;
                case "ldc8": Push("i8"); break;
                case "ldnull": Push("ptr"); break;
                case "ptr_eq": Expect("ptr"); Expect("ptr"); Push("i4"); break;
                case "ldc_r4": Push("r4"); break;
                case "ldc_r8": Push("r8"); break;
                case "ldstr": Push("str"); break;
                case "call":
                    var callee = methods[N(w[1])];
                    for (int j = callee.Args.Length - 1; j >= 0; --j) Expect(callee.Args[j]);
                    if (callee.Ret != "void") Push(callee.Ret);
                    break;
                case "bcl":
                    if (w.Length != 2 || !BclCalls.TryGetValue(w[1], out var bcl))
                        throw new InvalidDataException("unknown BCL call " + (w.Length > 1 ? w[1] : ""));
                    for (int j = bcl.Args.Length - 1; j >= 0; --j) Expect(bcl.Args[j]);
                    if (bcl.Ret != "void") Push(bcl.Ret);
                    break;
                case "printi8": Expect("i8"); break;
                case "printstr": Expect("str"); break;
                // Write(char) of U+000A uses one stack slot. WriteLine would follow Environment.NewLine.
                case "newline": maximum = Math.Max(maximum, stack.Count + 1); break;
                case "objrel": break;
                case "add": case "sub": case "mul": case "and": case "or": case "xor":
                case "add_ovf": case "mul_ovf":
                case "div": case "div_un": case "rem": case "rem_un":
                    Binary(false); break;
                case "fadd": case "fsub": case "fmul": case "fdiv": case "frem":
                    Binary(false, true); break;
                case "fneg":
                    var floating = Pop();
                    if (!IsFloat(floating)) throw new InvalidDataException("invalid float negation");
                    Push(floating); break;
                case "ceq": case "clt": case "cgt": case "clt_un": case "cgt_un":
                    Binary(true); break;
                case "shl": case "shr": case "shr_un":
                    Expect("i4"); string shifted = Pop();
                    if (shifted != "i4" && shifted != "i8") throw new InvalidDataException("invalid shift");
                    Push(shifted); break;
                case "conv_i8": case "conv_u8": case "conv_i4": case "conv_u4": case "conv_i1": case "conv_i2": case "neg":
                    string t = Pop();
                    if (!(IsInt(t) || IsFloat(t) && w[0] is "conv_i8" or "conv_u8" or "conv_i4" or "conv_u4"))
                        throw new InvalidDataException("invalid integer conversion in " + m.Name);
                    Push(w[0] == "neg" ? t : w[0] is "conv_i4" or "conv_u4" or "conv_i1" or "conv_i2" ? "i4" : "i8");
                    break;
                case "conv_r_un":
                    if (!IsInt(Pop())) throw new InvalidDataException("invalid unsigned float conversion");
                    Push("r8"); break;
                case "conv_r4": case "conv_r8":
                    string from = Pop();
                    if (!IsInt(from) && !IsFloat(from)) throw new InvalidDataException("invalid float conversion");
                    Push(w[0] == "conv_r4" ? "r4" : "r8"); break;
                case "brtrue": case "brfalse": Expect("i4"); Empty(); break;
                case "divzero": Empty(); maximum = Math.Max(maximum, 1); break;
                case "label": case "br": case "leave": case "endfinally": case "finally": case "loc": Empty(); break;
                case "ret": if (m.Ret != "void") Expect(m.Ret); Empty(); break;
                default:
                    if (!MemoryCalls.TryGetValue(w[0], out var mem)) throw new InvalidDataException("unrecognized CIL operation " + w[0]);
                    for (int j = mem.Args.Length - 1; j >= 0; --j) Expect(mem.Args[j]);
                    if (mem.Ret != "void") Push(mem.Ret);
                    break;
            }
        }
        Empty();
        return maximum;
    }
    static int Main(string[] args)
    {
        if (args.Length is < 2 or > 4) return 2;
        try {
            var module = Read(args[0]);
            var mvid = new Guid(SHA256.HashData(File.ReadAllBytes(args[0])).AsSpan(0, 16));
            string? runtime = null;
            string? pdbName = null;
            for (int i = 2; i < args.Length; i++) {
                if (args[i].EndsWith(".pdb", StringComparison.Ordinal)) {
                    if (pdbName != null) return 2;
                    pdbName = args[i];
                } else if (runtime != null) return 2;
                else runtime = args[i];
            }
            if ((module.DocumentPath == null) != (pdbName == null)) throw new InvalidDataException("pdb name does not match the document");
            if (pdbName != null && pdbName != Path.GetFileName(pdbName))
                throw new InvalidDataException("pdb name must be a single path segment");
            if (module.UsesMemory != (runtime != null)) throw new InvalidDataException("memory runtime identity mismatch");
            if (runtime != null && (!runtime.StartsWith("ZKotlin.Runtime.", StringComparison.Ordinal) ||
                runtime.Length <= 16 || runtime.Skip(16).Any(c => !char.IsAsciiLetterOrDigit(c))))
                throw new InvalidDataException("invalid memory runtime identity");
            Write(module, args[1], runtime, mvid, pdbName); return 0;
        }
        catch (Exception e) { Console.Error.WriteLine("dotnet CIL assembly: " + e.Message); return 1; }
    }
    // The explicit framework surface. Anything else, including PInvoke, stays rejected.
    static readonly Dictionary<string, RuntimeCall> BclCalls = new()
    {
        ["abs.i4"] = new("Abs", "i4", "i4"),
        ["abs.i8"] = new("Abs", "i8", "i8"),
    };
    static void Write(Module module, string output, string? runtime, Guid mvid, string? pdbName)
    {
        var methods = module.Methods;
        var fields = module.Fields;
        var md = new MetadataBuilder();
        string asm = "ZKotlinProgram";
        // The module id is the CIL text, so two assemblies of one program match byte for byte.
        md.AddModule(0, md.GetOrAddString(asm + ".dll"), md.GetOrAddGuid(mvid), default, default);
        md.AddAssembly(md.GetOrAddString(asm), new Version(1,0,0,0), default, default, (AssemblyFlags)0, AssemblyHashAlgorithm.None);
        // Compile against the framework facade identities installed with the SDK; their
        // public-key token is the Microsoft .NET contract token (b03f5f7f11d50a3a).
        AssemblyReferenceHandle Framework(string name) => md.AddAssemblyReference(md.GetOrAddString(name),
            new Version(10,0,0,0), default, md.GetOrAddBlob(Convert.FromHexString("b03f5f7f11d50a3a")), (AssemblyFlags)0, default);
        var sys = Framework("System.Runtime");
        var con = Framework("System.Console");
        var obj = md.AddTypeReference(sys, md.GetOrAddString("System"), md.GetOrAddString("Object"));
        var console = md.AddTypeReference(con, md.GetOrAddString("System"), md.GetOrAddString("Console"));
        var printi8 = md.AddMemberReference(console, md.GetOrAddString("Write"), Sig(md, "void", ["i8"]));
        var printstr = md.AddMemberReference(console, md.GetOrAddString("Write"), Sig(md, "void", ["str"]));
        var arithmetic = md.AddTypeReference(sys, md.GetOrAddString("System"), md.GetOrAddString("ArithmeticException"));
        var constructorSig = new BlobBuilder();
        new BlobEncoder(constructorSig).MethodSignature(isInstanceMethod: true).Parameters(1,
            r => r.Void(), p => p.AddParameter().Type().String());
        var arithmeticCtor = md.AddMemberReference(arithmetic, md.GetOrAddString(".ctor"), md.GetOrAddBlob(constructorSig));
        // A line feed, on every host. Console.WriteLine follows Environment.NewLine (CR LF on Windows),
        // which would make one program print different bytes than the native target.
        var charWrite = new BlobBuilder();
        new BlobEncoder(charWrite).MethodSignature().Parameters(1, r => r.Void(), p => p.AddParameter().Type().Char());
        var newline = md.AddMemberReference(console, md.GetOrAddString("Write"), md.GetOrAddBlob(charWrite));
        // Console encoding follows the host code page unless it is set. UTF-8 matches the native target
        // and does not emit a BOM (Encoding.UTF8 in this runtime has an empty preamble).
        var encoding = md.AddTypeReference(sys, md.GetOrAddString("System.Text"), md.GetOrAddString("Encoding"));
        var utf8Get = new BlobBuilder();
        new BlobEncoder(utf8Get).MethodSignature().Parameters(0, r => r.Type().Type(encoding, false), _ => { });
        var getUtf8 = md.AddMemberReference(encoding, md.GetOrAddString("get_UTF8"), md.GetOrAddBlob(utf8Get));
        var utf8Set = new BlobBuilder();
        new BlobEncoder(utf8Set).MethodSignature().Parameters(1, r => r.Void(), p => p.AddParameter().Type().Type(encoding, false));
        var setUtf8 = md.AddMemberReference(console, md.GetOrAddString("set_OutputEncoding"), md.GetOrAddBlob(utf8Set));
        var math = md.AddTypeReference(sys, md.GetOrAddString("System"), md.GetOrAddString("Math"));
        var bclMembers = new Dictionary<string, MemberReferenceHandle>();
        foreach (var token in new[] { "abs.i4", "abs.i8" }) {
            var call = BclCalls[token];
            bclMembers.Add(token, md.AddMemberReference(math, md.GetOrAddString(call.Name), Sig(md, call.Ret, call.Args)));
        }
        for (int index = 0; index < fields.Count; index++) {
            var sig = new BlobBuilder();
            Type(new BlobEncoder(sig).FieldSignature(), fields[index]);
            md.AddFieldDefinition(FieldAttributes.Private | FieldAttributes.Static,
                md.GetOrAddString("g" + index.ToString(CultureInfo.InvariantCulture)), md.GetOrAddBlob(sig));
        }
        var memoryMembers = new Dictionary<string, MemberReferenceHandle>();
        MemberReferenceHandle objectReleaseCtor = default;
        MemberReferenceHandle setObjectReleaser = default;
        if (runtime != null) {
            var memAssembly = md.AddAssemblyReference(md.GetOrAddString(runtime), new Version(1,0,0,0),
                default, default, (AssemblyFlags)0, default);
            var memoryType = md.AddTypeReference(memAssembly, md.GetOrAddString("ZKotlin.Runtime"), md.GetOrAddString("Memory"));
            foreach (var pair in MemoryCalls) {
                var call = pair.Value;
                memoryMembers.Add(pair.Key, md.AddMemberReference(memoryType, md.GetOrAddString(call.Name), Sig(md, call.Ret, call.Args)));
            }
            // Static method -> ObjectRelease(long). The entry installs it before any object list or map can be released.
            var releaseType = md.AddTypeReference(memAssembly, md.GetOrAddString("ZKotlin.Runtime"), md.GetOrAddString("ObjectRelease"));
            var ctorSig = new BlobBuilder();
            new BlobEncoder(ctorSig).MethodSignature(isInstanceMethod: true).Parameters(2,
                r => r.Void(), p => { p.AddParameter().Type().Object(); p.AddParameter().Type().IntPtr(); });
            objectReleaseCtor = md.AddMemberReference(releaseType, md.GetOrAddString(".ctor"), md.GetOrAddBlob(ctorSig));
            var setSig = new BlobBuilder();
            new BlobEncoder(setSig).MethodSignature().Parameters(1,
                r => r.Void(), p => p.AddParameter().Type().Type(releaseType, false));
            setObjectReleaser = md.AddMemberReference(memoryType, md.GetOrAddString("SetObjectReleaser"), md.GetOrAddBlob(setSig));
        }
        var body = new BlobBuilder(); var writer = new MethodBodyStreamEncoder(body);
        var opcodes = new Dictionary<string, ILOpCode> {
            ["add"]=ILOpCode.Add, ["sub"]=ILOpCode.Sub, ["mul"]=ILOpCode.Mul, ["and"]=ILOpCode.And, ["or"]=ILOpCode.Or,
            ["add_ovf"]=ILOpCode.Add_ovf, ["mul_ovf"]=ILOpCode.Mul_ovf, ["ptr_eq"]=ILOpCode.Ceq,
            ["xor"]=ILOpCode.Xor, ["ceq"]=ILOpCode.Ceq, ["clt"]=ILOpCode.Clt, ["cgt"]=ILOpCode.Cgt,
            ["clt_un"]=ILOpCode.Clt_un, ["cgt_un"]=ILOpCode.Cgt_un, ["conv_i8"]=ILOpCode.Conv_i8,
            ["conv_u8"]=ILOpCode.Conv_u8, ["conv_i4"]=ILOpCode.Conv_i4, ["conv_i1"]=ILOpCode.Conv_i1,
            ["conv_i2"]=ILOpCode.Conv_i2, ["shl"]=ILOpCode.Shl, ["shr"]=ILOpCode.Shr, ["shr_un"]=ILOpCode.Shr_un,
            ["div"]=ILOpCode.Div, ["div_un"]=ILOpCode.Div_un, ["rem"]=ILOpCode.Rem, ["rem_un"]=ILOpCode.Rem_un,
            ["fadd"]=ILOpCode.Add, ["fsub"]=ILOpCode.Sub, ["fmul"]=ILOpCode.Mul, ["fdiv"]=ILOpCode.Div, ["frem"]=ILOpCode.Rem,
            ["fneg"]=ILOpCode.Neg, ["conv_r4"]=ILOpCode.Conv_r4, ["conv_r8"]=ILOpCode.Conv_r8, ["conv_r_un"]=ILOpCode.Conv_r_un,
            ["conv_u4"]=ILOpCode.Conv_u4, ["neg"]=ILOpCode.Neg, ["ret"]=ILOpCode.Ret
        };
        int nextParam = 1;
        int nextSig = 0;
        var debugMethods = new List<DebugMethod>();
        foreach (var m in methods) {
            var flow = new ControlFlowBuilder();
            var il = new InstructionEncoder(new BlobBuilder(), flow);
            var labels = new Dictionary<int, LabelHandle>();
            var points = new List<Point>();
            int pending = -1;
            if (m.Name is "Main" or ".cctor") { il.Call(getUtf8); il.Call(setUtf8); }
            foreach (var w in m.Code) if (w[0] == "label") labels.Add(N(w[1]), il.DefineLabel());
            foreach (var w in m.Code) {
                if (w[0] == "loc") {
                    if (module.DocumentPath == null || w.Length != 2) throw new InvalidDataException("bad sequence point");
                    int lineNo = N(w[1]);
                    if (lineNo < 0 || lineNo >= 0xFEEFEE) throw new InvalidDataException("bad sequence point");
                    pending = lineNo;
                    continue;
                }
                if (w[0] != "label" && w[0] != "finally" && pending >= 0) {
                    int at = il.Offset;
                    if (points.Count > 0 && points[^1].Offset == at) points[^1] = new Point(at, pending);
                    else if (points.Count == 0 || points[^1].Offset < at) points.Add(new Point(at, pending));
                    else throw new InvalidDataException("sequence point offsets must increase");
                    pending = -1;
                }
                switch (w[0]) {
                    case "label": il.MarkLabel(labels[N(w[1])]); break;
                    case "ldloc": il.LoadLocal(N(w[1])); break;
                    case "ldglob": case "stglob":
                        int fieldId = N(w[1]);
                        if (fieldId < 0 || fieldId >= fields.Count) throw new InvalidDataException("bad field reference");
                        il.OpCode(w[0] == "ldglob" ? ILOpCode.Ldsfld : ILOpCode.Stsfld);
                        il.Token(MetadataTokens.FieldDefinitionHandle(fieldId + 1));
                        break;
                    case "stloc": il.StoreLocal(N(w[1])); break;
                    case "ldarg": il.LoadArgument(N(w[1])); break;
                    case "ldc4": il.LoadConstantI4(N(w[1])); break;
                    case "ldc8": il.LoadConstantI8(L(w[1])); break;
                    case "ldnull": il.LoadConstantI8(0); break;
                    case "ldc_r4": il.LoadConstantR4(BitConverter.Int32BitsToSingle(N(w[1]))); break;
                    case "ldc_r8": il.LoadConstantR8(BitConverter.Int64BitsToDouble(L(w[1]))); break;
                    case "ldstr": il.LoadString(md.GetOrAddUserString(w[1] == "-" ? "" : Encoding.UTF8.GetString(Convert.FromHexString(w[1])))); break;
                    case "call":
                        var id = N(w[1]); if (id < 0 || id >= methods.Count) throw new InvalidDataException("bad method reference");
                        il.Call(MetadataTokens.MethodDefinitionHandle(id + 1)); break;
                    case "bcl":
                        if (w.Length != 2 || !bclMembers.TryGetValue(w[1], out var bcl))
                            throw new InvalidDataException("unknown BCL call " + (w.Length > 1 ? w[1] : ""));
                        il.Call(bcl); break;
                    case "objrel":
                        if (objectReleaseCtor.IsNil || setObjectReleaser.IsNil) throw new InvalidDataException("object releaser without memory runtime");
                        int rel = N(w[1]); if (rel < 0 || rel >= methods.Count) throw new InvalidDataException("bad object releaser");
                        il.OpCode(ILOpCode.Ldnull);
                        il.OpCode(ILOpCode.Ldftn);
                        il.Token(MetadataTokens.MethodDefinitionHandle(rel + 1));
                        il.OpCode(ILOpCode.Newobj);
                        il.Token(objectReleaseCtor);
                        il.Call(setObjectReleaser);
                        break;
                    case "printi8": il.Call(printi8); break;
                    case "printstr": il.Call(printstr); break;
                    case "newline": il.LoadConstantI4('\n'); il.Call(newline); break;
                    case "divzero":
                        il.LoadString(md.GetOrAddUserString("/ by zero"));
                        il.OpCode(ILOpCode.Newobj); il.Token(arithmeticCtor);
                        il.OpCode(ILOpCode.Throw);
                        break;
                    case "br": il.Branch(ILOpCode.Br, labels[N(w[1])]); break;
                    case "brtrue": il.Branch(ILOpCode.Brtrue, labels[N(w[1])]); break;
                    case "brfalse": il.Branch(ILOpCode.Brfalse, labels[N(w[1])]); break;
                    case "leave": il.Branch(ILOpCode.Leave, labels[N(w[1])]); break;
                    case "endfinally": il.OpCode(ILOpCode.Endfinally); break;
                    case "finally":
                        if (w.Length != 5) throw new InvalidDataException("bad finally region");
                        flow.AddFinallyRegion(labels[N(w[1])], labels[N(w[2])], labels[N(w[3])], labels[N(w[4])]);
                        break;
                    default:
                        if (w[0] == "loc") throw new InvalidDataException("bad sequence point");
                        if (memoryMembers.TryGetValue(w[0], out var call)) {
                            il.Call(call);
                            // ArrayBounds always throws. Make the terminating
                            // edge explicit to the CLI verifier, too.
                            if (w[0] is "memarrayoob" or "memthrowknown" or "mempanic" or "mempanictext" or "membadstep" or "memexcthrow") { il.OpCode(ILOpCode.Ldnull); il.OpCode(ILOpCode.Throw); }
                        } else il.OpCode(opcodes[w[0]]);
                        break;
                }
            }
            if (pending >= 0) throw new InvalidDataException("sequence point past the last instruction in " + m.Name);
            StandaloneSignatureHandle localSig = default;
            int localRid = 0;
            if (m.Locals.Length != 0) {
                var b = new BlobBuilder(); var locals = new BlobEncoder(b).LocalVariableSignature(m.Locals.Length);
                foreach (var l in m.Locals) Type(locals.AddVariable().Type(), l);
                localSig = md.AddStandaloneSignature(md.GetOrAddBlob(b));
                localRid = ++nextSig;
            }
            int codeSize = il.Offset;
            foreach (var point in points)
                if (point.Offset < 0 || point.Offset >= codeSize) throw new InvalidDataException("sequence point outside " + m.Name);
            int maxStack = StackDepth(m, methods, fields);
            foreach (var word in m.Code) if (word[0] == "objrel") { maxStack = Math.Max(maxStack, 2); break; }
            int offset = writer.AddMethodBody(il, maxStack, localSig, MethodBodyAttributes.InitLocals);
            var access = m.Visibility == "public" ? MethodAttributes.Public : MethodAttributes.Assembly;
            if (m.Name == ".cctor")
                access = MethodAttributes.Private | MethodAttributes.SpecialName | MethodAttributes.RTSpecialName;
            int firstParam = nextParam;
            foreach (var p in m.Parameters.OrderBy(p => p.Index)) {
                md.AddParameter(ParameterAttributes.None, md.GetOrAddString(p.Name), p.Index + 1);
                nextParam++;
            }
            md.AddMethodDefinition(access | MethodAttributes.Static | MethodAttributes.HideBySig,
                MethodImplAttributes.IL | MethodImplAttributes.Managed, md.GetOrAddString(m.Name), Sig(md, m.Ret, m.Args),
                offset, MetadataTokens.ParameterHandle(firstParam));
            debugMethods.Add(new DebugMethod(points, localRid, codeSize, m.LocalNames));
        }
        md.AddTypeDefinition(TypeAttributes.NotPublic, default, md.GetOrAddString("<Module>"), default,
            MetadataTokens.FieldDefinitionHandle(1), MetadataTokens.MethodDefinitionHandle(1));
        // Empty public types name the Kotlin classes. They share Program's field and method start, so the
        // range before Program is empty: the values themselves stay logical handles, not CLI fields.
        foreach (var name in module.Klasses)
            md.AddTypeDefinition(TypeAttributes.Public | TypeAttributes.Abstract | TypeAttributes.Sealed,
                default, md.GetOrAddString(name), obj, MetadataTokens.FieldDefinitionHandle(1), MetadataTokens.MethodDefinitionHandle(1));
        md.AddTypeDefinition(TypeAttributes.Public | TypeAttributes.Abstract | TypeAttributes.Sealed,
            module.Klasses.Contains("Program") ? md.GetOrAddString("ZKotlin") : default, md.GetOrAddString("Program"), obj, MetadataTokens.FieldDefinitionHandle(1), MetadataTokens.MethodDefinitionHandle(1));
        byte[]? pdbBytes = null;
        DebugDirectoryBuilder? debugDir = null;
        if (module.DocumentPath != null) {
            var pdb = new MetadataBuilder();
            // Not a C# or VB language id. Debuggers use the sequence points; the id only names the producer.
            var language = new Guid("6a6b6f74-6c69-4e00-8b6b-6f746c696e31");
            var hashAlg = new Guid("8829d00f-11b8-4213-878b-770e8597ac16");
            var doc = pdb.AddDocument(pdb.GetOrAddDocumentName(module.DocumentPath), pdb.GetOrAddGuid(hashAlg),
                pdb.GetOrAddBlob(module.DocumentHash!), pdb.GetOrAddGuid(language));
            for (int i = 0; i < methods.Count; i++) {
                var info = debugMethods[i];
                if (info.Points.Count == 0) { pdb.AddMethodDebugInformation(default, default); continue; }
                var encoded = new BlobBuilder();
                EncodePoints(encoded, info.LocalRid, info.Points);
                pdb.AddMethodDebugInformation(doc, pdb.GetOrAddBlob(encoded));
            }
            // A scope with no names still needs the next scope's variable row. A zero there would
            // end the previous run one row early (the reader treats the next row's list as the end).
            int nextVariable = 1;
            var variableStart = new int[methods.Count];
            for (int i = 0; i < methods.Count; i++) {
                if (debugMethods[i].Names.Count == 0) continue;
                variableStart[i] = nextVariable;
                nextVariable += debugMethods[i].Names.Count;
            }
            int sentinel = nextVariable == 1 ? 0 : nextVariable;
            for (int i = methods.Count - 1; i >= 0; i--)
                if (variableStart[i] == 0) variableStart[i] = i + 1 < methods.Count ? variableStart[i + 1] : sentinel;
            for (int i = 0; i < methods.Count; i++) {
                var info = debugMethods[i];
                if (info.CodeSize <= 0) throw new InvalidDataException("empty method body");
                foreach (var local in info.Names.OrderBy(n => n.Index))
                    pdb.AddLocalVariable(LocalVariableAttributes.None, local.Index, pdb.GetOrAddString(local.Name));
                var list = variableStart[i] == 0 ? default : MetadataTokens.LocalVariableHandle(variableStart[i]);
                pdb.AddLocalScope(MetadataTokens.MethodDefinitionHandle(i + 1), default, list, default, 0, info.CodeSize);
            }
            var portable = new PortablePdbBuilder(pdb, md.GetRowCounts(), MetadataTokens.MethodDefinitionHandle(1), ContentId);
            var pdbBlob = new BlobBuilder();
            var contentId = portable.Serialize(pdbBlob);
            pdbBytes = pdbBlob.ToArray();
            debugDir = new DebugDirectoryBuilder();
            debugDir.AddCodeViewEntry(pdbName!, contentId, 0x0100);
        }
        var pe = new ManagedPEBuilder(new PEHeaderBuilder(imageCharacteristics: Characteristics.ExecutableImage | Characteristics.Dll),
            new MetadataRootBuilder(md), body, debugDirectoryBuilder: debugDir, entryPoint: MetadataTokens.MethodDefinitionHandle(1), flags: CorFlags.ILOnly);
        var blob = new BlobBuilder(); pe.Serialize(blob);
        // The COFF timestamp is the wall clock. Zero it so the image depends only on the CIL.
        // The debug-directory timestamp is the PDB content id, not the clock. Zeroing it makes
        // the runtime omit source lines, so it stays as the assembler wrote it.
        var bytes = blob.ToArray();
        int lfanew = BitConverter.ToInt32(bytes, 0x3C);
        bytes[lfanew + 8] = bytes[lfanew + 9] = bytes[lfanew + 10] = bytes[lfanew + 11] = 0;
        if (pdbBytes != null)
            File.WriteAllBytes(Path.ChangeExtension(output, ".pdb"), pdbBytes);
        using var stream = new FileStream(output, FileMode.CreateNew, FileAccess.Write);
        stream.Write(bytes);
    }
    record Point(int Offset, int Line);
    record DebugMethod(List<Point> Points, int LocalRid, int CodeSize, List<NamedSlot> Names);
    // Portable PDB sequence-point blob. One document lives on the method-debug row, so no document
    // record is required. A line of 0 is the hidden point (delta lines and columns both zero).
    static void EncodePoints(BlobBuilder blob, int localRid, List<Point> points)
    {
        blob.WriteCompressedInteger(localRid);
        int previousOffset = 0;
        int previousLine = -1;
        int previousColumn = 0;
        for (int i = 0; i < points.Count; i++) {
            var point = points[i];
            int delta = point.Offset - previousOffset;
            if (i > 0 && delta <= 0) throw new InvalidDataException("sequence point offsets must increase");
            blob.WriteCompressedInteger(delta);
            previousOffset = point.Offset;
            if (point.Line == 0) {
                blob.WriteCompressedInteger(0);
                blob.WriteCompressedInteger(0);
                continue;
            }
            blob.WriteCompressedInteger(0);
            blob.WriteCompressedInteger(1);
            if (previousLine < 0) {
                blob.WriteCompressedInteger(point.Line);
                blob.WriteCompressedInteger(1);
            } else {
                blob.WriteCompressedSignedInteger(point.Line - previousLine);
                blob.WriteCompressedSignedInteger(1 - previousColumn);
            }
            previousLine = point.Line;
            previousColumn = 1;
        }
    }
    static BlobContentId ContentId(IEnumerable<Blob> blobs)
    {
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        foreach (var blob in blobs) hash.AppendData(blob.GetBytes().AsSpan());
        var digest = hash.GetHashAndReset();
        return new BlobContentId(new Guid(digest.AsSpan(0, 16)), BitConverter.ToUInt32(digest, 16));
    }
}
