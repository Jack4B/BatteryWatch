package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.data.dumps.ActivityProcessesParser
import pl.foxsoftware.batterywatch.data.dumps.ActivityServicesParser
import pl.foxsoftware.batterywatch.data.dumps.AlarmParser
import pl.foxsoftware.batterywatch.data.dumps.AppOpsParser
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdleParser
import pl.foxsoftware.batterywatch.data.dumps.JobSchedulerParser
import pl.foxsoftware.batterywatch.data.dumps.PowerDumpParser
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucketParser

/**
 * Parsery zrzutów na żywo. Fragmenty z com.android.* pochodzą z emulatora Android 14 (AOSP),
 * a te z com.example.* są ułożone według kodu, który je wypisuje (Android 12–16).
 */
class DumpParsersTest {

    // --- dumpsys power ---

    private val power = """
Power Manager State:
  mWakefulness=Asleep
  mWakefulnessChanging=false

Wake Locks: size=6
  PARTIAL_WAKE_LOCK              '*alarm*' ACQ=-50s506ms (uid=1000 pid=519 ws=WorkSource{1000})
  PARTIAL_WAKE_LOCK              '*job*r/com.example.sync/.SyncJob' ACQ=-1m18s343ms LONG (uid=1000 pid=1700 ws=WorkSource{10234 com.example.sync})
  PARTIAL_WAKE_LOCK              'It's (odd)' ACQ=-2s10ms (uid=10300 pid=4000)
  PARTIAL_WAKE_LOCK              'chain' ACQ=-5s0ms (uid=1000 pid=9 ws=WorkSource{} WorkChain{(10301, tag), (1000)})
  SCREEN_BRIGHT_WAKE_LOCK        'WindowManager' ON_AFTER_RELEASE ACQ=-3m2s1ms (uid=1000 pid=1700 ws=WorkSource{10400 com.example.video})
  PARTIAL_WAKE_LOCK              'frozen' DISABLED ACQ=-9m0s0ms (uid=10500 pid=77)

Suspend Blockers: size=5
  PowerManagerService.WakeLocks: ref count=1 [unknown: (12-27 10:05:00.094)]
""".trimIndent()

    @Test
    fun powerWakeLocks() {
        val d = PowerDumpParser.parse(power)
        assertEquals("Asleep", d.wakefulness)
        assertEquals(5, d.wakeLocks.size)
        val job = d.wakeLocks[1]
        assertEquals("*job*r/com.example.sync/.SyncJob", job.tag)
        assertEquals(78_343L, job.heldMs)
        assertTrue(job.long)
        assertEquals("za zadanie odpowiada aplikacja, a nie system", 10234, job.blamedUid)
        assertFalse(d.wakeLocks[0].long)
        assertEquals("It's (odd)", d.wakeLocks[2].tag)
        assertEquals(10300, d.wakeLocks[2].blamedUid)
        assertEquals(10301, d.wakeLocks[3].blamedUid)
        assertFalse(d.wakeLocks[4].partial)
        assertTrue("wyłączonej blokady nie liczymy", d.wakeLocks.none { it.tag == "frozen" })
    }

    // --- dumpsys deviceidle ---

    private val idle = """
  Settings:
    inactive_to=+30m0s0ms
  Whitelist (except idle) system apps:
    com.android.providers.calendar
    com.android.emergency
  Whitelist system apps:
    com.android.shell
    com.android.emergency
  Removed from whitelist system apps:
    com.android.emergency
  Whitelist user apps:
    com.example.chat
    com.example.sync
  Whitelist (except idle) all app ids:
    2000
    10044
  mLightEnabled=true  mDeepEnabled=true
  mState=IDLE_MAINTENANCE mLightState=OVERRIDE
""".removePrefix("\n")

    @Test
    fun deviceIdle() {
        val d = DeviceIdleParser.parse(idle)
        assertEquals("IDLE_MAINTENANCE", d.deepState)
        assertEquals("OVERRIDE", d.lightState)
        assertTrue(d.deepIdle && d.lightIdle)
        assertEquals("bez „except idle” i bez zdjętych przez użytkownika", setOf("com.android.shell"), d.systemWhitelist)
        assertEquals(setOf("com.example.chat", "com.example.sync"), d.userWhitelist)
    }

    @Test
    fun deviceIdleShortList() {
        val d = DeviceIdleParser.parse("system-excidle,com.android.a,10010\nsystem,com.android.shell,2000\nuser,com.example.chat,10123\n")
        assertEquals(setOf("com.example.chat"), d.userWhitelist)
        assertEquals(setOf("com.android.a", "com.android.shell"), d.systemWhitelist)
        assertNull(d.deepState)
        assertFalse(d.deepIdle)
    }

    // --- dumpsys alarm ---

    private val alarm = """
Current Alarm Manager state:
  nowRTC=1798365950399=2026-12-27 10:05:50.399 nowELAPSED=36000000

  Alarm Stats:
  *ACTIVE* 1000:android 0 running, 3 wakeups:
    *ACTIVE* 0 3 wakes 1 alarms, last -50s399ms:
      *alarm*:TIME_TICK
  u0a234:com.example.chat +12s345ms running, 64 wakeups:
    +1s0ms 0 wakes 200 alarms, last -1s:
      *alarm*:com.example.chat.TICK
    +10s120ms 60 wakes 61 alarms, last -2m3s4ms:
      *walarm*:com.example.chat.HEARTBEAT
  u10a234:com.example.chat +1s0ms running, 7 wakeups:
    +1s0ms 7 wakes 7 alarms, last -1s:
      *walarm*:com.example.chat.HEARTBEAT

  Alarm manager stats:
    u0a999:not.a.package 5s running, 999 wakeups:
""".trimIndent()

    @Test
    fun alarmStats() {
        val d = AlarmParser.parse(alarm)
        assertEquals(36_000_000L, d.uptimeMs)
        assertEquals("sekcja kończy się pustą linią", 3, d.packages.size)
        val chat = d.packages.first()
        assertEquals("com.example.chat", chat.packageName)
        assertEquals(10234, chat.uid)
        assertEquals(64, chat.wakeups)
        assertEquals(12_345L, chat.runningMs)
        assertEquals("tag z alarmu, który budzi, a nie z pierwszego", "com.example.chat.HEARTBEAT", chat.topTag)
        assertEquals("profil służbowy osobno", 1_010_234, d.packages[1].uid)
    }

    // --- dumpsys jobscheduler ---

    private val jobs = """
Registered 3 jobs:
  JOB #1000/808: ed96696 android/com.android.server.MountServiceIdler
    Num failures: 0
  JOB #u0a234/7: 6b0dd7a com.example.sync/androidx.work.impl.background.systemjob.SystemJobService
    Num failures: 5
  JOB @androidx.work.systemjobscheduler@#u0a234/8: 6b0dd7b com.example.sync/androidx.work.impl.background.systemjob.SystemJobService
    Num failures: 2

  Current stats at 2026-12-27-10-00-00 (-25m0s0ms) over +30m0s0ms:
    Max concurrency: 9 total, 4 foreground

    u0a234 / com.example.sync:
      3% 14x pending 1% 12x active 2x active-top (active)
      10x successful_finish, 2x timeout
    u0a300 / com.example.news:
      1% 1x pending 1% 1x active
      1x constraints

  Historical stats at 2026-12-27-09-30-00 (-55m0s0ms) over +30m0s0ms:
    Max concurrency: 2 total, 0 foreground

    u0a234 / com.example.sync:
      1% 5x pending 1% 6x active
      5x successful_finish, 1x timeout_abandoned

  Job history:
     -1m2s START-P: #u0a234/7 com.example.sync/.X 99x active
""".trimIndent()

    @Test
    fun jobStats() {
        val d = JobSchedulerParser.parse(jobs)
        assertEquals("okresy z obu sekcji", 3_600_000L, d.periodMs)
        val sync = d.packages.first()
        assertEquals("com.example.sync", sync.packageName)
        assertEquals(10234, sync.uid)
        assertEquals("starty z obu sekcji, bez oczekiwania i bez historii", 20, sync.runs)
        assertEquals(3, sync.timeouts)
        assertEquals(15, sync.stopReasons["successful_finish"])
        assertEquals("zadanie w przestrzeni nazw też liczymy", 5, sync.maxFailures)
        assertEquals(1, d.packages.first { it.packageName == "com.example.news" }.runs)
    }

    /** Tak wygląda Android 14 tuż po uruchomieniu: nagłówek bez wcięcia i bez żadnych wpisów. */
    @Test
    fun jobStatsEmptyAndroid14() {
        val d = JobSchedulerParser.parse(
            "Current stats at 2026-12-27-10-04-51 (-1m0s505ms) over +1m0s505ms:\n  Max concurrency: 0 total, 0 foreground\n  \n\nPending queue:\n  None\n",
        )
        assertEquals(60_505L, d.periodMs)
        assertTrue(d.packages.isEmpty())
    }

    // --- dumpsys activity services / processes ---

    private val services = """
  User 0 active services:
  * ServiceRecord{8ea440 u0 android.ext.services/.notification.Assistant}
    packageName=android.ext.services
    app=null
    createTime=-1m3s650ms startingBgTimeout=--
  * ServiceRecord{5a3f u0 com.example.nav/.TrackService c:com.example.nav}
    packageName=com.example.nav
    app=ProcessRecord{9c1 1234:com.example.nav/u0a123}
    isForeground=true foregroundId=7 types=0x00000008 foregroundNoti=Notification()
    createTime=-3h2m1s4ms startingBgTimeout=--
    * IntentBindRecord{dae9eca CREATE}:
  Restarting services:
  * Restarting ServiceRecord{77 u10 com.example.sync/.SyncService}
    app=null
    restartCount=4 restartDelay=-2s nextRestartTime=+10s crashCount=2
"""

    @Test
    fun runningServices() {
        val s = ActivityServicesParser.parse(services)
        assertEquals(3, s.size)
        assertFalse("proces nie działa", s[0].running)
        val nav = s[1]
        assertTrue(nav.foreground && nav.running)
        assertEquals(".TrackService", nav.name)
        assertEquals(3 * 3_600_000L + 2 * 60_000 + 1_004, nav.ageMs)
        assertEquals(10, s[2].userId)
        assertEquals(4, s[2].restarts)
        assertEquals(2, s[2].crashes)
    }

    @Test
    fun crashingProcesses() {
        val p = ActivityProcessesParser.parse(
            """
  Time since processes crashed:
    Process com.example.sync uid 10234: last crashed 5m3s ago
    Process com.example.once uid 10235: last crashed 9m3s ago
  First time processes crashed and counts:
    Process com.example.sync uid 10234: first crashed 1h2m3s ago; crashes since then: 4
  Bad processes:
    Bad process com.example.sync:remote uid 10234: crashed at time 1234567
""",
        )
        assertEquals(4, p.first { it.processName == "com.example.sync" }.crashes)
        assertEquals(1, p.first { it.processName == "com.example.once" }.crashes)
        val bad = p.first { it.bad }
        assertEquals("com.example.sync", bad.packageName)
    }

    // --- am get-standby-bucket, appops get ---

    @Test
    fun standbyBuckets() {
        assertEquals(mapOf("com.example.a" to 10, "com.example.b" to 45), StandbyBucketParser.parseAll("com.example.a: 10\ncom.example.b: 45\njunk\n"))
        assertEquals(40, StandbyBucketParser.parseOne("40\n"))
        assertNull("błąd to nie kubełek", StandbyBucketParser.parseOne("Error: non existent package"))
        assertNull(StandbyBucketParser.parseOne(""))
        assertEquals(StandbyBucket.RARE, StandbyBucket.of(40))
        assertNull(StandbyBucket.of(null))
        assertTrue("wyjątku nie da się ustawić", StandbyBucket.EXEMPTED !in StandbyBucket.selectable)
    }

    @Test
    fun appOpsModes() {
        val op = "RUN_ANY_IN_BACKGROUND"
        assertEquals("default", AppOpsParser.packageMode("No operations.\nDefault mode: allow\n", op))
        assertEquals("ignore", AppOpsParser.packageMode("RUN_ANY_IN_BACKGROUND: ignore; time=+1h2m ago\n", op))
        assertEquals("default", AppOpsParser.packageMode("RUN_ANY_IN_BACKGROUND: default\n", op))
        assertEquals("tryb pakietu, nie uid", "ignore", AppOpsParser.packageMode("Uid mode: $op: allow\n$op: ignore\n", op))
        assertEquals("default", AppOpsParser.packageMode("Uid mode: $op: ignore\n", op))
        assertNull("nierozpoznane wyjście", AppOpsParser.packageMode("Error: No UID for com.x in user 0", op))
        assertNull(AppOpsParser.packageMode("", op))
    }

    // --- odporność ---

    /** Producent może zmienić format albo uciąć zrzut w dowolnym miejscu; parser ma wtedy dać mniej danych, a nie wyjątek. */
    @Test
    fun truncatedAndGarbledDumpsDoNotThrow() {
        for (dump in listOf(power, idle, alarm, jobs, services)) {
            val variants = (0..dump.length step 7).map { dump.take(it) } +
                dump.replace(Regex("""\d+"""), "99999999999999999999") + dump.replace("=", "") + "Can't find service: x"
            for (t in variants) {
                PowerDumpParser.parse(t)
                DeviceIdleParser.parse(t)
                AlarmParser.parse(t)
                JobSchedulerParser.parse(t)
                ActivityServicesParser.parse(t)
                ActivityProcessesParser.parse(t)
                StandbyBucketParser.parseAll(t)
                AppOpsParser.packageMode(t, "WAKE_LOCK")
            }
        }
    }
}
