package pl.foxsoftware.batterywatch.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Polecenie nie skończyło się w wyznaczonym czasie i zostało przerwane. */
class CommandTimeoutException(val timeoutMs: Long) : Exception("Command timed out after $timeoutMs ms")

/** Czysty Kotlin, bez Androida: testowany w ProcessOutputTest. */
object ProcessOutput {

    const val DEFAULT_TIMEOUT_MS = 30_000L

    data class Collected(val exitCode: Int, val stdout: String, val stderr: String)

    /** Strumień czytany w osobnym wątku do końca albo do błędu (np. zabity proces, utracony binder). */
    private class Drain(name: String, sink: OutputStream? = null, private val open: () -> InputStream) {
        private val out = StringBuffer()
        private val worker = thread(name = name, isDaemon = true) {
            try {
                if (sink != null) open().use { it.copyTo(sink) } else open().bufferedReader().use { r ->
                    val buf = CharArray(16 * 1024)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        out.append(buf, 0, n)
                    }
                }
            } catch (_: IOException) {
                // Zostaje to, co zdążyliśmy przeczytać
            } catch (_: RuntimeException) {
                // Shizuku: binder zniknął w trakcie czytania
            }
        }

        /** @return false, gdy czas minął przed końcem strumienia. */
        fun join(ms: Long): Boolean {
            worker.join(ms.coerceAtLeast(1))
            return !worker.isAlive
        }

        val text get() = out.toString()
    }

    /** W osobnym wątku, bo proces może w tym czasie pisać na stdout. Gdy skończy, zanim przeczyta całość, zapis się urywa. */
    private fun feed(p: Process, input: File) {
        thread(name = "process-stdin", isDaemon = true) {
            runCatching { p.outputStream.use { out -> input.inputStream().use { it.copyTo(out) } } }
        }
    }

    /**
     * Czyta stdout i stderr procesu jednocześnie i czeka na jego koniec, najwyżej [timeoutMs].
     *
     * Czytanie najpierw całego stdout, a potem stderr zakleszcza się, gdy proces zapisze na stderr więcej,
     * niż mieści bufor potoku (~64 KB): proces czeka, aż ktoś opróżni stderr, a my czekamy na koniec stdout.
     * Dlatego oba strumienie opróżniają osobne wątki. Stdin zamykamy od razu, żeby polecenie czytające wejście
     * dostało EOF zamiast czekać w nieskończoność.
     *
     * @param input plik podawany na stdin (np. APK dla `pm install -S`).
     * @param output dokąd skopiować stdout bez zmian (plik binarny); [Collected.stdout] jest wtedy pusty.
     *
     * Po upływie czasu albo przerwaniu wątku (anulowana korutyna) proces jest zabijany.
     */
    fun collect(
        p: Process, timeoutMs: Long = DEFAULT_TIMEOUT_MS, input: File? = null, output: OutputStream? = null,
    ): Collected {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        fun left() = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        var finished = false
        try {
            if (input == null) runCatching { p.outputStream.close() } else feed(p, input)
            val stdout = Drain("process-stdout", output) { p.inputStream }
            val stderr = Drain("process-stderr") { p.errorStream }
            if (!stdout.join(left()) || !stderr.join(left())) throw CommandTimeoutException(timeoutMs)
            // waitFor() bez limitu, ale w osobnym wątku: Process z Shizuku nie wspiera wariantu z czasem
            var code: Int? = null
            var failure: Throwable? = null
            val waiter = thread(name = "process-wait", isDaemon = true) {
                try {
                    code = p.waitFor()
                } catch (e: Exception) {
                    failure = e
                }
            }
            waiter.join(left().coerceAtLeast(1))
            if (waiter.isAlive) throw CommandTimeoutException(timeoutMs)
            finished = true
            failure?.let { throw IOException("Lost the process", it) }
            return Collected(code ?: -1, stdout.text, stderr.text)
        } finally {
            if (!finished) runCatching { p.destroy() }
        }
    }
}
