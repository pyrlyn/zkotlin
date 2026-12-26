package zkotlin.mutation

import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import org.junit.jupiter.api.Test
import java.io.File
import java.security.MessageDigest

/** Compile-time measurement of golden programs (temporary, not for main). */
class ProfileTest {
    private val root = File(System.getenv("PROF_ROOT"))
    private val out = File(System.getenv("PROF_OUT")).also { it.mkdirs() }
    private val names = System.getenv("PROF_NAMES").split(" ").filter { it.isNotEmpty() }

    private fun compile(f: File): String = try { zkotlin.compileToIr(f.readText()) } catch (e: Throwable) { "ERR " + e.javaClass.simpleName + " " + e.message?.lineSequence()?.first() }
    private fun big(b: () -> Unit) { var x: Throwable? = null; Thread(null, { try { b() } catch (t: Throwable) { x = t } }, "big", 1L shl 30).also { it.start(); it.join() }; x?.let { throw it } }

    @Test fun profile() = big {
        val w = File(out, "report.txt").printWriter()
        for (n in names) {
            val f = File(root, "compiler/tests/$n.kt"); if (!f.exists()) continue
            val ts = (1..3).map { val t = System.nanoTime(); compile(f); (System.nanoTime() - t) / 1_000_000 }
            w.println("== $n ms=$ts ir=${compile(f).length}")
            val jfr = File(out, "$n.jfr")
            Recording().use { r ->
                r.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(10)); r.start()
                val t = System.nanoTime(); while (System.nanoTime() - t < 4_000_000_000) compile(f)
                r.stop(); r.dump(jfr.toPath())
            }
            var total = 0; val incl = HashMap<String, Int>(); val self = HashMap<String, Int>(); var probes = 0L
            RecordingFile(jfr.toPath()).use { rf -> while (rf.hasMoreEvents()) {
                val e = rf.readEvent(); if (e.eventType.name != "jdk.ExecutionSample") continue
                val fr = e.stackTrace?.frames ?: continue; if (fr.none { it.method.type.name.startsWith("zkotlin") }) continue
                total++; val seen = HashSet<String>()
                self.merge(fr[0].method.type.name.substringAfterLast('.') + "." + fr[0].method.name, 1, Int::plus)
                fr.forEachIndexed { i, x -> if (x.method.name == "probeType" || x.method.name == "probeWith") { probes++
                    val c = fr.getOrNull(i + 1); if (c != null && c.method.name != "probeWith") seen.add("probe< " + c.method.name + ":" + c.lineNumber + " " + c.method.type.name.substringAfterLast('.')) }
                    else if (x.method.type.name.startsWith("zkotlin")) seen.add("fn " + x.method.name + ":" + x.lineNumber + " " + x.method.type.name.substringAfterLast('.')) }
                seen.forEach { incl.merge(it, 1, Int::plus) }
            } }
            w.println("samples=$total probes/sample=${probes.toDouble() / total}")
            w.println("-- self"); self.entries.sortedByDescending { it.value }.take(25).forEach { w.println("${it.value * 100 / total}% ${it.key}") }
            w.println("-- probes"); incl.entries.filter { it.key.startsWith("probe") }.sortedByDescending { it.value }.take(25).forEach { w.println("${it.value * 100 / total}% ${it.key}") }
            w.println("-- frames"); incl.entries.filter { it.key.startsWith("fn") }.sortedByDescending { it.value }.take(70).forEach { w.println("${it.value * 100 / total}% ${it.key}") }
            w.flush(); jfr.delete()
        }
        w.close()
    }

    /** Hash and time of the IR of every golden program and upstream test. */
    @Test fun hashes() = big {
        val fs = (File(root, "compiler/tests").listFiles()!!.filter { it.extension == "kt" } + File(root, "compiler/tests/upstream").walk().filter { it.extension == "kt" }).sorted()
        val rows = java.util.concurrent.ConcurrentHashMap<String, String>()
        val i = java.util.concurrent.atomic.AtomicInteger()
        // The compiler keeps its state in process-wide variables, so files are split between processes, not threads.
        val shard = System.getenv("PROF_SHARD").split("/").map { it.toInt() }
        fs.forEachIndexed { k, f -> if (k % shard[1] == shard[0]) {
            val t = System.nanoTime(); val ir = compile(f); val ms = (System.nanoTime() - t) / 1_000_000
            val h = MessageDigest.getInstance("SHA-256").digest(ir.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
            rows[f.relativeTo(root).path] = "$h $ms ${if (ir.startsWith("ERR")) ir else "ok"}"; i.incrementAndGet()
        } }
        File(out, "hashes-${shard[0]}.txt").writeText(rows.toSortedMap().entries.joinToString("") { "${it.key} ${it.value}\n" })
    }

    /** Passes and generated functions of the slow programs. */
    @Test fun passes() = big {
        for (n in names) {
            val f = File(root, "compiler/tests/$n.kt"); if (!f.exists()) continue
            println("PASSES $n"); val ir = compile(f)
            File(out, "$n.ll").writeText(ir)
            println("SIZE $n " + ir.length + " classes " + Regex("^@vt\\.", RegexOption.MULTILINE).findAll(ir).count())
        }
    }

    /** Times of the slow programs, ms: the best of the last three of six runs. */
    @Test fun times() = big {
        File(out, "times.txt").writeText(names.joinToString("") { n ->
            val f = File(root, "compiler/tests/$n.kt")
            val ts = (1..6).map { val t = System.nanoTime(); compile(f); (System.nanoTime() - t) / 1_000_000 }
            "$n ${ts.drop(3).min()}\n" })
    }
}
