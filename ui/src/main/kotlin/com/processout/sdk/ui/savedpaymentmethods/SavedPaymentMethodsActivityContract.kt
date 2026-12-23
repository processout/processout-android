package com.processout.sdk.ui.savedpaymentmethods

import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract
import com.processout.sdk.api.ProcessOut
import com.processout.sdk.core.POFailure.Code.Generic
import com.processout.sdk.core.POFailure.GenericCode
import com.processout.sdk.core.POUnit
import com.processout.sdk.core.ProcessOutActivityResult
import com.processout.sdk.ui.BuildConfig

internal class SavedPaymentMethodsActivityContract : ActivityResultContract
<POSavedPaymentMethodsConfiguration, ProcessOutActivityResult<POUnit>>() {

    companion object {
        const val EXTRA_CONFIGURATION = "${BuildConfig.LIBRARY_PACKAGE_NAME}.EXTRA_CONFIGURATION"
        const val EXTRA_RESULT = "${BuildConfig.LIBRARY_PACKAGE_NAME}.EXTRA_RESULT"
        const val EXTRA_FORCE_FINISH = "${BuildConfig.LIBRARY_PACKAGE_NAME}.EXTRA_FORCE_FINISH"
    }

    override fun createIntent(
        context: Context,
        input: POSavedPaymentMethodsConfiguration
    ) = Intent(context, SavedPaymentMethodsActivity::class.java)
        .putExtra(EXTRA_CONFIGURATION, input)

    @Suppress("DEPRECATION")
    override fun parseResult(
        resultCode: Int,
        intent: Intent?
    ): ProcessOutActivityResult<POUnit> {
        intent?.setExtrasClassLoader(ProcessOutActivityResult::class.java.classLoader)
        return intent?.getParcelableExtra(EXTRA_RESULT)
            ?: ProcessOutActivityResult.Failure(
                code = Generic(GenericCode.mobileAppProcessKilled),
                message = "App process was killed."
            ).also { ProcessOut.instanceOrNull?.logger?.warn("%s", it) }
    }
}
