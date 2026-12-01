package com.example.auracoreapp.ui.screens

import androidx.compose.runtime.Composable
import com.example.auracoreapp.ui.viewmodel.AuthViewModel

@Composable
fun LoginScreen(
    viewModel: AuthViewModel,
    onLoginSuccess: () -> Unit
) {
    AuthScreen(viewModel = viewModel, onLoginSuccess = onLoginSuccess)
}
