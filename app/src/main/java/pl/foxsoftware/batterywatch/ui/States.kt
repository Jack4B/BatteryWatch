package pl.foxsoftware.batterywatch.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status

/** Szkielet na czas pierwszego wczytywania: kilka kart w miejscu przyszłej treści. */
@Composable
fun LoadingSkeleton(modifier: Modifier = Modifier, cards: Int = 3) {
    val alpha by rememberInfiniteTransition(label = "skeleton")
        .animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
    val label = stringResource(R.string.state_loading)
    Column(
        modifier.fillMaxWidth().semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Spacing.gap),
    ) {
        repeat(cards) {
            AppCard {
                listOf(0.5f, 0.9f, 0.7f).forEach { w ->
                    Box(
                        Modifier.padding(vertical = 5.dp).fillMaxWidth(w).height(14.dp).alpha(alpha)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            text, Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        action?.let { Button(onClick = onAction, modifier = Modifier.padding(top = Spacing.gap)) { Text(it) } }
    }
}

/** Błąd zawsze z wyjściem: spróbuj ponownie, dokończ konfigurację albo zgłoś. */
@Composable
fun ErrorState(text: String, onRetry: () -> Unit, onReport: () -> Unit, modifier: Modifier = Modifier, onSetup: (() -> Unit)? = null) {
    AppCard(modifier.semantics { liveRegion = LiveRegionMode.Polite }, tone = MaterialTheme.status.critical) {
        Text(stringResource(R.string.state_error_title), style = MaterialTheme.typography.titleMedium)
        Text(text, Modifier.padding(top = Spacing.tiny), style = MaterialTheme.typography.bodyMedium)
        FlowRow(Modifier.padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (onSetup != null) Button(onClick = onSetup) { Text(stringResource(R.string.setup_open)) }
            OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            TextButton(onClick = onReport) { Text(stringResource(R.string.report_problem)) }
        }
    }
}

/** Zaproszenie do kreatora, gdy Diagnoza nie ma skąd czytać. */
@Composable
fun SetupCard(onSetup: () -> Unit, modifier: Modifier = Modifier) {
    AppCard(modifier, tone = MaterialTheme.status.shizuku) {
        Text(stringResource(R.string.setup_card_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.setup_card_text), Modifier.padding(top = Spacing.tiny), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onSetup, modifier = Modifier.padding(top = Spacing.small)) { Text(stringResource(R.string.setup_open)) }
    }
}
