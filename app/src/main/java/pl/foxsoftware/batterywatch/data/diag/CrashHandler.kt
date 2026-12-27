package pl.foxsoftware.batterywatch.data.diag

import java.io.File

/**
 * Zapisuje stos wywołań nieoczekiwanego błędu do pliku i oddaje sterowanie poprzedniej obsłudze
 * (Android zamyka aplikację jak zwykle). Przy następnym uruchomieniu UI proponuje przygotowanie raportu.
 */
class CrashHandler(
    private val file: File,
    private val redactor: Redactor,
    private val version: String,
    private val next: Thread.UncaughtExceptionHandler?,
    private val clock: () -> Long = System::currentTimeMillis,
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(t: Thread, e: Throwable) {
        try {
            file.parentFile?.mkdirs()
            val time = java.time.Instant.ofEpochMilli(clock()).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
            file.writeText("$time BatteryWatch $version, thread ${t.name}\n" + redactor.redactAll(e.stackTraceToString()).take(MAX_TRACE))
        } catch (_: Throwable) {
            // Druga awaria w obsłudze awarii ukryłaby pierwszą
        }
        next?.uncaughtException(t, e)
    }

    companion object {
        /** Tyle wystarcza na pierwszy wyjątek i jego przyczyny. */
        const val MAX_TRACE = 16_000

        fun install(handler: CrashHandler) = Thread.setDefaultUncaughtExceptionHandler(handler)
    }
}
