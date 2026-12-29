package pl.foxsoftware.batterywatch.domain

import androidx.annotation.StringRes
import pl.foxsoftware.batterywatch.R

/** Przełączniki systemu, które wpływają na baterię, a w Ustawieniach są ukryte albo rozrzucone po menu. */
enum class PowerSetting(
    val kind: ChangeKind,
    val key: String,
    @StringRes val label: Int,
    @StringRes val hint: Int,
    /** Wartość, gdy ustawienia nikt jeszcze nie zapisał; null = nie wiadomo, więc go nie pokazujemy. */
    val default: Int?,
) {
    /** Ukryte w opcjach programisty: modem działa także przy połączeniu Wi-Fi. */
    MOBILE_ALWAYS_ON(ChangeKind.GLOBAL, "mobile_data_always_on", R.string.power_mobile, R.string.power_mobile_hint, 1),
    ALWAYS_ON_DISPLAY(ChangeKind.SECURE, "doze_always_on", R.string.power_aod, R.string.power_aod_hint, null),
    LIFT_TO_WAKE(ChangeKind.SECURE, "wake_gesture_enabled", R.string.power_lift, R.string.power_lift_hint, null),
    ADAPTIVE_BATTERY(ChangeKind.GLOBAL, "adaptive_battery_management_enabled", R.string.power_adaptive, R.string.power_adaptive_hint, 1),
    ;

    fun set(on: Boolean): FixAction = action(kind, key, if (on) 1 else 0, txt(label))

    companion object {
        /** Poziom baterii, przy którym system sam włącza Oszczędzanie baterii; 0 = nigdy. */
        const val SAVER_LEVEL = "low_power_trigger_level"

        fun saverLevel(pct: Int): FixAction = FixAction.SetGlobal(SAVER_LEVEL, pct, txt(R.string.power_saver))

        fun of(kind: ChangeKind, key: String) = entries.firstOrNull { it.kind == kind && it.key == key }

        private fun action(kind: ChangeKind, key: String, value: Int, label: Txt) =
            if (kind == ChangeKind.SECURE) FixAction.SetSecure(key, value, label) else FixAction.SetGlobal(key, value, label)

        /** Akcja, która ustawi z powrotem wartość nadpisaną przez kogoś innego; null, gdy zmiany nie da się tak powtórzyć. */
        fun again(c: Change, label: Txt): FixAction? {
            val value = c.after.toIntOrNull()
            return when (c.kind) {
                ChangeKind.SYSTEM -> value?.let { FixAction.SetSystem(c.key, it, label) }
                ChangeKind.GLOBAL, ChangeKind.SECURE -> value?.let { action(c.kind, c.key, it, label) }
                ChangeKind.WIFI_SCAN -> if (c.after.isEmpty()) null else FixAction.ShellCommand(ActionExecutor.WIFI_SCAN + c.after, null, label, null)
                else -> null
            }
        }
    }
}
