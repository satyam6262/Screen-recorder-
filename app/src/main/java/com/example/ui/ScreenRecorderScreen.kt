package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.AudioSourceOption
import com.example.data.FrameRateOption
import com.example.data.RecorderSettings
import com.example.data.RecordingStatus
import com.example.data.ResolutionOption
import com.example.data.StatusMessage
import com.example.ui.components.AudioSourceCard
import com.example.ui.components.CountdownToggleCard
import com.example.ui.components.HeroStatusCard
import com.example.ui.components.PrimaryActionSection
import com.example.ui.components.QuickPanelTipCard
import com.example.ui.components.RecorderHeader
import com.example.ui.components.StatusMessageBanner
import com.example.ui.components.VideoQualityCard

@Composable
fun ScreenRecorderScreen(
    settings: RecorderSettings,
    status: RecordingStatus,
    message: StatusMessage?,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onPauseResumeClick: () -> Unit,
    onResolutionSelected: (ResolutionOption) -> Unit,
    onFrameRateSelected: (FrameRateOption) -> Unit,
    onAudioSourceSelected: (AudioSourceOption) -> Unit,
    onCountdownChanged: (Boolean) -> Unit,
    onDismissMessage: () -> Unit,
) {
    val bgBase = MaterialTheme.colorScheme.background
    val sageGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
    val lavenderGlow = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.32f)

    val controlsEnabled = !status.isSessionActive && status !is RecordingStatus.Saving

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(color = bgBase)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(sageGlow, Color.Transparent),
                        center = Offset(size.width * 0.15f, size.height * 0.08f),
                        radius = size.maxDimension * 0.58f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(lavenderGlow, Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.86f),
                        radius = size.maxDimension * 0.52f,
                    ),
                )
            },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                RecorderHeader()

                StatusMessageBanner(
                    message = message,
                    onDismiss = onDismissMessage,
                )

                HeroStatusCard(
                    status = status,
                    settings = settings,
                )

                PrimaryActionSection(
                    status = status,
                    onStartClick = onStartClick,
                    onStopClick = onStopClick,
                    onPauseResumeClick = onPauseResumeClick,
                )

                VideoQualityCard(
                    settings = settings,
                    enabled = controlsEnabled,
                    onResolutionSelected = onResolutionSelected,
                    onFrameRateSelected = onFrameRateSelected,
                )

                AudioSourceCard(
                    selectedSource = settings.audioSource,
                    enabled = controlsEnabled,
                    onSourceSelected = onAudioSourceSelected,
                )

                CountdownToggleCard(
                    checked = settings.countdownEnabled,
                    enabled = controlsEnabled,
                    onCheckedChange = onCountdownChanged,
                )

                QuickPanelTipCard()
            }
        }
    }
}
