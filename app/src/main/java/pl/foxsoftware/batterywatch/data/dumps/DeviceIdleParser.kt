package pl.foxsoftware.batterywatch.data.dumps

/** Stan Doze i wyjątki z oszczędzania energii. */
data class DeviceIdle(
    /** ACTIVE, INACTIVE, IDLE_PENDING, SENSING, LOCATING, IDLE, IDLE_MAINTENANCE…; null, gdy brak. */
    val deepState: String?,
    /** ACTIVE, INACTIVE, IDLE, WAITING_FOR_NETWORK, IDLE_MAINTENANCE, OVERRIDE; null, gdy brak. */
    val lightState: String?,
    /** Wyjątki producenta: nie da się ich usunąć zwykłym poleceniem i nie ruszamy ich. */
    val systemWhitelist: Set<String>,
    /** Wyjątki dodane przez użytkownika albo aplikację za jego zgodą. */
    val userWhitelist: Set<String>,
) {
    val deepIdle get() = deepState == "IDLE" || deepState == "IDLE_MAINTENANCE"
    val lightIdle get() = lightState == "IDLE" || lightState == "IDLE_MAINTENANCE" || lightState == "OVERRIDE"
}

/**
 * Parser `dumpsys deviceidle`. Sekcje z listami mają wcięcie 2 spacje, pakiety 4:
 * ```
 *   Whitelist (except idle) system apps:
 *     com.android.providers.downloads
 *   Whitelist system apps:
 *     com.google.android.gms
 *   Whitelist user apps:
 *     com.whatsapp
 *   mState=ACTIVE mLightState=INACTIVE
 * ```
 * Rozumie też krótką postać z `dumpsys deviceidle whitelist`: `system,pkg,uid` / `user,pkg,uid`.
 */
object DeviceIdleParser {

    private val state = Regex("""^\s*mState=(\w+)""")
    private val light = Regex("""\bmLightState=(\w+)""")
    private val csv = Regex("""^(system-excidle|system|user),([^,\s]+),\d+\s*$""")

    fun parse(text: String): DeviceIdle {
        var deep: String? = null
        var lightState: String? = null
        val system = mutableSetOf<String>()
        val removed = mutableSetOf<String>()
        val user = mutableSetOf<String>()
        var target: MutableSet<String>? = null
        for (line in text.lineSequence()) {
            csv.find(line)?.let { m ->
                (if (m.groupValues[1] == "user") user else system) += m.groupValues[2]
                target = null
            }
            val isSection = line.startsWith("  ") && !line.startsWith("   ")
            if (isSection) {
                target = when (line.trim()) {
                    // „except idle”: działają w tle, ale podczas głębokiego Doze śpią jak inne
                    "Whitelist (except idle) system apps:" -> null
                    "Whitelist system apps:" -> system
                    "Removed from whitelist system apps:" -> removed
                    "Whitelist user apps:" -> user
                    else -> null
                }
                state.find(line)?.let { deep = it.groupValues[1] }
                light.find(line)?.let { lightState = it.groupValues[1] }
            } else if (line.startsWith("    ")) {
                line.trim().takeIf { it.isNotEmpty() && ' ' !in it }?.let { target?.add(it) }
            }
        }
        return DeviceIdle(deep, lightState, system - removed, user)
    }
}
