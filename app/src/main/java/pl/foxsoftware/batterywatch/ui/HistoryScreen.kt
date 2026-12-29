package pl.foxsoftware.batterywatch.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.DaySummary
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.NightSummary
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(vm: HistoryViewModel = viewModel()) {
    var hours by rememberSaveable { mutableIntStateOf(24) }
    val history by vm.state.collectAsState()
    LaunchedEffect(hours) { vm.load(hours) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                24 to stringResource(R.string.hist_24h),
                72 to stringResource(R.string.hist_3d),
                168 to stringResource(R.string.hist_7d),
                720 to stringResource(R.string.hist_30d),
            ).forEach { (h, label) ->
                FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text(label) })
            }
        }
        val h = history
        if (h == null) {
            LoadingSkeleton(Modifier.padding(top = Spacing.gap))
            return@Column
        }
        val samples = h.samples
        if (samples.isEmpty()) {
            EmptyState(stringResource(R.string.hist_empty_title), stringResource(R.string.hist_empty_note))
            return@Column
        }
        val stats = h.stats
        val first = samples.firstOrNull()?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.timestamp)) }
        Text(
            if (first != null) stringResource(R.string.hist_samples_since, samples.size, first)
            else stringResource(R.string.hist_samples, samples.size),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        TileRow(Modifier.padding(top = 12.dp)) {
            StatTile(
                stringResource(R.string.screen_off),
                stats.screenOffPctPerHour?.let { "%.1f%%/h".format(it) } ?: "–",
                Modifier.weight(1f),
                stringResource(R.string.hist_from_hours, stats.screenOffHours),
            )
            StatTile(
                stringResource(R.string.screen_on),
                stats.screenOnPctPerHour?.let { "%.1f%%/h".format(it) } ?: "–",
                Modifier.weight(1f),
                stringResource(R.string.hist_from_hours, stats.screenOnHours),
            )
        }
        SectionTitle(stringResource(R.string.ch_level))
        TimeChart(h.levelSeries, h.from, h.to, stringResource(R.string.ch_level), { "%.0f%%".format(it) }, range = 0f..100f)
        Hint(stringResource(R.string.chart_hint), Modifier.padding(top = Spacing.tiny))

        SectionTitle(stringResource(R.string.hist_nights))
        NightsChart(h.nights)

        if (h.days.isNotEmpty()) {
            SectionTitle(stringResource(R.string.hist_days))
            if (h.days.size > 2) DaysChart(h.days)
            AppCard(Modifier.padding(top = Spacing.small)) {
                var all by rememberSaveable { mutableStateOf(false) }
                h.days.take(if (all) h.days.size else SHORT_LIST).forEach { DayRow(it) }
                if (h.days.size > SHORT_LIST) TextButton(onClick = { all = !all }) {
                    Text(if (all) stringResource(R.string.collapse) else stringResource(R.string.hist_show_all, h.days.size))
                }
            }
            Hint(stringResource(R.string.hist_days_note), Modifier.padding(top = Spacing.tiny))
        }

        SectionTitle(stringResource(R.string.temperature))
        TimeChart(h.tempSeries, h.from, h.to, stringResource(R.string.temperature), { "%.0f °C".format(it) }, minSpan = 10f)

        ExportCsvButton("history", vm::export, Modifier.padding(top = Spacing.gap))
        Text(
            stringResource(R.string.hist_empty_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

private const val SHORT_LIST = 7
/** Zużycie przy zgaszonym ekranie, które uznajemy za normalne; ten sam próg co w Diagnozie. */
private const val NORMAL_RATE = 0.8f

@Composable
private fun NightsChart(nights: List<NightSummary>) {
    if (nights.isEmpty()) return AppCard { Hint(stringResource(R.string.hist_nights_empty)) }
    val short = rememberDate("dMMM")
    val long = rememberDate("EEEdMMM")
    BarChart(
        nights.reversed().map { n ->
            Bar(
                n.date.format(short), n.date.format(long), n.pctPerHour.toFloat(),
                stringResource(R.string.hist_night_detail, n.dropPct, n.batteryHours, n.screenOnMinutes) +
                    if (n.charged) " · " + stringResource(R.string.hist_night_charged) else "",
            )
        },
        stringResource(R.string.hist_nights), { "%.1f%%/h".format(it) },
        reference = NORMAL_RATE to stringResource(R.string.hist_normal, NORMAL_RATE),
    )
    Hint(stringResource(R.string.hist_nights_note), Modifier.padding(top = Spacing.tiny))
}

@Composable
private fun DaysChart(days: List<DaySummary>) {
    val short = rememberDate("dMMM")
    val long = rememberDate("EEEdMMM")
    val average = days.filterNot { it.partial }.takeIf { it.size >= 2 }?.map { it.dropPct }?.average()?.toFloat()
    BarChart(
        days.reversed().map { d ->
            Bar(d.date.format(short), d.date.format(long), d.dropPct.toFloat(), dayDetail(d), faded = d.partial)
        },
        stringResource(R.string.hist_days), { "%.0f%%".format(it) },
        reference = average?.let { it to stringResource(R.string.hist_average, it) }, minMax = 10f,
    )
}

@Composable
private fun rememberDate(skeleton: String): DateTimeFormatter = remember(skeleton) {
    DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton), Locale.getDefault())
}

@Composable
private fun dayDetail(d: DaySummary) = stringResource(
    R.string.hist_day_sub, d.screenOffPctPerHour?.let { "%.1f%%/h".format(it) } ?: "–",
    FindingsEngine.fmt((d.screenOnHours * 3_600_000).toLong()), d.charges, d.maxTempC,
)

@Composable
private fun DayRow(d: DaySummary) {
    val formatter = rememberDate("EEEdMMM")
    val today = d.date == LocalDate.now()
    val date = d.date.format(formatter) + when {
        today -> " · " + stringResource(R.string.hist_day_today)
        d.partial -> " · " + stringResource(R.string.hist_day_partial)
        else -> ""
    }
    KeyValueRow(date, "${d.dropPct}%", dayDetail(d))
}
