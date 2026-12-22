package com.processout.sdk.di

import com.processout.sdk.core.logger.LoggerDestination
import com.processout.sdk.core.logger.POLogger
import com.processout.sdk.core.logger.SystemLoggerDestination

internal interface LoggerGraph {
    val logger: POLogger
}

/**
 * Logs only to local destinations.
 * Used by network and telemetry layers to avoid recursion.
 */
internal class LocalLoggerGraph(
    contextGraph: ContextGraph
) : LoggerGraph {

    private val systemDestination: LoggerDestination by lazy {
        SystemLoggerDestination(contextGraph)
    }

    override val logger: POLogger by lazy {
        POLogger(destinations = listOf(systemDestination))
    }
}

/**
 * Logs to local destinations and telemetry.
 */
internal class DefaultLoggerGraph(
    contextGraph: ContextGraph,
    telemetryGraph: TelemetryGraph
) : LoggerGraph {

    private val systemDestination: LoggerDestination by lazy {
        SystemLoggerDestination(contextGraph)
    }

    override val logger: POLogger by lazy {
        POLogger(destinations = listOf(systemDestination, telemetryGraph.loggerDestination))
    }
}
