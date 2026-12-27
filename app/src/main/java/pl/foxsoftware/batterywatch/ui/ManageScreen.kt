package pl.foxsoftware.batterywatch.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.ActionExecutor
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.DeviceSnapshot
import pl.foxsoftware.batterywatch.domain.FindingsEngine
import pl.foxsoftware.batterywatch.domain.FindingsEngine.fmt
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.PowerSetting
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.update.ReleaseParser
import pl.foxsoftware.batterywatch.update.UpdatePhase
import java.text.DateFormat
import java.util.Date

/** Zarządzanie: ustawienia telefonu, wszystko, co aplikacja zmieniła, i aplikacje „Nie ruszaj”. */
@Composable
fun ManageScreen(vm: AppsViewModel, onSetup: () -> Unit) {
    val state by vm.manage.collectAsState()
    val busy by vm.busy.collectAsState()
    var confirmUndoAll by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen).padding(bottom = Spacing.screen)) {
        SectionTitle(stringResource(R.string.manage_changes)) {
            if (state.changeIds.size >= 2) TextButton(onClick = { confirmUndoAll = true }, enabled = !busy) { Text(stringResource(R.string.undo_all)) }
        }
        if (state.changeIds.isEmpty()) {
            AppCard { EmptyState(stringResource(R.string.manage_none_title), stringResource(R.string.manage_none_text)) }
        }
        state.apps.forEach { app ->
            AppCard(Modifier.padding(bottom = Spacing.small)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(role = Role.Button) { vm.openPackage(app.packageName) }) {
                        Text(app.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(dateTime(app.changes.first()))
                    }
                    TextButton(onClick = { vm.undo(app.changes.map { it.id }) }, enabled = !busy) { Text(stringResource(R.string.undo)) }
                }
                app.changes.forEach { ChangeLine(it) }
            }
        }
        if (state.settings.isNotEmpty()) AppCard(Modifier.padding(bottom = Spacing.small)) {
            Text(stringResource(R.string.manage_phone_settings), style = MaterialTheme.typography.titleSmall)
            state.settings.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val overridden = c.overridden(state.status.snapshot)
                    Column(Modifier.weight(1f)) {
                        ChangeLine(c, warning = overridden)
                        if (overridden != null && PowerSetting.again(c, c.title()) != null) {
                            TextButton(onClick = { vm.setAgain(c) }, enabled = !busy, contentPadding = PaddingValues(0.dp)) {
                                Text(stringResource(R.string.set_again))
                            }
                        }
                    }
                    TextButton(onClick = { vm.undo(listOf(c.id)) }, enabled = !busy) { Text(stringResource(R.string.undo)) }
                }
            }
        }
        if (state.apps.isNotEmpty() && !state.status.shizuku.granted) {
            Hint(stringResource(R.string.msg_undo_needs_shizuku))
            TextButton(onClick = onSetup) { Text(stringResource(R.string.setup_open)) }
        }

        SectionTitle(stringResource(R.string.act_settings))
        SettingsCard(state.status.snapshot, vm::run)
        SectionTitle(stringResource(R.string.power_title))
        PowerCard(state.status.snapshot, vm::run)

        SectionTitle(stringResource(R.string.trusted_title))
        AppCard {
            if (state.trusted.isEmpty()) Hint(stringResource(R.string.trusted_empty))
            state.trusted.forEachIndexed { i, (pkg, name) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(pkg)
                    }
                    TextButton(onClick = { vm.setTrusted(pkg, false) }) { Text(stringResource(R.string.trusted_remove)) }
                }
            }
        }
    }
    if (confirmUndoAll) SimpleDialog(
        stringResource(R.string.undo_all_title), stringResource(R.string.undo_all_text, state.changeIds.size), stringResource(R.string.undo_all),
        { vm.undo(state.changeIds) }, { confirmUndoAll = false },
    )
}

private fun dateTime(c: Change) = dateTime(c.timestamp)
private fun dateTime(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

@Composable
private fun ChangeLine(c: Change, modifier: Modifier = Modifier, warning: Txt? = null) {
    Column(modifier.padding(vertical = 3.dp)) {
        Text(c.title().asString(), style = MaterialTheme.typography.bodyMedium)
        Hint(c.values().asString())
        warning?.let { Text(it.asString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

private val TIMEOUTS = listOf(30_000L, 60_000L, 120_000L, 300_000L, 600_000L)

@Composable
private fun SettingsCard(snap: DeviceSnapshot, onAction: (FixAction) -> Unit) {
    AppCard {
        SwitchRow(stringResource(R.string.act_auto_brightness), snap.autoBrightness) {
            onAction(
                FixAction.SetSystem(
                    "screen_brightness_mode", if (it) 1 else 0,
                    txt(if (it) R.string.action_enable_auto_brightness else R.string.action_disable_auto_brightness),
                ),
            )
        }
        Text(stringResource(R.string.act_timeout, snap.screenOffTimeoutMs?.let(::fmt) ?: "?"), Modifier.padding(top = Spacing.small))
        // Własne przyciski o równej szerokości: SegmentedButton ma stały margines i przy dużej czcionce ucinał „10 min”
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.small), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TIMEOUTS.forEach { t ->
                val onClick = { onAction(FixAction.SetSystem("screen_off_timeout", t.toInt(), txt(R.string.action_timeout_after, fmt(t)))) }
                val label: @Composable RowScope.() -> Unit = { Text(fmt(t), maxLines = 1, softWrap = false) }
                val m = Modifier.weight(1f)
                val pad = PaddingValues(horizontal = 2.dp)
                if (snap.screenOffTimeoutMs == t) {
                    FilledTonalButton(onClick, m, shape = MaterialTheme.shapes.small, contentPadding = pad, content = label)
                } else {
                    OutlinedButton(onClick, m, shape = MaterialTheme.shapes.small, contentPadding = pad, content = label)
                }
            }
        }
        SwitchRow(stringResource(R.string.act_bt_scan), snap.bleScanAlways) {
            onAction(
                FixAction.SetGlobal(
                    "ble_scan_always_enabled", if (it) 1 else 0,
                    txt(if (it) R.string.action_enable_bt_scan else R.string.action_disable_bt_scan),
                ),
            )
        }
        SwitchRow(stringResource(R.string.act_wifi_scan), snap.wifiScanAlways) {
            onAction(
                FixAction.ShellCommand(
                    ActionExecutor.WIFI_SCAN + if (it) "enabled" else "disabled",
                    ActionExecutor.WIFI_SCAN + if (it) "disabled" else "enabled",
                    txt(if (it) R.string.action_enable_wifi_scan else R.string.action_disable_wifi_scan),
                    FixAction.OpenSettings(FindingsEngine.ACTION_SCANNING_SETTINGS, txt(R.string.action_scanning_settings)),
                ),
            )
        }
        // Równe przyciski w jednym rzędzie (gestów nie ma na każdym telefonie, wtedy są dwa)
        Row(Modifier.fillMaxWidth().padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            snap.gesturesShortcut?.let { shortcut -> ShortcutButton(stringResource(R.string.act_gestures_btn)) { onAction(shortcut) } }
            ShortcutButton(stringResource(R.string.act_display_btn)) {
                onAction(FixAction.OpenSettings(FindingsEngine.ACTION_DISPLAY_SETTINGS, txt(R.string.action_display_aod)))
            }
            ShortcutButton(stringResource(R.string.act_wifi_btn)) {
                onAction(FixAction.OpenSettings(FindingsEngine.ACTION_WIFI_SETTINGS, txt(R.string.action_wifi_settings)))
            }
        }
    }
}

/** Rzadziej używane przełączniki; pokazujemy tylko te, których stan da się odczytać na tym telefonie. */
@Composable
private fun PowerCard(snap: DeviceSnapshot, onAction: (FixAction) -> Unit) {
    AppCard {
        snap.power.forEach { (s, on) -> SwitchRow(stringResource(s.label), on, sub = stringResource(s.hint)) { onAction(s.set(it)) } }
        snap.saverLevel?.let { level ->
            Text(stringResource(R.string.power_saver), Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.bodyLarge)
            Hint(stringResource(R.string.power_saver_hint))
            ChipRow(listOf(0 to stringResource(R.string.off)) + listOf(15, 20, 30, 50).map { it to "$it%" }, level) { onAction(PowerSetting.saverLevel(it)) }
        }
    }
}

@Composable
private fun RowScope.ShortcutButton(label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
