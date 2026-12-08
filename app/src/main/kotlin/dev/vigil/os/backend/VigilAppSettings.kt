package dev.vigil.os.backend

import android.content.Context
import dev.vigil.os.backend.cloud.SecondOpinionMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SharedPreferences-backed user settings. Security-relevant defaults are
 * conservative: advanced analysis is OFF and redaction is ON until the user
 * explicitly changes them.
 */
class VigilAppSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM),
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _cloudEscalationEnabled = MutableStateFlow(prefs.getBoolean(KEY_ESCALATION, false))
    val cloudEscalationEnabled: StateFlow<Boolean> = _cloudEscalationEnabled.asStateFlow()

    private val _shareRedactedExcerpts = MutableStateFlow(prefs.getBoolean(KEY_SHARE_REDACTED, true))
    val shareRedactedExcerpts: StateFlow<Boolean> = _shareRedactedExcerpts.asStateFlow()

    private val _securityWarnings = MutableStateFlow(prefs.getBoolean(KEY_WARNINGS, true))
    val securityWarningsEnabled: StateFlow<Boolean> = _securityWarnings.asStateFlow()

    /**
     * Master switch for advanced (second-opinion) analysis. Independent of
     * whether a service is configured: configuring a service does not turn
     * this on automatically, and turning it on without a configured service
     * keeps the local-first behaviour intact.
     */
    private val _advancedAnalysisEnabled = MutableStateFlow(prefs.getBoolean(KEY_ADVANCED, false))
    val advancedAnalysisEnabled: StateFlow<Boolean> = _advancedAnalysisEnabled.asStateFlow()

    /** Second-opinion mode; AUTOMATIC is the default, smart experience. */
    private val _secondOpinionMode = MutableStateFlow(
        runCatching {
            SecondOpinionMode.valueOf(prefs.getString(KEY_SO_MODE, null) ?: SecondOpinionMode.AUTOMATIC.name)
        }.getOrDefault(SecondOpinionMode.AUTOMATIC),
    )
    val secondOpinionMode: StateFlow<SecondOpinionMode> = _secondOpinionMode.asStateFlow()

    private val _lastAppCheckAt = MutableStateFlow(prefs.getLong(KEY_LAST_APP_CHECK, 0L))
    val lastAppCheckAt: StateFlow<Long> = _lastAppCheckAt.asStateFlow()

    private val _dismissedSuggestions = MutableStateFlow(
        prefs.getStringSet(KEY_DISMISSED, emptySet())?.toSet() ?: emptySet(),
    )
    val dismissedSuggestions: StateFlow<Set<String>> = _dismissedSuggestions.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _themeMode.value = mode
    }

    fun setCloudEscalationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ESCALATION, enabled).apply()
        _cloudEscalationEnabled.value = enabled
    }

    fun setShareRedactedExcerpts(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHARE_REDACTED, enabled).apply()
        _shareRedactedExcerpts.value = enabled
    }

    fun setSecurityWarningsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WARNINGS, enabled).apply()
        _securityWarnings.value = enabled
    }

    fun setAdvancedAnalysisEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ADVANCED, enabled).apply()
        _advancedAnalysisEnabled.value = enabled
    }

    fun setSecondOpinionMode(mode: SecondOpinionMode) {
        prefs.edit().putString(KEY_SO_MODE, mode.name).apply()
        _secondOpinionMode.value = mode
    }

    fun setLastAppCheckAt(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_APP_CHECK, epochMs).apply()
        _lastAppCheckAt.value = epochMs
    }

    fun dismissSuggestion(id: String) {
        val updated = _dismissedSuggestions.value + id
        prefs.edit().putStringSet(KEY_DISMISSED, updated).apply()
        _dismissedSuggestions.value = updated
    }

    /** True when notification access is granted (protection actually running). */
    fun isNotificationProtectionActive(context: android.content.Context): Boolean {
        val flat = android.provider.Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false
        return flat.split(":").any { it.contains(context.packageName) }
    }

    private companion object {
        const val PREFS_NAME = "vigil_settings"
        const val KEY_THEME = "theme_mode"
        const val KEY_ESCALATION = "cloud_escalation_enabled"
        const val KEY_SHARE_REDACTED = "share_redacted_excerpts"
        const val KEY_WARNINGS = "security_warnings_enabled"
        const val KEY_ADVANCED = "advanced_analysis_enabled"
        const val KEY_SO_MODE = "second_opinion_mode"
        const val KEY_LAST_APP_CHECK = "last_app_check_at"
        const val KEY_DISMISSED = "dismissed_suggestions"
    }
}
