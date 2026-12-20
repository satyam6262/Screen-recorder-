package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.RecorderSettings
import com.example.data.RecordingStatus
import com.example.data.ResolutionOption
import com.example.data.StatusMessage
import com.example.service.RecordingService
import com.example.ui.theme.LocalRecorderColors

@Composable
fun RecorderHeader(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.header_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = stringResource(R.string.cd_privacy_shield),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.header_privacy_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun HeroStatusCard(
    status: RecordingStatus,
    settings: RecorderSettings,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalRecorderColors.current

    val cardColor by animateColorAsState(
        targetValue = when (status) {
            is RecordingStatus.Recording -> semantic.recordContainer
            is RecordingStatus.Countdown -> semantic.recordContainer
            is RecordingStatus.Paused -> semantic.pauseContainer
            RecordingStatus.Saving -> MaterialTheme.colorScheme.secondaryContainer
            RecordingStatus.Idle -> semantic.cardBackground
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "hero_card_color",
    )

    val borderColor by animateColorAsState(
        targetValue = when (status) {
            is RecordingStatus.Recording, is RecordingStatus.Countdown ->
                semantic.recordAccent.copy(alpha = 0.28f)
            is RecordingStatus.Paused -> semantic.pauseAccent.copy(alpha = 0.30f)
            RecordingStatus.Saving -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.24f)
            RecordingStatus.Idle -> semantic.cardBorder
        },
        animationSpec = tween(260),
        label = "hero_border_color",
    )

    val indicatorColor = when (status) {
        is RecordingStatus.Recording, is RecordingStatus.Countdown -> semantic.recordAccent
        is RecordingStatus.Paused -> semantic.pauseAccent
        RecordingStatus.Saving -> MaterialTheme.colorScheme.secondary
        RecordingStatus.Idle -> MaterialTheme.colorScheme.primary
    }

    val statusTextColor = when (status) {
        is RecordingStatus.Recording, is RecordingStatus.Countdown -> semantic.onRecordContainer
        is RecordingStatus.Paused -> semantic.onPauseContainer
        RecordingStatus.Saving -> MaterialTheme.colorScheme.onSecondaryContainer
        RecordingStatus.Idle -> MaterialTheme.colorScheme.onSurface
    }

    val resLabel = if (settings.resolution == ResolutionOption.RES_1080P) {
        stringResource(R.string.resolution_1080p)
    } else {
        stringResource(R.string.resolution_720p)
    }
    val presetText = "$resLabel · ${settings.frameRate.fps} FPS"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("hero_status_card"),
        shape = RoundedCornerShape(28.dp),
        color = cardColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = if (status == RecordingStatus.Idle) 1.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            StatusApertureIndicator(
                status = status,
                accentColor = indicatorColor,
                modifier = Modifier.size(64.dp),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = when (status) {
                        RecordingStatus.Idle -> stringResource(R.string.status_ready)
                        is RecordingStatus.Countdown ->
                            stringResource(R.string.status_countdown, status.secondsRemaining)
                        is RecordingStatus.Recording -> stringResource(R.string.status_recording)
                        is RecordingStatus.Paused -> stringResource(R.string.status_paused)
                        RecordingStatus.Saving -> stringResource(R.string.status_saving)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = indicatorColor,
                )

                AnimatedContent(
                    targetState = status,
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                    },
                    label = "hero_value_anim",
                ) { state ->
                    val primaryDisplay = when (state) {
                        is RecordingStatus.Recording -> RecordingService.formatDuration(state.elapsedMs)
                        is RecordingStatus.Paused -> RecordingService.formatDuration(state.elapsedMs)
                        is RecordingStatus.Countdown -> "00:0${state.secondsRemaining}"
                        RecordingStatus.Saving -> presetText
                        RecordingStatus.Idle -> presetText
                    }
                    Text(
                        text = primaryDisplay,
                        style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = statusTextColor,
                        maxLines = 1,
                    )
                }

                Text(
                    text = if (status.isSessionActive) {
                        stringResource(R.string.status_active_hint)
                    } else {
                        stringResource(R.string.label_bitrate_summary, settings.videoBitrateMbps())
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusTextColor.copy(alpha = 0.72f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StatusApertureIndicator(
    status: RecordingStatus,
    accentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "aperture_pulse")
    val pulseFraction by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulse_fraction",
    )

    val cdText = stringResource(R.string.cd_recording_indicator)

    Canvas(
        modifier = modifier.semantics { contentDescription = cdText },
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val outerRadius = (minOf(size.width, size.height) / 2f) - 2.dp.toPx()

        // Outer subtle breathing halo while actively recording
        if (status is RecordingStatus.Recording) {
            drawCircle(
                color = accentColor.copy(alpha = (1f - pulseFraction) * 0.28f),
                radius = outerRadius * (0.72f + pulseFraction * 0.28f),
                center = center,
            )
        }

        // Track ring
        drawCircle(
            color = accentColor.copy(alpha = 0.16f),
            radius = outerRadius * 0.80f,
            center = center,
        )

        // Countdown sweep arc or full ring
        val sweep = when (status) {
            is RecordingStatus.Countdown -> (status.secondsRemaining / 3f) * 360f
            RecordingStatus.Saving -> 240f
            else -> 360f
        }
        val strokeWidth = 3.dp.toPx()
        val arcDiameter = outerRadius * 1.60f
        drawArc(
            color = accentColor.copy(alpha = if (status == RecordingStatus.Idle) 0.55f else 0.90f),
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(center.x - arcDiameter / 2f, center.y - arcDiameter / 2f),
            size = Size(arcDiameter, arcDiameter),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )

        // Inner center mark
        when (status) {
            is RecordingStatus.Paused -> {
                val barW = outerRadius * 0.18f
                val barH = outerRadius * 0.56f
                val gap = outerRadius * 0.14f
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(center.x - gap - barW, center.y - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f),
                )
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(center.x + gap, center.y - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f),
                )
            }
            else -> {
                val dotRadius = when (status) {
                    is RecordingStatus.Recording -> outerRadius * (0.34f - pulseFraction * 0.03f)
                    else -> outerRadius * 0.34f
                }
                drawCircle(
                    color = accentColor,
                    radius = dotRadius,
                    center = center,
                )
            }
        }
    }
}

@Composable
fun PrimaryActionSection(
    status: RecordingStatus,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onPauseResumeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalRecorderColors.current

    when (status) {
        RecordingStatus.Idle -> {
            Button(
                onClick = onStartClick,
                modifier = modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("start_recording_button"),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 24.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FiberManualRecord,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.action_start_recording),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        is RecordingStatus.Countdown -> {
            Button(
                onClick = onStopClick,
                modifier = modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("cancel_countdown_button"),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = semantic.recordAccent,
                    contentColor = semantic.onRecordAccent,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.action_cancel_countdown),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        is RecordingStatus.Recording, is RecordingStatus.Paused -> {
            val isPaused = status is RecordingStatus.Paused
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalButton(
                    onClick = onPauseResumeClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(58.dp)
                        .testTag("pause_resume_button"),
                    shape = CircleShape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isPaused) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            semantic.pauseContainer
                        },
                        contentColor = if (isPaused) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            semantic.onPauseContainer
                        },
                    ),
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            if (isPaused) R.string.action_resume else R.string.action_pause,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                Button(
                    onClick = onStopClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(58.dp)
                        .testTag("stop_recording_button"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.recordAccent,
                        contentColor = semantic.onRecordAccent,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_stop_recording),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        RecordingStatus.Saving -> {
            Button(
                onClick = {},
                enabled = false,
                modifier = modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("saving_button"),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.status_saving),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
fun StatusMessageBanner(
    message: StatusMessage?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalRecorderColors.current

    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(tween(220)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(180)),
        modifier = modifier,
    ) {
        if (message != null) {
            val containerColor = if (message.isError) {
                semantic.recordContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
            val contentColor = if (message.isError) {
                semantic.onRecordContainer
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            }
            val text = if (message.detailArg != null) {
                stringResource(message.textResId, message.detailArg)
            } else {
                stringResource(message.textResId)
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("status_message_banner"),
                shape = RoundedCornerShape(18.dp),
                color = containerColor,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (message.isError) {
                            Icons.Rounded.ErrorOutline
                        } else if (message.textResId == R.string.msg_saved_to_gallery) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.Info
                        },
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("dismiss_status_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_dismiss_message),
                            tint = contentColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}
