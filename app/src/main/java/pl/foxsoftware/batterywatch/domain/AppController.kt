package pl.foxsoftware.batterywatch.domain

import androidx.annotation.StringRes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.CommandShell
import pl.foxsoftware.batterywatch.data.PackageNames
import pl.foxsoftware.batterywatch.data.dumps.AppOpsParser
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdleParser
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucketParser

/** Operacje AppOps, które wolno zmieniać z aplikacji. */
enum class BackgroundOp(val op: String, @StringRes val label: Int) {
    /** Przełącznik „Bateria → Ograniczone”. */
    RUN_ANY("RUN_ANY_IN_BACKGROUND", R.string.op_run_any),
    /** Usługi w tle starszych aplikacji. */
    RUN("RUN_IN_BACKGROUND", R.string.op_run),
    /** Zaawansowane: aplikacja nie może utrzymać procesora włączonego, więc powiadomienia mogą się spóźniać. */
    WAKE_LOCK("WAKE_LOCK", R.string.op_wake_lock),
    ;

    companion object {
        fun of(op: String) = entries.firstOrNull { it.op == op }
    }
}

/** Dane komórkowe (i inne taryfowe) w tle. [code] trafia do dziennika, więc nie wolno go zmieniać. */
enum class BackgroundData(val code: String) {
    ALLOWED("allowed"),
    BLOCKED("blocked"),
    /** „Nieograniczone użycie danych”: działa też przy włączonym Oszczędzaniu danych. */
    UNRESTRICTED("unrestricted"),
    ;

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code }
    }
}

/** Gotowe zestawy ograniczeń. */
enum class RestrictionProfile(@StringRes val label: Int, @StringRes val description: Int) {
    SAFE(R.string.profile_safe, R.string.profile_safe_desc),
    STRONG(R.string.profile_strong, R.string.profile_strong_desc),
}

/** Dlaczego kroku nie wykonano. */
enum class StepFailure(@StringRes val label: Int) {
    NO_SHELL(R.string.fail_no_shizuku),
    PROTECTED(R.string.fail_protected),
    BAD_PACKAGE(R.string.fail_bad_package),
    /** Nie znamy stanu sprzed zmiany, więc nie byłoby jak jej cofnąć. */
    UNREADABLE(R.string.fail_unreadable),
    /** Polecenie przeszło, ale stan się nie zmienił (np. system trzyma aplikację w wyjątkach). */
    IGNORED_BY_SYSTEM(R.string.fail_ignored),
    /** Kubełka nie da się zmienić, dopóki aplikacja jest wyjątkiem z optymalizacji baterii. */
    BUCKET_EXEMPT(R.string.fail_bucket_exempt),
    /** Kubełki są wyłączone w całym telefonie (Adaptacyjna bateria), system zwraca wtedy 5 dla każdej aplikacji. */
    BUCKETS_OFF(R.string.fail_buckets_off),
    /** Wyjątek z Doze wpisał producent; tego nie zmieniamy. */
    SYSTEM_EXCEPTION(R.string.fail_system_exception),
    COMMAND(R.string.fail_command),
}

sealed interface StepResult {
    data class Changed(val change: Change) : StepResult
    data object Unchanged : StepResult
    data class Failed(val reason: StepFailure, val output: String = "") : StepResult
}

/** Wynik kilku kroków dla jednej aplikacji. Każdy udany krok ma własny wpis do cofnięcia. */
data class AppResult(val packageName: String, val steps: List<StepResult>, val stopped: Boolean? = null) {
    val changes get() = steps.filterIsInstance<StepResult.Changed>().map { it.change }
    val failures get() = steps.filterIsInstance<StepResult.Failed>()
}

/** Stan ograniczeń jednej aplikacji. Null przy polu = nieznany. */
data class AppControls(
    val allowed: Map<BackgroundOp, Boolean?>,
    val bucket: StandbyBucket?,
    /** Wyjątek z Doze dodany przez użytkownika: można go zdjąć. */
    val dozeUser: Boolean?,
    /** Wyjątek producenta: tylko do pokazania. */
    val dozeSystem: Boolean,
    val backgroundData: BackgroundData? = null,
)

/**
 * Zmiany dotyczące jednej aplikacji przez powłokę (Shizuku). Zasady:
 * - przed zmianą czytamy stan; gdy się nie da, nie zmieniamy nic,
 * - każdy krok to osobne polecenie i osobny wpis w dzienniku, więc częściowe niepowodzenie da się cofnąć,
 * - o sukcesie decyduje ponowny odczyt, bo te polecenia zwracają 0 także wtedy, gdy nic nie zrobiły,
 * - ochronę aplikacji ([protectionOf]) sprawdzamy tuż przed poleceniem, a nie tylko w UI.
 *
 * Nie zależy od Androida poza identyfikatorami tekstów, więc testy działają na podstawionej powłoce.
 */
class AppController(
    private val shell: CommandShell,
    private val log: ChangeLog,
    /** Zasady sieci system trzyma według UID, a nie pakietu; null = brak aplikacji. */
    private val uidOf: (String) -> Int? = { null },
    private val protectionOf: suspend (String) -> ProtectionReason?,
) {
    /** Bieżące ograniczenia jednej aplikacji, do przełączników na jej karcie; null = nie da się odczytać. */
    suspend fun read(pkg: String): AppControls? {
        if (!shell.available() || !PackageNames.isValid(pkg)) return null
        val doze = readDoze(pkg)
        return AppControls(
            allowed = BackgroundOp.entries.associateWith { op -> readOp(pkg, op.op)?.let { it == ALLOW || it == AppOpsParser.DEFAULT } },
            bucket = StandbyBucket.of(readBucket(pkg)),
            dozeUser = doze?.first,
            dozeSystem = doze?.second == true,
            backgroundData = readData(pkg),
        )
    }

    /** Jedna zmiana naraz: odczyt stanu i zapis w dzienniku nie mogą się przeplatać. */
    private val mutex = Mutex()

    suspend fun setOp(pkg: String, op: BackgroundOp, allowed: Boolean): StepResult =
        guarded(pkg, restricting = !allowed) { applyOp(pkg, op.op, if (allowed) ALLOW else IGNORE) }

    suspend fun setBucket(pkg: String, bucket: StandbyBucket): StepResult =
        guarded(pkg, restricting = bucket.value >= StandbyBucket.FREQUENT.value) { applyBucket(pkg, bucket.value) }

    suspend fun setDozeException(pkg: String, listed: Boolean): StepResult =
        guarded(pkg, restricting = !listed) { applyDoze(pkg, listed) }

    suspend fun setBackgroundData(pkg: String, allowed: Boolean): StepResult = guarded(pkg, restricting = !allowed) {
        val before = readData(pkg)
        when {
            before == null -> StepResult.Failed(StepFailure.UNREADABLE)
            (before != BackgroundData.BLOCKED) == allowed -> StepResult.Unchanged
            else -> {
                val after = if (allowed) BackgroundData.ALLOWED else BackgroundData.BLOCKED
                change(ChangeKind.NET, pkg, "", before.code, after.code, dataCommand(uidOf(pkg)!!, before, after)) { readData(pkg)?.code }
            }
        }
    }

    suspend fun restrict(pkg: String, profile: RestrictionProfile): AppResult = exclusive {
        refusal(pkg, restricting = true)?.let { return@exclusive AppResult(pkg, listOf(it)) }
        when (profile) {
            RestrictionProfile.SAFE -> AppResult(
                pkg,
                listOf(applyOp(pkg, BackgroundOp.RUN_ANY.op, IGNORE), applyBucket(pkg, StandbyBucket.RARE.value)),
            )
            RestrictionProfile.STRONG -> {
                val steps = listOf(
                    // Najpierw wyjątek z Doze: dopóki aplikacja na nim jest, system nie pozwala zmienić kubełka
                    applyDoze(pkg, listed = false).let {
                        // Wyjątek producenta nie przeszkadza w pozostałych krokach
                        if (it is StepResult.Failed && it.reason == StepFailure.SYSTEM_EXCEPTION) StepResult.Unchanged else it
                    },
                    applyOp(pkg, BackgroundOp.RUN_ANY.op, IGNORE),
                    applyOp(pkg, BackgroundOp.RUN.op, IGNORE),
                    applyBucket(pkg, StandbyBucket.RESTRICTED.value),
                )
                AppResult(pkg, steps, stopped = shell.run("am force-stop $pkg").ok)
            }
        }
    }

    /** Zatrzymanie nie zmienia ustawień: aplikacja wraca przy następnym uruchomieniu, więc nie ma czego cofać. */
    suspend fun forceStop(pkg: String): StepResult = guarded(pkg, restricting = true) {
        val r = shell.run("am force-stop $pkg")
        if (r.ok) StepResult.Unchanged else StepResult.Failed(StepFailure.COMMAND, r.output)
    }

    /**
     * Przywraca stan sprzed zmiany. Ochrony nie sprawdzamy: cofnąć wolno zawsze.
     * @return null, gdy się udało (wpis znika z dziennika).
     */
    suspend fun undo(change: Change): StepResult.Failed? = exclusive {
        val pkg = change.packageName ?: return@exclusive StepResult.Failed(StepFailure.COMMAND)
        if (!shell.available()) return@exclusive StepResult.Failed(StepFailure.NO_SHELL)
        if (!PackageNames.isValid(pkg)) return@exclusive StepResult.Failed(StepFailure.BAD_PACKAGE)
        val before = change.before
        val r = when (change.kind) {
            ChangeKind.APP_OP -> {
                val op = BackgroundOp.of(change.detail)?.op ?: return@exclusive StepResult.Failed(StepFailure.COMMAND)
                val mode = before?.takeIf { it in AppOpsParser.modes } ?: AppOpsParser.DEFAULT
                shell.run("cmd appops set $pkg $op $mode")
            }
            ChangeKind.BUCKET -> {
                // 5 (wyjątek systemu) nie da się ustawić; system wraca do niego sam, gdy aplikacja jest na liście wyjątków
                val bucket = (before?.toIntOrNull() ?: StandbyBucket.ACTIVE.value)
                    .coerceIn(StandbyBucket.ACTIVE.value, StandbyBucket.NEVER.value)
                shell.run("am set-standby-bucket $pkg $bucket")
            }
            ChangeKind.DOZE -> {
                val wasListed = before == Change.LISTED
                val r = shell.run("cmd deviceidle whitelist ${if (wasListed) "+" else "-"}$pkg")
                val listed = if (r.ok) readDoze(pkg)?.first else null
                // Kod wyjścia jest zerem także przy błędzie
                if (r.ok && listed != null && listed != wasListed && !packageGone(r.output)) {
                    return@exclusive StepResult.Failed(StepFailure.IGNORED_BY_SYSTEM, r.output)
                }
                r
            }
            ChangeKind.NET -> {
                val target = BackgroundData.of(before) ?: BackgroundData.ALLOWED
                val uid = uidOf(pkg)
                if (uid == null) {
                    // Aplikacja odinstalowana, a system usuwa jej zasady razem z nią
                    log.remove(change.id)
                    return@exclusive null
                }
                val now = readData(pkg) ?: return@exclusive StepResult.Failed(StepFailure.UNREADABLE)
                if (now == target) {
                    log.remove(change.id)
                    return@exclusive null
                }
                val r = shell.run(dataCommand(uid, now, target))
                if (r.ok && readData(pkg) != target) return@exclusive StepResult.Failed(StepFailure.IGNORED_BY_SYSTEM, r.output)
                r
            }
            else -> return@exclusive StepResult.Failed(StepFailure.COMMAND)
        }
        // Odinstalowana aplikacja: nie ma już czego przywracać
        if (!r.ok && !packageGone(r.output)) return@exclusive StepResult.Failed(StepFailure.COMMAND, r.output)
        log.remove(change.id)
        null
    }

    /** Wszystko, co [restrict] może zmienić, do kopii; null = czegoś nie da się odczytać. */
    suspend fun snapshot(pkg: String): List<SavedState>? = exclusive {
        if (!shell.available() || !PackageNames.isValid(pkg)) return@exclusive null
        val doze = readDoze(pkg) ?: return@exclusive null
        val ops = BackgroundOp.entries.map { SavedState(ChangeKind.APP_OP, pkg, it.op, readOp(pkg, it.op) ?: return@exclusive null) }
        val bucket = readBucket(pkg) ?: return@exclusive null
        listOf(SavedState(ChangeKind.DOZE, pkg, "", dozeValue(doze.first))) + ops + SavedState(ChangeKind.BUCKET, pkg, "", bucket.toString())
    }

    /**
     * Przywraca wartość z kopii. Powrót do stanu sprzed naszej zmiany to zwykłe cofnięcie; w innym wypadku
     * przywrócenie jest nową zmianą, z własnym wpisem i sprawdzeniem ochrony.
     */
    suspend fun restore(s: SavedState): StepResult {
        if (!s.valid || !s.kind.aboutApp) return StepResult.Failed(StepFailure.COMMAND)
        val own = log.find(s.kind, s.key, s.detail)
        if (own != null && s.sameAs(own.before)) return undo(own) ?: StepResult.Unchanged
        return exclusive {
            val pkg = s.key
            if (!shell.available()) return@exclusive StepResult.Failed(StepFailure.NO_SHELL)
            when (s.kind) {
                ChangeKind.APP_OP -> {
                    val now = readOp(pkg, s.detail) ?: return@exclusive StepResult.Failed(StepFailure.UNREADABLE)
                    val mode = s.value!!
                    if (now == mode || allows(now) && allows(mode)) return@exclusive StepResult.Unchanged
                    refusal(pkg, restricting = !allows(mode)) ?: applyOp(pkg, s.detail, mode)
                }
                ChangeKind.BUCKET -> {
                    val now = readBucket(pkg) ?: return@exclusive StepResult.Failed(StepFailure.UNREADABLE)
                    val bucket = s.value!!.toInt().coerceAtLeast(StandbyBucket.ACTIVE.value)
                    // System sam przesuwa kubełki. Bez naszego wpisu zdejmujemy tylko ostry limit, a zwykłe wahania zostawiamy
                    if (own == null && (now < StandbyBucket.RARE.value || bucket > now)) return@exclusive StepResult.Unchanged
                    refusal(pkg, restricting = bucket > now) ?: applyBucket(pkg, bucket)
                }
                else -> {
                    val now = readDoze(pkg)?.first ?: return@exclusive StepResult.Failed(StepFailure.UNREADABLE)
                    val listed = s.value == Change.LISTED
                    if (now == listed) return@exclusive StepResult.Unchanged
                    refusal(pkg, restricting = !listed) ?: applyDoze(pkg, listed)
                }
            }
        }
    }

    private fun SavedState.sameAs(before: String?) = value == before || when (kind) {
        ChangeKind.APP_OP -> value != null && before != null && allows(value) && allows(before)
        // Kubełek wyjątku nadaje system, gdy aplikacja wróci na listę wyjątków; tu wystarczy zdjąć nasz limit
        ChangeKind.BUCKET -> value == StandbyBucket.EXEMPTED.value.toString()
        else -> false
    }

    private fun allows(mode: String) = mode == ALLOW || mode == AppOpsParser.DEFAULT

    private fun dozeValue(listed: Boolean) = if (listed) Change.LISTED else Change.NOT_LISTED

    private suspend fun applyOp(pkg: String, op: String, mode: String): StepResult {
        val before = readOp(pkg, op) ?: return StepResult.Failed(StepFailure.UNREADABLE)
        val same = before == mode || mode == ALLOW && before == AppOpsParser.DEFAULT
        if (same) return StepResult.Unchanged
        return change(ChangeKind.APP_OP, pkg, op, before, mode, "cmd appops set $pkg $op $mode") { readOp(pkg, op) }
    }

    private suspend fun applyBucket(pkg: String, bucket: Int): StepResult {
        var before = readBucket(pkg) ?: return StepResult.Failed(StepFailure.UNREADABLE)
        // Po zdjęciu z wyjątków Doze system przelicza kubełek chwilę później
        var tries = 0
        while (before == StandbyBucket.EXEMPTED.value && tries++ < 3) {
            delay(400)
            before = readBucket(pkg) ?: return StepResult.Failed(StepFailure.UNREADABLE)
        }
        if (before == bucket) return StepResult.Unchanged
        if (before == StandbyBucket.EXEMPTED.value) {
            val doze = readDoze(pkg)
            return StepResult.Failed(
                when {
                    doze == null -> StepFailure.IGNORED_BY_SYSTEM
                    doze.first || doze.second -> StepFailure.BUCKET_EXEMPT
                    else -> StepFailure.BUCKETS_OFF
                },
            )
        }
        return change(ChangeKind.BUCKET, pkg, "", before.toString(), bucket.toString(), "am set-standby-bucket $pkg $bucket") {
            readBucket(pkg)?.toString()
        }
    }

    private suspend fun applyDoze(pkg: String, listed: Boolean): StepResult {
        val (user, system) = readDoze(pkg) ?: return StepResult.Failed(StepFailure.UNREADABLE)
        if (!listed && !user && system) return StepResult.Failed(StepFailure.SYSTEM_EXCEPTION)
        if (user == listed) return StepResult.Unchanged
        return change(
            ChangeKind.DOZE, pkg, "", dozeValue(user), dozeValue(listed),
            "cmd deviceidle whitelist ${if (listed) "+" else "-"}$pkg",
        ) { readDoze(pkg)?.first?.let(::dozeValue) }
    }

    /**
     * Wpis w dzienniku, polecenie, sprawdzenie. Wpis wycofujemy tylko wtedy, gdy na pewno nic się nie zmieniło;
     * przy przerwanym połączeniu z Shizuku zostaje, bo nie wiadomo, czy polecenie zadziałało.
     */
    private suspend fun change(
        kind: ChangeKind, key: String, detail: String, before: String, after: String, command: String, read: suspend () -> String?,
    ): StepResult {
        val previous = log.find(kind, key, detail)
        val entry = log.record(kind, key, detail, before, after)
        val r = shell.run(command)
        val now = read()
        return when {
            now == after || r.ok && now == null -> StepResult.Changed(entry)
            now == before -> {
                log.rollback(entry, previous)
                StepResult.Failed(if (r.ok) StepFailure.IGNORED_BY_SYSTEM else StepFailure.COMMAND, r.output)
            }
            // Coś się zmieniło, ale nie na to, o co prosiliśmy, albo nie wiadomo: zostaje możliwość cofnięcia
            r.ok -> StepResult.Changed(entry)
            else -> StepResult.Failed(StepFailure.COMMAND, r.output)
        }
    }

    private suspend fun readOp(pkg: String, op: String): String? =
        shell.run("cmd appops get $pkg $op").takeIf { it.ok }?.let { AppOpsParser.packageMode(it.output, op) }

    private suspend fun readBucket(pkg: String): Int? =
        shell.run("am get-standby-bucket $pkg").takeIf { it.ok }?.let { StandbyBucketParser.parseOne(it.output) }

    /** Lista „blacklist” to blokada w tle, „whitelist” to nieograniczone użycie; aplikacja jest najwyżej na jednej. */
    private suspend fun readData(pkg: String): BackgroundData? {
        val uid = uidOf(pkg)?.takeIf { it >= FIRST_APP_UID } ?: return null
        val blocked = uids("blacklist") ?: return null
        if (uid in blocked) return BackgroundData.BLOCKED
        val unrestricted = uids("whitelist") ?: return null
        return if (uid in unrestricted) BackgroundData.UNRESTRICTED else BackgroundData.ALLOWED
    }

    /** Odpowiedź: „Restrict background blacklisted UIDs: 10123 10200” albo „…: none”. */
    private suspend fun uids(list: String): Set<Int>? =
        shell.run("cmd netpolicy list restrict-background-$list").takeIf { it.ok && "UIDs:" in it.output }
            ?.output?.substringAfter("UIDs:")?.trim()?.split(Regex("\\s+"))?.mapNotNullTo(mutableSetOf()) { it.toIntOrNull() }

    private fun dataCommand(uid: Int, now: BackgroundData, target: BackgroundData) = "cmd netpolicy " + when (target) {
        BackgroundData.BLOCKED -> "add restrict-background-blacklist $uid"
        BackgroundData.UNRESTRICTED -> "add restrict-background-whitelist $uid"
        BackgroundData.ALLOWED -> "remove restrict-background-${if (now == BackgroundData.UNRESTRICTED) "whitelist" else "blacklist"} $uid"
    }

    /** Czy pakiet jest na liście użytkownika i czy na liście producenta. */
    private suspend fun readDoze(pkg: String): Pair<Boolean, Boolean>? {
        val r = shell.run("cmd deviceidle whitelist")
        // Lista zawsze zawiera usługi systemowe; pusta oznacza nieudany odczyt
        if (!r.ok) return null
        val idle = DeviceIdleParser.parse(r.output)
        if (idle.systemWhitelist.isEmpty() && idle.userWhitelist.isEmpty()) return null
        return (pkg in idle.userWhitelist) to (pkg in idle.systemWhitelist)
    }

    private fun packageGone(output: String) =
        "No UID for" in output || "non existent package" in output || "Unknown package" in output

    private suspend fun refusal(pkg: String, restricting: Boolean): StepResult.Failed? = when {
        !shell.available() -> StepResult.Failed(StepFailure.NO_SHELL)
        !PackageNames.isValid(pkg) -> StepResult.Failed(StepFailure.BAD_PACKAGE)
        restricting && protectionOf(pkg) != null -> StepResult.Failed(StepFailure.PROTECTED)
        else -> null
    }

    private suspend fun guarded(pkg: String, restricting: Boolean, block: suspend () -> StepResult): StepResult =
        exclusive { refusal(pkg, restricting) ?: block() }

    /** Zamknięcie ekranu w połowie nie może przerwać zmiany między poleceniem a sprawdzeniem wyniku. */
    private suspend fun <T> exclusive(block: suspend () -> T): T = withContext(NonCancellable) { mutex.withLock { block() } }

    private companion object {
        const val ALLOW = "allow"
        const val IGNORE = "ignore"
        const val FIRST_APP_UID = 10_000
    }
}
