package com.example.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import com.example.data.AudioSourceOption
import com.example.data.FrameRateOption
import com.example.data.RecorderSettings
import com.example.data.RecordingStateHolder
import com.example.data.RecordingStatus
import com.example.data.ResolutionOption
import com.example.data.SettingsRepository
import com.example.data.StatusMessage
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)

    val settings: StateFlow<RecorderSettings> = settingsRepository.settings
    val recordingStatus: StateFlow<RecordingStatus> = RecordingStateHolder.status
    val statusMessage: StateFlow<StatusMessage?> = RecordingStateHolder.message

    fun setResolution(option: ResolutionOption) {
        if (!recordingStatus.value.isSessionActive) {
            settingsRepository.setResolution(option)
        }
    }

    fun setFrameRate(option: FrameRateOption) {
        if (!recordingStatus.value.isSessionActive) {
            settingsRepository.setFrameRate(option)
        }
    }

    fun setAudioSource(option: AudioSourceOption) {
        if (!recordingStatus.value.isSessionActive) {
            settingsRepository.setAudioSource(option)
        }
    }

    fun setCountdownEnabled(enabled: Boolean) {
        if (!recordingStatus.value.isSessionActive) {
            settingsRepository.setCountdownEnabled(enabled)
        }
    }

    fun reloadSettings() {
        settingsRepository.reload()
    }

    fun clearMessage() {
        RecordingStateHolder.clearMessage()
    }

    fun postMessage(@StringRes textResId: Int, detailArg: String? = null, isError: Boolean = false) {
        RecordingStateHolder.postMessage(textResId, detailArg, isError)
    }
}
