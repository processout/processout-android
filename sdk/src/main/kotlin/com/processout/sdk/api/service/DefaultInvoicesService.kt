@file:Suppress("OVERRIDE_DEPRECATION")

package com.processout.sdk.api.service

import com.processout.sdk.api.model.request.POCreateInvoiceRequest
import com.processout.sdk.api.model.request.POInvoiceAuthorizationRequest
import com.processout.sdk.api.model.request.POInvoiceRequest
import com.processout.sdk.api.model.request.PONativeAlternativePaymentMethodRequest
import com.processout.sdk.api.model.request.napm.v2.PONativeAlternativePaymentAuthorizationRequest
import com.processout.sdk.api.model.request.napm.v2.PONativeAlternativePaymentUrlResolutionRequest
import com.processout.sdk.api.model.response.*
import com.processout.sdk.api.model.response.napm.v2.PONativeAlternativePaymentAuthorizationResponse
import com.processout.sdk.api.model.response.napm.v2.PONativeAlternativePaymentUrlResolutionResponse
import com.processout.sdk.api.repository.InvoicesRepository
import com.processout.sdk.core.*
import com.processout.sdk.core.POFailure.Code.Cancelled
import com.processout.sdk.core.logger.POLogAttribute
import com.processout.sdk.core.logger.POLogger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal class DefaultInvoicesService(
    private val scope: CoroutineScope,
    private val repository: InvoicesRepository,
    private val customerActionsService: CustomerActionsService
) : POInvoicesService {

    private val _authorizeInvoiceResult = MutableSharedFlow<ProcessOutResult<String>>()
    override val authorizeInvoiceResult = _authorizeInvoiceResult.asSharedFlow()

    override fun authorizeInvoice(
        request: POInvoiceAuthorizationRequest,
        threeDSService: PO3DSService
    ): Job = scope.launch {
        @Suppress("DEPRECATION")
        val request = request.copy(
            thirdPartySdkVersion = request.thirdPartySdkVersion ?: threeDSService.version
        )
        val logAttributes = mapOf(POLogAttribute.INVOICE_ID to request.invoiceId)
        repository.authorizeInvoice(request)
            .onSuccess { response ->
                if (response.customerAction == null) {
                    threeDSService.cleanup()
                    _authorizeInvoiceResult.emit(
                        ProcessOutResult.Success(request.invoiceId)
                    )
                    return@onSuccess
                }
                customerActionsService.handle(response.customerAction, threeDSService)
                    .onSuccess { newSource ->
                        authorizeInvoice(
                            request.copy(source = newSource),
                            threeDSService
                        )
                    }.onFailure { failure ->
                        val recoveredResponse = recoverInvoiceAuthorization(
                            failure, response.customerAction, request, logAttributes
                        )
                        if (recoveredResponse != null) {
                            threeDSService.cleanup()
                            _authorizeInvoiceResult.emit(ProcessOutResult.Success(request.invoiceId))
                            return@onFailure
                        }
                        POLogger.warn(
                            message = "Failed to authorize invoice: %s", failure,
                            attributes = logAttributes
                        )
                        threeDSService.cleanup()
                        _authorizeInvoiceResult.emit(failure)
                    }
            }.onFailure { failure ->
                POLogger.warn(
                    message = "Failed to authorize invoice: %s", failure,
                    attributes = logAttributes
                )
                threeDSService.cleanup()
                _authorizeInvoiceResult.emit(failure)
            }
    }

    override fun authorizeInvoice(
        request: POInvoiceAuthorizationRequest,
        threeDSService: PO3DSService,
        callback: (ProcessOutResult<Unit>) -> Unit
    ): Job = scope.launch {
        @Suppress("DEPRECATION")
        val request = request.copy(
            thirdPartySdkVersion = request.thirdPartySdkVersion ?: threeDSService.version
        )
        val logAttributes = mapOf(POLogAttribute.INVOICE_ID to request.invoiceId)
        repository.authorizeInvoice(request)
            .onSuccess { response ->
                if (response.customerAction == null) {
                    threeDSService.cleanup()
                    callback(ProcessOutResult.Success(Unit))
                    return@onSuccess
                }
                customerActionsService.handle(response.customerAction, threeDSService)
                    .onSuccess { newSource ->
                        authorizeInvoice(
                            request.copy(source = newSource),
                            threeDSService,
                            callback
                        )
                    }.onFailure { failure ->
                        val recoveredResponse = recoverInvoiceAuthorization(
                            failure, response.customerAction, request, logAttributes
                        )
                        if (recoveredResponse != null) {
                            threeDSService.cleanup()
                            callback(ProcessOutResult.Success(Unit))
                            return@onFailure
                        }
                        POLogger.warn(
                            message = "Failed to authorize invoice: %s", failure,
                            attributes = logAttributes
                        )
                        threeDSService.cleanup()
                        callback(failure)
                    }
            }.onFailure { failure ->
                POLogger.warn(
                    message = "Failed to authorize invoice: %s", failure,
                    attributes = logAttributes
                )
                threeDSService.cleanup()
                callback(failure)
            }
    }

    override suspend fun authorize(
        request: POInvoiceAuthorizationRequest,
        threeDSService: PO3DSService
    ): ProcessOutResult<Unit> {
        @Suppress("DEPRECATION")
        val request = request.copy(
            thirdPartySdkVersion = request.thirdPartySdkVersion ?: threeDSService.version
        )
        val logAttributes = mapOf(POLogAttribute.INVOICE_ID to request.invoiceId)
        return try {
            repository.authorizeInvoice(request)
                .fold(
                    onSuccess = { response ->
                        if (response.customerAction == null) {
                            threeDSService.cleanup()
                            return@fold ProcessOutResult.Success(Unit)
                        }
                        customerActionsService.handle(response.customerAction, threeDSService)
                            .fold(
                                onSuccess = { newSource ->
                                    authorize(
                                        request.copy(source = newSource),
                                        threeDSService
                                    )
                                },
                                onFailure = { failure ->
                                    val recoveredResponse = recoverInvoiceAuthorization(
                                        failure, response.customerAction, request, logAttributes
                                    )
                                    if (recoveredResponse != null) {
                                        threeDSService.cleanup()
                                        return@fold ProcessOutResult.Success(Unit)
                                    }
                                    POLogger.warn(
                                        message = "Failed to authorize invoice: %s", failure,
                                        attributes = logAttributes
                                    )
                                    threeDSService.cleanup()
                                    failure
                                }
                            )
                    },
                    onFailure = { failure ->
                        POLogger.warn(
                            message = "Failed to authorize invoice: %s", failure,
                            attributes = logAttributes
                        )
                        threeDSService.cleanup()
                        failure
                    }
                )
        } catch (e: CancellationException) {
            coroutineScope {
                val failure = ProcessOutResult.Failure(
                    code = Cancelled,
                    message = e.message,
                    cause = e
                )
                POLogger.info(
                    message = "Invoice authorization has been cancelled: %s", failure,
                    attributes = logAttributes
                )
                threeDSService.cleanup()
                ensureActive()
                failure
            }
        }
    }

    override suspend fun authorizeV2(
        request: POInvoiceAuthorizationRequest,
        threeDSService: PO3DSService
    ): ProcessOutResult<POInvoiceAuthorizationResponse> {
        @Suppress("DEPRECATION")
        val request = request.copy(
            thirdPartySdkVersion = request.thirdPartySdkVersion ?: threeDSService.version
        )
        val logAttributes = mapOf(POLogAttribute.INVOICE_ID to request.invoiceId)
        return try {
            repository.authorizeInvoice(request)
                .fold(
                    onSuccess = { response ->
                        if (response.customerAction == null) {
                            threeDSService.cleanup()
                            val authorizationResponse = POInvoiceAuthorizationResponse(
                                outcome = response.outcome,
                                customerTokenId = response.customerTokenId
                            )
                            return@fold ProcessOutResult.Success(authorizationResponse)
                        }
                        customerActionsService.handle(response.customerAction, threeDSService)
                            .fold(
                                onSuccess = { newSource ->
                                    authorizeV2(
                                        request.copy(source = newSource),
                                        threeDSService
                                    )
                                },
                                onFailure = { failure ->
                                    val recoveredResponse = recoverInvoiceAuthorization(
                                        failure, response.customerAction, request, logAttributes
                                    )
                                    if (recoveredResponse != null) {
                                        threeDSService.cleanup()
                                        return@fold ProcessOutResult.Success(
                                            POInvoiceAuthorizationResponse(
                                                outcome = recoveredResponse.outcome,
                                                customerTokenId = recoveredResponse.customerTokenId
                                            )
                                        )
                                    }
                                    POLogger.warn(
                                        message = "Failed to authorize invoice: %s", failure,
                                        attributes = logAttributes
                                    )
                                    threeDSService.cleanup()
                                    failure
                                }
                            )
                    },
                    onFailure = { failure ->
                        POLogger.warn(
                            message = "Failed to authorize invoice: %s", failure,
                            attributes = logAttributes
                        )
                        threeDSService.cleanup()
                        failure
                    }
                )
        } catch (e: CancellationException) {
            coroutineScope {
                val failure = ProcessOutResult.Failure(
                    code = Cancelled,
                    message = e.message,
                    cause = e
                )
                POLogger.info(
                    message = "Invoice authorization has been cancelled: %s", failure,
                    attributes = logAttributes
                )
                threeDSService.cleanup()
                ensureActive()
                failure
            }
        }
    }

    override suspend fun authorize(
        request: PONativeAlternativePaymentAuthorizationRequest
    ): ProcessOutResult<PONativeAlternativePaymentAuthorizationResponse> =
        repository.authorizeInvoice(request)

    override suspend fun initiatePayment(
        request: PONativeAlternativePaymentMethodRequest
    ): ProcessOutResult<PONativeAlternativePaymentMethod> =
        repository.initiatePayment(request)

    override fun initiatePayment(
        request: PONativeAlternativePaymentMethodRequest,
        callback: ProcessOutCallback<PONativeAlternativePaymentMethod>
    ) {
        repository.initiatePayment(request, callback)
    }

    override suspend fun fetchNativeAlternativePaymentMethodTransactionDetails(
        invoiceId: String,
        gatewayConfigurationId: String
    ): ProcessOutResult<PONativeAlternativePaymentMethodTransactionDetails> =
        repository.fetchNativeAlternativePaymentMethodTransactionDetails(
            invoiceId, gatewayConfigurationId
        )

    override fun fetchNativeAlternativePaymentMethodTransactionDetails(
        invoiceId: String,
        gatewayConfigurationId: String,
        callback: ProcessOutCallback<PONativeAlternativePaymentMethodTransactionDetails>
    ) {
        repository.fetchNativeAlternativePaymentMethodTransactionDetails(
            invoiceId, gatewayConfigurationId, callback
        )
    }

    override suspend fun captureNativeAlternativePayment(
        invoiceId: String,
        gatewayConfigurationId: String
    ): ProcessOutResult<PONativeAlternativePaymentMethodCapture> =
        repository.captureNativeAlternativePayment(invoiceId, gatewayConfigurationId)

    override fun captureNativeAlternativePayment(
        invoiceId: String,
        gatewayConfigurationId: String,
        callback: ProcessOutCallback<PONativeAlternativePaymentMethodCapture>
    ) {
        repository.captureNativeAlternativePayment(invoiceId, gatewayConfigurationId, callback)
    }

    override suspend fun invoice(
        request: POInvoiceRequest
    ): ProcessOutResult<POInvoice> =
        repository.invoice(request)

    override fun invoice(
        request: POInvoiceRequest,
        callback: ProcessOutCallback<POInvoice>
    ) {
        repository.invoice(request, callback)
    }

    override suspend fun invoice(
        invoiceId: String
    ): ProcessOutResult<POInvoice> =
        repository.invoice(request = POInvoiceRequest(invoiceId = invoiceId))

    override fun invoice(
        invoiceId: String,
        callback: ProcessOutCallback<POInvoice>
    ) {
        repository.invoice(
            request = POInvoiceRequest(invoiceId = invoiceId),
            callback = callback
        )
    }

    override suspend fun createInvoice(
        request: POCreateInvoiceRequest
    ): ProcessOutResult<POInvoice> =
        repository.createInvoice(request)

    override suspend fun resolveUrl(
        request: PONativeAlternativePaymentUrlResolutionRequest
    ): ProcessOutResult<PONativeAlternativePaymentUrlResolutionResponse> =
        repository.resolveUrl(request)

    /**
     * Attempts to continue the authorization if the customer closed the web page.
     *
     * @return The response of the backend if it doesn't require another action.
     * If the failure isn't recoverable or the backend doesn't complete the authorization, returns _null_.
     */
    private suspend fun recoverInvoiceAuthorization(
        failure: ProcessOutResult.Failure,
        customerAction: CustomerAction,
        lastRequest: POInvoiceAuthorizationRequest,
        logAttributes: Map<String, String>
    ): InvoiceAuthorizationResponse? {
        if (!customerActionsService.canRecover(failure, customerAction)) {
            return null
        }
        // Empty source continues the started payment, whereas the last source could be an already used fingerprint.
        return repository.authorizeInvoice(lastRequest.copy(source = String()))
            .fold(
                onSuccess = { response ->
                    if (response.customerAction == null) {
                        return@fold response
                    }
                    POLogger.info(
                        message = "Unable to recover invoice authorization, customer action is still required.",
                        attributes = logAttributes
                    )
                    null
                },
                onFailure = { recoveryFailure ->
                    POLogger.info(
                        message = "Failed to recover invoice authorization: %s", recoveryFailure,
                        attributes = logAttributes
                    )
                    null
                }
            )
    }
}
