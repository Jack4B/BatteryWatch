package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.foxsoftware.batterywatch.data.diag.CrashHandler
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.data.diag.DiagLevel
import pl.foxsoftware.batterywatch.data.diag.DiagnosticsRecorder
import pl.foxsoftware.batterywatch.data.diag.Redactor
import pl.foxsoftware.batterywatch.data.diag.ReportBuilder
import pl.foxsoftware.batterywatch.data.diag.ReportInput
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

class DiagnosticsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val redactor = Redactor(listOf("Pixel Ani"))

    // --- dane osobowe ---

    @Test
    fun removesPersonalData() {
        val cases = mapOf(
            "sync for jan.kowalski+x@poczta.example.pl failed" to "jan.kowalski",
            "*sync*/com.example.contacts/com.example/Jan" to "Jan",
            "Account {name=Jan Kowalski, type=com.google}" to "Kowalski",
            "account_name=jkowalski" to "jkowalski",
            "SSID: \"Dom Kowalskich 5G\", BSSID: a4:b1:c2:d3:e4:f5" to "Kowalskich",
            "wifi_ssid=DomKowalskich" to "DomKowalskich",
            "BSSID a4:b1:c2:d3:e4:f5" to "a4:b1",
            "connect to 192.168.1.17:8080" to "192.168.1.17",
            "addr fe80::1c2d:3e4f:5a6b:7c8d%wlan0" to "1c2d",
            "addr 2001:0db8:85a3:0000:0000:8a2e:0370:7334" to "8a2e",
            "ro.serialno=R58N12ABCDE" to "R58N12ABCDE",
            "Serial number: R58N12ABCDE" to "R58N12ABCDE",
            "imei 356938035643809" to "356938035643809",
            "caller +48601234567" to "601234567",
            "device pixel ani offline" to "ani",
        )
        for ((text, secret) in cases) {
            val out = redactor.redact(text)
            assertFalse("\"$secret\" zostało w: $out", out.contains(secret, ignoreCase = true))
            assertTrue("widać, że coś usunięto: $out", '<' in out)
        }
    }

    @Test
    fun keepsTechnicalDetails() {
        for (text in listOf(
            "2026-12-27T10:05:50Z E batterystats: timeout after 20000 ms",
            "version 1.4.2 (9), Android 14 (SDK 34)",
            "Current stats at 2026-12-27-10-04-51 (-1m0s505ms) over +1m0s505ms:",
            "java.lang.IllegalStateException: x at pl.foxsoftware.batterywatch.data.ShellRunner.run(ShellRunner.kt:123)",
            "exit=255 Permission Denial: missing android.permission.DUMP",
            "u0a123 / 10:05:50.399 load 1.25 / 0.80 / 0.45",
            "android.hardware.graphics.composer@2.4-service.oplus: 7%",
            "android.hardware.power@1.0::IPower",
        )) assertEquals(text, redactor.redactAll(text))
    }

    @Test
    fun hidesInstalledAppsButKeepsSystemPackages() {
        val out = redactor.redactAll("u0a5 / com.secret.dating.app: com.tinder com.android.systemui android.os.Handler")
        assertEquals("u0a5 / <pkg>: <pkg> com.android.systemui android.os.Handler", out)
    }

    // --- dziennik ---

    /** Limit czasu, bo wzorzec na e-mail potrafił sprawdzać długi ciąg bez spacji ponad minutę. */
    @Test(timeout = 20_000)
    fun recorderNeverExceedsLimitAndKeepsTheNewest() {
        val dir = tmp.newFolder()
        val rec = DiagnosticsRecorder(dir, redactor, maxBytes = 10_000)
        repeat(1_000) { rec.record(DiagLevel.INFO, "t", "wpis $it " + "ż".repeat(20)) }
        val size = dir.listFiles()!!.sumOf { it.length() }
        assertTrue("$size bajtów", size in 4_000..10_000)
        val entries = rec.entries()
        assertTrue(entries.last().contains("wpis 999 "))
        assertTrue(entries.none { it.contains("wpis 0 ") })
        assertEquals("domyślny limit", 200 * 1024, DiagnosticsRecorder.MAX_BYTES)
        // Jeden ogromny wpis (np. stos wywołań) też się nie wymknie
        val small = DiagnosticsRecorder(tmp.newFolder(), redactor, maxBytes = 1_000)
        small.record(DiagLevel.ERROR, "t", "x".repeat(100_000))
        assertTrue(small.read().length <= 1_000)
    }

    @Test
    fun recorderRedactsBeforeWritingAndGroupsStackTraces() {
        val dir = tmp.newFolder()
        val rec = DiagnosticsRecorder(dir, redactor, clock = { 0 })
        rec.record(DiagLevel.INFO, "app", "start")
        rec.record(DiagLevel.ERROR, "shell", "mail jan@example.com\nat a\nat b")
        rec.record(DiagLevel.WARN, "parser", "power")
        assertFalse(File(dir, "events.log").readText().contains("jan@"))
        val problems = rec.recentProblems(10)
        assertEquals(2, problems.size)
        assertTrue(problems[0].startsWith("1970-01-01T00:00:00Z E shell: mail <email>") && problems[0].endsWith("at b"))
        rec.clear()
        assertEquals("", rec.read())
    }

    @Test
    fun recorderSurvivesUnwritableDirectory() {
        val file = tmp.newFile()
        val rec = DiagnosticsRecorder(File(file, "nie-katalog"), redactor)
        rec.record(DiagLevel.INFO, "t", "x")
        assertEquals("", rec.read())
    }

    @Test
    fun failedCommandIsRecordedWithoutArguments() {
        val rec = DiagnosticsRecorder(tmp.newFolder(), redactor)
        Diag.recorder = rec
        try {
            Diag.shell("cmd appops set com.secret.dating.app WAKE_LOCK ignore", 255, "Error: " + "e".repeat(5_000))
        } finally {
            Diag.recorder = null
        }
        val e = rec.recentProblems(1).single()
        assertTrue(e, "255" in e && "appops" in e)
        assertFalse(e, "com.secret" in e)
        assertTrue("stderr skrócony", e.length < 1_500)
    }

    @Test
    fun repeatedFailureDoesNotFloodTheLog() {
        val rec = DiagnosticsRecorder(tmp.newFolder(), redactor)
        Diag.recorder = rec
        try {
            repeat(150) { Diag.shell("dumpsys repeated", null, "Service unavailable") }
        } finally {
            Diag.recorder = null
        }
        val e = rec.entries()
        assertEquals("wystąpienia 1, 10 i 100", 3, e.size)
        assertTrue("(×100)" in e.last())
    }

    // --- awaria ---

    @Test
    fun crashIsSavedAndPassedOn() {
        val file = File(tmp.root, "d/crash.txt")
        var passed: Throwable? = null
        val e = IllegalStateException("konto jan@example.com", RuntimeException("przyczyna"))
        CrashHandler(file, redactor, "1.5.0", { _, x -> passed = x }) { 0 }.uncaughtException(Thread.currentThread(), e)
        val text = file.readText()
        assertTrue("BatteryWatch 1.5.0" in text && "IllegalStateException" in text && "przyczyna" in text)
        assertFalse("jan@" in text)
        assertEquals("Android też musi dostać wyjątek", e, passed)
    }

    // --- raport ---

    private val input = ReportInput(
        appVersion = "1.5.0 (10)", manufacturer = "Google", model = "Pixel 8", androidRelease = "14", sdk = 34, build = "UP1A", language = "pl",
        permissions = listOf("DUMP" to true, "BATTERY_STATS" to false), shizuku = "running, allowed", sources = listOf("batterystats" to "apps=12"),
        description = "Nie działa. Piszcie na jan@example.com", crash = "java.lang.X\n```\nat y", problems = listOf("E shell: x"),
        dumpHeads = listOf("alarm" to "u0a5:com.secret.dating.app 64 wakeups"),
    )

    /** Raport ma pasować do formularza na GitHubie: każde pole z szablonu ma w nim swój nagłówek. */
    @Test
    fun reportFollowsTheIssueForm() {
        val form = File("../.github/ISSUE_TEMPLATE/bug_report.yml").readText()
        val labels = Regex("""(?m)^\s+label: (.+)$""").findAll(form).map { it.groupValues[1].trim() }.toList()
        assertTrue(labels.size >= 5)
        val md = ReportBuilder.markdown(input, redactor)
        assertEquals(labels, Regex("(?m)^### (.+)$").findAll(md).map { it.groupValues[1] }.toList())
        assertTrue("1.5.0 (10)" in md && "Google Pixel 8" in md && "SDK 34" in md && "✓ DUMP" in md && "✗ BATTERY_STATS" in md)
        assertTrue("running, allowed" in md)
    }

    @Test
    fun reportIsAnonymousAndFencesHold() {
        val md = ReportBuilder.markdown(input, redactor)
        assertFalse("jan@" in md || "com.secret" in md)
        assertTrue("treść z ``` ma dłuższy płotek", "````\njava.lang.X" in md)
        val empty = ReportBuilder.markdown(input.copy(description = " ", crash = null, problems = emptyList(), dumpHeads = emptyList()), redactor)
        assertTrue("please describe" in empty && "none / brak" in empty)
        assertFalse("bez zgody nie ma zrzutów", "dumpsys" in empty)
    }

    @Test
    fun zipHoldsTheSameText() {
        val files = listOf("report.md" to "zażółć", "events.log" to "a\nb")
        val read = ZipInputStream(ByteArrayInputStream(ReportBuilder.zip(files))).use { z ->
            generateSequence { z.nextEntry }.map { it.name to String(z.readBytes()) }.toList()
        }
        assertEquals(files, read)
    }
}
