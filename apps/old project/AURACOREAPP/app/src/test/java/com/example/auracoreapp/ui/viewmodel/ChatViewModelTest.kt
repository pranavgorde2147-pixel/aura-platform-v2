package com.example.auracoreapp.ui.viewmodel

import com.example.auracoreapp.data.model.BrainQueryRequest
import com.example.auracoreapp.data.model.BrainQueryResponse
import com.example.auracoreapp.data.model.BulkReplaceResult
import com.example.auracoreapp.data.model.DeleteResult
import com.example.auracoreapp.data.model.PendingBulkReplacePlan
import com.example.auracoreapp.data.model.PendingDeletePlan
import com.example.auracoreapp.data.model.ProposedWrite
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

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
    fun sendMessage_addsUserMessageAndAssistantAnswer() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Answer to: ${request.query}"
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("Where did I go yesterday?")
        advanceUntilIdle()

        val messages = chatViewModel.messages.value
        assertEquals(3, messages.size) // Welcome msg + User msg + Assistant msg
        assertEquals("Where did I go yesterday?", messages[1].content)
        assertEquals("Answer to: Where did I go yesterday?", messages[2].content)
    }

    @Test
    fun sendMessage_whenProposedWriteReturned_setsPendingWrite() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "I would like to save this note.",
                        proposedWrite = ProposedWrite(
                            operation = "create_record",
                            targetApp = "diary",
                            title = "DBMS Exam Note",
                            content = "DBMS exam is on Monday"
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("Save a diary note about my DBMS exam")
        advanceUntilIdle()

        val pendingWrite = chatViewModel.pendingProposedWrite.value
        assertNotNull(pendingWrite)
        assertEquals("diary", pendingWrite?.targetApp)
        assertEquals("DBMS Exam Note", pendingWrite?.title)
    }

    @Test
    fun confirmPendingWrite_executesConfirmedWriteAndClearsPending() = runTest {
        var lastConfirmToolWrites: Boolean? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                lastConfirmToolWrites = request.confirmToolWrites
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Successfully persisted to diary.",
                        proposedWrite = if (request.confirmToolWrites) null else ProposedWrite(
                            operation = "create_record",
                            targetApp = "diary",
                            title = "DBMS Exam Note",
                            content = "DBMS exam is on Monday"
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        // Simulate initial query that returns a proposed write
        chatViewModel.sendMessage("Save a diary note")
        advanceUntilIdle()

        assertNotNull(chatViewModel.pendingProposedWrite.value)

        // Confirm pending write
        chatViewModel.confirmPendingWrite()
        advanceUntilIdle()

        assertNull(chatViewModel.pendingProposedWrite.value)
        assertEquals(true, lastConfirmToolWrites)
    }

    @Test
    fun cancelPendingWrite_clearsPendingWriteAndAddsCanceledMessage() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Proposed write generated.",
                        proposedWrite = ProposedWrite(
                            operation = "create_record",
                            targetApp = "study",
                            title = "Chapter 2"
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("Propose write")
        advanceUntilIdle()

        chatViewModel.cancelPendingWrite()

        assertNull(chatViewModel.pendingProposedWrite.value)
        val messages = chatViewModel.messages.value
        assertTrue(messages.last().content.contains("canceled"))
    }

    @Test
    fun ordinaryChat_doesNotEnableManageVaultByDefault() = runTest {
        var capturedManageVault: Boolean? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedManageVault = request.manageVault
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Normal response"
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager() // wholeVaultEnabled is false by default
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("Ordinary question")
        advanceUntilIdle()

        assertFalse(capturedManageVault == true)
        assertEquals(false, capturedManageVault)
    }

    @Test
    fun harnessQuery_sendsExactPrefixAndEnablesManageVault() = runTest {
        var capturedQuery: String? = null
        var capturedSourceApp: String? = null
        var capturedManageVault: Boolean? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedQuery = request.query
                capturedSourceApp = request.sourceApp
                capturedManageVault = request.manageVault
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Harness task initialized"
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager() // wholeVaultEnabled is false by default
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        val harnessPrompt = "harness: Prepare a deletion plan for all records in my Health app vault (apps/health)"
        chatViewModel.sendMessage(harnessPrompt)
        advanceUntilIdle()

        assertEquals(harnessPrompt, capturedQuery)
        assertEquals("aura-core", capturedSourceApp)
        assertEquals(true, capturedManageVault)
    }

    @Test
    fun sendMessage_whenPendingDeletePlanReturned_displaysPlanWithoutDeleting() = runTest {
        var capturedDeleteApprovalId: String? = "sentinel"

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedDeleteApprovalId = request.deleteApprovalId
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "I prepared a deletion plan for your Health records.",
                        pendingDeletePlans = listOf(
                            PendingDeletePlan(
                                planId = "plan-del-123",
                                namespace = "health",
                                recordCount = 5,
                                expiresAt = "5 minutes"
                            )
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("Delete all my health records")
        advanceUntilIdle()

        val plan = chatViewModel.pendingDeletePlan.value
        assertNotNull(plan)
        assertEquals("plan-del-123", plan?.planId)
        assertEquals("health", plan?.namespace)
        assertEquals(5, plan?.recordCount)
        assertNull(capturedDeleteApprovalId) // No approval ID was sent on initial plan request!
    }

    @Test
    fun confirmPendingDeletePlan_sendsDeleteApprovalIdExactlyOnce() = runTest {
        var capturedDeleteApprovalId: String? = null
        var capturedDeleteCancelId: String? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedDeleteApprovalId = request.deleteApprovalId
                capturedDeleteCancelId = request.deletePlanCancelId
                return if (request.deleteApprovalId == "plan-del-123") {
                    Response.success(
                        BrainQueryResponse(
                            requestId = request.requestId,
                            answer = "Successfully deleted 5 records.",
                            deleteResult = DeleteResult(
                                ok = true,
                                deletedCount = 5,
                                planId = "plan-del-123"
                            )
                        )
                    )
                } else {
                    Response.success(
                        BrainQueryResponse(
                            requestId = request.requestId,
                            answer = "Plan created.",
                            pendingDeletePlans = listOf(
                                PendingDeletePlan(
                                    planId = "plan-del-123",
                                    namespace = "health",
                                    recordCount = 5
                                )
                            )
                        )
                    )
                }
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)
        val vaultViewModel = VaultViewModel(brainRepository)

        chatViewModel.sendMessage("Delete health records")
        advanceUntilIdle()

        val plan = chatViewModel.pendingDeletePlan.value
        assertNotNull(plan)

        chatViewModel.confirmPendingDeletePlan(plan!!, vaultViewModel)
        advanceUntilIdle()

        assertNull(chatViewModel.pendingDeletePlan.value)
        assertEquals("plan-del-123", capturedDeleteApprovalId)
        assertNull(capturedDeleteCancelId)
        assertTrue(chatViewModel.messages.value.last().content.contains("deleted 5 records"))
    }

    @Test
    fun cancelPendingDeletePlan_sendsCancelFieldAndNeverApproves() = runTest {
        var capturedDeleteApprovalId: String? = "sentinel"
        var capturedDeletePlanCancelId: String? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedDeleteApprovalId = request.deleteApprovalId
                capturedDeletePlanCancelId = request.deletePlanCancelId
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Plan canceled."
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        val plan = PendingDeletePlan(
            planId = "plan-cancel-999",
            namespace = "diary",
            recordCount = 2
        )

        chatViewModel.cancelPendingDeletePlan(plan)
        advanceUntilIdle()

        assertNull(chatViewModel.pendingDeletePlan.value)
        assertEquals("plan-cancel-999", capturedDeletePlanCancelId)
        assertNull(capturedDeleteApprovalId) // Never sent approval ID!
    }

    @Test
    fun confirmPendingDeletePlan_whenFailedOrExpired_displaysErrorAndNoSuccessClaim() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Plan rejection",
                        deleteResult = DeleteResult(
                            ok = false,
                            deletedCount = 0,
                            error = "plan_expired",
                            message = "Plan has expired after 5 minutes"
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        val plan = PendingDeletePlan(planId = "expired-plan-1", namespace = "study", recordCount = 3)

        chatViewModel.confirmPendingDeletePlan(plan)
        advanceUntilIdle()

        assertNull(chatViewModel.pendingDeletePlan.value)
        val lastMsg = chatViewModel.messages.value.last()
        assertTrue(lastMsg.isError)
        assertTrue(lastMsg.content.contains("plan_expired") || lastMsg.content.contains("rejected/failed"))
        assertFalse(lastMsg.content.contains("Successfully deleted"))
    }

    @Test
    fun sendMessage_whenNoPlanReturned_makesNoSuccessClaimAndSetsNoPendingPlan() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "I searched your vault."
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("What files are in my health folder?")
        advanceUntilIdle()

        assertNull(chatViewModel.pendingDeletePlan.value)
        val lastMsg = chatViewModel.messages.value.last()
        assertEquals("I searched your vault.", lastMsg.content)
        assertFalse(lastMsg.content.contains("deletion"))
    }

    @Test
    fun sendMessage_whenPendingBulkReplacePlanReturned_setsPendingBulkReplacePlan() = runTest {
        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Prepared bulk replace plan.",
                        pendingBulkReplacePlans = listOf(
                            PendingBulkReplacePlan(
                                planId = "bulk-plan-1",
                                searchText = "R",
                                replaceText = "Z",
                                matchCount = 12,
                                affectedRecordCount = 5,
                                namespaces = listOf("health", "diary"),
                                sampleTitles = listOf("Health Log 1", "Diary Entry 2")
                            )
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        chatViewModel.sendMessage("harness: Review my entire vault and replace \"R\" with \"Z\"")
        advanceUntilIdle()

        val plan = chatViewModel.pendingBulkReplacePlan.value
        assertNotNull(plan)
        assertEquals("bulk-plan-1", plan?.planId)
        assertEquals("R", plan?.searchText)
        assertEquals("Z", plan?.replaceText)
        assertEquals(5, plan?.effectiveRecordCount())
        assertEquals(12, plan?.effectiveOccurrenceCount())
    }

    @Test
    fun confirmPendingBulkReplacePlan_sendsBulkReplaceApprovalIdAndRefetchesVault() = runTest {
        var capturedBulkApprovalId: String? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedBulkApprovalId = request.bulkReplaceApprovalId
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Bulk replacement completed.",
                        bulkReplaceResult = BulkReplaceResult(
                            ok = true,
                            recordCount = 5,
                            occurrenceCount = 12,
                            planId = "bulk-plan-1"
                        )
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)
        val vaultViewModel = VaultViewModel(brainRepository)

        val plan = PendingBulkReplacePlan(
            planId = "bulk-plan-1",
            searchText = "R",
            replaceText = "Z",
            matchCount = 12,
            affectedRecordCount = 5
        )

        chatViewModel.confirmPendingBulkReplacePlan(plan, vaultViewModel)
        advanceUntilIdle()

        assertNull(chatViewModel.pendingBulkReplacePlan.value)
        assertEquals("bulk-plan-1", capturedBulkApprovalId)
        val lastContent = chatViewModel.messages.value.last().content
        assertTrue(lastContent.contains("replace") || lastContent.contains("replaced"))
    }

    @Test
    fun cancelPendingBulkReplacePlan_sendsBulkReplaceCancelIdAndClearsPendingPlan() = runTest {
        var capturedBulkCancelId: String? = null

        val fakeApiService = object : FakeAuraApiService() {
            override suspend fun queryBrain(request: BrainQueryRequest): Response<BrainQueryResponse> {
                capturedBulkCancelId = request.bulkReplaceCancelId
                return Response.success(
                    BrainQueryResponse(
                        requestId = request.requestId,
                        answer = "Bulk replace canceled."
                    )
                )
            }
        }

        val tokenManager = FakeTokenManager()
        val brainRepository = BrainRepository(fakeApiService, tokenManager)
        val chatViewModel = ChatViewModel(brainRepository)

        val plan = PendingBulkReplacePlan(
            planId = "bulk-cancel-2",
            searchText = "A",
            replaceText = "B"
        )

        chatViewModel.cancelPendingBulkReplacePlan(plan)
        advanceUntilIdle()

        assertNull(chatViewModel.pendingBulkReplacePlan.value)
        assertEquals("bulk-cancel-2", capturedBulkCancelId)
    }
}
