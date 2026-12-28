package com.processout.sdk.api.service

import com.processout.sdk.api.model.request.POInvoiceAuthorizationRequest
import com.processout.sdk.api.model.response.CustomerAction
import com.processout.sdk.api.model.response.CustomerAction.Type.FINGERPRINT
import com.processout.sdk.api.model.response.CustomerAction.Type.REDIRECT
import com.processout.sdk.api.model.response.InvoiceAuthorizationResponse
import com.processout.sdk.api.model.response.POInvoiceAuthorizationOutcome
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

class DefaultInvoicesServiceTests {

    private val repository = FakeInvoicesRepository { request -> respond(request, second = outcome()) }
    private val customerActionsService = FakeCustomerActionsService()
    private val threeDSService = Fake3DSService()

    // Web authentication cancellation

    @Test
    fun authorizeV2_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val result = authorizeV2()
        assertEquals(POInvoiceAuthorizationOutcome.SUCCESS, (result as ProcessOutResult.Success).value.outcome)
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun authorizeV2_whenWebChallengeIsCancelledAfterFingerprint_doesNotSendFingerprintAgain() = runBlocking {
        repository.authorizeInvoice = { request ->
            when (request.source) {
                "card_test" -> action(FINGERPRINT)
                "gway_req_fingerprint" -> action(REDIRECT)
                else -> outcome()
            }
        }
        customerActionsService.handle = { action ->
            if (action.type() == FINGERPRINT) ProcessOutResult.Success("gway_req_fingerprint") else cancellation
        }
        authorizeV2()
        assertEquals(listOf("card_test", "gway_req_fingerprint", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun authorizeV2_whenBackendRequiresActionAfterCancellation_failsWithCancellation() = runBlocking {
        listOf(REDIRECT, FINGERPRINT).forEach { nextActionType ->
            repository.requests.clear()
            repository.authorizeInvoice = { request -> respond(request, second = action(nextActionType)) }
            assertCancelled(authorizeV2())
            assertEquals(2, repository.requests.size)
        }
    }

    @Test
    fun authorizeV2_whenCheckAfterCancellationFails_failsWithCancellation() = runBlocking {
        repository.authorizeInvoice = { request ->
            respond(request, second = ProcessOutResult.Failure(code = POFailure.Code.Generic()))
        }
        assertCancelled(authorizeV2())
        assertEquals(2, repository.requests.size)
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun authorizeV2_whenFailureIsNotRecoverable_doesNotCheckBackend() = runBlocking {
        customerActionsService.canRecover = { _, _ -> false }
        assertCancelled(authorizeV2())
        assertEquals(1, repository.requests.size)
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun authorizeV2_whenGatewaySourceIsCancelled_doesNotSendGatewaySourceAgain() = runBlocking {
        authorizeV2(source = "gway_conf_test")
        assertEquals(listOf("gway_conf_test", ""), repository.requests.map { it.source })
    }

    // Other variants

    @Test
    fun authorize_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val result = sut().authorize(request(), threeDSService)
        assertEquals(ProcessOutResult.Success(Unit), result)
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun authorizeInvoiceWithCallback_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val result = CompletableDeferred<ProcessOutResult<Unit>>()
        sut().authorizeInvoice(request(), threeDSService) { result.complete(it) }
        assertEquals(ProcessOutResult.Success(Unit), result.await())
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    @Test
    fun authorizeInvoiceWithFlow_whenWebAuthenticationIsCancelledAfterCompletion_succeeds() = runBlocking {
        val sut = sut()
        val result = async(start = CoroutineStart.UNDISPATCHED) { sut.authorizeInvoiceResult.first() }
        sut.authorizeInvoice(request(), threeDSService)
        assertEquals(ProcessOutResult.Success("iv_test"), result.await())
        assertEquals(listOf("card_test", ""), repository.requests.map { it.source })
        assertEquals(1, threeDSService.cleanupCount)
    }

    // Helpers

    private fun CoroutineScope.sut() = DefaultInvoicesService(
        scope = this,
        repository = repository,
        customerActionsService = customerActionsService
    )

    private suspend fun CoroutineScope.authorizeV2(source: String = "card_test") =
        sut().authorizeV2(request(source), threeDSService)

    private fun request(source: String = "card_test") =
        POInvoiceAuthorizationRequest(invoiceId = "iv_test", source = source)

    private fun respond(
        request: POInvoiceAuthorizationRequest,
        second: ProcessOutResult<InvoiceAuthorizationResponse>
    ) = if (request.source.isEmpty()) second else action(REDIRECT)

    private fun action(type: CustomerAction.Type) = ProcessOutResult.Success(
        InvoiceAuthorizationResponse(rawOutcome = "pending", customerAction = customerAction(type), customerTokenId = null)
    )

    private fun outcome() = ProcessOutResult.Success(
        InvoiceAuthorizationResponse(rawOutcome = "success", customerAction = null, customerTokenId = null)
    )

    private fun assertCancelled(result: ProcessOutResult<*>) {
        assertEquals(POFailure.Code.Cancelled, (result as ProcessOutResult.Failure).code)
    }
}
