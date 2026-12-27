package pl.foxsoftware.batterywatch.charging

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.ChargingDb
import pl.foxsoftware.batterywatch.data.ChargingPrefs
import pl.foxsoftware.batterywatch.data.DeviceReader
import pl.foxsoftware.batterywatch.data.Plug
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.ChargeSample
import pl.foxsoftware.batterywatch.domain.ChargingAnalyzer
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.message
import pl.foxsoftware.batterywatch.domain.resolve
import pl.foxsoftware.batterywatch.domain.worthSummary
import pl.foxsoftware.batterywatch.notify.Notifications
import pl.foxsoftware.batterywatch.state.graph
import pl.foxsoftware.batterywatch.ui.MainTab

/**
 * Usługa pierwszoplanowa działająca tylko, gdy telefon jest podłączony do zasilania.
 * Co 10 s zapisuje próbkę (poziom, prąd, napięcie, temperatura, ekran, licznik ładunku, status)
 * i kończy się sama po odłączeniu ładowarki.
 */
class ChargingMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: ChargingDb
    private lateinit var reader: DeviceReader
    private lateinit var prefs: ChargingPrefs
    private var wakeLock: PowerManager.WakeLock? = null
    /** Bieżąca sesja; zmieniana tylko pod blokadą usługi (`synchronized(this)` / [finish]). */
    private var sessionId = -1L
    private var loopStarted = false
    /** [finish] już się wykonał: pętla nie może zacząć sesji ani zapisać próbki. */
    private var finished = false
    /** Numer bieżącej pętli; starsza pętla (sprzed ponownego startu) nie może zacząć sesji. */
    private var generation = 0

    private var targetNotified = false
    private var tempNotifiedAt = 0L
    /** Ostatnie próbki do szacunku „do 100%”; zmieniane pod blokadą usługi. */
    private val recent = ArrayDeque<ChargeSample>()

    private val unplugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            scope.launch { finish(unplugged = true) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        db = graph.chargingDb
        reader = graph.reader
        prefs = graph.chargingPrefs
        Notifications.createChannels(this)
        registerReceiver(unplugReceiver, IntentFilter(Intent.ACTION_POWER_DISCONNECTED))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.suppressedUntilUnplug = true
            scope.launch { finish(unplugged = false) }
            return START_NOT_STICKY
        }
        val n = buildNotification(getString(R.string.notif_starting), null)
        if (!enterForeground(n)) return START_NOT_STICKY
        val startLoop = synchronized(this) {
            // Ponowny start tej samej instancji po finish() (zanim system ją zniszczył): nowa sesja.
            // Poprzednia pętla zobaczy inną sesję i skończy się sama.
            if (finished) {
                finished = false
                loopStarted = false
                targetNotified = false
                recent.clear()
            }
            if (loopStarted) {
                null
            } else {
                loopStarted = true
                ++generation
            }
        }
        if (startLoop != null) {
            prefs.suppressedUntilUnplug = false
            scope.launch { loop(startLoop) }
        }
        return START_STICKY
    }

    /**
     * System może odmówić pierwszego planu, np. gdy sam wznawia usługę (START_STICKY) z aplikacją w tle.
     * Wyjątek zamknąłby wtedy całą aplikację, więc kończymy tylko usługę; monitor ruszy przy następnej okazji.
     */
    private fun enterForeground(n: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifications.ID_MONITOR, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifications.ID_MONITOR, n)
        }
        true
    } catch (e: Exception) {
        Diag.error("charging", e)
        stopSelf()
        false
    }

    private suspend fun loop(gen: Int) {
        val charger = reader.charger()
        if (!charger.connected) {
            synchronized(this) { if (gen == generation) finish(unplugged = true) }
            return
        }
        // Kontynuacja sesji po restarcie procesu, jeśli przerwa była krótka.
        // Pod blokadą: odłączenie ładowarki (finish z odbiornika) mogło już zakończyć usługę.
        val id = synchronized(this) {
            if (finished || gen != generation) return
            val open = db.openSession()
            sessionId = if (open != null && System.currentTimeMillis() - (db.lastSampleTs(open.id) ?: 0) < 5 * 60_000) {
                open.id
            } else {
                open?.let { db.endSession(it.id, db.lastSampleTs(it.id) ?: it.startTs) }
                db.startSession(System.currentTimeMillis(), charger.plugged, charger.maxChargerW)
            }
            _activeSession.value = sessionId
            acquireWakeLock()
            sessionId
        }

        var unpluggedReads = 0
        while (scope.isActive) {
            val c = reader.charger()
            if (!c.connected) {
                if (++unpluggedReads >= 2) break
            } else {
                unpluggedReads = 0
                val live = reader.live()
                val sample = ChargeSample(
                    timestamp = live.timestamp,
                    levelPct = live.levelPct,
                    currentMa = -live.dischargeMa,
                    voltageMv = live.voltageMv,
                    temperatureC = live.temperatureC,
                    screenOn = live.screenOn,
                    chargeCounterUah = live.chargeCounterUah,
                    status = c.status,
                )
                // Zapis i powiadomienie pod tą samą blokadą co finish(): po zakończeniu sesji (odłączenie, „Stop”)
                // nie trafi już żadna próbka do bazy (wcześniej lądowała pod session_id = -1) ani nie wróci
                // powiadomienie usunięte przez stopForeground.
                val stored = synchronized(this) {
                    if (sessionId != id) return@synchronized false
                    db.insert(id, sample)
                    c.maxChargerW?.let { db.updateMaxChargerW(id, it) }
                    _lastSample.value = sample
                    updateNotification(sample, c.plugged)
                    checkAlerts(sample)
                    true
                }
                // Sesję zakończył już ktoś inny i on posprząta
                if (!stored) return
            }
            delay(SAMPLE_INTERVAL_MS)
        }
        // Tylko gdy to wciąż nasza sesja: nie kończymy sesji pętli uruchomionej po nas
        synchronized(this) { if (sessionId == id) finish(unplugged = true) }
    }

    private fun checkAlerts(s: ChargeSample) {
        val target = prefs.targetLevel
        if (target > 0 && s.levelPct >= target && !targetNotified) {
            targetNotified = true
            alert(Notifications.ID_CHARGE_TARGET, getString(R.string.notif_target_title, s.levelPct), getString(R.string.notif_target_text, target))
        }
        val alarm = prefs.tempAlarmC
        val now = System.currentTimeMillis()
        if (alarm > 0 && s.temperatureC >= alarm && now - tempNotifiedAt > 15 * 60_000) {
            tempNotifiedAt = now
            alert(Notifications.ID_CHARGE_TEMP, getString(R.string.notif_temp_title, s.temperatureC), getString(R.string.notif_temp_text))
        }
    }

    private fun alert(id: Int, title: String, text: String) =
        Notifications.show(this, id, Notifications.CHANNEL_CHARGING, R.drawable.ic_tab_charging, title, text, MainTab.CHARGING)

    /** Po odłączeniu: ile przybyło i w jakim czasie. Krótkie podłączenia pomijamy. */
    private fun notifySummary(id: Long) {
        // „Możesz odłączyć ładowarkę” przestało być aktualne
        Notifications.cancel(this, Notifications.ID_CHARGE_TARGET)
        if (!prefs.summary) return
        val s = ChargingAnalyzer.summarize(db.samples(id)) ?: return
        if (!s.worthSummary) return
        val (title, text) = s.message()
        Notifications.show(
            this, Notifications.ID_CHARGE_SUMMARY, Notifications.CHANNEL_SUMMARY, R.drawable.ic_tab_charging,
            title.resolve(this), text.resolve(this), MainTab.CHARGING,
        )
    }

    @Synchronized
    private fun finish(unplugged: Boolean) {
        if (finished) return
        finished = true
        if (sessionId > 0) {
            val id = sessionId
            sessionId = -1
            if (unplugged) runCatching { notifySummary(id) }.onFailure { Diag.error("charging", it) }
            db.endSession(id, System.currentTimeMillis())
        }
        _activeSession.value = null
        _lastSample.value = null
        if (unplugged) {
            prefs.suppressedUntilUnplug = false
            ChargingTrigger.arm(this)
        } else {
            // Ręczny „Stop”: po zatrzymaniu usługi nikt nie słucha odłączenia, więc auto-start wróciłby
            // dopiero z HistoryWorkerem
            ChargingTrigger.armAfterUnplug(this)
        }
        wakeLock?.takeIf { it.isHeld }?.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Bez blokady CPU usypia przy zgaszonym ekranie i próbki byłyby rzadkie. Na zasilaniu koszt jest pomijalny. */
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BatteryWatch:charging")
            .apply { acquire(12 * 3_600_000L) }
    }

    private fun updateNotification(s: ChargeSample, plug: String?) {
        val power = if (s.voltageMv > 0) "%.1f W".format(s.powerW) else "– W"
        val text = "%d%% · %d mA · %s · %.1f °C".format(s.levelPct, s.currentMa, power, s.temperatureC)
        recent.addLast(s)
        while (recent.size > ETA_SAMPLES) recent.removeFirst()
        val eta = ChargingAnalyzer.etaToFull(recent, prefs.designCapacityMah.takeIf { it > 0 })
            ?.let { getString(R.string.ch_eta_full, FindingsEngine.fmt(it)) }
        getSystemService(NotificationManager::class.java).notify(Notifications.ID_MONITOR, buildNotification(text, plug, s.levelPct, eta))
    }

    private fun buildNotification(text: String, plug: String?, level: Int? = null, eta: String? = null): Notification {
        val open = Notifications.open(this, MainTab.CHARGING, 0)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ChargingMonitorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, Notifications.CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_tab_charging)
            .setColor(getColor(R.color.notification))
            .setContentTitle(
                Plug.label(plug)?.let { getString(R.string.notif_monitor_title_plug, getString(it)) }
                    ?: getString(R.string.notif_monitor_title),
            )
            .setContentText(text)
            .setSubText(eta)
            .apply { level?.let { setProgress(100, it, false) } }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()
    }

    override fun onDestroy() {
        unregisterReceiver(unplugReceiver)
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        _activeSession.value = null
        super.onDestroy()
    }

    companion object {
        const val SAMPLE_INTERVAL_MS = 10_000L
        private const val ACTION_STOP = "pl.foxsoftware.batterywatch.STOP_CHARGING_MONITOR"
        /** Ponad 10 min próbek: tyle potrzebuje [ChargingAnalyzer.etaToFull]. */
        private const val ETA_SAMPLES = 70

        private val _activeSession = MutableStateFlow<Long?>(null)
        /** Id bieżącej sesji, gdy usługa działa (w tym samym procesie co UI). */
        val activeSession: StateFlow<Long?> = _activeSession.asStateFlow()

        private val _lastSample = MutableStateFlow<ChargeSample?>(null)
        val lastSample: StateFlow<ChargeSample?> = _lastSample.asStateFlow()

        /** @return false, gdy system nie pozwolił uruchomić usługi z tła. */
        fun start(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, ChargingMonitorService::class.java))
            true
        } catch (_: ForegroundServiceStartNotAllowedException) {
            false
        } catch (_: IllegalStateException) {
            false
        }

        fun stop(context: Context) {
            if (_activeSession.value == null) return
            context.startService(Intent(context, ChargingMonitorService::class.java).setAction(ACTION_STOP))
        }
    }
}
