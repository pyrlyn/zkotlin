@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package zkotlin

import kotlinx.cinterop.*
import platform.posix.*
import zkotlin.dotnet.CilBackend
import zkotlin.dotnet.CilSource

/** `ZKOTLIN_CLR_PHASES=1` prints frontend, lower, assemble, and link durations on stderr. */
private fun clrPhasesOn(): Boolean = getenv("ZKOTLIN_CLR_PHASES")?.toKString() == "1"

private fun monoNs(): Long = memScoped {
    val ts = alloc<timespec>()
    // Darwin's clockid_t is unsigned. Linux's is signed. convert() follows the parameter.
    if (clock_gettime(CLOCK_MONOTONIC.convert(), ts.ptr) != 0) 0L
    else ts.tv_sec * 1_000_000_000L + ts.tv_nsec
}

internal fun clrMark(): Long = if (clrPhasesOn()) monoNs() else 0L

internal fun clrPhase(name: String, start: Long) {
    if (!clrPhasesOn()) return
    fprintf(stderr, "clr-phase %s\n", "$name=${monoNs() - start}")
}

/** Scalar CLR lane requires the SDK only at build time, and the framework at run time. */
internal fun linkDotnet(ir: String, output: String, runtime: String, exports: Set<String>, source: String, sourcePath: String) {
    if (!output.endsWith(".dll")) throw CompileError("dotnet output must end in .dll")
    val config = output.removeSuffix(".dll") + ".runtimeconfig.json"
    val manifest = output.removeSuffix(".dll") + ".deps.json"
    val pdb = output.removeSuffix(".dll") + ".pdb"
    if (access(output, F_OK) == 0 || access(config, F_OK) == 0 || access(manifest, F_OK) == 0 || access(pdb, F_OK) == 0)
        throw CompileError("dotnet output, runtimeconfig, dependency manifest and pdb paths must be unused")
    // Lower before running an external tool or publishing anything.
    val bytes = readBytes(source)
    val lower = clrMark()
    val protocol = CilBackend(ir, exports, CilSource(sourcePath, sha256Hex(bytes))).generate()
    clrPhase("lower_ns", lower)
    val usesMemory = protocol.lineSequence().any { it == "memory" }
    val assemble = clrMark()
    val dotnet = onPath("dotnet") ?: throw CompileError(".NET SDK 10 is required on PATH")
    // The first use of an SDK otherwise installs an HTTPS development certificate for the user. An explicit choice wins.
    for (name in listOf("DOTNET_NOLOGO", "DOTNET_CLI_TELEMETRY_OPTOUT")) setenv(name, "1", 0)
    setenv("DOTNET_GENERATE_ASPNET_CERTIFICATE", "false", 0)
    val sdk = dotnetSdk(dotnet)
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
        // A memory program additionally needs the small package-free managed runtime assembly.
        // Its name is a hash of its sources and the SDK that compiles them, so equal programs publish
        // equal bytes and programs in one directory share the file.
        var memoryAssembly: String? = null
        if (usesMemory) {
            val sources = listOf("LogicalMemory.cs", "LogicalStrings.cs", "LogicalFormatting.cs", "LogicalLists.cs", "LogicalMaps.cs", "LogicalExceptions.cs", "MemoryRuntime.csproj")
            val identity = StringBuilder("sdk $sdk\n")
            mkdirs("$tmp/memory")
            for (n in sources) {
                if (access("$rt/memory/$n", F_OK) != 0) throw CompileError("dotnet memory runtime source missing: $n")
                val content = readBytes("$rt/memory/$n")
                writeFileBytes("$tmp/memory/$n", content)
                identity.append(n).append(' ').append(sha256Hex(content)).append('\n')
            }
            val name = "ZKotlin.Runtime." + sha256Hex(identity.toString().encodeToByteArray()).take(16)
            writeFileBytes("$tmp/memory/NuGet.Config", readBytes("$rt/NuGet.Config"))
            execChecked(listOf(dotnet, "build", "$tmp/memory/MemoryRuntime.csproj", "--configuration", "Release",
                "--disable-build-servers", "--nologo", "-p:AssemblyName=$name", "-o", "$tmp/memory-out"))
            memoryAssembly = name
        }
        val dllName = output.substringAfterLast('/')
        val pdbName = dllName.removeSuffix(".dll") + ".pdb"
        val assembleArgs = listOf(dotnet, "$tmp/tool/CilAssembler.dll", "$tmp/program.cil", "$tmp/program.dll")
        execChecked((if (memoryAssembly == null) assembleArgs else assembleArgs + memoryAssembly) + pdbName)
        clrPhase("assemble_ns", assemble)
        val linkMark = clrMark()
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
            val fresh = "$tmp/memory-out/$memoryFile"
            val shared = "$parent/$memoryFile"
            // An earlier program may have published this runtime. Reuse only the same bytes and never replace the file.
            if (link(fresh, shared) != 0) {
                if (errno != EEXIST) throw CompileError("cannot publish private dotnet runtime $shared")
                if (!readBytes(shared).contentEquals(readBytes(fresh)))
                    throw CompileError("private dotnet runtime $shared exists with other contents; use another output directory")
            }
        }
        if (link("$tmp/deps.json", manifest) != 0) throw CompileError("cannot publish $manifest")
        if (link("$tmp/runtimeconfig.json", config) != 0) throw CompileError("cannot publish $config")
        if (link("$tmp/program.pdb", pdb) != 0) throw CompileError("cannot publish $pdb")
        if (link("$tmp/program.dll", output) != 0)
            throw CompileError("cannot publish $output (fresh sidecars retained at $config, $manifest and $pdb)")
        clrPhase("link_ns", linkMark)
        // Do not delete a public pathname after a race; only our private stage is disposable.
    } finally {
        removeTree(tmp)
    }
}

/** Version of the SDK [dotnet] selects here; [CompileError] when there is none or it cannot target net10.0. */
private fun dotnetSdk(dotnet: String): String {
    val version = execLine(listOf(dotnet, "--version"))
        ?: throw CompileError(".NET SDK 10 is required: `$dotnet --version` found no SDK (a runtime alone is not enough, and a global.json can select a missing one)")
    if ((version.substringBefore('.').toIntOrNull() ?: 0) < 10)
        throw CompileError(".NET SDK 10 is required, but `$dotnet --version` is $version")
    return version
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

/** SHA-256 of the source document, lowercase hex. No extra dependency: the PDB checksum is this digest. */
private infix fun Int.rotateR(bits: Int) = rotateRight(bits)

private fun sha256Hex(data: ByteArray): String {
    val k = intArrayOf(
        0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
        -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
        -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
        -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0x0bf1ca7b, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e
    )
    var h0 = 0x6a09e667; var h1 = -0x4498517b; var h2 = 0x3c6ef372; var h3 = -0x5ab00ac6
    var h4 = 0x510e527f; var h5 = -0x64fa9774; var h6 = 0x1f83d9ab; var h7 = 0x5be0cd19
    val bitLen = data.size.toLong() * 8
    val pad = (data.size + 9 + 63) / 64 * 64
    val msg = ByteArray(pad)
    data.copyInto(msg)
    msg[data.size] = 0x80.toByte()
    for (i in 0 until 8) msg[pad - 1 - i] = ((bitLen ushr (8 * i)) and 0xff).toByte()
    val w = IntArray(64)
    var off = 0
    while (off < pad) {
        for (i in 0 until 16) {
            val p = off + i * 4
            w[i] = ((msg[p].toInt() and 0xff) shl 24) or ((msg[p + 1].toInt() and 0xff) shl 16) or
                ((msg[p + 2].toInt() and 0xff) shl 8) or (msg[p + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val x = w[i - 15]; val y = w[i - 2]
            val s0 = (x rotateR 7) xor (x rotateR 18) xor (x ushr 3)
            val s1 = (y rotateR 17) xor (y rotateR 19) xor (y ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = h0; var b = h1; var c = h2; var d = h3; var e = h4; var f = h5; var g = h6; var h = h7
        for (i in 0 until 64) {
            val s1 = (e rotateR 6) xor (e rotateR 11) xor (e rotateR 25)
            val ch = (e and f) xor (e.inv() and g)
            val t1 = h + s1 + ch + k[i] + w[i]
            val s0 = (a rotateR 2) xor (a rotateR 13) xor (a rotateR 22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + maj
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        h0 += a; h1 += b; h2 += c; h3 += d; h4 += e; h5 += f; h6 += g; h7 += h
        off += 64
    }
    return intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7).joinToString("") { word ->
        (3 downTo 0).joinToString("") { ((word ushr (it * 8)) and 0xff).toString(16).padStart(2, '0') }
    }
}
