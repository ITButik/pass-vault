package com.itbutik.passvault

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.itbutik.passvault.core.Field
import com.itbutik.passvault.core.FieldKind
import com.itbutik.passvault.core.FieldSpec
import com.itbutik.passvault.core.ItemContent
import com.itbutik.passvault.core.ItemType
import com.itbutik.passvault.core.ItemTypes
import com.itbutik.passvault.core.Items
import com.itbutik.passvault.core.OpenItem

class DraftField(val spec: FieldSpec, value: String, val extra: Boolean) { val text = TextFieldState(value) }

/** The form being filled in. Lives in memory only, and is cleared when it closes or the vault locks. */
class Draft private constructor(val id: String?, val type: ItemType, saved: OpenItem?) {
    constructor(type: ItemType) : this(null, type, null)
    /** Uses the type as it was saved with the item when that type no longer exists (T8). */
    constructor(item: OpenItem) : this(item.id, ItemTypes.find(item.content.typeId) ?: item.content.run { ItemType(typeId, typeName, icon, emptyList()) }, item)

    val title = TextFieldState(saved?.content?.title.orEmpty())
    val notes = TextFieldState(saved?.content?.notes.orEmpty())
    val nickname = TextFieldState(saved?.nickname.orEmpty())
    var hidden by mutableStateOf(saved?.hidden ?: false)
    val fields = mutableStateListOf<DraftField>()

    init {
        val old = saved?.content?.fields.orEmpty()
        val names = type.fields.map { it.name }
        type.fields.forEach { spec -> fields += DraftField(spec, old.firstOrNull { !it.extra && it.name == spec.name }?.value.orEmpty(), false) }
        old.filter { it.extra || it.name !in names }.forEach { fields += DraftField(FieldSpec(it.name, it.kind), it.value, true) }
    }

    /** Opens by itself when one of these fields is filled (T10). */
    var more by mutableStateOf(fields.any { it.spec.more && it.text.text.isNotEmpty() })
    private val before = snapshot()
    val changed get() = snapshot() != before

    fun content() = ItemContent(
        title.typed.trim(), type.id, type.name, type.icon,
        fields.filter { it.extra || it.text.text.isNotBlank() }.map { Field(it.spec.name, it.spec.kind, if (it.spec.kind.secret || it.spec.kind == FieldKind.LONG) it.text.typed else it.text.typed.trim(), it.extra) },
        notes.typed,
    )

    /** The first thing still needed before saving, or null. */
    fun missing(): String? = if (title.text.isBlank()) "a title" else fields.firstOrNull { it.spec.required && it.text.text.isBlank() }?.let { "“${it.spec.name}”" }

    /** Returns what is wrong, or null once the field is added (T6). */
    fun addField(name: String, kind: FieldKind): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "Give the field a name."
            (fields.map { it.spec.name } + listOf("Title", "Notes")).any { it.equals(n, ignoreCase = true) } -> "This item already has a field with that name."
            fields.count { it.extra } >= Items.MAX_EXTRA -> "You can add up to ${Items.MAX_EXTRA} fields."
            else -> { fields += DraftField(FieldSpec(n, kind), "", true); null }
        }
    }

    fun clear() = (fields.map { it.text } + title + notes + nickname).forEach { it.clearText() }

    private fun snapshot() = Triple(content(), hidden, nickname.typed)
}

val TextFieldState.typed get() = text.toString()
