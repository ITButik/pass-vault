package com.itbutik.passvault

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.itbutik.passvault.core.Backups
import com.itbutik.passvault.core.Items
import com.itbutik.passvault.core.Types
import com.itbutik.passvault.core.Vault
import com.itbutik.passvault.device.AndroidClock
import com.itbutik.passvault.device.Clipboard
import com.itbutik.passvault.device.FingerprintKey
import com.itbutik.passvault.device.RecoveryHardwareKey
import com.itbutik.passvault.storage.RoomVaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

class PassVaultApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hardware = RecoveryHardwareKey()
    private val store by lazy { RoomVaultStore.open(this) }
    val vault by lazy { Vault(store, hardware, AndroidClock(this)) }
    val items by lazy { Items(vault, store) }
    val types by lazy { Types(vault, store) }
    val backups by lazy { Backups(vault, items, store, store, store) }
    val clipboard by lazy { Clipboard(this) }

    /** Fires each time the vault has been locked. */
    val locked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Reads the saved vault. Call off the main thread. */
    fun load() { store.load(); vault.onAppStart() }

    fun lock() { scope.launch { lockNow() } }
    private fun lockNow() { vault.lock(); locked.tryEmit(Unit) }

    /** F22: back to first launch, with nothing left behind. */
    fun eraseEverything() {
        vault.lock(); store.eraseAll(); hardware.delete(); FingerprintKey.deleteAll(); clipboard.clearNow()
    }

    override fun onCreate() {
        super.onCreate()
        val timer = Handler(Looper.getMainLooper())
        // F5: lock after the chosen time in the background. Android may pause the timer, so the time is checked again on return.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            var leftAt = 0L
            override fun onStop(owner: LifecycleOwner) {
                leftAt = SystemClock.elapsedRealtime()
                timer.postDelayed({ lock() }, vault.state.autoLockMs)
            }
            override fun onStart(owner: LifecycleOwner) {
                timer.removeCallbacksAndMessages(null)
                if (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt >= vault.state.autoLockMs) lockNow()
            }
        })
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = lock()
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
}
