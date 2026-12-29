package pl.foxsoftware.batterywatch.state

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.data.PermissionDeniedException
import pl.foxsoftware.batterywatch.data.ShellRunner
import pl.foxsoftware.batterywatch.data.ShizukuShell
import pl.foxsoftware.batterywatch.data.DeviceReader
import pl.foxsoftware.batterywatch.data.diag.CrashHandler
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.data.diag.DiagnosticsRecorder
import pl.foxsoftware.batterywatch.data.diag.Redactor
import pl.foxsoftware.batterywatch.data.diag.ReportBuilder
import pl.foxsoftware.batterywatch.data.diag.ReportInput
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/** Gotowy raport: [markdown] to dokładnie to, co użytkownik widzi w podglądzie i co zostanie udostępnione. */
data class Report(val markdown: String, val log: String, val crash: String?)

/**
 * Raport błędu bez internetu: dziennik zdarzeń, zapis awarii, składanie raportu oraz zapis i udostępnienie pliku.
 * Aplikacja niczego sama nie wysyła. Plik opuszcza telefon tylko przez okno udostępniania, które otwiera użytkownik.
 */
class Diagnostics(private val context: Context) {

    private val dir = File(context.filesDir, "diagnostics")
    private val crashFile = File(dir, "crash.txt")
    private val redactor = Redactor(listOfNotNull(deviceName()))
    private val recorder = DiagnosticsRecorder(dir, redactor, executor = Executors.newSingleThreadExecutor())

    private val _pendingCrash = MutableStateFlow(false)
    /** Aplikacja zamknęła się nieoczekiwanie i użytkownik jeszcze nie zdecydował, co z raportem. */
    val pendingCrash: StateFlow<Boolean> = _pendingCrash.asStateFlow()

    val version: String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    } catch (_: Exception) {
        "?"
    }

    /** Jak najwcześniej w procesie, żeby złapać też awarie startu. */
    fun start() {
        Diag.recorder = recorder
        CrashHandler.install(CrashHandler(crashFile, redactor, version, Thread.getDefaultUncaughtExceptionHandler()))
        _pendingCrash.value = crashFile.exists()
        Diag.event("app", "start $version, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
    }

    fun dismissCrash() {
        crashFile.delete()
        _pendingCrash.value = false
    }

    /** Nazwa telefonu nadana przez użytkownika często zawiera imię. */
    private fun deviceName(): String? = try {
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it != Build.MODEL }
    } catch (_: Exception) {
        null
    }

    suspend fun build(status: DeviceStatus, analysis: DiagnosisState, description: String, includeDumps: Boolean): Report =
        withContext(Dispatchers.IO) {
            val p = status.permissions ?: DeviceReader(context).permissions()
            val crash = runCatching { crashFile.takeIf { it.exists() }?.readText() }.getOrNull()
            val input = ReportInput(
                appVersion = version,
                manufacturer = Build.MANUFACTURER, model = Build.MODEL,
                androidRelease = Build.VERSION.RELEASE, sdk = Build.VERSION.SDK_INT, build = Build.DISPLAY,
                language = Locale.getDefault().toLanguageTag(),
                permissions = listOf(
                    "DUMP" to p.dump, "BATTERY_STATS" to p.batteryStats, "WRITE_SECURE_SETTINGS" to p.writeSecureSettings,
                    "PACKAGE_USAGE_STATS + GET_USAGE_STATS" to p.usageStats, "WRITE_SETTINGS" to p.writeSettings,
                ),
                shizuku = when {
                    ShizukuShell.hasPermission() -> "running, allowed"
                    ShizukuShell.isRunning() -> "running, not allowed"
                    else -> "not running"
                },
                sources = listOf(
                    "battery raw" to runCatching { DeviceReader(context).rawReadings() }.getOrElse { it.javaClass.simpleName },
                    "batterystats" to (analysis.report?.let { "apps=${it.apps.size}, split=${it.split}" } ?: "not read"),
                    "other sources missing" to if (analysis.report == null) "not read" else analysis.signals.missing.joinToString().ifEmpty { "none" },
                ),
                description = description,
                crash = crash,
                problems = recorder.recentProblems(RECENT_PROBLEMS),
                dumpHeads = if (includeDumps) dumpHeads() else emptyList(),
            )
            Report(ReportBuilder.markdown(input, redactor), recorder.read(), crash)
        }

    /** Początki zrzutów pokazują format używany przez producenta; reszty (historii, aplikacji) nie bierzemy. */
    private suspend fun dumpHeads(): List<Pair<String, String>> = DUMPS.map { (args, from) ->
        val text = try {
            // Początek batterystats to historia zdarzeń z kontami i nazwami sieci; zaczynamy za nią
            val lines = ShellRunner.dumpsys(*args.toTypedArray()).lineSequence()
            (if (from == null) lines else lines.dropWhile { from !in it }).take(DUMP_LINES).joinToString("\n") { it.take(200) }
                .ifBlank { "(empty)" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PermissionDeniedException) {
            "missing ${e.permission}"
        } catch (e: Exception) {
            e.toString()
        }
        args.joinToString(" ") to text
    }

    /** Usuwa dane osobowe z tekstu, który ma opuścić telefon. */
    fun redact(text: String): String = redactor.redact(text)

    fun fileName(extension: String, prefix: String = "batterywatch-report"): String =
        "$prefix-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + "." + extension

    fun zip(report: Report): ByteArray = ReportBuilder.zip(
        listOfNotNull("report.md" to report.markdown, "events.log" to report.log, report.crash?.let { "crash.txt" to it }),
    )

    /** Zapisuje plik w pamięci podręcznej aplikacji i zwraca adres do udostępnienia. Starsze raporty kasuje. */
    suspend fun shareable(name: String, bytes: ByteArray): Uri = withContext(Dispatchers.IO) {
        val out = File(context.cacheDir, "reports").apply { mkdirs() }
        out.listFiles()?.forEach { it.delete() }
        val f = File(out, name).apply { writeBytes(bytes) }
        FileProvider.getUriForFile(context, context.packageName + ".files", f)
    }

    /** Pobrane pliki przez MediaStore: bez uprawnienia do pamięci. */
    suspend fun saveToDownloads(name: String, mime: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Downloads not available")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("Cannot open $name")).use { it.write(bytes) }
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
    }

    private companion object {
        const val RECENT_PROBLEMS = 30
        const val DUMP_LINES = 40
        val DUMPS = listOf(
            listOf("batterystats") to "Statistics since last charge",
            listOf("power") to "Wake Locks: size=",
            listOf("deviceidle") to "mState=",
            listOf("alarm") to "Alarm Stats:",
            listOf("jobscheduler") to "stats at ",
        )
    }
}
