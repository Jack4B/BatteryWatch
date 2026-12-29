package pl.foxsoftware.batterywatch

import android.app.Application
import pl.foxsoftware.batterywatch.state.AppGraph

class BatteryWatchApp : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        // Przed wszystkim innym, żeby złapać też awarie startu
        graph.diagnostics.start()
        graph.status.start()
    }
}
