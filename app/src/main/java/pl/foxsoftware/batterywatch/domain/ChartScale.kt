package pl.foxsoftware.batterywatch.domain

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Punkt wykresu z osią czasu; [shade] = udział czasu z włączonym ekranem (0..1) od poprzedniego punktu. */
data class TimePoint(val t: Long, val value: Float, val shade: Float = 0f, val charging: Boolean = false)

/** Zakres osi pionowej i okrągłe wartości do opisania. */
data class ValueAxis(val min: Float, val max: Float, val ticks: List<Float>)

/** Podziałki osi i zagęszczenie punktów. Czysty Kotlin, testowany na JVM. */
object ChartScale {

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR
    private val STEPS = listOf(
        MINUTE, 2 * MINUTE, 5 * MINUTE, 10 * MINUTE, 15 * MINUTE, 30 * MINUTE,
        HOUR, 2 * HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 7 * DAY,
    )

    /**
     * Oś obejmująca [lo]..[hi] z podziałkami w okrągłych odstępach.
     * [minSpan]: mniejszy zakres danych jest poszerzany, inaczej wahanie o 0,2 °C wyglądałoby jak wielki skok.
     */
    fun values(lo: Float, hi: Float, minSpan: Float = 1f, intervals: Int = 4): ValueAxis {
        val missing = (minSpan - (hi - lo)).coerceAtLeast(0f)
        val from = if (lo >= 0f) (lo - missing / 2).coerceAtLeast(0f) else lo - missing / 2
        val to = maxOf(hi, from + minSpan)
        val raw = (to - from).toDouble() / intervals
        val magnitude = 10.0.pow(floor(log10(raw)))
        val factors = if (magnitude >= 10) listOf(1.0, 2.0, 2.5, 5.0, 10.0) else listOf(1.0, 2.0, 5.0, 10.0)
        val step = magnitude * factors.first { it * magnitude >= raw * 0.999 }
        val first = floor(from / step + 1e-6).toInt()
        val last = ceil(to / step - 1e-6).toInt()
        val ticks = (first..last).map { (it * step).toFloat() }
        return ValueAxis(ticks.first(), ticks.last(), ticks)
    }

    /** Okrągłe chwile w [from]..[to], najwyżej [max]: pełne minuty i godziny czasu lokalnego, a przy dłuższych zakresach północe. */
    fun times(from: Long, to: Long, max: Int, zone: ZoneId = ZoneId.systemDefault()): List<Long> {
        if (to <= from || max < 1) return emptyList()
        val step = STEPS.firstOrNull { (to - from) / it < max } ?: STEPS.last()
        var midnight = Instant.ofEpochMilli(from).atZone(zone).truncatedTo(ChronoUnit.DAYS)
        val out = mutableListOf<Long>()
        // Liczone od każdej północy osobno, żeby zmiana czasu nie przesuwała podziałek
        while (midnight.toInstant().toEpochMilli() <= to) {
            val next = midnight.plusDays(maxOf(1, step / DAY))
            val end = next.toInstant().toEpochMilli()
            var t = midnight.toInstant().toEpochMilli()
            while (t < end) {
                if (t in from..to) out += t
                t += if (step >= DAY) end - t else step
            }
            midnight = next
        }
        return out
    }

    /**
     * Dzieli punkty na ciągłe odcinki (przerwa > [gapMs] = nowy odcinek) i uśrednia je w kubełkach czasowych,
     * tak żeby łącznie było najwyżej ok. [maxPoints] punktów.
     */
    fun segments(points: List<TimePoint>, gapMs: Long, maxPoints: Int = 300): List<List<TimePoint>> {
        if (points.isEmpty()) return emptyList()
        val segments = mutableListOf(mutableListOf(points.first()))
        for ((a, b) in points.zipWithNext()) {
            if (b.t - a.t > gapMs) segments += mutableListOf<TimePoint>()
            segments.last() += b
        }
        val span = points.last().t - points.first().t
        // Szerokość kubełka liczona dla całego zakresu, żeby gęstość punktów była równa we wszystkich odcinkach
        if (points.size <= maxPoints || span <= 0) return segments
        val bucketMs = span / maxPoints + 1
        return segments.map { seg ->
            val start = seg.first().t
            seg.groupBy { (it.t - start) / bucketMs }.values.map { b ->
                TimePoint(
                    t = b.map { it.t }.average().toLong(),
                    value = b.map { it.value.toDouble() }.average().toFloat(),
                    shade = b.map { it.shade.toDouble() }.average().toFloat(),
                    charging = b.count { it.charging } * 2 > b.size,
                )
            }
        }
    }
}
