package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.Report

data class ReportState(
    val description: String = "",
    val includeDumps: Boolean = false,
    val building: Boolean = true,
    val report: Report? = null,
)

/** Raport błędu: to, co widać w podglądzie, jest dokładnie tym, co trafi do schowka albo pliku. */
class ReportViewModel(app: Application) : GraphViewModel(app) {

    val pendingCrash: StateFlow<Boolean> = graph.diagnostics.pendingCrash

    private val _state = MutableStateFlow(ReportState())
    val state: StateFlow<ReportState> = _state.asStateFlow()

    private var job: Job? = null

    fun rebuild(delayMs: Long = 0) {
        job?.cancel()
        // Do końca budowania stary raport znika: nie da się udostępnić wersji innej niż w podglądzie
        _state.update { it.copy(building = true, report = null) }
        job = launchSafely("report") {
            delay(delayMs)
            val s = _state.value
            val report = graph.diagnostics.build(graph.status.status.value, graph.analysis.state.value, s.description, s.includeDumps)
            _state.update { it.copy(building = false, report = report) }
        }
    }

    fun setDescription(text: String) {
        _state.update { it.copy(description = text) }
        rebuild(delayMs = 400)
    }

    fun setIncludeDumps(on: Boolean) {
        _state.update { it.copy(includeDumps = on) }
        rebuild()
    }

    fun shareMarkdown(onReady: (Uri) -> Unit) = withReport { r ->
        onReady(graph.diagnostics.shareable(graph.diagnostics.fileName("md"), r.markdown.toByteArray()))
    }

    fun shareZip(onReady: (Uri) -> Unit) = withReport { r ->
        onReady(graph.diagnostics.shareable(graph.diagnostics.fileName("zip"), graph.diagnostics.zip(r)))
    }

    fun saveToDownloads() = withReport { r ->
        val name = graph.diagnostics.fileName("md")
        graph.diagnostics.saveToDownloads(name, "text/markdown", r.markdown.toByteArray())
        graph.messages.show(txt(R.string.report_saved, name))
    }

    private fun withReport(block: suspend (Report) -> Unit) = launchSafely("report") { _state.value.report?.let { block(it) } }

    fun copy() = withReport { r ->
        val app = getApplication<Application>()
        app.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(app.getString(R.string.report_clip_label), r.markdown))
        // Od Androida 13 potwierdzenie skopiowania pokazuje system
        if (Build.VERSION.SDK_INT < 33) graph.messages.show(txt(R.string.report_copied))
    }

    /** Użytkownik nie chce raportu: przy następnym starcie nie pytamy o tę samą awarię. */
    fun dismissCrash() = graph.diagnostics.dismissCrash()

    /** Ekran zamknięty: awaria była już w raporcie, więc nie pytamy o nią znowu, a opis znika. */
    fun close() {
        job?.cancel()
        dismissCrash()
        _state.value = ReportState()
    }
}
