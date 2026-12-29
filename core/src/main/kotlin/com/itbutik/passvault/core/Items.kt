package com.itbutik.passvault.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.text.Collator

/** How an item opens. [code] is saved and tied into the encryption, so never change one. */
enum class ItemLock(val code: String) { STANDARD("standard") }

/** What the phone stores for one item. Only the ID, lock and dates are readable (see "Data stored on the phone"). */
class ItemRecord(
    val id: String, val lock: String, val createdAt: Long, val updatedAt: Long,
    /** Title, type and nickname, encrypted with the vault key (S10). */
    val summary: ByteArray,
    /** The item's own random key, encrypted by its lock (S1). */
    val itemKey: ByteArray,
    /** Every field, encrypted with the item's own key. */
    val contents: ByteArray,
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

data class OpenItem(val id: String, val lock: ItemLock, val content: ItemContent, val hidden: Boolean, val nickname: String)

/** One line in the list. A hidden item gives away neither its title nor its type (F12). */
data class ListedItem(val id: String, val title: String, val typeId: String, val typeName: String, val icon: String, val hidden: Boolean, val damaged: Boolean = false)

/** Adds, lists, opens and deletes items. The vault must be open. Call it off the main thread. */
class Items(private val vault: Vault, private val store: ItemStore, private val now: () -> Long = System::currentTimeMillis) {

    /** Sorted by title (F10). One damaged item never hides the others. */
    fun list(): List<ListedItem> = vault.withVaultKey { vk ->
        val order = Collator.getInstance()
        store.heads().map { head ->
            try {
                Codec.summary(head.id, openWiped(vk, head.summary, ctx(head.id, SUMMARY)))
            } catch (e: WrongKeyException) {
                ListedItem(head.id, "Damaged item", "", "", "", hidden = false, damaged = true)
            }
        }.sortedWith { a, b -> order.compare(a.title, b.title) }
    }

    /** Throws [WrongKeyException] when the saved item was altered or damaged (S8). Null when it no longer exists. */
    fun open(id: String): OpenItem? = vault.withVaultKey { vk ->
        val r = store.item(id) ?: return@withVaultKey null
        val lock = ItemLock.entries.firstOrNull { it.code == r.lock } ?: throw WrongKeyException()
        val listed = Codec.summary(id, openWiped(vk, r.summary, ctx(id, SUMMARY)))
        val key = Key256.of(Crypto.open(vk, r.itemKey, keyCtx(id, lock)))
        try {
            val content = Codec.contents(openWiped(key, r.contents, ctx(id, CONTENTS)))
            OpenItem(id, lock, content, listed.hidden, if (listed.hidden && listed.title != HIDDEN) listed.title else "")
        } finally { key.wipe() }
    }

    /** Adds an item, or replaces the one with this [id]. Each save uses a new random item key. Returns the ID. */
    fun save(id: String?, content: ItemContent, hidden: Boolean = false, nickname: String = ""): String = vault.withVaultKey { vk ->
        val itemId = id ?: Crypto.randomBytes(16).joinToString("") { "%02x".format(it) }
        val old = id?.let(store::item)
        if (id != null) checkNotNull(old) { "This item no longer exists" }
        val time = now()
        val key = Key256.random()
        try {
            store.saveItem(ItemRecord(
                itemId, ItemLock.STANDARD.code, old?.createdAt ?: time, time,
                summary = sealWiped(vk, Codec.summary(content, hidden, nickname.trim()), ctx(itemId, SUMMARY)),
                itemKey = Crypto.seal(vk, key.raw(), keyCtx(itemId, ItemLock.STANDARD)),
                contents = sealWiped(key, Codec.contents(content), ctx(itemId, CONTENTS)),
            ))
        } finally { key.wipe() }
        itemId
    }

    fun delete(id: String) = vault.withVaultKey { store.deleteItem(id) }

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
        // S9: ties each piece to its item, its purpose and the format version.
        private fun ctx(id: String, what: String) = "passvault/${Vault.FORMAT}/item/$id/$what"
        // The lock is part of it too, so nobody can relabel a locked item as Standard.
        private fun keyCtx(id: String, lock: ItemLock) = ctx(id, "key/${lock.code}")
    }
}

/** Decrypted bytes that are cleared as soon as they have been read (S16). */
private fun interface Opened { fun bytes(read: (ByteArray) -> Any): Any }

/** Turns items into bytes and back. Starts with a version, so later versions can read older items (S11). */
private object Codec {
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
        ItemContent(title, typeId, typeName, icon, List(readInt()) { Field(text(), FieldKind.of(text()), text(), readBoolean()) }, notes)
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
    private fun DataInputStream.text(): String {
        val n = readInt()
        if (n < 0 || n > available()) throw IOException("Bad length")
        return ByteArray(n).also(::readFully).let { b -> String(b).also { b.fill(0) } }
    }
}
