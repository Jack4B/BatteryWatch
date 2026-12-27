package pl.foxsoftware.batterywatch.data.diag

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Wszystko, co trafia do raportu błędu. Bez danych osobowych: teksty z zewnątrz przechodzą przez [Redactor]. */
data class ReportInput(
    val appVersion: String,
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    /** Np. numer kompilacji nakładki producenta (Build.DISPLAY). */
    val build: String,
    val language: String,
    /** Nazwa uprawnienia -> czy nadane. */
    val permissions: List<Pair<String, Boolean>>,
    val shizuku: String,
    /** Np. "Doze whitelist" -> "missing: PERMISSION_DENIED". */
    val sources: List<Pair<String, String>>,
    /** Opis użytkownika; pusty = zostaje miejsce do wypełnienia. */
    val description: String,
    val crash: String?,
    val problems: List<String>,
    /** Nazwa zrzutu -> kilkadziesiąt pierwszych linii. Tylko za zgodą użytkownika. */
    val dumpHeads: List<Pair<String, String>>,
)

/**
 * Raport w Markdownie. Nagłówki są takie same jak pola w `.github/ISSUE_TEMPLATE/bug_report.yml`,
 * więc całość można wkleić w zgłoszenie na GitHubie. Treść jest po angielsku i polsku jak szablon.
 */
object ReportBuilder {

    fun markdown(r: ReportInput, redactor: Redactor): String {
        val head = buildString {
            section("Phone model / Model telefonu", "${r.manufacturer} ${r.model}")
            section("Android version / Wersja Androida", "Android ${r.androidRelease} (SDK ${r.sdk}), ${r.build}")
            section(
                "What happened? / Co się stało?",
                r.description.trim().ifEmpty { "_(please describe / opisz, co się stało)_" },
            )
            section(
                "Output of setup_permissions.sh",
                fence(r.permissions.joinToString("\n") { (name, ok) -> (if (ok) "✓ " else "✗ ") + name }),
            )
        }
        val diagnostics = buildString {
            append("- BatteryWatch: ${r.appVersion}\n- Language: ${r.language}\n- Shizuku: ${r.shizuku}\n")
            for ((name, state) in r.sources) append("- $name: $state\n")
            r.crash?.let { append("\n**Crash / Awaria**\n\n").append(fence(it)).append('\n') }
            append("\n**Recent errors / Ostatnie błędy**\n\n")
            append(if (r.problems.isEmpty()) "none / brak\n" else fence(r.problems.joinToString("\n")) + "\n")
            for ((name, text) in r.dumpHeads) {
                // Zrzuty mają nazwy zainstalowanych aplikacji: ukrywamy je mocniej niż resztę raportu
                append("\n**dumpsys $name**\n\n").append(fence(redactor.redactAll(text))).append('\n')
            }
        }
        // Model telefonu i opis pisze użytkownik albo producent, więc redakcja obejmuje całość
        return redactor.redact(head + buildString { section("Diagnostics / Diagnostyka", diagnostics.trimEnd()) })
    }

    private fun StringBuilder.section(title: String, body: String) {
        append("### ").append(title).append("\n\n").append(body).append("\n\n")
    }

    /** Płotek dłuższy niż najdłuższy ciąg ``` w treści, żeby treść nie mogła go zamknąć. */
    private fun fence(text: String): String {
        val longest = Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0
        val f = "`".repeat(maxOf(3, longest + 1))
        return "$f\n${text.trimEnd()}\n$f"
    }

    fun zip(files: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, text) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
