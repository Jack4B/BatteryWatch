package pl.foxsoftware.batterywatch.state

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.Change
import pl.foxsoftware.batterywatch.domain.ActionExecutor
import pl.foxsoftware.batterywatch.domain.ActionOutcome
import pl.foxsoftware.batterywatch.domain.FixAction
import pl.foxsoftware.batterywatch.domain.Txt
import pl.foxsoftware.batterywatch.domain.txt

/**
 * Wspólna droga każdej zmiany w telefonie: wykonaj, pokaż wynik z „Cofnij”, odśwież stan.
 * Działa w zakresie procesu, więc zmiana ekranu nie przerywa jej w połowie.
 */
class Actions(
    private val scope: CoroutineScope,
    val executor: ActionExecutor,
    private val status: StatusRepository,
    private val analysis: AnalysisRepository,
    private val messages: Messages,
) {
    private val running = MutableStateFlow(0)
    private val _busy = MutableStateFlow(false)
    /** Trwa zmiana: przyciski czekają, żeby podwójne dotknięcie nie wykonało jej dwa razy. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun launch(block: suspend () -> ActionOutcome) = scope.launch {
        running.update { it + 1 }
        _busy.value = true
        try {
            messages.show(block())
            status.refresh()
            analysis.refreshSignals()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.error("action", e)
            messages.show(txt(R.string.msg_error, e.message ?: e.javaClass.simpleName), reportable = true)
        } finally {
            running.update { it - 1 }
            _busy.value = running.value > 0
        }
    }

    fun run(action: FixAction) = launch { executor.execute(action) }

    fun setAgain(change: Change, label: Txt) = launch { executor.setAgain(change, label) }

    /** Kilka zmian ustawień z planu po kolei; jeden komunikat i jedno „Cofnij” na koniec. */
    fun runAll(actions: List<FixAction>) = launch {
        val results = actions.map { executor.execute(it) }
        val failed = results.firstOrNull { it.failed }
        ActionOutcome(
            message = failed?.message ?: results.singleOrNull()?.message ?: txt(R.string.msg_applied_count, results.size),
            undoIds = results.flatMap { it.undoIds },
            failed = failed != null,
        )
    }

    fun undo(ids: Collection<Long>) = launch { executor.undo(ids) }
}
