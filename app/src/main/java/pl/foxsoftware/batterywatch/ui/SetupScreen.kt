package pl.foxsoftware.batterywatch.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.ProtectionRules
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status

private enum class StepState { DONE, CURRENT, WAITING }

/**
 * Jeden kreator zamiast banerów na każdym ekranie. Kroki same się odhaczają na podstawie stanu telefonu,
 * więc można wyjść do Ustawień albo Shizuku i wrócić w dowolnym momencie.
 */
@Composable
fun SetupScreen(onDone: () -> Unit, vm: SetupViewModel = viewModel()) {
    val ctx = LocalContext.current
    val status by vm.status.collectAsState()
    val granting by vm.granting.collectAsState()
    var computer by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refresh() }
    val shizuku = status.shizuku
    val installed = shizuku.running || vm.shizukuInstalled()
    val granted = status.permissions?.allAdbGranted == true
    // Pierwszy niezrobiony krok jest bieżący, dalsze czekają
    val done = listOf(installed, shizuku.running, shizuku.granted, granted)
    fun state(i: Int) = when {
        done[i] -> StepState.DONE
        done.indexOf(false) == i -> StepState.CURRENT
        else -> StepState.WAITING
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.screen)) {
        Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyLarge)
        AppCard(Modifier.padding(top = Spacing.gap)) {
            Text(stringResource(R.string.setup_without_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.setup_without_text), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.setup_with_title), Modifier.padding(top = Spacing.gap), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.setup_with_text), style = MaterialTheme.typography.bodyMedium)
        }
        SectionTitle(stringResource(R.string.setup_steps))
        AppCard {
            WizardStep(1, state(0), stringResource(R.string.setup_step_install), stringResource(R.string.setup_step_install_text)) {
                Button(onClick = { ctx.open(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + ProtectionRules.SHIZUKU))) }) {
                    Text(stringResource(R.string.setup_get_shizuku))
                }
            }
            WizardStep(2, state(1), stringResource(R.string.setup_step_start), stringResource(R.string.setup_step_start_text)) {
                OutlinedButton(onClick = { ctx.open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }) {
                    Text(stringResource(R.string.setup_developer_options))
                }
                Button(onClick = { ctx.packageManager.getLaunchIntentForPackage(ProtectionRules.SHIZUKU)?.let(ctx::open) }) {
                    Text(stringResource(R.string.setup_open_shizuku))
                }
            }
            WizardStep(3, state(2), stringResource(R.string.setup_step_allow), stringResource(R.string.setup_step_allow_text)) {
                Button(onClick = vm::requestShizuku) { Text(stringResource(R.string.shizuku_grant)) }
            }
            WizardStep(4, state(3), stringResource(R.string.setup_step_permissions), stringResource(R.string.setup_step_permissions_text)) {
                Button(onClick = { vm.grant() }, enabled = !granting) { Text(stringResource(R.string.perm_grant_shizuku)) }
            }
            if (granting) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Spacing.small))
        }
        if (done.all { it }) AppCard(Modifier.padding(top = Spacing.gap), tone = MaterialTheme.status.ok) {
            Text(stringResource(R.string.setup_done_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.setup_done_text), style = MaterialTheme.typography.bodyMedium)
        }
        if (!granted) {
            TextButton(onClick = { computer = !computer }, Modifier.padding(top = Spacing.small)) { Text(stringResource(R.string.setup_computer)) }
            if (computer) AppCard {
                Text(stringResource(R.string.perm_missing_text), style = MaterialTheme.typography.bodyMedium)
                val commands = vm.adbCommands()
                Text(commands, Modifier.padding(vertical = Spacing.small), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", commands))
                }) { Text(stringResource(R.string.perm_copy_adb)) }
            }
        }
        Button(onClick = onDone, modifier = Modifier.padding(top = Spacing.gap).fillMaxWidth()) {
            Text(stringResource(if (granted || shizuku.granted) R.string.setup_finish else R.string.setup_later))
        }
    }
}

private fun Context.open(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Bez sklepu albo opcji programisty: Ustawienia są zawsze
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun ColumnScope.WizardStep(number: Int, state: StepState, title: String, text: String, buttons: @Composable () -> Unit) {
    val tone = when (state) {
        StepState.DONE -> MaterialTheme.status.ok
        StepState.CURRENT -> MaterialTheme.status.shizuku
        StepState.WAITING -> MaterialTheme.status.neutral
    }
    val doneLabel = stringResource(R.string.setup_step_done, title)
    Row(Modifier.padding(vertical = Spacing.small)) {
        Box(Modifier.size(32.dp).background(tone.container, CircleShape), contentAlignment = Alignment.Center) {
            Text(
                if (state == StepState.DONE) "✓" else "$number", Modifier.clearAndSetSemantics { },
                style = MaterialTheme.typography.titleSmall, color = tone.onContainer,
            )
        }
        Column(Modifier.padding(start = Spacing.gap).weight(1f)) {
            Text(if (state == StepState.DONE) doneLabel else title, style = MaterialTheme.typography.titleSmall)
            if (state != StepState.DONE) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state == StepState.CURRENT) FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) { buttons() }
        }
    }
}
