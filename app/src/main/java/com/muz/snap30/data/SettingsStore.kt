package com.muz.snap30.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _settingsFlow = MutableStateFlow(readSettings())
    val settingsFlow: StateFlow<AppSettings> = _settingsFlow.asStateFlow()

    val current: AppSettings
        get() = _settingsFlow.value

    private fun readSettings(): AppSettings {
        return AppSettings(
            compressQuality = CompressQuality.fromName(prefs.getString(KEY_QUALITY, null)),
            themeMode = AppThemeMode.fromName(prefs.getString(KEY_THEME, null)),
            reminderEnabled = prefs.getBoolean(KEY_REMINDER_ENABLED, true),
            biometricLockEnabled = prefs.getBoolean(KEY_BIOMETRIC_LOCK, false),
            onboardingDone = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
            retentionDays = prefs.getInt(KEY_RETENTION_DAYS, 30).coerceIn(7, 365),
            geminiApiKey = prefs.getString(KEY_GEMINI_API_KEY, "")?.trim().orEmpty(),
            autoAiFallbackEnabled = prefs.getBoolean(KEY_AUTO_AI_FALLBACK, true)
        )
    }

    fun setCompressQuality(quality: CompressQuality) {
        prefs.edit().putString(KEY_QUALITY, quality.name).apply()
        _settingsFlow.value = readSettings()
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _settingsFlow.value = readSettings()
    }

    fun setReminderEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDER_ENABLED, enabled).apply()
        _settingsFlow.value = readSettings()
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_LOCK, enabled).apply()
        _settingsFlow.value = readSettings()
    }

    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
        _settingsFlow.value = readSettings()
    }

    fun setGeminiApiKey(apiKey: String) {
        prefs.edit().putString(KEY_GEMINI_API_KEY, apiKey.trim()).apply()
        _settingsFlow.value = readSettings()
    }

    fun setAutoAiFallbackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_AI_FALLBACK, enabled).apply()
        _settingsFlow.value = readSettings()
    }

    companion object {
        private const val PREFS_NAME = "snap30_settings"
        private const val KEY_QUALITY = "compress_quality"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_REMINDER_ENABLED = "reminder_enabled"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_RETENTION_DAYS = "retention_days"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_AUTO_AI_FALLBACK = "auto_ai_fallback"
    }
}
