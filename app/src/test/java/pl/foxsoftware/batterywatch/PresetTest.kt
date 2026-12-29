package pl.foxsoftware.batterywatch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.domain.AppController
import pl.foxsoftware.batterywatch.domain.BackgroundOp
import pl.foxsoftware.batterywatch.domain.Backup
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.ChangeLog
import pl.foxsoftware.batterywatch.domain.Imported
import pl.foxsoftware.batterywatch.domain.Preset
import pl.foxsoftware.batterywatch.domain.PresetParser
import pl.foxsoftware.batterywatch.domain.PresetSetting
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.domain.SavedState
import pl.foxsoftware.batterywatch.domain.StepFailure
import pl.foxsoftware.batterywatch.domain.StepResult
import pl.foxsoftware.batterywatch.state.Presets.Companion.satisfies

class PresetTest {

    private val sample = PresetParser.SAMPLE.replace("\"${PresetParser.SAMPLE_NAME}\"", "\"Test\"")

    private fun preset(text: String): Preset = (PresetParser.parse(text) as Imported.Ai).preset
    private fun error(text: String): Int = (PresetParser.parse(text) as Imported.Unreadable).reason
    private fun apps(vararg items: String) = """{"batterywatch_preset": 1, "apps": [${items.joinToString()}]}"""

    /** Wzór, który dostaje AI, musi działać w całości. */
    @Test
    fun sampleFromReportIsFullyUnderstood() {
        val p = preset(sample)
        assertEquals(listOf(RestrictionProfile.SAFE, RestrictionProfile.STRONG), p.apps.map { it.profile })
        assertEquals(listOf(false, true), p.apps.map { it.caution })
        assertEquals(4, p.settings.size)
        assertTrue(PresetSetting.ScreenTimeout(30_000) in p.settings)
        assertEquals(0, p.skipped)
    }

    @Test
    fun findsPresetInsideWholeAnswer() {
        val answer = "## Plan\n1. Zrób {to} i \"tamto\".\n\n```json\n$sample\n```\nPowodzenia! {}"
        assertEquals(preset(sample), preset(answer))
        // Klucz na końcu, a przed nim zagnieżdżone obiekty
        assertEquals("com.a.b", preset("""{"apps":[{"package":"com.a.b","action":"safe","reason":"{x} \"}"}],"batterywatch_preset":1}""").apps.single().packageName)
        // Cudzysłowy zamienione przy kopiowaniu
        assertEquals(1, preset("{“batterywatch_preset”: 1, “apps”: [{“package”: “com.a.b”, “action”: “safe”}]}").apps.size)
    }

    /** Preset wybiera z zamkniętej listy: obce pakiety, polecenia i ustawienia odpadają. */
    @Test
    fun onlyAllowedItemsGetThrough() {
        val p = preset(
            """{"batterywatch_preset":1,"command":"reboot","apps":[
                {"package":"com.a;reboot","action":"safe"},{"package":"android","action":"safe"},{"package":"com.a.b","action":"uninstall"},
                {"package":"com.a.b"},"com.a.b",{"package":"com.ok.app","action":"SAFE"},{"package":"com.ok.app","action":"strong"}],
               "settings":{"adb_enabled":0,"screen_timeout_seconds":1,"wifi_scan_always":true,"bluetooth_scan_always":false}}""",
        )
        assertEquals(listOf("com.ok.app" to RestrictionProfile.SAFE), p.apps.map { it.packageName to it.profile })
        assertEquals(listOf<PresetSetting>(PresetSetting.BluetoothScanOff), p.settings)
        assertEquals(8, p.skipped)
    }

    /** Mocne ograniczenie zawsze ma ostrzeżenie, nawet gdy AI go nie dało, a obcy tekst nie rozbija listy. */
    @Test
    fun strongIsAlwaysCautiousAndTextIsCleaned() {
        val a = preset(apps("""{"package":"com.a.b","action":"strong","caution":false,"reason":"a\n\nb\u202Ec ${"x".repeat(500)}"}""")).apps.single()
        assertTrue(a.caution)
        assertTrue(a.reason.startsWith("a b c") && a.reason.length <= 240)
    }

    @Test
    fun tooManyAppsAreCut() {
        val p = preset(apps(*Array(60) { """{"package":"com.a.b$it","action":"safe"}""" }))
        assertEquals(PresetParser.MAX_APPS to 20, p.apps.size to p.skipped)
    }

    @Test
    fun everyProblemHasItsOwnMessage() {
        assertEquals(R.string.preset_error_empty, error(" \n"))
        assertEquals(R.string.preset_error_none, error("Bateria jest w porządku {\"a\":1}"))
        assertEquals(R.string.preset_error_broken, error(sample.dropLast(10)))
        assertEquals(R.string.preset_error_version, error("""{"batterywatch_preset":2,"apps":[]}"""))
        assertEquals(R.string.preset_error_nothing, error(apps()))
        assertEquals(R.string.preset_error_sample, error(PresetParser.SAMPLE))
        assertEquals(R.string.preset_error_backup, error("""{"batterywatch_backup":1,"items":[]}"""))
        // Dużo otwartych klamer nie może zawiesić aplikacji
        assertEquals(R.string.preset_error_broken, error("{".repeat(200_000) + "\"batterywatch_preset\""))
    }

    // Kopia

    private val pkg = "com.example.app"
    private val phone = FakePhone().apply { buckets[pkg] = 10 }
    private var now = 1_000L
    private var log = ChangeLog(MemoryStore()) { now++ }
    private val protected = mutableSetOf<String>()
    private fun controller() = AppController(phone, log) { if (it in protected) ProtectionReason.KEYBOARD else null }

    private suspend fun AppController.restoreAll(b: Backup) = b.items.asReversed().map { restore(it) }

    private fun viaFile(b: Backup): Backup = (PresetParser.parse(b.encode()) as Imported.Copy).backup

    @Test
    fun backupBringsBackEverythingAndClearsTheLog() = runBlocking {
        phone.userWhitelist += pkg
        phone.ops[pkg to "RUN_IN_BACKGROUND"] = "foreground"
        val before = phone.state()
        val apps = controller()
        val copy = Backup(5, apps.snapshot(pkg)!!)
        assertTrue("kopia nic nie zmienia", phone.writes.isEmpty())
        assertTrue(apps.restrict(pkg, RestrictionProfile.STRONG).failures.isEmpty())
        assertTrue(apps.restoreAll(viaFile(copy)).none { it is StepResult.Failed })
        assertEquals(before, phone.state())
        assertTrue(log.changes.value.isEmpty())
    }

    /** Ponowna instalacja kasuje dziennik, a kopia z Pobranych dalej działa. Przywrócenie samo jest zmianą do cofnięcia. */
    @Test
    fun backupWorksWithoutTheLog() = runBlocking {
        phone.userWhitelist += pkg
        val copy = Backup(5, controller().snapshot(pkg)!!)
        controller().restrict(pkg, RestrictionProfile.STRONG)
        log = ChangeLog(MemoryStore()) { now++ }
        val apps = controller()
        assertTrue(apps.restoreAll(viaFile(copy)).none { it is StepResult.Failed })
        val c = apps.read(pkg)!!
        assertEquals(StandbyBucket.EXEMPTED, c.bucket)
        assertEquals(true, c.dozeUser)
        assertTrue(BackgroundOp.entries.all { c.allowed[it] == true })
        assertTrue(log.changes.value.isNotEmpty())
    }

    /** Kopia zrobiona po wcześniejszym ograniczeniu wraca do niego, a „Cofnij” nadal prowadzi do stanu pierwotnego. */
    @Test
    fun backupKeepsEarlierRestrictions() = runBlocking {
        val original = phone.state()
        val apps = controller()
        apps.restrict(pkg, RestrictionProfile.SAFE)
        val limited = phone.state()
        val copy = Backup(5, apps.snapshot(pkg)!!)
        apps.restrict(pkg, RestrictionProfile.STRONG)
        apps.restoreAll(copy)
        assertEquals(limited, phone.state())
        log.changes.value.sortedByDescending { it.id }.forEach { assertNull(apps.undo(it)) }
        assertEquals(original, phone.state())
    }

    /** Gdy nic nie zmienialiśmy, przywrócenie nie walczy z kubełkami, które system przesuwa sam. */
    @Test
    fun restoreWithoutChangesDoesNothing() = runBlocking {
        val apps = controller()
        val copy = Backup(5, apps.snapshot(pkg)!!)
        phone.buckets[pkg] = 30
        apps.restoreAll(copy)
        assertTrue(phone.writes.isEmpty() && log.changes.value.isEmpty())
    }

    @Test
    fun protectedAppCannotBeRestrictedByABackup() = runBlocking {
        protected += pkg
        phone.userWhitelist += pkg
        val r = listOf(
            SavedState(ChangeKind.APP_OP, pkg, "RUN_ANY_IN_BACKGROUND", "ignore"), SavedState(ChangeKind.DOZE, pkg, "", "not_listed"),
        ).map { controller().restore(it) }
        assertTrue(r.all { (it as StepResult.Failed).reason == StepFailure.PROTECTED })
        assertTrue(phone.writes.isEmpty())
    }

    @Test
    fun unreadableStateMeansNoBackup() = runBlocking {
        phone.failOn = "get-standby-bucket"
        assertNull(controller().snapshot(pkg))
        phone.failOn = null
        phone.on = false
        assertNull(controller().snapshot(pkg))
    }

    /** Plik kopii mógł ktoś zmienić: jedna niedozwolona pozycja odrzuca całość. */
    @Test
    fun tamperedBackupIsRejected() {
        val good = SavedState(ChangeKind.SYSTEM, "screen_off_timeout", "", "60000")
        val bad = listOf(
            SavedState(ChangeKind.GLOBAL, "adb_enabled", "", "1"), SavedState(ChangeKind.APP_OP, "a;reboot", "WAKE_LOCK", "allow"),
            SavedState(ChangeKind.APP_OP, pkg, "CAMERA", "allow"), SavedState(ChangeKind.APP_OP, pkg, "WAKE_LOCK", "allow; reboot"),
            SavedState(ChangeKind.BUCKET, pkg, "", "99"), SavedState(ChangeKind.WIFI_SCAN, "wifi_scan", "", "enabled; reboot"),
        )
        for (b in bad) assertEquals("$b", R.string.preset_error_backup, error(Backup(1, listOf(good, b)).encode()))
        assertEquals(listOf(good), viaFile(Backup(1, listOf(good))).items)
        assertEquals(emptyList<Backup>(), Backup.decodeAll("zepsute"))
    }

    /** Ustawienie bez wartości to nie to samo co pusta wartość. */
    @Test
    fun missingValueSurvivesTheFile() {
        val unset = SavedState(ChangeKind.GLOBAL, "ble_scan_always_enabled", "", null)
        assertNull(viaFile(Backup(1, listOf(unset))).items.single().value)
        assertEquals(2, Backup.decodeAll(Backup.encodeAll(List(2) { Backup(it.toLong(), listOf(unset)) })).size)
    }

    @Test
    fun alreadyRestrictedAppIsRecognized() = runBlocking {
        val apps = controller()
        assertFalse(apps.read(pkg)!!.satisfies(RestrictionProfile.SAFE))
        apps.restrict(pkg, RestrictionProfile.SAFE)
        assertTrue(apps.read(pkg)!!.satisfies(RestrictionProfile.SAFE))
        assertFalse(apps.read(pkg)!!.satisfies(RestrictionProfile.STRONG))
        apps.restrict(pkg, RestrictionProfile.STRONG)
        assertTrue(apps.read(pkg)!!.satisfies(RestrictionProfile.STRONG))
    }
}
