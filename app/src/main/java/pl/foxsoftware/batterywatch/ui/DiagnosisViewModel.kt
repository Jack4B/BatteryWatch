package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.CsvExport
import pl.foxsoftware.batterywatch.domain.ActionExecutor
import pl.foxsoftware.batterywatch.domain.AppSearch
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.RepairPlan
import pl.foxsoftware.batterywatch.domain.RepairPlanner
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.state.AnalysisRepository
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.state.DiagnosisState

/** Diagnoza: podejrzani, plan naprawy i dane szczegółowe. */
class DiagnosisViewModel(app: Application) : GraphViewModel(app) {

    val state: StateFlow<DiagnosisState> = graph.analysis.state
    val status: StateFlow<DeviceStatus> = graph.status.status
    val busy: StateFlow<Boolean> = graph.actions.busy

    /** Plan liczony poza kompozycją, tylko gdy zmienią się dane; null przed pierwszą analizą. */
    val plan: StateFlow<RepairPlan?> =
        combine(graph.analysis.state, graph.status.status, graph.changeLog.changes, graph.analysis.markedDone) { d, s, changes, marked ->
            val r = d.report ?: return@combine null
            RepairPlanner.build(
                findings = d.findings,
                offRateNow = r.screenOffPctPerHour.takeIf { r.screenOffTimeMs >= AnalysisRepository.MIN_SCREEN_OFF_FOR_RATE_MS },
                device = s.snapshot,
                restricted = s.restricted.orEmpty(),
                appliedShell = changes.filter { it.kind == ChangeKind.WIFI_SCAN }.map { ActionExecutor.WIFI_SCAN + it.after }.toSet(),
                markedDone = marked,
                shizuku = s.shizuku.granted,
            )
        }.flowOn(Dispatchers.Default).state(null)

    fun appName(uid: Int): String = graph.names.name(uid)

    fun search(apps: List<AppUsage>, query: String): List<AppUsage> =
        if (query.isBlank()) apps.filter { it.onBatteryMah >= 1 }.take(25)
        else AppSearch.search(apps, query, graph.names::name, graph.names::packageOf)

    /** Pierwsze wejście na ekran albo „Spróbuj ponownie”. */
    fun analyzeIfNeeded() {
        if (state.value.report == null && state.value.error == null) graph.analysis.analyze()
    }

    fun analyze() = graph.analysis.analyze()

    fun setMarkedDone(findingId: String, done: Boolean) = graph.analysis.setMarkedDone(findingId, done)

    fun runAll(actions: List<FixAction>) = graph.actions.runAll(actions)

    fun restrictAll(packages: List<String>, profile: RestrictionProfile) =
        graph.actions.launch { graph.executor.restrict(packages, profile) }

    fun exportApps(uri: Uri) = exportCsv(uri) {
        CsvExport.apps(state.value.report?.apps.orEmpty(), graph.names::name, graph.names::packageOf)
    }
}
