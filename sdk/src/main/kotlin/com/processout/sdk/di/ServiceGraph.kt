package com.processout.sdk.di

import com.processout.sdk.api.service.*

internal interface ServiceGraph {
    val invoicesService: POInvoicesService
    val customerTokensService: POCustomerTokensService
    val alternativePaymentMethodsService: POAlternativePaymentMethodsService
    val browserCapabilitiesService: POBrowserCapabilitiesService
}

internal class DefaultServiceGraph(
    contextGraph: ContextGraph,
    networkGraph: NetworkGraph,
    repositoryGraph: RepositoryGraph,
    loggerGraph: LoggerGraph,
    alternativePaymentMethodsBaseUrl: String
) : ServiceGraph {

    private val customerActionsService: CustomerActionsService by lazy {
        DefaultCustomerActionsService(networkGraph.moshi, loggerGraph.logger)
    }

    override val invoicesService: POInvoicesService by lazy {
        DefaultInvoicesService(
            contextGraph.mainScope,
            repositoryGraph.invoicesRepository,
            customerActionsService,
            loggerGraph.logger
        )
    }

    override val customerTokensService: POCustomerTokensService by lazy {
        DefaultCustomerTokensService(
            contextGraph.mainScope,
            repositoryGraph.customerTokensRepository,
            customerActionsService,
            loggerGraph.logger
        )
    }

    override val alternativePaymentMethodsService: POAlternativePaymentMethodsService by lazy {
        DefaultAlternativePaymentMethodsService(alternativePaymentMethodsBaseUrl, contextGraph, loggerGraph.logger)
    }

    override val browserCapabilitiesService: POBrowserCapabilitiesService by lazy {
        DefaultBrowserCapabilitiesService(contextGraph)
    }
}
