package com.example.auracoreapp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.auracoreapp.ui.components.AppConnectionCard
import com.example.auracoreapp.ui.theme.CharcoalBackground
import com.example.auracoreapp.ui.theme.SoftViolet
import com.example.auracoreapp.ui.theme.TextSecondary
import com.example.auracoreapp.ui.viewmodel.AppsViewModel

@Composable
fun AppsScreen(
    viewModel: AppsViewModel
) {
    val catalogApps by viewModel.catalogApps.collectAsState()
    val userConnections by viewModel.userConnections.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CharcoalBackground)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "AURA Ecosystem Catalog",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Connect supported AURA applications to ingest data & share Brain authorization",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = SoftViolet)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 16.dp)
            ) {
                items(catalogApps) { catalogItem ->
                    val conn = userConnections.find {
                        it.effectiveSlug() == catalogItem.slug
                    }
                    AppConnectionCard(
                        catalogItem = catalogItem,
                        connection = conn,
                        onConnectClick = { viewModel.connectApp(catalogItem.slug) }
                    )
                }
            }
        }
    }
}
