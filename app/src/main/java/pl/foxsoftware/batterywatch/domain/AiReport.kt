package pl.foxsoftware.batterywatch.domain

import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.BatteryStatsReport
import pl.foxsoftware.batterywatch.data.ChargeSession
import pl.foxsoftware.batterywatch.data.DrainSplit
import pl.foxsoftware.batterywatch.data.PreviousCycle
import pl.foxsoftware.batterywatch.domain.FindingsEngine.fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Zmiana zrobiona w aplikacji, już opisana słowami. */
data class AiChange(val about: String?, val timestamp: Long, val title: Txt, val values: Txt, val warning: Txt? = null)

/** Dane do raportu dla AI. Null i puste listy = brak danych: raport mówi o tym wprost, zamiast podawać zero. */
data class AiReportInput(
    val appVersion: String,
    val phone: String,
    val android: String,
    /** O co pyta użytkownik; puste = ogólna analiza. */
    val question: String,
    val analyzedAt: Long,
    val report: BatteryStatsReport,
    val suspects: List<Suspect>,
    val signals: DeepSignals,
    val plan: RepairPlan?,
    val previousCycle: PreviousCycle?,
    val device: DeviceSnapshot,
    val temperatureC: Double?,
    val capacityMah: Int?,
    val stateOfHealthPct: Int?,
    val cycleCount: Int?,
    /** Pakiety z odebraną pracą w tle; null = nie wiadomo. */
    val restricted: Set<String>?,
    /** Pakiety oznaczone „Nie ruszaj”. */
    val trusted: Set<String>,
    val protection: Map<Int, ProtectionReason>,
    val changes: List<AiChange>,
    val days: List<DaySummary>,
    val sessions: List<ChargeSession>,
    /** Użytkownik Androida, którego dotyczy raport. Aplikacje z innych profili zostają bez nazwy. */
    val userId: Int,
    /** Poziom baterii, przy którym wyzerowano statystyki bez pełnego ładowania; null = zwykły cykl. */
    val resetBelowFull: Int? = null,
    val nights: List<NightSummary> = emptyList(),
)

/**
 * Raport do wklejenia w rozmowę z dowolnym asystentem AI: najpierw polecenie i zasady, potem dane.
 * Aplikacja niczego nie wysyła, a odpowiedzi nie wykonuje: użytkownik sam przenosi tekst i sam decyduje o zmianach.
 *
 * Nazwy aplikacji i wakelocków nadają ich autorzy, więc są tu obcym tekstem: tracą znaki Markdowna i nowe linie,
 * a polecenie każe traktować je jako dane.
 *
 * @param text tłumaczy [Txt] na język aplikacji.
 * @param redact usuwa dane osobowe (konta w tagach synchronizacji, adresy e-mail).
 */
class AiReport(
    private val input: AiReportInput,
    private val nameOf: (Int) -> String,
    private val packageOf: (Int) -> String?,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val redact: (String) -> String,
    private val text: (Txt) -> String,
) {
    private val r = input.report

    /** Nazwy aplikacji z innych profili (praca, Private Space) mogą wystąpić w opisach ustaleń. */
    private val hiddenNames: List<String> =
        (r.apps.map { it.uid } + input.suspects.map { it.uid } + r.bluetoothScans.mapNotNull { e -> e.owner?.let(BatteryStatsParser::parseUid) }).distinct().filterNot(::own).map(nameOf).sortedByDescending { it.length }

    fun markdown(): String = buildString {
        append("# ").append(t(R.string.ai_doc_title)).append("\n\n")
        section(R.string.ai_task_title) { append(t(R.string.ai_task)) }
        input.question.trim().takeIf { it.isNotEmpty() }?.let { q ->
            section(R.string.ai_question_title) { append(redact(q).lines().joinToString("\n") { "> $it" }) }
        }
        section(R.string.ai_rules_title) { append(t(R.string.ai_rules)) }
        section(R.string.ai_tools_title) { append(t(R.string.ai_tools)) }
        section(R.string.ai_phone_title) { phone() }
        section(if (input.resetBelowFull == null) R.string.ai_cycle_title else R.string.ai_cycle_title_reset) { cycle() }
        section(R.string.ai_settings_title) { settings() }
        section(R.string.diag_tab_suspects) { suspects() }
        section(R.string.ai_apps_title) { apps() }
        components()
        wakeups()
        running()
        section(R.string.plan_title) { plan() }
        section(R.string.ai_changes_title) { changes() }
        section(R.string.ai_days_title) { days() }
        if (input.nights.isNotEmpty()) section(R.string.ai_nights_title) { nights() }
        if (input.sessions.isNotEmpty()) section(R.string.ai_charging_title) { charging() }
        section(R.string.ai_gaps_title) { gaps() }
        section(R.string.ai_preset_title) {
            append(t(R.string.ai_preset)).append("\n\n```json\n").append(PresetParser.SAMPLE).append("\n```")
        }
    }.trimEnd() + "\n"

    private fun StringBuilder.phone() {
        item(R.string.ai_phone_model, safe(input.phone))
        item(R.string.ai_phone_android, safe(input.android))
        item(R.string.ai_phone_app, input.appVersion)
        item(R.string.ai_phone_level, input.device.levelPct?.let { t(R.string.value_pct, it.toDouble()) })
        item(R.string.ai_phone_temp, input.temperatureC?.let { t(R.string.ai_celsius, it) })
        item(R.string.ai_phone_capacity, input.capacityMah?.let { t(R.string.value_mah, it.toDouble()) })
        item(R.string.ai_phone_soh, input.stateOfHealthPct?.let { t(R.string.value_pct, it.toDouble()) })
        item(R.string.ai_phone_cycles, input.cycleCount?.toString())
    }

    private fun StringBuilder.cycle() {
        item(R.string.ai_analyzed, dateTime(input.analyzedAt))
        item(R.string.diag_on_battery, fmt(r.timeOnBatteryMs) + ", " + t(R.string.diag_dropped, r.dischargedPctLower, r.dischargedPctUpper))
        item(R.string.screen_on, "${fmt(r.screenOnTimeMs)}, ${rate(r.screenOnPctPerHour, r.screenOnTimeMs)}, ${r.screenOnCount}×")
        item(R.string.screen_off, "${fmt(r.screenOffTimeMs)}, ${rate(r.screenOffPctPerHour, r.screenOffTimeMs)} (${t(R.string.diag_norm)})")
        item(R.string.diag_deep_sleep, fmt(r.deepIdleMs) + " " + t(R.string.diag_of_screen_off, fmt(r.screenOffTimeMs)))
        input.previousCycle?.let { item(R.string.ai_previous_cycle, "${t(R.string.value_pct_per_hour_1, it.offPctPerHour)} (${date(it.analyzedAt)})") }
        item(R.string.diag_weak_cell, t(R.string.diag_pct_time, r.cellPoorSignalPct))
        if (r.signalScanningMs > 0) item(R.string.ai_searching_network, fmt(r.signalScanningMs))
        item(R.string.diag_conn_changes, r.connectivityChanges.toString())
        item(R.string.diag_wifi_disc, r.wifiDisconnectedMs?.let(::fmt))
        item(R.string.diag_wifi_off, r.wifiOffMs?.let(::fmt))
        item(R.string.diag_multicast, fmt(r.wifiMulticastWakelockMs))
        item(R.string.diag_bt_scan, fmt(r.bluetoothScanMs))
    }

    private fun StringBuilder.settings() {
        val d = input.device
        item(R.string.change_timeout, d.screenOffTimeoutMs?.let(::fmt))
        item(R.string.act_auto_brightness, onOff(d.autoBrightness))
        item(R.string.act_wifi_scan, onOff(d.wifiScanAlways))
        item(R.string.act_bt_scan, onOff(d.bleScanAlways))
        d.power.forEach { (s, on) -> item(s.label, onOff(on)) }
        d.saverLevel?.let { item(R.string.power_saver, if (it > 0) t(R.string.value_pct, it.toDouble()) else t(R.string.value_off)) }
        d.screenOffGestures?.let { item(R.string.ai_gestures, onOff(it)) }
        d.activeSims?.let { item(R.string.ai_sims, it.toString()) }
    }

    private fun StringBuilder.suspects() {
        append(t(R.string.ai_suspects_intro)).append("\n\n")
        if (input.suspects.isEmpty()) return line(t(R.string.suspects_none_text))
        for (s in input.suspects.take(MAX_SUSPECTS)) {
            append("- **").append(app(s.uid)).append("**")
            s.packageName?.takeIf { own(s.uid) }?.let { append(" (`").append(safe(it)).append("`)") }
            append(": ").append(t(R.string.suspect_score, s.score)).append(", ").append(t(s.risk.label)).append(". ")
            line(s.reasons.joinToString(" ") { foreign(it) })
            val metrics = s.metrics.mapNotNull { m -> m.value?.let { "${t(m.kind.label)}: ${foreign(it)}" } }
            if (metrics.isNotEmpty()) line("  " + metrics.joinToString("; "))
            line("  " + t(R.string.ai_state, state(s.uid, s.packageName) + (s.bucket?.let { ", " + t(R.string.ai_bucket, t(it.label)) } ?: "")))
        }
    }

    private fun StringBuilder.apps() {
        when (r.split) {
            DrainSplit.NONE -> append(t(R.string.suspects_no_split)).append("\n\n")
            DrainSplit.PROCESS_STATE -> append(t(R.string.suspects_background_split)).append("\n\n")
            DrainSplit.SCREEN -> Unit
        }
        val apps = r.apps.filter { it.onBatteryMah >= 1 }.sortedByDescending { it.onBatteryMah }.take(MAX_APPS)
        if (apps.isEmpty()) return line(t(R.string.no_data))
        table(
            listOf(R.string.ai_col_app, R.string.ai_col_package, R.string.ai_col_total, R.string.ai_col_off, R.string.ai_col_background, R.string.ai_col_mostly, R.string.ai_col_state),
            apps.map { a ->
                listOf(
                    app(a.uid), packageOf(a.uid)?.takeIf { own(a.uid) }?.let(::safe) ?: "–", number(a.onBatteryMah), if (r.split == DrainSplit.NONE) "–" else number(a.onBatteryScreenOffMah),
                    fmt(a.backgroundMs), mostly(a), state(a.uid, packageOf(a.uid)),
                )
            },
        )
    }

    private fun mostly(a: AppUsage) = a.topScreenOffComponent()?.let(::safe) ?: "–"

    private fun StringBuilder.components() {
        val off = r.globalPower[BatteryStatsReport.STATE_BATTERY_SCREEN_OFF].orEmpty().filter { it.value.mah >= 1 }
        if (off.isEmpty()) return
        section(R.string.ai_components_title) {
            for ((name, c) in off.entries.sortedByDescending { it.value.mah }.take(MAX_ROWS)) line("- ${safe(name)}: ${number(c.mah)} mAh")
        }
    }

    private fun StringBuilder.wakeups() {
        if (r.partialWakelocks.isNotEmpty()) section(R.string.diag_app_wakelocks) {
            for (e in r.partialWakelocks.sortedByDescending { it.durationMs }.take(MAX_ROWS)) {
                val uid = e.owner?.let { BatteryStatsParser.parseUid(it) }
                val tag = if (uid == null || own(uid)) " `${safe(e.name)}`" else ""
                line("- ${uid?.let(::app) ?: "?"}$tag: ${fmt(e.durationMs)}, ${e.count}×${uid?.let(::untouchable).orEmpty()}")
            }
        }
        if (r.bluetoothScans.isNotEmpty()) section(R.string.diag_bt_scan_apps) {
            append(t(R.string.diag_bt_scan_note)).append("\n\n")
            for (e in r.bluetoothScans.take(MAX_ROWS)) {
                val uid = e.owner?.let { BatteryStatsParser.parseUid(it) } ?: continue
                val pkg = packageOf(uid)?.takeIf { own(uid) }?.let { " (`${safe(it)}`)" }.orEmpty()
                line("- ${app(uid)}$pkg: ${fmt(e.durationMs)}, ${e.count}×${untouchable(uid)}")
            }
        }
        for ((title, entries) in listOf(R.string.diag_kernel_wakelocks to r.kernelWakelocks, R.string.diag_wakeup_reasons to r.wakeupReasons)) {
            if (entries.isNotEmpty()) section(title) {
                for (e in entries.sortedByDescending { it.durationMs }.take(MAX_ROWS)) line("- `${safe(e.name)}`: ${fmt(e.durationMs)}, ${e.count}×")
            }
        }
    }

    private fun StringBuilder.running() {
        val services = input.signals.services.orEmpty().filter { it.userId == input.userId && it.foreground && it.running }
        if (services.isNotEmpty()) section(R.string.diag_services) {
            for (s in services.sortedByDescending { it.ageMs ?: 0 }.take(MAX_ROWS)) {
                line("- `${safe(s.packageName)}` ${safe(s.name)}" + (s.ageMs?.let { ": " + fmt(it) } ?: ""))
            }
        }
        input.signals.cpu?.processes?.takeIf { it.isNotEmpty() }?.let { cpu ->
            section(R.string.metric_cpu) {
                for (p in cpu.sortedByDescending { it.totalPct }.take(5)) line("- `${safe(p.name)}`: ${t(R.string.value_pct, p.totalPct)}")
            }
        }
    }

    private fun StringBuilder.plan() {
        val p = input.plan
        if (p == null || (p.steps.isEmpty() && p.info.isEmpty())) return line(t(R.string.plan_empty))
        append(t(R.string.ai_plan_intro)).append("\n\n")
        for (s in p.steps) {
            val f = s.finding
            append(if (s.done) "- [x] " else "- [ ] ").append("**").append(foreign(f.title)).append("**")
            f.gainPctPerHour?.let { append(" (").append(t(R.string.plan_gain, it)).append(")") }
            append(". ").append(foreign(f.detail)).append('\n')
        }
        for (f in p.info) append("- **").append(foreign(f.title)).append("**. ").append(foreign(f.detail)).append('\n')
    }

    private fun StringBuilder.changes() {
        if (input.changes.isEmpty()) return line(t(R.string.ai_changes_none))
        for (c in input.changes.sortedByDescending { it.timestamp }.take(MAX_CHANGES)) {
            line("- ${date(c.timestamp)}: " + listOfNotNull(c.about?.let(::safe), text(c.title), text(c.values), c.warning?.let(text)).joinToString(", "))
        }
    }

    private fun StringBuilder.days() {
        if (input.days.isEmpty()) return line(t(R.string.no_data))
        table(
            listOf(R.string.ai_col_day, R.string.ai_col_drop, R.string.ai_col_off_rate, R.string.ai_col_screen_h, R.string.ai_col_charges, R.string.ai_col_max_temp),
            input.days.take(MAX_DAYS).map { d ->
                listOf(
                    d.date.toString() + if (d.partial) " " + t(R.string.ai_partial_day) else "",
                    d.dropPct.toString(), d.screenOffPctPerHour?.let { t(R.string.value_pct_per_hour_1, it) } ?: "–",
                    t(R.string.ai_hours, d.screenOnHours), d.charges.toString(), t(R.string.ai_celsius, d.maxTempC),
                )
            },
        )
    }

    private fun StringBuilder.nights() {
        for (n in input.nights.take(MAX_NIGHTS)) {
            line("- ${n.date}: " + t(R.string.ai_night, n.dropPct, n.batteryHours, n.pctPerHour, n.screenOnMinutes))
        }
    }

    private fun StringBuilder.charging() {
        for (s in input.sessions.take(MAX_SESSIONS)) {
            val levels = if (s.startLevel != null && s.endLevel != null) "${s.startLevel}→${s.endLevel}%" else null
            val parts = listOfNotNull(
                levels, s.endTs?.let { fmt(it - s.startTs) }, s.peakMa?.let { t(R.string.ai_peak_current, it) },
                s.maxTempC?.let { t(R.string.ai_peak_temp, it) },
            )
            line("- ${date(s.startTs)}: ${parts.joinToString(", ")}")
        }
    }

    private fun StringBuilder.gaps() {
        val gaps = buildList {
            input.resetBelowFull?.let { add(t(R.string.ai_gap_reset, it)) }
            if (r.timeOnBatteryMs < SHORT_CYCLE_MS) add(t(R.string.ai_gap_short, fmt(r.timeOnBatteryMs)))
            input.signals.missing.takeIf { it.isNotEmpty() }?.let { m -> add(t(R.string.ai_gap_sources, m.joinToString(", ") { t(it.label) })) }
            if (input.restricted == null) add(t(R.string.ai_gap_restricted))
            add(t(R.string.ai_gap_estimates))
        }
        gaps.forEach { line("- $it") }
    }

    /** Czy aplikację wolno ruszać i co już z nią zrobiono: bez tego AI doradzałoby ograniczanie telefonu albo klawiatury. */
    private fun state(uid: Int, pkg: String?): String {
        val protection = input.protection[uid]
        return when {
            !own(uid) -> t(R.string.ai_state_protected, t(ProtectionReason.OTHER_PROFILE.label))
            protection != null -> t(R.string.ai_state_protected, t(protection.label))
            pkg != null && pkg in input.trusted -> t(R.string.ai_state_trusted)
            pkg != null && pkg in input.restricted.orEmpty() -> t(R.string.ai_state_restricted)
            input.restricted == null -> t(R.string.value_unknown)
            else -> t(R.string.ai_state_free)
        }
    }

    /** Dopisek przy aplikacji, której nie wolno proponować do ograniczenia; pusty, gdy wolno. */
    private fun untouchable(uid: Int): String {
        val pkg = packageOf(uid)
        return if (uid in input.protection || (pkg != null && pkg in input.trusted)) " (" + state(uid, pkg) + ")" else ""
    }

    private fun own(uid: Int) = uid / 100_000 == input.userId || uid < 10_000

    private fun app(uid: Int): String = if (own(uid)) safe(nameOf(uid)) else t(R.string.ai_other_profile_app)

    private fun t(id: Int, vararg args: Any?): String = text(Txt.Res(id, args.toList()))

    /** Zdanie z reguł aplikacji, które może mieć w środku nazwy nadane przez kogoś innego. */
    private fun foreign(value: Txt): String {
        var out = text(value)
        for (name in hiddenNames) out = out.replace(name, t(R.string.ai_other_profile_app))
        return redact(out).replace(whitespace, " ").trim()
    }

    /** Cudza nazwa: jedna linia, bez znaków, które rozbiłyby tabelę albo udawały nagłówek. */
    private fun safe(value: String): String =
        redact(value).replace(whitespace, " ").replace(markup, "").trim().let { if (it.length > MAX_NAME) it.take(MAX_NAME - 1) + "…" else it }

    private fun rate(value: Double, ms: Long) = if (ms > 0) t(R.string.value_pct_per_hour_1, value) else "–"
    private fun number(v: Double) = "%.0f".format(java.util.Locale.ROOT, v)
    private fun onOff(v: Boolean?) = v?.let { t(if (it) R.string.value_on else R.string.value_off) }
    private fun date(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    private fun dateTime(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).toLocalDateTime().withSecond(0).withNano(0).toString().replace('T', ' ')

    private fun StringBuilder.line(s: String) { append(s).append('\n') }

    private fun StringBuilder.item(label: Int, value: String?) = line("- ${t(label)}: ${value ?: t(R.string.value_unknown)}")

    private fun StringBuilder.section(title: Int, body: StringBuilder.() -> Unit) {
        append("## ").append(t(title)).append("\n\n").append(buildString(body).trimEnd()).append("\n\n")
    }

    private fun StringBuilder.table(header: List<Int>, rows: List<List<String>>) {
        line(header.joinToString(" | ", "| ", " |") { t(it) })
        line(header.joinToString("|", "|", "|") { "---" })
        for (row in rows) line(row.joinToString(" | ", "| ", " |"))
    }

    companion object {
        /** Krócej na baterii = wnioski o %/h są niepewne. */
        const val SHORT_CYCLE_MS = 3 * 3_600_000L
        private const val MAX_SUSPECTS = 12
        private const val MAX_APPS = 15
        private const val MAX_ROWS = 10
        private const val MAX_CHANGES = 20
        private const val MAX_DAYS = 7
        private const val MAX_NIGHTS = 7
        private const val MAX_SESSIONS = 5
        private const val MAX_NAME = 80
        private val whitespace = Regex("""\s+""")
        private val markup = Regex("""[|`*#\[\]]""")
    }
}
