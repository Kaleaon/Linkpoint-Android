package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.util.Locale

/**
 * Canonical built-in Host Cue Pad presets whose labels and chat messages resolve from localized
 * string resources until the user saves custom text.
 */
enum class BuiltInHostCuePreset(
    val cueId: String,
    val legacyDefaultLabel: String,
    val legacyDefaultMessage: String,
) {
    WELCOME(
        cueId = "cue_welcome",
        legacyDefaultLabel = "Welcome to the club!",
        legacyDefaultMessage = "Welcome to the club! Grab a spot on the dance floor and enjoy the set!",
    ),
    REQUESTS(
        cueId = "cue_requests",
        legacyDefaultLabel = "Requests open in IM",
        legacyDefaultMessage = "Song requests and dedications are open — send me an IM anytime!",
    ),
    TIP_JAR(
        cueId = "cue_tipjar",
        legacyDefaultLabel = "Tip jar on stage",
        legacyDefaultMessage = "Enjoying the music? The tip jar is on stage — every L$ is appreciated!",
    ),
    NEXT_DJ(
        cueId = "cue_next_dj",
        legacyDefaultLabel = "Next DJ in 10 mins",
        legacyDefaultMessage = "Stick around! Our next DJ takes the booth in 10 minutes!",
    ),
    ;

    companion object {
        fun fromCueId(id: String): BuiltInHostCuePreset? = entries.firstOrNull { it.cueId == id }
    }
}

/**
 * A customizable one-tap club host or DJ chat cue macro displayed in the Performance Deck's
 * 2x2 Host Cue Pad.
 *
 * For built-in presets ([preset] != null), an empty [label] or [message] indicates that the user
 * has not overridden that field and callers should resolve the localized preset resource string.
 */
data class HostCueMacro(
    val id: String,
    val label: String = "",
    val message: String = "",
    val preset: BuiltInHostCuePreset? = null,
) {
    val usesDefaultLabel: Boolean
        get() = preset != null && label.isBlank()

    val usesDefaultMessage: Boolean
        get() = preset != null && message.isBlank()
}

/**
 * Per-account Performance Deck configuration persisted by [PerformanceDeckStore].
 *
 * Empty [trackTemplate] or [thankYouTemplate] values indicate unedited defaults that resolve from
 * localized string resources on demand.
 */
data class PerformanceDeckConfig(
    val announceChannel: Int = DEFAULT_ANNOUNCE_CHANNEL,
    val autoAnnounceEnabled: Boolean = false,
    val cooldownSeconds: Int = DEFAULT_COOLDOWN_SECONDS,
    val trackTemplate: String = DEFAULT_TRACK_TEMPLATE,
    val thankYouTemplate: String = DEFAULT_THANK_YOU_TEMPLATE,
    val cueMacros: List<HostCueMacro> = defaultCueMacros(),
    val showNotificationSummary: Boolean = true,
) {
    val usesDefaultTrackTemplate: Boolean
        get() = trackTemplate.isBlank()

    val usesDefaultThankYouTemplate: Boolean
        get() = thankYouTemplate.isBlank()

    /** Returns a sanitized copy with cooldown, channel, templates, and cue macros clamped to safe bounds. */
    fun sanitized(): PerformanceDeckConfig {
        val safeChannel = announceChannel.coerceAtLeast(0)
        val safeCooldown = cooldownSeconds.coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS)
        val safeTrackTemplate = normalizeTemplate(trackTemplate, LEGACY_DEFAULT_TRACK_TEMPLATE)
        val safeThankTemplate = normalizeTemplate(thankYouTemplate, LEGACY_DEFAULT_THANK_YOU_TEMPLATE)
        val safeCues = cueMacros
            .asSequence()
            .mapNotNull { cue ->
                val cleanId = cue.id.trim().take(MAX_CUE_ID_LENGTH)
                if (cleanId.isEmpty()) return@mapNotNull null
                val builtIn = cue.preset ?: BuiltInHostCuePreset.fromCueId(cleanId)
                val cleanLabel = cue.label.trim().take(MAX_CUE_LABEL_LENGTH)
                val cleanMessage = cue.message.trim().take(MAX_CUE_MESSAGE_LENGTH)
                if (builtIn != null) {
                    val normalizedLabel = if (cleanLabel == builtIn.legacyDefaultLabel) "" else cleanLabel
                    val normalizedMessage = if (cleanMessage == builtIn.legacyDefaultMessage) "" else cleanMessage
                    HostCueMacro(
                        id = cleanId,
                        label = normalizedLabel,
                        message = normalizedMessage,
                        preset = builtIn,
                    )
                } else if (cleanLabel.isEmpty() || cleanMessage.isEmpty()) {
                    null
                } else {
                    HostCueMacro(id = cleanId, label = cleanLabel, message = cleanMessage, preset = null)
                }
            }
            .distinctBy { it.id }
            .take(MAX_CUE_MACROS)
            .toList()
            .ifEmpty { defaultCueMacros() }

        return copy(
            announceChannel = safeChannel,
            cooldownSeconds = safeCooldown,
            trackTemplate = safeTrackTemplate,
            thankYouTemplate = safeThankTemplate,
            cueMacros = safeCues,
        )
    }

    companion object {
        const val DEFAULT_ANNOUNCE_CHANNEL: Int = 0
        const val MIN_COOLDOWN_SECONDS: Int = 15
        const val DEFAULT_COOLDOWN_SECONDS: Int = 45
        const val MAX_COOLDOWN_SECONDS: Int = 600
        const val MAX_CUE_MACROS: Int = 8
        const val MAX_CUE_ID_LENGTH: Int = 48
        const val MAX_CUE_LABEL_LENGTH: Int = 64
        const val MAX_CUE_MESSAGE_LENGTH: Int = 512
        const val MAX_TEMPLATE_LENGTH: Int = 512
        const val DEFAULT_TRACK_TEMPLATE: String = ""
        const val DEFAULT_THANK_YOU_TEMPLATE: String = ""
        const val LEGACY_DEFAULT_TRACK_TEMPLATE: String = "Now Playing: {track} — {station}"
        const val LEGACY_DEFAULT_THANK_YOU_TEMPLATE: String = "Thank you {supporter} for the L$ {amount} tip!"

        private fun normalizeTemplate(raw: String, legacyDefault: String): String {
            val trimmed = raw.trim().take(MAX_TEMPLATE_LENGTH)
            return if (trimmed.isEmpty() || trimmed == legacyDefault) "" else trimmed
        }

        fun defaultCueMacros(): List<HostCueMacro> = BuiltInHostCuePreset.entries.map { preset ->
            HostCueMacro(
                id = preset.cueId,
                label = "",
                message = "",
                preset = preset,
            )
        }
    }
}

/**
 * Clean-room `kotlinx.serialization.json` codec for [PerformanceDeckStore].
 *
 * Enforces fail-closed decoding: malformed JSON, unsupported schema versions, or non-object roots
 * return `null` instead of throwing. Clamps cooldowns to `>= 15s` and sanitizes channel/cue fields.
 */
object PerformanceDeckCodec {
    const val CURRENT_SCHEMA_VERSION: Int = 1

    private const val FIELD_SCHEMA_VERSION = "schemaVersion"
    private const val FIELD_ANNOUNCE_CHANNEL = "announceChannel"
    private const val FIELD_AUTO_ANNOUNCE_ENABLED = "autoAnnounceEnabled"
    private const val FIELD_COOLDOWN_SECONDS = "cooldownSeconds"
    private const val FIELD_TRACK_TEMPLATE = "trackTemplate"
    private const val FIELD_THANK_YOU_TEMPLATE = "thankYouTemplate"
    private const val FIELD_CUE_MACROS = "cueMacros"
    private const val FIELD_SHOW_NOTIFICATION_SUMMARY = "showNotificationSummary"

    private const val FIELD_ID = "id"
    private const val FIELD_LABEL = "label"
    private const val FIELD_MESSAGE = "message"

    @OptIn(ExperimentalSerializationApi::class)
    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    @Serializable
    private data class HostCueMacroDto(
        val id: String,
        val label: String,
        val message: String,
    )

    @Serializable
    private data class PerformanceDeckConfigDto(
        val schemaVersion: Int,
        val announceChannel: Int,
        val autoAnnounceEnabled: Boolean,
        val cooldownSeconds: Int,
        val trackTemplate: String,
        val thankYouTemplate: String,
        val cueMacros: List<HostCueMacroDto>,
        val showNotificationSummary: Boolean,
    )

    fun encode(config: PerformanceDeckConfig): String {
        val safe = config.sanitized()
        val dto = PerformanceDeckConfigDto(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            announceChannel = safe.announceChannel,
            autoAnnounceEnabled = safe.autoAnnounceEnabled,
            cooldownSeconds = safe.cooldownSeconds,
            trackTemplate = safe.trackTemplate,
            thankYouTemplate = safe.thankYouTemplate,
            cueMacros = safe.cueMacros.map { cue ->
                HostCueMacroDto(
                    id = cue.id,
                    label = cue.label,
                    message = cue.message,
                )
            },
            showNotificationSummary = safe.showNotificationSummary,
        )
        return json.encodeToString(PerformanceDeckConfigDto.serializer(), dto)
    }

    /**
     * Decodes a persisted JSON string into a sanitized [PerformanceDeckConfig], or returns `null`
     * when the payload is malformed, uses an unsupported schema version, or lacks a valid root object.
     */
    fun decode(raw: String): PerformanceDeckConfig? = runCatching {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching null
        if (FIELD_SCHEMA_VERSION !in root) return@runCatching null
        val version = (root[FIELD_SCHEMA_VERSION] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.intOrNull
            ?: -1
        if (version != CURRENT_SCHEMA_VERSION) return@runCatching null

        val announceChannel = root.optInt(FIELD_ANNOUNCE_CHANNEL)
            ?: PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL
        val autoAnnounceEnabled = root.optBoolean(FIELD_AUTO_ANNOUNCE_ENABLED) ?: false
        val cooldownSeconds = root.optInt(FIELD_COOLDOWN_SECONDS)
            ?: PerformanceDeckConfig.DEFAULT_COOLDOWN_SECONDS
        val trackTemplate = root.optString(FIELD_TRACK_TEMPLATE)
            ?: PerformanceDeckConfig.DEFAULT_TRACK_TEMPLATE
        val thankYouTemplate = root.optString(FIELD_THANK_YOU_TEMPLATE)
            ?: PerformanceDeckConfig.DEFAULT_THANK_YOU_TEMPLATE
        val showNotificationSummary = root.optBoolean(FIELD_SHOW_NOTIFICATION_SUMMARY) ?: true

        val cuesArray = root[FIELD_CUE_MACROS] as? JsonArray
        val cues = if (cuesArray != null) {
            buildList {
                for (elem in cuesArray) {
                    if (size >= PerformanceDeckConfig.MAX_CUE_MACROS) break
                    val obj = elem as? JsonObject ?: continue
                    val id = obj.optNonBlankString(FIELD_ID) ?: continue
                    val builtIn = BuiltInHostCuePreset.fromCueId(id)
                    val label = obj.optString(FIELD_LABEL).orEmpty().trim()
                    val message = obj.optString(FIELD_MESSAGE).orEmpty().trim()
                    if (builtIn == null && (label.isEmpty() || message.isEmpty())) continue
                    val _ = add(HostCueMacro(id = id, label = label, message = message, preset = builtIn))
                }
            }
        } else {
            PerformanceDeckConfig.defaultCueMacros()
        }

        PerformanceDeckConfig(
            announceChannel = announceChannel,
            autoAnnounceEnabled = autoAnnounceEnabled,
            cooldownSeconds = cooldownSeconds,
            trackTemplate = trackTemplate,
            thankYouTemplate = thankYouTemplate,
            cueMacros = cues,
            showNotificationSummary = showNotificationSummary,
        ).sanitized()
    }.getOrNull()

    private fun JsonObject.optString(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.optNonBlankString(key: String): String? = optString(key)?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.optInt(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull

    private fun JsonObject.optBoolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
}

/**
 * Per-account partitioned atomic disk store for [PerformanceDeckConfig].
 *
 * Disk layout (matching [TrackJournalStore]):
 * - `<rootDir>/<sanitizedAccountScope>/performance_deck.json`
 *
 * Writes use atomic sibling temp-file renames and loads fail closed to default [PerformanceDeckConfig].
 */
class PerformanceDeckStore(
    private val rootDir: File,
    override val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) : GovernedDiskStore {
    /**
     * Snapshot of clear-epoch counters and the account's latest reserved write revision.
     * Passing this token back to [save] ensures a queued write never recreates directories
     * deleted by [clearAccount], [clearGrid], or [clearAllGrids], and never overwrites a newer
     * reserved update for the same account.
     */
    data class WriteEpoch(
        val globalEpoch: Long,
        val gridEpoch: Long,
        val accountEpoch: Long,
        val writeRevision: Long = 0L,
    )

    private val lock = Any()
    private val _revision = MutableStateFlow(0L)

    /** Monotonically incremented whenever performance deck configs change or are reclaimed on disk. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private var globalClearEpoch: Long = 0L
    private val gridClearEpochs = HashMap<String, Long>()
    private val accountClearEpochs = HashMap<String, Long>()
    private var nextWriteRevision = 0L
    private val latestWriteRevisions = HashMap<String, Long>()

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun configFile(accountScope: String): File = File(accountDirectory(accountScope), CONFIG_FILE_NAME)

    /** Capture the current epoch without reserving another asynchronous write. */
    fun currentWriteEpoch(accountScope: String): WriteEpoch {
        if (accountScope.isBlank()) return WriteEpoch(0L, 0L, 0L)
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) { currentWriteEpochLocked(scope) }
    }

    /**
     * Reserve a newer write for this account before dispatching it. Older queued writes are
     * rejected even if coroutine cancellation cannot stop them before entering [save].
     */
    fun reserveWriteEpoch(accountScope: String): WriteEpoch {
        if (accountScope.isBlank()) return WriteEpoch(0L, 0L, 0L)
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            nextWriteRevision += 1L
            latestWriteRevisions[scope] = nextWriteRevision
            currentWriteEpochLocked(scope)
        }
    }

    private fun currentWriteEpochLocked(scope: String): WriteEpoch = WriteEpoch(
        globalEpoch = globalClearEpoch,
        gridEpoch = effectiveGridEpochLocked(scope),
        accountEpoch = accountClearEpochs[scope] ?: 0L,
        writeRevision = latestWriteRevisions[scope] ?: 0L,
    )

    /**
     * Loads the persisted [PerformanceDeckConfig] for [accountScope].
     * Never throws; returns defaults when [accountScope] is blank or the file is missing/corrupt.
     */
    fun load(accountScope: String): PerformanceDeckConfig {
        if (accountScope.isBlank()) return PerformanceDeckConfig()
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            val file = File(File(rootDir, scope), CONFIG_FILE_NAME)
            if (!file.isFile) return@synchronized PerformanceDeckConfig()
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                ?: return@synchronized PerformanceDeckConfig()
            PerformanceDeckCodec.decode(raw) ?: PerformanceDeckConfig()
        }
    }

    /**
     * Atomically persists [config] for [accountScope] via a sibling temp file.
     * Rejects stale writes whose [expectedEpoch] predates a clear operation or newer reserved write.
     * Returns `false` when [accountScope] is blank, [expectedEpoch] is stale, or on any I/O failure.
     */
    fun save(
        accountScope: String,
        config: PerformanceDeckConfig,
        expectedEpoch: WriteEpoch? = null,
    ): Boolean {
        if (accountScope.isBlank()) return false
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            if (!isWriteEpochCurrentLocked(scope, expectedEpoch)) return@synchronized false
            val accDir = File(rootDir, scope)
            val target = File(accDir, CONFIG_FILE_NAME)
            val written = runCatching {
                if (!accDir.isDirectory && !accDir.mkdirs()) return@runCatching false
                val tmp = File(accDir, CONFIG_FILE_NAME + TMP_SUFFIX)
                val encoded = PerformanceDeckCodec.encode(config)
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    val _ = target.delete()
                    if (!tmp.renameTo(target)) {
                        val _ = tmp.delete()
                        return@runCatching false
                    }
                }
                true
            }.getOrDefault(false)
            if (written) {
                val _ = enforceGlobalByteCapLocked(protectedScope = scope)
                _revision.value += 1L
            }
            written
        }
    }

    /** Deletes persisted performance deck settings for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        if (accountScope.isBlank()) return false
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            accountClearEpochs[scope] = (accountClearEpochs[scope] ?: 0L) + 1L
            val deleted = AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, scope))
            if (deleted) {
                _revision.value += 1L
            }
            deleted
        }
    }

    /** Deletes all performance deck directories belonging to accounts on [gridKey]. */
    fun clearGrid(gridKey: String): Int {
        if (gridKey.isBlank()) return 0
        val normalizedGrid = gridKey.trim().lowercase(Locale.US)
        return synchronized(lock) {
            gridClearEpochs[normalizedGrid] = (gridClearEpochs[normalizedGrid] ?: 0L) + 1L
            val count = AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridKey,
                rejectBlank = true,
                sanitizeScope = ::sanitizeScope,
            )
            if (count > 0) {
                _revision.value += 1L
            }
            count
        }
    }

    /** Deletes all performance deck directories across all grids under [rootDir]. */
    fun clearAllGrids(): Int = synchronized(lock) {
        globalClearEpoch += 1L
        if (!rootDir.isDirectory) return@synchronized 0
        var count = 0
        rootDir.listFiles()?.forEach { child ->
            if (child.deleteRecursively()) {
                count++
            }
        }
        if (count > 0) {
            _revision.value += 1L
        }
        count
    }

    /** Total bytes currently occupied by persisted performance deck configs across all accounts. */
    override fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid bytes currently occupied by persisted performance deck configs grouped by canonical grid key. */
    override fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir, targetFileName = CONFIG_FILE_NAME)
    }

    /**
     * Reclaims at least [bytesToFree] bytes of persisted performance deck configs, evicting oldest
     * inactive account directories first before evicting [protectedAccountScope] when additional
     * space is still required. Bumps per-account write-epoch counters and [revision] inside the
     * store lock so in-flight saves cannot resurrect reclaimed files.
     */
    override fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult = reclaimBytes(
        bytesToFree = bytesToFree,
        protectedAccountScope = protectedAccountScope,
        onAccountReclaimed = null,
    )

    /**
     * Reclaims at least [bytesToFree] bytes of persisted performance deck configs and invokes
     * [onAccountReclaimed] for each evicted account scope strictly after releasing the store lock.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String? = null,
        onAccountReclaimed: ((String) -> Unit)? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val reclaimedScopes = ArrayList<String>()
        val result = synchronized(lock) {
            val protectedScope = protectedAccountScope?.trim()?.takeIf { it.isNotEmpty() }?.let(::sanitizeScope)
            val purged = reclaimBytesLocked(
                bytesToFree = bytesToFree,
                protectedScope = protectedScope,
                reclaimedScopesOut = reclaimedScopes,
            )
            if (purged.bytesFreed > 0L) {
                _revision.value += 1L
            }
            purged
        }
        if (onAccountReclaimed != null) {
            for (scope in reclaimedScopes) {
                onAccountReclaimed(scope)
            }
        }
        return result
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            val file = File(child, CONFIG_FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun enforceGlobalByteCapLocked(protectedScope: String): PurgeResult = AccountGridStorageHelper.enforceGlobalByteCap(
        maxTotalBytes = maxTotalBytes,
        currentBytesProvider = ::totalBytesOnDiskLocked,
        reclaim = { overflow ->
            reclaimBytesLocked(
                bytesToFree = overflow,
                protectedScope = protectedScope,
                reclaimedScopesOut = null,
            )
        },
    )

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedScope: String?,
        reclaimedScopesOut: MutableList<String>?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val protectedDir = protectedScope?.let { File(rootDir, it) }
        val inactiveResult = AccountGridStorageHelper.reclaimAccountDirs(
            rootDir = rootDir,
            bytesToFree = bytesToFree,
            protectedDir = protectedDir,
            onBeforeDeleteAccountDir = { victim ->
                val victimScope = victim.dir.name
                accountClearEpochs[victimScope] = (accountClearEpochs[victimScope] ?: 0L) + 1L
                if (reclaimedScopesOut != null) {
                    val _ = reclaimedScopesOut.add(victimScope)
                }
            },
        )
        var filesRemoved = inactiveResult.filesRemoved
        var bytesFreed = inactiveResult.bytesFreed
        val remainingNeeded = bytesToFree - bytesFreed
        if (remainingNeeded > 0L && protectedScope != null && protectedDir != null && protectedDir.exists()) {
            accountClearEpochs[protectedScope] = (accountClearEpochs[protectedScope] ?: 0L) + 1L
            val activeResult = AccountGridStorageHelper.deleteDirAndReport(rootDir, protectedDir)
            if (activeResult.bytesFreed > 0L) {
                if (reclaimedScopesOut != null) {
                    val _ = reclaimedScopesOut.add(protectedScope)
                }
                filesRemoved += activeResult.filesRemoved
                bytesFreed += activeResult.bytesFreed
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun effectiveGridEpochLocked(scope: String): Long {
        var total = 0L
        for ((clearedGridKey, count) in gridClearEpochs) {
            if (AccountGridStorageHelper.matchesGridDirName(scope, clearedGridKey, ::sanitizeScope)) {
                total += count
            }
        }
        return total
    }

    private fun isWriteEpochCurrentLocked(scope: String, expectedEpoch: WriteEpoch?): Boolean {
        if (expectedEpoch == null) return true
        if (expectedEpoch.globalEpoch != globalClearEpoch) return false
        if (expectedEpoch.gridEpoch != effectiveGridEpochLocked(scope)) return false
        val currentAccountEpoch = accountClearEpochs[scope] ?: 0L
        return expectedEpoch.accountEpoch == currentAccountEpoch &&
            expectedEpoch.writeRevision == (latestWriteRevisions[scope] ?: 0L)
    }

    companion object {
        const val ROOT_DIR_NAME: String = "performance_deck"
        const val CONFIG_FILE_NAME: String = "performance_deck.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 1L * 1024L * 1024L
        private const val TMP_SUFFIX = ".tmp"

        fun defaultRootDir(context: Context): File = File(context.applicationContext.filesDir, ROOT_DIR_NAME)

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope)

        /** True when [accountScope] belongs to [gridKey]. */
        fun matchesGrid(accountScope: String, gridKey: String): Boolean {
            if (accountScope.isBlank() || gridKey.isBlank()) return false
            return AccountGridStorageHelper.matchesGridDirName(sanitizeScope(accountScope), gridKey, ::sanitizeScope)
        }
    }
}
