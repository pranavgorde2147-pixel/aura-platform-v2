package com.example.notificationhub.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.notificationhub.ui.theme.MutedRed
import com.example.notificationhub.ui.theme.RestrainedAmber
import com.example.notificationhub.ui.theme.SoftGreen

enum class ConnectionStatusState {
    CONNECTED, PENDING, DISCONNECTED
}

@Composable
fun PulsingStatusBadge(
    status: ConnectionStatusState,
    modifier: Modifier = Modifier,
    customText: String? = null
) {
    val (badgeColor, labelText) = when (status) {
        ConnectionStatusState.CONNECTED -> SoftGreen to (customText ?: "CONNECTED")
        ConnectionStatusState.PENDING -> RestrainedAmber to (customText ?: "PENDING SYNC")
        ConnectionStatusState.DISCONNECTED -> MutedRed to (customText ?: "DISCONNECTED")
    }

    val scaleAnim = remember { Animatable(0.85f) }

    LaunchedEffect(status) {
        scaleAnim.animateTo(
            targetValue = 1.15f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            )
        )
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(badgeColor.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .scale(scaleAnim.value)
                .size(8.dp)
                .clip(CircleShape)
                .background(badgeColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = labelText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = badgeColor
        )
    }
}
