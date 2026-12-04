package zkotlin.mutation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import zkotlin.jvm.CInt
import zkotlin.jvm.IrParser

/** The JVM IR reader accepts both linked IR and the CLR lane's unlinked program IR. */
class LlvmIrGlobalsTest {
    @Test
    fun functionDeclarationDoesNotConsumeFollowingDefinition() {
        val m = IrParser("""
            declare ptr @allocate(i64)
            define ptr @wrapper(i64 %size) {
            entry:
              %p = call ptr @allocate(i64 %size)
              ret ptr %p
            }
            declare void @release(ptr)
            declare void @newline()
            define void @main() {
            entry:
              ret void
            }
        """.trimIndent()).parse()
        assertEquals(listOf("allocate", "wrapper", "release", "newline", "main"), m.funcs.keys.toList())
        assertEquals(1, m.funcs.getValue("wrapper").blocks.size)
        assertEquals(1, m.funcs.getValue("main").blocks.size)
    }

    @Test
    fun declarationLinkageDoesNotConsumeFollowingDefinition() {
        val m = IrParser("""
            @absent = external global i32
            @present = internal global i32 42
            @weak = extern_weak global i64, align 8
            @external = constant i32 13
            @after = global i32
                7
            define i32 @f() {
            entry:
              ret i32 0
            }
        """.trimIndent()).parse()
        assertNull(m.globals.getValue("absent").init)
        assertEquals(42L, (m.globals.getValue("present").init as CInt).v)
        assertNull(m.globals.getValue("weak").init)
        assertEquals(8, m.globals.getValue("weak").align)
        assertEquals(13L, (m.globals.getValue("external").init as CInt).v)
        assertEquals(7L, (m.globals.getValue("after").init as CInt).v)
        assertEquals(1, m.funcs.getValue("f").blocks.size)
    }
}
