package com.processout.sdk.api.service

import com.processout.sdk.api.model.request.POAssignCustomerTokenRequest
import com.processout.sdk.api.model.response.CustomerAction
import com.processout.sdk.api.model.response.CustomerAction.Type.FINGERPRINT
import com.processout.sdk.api.model.response.CustomerAction.Type.REDIRECT
import com.processout.sdk.api.model.response.CustomerTokenResponse
import com.processout.sdk.api.model.response.POCustomerToken
import com.processout.sdk.core.POFailure
import com.processout.sdk.core.ProcessOutResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultCustomerTokensServiceTests {

    private val token = customerToken()
    private val repository = FakeCustomerTokensRepository { request -> respond(request, second = verified()) }
    private val customerActionsService = FakeCustomerActionsService()
    private val threeDSService = Fake3DSService()

    // Web authentication cancellation

    @Test
    fun assign_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val result = assign()
        assertEquals(ProcessOutResult.Success(token), result)
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun assign_whenWebChallengeIsCancelledAfterFingerprint_doesNotSendFingerprintAgain() = runBlocking {
        repository.assignCustomerToken = { request ->
            when (request.source) {
                "card_test" -> action(FINGERPRINT)
                "gway_req_fingerprint" -> action(REDIRECT)
                else -> verified()
            }
        }
        customerActionsService.handle = { action ->
            if (action.type() == FINGERPRINT) ProcessOutResult.Success("gway_req_fingerprint") else cancellation
        }
        assign()
        assertEquals(listOf("card_test", "gway_req_fingerprint", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun assign_whenBackendRequiresActionAfterCancellation_failsWithCancellation() = runBlocking {
        listOf(REDIRECT, FINGERPRINT).forEach { nextActionType ->
            repository.requests.clear()
            repository.assignCustomerToken = { request -> respond(request, second = action(nextActionType)) }
            assertCancelled(assign())
            assertEquals(2, repository.requests.size)
        }
    }

    @Test
    fun assign_whenBackendReturnsNoTokenAfterCancellation_failsWithCancellation() = runBlocking {
        repository.assignCustomerToken = { request ->
            respond(request, second = ProcessOutResult.Success(CustomerTokenResponse(token = null, customerAction = null)))
        }
        assertCancelled(assign())
        assertEquals(2, repository.requests.size)
    }

    @Test
    fun assign_whenCheckAfterCancellationFails_failsWithCancellation() = runBlocking {
        repository.assignCustomerToken = { request ->
            respond(request, second = ProcessOutResult.Failure(code = POFailure.Code.Generic()))
        }
        assertCancelled(assign())
        assertEquals(2, repository.requests.size)
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun assign_whenFailureIsNotRecoverable_doesNotCheckBackend() = runBlocking {
        customerActionsService.canRecover = { _, _ -> false }
        assertCancelled(assign())
        assertEquals(1, repository.requests.size)
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun assign_whenGatewaySourceIsCancelled_doesNotSendGatewaySourceAgain() = runBlocking {
        assign(source = "gway_conf_test")
        assertEquals(listOf("gway_conf_test", ""), repository.requests.map { it.source })
    }

    // Other variants

    @Test
    fun assignCustomerTokenWithCallback_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val result = CompletableDeferred<ProcessOutResult<POCustomerToken>>()
        sut().assignCustomerToken(request(), threeDSService) { result.complete(it) }
        assertEquals(ProcessOutResult.Success(token), result.await())
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun assignCustomerTokenWithFlow_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val sut = sut()
        val result = async(start = CoroutineStart.UNDISPATCHED) { sut.assignCustomerTokenResult.first() }
        sut.assignCustomerToken(request(), threeDSService)
        assertEquals(ProcessOutResult.Success(token), result.await())
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    // Helpers

    private fun CoroutineScope.sut() = DefaultCustomerTokensService(
        scope = this,
        repository = repository,
        customerActionsService = customerActionsService
    )

    private suspend fun CoroutineScope.assign(source: String = "card_test") =
        sut().assign(request(source), threeDSService)

    private fun request(source: String = "card_test") =
        POAssignCustomerTokenRequest(customerId = "cust_test", tokenId = "tok_test", source = source)

    private fun respond(
        request: POAssignCustomerTokenRequest,
        second: ProcessOutResult<CustomerTokenResponse>
    ) = if (request.source.isEmpty()) second else action(REDIRECT)

    private fun action(type: CustomerAction.Type) = ProcessOutResult.Success(
        CustomerTokenResponse(token = null, customerAction = customerAction(type))
    )

    private fun verified() = ProcessOutResult.Success(
        CustomerTokenResponse(token = token, customerAction = null)
    )

    private fun assertCancelled(result: ProcessOutResult<*>) {
        assertEquals(POFailure.Code.Cancelled, (result as ProcessOutResult.Failure).code)
    }
}
