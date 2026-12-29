package pl.foxsoftware.batterywatch.data

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.annotation.StringRes
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.GestureShortcuts
import pl.foxsoftware.batterywatch.domain.PowerSetting
import pl.foxsoftware.batterywatch.domain.txt

data class LiveBattery(
    val timestamp: Long,
    val levelPct: Int,
    /** Dodatni = pobór z baterii, ujemny = ładowanie. */
    val dischargeMa: Int,
    /** 0 = telefon nie podaje napięcia. */
    val voltageMv: Int,
    val temperatureC: Double,
    val charging: Boolean,
    /** Kod z [Plug] albo null, gdy na baterii. */
    val plugged: String?,
    val chargeCounterUah: Long?,
    val screenOn: Boolean,
) {
    /** null, gdy napięcie jest nieznane: wtedy moc to „–”, a nie 0 W. */
    val powerMw: Double? get() = if (voltageMv > 0) dischargeMa * voltageMv / 1000.0 else null
}

data class PermissionStatus(
    val dump: Boolean,
    val batteryStats: Boolean,
    val writeSecureSettings: Boolean,
    val writeSettings: Boolean,
    val usageStats: Boolean,
) {
    /** Tyle wystarcza do odczytu batterystats; zapis ustawień to osobna sprawa. */
    val canReadStats get() = dump && batteryStats && usageStats
    val allAdbGranted get() = dump && batteryStats && writeSecureSettings && usageStats

    /** Nazwy brakujących uprawnień nadawanych przez ADB (lub Shizuku), do komunikatu. */
    fun missingAdb(): List<String> = buildList {
        if (!dump) add("DUMP")
        if (!batteryStats) add("BATTERY_STATS")
        if (!writeSecureSettings) add("WRITE_SECURE_SETTINGS")
        if (!usageStats) add("PACKAGE_USAGE_STATS")
    }
}

/** Szczegóły zasilania i stanu baterii (część pól producenci podają, część nie). */
data class ChargerInfo(
    /** BatteryManager.BATTERY_PLUGGED_*; 0 = odłączony. */
    val pluggedRaw: Int,
    /** Kod z [Plug]. */
    val plugged: String?,
    val status: Int,
    /** Moc deklarowana przez ładowarkę (max_charging_current × max_charging_voltage). */
    val maxChargerW: Double?,
    @StringRes val health: Int,
    val cycleCount: Int?,
    /** State of Health w %, jeśli system go udostępnia. */
    val stateOfHealthPct: Int?,
    val technology: String?,
) {
    val connected get() = pluggedRaw != 0
    val wired get() = pluggedRaw == BatteryManager.BATTERY_PLUGGED_AC || pluggedRaw == BatteryManager.BATTERY_PLUGGED_USB
    @get:StringRes
    val statusLabel: Int
        get() = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> R.string.status_charging
            BatteryManager.BATTERY_STATUS_FULL -> R.string.status_full
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> R.string.status_not_charging
            BatteryManager.BATTERY_STATUS_DISCHARGING -> R.string.status_discharging
            else -> R.string.status_unknown
        }
}

class DeviceReader(private val context: Context) {

    private val bm = context.getSystemService(BatteryManager::class.java)
    private val pm = context.getSystemService(PowerManager::class.java)

    fun live(): LiveBattery {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val counter = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }
        return LiveBattery(
            timestamp = System.currentTimeMillis(),
            levelPct = level,
            dischargeMa = normalizeCurrent(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), plugged == 0, charging),
            voltageMv = VoltageNormalizer.toMv(sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0),
            temperatureC = (sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
            charging = charging,
            plugged = pluggedLabel(plugged),
            chargeCounterUah = counter,
            screenOn = pm.isInteractive,
        )
    }

    /** Surowe odczyty do raportu błędu: producenci podają je w różnych jednostkach. */
    fun rawReadings(): String {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return "voltage=${sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)}, " +
            "current=${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)}, " +
            "counter=${bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)}"
    }

    fun charger(): ChargerInfo {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        // Ukryte, ale publicznie dostępne extra: µA i µV
        val maxUa = sticky?.getIntExtra("max_charging_current", 0) ?: 0
        val maxUv = sticky?.getIntExtra("max_charging_voltage", 0) ?: 0
        val maxW = if (maxUa > 0 && maxUv > 0) maxUa.toDouble() * maxUv / 1e12 else null
        val cycles = if (Build.VERSION.SDK_INT >= 34) {
            sticky?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else null
        // BATTERY_PROPERTY_STATE_OF_HEALTH (=10) to @SystemApi, ale z BATTERY_STATS bywa dostępne
        val soh = try {
            bm.getIntProperty(10).takeIf { it in 1..100 }
        } catch (_: Exception) {
            null
        }
        return ChargerInfo(
            pluggedRaw = plugged,
            plugged = pluggedLabel(plugged),
            status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1,
            maxChargerW = maxW?.takeIf { it in 0.5..300.0 },
            health = when (sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> R.string.health_good
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> R.string.health_overheat
                BatteryManager.BATTERY_HEALTH_DEAD -> R.string.health_dead
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> R.string.health_over_voltage
                BatteryManager.BATTERY_HEALTH_COLD -> R.string.health_cold
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> R.string.health_failure
                else -> R.string.health_unknown
            },
            cycleCount = cycles,
            stateOfHealthPct = soh,
            technology = sticky?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
        )
    }

    private fun pluggedLabel(plugged: Int): String? = when (plugged) {
        BatteryManager.BATTERY_PLUGGED_AC -> Plug.AC
        BatteryManager.BATTERY_PLUGGED_USB -> Plug.USB
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> Plug.WIRELESS
        0 -> null
        else -> Plug.OTHER
    }

    /**
     * Producenci raportują CURRENT_NOW różnie: w µA albo mA, z różnym znakiem. Konwencję urządzenia
     * poznajemy z kolejnych odczytów ([CurrentNormalizer]) i zapamiętujemy między uruchomieniami.
     * Wynik: mA, dodatni przy rozładowaniu.
     */
    private fun normalizeCurrent(raw: Int, onBattery: Boolean, charging: Boolean): Int {
        val convention = learnCurrentConvention(context, raw, onBattery)
        return CurrentNormalizer.dischargeMa(raw, convention, onBattery, charging)
    }

    fun snapshot(): DeviceSnapshot {
        val cr = context.contentResolver
        val live = live()
        return DeviceSnapshot(
            screenOffTimeoutMs = Settings.System.getLong(cr, Settings.System.SCREEN_OFF_TIMEOUT, -1).takeIf { it > 0 },
            autoBrightness = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
                .takeIf { it >= 0 }?.let { it == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC },
            wifiScanAlways = wifiScanAlways(),
            bleScanAlways = Settings.Global.getInt(cr, "ble_scan_always_enabled", -1).takeIf { it >= 0 }?.let { it == 1 },
            screenOffGestures = Settings.System.getInt(cr, "oplus_screen_off_gesture_state", -1).takeIf { it >= 0 }?.let { it == 1 },
            gesturesShortcut = gesturesShortcut(),
            manufacturer = Build.MANUFACTURER,
            levelPct = live.levelPct,
            chargeCounterUah = live.chargeCounterUah,
            activeSims = activeSims(),
            power = PowerSetting.entries.mapNotNull { s -> readInt(s.kind, s.key, s.default)?.let { s to (it != 0) } }.toMap(),
            saverLevel = readInt(ChangeKind.GLOBAL, PowerSetting.SAVER_LEVEL, 0),
        )
    }

    /** Niezapisane ustawienie ma wartość [default]; null = telefon go nie zna albo nie pozwala odczytać. */
    private fun readInt(kind: ChangeKind, key: String, default: Int?): Int? = try {
        val cr = context.contentResolver
        val value = if (kind == ChangeKind.SECURE) Settings.Secure.getString(cr, key) else Settings.Global.getString(cr, key)
        if (value == null) default else value.toIntOrNull()
    } catch (_: SecurityException) {
        // Od Androida 12 system odmawia odczytu części ukrytych ustawień
        null
    }

    /**
     * Od Androida 11 to ustawienie trzyma moduł Wi-Fi, a `Settings.Global` bywa nieaktualne
     * (np. po `cmd wifi set-scan-always-available`). Global zostaje tylko jako zapas.
     */
    @Suppress("DEPRECATION")
    fun wifiScanAlways(): Boolean? = try {
        context.getSystemService(WifiManager::class.java)?.isScanAlwaysAvailable
    } catch (_: Exception) {
        null
    } ?: Settings.Global.getInt(context.contentResolver, "wifi_scan_always_enabled", -1).takeIf { it >= 0 }?.let { it == 1 }

    /**
     * Gotowe karty SIM (fizyczne i eSIM). getSimState(slot) nie wymaga READ_PHONE_STATE,
     * w przeciwieństwie do SubscriptionManager. Null, gdy telefon nie ma modemu albo odczyt się nie uda.
     */
    private fun activeSims(): Int? = try {
        val tm = context.getSystemService(TelephonyManager::class.java)
        tm?.let { t -> (0 until t.activeModemCount).count { t.getSimState(it) == TelephonyManager.SIM_STATE_READY } }
    } catch (_: Exception) {
        null
    }

    /** Czy jakaś aktywność obsługuje [action] (ekrany producenta, np. gesty OnePlus/OPPO). */
    fun canOpen(action: String): Boolean =
        context.packageManager.resolveActivity(Intent(action), PackageManager.MATCH_DEFAULT_ONLY) != null

    /** Pierwszy kandydat z [GestureShortcuts], który na tym telefonie da się otworzyć. */
    fun gesturesShortcut(): FixAction.OpenSettings? {
        val pm = context.packageManager
        for (c in GestureShortcuts.candidates) {
            val label = txt(c.label)
            val shortcut = when (c) {
                is GestureShortcuts.Candidate.Action ->
                    if (canOpen(c.action)) FixAction.OpenSettings(c.action, label) else null
                is GestureShortcuts.Candidate.Component -> {
                    val cn = ComponentName.unflattenFromString(c.component) ?: continue
                    // Jawny komponent rozwiąże się nawet nieeksportowany, a wtedy start skończy się SecurityException
                    val info = try {
                        pm.getActivityInfo(cn, 0)
                    } catch (_: PackageManager.NameNotFoundException) {
                        null
                    }
                    if (info?.exported == true && info.isEnabled) FixAction.OpenSettings(Intent.ACTION_MAIN, label, component = c.component) else null
                }
                is GestureShortcuts.Candidate.LaunchPackage ->
                    pm.getLaunchIntentForPackage(c.packageName)?.component?.let {
                        FixAction.OpenSettings(Intent.ACTION_MAIN, label, component = it.flattenToString())
                    }
            }
            if (shortcut != null) return shortcut
        }
        return null
    }

    fun permissions(): PermissionStatus {
        fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val usage = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        ) == AppOpsManager.MODE_ALLOWED
        // Do zrzutu batterystats potrzebne jest i uprawnienie, i appop
        val usageGranted = usage && granted(Manifest.permission.PACKAGE_USAGE_STATS)
        return PermissionStatus(
            dump = granted(Manifest.permission.DUMP),
            batteryStats = granted(Manifest.permission.BATTERY_STATS),
            writeSecureSettings = granted(Manifest.permission.WRITE_SECURE_SETTINGS),
            writeSettings = Settings.System.canWrite(context),
            usageStats = usageGranted,
        )
    }
}

/** Konwencja prądu wspólna dla wszystkich [DeviceReader] w procesie; zapisywana tylko przy zmianie. */
private object CurrentConventionStore {
    @Volatile var cached: CurrentConvention? = null
}

@Synchronized
private fun learnCurrentConvention(context: Context, raw: Int, onBattery: Boolean): CurrentConvention {
    val sp = context.getSharedPreferences("current_convention", Context.MODE_PRIVATE)
    val current = CurrentConventionStore.cached ?: CurrentConvention(
        microAmps = if (sp.contains("micro_amps")) sp.getBoolean("micro_amps", false) else null,
        dischargeSign = sp.getInt("discharge_sign", 0).takeIf { it != 0 },
        signed = sp.getBoolean("signed", false),
    )
    val next = CurrentNormalizer.learn(current, raw, onBattery)
    if (next != current) {
        sp.edit().apply {
            next.microAmps?.let { putBoolean("micro_amps", it) } ?: remove("micro_amps")
            putInt("discharge_sign", next.dischargeSign ?: 0)
            putBoolean("signed", next.signed)
        }.apply()
    }
    CurrentConventionStore.cached = next
    return next
}
