package pl.foxsoftware.batterywatch.domain

import androidx.annotation.StringRes
import pl.foxsoftware.batterywatch.R

/** Dlaczego aplikacji nie wolno ograniczać ani zatrzymywać. */
enum class ProtectionReason(@StringRes val label: Int) {
    SELF(R.string.protect_self),
    LAUNCHER(R.string.protect_launcher),
    KEYBOARD(R.string.protect_keyboard),
    PHONE_SMS(R.string.protect_phone_sms),
    ACCESSIBILITY(R.string.protect_accessibility),
    COMPANION(R.string.protect_companion),
    ALARM_CLOCK(R.string.protect_alarm_clock),
    SHIZUKU(R.string.protect_shizuku),
    SYSTEM_CORE(R.string.protect_system),
    OEM_SERVICE(R.string.protect_oem),
    OTHER_PROFILE(R.string.protect_other_profile),
    UNKNOWN(R.string.protect_unknown),
}

/** Co wiadomo o zainstalowanym pakiecie. */
data class AppFacts(
    val packageName: String,
    val system: Boolean,
    val persistent: Boolean,
    /** Ma ikonę w szufladzie aplikacji, czyli użytkownik uruchamia ją sam. */
    val hasLauncherIcon: Boolean,
)

/** Aplikacje pełniące teraz funkcję w systemie; czytane z telefonu, bo użytkownik może je zmienić. */
data class AppRoles(
    val self: String,
    val launchers: Set<String> = emptySet(),
    val keyboards: Set<String> = emptySet(),
    val phoneAndSms: Set<String> = emptySet(),
    val accessibility: Set<String> = emptySet(),
    val companions: Set<String> = emptySet(),
    val alarmClocks: Set<String> = emptySet(),
)

/**
 * Które aplikacje zostawiamy w spokoju. Jedno miejsce dla całej aplikacji: z tych reguł korzysta i lista
 * podejrzanych, i wykonanie akcji (sprawdza je jeszcze raz, tuż przed poleceniem).
 *
 * Nie chronimy wszystkich aplikacji z flagą systemową: preinstalowany YouTube można ograniczyć.
 */
object ProtectionRules {

    /** @return powód ochrony albo null, gdy aplikację wolno ograniczać. */
    fun reason(app: AppFacts, roles: AppRoles): ProtectionReason? {
        val pkg = app.packageName
        return when {
            pkg == roles.self -> ProtectionReason.SELF
            // Ograniczenie albo zatrzymanie ekranu głównego psuje pulpit
            pkg in roles.launchers -> ProtectionReason.LAUNCHER
            // Po zatrzymaniu klawiatury nie da się nic wpisać
            pkg in roles.keyboards -> ProtectionReason.KEYBOARD
            // Wiadomości i połączenia mogłyby nie dochodzić
            pkg in roles.phoneAndSms -> ProtectionReason.PHONE_SMS
            pkg in roles.accessibility -> ProtectionReason.ACCESSIBILITY
            // Ograniczenie zrywa połączenie z zegarkiem albo samochodem
            pkg in roles.companions || pkg in knownCompanions -> ProtectionReason.COMPANION
            // Budzik ma zadzwonić
            pkg in roles.alarmClocks -> ProtectionReason.ALARM_CLOCK
            // Bez niego nie dałoby się cofnąć zmian
            pkg == SHIZUKU -> ProtectionReason.SHIZUKU
            app.persistent -> ProtectionReason.SYSTEM_CORE
            pkg in oemServices -> ProtectionReason.OEM_SERVICE
            pkg in restrictable -> null
            // Prefiks chroni tylko aplikacje systemowe: com.oneplus.note czy com.coloros.translate zainstalowane
            // ze sklepu to zwykłe aplikacje, choć ich pakiety pasują do prefiksów producenta.
            app.system && matches(pkg, corePrefixes) -> ProtectionReason.SYSTEM_CORE
            // U tych producentów pod wspólnym prefiksem są i usługi systemowe, i zwykłe aplikacje (galeria, notatnik).
            // Usługę poznajemy po tym, że użytkownik nie ma jej ikony.
            app.system && !app.hasLauncherIcon && matches(pkg, oemPrefixes) -> ProtectionReason.OEM_SERVICE
            else -> null
        }
    }

    private fun matches(pkg: String, prefixes: List<String>) = prefixes.any { pkg == it || pkg.startsWith("$it.") }

    const val SHIZUKU = "moe.shizuku.privileged.api"

    /** Zwykłe aplikacje, które tylko przypadkiem pasują do [corePrefixes]. */
    private val restrictable = setOf(
        // Chrome ma pakiet com.android.chrome, ale to zwykła przeglądarka, a nie część systemu
        "com.android.chrome",
    )

    private val corePrefixes = listOf(
        "android", "com.android", "com.google.android.gms", "com.google.android.gsf",
        "com.google.android.ext", "com.oplus", "com.oneplus", "com.coloros", "com.heytap",
        "com.qualcomm", "com.qti", "vendor", "org.codeaurora", "com.mediatek",
        // Motorola „Konserwacja baterii” (Battery care): ochrona baterii przy ładowaniu, część systemu
        "com.motorola.batterycare",
        // OnePlus/OPPO: usługa AON (com.aiunit.aon), certyfikaty WAPI, powiadomienia operatora (COTA), FIDO.
        // Tylko te: com.oppo i com.nearme to też zwykłe aplikacje, które wolno ograniczać.
        "com.aiunit", "com.wapi", "com.cota", "com.fido",
    )

    private val oemPrefixes = listOf(
        "com.samsung", "com.sec", "com.miui", "com.xiaomi", "com.motorola", "com.vivo", "com.bbk", "com.iqoo",
        "com.huawei", "com.hihonor", "com.asus", "com.sonymobile", "com.sonyericsson", "com.sony", "com.nothing",
        "com.transsion", "com.lge", "com.realme", "com.oppo", "com.nearme", "com.google.android",
    )

    /** Zarządcy baterii i bezpieczeństwa producentów. Mają ikonę, ale ich zatrzymanie psuje ładowanie i ustawienia. */
    private val oemServices = setOf(
        "com.samsung.android.lool", "com.samsung.android.sm", "com.samsung.android.sm_cn", "com.samsung.android.sm.devicesecurity",
        "com.miui.securitycenter", "com.miui.securityadd", "com.miui.powerkeeper", "com.miui.home",
        "com.huawei.systemmanager", "com.hihonor.systemmanager", "com.asus.mobilemanager",
        "com.vivo.abe", "com.iqoo.secure", "com.iqoo.powersaving", "com.transsion.phonemaster",
        "com.coloros.safecenter", "com.oplus.safecenter", "com.oplus.battery",
    )

    /**
     * Aplikacje zegarków, opasek i samochodu. Zwykle zgłasza je sam system (`dumpsys companiondevice`),
     * ale część paruje się po swojemu i na tej liście jej nie ma.
     */
    private val knownCompanions = setOf(
        "com.google.android.projection.gearhead", "com.google.android.wearable.app", "com.google.android.apps.wear.companion",
        "com.samsung.android.app.watchmanager", "com.samsung.android.app.watchmanager2", "com.samsung.accessory",
        "com.samsung.android.geargplugin", "com.samsung.android.gearoplugin", "com.samsung.android.waterplugin",
        "com.huami.watch.hmwatchmanager", "com.huami.midong", "com.xiaomi.hm.health", "com.xiaomi.wearable", "com.mi.health",
        "com.garmin.android.apps.connectmobile", "com.fitbit.FitbitMobile", "com.heytap.health", "com.heytap.health.international",
        "com.huawei.health", "com.hihonor.health", "com.withings.wiscale2", "com.polar.polarflow", "com.suunto.movescount.android",
        "com.fossil.wearables.fossil", "com.mobvoi.companion.at", "com.nothing.smartcenter", "nodomain.freeyourgadget.gadgetbridge",
        "com.amazfit.watchmanager",
    )
}
