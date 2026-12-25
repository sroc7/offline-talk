package com.techierocky.offlinetalk.ui.components

import android.view.MotionEvent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techierocky.offlinetalk.data.model.FloorState
import com.techierocky.offlinetalk.ui.theme.RadioColors

/**
 * Large circular Push-to-Talk button with true Android motion event dispatch:
 * - ACTION_DOWN: request speaking floor token & begin capture
 * - ACTION_UP: stop capture & release token
 * - ACTION_CANCEL: stop transmission immediately
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PushToTalkButton(
    floorState: FloorState,
    micLevel: Float,
    enabled: Boolean,
    onDown: () -> Unit,
    onUp: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 224.dp
) {
    val isTransmitting = floorState == FloorState.TRANSMITTING
    val isReceiving = floorState == FloorState.RECEIVING
    val isBusy = floorState == FloorState.CHANNEL_BUSY
    val isRequesting = floorState == FloorState.REQUESTING

    // Only run continuous infinite pulse when actively transmitting or receiving (saves battery!)
    val animateActive = isTransmitting || isReceiving || isRequesting
    val infinitePulse = rememberInfiniteTransition(label = "pttPulse")
    val pulseFraction by if (animateActive) {
        infinitePulse.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isTransmitting) 1100 else 1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "pulseFrac"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    }

    val targetScale = when {
        isTransmitting -> 0.94f
        isRequesting -> 0.97f
        else -> 1f
    }
    val buttonScale by animateFloatAsState(targetValue = targetScale, label = "pttScale")
    val smoothMicLevel by animateFloatAsState(
        targetValue = if (isTransmitting) micLevel.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 80, easing = LinearEasing),
        label = "micLevel"
    )

    val coreBrush = when {
        !enabled -> Brush.radialGradient(listOf(Color(0xFF334155), Color(0xFF1E293B)))
        isTransmitting -> Brush.radialGradient(listOf(Color(0xFFF87171), RadioColors.CrimsonTransmit, Color(0xFF991B1B)))
        isBusy -> Brush.radialGradient(listOf(Color(0xFFFBBF24), RadioColors.AmberWait, Color(0xFFB45309)))
        isReceiving -> Brush.radialGradient(listOf(Color(0xFF34D399), RadioColors.EmeraldLive, Color(0xFF047857)))
        else -> Brush.radialGradient(listOf(RadioColors.CyanGlow, RadioColors.CyanAccent, RadioColors.BlueAccent))
    }

    val ringColor = when {
        isTransmitting -> RadioColors.CrimsonTransmit
        isReceiving -> RadioColors.EmeraldLive
        isBusy -> RadioColors.AmberWait
        else -> RadioColors.CyanAccent
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size + 56.dp)
    ) {
        // Pulsing halo & live mic level ring
        Canvas(modifier = Modifier.matchParentSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = size.toPx() / 2f

            if (animateActive) {
                val expand = pulseFraction * 36.dp.toPx()
                val alpha = (1f - pulseFraction) * 0.5f
                drawCircle(
                    color = ringColor.copy(alpha = alpha),
                    radius = baseRadius + expand,
                    center = center,
                    style = Stroke(width = 4.dp.toPx())
                )
            }

            if (isTransmitting && smoothMicLevel > 0.02f) {
                drawCircle(
                    color = RadioColors.CrimsonTransmit.copy(alpha = 0.25f + smoothMicLevel * 0.35f),
                    radius = baseRadius + (8.dp.toPx() + smoothMicLevel * 22.dp.toPx()),
                    center = center
                )
            }

            // Static outer bezel
            drawCircle(
                color = ringColor.copy(alpha = if (enabled) 0.32f else 0.14f),
                radius = baseRadius + 10.dp.toPx(),
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
        }

        // Tactile circular PTT button surface
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .scale(buttonScale)
                .clip(CircleShape)
                .background(coreBrush)
                .border(
                    width = 3.dp,
                    color = Color.White.copy(alpha = if (isTransmitting) 0.6f else 0.28f),
                    shape = CircleShape
                )
                .pointerInteropFilter { event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            onDown()
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            onUp()
                            true
                        }
                        MotionEvent.ACTION_CANCEL,
                        MotionEvent.ACTION_OUTSIDE -> {
                            onCancel()
                            true
                        }
                        else -> true
                    }
                }
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (enabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                    contentDescription = "Push to Talk",
                    tint = Color.White,
                    modifier = Modifier.size(62.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = when {
                        !enabled -> "OFFLINE"
                        isTransmitting -> "SPEAKING"
                        isRequesting -> "REQUESTING"
                        isBusy -> "WAIT"
                        isReceiving -> "LISTENING"
                        else -> "HOLD TO TALK"
                    },
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    letterSpacing = 1.2.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when {
                        isTransmitting -> "Release to stop"
                        isBusy -> "Channel occupied"
                        isReceiving -> "Incoming voice"
                        enabled -> "Push-to-Talk"
                        else -> "Connect a room"
                    },
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun SignalBars(
    level: Int,
    modifier: Modifier = Modifier,
    activeColor: Color = RadioColors.CyanAccent,
    inactiveColor: Color = MaterialTheme.colorScheme.outline
) {
    val clamped = level.coerceIn(0, 4)
    Canvas(modifier = modifier.size(width = 22.dp, height = 16.dp)) {
        val barWidth = 3.6.dp.toPx()
        val gap = (size.width - barWidth * 4) / 3f
        for (i in 0 until 4) {
            val heightRatio = (i + 1) / 4f
            val h = size.height * (0.3f + 0.7f * heightRatio)
            drawRoundRect(
                color = if (i < clamped) activeColor else inactiveColor,
                topLeft = Offset(i * (barWidth + gap), size.height - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

@Composable
fun OfflineBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = RadioColors.EmeraldLive.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        border = androidx.compose.foundation.BorderStroke(1.dp, RadioColors.EmeraldLive.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiOff,
                contentDescription = null,
                tint = RadioColors.EmeraldLive,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "NO INTERNET REQUIRED",
                style = MaterialTheme.typography.labelMedium,
                color = RadioColors.EmeraldLive,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun BatteryBadge(percent: Int, isCharging: Boolean, isLow: Boolean, modifier: Modifier = Modifier) {
    val tint = when {
        isCharging -> RadioColors.EmeraldLive
        isLow -> RadioColors.CrimsonTransmit
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = when {
                isCharging -> Icons.Rounded.BatteryChargingFull
                percent > 60 -> Icons.Rounded.BatteryFull
                else -> Icons.Rounded.BatteryStd
            },
            contentDescription = "Battery",
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelMedium,
            color = tint
        )
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 9.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}
