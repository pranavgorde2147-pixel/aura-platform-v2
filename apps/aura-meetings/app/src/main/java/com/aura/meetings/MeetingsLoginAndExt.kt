package com.aura.meetings

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun MeetingsLoginScreen(client: MeetingsClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MeetingsColors.Bg)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(MeetingsColors.Emerald),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("AURA Meetings", color = MeetingsColors.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            "Sign in with your AURA Core account",
            color = MeetingsColors.Muted,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 24.dp)
        )

        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("Server URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = MeetingsColors.Text,
                unfocusedTextColor = MeetingsColors.Text,
                focusedBorderColor = MeetingsColors.Emerald,
                unfocusedBorderColor = MeetingsColors.Border
            )
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = MeetingsColors.Text,
                unfocusedTextColor = MeetingsColors.Text,
                focusedBorderColor = MeetingsColors.Emerald,
                unfocusedBorderColor = MeetingsColors.Border
            )
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = MeetingsColors.Text,
                unfocusedTextColor = MeetingsColors.Text,
                focusedBorderColor = MeetingsColors.Emerald,
                unfocusedBorderColor = MeetingsColors.Border
            )
        )

        if (!error.isNullOrBlank()) {
            Text(error!!, color = MeetingsColors.Coral, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        }

        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                if (loading) return@Button
                loading = true
                error = null
                client.baseUrl = serverUrl
                scope.launch {
                    runCatching {
                        val res = client.request(
                            "POST",
                            "/api/auth/login",
                            mapOf("email" to email.trim(), "password" to password)
                        )
                        val tok = res.get("token")?.asString ?: ""
                        if (tok.isBlank()) throw RuntimeException("Missing token")
                        client.token = tok
                    }.onSuccess { onSuccess() }.onFailure { error = it.message ?: "Login failed" }
                    loading = false
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MeetingsColors.Emerald)
        ) {
            if (loading) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Text("Sign In", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun ChromeExtensionScreen(client: MeetingsClient, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var statusMsg by remember { mutableStateOf<String?>(null) }

    fun shareExtensionZip() {
        runCatching {
            val outFile = File(ctx.cacheDir, "aura-meetings-extension.zip")
            ctx.assets.open("aura-meetings-extension.zip").use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "AURA Meetings Chrome Extension")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(intent, "Send or Save AURA Meetings Extension"))
            statusMsg = "Extension ZIP ready to share or save."
        }.onFailure {
            statusMsg = "Could not export extension: ${it.message}"
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(MeetingsColors.Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = MeetingsColors.Text)
            }
            Text("Chrome Extension", color = MeetingsColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        }
        HorizontalDivider(color = MeetingsColors.Border)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = MeetingsColors.Surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MeetingsColors.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Extension, null, tint = MeetingsColors.Emerald)
                        Spacer(Modifier.width(10.dp))
                        Text("AURA Meetings Agent v2.0", color = MeetingsColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Text(
                        "Add this extension to Google Chrome to automatically capture live Google Meet captions. When the meeting ends, it sends the transcript to the AURA server, which summarizes it and saves an entry right here.",
                        color = MeetingsColors.Muted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                    Button(
                        onClick = { shareExtensionZip() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MeetingsColors.Emerald)
                    ) {
                        Icon(Icons.Default.Share, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Export / Share Extension (.zip)", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Surface(
                color = MeetingsColors.Surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MeetingsColors.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Setup in Google Chrome", color = MeetingsColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("1. Unzip aura-meetings-extension.zip on your computer.", color = MeetingsColors.Text, fontSize = 13.sp)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            clipboard.setText(AnnotatedString("chrome://extensions"))
                            statusMsg = "Copied chrome://extensions"
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("2. Open chrome://extensions & enable Developer mode.", color = MeetingsColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.ContentCopy, null, tint = MeetingsColors.Emerald, modifier = Modifier.size(16.dp))
                    }
                    Text("3. Click 'Load unpacked' and select the unzipped folder.", color = MeetingsColors.Text, fontSize = 13.sp)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            clipboard.setText(AnnotatedString(client.baseUrl))
                            statusMsg = "Copied server URL: ${client.baseUrl}"
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("4. Sign in with your AURA Core account (Server: ${client.baseUrl}).", color = MeetingsColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.ContentCopy, null, tint = MeetingsColors.Emerald, modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (!statusMsg.isNullOrBlank()) {
                Text(statusMsg!!, color = MeetingsColors.Mint, fontSize = 13.sp)
            }
        }
    }
}
