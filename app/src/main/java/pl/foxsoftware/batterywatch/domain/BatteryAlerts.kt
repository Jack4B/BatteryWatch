package pl.foxsoftware.batterywatch.domain

import pl.foxsoftware.batterywatch.data.Sample
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Co użytkownik chce dostawać. */
data class AlertSettings(
    /** Próg zużycia przy zgaszonym ekranie w dziesiątych %/h; 0 = wyłączone. */
    val drainTenths: Int = 20,
    /** Próg temperatury bez ładowania w °C; 0 = wyłączone. */
    val hotC: Int = 45,
    val evening: Boolean = true,
    val settingChanged: Boolean = true,
    val night: Boolean = true,
)

/** Co już pokazano, żeby nie powtarzać. */
data class AlertHistory(
    val drainAt: Long = 0,
    val hotAt: Long = 0,
    /** Dzień (epochDay) ostatniego ostrzeżenia wieczornego i podsumowania nocy. */
    val eveningDay: Long = 0,
    val nightDay: Long = 0,
    /** Zmiany ustawień, o których użytkownik już wie: „id=wartość”. */
    val overridden: Set<String> = emptySet(),
)

sealed interface BatteryAlert {
    data class FastDrain(val pctPerHour: Double) : BatteryAlert
    data class Hot(val temperatureC: Double) : BatteryAlert
    /** Bateria przy zwykłym nocnym zużyciu może nie wystarczyć do rana. */
    data class WontLastNight(val levelPct: Int, val morningPct: Int) : BatteryAlert
    data class SettingChanged(val changes: List<Change>) : BatteryAlert
    data class Night(val night: NightSummary, val usualPctPerHour: Double?) : BatteryAlert
}

/**
 * Reguły powiadomień, sprawdzane po każdej próbce historii (co ok. 15 min), więc bez własnych wybudzeń.
 * Czysty Kotlin: dostaje historię i zwraca, co pokazać, razem z nowym stanem.
 */
object BatteryAlerts {

    private const val HOUR = 3_600_000L
    private const val DRAIN_REPEAT = 12 * HOUR
    private const val HOT_REPEAT = 3 * HOUR
    /** Poniżej tylu % o 7:00 ostrzegamy wieczorem: przy tylu telefon już sam prosi o ładowarkę. */
    private const val MORNING_RESERVE = 10
    private val MORNING: LocalTime = LocalTime.of(7, 0)

    fun evaluate(
        samples: List<Sample>,
        now: Long,
        settings: AlertSettings,
        history: AlertHistory,
        /** Zmiany z dziennika z wartością, którą nadpisał ktoś inny. */
        overridden: List<Pair<Change, String>> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Pair<List<BatteryAlert>, AlertHistory> {
        val last = samples.lastOrNull() ?: return emptyList<BatteryAlert>() to history
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val today = local.toLocalDate().toEpochDay()
        val nights = BatteryInsights.nights(samples, now, zone)
        val alerts = mutableListOf<BatteryAlert>()
        var h = history

        if (settings.drainTenths > 0 && !last.charging && now - h.drainAt >= DRAIN_REPEAT) {
            // Próbki sprzed poprzedniego alertu już go wywołały
            BatteryInsights.recentIdleRate(samples.filter { it.timestamp > h.drainAt }, now)?.takeIf { it * 10 >= settings.drainTenths }?.let {
                alerts += BatteryAlert.FastDrain(it)
                h = h.copy(drainAt = now)
            }
        }
        // Podczas ładowania pilnuje tego monitor ładowania z własnym progiem
        if (settings.hotC > 0 && !last.charging && last.temperatureC >= settings.hotC && now - h.hotAt >= HOT_REPEAT) {
            alerts += BatteryAlert.Hot(last.temperatureC)
            h = h.copy(hotAt = now)
        }
        if (settings.evening && !last.charging && local.hour >= 21 && h.eveningDay != today) {
            val morning = local.toLocalDate().plusDays(1).atTime(MORNING).atZone(zone).toInstant().toEpochMilli()
            BatteryInsights.usualNightRate(nights)?.let { rate ->
                val left = last.levelPct - rate * (morning - now) / HOUR
                if (left < MORNING_RESERVE) {
                    alerts += BatteryAlert.WontLastNight(last.levelPct, left.toInt().coerceAtLeast(0))
                    h = h.copy(eveningDay = today)
                }
            }
        }
        if (settings.settingChanged) {
            val keys = overridden.associateBy { (c, value) -> "${c.id}=$value" }
            val fresh = keys.filterKeys { it !in h.overridden }
            if (fresh.isNotEmpty()) alerts += BatteryAlert.SettingChanged(fresh.values.map { it.first })
            // Tylko aktualne: gdy ustawienie wróci i zmieni się znowu, to nowe zdarzenie
            h = h.copy(overridden = keys.keys)
        }
        if (settings.night && local.hour < 12 && h.nightDay != today) {
            nights.firstOrNull()?.takeIf { it.date.toEpochDay() == today }?.let { night ->
                alerts += BatteryAlert.Night(night, BatteryInsights.usualNightRate(nights.drop(1)))
                h = h.copy(nightDay = today)
            }
        }
        return alerts to h
    }
}
