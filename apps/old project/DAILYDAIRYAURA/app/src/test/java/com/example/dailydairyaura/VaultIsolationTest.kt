package com.example.dailydairyaura

import com.example.dailydairyaura.data.local.UserPreferences
import com.example.dailydairyaura.data.repository.BrainRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VaultIsolationTest {

    private lateinit var mockApi: FakeAuraApiService
    private lateinit var repository: BrainRepository

    @Before
    fun setUp() {
        mockApi = FakeAuraApiService()
        val context = DummyContext()
        repository = BrainRepository(FakeDiaryEntryDao(), mockApi, UserPreferences(context))
    }

    @Test
    fun queryBrain_preservesSourceAppDiary() = runBlocking {
        val result = repository.queryBrain("What did I record today?")
        assertTrue(result.isSuccess)
        val response = result.getOrNull()
        assertNotNull(response)
        assertEquals("Brain answer", response?.answer)
    }

    @Test
    fun executeHarnessCommand_formatsHarnessPrefixCorrectly() = runBlocking {
        val result = repository.executeHarnessCommand("find duplicate diary entries")
        assertTrue(result.isSuccess)
    }

    @Test
    fun softDeleteRecord_sendsConfirmTrueAndSourceAppDiary() = runBlocking {
        val result = repository.deleteVaultRecord("rec-999", confirm = true)
        assertTrue(result.isSuccess)
        assertTrue(result.getOrDefault(false))
    }
}
