package pl.foxsoftware.batterywatch.data.diag

/**
 * Wejście do dziennika z dowolnego miejsca aplikacji. Bez podłączonego [recorder] (testy, bardzo wczesny start)
 * nic nie robi.
 */
object Diag {

    @Volatile var recorder: DiagnosticsRecorder? = null

    fun event(tag: String, message: String) = write(DiagLevel.INFO, tag, message)

    fun warn(tag: String, message: String) = write(DiagLevel.WARN, tag, message)

    fun error(tag: String, e: Throwable) = write(DiagLevel.ERROR, tag, e.stackTraceToString())

    /** Nieudane polecenie. [exitCode] null = nie wiadomo (przerwane albo nieuruchomione). */
    fun shell(command: String, exitCode: Int?, stderr: String) =
        repeating("shell", "`${command.take(200)}` exit=${exitCode ?: "?"} ${stderr.trim().take(500)}")

    /** Zrzut, z którego parser nic nie odczytał, choć powinien. */
    fun parser(name: String, detail: String) = repeating("parser", "$name: $detail")

    private val seen = mutableMapOf<String, Int>()

    /**
     * Ekran odświeża się co kilka sekund, więc ta sama odmowa zapełniłaby dziennik i wypchnęła inne błędy.
     * Zapisujemy wystąpienia nr 1, 10, 100…
     */
    private fun repeating(tag: String, message: String) {
        val count = synchronized(seen) {
            // Komunikaty bywają zmienne (np. z czasem); mapa nie może rosnąć bez końca
            if (seen.size > 200) seen.clear()
            seen.merge(tag + message, 1, Int::plus) ?: 1
        }
        if (generateSequence(1) { it * 10 }.takeWhile { it <= count }.last() == count) {
            write(DiagLevel.WARN, tag, if (count == 1) message else "(×$count) $message")
        }
    }

    private fun write(level: DiagLevel, tag: String, message: String) {
        recorder?.record(level, tag, message)
    }
}
