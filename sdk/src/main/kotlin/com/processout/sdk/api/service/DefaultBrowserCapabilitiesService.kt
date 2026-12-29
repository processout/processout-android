package com.processout.sdk.api.service

import android.content.ComponentName
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsServiceConnection
import com.processout.sdk.api.service.POBrowserCapabilitiesService.Companion.CHROME_PACKAGE
import com.processout.sdk.di.ContextGraph

internal class DefaultBrowserCapabilitiesService(
    private val contextGraph: ContextGraph
) : POBrowserCapabilitiesService {

    override fun isCustomTabsSupported(): Boolean {
        val context = contextGraph.configuration.application
        val connection = NoOpCustomTabsServiceConnection()
        val isSupported = runCatching {
            CustomTabsClient.bindCustomTabsService(context, CHROME_PACKAGE, connection)
        }.getOrDefault(false)
        // Unbind even if binding has failed to release the connection.
        runCatching {
            context.unbindService(connection)
        }
        return isSupported
    }

    private class NoOpCustomTabsServiceConnection : CustomTabsServiceConnection() {
        override fun onCustomTabsServiceConnected(
            name: ComponentName,
            client: CustomTabsClient
        ) = Unit

        override fun onServiceDisconnected(name: ComponentName) = Unit
    }
}
