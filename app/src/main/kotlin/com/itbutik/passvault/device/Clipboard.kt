package com.itbutik.passvault.device

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock

/**
 * Copies a field, and clears a copied secret after 30 seconds (F14, S19).
 * A timer does it while the app runs. Android may pause a background app, so a scheduled job does it then.
 */
class Clipboard(private val context: Context) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val timer = Handler(Looper.getMainLooper())
    private var clearAt = 0L
    private var copiedAt = 0L

    fun copy(text: String, secret: Boolean) {
        stop()
        val clip = ClipData.newPlainText("Pass Vault", text)
        // Android 13 and later hide the preview. Older versions ignore this.
        if (secret) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        clipboard.setPrimaryClip(clip)
        if (!secret) return
        copiedAt = clipboard.primaryClipDescription?.timestamp ?: 0
        clearAt = SystemClock.elapsedRealtime() + CLEAR_MS
        timer.postDelayed(::clear, CLEAR_MS)
        jobs.schedule(JobInfo.Builder(JOB, ComponentName(context, ClipboardCleaner::class.java)).setMinimumLatency(CLEAR_MS).setOverrideDeadline(CLEAR_MS + 1000).build())
    }

    /** Call when the app comes back to the front, in case Android paused the timer. */
    fun clearIfDue() { if (clearAt > 0 && SystemClock.elapsedRealtime() >= clearAt) clear() }

    /** Clears a copied secret early. Leaves anything the user copied elsewhere. */
    fun clearNow() { if (clearAt > 0) timer.post { clear() } }

    /** Leaves the clipboard alone if we can see that something else was copied since. Android hides that from background apps. */
    private fun clear() {
        val now = clipboard.primaryClipDescription?.timestamp
        if (now == null || now == copiedAt) clipboard.clearPrimaryClip()
        stop()
    }

    private fun stop() { timer.removeCallbacksAndMessages(null); jobs.cancel(JOB); clearAt = 0 }

    companion object { const val CLEAR_MS = 30_000L; private const val JOB = 1 }
}

/** Clears a copied secret even when Android has paused or closed the app. */
class ClipboardCleaner : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        getSystemService(ClipboardManager::class.java).clearPrimaryClip()
        return false
    }
    override fun onStopJob(params: JobParameters) = false
}
