package pl.foxsoftware.batterywatch.state

import android.content.Context
import android.os.Process
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.data.DeviceReader
import pl.foxsoftware.batterywatch.data.PermissionSetup
import pl.foxsoftware.batterywatch.data.PermissionStatus
import pl.foxsoftware.batterywatch.data.RestrictedAppsParser
import pl.foxsoftware.batterywatch.data.ShellRunner
import pl.foxsoftware.batterywatch.data.ShizukuShell
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import rikka.shizuku.Shizuku

data class ShizukuState(val running: Boolean = false, val granted: Boolean = false)

/** Co wiemy o telefonie i uprawnieniach. Null = jeszcze nie odczytano albo nie dało się odczytać. */
data class DeviceStatus(
    val permissions: PermissionStatus? = null,
    val shizuku: ShizukuState = ShizukuState(),
    val snapshot: DeviceSnapshot = DeviceSnapshot(),
    /** Pakiety z odebraną pracą w tle (Bateria → Ograniczone); null = nie wiadomo, a nie „żaden”. */
    val restricted: Set<String>? = null,
) {
    /** Diagnoza ma skąd czytać: własne uprawnienia albo Shizuku. */
    val canDiagnose get() = permissions?.allAdbGranted == true || shizuku.granted
}

/** Wspólny dla wszystkich ekranów stan telefonu. Odczyty idą poza wątkiem głównym. */
class StatusRepository(private val context: Context, private val reader: DeviceReader, private val scope: CoroutineScope) {

    private val _status = MutableStateFlow(DeviceStatus())
    val status: StateFlow<DeviceStatus> = _status.asStateFlow()
    private val mutex = Mutex()

    /** Czy Diagnoza ma skąd czytać; zmiana na true (np. zgoda Shizuku) uruchamia czekającą analizę. */
    val canDiagnose: StateFlow<Boolean> =
        _status.map { it.canDiagnose }.stateIn(scope, SharingStarted.Eagerly, false)

    private val binderReceived = Shizuku.OnBinderReceivedListener { onShizukuChanged("started") }
    private val binderDead = Shizuku.OnBinderDeadListener { onShizukuChanged("stopped") }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> onShizukuChanged("permission answered") }

    /** Shizuku uruchomione albo zatrzymane w trakcie działania aplikacji od razu widać w UI. */
    fun start() {
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
    }

    private fun onShizukuChanged(what: String) {
        Diag.event("shizuku", what)
        scope.launch { refresh() }
    }

    suspend fun refresh() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val shizuku = ShizukuState(ShizukuShell.isRunning(), ShizukuShell.hasPermission())
            // Najpierw to, co szybkie: lista ograniczonych aplikacji wymaga zrzutu systemowego
            _status.value = _status.value.copy(permissions = reader.permissions(), shizuku = shizuku, snapshot = reader.snapshot())
            _status.value = _status.value.copy(restricted = readRestricted())
        }
    }

    private suspend fun readRestricted(): Set<String>? = try {
        RestrictedAppsParser.parse(
            ShellRunner.dumpsys("appops", "--op", "RUN_ANY_IN_BACKGROUND"),
            userId = Process.myUid() / 100_000,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * To samo co setup_permissions.sh, tylko przez Shizuku.
     * @return nazwy uprawnień, których telefon nie przyjął. O wyniku decyduje ich faktyczny stan, nie kody wyjścia
     * poleceń (pm grant bywa niekonsekwentny).
     */
    suspend fun grantViaShizuku(): List<String> {
        val failed = PermissionSetup.grantViaShizuku(context.packageName)
        if (failed.isNotEmpty()) Diag.warn("setup", "failed steps: ${failed.joinToString { it.label }}")
        refresh()
        return _status.value.permissions?.missingAdb().orEmpty()
    }
}
