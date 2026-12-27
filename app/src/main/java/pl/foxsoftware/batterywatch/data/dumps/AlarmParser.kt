package pl.foxsoftware.batterywatch.data.dumps

import pl.foxsoftware.batterywatch.data.BatteryStatsParser

/** Alarmy jednego pakietu od włączenia telefonu. */
data class AlarmStats(
    val packageName: String,
    val uid: Int,
    /** Ile razy alarm wybudził telefon ze snu. */
    val wakeups: Int,
    val runningMs: Long,
    /** Najczęściej budzący alarm (akcja albo klasa); null, gdy żaden nie budził. */
    val topTag: String?,
)

data class AlarmDump(
    /** Czas od włączenia telefonu, czyli okres, z którego są liczniki; null, gdy brak w zrzucie. */
    val uptimeMs: Long?,
    val packages: List<AlarmStats>,
)

/**
 * Parser `dumpsys alarm`, sekcja „Alarm Stats:” (AlarmManagerService, Android 12–16; wcięcia różnią się między wersjami):
 * ```
 *   Alarm Stats:
 *   u0a123:com.whatsapp +12s345ms running, 64 wakeups:
 *     +10s120ms 60 wakes 61 alarms, last -2m3s4ms:
 *       *walarm*:com.whatsapp.action.HEARTBEAT
 * ```
 */
object AlarmParser {

    private val now = Regex("""\bnowELAPSED=(\d+)""")
    private val pkgLine = Regex("""^\s*(?:\*ACTIVE\* )?(u\d+[ais]\d+|\d+):(\S+) (\S+) running, (\d+) wakeups:\s*$""")
    private val filterLine = Regex("""^\s*(?:\*ACTIVE\* )?\S+ (\d+) wakes (\d+) alarms, last \S+:\s*$""")

    fun parse(text: String): AlarmDump {
        val uptime = now.find(text)?.groupValues?.get(1)?.toLongOrNull()
        val out = LinkedHashMap<Pair<Int, String>, AlarmStats>()
        var inStats = false
        var current: Pair<Int, String>? = null
        // Pierwszy filtr pod pakietem jest najczęstszy (system sortuje je sam), jego tag jest w następnej linii
        var wantTag = false
        for (line in text.lineSequence()) {
            if (!inStats) {
                inStats = line.trim() == "Alarm Stats:"
                continue
            }
            val m = pkgLine.find(line)
            if (m != null) {
                val key = BatteryStatsParser.parseUid(m.groupValues[1]) to m.groupValues[2]
                val old = out[key]
                out[key] = AlarmStats(
                    packageName = key.second,
                    uid = key.first,
                    wakeups = (old?.wakeups ?: 0) + (m.groupValues[4].toIntOrNull() ?: 0),
                    runningMs = (old?.runningMs ?: 0) + BatteryStatsParser.parseDuration(m.groupValues[3]),
                    topTag = old?.topTag,
                )
                current = key
                wantTag = false
                continue
            }
            // Pusta linia kończy sekcję (dalej są statystyki wewnętrzne usługi)
            if (line.isBlank()) {
                if (out.isNotEmpty()) break else continue
            }
            val f = filterLine.find(line)
            if (f != null) {
                wantTag = (f.groupValues[1].toIntOrNull() ?: 0) > 0 && current?.let { out[it]?.topTag == null } == true
            } else if (wantTag) {
                current?.let { k -> out[k] = out.getValue(k).copy(topTag = shortTag(line.trim())) }
                wantTag = false
            }
        }
        return AlarmDump(uptime, out.values.sortedByDescending { it.wakeups })
    }

    private fun shortTag(tag: String) = tag.removePrefix("*walarm*:").removePrefix("*alarm*:")
}
