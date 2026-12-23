@file:Suppress("MemberVisibilityCanBePrivate", "unused", "removal")

package com.processout.sdk.api

import android.app.Activity
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.processout.processout_sdk.ProcessOutLegacyAccessor
import com.processout.sdk.BuildConfig
import com.processout.sdk.api.dispatcher.PODefaultEventDispatchers
import com.processout.sdk.api.dispatcher.POEventDispatcher
import com.processout.sdk.api.dispatcher.POEventDispatchers
import com.processout.sdk.api.dispatcher.PONativeAlternativePaymentMethodEventDispatcher
import com.processout.sdk.api.model.event.PODeepLinkReceivedEvent
import com.processout.sdk.api.network.ApiConstants
import com.processout.sdk.api.preferences.Preferences
import com.processout.sdk.api.repository.POCardsRepository
import com.processout.sdk.api.repository.POGatewayConfigurationsRepository
import com.processout.sdk.api.service.POAlternativePaymentMethodsService
import com.processout.sdk.api.service.POBrowserCapabilitiesService
import com.processout.sdk.api.service.POCustomerTokensService
import com.processout.sdk.api.service.POInvoicesService
import com.processout.sdk.core.annotation.ProcessOutInternalApi
import com.processout.sdk.core.logger.POLogger
import com.processout.sdk.di.*
import com.processout.sdk.ui.web.customtab.POCustomTabAuthorizationActivity
import kotlinx.coroutines.launch

/**
 * Entry point to ProcessOut Android SDK.
 * Provides configuration and access to services.
 * Use function [ProcessOut.configure] to initialize the SDK.
 * Access services with [ProcessOut.instance] and [ProcessOut.legacyInstance].
 */
class ProcessOut private constructor(
    internal val apiGraph: ApiGraph
) {

    /** Gateway configurations repository. */
    val gatewayConfigurations: POGatewayConfigurationsRepository by lazy {
        apiGraph.repositoryGraph.gatewayConfigurationsRepository
    }

    /** Cards repository. */
    val cards: POCardsRepository by lazy {
        apiGraph.repositoryGraph.cardsRepository
    }

    /** Invoices service. */
    val invoices: POInvoicesService by lazy {
        apiGraph.serviceGraph.invoicesService
    }

    /** Customer tokens service. */
    val customerTokens: POCustomerTokensService by lazy {
        apiGraph.serviceGraph.customerTokensService
    }

    /** Alternative payment methods service. */
    val alternativePaymentMethods: POAlternativePaymentMethodsService by lazy {
        apiGraph.serviceGraph.alternativePaymentMethodsService
    }

    /** Browser capabilities service. */
    val browserCapabilities: POBrowserCapabilitiesService by lazy {
        apiGraph.serviceGraph.browserCapabilitiesService
    }

    /** @suppress */
    @ProcessOutInternalApi
    val logger: POLogger by lazy {
        apiGraph.loggerGraph.logger
    }

    /** Dispatchers that allows to handle events during various payment flows. */
    val dispatchers: POEventDispatchers by lazy { PODefaultEventDispatchers }

    /** Dispatcher that allows to handle events during native alternative payments. */
    @Deprecated(
        message = "Use replacement property.",
        replaceWith = ReplaceWith("dispatchers.nativeAlternativePaymentMethod")
    )
    val nativeAlternativePaymentMethodEventDispatcher: PONativeAlternativePaymentMethodEventDispatcher by lazy {
        dispatchers.nativeAlternativePaymentMethod
    }

    /**
     * Processes an incoming deep/app link received by your app.
     */
    @Deprecated(message = "Use alternative function.")
    fun processDeepLink(activity: Activity, uri: Uri?) {
        logger.info("Processing deep link: %s", uri)
        val componentActivity = activity as? ComponentActivity
        if (componentActivity != null && uri != null) {
            processDeepLink(hostActivity = componentActivity, uri)
        } else {
            POCustomTabAuthorizationActivity.redirect(hostActivity = activity, uri)
        }
    }

    /**
     * Processes an incoming deep/app link received by your app.
     */
    fun processDeepLink(hostActivity: ComponentActivity, uri: Uri) {
        logger.info("Processing deep link: %s", uri)
        hostActivity.lifecycleScope.launch {
            POEventDispatcher.instance.send(event = PODeepLinkReceivedEvent(uri))
        }
    }

    /**
     * Entry point to ProcessOut Android SDK.
     * Provides configuration and access to services.
     * Use function [ProcessOut.configure] to initialize the SDK.
     * Access services with [ProcessOut.instance] and [ProcessOut.legacyInstance].
     */
    companion object {
        /** SDK name. */
        const val NAME: String = BuildConfig.LIBRARY_NAME

        /** SDK version. */
        const val VERSION: String = BuildConfig.LIBRARY_VERSION

        /** Singleton instance of ProcessOut. */
        lateinit var instance: ProcessOut
            private set

        /** Singleton instance of legacy ProcessOut. __Note:__ it will be removed in a future major release. */
        lateinit var legacyInstance: com.processout.processout_sdk.ProcessOut
            private set

        /** Returns _true_ if ProcessOut has been configured. */
        val isConfigured: Boolean
            get() = ::instance.isInitialized

        /** @suppress */
        @ProcessOutInternalApi
        val instanceOrNull: ProcessOut?
            get() = if (isConfigured) instance else null

        /**
         * Configures singleton instances accessible by [ProcessOut.instance] and [ProcessOut.legacyInstance].
         *
         * @param[configuration] Defines ProcessOut configuration.
         * @param[force] When set to _false_ (the default value),
         * the configuration applies only on first invocation and all subsequent calls are ignored.
         * When set to _true_, the existing instances will be reconfigured.
         */
        fun configure(
            configuration: ProcessOutConfiguration,
            force: Boolean = false
        ) {
            if (isConfigured) {
                if (!force) {
                    instance.logger.info("ProcessOut is already configured.")
                    return
                }
                instance.apiGraph.contextGraph.configuration = configuration
                instance.logger.info("Applied new ProcessOut configuration.")
            } else {
                val contextGraph = DefaultContextGraph(
                    configuration = configuration
                )
                val preferences = Preferences(contextGraph)
                val localLoggerGraph = LocalLoggerGraph(
                    contextGraph = contextGraph
                )
                // Telemetry has its own network stack that logs only locally,
                // so failures to send telemetry are not sent to telemetry.
                val telemetryNetworkGraph = DefaultNetworkGraph(
                    contextGraph = contextGraph,
                    preferences = preferences,
                    logger = localLoggerGraph.logger,
                    baseUrl = ApiConstants.BASE_URL,
                    sdkVersion = VERSION
                )
                val telemetryGraph = DefaultTelemetryGraph(
                    contextGraph = contextGraph,
                    networkGraph = telemetryNetworkGraph,
                    loggerGraph = localLoggerGraph
                )
                val loggerGraph = DefaultLoggerGraph(
                    contextGraph = contextGraph,
                    telemetryGraph = telemetryGraph
                )
                val networkGraph = DefaultNetworkGraph(
                    contextGraph = contextGraph,
                    preferences = preferences,
                    logger = loggerGraph.logger,
                    baseUrl = ApiConstants.BASE_URL,
                    sdkVersion = VERSION
                )
                val repositoryGraph = DefaultRepositoryGraph(
                    contextGraph = contextGraph,
                    networkGraph = networkGraph,
                    loggerGraph = loggerGraph
                )
                val serviceGraph = DefaultServiceGraph(
                    contextGraph = contextGraph,
                    networkGraph = networkGraph,
                    repositoryGraph = repositoryGraph,
                    loggerGraph = loggerGraph,
                    alternativePaymentMethodsBaseUrl = ApiConstants.CHECKOUT_URL
                )
                val apiGraph = ApiGraph(
                    contextGraph = contextGraph,
                    loggerGraph = loggerGraph,
                    repositoryGraph = repositoryGraph,
                    serviceGraph = serviceGraph
                )

                instance = lazy { ProcessOut(apiGraph) }.value
                legacyInstance = lazy { ProcessOutLegacyAccessor.configure(contextGraph) }.value

                instance.logger.info("ProcessOut configuration is complete.")
            }
        }
    }
}
