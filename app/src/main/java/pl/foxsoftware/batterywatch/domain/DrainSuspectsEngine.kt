package pl.foxsoftware.batterywatch.domain

import androidx.annotation.StringRes
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.BatteryStatsParser
import pl.foxsoftware.batterywatch.data.BatteryStatsReport
import pl.foxsoftware.batterywatch.data.CpuInfo
import pl.foxsoftware.batterywatch.data.DrainSplit
import pl.foxsoftware.batterywatch.data.dumps.AlarmDump
import pl.foxsoftware.batterywatch.data.dumps.CrashingProcess
import pl.foxsoftware.batterywatch.data.dumps.DeviceIdle
import pl.foxsoftware.batterywatch.data.dumps.JobDump
import pl.foxsoftware.batterywatch.data.dumps.PowerDump
import pl.foxsoftware.batterywatch.data.dumps.RunningService
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket
import pl.foxsoftware.batterywatch.data.packageName
import kotlin.math.roundToInt

/** Źródła danych o aplikacjach poza batterystats. [needsShizuku]: bez Shizuku (uid shell) system ich nie da. */
enum class SignalSource(@StringRes val label: Int, val needsShizuku: Boolean) {
    WAKELOCKS(R.string.source_power, false),
    DOZE(R.string.source_deviceidle, false),
    ALARMS(R.string.source_alarm, false),
    JOBS(R.string.source_jobs, false),
    SERVICES(R.string.source_services, false),
    PROCESSES(R.string.source_processes, false),
    BUCKETS(R.string.source_buckets, true),
    CPU(R.string.source_cpu, true),
}

/** Odczyty na żywo; null = źródło niedostępne (brak uprawnień, Shizuku albo nieznany format). */
data class DeepSignals(
    val power: PowerDump? = null,
    val idle: DeviceIdle? = null,
    val alarms: AlarmDump? = null,
    val jobs: JobDump? = null,
    val services: List<RunningService>? = null,
    val crashes: List<CrashingProcess>? = null,
    /** Pakiet -> numer kubełka App Standby. */
    val buckets: Map<String, Int>? = null,
    val cpu: CpuInfo? = null,
) {
    val missing: Set<SignalSource>
        get() = buildSet {
            if (power == null) add(SignalSource.WAKELOCKS)
            if (idle == null) add(SignalSource.DOZE)
            if (alarms == null) add(SignalSource.ALARMS)
            if (jobs == null) add(SignalSource.JOBS)
            if (services == null) add(SignalSource.SERVICES)
            if (crashes == null) add(SignalSource.PROCESSES)
            if (buckets == null) add(SignalSource.BUCKETS)
            if (cpu == null) add(SignalSource.CPU)
        }
}

enum class Risk(@StringRes val label: Int) { HIGH(R.string.risk_high), MEDIUM(R.string.risk_medium), LOW(R.string.risk_low) }

/** Składowe oceny; [max] punktów w sumie daje 100. */
enum class MetricKind(@StringRes val label: Int, val max: Int) {
    SCREEN_OFF(R.string.metric_screen_off, 35),
    WAKELOCKS(R.string.metric_wakelocks, 20),
    ALARMS(R.string.metric_alarms, 15),
    JOBS(R.string.metric_jobs, 10),
    CPU(R.string.metric_cpu, 10),
    DOZE(R.string.metric_doze, 10),
}

/** [value] null = brak danych: UI pokazuje „–”, a nie zero. */
data class Metric(val kind: MetricKind, val points: Double, val value: Txt?) {
    val fraction get() = (points / kind.max).coerceIn(0.0, 1.0).toFloat()
}

data class Suspect(
    val uid: Int,
    val name: String,
    val packageName: String?,
    /** 0–100. */
    val score: Int,
    val risk: Risk,
    val metrics: List<Metric>,
    /** Dlaczego podejrzana, od najważniejszego powodu. */
    val reasons: List<Txt>,
    /** Nie null = tylko pokazujemy, bez ograniczania. */
    val protection: ProtectionReason?,
    val onUserDozeWhitelist: Boolean,
    val bucket: StandbyBucket?,
)

/**
 * Drain Suspect Score: ile aplikacja przeszkadza telefonowi oszczędzać baterię, 0–100.
 * Te same dane zawsze dają ten sam wynik. Brakujące źródło daje 0 punktów i nie zmienia pozostałych,
 * więc bez Shizuku ocena jest najwyżej zaniżona, nigdy zawyżona.
 */
object DrainSuspectsEngine {

    const val HIGH = 60
    const val MEDIUM = 30
    /** Poniżej tego aplikacja nie jest podejrzana. */
    const val LISTED = 10

    /** Wartości, przy których składowa dostaje komplet punktów. */
    private const val FULL_SCREEN_OFF_PCT_PER_HOUR = 0.5
    private const val FULL_WAKELOCK_SHARE = 0.10
    private const val FULL_ALARMS_PER_HOUR = 12.0
    private const val FULL_JOBS_PER_HOUR = 20.0
    private const val FULL_CPU_PCT = 15.0
    /** Od tylu punktów z pozostałych składowych wyjątek z Doze sam staje się problemem. */
    private const val DOZE_MATTERS_FROM = 15.0
    private const val HOUR = 3_600_000.0

    /**
     * @param identify UID -> nazwa i pakiet do pokazania.
     * @param ignored pakiety oznaczone przez użytkownika jako „Nie ruszaj”.
     * @param capacityMah pojemność baterii; null, gdy nieznana (wtedy zużycie przeliczamy ze zmierzonego spadku w %).
     */
    fun evaluate(
        report: BatteryStatsReport?,
        signals: DeepSignals,
        name: (Int) -> String,
        packageOf: (Int) -> String?,
        protection: (Int) -> ProtectionReason?,
        ignored: Set<String>,
        capacityMah: Int?,
    ): List<Suspect> {
        val uids = buildSet {
            report?.apps?.forEach { add(it.uid) }
            signals.alarms?.packages?.forEach { add(it.uid) }
            signals.jobs?.packages?.forEach { add(it.uid) }
            signals.power?.wakeLocks?.forEach { add(it.blamedUid) }
            signals.crashes?.forEach { add(it.uid) }
        }.filter { it % 100_000 >= FIRST_APP_UID }
        return uids.mapNotNull { uid ->
            val pkg = packageOf(uid)
            if (pkg != null && pkg in ignored) null else score(uid, pkg, report, signals, name, protection, capacityMah)
        }.filter { it.score >= LISTED }
            // Przy równej ocenie kolejność nie może zależeć od kolejności linii w zrzucie
            .sortedWith(compareByDescending<Suspect> { it.score }.thenBy { it.name.lowercase() }.thenBy { it.uid })
    }

    /** Ocena jednej aplikacji, także poniżej progu listy (karta aplikacji pokazuje ją zawsze). */
    fun score(
        uid: Int,
        pkg: String?,
        report: BatteryStatsReport?,
        s: DeepSignals,
        name: (Int) -> String,
        protection: (Int) -> ProtectionReason?,
        capacityMah: Int?,
    ): Suspect {
        val found = mutableListOf<Pair<Double, Txt>>()
        fun why(points: Double, text: Txt) {
            found += points to text
        }
        val app = report?.apps?.firstOrNull { it.uid == uid }
        // Krótkie okno zawyżałoby tempo (jeden alarm w minutę po odłączeniu), więc liczymy co najmniej godzinę
        val offH = report?.let { (it.screenOffTimeMs / HOUR).coerceAtLeast(1.0) }
        val batteryH = report?.let { (it.timeOnBatteryMs / HOUR).coerceAtLeast(1.0) }

        // 1. Zużycie przy zgaszonym ekranie. Latarka ma własne ustalenie, więc jej nie doliczamy.
        val offMah = if (report == null || report.split == DrainSplit.NONE) null
        else ((app?.onBatteryScreenOffMah ?: 0.0) - (app?.screenOffComponents?.get("flashlight")?.mah ?: 0.0)).coerceAtLeast(0.0)
        val pctPerHour = offMah?.let { mah ->
            when {
                capacityMah != null && capacityMah > 0 -> mah / offH!! / capacityMah * 100
                report!!.screenOffDischargeMah > 0 -> mah / report.screenOffDischargeMah * report.screenOffPctPerHour
                else -> null
            }
        }
        val drain = points(MetricKind.SCREEN_OFF, pctPerHour, FULL_SCREEN_OFF_PCT_PER_HOUR)
        if (drain >= 3) why(drain, txt(R.string.why_drain, pctPerHour, offMah!!.roundToInt()))

        // 2. Wakelocki. Odtwarzanie dźwięku to zwykle życzenie użytkownika, więc go nie liczymy.
        val locks = report?.partialWakelocks
            ?.filter { e -> !e.name.startsWith("Audio") && e.owner?.let(BatteryStatsParser::parseUid) == uid }
        val heldMs = locks?.sumOf { it.durationMs }
        val heldCount = locks?.sumOf { it.count } ?: 0
        val live = s.power?.wakeLocks?.filter { it.partial && it.blamedUid == uid && !it.tag.startsWith("Audio") }
            ?.maxByOrNull { it.heldMs ?: 0 }
        var lockPoints = points(MetricKind.WAKELOCKS, heldMs?.let { it / HOUR / offH!! }, FULL_WAKELOCK_SHARE)
        if (heldMs != null && lockPoints >= 2) why(lockPoints, txt(R.string.why_wakelock, FindingsEngine.fmt(heldMs), heldCount))
        // Batterystats liczy wakelock dopiero po zgaszeniu ekranu; wartość ma tłumaczyć punkty, więc pokazujemy dłuższy czas
        val shownLockMs = listOfNotNull(heldMs, live?.takeIf { it.long }?.heldMs).maxOrNull()
        if (live != null && live.long) {
            lockPoints = maxOf(lockPoints, MetricKind.WAKELOCKS.max / 2.0)
            why(lockPoints, live.heldMs?.let { txt(R.string.why_wakelock_live, FindingsEngine.fmt(it)) } ?: txt(R.string.why_wakelock_live_unknown))
        }

        // 3. Alarmy budzące telefon: od odłączenia (batterystats) i od włączenia telefonu (alarm); bierzemy gorsze tempo
        val sinceUnplug = batteryH?.let { (app?.wakeupAlarms ?: 0) / it }
        val alarmStats = s.alarms?.packages?.filter { it.uid == uid }
        val sinceBoot = s.alarms?.uptimeMs?.let { up -> alarmStats.orEmpty().sumOf { it.wakeups } / (up / HOUR).coerceAtLeast(1.0) }
        val alarmsPerHour = listOfNotNull(sinceUnplug, sinceBoot).maxOrNull()
        val alarmPoints = points(MetricKind.ALARMS, alarmsPerHour, FULL_ALARMS_PER_HOUR)
        if (alarmPoints >= 2) why(alarmPoints, txt(R.string.why_alarms, alarmsPerHour))

        // 4. Zadania w tle: częstotliwość, przekroczone limity czasu, ponawianie po błędach, padające procesy
        val job = s.jobs?.packages?.filter { it.uid == uid }.orEmpty()
        val jobsPerHour = s.jobs?.let { d -> job.sumOf { it.runs } / (d.periodMs / HOUR).coerceAtLeast(1.0) }
        val timeouts = job.sumOf { it.timeouts }
        val failures = job.maxOfOrNull { it.maxFailures } ?: 0
        val crash = s.crashes?.filter { it.uid == uid }?.maxByOrNull { it.crashes }
        val restarts = s.services?.filter { pkg != null && it.packageName == pkg && it.userId == uid / 100_000 }?.maxOfOrNull { it.restarts } ?: 0
        val unstable = crash != null && (crash.bad || crash.crashes >= 3) || restarts >= 3
        var jobPoints = points(MetricKind.JOBS, jobsPerHour, FULL_JOBS_PER_HOUR)
        if (jobPoints >= 2) why(jobPoints, txt(R.string.why_jobs, jobsPerHour))
        if (timeouts >= 2) {
            jobPoints = maxOf(jobPoints, 6.0)
            why(6.0, txt(R.string.why_job_timeouts, timeouts))
        }
        if (failures >= 3) {
            jobPoints = maxOf(jobPoints, 6.0)
            why(6.0, txt(R.string.why_job_failures, failures))
        }
        if (unstable) {
            jobPoints = maxOf(jobPoints, 6.0)
            why(6.0, txt(R.string.why_restarts, maxOf(crash?.crashes ?: 0, restarts)))
        }

        // 5. Procesor teraz
        val cpuPct = s.cpu?.let { c -> if (pkg == null) 0.0 else c.processes.filter { it.packageName == pkg }.sumOf { it.totalPct } }
        val cpuPoints = points(MetricKind.CPU, cpuPct, FULL_CPU_PCT)
        if (cpuPoints >= 2) why(cpuPoints, txt(R.string.why_cpu, cpuPct))

        // 6. Wyjątek z Doze szkodzi dopiero wtedy, gdy aplikacja naprawdę pracuje w tle
        val whitelisted = pkg != null && s.idle?.userWhitelist?.contains(pkg) == true
        val others = drain + lockPoints + alarmPoints + jobPoints + cpuPoints
        val dozePoints = if (whitelisted && others >= DOZE_MATTERS_FROM) MetricKind.DOZE.max.toDouble() else 0.0
        if (dozePoints > 0) why(dozePoints, txt(R.string.why_doze))

        val foreground = pkg != null && s.services.orEmpty()
            .any { it.packageName == pkg && it.userId == uid / 100_000 && it.foreground && (it.ageMs ?: 0) >= 3_600_000 }
        // Sama usługa pierwszoplanowa nie daje punktów: nawigacja czy muzyka działają tak celowo. Tłumaczy resztę.
        if (foreground && found.isNotEmpty()) why(0.0, txt(R.string.why_foreground_service))

        val score = (others + dozePoints).roundToInt().coerceIn(0, 100)
        return Suspect(
            uid = uid,
            name = name(uid),
            packageName = pkg,
            score = score,
            risk = when {
                score >= HIGH -> Risk.HIGH
                score >= MEDIUM -> Risk.MEDIUM
                else -> Risk.LOW
            },
            metrics = listOf(
                Metric(MetricKind.SCREEN_OFF, drain, pctPerHour?.let { txt(R.string.value_pct_per_hour, it) }),
                Metric(MetricKind.WAKELOCKS, lockPoints, shownLockMs?.let { Txt.Raw(FindingsEngine.fmt(it)) }),
                Metric(MetricKind.ALARMS, alarmPoints, alarmsPerHour?.let { txt(R.string.value_per_hour, it) }),
                Metric(MetricKind.JOBS, jobPoints, jobsPerHour?.let { txt(R.string.value_per_hour, it) }),
                Metric(MetricKind.CPU, cpuPoints, cpuPct?.let { txt(R.string.value_pct, it) }),
                Metric(
                    MetricKind.DOZE, dozePoints,
                    s.idle?.let { txt(if (whitelisted) R.string.value_doze_exempt else R.string.value_doze_normal) },
                ),
            ),
            reasons = found.sortedByDescending { it.first }.map { it.second },
            protection = protection(uid),
            onUserDozeWhitelist = whitelisted,
            bucket = pkg?.let { StandbyBucket.of(s.buckets?.get(it)) },
        )
    }

    private const val FIRST_APP_UID = 10_000

    private fun points(kind: MetricKind, value: Double?, full: Double): Double =
        if (value == null || value.isNaN() || value <= 0) 0.0 else (value / full).coerceAtMost(1.0) * kind.max
}
