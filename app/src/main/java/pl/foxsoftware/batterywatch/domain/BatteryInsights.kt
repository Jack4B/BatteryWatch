package pl.foxsoftware.batterywatch.domain

import pl.foxsoftware.batterywatch.data.Sample
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Jedna noc ([BatteryInsights.NIGHT_FROM]–[BatteryInsights.NIGHT_TO]). Noc najlepiej pokazuje zużycie w spoczynku:
 * telefon leży, a ekran jest zgaszony.
 */
data class NightSummary(
    /** Data poranka. */
    val date: LocalDate,
    /** Spadek poziomu bez ładowania, w punktach procentowych. */
    val dropPct: Double,
    /** Ile godzin nocy telefon działał na baterii i ma próbki. */
    val batteryHours: Double,
    val screenOnMinutes: Int,
    /** Przez część nocy telefon się ładował. */
    val charged: Boolean,
) {
    val pctPerHour get() = dropPct / batteryHours
}

/** Jak długo wystarczy bateria przy tempie z ostatniej doby. */
data class Forecast(val pctPerHour: Double, val emptyAt: Long)

/** Wnioski z historii próbek. Czysty Kotlin, testowany na JVM. */
object BatteryInsights {

    val NIGHT_FROM: LocalTime = LocalTime.of(23, 0)
    val NIGHT_TO: LocalTime = LocalTime.of(6, 0)

    /** Krócej na baterii = poziom co 1% daje zbyt przypadkowe %/h. */
    private const val MIN_NIGHT_HOURS = 4.0
    private const val MIN_FORECAST_HOURS = 3.0
    private const val HOUR = 3_600_000.0

    /** Zakończone noce z wystarczającą liczbą danych, od najnowszej. */
    fun nights(samples: List<Sample>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<NightSummary> {
        if (samples.size < 2) return emptyList()
        fun date(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        val pairs = samples.zipWithNext()
        val out = mutableListOf<NightSummary>()
        var day = date(samples.last().timestamp).plusDays(1)
        val first = date(samples.first().timestamp)
        while (day >= first) {
            val from = day.minusDays(1).atTime(NIGHT_FROM).atZone(zone).toInstant().toEpochMilli()
            val to = day.atTime(NIGHT_TO).atZone(zone).toInstant().toEpochMilli()
            if (to <= now) night(day, pairs, from, to)?.let { out += it }
            day = day.minusDays(1)
        }
        return out
    }

    private fun night(date: LocalDate, pairs: List<Pair<Sample, Sample>>, from: Long, to: Long): NightSummary? {
        var drop = 0.0; var batteryMs = 0.0; var screenMs = 0.0; var charged = false
        for ((a, b) in pairs) {
            if (b.timestamp <= from || a.timestamp >= to) continue
            val ms = b.timestamp - a.timestamp
            if (ms <= 0 || ms > HistoryAnalyzer.GAP_MS) continue
            // Doze odkłada pomiary, więc próbki rzadko trafiają w granice nocy: liczymy tylko część przedziału wewnątrz niej
            val inside = (minOf(b.timestamp, to) - maxOf(a.timestamp, from)).toDouble()
            screenMs += b.screenOnFraction * inside
            if (a.charging || b.charging) {
                charged = true
                continue
            }
            batteryMs += inside
            // Wzrost bez ładowania to korekta wskaźnika baterii: odejmuje się od spadków
            drop += (a.levelPct - b.levelPct) * inside / ms
        }
        if (batteryMs < MIN_NIGHT_HOURS * HOUR) return null
        return NightSummary(date, drop.coerceAtLeast(0.0), batteryMs / HOUR, (screenMs / 60_000).toInt(), charged)
    }

    /** Typowe nocne tempo: mediana, żeby jedna noc z nawigacją w tle nie zmieniała wyniku. Null, gdy nocy jest za mało. */
    fun usualNightRate(nights: List<NightSummary>, atLeast: Int = 2): Double? {
        val rates = nights.take(7).map { it.pctPerHour }.sorted()
        if (rates.size < atLeast) return null
        val mid = rates.size / 2
        return if (rates.size % 2 == 1) rates[mid] else (rates[mid - 1] + rates[mid]) / 2
    }

    /** Null podczas ładowania i przy zbyt krótkich danych z ostatniej doby. */
    fun forecast(samples: List<Sample>, now: Long, levelPct: Int, charging: Boolean): Forecast? {
        if (charging) return null
        val (drop, hours) = discharge(samples.filter { it.timestamp >= now - 24 * HOUR })
        if (hours < MIN_FORECAST_HOURS || drop < 2) return null
        val rate = drop / hours
        return Forecast(rate, now + (levelPct / rate * HOUR).toLong())
    }

    /**
     * Zużycie przy zgaszonym ekranie od ostatniego ładowania, najwyżej z [windowMs].
     * @return %/h albo null, gdy danych jest za mało na pewny wynik.
     */
    fun recentIdleRate(samples: List<Sample>, now: Long, windowMs: Long = 8 * 3_600_000L): Double? {
        val recent = samples.takeLastWhile { !it.charging && it.timestamp >= now - windowMs }
        val (drop, hours) = discharge(recent) { it.screenOnFraction < 0.05 }
        return if (hours >= 2 && drop >= 4) drop / hours else null
    }

    private fun discharge(samples: List<Sample>, include: (Sample) -> Boolean = { true }): Pair<Double, Double> {
        var drop = 0.0; var hours = 0.0
        for ((a, b) in samples.zipWithNext()) {
            val ms = b.timestamp - a.timestamp
            if (a.charging || b.charging || ms <= 0 || ms > HistoryAnalyzer.GAP_MS || !include(b)) continue
            hours += ms / HOUR
            drop += a.levelPct - b.levelPct
        }
        return drop.coerceAtLeast(0.0) to hours
    }
}
