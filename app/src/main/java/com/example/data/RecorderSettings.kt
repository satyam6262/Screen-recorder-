package com.example.data

import kotlin.math.roundToInt

enum class ResolutionOption(val shortSide: Int) {
    RES_720P(720),
    RES_1080P(1080),
}

enum class FrameRateOption(val fps: Int) {
    FPS_30(30),
    FPS_60(60),
}

enum class AudioSourceOption(val requiresMicrophone: Boolean, val requiresInternalCapture: Boolean) {
    INTERNAL(requiresMicrophone = false, requiresInternalCapture = true),
    MIC(requiresMicrophone = true, requiresInternalCapture = false),
    BOTH(requiresMicrophone = true, requiresInternalCapture = true),
    MUTE(requiresMicrophone = false, requiresInternalCapture = false),
}

data class RecorderSettings(
    val resolution: ResolutionOption = ResolutionOption.RES_1080P,
    val frameRate: FrameRateOption = FrameRateOption.FPS_60,
    val audioSource: AudioSourceOption = AudioSourceOption.INTERNAL,
    val countdownEnabled: Boolean = true,
) {
    fun videoBitrateBps(): Int = when (resolution) {
        ResolutionOption.RES_1080P -> when (frameRate) {
            FrameRateOption.FPS_60 -> 18_000_000
            FrameRateOption.FPS_30 -> 12_000_000
        }
        ResolutionOption.RES_720P -> when (frameRate) {
            FrameRateOption.FPS_60 -> 10_000_000
            FrameRateOption.FPS_30 -> 8_000_000
        }
    }

    fun videoBitrateMbps(): Int = videoBitrateBps() / 1_000_000

    /**
     * Computes encoder-safe width and height that preserve the device aspect ratio
     * and align cleanly to multiples of 16 (minimum 2 for even alignment).
     */
    fun computeVideoSize(displayWidth: Int, displayHeight: Int): Pair<Int, Int> {
        val safeW = displayWidth.coerceAtLeast(2)
        val safeH = displayHeight.coerceAtLeast(2)
        val isPortrait = safeH >= safeW
        val shortSide = minOf(safeW, safeH)
        val longSide = maxOf(safeW, safeH)

        val targetShort = minOf(resolution.shortSide, shortSide)
        val scale = targetShort.toDouble() / shortSide.toDouble()
        val rawLong = (longSide * scale).roundToInt()

        val alignedShort = alignDimension(targetShort)
        val alignedLong = alignDimension(rawLong)

        return if (isPortrait) alignedShort to alignedLong else alignedLong to alignedShort
    }

    private fun alignDimension(value: Int): Int {
        val rounded16 = ((value + 8) / 16) * 16
        return when {
            rounded16 >= 16 -> rounded16
            else -> ((value + 1) / 2) * 2
        }.coerceAtLeast(2)
    }
}
