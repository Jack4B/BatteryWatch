package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.domain.ChartScale
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class ChartScaleTest {

    private val zone = ZoneId.of("Europe/Warsaw")
    private val hour = 3_600_000L

    private fun at(month: Int, day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, month, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun hours(ticks: List<Long>) = ticks.map { Instant.ofEpochMilli(it).atZone(zone).run { hour * 100 + minute } }

    @Test
    fun percentAxisHasRoundTicks() {
        assertEquals(listOf(0f, 25f, 50f, 75f, 100f), ChartScale.values(0f, 100f).ticks)
    }

    @Test
    fun axisCoversDataAndKeepsMinimumSpan() {
        for ((lo, hi) in listOf(27.3f to 41.8f, 0f to 3141f, -350f to 900f, 4012f to 4015f, 5f to 5f, 0f to 0.4f)) {
            val a = ChartScale.values(lo, hi, minSpan = 1f)
            assertTrue("$lo..$hi -> $a", a.min <= lo && a.max >= hi && a.ticks.size in 2..7 && a.max > a.min)
        }
        val flat = ChartScale.values(30f, 30.2f, minSpan = 10f)
        assertTrue(flat.max - flat.min >= 10f)
    }

    @Test
    fun timeTicksFallOnRoundLocalHours() {
        assertEquals(listOf(1200, 1800, 0, 600), hours(ChartScale.times(at(12, 1, 9, 17), at(12, 2, 9, 17), 5, zone)))
        assertEquals(listOf(1001, 1002, 1003), hours(ChartScale.times(at(12, 1, 10, 0) + 1, at(12, 1, 10, 3) + 30_000, 4, zone)))
        assertTrue(hours(ChartScale.times(at(11, 1, 9), at(12, 1, 9), 6, zone)).all { it == 0 })
    }

    @Test
    fun timeTicksSurviveClockChange() {
        // 25 X 2026: cofnięcie zegara, doba ma 25 godzin
        val ticks = ChartScale.times(at(10, 24, 12), at(10, 26, 12), 5, zone)
        assertTrue(ticks.isNotEmpty() && ticks.size <= 6 && ticks.zipWithNext().all { (a, b) -> b > a })
        assertTrue(ChartScale.times(at(10, 24, 12), at(10, 24, 12) + 720 * hour, 6, zone).size <= 7)
        assertTrue(ChartScale.times(5, 5, 4, zone).isEmpty())
    }
}
