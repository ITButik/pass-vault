package com.itbutik.passvault

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.itbutik.passvault.core.Field
import com.itbutik.passvault.core.FieldKind
import com.itbutik.passvault.core.FieldSpec
import com.itbutik.passvault.core.ItemContent
import com.itbutik.passvault.core.ItemLock
import com.itbutik.passvault.core.ItemType
import com.itbutik.passvault.core.ItemTypes
import com.itbutik.passvault.core.Items
import com.itbutik.passvault.core.OpenItem

class DraftField(val spec: FieldSpec, value: String, val extra: Boolean) { val text = TextFieldState(value) }

/** One of the user's own types while it is being made or changed. [id] is null for a new one. */
class TypeDraft(val id: String?, from: ItemType?, copied: Boolean = false) {
    val name = TextFieldState(from?.name.orEmpty() + if (copied) " copy" else "")
    var icon by mutableStateOf(from?.icon ?: "id")
    val fields = mutableStateListOf<FieldSpec>().apply { addAll(from?.fields.orEmpty()) }
    private val before = snapshot()
    val changed get() = snapshot() != before
    private fun snapshot() = Triple(name.typed, icon, fields.toList())

    fun addField(name: String, kind: FieldKind): String? {
        val n = name.trim()
        return fieldProblem(n, fields.map { it.name }, fields.size, "This type") ?: run { fields += FieldSpec(n, kind); null }
    }
}

private fun fieldProblem(name: String, taken: List<String>, count: Int, where: String) = when {
    name.isEmpty() -> "Give the field a name."
    (taken + listOf("Title", "Notes")).any { it.equals(name, ignoreCase = true) } -> "$where already has a field with that name."
    count >= Items.MAX_EXTRA -> "You can add up to ${Items.MAX_EXTRA} fields."
    else -> null
}

/** The form being filled in. Lives in memory only, and is cleared when it closes or the vault locks. */
class Draft(val type: ItemType, val item: OpenItem? = null) {
    /** Uses the type as it was saved with the item when that type no longer exists (T8). */
    constructor(item: OpenItem, own: List<ItemType>) : this(ItemTypes.find(item.content.typeId) ?: own.firstOrNull { it.id == item.content.typeId } ?: item.content.run { ItemType(typeId, typeName, icon, emptyList()) }, item)

    val title = TextFieldState(item?.content?.title.orEmpty())
    val notes = TextFieldState(item?.content?.notes.orEmpty())
    val nickname = TextFieldState(item?.nickname.orEmpty())
    var hidden by mutableStateOf(item?.hidden ?: false)
    val fields = mutableStateListOf<DraftField>()
    var lock by mutableStateOf(item?.lock ?: ItemLock.STANDARD)
    /** Goes up each time the page should scroll to the lock choices. */
    var showLocks by mutableIntStateOf(0)
    /** T3: a PIN or CVV behind the Standard lock. Not repeated once the user has kept it that way. */
    val shouldSuggestLock get() = lock == ItemLock.STANDARD && !keptStandard && fields.any { it.spec.kind == FieldKind.PIN && it.text.text.isNotBlank() }
    private val keptStandard = item != null && item.lock == ItemLock.STANDARD && item.content.fields.any { it.kind == FieldKind.PIN && it.value.isNotBlank() }

    init {
        val old = item?.content?.fields.orEmpty()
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
        return fieldProblem(n, fields.map { it.spec.name }, fields.count { it.extra }, "This item") ?: run { fields += DraftField(FieldSpec(n, kind), "", true); null }
    }

    fun clear() = (fields.map { it.text } + title + notes + nickname).forEach { it.clearText() }

    private fun snapshot() = listOf(content(), hidden, nickname.typed, lock)
}

val TextFieldState.typed get() = text.toString()
