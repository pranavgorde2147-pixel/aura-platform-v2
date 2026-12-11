package com.aura.meetings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        trySyncSsoAuth(applicationContext, "aura_meetings_prefs")
        val sharedText = if (intent?.action == android.content.Intent.ACTION_SEND) {
            intent?.getStringExtra(android.content.Intent.EXTRA_TEXT)
        } else null
        setContent {
            val ctx = LocalContext.current
            val client = remember { MeetingsClient(ctx) }
            var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = MeetingsColors.Bg,
                    surface = MeetingsColors.Surface,
                    primary = MeetingsColors.Emerald,
                    onBackground = MeetingsColors.Text,
                    onSurface = MeetingsColors.Text
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = MeetingsColors.Bg) {
                    if (!loggedIn) {
                        MeetingsLoginScreen(client) { loggedIn = true }
                    } else {
                        MeetingsShell(client) {
                            client.token = ""
                            client.conversationId = 0L
                            loggedIn = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MeetingsShell(client: MeetingsClient, onLogout: () -> Unit) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var dest by remember { mutableStateOf(MeetingsDest.CHAT) }
    var selectedMeeting by remember { mutableStateOf<MeetingEntry?>(null) }
    var messages by remember { mutableStateOf(client.loadMessages()) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MeetingsColors.Sidebar,
                modifier = Modifier.width(280.dp)
            ) {
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(MeetingsColors.Emerald),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("AURA Meetings", color = MeetingsColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                HorizontalDivider(color = MeetingsColors.Border, modifier = Modifier.padding(vertical = 10.dp))

                NavigationDrawerItem(
                    label = { Text("New General Chat", color = MeetingsColors.Text) },
                    icon = { Icon(Icons.Default.AddComment, null, tint = MeetingsColors.Emerald) },
                    selected = false,
                    onClick = {
                        client.conversationId = 0L
                        messages = emptyList()
                        client.saveMessages(emptyList())
                        selectedMeeting = null
                        dest = MeetingsDest.CHAT
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
                )
                NavigationDrawerItem(
                    label = { Text("General Meetings Chat", color = MeetingsColors.Text) },
                    icon = { Icon(Icons.Default.ChatBubbleOutline, null, tint = MeetingsColors.Text) },
                    selected = dest == MeetingsDest.CHAT,
                    onClick = {
                        selectedMeeting = null
                        dest = MeetingsDest.CHAT
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = MeetingsColors.SurfaceAlt,
                        unselectedContainerColor = Color.Transparent
                    )
                )
                NavigationDrawerItem(
                    label = { Text("Meetings & Summaries", color = MeetingsColors.Text) },
                    icon = { Icon(Icons.Default.EventNote, null, tint = MeetingsColors.Text) },
                    selected = dest == MeetingsDest.MEETINGS,
                    onClick = {
                        selectedMeeting = null
                        dest = MeetingsDest.MEETINGS
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = MeetingsColors.SurfaceAlt,
                        unselectedContainerColor = Color.Transparent
                    )
                )
                NavigationDrawerItem(
                    label = { Text("Chrome Extension", color = MeetingsColors.Text) },
                    icon = { Icon(Icons.Default.Extension, null, tint = MeetingsColors.Emerald) },
                    selected = dest == MeetingsDest.EXTENSION,
                    onClick = {
                        selectedMeeting = null
                        dest = MeetingsDest.EXTENSION
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = MeetingsColors.SurfaceAlt,
                        unselectedContainerColor = Color.Transparent
                    )
                )

                Spacer(Modifier.weight(1f))
                NavigationDrawerItem(
                    label = { Text("AURA Pro Hub (Stream • Voice)", color = MeetingsColors.Mint) },
                    icon = { Icon(Icons.Default.AutoAwesome, null, tint = MeetingsColors.Mint) },
                    selected = dest == MeetingsDest.PRO_HUB,
                    onClick = { dest = MeetingsDest.PRO_HUB; scope.launch { drawerState.close() } },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
                )
                NavigationDrawerItem(
                    label = { Text("Notebooks & Offline OCR", color = MeetingsColors.Text) },
                    icon = { Icon(Icons.Default.Book, null, tint = MeetingsColors.Mint) },
                    selected = dest == MeetingsDest.NOTEBOOKS,
                    onClick = { dest = MeetingsDest.NOTEBOOKS; scope.launch { drawerState.close() } },
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
                )
                HorizontalDivider(color = MeetingsColors.Border)
                NavigationDrawerItem(
                    label = { Text("Sign Out", color = MeetingsColors.Coral) },
                    icon = { Icon(Icons.Default.Logout, null, tint = MeetingsColors.Coral) },
                    selected = false,
                    onClick = onLogout,
                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
        }
    ) {
        when (dest) {
            MeetingsDest.CHAT -> MeetingsChatScreen(
                client = client,
                messages = messages,
                onUpdateMessages = {
                    messages = it
                    client.saveMessages(it)
                },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenMeetings = { dest = MeetingsDest.MEETINGS },
                onOpenExtension = { dest = MeetingsDest.EXTENSION }
            )
            MeetingsDest.MEETINGS -> {
                val active = selectedMeeting
                if (active != null) {
                    MeetingDetailScreen(
                        client = client,
                        meeting = active,
                        onBack = { selectedMeeting = null }
                    )
                } else {
                    MeetingsListScreen(
                        client = client,
                        onBack = { dest = MeetingsDest.CHAT },
                        onSelectMeeting = { selectedMeeting = it },
                        onOpenExtension = { dest = MeetingsDest.EXTENSION }
                    )
                }
            }
            MeetingsDest.EXTENSION -> ChromeExtensionScreen(
                client = client,
                onBack = { dest = MeetingsDest.CHAT }
            )
            MeetingsDest.NOTEBOOKS -> AuraNotebooksScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_meetings",
                onBack = { dest = MeetingsDest.CHAT }
            )
            MeetingsDest.PRO_HUB -> AuraProHubScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_meetings",
                appLabel = "AURA Meetings",
                onBack = { dest = MeetingsDest.CHAT }
            )
        }
    }
}
