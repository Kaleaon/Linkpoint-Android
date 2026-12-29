package app.linkpoint.core.model

import java.util.UUID

/**
 * Bounded top-K collector using an inline max-heap (worst item at index 0) with `O(K)` memory
 * and `O(N log K)` worst-case time, preserving first-seen insertion order on comparator ties
 * and deduplicating by [InventoryItem.id].
 */
internal class BoundedTopKInventoryCollector(
    private val limit: Int,
    private val comparator: Comparator<InventoryItem>,
) {
    private var heapItems: Array<InventoryItem?> = arrayOfNulls(minOf(limit, 64))
    private var heapOrder: IntArray = IntArray(heapItems.size)
    private var size: Int = 0
    private var nextOrder: Int = 0
    private val inHeapIds: HashSet<UUID> = HashSet(minOf(limit, 64) * 2)

    fun offer(item: InventoryItem) {
        if (limit <= 0) return
        if (size == limit) {
            val worst = heapItems[0]!!
            if (comparator.compare(item, worst) >= 0) return
            if (item.id in inHeapIds) return
            val _ = inHeapIds.remove(worst.id)
            val _ = inHeapIds.add(item.id)
            heapItems[0] = item
            heapOrder[0] = nextOrder++
            siftDown(0, size)
            return
        }
        if (!inHeapIds.add(item.id)) return
        if (size == heapItems.size) {
            val newCap = minOf(limit, heapItems.size * 2)
            heapItems = heapItems.copyOf(newCap)
            heapOrder = heapOrder.copyOf(newCap)
        }
        val idx = size++
        heapItems[idx] = item
        heapOrder[idx] = nextOrder++
        siftUp(idx)
    }

    fun toSortedList(): List<InventoryItem> {
        if (size == 0) return emptyList()
        var remaining = size
        while (remaining > 1) {
            remaining--
            swap(0, remaining)
            siftDown(0, remaining)
        }
        val result = ArrayList<InventoryItem>(size)
        for (i in 0 until size) {
            val _ = result.add(heapItems[i]!!)
        }
        return result
    }

    private fun isWorse(aIdx: Int, bIdx: Int): Boolean {
        val cmp = comparator.compare(heapItems[aIdx]!!, heapItems[bIdx]!!)
        return if (cmp != 0) cmp > 0 else heapOrder[aIdx] > heapOrder[bIdx]
    }

    private fun siftUp(startIdx: Int) {
        var idx = startIdx
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (!isWorse(idx, parent)) break
            swap(idx, parent)
            idx = parent
        }
    }

    private fun siftDown(startIdx: Int, heapSize: Int) {
        var idx = startIdx
        val half = heapSize ushr 1
        while (idx < half) {
            var child = (idx shl 1) + 1
            val right = child + 1
            if (right < heapSize && isWorse(right, child)) {
                child = right
            }
            if (!isWorse(child, idx)) break
            swap(idx, child)
            idx = child
        }
    }

    private fun swap(i: Int, j: Int) {
        val tmpItem = heapItems[i]
        heapItems[i] = heapItems[j]
        heapItems[j] = tmpItem
        val tmpOrder = heapOrder[i]
        heapOrder[i] = heapOrder[j]
        heapOrder[j] = tmpOrder
    }
}
