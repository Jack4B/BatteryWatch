package pl.foxsoftware.batterywatch.ui

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import pl.foxsoftware.batterywatch.data.CsvExport
import pl.foxsoftware.batterywatch.data.HistoryDb
import pl.foxsoftware.batterywatch.data.HistoryStats
import pl.foxsoftware.batterywatch.data.Sample
import pl.foxsoftware.batterywatch.domain.BatteryInsights
import pl.foxsoftware.batterywatch.domain.DaySummary
import pl.foxsoftware.batterywatch.domain.HistoryAnalyzer
import pl.foxsoftware.batterywatch.domain.NightSummary
import pl.foxsoftware.batterywatch.domain.TimePoint

/** Historia dla wybranego zakresu [from]..[to]: serie do wykresów z osią czasu i podsumowanie dzienne. */
data class HistoryState(
    val samples: List<Sample>,
    val stats: HistoryStats,
    val levelSeries: List<List<TimePoint>>,
    val tempSeries: List<List<TimePoint>>,
    val days: List<DaySummary>,
    /** Do 14 ostatnich nocy, niezależnie od wybranego zakresu: jedna noc niczego nie pokazuje. */
    val nights: List<NightSummary>,
    val from: Long,
    val to: Long,
)

class HistoryViewModel(app: Application) : GraphViewModel(app) {

    private val _state = MutableStateFlow<HistoryState?>(null)
    val state: StateFlow<HistoryState?> = _state.asStateFlow()

    private var job: Job? = null

    /** Nowy zakres przerywa wczytywanie poprzedniego, inaczej wolniejszy wynik nadpisałby nowszy. */
    fun load(hours: Int) {
        job?.cancel()
        job = launchSafely("history") {
            val to = System.currentTimeMillis()
            val from = to - hours * 3_600_000L
            val all = withContext(Dispatchers.IO) { graph.historyDb.since(minOf(from, to - NIGHTS * 86_400_000L)) }
            val samples = all.filter { it.timestamp >= from }
            _state.value = withContext(Dispatchers.Default) {
                HistoryState(
                    samples = samples,
                    stats = HistoryDb.stats(samples),
                    levelSeries = HistoryAnalyzer.series(samples) { it.levelPct.toFloat() },
                    tempSeries = HistoryAnalyzer.series(samples) { it.temperatureC.toFloat() },
                    days = HistoryAnalyzer.daily(samples),
                    nights = BatteryInsights.nights(all, to).take(NIGHTS),
                    // Oś czasu od pierwszej próbki, gdy danych jest mniej niż wybrany zakres (np. świeża instalacja)
                    from = maxOf(from, samples.firstOrNull()?.timestamp ?: from),
                    to = to,
                )
            }
        }
    }

    private companion object {
        const val NIGHTS = 14
    }

    /** Próbki z wybranego zakresu. */
    fun export(uri: Uri) = exportCsv(uri) { CsvExport.history(_state.value?.samples.orEmpty()) }
}
