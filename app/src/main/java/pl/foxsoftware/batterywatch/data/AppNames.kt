package pl.foxsoftware.batterywatch.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import pl.foxsoftware.batterywatch.R
import pl.foxsoftware.batterywatch.domain.AppFacts
import pl.foxsoftware.batterywatch.domain.AppRoles
import pl.foxsoftware.batterywatch.domain.ProtectionReason
import pl.foxsoftware.batterywatch.domain.ProtectionRules

/** Użytkownik aplikacji-klonów (OnePlus/OPPO/Xiaomi „Dual apps”). */
private const val CLONE_USER_ID = 999

/** UID -> czytelna nazwa i pakiet. */
class AppNames(private val context: Context) {

    private val pm = context.packageManager
    private val cache = mutableMapOf<Int, Pair<String, String?>>()

    private val systemUidNames = mapOf(
        0 to R.string.uid_kernel,
        1000 to R.string.uid_android,
        1001 to R.string.uid_radio,
        1017 to R.string.uid_keystore,
        1019 to R.string.uid_drm,
        1040 to R.string.uid_mediaex,
        1041 to R.string.uid_audioserver,
        1046 to R.string.uid_mediacodec,
        1047 to R.string.uid_cameraserver,
        1073 to R.string.uid_network_stack,
        1082 to R.string.uid_art,
        2000 to R.string.uid_shell,
    )

    /** Nazwy własne, których się nie tłumaczy. */
    private val systemUidLiterals = mapOf(1002 to "Bluetooth", 1010 to "Wi-Fi", 1013 to "Media", 1021 to "GPS", 1027 to "NFC")

    /** Etykieta -> UID-y, które ją dostały; do rozróżniania aplikacji o tej samej nazwie (np. dwie "Zdjęcia"). */
    private val labelOwners = mutableMapOf<String, MutableSet<Int>>()

    @Synchronized
    private fun resolve(uid: Int): Pair<String, String?> = cache.getOrPut(uid) {
        systemUidNames[uid]?.let { return@getOrPut context.getString(it) to null }
        systemUidLiterals[uid]?.let { return@getOrPut it to null }
        val pkg = packagesForUid(uid)
            ?: return@getOrPut systemUserName(uid) to null
        val label = try {
            // MATCH_UNINSTALLED_PACKAGES: aplikacja może być zainstalowana tylko w innym profilu (np. Private Space).
            pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).loadLabel(pm).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
        val owners = labelOwners.getOrPut(label) { mutableSetOf() }
        owners += uid
        if (owners.size > 1) {
            // Druga aplikacja o tej samej nazwie: dopisz rozróżnienie obu (pierwsza jest już w cache).
            owners.filter { it != uid }.forEach { other ->
                cache[other]?.second?.let { otherPkg -> cache[other] = disambiguate(label, otherPkg, other) to otherPkg }
            }
            return@getOrPut disambiguate(label, pkg, uid) to pkg
        }
        withClone(label, uid) to pkg
    }

    /**
     * Pakiet dla UID-u. UID z innego użytkownika (Private Space, profil służbowy, klon) wymaga od Androida 15
     * INTERACT_ACROSS_USERS – bez niego getPackagesForUid rzuca SecurityException (issue #13). Wtedy szukamy
     * tej samej aplikacji (appId) u bieżącego użytkownika; jeśli jej tam nie ma, zostaje numer UID.
     * Uprawnienie nadaje opcjonalnie setup_permissions.sh.
     */
    private fun packagesForUid(uid: Int): String? {
        try {
            pm.getPackagesForUid(uid)?.firstOrNull()?.let { return it }
        } catch (_: SecurityException) {
        }
        val appId = uid % 100_000
        if (appId == uid) return null
        return try {
            pm.getPackagesForUid(appId)?.firstOrNull()
        } catch (_: SecurityException) {
            null
        }
    }

    private fun isOtherUser(uid: Int) = uid / 100_000 != Process.myUid() / 100_000

    private fun withClone(label: String, uid: Int) = when (uid / 100_000) {
        Process.myUid() / 100_000 -> label
        CLONE_USER_ID -> context.getString(R.string.app_clone, label)
        else -> context.getString(R.string.app_other_profile, label)
    }

    /** "com.oneplus.gallery" -> "Zdjęcia (oneplus)"; gdy to nie pomaga, pełna nazwa pakietu. */
    private fun disambiguate(label: String, pkg: String, uid: Int): String {
        val parts = pkg.split('.')
        val hint = parts.getOrNull(1)?.takeIf { parts.size > 2 && it !in genericSegments } ?: pkg
        return withClone("$label ($hint)", uid)
    }

    private val genericSegments = setOf("android", "app", "apps")

    /**
     * Nazwy kont systemowych (AID z android_filesystem_config.h; zweryfikowane `id -nu` na Androidzie 16),
     * dla UID-ów bez pakietu i bez przetłumaczonej nazwy. Os.getpwuid nie jest publicznym API.
     */
    private val systemAidNames = mapOf(
        1003 to "graphics", 1012 to "install", 1016 to "vpn", 1018 to "usb", 1020 to "mdnsr", 1023 to "media_rw",
        1036 to "logd", 1043 to "metricsd", 1044 to "webserv", 1045 to "debuggerd", 1048 to "firewall", 1049 to "trunks",
        1052 to "dns_tether", 1053 to "webview_zygote", 1055 to "media_audio", 1058 to "tombstoned",
        1062 to "automotive_evs", 1066 to "statsd", 1067 to "incidentd", 1068 to "secure_element", 1069 to "lmkd",
        1070 to "llkd", 1071 to "iorapd", 1072 to "gpu_service", 1074 to "gsid", 1075 to "fsverity_cert",
        1076 to "credstore", 1077 to "external_storage", 1078 to "ext_data_rw", 1079 to "ext_obb_rw",
        1080 to "context_hub", 1081 to "virtualizationservice", 1083 to "uwb", 1084 to "thread_network", 1085 to "diced",
        1086 to "dmesgd", 1087 to "jc_weaver", 1088 to "jc_strongbox", 1089 to "jc_identitycred", 1090 to "sdk_sandbox",
        1091 to "security_log_writer", 1092 to "prng_seeder", 1093 to "uprobestats", 1094 to "cros_ec", 1095 to "mmd",
        9999 to "nobody",
    )

    /** UID systemowy bez pakietu: nazwa konta systemowego (np. 1066 -> "System: statsd"), inaczej numer. */
    private fun systemUserName(uid: Int): String =
        systemAidNames[uid]?.let { context.getString(R.string.uid_system_named, it) } ?: "UID $uid"

    fun name(uid: Int): String = resolve(uid).first
    fun packageOf(uid: Int): String? = resolve(uid).second

    fun uidOf(pkg: String): Int? = try {
        pm.getApplicationInfo(pkg, 0).uid
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** Nazwa po pakiecie; pakiet, gdy aplikacji już nie ma. */
    fun nameOf(pkg: String): String = try {
        name(pm.getApplicationInfo(pkg, 0).uid)
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    /** Aplikacja w stanie „zatrzymana” (po Wymuś zatrzymanie, do następnego uruchomienia). */
    fun isStopped(pkg: String): Boolean = try {
        pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_STOPPED != 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** Pakiet zainstalowany u bieżącego użytkownika; null = nie ma go. */
    private fun facts(pkg: String): AppFacts? = try {
        val info = pm.getApplicationInfo(pkg, 0)
        AppFacts(
            packageName = pkg,
            system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            persistent = info.flags and ApplicationInfo.FLAG_PERSISTENT != 0,
            hasLauncherIcon = pm.getLaunchIntentForPackage(pkg) != null,
        )
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * Powód ochrony aplikacji o danym UID albo null, gdy wolno ją ograniczać. [roles] czytane raz na analizę
     * ([AppRolesReader]), a nie osobno dla każdej aplikacji.
     */
    fun protection(uid: Int, roles: AppRoles): ProtectionReason? {
        // Polecenia działają na bieżącego użytkownika: aplikacji z innego profilu nie ruszamy
        if (isOtherUser(uid)) return ProtectionReason.OTHER_PROFILE
        if (uid % 100_000 < 10_000) return ProtectionReason.SYSTEM_CORE
        val pkg = packageOf(uid) ?: return ProtectionReason.UNKNOWN
        return protection(pkg, roles)
    }

    fun protection(pkg: String, roles: AppRoles): ProtectionReason? {
        val app = facts(pkg) ?: return ProtectionReason.UNKNOWN
        return ProtectionRules.reason(app, roles)
    }
}
