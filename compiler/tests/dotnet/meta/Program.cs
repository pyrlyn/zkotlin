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
        var entry = Assembly.LoadFile(System.IO.Path.GetFullPath(args[0])).EntryPoint;
        if (entry == null || !entry.IsStatic || entry.Name != "Main" ||
            entry.ReturnType != typeof(void) || entry.GetParameters().Length != 0) return 1;
        var host = entry.DeclaringType!.FullName;
        if (host != "Program" && host != "ZKotlin.Program") return 1;
        var names = new System.Collections.Generic.HashSet<string>();
        foreach (var handle in reader.MethodDefinitions)
        {
            var method = reader.GetMethodDefinition(handle);
            var vis = (method.Attributes & MethodAttributes.MemberAccessMask) == MethodAttributes.Public ? "public" : "assembly";
            Console.WriteLine($"method {vis} {reader.GetString(method.Name)} {Convert.ToHexString(reader.GetBlobBytes(method.Signature))}");
            if ((method.Attributes & MethodAttributes.PinvokeImpl) != 0)
            {
                Console.Error.WriteLine("pinvoke");
                return 1;
            }
        }
        foreach (var handle in reader.AssemblyReferences)
        {
            var asm = reader.GetAssemblyReference(handle);
            if (asm.PublicKeyOrToken.IsNil) continue;
            var token = Convert.ToHexString(reader.GetBlobBytes(asm.PublicKeyOrToken)).ToLowerInvariant();
            Console.WriteLine($"assemblyref {reader.GetString(asm.Name)} {asm.Version} {token}");
        }
        foreach (var handle in reader.MemberReferences)
        {
            var member = reader.GetMemberReference(handle);
            if (member.Parent.Kind != HandleKind.TypeReference) continue;
            var type = reader.GetTypeReference((TypeReferenceHandle)member.Parent);
            Console.WriteLine($"memberref {reader.GetString(type.Namespace)}.{reader.GetString(type.Name)}.{reader.GetString(member.Name)}");
        }
        foreach (var handle in reader.TypeDefinitions)
        {
            var type = reader.GetTypeDefinition(handle);
            var name = reader.GetString(type.Name);
            var fullName = type.Namespace.IsNil ? name : reader.GetString(type.Namespace) + "." + name;
            if (!names.Add(fullName)) {
                Console.Error.WriteLine("duplicate type " + name);
                return 1;
            }
            if (name == "<Module>" || fullName == host) continue;
            if ((type.Attributes & TypeAttributes.VisibilityMask) != TypeAttributes.Public) return 1;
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
