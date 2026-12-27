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
        write(DiagLevel.WARN, "shell", "`${command.take(200)}` exit=${exitCode ?: "?"} ${stderr.trim().take(500)}")

    /** Zrzut, z którego parser nic nie odczytał, choć powinien. */
    fun parser(name: String, detail: String) = write(DiagLevel.WARN, "parser", "$name: $detail")

    private fun write(level: DiagLevel, tag: String, message: String) {
        recorder?.record(level, tag, message)
    }
}
