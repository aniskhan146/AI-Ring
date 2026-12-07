package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CallSession
import com.example.ui.ActiveCallUiState
import com.example.ui.CallPhase
import com.example.ui.theme.CallAcceptGreen
import com.example.ui.theme.CallDeclineRed
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun IncomingCallScreen(
    call: CallSession,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 28.dp, vertical = 40.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.call_incoming_subtitle),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = call.callerName,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
            }

            PulsingMonochromeCallAvatar(
                initials = call.callerName.take(2).uppercase(),
                pulseActive = true
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallCircleControl(
                    icon = Icons.Rounded.CallEnd,
                    label = stringResource(R.string.call_decline),
                    containerColor = CallDeclineRed,
                    contentColor = Color.White,
                    sizeDp = 72,
                    testTag = "incoming_decline_button",
                    onClick = onDecline
                )
                CallCircleControl(
                    icon = Icons.Rounded.Call,
                    label = stringResource(R.string.call_accept),
                    containerColor = CallAcceptGreen,
                    contentColor = Color.White,
                    sizeDp = 72,
                    testTag = "incoming_accept_button",
                    onClick = onAccept
                )
            }
        }
    }
}

@Composable
fun ActiveCallScreen(
    callState: ActiveCallUiState,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onEndCall: () -> Unit
) {
    val statusText = when (callState.phase) {
        CallPhase.CALLING -> stringResource(R.string.call_status_calling)
        CallPhase.CONNECTING -> stringResource(R.string.call_status_connecting)
        CallPhase.CONNECTED -> stringResource(R.string.call_status_connected)
        CallPhase.ENDING -> stringResource(R.string.call_status_ending)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 28.dp, vertical = 40.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = callState.peerName,
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                    if (callState.peerIsAgent) AiBadge()
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (callState.phase == CallPhase.CONNECTED) CallAcceptGreen
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatSeconds(callState.elapsedSeconds),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("active_call_timer")
                )
            }

            PulsingMonochromeCallAvatar(
                initials = if (callState.peerIsAgent) "AI" else callState.peerName.take(2).uppercase(),
                pulseActive = callState.phase == CallPhase.CALLING || callState.phase == CallPhase.CONNECTING
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(28.dp),
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CallCircleControl(
                        icon = if (callState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        label = if (callState.isMuted) stringResource(R.string.call_unmute)
                        else stringResource(R.string.call_mute),
                        containerColor = if (callState.isMuted) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (callState.isMuted) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onBackground,
                        sizeDp = 64,
                        testTag = "call_mute_button",
                        onClick = onToggleMute
                    )

                    CallCircleControl(
                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                        label = stringResource(R.string.call_speaker),
                        containerColor = if (callState.isSpeakerOn) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (callState.isSpeakerOn) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onBackground,
                        sizeDp = 64,
                        testTag = "call_speaker_button",
                        onClick = onToggleSpeaker
                    )
                }

                CallCircleControl(
                    icon = Icons.Rounded.CallEnd,
                    label = stringResource(R.string.call_end),
                    containerColor = CallDeclineRed,
                    contentColor = Color.White,
                    sizeDp = 72,
                    testTag = "call_end_button",
                    onClick = onEndCall
                )
            }
        }
    }
}

@Composable
private fun PulsingMonochromeCallAvatar(
    initials: String,
    pulseActive: Boolean
) {
    val transition = rememberInfiniteTransition(label = "call_ring_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_expand"
    )
    val ringColor = MaterialTheme.colorScheme.onBackground

    Box(
        modifier = Modifier.size(210.dp),
        contentAlignment = Alignment.Center
    ) {
        if (pulseActive) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseRadius = size.minDimension * 0.28f
                val maxExpand = size.minDimension * 0.22f
                drawCircle(
                    color = ringColor.copy(alpha = (1f - pulse) * 0.28f),
                    radius = baseRadius + (maxExpand * pulse),
                    style = Stroke(width = 1.5.dp.toPx())
                )
                val second = (pulse + 0.45f) % 1f
                drawCircle(
                    color = ringColor.copy(alpha = (1f - second) * 0.20f),
                    radius = baseRadius + (maxExpand * second),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }

        Box(
            modifier = Modifier
                .size(116.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initials.ifBlank { "AR" },
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
private fun CallCircleControl(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    sizeDp: Int,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(containerColor)
                .clickable(onClick = onClick)
                .testTag(testTag),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(modifier = Modifier.height(0.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
