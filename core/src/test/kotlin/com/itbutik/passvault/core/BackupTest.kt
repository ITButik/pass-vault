package com.itbutik.passvault.core

import org.junit.Assert.*
import org.junit.Test

private const val PW = "mango river 42"
private const val PW2 = "teacup violin 9"
private const val OWN = "paper boat 1234"
private const val KEY = "quiet lantern 5"

class BackupTest {
    private class Store : VaultStore, ItemStore, TypeStore, BackupStore {
        var h: VaultHeader? = null; var s = VaultState(); val rows = LinkedHashMap<String, ItemRecord>(); val ts = LinkedHashMap<String, TypeRecord>()
        override fun header() = h
        override fun saveHeader(header: VaultHeader) { h = header }
        override fun state() = s
        override fun saveState(state: VaultState) { s = state }
        override fun heads() = rows.values.map { ItemHead(it.id, it.lock, it.summary) }
        override fun item(id: String) = rows[id]
        override fun saveItem(record: ItemRecord) { rows[record.id] = record }
        override fun deleteItem(id: String) { rows.remove(id) }
        override fun types() = ts.values.toList()
        override fun saveType(record: TypeRecord) { ts[record.id] = record }
        override fun deleteType(id: String) { ts.remove(id) }
        override fun replaceAll(header: VaultHeader, state: VaultState, items: List<ItemRecord>, types: List<TypeRecord>) { h = header; s = state; rows.clear(); ts.clear(); items.forEach(::saveItem); types.forEach(::saveType) }
    }
    private class Chip : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    /** A whole phone: its own vault, secure hardware and fingerprint. */
    private class Phone(master: String) {
        val store = Store(); val finger = Chip()
        val vault = Vault(store, Chip(), object : DeviceClock { override val bootCount = 1; override val sinceBootMs = 1000L }, KdfParams(64, 1, 1)).apply { create(master.toCharArray(), "k7m2".toCharArray()) }
        val items = Items(vault, store); val types = Types(vault, store); val backups = Backups(vault, items, store, store, store) { 5_000 }
        fun seal(b: ByteArray) = finger.seal(b, "f"); fun scan(b: ByteArray) = finger.open(b, "f")
    }
    private val note = ItemContent("Zebrafish", "note", "Secure note", "note", listOf(Field("Note text", FieldKind.LONG_SECRET, "marmalade")), "platypus")
    private val old = Phone(PW)

    /** One item for each lock, named after it. */
    private fun Phone.fill(master: String = PW) {
        fun unique() = items.uniqueKey(KEY.toCharArray())
        val shared = items.fingerprintKeyFromMaster(master.toCharArray()).value!!; items.turnOnFingerprint(ItemLock.FINGERPRINT, shared, ::seal)
        val own = items.newFingerprintKey(); items.turnOnFingerprint(ItemLock.FINGERPRINT_UNIQUE, own, ::seal)
        for (l in ItemLock.entries) items.save(null, note.copy(title = l.name), lock = when (l) {
            ItemLock.STANDARD -> NewLock.standard(); ItemLock.MASTER -> items.masterLock(master.toCharArray()).value; ItemLock.UNIQUE -> NewLock.unique(unique())
            ItemLock.FINGERPRINT -> NewLock.fingerprint(shared); ItemLock.FINGERPRINT_UNIQUE -> NewLock.fingerprint(own, unique())
        })
    }
    private fun Phone.id(l: ItemLock) = items.list().first { it.lock == l }.id
    private fun Phone.ways(l: ItemLock, master: String) = id(l).let { id -> buildSet {
        fun ok(name: String, f: () -> OpenItem?) { runCatching(f).getOrNull()?.let { assertEquals(note.copy(title = l.name), it.content); add(name) } }
        ok("tap") { items.open(id) }; ok("master") { items.openWithMaster(id, master.toCharArray()).value }; ok("key") { items.openWithUniqueKey(id, KEY.toCharArray()).value }
        ok("finger") { items.sealedFingerprintKey(id)?.let { items.openWithFingerprint(id, ::scan) } }
    } }
    private fun Phone.make(password: String? = OWN, master: String = PW) = backups.make(master.toCharArray(), password?.toCharArray())
    private fun Phone.open(f: BackupFile, password: String = OWN) = backups.open(f.bytes, password.toCharArray())

    @Test fun everyItemOpensOnASecondPhone() {
        old.fill(); val type = old.types.save(null, "Vehicle", "car", listOf(FieldSpec("Plate"), FieldSpec("Tag PIN", FieldKind.PIN, more = true), FieldSpec("Fuel", FieldKind.CHOICE, choices = listOf("Petrol", "EV"))))
        old.items.save(null, note, hidden = true, nickname = "Blue"); val file = old.make().value!!; assertEquals(6, file.items); assertEquals(0, file.leftOut)
        val new = Phone(PW2); new.fill(PW2); new.vault.turnOnFingerprint(new::seal); new.types.save(null, "Old type", "id", emptyList())
        val b = new.open(file); assertEquals(6, b.items); assertEquals(5_000, b.createdAt)
        assertEquals(Attempt.Success, new.backups.restore(b, PW2.toCharArray())); b.close()
        assertEquals(6, new.items.list().size); assertTrue(new.items.list().any { it.title == "Blue" && it.hidden }); assertEquals(listOf(type), new.types.list()); assertEquals(5_000, new.store.s.lastBackupAt)
        // F21: fingerprint stays off for items until it is turned on again.
        val expected = mapOf(ItemLock.STANDARD to setOf("tap"), ItemLock.MASTER to setOf("master"), ItemLock.UNIQUE to setOf("key"), ItemLock.FINGERPRINT to setOf("master"), ItemLock.FINGERPRINT_UNIQUE to setOf("key"))
        val again = expected.keys.filter { it != ItemLock.STANDARD }; for (l in again) assertEquals(l.name, expected[l], new.ways(l, PW2))
        assertTrue("fingerprint for the app isn't affected", new.vault.fingerprintOn); assertTrue(new.items.masterBackupIsOff)
        new.items.turnOnFingerprint(new.items.openWithMaster(new.id(ItemLock.FINGERPRINT), PW2.toCharArray()).value!!, new::seal); assertEquals(setOf("master", "finger"), new.ways(ItemLock.FINGERPRINT, PW2))
        val k = new.items.newFingerprintKey(); new.items.turnOnFingerprint(ItemLock.FINGERPRINT_UNIQUE, k, new::seal); val u = new.items.openWithUniqueKey(new.id(ItemLock.FINGERPRINT_UNIQUE), KEY.toCharArray()).value!!
        assertNull("not until reconnected", new.items.sealedFingerprintKey(u.id)); new.items.reconnectFingerprint(u, k); assertEquals(setOf("key", "finger"), new.ways(ItemLock.FINGERPRINT_UNIQUE, PW2))
        // The phone's own password and code still work, and the old phone's don't.
        new.vault.lock(); assertTrue(new.vault.unlock(PW.toCharArray()) is Attempt.Wrong); assertEquals(Attempt.Success, new.vault.recover("k7m2".toCharArray(), PW2.toCharArray())); assertEquals(setOf("master"), new.ways(ItemLock.MASTER, PW2))
    }

    /** F18. */
    @Test fun onlyTheRightPasswordOpensAFile() {
        old.fill(); val own = old.make().value!!; val byMaster = old.make(null).value!!
        for (p in listOf(PW, "k7m2", KEY, "")) assertThrows(WrongKeyException::class.java) { old.open(own, p) }
        old.open(own).close(); old.vault.changeMaster(PW.toCharArray(), PW2.toCharArray())
        old.open(byMaster, PW).close(); for (p in listOf(PW2, "k7m2")) assertThrows(WrongKeyException::class.java) { old.open(byMaster, p) }
    }

    @Test fun makingAndRestoringNeedTheMasterPassword() {
        old.fill(); val f = old.make().value!!; val before = old.store.rows.toMap()
        old.backups.make("wrong password".toCharArray(), OWN.toCharArray()).let { assertNull(it.value); assertTrue(it.attempt is Attempt.Wrong) }
        assertTrue(old.backups.restore(old.open(f), "wrong password".toCharArray()) is Attempt.Wrong); assertEquals(before, old.store.rows)
        old.vault.lock(); assertThrows(IllegalStateException::class.java) { old.make() }; assertThrows(IllegalStateException::class.java) { old.backups.restore(old.open(f), PW.toCharArray()) }
    }

    @Test fun everyChangedByteIsRefused() {
        old.fill(); val f = old.make().value!!.bytes
        fun problem(b: ByteArray) = assertThrows(BackupException::class.java) { old.backups.open(b, OWN.toCharArray()) }.problem
        for (i in f.indices step 7) assertNotNull(problem(f.clone().also { it[i] = (it[i] + 1).toByte() }))
        for (n in listOf(0, 5, 10, 40, 80, f.size / 2, f.size - 1)) assertNotNull(problem(f.copyOf(n)))
        assertEquals(BackupProblem.NOT_A_BACKUP, problem("holiday photo, not a backup".toByteArray())); assertEquals(BackupProblem.DAMAGED, problem(f.copyOf(f.size - 1)))
        assertEquals(BackupProblem.NEWER_VERSION, problem(f.clone().also { it[9] = 2 }))
        // Someone who also fixes the checksum still can't change anything, settings included.
        fun fixed(i: Int) = f.copyOf(f.size - 32).also { it[i] = (it[i] + 1).toByte() }.let { it + Crypto.sha256(it) }
        for (i in 10 until f.size - 32 step 5) assertThrows("byte $i", Exception::class.java) { old.backups.open(fixed(i), OWN.toCharArray()) }
        val greedy = f.copyOf(f.size - 32).also { it[10] = 0x7f }.let { it + Crypto.sha256(it) }; assertEquals("can't use up the memory", BackupProblem.DAMAGED, problem(greedy))
    }

    /** S8 and S10: nothing readable, and nothing tied to this phone. */
    @Test fun fileGivesNothingAway() {
        old.fill(); old.types.save(null, "Submarine", "car", listOf(FieldSpec("Periscope"))); val f = old.make().value!!; val text = String(f.bytes, Charsets.ISO_8859_1)
        for (w in listOf("Zebrafish", "marmalade", "platypus", "Submarine", "Periscope", "Secure note", "STANDARD", "standard", "unique", old.id(ItemLock.UNIQUE), PW, OWN, KEY)) assertFalse(w, w in text)
        assertFalse("a new salt and nonce each time", f.bytes.contentEquals(old.make().value!!.bytes))
        val h = old.store.h!!; val b = old.open(f); val r = b.records.first { it.lock == ItemLock.FINGERPRINT_UNIQUE.code }
        assertEquals("no fingerprint copy", 0, r.itemKey.size); assertNull(r.fingerprintId); assertTrue(h.fingerprintUniqueKey!!.isNotEmpty())
        // S5: even the opened backup's keys don't reach a unique key item.
        for (u in b.records.filter { ItemLock.of(it.lock)!!.uniqueKey }) for (k in listOf(b.vaultKey, b.masterLockKey, b.fingerprintKey!!)) for (what in listOf("key/${u.lock}", "key/unique-inner", "contents"))
            for (blob in listOfNotNull(u.itemKey, u.backupKey, u.contents)) assertThrows(WrongKeyException::class.java) { Crypto.open(k, blob, "passvault/1/item/${u.id}/$what") }
        b.close(); assertThrows(IllegalStateException::class.java) { old.backups.restore(b, PW.toCharArray()) }; assertEquals("a closed backup changes nothing", 5, old.items.list().size)
    }

    @Test fun damagedItemsAreLeftOutAndCounted() {
        old.fill(); fun bad(l: ItemLock, f: (ItemRecord) -> ItemRecord) { val id = old.id(l); old.store.rows[id] = f(old.store.rows[id]!!) }; fun flip(b: ByteArray) = b.clone().also { it[20] = (it[20] + 1).toByte() }
        bad(ItemLock.STANDARD) { it.copy(contents = flip(it.contents)) }; bad(ItemLock.UNIQUE) { it.copy(itemKey = flip(it.itemKey)) }
        val f = old.make().value!!; assertEquals(3, f.items); assertEquals(2, f.leftOut)
        val new = Phone(PW2); assertEquals(Attempt.Success, new.backups.restore(new.open(f), PW2.toCharArray())); assertEquals(3, new.items.list().size); assertTrue(new.items.list().none { it.damaged })
    }

    @Test fun emptyVaultAndThousandItems() {
        assertEquals(0, old.open(old.make().value!!).items); repeat(1000) { old.items.save(null, note.copy(title = "Item $it")) }
        val new = Phone(PW2); new.backups.restore(new.open(old.make().value!!), PW2.toCharArray()); assertEquals(1000, new.items.list().size); assertNull(new.store.h!!.fingerprintItemKeyBackup)
    }

    @Test fun ownTypesAreEncryptedAndKeepTheirItems() {
        val t = old.types.save(null, "Submarine", "car", listOf(FieldSpec("Periscope"))); assertFalse("Submarine" in String(old.store.ts.values.single().sealed, Charsets.ISO_8859_1))
        val c = ItemContent("U-1", t.id, t.name, t.icon, listOf(Field("Periscope", FieldKind.TEXT, "up"))); val id = old.items.save(null, c).id
        assertEquals("Boat", old.types.save(t.id, "Boat", "id", emptyList()).name); assertEquals(listOf("Boat"), old.types.list().map { it.name }); assertEquals(c, old.items.open(id)!!.content)
        old.types.delete(t.id); assertTrue(old.types.list().isEmpty()); assertEquals(c, old.items.open(id)!!.content)
        assertThrows(IllegalArgumentException::class.java) { old.types.save("login", "Login", "globe", emptyList()) }
        old.types.save(null, "A", "id", emptyList()); old.store.ts.replaceAll { k, r -> TypeRecord(k, r.sealed.clone().also { it[15] = (it[15] + 1).toByte() }) }; assertTrue(old.types.list().isEmpty()); assertEquals(1, old.items.list().size)
        old.vault.lock(); assertThrows(IllegalStateException::class.java) { old.types.list() }
    }
}
