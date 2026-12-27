package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Build
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.txt
import pl.foxsoftware.batterywatch.state.AppGraph
import pl.foxsoftware.batterywatch.state.graph
import java.io.IOException

/** Wspólna baza: dostęp do obiektów procesu i praca, w której błąd kończy się komunikatem, a nie zamknięciem aplikacji. */
abstract class GraphViewModel(app: Application) : AndroidViewModel(app) {

    protected val graph: AppGraph = app.graph

    protected fun <T> Flow<T>.state(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    protected fun launchSafely(tag: String, block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.error(tag, e)
            graph.messages.show(txt(R.string.msg_error, e.message ?: e.javaClass.simpleName), reportable = true)
        }
    }

    protected fun copyText(@StringRes label: Int, text: String) {
        val app = getApplication<Application>()
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(app.getString(label), text))
        // Od Androida 13 potwierdzenie skopiowania pokazuje system
        if (Build.VERSION.SDK_INT < 33) graph.messages.show(txt(R.string.report_copied))
    }

    protected fun exportCsv(uri: Uri, build: () -> String) = launchSafely("export") {
        withContext(Dispatchers.IO) {
            val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri")
            out.use { it.write(build().toByteArray()) }
        }
        graph.messages.show(txt(R.string.msg_exported))
    }
}
