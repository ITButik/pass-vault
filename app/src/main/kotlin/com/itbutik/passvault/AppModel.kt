package com.itbutik.passvault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itbutik.passvault.core.Attempt
import com.itbutik.passvault.core.Rules
import com.itbutik.passvault.core.Vault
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

/** The phone's fingerprint check. onFail gets null when the user simply cancelled. */
interface FingerprintPort {
    fun status(): FingerprintStatus
    fun turnOn(onReleased: (seal: (ByteArray) -> ByteArray) -> Unit, onFail: (String?) -> Unit)
    fun unlock(sealed: ByteArray, onReleased: (open: (ByteArray) -> ByteArray) -> Unit, onChanged: () -> Unit, onFail: (String?) -> Unit)
}

enum class Screen(val back: Screen? = null) {
    LOADING, WELCOME, NEW_MASTER(WELCOME), NEW_RECOVERY(NEW_MASTER), SETUP_FINGERPRINT,
    UNLOCK, RECOVER(UNLOCK), RECOVER_MASTER(UNLOCK),
    HOME, SETTINGS(HOME), CHANGE_MASTER(SETTINGS), CHANGE_RECOVERY(SETTINGS);

    val needsOpenVault get() = this in setOf(SETUP_FINGERPRINT, HOME, SETTINGS, CHANGE_MASTER, CHANGE_RECOVERY)
}
enum class Sheet { ROOTED, FINGERPRINT_CHANGED, TURN_ON_FINGERPRINT, AUTO_LOCK, TEST_TOOLS }

data class Ui(
    val screen: Screen = Screen.LOADING, val sheet: Sheet? = null,
    val busy: Boolean = false, val finished: Int = 0, val error: String? = null, val message: String? = null,
    val fingerprint: FingerprintStatus = FingerprintStatus.UNAVAILABLE,
    val fingerprintOn: Boolean = false, val fingerprintUsable: Boolean = false, val autoLockMs: Long = 60_000,
)

class AppModel(private val vault: Vault, private val work: CoroutineDispatcher, private val rooted: Boolean = false) : ViewModel() {
    private val state = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = state
    var fingerprint: FingerprintPort? = null
    private var pendingMaster: CharArray? = null
    private var pendingCode: CharArray? = null
    private var messageJob: Job? = null
    private var askedOnce = false
    private var inFront = false
    private var lockedByHand = false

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

    fun go(screen: Screen) {
        if (screen == Screen.WELCOME || screen == Screen.UNLOCK || screen == Screen.HOME) forget()
        state.update { it.copy(screen = screen, sheet = null, error = null, message = null) }
        refresh()
    }

    /** False when there is nothing to go back to, so Android closes the app. */
    fun back(): Boolean {
        val s = state.value
        if (s.busy) return true
        if (s.sheet != null) { closeSheet(); return true }
        go(s.screen.back ?: return false)
        return true
    }

    fun show(sheet: Sheet) = state.update { it.copy(sheet = sheet, error = null, message = null) }
    fun closeSheet() = state.update { it.copy(sheet = null, error = null) }

    private fun refresh() = state.update {
        val status = fingerprint?.status() ?: FingerprintStatus.UNAVAILABLE
        it.copy(fingerprint = status, fingerprintOn = vault.fingerprintOn, autoLockMs = vault.state.autoLockMs,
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
        attempt(MASTER, { vault.unlock(master.toCharArray()) }) { go(Screen.HOME) }
    }

    fun fingerprintUnlock() {
        val port = fingerprint ?: return
        val sealed = vault.fingerprintBlob() ?: return
        askedOnce = true
        port.unlock(sealed, onReleased = { open ->
            busy({ vault.unlockWithFingerprint(open) }) { go(Screen.HOME) }
        }, onChanged = {
            busy({ vault.turnOffFingerprint() }) { refresh(); show(Sheet.FINGERPRINT_CHANGED) }
        }, onFail = { fail(it) })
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
        val scan = {
            fingerprint?.turnOn(onReleased = { seal -> busy({ vault.turnOnFingerprint(seal) }) { closeSheet(); refresh(); done() } }, onFail = { fail(it) })
        }
        if (master == null) { scan(); return }
        if (master.isEmpty()) return fail("Type your master password.")
        attempt(MASTER, { vault.confirmMaster(master.toCharArray()) }) { scan() }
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
        val ms = if (state.value.screen == Screen.RECOVER) vault.recoveryWaitMs() else vault.masterWaitMs()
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

    private fun attempt(what: String, job: () -> Attempt, done: () -> Unit) = busy(job) { r ->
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

    override fun onCleared() = forget()

    private companion object {
        const val MASTER = "master password"
        const val CODE = "recovery code"
        val MASTER_PROBLEMS = mapOf(
            Rules.Problem.TOO_SHORT to "Too short. Use at least 12 characters.",
            Rules.Problem.TOO_EASY to "Too easy to guess. Use more than a few different characters.",
            Rules.Problem.DIFFERENT to "The two passwords don’t match. Type them again.",
        )
        val CODE_PROBLEMS = mapOf(
            Rules.Problem.TOO_SHORT to "Too short. Use at least 4 characters.",
            Rules.Problem.TOO_EASY to "Too easy to guess. Avoid repeats, runs such as 1234, and common codes.",
            Rules.Problem.DIFFERENT to "The two codes don’t match. Type them again.",
        )
    }
}
