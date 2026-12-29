package com.itbutik.passvault.storage

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.itbutik.passvault.core.Attempts
import com.itbutik.passvault.core.BackupStore
import com.itbutik.passvault.core.TypeRecord
import com.itbutik.passvault.core.TypeStore
import com.itbutik.passvault.core.ItemHead
import com.itbutik.passvault.core.ItemRecord
import com.itbutik.passvault.core.ItemStore
import com.itbutik.passvault.core.KdfParams
import com.itbutik.passvault.core.PasswordSlot
import com.itbutik.passvault.core.VaultHeader
import com.itbutik.passvault.core.VaultState
import com.itbutik.passvault.core.VaultStore

class SlotRow(
    val memoryKiB: Int, val iterations: Int, val threads: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val salt: ByteArray,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vaultKey: ByteArray,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val masterLockKey: ByteArray,
)

/** One row, replaced in a single step, so a power cut leaves either the old or the new version (Q2). */
@Entity(tableName = "header")
class HeaderRow(
    @PrimaryKey val id: Int = 1,
    val formatVersion: Int,
    @Embedded(prefix = "master_") val master: SlotRow,
    @Embedded(prefix = "recovery_") val recovery: SlotRow,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val fingerprintVaultKey: ByteArray?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val fingerprintItemKey: ByteArray?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val fingerprintItemKeyBackup: ByteArray?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val fingerprintUniqueKey: ByteArray?,
    val fingerprintUniqueId: String?,
)

class AttemptsRow(val failures: Int, val waitMs: Long, val startedAt: Long, val boot: Int)

@Entity(tableName = "state")
class StateRow(
    @PrimaryKey val id: Int = 1,
    @Embedded(prefix = "master_") val master: AttemptsRow,
    @Embedded(prefix = "recovery_") val recovery: AttemptsRow,
    val autoLockMs: Long, val masterTypedAt: Long, val masterTypedBoot: Int,
    @ColumnInfo(defaultValue = "0") val lastBackupAt: Long,
)

/** One row per item, replaced in a single step (Q2). Everything readable is listed in "Data stored on the phone". */
@Entity(tableName = "items")
class ItemRow(
    @PrimaryKey val id: String, val lock: String, val createdAt: Long, val updatedAt: Long,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val summary: ByteArray,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val itemKey: ByteArray,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val contents: ByteArray,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val backupKey: ByteArray?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val salt: ByteArray?,
    val memoryKiB: Int?, val iterations: Int?, val threads: Int?,
    val fingerprintId: String?,
    @ColumnInfo(defaultValue = "0") val failures: Int, @ColumnInfo(defaultValue = "0") val waitMs: Long,
    @ColumnInfo(defaultValue = "0") val waitFrom: Long, @ColumnInfo(defaultValue = "0") val waitBoot: Int,
)

/** The user's own item types, encrypted with the vault key. */
@Entity(tableName = "types")
class TypeRow(@PrimaryKey val id: String, @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val sealed: ByteArray)

class HeadRow(val id: String, val lock: String, val summary: ByteArray)

@Dao
interface VaultDao {
    @Query("SELECT * FROM header WHERE id = 1") fun header(): HeaderRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun save(row: HeaderRow)
    @Query("SELECT * FROM state WHERE id = 1") fun state(): StateRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun save(row: StateRow)
    @Query("SELECT id, lock, summary FROM items") fun heads(): List<HeadRow>
    @Query("SELECT * FROM items WHERE id = :id") fun item(id: String): ItemRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun save(row: ItemRow)
    @Query("DELETE FROM items WHERE id = :id") fun deleteItem(id: String)
    @Query("SELECT * FROM types") fun types(): List<TypeRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun save(row: TypeRow)
    @Query("DELETE FROM types WHERE id = :id") fun deleteType(id: String)
    @Query("DELETE FROM items") fun deleteItems()
    @Query("DELETE FROM types") fun deleteTypes()

    @Transaction
    fun replaceAll(header: HeaderRow, state: StateRow, items: List<ItemRow>, types: List<TypeRow>) {
        deleteItems(); deleteTypes(); items.forEach { save(it) }; types.forEach { save(it) }; save(header); save(state)
    }
}

/** Version 2 added the items table. Version 3 added item locks. Version 4 added own types and the last backup date. */
@Database(entities = [HeaderRow::class, StateRow::class, ItemRow::class, TypeRow::class], version = 4, autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3), AutoMigration(3, 4)])
abstract class VaultDb : RoomDatabase() { abstract fun dao(): VaultDao }

/** Keeps the last saved values in memory, so reading them never touches the disk after [load]. */
class RoomVaultStore(private val db: VaultDb) : VaultStore, ItemStore, TypeStore, BackupStore {
    private val dao = db.dao()
    @Volatile private var header: VaultHeader? = null
    @Volatile private var state = VaultState()

    /** Call once, off the main thread, before using the vault. */
    fun load() {
        header = dao.header()?.run { VaultHeader(formatVersion, master.slot(), recovery.slot(), fingerprintVaultKey, fingerprintItemKey, fingerprintItemKeyBackup, fingerprintUniqueKey, fingerprintUniqueId) }
        state = dao.state()?.run { VaultState(master.attempts(), recovery.attempts(), autoLockMs, masterTypedAt, masterTypedBoot, lastBackupAt) } ?: VaultState()
    }

    override fun header() = header
    override fun state() = state

    override fun saveHeader(header: VaultHeader) {
        dao.save(header.row())
        this.header = header
    }
    private fun VaultHeader.row() = let { header -> HeaderRow(1, header.formatVersion, header.master.row(), header.recovery.row(), header.fingerprintVaultKey, header.fingerprintItemKey, header.fingerprintItemKeyBackup, header.fingerprintUniqueKey, header.fingerprintUniqueId) }

    override fun saveState(state: VaultState) {
        dao.save(state.row())
        this.state = state
    }
    private fun VaultState.row() = StateRow(1, masterAttempts.row(), recoveryAttempts.row(), autoLockMs, masterTypedAt, masterTypedBoot, lastBackupAt)

    override fun heads() = dao.heads().map { ItemHead(it.id, it.lock, it.summary) }
    override fun item(id: String) = dao.item(id)?.run {
        ItemRecord(id, lock, createdAt, updatedAt, summary, itemKey, contents, backupKey, salt,
            if (memoryKiB != null && iterations != null && threads != null) KdfParams(memoryKiB, iterations, threads) else null, fingerprintId, Attempts(failures, waitMs, waitFrom, waitBoot))
    }
    override fun saveItem(record: ItemRecord) = dao.save(record.row())
    private fun ItemRecord.row() =
        ItemRow(id, lock, createdAt, updatedAt, summary, itemKey, contents, backupKey, salt, kdf?.memoryKiB, kdf?.iterations, kdf?.threads, fingerprintId, attempts.failures, attempts.waitMs, attempts.startedAt, attempts.boot)
    override fun deleteItem(id: String) = dao.deleteItem(id)

    override fun types() = dao.types().map { TypeRecord(it.id, it.sealed) }
    override fun saveType(record: TypeRecord) = dao.save(TypeRow(record.id, record.sealed))
    override fun deleteType(id: String) = dao.deleteType(id)

    override fun replaceAll(header: VaultHeader, state: VaultState, items: List<ItemRecord>, types: List<TypeRecord>) {
        dao.replaceAll(header.row(), state.row(), items.map { it.row() }, types.map { TypeRow(it.id, it.sealed) })
        this.header = header; this.state = state
    }

    fun eraseAll() { db.clearAllTables(); load() }

    private fun SlotRow.slot() = PasswordSlot(KdfParams(memoryKiB, iterations, threads), salt, vaultKey, masterLockKey)
    private fun PasswordSlot.row() = SlotRow(kdf.memoryKiB, kdf.iterations, kdf.threads, salt, vaultKey, masterLockKey)
    private fun AttemptsRow.attempts() = Attempts(failures, waitMs, startedAt, boot)
    private fun Attempts.row() = AttemptsRow(failures, waitMs, startedAt, boot)

    companion object {
        /**
         * The simple journal is emptied after every save, and freed space is overwritten, so old encrypted keys don't linger in the files
         * after a password change. It also waits for the disk, so a power cut can't undo a counted wrong attempt (S17).
         */
        fun open(context: Context, name: String = "vault.db") = RoomVaultStore(
            Room.databaseBuilder(context.applicationContext, VaultDb::class.java, name).setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) { db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() } }
                }).build(),
        )
    }
}
