package pl.foxsoftware.batterywatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.BatteryStatsReport
import pl.foxsoftware.batterywatch.data.DrainSplit
import pl.foxsoftware.batterywatch.data.PreviousCycle
import pl.foxsoftware.batterywatch.data.TimedEntry
import pl.foxsoftware.batterywatch.domain.Finding
import pl.foxsoftware.batterywatch.domain.FindingsEngine.fmt
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.PlanStep
import pl.foxsoftware.batterywatch.domain.RepairPlan
import pl.foxsoftware.batterywatch.domain.RestrictionProfile
import pl.foxsoftware.batterywatch.domain.Risk
import pl.foxsoftware.batterywatch.domain.Suspect
import pl.foxsoftware.batterywatch.domain.topScreenOffComponent
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.state.DiagnosisState
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status
import java.text.DateFormat
import java.util.Date

private enum class DiagnosisPage(val label: Int) {
    SUSPECTS(R.string.diag_tab_suspects), PLAN(R.string.diag_tab_plan), DATA(R.string.diag_tab_data),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosisScreen(
    onApp: (Int) -> Unit, onAction: (FixAction) -> Unit, onSetup: () -> Unit, onReport: () -> Unit, onAi: () -> Unit, onPreset: () -> Unit,
    vm: DiagnosisViewModel = viewModel(),
) {
    val state by vm.state.collectAsState()
    val status by vm.status.collectAsState()
    val plan by vm.plan.collectAsState()
    val busy by vm.busy.collectAsState()
    var page by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var confirmMeasure by rememberSaveable { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf<List<FixAction>?>(null) }
    var batch by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(status.canDiagnose) { if (status.canDiagnose) vm.analyzeIfNeeded() }

    Column {
        PrimaryTabRow(selectedTabIndex = page) {
            DiagnosisPage.entries.forEachIndexed { i, p ->
                Tab(selected = page == i, onClick = { page = i }, text = { Text(stringResource(p.label), maxLines = 1) })
            }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.padding(horizontal = Spacing.screen)) {
            item(key = "header") {
                Row(Modifier.padding(vertical = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        state.analyzedAt?.let {
                            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))
                            Hint(
                                state.resetBelowFull?.let { level -> stringResource(R.string.diag_since_reset, level, time) }
                                    ?: stringResource(R.string.diag_since, time),
                            )
                        }
                    }
                    TextButton(onClick = vm::analyze, enabled = !state.loading) { Text(stringResource(R.string.diag_reanalyze)) }
                }
            }
            state.error?.let { e ->
                item(key = "error") {
                    ErrorState(
                        e.asString(), vm::analyze, onReport, Modifier.padding(bottom = Spacing.gap),
                        onSetup = onSetup.takeIf { !status.canDiagnose },
                    )
                }
            }
            val r = state.report
            if (r == null) {
                item(key = "empty") {
                    when {
                        state.loading -> LoadingSkeleton()
                        state.error == null && !status.canDiagnose -> SetupCard(onSetup)
                    }
                }
                return@LazyColumn
            }
            when (DiagnosisPage.entries[page]) {
                DiagnosisPage.SUSPECTS -> suspects(state, status, busy, onApp, onSetup, onBatch = { batch = true })
                DiagnosisPage.PLAN -> plan?.let { p ->
                    repairPlan(p, state.previousCycle, status.restricted.orEmpty(), showInfo, { showInfo = !showInfo }, onAction, vm::setMarkedDone, onAi, onPreset,
                        onMeasure = { confirmMeasure = true }.takeIf { status.shizuku.granted },
                        busy = state.loading,
                    ) {
                        confirmAll = p.safeActions
                    }
                }
                DiagnosisPage.DATA -> details(vm, state, r, query, { query = it }, onApp)
            }
            item(key = "end") { Text("", Modifier.padding(bottom = Spacing.gap)) }
        }
    }
    if (confirmMeasure) SimpleDialog(
        stringResource(R.string.measure_confirm_title), stringResource(R.string.measure_confirm_text), stringResource(R.string.measure_start),
        vm::startNewMeasurement, { confirmMeasure = false },
    )
    confirmAll?.let { actions ->
        val list = actions.map { "• " + it.label.asString() }.joinToString("\n")
        SimpleDialog(
            stringResource(R.string.plan_apply_title), stringResource(R.string.plan_apply_text) + "\n\n" + list,
            stringResource(R.string.confirm_run), { vm.runAll(actions) }, { confirmAll = null },
        )
    }
    if (batch) BatchDialog(state.suspects.filter { it.restrictable(status.restricted.orEmpty()) }, onDismiss = { batch = false }) { packages, profile ->
        batch = false
        vm.restrictAll(packages, profile)
    }
}

/** Można ograniczyć: nie jest chroniona i nie jest już ograniczona. */
private fun Suspect.restrictable(restricted: Set<String>) = protection == null && packageName != null && packageName !in restricted

private fun LazyListScope.suspects(
    state: DiagnosisState, status: DeviceStatus, busy: Boolean, onApp: (Int) -> Unit, onSetup: () -> Unit, onBatch: () -> Unit,
) {
    val restricted = status.restricted.orEmpty()
    item(key = "suspects_intro") {
        Hint(stringResource(R.string.suspects_intro), Modifier.padding(bottom = Spacing.small))
        if (state.report?.split == DrainSplit.NONE) Hint(stringResource(R.string.suspects_no_split), Modifier.padding(bottom = Spacing.small))
        if (state.report?.split == DrainSplit.PROCESS_STATE) Hint(stringResource(R.string.suspects_background_split), Modifier.padding(bottom = Spacing.small))
    }
    if (state.suspects.isEmpty()) {
        item(key = "suspects_none") { EmptyState(stringResource(R.string.suspects_none_title), stringResource(R.string.suspects_none_text)) }
    } else if (state.suspects.count { it.restrictable(restricted) } >= 2) {
        item(key = "batch") {
            if (status.shizuku.granted) {
                Button(onClick = onBatch, enabled = !busy, modifier = Modifier.padding(bottom = Spacing.small)) { Text(stringResource(R.string.batch_open)) }
            }
        }
    }
    items(state.suspects, key = { "suspect_" + it.uid }) { s ->
        AppCard(Modifier.padding(bottom = Spacing.small).animateItem(), padding = Spacing.tiny) {
            SuspectRow(s, onClick = { onApp(s.uid) })
            // Powód ochrony pokazuje już SuspectRow
            if (s.protection == null && s.packageName in restricted) {
                Hint(stringResource(R.string.restricted_in_background), Modifier.padding(start = Spacing.small, end = Spacing.small, bottom = Spacing.small))
            }
        }
    }
    val missing = state.signals.missing
    if (missing.isNotEmpty()) item(key = "missing") {
        AppCard(Modifier.padding(top = Spacing.small)) {
            Text(stringResource(R.string.missing_sources_title), style = MaterialTheme.typography.titleSmall)
            val names = missing.map { stringResource(it.label) }.joinToString(", ")
            Hint(stringResource(R.string.missing_sources_text, names), Modifier.padding(top = 2.dp))
            if (!status.shizuku.granted) TextButton(onClick = onSetup) { Text(stringResource(R.string.setup_open)) }
        }
    }
}

private fun LazyListScope.repairPlan(
    plan: RepairPlan, previous: PreviousCycle?, restricted: Set<String>, showInfo: Boolean, onToggleInfo: () -> Unit,
    onAction: (FixAction) -> Unit, onMark: (String, Boolean) -> Unit, onAi: () -> Unit, onPreset: () -> Unit,
    onMeasure: (() -> Unit)?, busy: Boolean, onApplyAll: () -> Unit,
) {
    item(key = "plan") { PlanHeader(plan, previous, onApplyAll) }
    item(key = "ai") {
        AppCard(Modifier.padding(bottom = Spacing.small)) {
            Text(stringResource(R.string.ai_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ai_card_text), Modifier.padding(top = Spacing.tiny), style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                OutlinedButton(onClick = onAi) { Text(stringResource(R.string.ai_open)) }
                OutlinedButton(onClick = onPreset) { Text(stringResource(R.string.preset_open)) }
            }
        }
    }
    if (onMeasure != null) item(key = "measure") {
        AppCard(Modifier.padding(bottom = Spacing.small)) {
            Text(stringResource(R.string.measure_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.measure_text), Modifier.padding(top = Spacing.tiny), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onMeasure, Modifier.padding(top = Spacing.small), enabled = !busy) { Text(stringResource(R.string.measure_start)) }
        }
    }
    if (plan.steps.isEmpty()) item(key = "plan_empty") {
        EmptyState(stringResource(R.string.plan_empty_title), stringResource(R.string.plan_empty))
    }
    itemsIndexed(plan.steps, key = { _, s -> "step_" + s.finding.id }) { i, s ->
        StepCard(i + 1, s, restricted, onAction, onMark = { onMark(s.finding.id, it) })
    }
    if (plan.info.isNotEmpty()) {
        item(key = "info") {
            TextButton(onClick = onToggleInfo) {
                Text(if (showInfo) stringResource(R.string.collapse) else stringResource(R.string.plan_info, plan.info.size))
            }
        }
        if (showInfo) items(plan.info, key = { "info_" + it.id }) { FindingCard(it, onAction) }
    }
}

private fun LazyListScope.details(
    vm: DiagnosisViewModel, state: DiagnosisState, r: BatteryStatsReport, query: String, onQuery: (String) -> Unit, onApp: (Int) -> Unit,
) {
    item(key = "tiles") {
        TileRow {
            StatTile(
                stringResource(R.string.diag_on_battery), fmt(r.timeOnBatteryMs), Modifier.weight(1f),
                stringResource(R.string.diag_dropped, r.dischargedPctLower, r.dischargedPctUpper),
            )
            StatTile(
                stringResource(R.string.screen_on), stringResource(R.string.value_pct_per_hour_1, r.screenOnPctPerHour), Modifier.weight(1f),
                "${fmt(r.screenOnTimeMs)}, ${r.screenOnCount}×",
            )
        }
        TileRow {
            StatTile(
                stringResource(R.string.screen_off), stringResource(R.string.value_pct_per_hour_1, r.screenOffPctPerHour), Modifier.weight(1f),
                stringResource(R.string.diag_norm),
            )
            StatTile(
                stringResource(R.string.diag_deep_sleep), fmt(r.deepIdleMs), Modifier.weight(1f),
                stringResource(R.string.diag_of_screen_off, fmt(r.screenOffTimeMs)),
            )
        }
    }
    item(key = "apps") {
        SectionTitle(stringResource(R.string.diag_apps))
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.small),
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            placeholder = { Text(stringResource(R.string.diag_search_hint)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.diag_search_clear))
                }
            },
        )
        val shown = remember(r, query) { vm.search(r.apps, query) }
        AppCard {
            if (query.isNotBlank()) Hint(
                if (shown.isEmpty()) stringResource(R.string.diag_search_empty) else stringResource(R.string.diag_search_results, shown.size),
            ) else if (shown.isEmpty()) Hint(stringResource(R.string.live_battery_empty))
            shown.forEach { a ->
                val off = a.topScreenOffComponent()?.let { " · " + stringResource(R.string.diag_app_top_off, it) } ?: ""
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onApp(a.uid) }) {
                    KeyValueRow(
                        vm.appName(a.uid), stringResource(R.string.value_mah, a.onBatteryMah),
                        stringResource(R.string.diag_app_sub, a.onBatteryScreenOnMah, a.onBatteryScreenOffMah, fmt(a.backgroundMs)) + off,
                    )
                }
            }
        }
        ExportCsvButton("apps", vm::exportApps, Modifier.padding(top = Spacing.small))
    }
    item(key = "wakelocks") {
        TimedList(stringResource(R.string.diag_app_wakelocks), r.partialWakelocks) { it.owner?.let { o -> vm.appName(BatteryStatsParser.parseUid(o)) } }
    }
    if (r.bluetoothScans.isNotEmpty()) item(key = "bt_scans") {
        TimedList(stringResource(R.string.diag_bt_scan_apps), r.bluetoothScans.map { it.copy(name = it.owner?.let { o -> vm.appName(BatteryStatsParser.parseUid(o)) } ?: "?") }) { null }
        Hint(stringResource(R.string.diag_bt_scan_note))
    }
    item(key = "kernel") { TimedList(stringResource(R.string.diag_kernel_wakelocks), r.kernelWakelocks) { null } }
    item(key = "reasons") { TimedList(stringResource(R.string.diag_wakeup_reasons), r.wakeupReasons) { null } }
    item(key = "network") {
        SectionTitle(stringResource(R.string.diag_network))
        AppCard {
            KeyValueRow(stringResource(R.string.diag_conn_changes), r.connectivityChanges.toString())
            KeyValueRow(stringResource(R.string.diag_wifi_disc), r.wifiDisconnectedMs?.let(::fmt) ?: stringResource(R.string.value_unknown))
            KeyValueRow(stringResource(R.string.diag_wifi_off), r.wifiOffMs?.let(::fmt) ?: stringResource(R.string.value_unknown))
            KeyValueRow(stringResource(R.string.diag_weak_cell), stringResource(R.string.diag_pct_time, r.cellPoorSignalPct))
            KeyValueRow(stringResource(R.string.diag_multicast), fmt(r.wifiMulticastWakelockMs))
            KeyValueRow(stringResource(R.string.diag_bt_scan), fmt(r.bluetoothScanMs))
        }
    }
    state.signals.services?.filter { it.userId == 0 && it.foreground && it.running }?.takeIf { it.isNotEmpty() }?.let { services ->
        item(key = "services") {
            SectionTitle(stringResource(R.string.diag_services))
            AppCard { services.sortedByDescending { it.ageMs ?: 0 }.take(12).forEach { s -> KeyValueRow(s.packageName, s.ageMs?.let(::fmt) ?: "–", s.name) } }
        }
    }
}

/** Ograniczanie kilku aplikacji naraz: wybór aplikacji i profilu. Zaznaczone są tylko te o wysokim i średnim ryzyku. */
@Composable
private fun BatchDialog(candidates: List<Suspect>, onDismiss: () -> Unit, onRun: (List<String>, RestrictionProfile) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(candidates.filter { it.risk != Risk.LOW }.mapNotNull { it.packageName }.toList()) }
    var profile by rememberSaveable { mutableStateOf(RestrictionProfile.SAFE) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RestrictionProfile.entries.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().selectable(profile == p, role = Role.RadioButton) { profile = p }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = profile == p, onClick = null)
                        Column(Modifier.padding(start = Spacing.small)) {
                            Text(stringResource(p.label), style = MaterialTheme.typography.titleSmall)
                            Hint(stringResource(p.description))
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = Spacing.small))
                candidates.forEach { s ->
                    val pkg = s.packageName ?: return@forEach
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(pkg in selected, role = Role.Checkbox) { on ->
                            selected = if (on) selected + pkg else selected - pkg
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = pkg in selected, onCheckedChange = null)
                        Text(s.name, Modifier.weight(1f).padding(start = Spacing.small))
                        Text(s.score.toString(), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onRun(selected, profile) }, enabled = selected.isNotEmpty()) {
                Text(pluralStringResource(R.plurals.batch_run, selected.size, selected.size))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Nagłówek planu: zużycie przy zgaszonym ekranie teraz i po krokach, postęp, porównanie z poprzednim cyklem. */
@Composable
private fun PlanHeader(plan: RepairPlan, previous: PreviousCycle?, onApplyAll: () -> Unit) {
    AppCard(Modifier.padding(bottom = Spacing.small), container = MaterialTheme.colorScheme.primaryContainer) {
        Column {
            Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            plan.offRateNow?.let { now ->
                Text(
                    plan.offRateTarget?.let { stringResource(R.string.plan_rate_target, now, it) }
                        ?: stringResource(R.string.plan_rate_now, now),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            plan.summary?.let {
                Text(it.detail.asString(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
            if (plan.steps.isNotEmpty()) {
                Text(
                    stringResource(R.string.plan_progress, plan.doneCount, plan.steps.size),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                LinearProgressIndicator(
                    progress = { plan.doneCount.toFloat() / plan.steps.size },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val now = plan.offRateNow
            if (previous != null && now != null) {
                Text(
                    stringResource(
                        R.string.plan_compare,
                        DateFormat.getDateInstance(DateFormat.SHORT).format(Date(previous.analyzedAt)), previous.offPctPerHour, now,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            } else if (plan.steps.isNotEmpty()) {
                Text(
                    stringResource(R.string.plan_next_cycle),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (plan.safeActions.isNotEmpty()) {
                Button(onClick = onApplyAll, modifier = Modifier.padding(top = 12.dp)) {
                    Text(stringResource(R.string.plan_apply_safe, plan.safeActions.size))
                }
            }
        }
    }
}

/** Jeden krok planu. Zrobione kroki zwijają się do tytułu. */
@Composable
private fun StepCard(number: Int, step: PlanStep, restricted: Set<String>, onAction: (FixAction) -> Unit, onMark: (Boolean) -> Unit) {
    val f = step.finding
    AppCard(Modifier.padding(bottom = Spacing.small).alpha(if (step.done) 0.7f else 1f)) {
        Row {
            Text(
                if (step.done) "✓" else "$number.",
                style = MaterialTheme.typography.titleMedium,
                color = if (step.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(28.dp),
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(
                        stringResource(if (step.done) R.string.plan_step_done else f.severity.label),
                        if (step.done) MaterialTheme.status.ok else severityTone(f.severity),
                    )
                    f.gainPctPerHour?.let {
                        Text(
                            stringResource(R.string.plan_gain, it),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Text(f.title.asString(), style = MaterialTheme.typography.titleSmall)
                if (!step.done) {
                    Text(f.detail.asString(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        f.actions.forEach { a ->
                            if (a is FixAction.RestrictApp && a.packageName in restricted) {
                                Pill(stringResource(R.string.restricted_in_background), MaterialTheme.status.ok, Modifier.align(Alignment.CenterVertically))
                            } else {
                                OutlinedButton(onClick = { onAction(a) }) { Text(a.label.asString()) }
                            }
                        }
                    }
                }
                // Krok ze stanem czytanym z telefonu nie ma przełącznika: zrobi się sam, gdy zmiana wejdzie w życie.
                if (!step.detectable) {
                    TextButton(onClick = { onMark(!step.done) }, modifier = Modifier.padding(top = 4.dp)) {
                        Text(stringResource(if (step.done) R.string.plan_unmark else R.string.plan_mark_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun FindingCard(f: Finding, onAction: (FixAction) -> Unit) {
    AppCard(Modifier.padding(bottom = Spacing.small)) {
        Column {
            Pill(stringResource(f.severity.label), severityTone(f.severity), Modifier.padding(bottom = Spacing.tiny))
            Text(f.title.asString(), style = MaterialTheme.typography.titleSmall)
            Text(f.detail.asString(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
            if (f.actions.isNotEmpty()) {
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    f.actions.forEach { a -> OutlinedButton(onClick = { onAction(a) }) { Text(a.label.asString()) } }
                }
            }
        }
    }
}

@Composable
private fun TimedList(title: String, entries: List<TimedEntry>, owner: (TimedEntry) -> String?) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    SectionTitle(title)
    AppCard {
        Column {
            if (entries.isEmpty()) Text(stringResource(R.string.no_data), style = MaterialTheme.typography.bodySmall)
            entries.take(if (expanded) 40 else 6).forEach { e ->
                KeyValueRow(e.name, fmt(e.durationMs), listOfNotNull(owner(e), "${e.count}×").joinToString(" · "))
            }
            if (entries.size > 6) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) stringResource(R.string.collapse) else stringResource(R.string.show_more, entries.size))
                }
            }
        }
    }
}
