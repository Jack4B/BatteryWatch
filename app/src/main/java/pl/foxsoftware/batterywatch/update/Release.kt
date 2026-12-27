package pl.foxsoftware.batterywatch.update

import org.json.JSONException
import org.json.JSONObject

/** Wydanie z GitHuba, w którym jest wszystko, czego potrzeba do aktualizacji. */
data class Release(val version: Version, val apkUrl: String, val sha256Url: String)

/** Numer X.Y.Z. Wersje z dopiskiem (np. 1.5.0-beta) nie są wydaniami do automatycznej instalacji. */
data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {

    override fun compareTo(other: Version) = compareValuesBy(this, other, Version::major, Version::minor, Version::patch)
    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val pattern = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})""")
        fun parse(text: String): Version? =
            pattern.matchEntire(text.trim())?.destructured?.let { (a, b, c) -> Version(a.toInt(), b.toInt(), c.toInt()) }
    }
}

/** Czysty Kotlin: odpowiedź GitHuba to obce dane, więc wszystko poza oczekiwanym kształtem odrzucamy. */
object ReleaseParser {

    const val REPO = "Jack4B/BatteryWatch"
    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    const val PAGE_URL = "https://github.com/$REPO/releases/latest"

    /** @return null, gdy to nie jest pełne wydanie z plikiem APK i sumą SHA-256. */
    fun parse(json: String): Release? = try {
        val o = JSONObject(json)
        val version = Version.parse(o.optString("tag_name"))
        if (version == null || o.optBoolean("draft") || o.optBoolean("prerelease")) null else {
            // Adresy składamy sami zamiast brać z odpowiedzi; z niej bierzemy tylko to, czy pliki już są
            val assets = o.optJSONArray("assets")
            val names = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it)?.optString("name") }
            val apk = "BatteryWatch-$version.apk"
            val base = "https://github.com/$REPO/releases/download/${tag(o, version)}/"
            if (apk in names && "$apk.sha256" in names) Release(version, base + apk, "$base$apk.sha256") else null
        }
    } catch (_: JSONException) {
        null
    }

    private fun tag(o: JSONObject, version: Version) = if (o.optString("tag_name").startsWith("v")) "v$version" else "$version"

    private val sha = Regex("""^([0-9a-fA-F]{64})(\s|$)""")

    /** Pierwsza kolumna pliku z `sha256sum`. */
    fun sha256(text: String): String? = sha.find(text.trim())?.groupValues?.get(1)?.lowercase()
}
