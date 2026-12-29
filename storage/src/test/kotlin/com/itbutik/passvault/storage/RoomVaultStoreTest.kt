package com.itbutik.passvault.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itbutik.passvault.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RoomVaultStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = object : DeviceClock { override val bootCount = 1; override val sinceBootMs = 5L }
    private val phone = object : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    private fun <T> background(f: () -> T): T { var r: Result<T>? = null; Thread { r = runCatching(f) }.apply { start(); join() }; return r!!.getOrThrow() }

    @Test fun vaultSurvivesClosingTheApp() = background {
        fun vault() = RoomVaultStore.open(context).let { it.load(); it to Vault(it, phone, clock, KdfParams(64, 1, 1)) }
        val (store, v) = vault()
        assertFalse(v.exists)
        v.create("mango river 42".toCharArray(), "k7m2".toCharArray())
        v.setAutoLock(0); v.turnOnFingerprint { it.clone() }; v.lock()
        assertTrue(v.unlock("wrong wrong 1".toCharArray()) is Attempt.Wrong)

        val (_, again) = vault()
        assertTrue(again.exists); assertTrue(again.fingerprintOn)
        assertEquals(0L, again.state.autoLockMs); assertEquals(1, again.state.masterAttempts.failures)
        assertEquals(Attempt.Success, again.checkRecoveryCode("k7m2".toCharArray()))
        assertEquals(Attempt.Success, again.unlock("mango river 42".toCharArray()))

        // Nothing typed can be found in the saved files.
        context.getDatabasePath("vault.db").parentFile!!.listFiles()!!.filter { it.isFile }.forEach { f ->
            val text = f.readText(Charsets.ISO_8859_1)
            assertFalse(text.contains("mango river")); assertFalse(text.contains("k7m2"))
        }
        store.eraseAll(); assertFalse(v.exists)
    }

    @Test fun itemsAreSavedEncrypted() = background {
        fun open() = RoomVaultStore.open(context, "items.db").let { it.load(); it to Vault(it, phone, clock, KdfParams(64, 1, 1)) }
        val (store, v) = open()
        v.create("mango river 42".toCharArray(), "k7m2".toCharArray())
        val content = ItemContent("Sunflower bank", "bank", "Banking", "bank", listOf(Field("Login password", FieldKind.SECRET, "Teal!Kite-88")), "blue drawer")
        val id = Items(v, store).save(null, content, hidden = false).id
        Items(v, store).save(null, content.copy(title = "Zebra vault"), hidden = true, nickname = "Garden shed")

        val (again, v2) = open(); v2.unlock("mango river 42".toCharArray()); val items = Items(v2, again)
        assertEquals(listOf("Garden shed", "Sunflower bank"), items.list().map { it.title })
        assertEquals(content, items.open(id)!!.content)
        context.getDatabasePath("items.db").parentFile!!.listFiles()!!.filter { it.isFile && it.name.startsWith("items.db") }.also { assertTrue(it.isNotEmpty()) }.forEach { f ->
            val text = f.readText(Charsets.ISO_8859_1)
            for (secret in listOf("Sunflower", "Zebra", "Garden", "Teal!", "blue drawer", "Login password", "bank")) assertFalse("$secret in ${f.name}", text.contains(secret))
        }
        items.delete(id); assertEquals(1, items.list().size); assertNull(items.open(id))
    }

    @Test fun locksAndWrongTriesAreSaved() = background {
        fun open() = RoomVaultStore.open(context, "locks.db").let { it.load(); it to Vault(it, phone, clock, KdfParams(64, 1, 1)) }
        val (store, v) = open(); v.create("mango river 42".toCharArray(), "k7m2".toCharArray()); val items = Items(v, store)
        val content = ItemContent("Locker", "note", "Secure note", "note", listOf(Field("Note text", FieldKind.LONG_SECRET, "row two")))
        val key = { items.uniqueKey("quiet lantern 5".toCharArray()) }
        val u = items.save(null, content, lock = NewLock.unique(key())).id
        val fk = items.newFingerprintKey(); items.turnOnFingerprint(ItemLock.FINGERPRINT_UNIQUE, fk) { it.clone() }
        val f = items.save(null, content, lock = NewLock.fingerprint(fk, key())).id
        val shared = items.fingerprintKeyFromMaster("mango river 42".toCharArray()).value!!; items.turnOnFingerprint(ItemLock.FINGERPRINT, shared) { it.clone() }
        val m = items.save(null, content, lock = NewLock.fingerprint(shared)).id
        items.openWithUniqueKey(u, "wrong".toCharArray())

        val (store2, v2) = open(); v2.unlock("mango river 42".toCharArray()); val again = Items(v2, store2)
        assertEquals(1, store2.item(u)!!.attempts.failures)
        assertEquals(content, again.openWithUniqueKey(u, "quiet lantern 5".toCharArray()).value!!.content)
        assertEquals(content, again.openWithUniqueKey(f, "quiet lantern 5".toCharArray()).value!!.content)
        for (id in listOf(f, m)) assertEquals(content, again.openWithFingerprint(id) { it.clone() }.content)
        assertEquals(content, again.openWithMaster(m, "mango river 42".toCharArray()).value!!.content)
    }

    /** F19, F20 and Q2, with the real database. */
    @Test fun restoreReplacesEverythingOrNothing() = background {
        fun phone(name: String, master: String) = RoomVaultStore.open(context, name).let { it.load(); it to Vault(it, phone, clock, KdfParams(64, 1, 1)).apply { create(master.toCharArray(), "k7m2".toCharArray()) } }
        val note = ItemContent("Zebrafish", "note", "Secure note", "note", listOf(Field("Note text", FieldKind.LONG_SECRET, "row two")))
        val (s1, v1) = phone("one.db", "mango river 42"); val i1 = Items(v1, s1)
        repeat(3) { i1.save(null, note.copy(title = "Item $it")) }; Types(v1, s1).save(null, "Vehicle", "car", listOf(FieldSpec("Plate")))
        val file = Backups(v1, i1, s1, s1, s1) { 777 }.make("mango river 42".toCharArray(), "paper boat 1234".toCharArray()).value!!

        val (s2, v2) = phone("two.db", "teacup violin 9"); val i2 = Items(v2, s2); i2.save(null, note); val b2 = Backups(v2, i2, s2, s2, s2)
        // The swap fails halfway, after the items were already replaced.
        val open = b2.open(file.bytes, "paper boat 1234".toCharArray())
        context.openOrCreateDatabase("two.db", 0, null).use { it.execSQL("CREATE TRIGGER stop BEFORE INSERT ON types BEGIN SELECT RAISE(ABORT, 'power cut'); END") }
        assertThrows(Exception::class.java) { b2.restore(open, "teacup violin 9".toCharArray()) }
        assertEquals(listOf("Zebrafish"), i2.list().map { it.title }); assertEquals(0, s2.state().lastBackupAt)
        context.openOrCreateDatabase("two.db", 0, null).use { it.execSQL("DROP TRIGGER stop") }
        assertEquals(Attempt.Success, b2.restore(open, "teacup violin 9".toCharArray()))

        val again = RoomVaultStore.open(context, "two.db"); again.load(); val v = Vault(again, phone, clock, KdfParams(64, 1, 1))
        assertEquals(Attempt.Success, v.unlock("teacup violin 9".toCharArray())); assertEquals(listOf("Item 0", "Item 1", "Item 2"), Items(v, again).list().map { it.title })
        assertEquals("Vehicle", Types(v, again).list().single().name); assertEquals(777, again.state().lastBackupAt)
        again.eraseAll(); assertFalse(v.exists); assertTrue(again.heads().isEmpty()); assertTrue(again.types().isEmpty())
    }

    /** Vaults and items made by earlier builds still open after an update. */
    @Test fun olderVaultsStillOpen() = background { for (version in 1..3) older(version) }

    private fun older(version: Int) {
        val made = RoomVaultStore.open(context, "new$version.db"); made.load()
        val first = Vault(made, phone, clock, KdfParams(64, 1, 1)); first.create("mango river 42".toCharArray(), "k7m2".toCharArray())
        val content = ItemContent("First", "note", "Secure note", "note", emptyList())
        val id = Items(first, made).save(null, content).id
        val schema = org.json.JSONObject(java.io.File("schemas/com.itbutik.passvault.storage.VaultDb/$version.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("old$version.db").apply { parentFile!!.mkdirs() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("ATTACH DATABASE '${context.getDatabasePath("new$version.db").path}' AS new")
            val tables = schema.getJSONArray("entities")
            for (i in 0 until tables.length()) tables.getJSONObject(i).let { t ->
                val name = t.getString("tableName"); db.execSQL(t.getString("createSql").replace("\${TABLE_NAME}", name))
                val fields = t.getJSONArray("fields"); val columns = (0 until fields.length()).joinToString { fields.getJSONObject(it).getString("columnName") }
                db.execSQL("INSERT INTO main.$name ($columns) SELECT $columns FROM new.$name")
            }
            val setup = schema.getJSONArray("setupQueries"); for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
        }
        val store = RoomVaultStore.open(context, "old$version.db"); store.load()
        val v = Vault(store, phone, clock, KdfParams(64, 1, 1))
        assertEquals(Attempt.Success, v.unlock("mango river 42".toCharArray()))
        val items = Items(v, store)
        if (version == 1) assertTrue(items.list().isEmpty()) else assertEquals(content, items.open(id)!!.content)
        items.save(null, content, lock = NewLock.unique(items.uniqueKey("quiet lantern 5".toCharArray()))); assertEquals(if (version == 1) 1 else 2, items.list().size)
    }

    /** After a password change or a delete, the old encrypted copies must be gone from every file, not only from the tables. */
    @Test fun nothingOldIsLeftInTheFiles() = background {
        val name = "traces.db"
        val dir = context.getDatabasePath(name).parentFile!!
        fun has(b: ByteArray) = dir.listFiles()!!.filter { it.name.startsWith(name) }.any { f -> String(f.readBytes(), Charsets.ISO_8859_1).contains(String(b, Charsets.ISO_8859_1)) }
        val store = RoomVaultStore.open(context, name).apply { load() }
        val vault = Vault(store, phone, clock, KdfParams(64, 1, 1)); val items = Items(vault, store)
        vault.create("mango river 42".toCharArray(), "k7m2".toCharArray())
        val id = items.save(null, ItemContent("Bank", "note", "Secure note", "note", emptyList())).run { close(); id }
        val slot = store.header()!!.master.vaultKey; val row = store.item(id)!!
        assertTrue("the test can see saved data", has(slot) && has(row.itemKey))
        vault.changeMaster("mango river 42".toCharArray(), "teacup violin 9".toCharArray()); items.delete(id)
        assertFalse("old master password's copy of the key", has(slot)); assertFalse("deleted item", has(row.itemKey) || has(row.contents) || has(row.summary))
    }
}
