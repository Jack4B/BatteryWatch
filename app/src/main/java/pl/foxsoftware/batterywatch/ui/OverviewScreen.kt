package pl.foxsoftware.batterywatch.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.LiveBattery
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdle
import pl.foxsoftware.batterywatch.domain.BatteryCapacity
import pl.foxsoftware.batterywatch.domain.ChartScale
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.Forecast
import pl.foxsoftware.batterywatch.domain.Suspect
import pl.foxsoftware.batterywatch.domain.TimePoint
import pl.foxsoftware.batterywatch.overlay.OverlayField
import pl.foxsoftware.batterywatch.state.AnalysisRepository
import pl.foxsoftware.batterywatch.state.DiagnosisState
import pl.foxsoftware.batterywatch.state.ShizukuState
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.Tone
import pl.foxsoftware.batterywatch.ui.theme.status
import kotlin.math.abs

@Composable
fun OverviewScreen(
    onApp: (Int) -> Unit, onAllSuspects: () -> Unit, onSetup: () -> Unit, onReport: () -> Unit, onHistory: () -> Unit,
    vm: OverviewViewModel = viewModel(),
) {
    val samples by vm.live.collectAsState()
    val diagnosis by vm.diagnosis.collectAsState()
    val status by vm.status.collectAsState()
    val doze by vm.doze.collectAsState()
    val day by vm.day.collectAsState()

    // Odświeżanie tylko, gdy ten ekran jest widoczny (w tle i przy zgaszonym ekranie pętle stoją)
    RepeatWhileVisible(2_000) { vm.sampleLive() }
    RepeatWhileVisible(10_000) { vm.refreshCpu() }
    RepeatWhileVisible(15_000) { vm.refreshDoze() }
    RepeatWhileVisible(60_000) { vm.refreshDay() }
    LaunchedEffect(status.canDiagnose) { if (status.canDiagnose && diagnosis.report == null && diagnosis.error == null) vm.analyze() }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.screen)) {
        val s = samples.lastOrNull()
        if (s == null) {
            LoadingSkeleton()
            return@Column
        }
        HealthCard(s, samples, diagnosis, doze, day.forecast, status.shizuku, onSetup)
        if (status.permissions != null && !status.canDiagnose) SetupCard(onSetup, Modifier.padding(top = Spacing.gap))

        // Bez dostępu do statystyk zamiast listy jest karta konfiguracji powyżej
        if (status.canDiagnose || diagnosis.report != null || diagnosis.error != null) SectionTitle(stringResource(R.string.overview_suspects)) {
            if (diagnosis.report != null) TextButton(onClick = onAllSuspects) { Text(stringResource(R.string.overview_all)) }
        }
        val error = diagnosis.error
        when {
            error != null -> ErrorState(error.asString(), vm::analyze, onReport, onSetup = onSetup.takeIf { !status.canDiagnose })
            diagnosis.report == null -> if (status.canDiagnose) LoadingSkeleton(cards = 1)
            diagnosis.suspects.isEmpty() -> AppCard(tone = MaterialTheme.status.ok) {
                Text(stringResource(R.string.suspects_none_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.suspects_none_text), style = MaterialTheme.typography.bodySmall)
            }
            else -> AppCard(padding = Spacing.small) {
                diagnosis.suspects.take(3).forEachIndexed { i, x ->
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = Spacing.small), color = MaterialTheme.colorScheme.outlineVariant)
                    SuspectRow(x, onClick = { onApp(x.uid) })
                }
            }
        }

        SectionTitle(stringResource(R.string.overview_day)) {
            TextButton(onClick = onHistory) { Text(stringResource(R.string.tab_history)) }
        }
        TimeChart(day.level, day.from, day.to, stringResource(R.string.ch_level), { "%.0f%%".format(it) }, range = 0f..100f)

        // Na ładowarce wykres pokazuje głównie prąd ładowania (wartości ujemne), więc „Pobór” byłby mylący
        SectionTitle(
            stringResource(
                if (s.plugged != null) R.string.live_chart_title_charging else R.string.live_chart_title,
                (samples.size * 2 / 60).coerceAtLeast(1),
            ),
        )
        val unit = "%.0f mA"
        TimeChart(
            // Przerwa w odczytach (inny ekran, zgaszony telefon) urywa linię
            ChartScale.segments(samples.map { TimePoint(it.timestamp, abs(it.dischargeMa).toFloat()) }, 10_000),
            samples.first().timestamp, s.timestamp, stringResource(if (s.plugged != null) R.string.live_charge_current else R.string.live_draw),
            { unit.format(it) }, fromZero = true, minSpan = 200f,
        )
        Hint(stringResource(R.string.live_note), Modifier.padding(top = Spacing.tiny, bottom = Spacing.gap))
        OverlayCard(vm)
        ProcessesSection(vm, diagnosis)
    }
}

/** „Bateria teraz”: poziom, prąd, moc, temperatura, Doze i Shizuku w jednej karcie. */
@Composable
private fun HealthCard(
    s: LiveBattery, samples: List<LiveBattery>, diagnosis: DiagnosisState, doze: DeviceIdle?, forecast: Forecast?, shizuku: ShizukuState, onSetup: () -> Unit,
) {
    val colors = MaterialTheme.status
    val offRate = diagnosis.report?.takeIf { it.screenOffTimeMs >= AnalysisRepository.MIN_SCREEN_OFF_FOR_RATE_MS }?.screenOffPctPerHour
    // Progi jak w planie naprawy; wysoka temperatura jest ważniejsza niż wczorajsze zużycie
    val (verdict, tone) = when {
        s.temperatureC >= 45 -> R.string.health_now_hot to colors.critical
        offRate == null -> R.string.health_now_unknown to colors.neutral
        offRate > 1.5 -> R.string.health_now_bad to colors.critical
        offRate > 0.8 -> R.string.health_now_warn to colors.warning
        else -> R.string.health_now_ok to colors.ok
    }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.health_now_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Pill(stringResource(verdict), tone)
        }
        Row(Modifier.padding(top = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            LevelRing(s.levelPct, if (s.levelPct <= 15 && s.plugged == null) colors.critical.color else MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(Spacing.card))
            Column(Modifier.weight(1f)) {
                Text(
                    plugLabel(s.plugged)?.let { stringResource(R.string.live_charging_via, it) } ?: stringResource(R.string.live_on_battery),
                    style = MaterialTheme.typography.titleMedium,
                )
                // Doba historii mówi więcej niż prąd z ostatnich sekund, na który wpływa sam ten ekran
                forecast?.let {
                    val at = DateUtils.formatDateTime(
                        LocalContext.current, it.emptyAt, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY,
                    )
                    Text(stringResource(R.string.forecast, at), style = MaterialTheme.typography.bodyMedium)
                    Hint(stringResource(R.string.forecast_rate, it.pctPerHour))
                }
                offRate?.let { Hint(stringResource(R.string.plan_rate_now, it)) }
            }
        }
        // Sama etykieta „Szybkie zużycie” brzmiałaby jak wyrok na baterię, więc mówimy, co oznacza
        if (offRate != null && (verdict == R.string.health_now_bad || verdict == R.string.health_now_warn)) {
            Text(
                stringResource(R.string.health_now_drain_explained, offRate), Modifier.padding(top = Spacing.small),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Średnia z ostatnich 30 s wygładza skoki prądu
        val avgMa = samples.takeLast(15).map { it.dischargeMa }.average()
        val capacity = diagnosis.capacityMah ?: BatteryCapacity.estimate(0, s.chargeCounterUah, s.levelPct)
        val rate = capacity?.let { avgMa / it * 100 }?.takeIf { !s.charging }
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.gap)) {
            // Według kierunku prądu: na ładowarce telefon może brać więcej, niż ona daje
            Reading(stringResource(if (s.dischargeMa < 0) R.string.live_charge_current else R.string.live_draw), "${abs(s.dischargeMa)} mA", Modifier.weight(1f))
            Reading(stringResource(R.string.reading_power), s.powerMw?.let { "%.2f W".format(abs(it) / 1000) } ?: "–", Modifier.weight(1f))
            Reading(stringResource(R.string.temperature), "%.1f °C".format(s.temperatureC), Modifier.weight(1f))
        }
        if (forecast == null && rate != null && rate > 0.1) {
            Hint(stringResource(R.string.health_now_rate, rate, s.levelPct / rate), Modifier.padding(bottom = Spacing.small))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), itemVerticalAlignment = Alignment.CenterVertically) {
            val (text, t) = shizukuPill(shizuku)
            Pill(text, t, onClick = onSetup)
            doze?.let { d ->
                Pill(
                    stringResource(
                        when {
                            d.deepIdle -> R.string.doze_deep
                            d.lightIdle -> R.string.doze_light
                            else -> R.string.doze_awake
                        },
                    ),
                    if (d.deepIdle || d.lightIdle) colors.ok else colors.neutral,
                )
            }
        }
    }
}

@Composable
fun shizukuPill(s: ShizukuState): Pair<String, Tone> = when {
    s.granted -> stringResource(R.string.pill_shizuku_on) to MaterialTheme.status.shizuku
    s.running -> stringResource(R.string.pill_shizuku_ask) to MaterialTheme.status.warning
    else -> stringResource(R.string.pill_shizuku_off) to MaterialTheme.status.neutral
}

@Composable
private fun Reading(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

/** Jeden podejrzany: nazwa, najważniejszy powód i ryzyko. */
@Composable
fun SuspectRow(s: Suspect, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AppCard(modifier, onClick = onClick, padding = 0.dp, container = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.padding(horizontal = Spacing.small, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                s.protection?.let {
                    Text(
                        stringResource(R.string.suspect_protected, stringResource(it.label)), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                s.reasons.firstOrNull()?.let {
                    Text(
                        it.asString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(Spacing.small))
            Column(horizontalAlignment = Alignment.End) {
                Pill(stringResource(s.risk.label), riskTone(s.risk))
                Text(
                    stringResource(R.string.suspect_score, s.score), Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProcessesSection(vm: OverviewViewModel, diagnosis: DiagnosisState) {
    val state by vm.cpu.collectAsState()
    val current = state
    val c = current?.info
    SectionTitle(
        c?.windowSeconds?.let { stringResource(R.string.live_top_processes_window, it) }
            ?: (stringResource(R.string.live_top_processes) + (c?.windowRaw?.let { " ($it)" } ?: "")),
    )
    when {
        current == null -> LoadingSkeleton(cards = 1)
        current.unavailable -> BatterySinceChargeCard(vm, diagnosis)
        current.error != null -> AppCard { Text(current.error.asString(), style = MaterialTheme.typography.bodySmall) }
        c == null -> AppCard { Hint(stringResource(R.string.live_no_cpu)) }
        c.processes.isEmpty() -> AppCard {
            Text(
                stringResource(if (c.rawHead.isNullOrBlank()) R.string.live_cpu_empty else R.string.live_cpu_unrecognized),
                style = MaterialTheme.typography.bodySmall,
            )
            c.rawHead?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        else -> AppCard {
            c.load?.let { Hint(stringResource(R.string.live_load, it)) }
            c.processes.take(12).forEach { p ->
                KeyValueRow(p.name, "%.1f%%".format(p.totalPct), stringResource(R.string.live_process_sub, p.pid, p.userPct, p.kernelPct))
            }
        }
    }
}

/**
 * Zastępstwo, gdy system nie daje aplikacji cpuinfo: aplikacje wg zużycia baterii od ostatniego ładowania
 * (szacunek systemu z batterystats, te same dane co w Diagnozie), z czasem CPU jako szczegółem.
 */
@Composable
private fun BatterySinceChargeCard(vm: OverviewViewModel, diagnosis: DiagnosisState) {
    Hint(stringResource(R.string.live_cpu_unavailable), Modifier.padding(bottom = Spacing.small))
    val report = diagnosis.report ?: return
    val apps = report.apps.filter { it.onBatteryMah >= 1 }.sortedByDescending { it.onBatteryMah }.take(12)
    AppCard {
        if (apps.isEmpty()) {
            Hint(stringResource(R.string.live_battery_empty))
            return@AppCard
        }
        Hint(stringResource(R.string.live_battery_since_charge, FindingsEngine.fmt(report.timeOnBatteryMs)))
        apps.forEach { a ->
            val value = "%.0f mAh".format(a.onBatteryMah) + (diagnosis.capacityMah?.let { " · %.1f%%".format(a.onBatteryMah / it * 100) } ?: "")
            val cpuMs = a.cpuUserMs + a.cpuSystemMs
            val sub = stringResource(R.string.live_app_battery_sub, a.onBatteryScreenOffMah) +
                (if (cpuMs > 0) " · " + stringResource(R.string.live_app_cpu, FindingsEngine.fmt(cpuMs)) else "")
            KeyValueRow(vm.appName(a.uid), value, sub)
        }
    }
}

/** Przełącznik pływającej nakładki i wybór pokazywanych wartości; bez uprawnienia otwiera ekran „Wyświetlanie nad innymi aplikacjami”. */
@Composable
private fun OverlayCard(vm: OverviewViewModel) {
    val ctx = LocalContext.current
    val running by vm.overlayRunning.collectAsState()
    val fields by vm.overlayFields.collectAsState()
    val needPerm = stringResource(R.string.overlay_perm_needed)
    AppCard {
        SwitchRow(stringResource(R.string.overlay_title), running, sub = stringResource(R.string.overlay_desc)) { on ->
            if (on && !Settings.canDrawOverlays(ctx)) {
                vm.wantOverlayAfterPermission()
                Toast.makeText(ctx, needPerm, Toast.LENGTH_LONG).show()
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            } else {
                vm.setOverlay(on)
            }
        }
        // Wybór pól tylko przy włączonej nakładce, żeby karta była zwarta
        if (running) FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // Kompaktowy wybór: chipy z samymi jednostkami, pełna nazwa dla czytnika ekranu
            OverlayField.entries.forEach { f ->
                val checked = f in fields
                val name = stringResource(f.label)
                FilterChip(
                    selected = checked,
                    onClick = { vm.setOverlayField(f, !checked) },
                    label = { Text(f.unit) },
                    // Ostatniego zaznaczonego nie da się odznaczyć: pusty dymek nie ma sensu
                    enabled = !(checked && fields.size == 1),
                    modifier = Modifier.semantics { contentDescription = name },
                )
            }
        }
    }
}
