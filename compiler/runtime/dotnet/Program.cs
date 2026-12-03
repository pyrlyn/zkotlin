// The Kotlin backend lowers instructions; this package-free SDK utility serializes
// CIL, metadata and a portable managed PE using System.Reflection.Metadata.
using System.Globalization;
using System.Reflection;
using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;
using System.Reflection.PortableExecutable;
using System.Text;

static class CilAssembler
{
    record Method(int Id, string Name, string Ret, string[] Args, string[] Locals, List<string[]> Code);

    static string[] Types(string s) => s == "-" ? [] : s.Split(',');
    static int N(string s) => int.Parse(s, CultureInfo.InvariantCulture);
    static long L(string s) => long.Parse(s, CultureInfo.InvariantCulture);
    static void Type(SignatureTypeEncoder t, string type)
    {
        switch(type) {
            case "i4": t.Int32(); break;
            case "i8": t.Int64(); break;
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
    static List<Method> Read(string path)
    {
        var lines = File.ReadAllLines(path);
        if (lines.Length == 0 || lines[0] != "zkotlin-cil-v1") throw new InvalidDataException("bad IR version");
        var methods = new List<Method>();
        Method? cur = null;
        foreach (var line in lines.Skip(1)) {
            var w = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (w.Length == 0) continue;
            if (w[0] == "method") {
                if (cur != null || w.Length != 6 || N(w[1]) != methods.Count) throw new InvalidDataException("bad method header");
                cur = new Method(N(w[1]), w[2], w[3], Types(w[4]), Types(w[5]), []);
            } else if (w[0] == "end") {
                methods.Add(cur ?? throw new InvalidDataException("orphan end"));
                cur = null;
            } else (cur ?? throw new InvalidDataException("orphan instruction")).Code.Add(w);
        }
        if (cur != null || methods.Count == 0 || methods[0].Ret != "void" || methods[0].Args.Length != 0)
            throw new InvalidDataException("bad entry point");
        return methods;
    }
    static int Main(string[] args)
    {
        if (args.Length != 2) return 2;
        try { Write(Read(args[0]), args[1]); return 0; }
        catch (Exception e) { Console.Error.WriteLine("dotnet CIL assembly: " + e.Message); return 1; }
    }
    static void Write(List<Method> methods, string output)
    {
        var md = new MetadataBuilder();
        string asm = "ZKotlinProgram";
        md.AddModule(0, md.GetOrAddString(asm + ".dll"), md.GetOrAddGuid(Guid.NewGuid()), default, default);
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
        var newline = md.AddMemberReference(console, md.GetOrAddString("WriteLine"), Sig(md, "void", []));
        var body = new BlobBuilder(); var writer = new MethodBodyStreamEncoder(body);
        var opcodes = new Dictionary<string, ILOpCode> {
            ["add"]=ILOpCode.Add, ["sub"]=ILOpCode.Sub, ["mul"]=ILOpCode.Mul, ["and"]=ILOpCode.And, ["or"]=ILOpCode.Or,
            ["xor"]=ILOpCode.Xor, ["ceq"]=ILOpCode.Ceq, ["clt"]=ILOpCode.Clt, ["cgt"]=ILOpCode.Cgt,
            ["clt_un"]=ILOpCode.Clt_un, ["cgt_un"]=ILOpCode.Cgt_un, ["conv_i8"]=ILOpCode.Conv_i8,
            ["conv_u8"]=ILOpCode.Conv_u8, ["conv_i4"]=ILOpCode.Conv_i4, ["neg"]=ILOpCode.Neg, ["ret"]=ILOpCode.Ret
        };
        foreach (var m in methods) {
            var il = new InstructionEncoder(new BlobBuilder(), new ControlFlowBuilder());
            var labels = new Dictionary<int, LabelHandle>();
            foreach (var w in m.Code) if (w[0] == "label") labels.Add(N(w[1]), il.DefineLabel());
            foreach (var w in m.Code) {
                switch (w[0]) {
                    case "label": il.MarkLabel(labels[N(w[1])]); break;
                    case "ldloc": il.LoadLocal(N(w[1])); break;
                    case "stloc": il.StoreLocal(N(w[1])); break;
                    case "ldarg": il.LoadArgument(N(w[1])); break;
                    case "ldc4": il.LoadConstantI4(N(w[1])); break;
                    case "ldc8": il.LoadConstantI8(L(w[1])); break;
                    case "ldstr": il.LoadString(md.GetOrAddUserString(w[1] == "-" ? "" : Encoding.UTF8.GetString(Convert.FromHexString(w[1])))); break;
                    case "call":
                        var id = N(w[1]); if (id < 0 || id >= methods.Count) throw new InvalidDataException("bad method reference");
                        il.Call(MetadataTokens.MethodDefinitionHandle(id + 1)); break;
                    case "printi8": il.Call(printi8); break;
                    case "printstr": il.Call(printstr); break;
                    case "newline": il.Call(newline); break;
                    case "br": il.Branch(ILOpCode.Br, labels[N(w[1])]); break;
                    case "brtrue": il.Branch(ILOpCode.Brtrue, labels[N(w[1])]); break;
                    default: il.OpCode(opcodes[w[0]]); break;
                }
            }
            StandaloneSignatureHandle localSig = default;
            if (m.Locals.Length != 0) {
                var b = new BlobBuilder(); var locals = new BlobEncoder(b).LocalVariableSignature(m.Locals.Length);
                foreach (var l in m.Locals) Type(locals.AddVariable().Type(), l);
                localSig = md.AddStandaloneSignature(md.GetOrAddBlob(b));
            }
            // Each lowered statement restores an empty stack. Max stack covers the
            // largest direct call arity plus the binary/comparison operations.
            int maxStack = Math.Max(2, methods.Max(x => x.Args.Length));
            int offset = writer.AddMethodBody(il, maxStack, localSig, MethodBodyAttributes.InitLocals);
            md.AddMethodDefinition(MethodAttributes.Public | MethodAttributes.Static | MethodAttributes.HideBySig,
                MethodImplAttributes.IL | MethodImplAttributes.Managed, md.GetOrAddString(m.Name), Sig(md, m.Ret, m.Args),
                offset, MetadataTokens.ParameterHandle(1));
        }
        md.AddTypeDefinition(TypeAttributes.NotPublic, default, md.GetOrAddString("<Module>"), default,
            MetadataTokens.FieldDefinitionHandle(1), MetadataTokens.MethodDefinitionHandle(1));
        md.AddTypeDefinition(TypeAttributes.Public | TypeAttributes.Abstract | TypeAttributes.Sealed | TypeAttributes.BeforeFieldInit,
            default, md.GetOrAddString("Program"), obj, MetadataTokens.FieldDefinitionHandle(1), MetadataTokens.MethodDefinitionHandle(1));
        var pe = new ManagedPEBuilder(new PEHeaderBuilder(imageCharacteristics: Characteristics.ExecutableImage | Characteristics.Dll),
            new MetadataRootBuilder(md), body, entryPoint: MetadataTokens.MethodDefinitionHandle(1), flags: CorFlags.ILOnly);
        var blob = new BlobBuilder(); pe.Serialize(blob);
        using var stream = new FileStream(output, FileMode.CreateNew, FileAccess.Write);
        blob.WriteContentTo(stream);
    }
}
