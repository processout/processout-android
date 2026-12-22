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
    alternativePaymentMethodsBaseUrl: String
) : ServiceGraph {

    private val customerActionsService: CustomerActionsService by lazy {
        DefaultCustomerActionsService(networkGraph.moshi)
    }

    override val invoicesService: POInvoicesService by lazy {
        DefaultInvoicesService(
            contextGraph.mainScope,
            repositoryGraph.invoicesRepository,
            customerActionsService
        )
    }

    override val customerTokensService: POCustomerTokensService by lazy {
        DefaultCustomerTokensService(
            contextGraph.mainScope,
            repositoryGraph.customerTokensRepository,
            customerActionsService
        )
    }

    override val alternativePaymentMethodsService: POAlternativePaymentMethodsService by lazy {
        DefaultAlternativePaymentMethodsService(alternativePaymentMethodsBaseUrl, contextGraph)
    }

    override val browserCapabilitiesService: POBrowserCapabilitiesService by lazy {
        DefaultBrowserCapabilitiesService(contextGraph)
    }
}
