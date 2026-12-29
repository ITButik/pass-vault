package com.itbutik.passvault.device

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.itbutik.passvault.core.DeviceClock
import com.itbutik.passvault.core.FingerprintUse
import com.itbutik.passvault.core.HardwareKey
import com.itbutik.passvault.core.WrongKeyException
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidClock(context: Context) : DeviceClock {
    override val bootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    override val sinceBootMs get() = SystemClock.elapsedRealtime()
}

/** AES keys inside Android Keystore. They never leave the phone's secure hardware. */
private object Keystore {
    private const val PROVIDER = "AndroidKeyStore"
    private val store get() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    fun find(alias: String) = store.getKey(alias, null) as SecretKey?
    fun delete(alias: String) = store.deleteEntry(alias)

    /** Uses the separate StrongBox chip where the phone has one. Some phones report its absence or a fault as another ProviderException. */
    fun create(alias: String, extra: KeyGenParameterSpec.Builder.() -> Unit = {}): SecretKey {
        fun make(strongBox: Boolean): SecretKey {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setIsStrongBoxBacked(strongBox).apply(extra).build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
        }
        return try { make(true) } catch (e: ProviderException) { make(false) }
    }
}

private const val NONCE = 12
private fun decryptCipher(key: SecretKey, sealed: ByteArray) =
    Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, NONCE)) }
private fun encryptCipher(key: SecretKey) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }

/** Ties the short recovery code to this phone (S4). */
class RecoveryHardwareKey : HardwareKey {
    override fun seal(plain: ByteArray, context: String): ByteArray {
        val c = encryptCipher(Keystore.find(ALIAS) ?: Keystore.create(ALIAS))
        c.updateAAD(context.toByteArray())
        return c.iv + c.doFinal(plain)
    }

    override fun open(sealed: ByteArray, context: String): ByteArray = try {
        val c = decryptCipher(Keystore.find(ALIAS) ?: throw WrongKeyException(), sealed)
        c.updateAAD(context.toByteArray())
        c.doFinal(sealed, NONCE, sealed.size - NONCE)
    } catch (e: GeneralSecurityException) {
        throw WrongKeyException()
    }

    fun delete() = Keystore.delete(ALIAS)
    private companion object { const val ALIAS = "recovery" }
}

/** Each needs a new strong-biometric scan for every use, and stops for good when a fingerprint is added (S14). */
enum class FingerprintKey(private val alias: String, what: String) {
    APP("fingerprint-app", "vault-key"), MASTER_BACKUP("fingerprint-items", "item-key"), UNIQUE_BACKUP("fingerprint-unique", "unique-key");

    private val context = "passvault/1/fingerprint/$what".toByteArray()

    fun forTurningOn(): Cipher = encryptCipher(Keystore.create(alias) {
        setUserAuthenticationRequired(true)
        setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        setInvalidatedByBiometricEnrollment(true)
    })

    /** Null when the key was cancelled because fingerprints on the phone changed. */
    fun forUnlocking(sealed: ByteArray): Cipher? = try {
        Keystore.find(alias)?.let { decryptCipher(it, sealed) }
    } catch (e: KeyPermanentlyInvalidatedException) { null } catch (e: java.security.UnrecoverableKeyException) { null }

    fun seal(c: Cipher, plain: ByteArray): ByteArray { c.updateAAD(context); return c.iv + c.doFinal(plain) }
    fun open(c: Cipher, sealed: ByteArray): ByteArray { c.updateAAD(context); return c.doFinal(sealed, NONCE, sealed.size - NONCE) }

    companion object {
        fun of(use: FingerprintUse) = valueOf(use.name)
        fun deleteAll() = entries.forEach { Keystore.delete(it.alias) }
    }
}

/** A simple check for a rooted phone. It can be fooled, so it only warns (S23). */
fun looksRooted(): Boolean = Build.TAGS?.contains("test-keys") == true ||
    listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su", "/system/app/Superuser.apk", "/data/adb/magisk").any { runCatching { File(it).exists() }.getOrDefault(false) }
