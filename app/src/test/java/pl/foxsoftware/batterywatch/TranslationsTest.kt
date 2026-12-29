package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.PowerComponent
import pl.foxsoftware.batterywatch.data.TimedEntry
import pl.foxsoftware.batterywatch.data.dumps.AlarmDump
import pl.foxsoftware.batterywatch.data.dumps.AlarmStats
import pl.foxsoftware.batterywatch.data.dumps.CrashingProcess
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdle
import pl.foxsoftware.batterywatch.data.dumps.JobDump
import pl.foxsoftware.batterywatch.data.dumps.JobStats
import pl.foxsoftware.batterywatch.data.dumps.LiveWakeLock
import pl.foxsoftware.batterywatch.data.dumps.PowerDump
import pl.foxsoftware.batterywatch.data.dumps.RunningService
import pl.foxsoftware.batterywatch.domain.BatteryAlert
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.DeepSignals
import pl.foxsoftware.batterywatch.domain.DrainSuspectsEngine
import pl.foxsoftware.batterywatch.ui.title
import pl.foxsoftware.batterywatch.ui.values
import pl.foxsoftware.batterywatch.domain.ChargeSummary
import pl.foxsoftware.batterywatch.domain.ChargingAnalyzer
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.NightSummary
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.message
import pl.foxsoftware.batterywatch.notify.message
import pl.foxsoftware.batterywatch.domain.resolve
import java.io.File
import java.time.LocalDate
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Sprawdza tłumaczenia bez Androida: każdy tekst z reguł diagnozy i analizy ładowania
 * formatuje się w obu językach, a pliki strings.xml mają te same klucze i argumenty.
 * Łapie np. %d z liczbą zmiennoprzecinkową, który na telefonie skończyłby się wyjątkiem.
 */
class TranslationsTest {

    private val languages = mapOf("en" to "values", "pl" to "values-pl")
    private val strings = languages.mapValues { (_, dir) -> load(File("src/main/res/$dir/strings.xml")) }
    private val names: Map<Int, String> = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val formatArg = Regex("""%(\d+\$)?[-#+0,(]*\d*(\.\d+)?[sdfxc]""")

    private fun load(f: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val e = nodes.item(i) as Element
            e.getAttribute("name") to e.textContent.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")
        }
    }

    private fun render(t: Txt, lang: String): String = t.resolve { id, args ->
        val text = strings.getValue(lang)[names.getValue(id)] ?: error("Brak ${names[id]} w $lang")
        if (args.isEmpty()) text else String.format(Locale.forLanguageTag(lang), text, *args)
    }

    private fun assertRenders(texts: List<Txt>) {
        assertTrue(texts.isNotEmpty())
        for (lang in languages.keys) for (t in texts) {
            val out = render(t, lang)
            assertFalse("$lang: niesformatowany argument w \"$out\"", out.contains(formatArg) || out.contains("%%"))
        }
    }

    @Test
    fun sameKeysAndArgumentsInAllLanguages() {
        val en = strings.getValue("en")
        for ((lang, map) in strings) {
            assertEquals("klucze w $lang", en.keys, map.keys)
            for ((k, v) in map) {
                assertEquals("argumenty $k w $lang", formatArg.findAll(en.getValue(k).replace("%%", "")).map { it.value }.sorted().toList(),
                    formatArg.findAll(v.replace("%%", "")).map { it.value }.sorted().toList())
            }
        }
    }

    @Test
    fun findingsRenderInAllLanguages() {
        val dump = javaClass.classLoader!!.getResource("batterystats_cph2609.txt")!!.readText()
        val report = BatteryStatsParser.parse(dump)
        val snapshot = DeviceSnapshot(
            screenOffTimeoutMs = 1_800_000, autoBrightness = false, wifiScanAlways = true,
            bleScanAlways = true, screenOffGestures = true, levelPct = 45, chargeCounterUah = 1_912_000,
        )
        val findings = FindingsEngine.evaluate(report, snapshot, { "App $it" }, { "com.example.gesture" }, { "com.example.app" })
        assertTrue("za mało ustaleń do sprawdzenia", findings.size >= 10)
        assertRenders(findings.flatMap { f -> listOf(f.title, f.detail) + f.actions.map { it.label } })
    }

    /** Bez skrótu do gestów ustalenie o latarce nie ma przycisku, tylko ścieżkę w menu danego producenta. */
    @Test
    fun flashlightWithoutShortcutPointsToVendorMenu() {
        val report = BatteryStatsParser.parse(javaClass.classLoader!!.getResource("batterystats_cph2609.txt")!!.readText())
        val expected = mapOf(
            "samsung" to "Ruchy i gesty", "motorola" to "Moto", "Google" to "System → Gesty",
            "Xiaomi" to "Skróty gestów", "Fairphone" to "wyszukiwarce Ustawień", null to "wyszukiwarce Ustawień",
        )
        for ((manufacturer, fragment) in expected) {
            val f = FindingsEngine.evaluate(report, DeviceSnapshot(manufacturer = manufacturer), { "App $it" }, { "com.example.app" })
                .first { it.id == "flashlight_screen_off" }
            assertTrue("$manufacturer: przycisk bez skrótu", f.actions.isEmpty())
            val pl = render(f.detail, "pl")
            assertTrue("$manufacturer: \"$pl\"", pl.contains(fragment))
        }
        // Ze skrótem: przycisk zamiast tekstu o menu
        val shortcut = FixAction.OpenSettings("android.intent.action.MAIN", Txt.Raw("Gesty Moto"), component = "com.motorola.actions/.Main")
        val f = FindingsEngine.evaluate(report, DeviceSnapshot(gesturesShortcut = shortcut, manufacturer = "motorola"), { "App $it" }, { "com.example.app" })
            .first { it.id == "flashlight_screen_off" }
        assertEquals(listOf(shortcut), f.actions)
        assertFalse(render(f.detail, "pl").contains("siekania"))
    }

    /** Ścieżki, których nie uruchamia zrzut z CPH2609: dane komórkowe w tle, Wi-Fi w jądrze, zużycie bez winnych aplikacji. */
    @Test
    fun extraFindingsRenderInAllLanguages() {
        val report = BatteryStatsParser.parse(javaClass.classLoader!!.getResource("batterystats_cph2609.txt")!!.readText())
        val app = AppUsage(
            uid = 10999, uidLabel = "u0a999", totalMah = 30.0, onBatteryScreenOnMah = 0.0, onBatteryScreenOffMah = 30.0,
            chargingMah = 0.0, screenOffComponents = mapOf("mobile_radio" to PowerComponent(25.0, null)),
            mobileRxBytes = 50L * 1024 * 1024,
        )
        val withData = report.copy(
            apps = report.apps + app,
            wakeupReasons = report.wakeupReasons + TimedEntry(null, "wlan_rx_wake", 1_800_000, 400),
        )
        val noApps = report.copy(apps = emptyList(), globalPower = emptyMap())
        val weakSignal = report.copy(cellPoorSignalPct = 35.0, signalScanningMs = 2 * 3_600_000L)
        val scanning = report.copy(bluetoothScanMs = report.timeOnBatteryMs, connectivityChanges = 5_000)
        val findings = listOf(withData, noApps, weakSignal, scanning).flatMap {
            FindingsEngine.evaluate(it, DeviceSnapshot(activeSims = 2), { "App $it" }, { "com.example.app" }, { "com.example.app" })
        } + FindingsEngine.evaluate(withData, DeviceSnapshot(), { "App $it" }, { "com.example.app" }, leaveAlone = { true })
        val ids = findings.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf("mobile_data_10999", "wake_wifi", "screen_off_drain", "weak_signal", "bt_scan", "connectivity")))
        assertRenders(findings.flatMap { f -> listOf(f.title, f.detail) + f.actions.map { it.label } })
    }

    @Test
    fun chargingNotesRenderInAllLanguages() {
        val hot = summary(maxTempC = 46.0)
        val warm = summary(maxTempC = 42.0, mahFromCounter = false)
        val notes = ChargingAnalyzer.notes(hot, 33.0, 5500, wired = true) + ChargingAnalyzer.notes(warm, null, 5500, wired = true)
        val ids = notes.map { it.id }.toSet()
        assertEquals(setOf("temp_high", "temp_warm", "throttled", "at_full", "screen_use", "slow", "paused", "capacity"), ids)
        assertRenders(notes.flatMap { listOf(it.title, it.detail) })
    }

    private fun summary(maxTempC: Double, mahFromCounter: Boolean = true) = ChargeSummary(
        durationMs = 7_200_000, startLevel = 20, endLevel = 100, pctPerHour = 40.0, mahAdded = 4400.0,
        mahFromCounter = mahFromCounter, estimatedCapacityMah = 5200, avgCurrentMa = 1500, peakCurrentMa = 2000,
        avgPowerW = 6.0, peakPowerW = 8.0, maxTempC = maxTempC, avgTempC = 36.0, minutesAbove40C = 12.0,
        minutesAtFull = 90.0, minutesPaused = 15.0, throttledMinutes = 5.0, screenOnFraction = 0.5,
        avgMaScreenOn = 800, avgMaScreenOff = 1800, timeTo80Ms = 3_600_000, etaFullMs = null,
    )

    /** Każdy powód i każda wartość z oceny podejrzanych: z pełnym zestawem danych pojawiają się prawie wszystkie. */
    @Test
    fun suspectsRenderInAllLanguages() {
        val hour = 3_600_000L
        val report = BatteryStatsParser.parse(javaClass.classLoader!!.getResource("batterystats_cph2609.txt")!!.readText())
        val uid = report.apps.maxBy { it.onBatteryScreenOffMah }.uid
        val pkg = "com.example.x"
        for (heldMs in listOf(hour, null)) for (doze in listOf(setOf(pkg), emptySet())) {
            val s = DrainSuspectsEngine.score(
                uid, pkg, report.copy(partialWakelocks = listOf(TimedEntry("u0a${uid - 10000}", "w", 3 * hour, 5))),
                DeepSignals(
                    power = PowerDump(null, listOf(LiveWakeLock("PARTIAL_WAKE_LOCK", "t", uid, null, heldMs, true))),
                    idle = DeviceIdle(null, null, emptySet(), doze),
                    alarms = AlarmDump(hour, listOf(AlarmStats(pkg, uid, 100, 0, null))),
                    jobs = JobDump(hour, listOf(JobStats(pkg, uid, 100, mapOf("timeout" to 5), 9))),
                    services = listOf(RunningService(pkg, ".S", uid / 100_000, true, true, 2 * hour, 9, 0)),
                    crashes = listOf(CrashingProcess(pkg, uid, 5, true)),
                ),
                { "X" }, { null }, 5000,
            )
            assertTrue(s.reasons.size >= 8)
            assertRenders(s.reasons + s.metrics.mapNotNull { it.value })
        }
    }

    @Test
    fun alertsRenderInAllLanguages() {
        val night = NightSummary(LocalDate.of(2026, 12, 27), 6.4, 7.0, 3, false)
        val change = Change(1, ChangeKind.SYSTEM, "screen_off_timeout", "", "60000", "30000", 1)
        val alerts = listOf(
            BatteryAlert.FastDrain(3.5), BatteryAlert.Hot(46.0), BatteryAlert.WontLastNight(20, 4), BatteryAlert.WontLastNight(8, 0),
            BatteryAlert.SettingChanged(listOf(change)), BatteryAlert.Night(night, null), BatteryAlert.Night(night, 1.4),
        )
        assertRenders((alerts.map { it.message(listOf("Życie", "Mapy")) } + summary(maxTempC = 41.0).message()).flatMap { it.toList() })
        assertEquals("Ostatnia noc: −6% w 7h 0min", render(alerts[5].message().first, "pl"))
        assertEquals("Bez winnych zostaje sama wskazówka", "Dotknij, aby zobaczyć diagnozę.", render(alerts[0].message().second, "pl"))
    }

    @Test
    fun changesRenderInAllLanguages() {
        val changes = listOf(
            Change(1, ChangeKind.APP_OP, "com.a", "WAKE_LOCK", "default", "ignore", 1), Change(2, ChangeKind.BUCKET, "com.a", "", "10", "40", 1),
            Change(3, ChangeKind.DOZE, "com.a", "", Change.LISTED, Change.NOT_LISTED, 1), Change(4, ChangeKind.WIFI_SCAN, "wifi_scan", "", "enabled", "disabled", 1),
            Change(5, ChangeKind.GLOBAL, "ble_scan_always_enabled", "", null, "0", 1), Change(6, ChangeKind.SYSTEM, "screen_off_timeout", "", "600000", "", 1),
            Change(7, ChangeKind.NET, "com.a", "", "unrestricted", "blocked", 1), Change(8, ChangeKind.SECURE, "doze_always_on", "", "1", "0", 1),
            Change(9, ChangeKind.GLOBAL, "low_power_trigger_level", "", null, "20", 1), Change(10, ChangeKind.GLOBAL, "low_power_trigger_level", "", "20", "0", 1),
        )
        assertRenders(changes.flatMap { listOf(it.title(), it.values()) })
        assertEquals("Blokowanie snu telefonu", render(changes[0].title(), "pl"))
        assertEquals("dozwolone → zablokowane", render(changes[0].values(), "pl"))
    }

    /** Polski ma formy „few” i „many”; bez nich Android wziąłby „other” i powstałoby „2 aplikacji”. */
    @Test
    fun pluralsHaveFormsRequiredByTheLanguage() {
        fun plurals(dir: String) = Regex("(?s)<plurals name=\"(\\w+)\">(.*?)</plurals>").findAll(File("src/main/res/$dir/strings.xml").readText())
            .associate { m -> m.groupValues[1] to Regex("quantity=\"(\\w+)\"").findAll(m.groupValues[2]).map { it.groupValues[1] }.toSet() }
        val en = plurals("values")
        val pl = plurals("values-pl")
        assertTrue(en.isNotEmpty())
        assertEquals(en.keys, pl.keys)
        for ((k, forms) in en) assertTrue(k, forms.containsAll(setOf("one", "other")))
        for ((k, forms) in pl) assertTrue(k, forms.containsAll(setOf("one", "few", "many", "other")))
    }
}
