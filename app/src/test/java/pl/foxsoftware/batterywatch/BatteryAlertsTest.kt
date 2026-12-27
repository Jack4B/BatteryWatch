package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.data.Sample
import pl.foxsoftware.batterywatch.domain.AlertHistory
import pl.foxsoftware.batterywatch.domain.AlertSettings
import pl.foxsoftware.batterywatch.domain.BatteryAlert
import pl.foxsoftware.batterywatch.domain.BatteryAlerts
import pl.foxsoftware.batterywatch.domain.BatteryInsights
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.ChangeKind
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class BatteryAlertsTest {

    private val zone = ZoneId.of("Europe/Warsaw")
    private val min = 60_000L

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    /** Próbki co [stepMin] od [from] do [to], poziom liniowo [start]..[end]. */
    private fun run(from: Long, to: Long, start: Int, end: Int, charging: Boolean = false, screen: Double = 0.0, temp: Double = 28.0, stepMin: Int = 15): List<Sample> {
        val n = ((to - from) / (stepMin * min)).toInt()
        return List(n + 1) { i -> Sample(from + i * stepMin * min, start + (end - start) * i / n, 200, temp, charging, screen) }
    }

    private fun check(samples: List<Sample>, now: Long, settings: AlertSettings = AlertSettings(), history: AlertHistory = AlertHistory(), over: List<Pair<Change, String>> = emptyList()) =
        BatteryAlerts.evaluate(samples, now, settings, history, over, zone)

    @Test
    fun nightCountsOnlyItsOwnHours() {
        // 21:00 100% -> 9:00 88%: 1 pkt na godzinę, z tego noc 23-6 to 7 pkt
        val nights = BatteryInsights.nights(run(at(2, 21), at(3, 9), 100, 88), at(3, 9), zone)
        val n = nights.single()
        assertEquals(LocalDate.of(2026, 11, 3), n.date)
        assertEquals(7.0, n.batteryHours, 0.01)
        assertEquals(1.0, n.pctPerHour, 0.15)
        assertEquals(false, n.charged)
    }

    @Test
    fun nightWithDozeGapsAcrossItsEdges() {
        val s = listOf(at(2, 22), at(3, 0, 30), at(3, 3), at(3, 5, 30), at(3, 7)).mapIndexed { i, t -> Sample(t, 90 - 2 * i, 100, 25.0, false, 0.0) }
        val n = BatteryInsights.nights(s, at(3, 7), zone).single()
        assertEquals(7.0, n.batteryHours, 0.01)
        assertEquals(1.2 + 2 + 2 + 0.667, n.dropPct, 0.05)
    }

    @Test
    fun nightOnChargerOrUnfinishedIsSkipped() {
        assertTrue(BatteryInsights.nights(run(at(2, 21), at(3, 9), 60, 100, charging = true), at(3, 9), zone).isEmpty())
        assertTrue(BatteryInsights.nights(run(at(2, 21), at(3, 4), 90, 80), at(3, 4), zone).isEmpty())
    }

    @Test
    fun forecastFromLastDay() {
        val now = at(3, 18)
        val f = BatteryInsights.forecast(run(at(3, 8), now, 90, 40), now, 40, charging = false)!!
        assertEquals(5.0, f.pctPerHour, 0.01)
        assertEquals(now + 8 * 60 * min, f.emptyAt)
        assertNull(BatteryInsights.forecast(run(at(3, 8), now, 90, 40), now, 40, charging = true))
        assertNull("za krótko", BatteryInsights.forecast(run(at(3, 17), now, 90, 80), now, 80, charging = false))
    }

    @Test
    fun fastDrainOnceAndOnlyFromIdleTime() {
        val now = at(3, 14)
        val idle = run(at(3, 10), now, 90, 76) // 3,5%/h przy zgaszonym ekranie
        val (alerts, h) = check(idle, now)
        assertEquals(3.5, (alerts.single() as BatteryAlert.FastDrain).pctPerHour, 0.01)
        assertTrue("bez powtórki", check(idle, now, history = h).first.isEmpty())
        assertTrue("ekran włączony", check(run(at(3, 10), now, 90, 60, screen = 1.0), now).first.isEmpty())
        assertTrue("ładowanie zaczyna od nowa", check(idle + run(now + 15 * min, now + 60 * min, 76, 90, charging = true), now + 60 * min).first.isEmpty())
        assertTrue("poniżej progu", check(idle, now, AlertSettings(drainTenths = 40)).first.isEmpty())
        assertTrue("wyłączone", check(idle, now, AlertSettings(drainTenths = 0)).first.isEmpty())
    }

    @Test
    fun hotOnlyWithoutCharging() {
        val now = at(3, 14)
        fun s(charging: Boolean) = run(now - 30 * min, now, 50, 50, charging, 1.0, temp = 46.0)
        assertTrue(check(s(false), now).first.single() is BatteryAlert.Hot)
        assertTrue(check(s(true), now).first.isEmpty())
    }

    @Test
    fun eveningWarningUsesPreviousNights() {
        // Dwie noce po 2%/h; o 22:00 20% i 9 h do rana = zostaje ok. 2%
        val nights = run(at(1, 21), at(2, 7), 80, 60) + run(at(2, 8), at(2, 20), 60, 90, charging = true) + run(at(2, 21), at(3, 7), 80, 60) +
            run(at(3, 8), at(3, 12), 60, 90, charging = true)
        val quiet = AlertSettings(drainTenths = 0)
        val now = at(3, 22)
        val (alerts, h) = check(nights + run(at(3, 21), now, 21, 20, screen = 1.0), now, quiet)
        val a = alerts.single() as BatteryAlert.WontLastNight
        assertEquals(20, a.levelPct)
        assertEquals(2, a.morningPct)
        assertTrue(check(nights + run(at(3, 21), now, 21, 20, screen = 1.0), now, quiet, h).first.isEmpty())
        assertTrue("wystarczy", check(nights + run(at(3, 21), now, 81, 80, screen = 1.0), now, quiet).first.isEmpty())
    }

    @Test
    fun nightSummaryInTheMorningOnly() {
        val s = run(at(2, 21), at(3, 7), 90, 80)
        val (alerts, h) = check(s, at(3, 7))
        assertTrue(alerts.single() is BatteryAlert.Night)
        assertTrue(check(s, at(3, 7), history = h).first.isEmpty())
        assertTrue("po południu już nie", check(s + run(at(3, 7, 15), at(3, 14), 80, 70, screen = 1.0), at(3, 14)).first.none { it is BatteryAlert.Night })
    }

    @Test
    fun changedSettingIsReportedOncePerValue() {
        val now = at(3, 14)
        val s = run(now - 30 * min, now, 50, 50, screen = 1.0)
        val c = Change(7, ChangeKind.SYSTEM, "screen_off_timeout", "", "60000", "30000", 1)
        val (first, h) = check(s, now, over = listOf(c to "60000"))
        assertEquals(listOf(c), (first.single() as BatteryAlert.SettingChanged).changes)
        assertTrue(check(s, now, history = h, over = listOf(c to "60000")).first.isEmpty())
        val restored = check(s, now, history = h).second
        assertEquals("nowe zdarzenie po przywróceniu", 1, check(s, now, history = restored, over = listOf(c to "60000")).first.size)
    }
}
