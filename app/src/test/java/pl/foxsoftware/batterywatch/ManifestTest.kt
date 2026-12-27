package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Obietnice z README: aplikacja bez dostępu do internetu i żadnych plików dostępnych bez zgody użytkownika. */
class ManifestTest {

    private val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))

    private fun elements(tag: String) = doc.getElementsByTagName(tag).let { n -> (0 until n.length).map { n.item(it) as Element } }

    @Test
    fun noNetworkPermission() {
        val permissions = elements("uses-permission").map { it.getAttribute("android:name") }
        assertTrue(permissions.isNotEmpty())
        // ACCESS_NETWORK_STATE jest potrzebne aktualizacji: mówi tylko, czy łącze ma limit danych, i nie pozwala się łączyć
        for (p in listOf("INTERNET", "ACCESS_WIFI_STATE")) assertFalse(p, "android.permission.$p" in permissions)
    }

    /** Sieć jest tylko w procesie aktualizacji, który uruchamia Shizuku; reszta kodu nie ma się czym łączyć. */
    @Test
    fun networkCodeLivesOnlyInUpdateFetcher() {
        val network = Regex("""java\.net\.|javax\.net\.|okhttp3|\bio\.ktor|\bSocket\(|DownloadManager|WebView""")
        val files = File("src/main/java").walk().filter { it.extension == "kt" && network.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(listOf("UpdateFetcher.kt"), files)
    }

    @Test
    fun sharedFilesAreLimitedToReports() {
        val provider = elements("provider").single { it.getAttribute("android:name").endsWith("FileProvider") }
        assertEquals("false", provider.getAttribute("android:exported"))
        assertEquals("true", provider.getAttribute("android:grantUriPermissions"))
        val paths = File("src/main/res/xml/file_paths.xml").readText()
        assertEquals(1, Regex("""path="""").findAll(paths).count())
        assertTrue("""path="reports/"""" in paths)
    }
}
