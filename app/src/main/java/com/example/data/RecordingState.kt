package com.example.data

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface RecordingStatus {
    data object Idle : RecordingStatus
    data class Countdown(val secondsRemaining: Int) : RecordingStatus
    data class Recording(val elapsedMs: Long) : RecordingStatus
    data class Paused(val elapsedMs: Long) : RecordingStatus
    data object Saving : RecordingStatus

    val isSessionActive: Boolean
        get() = this is Countdown || this is Recording || this is Paused
}

data class StatusMessage(
    @param:StringRes val textResId: Int,
    val detailArg: String? = null,
    val isError: Boolean = false,
)

object RecordingStateHolder {
    private val _status = MutableStateFlow<RecordingStatus>(RecordingStatus.Idle)
    val status: StateFlow<RecordingStatus> = _status.asStateFlow()

    private val _message = MutableStateFlow<StatusMessage?>(null)
    val message: StateFlow<StatusMessage?> = _message.asStateFlow()

    fun updateStatus(newStatus: RecordingStatus) {
        _status.value = newStatus
    }

    fun postMessage(
        @StringRes textResId: Int,
        detailArg: String? = null,
        isError: Boolean = false,
    ) {
        _message.value = StatusMessage(
            textResId = textResId,
            detailArg = detailArg,
            isError = isError,
        )
    }

    fun clearMessage() {
        _message.value = null
    }
}
