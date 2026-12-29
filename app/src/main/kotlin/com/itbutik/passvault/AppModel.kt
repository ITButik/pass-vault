package com.itbutik.passvault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import com.itbutik.passvault.core.Attempt
import com.itbutik.passvault.core.BackupException
import com.itbutik.passvault.core.BackupFile
import com.itbutik.passvault.core.BackupProblem
import com.itbutik.passvault.core.Backups
import com.itbutik.passvault.core.Field
import com.itbutik.passvault.core.FieldKind
import com.itbutik.passvault.core.FingerprintUse
import com.itbutik.passvault.core.ItemContent
import com.itbutik.passvault.core.ItemLock
import com.itbutik.passvault.core.ItemType
import com.itbutik.passvault.core.ItemTypes
import com.itbutik.passvault.core.Items
import com.itbutik.passvault.core.Key256
import com.itbutik.passvault.core.ListedItem
import com.itbutik.passvault.core.NewLock
import com.itbutik.passvault.core.OpenBackup
import com.itbutik.passvault.core.OpenItem
import com.itbutik.passvault.core.Rules
import com.itbutik.passvault.core.SameAsMasterException
import com.itbutik.passvault.core.TooManyKeysException
import com.itbutik.passvault.core.Tried
import com.itbutik.passvault.core.Types
import com.itbutik.passvault.core.UniqueKey
import com.itbutik.passvault.core.Vault
import com.itbutik.passvault.core.WrongKeyException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FingerprintStatus { READY, NOT_SET_UP, UNAVAILABLE }

/** Why a scan ended without a fingerprint. [text] is null when nothing went wrong, and [useOther] is false when the user simply backed out. */
class ScanEnd(val text: String?, val useOther: Boolean = true)

/** The phone's fingerprint check. Every call needs a new scan. */
interface FingerprintPort {
    fun status(): FingerprintStatus
    /** False when the phone's fingerprints changed and this key was cancelled. */
    fun works(use: FingerprintUse, sealed: ByteArray): Boolean
    fun turnOn(use: FingerprintUse, title: String, onReleased: (seal: (ByteArray) -> ByteArray) -> Unit, onFail: (ScanEnd) -> Unit)
    fun unlock(use: FingerprintUse, title: String, other: String, sealed: ByteArray, onReleased: (open: (ByteArray) -> ByteArray) -> Unit, onChanged: () -> Unit, onFail: (ScanEnd) -> Unit)
}

/** A panel that asks for the master password or an item's unique key. */
class Ask(
    val title: String, val text: String, val label: String, val button: String,
    /** The item whose unique key is asked for. Null for the master password. */
    val keyOf: String? = null, val noWait: Boolean = false, val danger: Boolean = false, val onForgot: (() -> Unit)? = null, val onTyped: (String) -> Unit,
)
/** A panel for choosing a unique key. */
class AskNewKey(val backup: Boolean, val onKey: (UniqueKey) -> Unit)

enum class Screen(val back: Screen? = null) {
    LOADING, WELCOME, NEW_MASTER(WELCOME), NEW_RECOVERY(NEW_MASTER), SETUP_FINGERPRINT,
    UNLOCK, RECOVER(UNLOCK), RECOVER_MASTER(UNLOCK),
    HOME, CHOOSE_TYPE(HOME), EDIT_ITEM(HOME), ITEM(HOME), CHANGE_LOCK(ITEM), SETTINGS(HOME), CHANGE_MASTER(SETTINGS), CHANGE_RECOVERY(SETTINGS),
    BACKUP(SETTINGS), RESTORE(SETTINGS), TYPES(SETTINGS), EDIT_TYPE(TYPES), DELETE_ALL(SETTINGS);

    val needsOpenVault get() = this !in setOf(LOADING, WELCOME, NEW_MASTER, NEW_RECOVERY, UNLOCK, RECOVER, RECOVER_MASTER)
}
enum class Sheet { ROOTED, FINGERPRINT_CHANGED, TURN_ON_FINGERPRINT, AUTO_LOCK, TEST_TOOLS, UNSAVED, ADD_FIELD, DELETE_ITEM, DAMAGED, ASK, NEW_KEY, STRONGER_LOCK, FINGERPRINT_BACK, DELETE_TYPE, BACKUP_SAVED, BAD_BACKUP, REPLACE_VAULT, RESTORED }

/** What a finished or opened backup holds. */
class BackupInfo(val createdAt: Long, val items: Int, val leftOut: Int = 0)

/** A place for a backup file that the user picked in Android's own file picker. */
interface PickedFile {
    fun read(): ByteArray
    fun write(bytes: ByteArray)
    fun delete()
}
/** Opens Android's file picker. The answer comes back through [AppModel.savePicked] or [AppModel.openPicked]. */
interface FilePort {
    fun chooseNew(name: String)
    fun chooseExisting()
}

data class Ui(
    val screen: Screen = Screen.LOADING, val sheet: Sheet? = null,
    val busy: Boolean = false, val finished: Int = 0, val error: String? = null, val message: String? = null,
    val fingerprint: FingerprintStatus = FingerprintStatus.UNAVAILABLE,
    val fingerprintOn: Boolean = false, val fingerprintUsable: Boolean = false, val autoLockMs: Long = 60_000,
    /** Null until the list has been read. */
    val items: List<ListedItem>? = null, val filter: String? = null,
    val open: OpenItem? = null, val draft: Draft? = null, val lockChoice: ItemLock = ItemLock.STANDARD,
    /** The user's own types. */
    val types: List<ItemType> = emptyList(), val typeDraft: TypeDraft? = null,
    val lastBackupAt: Long = 0, val backup: BackupInfo? = null, val badBackup: BackupProblem? = null,
    val ask: Ask? = null, val askNewKey: AskNewKey? = null,
)

class AppModel(
    private val vault: Vault, private val items: Items, private val types: Types, private val backups: Backups, private val work: CoroutineDispatcher,
    private val copyText: (text: String, secret: Boolean) -> Unit, private val erase: () -> Unit, private val rooted: Boolean = false,
) : ViewModel() {
    private val state = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = state
    var fingerprint: FingerprintPort? = null
    var files: FilePort? = null
    private var pendingMaster: CharArray? = null
    private var pendingCode: CharArray? = null
    private var messageJob: Job? = null
    private var askedOnce = false
    private var inFront = false
    private var lockedByHand = false
    private var idleJob: Job? = null
    private var damaged: ListedItem? = null
    private var newBackup: BackupFile? = null
    /** A chosen backup, still encrypted. Kept if the vault locks while the file picker is open. */
    private var chosenBackup: ByteArray? = null
    private var openBackup: OpenBackup? = null
    val search = TextFieldState()

    fun start(load: () -> Unit, locked: Flow<Unit>) {
        viewModelScope.launch {
            withContext(work) { load() }
            go(home())
            if (rooted) show(Sheet.ROOTED)
            offerFingerprint()
        }
        viewModelScope.launch { locked.collect { onLocked() } }
    }

    /** Called each time the app comes to the front. */
    fun onResume() {
        inFront = true
        refresh()
        offerFingerprint()
    }

    fun onPause() { inFront = false }

    /** Shows the fingerprint box by itself once per visit, but not right after the user tapped Lock now. */
    private fun offerFingerprint() {
        val s = state.value
        if (inFront && s.screen == Screen.UNLOCK && s.sheet == null && s.fingerprintUsable && !askedOnce && !s.busy) fingerprintUnlock()
    }

    private fun home() = when { !vault.exists -> Screen.WELCOME; vault.isUnlocked -> Screen.HOME; else -> Screen.UNLOCK }

    fun go(target: Screen) {
        // The vault may have been locked while something was being saved or opened.
        val screen = if (target.needsOpenVault && !vault.isUnlocked) Screen.UNLOCK else target
        if (screen != Screen.EDIT_ITEM) { state.value.draft?.clear(); state.update { it.copy(draft = null) } }
        if (screen != Screen.EDIT_TYPE) state.update { it.copy(typeDraft = null) }
        if (screen != Screen.RESTORE && screen != Screen.UNLOCK) chosenBackup = null
        closeBackup()
        if (screen !in setOf(Screen.EDIT_ITEM, Screen.ITEM, Screen.CHANGE_LOCK)) hold(null)
        if (!screen.needsOpenVault) { search.clearText(); state.update { it.copy(items = null, filter = null, types = emptyList()) } }
        if (screen == Screen.WELCOME || screen == Screen.UNLOCK || screen == Screen.HOME) forget()
        state.update { it.copy(screen = screen, sheet = null, ask = null, askNewKey = null, error = null, message = null) }
        refresh()
        touched()
        if (screen == Screen.HOME) loadItems()
    }

    /** False when there is nothing to go back to, so Android closes the app. */
    fun back(): Boolean {
        val s = state.value
        if (s.busy) return true
        if (s.sheet != null) { closeSheet(); return true }
        if (s.screen == Screen.EDIT_ITEM) { if (s.draft?.changed == true) show(Sheet.UNSAVED) else leaveForm(); return true }
        if (s.screen == Screen.EDIT_TYPE && s.typeDraft?.changed == true) { show(Sheet.UNSAVED); return true }
        go(s.screen.back ?: return false)
        return true
    }

    fun show(sheet: Sheet) = state.update { it.copy(sheet = sheet, ask = null, askNewKey = null, error = null, message = null) }
    fun closeSheet() {
        if (state.value.sheet == Sheet.REPLACE_VAULT || state.value.ask?.noWait == true) { closeBackup(); chosenBackup = null }
        hideSheet()
    }
    private fun hideSheet() = state.update { it.copy(sheet = null, ask = null, askNewKey = null, error = null) }

    private fun refresh() = state.update {
        val status = fingerprint?.status() ?: FingerprintStatus.UNAVAILABLE
        it.copy(fingerprint = status, fingerprintOn = vault.fingerprintOn, autoLockMs = vault.state.autoLockMs, lastBackupAt = vault.state.lastBackupAt,
            fingerprintUsable = status == FingerprintStatus.READY && vault.fingerprintAllowedNow)
    }

    private fun onLocked() {
        askedOnce = lockedByHand
        lockedByHand = false
        if (state.value.screen.needsOpenVault) go(Screen.UNLOCK) else refresh()
        offerFingerprint()
    }

    // ---- setting up ----

    fun chooseMaster(first: String, second: String) {
        if (!passes(Rules.checkMaster(first, second), MASTER_PROBLEMS)) return
        pendingMaster = first.toCharArray()
        go(Screen.NEW_RECOVERY)
    }

    fun createVault(code: String, again: String) {
        if (!passes(Rules.checkRecovery(code, again), CODE_PROBLEMS)) return
        val master = pendingMaster ?: return go(Screen.NEW_MASTER)
        busy({ vault.create(master, code.trim().toCharArray()) }) { forget(); go(Screen.SETUP_FINGERPRINT) }
    }

    fun finishSetup() { go(Screen.HOME); say("Your vault is ready") }

    // ---- opening ----

    fun lockNow(lock: () -> Unit) { lockedByHand = true; lock() }

    fun unlock(master: String) {
        if (master.isEmpty()) return fail("Type your master password.")
        attempt(MASTER, { vault.unlock(master.toCharArray()) }) { enter() }
    }

    /** After unlocking. A backup file chosen before the vault locked is picked up again. */
    private fun enter() {
        val file = chosenBackup
        go(Screen.HOME)
        if (file != null) { go(Screen.RESTORE); chosenBackup = file; askBackupPassword() }
    }

    fun fingerprintUnlock() {
        val port = fingerprint ?: return
        val sealed = vault.fingerprintBlob() ?: return
        askedOnce = true
        port.unlock(FingerprintUse.APP, "Unlock Pass Vault", "Use master password", sealed, onReleased = { open ->
            busy({ vault.unlockWithFingerprint(open) }) { enter() }
        }, onChanged = {
            busy({ dropDeadKeys(port) }) { refresh(); show(Sheet.FINGERPRINT_CHANGED) }
        }, onFail = { end -> fail(end.text?.let { "$it Type your master password." }) })
    }

    fun checkCode(code: String) {
        if (code.isBlank()) return fail("Type your recovery code.")
        attempt(CODE, { vault.checkRecoveryCode(code.trim().toCharArray()) }) {
            pendingCode = code.trim().toCharArray()
            go(Screen.RECOVER_MASTER)
        }
    }

    fun recover(first: String, second: String) {
        if (!passes(Rules.checkMaster(first, second), MASTER_PROBLEMS)) return
        val code = pendingCode ?: return go(Screen.RECOVER)
        attempt(CODE, { vault.recover(code, first.toCharArray()) }) { go(Screen.HOME); say("Master password changed") }
    }

    // ---- items ----

    private fun loadItems() {
        viewModelScope.launch {
            val (own, list) = withContext(work) { runCatching { types.list() to items.list() }.getOrNull() } ?: return@launch
            // An item keeps the type name it was saved with, but the list shows the type's current one.
            val now = own.associateBy { it.id }
            if (vault.isUnlocked) state.update { it.copy(types = own, items = list.map { i -> now[i.typeId]?.let { t -> i.copy(typeName = t.name, icon = t.icon) } ?: i }) }
        }
    }

    fun filter(typeId: String?) = state.update { it.copy(filter = typeId) }

    /** Keeps one open item at a time, and clears the keys of the one before (S16). */
    private fun hold(item: OpenItem?) {
        val before = state.value.open
        if (before !== item) before?.close()
        state.update { it.copy(open = item) }
    }

    fun openItem(id: String) {
        val item = state.value.items?.firstOrNull { it.id == id } ?: return
        when (item.lock) {
            null -> showDamaged(item)
            ItemLock.STANDARD -> opening(item) { items.open(id) }
            ItemLock.MASTER, ItemLock.UNIQUE -> askToOpen(item, if (item.lock == ItemLock.MASTER) "“${item.title}” asks for it every time." else "Type the key you made for “${item.title}”.")
            ItemLock.FINGERPRINT, ItemLock.FINGERPRINT_UNIQUE -> scanToOpen(item)
        }
    }

    private fun opened(item: OpenItem) { hold(item); go(Screen.ITEM) }
    private fun showDamaged(item: ListedItem) { damaged = item; show(Sheet.DAMAGED) }

    private fun opening(item: ListedItem, job: () -> OpenItem?) = busy({ runCatching(job) }) { r ->
        when {
            !vault.isUnlocked -> r.getOrNull()?.close()
            r.isFailure -> showDamaged(item)
            else -> r.getOrNull()?.let(::opened) ?: go(Screen.HOME)
        }
    }

    private fun scanToOpen(item: ListedItem) {
        val port = fingerprint
        val backup = "Open “${item.title}” with its backup."
        if (port?.status() != FingerprintStatus.READY) return askToOpen(item, "Fingerprint isn’t available right now. $backup")
        val changed = { askToOpen(item, "Fingerprint stopped working for this item because the fingerprints on this phone changed. $backup", offerFingerprint = true) }
        busy({ runCatching { items.sealedFingerprintKey(item.id) } }) { r ->
            if (r.isFailure) return@busy showDamaged(item)
            val sealed = r.getOrNull() ?: return@busy changed()
            port.unlock(use(item.lock!!), "Open “${item.title}”", if (item.lock!!.uniqueKey) "Use unique key" else "Use master password", sealed, onReleased = { open ->
                opening(item) { items.openWithFingerprint(item.id, open) }
            }, onChanged = { busy({ dropDeadKeys(port) }) { refresh(); changed() } }, onFail = { end -> if (end.useOther) askToOpen(item, listOfNotNull(end.text, backup).joinToString(" ")) })
        }
    }

    /** Asks for the master password or the unique key, whichever this item uses by itself or as its backup. */
    private fun askToOpen(item: ListedItem, text: String, offerFingerprint: Boolean = false) {
        val byKey = item.lock!!.uniqueKey
        val done = { open: OpenItem -> opened(open); if (offerFingerprint && state.value.open === open) show(Sheet.FINGERPRINT_BACK) }
        val panel = Ask(
            if (byKey) "Unique key needed" else "Master password needed", text, if (byKey) "Unique key" else "Master password", "Open item",
            keyOf = item.id.takeIf { byKey }, onForgot = if (byKey) ({ askToDelete(item.id, item.title) }) else null,
        ) { typed ->
            if (typed.isEmpty()) fail(if (byKey) "Type the unique key." else "Type your master password.")
            else attemptFor(if (byKey) KEY else MASTER, { if (byKey) items.openWithUniqueKey(item.id, typed.toCharArray()) else items.openWithMaster(item.id, typed.toCharArray()) }, item, done)
        }
        if (byKey) busy({ items.prepareUniqueKey(item.id) }) { ask(panel) } else ask(panel)
    }

    private fun ask(panel: Ask) { show(Sheet.ASK); state.update { it.copy(ask = panel) } }

    private fun askMaster(title: String, text: String, button: String, danger: Boolean = false, onTyped: (String) -> Unit) =
        ask(Ask(title, text, "Master password", button, danger = danger) { if (it.isEmpty()) fail("Type your master password.") else onTyped(it) })

    fun copy(field: Field) {
        val text = if (field.kind == FieldKind.CARD) field.value.filter { it.isLetterOrDigit() } else field.value
        copyText(text, field.kind.secret)
        say(if (field.kind.secret) "${field.name} copied. Clears in 30 seconds." else "${field.name} copied")
    }

    fun newItem(type: ItemType) = startForm(Draft(type))
    fun editItem() { startForm(Draft(state.value.open ?: return, state.value.types)) }
    private fun startForm(draft: Draft) { go(Screen.EDIT_ITEM); state.update { it.copy(draft = draft) } }

    /** Closes the form without saving. */
    fun leaveForm() = go(if (state.value.open != null) Screen.ITEM else Screen.CHOOSE_TYPE)

    fun addField(name: String, kind: FieldKind) {
        val problem = state.value.run { typeDraft?.addField(name, kind) ?: draft?.addField(name, kind) }
        if (problem == null) closeSheet() else fail(problem)
    }

    fun saveItem(keepStandard: Boolean = false) {
        val d = state.value.draft ?: return
        closeSheet()
        d.missing()?.let { return fail("Add $it before saving.") }
        if (d.shouldSuggestLock && !keepStandard) return show(Sheet.STRONGER_LOCK)
        setUpLock(d.lock, d.item?.lock) { lock -> save(d.item, d.content(), d.hidden, d.nickname.typed, lock, "Changes saved") }
    }
    fun pickLock() { closeSheet(); state.value.draft?.let { it.showLocks++ } }

    private fun save(item: OpenItem?, content: ItemContent, hidden: Boolean, nickname: String, lock: NewLock?, done: String) =
        busy({ try { items.save(item, content, hidden, nickname, lock) } finally { lock?.close() } }) { saved ->
            hold(saved)
            state.update { it.copy(filter = null) }
            search.clearText()
            if (item == null) { go(Screen.HOME); say("Item saved") } else { go(Screen.ITEM); say(done) }
        }

    fun askToDelete() { state.value.open?.let { if (it.lock == ItemLock.STANDARD) show(Sheet.DELETE_ITEM) else askToDelete(it.id, it.content.title) } }
    /** L10: a locked item can go with the master password alone. */
    private fun askToDelete(id: String, name: String) = askMaster("Delete this item?", "“$name” will be gone for good. Type your master password to confirm.", "Delete item", danger = true) { typed ->
        attempt(MASTER, { items.delete(id, typed.toCharArray()) }) { deleted() }
    }
    fun deleteDamaged() { val d = damaged ?: return; if (d.lock == ItemLock.STANDARD) delete(d.id) else askToDelete(d.id, d.title) }
    fun deleteItem() { delete((state.value.open ?: return).id) }
    private fun delete(id: String) = busy({ items.delete(id) }) { deleted() }
    private fun deleted() { damaged = null; go(Screen.HOME); say("Item deleted") }

    // ---- locks ----

    fun changeLock() { val item = state.value.open ?: return; go(Screen.CHANGE_LOCK); state.update { it.copy(lockChoice = item.lock) } }
    fun chooseLock(lock: ItemLock) = state.update { it.copy(lockChoice = lock, error = null) }

    fun saveLock() {
        val item = state.value.open ?: return
        val lock = state.value.lockChoice
        if (lock == item.lock) go(Screen.ITEM) else setUpLock(lock, item.lock) { relock(item, it, "Lock changed") }
    }
    private fun relock(item: OpenItem, lock: NewLock?, done: String) = save(item, item.content, item.hidden, item.nickname, lock, done)

    /** L9: the current key first, unless the item was opened by fingerprint. */
    fun changeUniqueKey() {
        val item = state.value.open ?: return
        if (item.lock == ItemLock.FINGERPRINT_UNIQUE) return setUpLock(item.lock, null) { relock(item, it, "Unique key changed") }
        busy({ items.prepareUniqueKey(item.id) }) {
            ask(Ask("Current key needed", "Type the current key before choosing a new one.", "Unique key", "Continue", keyOf = item.id) { typed ->
                if (typed.isEmpty()) fail("Type the unique key.")
                else attemptFor(KEY, { items.openWithUniqueKey(item.id, typed.toCharArray()) }) { it.close(); setUpLock(ItemLock.UNIQUE, null) { lock -> relock(item, lock, "Unique key changed") } }
            })
        }
    }

    /** Asks for whatever [target] needs, then hands over the lock. Null means the item keeps the lock it has. */
    private fun setUpLock(target: ItemLock, now: ItemLock?, done: (NewLock?) -> Unit) {
        when (target) {
            now -> done(null)
            ItemLock.STANDARD -> done(NewLock.standard())
            ItemLock.MASTER -> askMaster("Confirm your master password", "You’ll need it every time you open this item.", "Save item") { typed ->
                attemptFor(MASTER, { items.masterLock(typed.toCharArray()) }) { closeSheet(); done(it) }
            }
            ItemLock.UNIQUE -> askNewKey(backup = false) { done(NewLock.unique(it)) }
            ItemLock.FINGERPRINT -> fingerprintKey(target, {}) { done(NewLock.fingerprint(it)) }
            ItemLock.FINGERPRINT_UNIQUE -> askNewKey(backup = true) { key -> fingerprintKey(target, key::close) { done(NewLock.fingerprint(it, key)) } }
        }
    }

    private fun askNewKey(backup: Boolean, done: (UniqueKey) -> Unit) { show(Sheet.NEW_KEY); state.update { it.copy(askNewKey = AskNewKey(backup) { key -> closeSheet(); done(key) }) } }

    fun chooseUniqueKey(first: String, second: String, understood: Boolean) {
        val panel = state.value.askNewKey ?: return
        if (!passes(Rules.checkUnique(first, second), KEY_PROBLEMS)) return
        if (!understood) return fail("Tick the box to show you understand.")
        busy({ runCatching { items.uniqueKey(first.toCharArray()) } }) { r ->
            r.onSuccess(panel.onKey).onFailure {
                fail(when (it) {
                    is SameAsMasterException -> "Choose a key that’s different from your master password."
                    is TooManyKeysException -> "Too many keys tried. Lock the app, unlock it with your master password, then try again."
                    else -> "Something went wrong and nothing was changed. Please try again."
                })
            }
        }
    }

    private fun use(lock: ItemLock) = if (lock.uniqueKey) FingerprintUse.UNIQUE_BACKUP else FingerprintUse.MASTER_BACKUP

    /** Gets the key behind Fingerprint items by a scan. The first time, or after the phone's fingerprints changed, it is made or turned back on. */
    private fun fingerprintKey(lock: ItemLock, onFail: () -> Unit, done: (Key256) -> Unit) {
        val port = fingerprint
        val stop = { text: String? -> onFail(); fail(text) }
        if (port?.status() != FingerprintStatus.READY) return stop("Fingerprint isn’t available right now. Choose another lock.")
        val turnOn = { key: Key256 ->
            port.turnOn(use(lock), "Lock with your fingerprint", onReleased = { seal ->
                busy({ runCatching { items.turnOnFingerprint(lock, key, seal) } }) { r ->
                    if (r.isSuccess) { refresh(); done(key) } else { key.wipe(); stop("Fingerprint didn’t work, so nothing was saved. Try again.") }
                }
            }, onFail = { end -> key.wipe(); stop(end.text?.let { "$it Nothing was saved. Try again." }) })
        }
        val sealed = items.sealedFingerprintKey(lock)
        when {
            sealed != null -> port.unlock(use(lock), "Lock with your fingerprint", "Cancel", sealed, onReleased = { open ->
                busy({ runCatching { items.fingerprintKeyFromScan(lock, open) } }) { r -> r.onSuccess(done).onFailure { stop("Fingerprint didn’t work, so nothing was saved. Try again.") } }
            }, onChanged = { busy({ dropDeadKeys(port) }) { refresh(); fingerprintKey(lock, onFail, done) } }, onFail = { end -> stop(end.text?.let { "$it Nothing was saved. Try again." }) })
            lock == ItemLock.FINGERPRINT -> askMaster("Confirm your master password", "It’s the backup if your fingerprint doesn’t work. You’re asked only when fingerprint is first turned on for items.", "Continue") { typed ->
                attemptFor(MASTER, { items.fingerprintKeyFromMaster(typed.toCharArray()) }) { closeSheet(); turnOn(it) }
            }
            else -> turnOn(items.newFingerprintKey())
        }
    }

    /** L6: the item was just opened with its backup, so fingerprint can work again. */
    fun turnFingerprintBackOn() {
        val item = state.value.open ?: return
        closeSheet()
        val done = { refresh(); say("Fingerprint turned back on") }
        if (item.lock == ItemLock.FINGERPRINT_UNIQUE) return fingerprintKey(item.lock, {}) { key -> busy({ try { items.reconnectFingerprint(item, key) } finally { key.wipe() } }) { done() } }
        fingerprint?.turnOn(FingerprintUse.MASTER_BACKUP, "Turn fingerprint back on", onReleased = { seal -> busy({ items.turnOnFingerprint(item, seal) }) { done() } }, onFail = { end -> end.text?.let(::say) })
    }

    /** L6: only the keys that the phone cancelled are forgotten, so one that was just turned on stays on. */
    private fun dropDeadKeys(port: FingerprintPort) =
        vault.forgetFingerprints(FingerprintUse.entries.filter { use -> vault.sealedFingerprint(use)?.let { !port.works(use, it) } == true }.toSet())

    /** The form changed, so an old error may no longer be true. */
    fun typing() { fail(null); touched() }

    /** L3: restarts the countdown that closes an open item. Call on every touch and key press. */
    fun touched() {
        idleJob?.cancel()
        val editing = when (state.value.screen) { Screen.ITEM -> false; Screen.EDIT_ITEM, Screen.CHANGE_LOCK -> true; else -> return }
        idleJob = viewModelScope.launch {
            delay(if (editing) EDIT_IDLE_MS else ITEM_IDLE_MS)
            go(Screen.HOME)
            say(if (editing) "Closed after 5 minutes without a touch. Unsaved changes weren’t kept." else "Item closed after 60 seconds without a touch")
        }
    }

    /** L3: an open item closes when the app goes to the background. A form stays until the vault locks. */
    fun onLeave() { if (state.value.screen in setOf(Screen.ITEM, Screen.CHANGE_LOCK)) go(Screen.HOME) }

    // ---- the user's own types ----

    fun newType() = startType(TypeDraft(null, null))
    fun copyType(type: ItemType) = startType(TypeDraft(null, type, copied = true))
    fun editType(type: ItemType) = startType(TypeDraft(type.id, type))
    private fun startType(draft: TypeDraft) { go(Screen.EDIT_TYPE); state.update { it.copy(typeDraft = draft) } }

    fun saveType() {
        val d = state.value.typeDraft ?: return
        hideSheet()
        val name = d.name.typed.trim()
        when {
            name.isEmpty() -> return fail("Give the type a name.")
            (ItemTypes.BUILT_IN + state.value.types).any { it.id != d.id && it.name.equals(name, ignoreCase = true) } -> return fail("You already have a type with that name.")
        }
        busy({ types.save(d.id, name, d.icon, d.fields.toList()); types.list() }) { showTypes(it, "Type saved") }
    }
    fun deleteType() { val id = state.value.typeDraft?.id ?: return; busy({ types.delete(id); types.list() }) { showTypes(it, "Type deleted") } }
    private fun showTypes(all: List<ItemType>, done: String) { go(Screen.TYPES); if (vault.isUnlocked) { state.update { it.copy(types = all) }; say(done) } }

    /** Leaves the form that "Save your changes?" was asked about. */
    fun discard() = if (state.value.screen == Screen.EDIT_TYPE) go(Screen.TYPES) else leaveForm()
    fun saveForm() = if (state.value.screen == Screen.EDIT_TYPE) saveType() else saveItem()

    // ---- backup and restore ----

    /** F16. [own] is false when the master password should open the file. */
    fun makeBackup(own: Boolean, first: String, second: String) {
        if (own && !passes(Rules.checkMaster(first, second), MASTER_PROBLEMS)) return
        askMaster("Approve this backup", "Type your master password to continue.", "Choose where to save") { typed ->
            attemptFor(MASTER, { backups.make(typed.toCharArray(), if (own) first.toCharArray() else null) }) { file ->
                newBackup = file
                hideSheet()
                files?.chooseNew("PassVault-${java.time.LocalDate.now()}.pvb")
            }
        }
    }

    /** The file is read back, so "Backup saved" is only shown when it really was (F17). */
    fun savePicked(place: PickedFile?) {
        val file = newBackup
        newBackup = null
        if (place == null) return say("Backup not saved")
        busy({
            runCatching { place.write(checkNotNull(file).bytes); check(place.read().contentEquals(file.bytes)); vault.backupSaved(file.createdAt) }
                .onFailure { runCatching { place.delete() } }.isSuccess
        }) { saved ->
            refresh()
            if (saved) { show(Sheet.BACKUP_SAVED); state.update { it.copy(backup = BackupInfo(file!!.createdAt, file.items, file.leftOut)) } }
            else fail("The backup couldn’t be saved there. Try again, or choose another place.")
        }
    }

    fun chooseBackup() { fail(null); files?.chooseExisting() }

    fun openPicked(place: PickedFile?) {
        if (place == null) return
        busy({ runCatching { place.read().also(backups::check) } }) { r ->
            r.onSuccess { chosenBackup = it; if (vault.isUnlocked) askBackupPassword() }.onFailure { badBackup((it as? BackupException)?.problem ?: BackupProblem.DAMAGED) }
        }
    }
    private fun badBackup(problem: BackupProblem) { chosenBackup = null; show(Sheet.BAD_BACKUP); state.update { it.copy(badBackup = problem) } }

    private fun askBackupPassword() = ask(Ask("Open this backup", "Type the password this backup was made with. That’s its backup password, or your master password from the day it was made.", "Backup password", "Open backup", noWait = true) { typed ->
        val file = chosenBackup
        if (typed.isEmpty()) fail("Type the backup’s password.")
        else if (file != null) busy({ runCatching { backups.open(file, typed.toCharArray()) } }) { r ->
            r.onSuccess { b ->
                if (!vault.isUnlocked) { b.close(); return@onSuccess }
                chosenBackup = null; openBackup = b; show(Sheet.REPLACE_VAULT); state.update { it.copy(backup = BackupInfo(b.createdAt, b.items)) }
            }.onFailure { if (it is BackupException) badBackup(it.problem) else fail("That password doesn’t open this backup.") }
        }
    })
    private fun closeBackup() { openBackup?.close(); openBackup = null }

    /** F19. The master password is needed because the items are locked again with this phone's own keys. */
    fun restore(master: String) {
        val b = openBackup ?: return
        if (master.isEmpty()) return fail("Type your master password.")
        attempt(MASTER, { backups.restore(b, master.toCharArray()) }) {
            val info = BackupInfo(b.createdAt, b.items)
            go(Screen.HOME)
            if (vault.isUnlocked) { show(Sheet.RESTORED); state.update { it.copy(backup = info, filter = null) } }
        }
    }
    val itemsNeedFingerprint get() = items.masterBackupIsOff

    /** F22. */
    fun deleteEverything(master: String, word: String) {
        if (master.isEmpty()) return fail("Type your master password.")
        if (!word.trim().equals("DELETE", ignoreCase = true)) return fail("Type DELETE to confirm.")
        attempt(MASTER, { vault.confirmMaster(master.toCharArray()) }) { busy({ erase() }) { go(Screen.WELCOME); say("Everything was deleted") } }
    }

    // ---- settings ----

    fun changeMaster(current: String, first: String, second: String) {
        if (current.isEmpty()) return fail("Type your current master password.")
        if (!passes(Rules.checkMaster(first, second), MASTER_PROBLEMS)) return
        attempt(MASTER, { vault.changeMaster(current.toCharArray(), first.toCharArray()) }) { go(Screen.SETTINGS); say("Master password changed") }
    }

    fun changeRecovery(master: String, code: String, again: String) {
        if (master.isEmpty()) return fail("Type your master password.")
        if (!passes(Rules.checkRecovery(code, again), CODE_PROBLEMS)) return
        attempt(MASTER, { vault.changeRecoveryCode(master.toCharArray(), code.trim().toCharArray()) }) { go(Screen.SETTINGS); say("Recovery code changed") }
    }

    /** During setup the master password was only just typed, so it isn't asked for again. */
    fun turnOnFingerprint(master: String?, done: () -> Unit) {
        val port = fingerprint ?: return
        val failed = { end: ScanEnd -> fail(end.text?.let { "$it Try again, or keep using your master password." }) }
        val scan = { then: () -> Unit ->
            port.turnOn(FingerprintUse.APP, "Turn on fingerprint", onReleased = { seal -> busy({ vault.turnOnFingerprint(seal) }) { closeSheet(); refresh(); then() } }, onFail = failed)
        }
        if (master == null) return scan(done)
        if (master.isEmpty()) return fail("Type your master password.")
        busy({ dropDeadKeys(port) }) {
            // L6: the same password turns fingerprint back on for items that use it as their backup. Android needs a scan for each.
            if (!items.masterBackupIsOff) attempt(MASTER, { vault.confirmMaster(master.toCharArray()) }) { scan(done) }
            else attemptFor(MASTER, { items.fingerprintKeyFromMaster(master.toCharArray()) }) { key ->
                val forItems = { title: String ->
                    port.turnOn(FingerprintUse.MASTER_BACKUP, title, onReleased = { sealItems ->
                        busy({ try { items.turnOnFingerprint(ItemLock.FINGERPRINT, key, sealItems) } finally { key.wipe() } }) { closeSheet(); refresh(); done() }
                    }, onFail = { key.wipe(); if (state.value.sheet == null) it.text?.let(::say) else failed(it) })
                }
                if (vault.fingerprintOn) forItems("Turn on fingerprint")
                else port.turnOn(FingerprintUse.APP, "Turn on fingerprint", onReleased = { seal ->
                    busy({ vault.turnOnFingerprint(seal) }) {
                        closeSheet(); refresh(); done()
                        forItems("Scan again for your items")
                    }
                }, onFail = { key.wipe(); failed(it) })
            }
        }
    }

    fun turnOffFingerprint() = busy({ vault.turnOffFingerprint() }) { refresh(); say("Fingerprint unlock turned off") }
    fun setAutoLock(ms: Long) = busy({ vault.setAutoLock(ms) }) { closeSheet(); refresh(); say("Auto-lock changed") }

    fun say(text: String) {
        state.update { it.copy(message = text) }
        messageJob?.cancel()
        messageJob = viewModelScope.launch { delay(3500); state.update { it.copy(message = null) } }
    }

    /** Seconds left before the current screen accepts another try. */
    fun waitSeconds(): Int {
        if (state.value.ask?.noWait == true) return 0
        val ms = state.value.ask?.keyOf?.let(items::uniqueKeyWaitMs) ?: if (state.value.screen == Screen.RECOVER) vault.recoveryWaitMs() else vault.masterWaitMs()
        return ((ms + 999) / 1000).toInt()
    }
    val recoveryOff get() = vault.recoveryOff

    // ---- inside ----

    private fun forget() { pendingMaster?.fill('\u0000'); pendingMaster = null; pendingCode?.fill('\u0000'); pendingCode = null }
    private fun fail(text: String?) = state.update { it.copy(error = text) }

    private fun passes(problem: Rules.Problem?, texts: Map<Rules.Problem, String>): Boolean {
        fail(problem?.let(texts::getValue))
        return problem == null
    }

    private fun <T> busy(job: () -> T, done: (T) -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = runCatching { withContext(work) { job() } }
            state.update { it.copy(busy = false, finished = it.finished + 1) }
            result.onSuccess(done).onFailure { fail("Something went wrong and nothing was changed. Please try again.") }
        }
    }

    private fun attempt(what: String, job: () -> Attempt, done: () -> Unit) = busy(job) { answer(what, it, done) }
    private fun answer(what: String, r: Attempt, done: () -> Unit) {
        when (r) {
            Attempt.Success -> done()
            is Attempt.Wrong -> fail(when {
                r.waitMs > 0 -> "Wrong $what."
                r.triesLeft == 1 -> "Wrong $what. 1 try left before a 30-second wait."
                else -> "Wrong $what. ${r.triesLeft} tries left before a 30-second wait."
            })
            is Attempt.Wait -> fail(null)
            Attempt.RecoveryOff -> fail(null)
        }
    }

    /** The same, for a password or key that gives something back. [item] is the one being opened, in case it is damaged. */
    private fun <T> attemptFor(what: String, job: () -> Tried<T>, item: ListedItem? = null, done: (T) -> Unit) =
        busy({ try { job() } catch (e: WrongKeyException) { if (item == null) throw e else null } }) { r -> if (r == null) showDamaged(item!!) else answer(what, r.attempt) { done(r.value!!) } }

    override fun onCleared() { forget(); state.value.draft?.clear(); hold(null); closeBackup() }

    private companion object {
        const val ITEM_IDLE_MS = 60_000L
        const val EDIT_IDLE_MS = 300_000L
        const val MASTER = "master password"
        const val CODE = "recovery code"
        const val KEY = "unique key"
        val MASTER_PROBLEMS = mapOf(
            Rules.Problem.TOO_SHORT to "Too short. Use at least 12 characters.",
            Rules.Problem.TOO_EASY to "Too easy to guess. Use more than a few different characters.",
            Rules.Problem.DIFFERENT to "The two passwords don’t match. Type them again.",
        )
        val KEY_PROBLEMS = mapOf(
            Rules.Problem.TOO_SHORT to "Too short. Use at least 8 characters.",
            Rules.Problem.TOO_EASY to "Too easy to guess. Use more than a few different characters.",
            Rules.Problem.DIFFERENT to "The two keys don’t match. Type them again.",
        )
        val CODE_PROBLEMS = mapOf(
            Rules.Problem.TOO_SHORT to "Too short. Use at least 4 characters.",
            Rules.Problem.TOO_EASY to "Too easy to guess. Avoid repeats, runs such as 1234, and common codes.",
            Rules.Problem.DIFFERENT to "The two codes don’t match. Type them again.",
        )
    }
}
