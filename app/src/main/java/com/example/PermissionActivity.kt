package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.data.RecordingStateHolder
import com.example.data.SettingsRepository
import com.example.service.RecordingService

/**
 * Translucent, recents-excluded permission trampoline launched from the Samsung Quick Panel tile.
 * Handles POST_NOTIFICATIONS (API 33+), optional RECORD_AUDIO (only when Mic/Both is selected),
 * and the system MediaProjection consent dialog without disrupting the user's current screen.
 */
class PermissionActivity : ComponentActivity() {

    private lateinit var settingsRepository: SettingsRepository

    private val notificationsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // Proceed to audio/projection check even if notifications were declined so user still knows
        checkAudioAndRequestProjection()
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            RecordingStateHolder.postMessage(R.string.msg_mic_denied_fallback)
        }
        requestMediaProjection()
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            RecordingService.startRecording(this, result.resultCode, data)
        } else {
            RecordingStateHolder.postMessage(R.string.msg_capture_denied, isError = true)
        }
        finishWithoutAnimation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsRepository = SettingsRepository(this)

        if (savedInstanceState == null) {
            if (RecordingStateHolder.status.value.isSessionActive) {
                RecordingService.sendAction(this, RecordingService.ACTION_STOP)
                finishWithoutAnimation()
                return
            }
            checkNotificationAndProceed()
        }
    }

    private fun checkNotificationAndProceed() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        checkAudioAndRequestProjection()
    }

    private fun checkAudioAndRequestProjection() {
        val settings = settingsRepository.reload()
        if (settings.audioSource.requiresMicrophone) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                return
            }
        }
        requestMediaProjection()
    }

    private fun requestMediaProjection() {
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
