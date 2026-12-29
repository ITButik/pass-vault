package com.itbutik.passvault.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.text.Collator

/** How an item opens. [code] is saved and tied into the encryption, so never change one. */
enum class ItemLock(val code: String, val fingerprint: Boolean = false, val uniqueKey: Boolean = false) {
    STANDARD("standard"),
    /** With the master password as backup. */
    FINGERPRINT("fingerprint", fingerprint = true),
    /** With a unique key as backup. */
    FINGERPRINT_UNIQUE("fingerprint-unique", fingerprint = true, uniqueKey = true),
    MASTER("master"),
    UNIQUE("unique", uniqueKey = true);

    companion object { fun of(code: String) = entries.firstOrNull { it.code == code } }
}

/** What the phone stores for one item. Only the ID, lock, dates and salt are readable (see "Data stored on the phone"). */
data class ItemRecord(
    val id: String, val lock: String, val createdAt: Long, val updatedAt: Long,
    /** Title, type and nickname, encrypted with the vault key (S10). */
    val summary: ByteArray,
    /** The item's own random key, encrypted by its lock (S1). */
    val itemKey: ByteArray,
    /** Every field, encrypted with the item's own key. */
    val contents: ByteArray,
    /** A second copy of the item key, behind the unique key, for Fingerprint items with a unique key backup (S5). */
    val backupKey: ByteArray? = null,
    val salt: ByteArray? = null, val kdf: KdfParams? = null,
    val fingerprintId: String? = null,
    /** Wrong unique keys, counted for each item (S17). */
    val attempts: Attempts = Attempts(),
)
/** The part of a record that the list needs, so 1,000 items load quickly (Q1). */
class ItemHead(val id: String, val lock: String, val summary: ByteArray)

/** Each save must be all-or-nothing (Q2). */
interface ItemStore {
    fun heads(): List<ItemHead>
    fun item(id: String): ItemRecord?
    fun saveItem(record: ItemRecord)
    fun deleteItem(id: String)
}

data class Field(val name: String, val kind: FieldKind, val value: String, /** Added by the user to this item only (T6). */ val extra: Boolean = false)

/** An opened item. It carries its type's name, icon and field kinds, so it stays complete if the type is deleted (T8). */
data class ItemContent(val title: String, val typeId: String, val typeName: String, val icon: String, val fields: List<Field>, val notes: String = "")

/** An item whose lock has been satisfied. Holds its key so that edits can be saved. Call [close] when done (S16). */
class OpenItem internal constructor(
    val id: String, val lock: ItemLock, val content: ItemContent, val hidden: Boolean, val nickname: String,
    internal val key: Key256,
    /** Set when the master password opened a Fingerprint item, so that fingerprint can be turned back on (L6). */
    internal val fingerprintKey: Key256? = null,
) { fun close() { key.wipe(); fingerprintKey?.wipe() } }

/** One line in the list. A hidden item gives away neither its title nor its type (F12). */
data class ListedItem(val id: String, val title: String, val typeId: String, val typeName: String, val icon: String, val hidden: Boolean, val lock: ItemLock? = ItemLock.STANDARD, val damaged: Boolean = false)

/** The answer to a typed password or key, with the result when it was right. */
class Tried<T>(val attempt: Attempt, val value: T?)

/** A key made from a unique key the user typed. */
class UniqueKey internal constructor(internal val kdf: KdfParams, internal val salt: ByteArray, internal val key: Key256) { fun close() = key.wipe() }

/** Everything needed to put a lock on an item. [close] clears its keys. */
class NewLock private constructor(val lock: ItemLock, internal val key: Key256?, internal val unique: UniqueKey?) {
    fun close() { key?.wipe(); unique?.close() }
    companion object {
        fun standard() = NewLock(ItemLock.STANDARD, null, null)
        fun unique(key: UniqueKey) = NewLock(ItemLock.UNIQUE, null, key)
        /** [fingerprintKey] comes from [Items.fingerprintKeyFromScan], [Items.fingerprintKeyFromMaster] or [Items.newFingerprintKey]. */
        fun fingerprint(fingerprintKey: Key256) = NewLock(ItemLock.FINGERPRINT, fingerprintKey, null)
        /** L2: a Fingerprint item always has a backup. */
        fun fingerprint(fingerprintKey: Key256, backup: UniqueKey) = NewLock(ItemLock.FINGERPRINT_UNIQUE, fingerprintKey, backup)
        internal fun master(masterLockKey: Key256) = NewLock(ItemLock.MASTER, masterLockKey, null)
    }
}

/** The phone's fingerprint key no longer works, so the item needs its backup (L6). */
class FingerprintLostException : Exception("Fingerprint key no longer works")
/** The new unique key is the same as the master password (L7). */
class SameAsMasterException : Exception()
/** Too many unique keys were tried in a row. The user must type the master password first. */
class TooManyKeysException : Exception()

/** Adds, lists, opens and deletes items. The vault must be open. Call it off the main thread, except where noted. */
class Items(private val vault: Vault, private val store: ItemStore, private val now: () -> Long = System::currentTimeMillis) {

    /** Sorted by title (F10). One damaged item never hides the others. */
    fun list(): List<ListedItem> = vault.withVaultKey { vk ->
        val order = Collator.getInstance()
        store.heads().map { head ->
            val lock = ItemLock.of(head.lock)
            try {
                if (lock == null) throw WrongKeyException()
                Codec.summary(head.id, openWiped(vk, head.summary, ctx(head.id, SUMMARY))).copy(lock = lock)
            } catch (e: WrongKeyException) {
                ListedItem(head.id, "Damaged item", "", "", "", hidden = false, lock = lock, damaged = true)
            }
        }.sortedWith { a, b -> order.compare(a.title, b.title) }
    }

    // ---- opening. Each throws WrongKeyException when the saved item was altered or damaged (S8). ----

    /** A Standard item. Null when it no longer exists. */
    fun open(id: String): OpenItem? = vault.withVaultKey { vk ->
        val r = store.item(id) ?: return@withVaultKey null
        check(lockOf(r) == ItemLock.STANDARD) { "This item has its own lock" }
        read(vk, r, unwrap(vk, r.itemKey, r))
    }

    /** A Master password item, or a Fingerprint item with that backup. */
    fun openWithMaster(id: String, master: CharArray): Tried<OpenItem> {
        val r = checkNotNull(store.item(id)) { "This item no longer exists" }
        var item: OpenItem? = null
        val attempt = vault.useMasterLockKey(master) { mlk ->
            item = vault.withVaultKey { vk ->
                when (lockOf(r)) {
                    ItemLock.MASTER -> read(vk, r, unwrap(mlk, r.itemKey, r))
                    ItemLock.FINGERPRINT -> {
                        val fk = sharedFingerprintKey(mlk) ?: throw WrongKeyException()
                        try { read(vk, r, unwrap(fk, r.itemKey, r), fk) } catch (e: WrongKeyException) { fk.wipe(); throw e }
                    }
                    else -> error("The master password doesn't open this item")
                }
            }
        }
        return Tried(attempt, item)
    }

    /** A Unique key item, or a Fingerprint item with that backup. Wrong keys are counted for each item (S17). */
    fun openWithUniqueKey(id: String, typed: CharArray): Tried<OpenItem> = vault.withVaultKey { vk ->
        val r = anchored(checkNotNull(store.item(id)) { "This item no longer exists" })
        val lock = lockOf(r)
        check(lock.uniqueKey) { "This item has no unique key" }
        val wait = r.attempts.remainingMs(vault.clockNow)
        if (wait > 0) return@withVaultKey Tried(Attempt.Wait(wait), null)
        // The outer layer needs only the vault key, so failing here means damage and not a wrong key.
        val inner = Crypto.open(vk, (if (lock == ItemLock.UNIQUE) r.itemKey else r.backupKey) ?: throw WrongKeyException(), ctx(id, OUTER))
        val salt = r.salt ?: throw WrongKeyException(); val kdf = r.kdf ?: throw WrongKeyException()
        // Saved before checking, so closing the app mid-check can't give free tries.
        val failed = r.attempts.plusFailure(vault.clockNow)
        remember(r.copy(attempts = failed))
        val derived = Crypto.deriveKey(typed, salt, kdf)
        val key = try {
            Key256.of(Crypto.open(derived, inner, ctx(id, INNER)))
        } catch (e: WrongKeyException) {
            val shown = failed.copy(startedAt = vault.clockNow.sinceBootMs)
            remember(r.copy(attempts = shown))
            return@withVaultKey Tried(Attempt.Wrong(shown.triesBeforeWait, shown.waitMs), null)
        } finally { derived.wipe() }
        remember(r.copy(attempts = Attempts()))
        Tried(Attempt.Success, read(vk, r, key))
    }

    /** [open] decrypts with the hardware key that a scan just released. One scan opens one item. */
    fun openWithFingerprint(id: String, open: (ByteArray) -> ByteArray): OpenItem = vault.withVaultKey { vk ->
        val r = checkNotNull(store.item(id)) { "This item no longer exists" }
        val fk = fingerprintKeyFromScan(lockOf(r), open)
        try { read(vk, r, unwrap(fk, r.itemKey, r)) } finally { fk.wipe() }
    }

    // ---- wrong unique keys ----

    private val waits = java.util.concurrent.ConcurrentHashMap<String, Attempts>()

    /** Call before asking for a unique key, so that [uniqueKeyWaitMs] knows this item. */
    fun prepareUniqueKey(id: String) { vault.withVaultKey { store.item(id)?.let(::anchored) } }
    /** Safe on the main thread. */
    fun uniqueKeyWaitMs(id: String) = waits[id]?.remainingMs(vault.clockNow) ?: 0

    /** A wait that began before a phone restart starts again, so that it can run out. */
    private fun anchored(r: ItemRecord): ItemRecord {
        val a = r.attempts.afterRestart(vault.clockNow)
        waits[r.id] = a
        return if (a == r.attempts) r else r.copy(attempts = a).also(::remember)
    }
    private fun remember(r: ItemRecord) { store.saveItem(r); waits[r.id] = r.attempts }

    // ---- the keys behind Fingerprint items ----

    /** The fingerprint key for this kind of item, as sealed by the phone's hardware. Null when it must be turned on first. Safe on the main thread. */
    fun sealedFingerprintKey(lock: ItemLock): ByteArray? = vault.savedHeader.run { if (lock == ItemLock.FINGERPRINT) fingerprintItemKey else fingerprintUniqueKey }

    /** The same for one saved item. Null means it needs its backup now (L6). */
    fun sealedFingerprintKey(id: String): ByteArray? {
        val r = store.item(id) ?: return null
        val lock = lockOf(r)
        if (lock == ItemLock.FINGERPRINT_UNIQUE && r.fingerprintId != vault.savedHeader.fingerprintUniqueId) return null
        return sealedFingerprintKey(lock)
    }

    /** Items use fingerprint with a master password backup, but it stopped working (L6). */
    val masterBackupIsOff get() = vault.savedHeader.run { fingerprintItemKeyBackup != null && fingerprintItemKey == null }

    fun fingerprintKeyFromScan(lock: ItemLock, open: (ByteArray) -> ByteArray): Key256 {
        val sealed = sealedFingerprintKey(lock) ?: throw FingerprintLostException()
        return try { Key256.of(open(sealed)) } catch (e: java.security.GeneralSecurityException) { throw FingerprintLostException() } catch (e: WrongKeyException) { throw FingerprintLostException() }
    }

    /** For items with a master password backup. Makes the key the first time. */
    fun fingerprintKeyFromMaster(master: CharArray): Tried<Key256> {
        var key: Key256? = null
        val attempt = vault.useMasterLockKey(master) { mlk ->
            key = sharedFingerprintKey(mlk) ?: Key256.random().also { fk ->
                vault.changeHeader { it.copy(fingerprintItemKeyBackup = Crypto.seal(mlk, fk.raw(), SHARED)) }
            }
        }
        return Tried(attempt, key)
    }
    /** For items with a unique key backup, when no such key is in use. */
    fun newFingerprintKey() = Key256.random()

    /** [seal] encrypts with the hardware key that a scan just released. */
    fun turnOnFingerprint(lock: ItemLock, key: Key256, seal: (ByteArray) -> ByteArray) {
        val sealed = seal(key.raw())
        vault.changeHeader { if (lock == ItemLock.FINGERPRINT) it.copy(fingerprintItemKey = sealed) else it.copy(fingerprintUniqueKey = sealed, fingerprintUniqueId = newId()) }
    }

    /** L6, master password backup: turns fingerprint back on for every such item. [item] was just opened by master password. */
    fun turnOnFingerprint(item: OpenItem, seal: (ByteArray) -> ByteArray) = turnOnFingerprint(ItemLock.FINGERPRINT, checkNotNull(item.fingerprintKey), seal)

    /** L6, unique key backup: turns fingerprint back on for this item only. [item] was just opened by its unique key. */
    fun reconnectFingerprint(item: OpenItem, key: Key256) = vault.withVaultKey {
        val r = checkNotNull(store.item(item.id)) { "This item no longer exists" }
        check(lockOf(r) == ItemLock.FINGERPRINT_UNIQUE)
        store.saveItem(r.copy(itemKey = Crypto.seal(key, item.key.raw(), keyCtx(r.id, ItemLock.FINGERPRINT_UNIQUE)), fingerprintId = vault.savedHeader.fingerprintUniqueId))
    }

    internal fun sharedFingerprintKey(mlk: Key256) = vault.savedHeader.fingerprintItemKeyBackup?.let { Key256.of(Crypto.open(mlk, it, SHARED)) }

    internal fun sealShared(mlk: Key256, fk: Key256) = Crypto.seal(mlk, fk.raw(), SHARED)

    // ---- backup ----

    /** Throws [WrongKeyException] when the item couldn't be restored. Contents behind a unique key can't be checked without that key. */
    internal fun verify(r: ItemRecord, vk: Key256, mlk: Key256, fk: Key256?) {
        Codec.summary(r.id, openWiped(vk, r.summary, ctx(r.id, SUMMARY)))
        val lock = lockOf(r)
        if (lock.uniqueKey) { Crypto.open(vk, unique(r), ctx(r.id, OUTER)); if (r.salt == null || r.kdf == null) throw WrongKeyException(); return }
        val key = unwrap(by(lock, vk, mlk, fk), r.itemKey, r)
        try { Codec.contents(openWiped(key, r.contents, ctx(r.id, CONTENTS))) } finally { key.wipe() }
    }

    /** Takes an item out of a backup's keys and puts it behind this phone's. The item's own key, and a unique key around it, stay as they are. */
    internal fun relock(r: ItemRecord, b: OpenBackup, vk: Key256, mlk: Key256, fk: Key256?): ItemRecord {
        val lock = lockOf(r)
        val summary = sealWiped(vk, Crypto.open(b.vaultKey, r.summary, ctx(r.id, SUMMARY)), ctx(r.id, SUMMARY))
        val new = r.copy(summary = summary, fingerprintId = null, attempts = Attempts())
        if (lock.uniqueKey) {
            val outer = Crypto.seal(vk, Crypto.open(b.vaultKey, unique(r), ctx(r.id, OUTER)), ctx(r.id, OUTER))
            return if (lock == ItemLock.UNIQUE) new.copy(itemKey = outer) else new.copy(itemKey = ByteArray(0), backupKey = outer)
        }
        return new.copy(itemKey = sealWiped(by(lock, vk, mlk, fk), Crypto.open(by(lock, b.vaultKey, b.masterLockKey, b.fingerprintKey), r.itemKey, keyCtx(r.id, lock)), keyCtx(r.id, lock)))
    }

    private fun unique(r: ItemRecord) = (if (r.lock == ItemLock.UNIQUE.code) r.itemKey else r.backupKey) ?: throw WrongKeyException()
    private fun by(lock: ItemLock, vk: Key256, mlk: Key256, fk: Key256?) = when (lock) { ItemLock.STANDARD -> vk; ItemLock.MASTER -> mlk; else -> fk ?: throw WrongKeyException() }
    internal fun forgetWaits() = waits.clear()

    // ---- choosing a lock and saving ----

    fun masterLock(master: CharArray): Tried<NewLock> {
        var lock: NewLock? = null
        val attempt = vault.useMasterLockKey(master) { lock = NewLock.master(it.copy()) }
        return Tried(attempt, lock)
    }

    /** Throws [SameAsMasterException] (L7). Check [Rules.checkUnique] first. */
    fun uniqueKey(typed: CharArray): UniqueKey {
        when (vault.isMasterPassword(typed)) { null -> throw TooManyKeysException(); true -> throw SameAsMasterException(); false -> {} }
        val salt = Crypto.randomBytes(Crypto.SALT_SIZE)
        return UniqueKey(vault.kdfNow, salt, Crypto.deriveKey(typed, salt, vault.kdfNow))
    }

    /**
     * Adds an item, or saves changes to an open one. With no [lock], the item keeps the one it has, so nothing is asked for again.
     * A new lock always comes with a new item key, so nothing that opened the item before can open it now.
     */
    fun save(item: OpenItem?, content: ItemContent, hidden: Boolean = false, nickname: String = "", lock: NewLock? = null): OpenItem = vault.withVaultKey { vk ->
        val id = item?.id ?: newId()
        val old = item?.let { checkNotNull(store.item(id)) { "This item no longer exists" } }
        val time = now()
        val change = lock ?: if (item == null) NewLock.standard() else null
        val key = if (change == null) item!!.key.copy() else Key256.random()
        try {
            val summary = sealWiped(vk, Codec.summary(content, hidden, nickname.trim()), ctx(id, SUMMARY))
            val contents = sealWiped(key, Codec.contents(content), ctx(id, CONTENTS))
            store.saveItem(if (change == null) old!!.copy(updatedAt = time, summary = summary, contents = contents) else locked(vk, id, key, change, old?.createdAt ?: time, time, summary, contents))
            if (change != null) waits.remove(id)
            OpenItem(id, change?.lock ?: item!!.lock, content, hidden, if (hidden) nickname.trim() else "", key)
        } catch (e: Throwable) { key.wipe(); throw e }
    }

    private fun locked(vk: Key256, id: String, key: Key256, new: NewLock, created: Long, updated: Long, summary: ByteArray, contents: ByteArray): ItemRecord {
        // S5: the unique key is the inner layer and the vault key the outer one, so both are needed.
        val twice = new.unique?.let { u -> Crypto.seal(vk, Crypto.seal(u.key, key.raw(), ctx(id, INNER)), ctx(id, OUTER)) }
        val main = when (new.lock) {
            ItemLock.UNIQUE -> twice!!
            ItemLock.STANDARD -> Crypto.seal(vk, key.raw(), keyCtx(id, new.lock))
            else -> Crypto.seal(new.key!!, key.raw(), keyCtx(id, new.lock))
        }
        val both = new.lock == ItemLock.FINGERPRINT_UNIQUE
        return ItemRecord(id, new.lock.code, created, updated, summary, main, contents, if (both) twice else null, new.unique?.salt, new.unique?.kdf, if (both) vault.savedHeader.fingerprintUniqueId else null)
    }

    // ---- deleting ----

    fun delete(id: String) = vault.withVaultKey {
        check(store.item(id)?.lock.let { it == null || it == ItemLock.STANDARD.code }) { "A locked item needs the master password to delete" }
        store.deleteItem(id)
    }
    /** L10: works for any item, so a forgotten unique key never leaves one stuck in the list. */
    fun delete(id: String, master: CharArray): Attempt = vault.useMasterLockKey(master) { store.deleteItem(id); waits.remove(id) }

    // ---- inside ----

    private fun newId() = Crypto.randomBytes(16).joinToString("") { "%02x".format(it) }
    private fun lockOf(r: ItemRecord) = ItemLock.of(r.lock) ?: throw WrongKeyException()
    private fun unwrap(by: Key256, sealed: ByteArray, r: ItemRecord) = Key256.of(Crypto.open(by, sealed, keyCtx(r.id, lockOf(r))))

    /** Takes over [key], and clears it if the item can't be read. */
    private fun read(vk: Key256, r: ItemRecord, key: Key256, fingerprintKey: Key256? = null): OpenItem = try {
        val listed = Codec.summary(r.id, openWiped(vk, r.summary, ctx(r.id, SUMMARY)))
        val content = Codec.contents(openWiped(key, r.contents, ctx(r.id, CONTENTS)))
        OpenItem(r.id, lockOf(r), content, listed.hidden, if (listed.hidden && listed.title != HIDDEN) listed.title else "", key, fingerprintKey)
    } catch (e: Throwable) { key.wipe(); throw e }

    private fun <T> openWiped(key: Key256, sealed: ByteArray, context: String, read: (ByteArray) -> T): T {
        val plain = Crypto.open(key, sealed, context)
        try { return read(plain) } finally { plain.fill(0) }
    }
    private fun openWiped(key: Key256, sealed: ByteArray, context: String) = Opened { read -> openWiped(key, sealed, context, read) }
    private fun sealWiped(key: Key256, plain: ByteArray, context: String) = try { Crypto.seal(key, plain, context) } finally { plain.fill(0) }

    companion object {
        const val HIDDEN = "Hidden item"
        const val MAX_EXTRA = 20
        private const val SUMMARY = "summary"
        private const val CONTENTS = "contents"
        private const val INNER = "key/unique-inner"
        private const val OUTER = "key/unique-outer"
        private const val SHARED = "passvault/${Vault.FORMAT}/fingerprint/item-key"
        // S9: ties each piece to its item, its purpose and the format version.
        private fun ctx(id: String, what: String) = "passvault/${Vault.FORMAT}/item/$id/$what"
        // The lock is part of it too, so nobody can relabel a locked item as Standard.
        private fun keyCtx(id: String, lock: ItemLock) = ctx(id, "key/${lock.code}")
    }
}

/** Decrypted bytes that are cleared as soon as they have been read (S16). */
internal fun interface Opened { fun bytes(read: (ByteArray) -> Any): Any }

/** Turns items into bytes and back. Starts with a version, so later versions can read older items (S11). */
internal object Codec {
    private const val VERSION = 1

    fun summary(c: ItemContent, hidden: Boolean, nickname: String) = write {
        writeBoolean(hidden)
        // S10: a hidden item's real title and type are saved only inside its own encryption.
        if (hidden) text(nickname) else { text(c.title); text(c.typeId); text(c.typeName); text(c.icon) }
    }
    fun summary(id: String, from: Opened): ListedItem = read(from) {
        if (readBoolean()) ListedItem(id, text().ifEmpty { Items.HIDDEN }, "", "", "", hidden = true)
        else ListedItem(id, text(), text(), text(), text(), hidden = false)
    }

    fun contents(c: ItemContent) = write {
        text(c.title); text(c.typeId); text(c.typeName); text(c.icon); text(c.notes)
        writeInt(c.fields.size)
        c.fields.forEach { text(it.name); text(it.kind.code); text(it.value); writeBoolean(it.extra) }
    }
    fun contents(from: Opened): ItemContent = read(from) {
        val title = text(); val typeId = text(); val typeName = text(); val icon = text(); val notes = text()
        ItemContent(title, typeId, typeName, icon, List(count()) { Field(text(), FieldKind.of(text()), text(), readBoolean()) }, notes)
    }

    fun type(t: ItemType) = write {
        text(t.name); text(t.icon); writeInt(t.fields.size)
        t.fields.forEach { f -> text(f.name); text(f.kind.code); writeBoolean(f.required); writeBoolean(f.more); writeInt(f.choices.size); f.choices.forEach { text(it) } }
    }
    fun type(id: String, plain: ByteArray): ItemType = read({ it(plain) }) {
        ItemType(id, text(), text(), List(count()) { FieldSpec(text(), FieldKind.of(text()), readBoolean(), readBoolean(), List(count()) { text() }) })
    }

    private fun write(body: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).apply { writeByte(VERSION); body(); flush() } }.toByteArray()

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> read(from: Opened, body: DataInputStream.() -> T): T = from.bytes { b ->
        try {
            DataInputStream(b.inputStream()).run { if (readByte().toInt() != VERSION) throw WrongKeyException(); body() }
        } catch (e: IOException) { throw WrongKeyException() }
    } as T

    private fun DataOutputStream.text(s: String) { val b = s.toByteArray(); writeInt(b.size); write(b); b.fill(0) }
    /** A crafted backup must not be able to ask for a huge list. */
    private fun DataInputStream.count() = readInt().also { if (it < 0 || it > available()) throw IOException("Bad count") }
    private fun DataInputStream.text(): String {
        val n = readInt()
        if (n < 0 || n > available()) throw IOException("Bad length")
        return ByteArray(n).also(::readFully).let { b -> String(b).also { b.fill(0) } }
    }
}
