package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.CpuInfo
import pl.foxsoftware.batterywatch.data.CpuInfoParser
import pl.foxsoftware.batterywatch.data.LiveBattery
import pl.foxsoftware.batterywatch.data.PermissionDeniedException
import pl.foxsoftware.batterywatch.data.ServiceUnavailableException
import pl.foxsoftware.batterywatch.data.ShellRunner
import pl.foxsoftware.batterywatch.data.ShizukuShell
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdle
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdleParser
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.data.Sample
import pl.foxsoftware.batterywatch.domain.BatteryInsights
import pl.foxsoftware.batterywatch.domain.Forecast
import pl.foxsoftware.batterywatch.domain.HistoryAnalyzer
import pl.foxsoftware.batterywatch.domain.TimePoint
import pl.foxsoftware.batterywatch.overlay.OverlayField
import pl.foxsoftware.batterywatch.overlay.OverlayPrefs
import pl.foxsoftware.batterywatch.overlay.OverlayService
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.state.DiagnosisState

/**
 * Stan sekcji "Top procesy": [info] z ostatniego odczytu albo [error] do pokazania zamiast listy.
 * [unavailable]: system nie udostępnia cpuinfo aplikacji (bez Shizuku), UI pokazuje wtedy dane z batterystats.
 */
data class CpuState(val info: CpuInfo? = null, val error: Txt? = null, val unavailable: Boolean = false)

data class DayState(val level: List<List<TimePoint>> = emptyList(), val from: Long = 0, val to: Long = 0, val forecast: Forecast? = null)

/** Przegląd: bateria teraz, najwięksi podejrzani, procesy i pływająca nakładka. */
class OverviewViewModel(app: Application) : GraphViewModel(app) {

    val status: StateFlow<DeviceStatus> = graph.status.status
    val diagnosis: StateFlow<DiagnosisState> = graph.analysis.state

    private val _live = MutableStateFlow<List<LiveBattery>>(emptyList())
    val live: StateFlow<List<LiveBattery>> = _live.asStateFlow()

    private val _day = MutableStateFlow(DayState())
    /** Ostatnia doba z historii. */
    val day: StateFlow<DayState> = _day.asStateFlow()

    suspend fun refreshDay() {
        val now = System.currentTimeMillis()
        val samples = withContext(Dispatchers.IO) { graph.historyDb.since(now - 24 * 3_600_000L) }
        val live = withContext(Dispatchers.IO) { graph.reader.live() }
        // Bieżący odczyt domyka wykres: ostatnia próbka ma do kwadransa
        val last = Sample(live.timestamp, live.levelPct, live.dischargeMa, live.temperatureC, live.charging, if (live.screenOn) 1.0 else 0.0)
        val all = samples + last
        _day.value = DayState(
            HistoryAnalyzer.series(all) { it.levelPct.toFloat() }, all.first().timestamp, last.timestamp,
            BatteryInsights.forecast(all, now, live.levelPct, live.plugged != null || live.charging),
        )
    }

    /** null = jeszcze nie odczytano. */
    private val _cpu = MutableStateFlow<CpuState?>(null)
    val cpu: StateFlow<CpuState?> = _cpu.asStateFlow()

    /** Stan Doze; null = nie da się odczytać. */
    private val _doze = MutableStateFlow<DeviceIdle?>(null)
    val doze: StateFlow<DeviceIdle?> = _doze.asStateFlow()

    val overlayRunning: StateFlow<Boolean> = OverlayService.running
    private val _overlayFields = MutableStateFlow(OverlayPrefs(app).fields)
    /** Pola wybrane do pokazania w dymku. */
    val overlayFields: StateFlow<Set<OverlayField>> = _overlayFields.asStateFlow()

    fun appName(uid: Int): String = graph.names.name(uid)

    suspend fun sampleLive() {
        val s = withContext(Dispatchers.IO) { graph.reader.live() }
        _live.update { (it + s).takeLast(MAX_SAMPLES) }
    }

    suspend fun refreshDoze() {
        _doze.value = try {
            DeviceIdleParser.parse(ShellRunner.dumpsys("deviceidle")).takeIf { it.deepState != null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun refreshCpu() {
        val direct = try {
            CpuState(info = CpuInfoParser.parse(ShellRunner.dumpsys("cpuinfo")))
        } catch (e: CancellationException) {
            throw e
        } catch (_: ServiceUnavailableException) {
            CpuState(unavailable = true)
        } catch (e: PermissionDeniedException) {
            CpuState(error = txt(R.string.err_permission_denied, e.permission))
        } catch (e: Exception) {
            CpuState(error = txt(R.string.msg_error, e.message ?: e.javaClass.simpleName))
        }
        // Część producentów (np. Samsung) zwraca procesowi aplikacji puste lub obcięte cpuinfo;
        // przez Shizuku polecenie idzie jako uid shell, który zawsze ma DUMP.
        val viaShizuku = if (direct.info?.processes.isNullOrEmpty() && ShizukuShell.available()) {
            val r = ShizukuShell.run("dumpsys cpuinfo")
            CpuInfoParser.parse(r.output).takeIf { r.ok && it.processes.isNotEmpty() }
        } else {
            null
        }
        if (viaShizuku == null) direct.info?.rawHead?.takeIf { it.isNotBlank() }?.let { Diag.parser("cpuinfo", it) }
        _cpu.value = viaShizuku?.let { CpuState(info = it) } ?: direct
    }

    fun analyze() = graph.analysis.analyze()

    fun setOverlayField(field: OverlayField, on: Boolean) {
        val next = if (on) _overlayFields.value + field else _overlayFields.value - field
        if (next.isEmpty()) return
        OverlayService.setFields(getApplication(), next)
        _overlayFields.value = next
    }

    /** Włącza/wyłącza nakładkę. Gdy brak uprawnienia, UI otwiera ustawienia systemowe. */
    fun setOverlay(on: Boolean) {
        val app = getApplication<Application>()
        if (!on) {
            OverlayService.disable(app)
        } else if (!OverlayService.enable(app) && Settings.canDrawOverlays(app)) {
            graph.messages.show(txt(R.string.msg_overlay_blocked), reportable = true)
        }
    }

    /** Użytkownik chce nakładkę, ale najpierw musi nadać uprawnienie; po powrocie do aplikacji ruszy sama. */
    fun wantOverlayAfterPermission() {
        OverlayPrefs(getApplication()).enabled = true
    }

    private companion object {
        /** 10 minut co 2 s. */
        const val MAX_SAMPLES = 300
    }
}
