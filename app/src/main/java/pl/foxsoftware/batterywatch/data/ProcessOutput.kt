package pl.foxsoftware.batterywatch.data

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Polecenie nie skończyło się w wyznaczonym czasie i zostało przerwane. */
class CommandTimeoutException(val timeoutMs: Long) : Exception("Command timed out after $timeoutMs ms")

/** Czysty Kotlin, bez Androida: testowany w ProcessOutputTest. */
object ProcessOutput {

    const val DEFAULT_TIMEOUT_MS = 30_000L

    data class Collected(val exitCode: Int, val stdout: String, val stderr: String)

    /** Strumień czytany w osobnym wątku do końca albo do błędu (np. zabity proces, utracony binder). */
    private class Drain(name: String, private val open: () -> InputStream) {
        private val out = StringBuffer()
        private val worker = thread(name = name, isDaemon = true) {
            try {
                open().bufferedReader().use { r ->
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

    /**
     * Czyta stdout i stderr procesu jednocześnie i czeka na jego koniec, najwyżej [timeoutMs].
     *
     * Czytanie najpierw całego stdout, a potem stderr zakleszcza się, gdy proces zapisze na stderr więcej,
     * niż mieści bufor potoku (~64 KB): proces czeka, aż ktoś opróżni stderr, a my czekamy na koniec stdout.
     * Dlatego oba strumienie opróżniają osobne wątki. Stdin zamykamy od razu, żeby polecenie czytające wejście
     * dostało EOF zamiast czekać w nieskończoność.
     *
     * Po upływie czasu albo przerwaniu wątku (anulowana korutyna) proces jest zabijany.
     */
    fun collect(p: Process, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Collected {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        fun left() = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        var finished = false
        try {
            runCatching { p.outputStream.close() }
            val stdout = Drain("process-stdout") { p.inputStream }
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
