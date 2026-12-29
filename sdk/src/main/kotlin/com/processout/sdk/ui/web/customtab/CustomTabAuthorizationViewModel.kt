package com.processout.sdk.ui.web.customtab

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.processout.sdk.api.service.POBrowserCapabilitiesService.Companion.CHROME_PACKAGE
import com.processout.sdk.core.logger.POLogger
import com.processout.sdk.ui.web.customtab.CustomTabAuthorizationUiState.*
import com.processout.sdk.ui.web.customtab.POCustomTabAuthorizationActivityContract.Companion.EXTRA_FORCE_FINISH
import com.processout.sdk.ui.web.customtab.POCustomTabAuthorizationActivityContract.Companion.EXTRA_TIMEOUT_FINISH
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal class CustomTabAuthorizationViewModel private constructor(
    private val savedState: SavedStateHandle,
    private val configuration: POCustomTabConfiguration,
    private val application: Application
) : ViewModel() {

    class Factory(
        private val configuration: POCustomTabConfiguration
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
            CustomTabAuthorizationViewModel(
                savedState = extras.createSavedStateHandle(),
                configuration = configuration,
                application = requireNotNull(extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
            ) as T
    }

    val uiState = savedState.getStateFlow<CustomTabAuthorizationUiState>(KEY_SAVED_STATE, Initial)

    /**
     * Session lets Chrome know which app launched the tab, so it can redirect back to it without a prompt.
     * Available when the state is [AwaitingLaunch], unless Chrome didn't provide it in time.
     */
    var session: CustomTabsSession? = null
        private set

    /** Connection to the Custom Tabs service that holds the [session]. Unbound when the view model is cleared. */
    private var serviceConnection: CustomTabsServiceConnection? = null

    /** Delayed cancellation after returning from the tab without a return URI. Cancelled if the deep link arrives. */
    private var cancellationJob: Job? = null

    init {
        scheduleTimeout()
        setPreparingState()
    }

    fun onLaunched() {
        if (savedState.get<CustomTabAuthorizationUiState>(KEY_SAVED_STATE) !is AwaitingLaunch) {
            return
        }
        savedState[KEY_SAVED_STATE] = Launched
        POLogger.info("Custom Chrome Tabs has launched URL: %s", configuration.uri)
    }

    fun onBackPressed() {
        when (savedState.get<CustomTabAuthorizationUiState>(KEY_SAVED_STATE)) {
            // The tab isn't launched yet.
            Preparing, is AwaitingLaunch -> savedState[KEY_SAVED_STATE] = Cancelled
            // Ignore to avoid finishing activity without a result.
            // Cancelled result will be provided from onResume() when going back from the Custom Tab.
            else -> {}
        }
    }

    fun onResume(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_FORCE_FINISH, false)) {
            savedState[KEY_SAVED_STATE] = Cancelled
            return
        }
        if (intent.getBooleanExtra(EXTRA_TIMEOUT_FINISH, false)) {
            savedState[KEY_SAVED_STATE] = Timeout(clearBackStack = false)
            return
        }
        val returnUri = intent.data
        if (returnUri != null) {
            POLogger.info("Custom Chrome Tabs has been redirected to return URI: %s", returnUri)
            cancellationJob?.cancel()
            savedState[KEY_SAVED_STATE] = Success(returnUri)
            return
        }
        when (savedState.get<CustomTabAuthorizationUiState>(KEY_SAVED_STATE)) {
            Launched -> {
                // Delay cancellation as return URI still can be received by a deep link shortly in the following scenario:
                // 1) Activity and ViewModel has been destroyed while user is on the Custom Tab.
                // 2) User has left Custom Tab immediately after passing the challenge (phone call, other app, home screen, etc...)
                // and then goes back after redirect occurred. In this case the deep link will not be sent automatically and
                // with some Chrome versions it will show a default dialog to confirm redirection to the app.
                // 3) When user confirms redirect through this dialog first it will re-create Activity and ViewModel,
                // which is in the Launched state. Normally it would trigger cancellation as user goes back from the Custom Tab,
                // but in this case we will also receive a deep link shortly after that.
                cancellationJob?.cancel()
                cancellationJob = viewModelScope.launch {
                    delay(CANCELLATION_DELAY_MS.milliseconds)
                    savedState[KEY_SAVED_STATE] = Cancelled
                }
            }
            else -> {}
        }
    }

    override fun onCleared() {
        serviceConnection?.let {
            runCatching { application.unbindService(it) }
        }
    }

    private fun scheduleTimeout() {
        configuration.timeoutSeconds?.let {
            viewModelScope.launch {
                delay(it.seconds)
                savedState[KEY_SAVED_STATE] = Timeout(clearBackStack = true)
            }
        }
    }

    private fun setPreparingState() {
        when (savedState.get<CustomTabAuthorizationUiState>(KEY_SAVED_STATE) ?: Initial) {
            // The tab isn't launched yet. The session isn't saved, so it's created again after process death.
            Initial, Preparing, is AwaitingLaunch -> {}
            else -> return // Restored after process death: the tab was already launched or the flow has completed.
        }
        savedState[KEY_SAVED_STATE] = Preparing
        viewModelScope.launch {
            session = withTimeoutOrNull(SESSION_TIMEOUT_MS.milliseconds) {
                createSession()
            }
            if (session == null) {
                POLogger.info("Custom Chrome Tabs session is not available, launching without it.")
            }
            // Keep the state if it was changed meanwhile, e.g. by timeout.
            if (savedState.get<CustomTabAuthorizationUiState>(KEY_SAVED_STATE) == Preparing) {
                savedState[KEY_SAVED_STATE] = AwaitingLaunch(configuration.uri)
            }
        }
    }

    private suspend fun createSession(): CustomTabsSession? {
        val connectedClient = CompletableDeferred<CustomTabsClient?>()
        val connection = object : CustomTabsServiceConnection() {
            override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
                connectedClient.complete(client)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                connectedClient.complete(null)
                // Session isn't valid after Chrome disconnects.
                session = null
            }
        }
        serviceConnection = connection
        val isBound = runCatching {
            CustomTabsClient.bindCustomTabsService(application, CHROME_PACKAGE, connection)
        }.getOrDefault(false)
        if (!isBound) {
            return null
        }
        val client = connectedClient.await() ?: return null
        // Creating a session is a blocking call to Chrome, so it runs off the main thread.
        // Awaiting the result lets the timeout expire even if the call doesn't return.
        return viewModelScope.async(Dispatchers.IO) {
            // Binder call can throw other than RemoteException, e.g. SecurityException.
            runCatching { client.newSession(null) }.getOrNull()
        }.await()
    }

    private companion object {
        private const val KEY_SAVED_STATE = "CustomTabAuthorizationUiState"
        private const val CANCELLATION_DELAY_MS = 700L
        private const val SESSION_TIMEOUT_MS = 2000L
    }
}
