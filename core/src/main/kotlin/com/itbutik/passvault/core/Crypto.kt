package com.itbutik.passvault.core

import java.nio.CharBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/** Wrong key or altered data. The two can't be told apart, by design (S8). */
class WrongKeyException : Exception("Wrong key or altered data")

/** A 256-bit key held in memory. Call [wipe] as soon as it is no longer needed (S16). */
class Key256 internal constructor(private val bytes: ByteArray) {
    init { require(bytes.size == SIZE) { "Key must be 256 bits" } }

    private var wiped = false

    /** The raw key. Don't keep a reference: it is zeroed by [wipe]. */
    @Synchronized fun raw(): ByteArray { check(!wiped) { "Key was already cleared" }; return bytes }
    @Synchronized fun wipe() { bytes.fill(0); wiped = true }
    /** A separate copy, for something that outlives this key. */
    @Synchronized fun copy() = Key256(raw().clone())
    /** Copies the key in one step, so clearing it at the same moment can never leave data encrypted with half a key. */
    @Synchronized internal fun spec() = SecretKeySpec(raw(), "AES")

    companion object {
        const val SIZE = 32
        fun random() = Key256(Crypto.randomBytes(SIZE))
        /** Takes ownership of [bytes]. */
        fun of(bytes: ByteArray) = Key256(bytes)
    }
}

/** Argon2id settings, saved beside each salt so they can be raised later (S6, S11). */
data class KdfParams(val memoryKiB: Int, val iterations: Int, val threads: Int) {
    companion object { val DEFAULT = KdfParams(memoryKiB = 64 * 1024, iterations = 3, threads = 4) }
}

/** The only place that touches encryption primitives: AES-256-GCM (platform) and Argon2id (Bouncy Castle). */
object Crypto {
    const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    const val SHA_SIZE = 32
    /** Only for spotting damaged files. It protects nothing by itself. */
    fun sha256(data: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(data)

    fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

    /** Returns nonce + ciphertext + tag. [context] ties the result to its purpose (S9). */
    fun seal(key: Key256, plain: ByteArray, context: String): ByteArray {
        val nonce = randomBytes(NONCE_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key.spec(), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(context.toByteArray())
        return nonce + cipher.doFinal(plain)
    }

    fun open(key: Key256, sealed: ByteArray, context: String): ByteArray {
        if (sealed.size < NONCE_SIZE + TAG_BITS / 8) throw WrongKeyException()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key.spec(), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_SIZE))
            cipher.updateAAD(context.toByteArray())
            return cipher.doFinal(sealed, NONCE_SIZE, sealed.size - NONCE_SIZE)
        } catch (e: GeneralSecurityException) {
            throw WrongKeyException()
        }
    }

    /** Turns typed text into a key. The text is normalised so the same password works on every keyboard. */
    fun deriveKey(secret: CharArray, salt: ByteArray, params: KdfParams): Key256 {
        val text = Normalizer.normalize(CharBuffer.wrap(secret), Normalizer.Form.NFKC)
        return deriveKey(text.toByteArray(), salt, params)
    }

    internal fun deriveKey(
        secret: ByteArray, salt: ByteArray, params: KdfParams,
        pepper: ByteArray? = null, extra: ByteArray? = null,
    ): Key256 {
        val out = ByteArray(Key256.SIZE)
        try {
            val p = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(params.memoryKiB).withIterations(params.iterations).withParallelism(params.threads)
                .withSalt(salt).withSecret(pepper).withAdditional(extra).build()
            Argon2BytesGenerator().apply { init(p) }.generateBytes(secret, out)
        } finally {
            secret.fill(0)
        }
        return Key256.of(out)
    }
}
