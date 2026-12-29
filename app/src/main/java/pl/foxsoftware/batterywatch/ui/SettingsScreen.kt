package pl.foxsoftware.batterywatch.ui

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.ThemeMode
import pl.foxsoftware.batterywatch.domain.AlertSettings
import pl.foxsoftware.batterywatch.notify.Notifications
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.ui.theme.Spacing
import pl.foxsoftware.batterywatch.ui.theme.status
import pl.foxsoftware.batterywatch.update.ReleaseParser
import pl.foxsoftware.batterywatch.update.UpdatePhase
import pl.foxsoftware.batterywatch.update.UpdateState
import java.text.DateFormat
import java.util.Date

class SettingsViewModel(app: Application) : GraphViewModel(app) {

    val status: StateFlow<DeviceStatus> = graph.status.status
    val alerts: StateFlow<AlertSettings> = graph.alertPrefs.settings
    val dynamicColor: StateFlow<Boolean> = graph.uiPrefs.dynamicColor
    val theme: StateFlow<ThemeMode> = graph.uiPrefs.theme
    val updates: StateFlow<UpdateState> = graph.updater.state

    fun setAlerts(s: AlertSettings) = graph.alertPrefs.set(s)

    fun setDynamicColor(on: Boolean) = graph.uiPrefs.setDynamicColor(on)

    fun setTheme(mode: ThemeMode) = graph.uiPrefs.setTheme(mode)

    fun setUpdates(on: Boolean) = graph.updater.setEnabled(on)

    /** W zakresie procesu, a nie ekranu: przejście na inną zakładkę nie przerywa pobierania. */
    fun checkUpdates() {
        graph.scope.launch { graph.updater.check() }
    }

    fun installUpdate() {
        graph.scope.launch { graph.updater.install() }
    }

    fun sendTest() {
        val app = getApplication<Application>()
        Notifications.show(
            app, Notifications.ID_TEST, Notifications.CHANNEL_BATTERY, R.drawable.ic_stat_battery,
            app.getString(R.string.notif_test_title), app.getString(R.string.notif_test_text), MainTab.OVERVIEW,
        )
    }
}

/** Ustawienia samej aplikacji. To, co zmienia telefon, jest w Zarządzaj. */
@Composable
fun SettingsScreen(onReport: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val status by vm.status.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen).padding(bottom = Spacing.screen)) {
        SectionTitle(stringResource(R.string.alerts_title))
        AlertsCard(vm)

        SectionTitle(stringResource(R.string.appearance_title))
        val theme by vm.theme.collectAsState()
        val dynamicColor by vm.dynamicColor.collectAsState()
        AppCard {
            Text(stringResource(R.string.appearance_theme), style = MaterialTheme.typography.bodyLarge)
            ChipRow(
                listOf(
                    ThemeMode.SYSTEM.ordinal to stringResource(R.string.theme_system),
                    ThemeMode.LIGHT.ordinal to stringResource(R.string.theme_light),
                    ThemeMode.DARK.ordinal to stringResource(R.string.theme_dark),
                ),
                theme.ordinal,
            ) { vm.setTheme(ThemeMode.entries[it]) }
            SwitchRow(
                stringResource(R.string.appearance_dynamic), dynamicColor, Modifier.padding(top = Spacing.small),
                sub = stringResource(R.string.appearance_dynamic_sub), onChange = vm::setDynamicColor,
            )
        }

        SectionTitle(stringResource(R.string.updates_title))
        UpdatesCard(vm, status.shizuku.granted)

        SectionTitle(stringResource(R.string.help_title))
        AppCard {
            Text(stringResource(R.string.help_text), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onReport, Modifier.padding(top = Spacing.small)) { Text(stringResource(R.string.report_problem)) }
        }
    }
}

@Composable
private fun AlertsCard(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val a by vm.alerts.collectAsState()
    var allowed by remember { mutableStateOf(Notifications.allowed(ctx)) }
    // Zgodę można też zmienić w Ustawieniach systemu
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = Notifications.allowed(ctx) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Po dwóch odmowach system nie pokazuje już pytania
        if (!granted) openNotificationSettings(ctx)
    }
    if (!allowed) AppCard(Modifier.padding(bottom = Spacing.small), tone = MaterialTheme.status.warning) {
        Text(stringResource(R.string.alerts_blocked), style = MaterialTheme.typography.bodyMedium)
        Button(
            onClick = { if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings(ctx) },
            Modifier.padding(top = Spacing.small),
        ) { Text(stringResource(R.string.alerts_allow)) }
    }
    AppCard {
        val off = stringResource(R.string.off)
        Text(stringResource(R.string.alerts_drain), style = MaterialTheme.typography.bodyLarge)
        Hint(stringResource(R.string.alerts_drain_sub))
        ChipRow(
            listOf(0 to off) + listOf(15, 20, 30).map { it to stringResource(R.string.value_pct_per_hour_1, it / 10.0) },
            a.drainTenths,
        ) { vm.setAlerts(a.copy(drainTenths = it)) }
        Text(stringResource(R.string.alerts_hot), Modifier.padding(top = Spacing.gap), style = MaterialTheme.typography.bodyLarge)
        Hint(stringResource(R.string.alerts_hot_sub))
        ChipRow(listOf(0 to off, 42 to "42 °C", 45 to "45 °C", 48 to "48 °C"), a.hotC) { vm.setAlerts(a.copy(hotC = it)) }
        SwitchRow(stringResource(R.string.alerts_evening), a.evening, Modifier.padding(top = Spacing.small), stringResource(R.string.alerts_evening_sub)) {
            vm.setAlerts(a.copy(evening = it))
        }
        SwitchRow(stringResource(R.string.alerts_setting), a.settingChanged, sub = stringResource(R.string.alerts_setting_sub)) {
            vm.setAlerts(a.copy(settingChanged = it))
        }
        SwitchRow(stringResource(R.string.alerts_night), a.night, sub = stringResource(R.string.alerts_night_sub)) { vm.setAlerts(a.copy(night = it)) }
        Hint(stringResource(R.string.alerts_note), Modifier.padding(top = Spacing.small))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            TextButton(onClick = vm::sendTest, enabled = allowed) { Text(stringResource(R.string.alerts_test)) }
            TextButton(onClick = { openNotificationSettings(ctx) }) { Text(stringResource(R.string.alerts_sounds)) }
        }
    }
}

private fun openNotificationSettings(ctx: Context) {
    ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
}

@Composable
private fun UpdatesCard(vm: SettingsViewModel, shizuku: Boolean) {
    val ctx = LocalContext.current
    val u by vm.updates.collectAsState()
    val idle = u.phase == UpdatePhase.IDLE
    AppCard {
        SwitchRow(stringResource(R.string.updates_auto), u.enabled, sub = stringResource(R.string.updates_auto_sub), onChange = vm::setUpdates)
        val newer = u.available?.version?.toString()
        Text(
            when {
                u.phase == UpdatePhase.CHECKING -> stringResource(R.string.updates_checking)
                u.phase == UpdatePhase.INSTALLING -> stringResource(R.string.updates_installing, newer.orEmpty())
                newer != null -> stringResource(R.string.updates_available, newer, u.current)
                else -> stringResource(R.string.updates_current, u.current)
            },
            Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.bodyMedium,
        )
        if (!idle) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = Spacing.small))
        u.error?.let { Text(it.asString(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        if (u.checkedAt > 0) Hint(stringResource(R.string.updates_checked_at, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(u.checkedAt))))
        if (!shizuku) Hint(stringResource(R.string.updates_need_shizuku))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (shizuku && newer != null) Button(onClick = vm::installUpdate, enabled = idle) { Text(stringResource(R.string.updates_install, newer)) }
            if (shizuku) OutlinedButton(onClick = vm::checkUpdates, enabled = idle) { Text(stringResource(R.string.updates_check)) }
            TextButton(onClick = {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ReleaseParser.PAGE_URL)))
                } catch (_: ActivityNotFoundException) {
                    // Telefon bez przeglądarki: nie ma czym otworzyć strony
                }
            }) { Text(stringResource(R.string.updates_page)) }
        }
    }
}
