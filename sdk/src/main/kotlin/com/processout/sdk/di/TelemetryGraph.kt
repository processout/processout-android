package com.processout.sdk.di

import com.processout.sdk.api.repository.ApiFailureMapper
import com.processout.sdk.api.repository.DefaultTelemetryRepository
import com.processout.sdk.api.repository.TelemetryRepository
import com.processout.sdk.api.service.TelemetryService
import com.processout.sdk.core.POFailure
import com.processout.sdk.core.logger.LoggerDestination

internal interface TelemetryGraph {
    val loggerDestination: LoggerDestination
}

/**
 * Must be given a local-only [LoggerGraph], so failures to send telemetry are not sent to telemetry.
 */
internal class DefaultTelemetryGraph(
    contextGraph: ContextGraph,
    networkGraph: NetworkGraph,
    loggerGraph: LoggerGraph
) : TelemetryGraph {

    // Lazy, so that network stack is not created until first telemetry event.
    private val telemetryRepository: Lazy<TelemetryRepository> = lazy {
        DefaultTelemetryRepository(
            failureMapper = ApiFailureMapper(adapter = networkGraph.moshi.adapter(POFailure.ApiError::class.java)),
            repositoryScope = contextGraph.mainScope,
            logger = loggerGraph.logger,
            api = networkGraph.telemetryApi
        )
    }

    override val loggerDestination: LoggerDestination by lazy {
        TelemetryService(
            repository = telemetryRepository,
            contextGraph = contextGraph
        )
    }
}
