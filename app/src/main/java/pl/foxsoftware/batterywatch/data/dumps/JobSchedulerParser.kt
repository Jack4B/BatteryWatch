package pl.foxsoftware.batterywatch.data.dumps

import pl.foxsoftware.batterywatch.data.BatteryStatsParser

/** Zadania w tle (JobScheduler, WorkManager) jednego pakietu z ostatnich godzin. */
data class JobStats(
    val packageName: String,
    val uid: Int,
    /** Ile razy zadanie wystartowało. */
    val runs: Int,
    /** Powód zakończenia -> liczba, np. successful_finish, timeout, constraints. */
    val stopReasons: Map<String, Int> = emptyMap(),
    /** Najwięcej kolejnych nieudanych prób jednego zadania: system ponawia je z opóźnieniem. */
    val maxFailures: Int = 0,
) {
    /** Zadania przerwane siłą po przekroczeniu limitu czasu. */
    val timeouts get() = (stopReasons["timeout"] ?: 0) + (stopReasons["timeout_abandoned"] ?: 0) + (stopReasons["anr"] ?: 0)
}

data class JobDump(
    /** Z jakiego okresu są liczniki startów (system trzyma ok. 3 h). */
    val periodMs: Long,
    val packages: List<JobStats>,
)

/**
 * Parser `dumpsys jobscheduler`: sekcje „Current stats” i „Historical stats” (JobPackageTracker) oraz liczniki
 * nieudanych prób przy zarejestrowanych zadaniach.
 * ```
 *     JOB #u0a123/7: 6b0dd7a com.app/androidx.work.impl.background.systemjob.SystemJobService
 *       Num failures: 5
 *   Current stats at 2026-12-27-10-00-00 (-25m3s) over +25m3s120ms:
 *     Max concurrency: 9 total, 4 foreground
 *
 *     u0a123 / com.app:
 *       3% 14x pending 1% 12x active 2x active-top (active)
 *       10x successful_finish, 2x timeout
 * ```
 */
object JobSchedulerParser {

    private val job = Regex("""^\s*JOB (?:.*?[#:@} ])?(u\d+[ais]\d+|\d+)/-?\d+: \S+ (.+?)\s*$""")
    private val failures = Regex("""^\s*Num failures: (\d+)""")
    private val stats = Regex("""^\s*(?:Current|Historical) stats at \S+ \(\S+\) over (\S+):\s*$""")
    private val entry = Regex("""^\s*(u\d+[ais]\d+|\d+) / (\S+):\s*$""")
    private val runs = Regex("""(\d+)x active(?:-top)?\b""")
    private val reason = Regex("""(\d+)x ([a-z_]+(?::\d+)?)""")
    private val component = Regex("""([A-Za-z][\w.]*)/[\w.$]+""")

    private class Acc(val uid: Int, var runs: Int = 0, val reasons: MutableMap<String, Int> = mutableMapOf(), var failures: Int = 0)

    fun parse(text: String): JobDump {
        val acc = LinkedHashMap<String, Acc>()
        var period = 0L
        var jobPkg: Pair<String, Int>? = null
        var current: Acc? = null
        var inStats = false
        for (line in text.lineSequence()) {
            stats.find(line)?.let {
                period += BatteryStatsParser.parseDuration(it.groupValues[1])
                inStats = true
                current = null
                jobPkg = null
            }
            if (!inStats) {
                val j = job.find(line)
                if (j != null) {
                    // "*sync*/com.app" i podobne nie mają komponentu: wtedy zadania nie da się przypisać
                    jobPkg = component.find(j.groupValues[2])?.let { it.groupValues[1] to BatteryStatsParser.parseUid(j.groupValues[1]) }
                } else {
                    failures.find(line)?.let { f ->
                        val (pkg, uid) = jobPkg ?: return@let
                        val n = f.groupValues[1].toIntOrNull() ?: return@let
                        acc.getOrPut(pkg) { Acc(uid) }.let { it.failures = maxOf(it.failures, n) }
                    }
                }
                continue
            }
            val e = entry.find(line)
            when {
                e != null -> current = acc.getOrPut(e.groupValues[2]) { Acc(BatteryStatsParser.parseUid(e.groupValues[1])) }
                line.trim() == "Job history:" || line.isNotEmpty() && !line.startsWith(" ") && !stats.containsMatchIn(line) -> {
                    // Koniec statystyk; „Job history” powtarza te same starty pojedynczo
                    current = null
                    inStats = false
                }
                current != null && line.isNotBlank() -> {
                    val c = current
                    if (" active" in line || "pending" in line || "active-top" in line) {
                        c.runs += runs.findAll(line).sumOf { it.groupValues[1].toIntOrNull() ?: 0 }
                    } else {
                        for (m in reason.findAll(line)) c.reasons.merge(m.groupValues[2], m.groupValues[1].toIntOrNull() ?: 0, Int::plus)
                    }
                }
            }
        }
        return JobDump(
            period,
            acc.map { (pkg, a) -> JobStats(pkg, a.uid, a.runs, a.reasons.toMap(), a.failures) }
                .sortedByDescending { it.runs },
        )
    }
}
