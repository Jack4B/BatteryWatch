package pl.foxsoftware.batterywatch.domain

import kotlin.math.roundToInt

/** Pojemność baterii w mAh bez zgadywania: z raportu systemu albo z licznika ładunku, inaczej nieznana. */
object BatteryCapacity {

    private val plausible = 1_000..20_000

    /**
     * @param reportedMah pojemność z batterystats; 0 = brak.
     * @param chargeCounterUah ładunek w baterii teraz. Przy niskim poziomie błąd zaokrąglenia procentów jest za duży.
     */
    fun estimate(reportedMah: Int, chargeCounterUah: Long?, levelPct: Int?): Int? {
        if (reportedMah in plausible) return reportedMah
        if (chargeCounterUah == null || levelPct == null || levelPct < 20) return null
        return (chargeCounterUah / 1000.0 / levelPct * 100).roundToInt().takeIf { it in plausible }
    }
}
