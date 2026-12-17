using System;
using System.IO;
using System.Linq;
using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;
using System.Reflection.PortableExecutable;
using System.Security.Cryptography;

// Reads a Kotlin assembly and its Portable PDB. Exits 0 only when the document,
// sequence point, parameter, local and the absence of SourceLink all match.
static class PdbCheck
{
    static readonly Guid SourceLink = new Guid("CC110556-A091-4D38-9FEC-25AB9A351A6A");

    static int Main(string[] args)
    {
        if (args.Length != 4) return 2;
        string dll = args[0], source = args[1];
        int line = int.Parse(args[2]);
        string local = args[3];
        try
        {
            using var peStream = File.OpenRead(dll);
            using var pe = new PEReader(peStream);
            foreach (var entry in pe.ReadDebugDirectory())
            {
                if (entry.Type != DebugDirectoryEntryType.CodeView) continue;
                if (entry.Stamp == 0) return Fail("debug directory timestamp is zero");
                var cv = pe.ReadCodeViewDebugDirectoryData(entry);
                string pdbPath = Path.Combine(Path.GetDirectoryName(Path.GetFullPath(dll))!, Path.GetFileName(cv.Path));
                using var pdbStream = File.OpenRead(pdbPath);
                using var provider = MetadataReaderProvider.FromPortablePdbStream(pdbStream);
                var pdb = provider.GetMetadataReader();
                foreach (var handle in pdb.CustomDebugInformation)
                    if (pdb.GetGuid(pdb.GetCustomDebugInformation(handle).Kind) == SourceLink)
                        return Fail("SourceLink was embedded");
                bool foundLine = false, foundLocal = false, foundParam = false;
                var asm = pe.GetMetadataReader();
                string file = Path.GetFileName(source);
                foreach (var handle in pdb.MethodDebugInformation)
                {
                    var info = pdb.GetMethodDebugInformation(handle);
                    bool onLine = false;
                    foreach (var point in info.GetSequencePoints())
                    {
                        if (point.IsHidden || point.StartLine != line || point.EndColumn <= point.StartColumn) continue;
                        string name = pdb.GetString(pdb.GetDocument(point.Document).Name);
                        if (name == source || name == file || name.EndsWith("/" + file, StringComparison.Ordinal))
                            onLine = true;
                    }
                    if (!onLine) continue;
                    foundLine = true;
                    var method = MetadataTokens.MethodDefinitionHandle(MetadataTokens.GetRowNumber(handle));
                    foreach (var scope in pdb.GetLocalScopes(method))
                        foreach (var variable in pdb.GetLocalScope(scope).GetLocalVariables())
                            if (pdb.GetString(pdb.GetLocalVariable(variable).Name) == local) foundLocal = true;
                    foreach (var parameter in asm.GetMethodDefinition(method).GetParameters())
                        if (asm.GetString(asm.GetParameter(parameter).Name) == "left") foundParam = true;
                }
                if (!foundLine) return Fail("missing sequence point for line " + line);
                if (!pdb.LocalScopes.Any()) return Fail("missing local scope");
                if (!foundLocal) return Fail("missing local " + local);
                if (!foundParam) return Fail("missing parameter left");
                bool hash = false;
                byte[] expected = SHA256.HashData(File.ReadAllBytes(source));
                foreach (var handle in pdb.Documents)
                {
                    var doc = pdb.GetDocument(handle);
                    if (pdb.GetBlobBytes(doc.Hash).AsSpan().SequenceEqual(expected)) hash = true;
                }
                if (!hash) return Fail("document hash does not match the source");
                return 0;
            }
            return Fail("no CodeView debug directory");
        }
        catch (Exception e)
        {
            Console.Error.WriteLine(e);
            return 1;
        }
    }

    static int Fail(string message)
    {
        Console.Error.WriteLine(message);
        return 1;
    }
}
