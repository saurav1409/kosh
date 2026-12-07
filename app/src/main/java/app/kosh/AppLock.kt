package app.kosh

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

/**
 * Biometric / device PIN lock built straight on Android's framework APIs (no extra dependency, works offline).
 */
object AppLock {
    fun canLock(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    @Suppress("DEPRECATION")
    fun authenticate(
        context: Context,
        title: String = "Unlock Kosh",
        subtitle: String = "Confirm it's you to view your finances",
        onSuccess: () -> Unit,
        onError: (String?) -> Unit = {},
    ) {
        if (Build.VERSION.SDK_INT < 29 || !canLock(context)) {
            onSuccess()
            return
        }
        val builder = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setSubtitle(subtitle)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            builder.setDeviceCredentialAllowed(true)
        }
        val prompt = builder.build()
        runCatching {
            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        onError(errString?.toString())
                    }
                },
            )
        }.onFailure { e ->
            onError(e.message ?: "Biometric authentication unavailable")
        }
    }
}
