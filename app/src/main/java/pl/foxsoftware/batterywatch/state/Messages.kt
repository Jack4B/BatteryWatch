package pl.foxsoftware.batterywatch.state

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import pl.foxsoftware.batterywatch.domain.ActionOutcome
import pl.foxsoftware.batterywatch.domain.Txt

/** Komunikat w Snackbarze; najwyżej jeden przycisk: „Cofnij” albo „Zgłoś”. */
data class UiMessage(val text: Txt, val undoIds: List<Long> = emptyList(), val reportable: Boolean = false)

/** Komunikaty z dowolnego ekranu do wspólnego Snackbara. Kolejka, żeby drugi nie skasował pierwszego. */
class Messages {
    private val channel = Channel<UiMessage>(Channel.BUFFERED)
    val flow = channel.receiveAsFlow()

    fun show(text: Txt, reportable: Boolean = false) {
        channel.trySend(UiMessage(text, reportable = reportable))
    }

    fun show(outcome: ActionOutcome) {
        channel.trySend(UiMessage(outcome.message, outcome.undoIds, outcome.failed))
    }
}
