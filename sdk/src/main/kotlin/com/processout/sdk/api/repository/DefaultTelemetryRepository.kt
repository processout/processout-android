package com.processout.sdk.api.repository

import com.processout.sdk.api.model.request.TelemetryRequest
import com.processout.sdk.api.network.TelemetryApi
import com.processout.sdk.core.logger.POLogger
import kotlinx.coroutines.CoroutineScope

internal class DefaultTelemetryRepository(
    failureMapper: ApiFailureMapper,
    repositoryScope: CoroutineScope,
    logger: POLogger,
    private val api: TelemetryApi
) : BaseRepository(failureMapper, repositoryScope, logger), TelemetryRepository {

    override suspend fun send(request: TelemetryRequest) =
        apiCall { api.send(request) }
}
