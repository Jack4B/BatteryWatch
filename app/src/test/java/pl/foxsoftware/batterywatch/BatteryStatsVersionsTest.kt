package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.DrainSplit
import pl.foxsoftware.batterywatch.domain.BatteryCapacity

/** Formaty „Estimated power use” sprzed Androida 16 (BatteryUsageStats i UidBatteryConsumer w AOSP). */
class BatteryStatsVersionsTest {

    private fun dump(uids: String) = """
Statistics since last charge:
  Time on battery: 5h 0m 0s 0ms (50.0%) realtime, 1h 0m 0s 0ms (20.0%) uptime
  Time on battery screen off: 4h 0m 0s 0ms (80.0%) realtime, 30m 0s 0ms (10.0%) uptime
  Estimated power use (mAh):
    Capacity: 4500, Computed drain: 900, actual drain: 850-950
    Global
      screen: 300 apps: 300
$uids

""".trimStart('\n')

    @Test
    fun android12HasOnlyTotals() {
        val r = BatteryStatsParser.parse(dump("    UID u0a123: 45.6 ( cpu=30.1 (12m 3s 4ms) wakelock=5 )\n    UID 1000: 7,5\n"))
        assertEquals(DrainSplit.NONE, r.split)
        assertEquals(45.6, r.apps.first { it.uid == 10123 }.totalMah, 0.01)
        assertEquals("przecinek dziesiętny", 7.5, r.apps.first { it.uid == 1000 }.totalMah, 0.01)
    }

    @Test
    fun android13To15SplitByProcessState() {
        val r = BatteryStatsParser.parse(
            dump("    UID u0a123: 45.6 fg: 20.0 (1h 2m 3s) bg: 15.5 (2h 0m 0s) fgs: 5.0 cached: 1.1 ( cpu=30.1 (12m 3s 4ms) cpu:fg=20 cpu:bg=10 )\n"),
        )
        assertEquals(DrainSplit.PROCESS_STATE, r.split)
        val a = r.apps.single { it.uid == 10123 }
        assertEquals(45.6, a.totalMah, 0.01)
        assertTrue("tło: ${a.onBatteryScreenOffMah}", a.onBatteryScreenOffMah in 15.5..21.7)
        assertTrue(a.onBatteryScreenOnMah >= 20)
    }

    @Test
    fun oddNumbersDoNotCrash() {
        for (n in listOf("1.234,5", "1,234,567", "1.2.3", "∞", "NaN", "")) BatteryStatsParser.parse(dump("    UID u0a123: $n ( cpu=$n )\n"))
    }

    @Test
    fun capacityIsNeverGuessed() {
        assertEquals(4500, BatteryCapacity.estimate(4500, null, null))
        assertEquals("licznik ładunku / poziom", 5000, BatteryCapacity.estimate(0, 2_500_000, 50))
        assertNull("nic nie wiadomo", BatteryCapacity.estimate(0, null, 50))
        assertNull("za niski poziom, za duży błąd", BatteryCapacity.estimate(0, 250_000, 5))
        assertNull("bzdura z telefonu", BatteryCapacity.estimate(0, 2_500, 50))
    }
}
