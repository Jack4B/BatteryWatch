package pl.foxsoftware.batterywatch.state

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import pl.foxsoftware.batterywatch.BatteryWatchApp
import pl.foxsoftware.batterywatch.data.AlertPrefs
import pl.foxsoftware.batterywatch.data.AppNames
import pl.foxsoftware.batterywatch.data.AppRolesReader
import pl.foxsoftware.batterywatch.data.ChargingDb
import pl.foxsoftware.batterywatch.data.ChargingPrefs
import pl.foxsoftware.batterywatch.data.DeviceReader
import pl.foxsoftware.batterywatch.data.HistoryDb
import pl.foxsoftware.batterywatch.data.PlanPrefs
import pl.foxsoftware.batterywatch.data.PrefsBackupStore
import pl.foxsoftware.batterywatch.data.PrefsChangeStore
import pl.foxsoftware.batterywatch.data.ShizukuShell
import pl.foxsoftware.batterywatch.data.SignalsCollector
import pl.foxsoftware.batterywatch.data.TrustedApps
import pl.foxsoftware.batterywatch.data.UiPrefs
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.ActionExecutor
import pl.foxsoftware.batterywatch.domain.AppController
import pl.foxsoftware.batterywatch.domain.ChangeLog
import pl.foxsoftware.batterywatch.notify.AlertNotifier
import pl.foxsoftware.batterywatch.update.Updater

/**
 * Obiekty wspólne dla całego procesu: ekrany, usługi i zadania w tle używają tych samych baz, dziennika i stanu.
 * Zwykłe tworzenie przez `lazy` zamiast biblioteki do wstrzykiwania zależności: aplikacja jest na to za mała.
 */
class AppGraph(app: Application) {

    /** Praca, która ma przeżyć zamknięcie ekranu. Wyjątek w jednym zadaniu trafia do dziennika, a nie zamyka aplikacji. */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Diag.error("background", e) },
    )

    val diagnostics = Diagnostics(app)
    val messages = Messages()
    val uiPrefs by lazy { UiPrefs(app) }
    val trusted by lazy { TrustedApps(app) }
    val chargingPrefs by lazy { ChargingPrefs(app) }

    // Jedno połączenie z każdą bazą na proces; osobne obiekty w usłudze i zadaniu nie były zamykane
    val historyDb by lazy { HistoryDb(app) }
    val chargingDb by lazy { ChargingDb(app) }

    val alertPrefs by lazy { AlertPrefs(app) }
    val alerts by lazy { AlertNotifier(app, alertPrefs, historyDb, changeLog, reader, names) }

    val reader by lazy { DeviceReader(app) }
    val names by lazy { AppNames(app) }
    private val roles by lazy { AppRolesReader(app) }

    val changeLog by lazy { ChangeLog(PrefsChangeStore(app)) }
    val apps by lazy {
        // Role czytane tuż przed zmianą: domyślny telefon czy klawiatura mogły się zmienić od ostatniej analizy
        AppController(ShizukuShell, changeLog, names::uidOf) { pkg -> names.protection(pkg, roles.read()) }
    }
    val executor by lazy { ActionExecutor(app, ShizukuShell, changeLog, apps, names::nameOf, reader::wifiScanAlways) }

    val status by lazy { StatusRepository(app, reader, scope) }
    val analysis by lazy {
        AnalysisRepository(reader, names, roles, SignalsCollector(), trusted, PlanPrefs(app), status, ShizukuShell, scope)
    }
    val presets by lazy {
        Presets(
            PrefsBackupStore(app), executor, apps, names, trusted, status,
            protectionOf = { pkg -> names.protection(pkg, roles.read()) },
            export = { name, json -> diagnostics.saveToDownloads(name, "application/json", json.toByteArray()) },
        )
    }
    val updater by lazy { Updater(app, status) }
    val actions by lazy { Actions(scope, executor, status, analysis, messages) }
}

val Context.graph: AppGraph get() = (applicationContext as BatteryWatchApp).graph
