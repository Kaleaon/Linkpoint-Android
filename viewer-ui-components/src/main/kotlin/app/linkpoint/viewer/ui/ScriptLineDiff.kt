package app.linkpoint.viewer.ui

/** Classification of a single line within a unified script diff hunk. */
enum class ScriptDiffLineKind {
    UNCHANGED,
    ADDED,
    REMOVED,
}

/** A single line inside a [ScriptDiffHunk] with 1-based line numbers where applicable. */
data class ScriptDiffLine(
    val kind: ScriptDiffLineKind,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
    val text: String,
)

/** Contiguous unified diff hunk with 1-based start coordinates and line counts. */
data class ScriptDiffHunk(
    val oldStart: Int,
    val oldCount: Int,
    val newStart: Int,
    val newCount: Int,
    val lines: List<ScriptDiffLine>,
)

/** Result of diffing two script texts at line granularity. */
data class ScriptLineDiffResult(
    val hunks: List<ScriptDiffHunk>,
    val addedLines: Int,
    val removedLines: Int,
    val truncated: Boolean = false,
) {
    val hasChanges: Boolean get() = addedLines > 0 || removedLines > 0
}

/**
 * Pure-Kotlin line-level unified diff engine with bounded execution time for large LSL/SLua scripts.
 *
 * Trims common prefix and suffix lines in O(N) first, then runs a bounded Myers O(ND) edit-script
 * search on the differing middle slice. If either input exceeds [DEFAULT_MAX_LINES] or the middle
 * slice exceeds [DEFAULT_MAX_EDIT_DISTANCE], falls back gracefully to a bounded block diff with
 * [ScriptLineDiffResult.truncated] set to `true` so UI rendering never stalls on huge scripts.
 */
object ScriptLineDiff {
    const val DEFAULT_CONTEXT_LINES: Int = 3
    const val DEFAULT_MAX_EDIT_DISTANCE: Int = 1024
    const val DEFAULT_MAX_LINES: Int = 4000

    fun compute(
        oldText: String,
        newText: String,
        contextLines: Int = DEFAULT_CONTEXT_LINES,
        maxEditDistance: Int = DEFAULT_MAX_EDIT_DISTANCE,
        maxLines: Int = DEFAULT_MAX_LINES,
    ): ScriptLineDiffResult {
        val oldLines = splitLines(oldText)
        val newLines = splitLines(newText)
        if (oldLines == newLines) {
            return ScriptLineDiffResult(hunks = emptyList(), addedLines = 0, removedLines = 0, truncated = false)
        }

        val safeContext = contextLines.coerceAtLeast(0)
        val safeMaxLines = maxLines.coerceAtLeast(1)
        val safeMaxD = maxEditDistance.coerceAtLeast(1)

        // Fast O(N) common prefix & suffix trimming.
        var prefix = 0
        val minLen = minOf(oldLines.size, newLines.size)
        while (prefix < minLen && oldLines[prefix] == newLines[prefix]) {
            prefix += 1
        }
        var oldEnd = oldLines.size
        var newEnd = newLines.size
        while (oldEnd > prefix && newEnd > prefix && oldLines[oldEnd - 1] == newLines[newEnd - 1]) {
            oldEnd -= 1
            newEnd -= 1
        }

        val midOld = oldLines.subList(prefix, oldEnd)
        val midNew = newLines.subList(prefix, newEnd)

        val (middleOps, truncated) = if (oldLines.size > safeMaxLines || newLines.size > safeMaxLines) {
            fallbackBlockDiff(midOld, midNew, prefix, prefix) to true
        } else {
            val myers = myersDiff(midOld, midNew, prefix, prefix, safeMaxD)
            if (myers != null) {
                myers to false
            } else {
                fallbackBlockDiff(midOld, midNew, prefix, prefix) to true
            }
        }

        // Reconstruct full edit sequence with unchanged prefix and suffix lines.
        val allLines = ArrayList<ScriptDiffLine>(oldLines.size + newLines.size)
        for (i in 0 until prefix) {
            allLines += ScriptDiffLine(
                kind = ScriptDiffLineKind.UNCHANGED,
                oldLineNumber = i + 1,
                newLineNumber = i + 1,
                text = oldLines[i],
            )
        }
        allLines.addAll(middleOps)
        val suffixCount = oldLines.size - oldEnd
        for (i in 0 until suffixCount) {
            val oldIdx = oldEnd + i
            val newIdx = newEnd + i
            allLines += ScriptDiffLine(
                kind = ScriptDiffLineKind.UNCHANGED,
                oldLineNumber = oldIdx + 1,
                newLineNumber = newIdx + 1,
                text = oldLines[oldIdx],
            )
        }

        var added = 0
        var removed = 0
        for (line in allLines) {
            when (line.kind) {
                ScriptDiffLineKind.ADDED -> added += 1
                ScriptDiffLineKind.REMOVED -> removed += 1
                ScriptDiffLineKind.UNCHANGED -> Unit
            }
        }

        val hunks = buildHunks(allLines, safeContext)
        return ScriptLineDiffResult(
            hunks = hunks,
            addedLines = added,
            removedLines = removed,
            truncated = truncated,
        )
    }

    private fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        return normalized.split('\n')
    }

    /**
     * Myers O(ND) shortest edit script with a strict upper bound [maxD] on edit distance.
     * Returns `null` if no edit script exists within [maxD] edits.
     */
    private fun myersDiff(
        a: List<String>,
        b: List<String>,
        oldOffset: Int,
        newOffset: Int,
        maxD: Int,
    ): List<ScriptDiffLine>? {
        val n = a.size
        val m = b.size
        if (n == 0) {
            return b.mapIndexed { idx, line ->
                ScriptDiffLine(ScriptDiffLineKind.ADDED, null, newOffset + idx + 1, line)
            }
        }
        if (m == 0) {
            return a.mapIndexed { idx, line ->
                ScriptDiffLine(ScriptDiffLineKind.REMOVED, oldOffset + idx + 1, null, line)
            }
        }

        val limit = minOf(maxD, n + m)
        val offset = limit
        val vSize = 2 * limit + 1
        var v = IntArray(vSize) { -1 }
        v[offset + 1] = 0
        val trace = ArrayList<IntArray>(minOf(limit + 1, 64))

        for (d in 0..limit) {
            trace += v.copyOf()
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) {
                    v[offset + k + 1]
                } else {
                    v[offset + k - 1] + 1
                }
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) {
                    x += 1
                    y += 1
                }
                v[offset + k] = x
                if (x >= n && y >= m) {
                    return backtrackMyers(a, b, oldOffset, newOffset, trace, offset, d)
                }
                k += 2
            }
        }
        return null
    }

    private fun backtrackMyers(
        a: List<String>,
        b: List<String>,
        oldOffset: Int,
        newOffset: Int,
        trace: List<IntArray>,
        offset: Int,
        finalD: Int,
    ): List<ScriptDiffLine> {
        val reversed = ArrayList<ScriptDiffLine>(a.size + b.size)
        var x = a.size
        var y = b.size
        for (d in finalD downTo 1) {
            val prevV = trace[d]
            val k = x - y
            val prevK = if (k == -d || (k != d && prevV[offset + k - 1] < prevV[offset + k + 1])) {
                k + 1
            } else {
                k - 1
            }
            val prevX = prevV[offset + prevK]
            val prevY = prevX - prevK

            while (x > prevX && y > prevY) {
                x -= 1
                y -= 1
                reversed += ScriptDiffLine(
                    kind = ScriptDiffLineKind.UNCHANGED,
                    oldLineNumber = oldOffset + x + 1,
                    newLineNumber = newOffset + y + 1,
                    text = a[x],
                )
            }
            if (x == prevX) {
                y -= 1
                reversed += ScriptDiffLine(
                    kind = ScriptDiffLineKind.ADDED,
                    oldLineNumber = null,
                    newLineNumber = newOffset + y + 1,
                    text = b[y],
                )
            } else {
                x -= 1
                reversed += ScriptDiffLine(
                    kind = ScriptDiffLineKind.REMOVED,
                    oldLineNumber = oldOffset + x + 1,
                    newLineNumber = null,
                    text = a[x],
                )
            }
        }
        while (x > 0 && y > 0) {
            x -= 1
            y -= 1
            reversed += ScriptDiffLine(
                kind = ScriptDiffLineKind.UNCHANGED,
                oldLineNumber = oldOffset + x + 1,
                newLineNumber = newOffset + y + 1,
                text = a[x],
            )
        }
        reversed.reverse()
        return reversed
    }

    private fun fallbackBlockDiff(
        midOld: List<String>,
        midNew: List<String>,
        oldOffset: Int,
        newOffset: Int,
    ): List<ScriptDiffLine> {
        val out = ArrayList<ScriptDiffLine>(midOld.size + midNew.size)
        for (i in midOld.indices) {
            out += ScriptDiffLine(
                kind = ScriptDiffLineKind.REMOVED,
                oldLineNumber = oldOffset + i + 1,
                newLineNumber = null,
                text = midOld[i],
            )
        }
        for (i in midNew.indices) {
            out += ScriptDiffLine(
                kind = ScriptDiffLineKind.ADDED,
                oldLineNumber = null,
                newLineNumber = newOffset + i + 1,
                text = midNew[i],
            )
        }
        return out
    }

    private fun buildHunks(
        allLines: List<ScriptDiffLine>,
        contextLines: Int,
    ): List<ScriptDiffHunk> {
        if (allLines.isEmpty()) return emptyList()
        val changeIndices = ArrayList<Int>()
        for (i in allLines.indices) {
            if (allLines[i].kind != ScriptDiffLineKind.UNCHANGED) {
                changeIndices += i
            }
        }
        if (changeIndices.isEmpty()) return emptyList()

        val hunks = ArrayList<ScriptDiffHunk>()
        var rangeStart = (changeIndices.first() - contextLines).coerceAtLeast(0)
        var rangeEnd = (changeIndices.first() + contextLines).coerceAtMost(allLines.lastIndex)

        for (idx in 1 until changeIndices.size) {
            val nextStart = (changeIndices[idx] - contextLines).coerceAtLeast(0)
            val nextEnd = (changeIndices[idx] + contextLines).coerceAtMost(allLines.lastIndex)
            if (nextStart <= rangeEnd + 1) {
                rangeEnd = maxOf(rangeEnd, nextEnd)
            } else {
                hunks += toHunk(allLines.subList(rangeStart, rangeEnd + 1))
                rangeStart = nextStart
                rangeEnd = nextEnd
            }
        }
        hunks += toHunk(allLines.subList(rangeStart, rangeEnd + 1))
        return hunks
    }

    private fun toHunk(slice: List<ScriptDiffLine>): ScriptDiffHunk {
        val oldCount = slice.count { it.kind != ScriptDiffLineKind.ADDED }
        val newCount = slice.count { it.kind != ScriptDiffLineKind.REMOVED }
        val oldStart = slice.firstNotNullOfOrNull { it.oldLineNumber } ?: 0
        val newStart = slice.firstNotNullOfOrNull { it.newLineNumber } ?: 0
        return ScriptDiffHunk(
            oldStart = oldStart,
            oldCount = oldCount,
            newStart = newStart,
            newCount = newCount,
            lines = slice.toList(),
        )
    }
}
