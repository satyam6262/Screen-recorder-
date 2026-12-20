package com.example.service

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.RecorderSettings
import com.example.data.RecordingStateHolder
import com.example.data.RecordingStatus
import com.example.data.SettingsRepository
import com.example.engine.CaptureFinishResult
import com.example.engine.ScreenCaptureEngine
import com.example.tile.ScreenRecorderTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var notificationManager: NotificationManager
    private lateinit var settingsRepository: SettingsRepository

    private var mediaProjection: MediaProjection? = null
    private var captureEngine: ScreenCaptureEngine? = null
    private var countdownJob: Job? = null
    private var timerJob: Job? = null

    private val isStopping = AtomicBoolean(false)
    private var isPaused = false
    private var activeElapsedMs = 0L
    private var lastTickNs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopAndRelease(revokedBySystem = true)
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        settingsRepository = SettingsRepository(this)
        createNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_PAUSE -> handlePause()
            ACTION_RESUME -> handleResume()
            ACTION_STOP -> stopAndRelease(revokedBySystem = false)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        timerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        if (RecordingStateHolder.status.value.isSessionActive) return

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            RecordingStateHolder.postMessage(R.string.msg_capture_denied, isError = true)
            stopSelf()
            return
        }

        val settings = settingsRepository.reload()
        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val useMicServiceType = settings.audioSource.requiresMicrophone && hasMicPermission
        val foregroundServiceType = if (useMicServiceType) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }

        if (settings.audioSource.requiresMicrophone && !hasMicPermission) {
            RecordingStateHolder.postMessage(R.string.msg_mic_denied_fallback)
        }

        isStopping.set(false)
        isPaused = false
        activeElapsedMs = 0L

        val initialNotification = if (settings.countdownEnabled) {
            buildCountdownNotification(COUNTDOWN_SECONDS)
        } else {
            buildRecordingNotification(paused = false, elapsedMs = 0L)
        }

        // CRITICAL Android 14/15 order: startForeground MUST precede getMediaProjection()
        startForeground(NOTIFICATION_ID, initialNotification, foregroundServiceType)

        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (e: SecurityException) {
            RecordingStateHolder.postMessage(
                R.string.msg_recording_error,
                detailArg = e.message ?: "MediaProjection denied",
                isError = true,
            )
            finishServiceToIdle()
            return
        }

        if (projection == null) {
            RecordingStateHolder.postMessage(R.string.msg_capture_denied, isError = true)
            finishServiceToIdle()
            return
        }

        mediaProjection = projection
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        if (settings.countdownEnabled) {
            startCountdownThenRecord(projection, settings, hasMicPermission)
        } else {
            beginCapture(projection, settings, hasMicPermission)
        }
    }

    private fun startCountdownThenRecord(
        projection: MediaProjection,
        settings: RecorderSettings,
        hasMicPermission: Boolean,
    ) {
        countdownJob?.cancel()
        countdownJob = serviceScope.launch {
            for (remaining in COUNTDOWN_SECONDS downTo 1) {
                if (!isActive || isStopping.get()) return@launch
                RecordingStateHolder.updateStatus(RecordingStatus.Countdown(remaining))
                ScreenRecorderTileService.requestSync(this@RecordingService)
                notificationManager.notify(NOTIFICATION_ID, buildCountdownNotification(remaining))
                triggerGentlePulse()
                delay(1000L)
            }
            if (!isActive || isStopping.get()) return@launch
            beginCapture(projection, settings, hasMicPermission)
        }
    }

    private fun beginCapture(
        projection: MediaProjection,
        settings: RecorderSettings,
        hasMicPermission: Boolean,
    ) {
        val engine = ScreenCaptureEngine(
            context = this,
            mediaProjection = projection,
            settings = settings,
            hasMicPermission = hasMicPermission,
        )

        try {
            engine.start()
        } catch (e: Exception) {
            RecordingStateHolder.postMessage(
                R.string.msg_recording_error,
                detailArg = e.message ?: "Encoder error",
                isError = true,
            )
            runCatching { engine.stop() }
            runCatching {
                projection.unregisterCallback(projectionCallback)
                projection.stop()
            }
            mediaProjection = null
            finishServiceToIdle()
            return
        }

        captureEngine = engine
        isPaused = false
        activeElapsedMs = 0L
        lastTickNs = System.nanoTime()

        RecordingStateHolder.updateStatus(RecordingStatus.Recording(0L))
        ScreenRecorderTileService.requestSync(this)
        notificationManager.notify(NOTIFICATION_ID, buildRecordingNotification(paused = false, elapsedMs = 0L))
        startTimerUpdates()
    }

    private fun handlePause() {
        val engine = captureEngine ?: return
        if (isPaused || isStopping.get()) return
        updateElapsedAccumulated()
        isPaused = true
        engine.pause()
        RecordingStateHolder.updateStatus(RecordingStatus.Paused(activeElapsedMs))
        ScreenRecorderTileService.requestSync(this)
        notificationManager.notify(
            NOTIFICATION_ID,
            buildRecordingNotification(paused = true, elapsedMs = activeElapsedMs),
        )
    }

    private fun handleResume() {
        val engine = captureEngine ?: return
        if (!isPaused || isStopping.get()) return
        isPaused = false
        lastTickNs = System.nanoTime()
        engine.resume()
        RecordingStateHolder.updateStatus(RecordingStatus.Recording(activeElapsedMs))
        ScreenRecorderTileService.requestSync(this)
        notificationManager.notify(
            NOTIFICATION_ID,
            buildRecordingNotification(paused = false, elapsedMs = activeElapsedMs),
        )
    }

    private fun stopAndRelease(revokedBySystem: Boolean) {
        if (!isStopping.compareAndSet(false, true)) return

        val wasOnlyCountingDown = captureEngine == null &&
            RecordingStateHolder.status.value is RecordingStatus.Countdown

        countdownJob?.cancel()
        countdownJob = null
        timerJob?.cancel()
        timerJob = null

        RecordingStateHolder.updateStatus(RecordingStatus.Saving)
        ScreenRecorderTileService.requestSync(this)
        notificationManager.notify(NOTIFICATION_ID, buildSavingNotification())

        serviceScope.launch {
            val engine = captureEngine
            captureEngine = null
            val result = engine?.stop()

            val projection = mediaProjection
            mediaProjection = null
            if (projection != null) {
                runCatching { projection.unregisterCallback(projectionCallback) }
                if (!revokedBySystem) {
                    runCatching { projection.stop() }
                }
            }

            when {
                wasOnlyCountingDown -> {
                    RecordingStateHolder.postMessage(R.string.msg_cancelled)
                }
                result is CaptureFinishResult.Saved -> {
                    val msgRes = if (revokedBySystem) {
                        R.string.msg_projection_revoked
                    } else {
                        R.string.msg_saved_to_gallery
                    }
                    RecordingStateHolder.postMessage(msgRes)
                }
                result is CaptureFinishResult.EmptyDeleted -> {
                    RecordingStateHolder.postMessage(R.string.msg_recording_empty, isError = true)
                }
                result is CaptureFinishResult.Failed -> {
                    RecordingStateHolder.postMessage(
                        R.string.msg_recording_error,
                        detailArg = result.reason,
                        isError = true,
                    )
                }
            }

            finishServiceToIdle()
        }
    }

    private fun finishServiceToIdle() {
        RecordingStateHolder.updateStatus(RecordingStatus.Idle)
        ScreenRecorderTileService.requestSync(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startTimerUpdates() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && !isStopping.get()) {
                delay(500L)
                if (!isPaused && !isStopping.get()) {
                    updateElapsedAccumulated()
                    RecordingStateHolder.updateStatus(RecordingStatus.Recording(activeElapsedMs))
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildRecordingNotification(paused = false, elapsedMs = activeElapsedMs),
                    )
                }
            }
        }
    }

    private fun updateElapsedAccumulated() {
        val now = System.nanoTime()
        if (lastTickNs > 0L) {
            activeElapsedMs += ((now - lastTickNs) / 1_000_000L).coerceAtLeast(0L)
        }
        lastTickNs = now
    }

    private fun triggerGentlePulse() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (vibrator.hasVibrator()) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(45L, 90),
                )
            }
        }
    }

    private fun createNotificationChannels() {
        val recordingChannel = NotificationChannel(
            CHANNEL_RECORDING,
            getString(R.string.notification_channel_recording_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_recording_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        val countdownChannel = NotificationChannel(
            CHANNEL_COUNTDOWN,
            getString(R.string.notification_channel_countdown_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.notification_channel_countdown_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        notificationManager.createNotificationChannel(recordingChannel)
        notificationManager.createNotificationChannel(countdownChannel)
    }

    private fun buildCountdownNotification(secondsRemaining: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_COUNTDOWN)
            .setSmallIcon(R.drawable.ic_qs_record)
            .setContentTitle(getString(R.string.notification_title_countdown, secondsRemaining))
            .setContentText(getString(R.string.notification_text_countdown))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppPendingIntent())
            .addAction(
                R.drawable.ic_notif_stop,
                getString(R.string.notification_action_stop),
                serviceActionPendingIntent(ACTION_STOP, REQ_STOP),
            )
            .build()
    }

    private fun buildRecordingNotification(paused: Boolean, elapsedMs: Long): Notification {
        val title = if (paused) {
            getString(R.string.notification_title_paused)
        } else {
            getString(R.string.notification_title_recording)
        }
        val toggleIcon = if (paused) R.drawable.ic_notif_resume else R.drawable.ic_notif_pause
        val toggleLabel = if (paused) {
            getString(R.string.notification_action_resume)
        } else {
            getString(R.string.notification_action_pause)
        }
        val toggleAction = if (paused) ACTION_RESUME else ACTION_PAUSE
        val toggleReq = if (paused) REQ_RESUME else REQ_PAUSE

        return NotificationCompat.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_qs_record)
            .setContentTitle(title)
            .setContentText(formatDuration(elapsedMs))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppPendingIntent())
            .addAction(
                toggleIcon,
                toggleLabel,
                serviceActionPendingIntent(toggleAction, toggleReq),
            )
            .addAction(
                R.drawable.ic_notif_stop,
                getString(R.string.notification_action_stop),
                serviceActionPendingIntent(ACTION_STOP, REQ_STOP),
            )
            .build()
    }

    private fun buildSavingNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_qs_record)
            .setContentTitle(getString(R.string.notification_title_saving))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, RecordingService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_START = "com.example.action.START_RECORDING"
        const val ACTION_PAUSE = "com.example.action.PAUSE_RECORDING"
        const val ACTION_RESUME = "com.example.action.RESUME_RECORDING"
        const val ACTION_STOP = "com.example.action.STOP_RECORDING"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_RECORDING = "screen_recorder_controls"
        private const val CHANNEL_COUNTDOWN = "screen_recorder_countdown"
        private const val NOTIFICATION_ID = 1001
        private const val COUNTDOWN_SECONDS = 3

        private const val REQ_OPEN_APP = 10
        private const val REQ_PAUSE = 11
        private const val REQ_RESUME = 12
        private const val REQ_STOP = 13

        fun startRecording(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, RecordingService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }

        fun formatDuration(elapsedMs: Long): String {
            val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
    }
}
