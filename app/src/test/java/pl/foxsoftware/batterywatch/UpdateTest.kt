package pl.foxsoftware.batterywatch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.foxsoftware.batterywatch.data.ProcessOutput
import pl.foxsoftware.batterywatch.update.ReleaseParser
import pl.foxsoftware.batterywatch.update.UpdateFetcher
import pl.foxsoftware.batterywatch.update.Version
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import kotlin.random.Random

class UpdateTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun json(tag: String, vararg assets: String, extra: String = "") =
        """{"tag_name":"$tag","draft":false,"prerelease":false$extra,"assets":[${assets.joinToString { """{"name":"$it","browser_download_url":"https://evil.example/x"}""" }}]}"""

    @Test
    fun versionsCompareByNumberNotText() {
        assertTrue(Version.parse("1.10.0")!! > Version.parse("1.9.9")!!)
        assertTrue(Version.parse("v2.0.0")!! > Version.parse("1.99.99")!!)
        assertEquals(0, Version.parse("v1.5.0")!!.compareTo(Version.parse("1.5.0")!!))
        for (bad in listOf("", "1.5", "1.5.0-beta", "1.5.0.1", "99999999999.0.0", "x1.5.0")) assertNull(bad, Version.parse(bad))
    }

    /** Adres budujemy sami: odpowiedź nie może skierować pobierania gdzie indziej. */
    @Test
    fun releaseUrlsPointToOurRepository() {
        val r = ReleaseParser.parse(json("v1.6.0", "BatteryWatch-1.6.0.apk", "BatteryWatch-1.6.0.apk.sha256"))!!
        assertEquals("https://github.com/Jack4B/BatteryWatch/releases/download/v1.6.0/BatteryWatch-1.6.0.apk", r.apkUrl)
        assertEquals(r.apkUrl + ".sha256", r.sha256Url)
        assertTrue(UpdateFetcher.allowed(URL(r.apkUrl)) && UpdateFetcher.allowed(URL(ReleaseParser.LATEST_URL)))
    }

    @Test
    fun incompleteOrUnofficialReleaseIsIgnored() {
        assertNull("brak sumy", ReleaseParser.parse(json("v1.6.0", "BatteryWatch-1.6.0.apk")))
        assertNull("inna wersja pliku", ReleaseParser.parse(json("v1.6.0", "BatteryWatch-1.5.0.apk", "BatteryWatch-1.5.0.apk.sha256")))
        val files = arrayOf("BatteryWatch-1.6.0.apk", "BatteryWatch-1.6.0.apk.sha256")
        assertNull("tag z poleceniem", ReleaseParser.parse(json("v1.6.0';reboot;'", *files)))
        assertNull("wersja próbna", ReleaseParser.parse(json("v1.6.0", *files).replace("\"prerelease\":false", "\"prerelease\":true")))
        for (bad in listOf("", "[]", "{}", "<html>", """{"tag_name":"v1.6.0","assets":null}""")) assertNull(bad, ReleaseParser.parse(bad))
    }

    @Test
    fun checksumFile() {
        val sum = "A".repeat(32) + "0".repeat(32)
        assertEquals(sum.lowercase(), ReleaseParser.sha256("$sum  BatteryWatch-1.6.0.apk\n"))
        assertNull(ReleaseParser.sha256("Not Found"))
        assertNull(ReleaseParser.sha256("a".repeat(65)))
    }

    @Test
    fun onlyGithubOverHttps() {
        assertTrue(UpdateFetcher.allowed(URL("https://release-assets.githubusercontent.com/a?b=c")))
        for (bad in listOf(
            "http://github.com/a", "https://github.com.evil.example/a", "https://evilgithubusercontent.com/a", "https://github.com@evil.example/a",
            "https://user@github.com/a", "https://github.com:8443/a", "file:///etc/hosts",
        )) assertFalse(bad, UpdateFetcher.allowed(URL(bad)))
    }

    @Test
    fun downloadStopsAtLimit() {
        val data = Random(1).nextBytes(200_000)
        val out = ByteArrayOutputStream()
        UpdateFetcher.copy(ByteArrayInputStream(data), out, 200_000)
        assertArrayEquals(data, out.toByteArray())
        try {
            UpdateFetcher.copy(ByteArrayInputStream(data), ByteArrayOutputStream(), 199_999)
            throw AssertionError("limit nie zadziałał")
        } catch (_: IOException) {
        }
    }

    /** Bajty APK nie mogą przejść przez dekodowanie tekstu, w żadną stronę. */
    @Test(timeout = 20_000)
    fun binaryDataGoesThroughProcessUnchanged() {
        val f = tmp.newFile().apply { writeBytes(Random(2).nextBytes(1_500_000)) }
        val out = ByteArrayOutputStream()
        val r = ProcessOutput.collect(ProcessBuilder("sh", "-c", "cat; echo done >&2").start(), input = f, output = out)
        assertEquals(0, r.exitCode)
        assertEquals("done\n", r.stderr)
        assertArrayEquals(f.readBytes(), out.toByteArray())
    }

    /** pm potrafi odrzucić plik, zanim go przeczyta: zerwany zapis to nie awaria. */
    @Test(timeout = 20_000)
    fun processThatIgnoresInputStillReturnsItsAnswer() {
        val f = tmp.newFile().apply { writeBytes(ByteArray(1_500_000)) }
        val r = ProcessOutput.collect(ProcessBuilder("sh", "-c", "echo Failure; exit 1").start(), input = f)
        assertEquals(1, r.exitCode)
        assertEquals("Failure\n", r.stdout)
    }
}
