package com.itbutik.passvault.core

/** One of the user's own item types, encrypted with the vault key. */
class TypeRecord(val id: String, val sealed: ByteArray)

interface TypeStore {
    fun types(): List<TypeRecord>
    fun saveType(record: TypeRecord)
    fun deleteType(id: String)
}

/** The user's own item types (T7, T8). Items carry their own field names, so changing or deleting a type never touches them. */
class Types(private val vault: Vault, private val store: TypeStore) {
    /** A type that can't be read is left out, because its items still open without it. */
    fun list(): List<ItemType> = vault.withVaultKey { vk ->
        store.types().mapNotNull { r -> try { open(vk, r) } catch (e: WrongKeyException) { null } }.sortedBy { it.name.lowercase() }
    }

    /** Adds a type, or replaces the one with this [id]. */
    fun save(id: String?, name: String, icon: String, fields: List<FieldSpec>): ItemType = vault.withVaultKey { vk ->
        val type = ItemType(id ?: (PREFIX + Crypto.randomBytes(16).joinToString("") { "%02x".format(it) }), name, icon, fields)
        require(type.id.startsWith(PREFIX)) { "Built-in types can't be changed" }
        store.saveType(seal(vk, type)); type
    }

    fun delete(id: String) = vault.withVaultKey { store.deleteType(id) }

    internal companion object {
        /** Keeps these apart from the built-in types' ids. Saved with items, so never change it. */
        const val PREFIX = "own-"
        private fun ctx(id: String) = "passvault/${Vault.FORMAT}/type/$id"
        fun seal(vk: Key256, type: ItemType) = TypeRecord(type.id, Crypto.seal(vk, Codec.type(type), ctx(type.id)))
        fun open(vk: Key256, r: TypeRecord) = Codec.type(r.id, Crypto.open(vk, r.sealed, ctx(r.id)))
    }
}
