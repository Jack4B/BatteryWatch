package pl.foxsoftware.batterywatch.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import pl.foxsoftware.batterywatch.MainActivity
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.ui.MainTab

/** Kanały, numery i wspólny wygląd powiadomień. Numery nie mogą się powtarzać, bo jedno zastąpiłoby drugie. */
object Notifications {

    const val CHANNEL_MONITOR = "charging_monitor"
    const val CHANNEL_CHARGING = "charging_alerts"
    const val CHANNEL_BATTERY = "battery_alerts"
    const val CHANNEL_SUMMARY = "summaries"

    const val ID_MONITOR = 100
    const val ID_CHARGE_TARGET = 101
    const val ID_CHARGE_TEMP = 102
    const val ID_TAP_TO_START = 103
    const val ID_CHARGE_SUMMARY = 106
    const val ID_DRAIN = 110
    const val ID_HOT = 111
    const val ID_EVENING = 112
    const val ID_SETTING = 113
    const val ID_NIGHT = 114
    const val ID_TEST = 115

    fun createChannels(context: Context) {
        fun channel(id: String, name: Int, importance: Int) = NotificationChannel(id, context.getString(name), importance)
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                channel(CHANNEL_MONITOR, R.string.channel_monitor, NotificationManager.IMPORTANCE_LOW),
                channel(CHANNEL_CHARGING, R.string.channel_alerts, NotificationManager.IMPORTANCE_HIGH),
                channel(CHANNEL_BATTERY, R.string.channel_battery, NotificationManager.IMPORTANCE_DEFAULT),
                // Podsumowania bez dźwięku
                channel(CHANNEL_SUMMARY, R.string.channel_summary, NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    /** Także na Androidzie 12, który nie zna jeszcze uprawnienia POST_NOTIFICATIONS i zawsze by go odmówił. */
    fun allowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** Otwarcie aplikacji na zakładce [tab]. [request] odróżnia intencje, inaczej jedna nadpisałaby zakładkę drugiej. */
    fun open(context: Context, tab: MainTab, request: Int, configure: Intent.() -> Unit = {}): PendingIntent = PendingIntent.getActivity(
        context, request,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab.ordinal)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun show(context: Context, id: Int, channel: String, icon: Int, title: String, text: String, tab: MainTab, configure: Intent.() -> Unit = {}) {
        if (!allowed(context)) return
        createChannels(context)
        context.getSystemService(NotificationManager::class.java).notify(
            id,
            Notification.Builder(context, channel)
                .setSmallIcon(icon)
                .setColor(context.getColor(R.color.notification))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(open(context, tab, id, configure))
                .build(),
        )
    }

    fun cancel(context: Context, id: Int) = context.getSystemService(NotificationManager::class.java).cancel(id)
}
