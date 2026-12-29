package com.itbutik.passvault.spy

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Writes everything it can read to the log: the text in events, and the whole screen every second. */
class Spy : AccessibilityService() {
    private val timer = Handler(Looper.getMainLooper())
    private val look = object : Runnable {
        override fun run() { rootInActiveWindow?.let { log("screen of ${it.packageName}", texts(it)) }; timer.postDelayed(this, 1000) }
    }

    override fun onServiceConnected() { timer.removeCallbacks(look); timer.post(look) }
    override fun onAccessibilityEvent(e: AccessibilityEvent) = log("event from ${e.packageName}", e.text.map { "$it" } + listOfNotNull(e.beforeText?.toString(), e.contentDescription?.toString()))
    override fun onInterrupt() {}
    override fun onDestroy() { timer.removeCallbacks(look); super.onDestroy() }

    private fun texts(n: AccessibilityNodeInfo): List<String> =
        listOfNotNull(n.text?.toString(), n.contentDescription?.toString()) + (0 until n.childCount).flatMap { i -> n.getChild(i)?.let(::texts).orEmpty() }
    private fun log(what: String, seen: List<String>) { if (seen.any { it.isNotBlank() }) Log.i("Spy", "$what: ${seen.joinToString(" | ").take(3000)}") }
}
