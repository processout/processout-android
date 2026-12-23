package com.processout.sdk.di

internal class ApiGraph(
    val contextGraph: ContextGraph,
    val loggerGraph: LoggerGraph,
    val repositoryGraph: RepositoryGraph,
    val serviceGraph: ServiceGraph
)
