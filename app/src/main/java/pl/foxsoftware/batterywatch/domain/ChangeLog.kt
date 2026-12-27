package pl.foxsoftware.batterywatch.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Rodzaj zmiany w telefonie. [code] trafia do zapisu, więc nie wolno go zmieniać. */
enum class ChangeKind(val code: String) {
    /** Settings.Global; [Change.key] = nazwa ustawienia. */
    GLOBAL("global"),
    /** Settings.System. */
    SYSTEM("system"),
    /** Settings.Secure. */
    SECURE("secure"),
    /** Stałe skanowanie Wi-Fi: trzyma je moduł Wi-Fi, więc zmienia się poleceniem, a nie ustawieniem. */
    WIFI_SCAN("wifi_scan"),
    /** AppOps; key = pakiet, [Change.detail] = operacja. */
    APP_OP("appop"),
    /** Kubełek App Standby; key = pakiet. */
    BUCKET("bucket"),
    /** Wyjątek z Doze dodany przez użytkownika; key = pakiet, wartości [Change.LISTED] / [Change.NOT_LISTED]. */
    DOZE("doze"),
    /** Dane komórkowe w tle; key = pakiet, wartości z [BackgroundData]. */
    NET("net"),
    ;

    val aboutApp get() = this == APP_OP || this == BUCKET || this == DOZE || this == NET
}

/** Jedna zmiana, którą da się cofnąć. Trzymamy stan sprzed zmiany, a nie gotowe polecenie cofnięcia. */
data class Change(
    val id: Long,
    val kind: ChangeKind,
    val key: String,
    val detail: String = "",
    /** Stan sprzed zmiany; null = ustawienie nie miało wartości i cofnięcie ma je skasować. */
    val before: String?,
    val after: String,
    val timestamp: Long,
) {
    val packageName get() = key.takeIf { kind.aboutApp }

    /** Obecna wartość, gdy po tej zmianie ustawił ją ktoś inny (telefon, inna aplikacja, użytkownik); null = bez zmian albo nie wiadomo. */
    fun overriddenBy(d: DeviceSnapshot): String? = when {
        after.isEmpty() -> null
        kind == ChangeKind.WIFI_SCAN -> d.wifiScanAlways?.let { if (it) "enabled" else "disabled" }
        key == SavedState.SCREEN_TIMEOUT -> d.screenOffTimeoutMs?.toString()
        key == SavedState.BRIGHTNESS_MODE -> d.autoBrightness?.let { if (it) "1" else "0" }
        key == SavedState.BLE_SCAN -> d.bleScanAlways?.let { if (it) "1" else "0" }
        key == PowerSetting.SAVER_LEVEL -> d.saverLevel?.toString()
        else -> PowerSetting.of(kind, key)?.let { d.power[it] }?.let { if (it) "1" else "0" }
    }?.takeIf { it != after }

    companion object {
        const val LISTED = "listed"
        const val NOT_LISTED = "not_listed"
    }
}

/** Gdzie trzymamy dziennik (na telefonie: SharedPreferences). Zapis musi być trwały po powrocie z [save]. */
interface ChangeStore {
    fun load(): String?
    fun save(json: String)
}

/**
 * Dziennik zmian do cofnięcia. Wpis powstaje przed wykonaniem polecenia, a nie po nim: gdy system zabije aplikację
 * w trakcie, zostanie zbędny wpis, a nie zmiana, której nie da się cofnąć.
 */
class ChangeLog(private val store: ChangeStore, private val clock: () -> Long = System::currentTimeMillis) {

    private val _changes = MutableStateFlow(decode(store.load()))

    /** Od najstarszej. */
    val changes: StateFlow<List<Change>> = _changes.asStateFlow()

    fun find(kind: ChangeKind, key: String, detail: String = ""): Change? =
        _changes.value.firstOrNull { it.kind == kind && it.key == key && it.detail == detail }

    fun byId(id: Long): Change? = _changes.value.firstOrNull { it.id == id }

    /**
     * Zapisuje zmianę. Powtórna zmiana tego samego zachowuje pierwotny stan: cofnięcie wraca do tego,
     * co było przed pierwszą zmianą z tej aplikacji. Wyjątek: gdy ustawienie zmienił w międzyczasie ktoś inny
     * (np. użytkownik w Ustawieniach), punktem powrotu staje się jego wartość.
     *
     * @param again ponowne ustawienie wartości, którą ktoś nadpisał: punkt powrotu zostaje pierwotny.
     */
    @Synchronized
    fun record(kind: ChangeKind, key: String, detail: String, before: String?, after: String, again: Boolean = false): Change {
        val old = find(kind, key, detail)
        // Kubełki system zmienia sam, więc tam inna wartość nie znaczy, że wybrał ją użytkownik
        // (a wpisy przeniesione ze starej wersji nie mają zapisanego stanu po zmianie)
        val keepOld = old != null && (again || kind == ChangeKind.BUCKET || old.after == before || old.after.isEmpty())
        val change = Change(
            id = old?.id ?: nextId(),
            kind = kind, key = key, detail = detail,
            before = if (keepOld) old.before else before,
            after = after,
            timestamp = clock(),
        )
        write(_changes.value.filterNot { it.id == change.id } + change)
        return change
    }

    /** Odwołuje [record], gdy polecenie nic nie zmieniło: wraca poprzedni wpis albo żaden. */
    @Synchronized
    fun rollback(change: Change, previous: Change?) {
        write(_changes.value.mapNotNull { if (it.id == change.id) previous else it })
    }

    @Synchronized
    fun remove(id: Long) = write(_changes.value.filterNot { it.id == id })

    private fun write(list: List<Change>) {
        store.save(encode(list))
        _changes.value = list
    }

    /** Rosnące i niepowtarzalne, także przy kilku zmianach w jednej milisekundzie. */
    private fun nextId(): Long = maxOf(clock(), (_changes.value.maxOfOrNull { it.id } ?: 0) + 1)

    private fun encode(list: List<Change>): String {
        val arr = JSONArray()
        for (c in list) {
            val o = JSONObject().put("id", c.id).put("k", c.kind.code).put("key", c.key).put("detail", c.detail)
                .put("after", c.after).put("ts", c.timestamp)
            // Brak pola = brak wartości przed zmianą
            c.before?.let { o.put("before", it) }
            arr.put(o)
        }
        return arr.toString()
    }

    private fun decode(json: String?): List<Change> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = try {
            JSONArray(json)
        } catch (_: JSONException) {
            return emptyList()
        }
        val out = mutableListOf<Change>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.has("u")) {
                out += LegacyChanges.migrate(o.optLong("id"), o.optString("k"), o.optString("key"), o.optString("u"))
                continue
            }
            val kind = ChangeKind.entries.firstOrNull { it.code == o.optString("k") } ?: continue
            out += Change(
                id = o.optLong("id"), kind = kind, key = o.optString("key"), detail = o.optString("detail"),
                before = if (o.has("before")) o.optString("before") else null,
                after = o.optString("after"), timestamp = o.optLong("ts"),
            )
        }
        // Dawne wpisy mogły mieć ten sam numer (dwie zmiany w jednej milisekundzie)
        val used = mutableSetOf<Long>()
        return out.map { c ->
            var id = c.id
            while (!used.add(id)) id++
            c.copy(id = id)
        }
    }
}

/**
 * Wpisy z wersji do 1.4.2 trzymały gotowe polecenie powłoki do cofnięcia. Odczytujemy z niego stan,
 * a samego polecenia już nie uruchamiamy.
 */
internal object LegacyChanges {

    private const val UNSET = "<unset>"
    private val restrict = Regex(
        """^cmd appops set (\S+) RUN_ANY_IN_BACKGROUND (allow|ignore|deny|default|foreground) && am set-standby-bucket \1 (\d+)$""",
    )
    private val wifi = Regex("""^cmd wifi set-scan-always-available (enabled|disabled)$""")

    fun migrate(id: Long, kind: String, key: String, undo: String): List<Change> = when (kind) {
        "global", "system" -> listOf(
            Change(
                id, if (kind == "global") ChangeKind.GLOBAL else ChangeKind.SYSTEM, key,
                before = undo.takeIf { it != UNSET }, after = "", timestamp = id,
            ),
        )
        "shell" -> {
            val r = restrict.find(undo)
            val w = wifi.find(undo)
            when {
                r != null -> listOf(
                    Change(id, ChangeKind.APP_OP, r.groupValues[1], BackgroundOp.RUN_ANY.op, r.groupValues[2], "ignore", id),
                    Change(id + 1, ChangeKind.BUCKET, r.groupValues[1], "", r.groupValues[3], "45", id),
                )
                w != null -> listOf(
                    Change(
                        id, ChangeKind.WIFI_SCAN, "wifi_scan", before = w.groupValues[1],
                        after = if (w.groupValues[1] == "enabled") "disabled" else "enabled", timestamp = id,
                    ),
                )
                else -> emptyList()
            }
        }
        else -> emptyList()
    }
}
