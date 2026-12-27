package pl.foxsoftware.batterywatch.data

import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import pl.foxsoftware.batterywatch.data.diag.Diag
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.lang.reflect.InvocationTargetException

/** [permission]: nazwa brakującego uprawnienia (np. DUMP); komunikat dla użytkownika buduje UI. */
class PermissionDeniedException(val permission: String) : Exception("Permission denied: $permission")

/**
 * Usługa niedostępna dla procesu aplikacji. SELinux pozwala zwykłym aplikacjom znaleźć tylko usługi
 * typu app_api_service (np. batterystats); cpuinfo jest system_api_service, więc DUMP tu nie pomaga.
 */
class ServiceUnavailableException(val service: String) : Exception("Service unavailable: $service")

/** Wynik polecenia powłoki. [lost]: polecenie nie skończyło się normalnie, więc nie wiadomo, czy zadziałało. */
data class ShellResult(val exitCode: Int, val output: String, val lost: Boolean = false) {
    val ok get() = exitCode == 0 && !lost
}

/** Powłoka z prawami uid shell. Interfejs, żeby logikę zmian i cofania testować bez Androida. */
interface CommandShell {
    fun available(): Boolean

    /** Nie rzuca przy błędach powłoki ani utracie Shizuku: wtedy [ShellResult.ok] = false. */
    suspend fun run(command: String): ShellResult
}

/** Nazwy pakietów trafiają do poleceń powłoki, więc przyjmujemy tylko to, na co pozwala Android. */
object PackageNames {
    private val valid = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)*""")
    fun isValid(pkg: String) = pkg.length <= 255 && valid.matches(pkg)
}

/**
 * Uruchamia polecenia jako proces aplikacji (dumpsys działa dzięki nadanemu przez adb uprawnieniu DUMP).
 * Bez DUMP, gdy działa Shizuku z naszą zgodą, ten sam dumpsys idzie przez Shizuku jako uid shell,
 * który ma DUMP zawsze. Dzięki temu Diagnoza działa bez komputera (Shizuku przez Debugowanie bezprzewodowe).
 */
object ShellRunner {

    suspend fun dumpsys(vararg args: String): String {
        val service = args.firstOrNull() ?: "?"
        return try {
            checked(exec(listOf("dumpsys", *args)), service)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val viaShizuku = viaShizuku(args, service)
            if (viaShizuku == null) Diag.shell("dumpsys ${args.joinToString(" ")}", null, e.toString())
            viaShizuku ?: throw e
        }
    }

    /** null, gdy Shizuku niedostępne albo i tak odmówiło: wtedy zgłaszamy pierwotny błąd. */
    private suspend fun viaShizuku(args: Array<out String>, service: String): String? {
        if (!ShizukuShell.hasPermission()) return null
        return try {
            val r = ShizukuShell.capture(shellCommand("dumpsys", *args))
            checked(r.stdout, service).takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.shell("shizuku: dumpsys ${args.joinToString(" ")}", null, e.toString())
            null
        }
    }

    /**
     * Rzuca, gdy wyjście to odmowa dostępu albo brak usługi. Komunikat bywa poprzedzony pustą linią
     * lub nagłówkiem dumpsys, więc sprawdzamy kilka pierwszych linii.
     */
    fun checked(out: String, service: String): String {
        val head = out.lineSequence().take(5).map { it.trimStart() }.toList()
        if (head.any { it.startsWith("Permission Denial") }) {
            val missing = Regex("""android\.permission\.(\w+)""").find(out)?.groupValues?.get(1) ?: "?"
            throw PermissionDeniedException(missing)
        }
        if (head.any { it.startsWith("Can't find service") }) throw ServiceUnavailableException(service)
        return out
    }

    /** Argumenty w pojedynczych cudzysłowach, żeby powłoka (sh -c w Shizuku) niczego nie interpretowała. */
    fun shellCommand(vararg parts: String): String =
        parts.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }

    private suspend fun exec(cmd: List<String>): String = runInterruptible(Dispatchers.IO) {
        ProcessOutput.collect(ProcessBuilder(cmd).redirectErrorStream(true).start()).stdout
    }
}

/**
 * Polecenia z uprawnieniami powłoki (uid shell) przez Shizuku.
 * Shizuku jest opcjonalne; bez niego akcje mają ścieżkę zastępczą (otwarcie ustawień).
 */
object ShizukuShell : CommandShell {

    const val REQUEST_CODE = 4242

    fun isRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = isRunning() && try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    override fun available() = hasPermission()

    /** @return false, gdy Shizuku nie działa albo odrzuciło prośbę (np. zbyt stara wersja). */
    fun requestPermission(): Boolean = isRunning() && try {
        Shizuku.requestPermission(REQUEST_CODE)
        true
    } catch (e: Exception) {
        Diag.error("shizuku.requestPermission", e)
        false
    }

    override suspend fun run(command: String): ShellResult = try {
        val r = capture(command)
        val result = ShellResult(r.exitCode, (r.stdout + r.stderr).trim())
        if (!result.ok) Diag.shell(command, r.exitCode, r.stderr.ifBlank { r.stdout })
        result
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Shizuku zatrzymane w trakcie, odebrana zgoda albo limit czasu: to błąd akcji, a nie powód do crasha
        Diag.shell(command, null, e.toString())
        ShellResult(-1, e.message ?: e.javaClass.simpleName, lost = true)
    }

    /**
     * Jak [run], ale stdout osobno i bez przycinania: do parsowania dużych wyjść (dumpsys batterystats).
     * Shizuku API 13 ukrywa newProcess; to jest najprostsza droga bez pisania UserService.
     */
    suspend fun capture(
        command: String, timeoutMs: Long = ProcessOutput.DEFAULT_TIMEOUT_MS, input: File? = null, output: OutputStream? = null,
    ): ProcessOutput.Collected = runInterruptible(Dispatchers.IO) {
        if (!hasPermission()) throw IOException("Shizuku is not running or has no permission")
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
        )
        m.isAccessible = true
        val p = try {
            m.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        } catch (e: InvocationTargetException) {
            throw IOException("Shizuku refused the command", e.targetException)
        }
        ProcessOutput.collect(p, timeoutMs, input, output)
    }
}
