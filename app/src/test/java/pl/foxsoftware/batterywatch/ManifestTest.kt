package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Obietnice z README: żadnego internetu i żadnych plików dostępnych bez zgody użytkownika. */
class ManifestTest {

    private val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))

    private fun elements(tag: String) = doc.getElementsByTagName(tag).let { n -> (0 until n.length).map { n.item(it) as Element } }

    @Test
    fun noNetworkPermission() {
        val permissions = elements("uses-permission").map { it.getAttribute("android:name") }
        assertTrue(permissions.isNotEmpty())
        for (p in listOf("INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE")) assertFalse(p, "android.permission.$p" in permissions)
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
