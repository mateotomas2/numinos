package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast

/** Android asks for the fingerprint, or for the PIN, pattern or password of the phone. */
class OwnerCheck(private val activity: Activity) {
    private var asking: CancellationSignal? = null

    /** Not without a screen lock. */
    val isPossible get() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Says what it is for in [about]. If you cancel, nothing happens. */
    fun ask(title: Int, about: Int? = null, onOwner: () -> Unit) {
        if (asking != null) return
        val prompt = BiometricPrompt.Builder(activity).setTitle(activity.getString(title)).setConfirmationRequired(false)
        if (about != null) prompt.setDescription(activity.getString(about))
        if (Build.VERSION.SDK_INT >= 30) {
            prompt.setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            prompt.setDeviceCredentialAllowed(true)
        }
        val signal = CancellationSignal()
        asking = signal
        prompt.build().authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                asking = null
                if (!activity.isDestroyed) onOwner()
            }

            override fun onAuthenticationError(code: Int, message: CharSequence?) {
                asking = null
                val isCancelled = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                if (!isCancelled && !activity.isDestroyed && message != null) Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        })
    }

    /** When its activity goes away. */
    fun cancel() {
        asking?.cancel()
    }
}
