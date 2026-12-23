package io.github.marckuku.listentime.ui.components

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/** Default cooldown window for one-shot buttons (confirmations, saves, navigation) to prevent double-taps. */
internal const val DefaultClickDebounceMs = 400L

/**
 * Lightweight monotonic-clock click guard. Allocates no coroutines and executes the first tap immediately,
 * suppressing accidental rapid repeat taps within [intervalMs].
 */
internal class ClickGuard(private val intervalMs: Long = DefaultClickDebounceMs) {
    private var lastTriggerAtMs = 0L

    fun allow(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (intervalMs <= 0L) return true
        if (nowMs - lastTriggerAtMs < intervalMs) return false
        lastTriggerAtMs = nowMs
        return true
    }

    inline fun run(action: () -> Unit) {
        if (allow()) action()
    }
}

/**
 * Wraps [onClick] in a per-component [ClickGuard] so accidental rapid double-taps within [intervalMs] are dropped.
 * Pass `intervalMs = 0L` for high-frequency controls (steppers, seek, next/previous, page turns, multi-select).
 */
@Composable
internal fun rememberSingleClick(
    intervalMs: Long = DefaultClickDebounceMs,
    onClick: () -> Unit,
): () -> Unit {
    val latest by rememberUpdatedState(onClick)
    val guard = remember(intervalMs) { ClickGuard(intervalMs) }
    return remember(guard) {
        {
            if (guard.allow()) latest()
        }
    }
}
