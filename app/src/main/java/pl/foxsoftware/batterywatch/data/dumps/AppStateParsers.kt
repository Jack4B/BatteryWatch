package pl.foxsoftware.batterywatch.data.dumps

import androidx.annotation.StringRes
import pl.foxsoftware.batterywatch.R

/** Kubełki App Standby (UsageStatsManager.STANDBY_BUCKET_*): im dalej, tym rzadziej aplikacja pracuje w tle. */
enum class StandbyBucket(val value: Int, @StringRes val label: Int) {
    EXEMPTED(5, R.string.bucket_exempted),
    ACTIVE(10, R.string.bucket_active),
    WORKING_SET(20, R.string.bucket_working_set),
    FREQUENT(30, R.string.bucket_frequent),
    RARE(40, R.string.bucket_rare),
    RESTRICTED(45, R.string.bucket_restricted),
    NEVER(50, R.string.bucket_never),
    ;

    companion object {
        fun of(value: Int?): StandbyBucket? = entries.firstOrNull { it.value == value }

        /** Do wyboru przez użytkownika, od najłagodniejszego. */
        val selectable = listOf(FREQUENT, RARE, RESTRICTED)
    }
}

/**
 * Parser `am get-standby-bucket`: z pakietem to sama liczba, bez pakietu lista `pakiet: liczba`.
 * Jedno polecenie na wszystkie aplikacje zamiast osobnego procesu dla każdej.
 */
object StandbyBucketParser {

    private val line = Regex("""^\s*(\S+): (\d+)\s*$""")

    fun parseAll(text: String): Map<String, Int> = text.lineSequence()
        .mapNotNull { line.find(it) }
        .mapNotNull { m -> m.groupValues[2].toIntOrNull()?.let { m.groupValues[1] to it } }
        .toMap()

    /** null, gdy wyjście nie jest liczbą (błąd, nieznany pakiet): wtedy stanu nie znamy i nie wolno zgadywać. */
    fun parseOne(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 5..50 }
}

/**
 * Parser `appops get <pakiet> <op>`:
 * ```
 * Uid mode: RUN_ANY_IN_BACKGROUND: allow
 * RUN_ANY_IN_BACKGROUND: ignore; time=+1h2m ago
 * ```
 * albo, gdy nic nie ustawiono:
 * ```
 * No operations.
 * Default mode: allow
 * ```
 */
object AppOpsParser {

    const val DEFAULT = "default"
    val modes = setOf("allow", "ignore", "deny", "default", "foreground")

    /**
     * Tryb ustawiony dla pakietu; [DEFAULT], gdy nie ustawiono żadnego. null = wyjście nierozpoznane.
     * Linię „Uid mode” pomijamy: zmieniamy i przywracamy tylko tryb pakietu.
     */
    fun packageMode(text: String, op: String): String? {
        val lines = text.lines().map { it.trim() }
        lines.firstOrNull { it.startsWith("$op:") }?.let { l ->
            return l.substringAfter("$op:").trim().substringBefore(';').substringBefore(' ').takeIf { it in modes }
        }
        val onlyUid = lines.any { it.startsWith("Uid mode: $op:") }
        return if (onlyUid || lines.any { it.startsWith("No operations") }) DEFAULT else null
    }
}
