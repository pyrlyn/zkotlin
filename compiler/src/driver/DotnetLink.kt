@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package zkotlin

import kotlinx.cinterop.*
import platform.posix.*
import zkotlin.dotnet.CilBackend

/** Scalar CLR lane requires the SDK only at build time, and the framework at run time. */
internal fun linkDotnet(ir: String, output: String, runtime: String, exports: Set<String>) {
    if (!output.endsWith(".dll")) throw CompileError("dotnet output must end in .dll")
    val config = output.removeSuffix(".dll") + ".runtimeconfig.json"
    val manifest = output.removeSuffix(".dll") + ".deps.json"
    if (access(output, F_OK) == 0 || access(config, F_OK) == 0 || access(manifest, F_OK) == 0)
        throw CompileError("dotnet output, runtimeconfig and dependency manifest paths must be unused")
    // Lower before running an external tool or publishing anything.
    val protocol = CilBackend(ir, exports).generate()
    val usesMemory = protocol.lineSequence().any { it == "memory" }
    val dotnet = onPath("dotnet") ?: throw CompileError(".NET SDK 10 is required on PATH")
    val rt = runtime.substringBeforeLast('/', ".") + "/dotnet"
    for (n in listOf("Program.cs", "CilAssembler.csproj", "NuGet.Config"))
        if (access("$rt/$n", F_OK) != 0) throw CompileError("dotnet assembler source missing: $rt/$n")
    val parent = output.substringBeforeLast('/', ".").ifEmpty { "/" }
    val template = "$parent/.zkotlin-clr.XXXXXX".encodeToByteArray() + byteArrayOf(0)
    val tmp = template.usePinned { mkdtemp(it.addressOf(0))?.toKString() }
        ?: throw CompileError("cannot create private dotnet build directory")
    try {
        for (n in listOf("Program.cs", "CilAssembler.csproj", "NuGet.Config"))
            writeFileBytes("$tmp/$n", readBytes("$rt/$n"))
        writeFile("$tmp/program.cil", protocol)
        execChecked(listOf(dotnet, "build", "$tmp/CilAssembler.csproj", "--configuration", "Release",
            "--disable-build-servers", "--nologo", "-o", "$tmp/tool"))
        // A memory program additionally needs the small package-free managed
        // runtime assembly. Its name follows the exclusive private build token,
        // so independent outputs in one directory never overwrite a shared DLL.
        var memoryAssembly: String? = null
        if (usesMemory) {
            val token = tmp.substringAfterLast('.')
            if (!token.matches(Regex("[A-Za-z0-9]+"))) throw CompileError("invalid private dotnet runtime name")
            val name = "ZKotlin.Runtime.$token"
            mkdirs("$tmp/memory")
            for (n in listOf("LogicalMemory.cs", "LogicalStrings.cs", "LogicalFormatting.cs", "LogicalLists.cs", "LogicalMaps.cs", "LogicalExceptions.cs", "MemoryRuntime.csproj")) {
                if (access("$rt/memory/$n", F_OK) != 0) throw CompileError("dotnet memory runtime source missing: $n")
                writeFileBytes("$tmp/memory/$n", readBytes("$rt/memory/$n"))
            }
            writeFileBytes("$tmp/memory/NuGet.Config", readBytes("$rt/NuGet.Config"))
            execChecked(listOf(dotnet, "build", "$tmp/memory/MemoryRuntime.csproj", "--configuration", "Release",
                "--disable-build-servers", "--nologo", "-p:AssemblyName=$name", "-o", "$tmp/memory-out"))
            memoryAssembly = name
        }
        val assemble = listOf(dotnet, "$tmp/tool/CilAssembler.dll", "$tmp/program.cil", "$tmp/program.dll")
        execChecked(if (memoryAssembly == null) assemble else assemble + memoryAssembly)
        val dllName = output.substringAfterLast('/')
        writeFile("$tmp/runtimeconfig.json", """
            {"runtimeOptions":{"tfm":"net10.0","framework":{"name":"Microsoft.NETCore.App","version":"10.0.0"}}}
        """.trimIndent() + "\n")
        writeFile("$tmp/deps.json", dependencyManifest(dllName, memoryAssembly))
        // Hard-link publication is exclusive: do not overwrite pre-existing outputs,
        // including paths created while the compiler ran. The owned stage is on the
        // same filesystem. A successful DLL publication always has both sidecars.
        // The host still runs from the DLL and runtimeconfig alone; the manifest
        // names the framework target and, for a memory program, the private runtime.
        if (memoryAssembly != null) {
            val memoryFile = "$memoryAssembly.dll"
            if (link("$tmp/memory-out/$memoryFile", "$parent/$memoryFile") != 0)
                throw CompileError("cannot publish private dotnet runtime $parent/$memoryFile")
        }
        if (link("$tmp/deps.json", manifest) != 0) throw CompileError("cannot publish $manifest")
        if (link("$tmp/runtimeconfig.json", config) != 0) throw CompileError("cannot publish $config")
        if (link("$tmp/program.dll", output) != 0)
            throw CompileError("cannot publish $output (fresh sidecars retained at $config and $manifest)")
        // Do not delete a public pathname after a race; only our private stage is disposable.
    } finally {
        removeTree(tmp)
    }
}

/** Framework-dependent manifest. No NuGet packages; the private runtime is a file next to the DLL. */
private fun dependencyManifest(dllName: String, memoryAssembly: String?): String {
    val key = buildString {
        for (c in dllName) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c.code < 32 -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
    }
    val dependencies = if (memoryAssembly == null) "" else "\"dependencies\":{\"$memoryAssembly\":\"1.0.0\"},"
    val memoryTarget = if (memoryAssembly == null) "" else
        ",\"$memoryAssembly/1.0.0\":{\"runtime\":{\"$memoryAssembly.dll\":{}}}"
    val memoryLib = if (memoryAssembly == null) "" else
        ",\"$memoryAssembly/1.0.0\":{\"type\":\"reference\",\"serviceable\":false,\"sha512\":\"\"}"
    return "{\"runtimeTarget\":{\"name\":\".NETCoreApp,Version=v10.0\",\"signature\":\"\"}," +
        "\"compilationOptions\":{}," +
        "\"targets\":{\".NETCoreApp,Version=v10.0\":{\"ZKotlinProgram/1.0.0\":{$dependencies\"runtime\":{\"$key\":{}}}$memoryTarget}}," +
        "\"libraries\":{\"ZKotlinProgram/1.0.0\":{\"type\":\"project\",\"serviceable\":false,\"sha512\":\"\"}$memoryLib}}\n"
}
