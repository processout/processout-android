package com.processout.sdk

import android.os.Build
import com.processout.sdk.api.service.googlepay.POGooglePayConfiguration
import com.processout.sdk.api.service.googlepay.POGooglePayConfiguration.CardConfiguration
import com.processout.sdk.api.service.googlepay.POGooglePayConfiguration.PaymentDataConfiguration
import com.processout.sdk.api.service.googlepay.POGooglePayConfiguration.PaymentDataConfiguration.TransactionInfo
import com.processout.sdk.api.service.googlepay.POGooglePayRequestBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class GooglePayRequestBuilderTests {

    @Test
    fun paymentDataRequest_doesNotShareStateBetweenCalls() {
        val first = POGooglePayRequestBuilder.paymentDataRequest(configuration(merchantName = "Merchant"))
        val second = POGooglePayRequestBuilder.paymentDataRequest(configuration(merchantName = null))

        assertNotSame(first, second)
        assertTrue(first.has("merchantInfo"))
        assertFalse(second.has("merchantInfo"))
    }

    private fun configuration(merchantName: String?) = POGooglePayConfiguration(
        gateway = "processout",
        gatewayMerchantId = "gateway-merchant-id",
        card = CardConfiguration(
            allowedAuthMethods = setOf("PAN_ONLY"),
            allowedCardNetworks = setOf("VISA"),
            allowPrepaidCards = true,
            allowCreditCards = true,
            assuranceDetailsRequired = false,
            billingAddressRequired = false,
            billingAddressParameters = null
        ),
        paymentData = PaymentDataConfiguration(
            transactionInfo = TransactionInfo(
                currencyCode = "USD",
                countryCode = null,
                transactionId = "transaction-id",
                totalPrice = "10.00",
                totalPriceLabel = null,
                totalPriceStatus = TransactionInfo.TotalPriceStatus.FINAL,
                checkoutOption = TransactionInfo.CheckoutOption.DEFAULT
            ),
            merchantName = merchantName,
            emailRequired = false,
            shippingAddressRequired = false,
            shippingAddressParameters = null
        )
    )
}
