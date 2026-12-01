package com.example.auracoreapp.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auracoreapp.data.model.AppCatalogItem
import com.example.auracoreapp.data.model.AppConnection
import com.example.auracoreapp.data.model.BrainStatusResponse
import com.example.auracoreapp.data.model.User
import com.example.auracoreapp.data.repository.AppConnectionRepository
import com.example.auracoreapp.data.repository.AuthRepository
import com.example.auracoreapp.data.repository.BrainRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DashboardViewModel(
    private val authRepository: AuthRepository,
    private val brainRepository: BrainRepository,
    private val appConnectionRepository: AppConnectionRepository
) : ViewModel() {

    private val _brainStatus = MutableStateFlow<BrainStatusResponse?>(null)
    val brainStatus: StateFlow<BrainStatusResponse?> = _brainStatus.asStateFlow()

    private val _catalogApps = MutableStateFlow<List<AppCatalogItem>>(emptyList())
    val catalogApps: StateFlow<List<AppCatalogItem>> = _catalogApps.asStateFlow()

    private val _userConnections = MutableStateFlow<List<AppConnection>>(emptyList())
    val userConnections: StateFlow<List<AppConnection>> = _userConnections.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    val currentUser: StateFlow<User?> = authRepository.currentUser

    init {
        refreshDashboardData()
    }

    fun refreshDashboardData() {
        viewModelScope.launch {
            _isLoading.value = true

            val statusResult = brainRepository.getBrainStatus()
            if (statusResult.isSuccess) {
                _brainStatus.value = statusResult.getOrNull()
            }

            val catalogResult = appConnectionRepository.getCatalogApps()
            if (catalogResult.isSuccess) {
                _catalogApps.value = catalogResult.getOrNull() ?: emptyList()
            }

            val connectionsResult = appConnectionRepository.getUserConnections()
            if (connectionsResult.isSuccess) {
                _userConnections.value = connectionsResult.getOrNull() ?: emptyList()
            }

            _isLoading.value = false
        }
    }

    fun reconcileBrain() {
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.reconcileBrain()
            refreshDashboardData()
        }
    }
}
