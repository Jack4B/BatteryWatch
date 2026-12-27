package pl.foxsoftware.batterywatch.domain

import pl.foxsoftware.batterywatch.data.HistoryDb
import pl.foxsoftware.batterywatch.data.Sample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class DaySummary(
    val date: LocalDate,
    /**
     * Suma spadków poziomu baterii w ciągu dnia (bez ładowania), w punktach procentowych.
     * Przy doładowaniach w ciągu dnia może przekroczyć 100.
     */
    val dropPct: Int,
    val screenOffPctPerHour: Double?,
    val screenOnHours: Double,
    /** Liczba podłączeń ładowarki (przejścia "nie ładuje" -> "ładuje"). */
    val charges: Int,
    val maxTempC: Double,
    /** Ile godzin dnia ma ciągłe dane; mało = dzień niepełny (np. pierwszy dzień, wyłączony telefon). */
    val coverageHours: Double,
) {
    val partial get() = coverageHours < PARTIAL_DAY_HOURS

    companion object {
        const val PARTIAL_DAY_HOURS = 18.0
    }
}

/** Przygotowanie historii do wykresów z osią czasu i do podsumowania dziennego. Czysty Kotlin, testowany na JVM. */
object HistoryAnalyzer {

    /**
     * Przerwa między próbkami, po której linia wykresu się urywa, a przedział nie liczy się do pokrycia dnia.
     * Nocą Doze odkłada pomiar WorkManagera do okna konserwacyjnego, co daje przerwy ok. 2–2,7 h przy ciągłych danych.
     */
    const val GAP_MS = 3 * 3_600_000L

    /** Próbki jako punkty wykresu, podzielone tam, gdzie brakuje danych. */
    fun series(samples: List<Sample>, maxPoints: Int = 300, value: (Sample) -> Float): List<List<TimePoint>> =
        ChartScale.segments(samples.map { TimePoint(it.timestamp, value(it), it.screenOnFraction.toFloat(), it.charging) }, GAP_MS, maxPoints)

    /** Podsumowanie każdego dnia (lokalna data próbki kończącej przedział), od najnowszego. */
    fun daily(samples: List<Sample>, zone: ZoneId = ZoneId.systemDefault()): List<DaySummary> {
        if (samples.size < 2) return emptyList()
        fun dateOf(s: Sample) = Instant.ofEpochMilli(s.timestamp).atZone(zone).toLocalDate()
        val pairsByDay = samples.zipWithNext().groupBy { (_, b) -> dateOf(b) }
        return pairsByDay.map { (date, pairs) ->
            var drop = 0; var screenOnH = 0.0; var coverageH = 0.0; var charges = 0
            for ((a, b) in pairs) {
                val ms = b.timestamp - a.timestamp
                if (ms <= 0) continue
                if (!a.charging && b.charging) charges++
                // Spadek liczymy także przez dłuższą przerwę: bateria się rozładowywała, tylko nie było próbki
                if (!a.charging && !b.charging && a.levelPct > b.levelPct) drop += a.levelPct - b.levelPct
                if (ms > GAP_MS) continue
                val h = ms / 3_600_000.0
                coverageH += h
                screenOnH += b.screenOnFraction * h
            }
            val daySamples = (pairs.map { it.first } + pairs.last().second)
            DaySummary(
                date = date,
                dropPct = drop,
                screenOffPctPerHour = HistoryDb.stats(daySamples).screenOffPctPerHour,
                screenOnHours = screenOnH,
                charges = charges,
                maxTempC = pairs.maxOf { it.second.temperatureC },
                coverageHours = coverageH,
            )
        }.sortedByDescending { it.date }
    }
}
