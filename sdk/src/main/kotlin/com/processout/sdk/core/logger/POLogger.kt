package com.processout.sdk.core.logger

import com.processout.sdk.api.ProcessOut
import com.processout.sdk.core.annotation.ProcessOutInternalApi
import java.util.Calendar

/** @suppress */
@ProcessOutInternalApi
class POLogger internal constructor(
    private val destinations: List<LoggerDestination>
) {

    /** Creates a logger without destinations that doesn't log anything. */
    constructor() : this(destinations = emptyList())

    private val loggerPackageName = POLogger::class.java.`package`?.name

    fun debug(
        message: String,
        vararg args: Any?,
        attributes: Map<String, String>? = null
    ) {
        log(POLogLevel.DEBUG, message, args, attributes)
    }

    fun info(
        message: String,
        vararg args: Any?,
        attributes: Map<String, String>? = null
    ) {
        log(POLogLevel.INFO, message, args, attributes)
    }

    fun warn(
        message: String,
        vararg args: Any?,
        attributes: Map<String, String>? = null
    ) {
        log(POLogLevel.WARN, message, args, attributes)
    }

    fun error(
        message: String,
        vararg args: Any?,
        attributes: Map<String, String>? = null
    ) {
        log(POLogLevel.ERROR, message, args, attributes)
    }

    private fun log(
        level: POLogLevel,
        message: String,
        args: Array<out Any?>,
        attributes: Map<String, String>?
    ) {
        val acceptingDestinations = destinations.filter { it.accepts(level) }
        if (acceptingDestinations.isEmpty()) {
            return
        }
        val caller = callerStackTraceElement()
        val event = LogEvent(
            level = level,
            simpleClassName = caller?.simpleClassName ?: "<Undefined>",
            lineNumber = caller?.lineNumber ?: 0,
            message = format(message, args),
            timestamp = Calendar.getInstance().time,
            attributes = attributes
        )
        acceptingDestinations.forEach { it.log(event) }
    }

    private fun LoggerDestination.accepts(level: POLogLevel): Boolean {
        val minimumLevel = minimumLevel ?: return false
        return level.priority >= minimumLevel.priority
    }

    private fun format(message: String, args: Array<out Any?>): String =
        if (args.isEmpty()) {
            message
        } else {
            message.format(*args)
        }

    /**
     * Returns first element in the stack trace that does not belong to logger package.
     * This element refers to the class that actually invoked the logging.
     */
    private fun callerStackTraceElement(): StackTraceElement? {
        val loggerPackageName = loggerPackageName ?: return null
        return Throwable().stackTrace.find { !it.className.startsWith(loggerPackageName) }
    }

    private val StackTraceElement.simpleClassName: String
        get() = className.substringAfterLast(".").substringBefore("$")

    /**
     * Temporary shim that forwards to [ProcessOut.logger].
     * Logs are dropped when ProcessOut is not configured.
     */
    companion object {

        private val logger: POLogger?
            get() = ProcessOut.instanceOrNull?.logger

        @Deprecated(message = "Use injected POLogger instance.")
        fun debug(
            message: String,
            vararg args: Any?,
            attributes: Map<String, String>? = null
        ) {
            logger?.debug(message, *args, attributes = attributes)
        }

        @Deprecated(message = "Use injected POLogger instance.")
        fun info(
            message: String,
            vararg args: Any?,
            attributes: Map<String, String>? = null
        ) {
            logger?.info(message, *args, attributes = attributes)
        }

        @Deprecated(message = "Use injected POLogger instance.")
        fun warn(
            message: String,
            vararg args: Any?,
            attributes: Map<String, String>? = null
        ) {
            logger?.warn(message, *args, attributes = attributes)
        }

        @Deprecated(message = "Use injected POLogger instance.")
        fun error(
            message: String,
            vararg args: Any?,
            attributes: Map<String, String>? = null
        ) {
            logger?.error(message, *args, attributes = attributes)
        }
    }
}
