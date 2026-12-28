package com.processout.sdk.api.service

import com.processout.sdk.api.model.response.CustomerAction
import com.processout.sdk.core.ProcessOutResult

internal interface CustomerActionsService {

    suspend fun handle(
        customerAction: CustomerAction,
        threeDSService: PO3DSService
    ): ProcessOutResult<String>

    /**
     * Returns whether the payment could continue after the failure.
     *
     * The customer can close the web page after authentication completes but before the page redirects to the app.
     * In this case, the backend could already have the result of the action.
     *
     * @param failure The failure that [handle] returned.
     * @param customerAction The customer action that the service failed to handle.
     */
    fun canRecover(
        failure: ProcessOutResult.Failure,
        customerAction: CustomerAction
    ): Boolean
}
