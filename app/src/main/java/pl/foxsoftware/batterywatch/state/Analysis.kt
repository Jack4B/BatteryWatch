package pl.foxsoftware.batterywatch.state

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.AppNames
import pl.foxsoftware.batterywatch.data.AppRolesReader
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.BatteryStatsReport
import pl.foxsoftware.batterywatch.data.CommandTimeoutException
import pl.foxsoftware.batterywatch.data.DeviceReader
import pl.foxsoftware.batterywatch.data.PermissionDeniedException
import pl.foxsoftware.batterywatch.data.PlanPrefs
import pl.foxsoftware.batterywatch.data.PreviousCycle
import pl.foxsoftware.batterywatch.data.ShellRunner
import pl.foxsoftware.batterywatch.data.SignalsCollector
import pl.foxsoftware.batterywatch.data.TrustedApps
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.BatteryCapacity
import pl.foxsoftware.batterywatch.domain.DeepSignals
import pl.foxsoftware.batterywatch.data.CommandShell
import pl.foxsoftware.batterywatch.domain.DrainSuspectsEngine
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.Finding
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.Suspect
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt

data class DiagnosisState(
    val loading: Boolean = false,
    val error: Txt? = null,
    val report: BatteryStatsReport? = null,
    val findings: List<Finding> = emptyList(),
    val analyzedAt: Long? = null,
    /** UID -> powód ochrony; brak klucza = wolno ograniczać. */
    val protection: Map<Int, ProtectionReason> = emptyMap(),
    val signals: DeepSignals = DeepSignals(),
    val suspects: List<Suspect> = emptyList(),
    /** Pojemność baterii z raportu albo z licznika ładunku; null = nieznana. */
    val capacityMah: Int? = null,
    /** Ustawienia telefonu z chwili analizy, z których powstały ustalenia. */
    val device: DeviceSnapshot? = null,
    /** Pakiety z raportu, które są teraz zatrzymane. */
    val stopped: Set<String> = emptySet(),
    /** Wynik z poprzedniego cyklu ładowania, do porównania „przed i po”. */
    val previousCycle: PreviousCycle? = null,
    /** Statystyki wyzerowano bez pełnego ładowania, przy najwyżej tylu % baterii; null = zwykły cykl. */
    val resetBelowFull: Int? = null,
)

/** Analiza batterystats i ocena podejrzanych. Jedna naraz; kolejne żądanie w trakcie czeka na tę samą. */
class AnalysisRepository(
    private val reader: DeviceReader,
    private val names: AppNames,
    private val roles: AppRolesReader,
    private val signals: SignalsCollector,
    private val trusted: TrustedApps,
    private val planPrefs: PlanPrefs,
    private val status: StatusRepository,
    private val shell: CommandShell,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DiagnosisState())
    val state: StateFlow<DiagnosisState> = _state.asStateFlow()

    /** Id ustaleń oznaczonych w planie jako zrobione (kroki, których stanu nie da się odczytać). */
    private val _markedDone = MutableStateFlow(planPrefs.markedDone)
    val markedDone: StateFlow<Set<String>> = _markedDone.asStateFlow()

    private var job: Job? = null

    init {
        // „Nie ruszaj” działa od razu, bez ponownej analizy
        scope.launch {
            trusted.packages.drop(1).collect {
                val s = _state.value
                if (s.report != null) _state.update {
                    it.copy(
                        suspects = suspects(s.report, s.signals, s.protection, s.capacityMah),
                        findings = s.device?.let { d -> findings(s.report, d, s.protection) } ?: it.findings,
                    )
                }
            }
        }
        // Zgoda Shizuku albo nadane uprawnienia: Diagnoza, która wcześniej nie miała skąd czytać, rusza sama
        scope.launch {
            status.canDiagnose.collect { can -> if (can && _state.value.report == null) analyze() }
        }
    }

    @Synchronized
    fun analyze() {
        if (job?.isActive == true) return
        job = scope.launch { run() }
    }

    /**
     * Zeruje statystyki systemu, żeby od razu zmierzyć skutek zmian, bez czekania na pełne ładowanie.
     * Nie da się tego cofnąć, więc najpierw świeża analiza zapisuje wynik do porównania „przed i po”.
     */
    @Synchronized
    fun startNewMeasurement(onDone: (Boolean) -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch {
            run()
            // Bez zapisanego wyniku nie kasujemy danych, z których powstał
            val ok = _state.value.error == null && shell.run("dumpsys batterystats --reset").let { it.ok && "reset" in it.output.lowercase() }
            if (ok) run()
            onDone(ok)
        }
    }

    private suspend fun run() {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val report = BatteryStatsParser.parse(ShellRunner.dumpsys("batterystats"))
            if (report.timeOnBatteryMs == 0L && report.apps.isEmpty()) Diag.parser("batterystats", "no apps and no time on battery")
            val snap = reader.snapshot()
            val deep = signals.collect()
            val currentRoles = roles.read()
            val uids = report.apps.mapTo(mutableSetOf()) { it.uid }
            // Także aplikacje spoza szacunku zużycia, bo i o nich mówią ustalenia i raport
            (report.bluetoothScans + report.partialWakelocks).mapNotNullTo(uids) { it.owner?.let(BatteryStatsParser::parseUid) }
            deep.alarms?.packages?.mapTo(uids) { it.uid }
            deep.jobs?.packages?.mapTo(uids) { it.uid }
            deep.power?.wakeLocks?.mapTo(uids) { it.blamedUid }
            deep.crashes?.mapTo(uids) { it.uid }
            val protection = uids.mapNotNull { uid -> names.protection(uid, currentRoles)?.let { uid to it } }.toMap()
            val capacity = BatteryCapacity.estimate(report.estimatedCapacityMah, snap.chargeCounterUah, snap.levelPct)
            val now = System.currentTimeMillis()
            val previous = withContext(Dispatchers.IO) {
                planPrefs.record(
                    report.startClockTime, now,
                    report.screenOffPctPerHour.takeIf { report.screenOffTimeMs >= MIN_SCREEN_OFF_FOR_RATE_MS },
                )
            }
            _markedDone.value = planPrefs.markedDone
            _state.value = DiagnosisState(
                report = report, device = snap, findings = findings(report, snap, protection), analyzedAt = now, protection = protection, signals = deep,
                suspects = suspects(report, deep, protection, capacity), capacityMah = capacity,
                stopped = stoppedIn(report), previousCycle = previous, resetBelowFull = report.resetBelowFull(snap.levelPct),
            )
            Diag.event("analysis", "apps=${report.apps.size} split=${report.split} missing=${deep.missing}")
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: PermissionDeniedException) {
            Diag.event("analysis", "missing ${e.permission}")
            fail(txt(R.string.err_permission_denied, e.permission))
        } catch (e: CommandTimeoutException) {
            Diag.error("analysis", e)
            fail(txt(R.string.err_timeout, e.timeoutMs / 1000))
        } catch (e: Exception) {
            Diag.error("analysis", e)
            fail(txt(R.string.err_analysis, e.message ?: e.javaClass.simpleName))
        }
    }

    private fun fail(message: Txt) = _state.update { it.copy(loading = false, error = message) }

    /** Aplikacje chronione i zostawione w spokoju zostają w opisie, ale nic z nimi nie proponujemy. */
    private fun findings(report: BatteryStatsReport, device: DeviceSnapshot, protection: Map<Int, ProtectionReason>): List<Finding> {
        fun alone(uid: Int) = uid in protection || names.packageOf(uid) in trusted.packages.value
        return FindingsEngine.evaluate(
            report, device, names::name, names::packageOf, { uid -> if (alone(uid)) null else names.packageOf(uid) }, ::alone,
        )
    }

    private fun suspects(report: BatteryStatsReport?, deep: DeepSignals, protection: Map<Int, ProtectionReason>, capacity: Int?): List<Suspect> =
        DrainSuspectsEngine.evaluate(report, deep, names::name, names::packageOf, protection::get, trusted.packages.value, capacity)

    /** Ocena aplikacji spoza listy podejrzanych (np. z wyszukiwarki). */
    fun suspectFor(uid: Int): Suspect {
        val s = _state.value
        return s.suspects.firstOrNull { it.uid == uid } ?: DrainSuspectsEngine.score(
            uid, names.packageOf(uid), s.report, s.signals, names::name, s.protection::get, s.capacityMah,
        )
    }

    /** Po zmianie w jednej aplikacji odświeżamy odczyty na żywo, bez ponownego czytania całego batterystats. */
    suspend fun refreshSignals() {
        val report = _state.value.report ?: return
        val deep = signals.collect()
        _state.update { it.copy(signals = deep, suspects = suspects(report, deep, it.protection, it.capacityMah), stopped = stoppedIn(report)) }
    }

    private fun stoppedIn(report: BatteryStatsReport) =
        report.apps.mapNotNull { names.packageOf(it.uid) }.filterTo(mutableSetOf(), names::isStopped)

    fun setMarkedDone(findingId: String, done: Boolean) {
        planPrefs.setMarked(findingId, done)
        _markedDone.value = planPrefs.markedDone
    }

    companion object {
        /** Krócej ekran zgaszony = %/h zbyt przypadkowy, żeby porównywać cykle. */
        const val MIN_SCREEN_OFF_FOR_RATE_MS = 3_600_000L
    }
}
