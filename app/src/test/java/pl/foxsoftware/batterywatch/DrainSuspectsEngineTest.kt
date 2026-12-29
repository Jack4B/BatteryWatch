package pl.foxsoftware.batterywatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.CpuInfoParser
import pl.foxsoftware.batterywatch.data.DrainSplit
import pl.foxsoftware.batterywatch.data.PowerComponent
import pl.foxsoftware.batterywatch.data.TimedEntry
import pl.foxsoftware.batterywatch.data.dumps.AlarmDump
import pl.foxsoftware.batterywatch.data.dumps.AlarmStats
import pl.foxsoftware.batterywatch.data.dumps.CrashingProcess
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdle
import pl.foxsoftware.batterywatch.data.dumps.JobDump
import pl.foxsoftware.batterywatch.data.dumps.JobStats
import pl.foxsoftware.batterywatch.data.dumps.LiveWakeLock
import pl.foxsoftware.batterywatch.data.dumps.PowerDump
import pl.foxsoftware.batterywatch.data.dumps.RunningService
import pl.foxsoftware.batterywatch.domain.DeepSignals
import pl.foxsoftware.batterywatch.domain.DrainSuspectsEngine
import pl.foxsoftware.batterywatch.domain.MetricKind
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.Risk
import pl.foxsoftware.batterywatch.domain.SignalSource
import pl.foxsoftware.batterywatch.domain.Suspect
import pl.foxsoftware.batterywatch.domain.Txt

class DrainSuspectsEngineTest {

    private val hour = 3_600_000L
    private val base = BatteryStatsParser.parse(javaClass.classLoader!!.getResource("batterystats_cph2609.txt")!!.readText())
        .copy(screenOffTimeMs = 10 * hour, timeOnBatteryMs = 12 * hour, partialWakelocks = emptyList(), apps = emptyList())
    private val packages = mapOf(10001 to "com.example.a", 10002 to "com.example.b", 10003 to "com.example.c")

    private fun app(uid: Int, offMah: Double, alarms: Int = 0, components: Map<String, PowerComponent> = emptyMap()) =
        AppUsage(uid, "u0a${uid - 10000}", offMah, 0.0, offMah, 0.0, components, wakeupAlarms = alarms)

    private fun run(
        report: pl.foxsoftware.batterywatch.data.BatteryStatsReport? = base, signals: DeepSignals = DeepSignals(),
        ignored: Set<String> = emptySet(), capacity: Int? = 5000, protection: (Int) -> ProtectionReason? = { null },
    ): List<Suspect> = DrainSuspectsEngine.evaluate(report, signals, { packages[it] ?: "uid $it" }, { packages[it] }, protection, ignored, capacity)

    private fun Suspect.points(k: MetricKind) = metrics.first { it.kind == k }.points
    private fun Suspect.reasonIds() = reasons.filterIsInstance<Txt.Res>().map { it.id }

    private val everything = DeepSignals(
        power = PowerDump("Asleep", listOf(LiveWakeLock("PARTIAL_WAKE_LOCK", "x", 1000, 10001, 20 * 60_000L, true))),
        idle = DeviceIdle("ACTIVE", "ACTIVE", setOf("com.android.shell"), setOf("com.example.a", "com.example.c")),
        alarms = AlarmDump(10 * hour, listOf(AlarmStats("com.example.a", 10001, 300, 0, null))),
        jobs = JobDump(3 * hour, listOf(JobStats("com.example.a", 10001, 90, mapOf("timeout" to 3), 5))),
        services = listOf(RunningService("com.example.a", ".S", 0, true, true, 5 * hour, 0, 0)),
        crashes = emptyList(),
        buckets = mapOf("com.example.a" to 10),
        cpu = CpuInfoParser.parse("CPU usage from 10000ms to 0ms ago (2026-12-27 10:00:00.000 to 2026-12-27 10:00:10.000):\n  40% 1234/com.example.a: 30% user + 10% kernel\n"),
    )

    @Test
    fun maximumIs100AndEveryPartIsExplained() {
        val r = base.copy(
            apps = listOf(app(10001, 500.0)),
            partialWakelocks = listOf(TimedEntry("u0a1", "sync", 3 * hour, 400)),
        )
        val s = run(r, everything).single()
        assertEquals(100, s.score)
        assertEquals(Risk.HIGH, s.risk)
        assertEquals(100, MetricKind.entries.sumOf { it.max })
        assertTrue(s.metrics.all { it.fraction == 1f && it.value != null })
        assertEquals("najważniejszy powód jest pierwszy", R.string.why_drain, s.reasonIds().first())
        assertTrue(
            s.reasonIds().containsAll(
                listOf(
                    R.string.why_wakelock, R.string.why_wakelock_live, R.string.why_alarms, R.string.why_jobs, R.string.why_job_timeouts,
                    R.string.why_job_failures, R.string.why_cpu, R.string.why_doze, R.string.why_foreground_service,
                ),
            ),
        )
    }

    /** Wartość przy pasku ma tłumaczyć punkty: trwający wakelock nie może pokazać „0 s”. */
    @Test
    fun liveWakelockShowsItsOwnDuration() {
        val s = run(base.copy(apps = listOf(app(10001, 1.0))), DeepSignals(power = everything.power)).single()
        val m = s.metrics.first { it.kind == MetricKind.WAKELOCKS }
        assertEquals(10.0, m.points, 0.01)
        assertEquals(Txt.Raw("20 min"), m.value)
    }

    @Test
    fun sameInputGivesSameOrderedOutput() {
        val apps = listOf(app(10002, 100.0), app(10001, 100.0), app(10003, 200.0))
        val a = run(base.copy(apps = apps))
        assertEquals(a, run(base.copy(apps = apps.reversed())))
        assertEquals("ta sama ocena: alfabetycznie", listOf(10003, 10001, 10002), a.map { it.uid })
    }

    @Test
    fun riskThresholds() {
        // 5000 mAh, 10 h: 0,5%/h (komplet 35 punktów) to 250 mAh; alarmy 12/h to 15 punktów
        fun risk(mah: Double, alarms: Int, lockMs: Long = 0) = run(
            base.copy(apps = listOf(app(10001, mah, alarms)), partialWakelocks = listOf(TimedEntry("u0a1", "w", lockMs, 1))),
        ).singleOrNull()
        assertNull("poniżej 10 punktów nie pokazujemy", risk(60.0, 0))
        assertEquals(Risk.LOW, risk(150.0, 0)!!.risk)
        assertEquals(35, risk(250.0, 0)!!.score)
        assertEquals(Risk.MEDIUM, risk(250.0, 0)!!.risk)
        assertEquals(Risk.MEDIUM, risk(250.0, 144)!!.risk)
        assertEquals(Risk.HIGH, risk(250.0, 144, hour)!!.risk)
    }

    /** Brak źródła obniża ocenę, ale nigdy jej nie podnosi, i widać to jako „brak danych”, a nie zero. */
    @Test
    fun missingSourcesAreUnknownNotZero() {
        val r = base.copy(apps = listOf(app(10001, 250.0)))
        val without = run(r).single()
        val with = run(r, everything).single()
        assertTrue(with.score >= without.score)
        assertNull(without.metrics.first { it.kind == MetricKind.CPU }.value)
        assertNull(without.metrics.first { it.kind == MetricKind.JOBS }.value)
        assertEquals(SignalSource.entries.toSet(), DeepSignals().missing)
        assertTrue(everything.missing.isEmpty())
    }

    @Test
    fun noReportStillFindsSuspectsFromLiveDumps() {
        val s = run(report = null, signals = everything).single()
        assertEquals("com.example.a", s.packageName)
        assertNull(s.metrics.first { it.kind == MetricKind.SCREEN_OFF }.value)
    }

    @Test
    fun ignoredAppIsNotListedButCanStillBeScored() {
        val r = base.copy(apps = listOf(app(10001, 400.0), app(10002, 400.0)))
        assertEquals(listOf("com.example.b"), run(r, ignored = setOf("com.example.a")).map { it.packageName })
        val card = DrainSuspectsEngine.score(10001, "com.example.a", r, DeepSignals(), { "A" }, { null }, 5000)
        assertEquals(35, card.score)
    }

    @Test
    fun protectedAppIsListedWithReasonAndSystemUidsAreNot() {
        val r = base.copy(apps = listOf(app(10001, 400.0), app(1000, 900.0), app(1_010_002, 400.0)))
        val s = run(r) { if (it == 10001) ProtectionReason.COMPANION else null }
        assertEquals(ProtectionReason.COMPANION, s.first { it.uid == 10001 }.protection)
        assertTrue("usługi systemu (uid < 10000) nie są podejrzanymi", s.none { it.uid == 1000 })
        assertTrue("aplikacja z innego profilu jest", s.any { it.uid == 1_010_002 })
    }

    @Test
    fun dozeExceptionCountsOnlyWithRealWork() {
        val idle = DeepSignals(idle = everything.idle)
        // 40 mAh to 5,6 punktu: sam wpis na liście wyjątków nie robi z aplikacji podejrzanej
        assertTrue(run(base.copy(apps = listOf(app(10001, 40.0))), idle).isEmpty())
        val busy = run(base.copy(apps = listOf(app(10001, 200.0))), idle).single()
        assertEquals(10.0, busy.points(MetricKind.DOZE), 0.0)
        assertTrue(busy.onUserDozeWhitelist)
        val notListed = run(base.copy(apps = listOf(app(10002, 200.0))), idle).single()
        assertEquals(0.0, notListed.points(MetricKind.DOZE), 0.0)
    }

    @Test
    fun audioAndFlashlightAreNotHeldAgainstTheApp() {
        val r = base.copy(
            apps = listOf(app(10001, 300.0, components = mapOf("flashlight" to PowerComponent(290.0, hour)))),
            partialWakelocks = listOf(TimedEntry("u0a1", "AudioMix", 5 * hour, 3)),
        )
        assertTrue(run(r).isEmpty())
    }

    /** Android 12 nie dzieli zużycia: nie zgadujemy, ile z niego było w tle. */
    @Test
    fun noSplitMeansUnknownScreenOffDrain() {
        val s = run(base.copy(split = DrainSplit.NONE, apps = listOf(app(10001, 900.0, alarms = 200)))).single()
        assertNull(s.metrics.first { it.kind == MetricKind.SCREEN_OFF }.value)
        assertEquals(15, s.score)
    }

    @Test
    fun unknownCapacityUsesMeasuredDrop() {
        val r = base.copy(apps = listOf(app(10001, base.screenOffDischargeMah / 2)))
        val s = run(r, capacity = null).single()
        assertEquals(35.0, s.points(MetricKind.SCREEN_OFF), 0.0)
        val nothing = run(r.copy(screenOffDischargeMah = 0.0), capacity = null)
        assertTrue("bez pojemności i bez pomiaru nie ma czego liczyć", nothing.isEmpty())
    }

    /** Minutę po odłączeniu ładowarki jeden alarm to nie „60 na godzinę”. */
    @Test
    fun shortWindowDoesNotExaggerate() {
        val r = base.copy(timeOnBatteryMs = 60_000, screenOffTimeMs = 60_000, apps = listOf(app(10001, 1.0, alarms = 1)))
        assertTrue(run(r).isEmpty())
        val zero = base.copy(timeOnBatteryMs = 0, screenOffTimeMs = 0, apps = listOf(app(10001, 0.0)))
        assertTrue(run(zero, capacity = 0).isEmpty())
    }

    @Test
    fun crashLoopAloneIsNotEnoughToBeHigh() {
        val s = DrainSuspectsEngine.score(
            10001, "com.example.a", null, DeepSignals(crashes = listOf(CrashingProcess("com.example.a:remote", 10001, 9, true))),
            { "A" }, { null }, null,
        )
        assertEquals(6, s.score)
        assertEquals(listOf(R.string.why_restarts), s.reasonIds())
        assertFalse(s.risk == Risk.HIGH)
    }
}
