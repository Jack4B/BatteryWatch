package pl.foxsoftware.batterywatch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.data.CommandShell
import pl.foxsoftware.batterywatch.data.ShellResult
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.domain.AppController
import pl.foxsoftware.batterywatch.domain.BackgroundOp
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.ChangeLog
import pl.foxsoftware.batterywatch.domain.ChangeStore
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.domain.StepFailure
import pl.foxsoftware.batterywatch.domain.StepResult

/** Pamięć zamiast SharedPreferences; [json] przeżywa „restart aplikacji”. */
class MemoryStore(var json: String? = null) : ChangeStore {
    override fun load() = json
    override fun save(json: String) {
        this.json = json
    }
}

/** Telefon z jedną powłoką: odpowiada tak samo jak Android 14 (sprawdzone na emulatorze). */
class FakePhone : CommandShell {
    val ops = mutableMapOf<Pair<String, String>, String>()
    val buckets = mutableMapOf<String, Int>()
    val userWhitelist = mutableSetOf<String>()
    val systemWhitelist = mutableSetOf("com.android.shell")
    val commands = mutableListOf<String>()
    /** UID -> „blacklist” albo „whitelist”. */
    val netRules = mutableMapOf<Int, String>()
    var on = true
    /** Polecenia zawierające ten tekst się nie udają. */
    var failOn: String? = null
    /** Polecenia zawierające ten tekst zwracają 0, ale nic nie robią. */
    var ignoreOn: String? = null
    var bucketsOff = false
    /** Połączenie z Shizuku zrywa się po wykonaniu polecenia. */
    var loseOn: String? = null

    override fun available() = on

    /** Stan bez poleceń odczytu, do porównania przed i po cofnięciu. „default” znaczy to samo co brak wpisu. */
    fun state() = Triple(ops.filterValues { it != "default" }, buckets.toMap(), userWhitelist.toSet())
    val writes get() = commands.filter { " set" in it || "force-stop" in it || Regex("whitelist [+-]").containsMatchIn(it) }

    private fun bucket(pkg: String) = if (bucketsOff || pkg in userWhitelist || pkg in systemWhitelist) 5 else buckets[pkg]

    override suspend fun run(command: String): ShellResult {
        commands += command
        if (!on) return ShellResult(-1, "", lost = true)
        failOn?.let { if (it in command) return ShellResult(255, "Security exception: denied") }
        ignoreOn?.let { if (it in command) return ShellResult(0, "") }
        val a = command.split(" ")
        val result = when {
            command.startsWith("cmd appops get") -> ok(ops[a[3] to a[4]]?.let { "${a[4]}: $it\n" } ?: "No operations.\nDefault mode: allow\n")
            command.startsWith("cmd appops set") -> ok("").also { ops[a[3] to a[4]] = a[5] }
            command.startsWith("am get-standby-bucket") -> bucket(a[2])?.let { ok("$it\n") } ?: ShellResult(255, "non existent package")
            command.startsWith("am set-standby-bucket") -> {
                require(a[3].toInt() in 10..50) { "system odrzuca kubełek ${a[3]}" }
                if (a[2] !in userWhitelist && a[2] !in systemWhitelist) buckets[a[2]] = a[3].toInt()
                ok("")
            }
            command == "cmd deviceidle whitelist" ->
                ok(systemWhitelist.joinToString("\n") { "system,$it,2000" } + "\n" + userWhitelist.joinToString("\n") { "user,$it,10001" })
            command.startsWith("cmd deviceidle whitelist +") -> ok("Added").also { userWhitelist += a[3].drop(1) }
            command.startsWith("cmd deviceidle whitelist -") -> ok("Removed").also { userWhitelist -= a[3].drop(1) }
            command.startsWith("am force-stop") -> ok("")
            // Odpowiedzi jak w NetworkPolicyManagerShellCommand; nowa zasada UID zastępuje poprzednią
            command.startsWith("cmd netpolicy list restrict-background-") ->
                ok("Restrict background ${a[3].substringAfterLast('-')}ed UIDs: " + (netRules.filterValues { it == a[3].substringAfterLast('-') }.keys.joinToString(" ").ifEmpty { "none" }) + "\n")
            command.startsWith("cmd netpolicy add") -> ok("").also { netRules[a[4].toInt()] = a[3].substringAfterLast('-') }
            command.startsWith("cmd netpolicy remove") -> ok("").also { netRules.remove(a[4].toInt(), a[3].substringAfterLast('-')) }
            else -> error("nieznane polecenie: $command")
        }
        loseOn?.let {
            if (it in command) {
                on = false
                return ShellResult(-1, "", lost = true)
            }
        }
        return result
    }

    private fun ok(out: String) = ShellResult(0, out)
}

class AppControllerTest {

    private val pkg = "com.example.app"
    private val phone = FakePhone().apply { buckets[pkg] = 10 }
    private val store = MemoryStore()
    private var now = 1_000L
    private val log = ChangeLog(store) { now++ }
    private val protected = mutableSetOf<String>()
    private val apps = AppController(phone, log) { if (it in protected) ProtectionReason.KEYBOARD else null }

    private fun undoAll() = runBlocking {
        log.changes.value.sortedByDescending { it.id }.forEach { assertNull(apps.undo(it)) }
    }

    @Test
    fun safeProfileAndUndo() = runBlocking {
        val before = phone.state()
        val r = apps.restrict(pkg, RestrictionProfile.SAFE)
        assertTrue(r.failures.isEmpty())
        assertEquals("ignore", phone.ops[pkg to "RUN_ANY_IN_BACKGROUND"])
        assertEquals(40, phone.buckets[pkg])
        assertTrue("bez zatrzymywania", phone.commands.none { "force-stop" in it })
        assertEquals(2, log.changes.value.size)
        undoAll()
        assertEquals(before, phone.state())
        assertTrue(log.changes.value.isEmpty())
    }

    /** Pełny zestaw na aplikacji z wyjątkiem Doze: po cofnięciu wraca także kubełek 5, którego nie da się ustawić. */
    @Test
    fun strongProfileAndUndoRestoresEverything() = runBlocking {
        phone.userWhitelist += pkg
        phone.ops[pkg to "RUN_IN_BACKGROUND"] = "foreground"
        val before = phone.state()
        val r = apps.restrict(pkg, RestrictionProfile.STRONG)
        assertTrue(r.failures.toString(), r.failures.isEmpty())
        assertEquals(true, r.stopped)
        assertTrue(pkg !in phone.userWhitelist)
        assertEquals("ignore", phone.ops[pkg to "RUN_IN_BACKGROUND"])
        assertEquals(45, phone.buckets[pkg])
        assertEquals("zatrzymanie na końcu", "am force-stop $pkg", phone.commands.last())
        undoAll()
        assertEquals(before, phone.state())
    }

    /** Kubełek 5 w starym wpisie: dawniej cofnięcie wysyłało niedozwolone `set-standby-bucket 5`. */
    @Test
    fun undoOfExemptedBucketUsesNearestAllowed() = runBlocking {
        val c = log.record(ChangeKind.BUCKET, pkg, "", "5", "45")
        assertNull(apps.undo(c))
        assertEquals("am set-standby-bucket $pkg 10", phone.commands.last())
    }

    /** Bez znajomości stanu nie zmieniamy nic, bo nie byłoby do czego wrócić. */
    @Test
    fun unreadableStateMeansNoChange() = runBlocking {
        phone.failOn = " get"
        assertEquals(StepFailure.UNREADABLE, (apps.setBucket(pkg, StandbyBucket.RARE) as StepResult.Failed).reason)
        assertEquals(StepFailure.UNREADABLE, (apps.setOp(pkg, BackgroundOp.RUN_ANY, false) as StepResult.Failed).reason)
        assertTrue(phone.writes.isEmpty())
        assertTrue(log.changes.value.isEmpty())
    }

    @Test
    fun protectedAppIsNeverRestrictedButCanBeUndone() = runBlocking {
        val change = (apps.setOp(pkg, BackgroundOp.RUN_ANY, false) as StepResult.Changed).change
        protected += pkg
        phone.commands.clear()
        val results = listOf(
            apps.restrict(pkg, RestrictionProfile.SAFE).failures.single(),
            apps.restrict(pkg, RestrictionProfile.STRONG).failures.single(),
            apps.setBucket(pkg, StandbyBucket.RESTRICTED), apps.setDozeException(pkg, false),
            apps.setOp(pkg, BackgroundOp.WAKE_LOCK, false), apps.forceStop(pkg),
        )
        assertTrue(results.all { it is StepResult.Failed && it.reason == StepFailure.PROTECTED })
        assertTrue("żadnego polecenia zmieniającego", phone.writes.isEmpty())
        assertNull(apps.undo(change))
    }

    @Test
    fun partialFailureKeepsUndoForWhatChanged() = runBlocking {
        phone.failOn = "set-standby-bucket"
        val r = apps.restrict(pkg, RestrictionProfile.SAFE)
        assertEquals(1, r.changes.size)
        assertEquals(StepFailure.COMMAND, r.failures.single().reason)
        assertEquals(listOf(ChangeKind.APP_OP), log.changes.value.map { it.kind })
    }

    /** Kubełek 5 ma dwie przyczyny: wyjątek tej aplikacji albo kubełki wyłączone w całym telefonie. */
    @Test
    fun exemptBucketSaysWhy() = runBlocking {
        phone.userWhitelist += pkg
        assertEquals(StepFailure.BUCKET_EXEMPT, apps.restrict(pkg, RestrictionProfile.SAFE).failures.single().reason)
        phone.userWhitelist -= pkg
        phone.bucketsOff = true
        assertEquals(StepFailure.BUCKETS_OFF, apps.restrict(pkg, RestrictionProfile.SAFE).failures.single().reason)
        assertTrue(phone.commands.none { it.startsWith("am set-standby-bucket") })
    }

    /** Kod wyjścia 0 to za mało: przed uznaniem sukcesu sprawdzamy stan. */
    @Test
    fun silentlyIgnoredCommandIsAFailure() = runBlocking {
        phone.ignoreOn = "appops set"
        assertEquals(StepFailure.IGNORED_BY_SYSTEM, (apps.setOp(pkg, BackgroundOp.RUN, false) as StepResult.Failed).reason)
        assertTrue(log.changes.value.isEmpty())
    }

    /** Shizuku padło zaraz po poleceniu: nie wiadomo, czy zadziałało, więc możliwość cofnięcia zostaje. */
    @Test
    fun lostConnectionKeepsUndo() = runBlocking {
        phone.loseOn = "appops set"
        assertTrue(apps.setOp(pkg, BackgroundOp.RUN_ANY, false) is StepResult.Failed)
        val c = log.changes.value.single()
        assertEquals("nie cofamy bez Shizuku", StepFailure.NO_SHELL, apps.undo(c)!!.reason)
        assertEquals(1, log.changes.value.size)
        phone.on = true
        phone.loseOn = null
        assertNull(apps.undo(c))
        assertTrue(phone.state().first.isEmpty())
    }

    @Test
    fun repeatedChangeReturnsToTheOriginalState() = runBlocking {
        phone.buckets[pkg] = 20
        apps.setBucket(pkg, StandbyBucket.RARE)
        apps.setBucket(pkg, StandbyBucket.RESTRICTED)
        assertEquals("20", log.changes.value.single().before)
        undoAll()
        assertEquals(20, phone.buckets[pkg])
    }

    @Test
    fun manufacturerDozeExceptionIsLeftAlone() = runBlocking {
        phone.systemWhitelist += pkg
        assertEquals(StepFailure.SYSTEM_EXCEPTION, (apps.setDozeException(pkg, false) as StepResult.Failed).reason)
        assertTrue(phone.writes.isEmpty())
    }

    @Test
    fun hostilePackageNameNeverReachesTheShell() = runBlocking {
        val evil = "com.a;reboot"
        assertEquals(StepFailure.BAD_PACKAGE, (apps.setBucket(evil, StandbyBucket.RARE) as StepResult.Failed).reason)
        assertEquals(StepFailure.BAD_PACKAGE, apps.undo(Change(1, ChangeKind.APP_OP, evil, "WAKE_LOCK", "allow", "ignore", 1))!!.reason)
        assertNull(apps.read(evil))
        assertTrue(phone.commands.isEmpty())
    }

    /** Tryb z uszkodzonego zapisu nie może trafić do polecenia. */
    @Test
    fun hostileModeInLogFallsBackToDefault() = runBlocking {
        assertNull(apps.undo(Change(1, ChangeKind.APP_OP, pkg, "WAKE_LOCK", "allow; reboot", "ignore", 1)))
        assertEquals("cmd appops set $pkg WAKE_LOCK default", phone.commands.last())
        assertEquals(StepFailure.COMMAND, apps.undo(Change(2, ChangeKind.APP_OP, pkg, "CAMERA; reboot", "allow", "ignore", 1))!!.reason)
    }

    @Test
    fun readReportsCurrentLimits() = runBlocking {
        phone.userWhitelist += pkg
        phone.ops[pkg to "WAKE_LOCK"] = "ignore"
        val c = apps.read(pkg)!!
        assertEquals(StandbyBucket.EXEMPTED, c.bucket)
        assertEquals(true, c.dozeUser)
        assertEquals(false, c.allowed[BackgroundOp.WAKE_LOCK])
        assertEquals(true, c.allowed[BackgroundOp.RUN_ANY])
        phone.on = false
        assertNull(apps.read(pkg))
    }

    @Test
    fun backgroundDataRemembersUnrestrictedAccess() = runBlocking<Unit> {
        val phone = FakePhone().apply { netRules[10123] = "whitelist" }
        val log = ChangeLog(MemoryStore())
        val apps = AppController(phone, log, { 10123 }) { null }
        assertTrue(apps.setBackgroundData("com.example.app", allowed = false) is StepResult.Changed)
        assertEquals("blacklist", phone.netRules[10123])
        assertEquals(StepResult.Unchanged, apps.setBackgroundData("com.example.app", allowed = false))
        assertNull(apps.undo(log.changes.value.single()))
        assertEquals("whitelist", phone.netRules[10123])
        assertTrue(log.changes.value.isEmpty())
    }

    @Test
    fun backgroundDataRespectsProtectionAndFailures() = runBlocking<Unit> {
        val phone = FakePhone()
        val log = ChangeLog(MemoryStore())
        val protected = AppController(phone, log, { 10123 }) { ProtectionReason.UNKNOWN }
        assertEquals(StepFailure.PROTECTED, (protected.setBackgroundData("com.example.app", false) as StepResult.Failed).reason)
        val apps = AppController(phone, log, { 10123 }) { null }
        phone.ignoreOn = "netpolicy add"
        assertEquals(StepFailure.IGNORED_BY_SYSTEM, (apps.setBackgroundData("com.example.app", false) as StepResult.Failed).reason)
        assertTrue(log.changes.value.isEmpty())
        val system = AppController(phone, log, { 1000 }) { null }
        assertEquals("UID systemowy", StepFailure.UNREADABLE, (system.setBackgroundData("com.example.app", false) as StepResult.Failed).reason)
    }
}
