package com.itbutik.passvault.core

import org.junit.Assert.*
import org.junit.Test

class ItemsTest {
    private class Store : VaultStore, ItemStore {
        var h: VaultHeader? = null; var s = VaultState(); val rows = LinkedHashMap<String, ItemRecord>()
        override fun header() = h
        override fun saveHeader(header: VaultHeader) { h = header }
        override fun state() = s
        override fun saveState(state: VaultState) { s = state }
        override fun heads() = rows.values.map { ItemHead(it.id, it.lock, it.summary) }
        override fun item(id: String) = rows[id]
        override fun saveItem(record: ItemRecord) { rows[record.id] = record }
        override fun deleteItem(id: String) { rows.remove(id) }
    }
    private val phone = object : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    private val clock = object : DeviceClock { override val bootCount = 1; override val sinceBootMs = 1L }
    private val store = Store(); private var time = 100L
    private val vault = Vault(store, phone, clock, KdfParams(64, 1, 1)).apply { create("mango river 42".toCharArray(), "k7m2".toCharArray()) }
    private val items = Items(vault, store) { time }

    private fun login(title: String, password: String = "Bright-Fan-309") = ItemContent(title, "login", "Login", "globe",
        listOf(Field("Username", FieldKind.TEXT, "asha"), Field("Password", FieldKind.SECRET, password), Field("Hint ☂", FieldKind.LONG, "línea 1\nline 2", extra = true)), "notes")
    private fun ItemRecord.with(lock: String = this.lock, summary: ByteArray = this.summary, itemKey: ByteArray = this.itemKey, contents: ByteArray = this.contents) =
        ItemRecord(id, lock, createdAt, updatedAt, summary, itemKey, contents)
    private fun ByteArray.flipped(i: Int = size / 2) = clone().also { it[i] = (it[i].toInt() xor 1).toByte() }
    private fun refused(what: String, f: () -> Unit) = assertThrows(what, WrongKeyException::class.java) { f() }

    @Test fun saveListOpenEditDelete() {
        val b = items.save(null, login("banana")); val a = items.save(null, login("Apple")); items.save(null, login("Écharpe"))
        assertEquals(listOf("Apple", "banana", "Écharpe"), items.list().map { it.title })
        assertEquals(login("banana"), items.open(b)!!.content)
        time = 200; items.save(b, login("cherry", "new")); assertEquals("new", items.open(b)!!.content.fields[1].value)
        assertEquals(100L, store.rows[b]!!.createdAt); assertEquals(200L, store.rows[b]!!.updatedAt)
        items.delete(a); assertNull(items.open(a)); assertEquals(2, items.list().size)
        assertThrows(IllegalStateException::class.java) { items.save(a, login("gone")) }
    }

    @Test fun everyBuiltInTypeKeepsAllItsFields() = ItemTypes.BUILT_IN.forEach { t ->
        val c = ItemContent(t.name, t.id, t.name, t.icon, t.fields.map { Field(it.name, it.kind, "value of ${it.name}") })
        assertEquals(c, items.open(items.save(null, c))!!.content)
        assertEquals("names are unique in ${t.name}", t.fields.size, t.fields.map { it.name }.toSet().size)
        assertEquals("required first in ${t.name}", t.fields.sortedBy { it.more }, t.fields)
    }

    @Test fun nothingWorksWhileLocked() {
        val id = items.save(null, login("x")); vault.lock()
        for (f in listOf({ items.list() }, { items.open(id) }, { items.save(null, login("y")) }, { items.delete(id) })) assertThrows(IllegalStateException::class.java) { f() }
        assertEquals(1, store.rows.size)
    }

    @Test fun itemsSurviveAMasterPasswordChange() {
        val id = items.save(null, login("x"))
        vault.changeMaster("mango river 42".toCharArray(), "teacup violin 9".toCharArray()); vault.lock(); vault.unlock("teacup violin 9".toCharArray())
        assertEquals(login("x"), items.open(id)!!.content)
    }

    @Test fun hiddenTitleAndTypeLeaveTheSummary() {
        val id = items.save(null, login("Secret clinic"), hidden = true, nickname = " Blue folder ")
        items.save(null, login("Other clinic"), hidden = true)
        val l = items.list()
        assertEquals(listOf("Blue folder", "Hidden item"), l.map { it.title }); assertTrue(l.all { it.hidden && it.typeId.isEmpty() && it.typeName.isEmpty() })
        // Even with the vault key, the summary holds no trace of the title or type.
        val plain = vault.withVaultKey { Crypto.open(it, store.rows[id]!!.summary, "passvault/1/item/$id/summary") }.toString(Charsets.UTF_8)
        assertFalse(plain.contains("clinic")); assertFalse(plain.contains("ogin"))
        val o = items.open(id)!!; assertEquals("Secret clinic", o.content.title); assertEquals("Blue folder", o.nickname); assertTrue(o.hidden)
        assertEquals("", items.open(l[1].id)!!.nickname)
    }

    @Test fun alteredOrSwappedDataIsRefused() {
        val a = items.save(null, login("a")); val b = items.save(null, login("b")); val r = store.rows[a]!!; val other = store.rows[b]!!
        fun check(what: String, changed: ItemRecord) { store.rows[a] = changed; refused(what) { items.open(a) }; store.rows[a] = r }
        check("contents changed", r.with(contents = r.contents.flipped())); check("key changed", r.with(itemKey = r.itemKey.flipped()))
        check("contents swapped", r.with(contents = other.contents)); check("key and contents swapped", r.with(itemKey = other.itemKey, contents = other.contents))
        check("summary swapped", r.with(summary = other.summary)); check("lock relabelled", r.with(lock = "unique"))
        assertEquals("a", items.open(a)!!.content.title)
        store.rows[a] = r.with(summary = r.summary.flipped())
        assertEquals("the rest still shows", listOf("b", "Damaged item"), items.list().map { it.title }); assertTrue(items.list()[1].damaged)
    }

    @Test fun everySaveUsesNewKeysAndNonces() {
        val id = items.save(null, login("a")); val first = store.rows[id]!!; items.save(id, login("a")); val second = store.rows[id]!!
        assertFalse(first.contents.contentEquals(second.contents)); assertFalse(first.itemKey.contentEquals(second.itemKey))
        refused("new key") { vault.withVaultKey { vk -> Crypto.open(Key256.of(Crypto.open(vk, second.itemKey, "passvault/1/item/$id/key/standard")), first.contents, "passvault/1/item/$id/contents") } }
    }

    @Test fun thousandItemsListQuickly() {
        repeat(1000) { items.save(null, login("Item $it")) }
        items.list(); val t = System.nanoTime(); assertEquals(1000, items.list().size)
        assertTrue("took ${(System.nanoTime() - t) / 1_000_000} ms", System.nanoTime() - t < 1_000_000_000)
    }

    @Test fun mistakesAreSpotted() {
        fun ok(k: FieldKind, vararg v: String) = v.forEach { assertNull(it, Checks.warning(k, it)) }
        fun bad(k: FieldKind, vararg v: String) = v.forEach { assertNotNull(it, Checks.warning(k, it)) }
        ok(FieldKind.CARD, "", "4111 1111 1111 1111", "5500-0000-0000-0004", "378282246310005"); bad(FieldKind.CARD, "4111 1111 1111 1112", "411", "4111 1111 1111 111x")
        ok(FieldKind.EXPIRY, "08/29", "12/30"); bad(FieldKind.EXPIRY, "13/29", "00/29", "8/29", "08/2")
        ok(FieldKind.IFSC, "ABCD0123456", "abcd0xyz123"); bad(FieldKind.IFSC, "ABCD1123456", "ABC0123456")
        ok(FieldKind.EMAIL, "a@b.co"); bad(FieldKind.EMAIL, "a@b", "a b@c.d")
        ok(FieldKind.DATE, "29/02/2028"); bad(FieldKind.DATE, "29/02/2027", "1/1/2027"); ok(FieldKind.TEXT, "anything")
        assertTrue("unknown kinds stay masked", FieldKind.of("future").secret)
    }
}
