package com.example.auracoreapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.auracoreapp.data.local.TokenManager
import com.example.auracoreapp.data.network.ApiClient
import com.example.auracoreapp.data.repository.AppConnectionRepository
import com.example.auracoreapp.data.repository.AuthRepository
import com.example.auracoreapp.data.repository.BrainRepository
import com.example.auracoreapp.ui.navigation.AppNavGraph
import com.example.auracoreapp.ui.theme.AuraTheme
import com.example.auracoreapp.ui.viewmodel.AppsViewModel
import com.example.auracoreapp.ui.viewmodel.AuthViewModel
import com.example.auracoreapp.ui.viewmodel.ChatViewModel
import com.example.auracoreapp.ui.viewmodel.DashboardViewModel
import com.example.auracoreapp.ui.viewmodel.ProfileSettingsViewModel
import com.example.auracoreapp.ui.viewmodel.SplashViewModel
import com.example.auracoreapp.ui.viewmodel.VaultViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val tokenManager = TokenManager(applicationContext)

        val apiService = ApiClient.createService(
            tokenManager = tokenManager,
            onUnauthorized = {
                // Global 401 callback
            }
        )

        val authRepository = AuthRepository(apiService, tokenManager)
        val brainRepository = BrainRepository(apiService, tokenManager)
        val appConnectionRepository = AppConnectionRepository(apiService)

        val viewModelFactory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return when {
                    modelClass.isAssignableFrom(SplashViewModel::class.java) ->
                        SplashViewModel(authRepository, brainRepository, appConnectionRepository) as T
                    modelClass.isAssignableFrom(AuthViewModel::class.java) ->
                        AuthViewModel(authRepository, brainRepository, appConnectionRepository) as T
                    modelClass.isAssignableFrom(DashboardViewModel::class.java) ->
                        DashboardViewModel(authRepository, brainRepository, appConnectionRepository) as T
                    modelClass.isAssignableFrom(ChatViewModel::class.java) ->
                        ChatViewModel(brainRepository) as T
                    modelClass.isAssignableFrom(VaultViewModel::class.java) ->
                        VaultViewModel(brainRepository) as T
                    modelClass.isAssignableFrom(AppsViewModel::class.java) ->
                        AppsViewModel(appConnectionRepository) as T
                    modelClass.isAssignableFrom(ProfileSettingsViewModel::class.java) ->
                        ProfileSettingsViewModel(authRepository, brainRepository) as T
                    else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }

        val splashViewModel = ViewModelProvider(this, viewModelFactory)[SplashViewModel::class.java]
        val authViewModel = ViewModelProvider(this, viewModelFactory)[AuthViewModel::class.java]
        val dashboardViewModel = ViewModelProvider(this, viewModelFactory)[DashboardViewModel::class.java]
        val chatViewModel = ViewModelProvider(this, viewModelFactory)[ChatViewModel::class.java]
        val vaultViewModel = ViewModelProvider(this, viewModelFactory)[VaultViewModel::class.java]
        val appsViewModel = ViewModelProvider(this, viewModelFactory)[AppsViewModel::class.java]
        val settingsViewModel = ViewModelProvider(this, viewModelFactory)[ProfileSettingsViewModel::class.java]

        setContent {
            AuraTheme {
                AppNavGraph(
                    splashViewModel = splashViewModel,
                    authViewModel = authViewModel,
                    dashboardViewModel = dashboardViewModel,
                    chatViewModel = chatViewModel,
                    vaultViewModel = vaultViewModel,
                    appsViewModel = appsViewModel,
                    settingsViewModel = settingsViewModel
                )
            }
        }
    }
}
