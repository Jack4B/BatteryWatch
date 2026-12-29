package pl.foxsoftware.batterywatch.domain

import androidx.annotation.StringRes
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.data.PackageNames

/** Ograniczenie jednej aplikacji zaproponowane przez AI. */
data class PresetApp(
    val packageName: String,
    val profile: RestrictionProfile,
    /** Uzasadnienie od AI: obcy tekst, tylko do pokazania. */
    val reason: String,
    /** AI uprzedza, że coś może przestać działać. Takiej pozycji nie zaznaczamy sami. */
    val caution: Boolean,
)

/** Ustawienia telefonu, które preset może zmienić, zawsze w stronę oszczędzania. */
sealed interface PresetSetting {
    data class ScreenTimeout(val ms: Long) : PresetSetting
    data object AutoBrightnessOn : PresetSetting
    data object WifiScanOff : PresetSetting
    data object BluetoothScanOff : PresetSetting
}

data class Preset(
    val name: String,
    val apps: List<PresetApp>,
    val settings: List<PresetSetting>,
    /** Pozycje, których nie rozumiemy albo na które nie pozwalamy. */
    val skipped: Int,
)

/** Co jest we wklejonym tekście albo pliku. */
sealed interface Imported {
    data class Ai(val preset: Preset) : Imported
    data class Copy(val backup: Backup) : Imported
    data class Unreadable(@StringRes val reason: Int) : Imported
}

/**
 * Czyta preset z odpowiedzi AI. Tekst jest obcy, więc zawiera tylko wybór z zamkniętej listy: pakiet, jeden z dwóch
 * zestawów ograniczeń i cztery ustawienia. Poleceń ani dowolnych ustawień nie da się w nim przemycić, a ochronę
 * aplikacji sprawdza później [AppController].
 */
object PresetParser {

    const val KEY = "batterywatch_preset"
    private const val VERSION = 1
    private const val MAX_TEXT = 500_000
    const val MAX_APPS = 40
    private const val MAX_NESTED = 100
    private const val MAX_REASON = 240
    private const val MAX_NAME = 80
    private val TIMEOUT_S = 15..600

    /** Nazwa we wzorze: po niej poznajemy, że ktoś wkleił sam raport zamiast odpowiedzi AI. */
    const val SAMPLE_NAME = "…"

    /** Wzór dla AI w raporcie. Ten sam tekst czyta test, więc opis i kod nie mogą się rozjechać. */
    val SAMPLE = """
        {
          "$KEY": $VERSION,
          "name": "$SAMPLE_NAME",
          "apps": [
            {"package": "com.example.shop", "action": "safe", "caution": false, "reason": "…"},
            {"package": "com.example.game", "action": "strong", "caution": true, "reason": "…"}
          ],
          "settings": {"screen_timeout_seconds": 30, "auto_brightness": true, "wifi_scan_always": false, "bluetooth_scan_always": false}
        }
    """.trimIndent()

    fun parse(text: String): Imported {
        if (text.isBlank()) return Imported.Unreadable(R.string.preset_error_empty)
        if (text.length > MAX_TEXT) return Imported.Unreadable(R.string.preset_error_none)
        find(text, KEY)?.let { return preset(it) }
        find(text, Backup.KEY)?.let { o ->
            return Backup.decode(o)?.let(Imported::Copy) ?: Imported.Unreadable(R.string.preset_error_backup)
        }
        return Imported.Unreadable(if (KEY in text || Backup.KEY in text) R.string.preset_error_broken else R.string.preset_error_none)
    }

    private fun preset(o: JSONObject): Imported {
        if (o.optInt(KEY) != VERSION) return Imported.Unreadable(R.string.preset_error_version)
        if (o.optString("name") == SAMPLE_NAME) return Imported.Unreadable(R.string.preset_error_sample)
        var skipped = 0
        val apps = o.optJSONArray("apps").items().mapNotNull { item -> app(item).also { if (it == null) skipped++ } }.distinctBy { it.packageName }
        val s = o.optJSONObject("settings") ?: JSONObject()
        val settings = s.keys().asSequence().toList().sorted().mapNotNull { key -> setting(key, s.opt(key)).also { if (it == null) skipped++ } }
        skipped += (apps.size - MAX_APPS).coerceAtLeast(0)
        if (apps.isEmpty() && settings.isEmpty()) return Imported.Unreadable(R.string.preset_error_nothing)
        return Imported.Ai(Preset(clean(o.optString("name"), MAX_NAME), apps.take(MAX_APPS), settings, skipped))
    }

    private fun app(item: Any?): PresetApp? {
        val o = item as? JSONObject ?: return null
        val pkg = o.optString("package").trim().takeIf { PackageNames.isValid(it) && '.' in it } ?: return null
        val profile = when (o.optString("action").trim().lowercase()) {
            "safe" -> RestrictionProfile.SAFE
            "strong" -> RestrictionProfile.STRONG
            else -> return null
        }
        // Mocne ograniczenie może wyciszyć powiadomienia, więc ostrzegamy, nawet gdy AI tego nie zrobiło
        return PresetApp(pkg, profile, clean(o.optString("reason"), MAX_REASON), o.optBoolean("caution") || profile == RestrictionProfile.STRONG)
    }

    private fun setting(key: String, value: Any?): PresetSetting? = when (key) {
        "screen_timeout_seconds" -> (value as? Number)?.toInt()?.takeIf { it in TIMEOUT_S }?.let { PresetSetting.ScreenTimeout(it * 1000L) }
        "auto_brightness" -> PresetSetting.AutoBrightnessOn.takeIf { value == true }
        "wifi_scan_always" -> PresetSetting.WifiScanOff.takeIf { value == false }
        "bluetooth_scan_always" -> PresetSetting.BluetoothScanOff.takeIf { value == false }
        else -> null
    }

    /** Obiekt JSON z kluczem [key], także gdy wokół jest reszta odpowiedzi AI. */
    private fun find(text: String, key: String): JSONObject? {
        var at = text.indexOf("\"$key\"")
        // Niektóre aplikacje przy kopiowaniu zamieniają proste cudzysłowy na drukarskie
        if (at < 0) return if (typographic.containsMatchIn(text) && key in text) find(text.replace(typographic, "\""), key) else null
        while (at >= 0) {
            // Klucz nie musi być pierwszy: bliższa klamra może należeć do obiektu w środku
            var start = text.lastIndexOf('{', at)
            var tries = 0
            while (start >= 0 && tries++ < MAX_NESTED) {
                objectAt(text, start)?.takeIf { it.has(key) }?.let { return it }
                start = if (start == 0) -1 else text.lastIndexOf('{', start - 1)
            }
            at = text.indexOf("\"$key\"", at + 1)
        }
        return null
    }

    /** Wycina obiekt do pasującej klamry; klamry wewnątrz napisów się nie liczą. */
    private fun objectAt(text: String, start: Int): JSONObject? {
        var depth = 0
        var quoted = false
        var i = start
        while (i < text.length) {
            when (text[i]) {
                '\\' -> if (quoted) i++
                '"' -> quoted = !quoted
                '{' -> if (!quoted) depth++
                '}' -> if (!quoted && --depth == 0) return try {
                    JSONObject(text.substring(start, i + 1))
                } catch (_: JSONException) {
                    null
                }
            }
            i++
        }
        return null
    }

    private fun clean(s: String, max: Int) = s.replace(blank, " ").trim().let { if (it.length > max) it.take(max - 1) + "…" else it }

    private val typographic = Regex("[“”„]")
    /** Także znaki sterujące kierunkiem tekstu, którymi dałoby się podrobić nazwę na liście. */
    private val blank = Regex("""[\s\p{Cntrl}\p{Cf}]+""")
}

internal fun JSONArray?.items(): List<Any?> = if (this == null) emptyList() else (0 until length()).map(::opt)
