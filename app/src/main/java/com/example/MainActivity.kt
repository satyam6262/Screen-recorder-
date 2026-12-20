package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.RecordingStatus
import com.example.service.RecordingService
import com.example.tile.ScreenRecorderTileService
import com.example.ui.MainViewModel
import com.example.ui.ScreenRecorderScreen
import com.example.ui.theme.ScreenRecorderTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            viewModel.postMessage(R.string.msg_notif_permission_needed)
        }
        checkAudioAndLaunchProjection()
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            viewModel.postMessage(R.string.msg_mic_denied_fallback)
        }
        launchMediaProjectionIntent()
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            RecordingService.startRecording(this, result.resultCode, data)
        } else {
            viewModel.postMessage(R.string.msg_capture_denied, isError = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            ScreenRecorderTheme {
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val status by viewModel.recordingStatus.collectAsStateWithLifecycle()
                val message by viewModel.statusMessage.collectAsStateWithLifecycle()

                ScreenRecorderScreen(
                    settings = settings,
                    status = status,
                    message = message,
                    onStartClick = { beginStartFlow() },
                    onStopClick = {
                        RecordingService.sendAction(this, RecordingService.ACTION_STOP)
                    },
                    onPauseResumeClick = {
                        val action = if (status is RecordingStatus.Paused) {
                            RecordingService.ACTION_RESUME
                        } else {
                            RecordingService.ACTION_PAUSE
                        }
                        RecordingService.sendAction(this, action)
                    },
                    onResolutionSelected = viewModel::setResolution,
                    onFrameRateSelected = viewModel::setFrameRate,
                    onAudioSourceSelected = viewModel::setAudioSource,
                    onCountdownChanged = viewModel::setCountdownEnabled,
                    onDismissMessage = viewModel::clearMessage,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.reloadSettings()
        ScreenRecorderTileService.requestSync(this)
    }

    private fun beginStartFlow() {
        viewModel.clearMessage()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notifGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!notifGranted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        checkAudioAndLaunchProjection()
    }

    private fun checkAudioAndLaunchProjection() {
        val requiresMic = viewModel.settings.value.audioSource.requiresMicrophone
        if (requiresMic) {
            val micGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (!micGranted) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                return
            }
        }
        launchMediaProjectionIntent()
    }

    private fun launchMediaProjectionIntent() {
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }
}
