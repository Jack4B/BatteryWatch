package pl.foxsoftware.batterywatch.data

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pl.foxsoftware.batterywatch.domain.BackupStore
import pl.foxsoftware.batterywatch.domain.ChangeStore

/** Dziennik zmian w SharedPreferences (ten sam plik i klucz co do wersji 1.4.2, żeby nie zgubić zmian do cofnięcia). */
class PrefsChangeStore(context: Context) : ChangeStore {
    private val prefs = context.getSharedPreferences("actions", Context.MODE_PRIVATE)

    override fun load(): String? = prefs.getString("log", null)

    // commit, nie apply: wpis musi być na dysku, zanim zmienimy coś w telefonie
    @SuppressLint("ApplySharedPref")
    override fun save(json: String) {
        prefs.edit().putString("log", json).commit()
    }
}

/** Kopie sprzed ostatnich presetów. */
class PrefsBackupStore(context: Context) : BackupStore {
    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)

    override fun load(): String? = prefs.getString("copies", null)

    // commit, nie apply: bez kopii na dysku nie zaczynamy zmian
    @SuppressLint("ApplySharedPref")
    override fun save(json: String): Boolean = prefs.edit().putString("copies", json).commit()
}

/** Aplikacje oznaczone przez użytkownika „Nie ruszaj”: nie pojawiają się na liście podejrzanych. */
class TrustedApps(context: Context) {
    private val prefs = context.getSharedPreferences("trusted_apps", Context.MODE_PRIVATE)
    private val _packages = MutableStateFlow(prefs.getStringSet(KEY, emptySet()).orEmpty().toSet())
    val packages: StateFlow<Set<String>> = _packages.asStateFlow()

    @Synchronized
    fun set(pkg: String, trusted: Boolean) {
        val next = if (trusted) _packages.value + pkg else _packages.value - pkg
        prefs.edit().putStringSet(KEY, next).apply()
        _packages.value = next
    }

    private companion object {
        const val KEY = "packages"
    }
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Drobne ustawienia interfejsu. */
class UiPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean("dynamic_color", true))
    /** Kolory z tapety; wyłączone = własna paleta aplikacji. */
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    fun setDynamicColor(on: Boolean) {
        prefs.edit().putBoolean("dynamic_color", on).apply()
        _dynamicColor.value = on
    }

    private val _theme = MutableStateFlow(ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: ThemeMode.SYSTEM)
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString("theme", mode.name).apply()
        _theme.value = mode
    }

    /** Kreator konfiguracji pokazujemy sam tylko raz, przy pierwszym uruchomieniu bez uprawnień. */
    var setupShown: Boolean
        get() = prefs.getBoolean("setup_shown", false)
        set(v) = prefs.edit().putBoolean("setup_shown", v).apply()
}
