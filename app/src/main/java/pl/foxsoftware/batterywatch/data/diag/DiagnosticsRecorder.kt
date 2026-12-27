package pl.foxsoftware.batterywatch.data.diag

import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executor

enum class DiagLevel(val code: Char) { INFO('I'), WARN('W'), ERROR('E') }

/**
 * Dziennik diagnostyki na telefonie: dwa pliki po najwyżej połowie [maxBytes]. Gdy bieżący się zapełni,
 * zastępuje poprzedni, więc zawsze zostaje ostatnie 100–200 KB. Nigdzie nie jest wysyłany.
 *
 * Czysty Kotlin (tylko [File]), żeby dało się testować. Błąd zapisu nie może zaszkodzić aplikacji, więc go pomijamy.
 *
 * @param executor zapis poza wątkiem wywołującym; w testach wykonuje od razu.
 */
class DiagnosticsRecorder(
    private val dir: File,
    private val redactor: Redactor = Redactor(),
    private val maxBytes: Int = MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val executor: Executor = Executor { it.run() },
) {
    private val current get() = File(dir, "events.log")
    private val previous get() = File(dir, "events.old.log")
    private val lock = Any()

    fun record(level: DiagLevel, tag: String, message: String) {
        val time = Instant.ofEpochMilli(clock()).truncatedTo(ChronoUnit.SECONDS)
        // Redakcja przed skróceniem, żeby ucięty w połowie adres nie prześlizgnął się przez wzorzec
        val text = redactor.redactAll(message).trimEnd().let { if (it.length > MAX_MESSAGE) it.take(MAX_MESSAGE) + "…" else it }
        val line = "$time ${level.code} $tag: ${text.replace("\n", "\n    ")}\n"
        executor.execute { append(line) }
    }

    private fun append(line: String) = synchronized(lock) {
        try {
            dir.mkdirs()
            val bytes = line.toByteArray()
            if (current.length() + bytes.size > maxBytes / 2) {
                previous.delete()
                current.renameTo(previous)
            }
            // Jeden wpis większy niż cały segment nie może rozepchnąć dziennika
            if (bytes.size <= maxBytes / 2) current.appendBytes(bytes)
        } catch (_: Exception) {
        }
    }

    /** Całość, od najstarszego wpisu. */
    fun read(): String = synchronized(lock) {
        listOf(previous, current).filter { it.exists() }.joinToString("") { f -> runCatching { f.readText() }.getOrDefault("") }
    }

    /** Ostatnie [count] ostrzeżeń i błędów (bez zwykłych zdarzeń), od najstarszego. */
    fun recentProblems(count: Int): List<String> = entries().filter { e -> LEVEL.find(e)?.groupValues?.get(1) in setOf("W", "E") }.takeLast(count)

    /** Wpisy; dalsze linie wpisu (stos wywołań) są wcięte i należą do poprzedniej. */
    fun entries(): List<String> {
        val out = mutableListOf<StringBuilder>()
        for (l in read().lineSequence()) {
            if (l.isBlank()) continue
            if (l.startsWith("    ") && out.isNotEmpty()) out.last().append('\n').append(l) else out += StringBuilder(l)
        }
        return out.map { it.toString() }
    }

    fun clear() = synchronized(lock) {
        current.delete()
        previous.delete()
        Unit
    }

    companion object {
        const val MAX_BYTES = 200 * 1024
        const val MAX_MESSAGE = 4_000
        private val LEVEL = Regex("""^\S+ ([IWE]) """)
    }
}
