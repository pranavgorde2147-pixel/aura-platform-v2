package com.example.dailydairyaura

import com.example.dailydairyaura.data.local.DiaryEntryDao
import com.example.dailydairyaura.data.local.UserPreferences
import com.example.dailydairyaura.data.models.DiaryEntry
import com.example.dailydairyaura.data.models.DiaryIngestRequest
import com.example.dailydairyaura.data.models.DiaryIngestResponse
import com.example.dailydairyaura.data.models.SyncState
import com.example.dailydairyaura.data.remote.AuraApiService
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class DiaryRepositoryTest {

    private lateinit var mockDao: FakeDiaryEntryDao
    private lateinit var mockApi: FakeAuraApiService
    private lateinit var repository: DiaryRepository

    @Before
    fun setUp() {
        mockDao = FakeDiaryEntryDao()
        mockApi = FakeAuraApiService()
        val context = org.junit.Assert::class.java.classLoader?.let { DummyContext() } ?: DummyContext()
        repository = DiaryRepository(mockDao, mockApi, UserPreferences(context))
    }

    @Test
    fun saveEntry_createsLocalEntryAndSyncsWithAcceptedResponse() = runBlocking {
        mockApi.shouldSucceed = true
        val entry = DiaryEntry(
            title = "Morning Thought",
            body = "Today is peaceful.",
            date = "2026-10-24",
            time = "09:00 AM",
            externalId = "test-ext-101"
        )

        val result = repository.saveEntry(entry)
        assertTrue(result.isSuccess)
        val saved = result.getOrNull()
        assertNotNull(saved)
        assertEquals(SyncState.SYNCED, saved?.syncState)
        assertEquals("rec-12345", saved?.recordId)
        assertEquals(1, mockDao.storedEntries.size)
    }

    @Test
    fun saveEntry_remainsPendingOnServer503ErrorWithoutLosingLocalData() = runBlocking {
        mockApi.shouldSucceed = false
        val entry = DiaryEntry(
            title = "Offline Reflection",
            body = "Drafting while offline.",
            date = "2026-10-24",
            time = "10:00 AM",
            externalId = "test-ext-102"
        )

        val result = repository.saveEntry(entry)
        assertTrue(result.isSuccess)
        val saved = result.getOrNull()
        assertNotNull(saved)
        assertEquals(SyncState.PENDING, saved?.syncState)
        assertEquals(1, mockDao.storedEntries.size)
    }

    @Test
    fun syncPendingEntries_retriesPendingItemsIdempotently() = runBlocking {
        val pendingEntry = DiaryEntry(
            title = "Pending Entry",
            body = "Awaiting network.",
            date = "2026-10-24",
            time = "11:00 AM",
            externalId = "test-ext-103",
            syncState = SyncState.PENDING
        )
        mockDao.insertEntry(pendingEntry)
        mockApi.shouldSucceed = true

        val syncedCount = repository.syncPendingEntries()
        assertEquals(1, syncedCount)
        assertEquals(SyncState.SYNCED, mockDao.storedEntries[0].syncState)
    }
}

class DummyContext : android.content.ContextWrapper(null) {
    override fun getApplicationContext(): android.content.Context = this
}

class FakeDiaryEntryDao : DiaryEntryDao {
    val storedEntries = mutableListOf<DiaryEntry>()

    override fun getAllEntriesFlow(): Flow<List<DiaryEntry>> = flowOf(storedEntries)
    override fun getEntriesByDateFlow(date: String): Flow<List<DiaryEntry>> = flowOf(storedEntries.filter { it.date == date })
    override fun getEntriesByDate(date: String): List<DiaryEntry> = storedEntries.filter { it.date == date }
    override fun getEntryById(id: String): DiaryEntry? = storedEntries.find { it.id == id }
    override fun getEntryByExternalId(externalId: String): DiaryEntry? = storedEntries.find { it.externalId == externalId }
    override fun getEntriesBySyncState(syncState: SyncState): List<DiaryEntry> = storedEntries.filter { it.syncState == syncState }
    override fun searchEntries(query: String): Flow<List<DiaryEntry>> = flowOf(storedEntries.filter { it.title.contains(query) || it.body.contains(query) })

    override fun insertEntry(entry: DiaryEntry) {
        storedEntries.removeAll { it.id == entry.id }
        storedEntries.add(entry)
    }

    override fun updateEntry(entry: DiaryEntry) {
        val idx = storedEntries.indexOfFirst { it.id == entry.id }
        if (idx != -1) {
            storedEntries[idx] = entry
        } else {
            storedEntries.add(entry)
        }
    }

    override fun deleteEntry(entry: DiaryEntry) {
        storedEntries.removeAll { it.id == entry.id }
    }

    override fun deleteEntryById(id: String) {
        storedEntries.removeAll { it.id == id }
    }
}

class FakeAuraApiService : AuraApiService {
    var shouldSucceed = true

    override suspend fun loginWithEmail(request: com.example.dailydairyaura.data.models.AuthLoginRequest): Response<com.example.dailydairyaura.data.models.AuthLoginResponse> {
        return Response.success(com.example.dailydairyaura.data.models.AuthLoginResponse("bearer-token-123", "bearer-token-123", "bearer"))
    }

    override suspend fun autoConnectApp(request: com.example.dailydairyaura.data.models.AppConnectRequest): Response<com.example.dailydairyaura.data.models.AppConnectResponse> {
        return Response.success(com.example.dailydairyaura.data.models.AppConnectResponse("id", "diary", "connected", listOf("brain:read")))
    }

    override suspend fun ingestHourlyChunks(request: com.example.dailydairyaura.data.models.HourlyChunkIngestRequest): Response<Map<String, Any>> {
        return Response.success(mapOf("ok" to true))
    }

    override suspend fun createManualRecord(request: com.example.dailydairyaura.data.models.ManualRecordEntryRequest): Response<Map<String, Any>> {
        return Response.success(mapOf("ok" to true))
    }

    override suspend fun getAppRecords(appId: String): Response<Map<String, Any>> {
        return Response.success(mapOf("ok" to true, "records" to emptyList<Any>()))
    }

    override suspend fun ingestDiaryEntry(request: DiaryIngestRequest): Response<DiaryIngestResponse> {
        return if (shouldSucceed) {
            Response.success(
                DiaryIngestResponse(
                    accepted = true,
                    sourceApp = "diary",
                    eventType = "diary.entry",
                    recordId = "rec-12345"
                )
            )
        } else {
            Response.error(503, "Service Unavailable".toResponseBody())
        }
    }

    override suspend fun getVaultRecords(sourceApp: String, limit: Int, offset: Int): Response<com.example.dailydairyaura.data.models.VaultRecordListResponse> {
        return Response.success(com.example.dailydairyaura.data.models.VaultRecordListResponse())
    }

    override suspend fun getVaultRecord(recordId: String, sourceApp: String): Response<com.example.dailydairyaura.data.models.VaultRecordDto> {
        return Response.success(com.example.dailydairyaura.data.models.VaultRecordDto(recordId, "Title", "Summary", "Content", "diary", "diary", "2026-10-24", "2026-10-24", 1))
    }

    override suspend fun updateVaultRecord(recordId: String, request: com.example.dailydairyaura.data.models.VaultRecordUpdateRequest): Response<com.example.dailydairyaura.data.models.VaultRecordDto> {
        return Response.success(com.example.dailydairyaura.data.models.VaultRecordDto(recordId, request.title, request.summary, request.content, "diary", "diary", "2026-10-24", "2026-10-24", request.expectedVersion + 1))
    }

    override suspend fun deleteVaultRecord(recordId: String, sourceApp: String, confirm: Boolean): Response<Map<String, Any>> {
        return Response.success(mapOf("deleted" to true, "record_id" to recordId))
    }

    override suspend fun queryBrain(request: com.example.dailydairyaura.data.models.BrainQueryRequest): Response<com.example.dailydairyaura.data.models.BrainQueryResponse> {
        return Response.success(com.example.dailydairyaura.data.models.BrainQueryResponse("Brain answer"))
    }

    override suspend fun searchVault(request: com.example.dailydairyaura.data.models.VaultSearchRequest): Response<com.example.dailydairyaura.data.models.VaultSearchResponse> {
        return Response.success(com.example.dailydairyaura.data.models.VaultSearchResponse())
    }

    override suspend fun uploadObject(file: okhttp3.MultipartBody.Part, sourceApp: okhttp3.RequestBody): Response<com.example.dailydairyaura.data.models.ObjectUploadResponse> {
        return Response.success(com.example.dailydairyaura.data.models.ObjectUploadResponse("obj-1", "key-1", "file.m4a", "transcript text", "completed"))
    }
}
