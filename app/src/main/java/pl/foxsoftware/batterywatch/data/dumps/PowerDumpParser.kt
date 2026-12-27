package pl.foxsoftware.batterywatch.data.dumps

import pl.foxsoftware.batterywatch.data.BatteryStatsParser

/** Wakelock trzymany w chwili odczytu. */
data class LiveWakeLock(
    /** Np. PARTIAL_WAKE_LOCK (tylko procesor) albo SCREEN_BRIGHT_WAKE_LOCK (ekran). */
    val level: String,
    val tag: String,
    /** Kto założył blokadę; dla zadań i alarmów to zwykle system (1000). */
    val ownerUid: Int,
    /** W czyim imieniu system ją trzyma (WorkSource); null, gdy właściciel działa dla siebie. */
    val workUid: Int?,
    /** Jak długo trzymana; null, gdy system tego nie podał. */
    val heldMs: Long?,
    /** System sam uznał ją za długą (trzymana ponad minutę). */
    val long: Boolean,
) {
    val partial get() = level == "PARTIAL_WAKE_LOCK"

    /** Aplikacja, którą obciąża blokada. */
    val blamedUid get() = workUid ?: ownerUid
}

data class PowerDump(val wakefulness: String?, val wakeLocks: List<LiveWakeLock>)

/**
 * Parser `dumpsys power`: wakelocki trzymane teraz.
 *
 * Fragment wyjścia (Android 12–16, PowerManagerService.WakeLock.toString):
 * ```
 *   mWakefulness=Asleep
 * Wake Locks: size=2
 *   PARTIAL_WAKE_LOCK              '*job*r/com.app/.Sync' ACQ=-1m18s343ms LONG (uid=1000 pid=1700 ws=WorkSource{10234 com.app})
 *   PARTIAL_WAKE_LOCK              'AudioMix' ACQ=-2s10ms (uid=1041 ws=WorkSource{10300})
 * ```
 */
object PowerDumpParser {

    private val wakefulness = Regex("""^\s*mWakefulness=(\w+)""")
    private val header = Regex("""^\s*Wake Locks: size=\d+""")
    // Tag może zawierać apostrofy i nawiasy, więc kończy go dopiero ostatni apostrof przed "(uid="
    private val lock = Regex("""^\s+([A-Z_?]+)\s+'(.*)'(.*?)\(uid=(\d+)(.*)$""")
    private val acquired = Regex("""ACQ=-?\+?(\S+)""")
    private val workSource = Regex("""WorkSource\{(\d+)""")
    private val workChain = Regex("""WorkChain\{\(?(\d+)""")

    fun parse(text: String): PowerDump {
        var awake: String? = null
        val locks = mutableListOf<LiveWakeLock>()
        var inLocks = false
        for (line in text.lineSequence()) {
            if (awake == null) wakefulness.find(line)?.let { awake = it.groupValues[1] }
            if (header.containsMatchIn(line)) {
                inLocks = true
                continue
            }
            if (!inLocks) continue
            val m = lock.find(line)
            if (m == null) {
                // Sekcja kończy się pustą linią albo następnym nagłówkiem
                if (line.isBlank() || !line.startsWith("  ")) inLocks = false
                continue
            }
            val (level, tag, flags, uid, rest) = m.destructured
            if (" DISABLED" in flags) continue
            locks += LiveWakeLock(
                level = level,
                tag = tag,
                ownerUid = uid.toIntOrNull() ?: continue,
                workUid = (workSource.find(rest) ?: workChain.find(rest))?.groupValues?.get(1)?.toIntOrNull(),
                heldMs = acquired.find(flags)?.let { BatteryStatsParser.parseDuration(it.groupValues[1]) },
                long = " LONG" in flags,
            )
        }
        return PowerDump(awake, locks)
    }
}
