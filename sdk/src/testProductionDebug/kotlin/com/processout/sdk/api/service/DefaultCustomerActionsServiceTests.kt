package com.processout.sdk.api.service

import com.processout.sdk.api.model.response.CustomerAction.Type.*
import com.processout.sdk.core.POFailure
import com.processout.sdk.core.ProcessOutResult
import com.squareup.moshi.Moshi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultCustomerActionsServiceTests {

    private val sut = DefaultCustomerActionsService(moshi = Moshi.Builder().build())

    @Test
    fun canRecover_whenWebRedirectIsCancelled_returnsTrue() {
        listOf(REDIRECT, URL).forEach { type ->
            assertTrue(type.name, sut.canRecover(cancellation, customerAction(type)))
        }
    }

    @Test
    fun canRecover_whenOtherActionIsCancelled_returnsFalse() {
        listOf(FINGERPRINT, FINGERPRINT_MOBILE, CHALLENGE_MOBILE, UNSUPPORTED).forEach { type ->
            assertFalse(type.name, sut.canRecover(cancellation, customerAction(type)))
        }
    }

    @Test
    fun canRecover_whenFailureIsNotCancellation_returnsFalse() {
        val failure = ProcessOutResult.Failure(code = POFailure.Code.Generic())
        assertFalse(sut.canRecover(failure, customerAction(REDIRECT)))
    }
}
