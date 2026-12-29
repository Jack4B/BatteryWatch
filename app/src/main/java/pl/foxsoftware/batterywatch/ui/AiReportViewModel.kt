package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.HistoryDb
import pl.foxsoftware.batterywatch.domain.AiChange
import pl.foxsoftware.batterywatch.domain.AiReport
import pl.foxsoftware.batterywatch.domain.AiReportInput
import pl.foxsoftware.batterywatch.domain.BatteryInsights
import pl.foxsoftware.batterywatch.domain.HistoryAnalyzer
import pl.foxsoftware.batterywatch.domain.resolve
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.state.DiagnosisState
import pl.foxsoftware.batterywatch.state.repairPlan

/** [text] null = raport jeszcze powstaje albo nie ma danych. */
data class AiReportState(val question: String = "", val text: String? = null)

/** Raport dla AI: podgląd jest dokładnie tym, co trafi do schowka, innej aplikacji albo pliku. */
class AiReportViewModel(app: Application) : GraphViewModel(app) {

    val analysis: StateFlow<DiagnosisState> = graph.analysis.state
    val status: StateFlow<DeviceStatus> = graph.status.status

    private val _state = MutableStateFlow(AiReportState())
    val state: StateFlow<AiReportState> = _state.asStateFlow()

    private var job: Job? = null

    fun rebuild(delayMs: Long = 0) {
        job?.cancel()
        // Do końca budowania stary raport znika: nie da się wysłać wersji innej niż w podglądzie
        _state.update { it.copy(text = null) }
        job = launchSafely("ai report") {
            delay(delayMs)
            val question = _state.value.question
            val text = withContext(Dispatchers.IO) { build(question) }
            _state.update { it.copy(text = text) }
        }
    }

    fun setQuestion(text: String) {
        _state.update { it.copy(question = text.take(MAX_QUESTION)) }
        rebuild(delayMs = 400)
    }

    fun analyze() = graph.analysis.analyze()

    private suspend fun build(question: String): String? {
        val d = analysis.value
        val report = d.report ?: return null
        val s = status.value
        // Świeży odczyt: wspólny stan bywa sprzed ostatniej zmiany, a raport ma pokazać, co obowiązuje teraz
        val device = graph.reader.snapshot()
        val now = System.currentTimeMillis()
        val charger = graph.reader.charger()
        val samples = graph.historyDb.since(now - HistoryDb.RETENTION_DAYS * 86_400_000L)
        val input = AiReportInput(
            appVersion = graph.diagnostics.version,
            phone = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            question = question,
            analyzedAt = d.analyzedAt ?: now,
            report = report, suspects = d.suspects, signals = d.signals,
            plan = graph.repairPlan().first(), previousCycle = d.previousCycle,
            device = device, temperatureC = graph.reader.live().temperatureC,
            capacityMah = d.capacityMah, stateOfHealthPct = charger.stateOfHealthPct, cycleCount = charger.cycleCount,
            restricted = s.restricted, trusted = graph.trusted.packages.value, protection = d.protection,
            changes = graph.changeLog.changes.value.map { c -> AiChange(c.packageName?.let(graph.names::nameOf), c.timestamp, c.title(), c.values(), c.overridden(device)) },
            days = HistoryAnalyzer.daily(samples),
            nights = BatteryInsights.nights(samples, now),
            sessions = graph.chargingDb.sessions(limit = 5),
            userId = Process.myUid() / 100_000,
            resetBelowFull = d.resetBelowFull,
        )
        return AiReport(
            input, graph.names::name, graph.names::packageOf,
            redact = graph.diagnostics::redact, text = { it.resolve(getApplication<Application>()) },
        ).markdown()
    }

    fun copy() = withText { copyText(R.string.ai_title, it) }

    fun saveToDownloads() = withText {
        val name = graph.diagnostics.fileName("md", prefix = "batterywatch-ai")
        graph.diagnostics.saveToDownloads(name, "text/markdown", it.toByteArray())
        graph.messages.show(txt(R.string.report_saved, name))
    }

    private fun withText(block: suspend (String) -> Unit) = launchSafely("ai report") { _state.value.text?.let { block(it) } }

    private companion object {
        const val MAX_QUESTION = 1_000
    }
}
