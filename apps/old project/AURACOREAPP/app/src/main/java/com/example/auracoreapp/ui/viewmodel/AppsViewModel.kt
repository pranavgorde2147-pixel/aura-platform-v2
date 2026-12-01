package com.example.auracoreapp.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auracoreapp.data.model.AppCatalogItem
import com.example.auracoreapp.data.model.AppConnection
import com.example.auracoreapp.data.repository.AppConnectionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppsViewModel(
    private val appConnectionRepository: AppConnectionRepository
) : ViewModel() {

    private val _catalogApps = MutableStateFlow<List<AppCatalogItem>>(emptyList())
    val catalogApps: StateFlow<List<AppCatalogItem>> = _catalogApps.asStateFlow()

    private val _userConnections = MutableStateFlow<List<AppConnection>>(emptyList())
    val userConnections: StateFlow<List<AppConnection>> = _userConnections.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    init {
        loadAppsData()
    }

    fun loadAppsData() {
        viewModelScope.launch {
            _isLoading.value = true

            val catalogRes = appConnectionRepository.getCatalogApps()
            if (catalogRes.isSuccess) {
                _catalogApps.value = catalogRes.getOrNull() ?: emptyList()
            }

            val connRes = appConnectionRepository.getUserConnections()
            if (connRes.isSuccess) {
                _userConnections.value = connRes.getOrNull() ?: emptyList()
            }

            _isLoading.value = false
        }
    }

    fun connectApp(slug: String) {
        viewModelScope.launch {
            _isLoading.value = true
            val catItem = _catalogApps.value.find { it.slug == slug }
            val scopes = catItem?.defaultScopes ?: emptyList()

            appConnectionRepository.connectAppBySlug(slug, scopes)
            loadAppsData()
        }
    }
}
