package app.linkpoint.viewer.world

import com.google.android.filament.TransformManager

/**
 * Re-entrant scope helper for Filament's `TransformManager` local transform transactions.
 *
 * Tracks nesting depth so only the outermost [withLocalTransformTransaction] call invokes
 * `openLocalTransformTransaction()` / `commitLocalTransformTransaction()`. The commit always runs
 * in a `finally` block so exceptions never leave `TransformManager` stuck in an open transaction.
 */
internal class FilamentBatchScope(
    private val openTransaction: () -> Unit,
    private val commitTransaction: () -> Unit,
) {
    // Filament 1.82.0 marks openLocalTransformTransaction/commitLocalTransformTransaction
    // @Deprecated in Java while keeping them as the sole local transform transaction API.
    // Isolating @Suppress("DEPRECATION") on this single constructor matches FilamentTextureUploads.
    @Suppress("DEPRECATION")
    constructor(transformManager: () -> TransformManager) : this(
        openTransaction = { transformManager().openLocalTransformTransaction() },
        commitTransaction = { transformManager().commitLocalTransformTransaction() },
    )

    private var transactionDepth: Int = 0

    val isInLocalTransformTransaction: Boolean
        get() = transactionDepth > 0

    inline fun <T> withLocalTransformTransaction(block: () -> T): T {
        val isOutermost = beginLocalTransformTransaction()
        return try {
            block()
        } finally {
            endLocalTransformTransaction(isOutermost)
        }
    }

    @PublishedApi
    internal fun beginLocalTransformTransaction(): Boolean {
        val isOutermost = transactionDepth == 0
        if (isOutermost) {
            openTransaction()
        }
        transactionDepth++
        return isOutermost
    }

    @PublishedApi
    internal fun endLocalTransformTransaction(isOutermost: Boolean) {
        transactionDepth--
        if (isOutermost) {
            commitTransaction()
        }
    }
}

/**
 * Reusable `IntArray`-backed entity collector for batched Filament `Scene.addEntities` and
 * `Scene.removeEntities` calls without per-frame backing-array growth allocations.
 */
internal class EntityBatchBuffer(initialCapacity: Int = DEFAULT_INITIAL_CAPACITY) {
    private var buffer: IntArray = IntArray(initialCapacity.coerceAtLeast(1))
    var size: Int = 0
        private set

    val capacity: Int
        get() = buffer.size

    fun isEmpty(): Boolean = size == 0

    fun isNotEmpty(): Boolean = size > 0

    /** Appends [entity] if non-zero (`0` is `EntityManager.NULL`). */
    fun add(entity: Int) {
        if (entity == 0) return
        val count = size
        if (count == buffer.size) {
            buffer = buffer.copyOf(buffer.size * 2)
        }
        buffer[count] = entity
        size = count + 1
    }

    /**
     * Removes all pending occurrences of [entity] from this buffer while preserving order.
     * Used when an entity queued for addition is destroyed or added immediately before flush.
     */
    fun removeIfPresent(entity: Int) {
        if (entity == 0 || size == 0) return
        var writeIdx = 0
        for (readIdx in 0 until size) {
            val current = buffer[readIdx]
            if (current != entity) {
                if (writeIdx != readIdx) {
                    buffer[writeIdx] = current
                }
                writeIdx++
            }
        }
        size = writeIdx
    }

    fun clear() {
        size = 0
    }

    /**
     * Flushes all queued entities to [consume] in one exact-length [IntArray] and resets [size] to 0.
     * No-op when empty.
     */
    inline fun flush(consume: (IntArray) -> Unit) {
        val count = size
        if (count == 0) return
        val payload = if (count == buffer.size) buffer else buffer.copyOf(count)
        size = 0
        consume(payload)
    }

    /**
     * Flushes queued removals to [removeBatch] strictly BEFORE invoking [destroyEntity] on each
     * entity handle, enforcing Filament's remove-before-destroy ordering invariant.
     */
    inline fun flushRemoveAndDestroy(
        removeBatch: (IntArray) -> Unit,
        destroyEntity: (Int) -> Unit,
    ) {
        val count = size
        if (count == 0) return
        val payload = if (count == buffer.size) buffer else buffer.copyOf(count)
        size = 0
        removeBatch(payload)
        for (i in payload.indices) {
            destroyEntity(payload[i])
        }
    }

    companion object {
        const val DEFAULT_INITIAL_CAPACITY = 16
    }
}
