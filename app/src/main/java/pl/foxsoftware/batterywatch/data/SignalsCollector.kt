package pl.foxsoftware.batterywatch.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.data.dumps.ActivityProcessesParser
import pl.foxsoftware.batterywatch.data.dumps.ActivityServicesParser
import pl.foxsoftware.batterywatch.data.dumps.AlarmParser
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdleParser
import pl.foxsoftware.batterywatch.data.dumps.JobSchedulerParser
import pl.foxsoftware.batterywatch.data.dumps.PowerDumpParser
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucketParser
import pl.foxsoftware.batterywatch.domain.DeepSignals

/**
 * Zbiera odczyty dla oceny podejrzanych, wszystkie naraz. Każde źródło jest niezależne: brak Shizuku, uprawnienia
 * albo zmieniony format jednego zrzutu zostawia pozostałe. Tylko odczyt, nic nie zmienia.
 */
class SignalsCollector(
    private val dumpsys: suspend (Array<out String>) -> String = { ShellRunner.dumpsys(*it) },
    private val shell: CommandShell = ShizukuShell,
) {

    suspend fun collect(): DeepSignals = coroutineScope {
        val power = async { read("power") { PowerDumpParser.parse(it).takeIf { p -> p.wakefulness != null } } }
        val idle = async { read("deviceidle") { DeviceIdleParser.parse(it).takeIf { d -> d.deepState != null || d.systemWhitelist.isNotEmpty() } } }
        val alarms = async { read("alarm") { AlarmParser.parse(it).takeIf { a -> a.uptimeMs != null } } }
        val jobs = async { read("jobscheduler") { JobSchedulerParser.parse(it).takeIf { j -> j.periodMs > 0 } } }
        val services = async { read("activity", "services") { ActivityServicesParser.parse(it).takeIf { s -> s.isNotEmpty() } } }
        val crashes = async { read("activity", "processes") { t -> ActivityProcessesParser.parse(t).takeIf { "ACTIVITY MANAGER RUNNING PROCESSES" in t } } }
        val buckets = async { command("am get-standby-bucket") { StandbyBucketParser.parseAll(it).takeIf { b -> b.isNotEmpty() } } }
        val cpu = async { cpu() }
        DeepSignals(
            power.await(), idle.await(), alarms.await(), jobs.await(), services.await(), crashes.await(), buckets.await(), cpu.await(),
        )
    }

    /** Część producentów zwraca procesowi aplikacji puste cpuinfo; przez Shizuku idzie jako uid shell. */
    private suspend fun cpu(): CpuInfo? {
        if (!shell.available()) return null
        return command("dumpsys cpuinfo") { CpuInfoParser.parse(it).takeIf { c -> c.processes.isNotEmpty() } }
    }

    private suspend fun <T> read(vararg args: String, parse: (String) -> T?): T? =
        guarded(args.joinToString(" ")) { parse(dumpsys(args)) }

    private suspend fun <T> command(command: String, parse: (String) -> T?): T? {
        if (!shell.available()) return null
        return guarded(command) { shell.run(command).takeIf { it.ok }?.let { parse(it.output) } }
    }

    private suspend fun <T> guarded(name: String, block: suspend () -> T?): T? = try {
        val r = block()
        if (r == null) Diag.parser(name, "no data recognised")
        r
    } catch (e: CancellationException) {
        throw e
    } catch (e: PermissionDeniedException) {
        // Zwykły stan bez uprawnień; UI i tak o nim mówi
        Diag.event("signals", "$name: missing ${e.permission}")
        null
    } catch (e: Exception) {
        Diag.warn("signals", "$name: $e")
        null
    }
}
