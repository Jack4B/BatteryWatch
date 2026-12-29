package pl.foxsoftware.batterywatch.domain

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.CommandShell
import pl.foxsoftware.batterywatch.data.diag.Diag

/** Wynik do pokazania w Snackbarze. */
data class ActionOutcome(
    val message: Txt,
    /** Wpisy dziennika, które cofnie przycisk „Cofnij”; pusto = nie ma czego cofać. */
    val undoIds: List<Long> = emptyList(),
    /** Coś się nie udało: Snackbar proponuje zgłoszenie błędu. */
    val failed: Boolean = false,
)

/**
 * Wykonuje akcje z diagnozy i ekranu Zarządzanie oraz cofa zmiany. Zmiany aplikacji robi [AppController],
 * tu są ustawienia systemowe i otwieranie ekranów Ustawień, gdy nie ma Shizuku.
 */
class ActionExecutor(
    private val context: Context,
    private val shell: CommandShell,
    private val log: ChangeLog,
    private val apps: AppController,
    private val appName: (String) -> String,
    /** Bieżący stan stałego skanowania Wi-Fi; null, gdy telefon go nie podaje. */
    private val wifiScanAlways: () -> Boolean?,
) {

    /** Ustawia z powrotem wartość [c], którą nadpisało coś innego. Cofnięcie dalej wraca do stanu sprzed pierwszej zmiany. */
    suspend fun setAgain(c: Change, label: Txt): ActionOutcome =
        PowerSetting.again(c, label)?.let { execute(it, again = true) } ?: ActionOutcome(txt(R.string.msg_unknown_action), failed = true)

    suspend fun execute(action: FixAction, again: Boolean = false): ActionOutcome = when (action) {
        is FixAction.SetGlobal -> setting(ChangeKind.GLOBAL, action.key, action.value.toString(), action.label, again)

        is FixAction.SetSecure -> setting(ChangeKind.SECURE, action.key, action.value.toString(), action.label, again)

        is FixAction.SetSystem -> if (Settings.System.canWrite(context)) {
            setting(ChangeKind.SYSTEM, action.key, action.value.toString(), action.label, again)
        } else {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
            ActionOutcome(txt(R.string.msg_allow_modify_settings))
        }

        is FixAction.ShellCommand -> when {
            !shell.available() -> action.fallback?.let { execute(it) } ?: ActionOutcome(txt(R.string.msg_needs_shizuku))
            else -> wifiScan(action, again)
        }

        is FixAction.OpenSettings -> {
            val intent = Intent(action.intentAction)
            action.packageName?.let { intent.data = Uri.parse("package:$it") }
            action.component?.let { intent.component = ComponentName.unflattenFromString(it) }
            open(intent)
            ActionOutcome(txt(R.string.msg_opening, action.label))
        }

        is FixAction.RestrictApp -> restrict(listOf(action.packageName), RestrictionProfile.SAFE)
    }

    /** Czy użytkownik pozwolił zmieniać ustawienia systemu (wygaszanie, jasność). */
    fun canWriteSystem() = Settings.System.canWrite(context)

    /** Ustawienia, które może zmienić preset, do kopii. Nieznany stan skanowania Wi-Fi pomijamy. */
    suspend fun snapshotSettings(): List<SavedState> = withContext(Dispatchers.IO) {
        listOfNotNull(
            SavedState(ChangeKind.SYSTEM, SavedState.SCREEN_TIMEOUT, "", read(ChangeKind.SYSTEM, SavedState.SCREEN_TIMEOUT)),
            SavedState(ChangeKind.SYSTEM, SavedState.BRIGHTNESS_MODE, "", read(ChangeKind.SYSTEM, SavedState.BRIGHTNESS_MODE)),
            SavedState(ChangeKind.GLOBAL, SavedState.BLE_SCAN, "", read(ChangeKind.GLOBAL, SavedState.BLE_SCAN)),
            wifiScanAlways()?.let { SavedState(ChangeKind.WIFI_SCAN, SavedState.WIFI_SCAN_KEY, "", if (it) "enabled" else "disabled") },
        ).filter { it.valid }
    }

    /**
     * Przywraca jedną wartość z kopii, od razu z wpisem do cofnięcia.
     * @return opis błędu albo null, gdy się udało lub nie było czego zmieniać.
     */
    suspend fun restore(s: SavedState): Txt? {
        if (!s.valid) return txt(R.string.fail_command)
        if (s.kind.aboutApp) return (apps.restore(s) as? StepResult.Failed)?.let(::failure)
        val own = log.find(s.kind, s.key, s.detail)
        if (own != null && own.before == s.value) return undo(own)
        val name = Txt.Raw(s.key)
        val r = when {
            s.kind == ChangeKind.WIFI_SCAN -> {
                if (!shell.available()) return txt(R.string.fail_no_shizuku)
                wifiScan(FixAction.ShellCommand(WIFI_SCAN + s.value, null, name, null))
            }
            read(s.kind, s.key) == s.value -> return null
            s.kind == ChangeKind.SYSTEM && !canWriteSystem() -> return txt(R.string.msg_no_system_settings_perm)
            else -> setting(s.kind, s.key, s.value, name)
        }
        return r.message.takeIf { r.failed }
    }

    private suspend fun setting(
        kind: ChangeKind, key: String, value: String?, label: Txt, again: Boolean = false,
    ): ActionOutcome = withContext(Dispatchers.IO) {
        val before = read(kind, key)
        if (before == value) return@withContext ActionOutcome(txt(R.string.msg_already_set, label))
        val previous = log.find(kind, key)
        val entry = log.record(kind, key, "", before, value.orEmpty(), again)
        try {
            write(kind, key, value)
            // Producent może po cichu odrzucić zapis: wtedy nie mówimy, że się udało
            if (read(kind, key) == before) throw IllegalStateException("$key unchanged")
            ActionOutcome(txt(R.string.msg_done, label), listOf(entry.id))
        } catch (e: Exception) {
            log.rollback(entry, previous)
            Diag.error("settings", e)
            ActionOutcome(
                if (e is SecurityException) txt(R.string.msg_no_write_secure) else txt(R.string.msg_error, e.message.orEmpty()),
                failed = true,
            )
        }
    }

    /**
     * Jedyne polecenie ustawień idące przez powłokę. Bierzemy z [FixAction.ShellCommand] tylko kierunek zmiany,
     * więc dziennik trzyma stan, a nie polecenie.
     */
    private suspend fun wifiScan(action: FixAction.ShellCommand, again: Boolean = false): ActionOutcome {
        val after = when (action.command) {
            WIFI_SCAN + "enabled" -> "enabled"
            WIFI_SCAN + "disabled" -> "disabled"
            else -> return ActionOutcome(txt(R.string.msg_unknown_action), failed = true)
        }
        val before = when (wifiScanAlways()) {
            true -> "enabled"
            false -> "disabled"
            null -> if (after == "enabled") "disabled" else "enabled"
        }
        if (before == after) return ActionOutcome(txt(R.string.msg_already_set, action.label))
        val previous = log.find(ChangeKind.WIFI_SCAN, SavedState.WIFI_SCAN_KEY)
        val entry = log.record(ChangeKind.WIFI_SCAN, SavedState.WIFI_SCAN_KEY, "", before, after, again)
        val r = shell.run(action.command)
        if (r.ok) return ActionOutcome(txt(R.string.msg_done, action.label), listOf(entry.id))
        if (!r.lost) log.rollback(entry, previous)
        return ActionOutcome(txt(R.string.msg_error, r.output.take(200)), failed = true)
    }

    /** Ogranicza aplikacje jedną po drugiej. Bez Shizuku dla jednej aplikacji otwiera jej ekran baterii. */
    suspend fun restrict(packages: List<String>, profile: RestrictionProfile): ActionOutcome {
        if (!shell.available()) {
            packages.singleOrNull()?.let(::openAppBattery) ?: return ActionOutcome(txt(R.string.msg_needs_shizuku))
            return ActionOutcome(txt(R.string.msg_restrict_no_shizuku))
        }
        val results = packages.map { apps.restrict(it, profile) }
        val undo = results.flatMap { r -> r.changes.map { it.id } }
        val failures = results.flatMap { it.failures }
        val done = results.filter { it.failures.isEmpty() }
        val message = when {
            failures.isEmpty() && undo.isEmpty() -> txt(R.string.msg_already_restricted)
            failures.isEmpty() && results.size == 1 -> txt(R.string.msg_restricted, appName(packages[0]))
            failures.isEmpty() -> txt(R.string.msg_restricted_many, results.size)
            results.size == 1 && undo.isEmpty() -> failure(failures[0])
            results.size == 1 -> txt(R.string.msg_restricted_partly, appName(packages[0]), failure(failures[0]))
            else -> txt(R.string.msg_restricted_some, done.size, results.size, failure(failures[0]))
        }
        return ActionOutcome(message, undo, failed = failures.any { it.reason != StepFailure.PROTECTED })
    }

    /** Pojedyncza zmiana z karty aplikacji (kubełek, wyjątek Doze, operacja AppOps). */
    fun outcome(pkg: String, result: StepResult): ActionOutcome = when (result) {
        is StepResult.Changed -> ActionOutcome(txt(R.string.msg_changed_app, appName(pkg)), listOf(result.change.id))
        StepResult.Unchanged -> ActionOutcome(txt(R.string.msg_already_app, appName(pkg)))
        is StepResult.Failed -> ActionOutcome(failure(result), failed = result.reason != StepFailure.PROTECTED)
    }

    suspend fun forceStop(pkg: String): ActionOutcome {
        if (!shell.available()) {
            openAppBattery(pkg)
            return ActionOutcome(txt(R.string.msg_force_stop_no_shizuku))
        }
        return when (val r = apps.forceStop(pkg)) {
            is StepResult.Failed -> ActionOutcome(failure(r), failed = r.reason != StepFailure.PROTECTED)
            else -> ActionOutcome(txt(R.string.msg_stopped, appName(pkg)))
        }
    }

    /** Cofa od najnowszej zmiany: wyjątek z Doze i kubełek zależą od siebie, więc wracamy w odwrotnej kolejności. */
    suspend fun undo(ids: Collection<Long>): ActionOutcome {
        val changes = ids.mapNotNull(log::byId).sortedWith(compareByDescending<Change> { it.timestamp }.thenByDescending { it.id })
        if (changes.isEmpty()) return ActionOutcome(txt(R.string.msg_nothing_to_undo))
        val errors = changes.mapNotNull { undo(it) }
        return when {
            errors.isEmpty() -> ActionOutcome(txt(R.string.msg_undone_count, changes.size))
            else -> ActionOutcome(txt(R.string.msg_undone_partly, changes.size - errors.size, changes.size, errors[0]), failed = true)
        }
    }

    /** @return opis błędu albo null, gdy się udało. */
    private suspend fun undo(c: Change): Txt? = when (c.kind) {
        ChangeKind.APP_OP, ChangeKind.BUCKET, ChangeKind.DOZE, ChangeKind.NET -> apps.undo(c)?.let(::failure)
        ChangeKind.WIFI_SCAN -> {
            val r = shell.run(WIFI_SCAN + if (c.before == "disabled") "disabled" else "enabled")
            when {
                r.ok -> { log.remove(c.id); null }
                !shell.available() -> txt(R.string.fail_no_shizuku)
                else -> txt(R.string.fail_command_output, r.output.take(200))
            }
        }
        ChangeKind.GLOBAL, ChangeKind.SYSTEM, ChangeKind.SECURE -> withContext(Dispatchers.IO) {
            try {
                write(c.kind, c.key, c.before)
                if (c.before != null && read(c.kind, c.key) != c.before) throw IllegalStateException("${c.key} unchanged")
                log.remove(c.id)
                null
            } catch (e: Exception) {
                // Brak uprawnienia albo walidator ustawienia odrzucił wartość
                Diag.error("undo", e)
                if (e is SecurityException) txt(R.string.msg_no_system_settings_perm) else txt(R.string.fail_command_output, e.message.orEmpty())
            }
        }
    }

    fun failure(f: StepResult.Failed): Txt {
        val detail = f.output.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(160)
        return if (f.reason == StepFailure.COMMAND && detail != null) txt(R.string.fail_command_output, detail) else txt(f.reason.label)
    }

    private fun read(kind: ChangeKind, key: String): String? {
        val cr = context.contentResolver
        return when (kind) {
            ChangeKind.GLOBAL -> Settings.Global.getString(cr, key)
            ChangeKind.SECURE -> Settings.Secure.getString(cr, key)
            else -> Settings.System.getString(cr, key)
        }
    }

    /** [value] null kasuje ustawienie: wraca wartość domyślna systemu. */
    private fun write(kind: ChangeKind, key: String, value: String?) {
        val cr = context.contentResolver
        when (kind) {
            ChangeKind.GLOBAL -> Settings.Global.putString(cr, key, value)
            ChangeKind.SECURE -> Settings.Secure.putString(cr, key, value)
            else -> Settings.System.putString(cr, key, value)
        }
    }

    /**
     * Strona „Wykorzystanie baterii” aplikacji: wybór Ograniczone / Nie zezwalaj i Wymuś zatrzymanie w jednym miejscu.
     * Akcja nie ma stałej w publicznym SDK, ale Ustawienia ją eksportują (AdvancedPowerUsageDetailActivity);
     * gdy producent jej nie ma, zostają Informacje o aplikacji.
     */
    fun openAppBattery(pkg: String) {
        val uri = Uri.parse("package:$pkg")
        try {
            context.startActivity(Intent(ACTION_APP_BATTERY_USAGE, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        }
    }

    private fun open(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // Aktywność producenta bywa nieeksportowana mimo sprawdzenia (np. po aktualizacji systemu)
            if (e !is ActivityNotFoundException && e !is SecurityException) throw e
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object {
        const val WIFI_SCAN = "cmd wifi set-scan-always-available "
        private const val ACTION_APP_BATTERY_USAGE = "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL"
    }
}
