package pl.foxsoftware.batterywatch.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.Plug
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.Risk
import pl.foxsoftware.batterywatch.domain.Severity
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.resolve
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.Tone
import pl.foxsoftware.batterywatch.ui.theme.status
import java.time.LocalDate

/**
 * Wywołuje [block] co [periodMs], ale tylko gdy aplikacja jest widoczna (cykl życia co najmniej STARTED).
 * Po wyjściu do ekranu głównego albo zgaszeniu ekranu pętla staje, a po powrocie rusza od razu.
 * Zwykły LaunchedEffect działałby dalej w tle, dopóki istnieje aktywność.
 */
@Composable
fun RepeatWhileVisible(periodMs: Long, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(block)
    LaunchedEffect(owner, periodMs) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                current()
                delay(periodMs)
            }
        }
    }
}

/** Rozwiązuje [Txt] z warstwy domeny w bieżącym języku. */
@Composable
fun Txt.asString(): String = resolve(LocalResources.current)

/** Przetłumaczona nazwa rodzaju zasilania albo null, gdy na baterii. */
@Composable
fun plugLabel(code: String?): String? = Plug.label(code)?.let { stringResource(it) }

/** Karta używana na wszystkich ekranach: jeden kształt, margines i płynna zmiana wysokości. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    tone: Tone? = null,
    container: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    padding: Dp = Spacing.card,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CardDefaults.cardColors(
        containerColor = tone?.container ?: container,
        contentColor = tone?.onContainer ?: MaterialTheme.colorScheme.onSurface,
    )
    val shape = MaterialTheme.shapes.large
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().animateContentSize().padding(padding), content = content)
    }
    if (onClick != null) {
        Card(onClick, modifier.fillMaxWidth(), shape = shape, colors = colors, content = body)
    } else {
        Card(modifier.fillMaxWidth(), shape = shape, colors = colors, content = body)
    }
}

/** Mała plakietka stanu. Z [onClick] ma pole dotyku co najmniej 48 dp. */
@Composable
fun Pill(text: String, tone: Tone, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Box(
        modifier.then(
            if (onClick != null) Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp) else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(color = tone.container, contentColor = tone.onContainer, shape = CircleShape) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(tone.color, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Pasek „ile z tej składowej”: nazwa, wartość i wypełnienie. */
@Composable
fun MetricBar(label: String, value: String, fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "metric")
    Column(modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        Box(
            Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(shown).clip(CircleShape).background(color))
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 20.dp, bottom = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        trailing?.invoke(this)
    }
}

/** Drobny tekst objaśniający. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, sub: String? = null) {
    Card(
        modifier, shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            sub?.let { Hint(it) }
        }
    }
}

/** Dwa kafelki obok siebie. */
@Composable
fun TileRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().padding(bottom = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small), content = content)
}

@Composable
fun severityColor(s: Severity): Color = when (s) {
    Severity.HIGH -> MaterialTheme.status.critical.color
    Severity.MEDIUM -> MaterialTheme.status.warning.color
    Severity.LOW -> MaterialTheme.colorScheme.primary
    Severity.INFO -> MaterialTheme.colorScheme.outline
}

@Composable
fun severityTone(s: Severity): Tone = when (s) {
    Severity.HIGH -> MaterialTheme.status.critical
    Severity.MEDIUM -> MaterialTheme.status.warning
    Severity.LOW, Severity.INFO -> MaterialTheme.status.neutral
}

@Composable
fun riskTone(r: Risk): Tone = when (r) {
    Risk.HIGH -> MaterialTheme.status.critical
    Risk.MEDIUM -> MaterialTheme.status.warning
    Risk.LOW -> MaterialTheme.status.neutral
}

/** Wiersz "nazwa ........ wartość". */
@Composable
fun KeyValueRow(key: String, value: String, sub: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(key, style = MaterialTheme.typography.bodyMedium)
            sub?.let { Hint(it) }
        }
        Spacer(Modifier.width(8.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

/** [checked] null = stan nieznany. Dotyk na całym wierszu, żeby czytnik ekranu czytał nazwę razem z przełącznikiem. */
@Composable
fun SwitchRow(label: String, checked: Boolean?, modifier: Modifier = Modifier, sub: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, role = Role.Switch) { onChange(checked != true) }
            .heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (checked == null) stringResource(R.string.unknown_suffix, label) else label, style = MaterialTheme.typography.bodyLarge)
            sub?.let { Hint(it) }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked == true, onCheckedChange = null, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
fun SimpleDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Wybór jednej wartości z kilku. */
@Composable
fun ChipRow(options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) ->
            FilterChip(selected = selected == v, onClick = { onSelect(v) }, label = { Text(label) })
        }
    }
}

/** Potwierdzenie przed każdą zmianą proponowaną w planie. */
@Composable
fun ConfirmDialog(action: FixAction?, onConfirm: (FixAction) -> Unit, onDismiss: () -> Unit) {
    if (action == null) return
    val details = when (action) {
        is FixAction.SetGlobal -> stringResource(R.string.confirm_setting, action.key, action.value)
        is FixAction.SetSecure -> stringResource(R.string.confirm_setting, action.key, action.value)
        is FixAction.SetSystem -> stringResource(R.string.confirm_setting, action.key, action.value)
        is FixAction.ShellCommand -> stringResource(R.string.confirm_shell, action.command)
        is FixAction.OpenSettings -> stringResource(R.string.confirm_open_settings)
        is FixAction.RestrictApp -> stringResource(R.string.confirm_restrict, action.packageName)
    }
    SimpleDialog(action.label.asString(), details, stringResource(R.string.confirm_run), { onConfirm(action) }, onDismiss)
}

/** Przycisk „Eksportuj CSV”: systemowe okno zapisu pliku (bez uprawnień do pamięci), potem [onPick]. */
@Composable
fun ExportCsvButton(name: String, onPick: (Uri) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let(onPick)
    }
    OutlinedButton(onClick = { launcher.launch("batterywatch-$name-${LocalDate.now()}.csv") }, modifier = modifier, enabled = enabled) {
        Text(stringResource(R.string.export_csv))
    }
}
