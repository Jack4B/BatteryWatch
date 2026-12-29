package pl.foxsoftware.batterywatch.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.ChargeSample
import pl.foxsoftware.batterywatch.notify.Notifications
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status
import pl.foxsoftware.batterywatch.data.ChargeSession
import pl.foxsoftware.batterywatch.data.ChargerInfo
import pl.foxsoftware.batterywatch.domain.ChargeNote
import pl.foxsoftware.batterywatch.domain.ChargingAnalyzer
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChargingScreen(vm: ChargingViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val active by vm.active.collectAsState()
    val settings by vm.settings.collectAsState()
    val ctx = LocalContext.current

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun ensureNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !Notifications.allowed(ctx)) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        ensureNotifications()
        vm.refresh(full = true)
    }
    // Odświeżanie co 10 s tylko, gdy ekran jest widoczny; po powrocie z tła od razu
    RepeatWhileVisible(ChargingMonitorInterval) { vm.refresh() }
    // Po starcie/zatrzymaniu usługi przeładuj od razu
    LaunchedEffect(active) { vm.refresh(full = active == null) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        MonitorCard(
            charger = state.charger,
            active = active != null,
            activeSince = state.sessions.firstOrNull { it.id == active }?.startTs,
            autoMonitor = settings.autoMonitor,
            autoStartFailedAt = settings.autoStartFailedAt,
            onStart = { ensureNotifications(); vm.startMonitor() },
            onStop = vm::stopMonitor,
            onAuto = vm::setAutoMonitor,
        )

        val d = state.detail
        if (d != null) SessionSection(d)
        state.charger?.let { BatteryInfoCard(it, state.avgCapacityMah, state.capacitySessions) }
        AlertsCard(settings, vm)

        if (d == null) {
            SectionTitle(stringResource(R.string.ch_sessions))
            Text(stringResource(R.string.ch_no_sessions), style = MaterialTheme.typography.bodySmall)
            return@Column
        }

        SectionTitle(stringResource(R.string.ch_history))
        AppCard(padding = 0.dp) {
            Column(Modifier.padding(vertical = 4.dp)) {
                state.sessions.forEach { session ->
                    SessionRow(session, selected = session.id == d.session.id, onClick = { vm.select(session.id) })
                }
            }
        }
        if (!d.session.active) {
            Row(Modifier.padding(top = 8.dp)) {
                TextButton(onClick = { vm.select(null) }) { Text(stringResource(R.string.ch_show_latest)) }
                TextButton(onClick = { vm.delete(d.session.id) }) { Text(stringResource(R.string.ch_delete_session)) }
            }
        }
        ExportCsvButton("charging", vm::export, Modifier.padding(top = 8.dp))
    }
}

/** Wynik wybranej sesji: liczby, uwagi i wykres. */
@Composable
private fun SessionSection(d: ChargingDetail) {
    val s = d.summary
    SectionTitle(
        if (d.session.active) stringResource(R.string.ch_current)
        else stringResource(R.string.ch_session_from, dateTime(d.session.startTs)),
    )
    if (s == null) {
        Text(stringResource(R.string.ch_collecting), style = MaterialTheme.typography.bodySmall)
    } else {
        TileRow {
            StatTile(
                stringResource(R.string.ch_level), "${s.startLevel}→${s.endLevel}%", Modifier.weight(1f),
                duration(s.durationMs) + (plugLabel(d.session.plug)?.let { " · $it" } ?: ""),
            )
            StatTile(
                stringResource(R.string.ch_rate),
                s.pctPerHour?.let { "%.0f %%/h".format(it) } ?: "–",
                Modifier.weight(1f),
                s.etaFullMs?.let { stringResource(R.string.ch_eta_full, duration(it)) }
                    ?: s.timeTo80Ms?.let { stringResource(R.string.ch_to80, duration(it)) },
            )
        }
        TileRow {
            StatTile(
                stringResource(R.string.ch_added),
                "%.0f mAh".format(s.mahAdded),
                Modifier.weight(1f),
                s.estimatedCapacityMah?.let { stringResource(R.string.ch_capacity_sub, it) }
                    ?: stringResource(if (s.mahFromCounter) R.string.ch_counter else R.string.ch_from_current),
            )
            StatTile(
                stringResource(R.string.ch_power), if (s.peakPowerW > 0) "%.1f W".format(s.peakPowerW) else "–", Modifier.weight(1f),
                stringResource(R.string.ch_power_sub, s.avgPowerW, s.peakCurrentMa),
            )
        }
        TileRow {
            StatTile(
                stringResource(R.string.temperature),
                "%.1f °C".format(s.maxTempC),
                Modifier.weight(1f),
                stringResource(R.string.ch_temp_sub, s.avgTempC) +
                    if (s.minutesAbove40C >= 1) " · >40 °C: %.0f min".format(s.minutesAbove40C) else "",
            )
            StatTile(
                stringResource(R.string.screen_on),
                "%.0f%%".format(s.screenOnFraction * 100),
                Modifier.weight(1f),
                if (s.minutesAtFull >= 1) stringResource(R.string.ch_at_full, duration((s.minutesAtFull * 60_000).toLong()))
                else stringResource(R.string.ch_of_charging_time),
            )
        }
        d.notes.forEach { NoteCard(it) }
    }

    if (d.samples.size >= 2) {
        SectionTitle(stringResource(R.string.ch_course))
        var metric by rememberSaveable { mutableStateOf(ChargingMetric.LEVEL) }
        ChipRow(ChargingMetric.entries.map { it.ordinal to stringResource(it.label) }, metric.ordinal) { metric = ChargingMetric.entries[it] }
        val series = remember(d.samples, metric) { ChargingAnalyzer.series(d.samples, metric.value) }
        val spec = metric.format
        TimeChart(
            series, d.samples.first().timestamp, d.samples.last().timestamp, stringResource(metric.label), { spec.format(it) },
            Modifier.padding(top = Spacing.small), fromZero = metric.fromZero, minSpan = metric.minSpan,
        )
    }
}

@Composable
private fun AlertsCard(settings: ChargingSettings, vm: ChargingViewModel) {
    SectionTitle(stringResource(R.string.ch_alerts))
    AppCard {
        val off = stringResource(R.string.off)
        Text(stringResource(R.string.ch_notify_at), style = MaterialTheme.typography.bodyLarge)
        ChipRow(listOf(0 to off, 80 to "80%", 85 to "85%", 90 to "90%", 100 to "100%"), settings.targetLevel, vm::setTargetLevel)
        Text(stringResource(R.string.ch_temp_alarm), Modifier.padding(top = Spacing.gap), style = MaterialTheme.typography.bodyLarge)
        ChipRow(listOf(0 to off, 40 to "40 °C", 42 to "42 °C", 45 to "45 °C"), settings.tempAlarmC, vm::setTempAlarm)
        SwitchRow(
            stringResource(R.string.ch_summary), settings.summary, Modifier.padding(top = Spacing.small),
            sub = stringResource(R.string.ch_summary_sub), onChange = vm::setSummary,
        )
    }
}

/** Co pokazać na wykresie przebiegu ładowania. */
private enum class ChargingMetric(
    val label: Int, val format: String, val fromZero: Boolean, val minSpan: Float, val value: (ChargeSample) -> Float,
) {
    LEVEL(R.string.ch_level, "%.0f%%", false, 5f, { it.levelPct.toFloat() }),
    POWER(R.string.ch_power, "%.1f W", true, 5f, { it.powerW.toFloat() }),
    CURRENT(R.string.ch_metric_current, "%.0f mA", true, 500f, { it.currentMa.toFloat() }),
    TEMPERATURE(R.string.temperature, "%.1f °C", false, 5f, { it.temperatureC.toFloat() }),
    VOLTAGE(R.string.ch_metric_voltage, "%.0f mV", false, 200f, { it.voltageMv.toFloat() }),
}

private const val ChargingMonitorInterval = 10_000L

@Composable
private fun MonitorCard(
    charger: ChargerInfo?,
    active: Boolean,
    activeSince: Long?,
    autoMonitor: Boolean,
    autoStartFailedAt: Long,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onAuto: (Boolean) -> Unit,
) {
    AppCard(tone = if (active) MaterialTheme.status.ok else null) {
        Column {
            val title = when {
                active -> activeSince?.let { stringResource(R.string.ch_monitor_active_since, time(it)) }
                    ?: stringResource(R.string.ch_monitor_active)
                charger?.connected == true -> stringResource(R.string.ch_plugged_monitor_off, plugLabel(charger.plugged).orEmpty())
                else -> stringResource(R.string.ch_unplugged)
            }
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                when {
                    active -> stringResource(R.string.ch_active_desc)
                    charger?.connected == true -> stringResource(R.string.ch_battery_status, stringResource(charger.statusLabel))
                    autoMonitor -> stringResource(R.string.ch_auto_desc)
                    else -> stringResource(R.string.ch_manual_desc)
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (active) {
                    OutlinedButton(onClick = onStop) { Text(stringResource(R.string.stop)) }
                } else {
                    Button(onClick = onStart, enabled = charger?.connected == true) { Text(stringResource(R.string.ch_monitor_now)) }
                }
            }
            SwitchRow(stringResource(R.string.ch_auto_start), autoMonitor, Modifier.padding(top = 8.dp), onChange = onAuto)
            if (autoMonitor && autoStartFailedAt > 0 && !active) {
                Text(
                    stringResource(R.string.ch_auto_blocked, dateTime(autoStartFailedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun BatteryInfoCard(c: ChargerInfo, avgCapacity: Int?, capacitySessions: Int) {
    SectionTitle(stringResource(R.string.ch_battery_charger))
    AppCard {
        Column {
            KeyValueRow(
                stringResource(R.string.ch_power_source),
                plugLabel(c.plugged) ?: stringResource(R.string.none),
                stringResource(c.statusLabel),
            )
            c.maxChargerW?.let {
                KeyValueRow(stringResource(R.string.ch_charger_declared), "%.1f W".format(it), stringResource(R.string.ch_charger_declared_sub))
            }
            KeyValueRow(stringResource(R.string.ch_health), stringResource(c.health), c.technology)
            c.stateOfHealthPct?.let { KeyValueRow(stringResource(R.string.ch_soh), "$it%") }
            c.cycleCount?.let { KeyValueRow(stringResource(R.string.ch_cycles), "$it") }
            avgCapacity?.let {
                KeyValueRow(stringResource(R.string.ch_est_capacity), "$it mAh", pluralStringResource(R.plurals.ch_est_capacity_sub, capacitySessions, capacitySessions))
            }
        }
    }
}

@Composable
private fun NoteCard(n: ChargeNote) {
    AppCard(Modifier.padding(top = 8.dp)) {
        Column {
            Text(n.title.asString(), style = MaterialTheme.typography.titleSmall, color = severityColor(n.severity))
            Text(n.detail.asString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SessionRow(s: ChargeSession, selected: Boolean, onClick: () -> Unit) {
    val levels = if (s.startLevel != null && s.endLevel != null) "${s.startLevel}→${s.endLevel}%" else "–"
    val dur = duration((s.endTs ?: System.currentTimeMillis()) - s.startTs)
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (s.active) stringResource(R.string.ch_ongoing, dateTime(s.startTs)) else dateTime(s.startTs),
                style = MaterialTheme.typography.bodyMedium,
                color = color,
                fontWeight = if (selected) FontWeight.SemiBold else null,
            )
            Text(
                "$levels · $dur" + (plugLabel(s.plug)?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            s.maxTempC?.let { Text("%.1f °C".format(it), style = MaterialTheme.typography.bodyMedium) }
            s.peakMa?.let { Text("$it mA", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun duration(ms: Long): String {
    val min = ms / 60_000
    return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
}

private fun format(skeleton: String, ts: Long): String {
    val locale = Locale.getDefault()
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(ts))
}

private fun time(ts: Long) = format("jm", ts)
private fun dateTime(ts: Long) = format("ddMMjm", ts)
