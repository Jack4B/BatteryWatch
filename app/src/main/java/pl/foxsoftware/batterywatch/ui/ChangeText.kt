package pl.foxsoftware.batterywatch.ui

import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.dumps.AppOpsParser
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.domain.BackgroundData
import pl.foxsoftware.batterywatch.domain.BackgroundOp
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.PowerSetting
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt

/** Opis zmiany z dziennika: co i z czego na co. Tekst powstaje przy pokazywaniu, więc zmienia się razem z językiem. */
fun Change.title(): Txt = when (kind) {
    ChangeKind.APP_OP -> BackgroundOp.of(detail)?.let { txt(it.label) } ?: Txt.Raw(detail)
    ChangeKind.BUCKET -> txt(R.string.change_bucket)
    ChangeKind.DOZE -> txt(R.string.change_doze)
    ChangeKind.NET -> txt(R.string.op_background_data)
    ChangeKind.WIFI_SCAN -> txt(R.string.act_wifi_scan)
    ChangeKind.GLOBAL, ChangeKind.SYSTEM, ChangeKind.SECURE -> when (key) {
        "screen_off_timeout" -> txt(R.string.change_timeout)
        "screen_brightness_mode" -> txt(R.string.act_auto_brightness)
        "ble_scan_always_enabled" -> txt(R.string.act_bt_scan)
        PowerSetting.SAVER_LEVEL -> txt(R.string.power_saver)
        else -> PowerSetting.of(kind, key)?.let { txt(it.label) } ?: Txt.Raw(key)
    }
}

fun Change.values(): Txt =
    if (after.isEmpty()) txt(R.string.change_back_to, value(before)) else txt(R.string.change_from_to, value(before), value(after))

/** Ostrzeżenie, że zmiana już nie obowiązuje, bo wartość zmieniło coś poza aplikacją. */
fun Change.overridden(device: DeviceSnapshot): Txt? = overriddenBy(device)?.let { txt(R.string.change_overridden, value(it)) }

private fun Change.value(v: String?): Txt = when {
    v == null -> txt(R.string.value_default)
    kind == ChangeKind.APP_OP -> when (v) {
        "allow", AppOpsParser.DEFAULT, "foreground" -> txt(R.string.value_allowed)
        else -> txt(R.string.value_blocked)
    }
    kind == ChangeKind.BUCKET -> StandbyBucket.of(v.toIntOrNull())?.let { txt(it.label) } ?: Txt.Raw(v)
    kind == ChangeKind.DOZE -> txt(if (v == Change.LISTED) R.string.value_doze_exempt else R.string.value_doze_normal)
    kind == ChangeKind.WIFI_SCAN -> txt(if (v == "enabled") R.string.value_on else R.string.value_off)
    key == "screen_off_timeout" -> v.toLongOrNull()?.let { Txt.Raw(pl.foxsoftware.batterywatch.domain.FindingsEngine.fmt(it)) } ?: Txt.Raw(v)
    kind == ChangeKind.NET -> txt(
        when (BackgroundData.of(v)) {
            BackgroundData.BLOCKED -> R.string.value_blocked
            BackgroundData.UNRESTRICTED -> R.string.value_unrestricted
            else -> R.string.value_allowed
        },
    )
    key == PowerSetting.SAVER_LEVEL -> v.toDoubleOrNull()?.takeIf { it > 0 }?.let { txt(R.string.value_pct, it) } ?: txt(R.string.value_off)
    v == "1" -> txt(R.string.value_on)
    v == "0" -> txt(R.string.value_off)
    else -> Txt.Raw(v)
}
