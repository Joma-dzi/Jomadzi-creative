package com.groo.app.security

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.R

sealed interface AuthOutcome {
    data object Success : AuthOutcome
    data object NoEnrolledCredentials : AuthOutcome
    data object HardwareUnavailable : AuthOutcome
    data object Cancelled : AuthOutcome
    data object Failed : AuthOutcome
    data class Error(val message: String) : AuthOutcome
}

object BiometricAuthManager {

    fun checkAvailability(context: Context): AuthOutcome? {
        val manager = BiometricManager.from(context)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_STRONG
        }

        return when (manager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> null
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    val credentialResult = manager.canAuthenticate(DEVICE_CREDENTIAL)
                    if (credentialResult == BiometricManager.BIOMETRIC_SUCCESS) null
                    else AuthOutcome.HardwareUnavailable
                } else {
                    AuthOutcome.HardwareUnavailable
                }
            }

            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    val credentialResult = manager.canAuthenticate(DEVICE_CREDENTIAL)
                    if (credentialResult == BiometricManager.BIOMETRIC_SUCCESS) null
                    else AuthOutcome.NoEnrolledCredentials
                } else {
                    AuthOutcome.NoEnrolledCredentials
                }
            }

            else -> AuthOutcome.HardwareUnavailable
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onResult: (AuthOutcome) -> Unit,
    ) {
        val unavailableReason = checkAvailability(activity)
        if (unavailableReason != null) {
            onResult(unavailableReason)
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        var resultDelivered = false
        val deliver: (AuthOutcome) -> Unit = { outcome ->
            if (!resultDelivered) {
                resultDelivered = true
                onResult(outcome)
            }
        }

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                deliver(AuthOutcome.Success)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                val outcome = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED,
                    -> AuthOutcome.Cancelled

                    BiometricPrompt.ERROR_NO_BIOMETRICS,
                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                    -> AuthOutcome.NoEnrolledCredentials

                    BiometricPrompt.ERROR_HW_NOT_PRESENT,
                    BiometricPrompt.ERROR_HW_UNAVAILABLE,
                    -> AuthOutcome.HardwareUnavailable

                    else -> AuthOutcome.Error(errString.toString())
                }
                deliver(outcome)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // Do not terminate the prompt on a single mismatch; Android allows retries.
            }
        }

        val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            promptInfoBuilder.setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        } else {
            val biometricManager = BiometricManager.from(activity)
            if (biometricManager.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) {
                promptInfoBuilder
                    .setAllowedAuthenticators(BIOMETRIC_STRONG)
                    .setNegativeButtonText(activity.getString(R.string.note_auth_cancel))
            } else {
                @Suppress("DEPRECATION")
                promptInfoBuilder.setDeviceCredentialAllowed(true)
            }
        }

        val biometricPrompt = BiometricPrompt(activity, executor, callback)
        biometricPrompt.authenticate(promptInfoBuilder.build())
    }
}
