package pl.foxsoftware.batterywatch.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.AlarmClock
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import kotlinx.coroutines.CancellationException
import pl.foxsoftware.batterywatch.data.diag.Diag
import pl.foxsoftware.batterywatch.domain.AppRoles

/**
 * Odczytuje, które aplikacje pełnią teraz ważną funkcję: ekran główny, klawiatury, telefon, SMS, ułatwienia dostępu,
 * budzik, aplikacje zegarków i samochodu. Czytane przy każdej analizie i przed każdą zmianą, bo użytkownik może
 * wybrać inne. Reguły są w [pl.foxsoftware.batterywatch.domain.ProtectionRules].
 */
class AppRolesReader(private val context: Context) {

    private val pm = context.packageManager
    private val prefs = context.getSharedPreferences("companions", Context.MODE_PRIVATE)

    suspend fun read(): AppRoles = AppRoles(
        self = context.packageName,
        launchers = setOfNotNull(homePackage()),
        keyboards = keyboardPackages(),
        phoneAndSms = setOfNotNull(smsPackage(), dialerPackage()),
        accessibility = accessibilityPackages(),
        companions = companions(),
        alarmClocks = alarmClocks(),
    )

    /**
     * Aplikacje towarzyszące z systemu. Gdy odczyt się nie uda, używamy ostatniej znanej listy: inaczej brak
     * uprawnienia odsłoniłby przyciski ograniczania dla aplikacji zegarka.
     */
    private suspend fun companions(): Set<String> = try {
        val found = CompanionAppsParser.parse(ShellRunner.dumpsys("companiondevice"), userId = Process.myUid() / 100_000)
        prefs.edit().putStringSet(KEY, found).apply()
        found
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.warn("roles", "companiondevice: $e")
        prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()
    }

    private fun homePackage(): String? =
        pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName

    private fun keyboardPackages(): Set<String> =
        context.getSystemService(InputMethodManager::class.java)
            ?.enabledInputMethodList?.mapTo(mutableSetOf()) { it.packageName }.orEmpty()

    private fun smsPackage(): String? = try {
        Telephony.Sms.getDefaultSmsPackage(context)
    } catch (_: Exception) {
        null
    }

    private fun dialerPackage(): String? = try {
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
    } catch (_: Exception) {
        null
    }

    /** Pakiety włączonych usług ułatwień dostępu ("pkg/.Service:pkg2/.Other"). */
    private fun accessibilityPackages(): Set<String> =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.mapNotNullTo(mutableSetOf()) { it.substringBefore('/').trim().ifEmpty { null } }
            .orEmpty()

    private fun alarmClocks(): Set<String> =
        pm.queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_ALARMS), PackageManager.MATCH_ALL)
            .mapTo(mutableSetOf()) { it.activityInfo.packageName }

    private companion object {
        const val KEY = "packages"
    }
}
