package zkotlin.mutation

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import zkotlin.CompileError
import zkotlin.dotnet.CilBackend

class CilCfgTest {
    @TempDir lateinit var temp: Path

    private fun run(vararg args: String): String {
        val log = Files.createTempFile(temp, "log", ".txt")
        val proc = ProcessBuilder(*args).directory(temp.toFile())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start()
        if (!proc.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            error("Timed out: ${args.toList()}")
        }
        val output = Files.readString(log)
        assertEquals(0, proc.exitValue(), output)
        return output
    }

    // Real ECMA-335 assembly and execution, not just golden instruction text.
    // The hosted mutation lane installs the same stock SDK as the driver lane.
    private fun execute(cil: String): String {
        val root = Path.of(System.getProperty("kx.root"), "compiler", "runtime", "dotnet")
        for (name in listOf("Program.cs", "CilAssembler.csproj", "NuGet.Config"))
            Files.copy(root.resolve(name), temp.resolve(name))
        val input = temp.resolve("program.cil")
        Files.writeString(input, cil)
        run("dotnet", "build", "CilAssembler.csproj", "--configuration", "Release", "--disable-build-servers", "--nologo", "-o", "tool")
        run("dotnet", "tool/CilAssembler.dll", "program.cil", "program.dll")
        Files.writeString(temp.resolve("program.runtimeconfig.json"),
            """{"runtimeOptions":{"tfm":"net10.0","framework":{"name":"Microsoft.NETCore.App","version":"10.0.0"}}}""")
        return run("dotnet", "program.dll").replace("\r\n", "\n")
    }

    private fun lower(body: String) = CilBackend("""
        declare void @rt_print_i64(i64)
        declare void @rt_newline()
        define void @k.init.globals() {
        entry:
          ret void
        }
        define void @k.main() {
        $body
        }
    """.trimIndent()).generate()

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
              %x = select i1 true, i64 4294967297, i64 -7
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
              call void @rt_print_i64(i64 %v)
              call void @rt_newline()
              ret void
        """.trimIndent())
        assertTrue(cil.contains("ldc8 4294967297\nceq\nbrtrue"))
        assertTrue(cil.contains("ldc8 -7\nceq\nbrtrue"))
        assertEquals("3\n", execute(cil))
    }
}
