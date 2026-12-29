package com.itbutik.passvault.device

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.itbutik.passvault.FingerprintPort
import com.itbutik.passvault.FingerprintStatus
import com.itbutik.passvault.ScanEnd
import com.itbutik.passvault.core.FingerprintUse
import javax.crypto.Cipher

/** Android's own fingerprint box. A "yes" counts only if it also releases the hardware key (S15). */
class AndroidFingerprint(private val activity: FragmentActivity) : FingerprintPort {
    override fun status() = when (BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> FingerprintStatus.READY
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> FingerprintStatus.NOT_SET_UP
        else -> FingerprintStatus.UNAVAILABLE
    }

    override fun works(use: FingerprintUse, sealed: ByteArray) = runCatching { FingerprintKey.of(use).forUnlocking(sealed) != null }.getOrDefault(true)

    override fun turnOn(use: FingerprintUse, title: String, onReleased: (seal: (ByteArray) -> ByteArray) -> Unit, onFail: (ScanEnd) -> Unit) {
        val key = FingerprintKey.of(use)
        val cipher = runCatching { key.forTurningOn() }.getOrElse { return onFail(ScanEnd("This phone couldn’t create a fingerprint key.")) }
        ask(title, "Cancel", cipher, { c -> onReleased { key.seal(c, it) } }, onFail)
    }

    override fun unlock(use: FingerprintUse, title: String, other: String, sealed: ByteArray, onReleased: (open: (ByteArray) -> ByteArray) -> Unit, onChanged: () -> Unit, onFail: (ScanEnd) -> Unit) {
        val key = FingerprintKey.of(use)
        val cipher = runCatching { key.forUnlocking(sealed) }.getOrElse { return onFail(ScanEnd("Fingerprint didn’t work.")) } ?: return onChanged()
        ask(title, other, cipher, { c -> onReleased { key.open(c, it) } }, onFail)
    }

    private fun ask(title: String, other: String, cipher: Cipher, onOk: (Cipher) -> Unit, onFail: (ScanEnd) -> Unit) {
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                result.cryptoObject?.cipher?.let(onOk) ?: onFail(ScanEnd("Fingerprint didn’t work."))
            }
            override fun onAuthenticationError(code: Int, text: CharSequence) = onFail(when (code) {
                BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED -> ScanEnd(null, useOther = false)
                BiometricPrompt.ERROR_NEGATIVE_BUTTON -> ScanEnd(null)
                BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> ScanEnd("Too many fingerprint tries.")
                else -> ScanEnd("Fingerprint didn’t work.")
            })
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText(other)
                .setAllowedAuthenticators(BIOMETRIC_STRONG).setConfirmationRequired(false).build(),
            BiometricPrompt.CryptoObject(cipher),
        )
    }
}
