package pl.foxsoftware.batterywatch.charging

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import pl.foxsoftware.batterywatch.MainActivity
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.ChargingPrefs
import pl.foxsoftware.batterywatch.notify.Notifications
import pl.foxsoftware.batterywatch.ui.MainTab

/**
 * Jednorazowe zadanie z warunkiem „ładuje się”: WorkManager uruchamia je po podłączeniu ładowarki,
 * a ono startuje [ChargingMonitorService]. Po odłączeniu usługa uzbraja je ponownie.
 *
 * Start usługi pierwszoplanowej z tła Android 12+ dopuszcza m.in. dla aplikacji wyłączonych
 * z optymalizacji baterii (setup_permissions.sh robi to przez `dumpsys deviceidle whitelist`).
 * Gdy system odmówi, pokazujemy powiadomienie, którego dotknięcie startuje monitor.
 */
class ChargingTrigger(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = ChargingPrefs(ctx)
        if (!prefs.autoMonitor || prefs.suppressedUntilUnplug || ChargingMonitorService.activeSession.value != null) {
            return Result.success()
        }
        if (!ChargingMonitorService.start(ctx)) {
            prefs.lastAutoStartFailedAt = System.currentTimeMillis()
            notifyTapToStart(ctx)
            // Zadanie się kończy; bez tego wyzwalacz wróciłby dopiero z HistoryWorkerem (≥15 min)
            armAfterUnplug(ctx)
        }
        return Result.success()
    }

    private fun notifyTapToStart(ctx: Context) = Notifications.show(
        ctx, Notifications.ID_TAP_TO_START, Notifications.CHANNEL_CHARGING, R.drawable.ic_tab_charging,
        ctx.getString(R.string.notif_tap_title), ctx.getString(R.string.notif_tap_text), MainTab.CHARGING,
    ) { putExtra(MainActivity.EXTRA_START_CHARGING_MONITOR, true) }

    companion object {
        private const val NAME = "charging-trigger"

        /** Uzbraja wyzwalacz (no-op, jeśli już czeka). */
        fun arm(context: Context) {
            if (!ChargingPrefs(context).autoMonitor) return
            WorkManager.getInstance(context).enqueueUniqueWork(
                NAME, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ChargingTrigger>()
                    .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
                    .build(),
            )
        }

        fun disarm(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }

        private var unplugReceiver: BroadcastReceiver? = null

        /**
         * Uzbraja wyzwalacz po najbliższym odłączeniu ładowarki (po ręcznym „Stop” albo nieudanym starcie w tle).
         * Odbiornik żyje tylko razem z procesem; gdy system go zabije, zrobi to HistoryWorker.
         */
        @Synchronized
        fun armAfterUnplug(context: Context) {
            if (unplugReceiver != null) return
            val app = context.applicationContext
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    synchronized(this@Companion) {
                        runCatching { app.unregisterReceiver(this) }
                        if (unplugReceiver === this) unplugReceiver = null
                    }
                    ChargingPrefs(app).suppressedUntilUnplug = false
                    arm(app)
                }
            }
            unplugReceiver = receiver
            app.registerReceiver(receiver, IntentFilter(Intent.ACTION_POWER_DISCONNECTED))
        }
    }
}
