package com.example.auracoreapp.ui.viewmodel

import com.example.auracoreapp.data.model.VaultRecord
import com.example.auracoreapp.data.model.VaultRecordListResponse
import com.example.auracoreapp.data.model.VaultRecordUpdate
import com.example.auracoreapp.data.model.VaultRecordVersion
import com.example.auracoreapp.data.model.VaultSearchItem
import com.example.auracoreapp.data.model.VaultSearchRequest
import com.example.auracoreapp.data.model.VaultSearchResponse
import com.example.auracoreapp.data.repository.BrainRepository
import com.example.auracoreapp.testutil.FakeAuraApiService
import com.example.auracoreapp.testutil.FakeTokenManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadVaultData_populatesRecordsList() = runTest {
        val fakeApiService = FakeAuraApiService()
        fakeApiService.vaultRecords.add(VaultRecord(id = "rec-1", title = "Diary Entry", sourceApp = "diary"))
        fakeApiService.vaultRecords.add(VaultRecord(id = "rec-2", title = "Study Note", sourceApp = "study"))

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val viewModel = VaultViewModel(repository)

        advanceUntilIdle()

        assertEquals(2, viewModel.records.value.size)
        assertEquals("Diary Entry", viewModel.records.value[0].title)
    }

    @Test
    fun searchVault_updatesRecordsFromSearchResults() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun searchVaultRecords(request: VaultSearchRequest): Response<VaultSearchResponse> {
                return Response.success(
                    VaultSearchResponse(
                        items = listOf(
                            VaultSearchItem(
                                record = VaultRecord(id = "search-1", title = "Raigad Trip", sourceApp = "diary"),
                                score = 0.95
                            )
                        )
                    )
                )
            }
        }

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val viewModel = VaultViewModel(repository)

        viewModel.searchVault("Raigad")
        advanceUntilIdle()

        assertEquals(1, viewModel.records.value.size)
        assertEquals("Raigad Trip", viewModel.records.value[0].title)
    }

    @Test
    fun saveEditedRecord_sendsVersionAndConfirmsOriginalEdit() = runTest {
        var capturedRequest: VaultRecordUpdate? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun updateVaultRecord(
                recordId: String,
                request: VaultRecordUpdate,
                sourceApp: String?,
                clientApp: String?
            ): Response<VaultRecord> {
                capturedRequest = request
                return super.updateVaultRecord(recordId, request, sourceApp, clientApp)
            }
        }

        fakeApiService.vaultRecords.add(
            VaultRecord(id = "edit-1", title = "Old Title", content = "Old Content", version = 1, sourceApp = "aura-core")
        )

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val viewModel = VaultViewModel(repository)
        advanceUntilIdle()

        viewModel.saveEditedRecord(
            recordId = "edit-1",
            expectedVersion = 1,
            newTitle = "New Title",
            newContent = "New Content",
            sourceApp = "aura-core"
        )
        advanceUntilIdle()

        assertNotNull(capturedRequest)
        assertEquals(1, capturedRequest?.expectedVersion)
        assertEquals("New Title", capturedRequest?.title)
        assertEquals("New Content", capturedRequest?.content)
        assertTrue(capturedRequest?.confirmOriginalEdit == true)

        assertEquals("New Title", viewModel.records.value[0].title)
        assertEquals("New Content", viewModel.records.value[0].content)
    }

    @Test
    fun confirmDeleteRecord_executesSoftDeleteAndRemovesFromList() = runTest {
        var deleteConfirmed = false

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun deleteVaultRecord(
                recordId: String,
                confirm: Boolean,
                sourceApp: String?,
                clientApp: String?
            ): Response<ResponseBody> {
                deleteConfirmed = confirm
                return super.deleteVaultRecord(recordId, confirm, sourceApp, clientApp)
            }
        }

        fakeApiService.vaultRecords.add(
            VaultRecord(id = "del-1", title = "To Delete", sourceApp = "diary")
        )

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val viewModel = VaultViewModel(repository)
        advanceUntilIdle()

        assertEquals(1, viewModel.records.value.size)

        viewModel.confirmDeleteRecord(viewModel.records.value[0])
        advanceUntilIdle()

        assertTrue(deleteConfirmed)
        assertEquals(0, viewModel.records.value.size)
    }

    @Test
    fun versionConflict409_handledVisibly() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun updateVaultRecord(
                recordId: String,
                request: VaultRecordUpdate,
                sourceApp: String?,
                clientApp: String?
            ): Response<VaultRecord> {
                return Response.error(409, "Version conflict".toResponseBody("text/plain".toMediaTypeOrNull()))
            }
        }

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val result = repository.updateVaultRecord("rec-conflict", 1, "T", "C")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("409") == true)
    }

    @Test
    fun permission403_handledVisibly() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun deleteVaultRecord(
                recordId: String,
                confirm: Boolean,
                sourceApp: String?,
                clientApp: String?
            ): Response<ResponseBody> {
                return Response.error(403, "Permission denied".toResponseBody("text/plain".toMediaTypeOrNull()))
            }
        }

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val result = repository.deleteVaultRecord("rec-forbidden", "diary")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("403") == true)
    }

    @Test
    fun loadVersionsForRecord_fetchesAndSetsRecordVersions() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun getVaultRecordVersions(
                recordId: String,
                sourceApp: String?,
                clientApp: String?
            ): Response<List<VaultRecordVersion>> {
                return Response.success(
                    listOf(
                        VaultRecordVersion(version = 1, title = "Original Title"),
                        VaultRecordVersion(version = 2, title = "Updated Title")
                    )
                )
            }
        }

        val repository = BrainRepository(fakeApiService, FakeTokenManager())
        val viewModel = VaultViewModel(repository)

        val targetRecord = VaultRecord(id = "rec-100", title = "Updated Title", sourceApp = "diary")
        viewModel.loadVersionsForRecord(targetRecord)
        advanceUntilIdle()

        assertNotNull(viewModel.selectedRecordVersions.value)
        assertEquals(2, viewModel.selectedRecordVersions.value?.size)

        viewModel.clearSelectedVersions()
        assertNull(viewModel.selectedRecordVersions.value)
    }
}
