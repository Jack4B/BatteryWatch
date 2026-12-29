package pl.foxsoftware.batterywatch.ui

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.ChartScale
import pl.foxsoftware.batterywatch.domain.TimePoint
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.chart
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val DAY_MS = 86_400_000L
private val PLOT_HEIGHT = 150.dp
private val STRIP = 4.dp
private val STRIP_GAP = 3.dp
private val AXIS_GAP = 6.dp

/**
 * Wykres z osią czasu. Każdy odcinek to osobna linia (przerwa w danych = przerwa w linii). Paski pod wykresem pokazują,
 * kiedy ekran był włączony i kiedy telefon się ładował. Dotknięcie albo przeciągnięcie palcem w bok pokazuje
 * wartość w danej chwili; pionowe przeciąganie dalej przewija ekran.
 *
 * @param name co pokazuje wykres, dla czytnika ekranu.
 * @param format wartość z jednostką.
 * @param range stały zakres osi; null = według danych.
 * @param minSpan najmniejsza rozpiętość osi, żeby drobne wahania nie wyglądały na skoki.
 */
@Composable
fun TimeChart(
    segments: List<List<TimePoint>>,
    from: Long,
    to: Long,
    name: String,
    format: (Float) -> String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float>? = null,
    fromZero: Boolean = false,
    minSpan: Float = 1f,
    footer: (@Composable () -> Unit)? = null,
) {
    val points = remember(segments) { segments.flatten() }
    AppCard(modifier) {
        if (points.size < 2 || to <= from) {
            Hint(stringResource(R.string.chart_not_enough))
            return@AppCard
        }
        var selectedAt by remember { mutableStateOf<Long?>(null) }
        val selected = selectedAt?.let { t -> points.minBy { abs(it.t - t) } }
        val shown = selected ?: points.last()
        val low = points.minOf { it.value }
        val high = points.maxOf { it.value }
        val lowHigh = stringResource(R.string.chart_min_max, format(low), format(high))
        ChartHeader(format(shown.value), chartTime(shown.t, to - from), lowHigh.takeIf { format(low) != format(high) }.orEmpty())

        val line = MaterialTheme.colorScheme.primary
        val grid = MaterialTheme.colorScheme.outlineVariant
        val ink = MaterialTheme.colorScheme.onSurfaceVariant
        val surface = MaterialTheme.colorScheme.surfaceContainerLow
        val screenColor = MaterialTheme.chart.screen
        val chargeColor = MaterialTheme.chart.charging
        val hasScreen = points.any { it.shade > 0.01f }
        val hasCharging = points.any { it.charging }
        val strips = listOf(hasScreen, hasCharging).count { it }

        val axis = remember(points, range, fromZero, minSpan) {
            if (range != null) ChartScale.values(range.start, range.endInclusive)
            else ChartScale.values(if (fromZero) minOf(0f, low) else low, high, minSpan)
        }
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelSmall.copy(color = ink)
        val yLabels = remember(axis, style) { axis.ticks.map { it to measurer.measure(number(it, axis.ticks), style) } }
        val density = LocalDensity.current
        val gutter = with(density) { (yLabels.maxOf { it.second.size.width }).toDp() + AXIS_GAP }
        val labelHeight = with(density) { yLabels.first().second.size.height.toDp() }
        val description = "$name: ${format(points.last().value)}, $lowHigh"
        // Gest żyje dłużej niż jedna wersja danych (wykres na żywo zmienia się co 2 s)
        val window by rememberUpdatedState(from to to)

        fun PointerInputScope.timeAt(x: Float): Long {
            val (a, b) = window
            val left = gutter.toPx()
            return a + ((x - left) / (size.width - left)).coerceIn(0f, 1f).times(b - a).toLong()
        }
        Canvas(
            Modifier.fillMaxWidth().padding(top = Spacing.small)
                .height(PLOT_HEIGHT + labelHeight / 2 + (STRIP + STRIP_GAP) * strips + AXIS_GAP + labelHeight)
                .semantics { contentDescription = description }
                .pointerInput(gutter) {
                    detectTapGestures { selectedAt = if (selectedAt == null) timeAt(it.x) else null }
                }
                .pointerInput(gutter) {
                    detectHorizontalDragGestures(onDragStart = { selectedAt = timeAt(it.x) }) { change, _ ->
                        change.consume()
                        selectedAt = timeAt(change.position.x)
                    }
                },
        ) {
            val left = gutter.toPx()
            val top = labelHeight.toPx() / 2
            val bottom = top + PLOT_HEIGHT.toPx()
            fun x(t: Long) = left + ((t - from).toFloat() / (to - from)).coerceIn(0f, 1f) * (size.width - left)
            fun y(v: Float) = bottom - (v.coerceIn(axis.min, axis.max) - axis.min) / (axis.max - axis.min) * (bottom - top)

            yLabels.forEach { (v, text) ->
                drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1.dp.toPx() / 2)
                drawText(text, topLeft = Offset(left - AXIS_GAP.toPx() - text.size.width, y(v) - text.size.height / 2f))
            }
            for (seg in segments) drawSegment(seg, ::x, ::y, line, top, bottom)

            var stripTop = bottom + STRIP_GAP.toPx()
            fun strip(color: Color, weight: (TimePoint) -> Float) {
                val height = STRIP.toPx()
                drawRect(grid.copy(alpha = 0.35f), Offset(left, stripTop), Size(size.width - left, height))
                for (seg in segments) {
                    var i = 1
                    while (i < seg.size) {
                        // Sąsiednie odcinki tej samej barwy jako jeden prostokąt, bez szwów
                        val start = i
                        val w = weight(seg[i])
                        while (i < seg.size && weight(seg[i]) == w) i++
                        val left = x(seg[start - 1].t)
                        if (w > 0.01f) drawRect(color.copy(alpha = 0.3f + 0.7f * w), Offset(left, stripTop), Size(x(seg[i - 1].t) - left, height))
                    }
                }
                stripTop += height + STRIP_GAP.toPx()
            }
            if (hasScreen) strip(screenColor) { it.shade }
            if (hasCharging) strip(chargeColor) { if (it.charging) 1f else 0f }

            val width = measurer.measure("00:00", style).size.width * 1.7f
            val ticks = ChartScale.times(from, to, ((size.width - left) / width).toInt().coerceIn(2, 7))
            ticks.forEach { t ->
                val text = measurer.measure(tickLabel(t, ticks), style)
                val tx = (x(t) - text.size.width / 2f).coerceIn(left, size.width - text.size.width)
                drawText(text, topLeft = Offset(tx, stripTop + AXIS_GAP.toPx() - STRIP_GAP.toPx()))
            }

            if (selected != null) drawLine(ink, Offset(x(selected.t), top), Offset(x(selected.t), bottom), strokeWidth = 1.dp.toPx())
            val center = Offset(x(shown.t), y(shown.value))
            drawCircle(surface, 6.dp.toPx(), center)
            drawCircle(line, 4.dp.toPx(), center)
        }
        if (strips > 0) FlowRow(Modifier.padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.card)) {
            if (hasScreen) LegendItem(screenColor, stringResource(R.string.screen_on))
            if (hasCharging) LegendItem(chargeColor, stringResource(R.string.chart_charging))
        }
        footer?.invoke()
    }
}

/** Największa liczba na górze: wartość z wybranej chwili albo ostatnia. */
@Composable
private fun ChartHeader(value: String, time: String, trailing: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.width(Spacing.small))
        Hint(time, Modifier.weight(1f).padding(bottom = 3.dp))
        Hint(trailing, Modifier.padding(bottom = 3.dp))
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp, STRIP).background(color))
        Hint(label, Modifier.padding(start = 6.dp))
    }
}

private fun DrawScope.drawSegment(seg: List<TimePoint>, x: (Long) -> Float, y: (Float) -> Float, color: Color, top: Float, bottom: Float) {
    if (seg.size == 1) return drawCircle(color, 2.dp.toPx(), Offset(x(seg[0].t), y(seg[0].value)))
    val path = Path()
    seg.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.t), y(p.value)) else path.lineTo(x(p.t), y(p.value)) }
    val area = Path().apply {
        addPath(path)
        lineTo(x(seg.last().t), bottom)
        lineTo(x(seg.first().t), bottom)
        close()
    }
    drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0.02f)), top, bottom))
    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Słupek: [axis] pod nim, [title] i [detail] po dotknięciu. [faded] = niepełne dane. */
data class Bar(val axis: String, val title: String, val value: Float, val detail: String, val faded: Boolean = false)

/** Wykres słupkowy od najstarszego do najnowszego. Dotknięcie słupka pokazuje jego szczegóły, domyślnie ostatniego. */
@Composable
fun BarChart(
    bars: List<Bar>,
    name: String,
    format: (Float) -> String,
    modifier: Modifier = Modifier,
    /** Linia odniesienia i jej podpis. */
    reference: Pair<Float, String>? = null,
    minMax: Float = 1f,
) {
    AppCard(modifier) {
        if (bars.isEmpty()) {
            Hint(stringResource(R.string.chart_not_enough))
            return@AppCard
        }
        var selected by remember(bars.size) { mutableStateOf<Int?>(null) }
        val shown = bars[selected ?: bars.lastIndex]
        val top = maxOf(bars.maxOf { it.value }, reference?.first ?: 0f, minMax)
        ChartHeader(format(shown.value), shown.title, "")
        Hint(shown.detail)

        val color = MaterialTheme.colorScheme.primary
        val grid = MaterialTheme.colorScheme.outlineVariant
        val ink = MaterialTheme.colorScheme.onSurfaceVariant
        val surface = MaterialTheme.colorScheme.surfaceContainerLow
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelSmall.copy(color = ink)
        val axis = remember(top) { ChartScale.values(0f, top) }
        val yLabels = remember(axis, style) { axis.ticks.map { it to measurer.measure(number(it, axis.ticks), style) } }
        val density = LocalDensity.current
        val gutter: Dp = with(density) { yLabels.maxOf { it.second.size.width }.toDp() + AXIS_GAP }
        val labelHeight = with(density) { yLabels.first().second.size.height.toDp() }
        val description = name + ": " + bars.joinToString("; ") { "${it.title} ${format(it.value)}" }
        Canvas(
            Modifier.fillMaxWidth().padding(top = Spacing.small).height(PLOT_HEIGHT + labelHeight / 2 + AXIS_GAP + labelHeight)
                .semantics { contentDescription = description }
                .pointerInput(bars.size) {
                    detectTapGestures {
                        val left = gutter.toPx()
                        val i = ((it.x - left) / (size.width - left) * bars.size).toInt().coerceIn(bars.indices)
                        selected = if (selected == i) null else i
                    }
                },
        ) {
            val left = gutter.toPx()
            val topY = labelHeight.toPx() / 2
            val bottom = topY + PLOT_HEIGHT.toPx()
            fun y(v: Float) = bottom - v / axis.max * (bottom - topY)
            yLabels.forEach { (v, text) ->
                drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1.dp.toPx() / 2)
                drawText(text, topLeft = Offset(left - AXIS_GAP.toPx() - text.size.width, y(v) - text.size.height / 2f))
            }
            val slot = (size.width - left) / bars.size
            val width = (slot - 2.dp.toPx()).coerceIn(2.dp.toPx(), 24.dp.toPx())
            val radius = CornerRadius(minOf(4.dp.toPx(), width / 2))
            bars.forEachIndexed { i, b ->
                val x = left + slot * i + (slot - width) / 2
                val alpha = when {
                    selected == i -> 1f
                    b.faded -> 0.35f
                    selected != null -> 0.55f
                    else -> 1f
                }
                if (b.value > 0) drawPath(
                    Path().apply { addRoundRect(RoundRect(Rect(x, y(b.value), x + width, bottom), topLeft = radius, topRight = radius)) },
                    color.copy(alpha = alpha),
                )
            }
            reference?.let { (v, _) ->
                // Jasna obwódka, bo linia przechodzi też przez wypełnione słupki
                drawLine(surface, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 4.dp.toPx())
                drawLine(
                    ink, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                )
            }
            // Podpisy co któryś słupek, licząc od najnowszego, żeby się nie nakładały
            val texts: List<TextLayoutResult> = bars.map { measurer.measure(it.axis, style) }
            val every = ((texts.maxOf { it.size.width } + 6.dp.toPx()) / slot).toInt() + 1
            texts.forEachIndexed { i, text ->
                if ((bars.lastIndex - i) % every != 0) return@forEachIndexed
                val x = (left + slot * (i + 0.5f) - text.size.width / 2f).coerceIn(left, size.width - text.size.width)
                drawText(text, topLeft = Offset(x, bottom + AXIS_GAP.toPx()))
            }
        }
        reference?.let { (_, label) ->
            Row(Modifier.padding(top = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(20.dp, 2.dp)) {
                    drawLine(
                        ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    )
                }
                Hint(label, Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** Poziom baterii jako pierścień z liczbą w środku. */
@Composable
fun LevelRing(levelPct: Int, color: Color, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(levelPct / 100f, label = "level")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(104.dp).padding(5.dp)) {
            val stroke = Stroke(9.dp.toPx(), cap = StrokeCap.Round)
            drawArc(track, 0f, 360f, useCenter = false, style = stroke)
            if (shown > 0f) drawArc(color, -90f, 360f * shown, useCenter = false, style = stroke)
        }
        Text("$levelPct%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

/** Liczba na osi: po przecinku tylko wtedy, gdy podziałka tego wymaga. */
private fun number(v: Float, ticks: List<Float>): String {
    val step = if (ticks.size > 1) ticks[1] - ticks[0] else 1f
    return if (step < 0.99f) "%.1f".format(v) else "%.0f".format(v)
}

private fun pattern(skeleton: String): SimpleDateFormat {
    val locale = Locale.getDefault()
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
}

/** Północ podpisujemy datą, a pozostałe chwile godziną. */
private fun tickLabel(t: Long, ticks: List<Long>): String {
    val midnight = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).let { it.hour == 0 && it.minute == 0 }
    val days = ticks.size > 1 && ticks.last() - ticks.first() >= DAY_MS
    return pattern(if (midnight && days) "dMMM" else "Hm").format(Date(t))
}

private fun chartTime(t: Long, span: Long): String = pattern(if (span <= DAY_MS + 3_600_000L) "Hm" else "EEEdMMMHm").format(Date(t))
