@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package zkotlin

import kotlinx.cinterop.*
import platform.posix.*
import zkotlin.dotnet.CilBackend

/** Scalar CLR lane requires the SDK only at build time, and the framework at run time. */
internal fun linkDotnet(ir: String, output: String, runtime: String) {
    if (!output.endsWith(".dll")) throw CompileError("dotnet output must end in .dll")
    val config = output.removeSuffix(".dll") + ".runtimeconfig.json"
    if (access(output, F_OK) == 0 || access(config, F_OK) == 0)
        throw CompileError("dotnet scalar prototype requires unused output and runtimeconfig paths")
    // Lower before running an external tool or publishing anything.
    val protocol = CilBackend(ir).generate()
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
        execChecked(listOf(dotnet, "$tmp/tool/CilAssembler.dll", "$tmp/program.cil", "$tmp/program.dll"))
        writeFile("$tmp/runtimeconfig.json", """
            {"runtimeOptions":{"tfm":"net10.0","framework":{"name":"Microsoft.NETCore.App","version":"10.0.0"}}}
        """.trimIndent() + "\n")
        // Hard-link publication is exclusive: do not overwrite pre-existing outputs,
        // including paths created while the compiler ran. The owned stage is on the
        // same filesystem. A successful DLL publication always has its sidecar.
        if (link("$tmp/runtimeconfig.json", config) != 0) throw CompileError("cannot publish $config")
        if (link("$tmp/program.dll", output) != 0)
            throw CompileError("cannot publish $output (fresh sidecar retained at $config)")
        // Do not delete a public pathname after a race; only our private stage is disposable.
    } finally {
        removeTree(tmp)
    }
}
