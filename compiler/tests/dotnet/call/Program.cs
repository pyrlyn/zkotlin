using System;
using System.Linq;
using System.Reflection;

// Loads the Kotlin assembly by path and calls its public exports.
// SignatureCheck is what makes a missing or mistyped export fail this C# build;
// it is not invoked, so the host does not have to resolve that reference up front.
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
    static int Touch() => Program.answer() + Program.answer(0) + Program.unused();
}
