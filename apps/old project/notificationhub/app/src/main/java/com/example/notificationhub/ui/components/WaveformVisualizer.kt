package com.example.notificationhub.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

@Composable
fun WaveformVisualizer(
    amplitude: Float, // Normalized 0.0f .. 1.0f
    isRecording: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 16
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(barCount) { index ->
            val targetHeight = if (isRecording) {
                val factor = (index % 5 + 1) / 5f
                (12f + (amplitude * 28f * factor)).coerceIn(8f, 36f).dp
            } else 8.dp

            val heightAnim = remember { Animatable(8.dp.value) }

            LaunchedEffect(targetHeight) {
                heightAnim.animateTo(
                    targetValue = targetHeight.value,
                    animationSpec = tween(durationMillis = 100)
                )
            }

            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(heightAnim.value.dp)
                    .clip(CircleShape)
                    .background(
                        if (isRecording) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
            )
        }
    }
}
