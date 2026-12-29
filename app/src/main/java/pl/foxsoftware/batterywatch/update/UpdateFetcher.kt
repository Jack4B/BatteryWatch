package pl.foxsoftware.batterywatch.update

import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.system.exitProcess

/**
 * Jedyne miejsce w projekcie, które łączy się z siecią. Nie działa w procesie aplikacji (ta nie ma uprawnienia
 * INTERNET), tylko jako osobny proces uid shell uruchomiony przez Shizuku:
 * `CLASSPATH=base.apk app_process /system/bin pl.foxsoftware.batterywatch.update.UpdateFetcher <url> <limit>`.
 *
 * Pobiera plik z GitHuba i wypisuje go na stdout. Nie wysyła niczego poza zwykłym zapytaniem GET.
 */
object UpdateFetcher {

    const val EXIT_NOT_FOUND = 4
    private const val MAX_REDIRECTS = 5

    @JvmStatic
    fun main(args: Array<String>) {
        val code = try {
            FileOutputStream(FileDescriptor.out).use { fetch(args[0], args[1].toLong(), it) }
        } catch (e: Exception) {
            System.err.println(e.toString())
            1
        }
        exitProcess(code)
    }

    /** Tylko HTTPS i tylko GitHub, także po przekierowaniu. */
    fun allowed(url: URL): Boolean = url.protocol == "https" && url.userInfo == null && (url.port == -1 || url.port == 443) &&
        (url.host == "api.github.com" || url.host == "github.com" || url.host.endsWith(".githubusercontent.com"))

    private fun fetch(address: String, limit: Long, out: OutputStream): Int {
        var url = URL(address)
        repeat(MAX_REDIRECTS) {
            if (!allowed(url)) throw IOException("Address not allowed: ${url.host}")
            val c = url.openConnection() as HttpURLConnection
            try {
                // Przekierowania obsługujemy sami, żeby sprawdzić każdy adres
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "BatteryWatch")
                when (val status = c.responseCode) {
                    200 -> {
                        copy(c.inputStream, out, limit)
                        return 0
                    }
                    301, 302, 303, 307, 308 -> url = URL(url, c.getHeaderField("Location") ?: throw IOException("Redirect without address"))
                    404 -> return EXIT_NOT_FOUND
                    else -> throw IOException("HTTP $status")
                }
            } finally {
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    fun copy(input: InputStream, out: OutputStream, limit: Long) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw IOException("File larger than $limit bytes")
            out.write(buf, 0, n)
        }
        out.flush()
    }
}
