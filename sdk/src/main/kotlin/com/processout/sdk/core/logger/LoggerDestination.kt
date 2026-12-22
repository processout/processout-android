package com.processout.sdk.core.logger

/**
 * Output target of [POLogger], such as system log or telemetry.
 */
internal interface LoggerDestination {

    /**
     * Lowest level this destination accepts, or _null_ when it's disabled.
     * [POLogger] checks it before building an event, so it can change at runtime.
     */
    val minimumLevel: POLogLevel?

    /** Writes the given event. Called only for events at or above [minimumLevel]. */
    fun log(event: LogEvent)
}
