package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.content.ClipboardManager
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.Backup
import pl.foxsoftware.batterywatch.domain.Imported
import pl.foxsoftware.batterywatch.domain.Preset
import pl.foxsoftware.batterywatch.domain.PresetParser
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.DeviceStatus
import pl.foxsoftware.batterywatch.state.PresetRow
import java.io.IOException

data class PresetState(
    val preset: Preset? = null,
    /** null = lista jeszcze powstaje. */
    val rows: List<PresetRow>? = null,
    val selected: Set<String> = emptySet(),
    @StringRes val error: Int? = null,
    /** Kopia wczytana z pliku albo schowka, czeka na potwierdzenie. */
    val importedCopy: Backup? = null,
) {
    val chosen get() = rows.orEmpty().filter { it.id in selected && it.blocked == null }
}

/** Preset z AI: wczytanie, lista do zatwierdzenia i kopia. Nic się nie zmienia bez przycisku „Zastosuj”. */
class PresetViewModel(app: Application) : GraphViewModel(app) {

    val busy: StateFlow<Boolean> = graph.actions.busy
    val status: StateFlow<DeviceStatus> = graph.status.status
    val backups: StateFlow<List<Backup>> = graph.presets.backups

    private val _state = MutableStateFlow(PresetState())
    val state: StateFlow<PresetState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        // Zgoda Shizuku, wykonana zmiana albo „Nie ruszaj” zmieniają to, co da się wybrać
        viewModelScope.launch {
            combine(graph.status.status, graph.changeLog.changes, graph.trusted.packages, busy) { s, changes, trusted, busy ->
                listOf(s.shizuku.granted, s.snapshot, changes, trusted, busy)
            }.distinctUntilChanged().collect { if (!busy.value) refresh() }
        }
    }

    fun paste() {
        val clip = getApplication<Application>().getSystemService(ClipboardManager::class.java).primaryClip
        load(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(getApplication())?.toString().orEmpty())
    }

    fun open(uri: Uri) = launchSafely("preset") {
        val text = withContext(Dispatchers.IO) {
            val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
            input.use { stream ->
                // Zamiast presetu ktoś może wskazać film: czytamy tylko tyle, ile preset może mieć
                val buffer = ByteArray(MAX_FILE)
                var size = 0
                while (size < MAX_FILE) {
                    val n = stream.read(buffer, size, MAX_FILE - size)
                    if (n < 0) break
                    size += n
                }
                String(buffer, 0, size)
            }
        }
        load(text)
    }

    /** Telefon bez systemowego okna wyboru plików. */
    fun noPicker() = graph.messages.show(txt(R.string.preset_no_picker))

    private fun load(text: String) {
        job?.cancel()
        when (val r = PresetParser.parse(text)) {
            is Imported.Unreadable -> _state.value = PresetState(error = r.reason)
            is Imported.Copy -> _state.update { it.copy(importedCopy = r.backup, error = null) }
            is Imported.Ai -> {
                _state.value = PresetState(preset = r.preset)
                refresh(first = true)
            }
        }
    }

    private fun refresh(first: Boolean = false) {
        val preset = _state.value.preset ?: return
        val fresh = first || _state.value.rows == null
        job?.cancel()
        job = launchSafely("preset") {
            val rows = graph.presets.review(preset)
            _state.update { s ->
                // Pozycje odblokowane po włączeniu Shizuku zaznaczamy tak samo jak przy wczytaniu
                val before = s.rows.orEmpty().associateBy { it.id }
                val unlocked = rows.filter { !it.caution && it.blocked == null && (fresh || before[it.id]?.blocked == txt(R.string.msg_needs_shizuku)) }.map { it.id }
                s.copy(rows = rows, selected = (if (fresh) emptySet() else s.selected) + unlocked)
            }
        }
    }

    fun select(id: String, on: Boolean) = _state.update { it.copy(selected = if (on) it.selected + id else it.selected - id) }

    fun apply() {
        val rows = _state.value.chosen
        if (rows.isEmpty()) return
        // Po zastosowaniu nic nie zostaje zaznaczone: drugie dotknięcie nie powtórzy zmian
        _state.update { it.copy(selected = emptySet()) }
        graph.actions.launch { graph.presets.apply(rows) }
    }

    fun dismissCopy() = _state.update { it.copy(importedCopy = null) }

    fun restore(copy: Backup) {
        graph.actions.launch { graph.presets.restore(copy) }
    }

    fun clear() {
        job?.cancel()
        _state.value = PresetState()
    }

    private companion object {
        const val MAX_FILE = 600_000
    }
}
