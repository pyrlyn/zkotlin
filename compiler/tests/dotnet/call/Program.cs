using System;
using System.Linq;
using System.Reflection;

// Loads the Kotlin assembly by path and calls its public exports.
static class CallExport
{
    static int Main(string[] args)
    {
        var program = Assembly.LoadFrom(args[0]).GetType("Program");
        if (program == null) return 1;
        if (Call(program, "answer") != 42) return 2;
        if (Call(program, "answer", 6) != 7) return 3;
        if (Call(program, "unused") != 5) return 4;
        var flags = BindingFlags.Public | BindingFlags.Static | BindingFlags.DeclaredOnly;
        if (program.GetMethods(flags).Any(m => m.Name.StartsWith("zk."))) return 5;
        var hidden = BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.DeclaredOnly;
        if (!program.GetMethods(hidden).Any(m => m.Name.StartsWith("zk."))) return 6;
        if (!SignatureCheck.Touch()) throw new Exception("uninitialized or reset globals");
        if (program.GetMethod("helper", flags) != null || program.GetMethod("answer", new[] { typeof(long) }) != null)
            throw new Exception("non-public declaration exported");
        return 0;
    }

    static int Call(Type program, string name, params object[] values)
    {
        var types = new Type[values.Length];
        for (int i = 0; i < values.Length; i++) types[i] = values[i].GetType();
        var method = program.GetMethod(name, types);
        if (method == null) return -1;
        return (int)method.Invoke(null, values);
    }
}

static class SignatureCheck
{
    // Resolve the compiled reference only after LoadFrom has loaded the DLL.
    [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)]
    public static bool Touch() => Program.next() == 41 && Program.next() == 42 &&
        Program.answer() == 42 && Program.answer(0) == 1 && Program.unused() == 5;
}
