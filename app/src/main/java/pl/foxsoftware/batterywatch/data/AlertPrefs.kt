package pl.foxsoftware.batterywatch.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pl.foxsoftware.batterywatch.domain.AlertHistory
import pl.foxsoftware.batterywatch.domain.AlertSettings

/** Wybrane powiadomienia i pamięć o tym, co już pokazano. */
class AlertPrefs(context: Context) {
    private val p = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AlertSettings> = _settings.asStateFlow()

    private fun read(): AlertSettings {
        val d = AlertSettings()
        return AlertSettings(
            drainTenths = p.getInt("drain", d.drainTenths), hotC = p.getInt("hot", d.hotC),
            evening = p.getBoolean("evening", d.evening), settingChanged = p.getBoolean("setting_changed", d.settingChanged),
            night = p.getBoolean("night", d.night),
        )
    }

    fun set(s: AlertSettings) {
        p.edit().putInt("drain", s.drainTenths).putInt("hot", s.hotC).putBoolean("evening", s.evening)
            .putBoolean("setting_changed", s.settingChanged).putBoolean("night", s.night).apply()
        _settings.value = s
    }

    var history: AlertHistory
        get() = AlertHistory(
            drainAt = p.getLong("h_drain", 0), hotAt = p.getLong("h_hot", 0), eveningDay = p.getLong("h_evening", 0),
            nightDay = p.getLong("h_night", 0), overridden = p.getStringSet("h_overridden", emptySet()).orEmpty().toSet(),
        )
        set(h) = p.edit().putLong("h_drain", h.drainAt).putLong("h_hot", h.hotAt).putLong("h_evening", h.eveningDay)
            .putLong("h_night", h.nightDay).putStringSet("h_overridden", h.overridden).apply()
}
