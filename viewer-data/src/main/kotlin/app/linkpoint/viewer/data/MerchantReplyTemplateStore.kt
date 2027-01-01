package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File

/**
 * Reusable merchant IM support reply template persisted per grid and account by
 * [MerchantReplyTemplateStore].
 */
data class MerchantReplyTemplate(
    val id: String,
    val label: String,
    val body: String,
) {
    companion object {
        const val MAX_TEMPLATES: Int = 24
        const val MAX_ID_LENGTH: Int = 64
        const val MAX_LABEL_LENGTH: Int = 64
        const val MAX_BODY_LENGTH: Int = 1024

        /** Returns a bounded, deduplicated list of valid templates preserving order. */
        fun sanitizeList(templates: List<MerchantReplyTemplate>): List<MerchantReplyTemplate> = templates
            .asSequence()
            .mapNotNull { template ->
                val cleanId = template.id.trim().take(MAX_ID_LENGTH)
                val cleanLabel = template.label.trim().take(MAX_LABEL_LENGTH)
                val cleanBody = template.body.trim().take(MAX_BODY_LENGTH)
                if (cleanId.isEmpty() || cleanLabel.isEmpty() || cleanBody.isEmpty()) {
                    null
                } else {
                    MerchantReplyTemplate(
                        id = cleanId,
                        label = cleanLabel,
                        body = cleanBody,
                    )
                }
            }
            .distinctBy { it.id }
            .take(MAX_TEMPLATES)
            .toList()
    }
}

/**
 * Clean-room `kotlinx.serialization.json` codec for [MerchantReplyTemplateStore].
 *
 * Enforces fail-closed decoding: malformed JSON, unsupported schema versions, or non-object roots
 * return `null` instead of throwing.
 */
object MerchantReplyTemplateCodec {
    const val CURRENT_SCHEMA_VERSION: Int = 1

    private const val FIELD_SCHEMA_VERSION = "schemaVersion"
    private const val FIELD_TEMPLATES = "templates"
    private const val FIELD_ID = "id"
    private const val FIELD_LABEL = "label"
    private const val FIELD_BODY = "body"

    @OptIn(ExperimentalSerializationApi::class)
    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    @Serializable
    private data class TemplateDto(
        val id: String,
        val label: String,
        val body: String,
    )

    @Serializable
    private data class PayloadDto(
        val schemaVersion: Int,
        val templates: List<TemplateDto>,
    )

    fun encode(templates: List<MerchantReplyTemplate>): String {
        val safe = MerchantReplyTemplate.sanitizeList(templates)
        val dto = PayloadDto(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            templates = safe.map { template ->
                TemplateDto(
                    id = template.id,
                    label = template.label,
                    body = template.body,
                )
            },
        )
        return json.encodeToString(PayloadDto.serializer(), dto)
    }

    /**
     * Decodes a persisted JSON payload into a sanitized list of [MerchantReplyTemplate]s, or
     * returns `null` when malformed, unsupported, or missing a valid root object.
     */
    fun decode(raw: String): List<MerchantReplyTemplate>? = runCatching {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching null
        if (FIELD_SCHEMA_VERSION !in root) return@runCatching null
        val version = (root[FIELD_SCHEMA_VERSION] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.intOrNull
            ?: -1
        if (version != CURRENT_SCHEMA_VERSION) return@runCatching null

        val array = root[FIELD_TEMPLATES] as? JsonArray ?: return@runCatching emptyList()
        val parsed = buildList {
            for (elem in array) {
                if (size >= MerchantReplyTemplate.MAX_TEMPLATES) break
                val obj = elem as? JsonObject ?: continue
                val id = obj.optNonBlankString(FIELD_ID) ?: continue
                val label = obj.optNonBlankString(FIELD_LABEL) ?: continue
                val body = obj.optNonBlankString(FIELD_BODY) ?: continue
                val _ = add(MerchantReplyTemplate(id = id, label = label, body = body))
            }
        }
        MerchantReplyTemplate.sanitizeList(parsed)
    }.getOrNull()

    private fun JsonObject.optString(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.optNonBlankString(key: String): String? = optString(key)?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Per-account partitioned atomic disk store for merchant IM reply templates.
 *
 * Disk layout (matching [PerformanceDeckStore]):
 * - `<rootDir>/<sanitizedAccountScope>/merchant_reply_templates.json`
 *
 * Writes use atomic sibling temp-file renames with [WriteEpoch] staleness protection, and loads
 * fail closed to an empty list.
 */
class MerchantReplyTemplateStore(
    rootDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val delegate = FlatAccountJsonStore(
        rootDir = rootDir,
        fileName = TEMPLATES_FILE_NAME,
        maxTotalBytes = maxTotalBytes,
        defaultValue = ::emptyList,
        encode = MerchantReplyTemplateCodec::encode,
        decode = MerchantReplyTemplateCodec::decode,
        sanitizeScope = ::sanitizeScope,
    )

    val maxTotalBytes: Long get() = delegate.maxTotalBytes

    /**
     * Updates the global byte cap in place and immediately evicts oldest account directories
     * across all grids if total usage exceeds [maxTotalBytes].
     */
    fun updateLimits(maxTotalBytes: Long) = delegate.updateLimits(maxTotalBytes)

    /**
     * Snapshot of clear-epoch counters and the account's latest reserved write revision.
     */
    data class WriteEpoch(
        val globalEpoch: Long,
        val gridEpoch: Long,
        val accountEpoch: Long,
        val writeRevision: Long = 0L,
    )

    fun accountDirectory(accountScope: String): File = delegate.accountDirectory(accountScope)

    fun templatesFile(accountScope: String): File = delegate.dataFile(accountScope)

    fun currentWriteEpoch(accountScope: String): WriteEpoch = delegate.currentWriteEpoch(accountScope).toPublicEpoch()

    fun reserveWriteEpoch(accountScope: String): WriteEpoch = delegate.reserveWriteEpoch(accountScope).toPublicEpoch()

    /**
     * Loads the persisted reply templates for [accountScope].
     * Never throws; returns an empty list when [accountScope] is blank or the file is missing/corrupt.
     */
    fun load(accountScope: String): List<MerchantReplyTemplate> = delegate.load(accountScope)

    /**
     * Atomically persists [templates] for [accountScope] via a sibling temp file.
     * Rejects stale writes whose [expectedEpoch] predates a clear operation or newer reserved write.
     */
    fun save(
        accountScope: String,
        templates: List<MerchantReplyTemplate>,
        expectedEpoch: WriteEpoch? = null,
    ): Boolean = delegate.save(accountScope, templates, expectedEpoch?.toDelegateEpoch())

    fun clearAccount(accountScope: String): Boolean = delegate.clearAccount(accountScope)

    fun clearGrid(gridKey: String): Int = delegate.clearGrid(gridKey)

    fun clearAllGrids(): Int = delegate.clearAllGrids()

    fun perGridBytesOnDisk(): Map<String, Long> = delegate.perGridBytesOnDisk()

    fun totalBytesOnDisk(): Long = delegate.totalBytesOnDisk()

    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult = delegate.reclaimBytes(bytesToFree, activeAccountScope)

    private fun FlatAccountJsonStore.WriteEpoch.toPublicEpoch(): WriteEpoch = WriteEpoch(
        globalEpoch = globalEpoch,
        gridEpoch = gridEpoch,
        accountEpoch = accountEpoch,
        writeRevision = writeRevision,
    )

    private fun WriteEpoch.toDelegateEpoch(): FlatAccountJsonStore.WriteEpoch = FlatAccountJsonStore.WriteEpoch(
        globalEpoch = globalEpoch,
        gridEpoch = gridEpoch,
        accountEpoch = accountEpoch,
        writeRevision = writeRevision,
    )

    companion object {
        const val ROOT_DIR_NAME: String = "merchant_reply_templates"
        const val TEMPLATES_FILE_NAME: String = "merchant_reply_templates.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 1L * 1024L * 1024L

        fun defaultRootDir(context: Context): File = File(context.applicationContext.filesDir, ROOT_DIR_NAME)

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope)

        fun matchesGrid(accountScope: String, gridKey: String): Boolean {
            if (accountScope.isBlank() || gridKey.isBlank()) return false
            return AccountGridStorageHelper.matchesGridDirName(sanitizeScope(accountScope), gridKey, ::sanitizeScope)
        }
    }
}
