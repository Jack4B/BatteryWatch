package pl.foxsoftware.batterywatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.AppUsage
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.domain.BackgroundData
import pl.foxsoftware.batterywatch.domain.BackgroundOp
import pl.foxsoftware.batterywatch.domain.FindingsEngine.fmt
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status

private enum class SheetConfirm { STRONG, FORCE_STOP, WAKE_LOCK }

/** Karta aplikacji: dlaczego zżera baterię i co można z nią zrobić. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailSheet(state: AppSheetState, vm: AppsViewModel, snackbar: SnackbarHostState, onSetup: () -> Unit) {
    // Od razu w całości: w połowie wysokości przyciski akcji były poza ekranem
    ModalBottomSheet(onDismissRequest = vm::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
                Header(state)
                Why(state)
                Controls(state, vm, onSetup)
                if (state.changes.isNotEmpty()) {
                    Heading(stringResource(R.string.sheet_changes))
                    state.changes.forEach { KeyValueRow(it.title().asString(), "", it.values().asString()) }
                    OutlinedButton(onClick = { vm.undo(state.changes.map { it.id }) }) { Text(stringResource(R.string.undo_app)) }
                }
                state.usage?.let { Usage(state, it) }
            }
            // Arkusz to osobne okno i zasłania Snackbar ekranu, a „Cofnij” ma być widoczne od razu po zmianie
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, Modifier.padding(top = 20.dp, bottom = 6.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Header(state: AppSheetState) {
    val s = state.suspect
    Text(s.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    s.packageName?.let { Hint(it) }
    FlowRow(Modifier.padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        Pill(stringResource(R.string.suspect_risk_score, stringResource(s.risk.label), s.score), riskTone(s.risk))
        if (state.restricted) Pill(stringResource(R.string.restricted_in_background), MaterialTheme.status.ok)
        if (state.trusted) Pill(stringResource(R.string.trusted_label), MaterialTheme.status.neutral)
    }
}

@Composable
private fun Why(state: AppSheetState) {
    val s = state.suspect
    Heading(stringResource(R.string.sheet_why))
    if (s.reasons.isEmpty()) Text(stringResource(R.string.sheet_no_reasons), style = MaterialTheme.typography.bodyMedium)
    s.reasons.forEach { Text("• " + it.asString(), Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodyMedium) }
    Column(Modifier.padding(top = Spacing.small)) {
        val colors = MaterialTheme.status
        s.metrics.forEach { m ->
            MetricBar(
                stringResource(m.kind.label), m.value?.asString() ?: stringResource(R.string.value_unknown), m.fraction,
                when {
                    m.fraction >= 0.66f -> colors.critical.color
                    m.fraction >= 0.33f -> colors.warning.color
                    else -> colors.ok.color
                },
            )
        }
        (state.controls?.bucket ?: s.bucket)?.let { KeyValueRow(stringResource(R.string.change_bucket), stringResource(it.label)) }
    }
}

@Composable
private fun Controls(state: AppSheetState, vm: AppsViewModel, onSetup: () -> Unit) {
    val pkg = state.suspect.packageName ?: return
    val busy by vm.busy.collectAsState()
    var confirm by rememberSaveable { mutableStateOf<SheetConfirm?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    Heading(stringResource(R.string.sheet_actions))
    val protection = state.suspect.protection
    if (protection != null) {
        AppCard(tone = MaterialTheme.status.neutral, padding = 12.dp) {
            Text(stringResource(R.string.suspect_protected, stringResource(protection.label)), style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (!state.restricted) Button(onClick = { vm.restrict(pkg, RestrictionProfile.SAFE) }, enabled = !busy) {
                Text(stringResource(R.string.action_restrict_background))
            }
            if (state.shizuku) OutlinedButton(onClick = { confirm = SheetConfirm.STRONG }, enabled = !busy) { Text(stringResource(R.string.profile_strong)) }
            OutlinedButton(onClick = { if (state.shizuku) confirm = SheetConfirm.FORCE_STOP else vm.forceStop(pkg) }, enabled = !busy) {
                Text(stringResource(R.string.action_force_stop))
            }
        }
        if (!state.shizuku) {
            Hint(stringResource(R.string.sheet_no_shizuku))
            TextButton(onClick = onSetup) { Text(stringResource(R.string.setup_open)) }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        TextButton(onClick = { vm.openSystemSettings(pkg) }) { Text(stringResource(R.string.action_open_system)) }
        TextButton(onClick = { vm.setTrusted(pkg, !state.trusted) }) {
            Text(stringResource(if (state.trusted) R.string.action_untrust else R.string.action_trust))
        }
    }
    val c = state.controls
    if (protection == null && c != null) {
        TextButton(onClick = { advanced = !advanced }) { Text(stringResource(if (advanced) R.string.collapse else R.string.sheet_advanced)) }
        if (advanced) Column {
            Text(stringResource(R.string.sheet_bucket_title), style = MaterialTheme.typography.titleSmall)
            Hint(
                stringResource(
                    when {
                        c.bucket != StandbyBucket.EXEMPTED -> R.string.sheet_bucket_hint
                        c.dozeUser == false && !c.dozeSystem -> R.string.sheet_buckets_off
                        else -> R.string.sheet_bucket_exempted
                    },
                ),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                StandbyBucket.selectable.forEach { b ->
                    FilterChip(
                        selected = c.bucket == b, onClick = { if (c.bucket != b) vm.setBucket(pkg, b) },
                        enabled = !busy && c.bucket != StandbyBucket.EXEMPTED, label = { Text(stringResource(b.label)) },
                    )
                }
            }
            when {
                c.dozeUser == true -> OutlinedButton(onClick = { vm.setDozeException(pkg, false) }, enabled = !busy) { Text(stringResource(R.string.action_doze_remove)) }
                c.dozeSystem -> Hint(stringResource(R.string.fail_system_exception))
            }
            c.backgroundData?.let { data ->
                SwitchRow(
                    stringResource(R.string.op_background_data), data != BackgroundData.BLOCKED, enabled = !busy,
                    sub = stringResource(R.string.op_background_data_hint),
                ) { vm.setBackgroundData(pkg, it) }
            }
            BackgroundOp.entries.forEach { op ->
                val allowed = c.allowed[op]
                SwitchRow(
                    stringResource(op.label), allowed, enabled = !busy && allowed != null,
                    sub = if (op == BackgroundOp.WAKE_LOCK) stringResource(R.string.op_wake_lock_warning) else null,
                ) { on ->
                    if (op == BackgroundOp.WAKE_LOCK && !on) confirm = SheetConfirm.WAKE_LOCK else vm.setOp(pkg, op, on)
                }
            }
        }
    }
    val name = state.suspect.name
    when (confirm) {
        SheetConfirm.STRONG -> SimpleDialog(
            stringResource(R.string.confirm_strong_title, name), stringResource(R.string.confirm_strong_text), stringResource(R.string.confirm_run),
            { vm.restrict(pkg, RestrictionProfile.STRONG) }, { confirm = null },
        )
        SheetConfirm.FORCE_STOP -> SimpleDialog(
            stringResource(R.string.confirm_stop_title, name), stringResource(R.string.confirm_stop_text), stringResource(R.string.action_force_stop),
            { vm.forceStop(pkg) }, { confirm = null },
        )
        SheetConfirm.WAKE_LOCK -> SimpleDialog(
            stringResource(R.string.confirm_wake_lock_title, name), stringResource(R.string.op_wake_lock_warning), stringResource(R.string.confirm_run),
            { vm.setOp(pkg, BackgroundOp.WAKE_LOCK, false) }, { confirm = null },
        )
        null -> Unit
    }
}

/** Surowe liczby z batterystats dla tych, którzy chcą sprawdzić ocenę. */
@Composable
private fun Usage(state: AppSheetState, a: AppUsage) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { expanded = !expanded }) { Text(stringResource(if (expanded) R.string.collapse else R.string.sheet_numbers)) }
    }
    if (!expanded) return
    KeyValueRow(
        stringResource(R.string.app_detail_on_battery), mah(a.onBatteryMah),
        state.report?.dischargeMah?.takeIf { it > 0 }?.let { stringResource(R.string.app_detail_share, a.onBatteryMah / it * 100) },
    )
    KeyValueRow(stringResource(R.string.screen_on), mah(a.onBatteryScreenOnMah))
    KeyValueRow(stringResource(R.string.screen_off), mah(a.onBatteryScreenOffMah))
    KeyValueRow(stringResource(R.string.app_detail_charging), mah(a.chargingMah))
    val components = a.screenOffComponents.entries.filter { it.value.mah > 0.1 }.sortedByDescending { it.value.mah }
    if (components.isNotEmpty()) {
        Text(stringResource(R.string.app_detail_components), Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.labelMedium)
        components.forEach { (k, c) -> KeyValueRow(k, mah(c.mah), c.durationMs?.let(::fmt)) }
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    KeyValueRow(stringResource(R.string.app_detail_top), fmt(a.topMs))
    KeyValueRow(stringResource(R.string.app_detail_fgs), fmt(a.fgServiceMs))
    KeyValueRow(stringResource(R.string.app_detail_bg), fmt(a.backgroundMs))
    KeyValueRow(stringResource(R.string.app_detail_cached), fmt(a.cachedMs))
    KeyValueRow(
        stringResource(R.string.app_detail_cpu), fmt(a.cpuUserMs + a.cpuSystemMs),
        stringResource(R.string.app_detail_cpu_sub, fmt(a.cpuUserMs), fmt(a.cpuSystemMs)),
    )
    KeyValueRow(stringResource(R.string.app_detail_alarms), a.wakeupAlarms.toString())
    KeyValueRow(stringResource(R.string.app_detail_wifi_rx), mb(a.wifiRxBytes))
    KeyValueRow(stringResource(R.string.app_detail_mobile_rx), mb(a.mobileRxBytes))
    if (state.wakelocks.isNotEmpty()) {
        Text(stringResource(R.string.app_detail_wakelocks), Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.labelMedium)
        state.wakelocks.take(5).forEach { e -> KeyValueRow(e.name, fmt(e.durationMs), "${e.count}×") }
    }
}

private fun mah(v: Double) = "%.1f mAh".format(v)
private fun mb(bytes: Long) = "%.1f MB".format(bytes / (1024.0 * 1024))
