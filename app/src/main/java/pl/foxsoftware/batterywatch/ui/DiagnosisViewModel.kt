package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.CsvExport
import pl.foxsoftware.batterywatch.domain.AppSearch
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.RepairPlan
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.state.DiagnosisState
import pl.foxsoftware.batterywatch.state.repairPlan

/** Diagnoza: podejrzani, plan naprawy i dane szczegółowe. */
class DiagnosisViewModel(app: Application) : GraphViewModel(app) {

    val state: StateFlow<DiagnosisState> = graph.analysis.state
    val status: StateFlow<DeviceStatus> = graph.status.status
    val busy: StateFlow<Boolean> = graph.actions.busy

    /** Plan liczony poza kompozycją, tylko gdy zmienią się dane; null przed pierwszą analizą. */
    val plan: StateFlow<RepairPlan?> = graph.repairPlan().state(null)

    fun appName(uid: Int): String = graph.names.name(uid)

    fun search(apps: List<AppUsage>, query: String): List<AppUsage> =
        if (query.isBlank()) apps.filter { it.onBatteryMah >= 1 }.take(25)
        else AppSearch.search(apps, query, graph.names::name, graph.names::packageOf)

    /** Pierwsze wejście na ekran albo „Spróbuj ponownie”. */
    fun analyzeIfNeeded() {
        if (state.value.report == null && state.value.error == null) graph.analysis.analyze()
    }

    fun analyze() = graph.analysis.analyze()

    fun startNewMeasurement() = graph.analysis.startNewMeasurement { ok ->
        graph.messages.show(txt(if (ok) R.string.measure_done else R.string.measure_failed), reportable = !ok)
    }

    fun setMarkedDone(findingId: String, done: Boolean) = graph.analysis.setMarkedDone(findingId, done)

    fun runAll(actions: List<FixAction>) = graph.actions.runAll(actions)

    fun restrictAll(packages: List<String>, profile: RestrictionProfile) =
        graph.actions.launch { graph.executor.restrict(packages, profile) }

    fun exportApps(uri: Uri) = exportCsv(uri) {
        CsvExport.apps(state.value.report?.apps.orEmpty(), graph.names::name, graph.names::packageOf)
    }
}
