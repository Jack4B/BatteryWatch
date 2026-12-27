package pl.foxsoftware.batterywatch.state

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.AppNames
import pl.foxsoftware.batterywatch.data.TrustedApps
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.domain.ActionExecutor
import pl.foxsoftware.batterywatch.domain.ActionOutcome
import pl.foxsoftware.batterywatch.domain.AppControls
import pl.foxsoftware.batterywatch.domain.AppController
import pl.foxsoftware.batterywatch.domain.BackgroundOp
import pl.foxsoftware.batterywatch.domain.Backup
import pl.foxsoftware.batterywatch.domain.BackupStore
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.FindingsEngine.fmt
import pl.foxsoftware.batterywatch.domain.Preset
import pl.foxsoftware.batterywatch.domain.PresetApp
import pl.foxsoftware.batterywatch.domain.PresetSetting
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.domain.SavedState
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Pozycja presetu na liście do zatwierdzenia. Dokładnie jedno z [app] i [setting] jest ustawione. */
data class PresetRow(
    val id: String,
    val title: Txt,
    val action: Txt,
    val reason: String = "",
    val caution: Boolean = false,
    /** Dlaczego nie da się jej wybrać; null = można. */
    val blocked: Txt? = null,
    val app: PresetApp? = null,
    val setting: PresetSetting? = null,
)

/**
 * Preset z AI: lista do zatwierdzenia, kopia, a dopiero potem zmiany. Same zmiany idą tą samą drogą co z innych
 * ekranów ([ActionExecutor], [AppController]), więc mają wpisy do cofnięcia i ochronę aplikacji.
 */
class Presets(
    private val store: BackupStore,
    private val executor: ActionExecutor,
    private val apps: AppController,
    private val names: AppNames,
    private val trusted: TrustedApps,
    private val status: StatusRepository,
    private val protectionOf: suspend (String) -> ProtectionReason?,
    private val export: suspend (name: String, json: String) -> Unit,
) {
    private val _backups = MutableStateFlow(Backup.decodeAll(store.load()))
    /** Kopie sprzed ostatnich presetów, od najnowszej. */
    val backups: StateFlow<List<Backup>> = _backups.asStateFlow()

    suspend fun review(preset: Preset): List<PresetRow> = withContext(Dispatchers.Default) {
        val device = status.status.value.snapshot
        preset.apps.map { a ->
            PresetRow(
                id = a.packageName, title = Txt.Raw(names.nameOf(a.packageName)), action = txt(a.profile.label),
                reason = a.reason, caution = a.caution, blocked = blocked(a), app = a,
            )
        } + preset.settings.map { settingRow(it, device) }
    }

    private suspend fun blocked(a: PresetApp): Txt? {
        val pkg = a.packageName
        if (names.uidOf(pkg) == null) return txt(R.string.preset_not_installed)
        if (!status.status.value.shizuku.granted) return txt(R.string.msg_needs_shizuku)
        protectionOf(pkg)?.let { return txt(R.string.preset_protected, txt(it.label)) }
        if (pkg in trusted.packages.value) return txt(R.string.preset_trusted)
        return txt(R.string.preset_already).takeIf { apps.read(pkg)?.satisfies(a.profile) == true }
    }

    private fun settingRow(s: PresetSetting, d: DeviceSnapshot): PresetRow {
        val (title, value) = when (s) {
            is PresetSetting.ScreenTimeout -> R.string.change_timeout to
                txt(R.string.change_from_to, d.screenOffTimeoutMs?.let(::fmt) ?: txt(R.string.value_unknown), fmt(s.ms))
            PresetSetting.AutoBrightnessOn -> R.string.act_auto_brightness to txt(R.string.value_on)
            PresetSetting.WifiScanOff -> R.string.act_wifi_scan to txt(R.string.value_off)
            PresetSetting.BluetoothScanOff -> R.string.act_bt_scan to txt(R.string.value_off)
        }
        val already = when (s) {
            // Dłuższe wygaszanie nie oszczędza baterii, więc obecne, krótsze zostaje
            is PresetSetting.ScreenTimeout -> d.screenOffTimeoutMs?.let { it <= s.ms }
            PresetSetting.AutoBrightnessOn -> d.autoBrightness
            PresetSetting.WifiScanOff -> d.wifiScanAlways?.not()
            PresetSetting.BluetoothScanOff -> d.bleScanAlways?.not()
        }
        val blocked = when {
            already == true -> txt(R.string.preset_already)
            s != PresetSetting.WifiScanOff -> null
            // To ustawienie zmienia polecenie przez Shizuku, a bez odczytu nie byłoby czego zapisać w kopii
            already == null -> txt(R.string.fail_unreadable)
            !status.status.value.shizuku.granted -> txt(R.string.msg_needs_shizuku)
            else -> null
        }
        return PresetRow(
            id = "setting:${s.javaClass.simpleName}", title = txt(title), action = value, setting = s, blocked = blocked,
        )
    }

    /** Najpierw kopia wszystkich zaznaczonych; aplikacji, której stanu nie da się zapisać, nie ruszamy. */
    suspend fun apply(rows: List<PresetRow>): ActionOutcome = withContext(NonCancellable) {
        val settings = rows.mapNotNull { it.setting }
        // Od listy do zatwierdzenia mogło minąć trochę czasu
        val chosen = rows.mapNotNull { it.app }.filter { it.packageName !in trusted.packages.value }
        val saved = chosen.associateWith { apps.snapshot(it.packageName) }
        val ready = chosen.filter { saved[it] != null }
        if (ready.isEmpty() && settings.isEmpty()) return@withContext ActionOutcome(txt(R.string.preset_no_backup), failed = true)
        val copy = Backup(System.currentTimeMillis(), ready.flatMap { saved[it].orEmpty() } + if (settings.isEmpty()) emptyList() else executor.snapshotSettings())
        val copies = (listOf(copy) + _backups.value).take(MAX_COPIES)
        if (!store.save(Backup.encodeAll(copies))) return@withContext ActionOutcome(txt(R.string.preset_no_backup), failed = true)
        _backups.value = copies
        val file = exportCopy(copy)

        val results = ready.map { a ->
            val r = apps.restrict(a.packageName, a.profile)
            val problem = r.failures.firstOrNull()
            ActionOutcome(problem?.let(executor::failure) ?: txt(R.string.msg_restricted, names.nameOf(a.packageName)), r.changes.map { it.id }, problem != null)
        } +
            // Ustawienia systemowe na końcu: brak zgody otwiera ekran Ustawień
            settings.sortedBy { it.isSystem }.map { set(it) }
        val problems = results.filter { it.failed || it.message == noPermission } + List(chosen.size - ready.size) {
            ActionOutcome(txt(R.string.fail_unreadable), failed = true)
        }
        val total = chosen.size + settings.size
        val message = when {
            problems.isNotEmpty() -> txt(R.string.preset_applied_partly, total - problems.size, total, problems[0].message)
            file == null -> txt(R.string.preset_applied_no_file, total)
            else -> txt(R.string.preset_applied, total, file)
        }
        ActionOutcome(message, results.flatMap { it.undoIds }, failed = problems.any { it.failed })
    }

    private val noPermission = txt(R.string.msg_allow_modify_settings)
    private val PresetSetting.isSystem get() = this is PresetSetting.ScreenTimeout || this == PresetSetting.AutoBrightnessOn

    private suspend fun set(s: PresetSetting): ActionOutcome = executor.execute(
        when (s) {
            is PresetSetting.ScreenTimeout -> FixAction.SetSystem(SavedState.SCREEN_TIMEOUT, s.ms.toInt(), txt(R.string.action_timeout_after, fmt(s.ms)))
            PresetSetting.AutoBrightnessOn -> FixAction.SetSystem(SavedState.BRIGHTNESS_MODE, 1, txt(R.string.action_enable_auto_brightness))
            PresetSetting.WifiScanOff -> FixAction.ShellCommand(ActionExecutor.WIFI_SCAN + "disabled", null, txt(R.string.action_disable_wifi_scan), null)
            PresetSetting.BluetoothScanOff -> FixAction.SetGlobal(SavedState.BLE_SCAN, 0, txt(R.string.action_disable_bt_scan))
        },
    )

    /** Kopia w Pobranych przeżywa odinstalowanie. Gdy się nie uda, zostaje ta w aplikacji. */
    private suspend fun exportCopy(copy: Backup): String? {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(copy.createdAt))
        val name = "batterywatch-backup-$stamp.json"
        return try {
            export(name, copy.encode())
            name
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.error("backup", e)
            null
        }
    }

    /** Od końca: wyjątek z Doze wraca po kubełku, tak jak przy cofaniu. */
    suspend fun restore(copy: Backup): ActionOutcome = withContext(NonCancellable) {
        // Aplikacji odinstalowanych od czasu kopii nie ma czego przywracać
        val gone = copy.packages.filter { names.uidOf(it) == null }.toSet()
        val items = copy.items.filter { it.key !in gone }
        val errors = items.asReversed().mapNotNull { executor.restore(it) }
        if (errors.isEmpty()) ActionOutcome(txt(R.string.backup_restored))
        else ActionOutcome(txt(R.string.backup_restored_partly, items.size - errors.size, items.size, errors[0]), failed = true)
    }

    companion object {
        private const val MAX_COPIES = 5

        /** Czy aplikacja ma już co najmniej takie ograniczenia. */
        fun AppControls.satisfies(profile: RestrictionProfile): Boolean {
            val limit = bucket?.value ?: return false
            val noBackground = allowed[BackgroundOp.RUN_ANY] == false
            return when (profile) {
                RestrictionProfile.SAFE -> noBackground && limit >= StandbyBucket.RARE.value
                RestrictionProfile.STRONG -> noBackground && allowed[BackgroundOp.RUN] == false && limit >= StandbyBucket.RESTRICTED.value && dozeUser == false
            }
        }
    }
}
