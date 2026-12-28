package com.scaevo.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.scaevo.blocking.ColorRules
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserSettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _includeHomeScreen = MutableStateFlow(prefs.getBoolean(KEY_INCLUDE_HOME, false))
    val includeHomeScreen: StateFlow<Boolean> = _includeHomeScreen.asStateFlow()

    private val _appearance = MutableStateFlow(readAppearance(prefs))
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    private val _warningMinutes = MutableStateFlow(readWarnings(prefs))
    val warningMinutes: StateFlow<List<Int>> = _warningMinutes.asStateFlow()

    private val _colors = MutableStateFlow(ColorRules.decode(prefs.getStringSet(KEY_COLORS, null).orEmpty()))
    internal val colors = _colors.asStateFlow()

    internal fun setColors(value: ColorRules) {
        require(value.valid)
        prefs.edit().putStringSet(KEY_COLORS, value.encode()).apply()
        _colors.value = value
    }

    fun setIncludeHomeScreen(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_INCLUDE_HOME, enabled).apply()
        _includeHomeScreen.value = enabled
        com.scaevo.worker.WidgetRefreshWorker.refresh(context)
    }

    fun readIncludeHomeScreen(): Boolean = prefs.getBoolean(KEY_INCLUDE_HOME, false)

    @Synchronized
    fun setAppearance(value: Appearance) = updateAppearance { value }

    @Synchronized
    fun updateAppearance(transform: (Appearance) -> Appearance) {
        val value = transform(_appearance.value)
        prefs.edit()
            .putString(KEY_PALETTE, value.palette.name)
            .putString(KEY_GRAPH, value.graph.name)
            .putString(KEY_DENSITY, value.density.name)
            .putBoolean(KEY_REDUCED_MOTION, value.reducedMotion)
            .putBoolean(KEY_WEEKLY_LAUNCH, value.weeklyLaunch)
            .putBoolean(KEY_MONDAY_START, value.mondayStart)
            .putString(KEY_MODE, value.mode.name)
            .putBoolean(KEY_SHOW_APP_NAMES, value.showAppNames)
            .putBoolean(KEY_LIST_CATEGORIES, value.listCategories)
            .apply()
        _appearance.value = value
        com.scaevo.worker.WidgetRefreshWorker.refresh(context)
    }

    fun setWarningMinutes(value: List<Int>) {
        val validated = parseWarnings(value.joinToString(",")) ?: return
        prefs.edit().putString(KEY_WARNINGS, validated.joinToString(",")).apply()
        _warningMinutes.value = validated
    }

    private fun readAppearance(source: SharedPreferences): Appearance {
        val defaults = Appearance()
        return Appearance(
            palette = enumValue(source.string(KEY_PALETTE), defaults.palette),
            graph = enumValue(source.string(KEY_GRAPH), defaults.graph),
            density = enumValue(source.string(KEY_DENSITY), defaults.density),
            reducedMotion = source.boolean(KEY_REDUCED_MOTION, defaults.reducedMotion),
            weeklyLaunch = source.boolean(KEY_WEEKLY_LAUNCH, defaults.weeklyLaunch),
            mondayStart = source.boolean(KEY_MONDAY_START, defaults.mondayStart),
            mode = appearanceMode(source.string(KEY_MODE), source.all[KEY_DARK_MODE] as? Boolean),
            showAppNames = source.boolean(KEY_SHOW_APP_NAMES, defaults.showAppNames),
            listCategories = source.boolean(KEY_LIST_CATEGORIES, defaults.listCategories)
        )
    }

    private fun readWarnings(source: SharedPreferences): List<Int> =
        source.string(KEY_WARNINGS)?.let(::parseWarnings) ?: DEFAULT_WARNINGS

    private fun SharedPreferences.string(key: String): String? = all[key] as? String

    private fun SharedPreferences.boolean(key: String, default: Boolean): Boolean =
        all[key] as? Boolean ?: default

    private inline fun <reified T : Enum<T>> enumValue(raw: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: default

    companion object {
        const val PREFS_NAME = "scaevo_settings"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_INCLUDE_HOME = "include_home_screen"
        private const val KEY_PALETTE = "appearance_palette"
        private const val KEY_GRAPH = "appearance_graph"
        private const val KEY_DENSITY = "appearance_density"
        private const val KEY_REDUCED_MOTION = "appearance_reduced_motion"
        private const val KEY_WEEKLY_LAUNCH = "appearance_weekly_launch"
        private const val KEY_MONDAY_START = "appearance_monday_start"
        private const val KEY_WARNINGS = "warning_minutes"
        private const val KEY_COLORS = "protection_colors_v1"
        private const val KEY_MODE = "appearance_mode"
        private const val KEY_SHOW_APP_NAMES = "appearance_show_app_names"
        private const val KEY_LIST_CATEGORIES = "appearance_list_categories"
    }
}
