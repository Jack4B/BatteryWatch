package pl.foxsoftware.batterywatch.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.ui.theme.Spacing

/** Zgłoszenie błędu: opis, podgląd całego raportu i dopiero potem kopiowanie albo udostępnienie. */
@Composable
fun ReportScreen(vm: ReportViewModel = viewModel()) {
    val ctx = LocalContext.current
    val state by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.rebuild() }
    val chooser = stringResource(R.string.report_share_title)

    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.screen).imePadding()) {
        Text(stringResource(R.string.report_intro), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = state.description,
            onValueChange = vm::setDescription,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.gap),
            label = { Text(stringResource(R.string.report_description)) },
            placeholder = { Text(stringResource(R.string.report_description_hint)) },
            shape = MaterialTheme.shapes.medium,
            minLines = 3,
        )
        AppCard(Modifier.padding(top = Spacing.gap)) {
            SwitchRow(stringResource(R.string.report_dumps), state.includeDumps, sub = stringResource(R.string.report_dumps_sub), onChange = vm::setIncludeDumps)
        }
        val report = state.report
        FlowRow(Modifier.padding(top = Spacing.gap), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Button(onClick = { vm.copy() }, enabled = report != null) { Text(stringResource(R.string.report_copy)) }
            OutlinedButton(onClick = { vm.shareMarkdown { ctx.share(it, "text/markdown", chooser) } }, enabled = report != null) { Text(stringResource(R.string.report_share_md)) }
            OutlinedButton(onClick = { vm.shareZip { ctx.share(it, "application/zip", chooser) } }, enabled = report != null) { Text(stringResource(R.string.report_share_zip)) }
            OutlinedButton(onClick = { vm.saveToDownloads() }, enabled = report != null) { Text(stringResource(R.string.report_save)) }
        }
        SectionTitle(stringResource(R.string.report_preview))
        if (report == null) {
            LoadingSkeleton(cards = 1)
        } else AppCard {
            SelectionContainer {
                Text(
                    report.markdown, Modifier.horizontalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                )
            }
        }
        Hint(stringResource(R.string.report_privacy), Modifier.padding(top = Spacing.small))
    }
}

private fun Context.share(uri: Uri, mime: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // ClipData przenosi uprawnienie do odczytu przez okno wyboru
    send.clipData = ClipData.newRawUri(null, uri)
    startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}
