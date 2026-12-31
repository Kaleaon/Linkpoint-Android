package app.linkpoint.core.tools

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe per-object storage for RLVa 2.4.2 `@notify:<channel>[;<filter>]=add/n/rem/y`
 * subscriptions, using immutable `LinkedHashSet` snapshots on write for lock-free iteration
 * and deterministic notification dispatch order.
 */
internal class RlvaNotifyStore(
    private val maxSubscriptionsPerObject: Int = RlvaEngine.MAX_NOTIFY_SUBSCRIPTIONS_PER_OBJECT,
) {
    private data class Subscription(
        val channel: Int,
        val filter: String,
    )

    private val subscriptionsByObject = ConcurrentHashMap<UUID, Set<Subscription>>()

    /**
     * Parse and apply an `@notify:<channel>[;<filter>]=add|n|rem|y` command for [objectId].
     * Returns `true` if the command was valid and applied, or `false` if unsupported.
     */
    fun applyCommand(objectId: UUID, option: String, param: String): Boolean {
        val parsed = parseRlvaNotifyOption(option) ?: return false
        val normParam = param.lowercase()
        val (channel, filter) = parsed
        return when (normParam) {
            "add", "n" -> {
                add(objectId, channel, filter)
                true
            }

            "rem", "y" -> {
                remove(objectId, channel, filter)
                true
            }

            else -> false
        }
    }

    fun add(objectId: UUID, channel: Int, filter: String) {
        val sub = Subscription(channel = channel, filter = filter)
        val _ = subscriptionsByObject.compute(objectId) { _, existing ->
            val current = existing ?: emptySet()
            if (sub in current || current.size >= maxSubscriptionsPerObject) {
                current
            } else {
                LinkedHashSet<Subscription>(current.size + 1).apply {
                    val _ = addAll(current)
                    val _ = add(sub)
                }
            }
        }
    }

    fun remove(objectId: UUID, channel: Int, filter: String) {
        val _ = subscriptionsByObject.computeIfPresent(objectId) { _, existing ->
            val next = existing.filterTo(LinkedHashSet()) { sub ->
                if (filter.isEmpty()) {
                    sub.channel != channel
                } else {
                    sub.channel != channel || sub.filter != filter
                }
            }
            next.ifEmpty { null }
        }
    }

    fun clearObject(objectId: UUID): Boolean = subscriptionsByObject.remove(objectId) != null

    fun clearMatching(objectId: UUID, filter: String) {
        val _ = subscriptionsByObject.computeIfPresent(objectId) { _, existing ->
            val next = existing.filterTo(LinkedHashSet()) { sub ->
                val baseKey = "notify:${sub.channel}"
                val fullKey = if (sub.filter.isEmpty()) baseKey else "$baseKey;${sub.filter}"
                !baseKey.contains(filter, ignoreCase = true) && !fullKey.contains(filter, ignoreCase = true)
            }
            next.ifEmpty { null }
        }
    }

    fun emitEffects(effects: MutableList<RlvaEffect>, notificationMessage: String) {
        if (subscriptionsByObject.isEmpty()) return
        for (subs in subscriptionsByObject.values) {
            for (sub in subs) {
                if (sub.filter.isEmpty() || notificationMessage.contains(sub.filter, ignoreCase = true)) {
                    effects += RlvaEffect.ReplyOnChannel(sub.channel, notificationMessage)
                }
            }
        }
    }

    fun isEmpty(): Boolean = subscriptionsByObject.isEmpty()

    fun trackedObjectIds(): Set<UUID> = subscriptionsByObject.keys

    fun retainObjects(keepIds: Set<UUID>): Boolean = subscriptionsByObject.keys.removeIf { it !in keepIds }

    fun clearAll() {
        subscriptionsByObject.clear()
    }
}
