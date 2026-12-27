package pl.foxsoftware.batterywatch.data.dumps

import pl.foxsoftware.batterywatch.data.BatteryStatsParser

data class RunningService(
    val packageName: String,
    /** Klasa usługi, np. ".sync.SyncService". */
    val name: String,
    val userId: Int,
    val foreground: Boolean,
    /** Proces usługi żyje; false = system czeka z ponownym uruchomieniem. */
    val running: Boolean,
    val ageMs: Long?,
    /** Ile razy system uruchamiał usługę ponownie po zabiciu procesu. */
    val restarts: Int,
    val crashes: Int,
)

/**
 * Parser `dumpsys activity services` (ActiveServices/ServiceRecord, Android 12–16):
 * ```
 *   * ServiceRecord{5a3f u0 com.app/.SyncService c:com.app}
 *     packageName=com.app
 *     app=ProcessRecord{9c1 1234:com.app/u0a123}
 *     isForeground=true foregroundId=7 types=0x00000001 foregroundNoti=…
 *     createTime=-3h2m1s4ms startingBgTimeout=--
 *     restartCount=4 restartDelay=-2s nextRestartTime=+10s crashCount=2
 * ```
 */
object ActivityServicesParser {

    private val record = Regex("""^\s*\* (?:Restarting |Pending |Destroying )?ServiceRecord\{\S+ u(\d+) ([^/\s]+)/([^\s}:]+)""")
    private val created = Regex("""^\s*createTime=-?(\S+)""")
    private val restart = Regex("""^\s*restartCount=(\d+)\b.*?\bcrashCount=(\d+)""")

    fun parse(text: String): List<RunningService> {
        val out = LinkedHashMap<String, RunningService>()
        var key: String? = null
        for (line in text.lineSequence()) {
            val r = record.find(line)
            if (r != null) {
                val (user, pkg, name) = r.destructured
                key = "$user/$pkg/$name"
                // Usługa czekająca na restart bywa wypisana drugi raz na osobnej liście
                out.putIfAbsent(key, RunningService(pkg, name, user.toIntOrNull() ?: 0, false, false, null, 0, 0))
                continue
            }
            val k = key ?: continue
            val s = out.getValue(k)
            val t = line.trimStart()
            when {
                t.startsWith("app=") -> out[k] = s.copy(running = t.startsWith("app=ProcessRecord{"))
                t.startsWith("isForeground=") -> out[k] = s.copy(foreground = t.startsWith("isForeground=true"))
                t.startsWith("createTime=") ->
                    out[k] = s.copy(ageMs = created.find(line)?.let { BatteryStatsParser.parseDuration(it.groupValues[1]) })
                t.startsWith("restartCount=") -> restart.find(line)?.let { m ->
                    out[k] = s.copy(restarts = m.groupValues[1].toIntOrNull() ?: 0, crashes = m.groupValues[2].toIntOrNull() ?: 0)
                }
            }
        }
        return out.values.toList()
    }
}

/** Proces, który się wykładał. [bad]: system przestał go uruchamiać, bo padał raz za razem. */
data class CrashingProcess(val processName: String, val uid: Int, val crashes: Int, val bad: Boolean) {
    /** Procesy pomocnicze mają nazwę „pakiet:nazwa”. */
    val packageName get() = processName.substringBefore(':')
}

/**
 * Parser `dumpsys activity processes`, sekcje o awariach (AppErrors.dumpLPr):
 * ```
 *   Time since processes crashed:
 *     Process com.app uid 10123: last crashed 5m3s ago
 *   First time processes crashed and counts:
 *     Process com.app uid 10123: first crashed 1h2m3s ago; crashes since then: 4
 *   Bad processes:
 *     Bad process com.app:remote uid 10123: crashed at time 1234567
 * ```
 */
object ActivityProcessesParser {

    private val last = Regex("""^\s+Process (\S+) uid (\d+): last crashed """)
    private val counted = Regex("""^\s+Process (\S+) uid (\d+): first crashed .*crashes since then: (\d+)""")
    private val bad = Regex("""^\s+Bad process (\S+) uid (\d+): crashed at time """)

    fun parse(text: String): List<CrashingProcess> {
        val out = LinkedHashMap<Pair<String, Int>, CrashingProcess>()
        fun update(name: String, uid: String, f: (CrashingProcess) -> CrashingProcess) {
            val id = uid.toIntOrNull() ?: return
            val k = name to id
            out[k] = f(out[k] ?: CrashingProcess(name, id, 0, false))
        }
        for (line in text.lineSequence()) {
            counted.find(line)?.let { m ->
                val n = m.groupValues[3].toIntOrNull() ?: 1
                update(m.groupValues[1], m.groupValues[2]) { it.copy(crashes = maxOf(it.crashes, n)) }
            } ?: last.find(line)?.let { m ->
                update(m.groupValues[1], m.groupValues[2]) { it.copy(crashes = maxOf(it.crashes, 1)) }
            } ?: bad.find(line)?.let { m ->
                update(m.groupValues[1], m.groupValues[2]) { it.copy(crashes = maxOf(it.crashes, 1), bad = true) }
            }
        }
        return out.values.toList()
    }
}
