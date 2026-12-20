package com.example.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import com.example.data.RecorderSettings
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

sealed interface CaptureFinishResult {
    data object Saved : CaptureFinishResult
    data object EmptyDeleted : CaptureFinishResult
    data class Failed(val reason: String) : CaptureFinishResult
}

private class PendingSample(
    val bytes: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int,
)

class ScreenCaptureEngine(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val settings: RecorderSettings,
    private val hasMicPermission: Boolean,
) {
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)

    private var videoEncoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var muxer: MediaMuxer? = null
    private var output: MediaStoreVideoOutput? = null
    private var audioPipeline: AudioCapturePipeline? = null
    private var videoDrainThread: Thread? = null

    private val muxerLock = Any()
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var expectAudioTrack = false
    private var muxerStarted = false

    // Buffers formats & initial samples so every track added to MediaMuxer
    // is guaranteed to receive >= 1 sample before muxer.stop() can be called.
    private var pendingVideoFormat: MediaFormat? = null
    private var pendingAudioFormat: MediaFormat? = null
    private val pendingVideoSamples = ArrayDeque<PendingSample>()
    private val pendingAudioSamples = ArrayDeque<PendingSample>()
    private var firstVideoQueuedAtNs = 0L

    // Pause-aware timestamp tracking (microseconds)
    @Volatile
    private var pauseStartedNs = 0L
    private val totalPausedNs = AtomicLong(0L)
    @Volatile
    private var firstVideoRawPtsUs = -1L
    @Volatile
    private var lastWrittenVideoPtsUs = -1L
    @Volatile
    private var lastWrittenAudioPtsUs = -1L

    private val videoSampleCount = AtomicInteger(0)
    private val audioSampleCount = AtomicInteger(0)

    fun start() {
        val (displayW, displayH, densityDpi) = readDisplayMetrics()
        val (videoW, videoH) = settings.computeVideoSize(displayW, displayH)
        val bitrate = settings.videoBitrateBps()
        val fps = settings.frameRate.fps

        val mediaOutput = MediaStoreVideoOutput.create(context)
        output = mediaOutput

        muxer = MediaMuxer(
            mediaOutput.fileDescriptor,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )

        val videoFormat = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            videoW,
            videoH,
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // Repeat frames when screen is static so even short recordings capture video
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, REPEAT_FRAME_AFTER_US)
            setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
            )
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (_: Exception) {
            // Some Exynos/Snapdragon encoders reject explicit VBR mode; fall back to CBR
            videoFormat.setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
            )
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }

        val surface = encoder.createInputSurface()
        encoder.start()
        videoEncoder = encoder
        inputSurface = surface

        virtualDisplay = mediaProjection.createVirtualDisplay(
            VIRTUAL_DISPLAY_NAME,
            videoW,
            videoH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null,
        )

        running.set(true)
        paused.set(false)
        stopRequested.set(false)
        totalPausedNs.set(0L)
        pauseStartedNs = 0L
        firstVideoRawPtsUs = -1L
        lastWrittenVideoPtsUs = -1L
        lastWrittenAudioPtsUs = -1L
        firstVideoQueuedAtNs = 0L
        videoSampleCount.set(0)
        audioSampleCount.set(0)

        synchronized(muxerLock) {
            pendingVideoFormat = null
            pendingAudioFormat = null
            pendingVideoSamples.clear()
            pendingAudioSamples.clear()
        }

        val audioCandidate = AudioCapturePipeline(
            source = settings.audioSource,
            mediaProjection = mediaProjection,
            hasMicPermission = hasMicPermission,
            isPaused = { paused.get() },
            onFormatReady = { audioFormat ->
                synchronized(muxerLock) {
                    if (!muxerStarted && pendingAudioFormat == null) {
                        pendingAudioFormat = audioFormat
                    }
                }
            },
            onSampleReady = { data, info ->
                handleAudioSample(data, info)
            },
            onStopped = {
                synchronized(muxerLock) {
                    if (!muxerStarted && pendingAudioSamples.isEmpty()) {
                        expectAudioTrack = false
                        tryStartMuxerLocked(forceVideoOnly = true)
                    }
                }
            },
        )

        expectAudioTrack = audioCandidate.isEnabled
        if (expectAudioTrack) {
            val audioStarted = audioCandidate.start()
            if (audioStarted) {
                audioPipeline = audioCandidate
            } else {
                expectAudioTrack = false
            }
        }

        videoDrainThread = thread(name = "VideoEncoderDrain") {
            drainVideoLoop()
        }
    }

    fun pause() {
        if (!running.get() || paused.getAndSet(true)) return
        pauseStartedNs = System.nanoTime()
    }

    fun resume() {
        if (!running.get() || !paused.getAndSet(false)) return
        val startNs = pauseStartedNs
        if (startNs > 0L) {
            val deltaNs = (System.nanoTime() - startNs).coerceAtLeast(0L)
            totalPausedNs.addAndGet(deltaNs)
            pauseStartedNs = 0L
        }
    }

    fun stop(): CaptureFinishResult {
        if (stopRequested.getAndSet(true)) {
            return CaptureFinishResult.Saved
        }

        // If stopped while paused, fold the final paused interval cleanly
        if (paused.get()) {
            val startNs = pauseStartedNs
            if (startNs > 0L) {
                totalPausedNs.addAndGet((System.nanoTime() - startNs).coerceAtLeast(0L))
                pauseStartedNs = 0L
            }
        }

        running.set(false)

        // Release VirtualDisplay first so no new frames arrive on Surface
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        // Signal video EOS and stop audio pipeline
        runCatching { videoEncoder?.signalEndOfInputStream() }
        audioPipeline?.stop()
        audioPipeline = null

        runCatching { videoDrainThread?.join(2000) }
        videoDrainThread = null

        var finishResult: CaptureFinishResult = CaptureFinishResult.EmptyDeleted

        synchronized(muxerLock) {
            // If we collected video before stopping but audio never started, flush video-only
            if (!muxerStarted && pendingVideoFormat != null && pendingVideoSamples.isNotEmpty()) {
                tryStartMuxerLocked(forceVideoOnly = true)
            }

            val videoFrames = videoSampleCount.get()
            val audioFrames = audioSampleCount.get()
            val hasValidVideo = videoTrackIndex != -1 && videoFrames > 0
            val hasValidAudio = audioTrackIndex == -1 || audioFrames > 0

            if (muxerStarted && hasValidVideo && hasValidAudio) {
                finishResult = try {
                    muxer?.stop()
                    output?.finalizeRecording()
                    CaptureFinishResult.Saved
                } catch (e: Exception) {
                    output?.abortAndDelete()
                    CaptureFinishResult.Failed(e.message ?: "Muxer finalize failed")
                }
            } else {
                // Never invoke muxer.stop() when any started track has 0 written samples
                output?.abortAndDelete()
                finishResult = CaptureFinishResult.EmptyDeleted
            }

            pendingVideoSamples.clear()
            pendingAudioSamples.clear()
            pendingVideoFormat = null
            pendingAudioFormat = null

            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
            videoTrackIndex = -1
            audioTrackIndex = -1
        }

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null

        runCatching { inputSurface?.release() }
        inputSurface = null

        output = null
        return finishResult
    }

    private fun drainVideoLoop() {
        val localEncoder = videoEncoder ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var idleAfterStop = 0
        var formatDelivered = false

        while (true) {
            val status = runCatching {
                localEncoder.dequeueOutputBuffer(bufferInfo, VIDEO_TIMEOUT_US)
            }.getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)

            when {
                status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!running.get()) {
                        idleAfterStop++
                        if (idleAfterStop > MAX_IDLE_AFTER_STOP) break
                    } else {
                        synchronized(muxerLock) {
                            if (!muxerStarted && shouldForceVideoOnlyLocked()) {
                                tryStartMuxerLocked(forceVideoOnly = true)
                            }
                        }
                    }
                }
                status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!formatDelivered) {
                        formatDelivered = true
                        synchronized(muxerLock) {
                            if (!muxerStarted && pendingVideoFormat == null) {
                                pendingVideoFormat = localEncoder.outputFormat
                            }
                        }
                    }
                }
                status >= 0 -> {
                    idleAfterStop = 0
                    val encodedData = localEncoder.getOutputBuffer(status)
                    val isConfig = bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0

                    if (encodedData != null && bufferInfo.size > 0 && !isConfig && !paused.get()) {
                        handleVideoSample(encodedData, bufferInfo)
                    }

                    runCatching { localEncoder.releaseOutputBuffer(status, false) }
                    if (isEos) break
                }
            }
        }
    }

    private fun handleVideoSample(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(muxerLock) {
            if (!muxerStarted) {
                if (firstVideoQueuedAtNs == 0L) {
                    firstVideoQueuedAtNs = System.nanoTime()
                }
                if (pendingVideoSamples.size < MAX_PENDING_VIDEO_SAMPLES) {
                    pendingVideoSamples.addLast(copyBuffer(data, info))
                }
                tryStartMuxerLocked(forceVideoOnly = shouldForceVideoOnlyLocked())
                return
            }
            writeVideoSampleLocked(data, info)
        }
    }

    private fun handleAudioSample(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(muxerLock) {
            if (!expectAudioTrack) return
            if (!muxerStarted) {
                if (pendingAudioSamples.size < MAX_PENDING_AUDIO_SAMPLES) {
                    pendingAudioSamples.addLast(copyBuffer(data, info))
                }
                tryStartMuxerLocked(forceVideoOnly = false)
                return
            }
            if (audioTrackIndex == -1) return
            writeAudioSampleLocked(data, info)
        }
    }

    private fun shouldForceVideoOnlyLocked(): Boolean {
        if (!expectAudioTrack) return true
        if (pendingAudioFormat != null && pendingAudioSamples.isNotEmpty()) return false
        if (firstVideoQueuedAtNs == 0L) return false
        val waitedMs = (System.nanoTime() - firstVideoQueuedAtNs) / 1_000_000L
        return waitedMs >= AUDIO_START_WAIT_MS || stopRequested.get()
    }

    /**
     * Adds only tracks that have BOTH a valid MediaFormat AND at least one ready encoded sample,
     * starts MediaMuxer, and immediately flushes those initial samples.
     */
    private fun tryStartMuxerLocked(forceVideoOnly: Boolean) {
        if (muxerStarted) return
        val localMuxer = muxer ?: return
        val vFormat = pendingVideoFormat ?: return
        if (pendingVideoSamples.isEmpty()) return

        val includeAudio = expectAudioTrack &&
            pendingAudioFormat != null &&
            pendingAudioSamples.isNotEmpty()

        if (expectAudioTrack && !includeAudio && !forceVideoOnly) {
            return
        }

        val startedOk = runCatching {
            videoTrackIndex = localMuxer.addTrack(vFormat)
            if (includeAudio) {
                audioTrackIndex = localMuxer.addTrack(pendingAudioFormat!!)
            } else {
                expectAudioTrack = false
                audioTrackIndex = -1
            }
            localMuxer.start()
            muxerStarted = true
            true
        }.getOrDefault(false)

        if (!startedOk) {
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            return
        }

        // Flush buffered video samples immediately so video track has >= 1 sample
        val bufferInfo = MediaCodec.BufferInfo()
        while (pendingVideoSamples.isNotEmpty()) {
            val sample = pendingVideoSamples.removeFirst()
            bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
            writeVideoSampleLocked(ByteBuffer.wrap(sample.bytes), bufferInfo)
        }

        // Flush buffered audio samples immediately so audio track has >= 1 sample
        if (includeAudio && audioTrackIndex != -1) {
            while (pendingAudioSamples.isNotEmpty()) {
                val sample = pendingAudioSamples.removeFirst()
                bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                writeAudioSampleLocked(ByteBuffer.wrap(sample.bytes), bufferInfo)
            }
        } else {
            pendingAudioSamples.clear()
        }
    }

    private fun writeVideoSampleLocked(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!muxerStarted || videoTrackIndex == -1) return

        if (firstVideoRawPtsUs < 0L) {
            firstVideoRawPtsUs = info.presentationTimeUs
        }
        val pausedUs = totalPausedNs.get() / 1_000L
        var adjustedPtsUs = (info.presentationTimeUs - firstVideoRawPtsUs - pausedUs)
            .coerceAtLeast(0L)
        if (adjustedPtsUs <= lastWrittenVideoPtsUs) {
            adjustedPtsUs = lastWrittenVideoPtsUs + 1_000L
        }
        lastWrittenVideoPtsUs = adjustedPtsUs

        val copyInfo = MediaCodec.BufferInfo().apply {
            set(info.offset, info.size, adjustedPtsUs, info.flags)
        }
        data.position(info.offset)
        data.limit(info.offset + info.size)

        val wrote = runCatching {
            muxer?.writeSampleData(videoTrackIndex, data, copyInfo)
            true
        }.getOrDefault(false)
        if (wrote) {
            videoSampleCount.incrementAndGet()
        }
    }

    private fun writeAudioSampleLocked(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!muxerStarted || audioTrackIndex == -1) return
        var adjustedPtsUs = info.presentationTimeUs.coerceAtLeast(0L)
        if (adjustedPtsUs <= lastWrittenAudioPtsUs) {
            adjustedPtsUs = lastWrittenAudioPtsUs + 1_000L
        }
        lastWrittenAudioPtsUs = adjustedPtsUs

        val copyInfo = MediaCodec.BufferInfo().apply {
            set(info.offset, info.size, adjustedPtsUs, info.flags)
        }
        data.position(info.offset)
        data.limit(info.offset + info.size)

        val wrote = runCatching {
            muxer?.writeSampleData(audioTrackIndex, data, copyInfo)
            true
        }.getOrDefault(false)
        if (wrote) {
            audioSampleCount.incrementAndGet()
        }
    }

    private fun copyBuffer(data: ByteBuffer, info: MediaCodec.BufferInfo): PendingSample {
        val bytes = ByteArray(info.size)
        val duplicate = data.duplicate()
        duplicate.position(info.offset)
        duplicate.limit(info.offset + info.size)
        duplicate.get(bytes)
        return PendingSample(bytes, info.presentationTimeUs, info.flags)
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val densityDpi = context.resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), densityDpi)
        } else {
            @Suppress("DEPRECATION")
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
        }
    }

    companion object {
        private const val VIRTUAL_DISPLAY_NAME = "ScreenRecorderDisplay"
        private const val VIDEO_TIMEOUT_US = 10_000L
        private const val MAX_IDLE_AFTER_STOP = 120
        private const val REPEAT_FRAME_AFTER_US = 100_000L
        private const val AUDIO_START_WAIT_MS = 500L
        private const val MAX_PENDING_VIDEO_SAMPLES = 45
        private const val MAX_PENDING_AUDIO_SAMPLES = 45
    }
}
