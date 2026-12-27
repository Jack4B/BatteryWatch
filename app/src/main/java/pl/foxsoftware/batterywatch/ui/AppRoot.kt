package pl.foxsoftware.batterywatch.ui

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.StateFlow
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.ThemeMode
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.resolve
import pl.foxsoftware.batterywatch.state.graph
import pl.foxsoftware.batterywatch.ui.theme.BatteryWatchTheme
import pl.foxsoftware.batterywatch.ui.theme.status

/**
 * Pięć zakładek według pytania, z którym użytkownik otwiera aplikację: co teraz, kto winny, co zmieniłem,
 * jak się ładuje, jak było. Własne wektory 24 dp: systemowe android.R.drawable to bitmapy różnej wielkości.
 */
enum class MainTab(val label: Int, val icon: Int) {
    OVERVIEW(R.string.tab_overview, R.drawable.ic_tab_live),
    DIAGNOSIS(R.string.tab_diagnosis, R.drawable.ic_tab_diagnosis),
    MANAGE(R.string.tab_manage, R.drawable.ic_tab_actions),
    CHARGING(R.string.tab_charging, R.drawable.ic_tab_charging),
    HISTORY(R.string.tab_history, R.drawable.ic_tab_history),
}

/** Ekran nad zakładkami; „Wstecz” wraca do nich. */
private enum class Overlay(val title: Int) {
    SETUP(R.string.setup_title), REPORT(R.string.report_title), AI(R.string.ai_title), PRESET(R.string.preset_title),
    SETTINGS(R.string.settings_title),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(tabRequest: StateFlow<Int?>, onTabHandled: () -> Unit) {
    val graph = LocalContext.current.graph
    val dynamicColor by graph.uiPrefs.dynamicColor.collectAsState()
    val theme by graph.uiPrefs.theme.collectAsState()
    val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val activity = LocalActivity.current as? ComponentActivity
    // Ikony paska stanu według motywu aplikacji, a nie systemu
    LaunchedEffect(dark) {
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        activity?.enableEdgeToEdge(style, style)
    }
    BatteryWatchTheme(dynamicColor, dark) {
        val ctx = LocalContext.current
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var overlay by rememberSaveable { mutableStateOf<Overlay?>(null) }
        var pending by remember { mutableStateOf<FixAction?>(null) }
        val apps: AppsViewModel = viewModel()
        val report: ReportViewModel = viewModel()
        val sheet by apps.sheet.collectAsState()
        val status by graph.status.status.collectAsState()
        val crash by report.pendingCrash.collectAsState()
        val requested by tabRequest.collectAsState()
        val snackbar = remember { SnackbarHostState() }
        val savedTabs = rememberSaveableStateHolder()

        LaunchedEffect(requested) {
            requested?.let {
                if (it in MainTab.entries.indices) {
                    tab = it
                    overlay = null
                }
                onTabHandled()
            }
        }
        // Pierwsze uruchomienie bez uprawnień: kreator otwiera się sam, ale tylko raz
        LaunchedEffect(status.permissions) {
            if (status.permissions != null && !graph.uiPrefs.setupShown) {
                graph.uiPrefs.setupShown = true
                if (!status.canDiagnose) overlay = Overlay.SETUP
            }
        }
        LaunchedEffect(Unit) {
            graph.messages.flow.collect { m ->
                val action = when {
                    m.undoIds.isNotEmpty() -> ctx.getString(R.string.undo)
                    m.reportable -> ctx.getString(R.string.report_short)
                    else -> null
                }
                val duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short
                if (snackbar.showSnackbar(m.text.resolve(ctx), action, duration = duration) == SnackbarResult.ActionPerformed) {
                    if (m.undoIds.isNotEmpty()) {
                        graph.actions.undo(m.undoIds)
                    } else {
                        apps.close()
                        overlay = Overlay.REPORT
                    }
                }
            }
        }
        val onSetup = { apps.close(); overlay = Overlay.SETUP }
        val onReport = { apps.close(); overlay = Overlay.REPORT }
        val closeOverlay = {
            if (overlay == Overlay.REPORT) report.close()
            overlay = null
        }
        BackHandler(overlay != null) { closeOverlay() }
        BackHandler(overlay == null && tab != 0) { tab = 0 }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(overlay?.title ?: MainTab.entries[tab].label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        if (overlay != null) IconButton(onClick = closeOverlay) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                        }
                    },
                    actions = {
                        if (overlay == null) {
                            IconButton(onClick = onSetup) {
                                Icon(
                                    painterResource(R.drawable.ic_shizuku), contentDescription = stringResource(R.string.setup_title),
                                    tint = if (status.shizuku.granted) MaterialTheme.status.shizuku.color else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { apps.close(); overlay = Overlay.SETTINGS }) {
                                Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_title))
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (overlay == null) NavigationBar {
                    MainTab.entries.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(painterResource(t.icon), contentDescription = null) },
                            label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            },
        ) { padding ->
            AnimatedContent(
                targetState = overlay?.name ?: MainTab.entries[tab].name,
                modifier = Modifier.padding(padding).fillMaxSize(),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "screen",
            ) { screen ->
                // Pozycja przewijania i filtry zakładki zostają po powrocie
                savedTabs.SaveableStateProvider(screen) {
                    when (screen) {
                        Overlay.SETUP.name -> SetupScreen(onDone = { overlay = null })
                        Overlay.REPORT.name -> ReportScreen(report)
                        Overlay.AI.name -> AiReportScreen(onSetup, onReport, onPreset = { overlay = Overlay.PRESET })
                        Overlay.PRESET.name -> PresetScreen(onSetup)
                        Overlay.SETTINGS.name -> SettingsScreen(onReport)
                        else -> when (MainTab.valueOf(screen)) {
                            MainTab.OVERVIEW -> OverviewScreen(
                                apps::open, { tab = MainTab.DIAGNOSIS.ordinal }, onSetup, onReport, onHistory = { tab = MainTab.HISTORY.ordinal },
                            )
                            MainTab.DIAGNOSIS -> DiagnosisScreen(
                                apps::open, { pending = it }, onSetup, onReport,
                                onAi = { overlay = Overlay.AI }, onPreset = { overlay = Overlay.PRESET },
                            )
                            MainTab.MANAGE -> ManageScreen(apps, onSetup)
                            MainTab.CHARGING -> ChargingScreen()
                            MainTab.HISTORY -> HistoryScreen()
                        }
                    }
                }
            }
        }
        sheet?.let { AppDetailSheet(it, apps, snackbar, onSetup) }
        ConfirmDialog(pending, onConfirm = { apps.run(it) }, onDismiss = { pending = null })
        if (crash && overlay != Overlay.REPORT) AlertDialog(
            onDismissRequest = report::dismissCrash,
            title = { Text(stringResource(R.string.crash_title)) },
            text = { Text(stringResource(R.string.crash_text)) },
            confirmButton = { TextButton(onClick = onReport) { Text(stringResource(R.string.crash_prepare)) } },
            dismissButton = { TextButton(onClick = report::dismissCrash) { Text(stringResource(R.string.crash_no)) } },
        )
    }
}
