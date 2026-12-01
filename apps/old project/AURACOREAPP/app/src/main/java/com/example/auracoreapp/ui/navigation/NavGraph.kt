package com.example.auracoreapp.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.auracoreapp.ui.screens.LoginScreen
import com.example.auracoreapp.ui.screens.MainScreen
import com.example.auracoreapp.ui.screens.OnboardingScreen
import com.example.auracoreapp.ui.screens.SplashScreen
import com.example.auracoreapp.ui.viewmodel.AppsViewModel
import com.example.auracoreapp.ui.viewmodel.AuthViewModel
import com.example.auracoreapp.ui.viewmodel.ChatViewModel
import com.example.auracoreapp.ui.viewmodel.DashboardViewModel
import com.example.auracoreapp.ui.viewmodel.ProfileSettingsViewModel
import com.example.auracoreapp.ui.viewmodel.SplashViewModel
import com.example.auracoreapp.ui.viewmodel.VaultViewModel

object Routes {
    const val SPLASH = "splash"
    const val ONBOARDING = "onboarding"
    const val LOGIN = "login"
    const val MAIN = "main"
}

@Composable
fun AppNavGraph(
    navController: NavHostController = rememberNavController(),
    splashViewModel: SplashViewModel,
    authViewModel: AuthViewModel,
    dashboardViewModel: DashboardViewModel,
    chatViewModel: ChatViewModel,
    vaultViewModel: VaultViewModel,
    appsViewModel: AppsViewModel,
    settingsViewModel: ProfileSettingsViewModel
) {
    NavHost(
        navController = navController,
        startDestination = Routes.SPLASH
    ) {
        composable(Routes.SPLASH) {
            SplashScreen(
                viewModel = splashViewModel,
                onNavigateToMain = {
                    navController.navigate(Routes.MAIN) {
                        popUpTo(Routes.SPLASH) { inclusive = true }
                    }
                },
                onNavigateToLogin = {
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(Routes.SPLASH) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onFinish = {
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.LOGIN) {
            LoginScreen(
                viewModel = authViewModel,
                onLoginSuccess = {
                    dashboardViewModel.refreshDashboardData()
                    chatViewModel.refreshSettings()
                    navController.navigate(Routes.MAIN) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.MAIN) {
            MainScreen(
                dashboardViewModel = dashboardViewModel,
                chatViewModel = chatViewModel,
                vaultViewModel = vaultViewModel,
                appsViewModel = appsViewModel,
                settingsViewModel = settingsViewModel,
                onLogoutSuccess = {
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(Routes.MAIN) { inclusive = true }
                    }
                }
            )
        }
    }
}
