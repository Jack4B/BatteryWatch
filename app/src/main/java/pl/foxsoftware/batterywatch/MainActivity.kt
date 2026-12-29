package pl.foxsoftware.batterywatch

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import pl.foxsoftware.batterywatch.charging.ChargingMonitorService
import pl.foxsoftware.batterywatch.charging.ChargingTrigger
import pl.foxsoftware.batterywatch.data.HistoryWorker
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.notify.Notifications
import pl.foxsoftware.batterywatch.overlay.OverlayService
import pl.foxsoftware.batterywatch.state.graph
import pl.foxsoftware.batterywatch.ui.AppRoot
import pl.foxsoftware.batterywatch.ui.MainTab
import pl.foxsoftware.batterywatch.update.UpdateWorker

class MainActivity : ComponentActivity() {

    /** Żądanie przełączenia zakładki (np. z powiadomienia). */
    private val tabRequest = MutableStateFlow<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        HistoryWorker.schedule(this)
        UpdateWorker.schedule(this, graph.updater.state.value.enabled)
        Notifications.createChannels(this)
        // Gdy telefon już się ładuje, wyzwalacz odpali od razu (aplikacja jest na pierwszym planie, więc start usługi jest dozwolony)
        ChargingTrigger.arm(this)
        // Po obrocie ekranu ten sam intent nie może nadpisać zakładki wybranej przez użytkownika
        if (savedInstanceState == null) handleIntent(intent)
        setContent { AppRoot(tabRequest, onTabHandled = { tabRequest.value = null }) }
    }

    override fun onResume() {
        super.onResume()
        OverlayService.sync(this)
        // Użytkownik mógł właśnie zmienić coś w Ustawieniach
        graph.scope.launch { graph.status.refresh() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.hasExtra(EXTRA_TAB)) tabRequest.value = intent.getIntExtra(EXTRA_TAB, 0)
        if (intent.getBooleanExtra(EXTRA_START_CHARGING_MONITOR, false)) startChargingMonitor()
        intent.removeExtra(EXTRA_START_CHARGING_MONITOR)
        intent.removeExtra(EXTRA_TAB)
    }

    /** Dotknięcie powiadomienia „Wykryto ładowanie”, gdy system nie pozwolił uruchomić monitora w tle. */
    private fun startChargingMonitor() = lifecycleScope.launch {
        val prefs = graph.chargingPrefs
        when {
            !graph.reader.charger().connected -> graph.messages.show(txt(R.string.msg_plug_in))
            else -> {
                prefs.suppressedUntilUnplug = false
                prefs.lastAutoStartFailedAt = 0
                if (!ChargingMonitorService.start(this@MainActivity)) graph.messages.show(txt(R.string.msg_monitor_blocked), reportable = true)
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_START_CHARGING_MONITOR = "start_charging_monitor"
        val TAB_OVERVIEW = MainTab.OVERVIEW.ordinal
        val TAB_CHARGING = MainTab.CHARGING.ordinal
    }
}
