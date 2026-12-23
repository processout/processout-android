@file:Suppress("unused")

package com.processout.sdk.checkout.threeds

import android.app.Activity
import com.checkout.threeds.Environment
import com.checkout.threeds.domain.model.AuthenticationCompleted
import com.checkout.threeds.domain.model.AuthenticationError
import com.checkout.threeds.domain.model.AuthenticationErrorType.*
import com.checkout.threeds.domain.model.ResultType.Completed
import com.checkout.threeds.domain.model.ResultType.Error
import com.checkout.threeds.standalone.Standalone3DSService
import com.checkout.threeds.standalone.api.ThreeDS2Service
import com.checkout.threeds.standalone.dochallenge.models.ChallengeParameters
import com.checkout.threeds.standalone.models.AuthenticationRequestParameters
import com.checkout.threeds.standalone.models.ConfigParameters
import com.checkout.threeds.standalone.models.DirectoryServerData
import com.checkout.threeds.standalone.models.StandaloneResult
import com.processout.sdk.api.ProcessOut
import com.processout.sdk.api.model.threeds.PO3DS2AuthenticationRequest
import com.processout.sdk.api.model.threeds.PO3DS2Challenge
import com.processout.sdk.api.model.threeds.PO3DS2Configuration
import com.processout.sdk.api.model.threeds.PO3DSRedirect
import com.processout.sdk.api.service.PO3DSService
import com.processout.sdk.checkout.threeds.Checkout3DSServiceState.*
import com.processout.sdk.checkout.threeds.CheckoutConstants.AuthenticationProcessErrorCodes
import com.processout.sdk.checkout.threeds.CheckoutConstants.ConnectivityErrorCode
import com.processout.sdk.core.POFailure
import com.processout.sdk.core.ProcessOutResult
import com.processout.sdk.core.logger.POLogger

/**
 * A service that integrates the Checkout 3DS SDK.
 */
class POCheckout3DSService private constructor(
    private val activity: Activity,
    private val delegate: POCheckout3DSServiceDelegate,
    private val environment: Environment
) : PO3DSService {

    class Builder(
        private val activity: Activity,
        private val delegate: POCheckout3DSServiceDelegate
    ) {
        private var environment: Environment = Environment.PRODUCTION

        fun with(environment: Environment) = apply { this.environment = environment }

        fun build(): PO3DSService = POCheckout3DSService(activity, delegate, environment)
    }

    companion object {
        /** Checkout 3DS SDK version. */
        const val VERSION = BuildConfig.THREEDS_SDK_VERSION
    }

    override val version: String = VERSION

    // Resolved on each access, so the service works before ProcessOut is configured.
    private val logger: POLogger
        get() = ProcessOut.instanceOrNull?.logger ?: POLogger()

    private var state: Checkout3DSServiceState = Idle

    override fun authenticationRequest(
        configuration: PO3DS2Configuration,
        callback: (ProcessOutResult<PO3DS2AuthenticationRequest>) -> Unit
    ) {
        logger.info("Will create authentication request.")
        delegate.willCreateAuthenticationRequest(configuration)
        if (state !is Idle) {
            completeAuthenticationRequest(
                ProcessOutResult.Failure(
                    POFailure.Code.Generic(),
                    "3DS2 service is already running."
                ), callback
            )
            return
        }
        val serviceConfiguration = delegate.configuration(configuration.toConfigParameters())
        Standalone3DSService(environment).let {
            when (val result = it.initialize(serviceConfiguration)) {
                is StandaloneResult.Success -> fingerprint(result.value, callback)
                is StandaloneResult.Failure -> completeAuthenticationRequest(
                    result.error.toFailure(),
                    callback
                )
            }
        }
    }

    private fun fingerprint(
        threeDS2Service: ThreeDS2Service,
        callback: (ProcessOutResult<PO3DS2AuthenticationRequest>) -> Unit
    ) {
        val serviceContext = Checkout3DSServiceContext(
            threeDS2Service = threeDS2Service,
            transaction = threeDS2Service.createTransaction()
        )
        state = Fingerprinting(serviceContext)

        val warnings = serviceContext.threeDS2Service.getWarnings().toSet()
        delegate.shouldContinue(warnings) { shouldContinue ->
            if (!shouldContinue) {
                logger.info("Cancelling with the given warnings: %s", warnings)
                setIdleState(serviceContext)
                completeAuthenticationRequest(
                    ProcessOutResult.Failure(POFailure.Code.Cancelled),
                    callback
                )
                return@shouldContinue
            }
            when (val result = serviceContext.transaction.getAuthenticationRequestParameters()) {
                is StandaloneResult.Success -> {
                    state = Fingerprinted(serviceContext)
                    completeAuthenticationRequest(
                        ProcessOutResult.Success(result.value.toAuthenticationRequest()),
                        callback
                    )
                }
                is StandaloneResult.Failure -> {
                    setIdleState(serviceContext)
                    completeAuthenticationRequest(result.error.toFailure(), callback)
                }
            }
        }
    }

    private fun completeAuthenticationRequest(
        result: ProcessOutResult<PO3DS2AuthenticationRequest>,
        callback: (ProcessOutResult<PO3DS2AuthenticationRequest>) -> Unit
    ) {
        when (result) {
            is ProcessOutResult.Success -> logger.info("Authentication request successfully created.")
            is ProcessOutResult.Failure -> logger.info("Failed to create authentication request: %s", result)
        }
        delegate.didCreateAuthenticationRequest(result)
        callback(result)
    }

    override fun handle(challenge: PO3DS2Challenge, callback: (ProcessOutResult<Boolean>) -> Unit) {
        logger.info("Will handle challenge.")
        delegate.willHandle(challenge)
        if (state !is Fingerprinted) {
            failChallenge(
                ProcessOutResult.Failure(
                    POFailure.Code.Generic(),
                    "Unable to handle 3DS2 challenge: not fingerprinted."
                ), callback
            )
            return
        }
        state.doWhenFingerprinted { serviceContext ->
            state = Challenging(serviceContext)
            serviceContext.transaction.doChallenge(
                activity, challenge.toChallengeParameters()
            ) { result ->
                setIdleState(serviceContext)
                when (result.resultType) {
                    Completed -> when (result) {
                        is AuthenticationCompleted -> completeChallenge(result.transactionStatus, callback)
                        else -> failChallenge(ProcessOutResult.Failure(POFailure.Code.Generic()), callback)
                    }
                    Error -> when (result) {
                        is AuthenticationError -> failChallenge(result.toFailure(), callback)
                        else -> failChallenge(ProcessOutResult.Failure(POFailure.Code.Generic()), callback)
                    }
                }
            }
        }
    }

    private fun completeChallenge(
        transactionStatus: String,
        callback: (ProcessOutResult<Boolean>) -> Unit
    ) {
        logger.info("Challenge successfully completed. Transaction status: %s", transactionStatus)
        val success = ProcessOutResult.Success(transactionStatus.uppercase() == "Y")
        delegate.didHandle3DS2Challenge(success)
        callback(success)
    }

    private fun failChallenge(
        failure: ProcessOutResult.Failure,
        callback: (ProcessOutResult<Boolean>) -> Unit
    ) {
        logger.info("Failed to handle challenge: %s", failure)
        delegate.didHandle3DS2Challenge(failure)
        callback(failure)
    }

    override fun handle(redirect: PO3DSRedirect, callback: (ProcessOutResult<String>) -> Unit) {
        logger.info("Delegating handling of 3DS redirect.")
        delegate.handle(redirect, callback)
    }

    override fun cleanup() {
        when (val currentState = state) {
            is Fingerprinted -> setIdleState(currentState.serviceContext)
            else -> {
                logger.debug("Cleanup is ignored as service is idle or processing and will be cleaned after that.")
            }
        }
    }

    private fun setIdleState(serviceContext: Checkout3DSServiceContext) {
        with(serviceContext) {
            transaction.close()
            threeDS2Service.cleanup()
        }
        state = Idle
        logger.info("Service is cleaned and idle.")
    }

    private fun AuthenticationError.toFailure(): ProcessOutResult.Failure {
        logger.debug("Raw authentication error: %s", this)
        val code = when (errorType) {
            AuthenticationProcessError -> when (errorCode) {
                AuthenticationProcessErrorCodes.E1002_Challenge_cancelled -> POFailure.Code.Cancelled
                AuthenticationProcessErrorCodes.E1003_Challenge_timeout -> POFailure.Code.Timeout()
                else -> POFailure.Code.Generic()
            }
            ConnectivityError -> when (errorCode) {
                ConnectivityErrorCode.E2001_connection_failed -> POFailure.Code.NetworkUnreachable
                ConnectivityErrorCode.E2002_connection_timeout -> POFailure.Code.Timeout()
                else -> POFailure.Code.Generic()
            }
            ThreeDS1ProtocolError,
            ThreeDS2ProtocolError,
            InternalError -> POFailure.Code.Generic()
        }
        return ProcessOutResult.Failure(code, message = errorCode)
    }
}

/**
 * Card schemes supported by Checkout.
 */
private enum class CheckoutCardScheme(val rawType: String) {
    VISA("visa"),
    MASTERCARD("mastercard"),
    UNKNOWN(String())
}

private fun PO3DS2Configuration.checkoutSchemeType() =
    CheckoutCardScheme::rawType.findBy(scheme) ?: CheckoutCardScheme.UNKNOWN

private fun PO3DS2Configuration.toConfigParameters() =
    ConfigParameters(
        directoryServerData = DirectoryServerData(
            directoryServerID = directoryServerId,
            directoryServerPublicKey = directoryServerPublicKey,
            directoryServerRootCertificates = directoryServerRootCertificates
        ),
        messageVersion = messageVersion,
        scheme = checkoutSchemeType().rawType
    )

private fun AuthenticationRequestParameters.toAuthenticationRequest() =
    PO3DS2AuthenticationRequest(
        deviceData = deviceData,
        sdkAppId = sdkAppId,
        sdkEphemeralPublicKey = sdkEphemeralPublicKey,
        sdkReferenceNumber = sdkReferenceNumber,
        sdkTransactionId = sdkTransactionId
    )

private fun PO3DS2Challenge.toChallengeParameters() =
    ChallengeParameters(
        threeDSServerTransactionID = threeDSServerTransactionId,
        acsTransactionID = acsTransactionId,
        acsRefNumber = acsReferenceNumber,
        acsSignedContent = acsSignedContent
    )
