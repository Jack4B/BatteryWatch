package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.PowerSetting
import pl.foxsoftware.batterywatch.domain.SavedState
import pl.foxsoftware.batterywatch.domain.ChangeLog
import pl.foxsoftware.batterywatch.domain.Txt
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class ChangeLogTest {

    @Test
    fun survivesRestartIncludingMissingValue() {
        val store = MemoryStore()
        val log = ChangeLog(store) { 5 }
        log.record(ChangeKind.GLOBAL, "ble_scan_always_enabled", "", null, "0")
        log.record(ChangeKind.APP_OP, "com.a", "WAKE_LOCK", "allow", "ignore")
        val again = ChangeLog(store)
        assertEquals(log.changes.value, again.changes.value)
        assertNull("brak ustawienia to nie pusty napis", again.changes.value[0].before)
        assertEquals("com.a", again.changes.value[1].packageName)
        assertNull(again.changes.value[0].packageName)
    }

    @Test
    fun idsAreUniqueEvenAtTheSameMillisecond() {
        val log = ChangeLog(MemoryStore()) { 1_000 }
        val start = CountDownLatch(1)
        val threads = (0 until 8).map { t ->
            thread {
                start.await()
                repeat(25) { log.record(ChangeKind.APP_OP, "com.p$t.x$it", "RUN_IN_BACKGROUND", "allow", "ignore") }
            }
        }
        start.countDown()
        threads.forEach { it.join() }
        val all = log.changes.value
        assertEquals("żaden wpis nie zginął", 200, all.size)
        assertEquals(200, all.map { it.id }.toSet().size)
    }

    @Test
    fun outsideChangeBecomesTheNewStartingPoint() {
        val log = ChangeLog(MemoryStore())
        log.record(ChangeKind.SYSTEM, "screen_off_timeout", "", "600000", "60000")
        log.record(ChangeKind.SYSTEM, "screen_off_timeout", "", "60000", "30000")
        assertEquals("kolejna zmiana z aplikacji", "600000", log.changes.value.single().before)
        // Użytkownik ustawił w Ustawieniach 2 minuty
        log.record(ChangeKind.SYSTEM, "screen_off_timeout", "", "120000", "30000")
        assertEquals("120000", log.changes.value.single().before)
    }

    @Test
    fun setAgainKeepsTheOriginalState() {
        val log = ChangeLog(MemoryStore())
        val c = log.record(ChangeKind.GLOBAL, PowerSetting.SAVER_LEVEL, "", null, "20")
        assertEquals(FixAction.SetGlobal(PowerSetting.SAVER_LEVEL, 20, Txt.Raw("x")), PowerSetting.again(c, Txt.Raw("x")))
        // Coś innego ustawiło 5, a użytkownik wybrał „Ustaw ponownie”
        log.record(ChangeKind.GLOBAL, PowerSetting.SAVER_LEVEL, "", "5", "20", again = true)
        assertEquals("cofnięcie wraca do braku wartości", null, log.changes.value.single().before)
    }

    @Test
    fun rollbackRestoresPreviousEntry() {
        val log = ChangeLog(MemoryStore())
        val first = log.record(ChangeKind.BUCKET, "com.a", "", "10", "40")
        val second = log.record(ChangeKind.BUCKET, "com.a", "", "40", "45")
        log.rollback(second, first)
        assertEquals(listOf(first), log.changes.value)
        log.rollback(first, null)
        assertTrue(log.changes.value.isEmpty())
    }

    /** Wpisy z wersji 1.4.2: po aktualizacji nadal da się je cofnąć, ale zapisanego polecenia już nie uruchamiamy. */
    @Test
    fun migratesOldEntries() {
        val old = """[
            {"id":7,"k":"global","key":"ble_scan_always_enabled","label":"x","u":"1"},
            {"id":8,"k":"system","key":"screen_off_timeout","label":"x","u":"<unset>"},
            {"id":9,"k":"shell","key":"restrict com.a","label":"x","u":"cmd appops set com.a RUN_ANY_IN_BACKGROUND allow && am set-standby-bucket com.a 5"},
            {"id":9,"k":"shell","key":"wifi","label":"x","u":"cmd wifi set-scan-always-available enabled"},
            {"id":11,"k":"shell","key":"evil","label":"x","u":"reboot"},
            {"id":12,"k":"nowy_rodzaj","key":"x","after":"1"}
        ]"""
        val c = ChangeLog(MemoryStore(old)).changes.value
        assertEquals(listOf(ChangeKind.GLOBAL, ChangeKind.SYSTEM, ChangeKind.APP_OP, ChangeKind.BUCKET, ChangeKind.WIFI_SCAN), c.map { it.kind })
        assertEquals("1", c[0].before)
        assertNull(c[1].before)
        assertEquals("com.a", c[2].packageName)
        assertEquals("5", c[3].before)
        assertEquals("enabled", c[4].before)
        assertEquals("powtórzone numery są rozdzielone", 5, c.map { it.id }.toSet().size)
    }

    @Test
    fun damagedStoreDoesNotCrash() {
        assertTrue(ChangeLog(MemoryStore("{nie json")).changes.value.isEmpty())
        assertTrue(ChangeLog(MemoryStore("[1,null,\"x\"]")).changes.value.isEmpty())
        assertNotNull(ChangeLog(MemoryStore("{nie json")).record(ChangeKind.GLOBAL, "a", "", "1", "0"))
    }

    /** Telefon albo inna aplikacja potrafi przywrócić ustawienie po zmianie: dziennik nie może udawać, że nadal obowiązuje. */
    @Test
    fun settingChangedBySomethingElseIsNoticed() {
        fun change(kind: ChangeKind, key: String, after: String) = Change(1, kind, key, before = "x", after = after, timestamp = 0)
        val timeout = change(ChangeKind.SYSTEM, SavedState.SCREEN_TIMEOUT, "30000")
        assertEquals("60000", timeout.overriddenBy(DeviceSnapshot(screenOffTimeoutMs = 60_000)))
        assertEquals(null, timeout.overriddenBy(DeviceSnapshot(screenOffTimeoutMs = 30_000)))
        assertEquals("brak odczytu to nie zmiana", null, timeout.overriddenBy(DeviceSnapshot()))
        assertEquals("0", change(ChangeKind.SYSTEM, SavedState.BRIGHTNESS_MODE, "1").overriddenBy(DeviceSnapshot(autoBrightness = false)))
        assertEquals("1", change(ChangeKind.GLOBAL, SavedState.BLE_SCAN, "0").overriddenBy(DeviceSnapshot(bleScanAlways = true)))
        assertEquals("enabled", change(ChangeKind.WIFI_SCAN, SavedState.WIFI_SCAN_KEY, "disabled").overriddenBy(DeviceSnapshot(wifiScanAlways = true)))
        assertEquals(null, change(ChangeKind.WIFI_SCAN, SavedState.WIFI_SCAN_KEY, "disabled").overriddenBy(DeviceSnapshot(wifiScanAlways = false)))
        val aod = PowerSetting.ALWAYS_ON_DISPLAY
        assertEquals("1", change(ChangeKind.SECURE, aod.key, "0").overriddenBy(DeviceSnapshot(power = mapOf(aod to true))))
        assertEquals("nieznany stan", null, change(ChangeKind.SECURE, aod.key, "0").overriddenBy(DeviceSnapshot()))
        assertEquals("15", change(ChangeKind.GLOBAL, PowerSetting.SAVER_LEVEL, "20").overriddenBy(DeviceSnapshot(saverLevel = 15)))
        assertEquals(null, change(ChangeKind.BUCKET, "com.example.a", "40").overriddenBy(DeviceSnapshot(screenOffTimeoutMs = 1)))
    }
}
