package com.itbutik.passvault.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Swaps the whole vault in one step, so a failure or power cut leaves the old one (Q2, F20). */
interface BackupStore {
    fun replaceAll(header: VaultHeader, state: VaultState, items: List<ItemRecord>, types: List<TypeRecord>)
}

enum class BackupProblem { NOT_A_BACKUP, DAMAGED, NEWER_VERSION }
class BackupException(val problem: BackupProblem) : Exception(problem.name)

/** A finished backup, already encrypted. [leftOut] counts damaged items that couldn't be included. */
class BackupFile(val bytes: ByteArray, val items: Int, val leftOut: Int, val createdAt: Long)

/** A backup whose password was right. Holds its keys, so call [close] when done (S16). */
class OpenBackup internal constructor(
    val createdAt: Long, internal val records: List<ItemRecord>, internal val types: List<TypeRecord>,
    internal val vaultKey: Key256, internal val masterLockKey: Key256, internal val fingerprintKey: Key256?,
) {
    val items get() = records.size
    fun close() { vaultKey.wipe(); masterLockKey.wipe(); fingerprintKey?.wipe() }
}

/**
 * Makes and restores backup files.
 *
 * File: magic, format version, Argon2id settings, salt, encrypted body, SHA-256 of everything before it.
 * The checksum only tells a damaged file from a wrong password. The protection is the body's AES-GCM, which also covers the readable start.
 * Inside the body, items stay encrypted exactly as in the vault, and the keys that open them are encrypted once more by themselves.
 * Never included: fingerprint keys tied to the phone, the recovery code's copies of keys, and wrong-attempt counters.
 */
class Backups(private val vault: Vault, private val items: Items, private val itemStore: ItemStore, private val typeStore: TypeStore, private val store: BackupStore, private val now: () -> Long = System::currentTimeMillis) {

    /** F16: [master] approves the backup. The file opens with [password], or with the master password when that is null. */
    fun make(master: CharArray, password: CharArray?): Tried<BackupFile> {
        val opensWith = password ?: master.clone()
        var file: BackupFile? = null
        val attempt = vault.useMasterLockKey(master) { mlk -> file = vault.withVaultKey { vk -> build(vk, mlk, opensWith) } }
        return Tried(attempt, file)
    }

    private fun build(vk: Key256, mlk: Key256, password: CharArray): BackupFile {
        val fk = try { items.sharedFingerprintKey(mlk) } catch (e: WrongKeyException) { null }
        val salt = Crypto.randomBytes(Crypto.SALT_SIZE); val kdf = vault.kdfNow
        val key = Crypto.deriveKey(password, salt, kdf)
        try {
            val all = itemStore.heads().mapNotNull { itemStore.item(it.id) }
            // Checked now, because a damaged item found while restoring would come too late.
            val good = all.filter { r -> try { items.verify(r, vk, mlk, fk); true } catch (e: WrongKeyException) { false } }
            val types = typeStore.types().filter { t -> try { Types.open(vk, t); true } catch (e: WrongKeyException) { false } }
            val time = now()
            val start = bytes { write(MAGIC); writeByte(VERSION); settings(kdf); write(salt) }
            val body = bytes {
                writeLong(time)
                blob(sealKeys(key, listOfNotNull(vk, mlk, fk)))
                writeInt(types.size); types.forEach { writeUTF(it.id); blob(it.sealed) }
                writeInt(good.size); good.forEach { record(it) }
            }
            val sealed = start + Crypto.seal(key, body, BODY + Crypto.sha256(start).hex())
            return BackupFile(sealed + Crypto.sha256(sealed), good.size, all.size - good.size, time)
        } finally { key.wipe(); fk?.wipe() }
    }

    private fun sealKeys(by: Key256, keys: List<Key256>): ByteArray {
        val raw = ByteArray(keys.size * Key256.SIZE)
        try { keys.forEachIndexed { i, k -> k.raw().copyInto(raw, i * Key256.SIZE) }; return Crypto.seal(by, raw, KEYS) } finally { raw.fill(0) }
    }

    /** Says what is wrong with a file before a password is asked for. Throws [BackupException]. */
    fun check(file: ByteArray) {
        if (file.size < MAGIC.size + 1 || !file.copyOf(MAGIC.size).contentEquals(MAGIC)) throw BackupException(BackupProblem.NOT_A_BACKUP)
        if (file[MAGIC.size] > VERSION) throw BackupException(BackupProblem.NEWER_VERSION)
        val end = file.size - Crypto.SHA_SIZE
        if (file[MAGIC.size].toInt() != VERSION || end < START || !Crypto.sha256(file.copyOf(end)).contentEquals(file.copyOfRange(end, file.size)) || !sane(kdf(file))) throw BackupException(BackupProblem.DAMAGED)
    }

    /** Throws [WrongKeyException] for a wrong password, and [BackupException] for a bad file. Nothing in the vault changes. */
    fun open(file: ByteArray, password: CharArray): OpenBackup {
        check(file)
        val key = Crypto.deriveKey(password, file.copyOfRange(START - Crypto.SALT_SIZE, START), kdf(file))
        val keys = mutableListOf<Key256>()
        try {
            val body = Crypto.open(key, file.copyOfRange(START, file.size - Crypto.SHA_SIZE), BODY + Crypto.sha256(file.copyOf(START)).hex())
            return DataInputStream(body.inputStream()).run {
                val time = readLong()
                val raw = Crypto.open(key, blob(), KEYS)
                try { for (i in 0 until raw.size / Key256.SIZE) keys += Key256.of(raw.copyOfRange(i * Key256.SIZE, (i + 1) * Key256.SIZE)) } finally { raw.fill(0) }
                val types = List(count()) { TypeRecord(readUTF(), blob()) }
                OpenBackup(time, List(count()) { record() }, types, keys[0], keys[1], keys.getOrNull(2))
            }
        } catch (e: Exception) {
            keys.forEach { it.wipe() }
            throw if (e is IOException || e is IndexOutOfBoundsException) BackupException(BackupProblem.DAMAGED) else e
        } finally { key.wipe() }
    }

    /**
     * F19: replaces everything. [master] is this phone's current master password. The phone keeps its own vault and master-lock keys,
     * so its master password and recovery code stay the same, and each item is locked again with them.
     */
    fun restore(b: OpenBackup, master: CharArray): Attempt = vault.useMasterLockKey(master) { mlk ->
        vault.withVaultKey { vk ->
            val fk = if (b.records.any { it.lock == ItemLock.FINGERPRINT.code }) Key256.random() else null
            try {
                val records = b.records.map { items.relock(it, b, vk, mlk, fk) }
                val types = b.types.map { Types.seal(vk, Types.open(b.vaultKey, it)) }
                // F21: a new key behind Fingerprint items, so they need their backup until fingerprint is turned on again.
                val header = vault.savedHeader.copy(fingerprintItemKey = null, fingerprintItemKeyBackup = fk?.let { items.sealShared(mlk, it) }, fingerprintUniqueKey = null, fingerprintUniqueId = null)
                store.replaceAll(header, vault.state.copy(lastBackupAt = b.createdAt), records, types)
                items.forgetWaits()
            } finally { fk?.wipe() }
        }
    }

    // ---- the file's layout ----

    private fun kdf(file: ByteArray) = DataInputStream(file.inputStream(MAGIC.size + 1, SETTINGS)).run { KdfParams(readInt(), readInt(), readInt()) }
    /** Stops a changed file from using up all the phone's memory. */
    private fun sane(k: KdfParams) = k.threads in 1..16 && k.iterations in 1..20 && k.memoryKiB in 8 * k.threads..256 * 1024

    private fun bytes(body: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).apply(body).flush() }.toByteArray()
    private fun DataOutputStream.settings(k: KdfParams) { writeInt(k.memoryKiB); writeInt(k.iterations); writeInt(k.threads) }
    private fun DataOutputStream.blob(b: ByteArray?) { writeInt(b?.size ?: -1); b?.let(::write) }
    private fun DataInputStream.blobOrNull(): ByteArray? {
        val n = readInt(); if (n == -1) return null
        if (n < 0 || n > available()) throw IOException("Bad length")
        return ByteArray(n).also(::readFully)
    }
    private fun DataInputStream.blob() = blobOrNull() ?: throw IOException("Missing data")
    private fun DataInputStream.count() = readInt().also { if (it < 0 || it > available()) throw IOException("Bad count") }

    private fun DataOutputStream.record(r: ItemRecord) {
        writeUTF(r.id); writeUTF(r.lock); writeLong(r.createdAt); writeLong(r.updatedAt)
        blob(r.summary); blob(r.itemKey.takeUnless { r.lock == ItemLock.FINGERPRINT_UNIQUE.code }); blob(r.contents); blob(r.backupKey); blob(r.salt)
        writeBoolean(r.kdf != null); r.kdf?.let { settings(it) }
    }
    private fun DataInputStream.record() = ItemRecord(
        readUTF(), readUTF(), readLong(), readLong(), blob(), blobOrNull() ?: ByteArray(0), blob(), blobOrNull(), blobOrNull(),
        if (readBoolean()) KdfParams(readInt(), readInt(), readInt()).also { if (!sane(it)) throw IOException("Bad settings") } else null,
    )

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private companion object {
        val MAGIC = "PASSVAULT".toByteArray()
        const val VERSION = 1
        const val SETTINGS = 12
        val START = MAGIC.size + 1 + SETTINGS + Crypto.SALT_SIZE
        const val BODY = "passvault/${Vault.FORMAT}/backup/body/"
        const val KEYS = "passvault/${Vault.FORMAT}/backup/keys"
    }
}
