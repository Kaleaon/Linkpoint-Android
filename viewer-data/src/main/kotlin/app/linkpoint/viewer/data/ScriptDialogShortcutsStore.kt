package app.linkpoint.viewer.data

import app.linkpoint.core.ScriptDialogMacroEngine
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/** A pinned `llDialog` button label associated with a scripted object. */
data class ScriptDialogPinnedButton(
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val label: String,
    val pinnedAtEpochMs: Long,
)

/** A saved multi-step `llDialog` / `llTextBox` macro associated with a scripted object. */
data class ScriptDialogMacro(
    val id: UUID,
    val name: String,
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val steps: List<ScriptDialogMacroStep>,
    val updatedAtEpochMs: Long,
) {
    fun sanitized(): ScriptDialogMacro {
        val cleanSteps = steps
            .filter { it.value.toByteArray(Charsets.UTF_8).size <= ScriptDialog.MAX_REPLY_BYTES }
            .take(ScriptDialogMacroEngine.MAX_MACRO_STEPS)
        val cleanName = name.trim()
            .ifEmpty { cleanSteps.lastOrNull()?.value?.trim().orEmpty().ifEmpty { "Macro" } }
            .take(ScriptDialogMacroEngine.MAX_MACRO_NAME_CHARS)
        return copy(
            name = cleanName,
            objectName = objectName.trim(),
            steps = cleanSteps,
        )
    }
}

/** Combined persisted shortcuts (pinned buttons and macros) resolved for a scripted object. */
data class ScriptDialogObjectShortcuts(
    val pinnedButtons: List<ScriptDialogPinnedButton> = emptyList(),
    val macros: List<ScriptDialogMacro> = emptyList(),
)

/**
 * Dependency-free pipe-delimited codec for persisting script dialog pinned buttons and macros in
 * `<rootDir>/<sanitizedAccountScope>/script_dialog_shortcuts.tsv`.
 */
object ScriptDialogShortcutsCodec {
    private const val HEADER_V1 = "v1"
    private const val KIND_PIN = "P"
    private const val KIND_MACRO = "M"

    internal data class Snapshot(
        val pins: List<ScriptDialogPinnedButton> = emptyList(),
        val macros: List<ScriptDialogMacro> = emptyList(),
    )

    private fun esc(s: String): String = s.replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace("\r", "")
        .replace("\n", "\\n")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    'n' -> sb.append('\n')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun escStep(s: String): String = s.replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace(";", "\\s")
        .replace(":", "\\c")
        .replace("\r", "")
        .replace("\n", "\\n")

    private fun unescStep(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    's' -> sb.append(';')
                    'c' -> sb.append(':')
                    'n' -> sb.append('\n')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun encodeSteps(steps: List<ScriptDialogMacroStep>): String = steps.joinToString(";") { step -> "${step.kind.wireKey}:${escStep(step.value)}" }

    private fun decodeSteps(raw: String): List<ScriptDialogMacroStep> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<ScriptDialogMacroStep>()
        for (token in raw.split(';')) {
            if (token.isEmpty()) continue
            val sep = token.indexOf(':')
            if (sep <= 0) continue
            val kind = ScriptDialogMacroStepKind.fromWireKey(token.substring(0, sep))
            val value = unescStep(token.substring(sep + 1))
            if (value.toByteArray(Charsets.UTF_8).size <= ScriptDialog.MAX_REPLY_BYTES) {
                out += ScriptDialogMacroStep(kind = kind, value = value)
            }
            if (out.size >= ScriptDialogMacroEngine.MAX_MACRO_STEPS) break
        }
        return out
    }

    internal fun encode(snapshot: Snapshot): String {
        val sb = StringBuilder((snapshot.pins.size + snapshot.macros.size) * 128 + 8)
        sb.append(HEADER_V1).append('\n')
        for (pin in snapshot.pins) {
            if (pin.label.isEmpty()) continue
            sb.append(KIND_PIN).append('|')
                .append(pin.objectId).append('|')
                .append(esc(pin.objectName.trim())).append('|')
                .append(pin.ownerId?.toString().orEmpty()).append('|')
                .append(esc(pin.label)).append('|')
                .append(pin.pinnedAtEpochMs)
                .append('\n')
        }
        for (macro in snapshot.macros) {
            val clean = macro.sanitized()
            if (clean.steps.isEmpty()) continue
            sb.append(KIND_MACRO).append('|')
                .append(clean.id).append('|')
                .append(esc(clean.name)).append('|')
                .append(clean.objectId).append('|')
                .append(esc(clean.objectName)).append('|')
                .append(clean.ownerId?.toString().orEmpty()).append('|')
                .append(clean.updatedAtEpochMs).append('|')
                .append(encodeSteps(clean.steps))
                .append('\n')
        }
        return sb.toString()
    }

    internal fun decode(raw: String?): Snapshot {
        if (raw.isNullOrBlank()) return Snapshot()
        val pins = ArrayList<ScriptDialogPinnedButton>()
        val macros = ArrayList<ScriptDialogMacro>()
        val seenMacroIds = HashSet<UUID>()
        for (line in raw.lineSequence()) {
            if (line.isBlank() || line == HEADER_V1) continue
            val parts = line.split('|')
            when (parts.firstOrNull()) {
                KIND_PIN -> {
                    if (parts.size < 6) continue
                    val objectId = runCatching { UUID.fromString(parts[1].trim()) }.getOrNull() ?: continue
                    val objectName = unesc(parts[2]).trim()
                    val ownerId = parts[3].trim().takeIf { it.isNotEmpty() }?.let { token ->
                        runCatching { UUID.fromString(token) }.getOrNull()
                    }
                    val label = unesc(parts[4])
                    if (label.isEmpty()) continue
                    val pinnedAt = parts[5].trim().toLongOrNull() ?: 0L
                    pins += ScriptDialogPinnedButton(
                        objectId = objectId,
                        objectName = objectName,
                        ownerId = ownerId,
                        label = label,
                        pinnedAtEpochMs = pinnedAt,
                    )
                }

                KIND_MACRO -> {
                    if (parts.size < 8) continue
                    val id = runCatching { UUID.fromString(parts[1].trim()) }.getOrNull() ?: continue
                    if (!seenMacroIds.add(id)) continue
                    val name = unesc(parts[2]).trim()
                    val objectId = runCatching { UUID.fromString(parts[3].trim()) }.getOrNull() ?: continue
                    val objectName = unesc(parts[4]).trim()
                    val ownerId = parts[5].trim().takeIf { it.isNotEmpty() }?.let { token ->
                        runCatching { UUID.fromString(token) }.getOrNull()
                    }
                    val updatedAt = parts[6].trim().toLongOrNull() ?: 0L
                    val steps = decodeSteps(parts[7])
                    if (steps.isEmpty()) continue
                    macros += ScriptDialogMacro(
                        id = id,
                        name = name,
                        objectId = objectId,
                        objectName = objectName,
                        ownerId = ownerId,
                        steps = steps,
                        updatedAtEpochMs = updatedAt,
                    ).sanitized()
                }
            }
        }
        return Snapshot(pins = pins, macros = macros)
    }
}

/**
 * Per-account, grid-scoped persistent store for script dialog pinned buttons and named macros.
 *
 * Disk layout (matching [SpatialPinStore]):
 * - `<rootDir>/<sanitizedAccountScope>/script_dialog_shortcuts.tsv`
 *
 * Entries are keyed primarily by `objectId` with an `(objectName, ownerId)` fallback so shortcuts
 * continue working on re-rezzed copies of scripted furniture, HUDs, or breedables.
 */
class ScriptDialogShortcutsStore(
    private val rootDir: File,
    maxPinsPerAccount: Int = DEFAULT_MAX_PINS_PER_ACCOUNT,
    maxMacrosPerAccount: Int = DEFAULT_MAX_MACROS_PER_ACCOUNT,
    override val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) : GovernedDiskStore {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)

    /** Monotonically incremented whenever shortcuts change on disk. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val effectiveMaxPins = maxPinsPerAccount.coerceAtLeast(1)
    private val effectiveMaxMacros = maxMacrosPerAccount.coerceAtLeast(1)

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun indexFile(accountScope: String): File = File(accountDirectory(accountScope), INDEX_FILE_NAME)

    /**
     * Loads pinned buttons and saved macros applicable to a dialog from [objectId], falling back
     * to matching `(objectName, ownerId)` entries for re-rezzed copies.
     */
    fun loadForDialog(
        accountScope: String,
        objectId: UUID,
        objectName: String,
        ownerId: UUID?,
    ): ScriptDialogObjectShortcuts {
        val scope = sanitizeScope(accountScope)
        val normalizedName = objectName.trim()
        val snapshot = synchronized(lock) {
            readSnapshotLocked(File(rootDir, scope))
        }

        val exactPins = snapshot.pins
            .filter { it.objectId == objectId }
            .sortedByDescending { it.pinnedAtEpochMs }
        val fallbackPins = if (normalizedName.isNotEmpty()) {
            snapshot.pins
                .filter {
                    it.objectId != objectId &&
                        it.objectName.equals(normalizedName, ignoreCase = true) &&
                        it.ownerId == ownerId
                }
                .sortedByDescending { it.pinnedAtEpochMs }
        } else {
            emptyList()
        }
        val seenPinLabels = HashSet<String>()
        val resolvedPins = ArrayList<ScriptDialogPinnedButton>()
        for (pin in exactPins + fallbackPins) {
            if (seenPinLabels.add(pin.label)) {
                resolvedPins += pin
            }
        }

        val exactMacros = snapshot.macros
            .filter { it.objectId == objectId }
            .sortedByDescending { it.updatedAtEpochMs }
        val fallbackMacros = if (normalizedName.isNotEmpty()) {
            snapshot.macros
                .filter {
                    it.objectId != objectId &&
                        it.objectName.equals(normalizedName, ignoreCase = true) &&
                        it.ownerId == ownerId
                }
                .sortedByDescending { it.updatedAtEpochMs }
        } else {
            emptyList()
        }
        val seenMacroNames = HashSet<String>()
        val resolvedMacros = ArrayList<ScriptDialogMacro>()
        for (macro in exactMacros + fallbackMacros) {
            if (seenMacroNames.add(macro.name.lowercase())) {
                resolvedMacros += macro
            }
        }

        return ScriptDialogObjectShortcuts(
            pinnedButtons = resolvedPins,
            macros = resolvedMacros,
        )
    }

    /**
     * Toggles a pinned button [label] for the dialog's scripted object.
     * Returns `true` if [label] is now pinned, or `false` if it was unpinned.
     */
    fun togglePinnedButton(
        accountScope: String,
        objectId: UUID,
        objectName: String,
        ownerId: UUID?,
        label: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (label.isEmpty()) return false
        val scope = sanitizeScope(accountScope)
        val normalizedName = objectName.trim()
        val nowPinned = synchronized(lock) {
            val accDir = File(rootDir, scope)
            val current = readSnapshotLocked(accDir)
            val matchesTarget: (ScriptDialogPinnedButton) -> Boolean = { pin ->
                pin.label == label && (
                    pin.objectId == objectId ||
                        (
                            normalizedName.isNotEmpty() &&
                                pin.objectName.equals(normalizedName, ignoreCase = true) &&
                                pin.ownerId == ownerId
                            )
                    )
            }
            val alreadyPinned = current.pins.any(matchesTarget)
            val updatedPins = if (alreadyPinned) {
                current.pins.filterNot(matchesTarget)
            } else {
                val created = ScriptDialogPinnedButton(
                    objectId = objectId,
                    objectName = normalizedName,
                    ownerId = ownerId,
                    label = label,
                    pinnedAtEpochMs = nowMs,
                )
                (listOf(created) + current.pins)
                    .sortedByDescending { it.pinnedAtEpochMs }
                    .take(effectiveMaxPins)
            }
            writeOrPruneLocked(accDir, current.copy(pins = updatedPins))
            !alreadyPinned
        }
        _revision.value += 1L
        return nowPinned
    }

    /** Inserts or updates a named [macro] under [accountScope]. */
    fun saveMacro(
        accountScope: String,
        macro: ScriptDialogMacro,
    ): ScriptDialogMacro {
        val scope = sanitizeScope(accountScope)
        val clean = macro.sanitized()
        if (clean.steps.isEmpty()) return clean
        synchronized(lock) {
            val accDir = File(rootDir, scope)
            val current = readSnapshotLocked(accDir)
            val filtered = current.macros.filterNot { existing ->
                existing.id == clean.id ||
                    (existing.objectId == clean.objectId && existing.name.equals(clean.name, ignoreCase = true))
            }
            val updated = (listOf(clean) + filtered)
                .sortedByDescending { it.updatedAtEpochMs }
                .take(effectiveMaxMacros)
            writeOrPruneLocked(accDir, current.copy(macros = updated))
        }
        _revision.value += 1L
        return clean
    }

    /** Deletes a saved macro by [macroId] under [accountScope]. */
    fun deleteMacro(
        accountScope: String,
        macroId: UUID,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        val removed = synchronized(lock) {
            val accDir = File(rootDir, scope)
            val current = readSnapshotLocked(accDir)
            val filtered = current.macros.filterNot { it.id == macroId }
            val didRemove = filtered.size != current.macros.size
            if (didRemove) {
                writeOrPruneLocked(accDir, current.copy(macros = filtered))
            }
            didRemove
        }
        if (removed) {
            _revision.value += 1L
        }
        return removed
    }

    /** Deletes all persisted script dialog shortcuts for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        val deleted = synchronized(lock) {
            AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, scope))
        }
        if (deleted) {
            _revision.value += 1L
        }
        return deleted
    }

    /** Deletes all shortcut directories belonging to accounts on [gridScope]. */
    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val deleted = synchronized(lock) {
            AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridScope,
                rejectBlank = true,
                sanitizeScope = ::sanitizeScope,
            )
        }
        if (deleted > 0) {
            _revision.value += 1L
        }
        return deleted
    }

    /** Total bytes currently occupied by persisted shortcut files across all accounts. */
    override fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid bytes currently occupied by persisted shortcut files grouped by canonical grid key. */
    override fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir, targetFileName = INDEX_FILE_NAME)
    }

    /**
     * Reclaims at least [bytesToFree] bytes of persisted script dialog shortcuts, evicting oldest
     * inactive account directories first before trimming oldest pinned buttons and macros from
     * [protectedAccountScope] when additional space is still required. Updates [revision] inside
     * the store lock.
     */
    override fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val result = reclaimBytesLocked(bytesToFree, protectedAccountScope)
            if (result.bytesFreed > 0L) {
                _revision.value += 1L
            }
            result
        }
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            val file = File(child, INDEX_FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun enforceGlobalByteCapLocked(protectedDir: File): PurgeResult = AccountGridStorageHelper.enforceGlobalByteCap(
        maxTotalBytes = maxTotalBytes,
        currentBytesProvider = ::totalBytesOnDiskLocked,
        reclaim = { overflow -> reclaimBytesLocked(overflow, protectedDir = protectedDir) },
    )

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult {
        val protectedDir = protectedAccountScope?.trim()?.takeIf { it.isNotEmpty() }?.let(::accountDirectory)
        return reclaimBytesLocked(bytesToFree, protectedDir)
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedDir: File?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val inactiveResult = AccountGridStorageHelper.reclaimAccountDirs(
            rootDir = rootDir,
            bytesToFree = bytesToFree,
            protectedDir = protectedDir,
        )
        var filesRemoved = inactiveResult.filesRemoved
        var bytesFreed = inactiveResult.bytesFreed
        val remainingNeeded = bytesToFree - bytesFreed
        if (remainingNeeded > 0L && protectedDir != null) {
            val activeResult = trimAccountDirLocked(protectedDir, remainingNeeded)
            filesRemoved += activeResult.filesRemoved
            bytesFreed += activeResult.bytesFreed
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun trimAccountDirLocked(
        accountDir: File,
        bytesToFree: Long,
    ): PurgeResult {
        val target = File(accountDir, INDEX_FILE_NAME)
        if (!target.isFile || bytesToFree <= 0L) return PurgeResult()
        val beforeBytes = target.length().coerceAtLeast(0L)
        val snapshot = readSnapshotLocked(accountDir)
        val remainingPins = snapshot.pins
            .sortedWith(compareBy<ScriptDialogPinnedButton> { it.pinnedAtEpochMs }.thenBy { it.label })
            .toMutableList()
        val remainingMacros = snapshot.macros
            .sortedWith(compareBy<ScriptDialogMacro> { it.updatedAtEpochMs }.thenBy { it.id.toString() })
            .toMutableList()
        if (remainingPins.isEmpty() && remainingMacros.isEmpty()) {
            val deleted = runCatching { target.delete() }.getOrDefault(false)
            if (deleted) {
                if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
                    val _ = accountDir.delete()
                }
                return PurgeResult(filesRemoved = 1, bytesFreed = beforeBytes)
            }
            return PurgeResult()
        }
        var currentBytes = beforeBytes
        while ((remainingPins.isNotEmpty() || remainingMacros.isNotEmpty()) && (beforeBytes - currentBytes) < bytesToFree) {
            if (remainingPins.isNotEmpty()) {
                val _ = remainingPins.removeAt(0)
            } else {
                val _ = remainingMacros.removeAt(0)
            }
            writeOrPruneRawLocked(
                accountDir = accountDir,
                snapshot = ScriptDialogShortcutsCodec.Snapshot(
                    pins = remainingPins.toList(),
                    macros = remainingMacros.toList(),
                ),
            )
            currentBytes = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
        }
        val freed = (beforeBytes - currentBytes).coerceAtLeast(0L)
        return PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
    }

    private fun readSnapshotLocked(accountDir: File): ScriptDialogShortcutsCodec.Snapshot {
        val file = File(accountDir, INDEX_FILE_NAME)
        if (!file.isFile) return ScriptDialogShortcutsCodec.Snapshot()
        val raw = runCatching { file.readText() }.getOrNull() ?: return ScriptDialogShortcutsCodec.Snapshot()
        return ScriptDialogShortcutsCodec.decode(raw)
    }

    private fun writeOrPruneLocked(accountDir: File, snapshot: ScriptDialogShortcutsCodec.Snapshot) {
        writeOrPruneRawLocked(accountDir, snapshot)
        if (snapshot.pins.isNotEmpty() || snapshot.macros.isNotEmpty()) {
            val _ = enforceGlobalByteCapLocked(protectedDir = accountDir)
        }
    }

    private fun writeOrPruneRawLocked(accountDir: File, snapshot: ScriptDialogShortcutsCodec.Snapshot) {
        if (snapshot.pins.isEmpty() && snapshot.macros.isEmpty()) {
            val _ = File(accountDir, INDEX_FILE_NAME).delete()
            if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
                val _ = accountDir.delete()
            }
        } else {
            val _ = accountDir.mkdirs()
            val target = File(accountDir, INDEX_FILE_NAME)
            val encoded = ScriptDialogShortcutsCodec.encode(snapshot).toByteArray(Charsets.UTF_8)
            val _ = AccountGridStorageHelper.writeAtomically(target, encoded, fallbackToDirectWrite = true)
        }
    }

    companion object {
        const val INDEX_FILE_NAME = "script_dialog_shortcuts.tsv"
        const val DEFAULT_MAX_PINS_PER_ACCOUNT = 500
        const val DEFAULT_MAX_MACROS_PER_ACCOUNT = 200
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 4L * 1024L * 1024L

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope.ifBlank { "default" })
    }
}
