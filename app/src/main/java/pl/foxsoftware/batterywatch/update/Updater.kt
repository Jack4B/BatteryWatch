package pl.foxsoftware.batterywatch.update

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.os.Process
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.charging.ChargingMonitorService
import pl.foxsoftware.batterywatch.data.ShizukuShell
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.StatusRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

/** Ustawienia i wynik ostatniego sprawdzenia. */
class UpdatePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    /** 0 = jeszcze nie sprawdzano. */
    var checkedAt: Long
        get() = prefs.getLong("checked_at", 0)
        set(v) = prefs.edit().putLong("checked_at", v).apply()

    /** Wersja, której nie dało się zainstalować: w tle nie pobieramy jej drugi raz. */
    var failedVersion: String?
        get() = prefs.getString("failed_version", null)
        set(v) = prefs.edit().putString("failed_version", v).apply()

    /** Wersja sprzed aktualizacji. commit(), bo instalacja zaraz zabije ten proces. */
    var updatingFrom: String?
        get() = prefs.getString("updating_from", null)
        set(v) {
            prefs.edit().putString("updating_from", v).commit()
        }
}

enum class UpdatePhase { IDLE, CHECKING, INSTALLING }

data class UpdateState(
    val enabled: Boolean,
    val current: String,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val checkedAt: Long = 0,
    /** Nowsza wersja gotowa do zainstalowania. */
    val available: Release? = null,
    val error: Txt? = null,
)

/** Błąd z komunikatem dla użytkownika. */
private class UpdateException(val text: Txt, detail: String, val badFile: Boolean = false) : Exception(detail)

/**
 * Aktualizacje z GitHub Releases, tylko przez Shizuku: pobiera [UpdateFetcher] (osobny proces uid shell),
 * a instaluje `pm install`. Plik trafia do prywatnego katalogu aplikacji i stamtąd, już sprawdzony, na wejście pm,
 * więc żadna inna aplikacja nie może go podmienić po drodze. Zgodność podpisu z zainstalowaną wersją wymusza system.
 */
class Updater(private val context: Context, private val status: StatusRepository) {

    private val prefs = UpdatePrefs(context)
    private val mutex = Mutex()
    private val current: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
    private val dir = File(context.cacheDir, "update")

    private val _state = MutableStateFlow(UpdateState(prefs.enabled, current, checkedAt = prefs.checkedAt))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.enabled = on
        _state.update { it.copy(enabled = on) }
        UpdateWorker.schedule(context, on)
    }

    /** Przycisk „Sprawdź teraz”. */
    suspend fun check() = guarded(UpdatePhase.CHECKING) { findNewer() }

    /** Przycisk „Zainstaluj”: ponawia także wersję, która wcześniej się nie udała. */
    suspend fun install() {
        val release = _state.value.available ?: return
        guarded(UpdatePhase.INSTALLING) { downloadAndInstall(release) }
    }

    /** Wywoływane przez [UpdateWorker]. Nic nie robi bez zgody użytkownika i działającego Shizuku. */
    suspend fun runInBackground() {
        if (!prefs.enabled) return
        // Po starcie procesu w tle Shizuku zgłasza się chwilę później
        withTimeoutOrNull(SHIZUKU_WAIT_MS) { status.status.first { it.shizuku.granted } } ?: return
        check()
        val release = _state.value.available ?: return
        val reason = when {
            release.version.toString() == prefs.failedVersion -> "failed before"
            context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 -> "debug build"
            context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered -> "metered network"
            // Instalacja zamyka aplikację: nie w trakcie używania ani pomiaru ładowania
            ChargingMonitorService.activeSession.value != null -> "charging monitor active"
            onScreen() -> "app in use"
            else -> null
        }
        if (reason == null) install() else Diag.event("update", "${release.version} postponed: $reason")
    }

    private fun onScreen() = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        .importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    /** Po aktualizacji: numer poprzedniej wersji, jeśli to my ją zainstalowaliśmy. Sprząta pobrany plik. */
    fun finishUpdate(): Pair<String, String>? {
        dir.deleteRecursively()
        val from = prefs.updatingFrom ?: return null
        prefs.updatingFrom = null
        if (from == current) return null
        prefs.failedVersion = null
        Diag.event("update", "$from -> $current")
        return from to current
    }

    private suspend fun guarded(phase: UpdatePhase, block: suspend () -> Unit) {
        // Drugie dotknięcie w trakcie pracy niczego nie zmienia
        if (!mutex.tryLock()) return
        try {
            _state.update { it.copy(phase = phase, error = null) }
            withContext(Dispatchers.IO) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpdateException) {
            Diag.warn("update", e.message.orEmpty())
            _state.update { it.copy(error = e.text) }
        } catch (e: IOException) {
            // Zerwane Shizuku albo brak miejsca: to nie błąd programu, więc bez śladu stosu
            Diag.warn("update", e.toString())
            _state.update { it.copy(error = txt(R.string.update_fail_network)) }
        } catch (e: Exception) {
            Diag.error("update", e)
            _state.update { it.copy(error = txt(R.string.update_fail_network)) }
        } finally {
            _state.update { it.copy(phase = UpdatePhase.IDLE) }
            mutex.unlock()
        }
    }

    private suspend fun findNewer() {
        // 404 = nie ma jeszcze żadnego wydania
        val json = fetch(ReleaseParser.LATEST_URL, JSON_LIMIT, CHECK_TIMEOUT_MS)
        val release = json?.let(ReleaseParser::parse)
        val mine = Version.parse(current)
        val newer = release?.takeIf { mine != null && it.version > mine }
        val now = System.currentTimeMillis()
        prefs.checkedAt = now
        _state.update { it.copy(checkedAt = now, available = newer) }
        Diag.event("update", "latest=${release?.version} current=$current")
    }

    private suspend fun downloadAndInstall(release: Release) {
        val version = release.version.toString()
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("Cannot create ${dir.name}")
        val apk = File(dir, "update.apk")
        try {
            val expected = fetch(release.sha256Url, TEXT_LIMIT, CHECK_TIMEOUT_MS)?.let(ReleaseParser::sha256)
            val found = apk.outputStream().use { run(fetchCommand(release.apkUrl, APK_LIMIT), DOWNLOAD_TIMEOUT_MS, output = it) }
            if (found != 0) throw UpdateException(txt(R.string.update_fail_network), "download exit=$found")
            verify(apk, expected, version)
            prefs.updatingFrom = current
            // Od tej chwili system może zamknąć aplikację w dowolnym momencie; dalszy ciąg jest w UpdatedReceiver
            val out = ByteArrayOutputStream()
            val user = Process.myUid() / 100_000
            val code = run("pm install -r --user $user -i ${context.packageName} -S ${apk.length()}", INSTALL_TIMEOUT_MS, apk, out)
            val answer = out.toString().trim()
            if (code != 0 || !answer.startsWith("Success")) {
                throw UpdateException(txt(R.string.update_fail_install, answer.take(200)), "pm exit=$code $answer", badFile = true)
            }
        } catch (e: Exception) {
            // Anulowane zadanie nie znaczy, że plik jest zły, a błąd sieci minie; zapamiętujemy tylko odrzucony plik
            if (e is UpdateException && e.badFile) prefs.failedVersion = version
            prefs.updatingFrom = null
            throw e
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun verify(apk: File, expectedSha: String?, version: String) {
        val bad = { why: String -> UpdateException(txt(R.string.update_fail_file), why, badFile = true) }
        if (expectedSha == null || sha256(apk) != expectedSha) throw bad("checksum mismatch")
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(apk.path, 0) ?: throw bad("not an APK")
        // pm zainstalowałby także obcy pakiet, a podpis porównuje tylko przy tej samej nazwie
        if (info.packageName != context.packageName) throw bad("wrong package ${info.packageName}")
        if (info.versionName != version) throw bad("wrong version ${info.versionName}")
        if (info.longVersionCode <= pm.getPackageInfo(context.packageName, 0).longVersionCode) throw bad("version code not newer")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** @return null przy 404. */
    private suspend fun fetch(url: String, limit: Long, timeoutMs: Long): String? {
        val out = ByteArrayOutputStream()
        return when (val code = run(fetchCommand(url, limit), timeoutMs, output = out)) {
            0 -> out.toString()
            UpdateFetcher.EXIT_NOT_FOUND -> null
            else -> throw UpdateException(txt(R.string.update_fail_network), "fetch exit=$code")
        }
    }

    private fun fetchCommand(url: String, limit: Long) =
        "CLASSPATH=" + "'" + context.applicationInfo.sourceDir + "'" +
            " exec app_process /system/bin ${UpdateFetcher::class.java.name} '$url' $limit"

    private suspend fun run(command: String, timeoutMs: Long, input: File? = null, output: OutputStream): Int {
        val r = ShizukuShell.capture(command, timeoutMs, input, output)
        if (r.exitCode != 0 && r.exitCode != UpdateFetcher.EXIT_NOT_FOUND) Diag.shell(command, r.exitCode, r.stderr)
        return r.exitCode
    }

    private companion object {
        const val SHIZUKU_WAIT_MS = 20_000L
        const val CHECK_TIMEOUT_MS = 60_000L
        const val DOWNLOAD_TIMEOUT_MS = 5 * 60_000L
        const val INSTALL_TIMEOUT_MS = 2 * 60_000L
        const val JSON_LIMIT = 1024 * 1024L
        const val TEXT_LIMIT = 4 * 1024L
        const val APK_LIMIT = 50 * 1024 * 1024L
    }
}
