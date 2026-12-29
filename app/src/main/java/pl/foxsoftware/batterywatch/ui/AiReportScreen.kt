package pl.foxsoftware.batterywatch.ui

import android.content.Context
import android.content.Intent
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
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.ui.theme.Spacing

/** Raport dla AI: pytanie, przyciski i podgląd całości. Aplikacja niczego nie wysyła, tekst przenosi użytkownik. */
@Composable
fun AiReportScreen(onSetup: () -> Unit, onReport: () -> Unit, onPreset: () -> Unit, vm: AiReportViewModel = viewModel()) {
    val ctx = LocalContext.current
    val state by vm.state.collectAsState()
    val analysis by vm.analysis.collectAsState()
    val status by vm.status.collectAsState()
    LaunchedEffect(analysis.report, analysis.suspects, status.restricted, status.snapshot) { vm.rebuild() }
    LaunchedEffect(status.canDiagnose) { if (status.canDiagnose && analysis.report == null && analysis.error == null) vm.analyze() }
    val chooser = stringResource(R.string.report_share_title)

    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.screen).imePadding()) {
        Text(stringResource(R.string.ai_intro), style = MaterialTheme.typography.bodyLarge)
        if (analysis.report == null) {
            val error = analysis.error
            when {
                error != null -> ErrorState(
                    error.asString(), vm::analyze, onReport, Modifier.padding(top = Spacing.gap), onSetup = onSetup.takeIf { !status.canDiagnose },
                )
                analysis.loading || status.canDiagnose -> LoadingSkeleton(Modifier.padding(top = Spacing.gap), cards = 1)
                else -> SetupCard(onSetup, Modifier.padding(top = Spacing.gap))
            }
            return@Column
        }
        OutlinedTextField(
            value = state.question,
            onValueChange = vm::setQuestion,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.gap),
            label = { Text(stringResource(R.string.ai_question)) },
            placeholder = { Text(stringResource(R.string.ai_question_hint)) },
            shape = MaterialTheme.shapes.medium,
            minLines = 2,
        )
        val text = state.text
        FlowRow(Modifier.padding(top = Spacing.gap), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Button(onClick = { vm.copy() }, enabled = text != null) { Text(stringResource(R.string.report_copy)) }
            OutlinedButton(onClick = { text?.let { ctx.shareText(it, chooser) } }, enabled = text != null) { Text(stringResource(R.string.ai_share)) }
            OutlinedButton(onClick = { vm.saveToDownloads() }, enabled = text != null) { Text(stringResource(R.string.report_save)) }
        }
        Hint(stringResource(R.string.ai_privacy), Modifier.padding(top = Spacing.small))
        AppCard(Modifier.padding(top = Spacing.gap)) {
            Text(stringResource(R.string.preset_from_report), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onPreset, modifier = Modifier.padding(top = Spacing.small)) { Text(stringResource(R.string.preset_open)) }
        }
        SectionTitle(stringResource(R.string.report_preview))
        if (text == null) LoadingSkeleton(cards = 1) else AppCard {
            SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** Jako tekst, a nie plik: tak przyjmują go aplikacje asystentów AI. */
private fun Context.shareText(text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, title))
}
