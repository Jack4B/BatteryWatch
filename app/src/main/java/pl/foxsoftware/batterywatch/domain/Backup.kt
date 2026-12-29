package pl.foxsoftware.batterywatch.domain

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.foxsoftware.batterywatch.data.PackageNames
import pl.foxsoftware.batterywatch.data.dumps.AppOpsParser
import pl.foxsoftware.batterywatch.data.dumps.StandbyBucket

/** Jedna zapisana wartość; pola jak w [Change]. [value] null = ustawienie nie miało wartości. */
data class SavedState(val kind: ChangeKind, val key: String, val detail: String, val value: String?) {

    /** Kopię można wczytać z pliku, który ktoś mógł zmienić: przyjmujemy tylko to, co sami zapisujemy. */
    val valid: Boolean
        get() = when (kind) {
            ChangeKind.APP_OP -> PackageNames.isValid(key) && BackgroundOp.of(detail) != null && value in AppOpsParser.modes
            ChangeKind.BUCKET -> PackageNames.isValid(key) && detail.isEmpty() && value?.toIntOrNull() in StandbyBucket.EXEMPTED.value..StandbyBucket.NEVER.value
            ChangeKind.DOZE -> PackageNames.isValid(key) && detail.isEmpty() && (value == Change.LISTED || value == Change.NOT_LISTED)
            ChangeKind.WIFI_SCAN -> key == WIFI_SCAN_KEY && (value == "enabled" || value == "disabled")
            ChangeKind.SYSTEM -> when (key) {
                // -1 = nigdy, na części telefonów
                SCREEN_TIMEOUT -> value == null || value == "-1" || (value.toIntOrNull() ?: 0) >= 1_000
                BRIGHTNESS_MODE -> value in switch
                else -> false
            }
            ChangeKind.GLOBAL -> key == BLE_SCAN && value in switch
            // Preset ich nie zmienia, więc nie trafiają do kopii
            ChangeKind.SECURE, ChangeKind.NET -> false
        }

    companion object {
        const val WIFI_SCAN_KEY = "wifi_scan"
        const val SCREEN_TIMEOUT = "screen_off_timeout"
        const val BRIGHTNESS_MODE = "screen_brightness_mode"
        const val BLE_SCAN = "ble_scan_always_enabled"
        private val switch = setOf(null, "0", "1")
    }
}

/**
 * Stan telefonu sprzed presetu. Dziennik zmian pozwala cofnąć każdą zmianę osobno, ale ginie razem z aplikacją;
 * kopia trafia też do Pobranych, więc działa po ponownej instalacji.
 */
data class Backup(val createdAt: Long, val items: List<SavedState>) {

    val packages get() = items.filter { it.kind.aboutApp }.map { it.key }.distinct()

    fun encode(): String = json().toString(1)

    private fun json(): JSONObject {
        val arr = JSONArray()
        for (s in items) {
            val o = JSONObject().put("kind", s.kind.code).put("key", s.key).put("detail", s.detail)
            // Brak pola = ustawienie nie miało wartości
            s.value?.let { o.put("value", it) }
            arr.put(o)
        }
        return JSONObject().put(KEY, VERSION).put("created", createdAt).put("items", arr)
    }

    companion object {
        const val KEY = "batterywatch_backup"
        private const val VERSION = 1

        /** null, gdy choć jedna pozycja jest nieprawidłowa: z uszkodzonej kopii nie przywracamy połowy. */
        fun decode(o: JSONObject): Backup? {
            if (o.optInt(KEY) != VERSION) return null
            val items = o.optJSONArray("items").items().map { item ->
                val i = item as? JSONObject ?: return null
                val kind = ChangeKind.entries.firstOrNull { it.code == i.optString("kind") } ?: return null
                SavedState(kind, i.optString("key"), i.optString("detail"), if (i.has("value")) i.optString("value") else null)
                    .takeIf { it.valid } ?: return null
            }
            return if (items.isEmpty()) null else Backup(o.optLong("created"), items)
        }

        fun encodeAll(list: List<Backup>): String = JSONArray(list.map { it.json() }).toString()

        fun decodeAll(json: String?): List<Backup> = try {
            JSONArray(json.orEmpty()).items().mapNotNull { (it as? JSONObject)?.let(::decode) }
        } catch (_: JSONException) {
            emptyList()
        }
    }
}

/** Gdzie trzymamy ostatnie kopie. Zapis musi być trwały po powrocie z [save]. */
interface BackupStore {
    fun load(): String?
    fun save(json: String): Boolean
}
