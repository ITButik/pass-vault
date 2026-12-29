package com.itbutik.passvault.core

/** Time that can't be changed from the phone's settings: milliseconds since start-up, plus which start-up it is. */
interface DeviceClock {
    val bootCount: Int
    val sinceBootMs: Long
}

/** Wrong attempts for one password or key. Stored on the phone, so restarting doesn't reset it (S17). */
data class Attempts(val failures: Int = 0, val waitMs: Long = 0, val startedAt: Long = 0, val boot: Int = 0) {

    /** Time left to wait. After a restart the full wait starts again, so restarting never helps. */
    fun remainingMs(clock: DeviceClock): Long = when {
        waitMs == 0L -> 0
        boot != clock.bootCount || clock.sinceBootMs < startedAt -> waitMs
        else -> (waitMs - (clock.sinceBootMs - startedAt)).coerceAtLeast(0)
    }

    /** Re-anchors a wait that began before a restart, so that it can run out. */
    fun afterRestart(clock: DeviceClock): Attempts =
        if (waitMs > 0 && (boot != clock.bootCount || clock.sinceBootMs < startedAt))
            copy(startedAt = clock.sinceBootMs, boot = clock.bootCount) else this

    fun plusFailure(clock: DeviceClock): Attempts {
        val n = failures + 1
        val wait = if (n < FREE_TRIES) 0 else (FIRST_WAIT_MS shl (n - FREE_TRIES).coerceAtMost(10)).coerceAtMost(MAX_WAIT_MS)
        return Attempts(n, wait, clock.sinceBootMs, clock.bootCount)
    }

    /** Tries left before the next wait; 0 once waits have begun (each wrong try then waits again). */
    val triesBeforeWait: Int get() = (FREE_TRIES - failures).coerceAtLeast(0)

    companion object {
        const val FREE_TRIES = 5
        const val FIRST_WAIT_MS = 30_000L
        const val MAX_WAIT_MS = 3_600_000L
    }
}
