package com.itbutik.passvault.device

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.itbutik.passvault.FingerprintPort
import com.itbutik.passvault.FingerprintStatus
import javax.crypto.Cipher

/** Android's own fingerprint box. A "yes" counts only if it also releases the hardware key (S15). */
class AndroidFingerprint(private val activity: FragmentActivity) : FingerprintPort {
    override fun status() = when (BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> FingerprintStatus.READY
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> FingerprintStatus.NOT_SET_UP
        else -> FingerprintStatus.UNAVAILABLE
    }

    override fun turnOn(onReleased: (seal: (ByteArray) -> ByteArray) -> Unit, onFail: (String?) -> Unit) {
        val cipher = runCatching { FingerprintKey.forTurningOn() }.getOrElse { return onFail("This phone couldn’t create a fingerprint key. Try again, or keep using your master password.") }
        ask("Turn on fingerprint", "Cancel", cipher, { c -> onReleased { FingerprintKey.seal(c, it) } }, onFail)
    }

    override fun unlock(sealed: ByteArray, onReleased: (open: (ByteArray) -> ByteArray) -> Unit, onChanged: () -> Unit, onFail: (String?) -> Unit) {
        val cipher = runCatching { FingerprintKey.forUnlocking(sealed) }.getOrElse { return onFail("Fingerprint didn’t work. Type your master password.") } ?: return onChanged()
        ask("Unlock Pass Vault", "Use master password", cipher, { c -> onReleased { FingerprintKey.open(c, it) } }, onFail)
    }

    private fun ask(title: String, cancel: String, cipher: Cipher, onOk: (Cipher) -> Unit, onFail: (String?) -> Unit) {
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                result.cryptoObject?.cipher?.let(onOk) ?: onFail("Fingerprint didn’t work. Type your master password.")
            }
            override fun onAuthenticationError(code: Int, text: CharSequence) = onFail(when (code) {
                BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED -> null
                BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> "Too many tries. Type your master password instead."
                else -> "Fingerprint didn’t work. Type your master password."
            })
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText(cancel)
                .setAllowedAuthenticators(BIOMETRIC_STRONG).setConfirmationRequired(false).build(),
            BiometricPrompt.CryptoObject(cipher),
        )
    }
}
