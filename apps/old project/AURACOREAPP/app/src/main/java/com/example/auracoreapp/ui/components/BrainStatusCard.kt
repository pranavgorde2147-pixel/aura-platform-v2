package com.example.auracoreapp.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.auracoreapp.data.model.BrainStatusResponse
import com.example.auracoreapp.ui.theme.ChatGptBorder
import com.example.auracoreapp.ui.theme.ChatGptSurface
import com.example.auracoreapp.ui.theme.EmeraldGreen
import com.example.auracoreapp.ui.theme.SoftViolet
import com.example.auracoreapp.ui.theme.StatusErrorRed
import com.example.auracoreapp.ui.theme.StatusInitializingBlue
import com.example.auracoreapp.ui.theme.StatusReadyGreen
import com.example.auracoreapp.ui.theme.StatusWarningOrange
import com.example.auracoreapp.ui.theme.TextMuted
import com.example.auracoreapp.ui.theme.TextSecondary

@Composable
fun BrainStatusCard(
    brainStatus: BrainStatusResponse?,
    isLoading: Boolean = false,
    onReconcileClick: () -> Unit = {},
    onCheckStatusClick: () -> Unit = {}
) {
    val provStatus = brainStatus?.provisioningStatus?.lowercase() ?: "unknown"
    val infStatus = brainStatus?.inferenceRuntimeStatus?.lowercase() ?: "unknown"

    val isProvReady = provStatus == "ready"
    val isInfReady = infStatus in listOf("ready", "active", "servable", "online")
    val isFullyReady = isProvReady && isInfReady

    val (statusColor, statusLabel) = when {
        isFullyReady -> StatusReadyGreen to "Brain & Inference Ready"
        isProvReady && !isInfReady -> StatusWarningOrange to "Provisioned (Inference $infStatus)"
        provStatus in listOf("initializing", "provisioning") -> StatusInitializingBlue to "Initializing Brain..."
        provStatus == "error" -> StatusErrorRed to "Brain Provisioning Error"
        else -> TextMuted to "Checking Brain Status..."
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .border(1.dp, ChatGptBorder, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = ChatGptSurface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = EmeraldGreen,
                        strokeWidth = 2.dp
                    )
                } else {
                    OutlinedButton(
                        onClick = onCheckStatusClick,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.height(32.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = EmeraldGreen
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Check", fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val description = when {
                isFullyReady -> "Your personal Brain is provisioned, active, and model runtime is servable."
                isProvReady && !isInfReady -> "Account Brain is provisioned on Server 1/Server 2, but inference model runtime status is '$infStatus'. Tabbing chat will attempt model spin-up."
                provStatus == "error" -> brainStatus?.provisioningError ?: "Brain provisioning encountered an issue."
                provStatus in listOf("initializing", "provisioning") -> "Provisioning context and internal LLM runtime for your account..."
                else -> "Your account Brain exists but may need reconciliation. Reconcile to re-synchronize."
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            if (!brainStatus?.runtimeLastError.isNull_blank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Runtime Error: ${brainStatus?.runtimeLastError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusErrorRed,
                    fontSize = 11.sp
                )
            }

            AnimatedVisibility(visible = !isProvReady && provStatus != "unknown") {
                Column {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onReconcileClick,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldGreen
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Reconcile Account Brain",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (!brainStatus?.lastHealthCheck.isNull_blank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Last health check: ${brainStatus?.lastHealthCheck}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                    fontSize = 10.sp
                )
            }
        }
    }
}

private fun String?.isNull_blank(): Boolean {
    return this == null || this.trim().isEmpty()
}
