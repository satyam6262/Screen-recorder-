package com.example.engine

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import com.example.data.AudioSourceOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class AudioCapturePipeline(
    private val source: AudioSourceOption,
    private val mediaProjection: MediaProjection,
    private val hasMicPermission: Boolean,
    private val isPaused: () -> Boolean,
    private val onFormatReady: (MediaFormat) -> Unit,
    private val onSampleReady: (ByteBuffer, MediaCodec.BufferInfo) -> Unit,
    private val onStopped: () -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var encoder: MediaCodec? = null
    private var internalRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var drainThread: Thread? = null

    @Volatile
    private var lastMicSamples: ShortArray? = null
    private val micLock = Any()

    private val effectiveSource: AudioSourceOption = when {
        source == AudioSourceOption.BOTH && !hasMicPermission -> AudioSourceOption.INTERNAL
        source == AudioSourceOption.MIC && !hasMicPermission -> AudioSourceOption.MUTE
        else -> source
    }

    val isEnabled: Boolean
        get() = effectiveSource != AudioSourceOption.MUTE

    fun start(): Boolean {
        if (!isEnabled) return false

        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(FRAMES_PER_CHUNK * CHANNEL_COUNT * BYTES_PER_SAMPLE * 2)

            val bufferSize = maxOf(minBuf * 2, FRAMES_PER_CHUNK * CHANNEL_COUNT * BYTES_PER_SAMPLE * 4)

            if (effectiveSource.requiresInternalCapture) {
                internalRecord = createInternalAudioRecord(bufferSize)
            }
            if (effectiveSource.requiresMicrophone) {
                micRecord = createMicAudioRecord(bufferSize)
            }

            if (internalRecord == null && micRecord == null) {
                releaseRecords()
                return false
            }

            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                SAMPLE_RATE,
                CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            running.set(true)
            internalRecord?.let { rec ->
                runCatching { rec.startRecording() }
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    runCatching { rec.release() }
                    internalRecord = null
                }
            }
            micRecord?.let { rec ->
                runCatching { rec.startRecording() }
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    runCatching { rec.release() }
                    micRecord = null
                }
            }

            if (internalRecord == null && micRecord == null) {
                running.set(false)
                releaseEncoder()
                return false
            }

            drainThread = thread(name = "AudioEncoderDrain") {
                drainEncoderLoop()
            }

            captureThread = thread(name = "AudioCaptureMix") {
                captureLoop()
            }

            true
        } catch (_: Exception) {
            stop()
            false
        }
    }

    fun stop() {
        val wasRunning = running.getAndSet(false)
        // Stop AudioRecords FIRST so native blocking read() calls return immediately
        runCatching { internalRecord?.stop() }
        runCatching { micRecord?.stop() }
        captureThread?.interrupt()
        if (wasRunning) {
            runCatching { captureThread?.join(1000) }
            runCatching { drainThread?.join(1200) }
        }
        captureThread = null
        drainThread = null
        releaseRecords()
        releaseEncoder()
        onStopped()
    }

    @SuppressLint("MissingPermission")
    private fun createInternalAudioRecord(bufferSize: Int): AudioRecord? {
        return runCatching {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun createMicAudioRecord(bufferSize: Int): AudioRecord? {
        return runCatching {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()

            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record
            } else {
                record.release()
                // Fallback to mono mic if device rejects stereo mic input
                val monoFormat = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(monoFormat)
                    .setBufferSizeInBytes(bufferSize)
                    .build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }
        }.getOrNull()
    }

    private fun captureLoop() {
        val localEncoder = encoder ?: return
        val localInternal = internalRecord
        val localMic = micRecord
        val isMicMono = localMic?.channelCount == 1

        var micReaderThread: Thread? = null
        val micBufferSize = if (isMicMono) FRAMES_PER_CHUNK else FRAMES_PER_CHUNK * CHANNEL_COUNT

        if (localInternal != null && localMic != null) {
            micReaderThread = thread(name = "MicReaderThread") {
                val micReadBuf = ShortArray(micBufferSize)
                val stereoOut = ShortArray(FRAMES_PER_CHUNK * CHANNEL_COUNT)
                while (running.get()) {
                    val read = localMic.read(micReadBuf, 0, micReadBuf.size)
                    if (read > 0) {
                        if (isMicMono) {
                            for (i in 0 until read) {
                                val s = micReadBuf[i]
                                stereoOut[i * 2] = s
                                stereoOut[i * 2 + 1] = s
                            }
                            synchronized(micLock) {
                                lastMicSamples = stereoOut.copyOf(read * 2)
                            }
                        } else {
                            synchronized(micLock) {
                                lastMicSamples = micReadBuf.copyOf(read)
                            }
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            }
        }

        val internalBuf = ShortArray(FRAMES_PER_CHUNK * CHANNEL_COUNT)
        val micOnlyBuf = ShortArray(micBufferSize)
        val mixedBuf = ShortArray(FRAMES_PER_CHUNK * CHANNEL_COUNT)
        val pcmBytes = ByteArray(FRAMES_PER_CHUNK * CHANNEL_COUNT * BYTES_PER_SAMPLE)
        var totalEncodedFrames = 0L

        try {
            while (running.get()) {
                val sampleCount = when {
                    localInternal != null -> {
                        val read = localInternal.read(internalBuf, 0, internalBuf.size)
                        if (read <= 0) {
                            if (read < 0) break else continue
                        }
                        if (localMic != null) {
                            val micSnapshot = synchronized(micLock) {
                                val snap = lastMicSamples
                                lastMicSamples = null
                                snap
                            }
                            for (i in 0 until read) {
                                val a = internalBuf[i].toInt()
                                val b = if (micSnapshot != null && i < micSnapshot.size) {
                                    micSnapshot[i].toInt()
                                } else {
                                    0
                                }
                                mixedBuf[i] = (a + b).coerceIn(
                                    Short.MIN_VALUE.toInt(),
                                    Short.MAX_VALUE.toInt(),
                                ).toShort()
                            }
                        } else {
                            System.arraycopy(internalBuf, 0, mixedBuf, 0, read)
                        }
                        read
                    }
                    localMic != null -> {
                        val read = localMic.read(micOnlyBuf, 0, micOnlyBuf.size)
                        if (read <= 0) {
                            if (read < 0) break else continue
                        }
                        if (isMicMono) {
                            for (i in 0 until read) {
                                val s = micOnlyBuf[i]
                                mixedBuf[i * 2] = s
                                mixedBuf[i * 2 + 1] = s
                            }
                            read * 2
                        } else {
                            System.arraycopy(micOnlyBuf, 0, mixedBuf, 0, read)
                            read
                        }
                    }
                    else -> break
                }

                // Skip encoding while paused so active audio duration stays aligned with video
                if (isPaused()) continue

                val byteCount = sampleCount * BYTES_PER_SAMPLE
                ByteBuffer.wrap(pcmBytes, 0, byteCount)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer()
                    .put(mixedBuf, 0, sampleCount)

                val ptsUs = (totalEncodedFrames * 1_000_000L) / SAMPLE_RATE
                queueInputBytes(localEncoder, pcmBytes, byteCount, ptsUs, flags = 0)
                totalEncodedFrames += sampleCount / CHANNEL_COUNT
            }
        } finally {
            micReaderThread?.interrupt()
            runCatching { micReaderThread?.join(500) }
            val eosPtsUs = (totalEncodedFrames * 1_000_000L) / SAMPLE_RATE
            queueInputBytes(localEncoder, pcmBytes, 0, eosPtsUs, flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun queueInputBytes(
        codec: MediaCodec,
        bytes: ByteArray,
        length: Int,
        ptsUs: Long,
        flags: Int,
    ) {
        var offset = 0
        while (offset < length || flags != 0) {
            val index = runCatching { codec.dequeueInputBuffer(TIMEOUT_US) }.getOrDefault(-1)
            if (index >= 0) {
                val inputBuffer = codec.getInputBuffer(index) ?: return
                inputBuffer.clear()
                val chunk = minOf(inputBuffer.remaining(), length - offset)
                if (chunk > 0) {
                    inputBuffer.put(bytes, offset, chunk)
                }
                val bufferFlags = if (offset + chunk >= length) flags else 0
                runCatching {
                    codec.queueInputBuffer(index, 0, chunk, ptsUs, bufferFlags)
                }
                offset += chunk
                if (bufferFlags != 0 || offset >= length) return
            } else if (!running.get() && flags == 0) {
                return
            }
        }
    }

    private fun drainEncoderLoop() {
        val localEncoder = encoder ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var formatDelivered = false
        var stoppedIdleTries = 0

        while (true) {
            val status = runCatching {
                localEncoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
            }.getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)

            when {
                status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!running.get()) {
                        stoppedIdleTries++
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 ||
                            stoppedIdleTries > MAX_STOPPED_IDLE_TRIES
                        ) {
                            break
                        }
                    }
                }
                status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!formatDelivered) {
                        formatDelivered = true
                        onFormatReady(localEncoder.outputFormat)
                    }
                }
                status >= 0 -> {
                    val encodedData = localEncoder.getOutputBuffer(status)
                    if (encodedData != null && bufferInfo.size > 0 &&
                        bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    ) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        onSampleReady(encodedData, bufferInfo)
                    }
                    val isEos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    runCatching { localEncoder.releaseOutputBuffer(status, false) }
                    if (isEos) break
                }
            }
        }
    }

    private fun releaseRecords() {
        runCatching {
            internalRecord?.stop()
            internalRecord?.release()
        }
        internalRecord = null

        runCatching {
            micRecord?.stop()
            micRecord?.release()
        }
        micRecord = null
    }

    private fun releaseEncoder() {
        runCatching {
            encoder?.stop()
            encoder?.release()
        }
        encoder = null
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
        private const val CHANNEL_COUNT = 2
        private const val BYTES_PER_SAMPLE = 2
        private const val AUDIO_BITRATE_BPS = 128_000
        private const val FRAMES_PER_CHUNK = 1024
        private const val TIMEOUT_US = 10_000L
        private const val MAX_STOPPED_IDLE_TRIES = 120
    }
}
