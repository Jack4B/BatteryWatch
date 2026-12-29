package pl.foxsoftware.batterywatch.data

/**
 * Parser wyjścia `dumpsys batterystats` (sekcja "Statistics since last charge").
 * Czysty Kotlin, bez zależności od Androida, żeby dało się go testować na zrzutach z telefonu.
 */

data class PowerComponent(val mah: Double, val durationMs: Long?)

data class AppUsage(
    val uid: Int,
    val uidLabel: String,
    /** Cała estymata od ostatniego ładowania (również w trakcie ładowania). */
    val totalMah: Double,
    val onBatteryScreenOnMah: Double,
    val onBatteryScreenOffMah: Double,
    val chargingMah: Double,
    /** Składowe zużycia na baterii przy zgaszonym ekranie, np. cpu, flashlight, wifi. */
    val screenOffComponents: Map<String, PowerComponent>,
    // Poniższe z bloku szczegółowego UID (czasy na baterii)
    val topMs: Long = 0,
    val fgServiceMs: Long = 0,
    val backgroundMs: Long = 0,
    val cachedMs: Long = 0,
    val wakeupAlarms: Int = 0,
    val cpuUserMs: Long = 0,
    val cpuSystemMs: Long = 0,
    val wifiRxBytes: Long = 0,
    val mobileRxBytes: Long = 0,
) {
    val onBatteryMah get() = onBatteryScreenOnMah + onBatteryScreenOffMah
}

/** Z czego wiadomo, ile aplikacja zużyła przy zgaszonym ekranie. */
enum class DrainSplit {
    /** Android 16+: system sam dzieli zużycie na ekran włączony i zgaszony. */
    SCREEN,
    /** Android 13–15: podział na pierwszy plan i tło. Tło traktujemy jak zużycie przy zgaszonym ekranie. */
    PROCESS_STATE,
    /** Android 12: tylko suma, bez podziału. Nie zgadujemy, ile z niej to tło. */
    NONE,
}

data class TimedEntry(val owner: String?, val name: String, val durationMs: Long, val count: Int)

data class BatteryStatsReport(
    val timeOnBatteryMs: Long,
    val screenOffTimeMs: Long,
    val screenOnTimeMs: Long,
    val screenOnCount: Int,
    val dischargeMah: Double,
    val screenOnDischargeMah: Double,
    val screenOffDischargeMah: Double,
    val deepDozeDischargeMah: Double,
    val lightDozeDischargeMah: Double,
    val dischargedPctLower: Int,
    val dischargedPctUpper: Int,
    val dischargedPctScreenOn: Int,
    val dischargedPctScreenOff: Int,
    val estimatedCapacityMah: Int,
    val deepIdleMs: Long,
    val lightIdleMs: Long,
    val connectivityChanges: Int,
    val fullWakelockMs: Long,
    val partialWakelockMs: Long,
    val wifiMulticastWakelockMs: Long,
    /** Udział czasu włączonego ekranu w kubełkach jasności: dark/dim/medium/light/bright -> %. */
    val brightnessPct: Map<String, Double>,
    /** Wi-Fi włączone, ale bez połączenia. null, gdy telefon nie podał stanów Wi-Fi (to nie to samo co zero). */
    val wifiDisconnectedMs: Long?,
    /** Wi-Fi wyłączone; null jak wyżej. */
    val wifiOffMs: Long? = null,
    /**
     * Udział czasu ze słabym sygnałem komórkowym, w %: "poor" + "very poor" z rozkładu RSRP,
     * a gdy go nie ma (AOSP, Pixel) "none" + "poor" z "Phone signal levels".
     */
    val cellPoorSignalPct: Double,
    /** "Signal scanning time": telefon szukał sieci (brak zasięgu). 0, gdy zrzut tego nie podaje. */
    val signalScanningMs: Long = 0,
    val bluetoothScanMs: Long,
    /** Estymata zużycia w podziale na komponenty: stan -> komponent -> wartość. Stan "total" = całość. */
    val globalPower: Map<String, Map<String, PowerComponent>>,
    val apps: List<AppUsage>,
    val partialWakelocks: List<TimedEntry>,
    val kernelWakelocks: List<TimedEntry>,
    /** Kto skanował Bluetooth. Android liczy te czasy osobno dla każdej aplikacji, bywają dłuższe niż [bluetoothScanMs]. */
    val bluetoothScans: List<TimedEntry> = emptyList(),
    val wakeupReasons: List<TimedEntry>,
    /** Chwila ostatniego resetu statystyk ("Start clock time"), czyli identyfikator cyklu ładowania; null, gdy brak. */
    val startClockTime: String? = null,
    /** Skąd pochodzi podział zużycia aplikacji na ekran włączony i zgaszony. */
    val split: DrainSplit = DrainSplit.SCREEN,
) {
    val screenOffPctPerHour: Double
        get() = perHour(dischargedPctScreenOff.toDouble(), screenOffTimeMs)
    val screenOnPctPerHour: Double
        get() = perHour(dischargedPctScreenOn.toDouble(), screenOnTimeMs)

    /**
     * Android zeruje statystyki po naładowaniu, ale mogą je wyzerować też inne aplikacje albo sam system w środku cyklu.
     * @param levelPct poziom baterii w chwili odczytu.
     * @return najwyższy możliwy poziom baterii przy zerowaniu, gdy na pewno nie było to pełne ładowanie; inaczej null.
     * Doładowania w międzyczasie mogą ten poziom tylko zawyżyć, więc nie ma fałszywych alarmów.
     */
    fun resetBelowFull(levelPct: Int?): Int? {
        // Długa praca bez żadnego spadku = telefon nie podał spadku, a nie że bateria nic nie zużyła
        if (levelPct == null || (dischargedPctUpper == 0 && timeOnBatteryMs > 3_600_000L)) return null
        return (levelPct + dischargedPctUpper).takeIf { it < CHARGED_PCT }
    }

    fun globalOnBatteryScreenOff(component: String): PowerComponent? =
        globalPower[STATE_BATTERY_SCREEN_OFF]?.get(component)

    companion object {
        /** Od tylu procent Android uznaje, że bateria została naładowana, i zaczyna statystyki od nowa. */
        private const val CHARGED_PCT = 80
        const val STATE_TOTAL = "total"
        const val STATE_BATTERY_SCREEN_ON = "on battery, screen on"
        const val STATE_BATTERY_SCREEN_OFF = "on battery, screen off/doze"
        const val STATE_CHARGING_SCREEN_ON = "not on battery, screen on"
        const val STATE_CHARGING_SCREEN_OFF = "not on battery, screen off/doze"

        fun perHour(value: Double, ms: Long): Double =
            if (ms <= 0) 0.0 else value / (ms / 3_600_000.0)
    }
}

object BatteryStatsParser {

    private val durationToken = Regex("""(\d+)(ms|d|h|m|s)(?![a-z])""")
    private const val DURATION_CHARS = """[\d dhms]+?"""

    /** "2h 11m 5s 572ms" -> ms. Zwraca 0, jeśli brak tokenów. */
    fun parseDuration(text: String): Long {
        var total = 0L
        for (m in durationToken.findAll(text)) {
            val v = m.groupValues[1].toLongOrNull() ?: 0
            total += when (m.groupValues[2]) {
                "d" -> v * 86_400_000
                "h" -> v * 3_600_000
                "m" -> v * 60_000
                "s" -> v * 1_000
                else -> v
            }
        }
        return total
    }

    /**
     * Liczby w dumpsys mogą mieć przecinek dziesiętny (locale pl) albo separatory tysięcy ("1.234,5", "1,234,567").
     * Nieczytelna liczba daje 0: jedna dziwna linia nie może wywrócić całej analizy.
     */
    fun parseNumber(text: String): Double {
        val t = text.trim()
        val last = t.lastIndexOfAny(charArrayOf(',', '.'))
        if (last < 0) return t.toDoubleOrNull() ?: 0.0
        val separators = t.count { it == ',' || it == '.' }
        // Kilka takich samych separatorów to tysiące; kilka różnych: ostatni jest dziesiętny
        val allSame = separators > 1 && t.none { (it == ',' || it == '.') && it != t[last] }
        fun digits(s: String) = s.filter { it != ',' && it != '.' }
        val normalized = if (allSame) digits(t) else digits(t.substring(0, last)) + "." + t.substring(last + 1)
        return normalized.toDoubleOrNull() ?: 0.0
    }

    /** "757,28MB" -> bajty. */
    fun parseBytes(text: String): Long {
        val m = Regex("""([\d.,]+)\s*([KMG]?B)""").find(text) ?: return 0
        val v = parseNumber(m.groupValues[1])
        val mult = when (m.groupValues[2]) {
            "KB" -> 1024.0
            "MB" -> 1024.0 * 1024
            "GB" -> 1024.0 * 1024 * 1024
            else -> 1.0
        }
        return (v * mult).toLong()
    }

    /** "u0a456" -> 10456, "u10a12" -> 1010012, "1000" -> 1000. */
    fun parseUid(label: String): Int {
        val m = uidLabel.matchEntire(label) ?: return label.toIntOrNull() ?: -1
        val user = m.groupValues[1].toIntOrNull()?.takeIf { it < 10_000 } ?: return -1
        val id = m.groupValues[3].toIntOrNull()?.takeIf { it < 100_000 } ?: return -1
        return user * 100_000 + (if (m.groupValues[2] == "a") 10_000 else 0) + id
    }

    private val uidLabel = Regex("""u(\d+)([as])(\d+)""")

    fun parse(dump: String): BatteryStatsReport {
        val all = dump.lines()
        val start = all.indexOfFirst { it.startsWith("Statistics since last charge") }
        require(start >= 0) {
            "No 'Statistics since last charge' section in dumpsys batterystats output. Output starts with: " +
                dump.take(200)
        }
        var end = all.size
        for (i in start + 1 until all.size) {
            if (all[i].isNotEmpty() && !all[i].startsWith(" ")) { end = i; break }
        }
        val lines = all.subList(start + 1, end)

        fun header(prefix: String): String? =
            lines.firstOrNull { it.startsWith("  $prefix") }?.substringAfter(prefix)

        fun headerDuration(prefix: String) = header(prefix)?.let { parseDuration(it.substringBefore("(")) } ?: 0L
        fun headerMah(prefix: String) =
            header(prefix)?.let { Regex("""([\d.,]+)\s*mAh""").find(it)?.groupValues?.get(1) }?.let(::parseNumber) ?: 0.0
        fun indentedInt(prefix: String) =
            lines.firstOrNull { it.trim().startsWith(prefix) }?.substringAfter(prefix)?.trim()?.toIntOrNull() ?: 0

        val screenOnLine = header("Screen on: ")
        val screenOnCount = screenOnLine?.let { Regex("""\)\s*(\d+)x""").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0

        // Jasność ekranu
        val brightness = mutableMapOf<String, Double>()
        val bIdx = lines.indexOfFirst { it.trim() == "Screen brightnesses:" }
        if (bIdx >= 0) {
            val r = Regex("""^\s+(dark|dim|medium|light|bright) .*\(([\d.,]+)%\)""")
            for (l in lines.drop(bIdx + 1).take(6)) {
                r.find(l)?.let { brightness[it.groupValues[1]] = parseNumber(it.groupValues[2]) }
            }
        }

        // Stany Wi-Fi. Zrzut pomija stany z zerowym czasem, więc zero jest pewne tylko wtedy, gdy podał jakikolwiek inny.
        val wifiStatesIdx = lines.indexOfFirst { it.trim() == "Wifi states:" }
        val wifiState = Regex("""^\s+(\w+) ($DURATION_CHARS) \(""")
        val wifiStates = if (wifiStatesIdx < 0) emptyMap() else lines.drop(wifiStatesIdx + 1)
            .takeWhile { !it.trimEnd().endsWith(":") }.mapNotNull { wifiState.find(it) }
            .associate { it.groupValues[1] to parseDuration(it.groupValues[2]) }
        fun wifiMs(vararg states: String) = if (wifiStates.isEmpty()) null else states.sumOf { wifiStates[it] ?: 0L }

        // Słaby sygnał komórkowy
        val rsrpIdx = lines.indexOfFirst { it.contains("Cellular Rx signal strength (RSRP):") }
        var poorPct = 0.0
        if (rsrpIdx >= 0) {
            val r = Regex("""^\s+(very poor|poor) \(.*\(([\d.,]+)%\)""")
            for (l in lines.drop(rsrpIdx + 1).take(6)) {
                r.find(l)?.let { poorPct += parseNumber(it.groupValues[2]) }
            }
        } else {
            // Format AOSP: "Phone signal levels:", potem "    none 1m 2s (0,5%) 10x", "    poor ..."
            val levelsIdx = lines.indexOfFirst { it.trim() == "Phone signal levels:" }
            if (levelsIdx >= 0) {
                val r = Regex("""^\s+(none|poor) .*\(([\d.,]+)%\)""")
                for (l in lines.drop(levelsIdx + 1).take(6)) {
                    r.find(l)?.let { poorPct += parseNumber(it.groupValues[2]) }
                }
            }
        }

        val (globalPower, apps, split) = parseEstimatedPower(lines)
        val details = parseUidDetails(lines)
        val mergedApps = apps.map { app -> details[app.uidLabel]?.let { d -> d(app) } ?: app }

        return BatteryStatsReport(
            timeOnBatteryMs = headerDuration("Time on battery: "),
            screenOffTimeMs = headerDuration("Time on battery screen off: "),
            screenOnTimeMs = headerDuration("Screen on: "),
            screenOnCount = screenOnCount,
            dischargeMah = headerMah("Discharge: "),
            screenOnDischargeMah = headerMah("Screen on discharge: "),
            screenOffDischargeMah = headerMah("Screen off discharge: "),
            deepDozeDischargeMah = headerMah("Device deep doze discharge: "),
            lightDozeDischargeMah = headerMah("Device light doze discharge: "),
            dischargedPctLower = indentedInt("Amount discharged (lower bound):"),
            dischargedPctUpper = indentedInt("Amount discharged (upper bound):"),
            dischargedPctScreenOn = indentedInt("Amount discharged while screen on:"),
            dischargedPctScreenOff = indentedInt("Amount discharged while screen off:"),
            estimatedCapacityMah = headerMah("Estimated battery capacity: ").toInt(),
            deepIdleMs = headerDuration("Device full idling: "),
            lightIdleMs = headerDuration("Device light idling: "),
            connectivityChanges = header("Connectivity changes: ")?.trim()?.toIntOrNull() ?: 0,
            fullWakelockMs = headerDuration("Total full wakelock time: "),
            partialWakelockMs = headerDuration("Total partial wakelock time: "),
            wifiMulticastWakelockMs = headerDuration("Total WiFi Multicast wakelock time: "),
            brightnessPct = brightness,
            wifiDisconnectedMs = wifiMs("disconn", "no_net", "scanning"),
            wifiOffMs = wifiMs("off"),
            cellPoorSignalPct = poorPct,
            signalScanningMs = lines.firstOrNull { it.trim().startsWith("Signal scanning time:") }
                ?.let { parseDuration(it.substringAfter("Signal scanning time:").substringBefore("(")) } ?: 0L,
            bluetoothScanMs = headerDuration("Bluetooth scan time: "),
            globalPower = globalPower,
            apps = mergedApps.sortedByDescending { it.onBatteryMah },
            partialWakelocks = parseTimedSection(lines, "All partial wake locks:", "Wake lock ", hasOwner = true),
            kernelWakelocks = parseTimedSection(lines, "All kernel wake locks:", "Kernel Wake lock ", hasOwner = false),
            bluetoothScans = parseBluetoothScans(lines),
            wakeupReasons = parseTimedSection(lines, "All wakeup reasons:", "Wakeup reason ", hasOwner = false),
            startClockTime = header("Start clock time: ")?.trim()?.takeIf { it.isNotEmpty() },
            split = split,
        )
    }

    private val stateHeader = Regex("""^\s+\((on battery|not on battery), (screen on|screen off/doze)\)\s*(.*)$""")
    // Android 12–15 dopisuje model pomiaru: "cpu: 12.3 [measured] apps: 10"
    private val globalComponent = Regex("""^\s+(\w+): ([\d.,]+)(?: \[[^]]*])? apps: [\d.,]+(?: duration: (.+))?$""")
    // Android 16: "  UID u0a1: 5", niżej linie stanów. Android 12–15: "    UID u0a1: 5 fg: 1 bg: 4 ( cpu=5 cpu:bg=4 )"
    private val uidHeader = Regex("""^ {2,6}UID (\S+): ([\d.,]+)(.*)$""")
    private val componentToken = Regex("""(\w+)=([\d.,]+)(?: \(([^)]*)\))?""")
    private val stateComponentToken = Regex("""(\w+):(bg|fgs|cached)=([\d.,]+)(?: \(([^)]*)\))?""")
    private val processState = Regex("""\b(fg|bg|fgs|cached): ([\d.,]+)""")

    private data class EstimatedPower(
        val global: Map<String, Map<String, PowerComponent>>, val apps: List<AppUsage>, val split: DrainSplit,
    )

    private fun parseEstimatedPower(lines: List<String>): EstimatedPower {
        val idx = lines.indexOfFirst { it.trim() == "Estimated power use (mAh):" }
        if (idx < 0) return EstimatedPower(emptyMap(), emptyList(), DrainSplit.NONE)

        val global = mutableMapOf<String, MutableMap<String, PowerComponent>>()
        val apps = mutableListOf<AppUsage>()
        var state = BatteryStatsReport.STATE_TOTAL
        var i = idx + 1

        // Blok "Global"
        while (i < lines.size && !uidHeader.containsMatchIn(lines[i])) {
            val l = lines[i]
            if (l.isBlank()) break
            val sh = stateHeader.find(l)
            if (sh != null) {
                state = "${sh.groupValues[1]}, ${sh.groupValues[2]}"
            } else {
                globalComponent.find(l)?.let {
                    val dur = it.groupValues[3].takeIf(String::isNotBlank)?.let(::parseDuration)
                    global.getOrPut(state) { mutableMapOf() }[it.groupValues[1]] =
                        PowerComponent(parseNumber(it.groupValues[2]), dur)
                }
            }
            i++
        }

        // Bloki UID
        var screenSplit = false
        var processSplit = false
        while (i < lines.size) {
            val l = lines[i]
            if (l.isBlank()) break
            val uh = uidHeader.find(l)
            if (uh == null) { i++; continue }
            val label = uh.groupValues[1]
            val total = parseNumber(uh.groupValues[2])
            val inline = uh.groupValues[3]
            val perState = mutableMapOf<String, Map<String, PowerComponent>>()
            i++
            while (i < lines.size && lines[i].startsWith("      ") && !uidHeader.containsMatchIn(lines[i])) {
                stateHeader.find(lines[i])?.let { sh ->
                    perState["${sh.groupValues[1]}, ${sh.groupValues[2]}"] = parseComponents(sh.groupValues[3])
                }
                i++
            }
            if (perState.isEmpty()) {
                // Starszy format: całość to zużycie na baterii, a podział jest najwyżej na pierwszy plan i tło
                val states = processState.findAll(inline.substringBefore("( ")).associate { it.groupValues[1] to parseNumber(it.groupValues[2]) }
                if (states.isNotEmpty()) processSplit = true
                val background = ((states["bg"] ?: 0.0) + (states["fgs"] ?: 0.0) + (states["cached"] ?: 0.0)).coerceAtMost(total)
                apps += AppUsage(
                    uid = parseUid(label),
                    uidLabel = label,
                    totalMah = total,
                    onBatteryScreenOnMah = total - background,
                    onBatteryScreenOffMah = background,
                    chargingMah = 0.0,
                    screenOffComponents = parseBackgroundComponents(inline.substringAfter("( ", "")),
                )
                continue
            }
            screenSplit = true
            fun sum(s: String) = perState[s]?.values?.sumOf { it.mah } ?: 0.0
            apps += AppUsage(
                uid = parseUid(label),
                uidLabel = label,
                totalMah = total,
                onBatteryScreenOnMah = sum(BatteryStatsReport.STATE_BATTERY_SCREEN_ON),
                onBatteryScreenOffMah = sum(BatteryStatsReport.STATE_BATTERY_SCREEN_OFF),
                chargingMah = sum(BatteryStatsReport.STATE_CHARGING_SCREEN_ON) + sum(BatteryStatsReport.STATE_CHARGING_SCREEN_OFF),
                screenOffComponents = perState[BatteryStatsReport.STATE_BATTERY_SCREEN_OFF] ?: emptyMap(),
            )
        }
        val split = when {
            screenSplit -> DrainSplit.SCREEN
            processSplit -> DrainSplit.PROCESS_STATE
            else -> DrainSplit.NONE
        }
        return EstimatedPower(global, apps, split)
    }

    /** "cpu=5 cpu:fg=1 cpu:bg=3 cpu:fgs=1" -> cpu = 4 (tylko praca w tle). */
    private fun parseBackgroundComponents(text: String): Map<String, PowerComponent> =
        stateComponentToken.findAll(text).groupBy { it.groupValues[1] }.mapValues { (_, tokens) ->
            PowerComponent(
                tokens.sumOf { parseNumber(it.groupValues[3]) },
                tokens.mapNotNull { m -> m.groupValues[4].takeIf(String::isNotBlank)?.let(::parseDuration) }
                    .takeIf { it.isNotEmpty() }?.sum(),
            )
        }

    /** "cpu=5.68 cpu:bg=0.612 flashlight=137 (46m 57s 934ms)" -> tylko składowe główne (bez ":"). */
    private fun parseComponents(text: String): Map<String, PowerComponent> {
        val out = mutableMapOf<String, PowerComponent>()
        for (m in componentToken.findAll(text)) {
            // Pomijamy podział na stany procesu (np. "cpu:bg=..."), bo regex \w+ nie łapie dwukropka,
            // ale dopasowałby "bg=..." z "cpu:bg=...". Sprawdzamy znak przed dopasowaniem.
            if (m.range.first > 0 && text[m.range.first - 1] == ':') continue
            out[m.groupValues[1]] = PowerComponent(
                parseNumber(m.groupValues[2]),
                m.groupValues[3].takeIf(String::isNotBlank)?.let(::parseDuration),
            )
        }
        return out
    }

    private val uidDetailHeader = Regex("""^  (u\d+[as]\d+|\d+):$""")

    /** Bloki szczegółowe "  u0a340:" z czasami stanów procesu, alarmami i ruchem sieciowym. */
    private fun parseUidDetails(lines: List<String>): Map<String, (AppUsage) -> AppUsage> {
        val out = mutableMapOf<String, (AppUsage) -> AppUsage>()
        var i = 0
        while (i < lines.size) {
            val h = uidDetailHeader.find(lines[i])
            if (h == null) { i++; continue }
            val label = h.groupValues[1]
            var top = 0L; var fgs = 0L; var bg = 0L; var cached = 0L; var alarms = 0
            var cpuU = 0L; var cpuS = 0L; var wifiRx = 0L; var mobileRx = 0L
            i++
            while (i < lines.size && (lines[i].startsWith("    ") || lines[i].isBlank())) {
                val t = lines[i].trim()
                when {
                    t.startsWith("Top for:") -> top = parseDuration(t)
                    t.startsWith("Fg Service for:") -> fgs = parseDuration(t)
                    t.startsWith("Background for:") -> bg = parseDuration(t)
                    t.startsWith("Cached for:") -> cached = parseDuration(t)
                    t.startsWith("Wakeup alarm ") ->
                        alarms += Regex(""": (\d+) times""").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    t.startsWith("Total cpu time: ") -> {
                        cpuU = parseDuration(t.substringAfter("u=").substringBefore("s="))
                        cpuS = parseDuration(t.substringAfter("s="))
                    }
                    t.startsWith("Wi-Fi network: ") -> wifiRx = parseBytes(t.substringAfter(": ").substringBefore(" received"))
                    t.startsWith("Mobile network: ") -> mobileRx = parseBytes(t.substringAfter(": ").substringBefore(" received"))
                }
                if (lines[i].isBlank() && i + 1 < lines.size && !lines[i + 1].startsWith("    ")) break
                i++
            }
            val a = alarms
            out[label] = { app ->
                app.copy(
                    topMs = top, fgServiceMs = fgs, backgroundMs = bg, cachedMs = cached, wakeupAlarms = a,
                    cpuUserMs = cpuU, cpuSystemMs = cpuS, wifiRxBytes = wifiRx, mobileRxBytes = mobileRx,
                )
            }
        }
        return out
    }

    private val bluetoothScan = Regex("""^ {4}Bluetooth Scan \(total actual realtime\): ($DURATION_CHARS) \((\d+) times\)""")

    /** Czas skanowania stoi w bloku szczegółowym UID, także aplikacji, których nie ma w szacunku zużycia. */
    private fun parseBluetoothScans(lines: List<String>): List<TimedEntry> {
        var owner: String? = null
        val out = mutableListOf<TimedEntry>()
        for (l in lines) {
            uidDetailHeader.find(l)?.let { owner = it.groupValues[1] }
            val m = bluetoothScan.find(l) ?: continue
            out += TimedEntry(owner ?: continue, "Bluetooth", parseDuration(m.groupValues[1]), m.groupValues[2].toIntOrNull() ?: 0)
        }
        return out.filter { it.durationMs > 0 }.sortedByDescending { it.durationMs }
    }

    private fun parseTimedSection(lines: List<String>, header: String, prefix: String, hasOwner: Boolean): List<TimedEntry> {
        val idx = lines.indexOfFirst { it.trim() == header }
        if (idx < 0) return emptyList()
        val r = Regex("""^\s+${Regex.escape(prefix)}(.+): ($DURATION_CHARS) \((\d+) times\)""")
        val out = mutableListOf<TimedEntry>()
        for (l in lines.drop(idx + 1)) {
            if (l.isBlank()) break
            val m = r.find(l) ?: continue
            var name = m.groupValues[1]
            var owner: String? = null
            if (hasOwner) {
                owner = name.substringBefore(' ')
                name = name.substringAfter(' ')
            }
            out += TimedEntry(owner, name, parseDuration(m.groupValues[2]), m.groupValues[3].toIntOrNull() ?: 0)
        }
        return out.sortedByDescending { it.durationMs }
    }
}
