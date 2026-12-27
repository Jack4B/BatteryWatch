package pl.foxsoftware.batterywatch.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.BatteryStatsReport
import pl.foxsoftware.batterywatch.data.TimedEntry
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.domain.ActionOutcome
import pl.foxsoftware.batterywatch.domain.AppControls
import pl.foxsoftware.batterywatch.domain.AppSearch
import pl.foxsoftware.batterywatch.domain.BackgroundOp
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.domain.StepResult
import pl.foxsoftware.batterywatch.domain.Suspect
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.update.UpdateState

/** Karta jednej aplikacji. */
data class AppSheetState(
    val suspect: Suspect,
    val report: BatteryStatsReport?,
    val usage: AppUsage?,
    val wakelocks: List<TimedEntry>,
    /** null bez Shizuku. */
    val controls: AppControls?,
    val changes: List<Change>,
    val trusted: Boolean,
    val restricted: Boolean,
    val shizuku: Boolean,
)

/** Zmiany jednej aplikacji na ekranie Zarządzanie. */
data class ManagedApp(val packageName: String, val name: String, val changes: List<Change>)

data class ManageState(
    val status: DeviceStatus = DeviceStatus(),
    val apps: List<ManagedApp> = emptyList(),
    /** Zmiany ustawień telefonu, od najnowszej. */
    val settings: List<Change> = emptyList(),
    val trusted: List<Pair<String, String>> = emptyList(),
) {
    val changeIds get() = apps.flatMap { a -> a.changes.map { it.id } } + settings.map { it.id }
}

/** Karta aplikacji i ekran Zarządzanie: wszystko, co zmienia aplikacje, i cofanie zmian. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppsViewModel(app: Application) : GraphViewModel(app) {

    val busy: StateFlow<Boolean> = graph.actions.busy
    val dynamicColor: StateFlow<Boolean> = graph.uiPrefs.dynamicColor

    private val selectedUid = MutableStateFlow<Int?>(null)

    /** Stan odczytany przez Shizuku; odświeżany po każdej zmianie tej aplikacji. */
    private val controls: StateFlow<Pair<String, AppControls?>?> =
        combine(selectedUid, graph.changeLog.changes, graph.status.status.map { it.shizuku.granted }, busy) { uid, _, granted, busy ->
            Triple(uid?.let(graph.names::packageOf), granted, busy)
        }.mapLatest { (pkg, granted, busy) ->
            // W trakcie zmiany odczyt pokazałby stan przejściowy
            if (pkg == null || busy) null else pkg to if (granted) graph.apps.read(pkg) else null
        }.flowOn(Dispatchers.Default).state(null)

    private val lastControls = MutableStateFlow<Pair<String, AppControls?>?>(null)

    init {
        // Między zmianami zostaje ostatni znany stan, żeby przełączniki nie migały
        viewModelScope.launch { controls.collect { if (it != null) lastControls.value = it } }
    }

    val sheet: StateFlow<AppSheetState?> =
        combine(
            combine(selectedUid, graph.analysis.state) { uid, d -> uid to d },
            graph.status.status, graph.changeLog.changes, graph.trusted.packages, lastControls,
        ) { (uid, d), status, changes, trusted, controls ->
            if (uid == null) return@combine null
            val suspect = graph.analysis.suspectFor(uid)
            val pkg = suspect.packageName
            AppSheetState(
                suspect = suspect,
                report = d.report,
                usage = d.report?.apps?.firstOrNull { it.uid == uid },
                wakelocks = d.report?.let { AppSearch.wakelocksOf(it, uid) }.orEmpty(),
                controls = controls?.takeIf { it.first == pkg }?.second,
                changes = changes.filter { it.packageName != null && it.packageName == pkg },
                trusted = pkg != null && pkg in trusted,
                restricted = pkg != null && pkg in status.restricted.orEmpty(),
                shizuku = status.shizuku.granted,
            )
        }.flowOn(Dispatchers.Default).state(null)

    val manage: StateFlow<ManageState> =
        combine(graph.status.status, graph.changeLog.changes, graph.trusted.packages) { status, changes, trusted ->
            ManageState(
                status = status,
                apps = changes.filter { it.kind.aboutApp }.groupBy { it.key }
                    .map { (pkg, list) -> ManagedApp(pkg, graph.names.nameOf(pkg), list.sortedByDescending { it.timestamp }) }
                    .sortedByDescending { it.changes.first().timestamp },
                settings = changes.filterNot { it.kind.aboutApp }.sortedByDescending { it.timestamp },
                trusted = trusted.map { it to graph.names.nameOf(it) }.sortedBy { it.second.lowercase() },
            )
        }.flowOn(Dispatchers.Default).state(ManageState())

    fun open(uid: Int) {
        selectedUid.value = uid
    }

    fun openPackage(pkg: String) = launchSafely("apps") {
        val uid = graph.names.uidOf(pkg)
        if (uid == null) graph.messages.show(txt(R.string.msg_app_missing, pkg)) else selectedUid.value = uid
    }

    fun close() {
        selectedUid.value = null
    }

    fun restrict(pkg: String, profile: RestrictionProfile) =
        graph.actions.launch { graph.executor.restrict(listOf(pkg), profile) }

    fun setBucket(pkg: String, bucket: StandbyBucket) = step(pkg) { graph.apps.setBucket(pkg, bucket) }

    fun setDozeException(pkg: String, listed: Boolean) = step(pkg) { graph.apps.setDozeException(pkg, listed) }

    fun setOp(pkg: String, op: BackgroundOp, allowed: Boolean) = step(pkg) { graph.apps.setOp(pkg, op, allowed) }

    private fun step(pkg: String, block: suspend () -> StepResult) =
        graph.actions.launch { graph.executor.outcome(pkg, block()) }

    fun forceStop(pkg: String) = graph.actions.launch { graph.executor.forceStop(pkg) }

    fun openSystemSettings(pkg: String) = graph.executor.openAppBattery(pkg)

    fun setTrusted(pkg: String, trusted: Boolean) {
        graph.trusted.set(pkg, trusted)
        graph.messages.show(
            ActionOutcome(txt(if (trusted) R.string.msg_trusted else R.string.msg_untrusted, graph.names.nameOf(pkg))),
        )
    }

    fun undo(ids: Collection<Long>) = graph.actions.undo(ids)

    fun run(action: FixAction) = graph.actions.run(action)

    val updates: StateFlow<UpdateState> = graph.updater.state

    fun setUpdates(on: Boolean) = graph.updater.setEnabled(on)

    /** W zakresie procesu, a nie ekranu: przejście na inną zakładkę nie przerywa pobierania. */
    fun checkUpdates() {
        graph.scope.launch { graph.updater.check() }
    }

    fun installUpdate() {
        graph.scope.launch { graph.updater.install() }
    }

    fun setDynamicColor(on: Boolean) = graph.uiPrefs.setDynamicColor(on)
}
