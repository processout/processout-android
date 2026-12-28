package com.processout.sdk.api.service

import com.processout.sdk.api.model.request.POAssignCustomerTokenRequest
import com.processout.sdk.api.model.request.POInvoiceAuthorizationRequest
import com.processout.sdk.api.model.response.CustomerAction
import com.processout.sdk.api.model.response.CustomerTokenResponse
import com.processout.sdk.api.model.response.InvoiceAuthorizationResponse
import com.processout.sdk.api.model.response.POCustomerToken
import com.processout.sdk.api.model.threeds.PO3DS2AuthenticationRequest
import com.processout.sdk.api.model.threeds.PO3DS2Challenge
import com.processout.sdk.api.model.threeds.PO3DS2Configuration
import com.processout.sdk.api.model.threeds.PO3DSRedirect
import com.processout.sdk.api.repository.CustomerTokensRepository
import com.processout.sdk.api.repository.InvoicesRepository
import com.processout.sdk.core.POFailure
import com.processout.sdk.core.ProcessOutResult
import org.mockito.kotlin.mock
import java.util.Date

internal val cancellation = ProcessOutResult.Failure(code = POFailure.Code.Cancelled)

internal fun customerAction(type: CustomerAction.Type) =
    CustomerAction(rawType = type.rawType, value = "https://example.com")

internal class FakeInvoicesRepository(
    var authorizeInvoice: (POInvoiceAuthorizationRequest) -> ProcessOutResult<InvoiceAuthorizationResponse>
) : InvoicesRepository by mock() {

    val requests = mutableListOf<POInvoiceAuthorizationRequest>()

    override suspend fun authorizeInvoice(
        request: POInvoiceAuthorizationRequest
    ): ProcessOutResult<InvoiceAuthorizationResponse> {
        requests.add(request)
        return authorizeInvoice.invoke(request)
    }
}

internal class FakeCustomerTokensRepository(
    var assignCustomerToken: (POAssignCustomerTokenRequest) -> ProcessOutResult<CustomerTokenResponse>
) : CustomerTokensRepository by mock() {

    val requests = mutableListOf<POAssignCustomerTokenRequest>()

    override suspend fun assignCustomerToken(
        request: POAssignCustomerTokenRequest
    ): ProcessOutResult<CustomerTokenResponse> {
        requests.add(request)
        return assignCustomerToken.invoke(request)
    }
}

internal class FakeCustomerActionsService(
    var handle: (CustomerAction) -> ProcessOutResult<String> = { cancellation },
    var canRecover: (ProcessOutResult.Failure, CustomerAction) -> Boolean = { _, _ -> true }
) : CustomerActionsService {

    override suspend fun handle(
        customerAction: CustomerAction,
        threeDSService: PO3DSService
    ): ProcessOutResult<String> = handle.invoke(customerAction)

    override fun canRecover(
        failure: ProcessOutResult.Failure,
        customerAction: CustomerAction
    ): Boolean = canRecover.invoke(failure, customerAction)
}

internal class Fake3DSService : PO3DSService {

    var cleanupCount = 0
        private set

    override fun authenticationRequest(
        configuration: PO3DS2Configuration,
        callback: (ProcessOutResult<PO3DS2AuthenticationRequest>) -> Unit
    ) = throw UnsupportedOperationException()

    override fun handle(
        challenge: PO3DS2Challenge,
        callback: (ProcessOutResult<Boolean>) -> Unit
    ) = throw UnsupportedOperationException()

    override fun handle(
        redirect: PO3DSRedirect,
        callback: (ProcessOutResult<String>) -> Unit
    ) = throw UnsupportedOperationException()

    override fun cleanup() {
        cleanupCount++
    }
}

internal fun customerToken(verificationStatus: String = "success") = POCustomerToken(
    id = "tok_test",
    customerId = "cust_test",
    gatewayConfigurationId = null,
    cardId = "card_test",
    invoiceId = null,
    type = "card",
    description = null,
    verificationStatus = verificationStatus,
    isDefault = false,
    returnUrl = null,
    cancelUrl = null,
    metadata = emptyMap(),
    createdAt = Date(),
    summary = null,
    isChargeable = true,
    manualInvoiceCancellation = null,
    canGetBalance = null
)
