package com.example.auracoreapp.testutil

import android.content.Context
import android.content.ContextWrapper
import com.example.auracoreapp.data.local.TokenManager
import com.example.auracoreapp.data.model.AppCatalogItem
import com.example.auracoreapp.data.model.AppConnection
import com.example.auracoreapp.data.model.AppConnectionRequest
import com.example.auracoreapp.data.model.AppPatchRequest
import com.example.auracoreapp.data.model.AppScope
import com.example.auracoreapp.data.model.BrainQueryRequest
import com.example.auracoreapp.data.model.BrainQueryResponse
import com.example.auracoreapp.data.model.BrainReconcileResponse
import com.example.auracoreapp.data.model.BrainStatusResponse
import com.example.auracoreapp.data.model.FileDeleteResponse
import com.example.auracoreapp.data.model.FileListResponse
import com.example.auracoreapp.data.model.LoginRequest
import com.example.auracoreapp.data.model.LoginResponse
import com.example.auracoreapp.data.model.RegisterRequest
import com.example.auracoreapp.data.model.StoredFileItem
import com.example.auracoreapp.data.model.TokenRefreshRequest
import com.example.auracoreapp.data.model.User
import com.example.auracoreapp.data.model.VaultRecord
import com.example.auracoreapp.data.model.VaultRecordCreate
import com.example.auracoreapp.data.model.VaultRecordListResponse
import com.example.auracoreapp.data.model.VaultRecordUpdate
import com.example.auracoreapp.data.model.VaultRecordVersion
import com.example.auracoreapp.data.model.VaultSearchRequest
import com.example.auracoreapp.data.model.VaultSearchResponse
import com.example.auracoreapp.data.network.AuraApiService
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response

private class DummyContext : ContextWrapper(null) {
    override fun getSharedPreferences(name: String?, mode: Int) = null
}

open class FakeTokenManager : TokenManager(DummyContext()) {

    private var accessToken: String? = "fake-access-token"
    private var refreshToken: String? = "fake-refresh-token"
    private var currentUser: User? = User(id = "usr-fake", email = "test@aura.local", fullName = "Test User")
    private var wholeVaultEnabled: Boolean = false

    override fun getAccessToken(): String? = accessToken

    override fun getRefreshToken(): String? = refreshToken

    override fun getUser(): User? = currentUser

    override fun isLoggedIn(): Boolean = !accessToken.isNullOrBlank()

    override fun saveAuthTokens(accessToken: String, refreshToken: String?, user: User?) {
        this.accessToken = accessToken
        this.refreshToken = refreshToken
        if (user != null) {
            this.currentUser = user
        }
    }

    override fun clear() {
        accessToken = null
        refreshToken = null
        currentUser = null
    }

    override fun isWholeVaultManagementEnabled(): Boolean = wholeVaultEnabled

    override fun setWholeVaultManagementEnabled(enabled: Boolean) {
        this.wholeVaultEnabled = enabled
    }
}

open class FakeAuraApiService : AuraApiService {

    val vaultRecords = mutableListOf<VaultRecord>()

    override suspend fun registerUser(request: RegisterRequest): Response<LoginResponse> {
        return Response.success(
            LoginResponse(
                accessToken = "test-token",
                user = User(id = "usr-new", email = request.email, fullName = request.fullName)
            )
        )
    }

    override suspend fun login(request: LoginRequest): Response<LoginResponse> {
        return Response.error(404, "Not implemented".toResponseBody("text/plain".toMediaTypeOrNull()))
    }

    override suspend fun refreshToken(request: TokenRefreshRequest): Response<LoginResponse> {
        return Response.error(404, "Not implemented".toResponseBody("text/plain".toMediaTypeOrNull()))
    }

    override suspend fun getMe(): Response<kotlinx.serialization.json.JsonElement> {
        val userJson = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive("usr-me"))
            put("email", kotlinx.serialization.json.JsonPrimitive("test@aura.local"))
            put("full_name", kotlinx.serialization.json.JsonPrimitive("Test User"))
        }
        return Response.success(userJson)
    }

    override suspend fun getCatalogApps(): Response<List<AppCatalogItem>> {
        return Response.success(emptyList())
    }

    override suspend fun getAppBySlug(appSlug: String): Response<AppCatalogItem> {
        return Response.error(404, "Not found".toResponseBody("text/plain".toMediaTypeOrNull()))
    }

    override suspend fun getAppConnections(): Response<List<AppConnection>> {
        return Response.success(emptyList())
    }

    override suspend fun connectApp(request: AppConnectionRequest): Response<AppConnection> {
        return Response.success(
            AppConnection(
                id = "conn-fake",
                appSlug = request.moduleSlug,
                isActive = true,
                grantedScopes = request.permissions ?: listOf(AppScope("identity", "read"), AppScope("brain", "read"))
            )
        )
    }

    override suspend fun patchAppConnection(
        connectionId: String,
        request: AppPatchRequest
    ): Response<AppConnection> {
        return Response.success(
            AppConnection(
                id = connectionId,
                appSlug = "aura-core",
                isActive = request.isActive ?: true,
                grantedScopes = request.permissions ?: emptyList()
            )
        )
    }

    override suspend fun getBrainStatus(): Response<BrainStatusResponse> {
        return Response.success(
            BrainStatusResponse(
                brainId = "brain-fake",
                provisioningStatus = "ready",
                inferenceRuntimeStatus = "ready"
            )
        )
    }

    override suspend fun reconcileBrain(): Response<BrainReconcileResponse> {
        return Response.success(
            BrainReconcileResponse(
                brainId = "brain-fake",
                provisioningStatus = "ready"
            )
        )
    }

    override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
        return Response.success(
            BrainQueryResponse(
                requestId = request.requestId,
                answer = "Echo answer for query: ${request.query}"
            )
        )
    }

    override suspend fun getVaultRecords(
        sourceApp: String?,
        clientApp: String?,
        limit: Int,
        offset: Int
    ): Response<VaultRecordListResponse> {
        val filtered = if (!sourceApp.isNull_blank()) {
            vaultRecords.filter {
                it.sourceApp?.equals(sourceApp, ignoreCase = true) == true ||
                        (it.namespace != null && it.namespace.contains(sourceApp!!, ignoreCase = true))
            }
        } else vaultRecords.toList()
        return Response.success(VaultRecordListResponse(items = filtered))
    }

    override suspend fun getVaultRecordById(
        recordId: String,
        sourceApp: String?,
        clientApp: String?
    ): Response<VaultRecord> {
        val found = vaultRecords.find { it.effectiveId() == recordId }
        return if (found != null) Response.success(found) else Response.error(404, "Not found".toResponseBody("text/plain".toMediaTypeOrNull()))
    }

    override suspend fun getVaultRecordVersions(
        recordId: String,
        sourceApp: String?,
        clientApp: String?
    ): Response<List<VaultRecordVersion>> {
        return Response.success(emptyList())
    }

    override suspend fun createVaultRecord(request: VaultRecordCreate): Response<VaultRecord> {
        val newRec = VaultRecord(
            id = "rec-" + System.currentTimeMillis(),
            title = request.title,
            content = request.content,
            sourceApp = request.sourceApp ?: "aura-core"
        )
        vaultRecords.add(newRec)
        return Response.success(newRec)
    }

    override suspend fun updateVaultRecord(
        recordId: String,
        request: VaultRecordUpdate,
        sourceApp: String?,
        clientApp: String?
    ): Response<VaultRecord> {
        val index = vaultRecords.indexOfFirst { it.effectiveId() == recordId }
        val updated = if (index >= 0) {
            val old = vaultRecords[index]
            val item = old.copy(
                title = request.title,
                content = request.content,
                summary = request.summary ?: request.content,
                version = request.expectedVersion + 1
            )
            vaultRecords[index] = item
            item
        } else {
            VaultRecord(
                id = recordId,
                title = request.title,
                content = request.content,
                summary = request.summary ?: request.content,
                version = request.expectedVersion + 1
            )
        }
        return Response.success(updated)
    }

    override suspend fun deleteVaultRecord(
        recordId: String,
        confirm: Boolean,
        sourceApp: String?,
        clientApp: String?
    ): Response<ResponseBody> {
        if (confirm) {
            vaultRecords.removeAll { it.effectiveId() == recordId }
        }
        return Response.success("deleted".toResponseBody("text/plain".toMediaTypeOrNull()))
    }

    override suspend fun searchVaultRecords(request: VaultSearchRequest): Response<VaultSearchResponse> {
        return Response.success(VaultSearchResponse(items = emptyList()))
    }

    override suspend fun uploadFile(
        file: MultipartBody.Part,
        sourceApp: MultipartBody.Part?
    ): Response<StoredFileItem> {
        return Response.success(
            StoredFileItem(
                id = "file-fake",
                filename = "doc.pdf",
                contentType = "application/pdf",
                sizeBytes = 1024
            )
        )
    }

    override suspend fun listFiles(): Response<FileListResponse> {
        return Response.success(FileListResponse(items = emptyList()))
    }

    override suspend fun downloadFile(objectId: String): Response<ResponseBody> {
        return Response.success("file bytes".toResponseBody("application/octet-stream".toMediaTypeOrNull()))
    }

    override suspend fun deleteFile(objectId: String, confirm: Boolean): Response<FileDeleteResponse> {
        return Response.success(FileDeleteResponse(deleted = true, objectId = objectId))
    }

    private fun String?.isNull_blank(): Boolean {
        return this == null || this.trim().isEmpty()
    }
}
