package app.linkpoint.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Pure-JVM registry for singleton and test-state reset hooks shared across `:core` and all
 * modules depending on `testFixtures(project(":core"))`.
 *
 * Supports both:
 * - Persistent named reset hooks ([registerPersistent]) that run on every [drain] call until
 *   explicitly removed via [unregisterPersistent].
 * - Per-test transient reset hooks ([register]) that run once in LIFO order and are cleared when
 *   [drain] executes during test application teardown (`onTerminate()`).
 *
 * Every hook is invoked on a best-effort basis so a single failing reset never prevents
 * subsequent singletons from being cleaned up.
 */
object TestResetRegistry {
    private val persistentHooks = ConcurrentHashMap<String, () -> Unit>()
    private val transientHooks = ConcurrentLinkedDeque<() -> Unit>()

    fun registerPersistent(key: String, reset: () -> Unit) {
        persistentHooks[key] = reset
    }

    fun unregisterPersistent(key: String) {
        val _ = persistentHooks.remove(key)
    }

    fun register(reset: () -> Unit) {
        transientHooks.addLast(reset)
    }

    fun drain() {
        while (true) {
            val hook = transientHooks.pollLast() ?: break
            runBestEffort(hook)
        }
        for ((_, hook) in persistentHooks.entries.sortedBy { it.key }) {
            runBestEffort(hook)
        }
    }

    fun clearAllForTesting() {
        transientHooks.clear()
        persistentHooks.clear()
    }

    private inline fun runBestEffort(action: () -> Unit) {
        try {
            action()
        } catch (_: Throwable) {
            // Best-effort cleanup during test teardown.
        }
    }
}
