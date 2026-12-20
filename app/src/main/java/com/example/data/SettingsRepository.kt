package com.example.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<RecorderSettings> = _settings.asStateFlow()

    fun setResolution(option: ResolutionOption) {
        prefs.edit().putString(KEY_RESOLUTION, option.name).apply()
        _settings.value = _settings.value.copy(resolution = option)
    }

    fun setFrameRate(option: FrameRateOption) {
        prefs.edit().putString(KEY_FRAME_RATE, option.name).apply()
        _settings.value = _settings.value.copy(frameRate = option)
    }

    fun setAudioSource(option: AudioSourceOption) {
        prefs.edit().putString(KEY_AUDIO_SOURCE, option.name).apply()
        _settings.value = _settings.value.copy(audioSource = option)
    }

    fun setCountdownEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COUNTDOWN, enabled).apply()
        _settings.value = _settings.value.copy(countdownEnabled = enabled)
    }

    fun reload(): RecorderSettings {
        val loaded = loadSettings()
        _settings.value = loaded
        return loaded
    }

    private fun loadSettings(): RecorderSettings {
        val resolutionName = prefs.getString(KEY_RESOLUTION, ResolutionOption.RES_1080P.name)
        val frameRateName = prefs.getString(KEY_FRAME_RATE, FrameRateOption.FPS_60.name)
        val audioName = prefs.getString(KEY_AUDIO_SOURCE, AudioSourceOption.INTERNAL.name)
        val countdown = prefs.getBoolean(KEY_COUNTDOWN, true)

        return RecorderSettings(
            resolution = runCatching {
                ResolutionOption.valueOf(resolutionName ?: ResolutionOption.RES_1080P.name)
            }.getOrDefault(ResolutionOption.RES_1080P),
            frameRate = runCatching {
                FrameRateOption.valueOf(frameRateName ?: FrameRateOption.FPS_60.name)
            }.getOrDefault(FrameRateOption.FPS_60),
            audioSource = runCatching {
                AudioSourceOption.valueOf(audioName ?: AudioSourceOption.INTERNAL.name)
            }.getOrDefault(AudioSourceOption.INTERNAL),
            countdownEnabled = countdown,
        )
    }

    companion object {
        private const val PREFS_NAME = "screen_recorder_prefs"
        private const val KEY_RESOLUTION = "resolution"
        private const val KEY_FRAME_RATE = "frame_rate"
        private const val KEY_AUDIO_SOURCE = "audio_source"
        private const val KEY_COUNTDOWN = "countdown_enabled"
    }
}
