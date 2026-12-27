package pl.foxsoftware.batterywatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.TimePoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prosty wykres liniowy. [shade] (0..1 na punkt) rysuje tło, np. udział włączonego ekranu.
 */
@Composable
fun LineChart(
    values: List<Float>,
    modifier: Modifier = Modifier,
    minY: Float? = null,
    maxY: Float? = null,
    shade: List<Float>? = null,
    caption: String? = null,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val shadeColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    AppCard(modifier) {
        Column {
            if (values.size < 2) {
                Text(stringResource(R.string.chart_not_enough), style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val lo = minY ?: values.min()
            val hi = (maxY ?: values.max()).let { if (it - lo < 1e-3f) lo + 1f else it }
            Row {
                Text("%.0f".format(hi), style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                caption?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            }
            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                val stepX = size.width / (values.size - 1)
                fun y(v: Float) = size.height - (v - lo) / (hi - lo) * size.height
                shade?.forEachIndexed { i, s ->
                    if (s > 0.01f && i > 0) {
                        drawRect(shadeColor.copy(alpha = shadeColor.alpha * s * 2), Offset((i - 1) * stepX, 0f), Size(stepX, size.height))
                    }
                }
                for (g in 0..4) {
                    val gy = size.height * g / 4
                    drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                }
                val path = Path()
                values.forEachIndexed { i, v ->
                    val p = Offset(i * stepX, y(v.coerceIn(lo, hi)))
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                drawPath(path, lineColor, style = Stroke(width = 4f))
            }
            Text("%.0f".format(lo), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * Wykres z osią czasu: punkty rozłożone wg [TimePoint.t] w zakresie [from]..[to], osobna linia dla każdego
 * odcinka (przerwa w danych = przerwa w linii), tło cieniowane wg udziału włączonego ekranu, podpisy czasu pod spodem.
 */
@Composable
fun TimeLineChart(
    segments: List<List<TimePoint>>,
    from: Long,
    to: Long,
    modifier: Modifier = Modifier,
    minY: Float? = null,
    maxY: Float? = null,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val shadeColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val values = segments.flatten()
    AppCard(modifier) {
        Column {
            if (values.size < 2 || to <= from) {
                Text(stringResource(R.string.chart_not_enough), style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val lo = minY ?: values.minOf { it.value }
            val hi = (maxY ?: values.maxOf { it.value }).let { if (it - lo < 1e-3f) lo + 1f else it }
            Text("%.0f".format(hi), style = MaterialTheme.typography.labelSmall)
            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                fun x(t: Long) = ((t - from).toFloat() / (to - from)).coerceIn(0f, 1f) * size.width
                fun y(v: Float) = size.height - (v.coerceIn(lo, hi) - lo) / (hi - lo) * size.height
                for (seg in segments) {
                    for ((a, b) in seg.zipWithNext()) {
                        if (b.shade > 0.01f) {
                            drawRect(
                                shadeColor.copy(alpha = shadeColor.alpha * b.shade * 2),
                                Offset(x(a.t), 0f), Size(x(b.t) - x(a.t), size.height),
                            )
                        }
                    }
                }
                for (g in 0..4) {
                    val gy = size.height * g / 4
                    drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                }
                for (seg in segments) {
                    if (seg.size == 1) {
                        drawCircle(lineColor, radius = 3f, center = Offset(x(seg[0].t), y(seg[0].value)))
                        continue
                    }
                    val path = Path()
                    seg.forEachIndexed { i, p ->
                        if (i == 0) path.moveTo(x(p.t), y(p.value)) else path.lineTo(x(p.t), y(p.value))
                    }
                    drawPath(path, lineColor, style = Stroke(width = 4f))
                }
            }
            Row {
                Text("%.0f".format(lo), style = MaterialTheme.typography.labelSmall)
            }
            val pattern = remember(from, to) {
                val skeleton = if (to - from <= 26 * 3_600_000L) "Hm" else "dMMM"
                android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)
            }
            val fmt = remember(pattern) { SimpleDateFormat(pattern, Locale.getDefault()) }
            Row(Modifier.fillMaxWidth()) {
                val label = MaterialTheme.typography.labelSmall
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(fmt.format(Date(from)), style = label, color = muted)
                Spacer(Modifier.weight(1f))
                Text(fmt.format(Date(from + (to - from) / 2)), style = label, color = muted)
                Spacer(Modifier.weight(1f))
                Text(fmt.format(Date(to)), style = label, color = muted)
            }
        }
    }
}
