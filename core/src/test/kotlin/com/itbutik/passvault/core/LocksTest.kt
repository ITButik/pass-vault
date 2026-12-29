package com.itbutik.passvault.core

import org.junit.Assert.*
import org.junit.Test

private const val PW = "mango river 42"
private const val KEY = "quiet lantern 5"

/** Every way into a locked item, and every way that must fail. */
class LocksTest {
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
    /** Stands in for a hardware key that only a scan releases. */
    private class Chip { val key = Key256.random(); val seal = { b: ByteArray -> Crypto.seal(key, b, "hw") }; val open = { b: ByteArray -> Crypto.open(key, b, "hw") } }
    private class Clock(override var bootCount: Int = 1, override var sinceBootMs: Long = 1000) : DeviceClock
    private val phone = object : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    private val clock = Clock(); private val store = Store(); private val chip = Chip()
    private val vault = Vault(store, phone, clock, KdfParams(64, 1, 1)).apply { create(PW.toCharArray(), "k7m2".toCharArray()) }
    private val items = Items(vault, store)
    private val note = ItemContent("Locker", "note", "Secure note", "note", listOf(Field("Note text", FieldKind.LONG_SECRET, "row two")))

    private fun unique(k: String = KEY) = items.uniqueKey(k.toCharArray())
    private fun sharedKey(): Key256 = items.sealedFingerprintKey(ItemLock.FINGERPRINT)?.let { items.fingerprintKeyFromScan(ItemLock.FINGERPRINT, chip.open) }
        ?: items.fingerprintKeyFromMaster(PW.toCharArray()).value!!.also { items.turnOnFingerprint(ItemLock.FINGERPRINT, it, chip.seal) }
    private fun separateKey(): Key256 = items.sealedFingerprintKey(ItemLock.FINGERPRINT_UNIQUE)?.let { items.fingerprintKeyFromScan(ItemLock.FINGERPRINT_UNIQUE, chip.open) }
        ?: items.newFingerprintKey().also { items.turnOnFingerprint(ItemLock.FINGERPRINT_UNIQUE, it, chip.seal) }
    private fun lock(l: ItemLock): NewLock = when (l) {
        ItemLock.STANDARD -> NewLock.standard(); ItemLock.MASTER -> items.masterLock(PW.toCharArray()).value!!; ItemLock.UNIQUE -> NewLock.unique(unique())
        ItemLock.FINGERPRINT -> NewLock.fingerprint(sharedKey()); ItemLock.FINGERPRINT_UNIQUE -> NewLock.fingerprint(separateKey(), unique())
    }
    private fun add(l: ItemLock) = items.save(null, note, lock = lock(l)).id
    private fun byMaster(id: String, p: String = PW) = items.openWithMaster(id, p.toCharArray())
    private fun byKey(id: String, k: String = KEY) = items.openWithUniqueKey(id, k.toCharArray())
    private fun byFinger(id: String, c: Chip = chip) = items.openWithFingerprint(id, c.open)
    /** The ways that open an item, by trying them all. */
    private fun ways(id: String) = buildSet {
        if (runCatching { items.open(id) }.getOrNull() != null) add("tap")
        if (runCatching { byMaster(id).value }.getOrNull() != null) add("master")
        if (runCatching { byKey(id).value }.getOrNull() != null) add("key")
        if (runCatching { byFinger(id) }.getOrNull() != null) add("finger")
    }

    @Test fun eachLockOpensOnlyItsOwnWay() {
        val expected = mapOf(ItemLock.STANDARD to setOf("tap"), ItemLock.MASTER to setOf("master"), ItemLock.UNIQUE to setOf("key"),
            ItemLock.FINGERPRINT to setOf("finger", "master"), ItemLock.FINGERPRINT_UNIQUE to setOf("finger", "key"))
        for ((l, how) in expected) assertEquals(l.name, how, ways(add(l)))
        assertEquals(expected.keys.map { it.name }.sorted(), items.list().map { it.lock!!.name }.sorted())
    }

    @Test fun wrongPasswordKeyOrFingerIsRefused() {
        assertTrue(byMaster(add(ItemLock.MASTER), "wrong password").attempt is Attempt.Wrong); assertEquals(1, store.s.masterAttempts.failures)
        assertEquals(Attempt.Wrong(4, 0), byKey(add(ItemLock.UNIQUE), "wrong key 99").attempt)
        for (l in listOf(ItemLock.FINGERPRINT, ItemLock.FINGERPRINT_UNIQUE)) assertThrows("a yes without the key", FingerprintLostException::class.java) { byFinger(add(l), Chip()) }
    }

    /** S1: with the vault open, the vault key alone reads no locked item. */
    @Test fun vaultKeyAloneOpensNothingLocked() {
        val rows = (ItemLock.entries - ItemLock.STANDARD).associateWith { store.rows[add(it)]!! }
        vault.withVaultKey { vk -> for ((l, r) in rows) {
            for (what in listOf("key/standard", "key/${l.code}", "key/unique-inner", "contents")) for (blob in listOfNotNull(r.itemKey, r.backupKey, r.contents))
                assertThrows("$l $what", WrongKeyException::class.java) { Crypto.open(vk, blob, "passvault/1/item/${r.id}/$what") }
            r.backupKey.let { it ?: r.itemKey.takeIf { l == ItemLock.UNIQUE } }?.let { b -> assertEquals("still sealed by the unique key", 60, Crypto.open(vk, b, "passvault/1/item/${r.id}/key/unique-outer").size) }
        } }
    }

    /** S5: knowing the master password (or the recovery code, which gives the same keys) never opens a unique key item. */
    @Test fun masterLockKeyCantReachUniqueKeyItems() {
        val a = store.rows[add(ItemLock.UNIQUE)]!!; val b = store.rows[add(ItemLock.FINGERPRINT_UNIQUE)]!!; sharedKey()
        val attempt = vault.useMasterLockKey(PW.toCharArray()) { mlk ->
            val shared = Key256.of(Crypto.open(mlk, store.h!!.fingerprintItemKeyBackup!!, "passvault/1/fingerprint/item-key"))
            for (k in listOf(mlk, shared)) for (r in listOf(a, b)) for (blob in listOfNotNull(r.itemKey, r.backupKey, store.h!!.fingerprintUniqueKey))
                for (what in listOf("key/${r.lock}", "key/unique-inner", "key/unique-outer")) assertThrows(WrongKeyException::class.java) { Crypto.open(k, blob, "passvault/1/item/${r.id}/$what") }
        }
        assertEquals(Attempt.Success, attempt)
    }

    @Test fun locksSurvivePasswordChangeAndRecovery() {
        val all = ItemLock.entries.associateWith(::add); val before = all.mapValues { ways(it.value) }
        val new = "teacup violin 9"
        vault.changeMaster(PW.toCharArray(), new.toCharArray()); vault.lock(); assertThrows(IllegalStateException::class.java) { byMaster(all[ItemLock.MASTER]!!, new) }
        vault.recover("k7m2".toCharArray(), PW.toCharArray())
        assertEquals(before, all.mapValues { ways(it.value) })
    }

    @Test fun lockedVaultOpensNothing() {
        val all = ItemLock.entries.map(::add); vault.lock()
        for (id in all) { assertEquals(emptySet<String>(), ways(id)); assertThrows(IllegalStateException::class.java) { items.delete(id, PW.toCharArray()) } }
        assertFalse("an item password never unlocks the app", vault.isUnlocked)
    }

    @Test fun editingKeepsTheLockWithoutAskingAgain() {
        for (l in ItemLock.entries) {
            val id = add(l); val open = when (l) { ItemLock.STANDARD -> items.open(id)!!; ItemLock.MASTER -> byMaster(id).value!!; ItemLock.UNIQUE -> byKey(id).value!!; else -> byFinger(id) }
            val was = ways(id); val saved = items.save(open, note.copy(title = "Changed")); open.close()
            assertEquals(l, saved.lock); assertEquals(was, ways(id)); assertEquals("Changed", items.list().first { it.id == id }.title)
            saved.close(); assertThrows("closed items can't be saved", IllegalStateException::class.java) { items.save(saved, note) }
        }
    }

    @Test fun changingALockEndsEveryOldWayIn() {
        for (from in ItemLock.entries) for (to in ItemLock.entries) {
            val id = add(from); val open = when { from == ItemLock.STANDARD -> items.open(id)!!; from.uniqueKey -> byKey(id).value!!; else -> byMaster(id).value!! }
            val old = store.rows[id]!!
            items.save(open, note, lock = lock(to)); val new = store.rows[id]!!
            assertEquals(to.code, new.lock); assertEquals("$from to $to", ways(add(to)), ways(id))
            // The old item key no longer reads the new contents.
            assertThrows(WrongKeyException::class.java) { Crypto.open(open.key, new.contents, "passvault/1/item/$id/contents") }
            if (from != to) { store.rows[id] = new.copy(lock = old.lock); assertTrue("relabelled $to as $from", ways(id).isEmpty() || to.uniqueKey && from.uniqueKey) }
        }
    }

    @Test fun uniqueKeyCanBeChanged() {
        val id = add(ItemLock.UNIQUE); items.save(byKey(id).value!!, note, lock = NewLock.unique(unique("brave copper 8")))
        assertNull(byKey(id).value); assertNotNull(byKey(id, "brave copper 8").value)
    }

    @Test fun wrongKeysAreCountedPerItemAndSurviveRestarts() {
        val a = add(ItemLock.UNIQUE); val b = add(ItemLock.FINGERPRINT_UNIQUE)
        repeat(4) { assertEquals(Attempt.Wrong(4 - it, 0), byKey(a, "wrong key 99").attempt) }
        assertEquals(Attempt.Wrong(0, 30_000), byKey(a, "wrong key 99").attempt); assertEquals(Attempt.Wait(30_000), byKey(a).attempt)
        assertEquals("other items aren't affected", Attempt.Success, byKey(b).attempt); assertEquals(0, store.s.masterAttempts.failures)
        assertEquals(30_000, items.uniqueKeyWaitMs(a)); assertEquals(0, items.uniqueKeyWaitMs(b))
        clock.bootCount++; clock.sinceBootMs = 50; val again = Items(vault, store); again.prepareUniqueKey(a); assertEquals(30_000, again.uniqueKeyWaitMs(a))
        clock.sinceBootMs += 30_000; assertEquals(Attempt.Success, again.openWithUniqueKey(a, KEY.toCharArray()).attempt)
        assertEquals(Attempt.Wrong(4, 0), again.openWithUniqueKey(a, "wrong key 99".toCharArray()).attempt)
    }

    @Test fun damageIsNotCountedAsAWrongKey() {
        val id = add(ItemLock.UNIQUE); val r = store.rows[id]!!; store.rows[id] = r.copy(itemKey = r.itemKey.clone().also { it[30] = (it[30] + 1).toByte() })
        assertThrows(WrongKeyException::class.java) { byKey(id) }; assertEquals(0, store.rows[id]!!.attempts.failures)
    }

    /** L6. */
    @Test fun newFingerprintOnThePhoneNeedsTheBackupFirst() {
        val m1 = add(ItemLock.FINGERPRINT); val m2 = add(ItemLock.FINGERPRINT); val u1 = add(ItemLock.FINGERPRINT_UNIQUE); val u2 = add(ItemLock.FINGERPRINT_UNIQUE)
        vault.turnOnFingerprint(chip.seal); vault.forgetFingerprints(); assertFalse(vault.fingerprintOn)
        for (id in listOf(m1, m2, u1, u2)) { assertNull(items.sealedFingerprintKey(id)); assertFalse("finger" in ways(id)) }
        items.turnOnFingerprint(byMaster(m1).value!!, chip.seal)
        for (id in listOf(m1, m2)) assertTrue("one password turns all of them back on", "finger" in ways(id))
        items.reconnectFingerprint(byKey(u1).value!!, separateKey())
        assertEquals(setOf("finger", "key"), ways(u1)); assertNull("the other needs its own key", items.sealedFingerprintKey(u2)); assertEquals(setOf("key"), ways(u2))
        items.reconnectFingerprint(byKey(u2).value!!, separateKey()); assertEquals(setOf("finger", "key"), ways(u2)); assertEquals(setOf("finger", "key"), ways(u1))
    }

    @Test fun onlyTheDeadFingerprintKeysAreForgotten() {
        vault.turnOnFingerprint(chip.seal); val m = add(ItemLock.FINGERPRINT); val u = add(ItemLock.FINGERPRINT_UNIQUE)
        vault.forgetFingerprints(setOf(FingerprintUse.UNIQUE_BACKUP))
        assertTrue(vault.fingerprintOn); assertNotNull(items.sealedFingerprintKey(m)); assertNull(items.sealedFingerprintKey(u)); assertFalse(items.masterBackupIsOff)
        vault.forgetFingerprints(setOf(FingerprintUse.MASTER_BACKUP)); assertTrue(items.masterBackupIsOff)
    }

    @Test fun uniqueKeyRules() {
        assertEquals(Rules.Problem.TOO_SHORT, Rules.checkUnique("abc1234", "abc1234")); assertEquals(Rules.Problem.TOO_EASY, Rules.checkUnique("12345678", "12345678"))
        assertEquals(Rules.Problem.DIFFERENT, Rules.checkUnique(KEY, "other thing 1")); assertNull(Rules.checkUnique(KEY, KEY))
        assertThrows(SameAsMasterException::class.java) { unique(PW) }
        repeat(9) { unique("another key $it") }; assertThrows("can't be used to guess the master password", TooManyKeysException::class.java) { unique(PW) }
        vault.unlock(PW.toCharArray()); unique()
    }

    @Test fun deletingALockedItemNeedsOnlyTheMasterPassword() {
        for (l in ItemLock.entries - ItemLock.STANDARD) {
            val id = add(l); assertThrows(IllegalStateException::class.java) { items.delete(id) }
            assertTrue(items.delete(id, "wrong password".toCharArray()) is Attempt.Wrong); assertNotNull(store.rows[id])
            assertEquals(Attempt.Success, items.delete(id, PW.toCharArray())); assertNull(store.rows[id])
        }
    }
}
