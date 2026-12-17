package zkotlin.mutation

import java.math.BigDecimal
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import zkotlin.CompileError
import zkotlin.dotnet.CilBackend
import zkotlin.dotnet.CilSource

class CilCfgTest {
    @TempDir lateinit var temp: Path

    private fun process(vararg args: String): Pair<Int, String> {
        val log = Files.createTempFile(temp, "log", ".txt")
        val proc = ProcessBuilder(*args).directory(temp.toFile())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start()
        if (!proc.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            error("Timed out: ${args.toList()}")
        }
        return proc.exitValue() to Files.readString(log)
    }
    private fun run(vararg args: String): String {
        val (status, output) = process(*args)
        assertEquals(0, status, output)
        return output
    }

    // Real ECMA-335 assembly and execution, not just golden instruction text.
    // The hosted mutation lane installs the same stock SDK as the driver lane.
    private fun execute(cil: String, expectedError: String? = null): String {
        val root = Path.of(System.getProperty("kx.root"), "compiler", "runtime", "dotnet")
        for (name in listOf("Program.cs", "CilAssembler.csproj", "NuGet.Config"))
            Files.copy(root.resolve(name), temp.resolve(name))
        val input = temp.resolve("program.cil")
        Files.writeString(input, cil)
        run("dotnet", "build", "CilAssembler.csproj", "--configuration", "Release", "--disable-build-servers", "--nologo", "-o", "tool")
        if (cil.lineSequence().any { it == "memory" }) {
            val memory = Files.createDirectory(temp.resolve("memory"))
            for (name in listOf("LogicalMemory.cs", "LogicalStrings.cs", "LogicalFormatting.cs", "LogicalLists.cs", "LogicalMaps.cs", "LogicalExceptions.cs", "MemoryRuntime.csproj"))
                Files.copy(root.resolve("memory").resolve(name), memory.resolve(name))
            Files.copy(root.resolve("NuGet.Config"), memory.resolve("NuGet.Config"))
            val asm = "ZKotlin.Runtime.Test"
            run("dotnet", "build", "memory/MemoryRuntime.csproj", "--configuration", "Release",
                "--disable-build-servers", "--nologo", "-p:AssemblyName=$asm", "-o", "memorytool")
            Files.copy(temp.resolve("memorytool/$asm.dll"), temp.resolve("$asm.dll"))
            run("dotnet", "tool/CilAssembler.dll", "program.cil", "program.dll", asm)
        } else run("dotnet", "tool/CilAssembler.dll", "program.cil", "program.dll")
        Files.writeString(temp.resolve("program.runtimeconfig.json"),
            """{"runtimeOptions":{"tfm":"net10.0","framework":{"name":"Microsoft.NETCore.App","version":"10.0.0"}}}""")
        if (expectedError != null) {
            val (status, output) = process("bash", "-c", "ulimit -c 0; exec dotnet program.dll")
            assertTrue(status != 0, output)
            assertTrue(output.contains(expectedError), output)
            return output
        }
        return run("dotnet", "program.dll").replace("\r\n", "\n")
    }

    private fun lower(body: String, functions: String = "") = CilBackend("""
        declare void @rt_print_i64(i64)
        declare void @rt_newline()
        define void @k.init.globals() {
        entry:
          ret void
        }
        define void @k.main() {
        $body
        }
        $functions
    """.trimIndent()).generate()

    @Test
    fun approvedCallMustMatchDeclaration() {
        val error = assertThrows(CompileError::class.java) {
            lower("entry:\n  %n = call i32 @System_Math_Abs(i32 -1)\n  ret void", "declare i64 @System_Math_Abs(i64)")
        }
        assertTrue(error.message.orEmpty().contains("not an approved .NET API"))
    }

    @Test
    fun coroutinePreservesValueUsedOnlyByPhiAfterResume() {
        val cil = lower("""
            entry:
              %frame = call ptr @k.test.coro(i64 40)
              call void @llvm.coro.resume(ptr %frame)
              call void @llvm.coro.resume(ptr %frame)
              call void @llvm.coro.destroy(ptr %frame)
              ret void
        """.trimIndent(), """
            declare ptr @rt_alloc(i64)
            declare void @rt_free(ptr, i64)
            declare void @rt_panic(ptr)
            define ptr @k.test.coro(i64 %input) {
            entry:
              %id = call token @llvm.coro.id(i32 0, ptr null, ptr null, ptr null)
              %frame = call ptr @llvm.coro.begin(token %id, ptr null)
              %initial = call i8 @llvm.coro.suspend(token none, i1 false)
              switch i8 %initial, label %exit [ i8 0, label %body i8 1, label %cleanup ]
            body:
              %saved = add i64 %input, 2
              %pause = call i8 @llvm.coro.suspend(token none, i1 false)
              switch i8 %pause, label %exit [ i8 0, label %resumed i8 1, label %cleanup ]
            resumed:
              br label %join
            join:
              %result = phi i64 [ %saved, %resumed ]
              call void @rt_print_i64(i64 %result)
              call void @rt_newline()
              %final = call i8 @llvm.coro.suspend(token none, i1 true)
              switch i8 %final, label %exit [ i8 0, label %exit i8 1, label %cleanup ]
            cleanup:
              %mem = call ptr @llvm.coro.free(token %id, ptr %frame)
              br label %exit
            exit:
              call i1 @llvm.coro.end(ptr %frame, i1 false)
              ret ptr %frame
            }
        """.trimIndent())
        assertEquals("42\n", execute(cil))
    }

    @Test
    fun cyclicBackedgeCopiesReadAllInputsBeforeStoringDestinations() {
        val cil = lower("""
            entry:
              br label %loop
            loop:
              %x = phi i32 [ 10, %entry ], [ %y, %back ]
              %y = phi i32 [ 20, %entry ], [ %x, %back ]
              %n = phi i32 [ 0, %entry ], [ %n1, %back ]
              %done = icmp eq i32 %n, 3
              br i1 %done, label %finish, label %back
            back:
              %n1 = add i32 %n, 1
              br label %loop
            finish:
              %a = sext i32 %x to i64
              %b = sext i32 %y to i64
              call void @rt_print_i64(i64 %a)
              call void @rt_newline()
              call void @rt_print_i64(i64 %b)
              call void @rt_newline()
              ret void
        """.trimIndent())
        assertEquals("20\n10\n", execute(cil))
    }

    @Test
    fun threeWayCycle() {
        val cil = lower("""
            entry:
              br label %loop
            loop:
              %x = phi i64 [ 10, %entry ], [ %y, %back ]
              %y = phi i64 [ 20, %entry ], [ %z, %back ]
              %z = phi i64 [ 30, %entry ], [ %x, %back ]
              %n = phi i32 [ 0, %entry ], [ %n1, %back ]
              %done = icmp eq i32 %n, 1
              br i1 %done, label %finish, label %back
            back:
              %n1 = add i32 %n, 1
              br label %loop
            finish:
              call void @rt_print_i64(i64 %x)
              call void @rt_newline()
              call void @rt_print_i64(i64 %y)
              call void @rt_newline()
              call void @rt_print_i64(i64 %z)
              call void @rt_newline()
              ret void
        """.trimIndent())
        assertEquals("20\n30\n10\n", execute(cil))
    }

    @Test
    fun everyFloatPredicateOnEqualLessGreaterAndNan() {
        val predicates = listOf("false", "oeq", "ogt", "oge", "olt", "ole", "one", "ord",
            "uno", "ueq", "ugt", "uge", "ult", "ule", "une", "true")
        val cases = listOf(
            Triple("1.0", "1.0", "0101010101010101"),
            Triple("1.0", "2.0", "0000111100001111"),
            Triple("2.0", "1.0", "0011001100110011"),
            Triple("0x7FF8000000000000", "1.0", "0000000011111111")
        )
        val expected = StringBuilder()
        val body = buildString {
            appendLine("entry:")
            var n = 0
            for ((a, b, truth) in cases) {
                for ((j, pred) in predicates.withIndex()) {
                    appendLine("  %p$n = fcmp $pred double $a, $b")
                    appendLine("  %v$n = zext i1 %p$n to i64")
                    appendLine("  call void @rt_print_i64(i64 %v$n)")
                    appendLine("  call void @rt_newline()")
                    expected.append(truth[j]).append('\n')
                    n++
                }
            }
            appendLine("  ret void")
        }
        assertEquals(expected.toString(), execute(lower(body)))
    }

    @Test
    fun mixedScalarCallAbiAndMaxStackMetadata() {
        val cil = lower("""
            entry:
              %r = call i64 @k.mixed(i1 true, i8 255, i16 65535, i32 -2147483648, i64 2147483648, float 3.75, double -2.5)
              call void @rt_print_i64(i64 %r)
              call void @rt_newline()
              ret void
        """.trimIndent(), """
            define i64 @k.mixed(i1 %a, i8 %b, i16 %c, i32 %d, i64 %e, float %f, double %g) {
            entry:
              %a1 = zext i1 %a to i64
              %b1 = sext i8 %b to i64
              %c1 = sext i16 %c to i64
              %d1 = sext i32 %d to i64
              %f1 = call i64 @llvm.fptosi.sat.i64.f32(float %f)
              %g1 = call i64 @llvm.fptosi.sat.i64.f64(double %g)
              call void @rt_print_i64(i64 %a1)
              call void @rt_newline()
              call void @rt_print_i64(i64 %b1)
              call void @rt_newline()
              call void @rt_print_i64(i64 %c1)
              call void @rt_newline()
              call void @rt_print_i64(i64 %d1)
              call void @rt_newline()
              call void @rt_print_i64(i64 %e)
              call void @rt_newline()
              call void @rt_print_i64(i64 %f1)
              call void @rt_newline()
              call void @rt_print_i64(i64 %g1)
              call void @rt_newline()
              ret i64 123
            }
        """.trimIndent())
        assertEquals("1\n-1\n-1\n-2147483648\n2147483648\n3\n-2\n123\n", execute(cil))

        // Inspect the actual serialized PE/CLI metadata using the stock framework,
        // independently of the producer. Tiny-body headers imply MaxStack=8;
        // k.main has locals, so its fat header must record the computed arity.
        val inspector = Files.createDirectory(temp.resolve("inspector"))
        for (name in listOf("CilAssembler.csproj", "NuGet.Config"))
            Files.copy(temp.resolve(name), inspector.resolve(name))
        Files.writeString(inspector.resolve("Program.cs"), """
            using System;
            using System.IO;
            using System.Reflection.Metadata;
            using System.Reflection.PortableExecutable;
            using var file = File.OpenRead(args[0]);
            using var pe = new PEReader(file);
            var cor = pe.PEHeaders.CorHeader ?? throw new Exception("Missing CLI header");
            if (!pe.HasMetadata || !cor.Flags.HasFlag(CorFlags.ILOnly) ||
                cor.EntryPointTokenOrRelativeVirtualAddress != 0x06000001)
                throw new Exception("Not the expected managed entry point");
            var md = pe.GetMetadataReader();
            foreach (var h in md.MethodDefinitions) {
                var m = md.GetMethodDefinition(h);
                var name = md.GetString(m.Name);
                if (name is "zk.2" or "mixed") {
                    Console.WriteLine(name + ":" + pe.GetMethodBody(m.RelativeVirtualAddress).MaxStack);
                    if (name == "mixed") Console.WriteLine(Convert.ToHexString(md.GetBlobBytes(m.Signature)));
                }
            }
        """.trimIndent())
        // Avoid recursive default compile globs from the producer project by
        // building only the inspector project after the original binary exists.
        run("dotnet", "build", "inspector/CilAssembler.csproj", "--configuration", "Release",
            "--disable-build-servers", "--nologo", "-o", "inspector/tool")
        // 00 static signature, argument count 07, I8 result (0A), four I4
        // arguments (08), I8 (0A), R4 (0C), R8 (0D). Callee maxstack=2.
        assertEquals("zk.2:7\nmixed:2\n00070A080808080A0C0D\n",
            run("dotnet", "inspector/tool/CilAssembler.dll", "program.dll").replace("\r\n", "\n"))
    }

    @Test
    fun generatedIntegerWidthDifferential() {
        val zero = BigInteger.ZERO
        val one = BigInteger.ONE
        val expected = StringBuilder()
        val body = buildString {
            appendLine("entry:")
            var n = 0
            fun check(width: Int, instruction: String, value: BigInteger) {
                // Normalize every oracle output to its bit pattern; rt_print_i64
                // prints signed bits at width 64, so map those to signed Long.
                val modulus = one.shiftLeft(width)
                val raw = value.and(modulus - one)
                val printed = if (width == 64 && raw.testBit(63)) raw - modulus else raw
                appendLine("  %r$n = $instruction")
                val v = if (width == 64) "%r$n" else {
                    appendLine("  %v$n = zext i$width %r$n to i64")
                    "%v$n"
                }
                appendLine("  call void @rt_print_i64(i64 $v)")
                appendLine("  call void @rt_newline()")
                expected.append(printed).append('\n')
                n++
            }
            for (w in listOf(1, 8, 16, 32, 64)) {
                val mod = one.shiftLeft(w)
                val mask = mod - one
                val half = one.shiftLeft(w - 1)
                fun signed(x: BigInteger) = if (x.testBit(w - 1)) x - mod else x
                val values = listOf(zero, one, half - one, half, mask, mask - one).distinct()
                for (a in values) for (b in values) {
                    val sa = signed(a); val sb = signed(b)
                    for ((op, result) in listOf("add" to a + b, "sub" to a - b,
                        "mul" to a * b, "and" to a.and(b), "or" to a.or(b), "xor" to a.xor(b)))
                        check(w, "$op i$w $a, $b", result)
                    for ((pred, result) in listOf("eq" to (a == b), "ne" to (a != b),
                        "ult" to (a < b), "ule" to (a <= b), "ugt" to (a > b), "uge" to (a >= b),
                        "slt" to (sa < sb), "sle" to (sa <= sb), "sgt" to (sa > sb), "sge" to (sa >= sb)))
                        check(1, "icmp $pred i$w $a, $b", if (result) one else zero)
                    // Raw LLVM division is undefined for divisor 0 and signed MIN/-1.
                    // Kotlin's wrapping guard and zero path are covered by driver fixtures.
                    if (w != 1 && b != zero) {
                        check(w, "udiv i$w $a, $b", a / b)
                        check(w, "urem i$w $a, $b", a % b)
                        if (!(sa == -half && sb == -one)) {
                            check(w, "sdiv i$w $a, $b", sa / sb)
                            check(w, "srem i$w $a, $b", sa % sb)
                        }
                    }
                }
                for (a in values) {
                    for (count in listOf(0, w - 1).distinct()) {
                        check(w, "shl i$w $a, $count", a.shiftLeft(count))
                        check(w, "lshr i$w $a, $count", a.shiftRight(count))
                        check(w, "ashr i$w $a, $count", signed(a).shiftRight(count))
                    }
                    for (dst in listOf(1, 8, 16, 32, 64)) {
                        if (dst > w) {
                            check(dst, "zext i$w $a to i$dst", a)
                            check(dst, "sext i$w $a to i$dst", signed(a))
                        } else if (dst < w) {
                            check(dst, "trunc i$w $a to i$dst", a)
                        }
                    }
                }
            }
            appendLine("  ret void")
        }
        assertEquals(expected.toString(), execute(lower(body)))
    }

    @Test
    fun generatedSaturatingFloatConversions() {
        val expected = StringBuilder()
        val body = buildString {
            appendLine("entry:")
            var n = 0
            for (floating in listOf("float", "double")) for (width in listOf(32, 64)) for (unsigned in listOf(false, true)) {
                val upper = Math.scalb(1.0, width - if (unsigned) 0 else 1)
                val lower = if (unsigned) 0.0 else -upper
                val max = BigInteger.ONE.shiftLeft(width - if (unsigned) 0 else 1) - BigInteger.ONE
                val min = if (unsigned) BigInteger.ZERO else -BigInteger.ONE.shiftLeft(width - 1)
                fun down(x: Double) = if (floating == "float") Math.nextDown(x.toFloat()).toDouble() else Math.nextDown(x)
                fun up(x: Double) = if (floating == "float") Math.nextUp(x.toFloat()).toDouble() else Math.nextUp(x)
                val values = listOf(Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY,
                    -1.9, -0.0, 0.0, 1.9, lower, down(lower), up(lower),
                    upper, down(upper), up(upper))
                for (raw in values) {
                    val d = if (floating == "float") raw.toFloat().toDouble() else raw
                    val result = when {
                        d.isNaN() -> BigInteger.ZERO
                        d >= upper -> max
                        d <= lower -> min
                        else -> BigDecimal(d).toBigInteger()
                    }.and(BigInteger.ONE.shiftLeft(width) - BigInteger.ONE)
                    val printed = if (width == 64 && result.testBit(63)) result - BigInteger.ONE.shiftLeft(64) else result
                    val bits = java.lang.Long.toUnsignedString(d.toRawBits(), 16).padStart(16, '0')
                    val op = if (unsigned) "fptoui" else "fptosi"
                    val suffix = if (floating == "float") 32 else 64
                    appendLine("  %r$n = call i$width @llvm.$op.sat.i$width.f$suffix($floating 0x$bits)")
                    val v = if (width == 64) "%r$n" else {
                        appendLine("  %v$n = zext i32 %r$n to i64")
                        "%v$n"
                    }
                    appendLine("  call void @rt_print_i64(i64 $v)")
                    appendLine("  call void @rt_newline()")
                    expected.append(printed).append('\n')
                    n++
                }
            }
            appendLine("  ret void")
        }
        assertEquals(expected.toString(), execute(lower(body)))
    }

    @Test
    fun terminalKnownExceptionUsesManagedTypeAndMessage() {
        val cil = lower("""
            entry:
              %message = getelementptr { i64, [4 x i8] }, ptr @.s1, i32 0, i32 1
              call void @rt_throw(ptr getelementptr ({ i64, [35 x i8] }, ptr @.s0, i32 0, i32 1), ptr %message)
              unreachable
        """.trimIndent(), """
            @.s0 = private global { i64, [35 x i8] } { i64 4611686018427387904, [35 x i8] c"java.lang.IllegalArgumentException\00" }
            @.s1 = private global { i64, [4 x i8] } { i64 4611686018427387904, [4 x i8] c"bad\00" }
        """.trimIndent())
        execute(cil, "System.ArgumentException: bad")
    }

    @Test
    fun terminalUnknownExceptionClassFailsClosed() {
        val error = assertThrows(CompileError::class.java) {
            lower("""
                entry:
                  call void @rt_throw(ptr getelementptr ({ i64, [7 x i8] }, ptr @.s0, i32 0, i32 1), ptr null)
                  unreachable
            """.trimIndent(), """
                @.s0 = private global { i64, [7 x i8] } { i64 4611686018427387904, [7 x i8] c"Custom\00" }
            """.trimIndent())
        }
        assertTrue(error.message.orEmpty().contains("unsupported throw signature/class"), error.message)
    }

    @Test
    fun stringOwnedReferenceAndImmortalLiteralLifetime() {
        val cil = lower("""
            entry:
              %lit = getelementptr { i64, [4 x i8] }, ptr @.s0, i32 0, i32 1
              call void @rt_hdr_retain(ptr %lit)
              call void @rt_str_release(ptr %lit)
              %copy = call ptr @rt_str_from_c(ptr %lit)
              call void @rt_hdr_retain(ptr %copy)
              call void @rt_str_release(ptr %copy)
              call void @rt_print_str(ptr %copy)
              call void @rt_newline()
              %equal = call i32 @rt_str_eq(ptr %lit, ptr %copy)
              %equal64 = zext i32 %equal to i64
              call void @rt_print_i64(i64 %equal64)
              call void @rt_newline()
              call void @rt_str_release(ptr %copy)
              %stale = call i64 @strlen(ptr %copy)
              ret void
        """.trimIndent(), """
            @.s0 = private global { i64, [4 x i8] } { i64 4611686018427387904, [4 x i8] c"abc\00" }
        """.trimIndent())
        val output = execute(cil, "null, stale or unknown logical pointer")
        assertTrue(output.startsWith("abc\n1\n"), output)
    }

    @Test
    fun logicalStringLiteralIsFrozenEvenThroughAlias() {
        val cil = lower("""
            entry:
              %p = getelementptr { i64, [2 x i8] }, ptr @.s0, i64 0, i32 1
              store i8 66, ptr %p
              ret void
        """.trimIndent(), """
            @.s0 = private global { i64, [2 x i8] } { i64 4611686018427387904, [2 x i8] c"A\00" }
        """.trimIndent())
        execute(cil, "cannot write to a read-only logical global")
    }

    @Test
    fun mapRoundTripUsesManagedRuntime() {
        val cil = lower("""
            entry:
              %map = call ptr @rt_map_new()
              call void @rt_map_put(ptr %map, i64 1, i64 42)
              %value = call i64 @rt_map_get(ptr %map, i64 1)
              call void @rt_print_i64(i64 %value)
              call void @rt_map_release(ptr %map)
              ret void
        """.trimIndent())
        assertEquals("42", execute(cil))
    }

    @Test
    fun listSlotsTransferStringsAndKeepBorrowedAliasesAlive() {
        val cil = lower("""
            entry:
              %lit = getelementptr { i64, [4 x i8] }, ptr @.s0, i32 0, i32 1
              %list = call ptr @rt_list_new(ptr @rt_str_release)
              %copy = call ptr @rt_str_from_c(ptr %lit)
              %packed = ptrtoint ptr %copy to i64
              call void @rt_list_add(ptr %list, i64 %packed)
              call void @rt_retain(ptr %list)
              call void @rt_list_release(ptr %list)
              %slot = call i64 @rt_list_get(ptr %list, i64 0)
              %borrowed = inttoptr i64 %slot to ptr
              call void @rt_print_str(ptr %borrowed)
              call void @rt_newline()
              %new = ptrtoint ptr null to i64
              %old = call i64 @rt_list_set(ptr %list, i64 0, i64 %new)
              %owned = inttoptr i64 %old to ptr
              call void @rt_str_release(ptr %owned)
              call void @rt_list_release(ptr %list)
              %stale = call i64 @strlen(ptr %borrowed)
              ret void
        """.trimIndent(), """
            @.s0 = private global { i64, [4 x i8] } { i64 4611686018427387904, [4 x i8] c"abc\00" }
        """.trimIndent())
        val output = execute(cil, "null, stale or unknown logical pointer")
        assertTrue(output.startsWith("abc\n"), output)
    }

    @Test
    fun listReferenceBridgeRejectsArbitraryIntegerOrMismatchedSlot() {
        for (body in listOf(
            "%a = inttoptr i64 123 to ptr",
            "%a = ptrtoint ptr null to i64\n %b = add i64 %a, 1",
            "%a = call ptr @rt_list_new(ptr @unknown_release)",
            "%a = call ptr @rt_list_new(ptr @rt_str_release)\n %p = ptrtoint ptr null to i64\n %old = call i64 @rt_list_set(ptr %a, i64 0, i64 %p)"
        )) {
            val e = assertThrows(CompileError::class.java) { lower("entry:\n $body\n ret void") }
            assertTrue(e.message.orEmpty().contains("@k.main IR line"), e.message)
        }
        val mismatch = lower("""
            entry:
              %list = call ptr @rt_list_new(ptr null)
              %p = ptrtoint ptr null to i64
              call void @rt_list_add(ptr %list, i64 %p)
              ret void
        """.trimIndent())
        execute(mismatch, "logical List element type mismatch")
    }

    @Test
    fun primitiveArrayRetainReleasePreservesAliasThenInvalidates() {
        val cil = lower("""
            entry:
              %array = call ptr @rt_arr_new(i64 2, i64 4)
              %len = load i64, ptr %array
              call void @rt_print_i64(i64 %len)
              call void @rt_newline()
              %element = getelementptr i8, ptr %array, i64 8
              store i32 42, ptr %element
              call void @rt_hdr_retain(ptr %array)
              call void @rt_arr_release(ptr %array)
              %value = load i32, ptr %element
              %v = zext i32 %value to i64
              call void @rt_print_i64(i64 %v)
              call void @rt_newline()
              call void @rt_arr_release(ptr %array)
              %stale = load i32, ptr %element
              ret void
        """.trimIndent())
        val output = execute(cil, "null, stale or unknown logical pointer")
        assertTrue(output.startsWith("2\n42\n"), output)
    }

    @Test
    fun arrayBoundsGuardDoesNotFallThrough() {
        val cil = lower("""
            entry:
              call void @rt_oob(i64 -1, i64 7)
              unreachable
            never:
              call void @rt_print_i64(i64 42)
              ret void
        """.trimIndent())
        val output = execute(cil, "System.IndexOutOfRangeException: Index -1 out of bounds for length 7")
        assertTrue(!output.startsWith("42"), output)
    }

    @Test
    fun logicalStackFramesPreserveRecursiveAndDynamicAllocations() {
        val cil = lower("""
            entry:
              %a = alloca [2 x i32]
              %first = getelementptr [2 x i32], ptr %a, i64 0, i64 0
              %second = getelementptr [2 x i32], ptr %a, i64 0, i64 1
              store i32 17, ptr %first
              store i32 25, ptr %second
              %sum = call i64 @k.sum(i64 4)
              call void @rt_print_i64(i64 %sum)
              call void @rt_newline()
              %after = load i32, ptr %first
              %after64 = zext i32 %after to i64
              call void @rt_print_i64(i64 %after64)
              call void @rt_newline()
              br label %dynamic
            dynamic:
              %buf = alloca i8, i32 8
              %p = getelementptr i8, ptr %buf, i32 7
              store i8 255, ptr %p
              %v = load i8, ptr %p
              %v64 = zext i8 %v to i64
              call void @rt_print_i64(i64 %v64)
              call void @rt_newline()
              ret void
        """.trimIndent(), """
            define i64 @k.sum(i64 %n) {
            entry:
              %a = alloca i64
              %p = getelementptr i64, ptr %a, i64 0
              store i64 %n, ptr %p
              %done = icmp eq i64 %n, 0
              br i1 %done, label %zero, label %recur
            zero:
              ret i64 0
            recur:
              %next = sub i64 %n, 1
              %rest = call i64 @k.sum(i64 %next)
              %old = load i64, ptr %p
              %out = add i64 %old, %rest
              ret i64 %out
            }
        """.trimIndent())
        assertTrue(cil.contains("membeginframe\n"))
        assertTrue(cil.lineSequence().count { it.startsWith("finally ") } == 2)
        assertEquals("10\n17\n255\n", execute(cil))
    }

    @Test
    fun returnedStackPointerBecomesStale() {
        val cil = lower("""
            entry:
              %p = call ptr @k.make()
              %v = load i8, ptr %p
              ret void
        """.trimIndent(), """
            define ptr @k.make() {
            entry:
              %a = alloca [8 x i8]
              ret ptr %a
            }
        """.trimIndent())
        execute(cil, "null, stale or unknown logical pointer")
    }

    @Test
    fun generatedFinallyReleasesNestedFramesAfterException() {
        val cil = lower("""
            entry:
              %outer = alloca [8 x i8]
              call void @k.inner(ptr %outer)
              ret void
        """.trimIndent(), """
            define void @k.inner(ptr %parent) {
            entry:
              %inner = alloca [4 x i8]
              store i8 11, ptr %parent
              store i8 22, ptr %inner
              %bad = getelementptr i8, ptr %inner, i64 5
              ret void
            }
        """.trimIndent())
        execute(cil, "logical pointer arithmetic leaves allocation")

        // Independently inspect actual EH metadata, then invoke through
        // reflection so the host catches the exception and observes roots
        // after generated nested frames were unwound.
        val inspector = Files.createDirectory(temp.resolve("frame-inspector"))
        for (name in listOf("CilAssembler.csproj", "NuGet.Config"))
            Files.copy(temp.resolve(name), inspector.resolve(name))
        Files.writeString(inspector.resolve("Program.cs"), """
            using System;
            using System.IO;
            using System.Linq;
            using System.Reflection;
            using System.Reflection.Metadata;
            using System.Reflection.PortableExecutable;
            using System.Runtime.Loader;
            using (var stream = File.OpenRead("program.dll"))
            using (var pe = new PEReader(stream)) {
                var md = pe.GetMetadataReader();
                int count = 0;
                foreach (var handle in md.MethodDefinitions) {
                    var method = md.GetMethodDefinition(handle);
                    foreach (var region in pe.GetMethodBody(method.RelativeVirtualAddress).ExceptionRegions) {
                        if (region.Kind != ExceptionRegionKind.Finally || region.TryLength <= 0 ||
                            region.HandlerLength <= 0) throw new Exception("invalid stack cleanup region");
                        count++;
                    }
                }
                if (count != 2) throw new Exception("expected two generated finally regions, got " + count);
            }
            var helper = AssemblyLoadContext.Default.LoadFromAssemblyPath(Path.GetFullPath("ZKotlin.Runtime.Test.dll"));
            var program = AssemblyLoadContext.Default.LoadFromAssemblyPath(Path.GetFullPath("program.dll"));
            var memory = helper.GetType("ZKotlin.Runtime.Memory")!;
            var main = program.GetType("Program")!.GetMethod("Main")!;
            try {
                main.Invoke(null, null);
                throw new Exception("expected logical pointer exception");
            } catch (TargetInvocationException e) when (e.InnerException is IndexOutOfRangeException) {}
            if ((int)memory.GetProperty("LiveAllocations")!.GetValue(null)! != 0 ||
                (int)memory.GetProperty("LiveFrames")!.GetValue(null)! != 0)
                throw new Exception("generated finally leaked logical roots");
            Console.WriteLine("PASS actual exception regions and nested unwind");
        """.trimIndent())
        run("dotnet", "build", "frame-inspector/CilAssembler.csproj", "--configuration", "Release",
            "--disable-build-servers", "--nologo", "-o", "frame-inspector/tool")
        assertEquals("PASS actual exception regions and nested unwind\n",
            run("dotnet", "frame-inspector/tool/CilAssembler.dll").replace("\r\n", "\n"))
    }

    @Test
    fun addressTakenAndAggregateGlobalsShareStorageAndRelocate() {
        val cil = lower("""
            entry:
              %a = load i32, ptr @word
              %a64 = sext i32 %a to i64
              call void @rt_print_i64(i64 %a64)
              call void @rt_newline()
              %ptr = load ptr, ptr @wordPtr
              store i32 456, ptr %ptr
              %b = load i32, ptr @word
              %b64 = sext i32 %b to i64
              call void @rt_print_i64(i64 %b64)
              call void @rt_newline()
              %element = getelementptr [3 x i16], ptr @arr, i32 0, i32 2
              %c = load i16, ptr %element
              %c64 = zext i16 %c to i64
              call void @rt_print_i64(i64 %c64)
              call void @rt_newline()
              %packedField = getelementptr <{i8, i32}>, ptr @packed, i32 0, i32 1
              %d = load i32, ptr %packedField
              %d64 = zext i32 %d to i64
              call void @rt_print_i64(i64 %d64)
              call void @rt_newline()
              %byte = load i8, ptr getelementptr ([4 x i8], ptr @bytes, i32 0, i32 1)
              %byte64 = zext i8 %byte to i64
              call void @rt_print_i64(i64 %byte64)
              call void @rt_newline()
              %relocated = load ptr, ptr @bytePtr
              %e = load i8, ptr %relocated
              %e64 = zext i8 %e to i64
              call void @rt_print_i64(i64 %e64)
              call void @rt_newline()
              %x = load ptr, ptr @cycleA
              %y = load ptr, ptr %x
              %same = icmp eq ptr %y, @cycleA
              %same64 = zext i1 %same to i64
              call void @rt_print_i64(i64 %same64)
              call void @rt_newline()
              ret void
        """.trimIndent(), """
            @word = internal global i32 123
            @wordPtr = internal global ptr @word
            @arr = internal global [3 x i16] [i16 5, i16 7, i16 65535]
            @packed = internal global <{i8, i32}> <{i8 9, i32 305419896}>
            @bytes = internal constant [4 x i8] c"ABCD"
            @bytePtr = internal global ptr getelementptr ([4 x i8], ptr @bytes, i32 0, i32 2)
            @cycleA = internal global ptr @cycleB
            @cycleB = internal global ptr @cycleA
        """.trimIndent())
        assertEquals("123\n456\n65535\n305419896\n66\n67\n1\n", execute(cil))
    }

    @Test
    fun aggregateConstantRejectsWriteViaPointerAlias() {
        val cil = lower("""
            entry:
              %p = load ptr, ptr @alias
              store i8 42, ptr %p
              ret void
        """.trimIndent(), """
            @bytes = internal constant [2 x i8] c"AB"
            @alias = internal global ptr getelementptr ([2 x i8], ptr @bytes, i64 0, i64 1)
        """.trimIndent())
        execute(cil, "cannot write to a read-only logical global")
    }

    @Test
    fun checkedHeapPointersAndAggregateOffsets() {
        val cil = lower("""
            entry:
              %a = call ptr @rt_alloc(i64 32)
              %b = call ptr @rt_alloc(i64 16)
              %slot = alloca ptr
              store ptr %b, ptr %slot
              %fromSlot = load ptr, ptr %slot
              %f = getelementptr { i8, i64, ptr }, ptr %a, i64 0, i32 1
              store i64 -1234567890123, ptr %f
              %g = getelementptr { i8, i64, ptr }, ptr %a, i64 0, i32 2
              store ptr %fromSlot, ptr %g
              %p = load ptr, ptr %g
              %same = icmp eq ptr %p, %b
              %same64 = zext i1 %same to i64
              call void @rt_print_i64(i64 %same64)
              call void @rt_newline()
              %v = load i64, ptr %f
              call void @rt_print_i64(i64 %v)
              call void @rt_newline()
              %end = getelementptr i8, ptr %p, i64 16
              %back = getelementptr i8, ptr %end, i32 -3
              store i16 4660, ptr %back
              %lo = load i8, ptr %back
              %lo64 = zext i8 %lo to i64
              call void @rt_print_i64(i64 %lo64)
              call void @rt_newline()
              %hi = getelementptr i8, ptr %back, i64 1
              %h = load i8, ptr %hi
              %h64 = zext i8 %h to i64
              call void @rt_print_i64(i64 %h64)
              call void @rt_newline()
              %isnull = icmp eq ptr %p, null
              %chosen = select i1 %isnull, ptr null, ptr %p
              %returned = call ptr @k.identity(ptr %chosen)
              %same2 = icmp eq ptr %returned, %b
              %same264 = zext i1 %same2 to i64
              call void @rt_print_i64(i64 %same264)
              call void @rt_newline()
              call void @rt_free(ptr %a, i64 32)
              call void @rt_free(ptr %b, i64 16)
              ret void
        """.trimIndent(), """
            declare ptr @rt_alloc(i64)
            declare void @rt_free(ptr, i64)
            define ptr @k.identity(ptr %p) {
            entry:
              ret ptr %p
            }
        """.trimIndent())
        assertEquals("1\n-1234567890123\n52\n18\n1\n", execute(cil))
    }

    @Test
    fun generatedHeapProgramRejectsStalePointer() {
        val cil = lower("""
            entry:
              %p = call ptr @rt_alloc(i64 8)
              call void @rt_free(ptr %p, i64 8)
              %bad = load i64, ptr %p
              call void @rt_print_i64(i64 %bad)
              ret void
        """.trimIndent(), "declare ptr @rt_alloc(i64)\ndeclare void @rt_free(ptr, i64)")
        execute(cil, "null, stale or unknown logical pointer")
    }

    @Test
    fun rejectsIncompatibleLogicalMemoryLayouts() {
        val body = """
            define void @k.init.globals() {
            entry:
              ret void
            }
            define void @k.main() {
            entry:
              %p = call ptr @rt_alloc(i64 8)
              ret void
            }
        """.trimIndent()
        for (header in listOf(
            "target triple = \"wasm32-unknown-wasi\"",
            "target datalayout = \"E-p:64:64\"",
            "target datalayout = \"e-p:32:32\"",
            "target datalayout = \"e-p:64:64-i64:32\""
        )) {
            assertThrows(CompileError::class.java) { CilBackend("$header\n$body").generate() }
        }
        assertTrue(CilBackend("target datalayout = \"e-p:64:64-i64:64\"\n$body").generate().contains("memory\n"))
    }

    @Test
    fun rejectsPoisonInsteadOfConflatingWithNull() {
        val error = assertThrows(CompileError::class.java) {
            lower("entry:\n %p = icmp eq ptr poison, null\n ret void")
        }
        assertTrue(error.message.orEmpty().contains("unsupported operand ptr poison"), error.message)
    }

    @Test
    fun typedGlobalsRespectInitializersAndSharedMutations() {
        val cil = lower("""
            entry:
              %a = load i8, ptr @small
              %a1 = sext i8 %a to i64
              call void @rt_print_i64(i64 %a1)
              call void @rt_newline()
              %b = load i64, ptr @counter
              call void @rt_print_i64(i64 %b)
              call void @rt_newline()
              call void @k.bump()
              %c = load i64, ptr @counter
              call void @rt_print_i64(i64 %c)
              call void @rt_newline()
              %d = load double, ptr @fraction
              %d1 = call i64 @llvm.fptosi.sat.i64.f64(double %d)
              call void @rt_print_i64(i64 %d1)
              call void @rt_newline()
              %z = load i32, ptr @zero
              %z1 = zext i32 %z to i64
              call void @rt_print_i64(i64 %z1)
              call void @rt_newline()
              ret void
        """.trimIndent(), """
            @small = internal constant i8 -1
            @counter = internal global i64 42
            @fraction = internal constant double 3.75
            @zero = internal global i32 zeroinitializer
            define void @k.bump() {
            entry:
              %b = load i64, ptr @counter
              %next = add i64 %b, 1
              store i64 %next, ptr @counter
              ret void
            }
        """.trimIndent())
        assertEquals("-1\n42\n43\n3\n0\n", execute(cil))
    }

    @Test
    fun atomicAndVolatileLoadStoreArePlainAccesses() {
        // The scheduler is single-threaded, so these are the plain global access.
        val cil = lower("""
            entry:
              %a = load atomic i32, ptr @value acquire, align 4
              %a1 = sext i32 %a to i64
              call void @rt_print_i64(i64 %a1)
              call void @rt_newline()
              store volatile i32 7, ptr @value
              %b = load volatile i32, ptr @value
              %b1 = sext i32 %b to i64
              call void @rt_print_i64(i64 %b1)
              call void @rt_newline()
              store atomic i32 9, ptr @value release, align 4
              %c = load i32, ptr @value
              %c1 = sext i32 %c to i64
              call void @rt_print_i64(i64 %c1)
              call void @rt_newline()
              ret void
        """.trimIndent(), "@value = internal global i32 3")
        assertEquals("3\n7\n9\n", execute(cil))
    }

    @Test
    fun rejectsAtomicReadModifyWriteAndFence() {
        for (inst in listOf(
            "%a = atomicrmw add ptr @value, i32 1 monotonic",
            "%a = cmpxchg ptr @value, i32 0, i32 1 monotonic monotonic",
            "fence seq_cst"
        )) {
            val error = assertThrows(CompileError::class.java) {
                lower("entry:\n $inst\n ret void", "@value = internal global i32 0")
            }
            assertTrue(error.message.orEmpty().contains("atomic/volatile memory access"), error.message)
        }
    }

    @Test
    fun rejectsUndefinedConstantOrEscapedGlobal() {
        val undefined = assertThrows(CompileError::class.java) {
            lower("entry:\n %a = load i32, ptr @outside\n ret void",
                "@outside = external global i32")
        }
        assertTrue(undefined.message.orEmpty().contains("unsupported global @outside"))
        val constant = assertThrows(CompileError::class.java) {
            lower("entry:\n store i32 1, ptr @value\n ret void",
                "@value = internal constant i32 0")
        }
        assertTrue(constant.message.orEmpty().contains("write to constant global @value"))
        val escaped = assertThrows(CompileError::class.java) {
            lower("entry:\n %a = ptrtoint ptr @value to i64\n ret void",
                "@value = internal global i32 0")
        }
        assertTrue(escaped.message.orEmpty().contains("unsupported instruction 'ptrtoint'"))
    }

    @Test
    fun refusesUnsupportedLayoutWithIrLocation() {
        val exception = assertThrows(CompileError::class.java) {
            lower("""
                entry:
                  %p = alloca i128
                  ret void
            """.trimIndent())
        }
        assertTrue(exception.message.orEmpty().contains("@k.main IR line"), exception.message)
        assertTrue(exception.message.orEmpty().contains("unsupported layout type i128"), exception.message)
    }

    @Test
    fun rejectsMissingPhiInput() {
        assertThrows(CompileError::class.java) {
            lower("""
                entry:
                  br i1 true, label %left, label %right
                left:
                  br label %finish
                right:
                  br label %finish
                finish:
                  %x = phi i32 [ 7, %left ]
                  ret void
            """.trimIndent())
        }
    }

    @Test
    fun preservesSparseLongSwitchAndSelect() {
        val cil = lower("""
            entry:
              %first = call i64 @k.side(i64 4294967297)
              %second = call i64 @k.side(i64 -7)
              %x = select i1 true, i64 %first, i64 %second
              %a = call i64 @k.route(i64 %x)
              %b = call i64 @k.route(i64 %second)
              %c = call i64 @k.route(i64 1)
              call void @rt_print_i64(i64 %a)
              call void @rt_newline()
              call void @rt_print_i64(i64 %b)
              call void @rt_newline()
              call void @rt_print_i64(i64 %c)
              call void @rt_newline()
              ret void
        """.trimIndent(), """
            define i64 @k.side(i64 %x) {
            entry:
              call void @rt_print_i64(i64 %x)
              call void @rt_newline()
              ret i64 %x
            }
            define i64 @k.route(i64 %x) {
            entry:
              switch i64 %x, label %other [
                i64 4294967297, label %match
                i64 -7, label %match
              ]
            match:
              br label %finish
            other:
              br label %finish
            finish:
              %v = phi i64 [ 3, %match ], [ 4, %other ]
              ret i64 %v
            }
        """.trimIndent())
        assertTrue(cil.contains("ldc8 4294967297\nceq\nbrtrue"))
        assertTrue(cil.contains("ldc8 -7\nceq\nbrtrue"))
        assertEquals("4294967297\n-7\n3\n3\n4\n", execute(cil))
    }

    @Test
    fun debugLocationsSurviveLowering() {
        val cil = CilBackend(debugIr("!DILocation(line: 2, column: 1, scope: !10)"), source = debugSource).generate()
        assertTrue(cil.startsWith("zkotlin-cil-v1\ndocument "))
        assertTrue(cil.contains("loc 2"))
        assertTrue(cil.contains("param 0 left"))
        assertTrue(cil.contains("local ") && cil.contains(" sum\n"))
        assertEquals(cil, CilBackend(debugIr("!DILocation(line: 2, column: 1, scope: !10)"), source = debugSource).generate())
    }

    @Test
    fun invalidDebugMetadataIsRejected() {
        val badLine = assertThrows(CompileError::class.java) {
            CilBackend(debugIr("!DILocation(line: 0, column: 1, scope: !10)"), source = debugSource).generate()
        }
        assertTrue(badLine.message.orEmpty().contains("invalid debug"))
        val dangling = assertThrows(CompileError::class.java) {
            CilBackend(debugIr("!DILocation(line: 2, column: 1, scope: !99)"), source = debugSource).generate()
        }
        assertTrue(dangling.message.orEmpty().contains("not in a subprogram"))
    }

    private val debugSource = CilSource("a.kt", "ab".repeat(32))

    private fun debugIr(location: String) = """
        define void @k.init.globals() {
        entry:
          ret void
        }
        define void @k.main() !dbg !20 {
        entry:
          call void @k.add(i32 1, i32 2), !dbg !21
          ret void, !dbg !21
        }
        define void @k.add(i32 %a.left, i32 %a.right) !dbg !10 {
        entry:
          %l.sum.1 = alloca i32
          store i32 %a.left, ptr %l.sum.1, !dbg !11
          %v = load i32, ptr %l.sum.1, !dbg !12
          ret void, !dbg !12
        }
        !10 = distinct !DISubprogram(name: "k.add", scope: !3, file: !3, line: 1, type: !4, scopeLine: 1, flags: DIFlagPrototyped, spFlags: DISPFlagDefinition, unit: !5, retainedNodes: !6)
        !11 = $location
        !12 = !DILocation(line: 3, column: 1, scope: !10)
        !20 = distinct !DISubprogram(name: "k.main", scope: !3, file: !3, line: 4, type: !4, scopeLine: 4, flags: DIFlagPrototyped, spFlags: DISPFlagDefinition, unit: !5, retainedNodes: !6)
        !21 = !DILocation(line: 5, column: 1, scope: !20)
        !3 = !DIFile(filename: "a.kt", directory: ".")
        !4 = !DISubroutineType(types: !6)
        !5 = distinct !DICompileUnit(language: DW_LANG_C, file: !3, producer: "zkotlinc", isOptimized: false, runtimeVersion: 0, emissionKind: LineTablesOnly, enums: !6)
        !6 = !{}
    """.trimIndent()
}
