package com.itbutik.passvault.core

/** The vault key and master-lock key, encrypted with a key made from one typed secret (S3, S4). */
class PasswordSlot(val kdf: KdfParams, val salt: ByteArray, val vaultKey: ByteArray, val masterLockKey: ByteArray)

/** Everything saved about the vault itself. Holds no readable secrets. */
data class VaultHeader(
    val formatVersion: Int,
    val master: PasswordSlot,
    /** Its two keys are encrypted by the recovery code and then again by this phone's hardware key. */
    val recovery: PasswordSlot,
    /** The vault key, encrypted by the fingerprint-protected hardware key. Null when turned off. */
    val fingerprintVaultKey: ByteArray? = null,
    /** The key for Fingerprint items with a master password backup: once by a hardware key, once by the master-lock key (S3). */
    val fingerprintItemKey: ByteArray? = null,
    val fingerprintItemKeyBackup: ByteArray? = null,
    /** The separate key for Fingerprint items with a unique key backup. Only the hardware key protects it (S5). */
    val fingerprintUniqueKey: ByteArray? = null,
    /** Says which such key an item uses, because a new one is made after the phone's fingerprints change. */
    val fingerprintUniqueId: String? = null,
)

/** Settings that are not secret. */
data class VaultState(
    val masterAttempts: Attempts = Attempts(),
    val recoveryAttempts: Attempts = Attempts(),
    val autoLockMs: Long = 60_000,
    /** When the master password was last typed correctly (F4). */
    val masterTypedAt: Long = 0,
    val masterTypedBoot: Int = -1,
    /** When the last backup was saved. 0 for never (F17). */
    val lastBackupAt: Long = 0,
)

/** Each save must be all-or-nothing (Q2). */
interface VaultStore {
    fun header(): VaultHeader?
    fun saveHeader(header: VaultHeader)
    fun state(): VaultState
    fun saveState(state: VaultState)
}

/** An AES key that lives in this phone's secure hardware and can't be copied out. */
interface HardwareKey {
    fun seal(plain: ByteArray, context: String): ByteArray
    /** Throws [WrongKeyException] when the data was sealed on another phone or changed. */
    fun open(sealed: ByteArray, context: String): ByteArray
}

sealed interface Attempt {
    data object Success : Attempt
    /** [triesLeft] before a wait. [waitMs] is above 0 once waiting has begun. */
    data class Wrong(val triesLeft: Int, val waitMs: Long) : Attempt
    data class Wait(val waitMs: Long) : Attempt
    /** Too many wrong recovery codes: it works again after the master password is typed (S17). */
    data object RecoveryOff : Attempt
}

/** Each use has its own hardware key, so one scan never opens more than was asked for. */
enum class FingerprintUse { APP, MASTER_BACKUP, UNIQUE_BACKUP }

/**
 * The vault's rules: set up, unlock, recover and lock. Knows nothing about screens or Android.
 * Unlocking takes about a second on purpose, so call it off the main thread.
 */
class Vault(
    private val store: VaultStore,
    private val hardware: HardwareKey,
    private val clock: DeviceClock,
    private val kdf: KdfParams = KdfParams.DEFAULT,
) {
    @Volatile private var vaultKey: Key256? = null

    val exists: Boolean get() = store.header() != null
    val isUnlocked: Boolean get() = vaultKey != null
    val state: VaultState get() = store.state()

    @Synchronized
    fun create(master: CharArray, recoveryCode: CharArray) {
        check(!exists) { "A vault already exists" }
        val vk = Key256.random()
        val mlk = Key256.random()
        try {
            store.saveState(VaultState().typedNow())
            store.saveHeader(VaultHeader(FORMAT, slot(MASTER, master, vk, mlk), recoverySlot(recoveryCode, vk, mlk)))
            vaultKey = vk
        } finally {
            mlk.wipe()
        }
    }

    @Synchronized
    fun unlock(master: CharArray): Attempt = tryMaster(master) { vk, mlk -> mlk.wipe(); keep(vk) }

    /** Lends out the vault key. Locking waits until [use] is done, so the key is never cleared halfway. */
    @Synchronized
    internal fun <T> withVaultKey(use: (Key256) -> T): T = use(checkNotNull(vaultKey) { "Vault is locked" })

    /** Checks the master password, then lends out the master-lock key until [use] is done. The vault must already be open. */
    @Synchronized
    internal fun useMasterLockKey(master: CharArray, use: (Key256) -> Unit): Attempt {
        checkNotNull(vaultKey) { "Vault is locked" }
        return tryMaster(master) { vk, mlk -> keep(vk); try { use(mlk) } finally { mlk.wipe() } }
    }

    private var comparisons = 0

    /** L7. Limited, so choosing keys over and over can't be used to guess the master password without waiting. Null when over the limit. */
    @Synchronized
    internal fun isMasterPassword(text: CharArray): Boolean? {
        checkNotNull(vaultKey) { "Vault is locked" }
        if (++comparisons > MAX_COMPARISONS) return null
        return try { openSlot(MASTER, header().master, text).run { first.wipe(); second.wipe() }; true } catch (e: WrongKeyException) { false }
    }

    internal val clockNow get() = clock
    internal val kdfNow get() = kdf
    internal val savedHeader get() = header()
    @Synchronized
    internal fun changeHeader(change: (VaultHeader) -> VaultHeader) = store.saveHeader(change(header()))

    /** What the phone's hardware keys protect, as saved. Null when fingerprint is off for that use. */
    fun sealedFingerprint(use: FingerprintUse): ByteArray? = store.header()?.run {
        when (use) { FingerprintUse.APP -> fingerprintVaultKey; FingerprintUse.MASTER_BACKUP -> fingerprintItemKey; FingerprintUse.UNIQUE_BACKUP -> fingerprintUniqueKey }
    }

    /** For hardware keys that stopped working because the phone's fingerprints changed (L6). */
    @Synchronized
    fun forgetFingerprints(uses: Set<FingerprintUse> = FingerprintUse.entries.toSet()) = changeHeader { h ->
        h.copy(
            fingerprintVaultKey = h.fingerprintVaultKey.takeUnless { FingerprintUse.APP in uses },
            fingerprintItemKey = h.fingerprintItemKey.takeUnless { FingerprintUse.MASTER_BACKUP in uses },
            fingerprintUniqueKey = h.fingerprintUniqueKey.takeUnless { FingerprintUse.UNIQUE_BACKUP in uses },
            fingerprintUniqueId = h.fingerprintUniqueId.takeUnless { FingerprintUse.UNIQUE_BACKUP in uses },
        )
    }

    @Synchronized
    fun lock() { vaultKey?.wipe(); vaultKey = null }

    /** F7: only the two protected keys are encrypted again, so every item stays as it is. */
    @Synchronized
    fun changeMaster(current: CharArray, new: CharArray): Attempt = tryMaster(current) { vk, mlk ->
        val h = header()
        store.saveHeader(h.copy(master = slot(MASTER, new, vk, mlk)))
        mlk.wipe(); keep(vk)
    }

    /** F9. */
    @Synchronized
    fun changeRecoveryCode(master: CharArray, newCode: CharArray): Attempt = tryMaster(master) { vk, mlk ->
        val h = header()
        store.saveHeader(h.copy(recovery = recoverySlot(newCode, vk, mlk)))
        mlk.wipe(); keep(vk)
    }

    /** Asks for the master password without changing anything, for example before a sensitive setting. */
    @Synchronized
    fun confirmMaster(master: CharArray): Attempt = unlock(master)

    /** Checks the code only. Nothing changes and the vault stays locked until [recover]. */
    @Synchronized
    fun checkRecoveryCode(code: CharArray): Attempt = tryRecovery(code) { vk, mlk -> vk.wipe(); mlk.wipe() }

    /** F8: sets a new master password. The recovery code stays the same. */
    @Synchronized
    fun recover(code: CharArray, newMaster: CharArray): Attempt = tryRecovery(code) { vk, mlk ->
        store.saveHeader(header().copy(master = slot(MASTER, newMaster, vk, mlk)))
        store.saveState(store.state().copy(masterAttempts = Attempts()).typedNow())
        mlk.wipe(); keep(vk)
    }

    // ---- Fingerprint unlock for the app. The scan and hardware key are handled by the caller. ----

    val fingerprintOn: Boolean get() = store.header()?.fingerprintVaultKey != null

    /** F4: after a restart, and every 7 days, the master password is needed instead. */
    val fingerprintAllowedNow: Boolean
        get() {
            val s = store.state()
            val age = clock.sinceBootMs - s.masterTypedAt
            return fingerprintOn && s.masterTypedBoot == clock.bootCount && age in 0 until MASTER_EVERY_MS
        }

    /** [seal] encrypts with the hardware key that a successful scan just released (S15). */
    @Synchronized
    fun turnOnFingerprint(seal: (ByteArray) -> ByteArray) {
        val vk = checkNotNull(vaultKey) { "Vault is locked" }
        store.saveHeader(header().copy(fingerprintVaultKey = seal(vk.raw())))
    }

    @Synchronized
    fun turnOffFingerprint() { store.header()?.let { store.saveHeader(it.copy(fingerprintVaultKey = null)) } }

    fun fingerprintBlob(): ByteArray? = store.header()?.fingerprintVaultKey

    /** [open] must decrypt with the released hardware key; without it nothing opens. */
    @Synchronized
    fun unlockWithFingerprint(open: (ByteArray) -> ByteArray) {
        check(fingerprintAllowedNow) { "Master password needed" }
        keep(Key256.of(open(checkNotNull(fingerprintBlob()))))
    }

    @Synchronized
    fun setAutoLock(ms: Long) = store.saveState(store.state().copy(autoLockMs = ms))

    /** Call once a backup file has really been written. */
    @Synchronized
    fun backupSaved(at: Long) = store.saveState(store.state().copy(lastBackupAt = at))

    /** Call once at start-up, so a wait that began before a phone restart can run out. */
    @Synchronized
    fun onAppStart() {
        val s = store.state()
        val fixed = s.copy(masterAttempts = s.masterAttempts.afterRestart(clock), recoveryAttempts = s.recoveryAttempts.afterRestart(clock))
        if (fixed != s) store.saveState(fixed)
    }

    fun masterWaitMs() = store.state().masterAttempts.remainingMs(clock)
    fun recoveryWaitMs() = store.state().recoveryAttempts.remainingMs(clock)
    val recoveryOff: Boolean get() = store.state().recoveryAttempts.failures >= RECOVERY_LIMIT

    // ---- inside ----

    private fun header() = checkNotNull(store.header()) { "No vault" }
    private fun keep(vk: Key256) { vaultKey?.wipe(); vaultKey = vk }
    private fun VaultState.typedNow() = copy(masterTypedAt = clock.sinceBootMs, masterTypedBoot = clock.bootCount)

    private fun tryMaster(master: CharArray, onOpen: (Key256, Key256) -> Unit): Attempt {
        val before = store.state()
        val wait = before.masterAttempts.remainingMs(clock)
        if (wait > 0) return Attempt.Wait(wait)
        // The failure is saved before checking, so closing the app mid-check can't give free tries.
        val failed = before.masterAttempts.plusFailure(clock)
        store.saveState(before.copy(masterAttempts = failed))
        val (vk, mlk) = try {
            openSlot(MASTER, header().master, master)
        } catch (e: WrongKeyException) {
            // The wait starts when the answer is shown.
            val shown = failed.copy(startedAt = clock.sinceBootMs)
            store.saveState(before.copy(masterAttempts = shown))
            return Attempt.Wrong(shown.triesBeforeWait, shown.waitMs)
        }
        store.saveState(before.copy(masterAttempts = Attempts(), recoveryAttempts = Attempts()).typedNow())
        comparisons = 0
        onOpen(vk, mlk)
        return Attempt.Success
    }

    private fun tryRecovery(code: CharArray, onOpen: (Key256, Key256) -> Unit): Attempt {
        val before = store.state()
        if (recoveryOff) return Attempt.RecoveryOff
        val wait = before.recoveryAttempts.remainingMs(clock)
        if (wait > 0) return Attempt.Wait(wait)
        val failed = before.recoveryAttempts.plusFailure(clock)
        store.saveState(before.copy(recoveryAttempts = failed))
        val r = header().recovery
        val (vk, mlk) = try {
            val inner = PasswordSlot(r.kdf, r.salt, hardware.open(r.vaultKey, ctx(RECOVERY, VAULT_KEY)), hardware.open(r.masterLockKey, ctx(RECOVERY, LOCK_KEY)))
            openSlot(RECOVERY, inner, code)
        } catch (e: WrongKeyException) {
            val shown = failed.copy(startedAt = clock.sinceBootMs)
            store.saveState(before.copy(recoveryAttempts = shown))
            return if (shown.failures >= RECOVERY_LIMIT) Attempt.RecoveryOff else Attempt.Wrong(shown.triesBeforeWait, shown.waitMs)
        }
        store.saveState(before.copy(recoveryAttempts = Attempts()))
        onOpen(vk, mlk)
        return Attempt.Success
    }

    private fun slot(owner: String, secret: CharArray, vk: Key256, mlk: Key256): PasswordSlot {
        val salt = Crypto.randomBytes(Crypto.SALT_SIZE)
        val key = Crypto.deriveKey(secret, salt, kdf)
        try {
            return PasswordSlot(kdf, salt, Crypto.seal(key, vk.raw(), ctx(owner, VAULT_KEY)), Crypto.seal(key, mlk.raw(), ctx(owner, LOCK_KEY)))
        } finally { key.wipe() }
    }

    private fun recoverySlot(code: CharArray, vk: Key256, mlk: Key256): PasswordSlot {
        val s = slot(RECOVERY, code, vk, mlk)
        return PasswordSlot(s.kdf, s.salt, hardware.seal(s.vaultKey, ctx(RECOVERY, VAULT_KEY)), hardware.seal(s.masterLockKey, ctx(RECOVERY, LOCK_KEY)))
    }

    private fun openSlot(owner: String, s: PasswordSlot, secret: CharArray): Pair<Key256, Key256> {
        val key = Crypto.deriveKey(secret, s.salt, s.kdf)
        try {
            val vk = Key256.of(Crypto.open(key, s.vaultKey, ctx(owner, VAULT_KEY)))
            val mlk = Key256.of(Crypto.open(key, s.masterLockKey, ctx(owner, LOCK_KEY)))
            return vk to mlk
        } finally { key.wipe() }
    }

    companion object {
        const val FORMAT = 1
        const val RECOVERY_LIMIT = 10
        private const val MAX_COMPARISONS = 10
        const val MASTER_EVERY_MS = 7L * 24 * 3_600_000
        private const val MASTER = "master"
        private const val RECOVERY = "recovery"
        private const val VAULT_KEY = "vault-key"
        private const val LOCK_KEY = "master-lock-key"
        private fun ctx(owner: String, what: String) = "passvault/$FORMAT/$owner/$what"
    }
}
