package pl.foxsoftware.batterywatch.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import pl.foxsoftware.batterywatch.domain.ActionExecutor
import pl.foxsoftware.batterywatch.domain.ChangeKind
import pl.foxsoftware.batterywatch.domain.RepairPlan
import pl.foxsoftware.batterywatch.domain.RepairPlanner

/** Plan naprawy z bieżących danych, wspólny dla strony planu i raportu dla AI; null przed pierwszą analizą. */
fun AppGraph.repairPlan(): Flow<RepairPlan?> =
    combine(analysis.state, status.status, changeLog.changes, analysis.markedDone) { d, s, changes, marked ->
        val r = d.report ?: return@combine null
        RepairPlanner.build(
            findings = d.findings,
            offRateNow = r.screenOffPctPerHour.takeIf { r.screenOffTimeMs >= AnalysisRepository.MIN_SCREEN_OFF_FOR_RATE_MS },
            device = s.snapshot,
            restricted = s.restricted.orEmpty(),
            appliedShell = changes.filter { it.kind == ChangeKind.WIFI_SCAN }.map { ActionExecutor.WIFI_SCAN + it.after }.toSet(),
            markedDone = marked,
            shizuku = s.shizuku.granted,
        )
    }.flowOn(Dispatchers.Default)
