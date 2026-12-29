package pl.foxsoftware.batterywatch.ui

import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.ShizukuShell
import pl.foxsoftware.batterywatch.domain.ProtectionRules
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.DeviceStatus

/** Kreator konfiguracji: Shizuku albo komputer, zgoda, uprawnienia. */
class SetupViewModel(app: Application) : GraphViewModel(app) {

    val status: StateFlow<DeviceStatus> = graph.status.status

    private val _granting = MutableStateFlow(false)
    val granting: StateFlow<Boolean> = _granting.asStateFlow()

    fun shizukuInstalled(): Boolean =
        getApplication<Application>().packageManager.getLaunchIntentForPackage(ProtectionRules.SHIZUKU) != null

    fun refresh() = launchSafely("setup") { graph.status.refresh() }

    fun requestShizuku() {
        if (!ShizukuShell.requestPermission()) graph.messages.show(txt(R.string.setup_request_failed), reportable = true)
    }

    fun grant() = launchSafely("setup") {
        _granting.value = true
        try {
            val missing = graph.status.grantViaShizuku()
            if (missing.isEmpty()) {
                graph.messages.show(txt(R.string.perm_shizuku_done))
                graph.analysis.analyze()
            } else {
                graph.messages.show(txt(R.string.perm_shizuku_failed, missing.joinToString(", ")), reportable = true)
            }
        } finally {
            _granting.value = false
        }
    }

    fun adbCommands(): String {
        val p = status.value.permissions ?: return ""
        val pkg = getApplication<Application>().packageName
        return buildList {
            if (!p.dump) add("adb shell pm grant $pkg android.permission.DUMP")
            if (!p.batteryStats) add("adb shell pm grant $pkg android.permission.BATTERY_STATS")
            if (!p.writeSecureSettings) add("adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
            if (!p.usageStats) {
                add("adb shell pm grant $pkg android.permission.PACKAGE_USAGE_STATS")
                add("adb shell appops set $pkg GET_USAGE_STATS allow")
            }
            if (!p.writeSettings) add("adb shell appops set $pkg WRITE_SETTINGS allow")
        }.joinToString("\n")
    }
}
