using System;
using System.Linq;
using System.Reflection;
using System.Reflection.Metadata;
using System.Reflection.PortableExecutable;

// Reads a zkotlin dotnet DLL and prints the metadata names of Kotlin classes.
// Those types have no fields and no methods: the instances are logical handles
// inside Program, not CLI objects, and the assembly has no PInvoke.
static class MetaTypes
{
    static int Main(string[] args)
    {
        if (args.Length != 1) return 2;
        using var stream = System.IO.File.OpenRead(args[0]);
        using var pe = new PEReader(stream);
        var reader = pe.GetMetadataReader();
        foreach (var handle in reader.MethodDefinitions)
        {
            var method = reader.GetMethodDefinition(handle);
            if ((method.Attributes & MethodAttributes.PinvokeImpl) != 0)
            {
                Console.Error.WriteLine("pinvoke");
                return 1;
            }
        }
        foreach (var handle in reader.TypeDefinitions)
        {
            var type = reader.GetTypeDefinition(handle);
            var name = reader.GetString(type.Name);
            if (name is "<Module>" or "Program") continue;
            if (type.GetFields().Any() || type.GetMethods().Any())
            {
                Console.Error.WriteLine("members " + name);
                return 1;
            }
            Console.WriteLine(name);
        }
        return 0;
    }
}
