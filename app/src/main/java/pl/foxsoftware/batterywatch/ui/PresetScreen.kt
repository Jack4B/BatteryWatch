package pl.foxsoftware.batterywatch.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.Backup
import pl.foxsoftware.batterywatch.state.PresetRow
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status
import java.text.DateFormat
import java.util.Date

/** Preset z AI: wklej albo wczytaj, zaznacz, zastosuj. Pod spodem kopie sprzed poprzednich presetów. */
@Composable
fun PresetScreen(onSetup: () -> Unit, vm: PresetViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val status by vm.status.collectAsState()
    val backups by vm.backups.collectAsState()
    val busy by vm.busy.collectAsState()
    var restoring by remember { mutableStateOf<Backup?>(null) }
    // Presety i kopie przychodzą z komunikatorów i przeglądarek pod różnymi typami
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::open) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.screen)) {
        Text(stringResource(R.string.preset_intro), style = MaterialTheme.typography.bodyLarge)
        FlowRow(Modifier.padding(top = Spacing.gap), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Button(onClick = vm::paste, enabled = !busy) { Text(stringResource(R.string.preset_paste)) }
            OutlinedButton(onClick = { try { picker.launch(arrayOf("*/*")) } catch (_: ActivityNotFoundException) { vm.noPicker() } }, enabled = !busy) { Text(stringResource(R.string.preset_file)) }
        }
        state.error?.let {
            AppCard(Modifier.padding(top = Spacing.gap), tone = MaterialTheme.status.warning) {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Spacing.gap))
        if (state.preset != null) Review(state, busy, vm, onSetup.takeIf { !status.shizuku.granted })
        else Hint(stringResource(R.string.preset_howto), Modifier.padding(top = Spacing.gap))

        if (backups.isNotEmpty()) {
            SectionTitle(stringResource(R.string.backup_title))
            AppCard {
                Hint(stringResource(R.string.backup_hint))
                backups.forEach { b ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(dateTime(b), style = MaterialTheme.typography.bodyLarge)
                            Hint(stringResource(R.string.backup_apps, b.packages.size))
                        }
                        TextButton(onClick = { restoring = b }, enabled = !busy) { Text(stringResource(R.string.backup_restore)) }
                    }
                }
            }
        }
    }
    restoring?.let { b -> RestoreDialog(b, { vm.restore(b) }, { restoring = null }) }
    state.importedCopy?.let { b -> RestoreDialog(b, { vm.restore(b) }, vm::dismissCopy) }
}

@Composable
private fun RestoreDialog(b: Backup, onConfirm: () -> Unit, onDismiss: () -> Unit) = SimpleDialog(
    stringResource(R.string.backup_restore_title), stringResource(R.string.backup_restore_text, dateTime(b), b.packages.size),
    stringResource(R.string.backup_restore), onConfirm, onDismiss,
)

private fun dateTime(b: Backup): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(b.createdAt))

@Composable
private fun Review(state: PresetState, busy: Boolean, vm: PresetViewModel, onSetup: (() -> Unit)?) {
    SectionTitle(state.preset?.name?.ifEmpty { null } ?: stringResource(R.string.preset_review))
    val rows = state.rows
    if (rows == null) return LoadingSkeleton(cards = 1)
    if (onSetup != null) SetupCard(onSetup, Modifier.padding(bottom = Spacing.small))
    AppCard {
        rows.forEachIndexed { i, row ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            RowItem(row, row.id in state.selected, !busy) { vm.select(row.id, it) }
        }
    }
    val skipped = state.preset?.skipped ?: 0
    if (skipped > 0) Hint(stringResource(R.string.preset_skipped, skipped), Modifier.padding(top = Spacing.small))
    Hint(stringResource(R.string.preset_before_apply), Modifier.padding(top = Spacing.small))
    FlowRow(Modifier.padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Button(onClick = vm::apply, enabled = !busy && state.chosen.isNotEmpty()) { Text(stringResource(R.string.preset_apply, state.chosen.size)) }
        TextButton(onClick = vm::clear, enabled = !busy) { Text(stringResource(R.string.preset_clear)) }
    }
}

@Composable
private fun RowItem(row: PresetRow, selected: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val on = enabled && row.blocked == null
    Row(
        Modifier.fillMaxWidth().toggleable(selected && row.blocked == null, enabled = on, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 48.dp).padding(vertical = Spacing.small),
    ) {
        Checkbox(selected && row.blocked == null, onCheckedChange = null, enabled = on, modifier = Modifier.padding(end = Spacing.gap, top = 2.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title.asString(), style = MaterialTheme.typography.titleSmall)
            Text(row.action.asString(), style = MaterialTheme.typography.bodyMedium)
            if (row.reason.isNotEmpty()) Hint(stringResource(R.string.preset_reason, row.reason))
            when {
                // Powód ochrony bywa długi, a plakietka ma jedną linię
                row.blocked != null -> Text(row.blocked.asString(), style = MaterialTheme.typography.labelLarge)
                row.caution -> Pill(stringResource(R.string.preset_caution), MaterialTheme.status.warning)
            }
        }
    }
}
