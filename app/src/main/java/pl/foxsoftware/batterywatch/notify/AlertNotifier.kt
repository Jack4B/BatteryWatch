package pl.foxsoftware.batterywatch.notify

import android.content.Context
import kotlinx.coroutines.CancellationException
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.charging.ChargingMonitorService
import pl.foxsoftware.batterywatch.data.AlertPrefs
import pl.foxsoftware.batterywatch.data.AppNames
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.DeviceReader
import pl.foxsoftware.batterywatch.data.DrainSplit
import pl.foxsoftware.batterywatch.data.HistoryDb
import pl.foxsoftware.batterywatch.data.ShellRunner
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.BatteryAlert
import pl.foxsoftware.batterywatch.domain.BatteryAlerts
import pl.foxsoftware.batterywatch.domain.ChangeLog
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.NightSummary
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.joinTxt
import pl.foxsoftware.batterywatch.domain.resolve
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.ui.MainTab
import pl.foxsoftware.batterywatch.ui.title

/** Po każdej próbce historii sprawdza reguły z [BatteryAlerts] i pokazuje powiadomienia. */
class AlertNotifier(
    private val context: Context,
    private val prefs: AlertPrefs,
    private val history: HistoryDb,
    private val changes: ChangeLog,
    private val reader: DeviceReader,
    private val names: AppNames,
) {

    suspend fun check(now: Long = System.currentTimeMillis()) {
        // Bez zgody na powiadomienia nie zapisujemy ich jako pokazanych: po zgodzie zaległe jeszcze przyjdą
        if (!Notifications.allowed(context)) return
        val settings = prefs.settings.value
        val overridden = if (settings.settingChanged && changes.changes.value.any { !it.kind.aboutApp }) {
            val device = reader.snapshot()
            changes.changes.value.mapNotNull { c -> c.overriddenBy(device)?.let { c to it } }
        } else {
            emptyList()
        }
        val (alerts, next) = BatteryAlerts.evaluate(history.since(now - SAMPLES_MS), now, settings, prefs.history, overridden)
        alerts.forEach { show(it) }
        prefs.history = next
    }

    private suspend fun show(alert: BatteryAlert) {
        val (id, tab) = when (alert) {
            is BatteryAlert.FastDrain -> Notifications.ID_DRAIN to MainTab.DIAGNOSIS
            is BatteryAlert.Hot -> Notifications.ID_HOT to MainTab.OVERVIEW
            is BatteryAlert.WontLastNight -> Notifications.ID_EVENING to MainTab.OVERVIEW
            is BatteryAlert.SettingChanged -> Notifications.ID_SETTING to MainTab.MANAGE
            is BatteryAlert.Night -> Notifications.ID_NIGHT to MainTab.HISTORY
        }
        val (title, text) = alert.message(culprits = if (alert is BatteryAlert.FastDrain) culprits() else emptyList())
        Notifications.show(
            context, id, if (alert is BatteryAlert.Night) Notifications.CHANNEL_SUMMARY else Notifications.CHANNEL_BATTERY,
            R.drawable.ic_stat_battery, title.resolve(context), text.resolve(context), tab,
        )
        // Numer, bo nazwy klas zmienia R8
        Diag.event("alert", "id=$id")
    }

    /**
     * Aplikacje, które od ładowania zużyły najwięcej przy zgaszonym ekranie. Czytane tylko do alertu o szybkim
     * zużyciu (najwyżej dwa razy na dobę), bo to ciężki odczyt. Pusta lista, gdy brak uprawnień albo podziału.
     */
    private suspend fun culprits(): List<String> = try {
        if (!reader.permissions().canReadStats) emptyList() else {
            val report = BatteryStatsParser.parse(ShellRunner.dumpsys("batterystats"))
            if (report.split == DrainSplit.NONE) emptyList() else {
                report.apps.filter { it.onBatteryScreenOffMah >= 5 }.sortedByDescending { it.onBatteryScreenOffMah }.take(3).map { names.name(it.uid) }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.error("alert", e)
        emptyList()
    }

    private companion object {
        /** Tydzień nocy do porównania i zapas na ich początek. */
        const val SAMPLES_MS = 8 * 86_400_000L
    }
}

/** Tytuł i treść powiadomienia. */
fun BatteryAlert.message(culprits: List<String> = emptyList()): Pair<Txt, Txt> = when (this) {
    is BatteryAlert.FastDrain -> txt(R.string.notif_drain_title, pctPerHour) to joinTxt(
        if (culprits.isEmpty()) null else txt(R.string.notif_drain_apps, culprits.joinToString(", ")), txt(R.string.notif_drain_text),
    )
    is BatteryAlert.Hot -> txt(R.string.notif_hot_title, temperatureC) to txt(R.string.notif_hot_text)
    is BatteryAlert.WontLastNight -> txt(R.string.notif_evening_title) to
        if (morningPct > 0) txt(R.string.notif_evening_text, levelPct, morningPct) else txt(R.string.notif_evening_empty, levelPct)
    is BatteryAlert.SettingChanged -> txt(R.string.notif_setting_title) to
        txt(R.string.notif_setting_text, Txt.Join(changes.map { it.title() }, ", "))
    is BatteryAlert.Night -> txt(R.string.notif_night_title, night.dropPct, FindingsEngine.fmt((night.batteryHours * 3_600_000).toLong())) to
        joinTxt(night.rateText(), txt(R.string.notif_night_screen, night.screenOnMinutes), usualPctPerHour?.let { txt(R.string.notif_night_usual, it) })
}

private fun NightSummary.rateText() = txt(R.string.notif_night_rate, pctPerHour)
