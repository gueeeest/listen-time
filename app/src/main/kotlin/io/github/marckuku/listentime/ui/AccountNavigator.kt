package io.github.marckuku.listentime.ui

import android.os.SystemClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey

/**
 * Navigation events, not entry disposal, own the end of sensitive login sessions.
 * Applies a lightweight monotonic-clock transition cooldown so rapid double-taps on cards or back buttons
 * never double-push routes or pop two screens at once.
 */
internal class AccountNavigator(
    private val stack: NavBackStack<NavKey>,
    private val onRemoved: (AppRoute) -> Unit,
) {
    private var lastPushAtMs = 0L
    private var lastPopAtMs = 0L

    fun push(route: AppRoute, bypassCooldown: Boolean = false): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!bypassCooldown && now - lastPushAtMs < PushCooldownMs) return false
        val existing = stack.indexOf(route)
        if (existing == stack.lastIndex && existing >= 0) return false
        lastPushAtMs = now
        if (existing >= 0) {
            while (stack.lastIndex > existing) pop(bypassCooldown = true)
        } else {
            stack.add(route)
        }
        return true
    }

    fun pop(bypassCooldown: Boolean = false): Boolean {
        if (stack.size <= 1) return false
        val now = SystemClock.elapsedRealtime()
        if (!bypassCooldown && now - lastPopAtMs < PopCooldownMs) return false
        lastPopAtMs = now
        (stack.removeAt(stack.lastIndex) as? AppRoute)?.let(onRemoved)
        return true
    }

    fun authenticated() {
        val removed = stack.filterIsInstance<AppRoute>().filter {
            it is AppRoute.PhoneLogin || it is AppRoute.ImportLogin
        }
        Snapshot.withMutableSnapshot {
            stack.removeAll(removed.toSet())
            if (stack.lastOrNull() != AppRoute.Accounts) stack.add(AppRoute.Accounts)
        }
        removed.forEach(onRemoved)
    }

    private companion object {
        const val PushCooldownMs = 350L
        const val PopCooldownMs = 300L
    }
}
