package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.charging.ChargingMonitorService
import pl.foxsoftware.batterywatch.charging.ChargingTrigger
import pl.foxsoftware.batterywatch.data.ChargeSession
import pl.foxsoftware.batterywatch.data.ChargerInfo
import pl.foxsoftware.batterywatch.data.CsvExport
import pl.foxsoftware.batterywatch.data.Plug
import pl.foxsoftware.batterywatch.domain.ChargeNote
import pl.foxsoftware.batterywatch.domain.ChargeSample
import pl.foxsoftware.batterywatch.domain.ChargeSummary
import pl.foxsoftware.batterywatch.domain.ChargingAnalyzer
import pl.foxsoftware.batterywatch.domain.txt

data class ChargingDetail(
    val session: ChargeSession,
    val samples: List<ChargeSample>,
    val summary: ChargeSummary?,
    val notes: List<ChargeNote>,
)

data class ChargingSettings(
    val autoMonitor: Boolean, val targetLevel: Int, val tempAlarmC: Int, val summary: Boolean, val autoStartFailedAt: Long,
)

data class ChargingState(
    val charger: ChargerInfo? = null,
    val sessions: List<ChargeSession> = emptyList(),
    val detail: ChargingDetail? = null,
    /** Średnia szacowanej pojemności z ostatnich sesji (min. 15% doładowania każda). */
    val avgCapacityMah: Int? = null,
    val capacitySessions: Int = 0,
)

class ChargingViewModel(app: Application) : GraphViewModel(app) {

    private val db get() = graph.chargingDb
    private val prefs get() = graph.chargingPrefs

    /** Id sesji ładowania, gdy usługa monitorująca działa. */
    val active: StateFlow<Long?> = ChargingMonitorService.activeSession

    private val _state = MutableStateFlow(ChargingState())
    val state: StateFlow<ChargingState> = _state.asStateFlow()

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<ChargingSettings> = _settings.asStateFlow()

    /** Wybrana sesja w historii; null = bieżąca albo ostatnia. */
    private var selectedSessionId: Long? = null
    /** Odczyty co 10 s i po każdej zmianie nie mogą się wyprzedzać. */
    private val mutex = Mutex()

    private fun readSettings() =
        ChargingSettings(prefs.autoMonitor, prefs.targetLevel, prefs.tempAlarmC, prefs.summary, prefs.lastAutoStartFailedAt)

    /** [full] przelicza też średnią pojemność ze wszystkich sesji (cięższe, tylko przy wejściu na ekran). */
    fun refresh(full: Boolean = false) = launchSafely("charging") {
        mutex.withLock { load(full) }
    }

    private suspend fun load(full: Boolean) {
        // Dopóki Diagnoza nigdy nie działała, pojemność fabryczna jest nieznana i nie porównujemy z nią wyniku
        graph.analysis.state.value.report?.estimatedCapacityMah?.takeIf { it > 0 }?.let { prefs.designCapacityMah = it }
        val design = prefs.designCapacityMah.takeIf { it > 0 }
        _state.value = withContext(Dispatchers.IO) {
            val sessions = db.sessions()
            val chosen = selectedSessionId?.let { id -> sessions.firstOrNull { it.id == id } }
                ?: sessions.firstOrNull { it.id == active.value }
                ?: sessions.firstOrNull()
            val detail = chosen?.let { session ->
                val samples = db.samples(session.id)
                val summary = ChargingAnalyzer.summarize(samples, design)
                val notes = summary?.let {
                    ChargingAnalyzer.notes(it, session.maxChargerW, design, wired = Plug.isWired(session.plug))
                }.orEmpty()
                ChargingDetail(session, samples, summary, notes)
            }
            var avg = _state.value.avgCapacityMah
            var avgN = _state.value.capacitySessions
            if (full) {
                val caps = sessions.filter { !it.active }.take(10).mapNotNull {
                    ChargingAnalyzer.summarize(db.samples(it.id), design)?.estimatedCapacityMah
                }
                avg = caps.takeIf { it.isNotEmpty() }?.average()?.toInt()
                avgN = caps.size
            }
            ChargingState(graph.reader.charger(), sessions, detail, avg, avgN)
        }
        _settings.value = readSettings()
    }

    fun select(id: Long?) {
        selectedSessionId = id
        refresh()
    }

    fun delete(id: Long) = launchSafely("charging") {
        mutex.withLock {
            withContext(Dispatchers.IO) { db.deleteSession(id) }
            if (selectedSessionId == id) selectedSessionId = null
            load(full = true)
        }
    }

    fun startMonitor() {
        if (!graph.reader.charger().connected) {
            graph.messages.show(txt(R.string.msg_plug_in))
            return
        }
        prefs.suppressedUntilUnplug = false
        prefs.lastAutoStartFailedAt = 0
        selectedSessionId = null
        if (!ChargingMonitorService.start(getApplication())) graph.messages.show(txt(R.string.msg_monitor_blocked), reportable = true)
        refresh()
    }

    fun stopMonitor() {
        ChargingMonitorService.stop(getApplication())
        graph.messages.show(txt(R.string.msg_monitor_stopped))
    }

    fun setAutoMonitor(on: Boolean) {
        prefs.autoMonitor = on
        if (on) ChargingTrigger.arm(getApplication()) else ChargingTrigger.disarm(getApplication())
        _settings.value = readSettings()
    }

    fun setTargetLevel(pct: Int) {
        prefs.targetLevel = pct
        _settings.value = readSettings()
    }

    fun setTempAlarm(c: Int) {
        prefs.tempAlarmC = c
        _settings.value = readSettings()
    }

    fun setSummary(on: Boolean) {
        prefs.summary = on
        _settings.value = readSettings()
    }

    fun export(uri: Uri) = exportCsv(uri) { CsvExport.charging(db.export()) }
}
