package pl.foxsoftware.batterywatch.data.diag

/**
 * Usuwa z tekstu dane osobowe, zanim trafi on do dziennika diagnostyki albo raportu.
 * Działa przy zapisie, nie dopiero przy udostępnianiu: w pliku na telefonie też ich nie ma.
 *
 * @param secrets dodatkowe napisy do ukrycia, np. nazwa telefonu nadana przez użytkownika („Pixel Ani”).
 */
class Redactor(secrets: Collection<String> = emptyList()) {

    private val secrets = secrets.map { it.trim() }.filter { it.length >= 3 }.distinct().sortedByDescending { it.length }

    fun redact(text: String): String {
        var out = text
        for (s in secrets) out = out.replace(s, "<device-name>", ignoreCase = true)
        for ((regex, replacement) in rules) out = regex.replace(out, replacement)
        return out
    }

    /**
     * Jak [redact], a do tego ukrywa nazwy pakietów spoza systemu: lista zainstalowanych aplikacji też jest prywatna.
     * Pakiety systemowe i nazwy klas Androida zostają, bo bez nich zgłoszenie nic nie mówi.
     */
    fun redactAll(text: String): String = packageName.replace(redact(text)) { m ->
        if (keptPrefixes.any { m.value == it || m.value.startsWith("$it.") }) m.value else "<pkg>"
    }

    private companion object {
        // Uwaga na silnik Androida (ICU): „[:” w klasie znaków otwiera klasę POSIX, czego JVM w testach nie pokaże.
        // Kolejność ma znaczenie: MAC przed IPv6, konto w tagu *sync* przed e-mailem
        val rules: List<Pair<Regex, String>> = listOf(
            // "*sync*/gmail-ls/com.google/jan@example.com" albo nazwa konta bez małpy
            Regex("""(\*sync\*/[^/\s'"]+/[^/\s'"]+/)[^\s'",)]+""") to "$1<account>",
            Regex("""(Account\s*\{\s*name=)[^,}]*""") to "$1<account>",
            Regex("""(?i)\b(account(?:_?name)?\s*[=:]\s*)("[^"]*"|[^\s,;})]+)""") to "$1<account>",
            // Limit 64 znaków (tyle dopuszcza standard): bez niego długi ciąg bez spacji sprawdzałby się w czasie kwadratowym
            // Usługi sprzętowe Androida też mają małpę, ale po niej wersję: vendor.audio@7.0-service, IComposer@2.4::
            Regex("""[A-Za-z0-9._%+-]{1,64}@(?!\d+\.\d+(?:-[si]|::))[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+""") to "<email>",
            // SSID w cudzysłowie może mieć spacje; bez cudzysłowu kończy go przecinek albo koniec linii
            Regex("""(?i)\b((?:wifi_?)?ssid\s*[=:]\s*)("[^"]*"|'[^']*'|[^\s,;})]+)""") to "$1<ssid>",
            Regex("""(?i)(?<![0-9a-f:])(?:[0-9a-f]{2}[-:]){5}[0-9a-f]{2}(?![0-9a-f:])""") to "<mac>",
            Regex("""(?<![\d.])(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?![\d.]\d|\d)""") to "<ip>",
            Regex("""(?i)(?<![\w:.])(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}(?![\w:])""") to "<ip>",
            Regex("""(?i)(?<![\w:.])(?:[0-9a-f]{1,4}:){1,6}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,5})?(?![\w:])""") to "<ip>",
            Regex("""(?i)\b((?:ro\.)?(?:boot\.)?(?:serial(?:[ _]?(?:no|number))?|imei|imsi|meid|iccid|android_id|phone[ _]?number|msisdn)\s*[=:]\s*)"?[\w+-]+"?""")
                to "$1<serial>",
            // IMEI, IMSI, ICCID i numery telefonów bez etykiety
            Regex("""(?<![\w.])\d{14,20}(?![\w.])""") to "<number>",
            Regex("""(?<![\w.])\+\d{9,15}(?!\w)""") to "<number>",
        )

        val packageName = Regex(
            """\b(?:(?:[a-z][a-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*){2,})|(?:(?:com|org|net|io|me|app|dev|pl|de|eu|co|ru|fr|uk|it|es|cz|tv|info)\.[A-Za-z_][A-Za-z0-9_]*))""",
        )
        val keptPrefixes = listOf(
            "pl.foxsoftware.batterywatch", "android", "androidx", "com.android", "com.google.android.gms", "com.google.android.gsf",
            "java", "javax", "kotlin", "kotlinx", "dalvik", "libcore", "org.json", "rikka.shizuku", "moe.shizuku",
            "sun.misc", "com.google.android.material",
        )
    }
}
