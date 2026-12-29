package com.itbutik.passvault.storage

import android.content.Context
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
import com.itbutik.passvault.core.Attempts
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
)

class AttemptsRow(val failures: Int, val waitMs: Long, val startedAt: Long, val boot: Int)

@Entity(tableName = "state")
class StateRow(
    @PrimaryKey val id: Int = 1,
    @Embedded(prefix = "master_") val master: AttemptsRow,
    @Embedded(prefix = "recovery_") val recovery: AttemptsRow,
    val autoLockMs: Long, val masterTypedAt: Long, val masterTypedBoot: Int,
)

@Dao
interface VaultDao {
    @Query("SELECT * FROM header WHERE id = 1") fun header(): HeaderRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun save(row: HeaderRow)
    @Query("SELECT * FROM state WHERE id = 1") fun state(): StateRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun save(row: StateRow)
}

@Database(entities = [HeaderRow::class, StateRow::class], version = 1)
abstract class VaultDb : RoomDatabase() { abstract fun dao(): VaultDao }

/** Keeps the last saved values in memory, so reading them never touches the disk after [load]. */
class RoomVaultStore(private val db: VaultDb) : VaultStore {
    private val dao = db.dao()
    @Volatile private var header: VaultHeader? = null
    @Volatile private var state = VaultState()

    /** Call once, off the main thread, before using the vault. */
    fun load() {
        header = dao.header()?.run { VaultHeader(formatVersion, master.slot(), recovery.slot(), fingerprintVaultKey) }
        state = dao.state()?.run { VaultState(master.attempts(), recovery.attempts(), autoLockMs, masterTypedAt, masterTypedBoot) } ?: VaultState()
    }

    override fun header() = header
    override fun state() = state

    override fun saveHeader(header: VaultHeader) {
        dao.save(HeaderRow(1, header.formatVersion, header.master.row(), header.recovery.row(), header.fingerprintVaultKey))
        this.header = header
    }

    override fun saveState(state: VaultState) {
        dao.save(StateRow(1, state.masterAttempts.row(), state.recoveryAttempts.row(), state.autoLockMs, state.masterTypedAt, state.masterTypedBoot))
        this.state = state
    }

    fun eraseAll() { db.clearAllTables(); load() }

    private fun SlotRow.slot() = PasswordSlot(KdfParams(memoryKiB, iterations, threads), salt, vaultKey, masterLockKey)
    private fun PasswordSlot.row() = SlotRow(kdf.memoryKiB, kdf.iterations, kdf.threads, salt, vaultKey, masterLockKey)
    private fun AttemptsRow.attempts() = Attempts(failures, waitMs, startedAt, boot)
    private fun Attempts.row() = AttemptsRow(failures, waitMs, startedAt, boot)

    companion object {
        fun open(context: Context, name: String = "vault.db") =
            RoomVaultStore(Room.databaseBuilder(context.applicationContext, VaultDb::class.java, name).build())
    }
}
