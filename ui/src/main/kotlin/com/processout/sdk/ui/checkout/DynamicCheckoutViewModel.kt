package com.processout.sdk.ui.checkout

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.android.gms.wallet.Wallet.WalletOptions
import com.processout.sdk.R
import com.processout.sdk.api.ProcessOut
import com.processout.sdk.api.model.response.PODynamicCheckoutPaymentMethod.Display
import com.processout.sdk.api.service.googlepay.PODefaultGooglePayService
import com.processout.sdk.ui.card.tokenization.CardTokenizationViewModel
import com.processout.sdk.ui.card.tokenization.CardTokenizationViewModelState
import com.processout.sdk.ui.checkout.DynamicCheckoutInteractorState.Field
import com.processout.sdk.ui.checkout.DynamicCheckoutInteractorState.PaymentMethod
import com.processout.sdk.ui.checkout.DynamicCheckoutInteractorState.PaymentMethod.*
import com.processout.sdk.ui.checkout.DynamicCheckoutViewModelState.*
import com.processout.sdk.ui.checkout.DynamicCheckoutViewModelState.Field.CheckboxField
import com.processout.sdk.ui.checkout.DynamicCheckoutViewModelState.RegularPayment.Content
import com.processout.sdk.ui.checkout.PODynamicCheckoutConfiguration.AlternativePaymentConfiguration
import com.processout.sdk.ui.checkout.PODynamicCheckoutConfiguration.CancelButton
import com.processout.sdk.ui.core.shared.image.PODrawableImage
import com.processout.sdk.ui.core.shared.image.POImageRenderingMode
import com.processout.sdk.ui.core.state.POActionState
import com.processout.sdk.ui.core.state.POActionState.Confirmation
import com.processout.sdk.ui.core.state.POImmutableList
import com.processout.sdk.ui.napm.NativeAlternativePaymentViewModel
import com.processout.sdk.ui.napm.NativeAlternativePaymentViewModelState
import com.processout.sdk.ui.shared.configuration.POActionConfirmationConfiguration
import com.processout.sdk.ui.shared.state.FieldState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

internal class DynamicCheckoutViewModel private constructor(
    private val app: Application,
    private val configuration: PODynamicCheckoutConfiguration,
    private val interactor: DynamicCheckoutInteractor
) : ViewModel() {

    class Factory(
        private val app: Application,
        private val configuration: PODynamicCheckoutConfiguration,
        private val cardTokenization: CardTokenizationViewModel,
        private val nativeAlternativePayment: NativeAlternativePaymentViewModel
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            DynamicCheckoutViewModel(
                app = app,
                configuration = configuration,
                interactor = DynamicCheckoutInteractor(
                    app = app,
                    configuration = configuration,
                    invoicesService = ProcessOut.instance.invoices,
                    googlePayService = PODefaultGooglePayService(
                        application = app,
                        walletOptions = WalletOptions.Builder()
                            .setEnvironment(configuration.googlePay.environment.value)
                            .build(),
                        logger = ProcessOut.instance.logger
                    ),
                    cardTokenization = cardTokenization,
                    nativeAlternativePayment = nativeAlternativePayment,
                    logger = ProcessOut.instance.logger
                )
            ) as T
    }

    val completion = interactor.completion

    val state: StateFlow<DynamicCheckoutViewModelState> = combine(
        interactor.state,
        interactor.cardTokenizationState,
        interactor.nativeAlternativePaymentState
    ) { interactorState, cardTokenizationState, nativeAlternativePaymentState ->
        combine(interactorState, cardTokenizationState, nativeAlternativePaymentState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = Loading(cancelAction = null)
    )

    val sideEffects = interactor.sideEffects

    init {
        addCloseable(interactor.interactorScope)
    }

    fun onEvent(event: DynamicCheckoutEvent) = interactor.onEvent(event)

    private fun combine(
        interactorState: DynamicCheckoutInteractorState,
        cardTokenizationState: CardTokenizationViewModelState,
        nativeAlternativePaymentState: NativeAlternativePaymentViewModelState
    ): DynamicCheckoutViewModelState {
        val cancelAction = cancelAction(interactorState, cardTokenizationState, nativeAlternativePaymentState)
        return if (interactorState.loading) {
            Loading(cancelAction = cancelAction)
        } else if (interactorState.delayedSuccess) {
            Success(
                message = configuration.paymentSuccess?.message
                    ?: app.getString(R.string.po_dynamic_checkout_success_message)
            )
        } else {
            Loaded(
                expressCheckout = expressCheckout(interactorState),
                regularCheckout = regularCheckout(interactorState, cardTokenizationState, nativeAlternativePaymentState),
                cancelAction = cancelAction,
                errorMessage = interactorState.errorMessage
            )
        }
    }

    private fun cancelAction(
        interactorState: DynamicCheckoutInteractorState,
        cardTokenizationState: CardTokenizationViewModelState,
        nativeAlternativePaymentState: NativeAlternativePaymentViewModelState
    ): POActionState? {
        val defaultText = app.getString(R.string.po_dynamic_checkout_button_cancel)
        val defaultCancelAction = configuration.cancelButton?.toActionState(interactorState, defaultText)
        val defaultCancelActionText = defaultCancelAction?.text ?: defaultText
        return when (interactorState.selectedPaymentMethod) {
            is Card -> cardTokenizationState.secondaryAction?.copy(
                text = defaultCancelActionText,
                confirmation = defaultCancelAction?.confirmation
            )
            is NativeAlternativePayment -> {
                val paymentConfirmationCancelAction = configuration.alternativePayment.paymentConfirmation
                    .cancelButton?.toActionState(interactorState, defaultText)
                val paymentConfirmationCancelActionText = paymentConfirmationCancelAction?.text ?: defaultText
                when (nativeAlternativePaymentState) {
                    is NativeAlternativePaymentViewModelState.Loading ->
                        nativeAlternativePaymentState.secondaryAction?.copy(
                            text = paymentConfirmationCancelActionText,
                            confirmation = paymentConfirmationCancelAction?.confirmation
                        ) ?: defaultCancelAction
                    is NativeAlternativePaymentViewModelState.Loaded ->
                        when (nativeAlternativePaymentState.content.stage) {
                            is NativeAlternativePaymentViewModelState.Stage.NextStep ->
                                nativeAlternativePaymentState.secondaryAction?.copy(
                                    text = defaultCancelActionText,
                                    confirmation = defaultCancelAction?.confirmation
                                )
                            is NativeAlternativePaymentViewModelState.Stage.Pending ->
                                nativeAlternativePaymentState.secondaryAction?.copy(
                                    text = paymentConfirmationCancelActionText,
                                    confirmation = paymentConfirmationCancelAction?.confirmation
                                )
                            is NativeAlternativePaymentViewModelState.Stage.Completed -> null
                        }
                }
            }
            else -> defaultCancelAction
        }?.copy(
            id = interactorState.actions.cancelId,
            icon = configuration.cancelButton?.icon
        )
    }

    private fun CancelButton.toActionState(
        interactorState: DynamicCheckoutInteractorState,
        defaultText: String
    ) = POActionState(
        id = interactorState.actions.cancelId,
        text = text ?: defaultText,
        primary = false,
        confirmation = confirmation?.map()
    )

    private fun AlternativePaymentConfiguration.CancelButton.toActionState(
        interactorState: DynamicCheckoutInteractorState,
        defaultText: String
    ) = POActionState(
        id = interactorState.actions.cancelId,
        text = text ?: defaultText,
        primary = false,
        confirmation = confirmation?.map()
    )

    private fun POActionConfirmationConfiguration.map() = Confirmation(
        title = title ?: app.getString(R.string.po_cancel_payment_confirmation_title),
        message = message,
        confirmActionText = confirmActionText
            ?: app.getString(R.string.po_cancel_payment_confirmation_confirm),
        dismissActionText = dismissActionText
            ?: app.getString(R.string.po_cancel_payment_confirmation_dismiss)
    )

    private fun expressCheckout(
        interactorState: DynamicCheckoutInteractorState
    ): ExpressCheckout? {
        val configuration = configuration.expressCheckout ?: return null
        val expressPayments = expressPayments(interactorState)
        if (expressPayments.isEmpty()) {
            return null
        }
        return ExpressCheckout(
            header = expressCheckoutSectionHeader(interactorState, configuration),
            expressPayments = POImmutableList(expressPayments)
        )
    }

    private fun expressCheckoutSectionHeader(
        interactorState: DynamicCheckoutInteractorState,
        configuration: PODynamicCheckoutConfiguration.ExpressCheckout
    ): SectionHeader? {
        val savedPaymentMethodsAction = savedPaymentMethodsAction(interactorState, configuration)
        if (configuration.title?.isBlank() == true && savedPaymentMethodsAction == null) {
            return null
        }
        return SectionHeader(
            title = configuration.title
                ?: app.getString(R.string.po_dynamic_checkout_express_checkout),
            action = savedPaymentMethodsAction
        )
    }

    private fun savedPaymentMethodsAction(
        interactorState: DynamicCheckoutInteractorState,
        configuration: PODynamicCheckoutConfiguration.ExpressCheckout
    ): POActionState? {
        if (!interactorState.paymentMethods.deletingAllowed) {
            return null
        }
        return POActionState(
            id = interactorState.actions.savedPaymentMethodsId,
            text = configuration.settingsButton?.text ?: String(),
            primary = false,
            icon = configuration.settingsButton?.icon
                ?: PODrawableImage(
                    resId = com.processout.sdk.ui.R.drawable.po_icon_settings,
                    renderingMode = POImageRenderingMode.ORIGINAL
                )
        )
    }

    private val List<PaymentMethod>.deletingAllowed: Boolean
        get() = any {
            when (it) {
                is CustomerToken -> it.configuration.deletingAllowed
                else -> false
            }
        }

    private fun expressPayments(
        interactorState: DynamicCheckoutInteractorState
    ): List<ExpressPayment> =
        interactorState.paymentMethods.mapNotNull { paymentMethod ->
            val id = paymentMethod.id
            when (paymentMethod) {
                is GooglePay -> ExpressPayment.GooglePay(
                    id = id,
                    allowedPaymentMethods = paymentMethod.allowedPaymentMethods,
                    submitAction = POActionState(
                        id = interactorState.actions.submitId,
                        text = String(),
                        primary = true,
                        enabled = id != interactorState.processingPaymentMethod?.id
                    )
                )
                is AlternativePayment -> if (paymentMethod.isExpress)
                    expressPayment(
                        id = id,
                        text = paymentMethod.display.name,
                        display = paymentMethod.display,
                        interactorState = interactorState
                    ) else null
                is CustomerToken -> if (paymentMethod.isExpress)
                    expressPayment(
                        id = id,
                        text = paymentMethod.display.description ?: paymentMethod.display.name,
                        display = paymentMethod.display,
                        interactorState = interactorState
                    ) else null
                else -> null
            }
        }

    private fun expressPayment(
        id: String,
        text: String,
        display: Display,
        interactorState: DynamicCheckoutInteractorState
    ): ExpressPayment.Express {
        val processing = with(interactorState) {
            id == processingPaymentMethod?.id || id == pendingSubmitPaymentMethod?.id
        }
        return ExpressPayment.Express(
            id = id,
            logoResource = display.logo,
            brandColor = display.brandColor,
            submitAction = POActionState(
                id = interactorState.actions.submitId,
                text = text,
                primary = true,
                enabled = !processing,
                loading = processing
            )
        )
    }

    private fun regularCheckout(
        interactorState: DynamicCheckoutInteractorState,
        cardTokenizationState: CardTokenizationViewModelState,
        nativeAlternativePaymentState: NativeAlternativePaymentViewModelState
    ): RegularCheckout? {
        val configuration = configuration.regularCheckout ?: return null
        val regularPayments = regularPayments(interactorState, cardTokenizationState, nativeAlternativePaymentState)
        if (regularPayments.isEmpty()) {
            return null
        }
        return RegularCheckout(
            header = regularCheckoutSectionHeader(configuration),
            regularPayments = POImmutableList(regularPayments)
        )
    }

    private fun regularCheckoutSectionHeader(
        configuration: PODynamicCheckoutConfiguration.RegularCheckout
    ): SectionHeader? {
        if (configuration.title?.isBlank() == true) {
            return null
        }
        return SectionHeader(
            title = configuration.title
                ?: app.getString(R.string.po_dynamic_checkout_regular_checkout),
            action = null
        )
    }

    private fun regularPayments(
        interactorState: DynamicCheckoutInteractorState,
        cardTokenizationState: CardTokenizationViewModelState,
        nativeAlternativePaymentState: NativeAlternativePaymentViewModelState
    ): List<RegularPayment> =
        interactorState.paymentMethods.mapNotNull { paymentMethod ->
            val id = paymentMethod.id
            val selected = id == interactorState.selectedPaymentMethod?.id
            val submitButtonText = configuration.submitButton.text
                ?: app.getString(R.string.po_dynamic_checkout_button_pay)
            when (paymentMethod) {
                is Card -> RegularPayment(
                    id = id,
                    state = regularPaymentState(
                        display = paymentMethod.display,
                        loading = interactorState.invoice == null,
                        selected = selected
                    ),
                    content = if (selected) Content.Card(cardTokenizationState) else null,
                    submitAction = if (selected)
                        cardTokenizationState.primaryAction?.copy(
                            text = submitButtonText,
                            icon = configuration.submitButton.icon
                        ) else null
                )
                is AlternativePayment -> if (!paymentMethod.isExpress)
                    RegularPayment(
                        id = id,
                        state = regularPaymentState(
                            display = paymentMethod.display,
                            description = app.getString(R.string.po_dynamic_checkout_warning_redirect),
                            loading = interactorState.invoice == null,
                            selected = selected
                        ),
                        content = alternativePaymentContent(paymentMethod),
                        submitAction = POActionState(
                            id = interactorState.actions.submitId,
                            text = submitButtonText,
                            primary = true,
                            loading = id == interactorState.processingPaymentMethod?.id ||
                                    interactorState.invoice == null,
                            icon = configuration.submitButton.icon
                        )
                    ) else null
                is NativeAlternativePayment -> RegularPayment(
                    id = id,
                    state = regularPaymentState(
                        display = paymentMethod.display,
                        loading = interactorState.invoice == null ||
                                nativeAlternativePaymentState is NativeAlternativePaymentViewModelState.Loading,
                        selected = selected
                    ),
                    content = if (selected) Content.NativeAlternativePayment(nativeAlternativePaymentState) else null,
                    submitAction = if (selected && nativeAlternativePaymentState is NativeAlternativePaymentViewModelState.Loaded)
                        nativeAlternativePaymentState.primaryAction else null
                )
                else -> null
            }
        }

    private fun regularPaymentState(
        display: Display,
        description: String? = null,
        loading: Boolean = false,
        selected: Boolean
    ) = RegularPayment.State(
        name = display.name,
        logoResource = display.logo,
        description = description,
        loading = loading,
        selected = selected
    )

    private fun alternativePaymentContent(
        paymentMethod: AlternativePayment
    ): Content.AlternativePayment? =
        paymentMethod.savePaymentMethodField?.let { field ->
            Content.AlternativePayment(
                savePaymentMethodField = field.toCheckboxField(
                    title = app.getString(R.string.po_dynamic_checkout_save_payment_method)
                )
            )
        }

    private fun Field.toCheckboxField(
        title: String
    ): DynamicCheckoutViewModelState.Field =
        CheckboxField(
            FieldState(
                id = id,
                value = value,
                label = title,
                enabled = enabled
            )
        )

    override fun onCleared() {
        interactor.clear()
    }
}
