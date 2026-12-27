package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.foxsoftware.batterywatch.domain.AppFacts
import pl.foxsoftware.batterywatch.domain.AppRoles
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.ProtectionRules

class ProtectionRulesTest {

    private val roles = AppRoles(
        self = "pl.foxsoftware.batterywatch", launchers = setOf("com.teslacoilsw.launcher"), keyboards = setOf("com.touchtype.swiftkey"),
        phoneAndSms = setOf("com.truecaller"), accessibility = setOf("com.example.reader"), companions = setOf("com.garmin.new"),
        alarmClocks = setOf("com.example.alarm"),
    )

    private fun reason(pkg: String, system: Boolean = false, persistent: Boolean = false, icon: Boolean = true) =
        ProtectionRules.reason(AppFacts(pkg, system, persistent, icon), roles)

    @Test
    fun appsWithARoleAreProtected() {
        assertEquals(ProtectionReason.SELF, reason("pl.foxsoftware.batterywatch"))
        assertEquals(ProtectionReason.LAUNCHER, reason("com.teslacoilsw.launcher"))
        assertEquals(ProtectionReason.KEYBOARD, reason("com.touchtype.swiftkey"))
        assertEquals(ProtectionReason.PHONE_SMS, reason("com.truecaller"))
        assertEquals(ProtectionReason.ACCESSIBILITY, reason("com.example.reader"))
        assertEquals(ProtectionReason.COMPANION, reason("com.garmin.new"))
        assertEquals(ProtectionReason.ALARM_CLOCK, reason("com.example.alarm"))
        assertEquals(ProtectionReason.SHIZUKU, reason("moe.shizuku.privileged.api"))
    }

    /** Lista z systemu bywa pusta (brak uprawnienia, inne parowanie), a zegarek i Android Auto mają działać dalej. */
    @Test
    fun knownCompanionsAreProtectedWithoutSystemList() {
        for (pkg in listOf("com.google.android.projection.gearhead", "com.samsung.android.app.watchmanager", "com.mi.health")) {
            assertEquals(pkg, ProtectionReason.COMPANION, reason(pkg))
        }
    }

    @Test
    fun systemAndManufacturerServices() {
        assertEquals(ProtectionReason.SYSTEM_CORE, reason("com.android.systemui", system = true))
        assertEquals(ProtectionReason.SYSTEM_CORE, reason("com.example.vendor", persistent = true))
        assertEquals(ProtectionReason.OEM_SERVICE, reason("com.miui.powerkeeper", system = true, icon = false))
        assertEquals("zarządca baterii ma ikonę", ProtectionReason.OEM_SERVICE, reason("com.samsung.android.lool", system = true))
        assertEquals(ProtectionReason.OEM_SERVICE, reason("com.samsung.android.something", system = true, icon = false))
    }

    @Test
    fun ordinaryAppsMayBeRestricted() {
        assertNull(reason("com.facebook.katana"))
        assertNull("preinstalowana, ale zwykła", reason("com.google.android.youtube", system = true))
        assertNull(reason("com.android.chrome", system = true))
        assertNull("pobrana ze sklepu mimo prefiksu producenta", reason("com.oneplus.note"))
        assertNull(reason("com.samsung.android.app.notes", system = true))
        assertNull("prefiks to cały człon nazwy", reason("com.androidx.game", system = true))
    }
}
