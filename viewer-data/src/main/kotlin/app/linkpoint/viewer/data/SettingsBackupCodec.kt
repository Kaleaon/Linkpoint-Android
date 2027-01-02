package app.linkpoint.viewer.data

import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.settings.SettingsBackupCustomGrid
import app.linkpoint.core.settings.SettingsBackupLoginProfile
import app.linkpoint.core.settings.SettingsBackupSecurityPolicy
import app.linkpoint.core.settings.SettingsBackupTypedValue
import app.linkpoint.core.settings.SettingsBackupV2Codec
import app.linkpoint.core.settings.SettingsBackupV2Envelope
import app.linkpoint.core.settings.SettingsBackupV2Error
import app.linkpoint.core.settings.SettingsBackupV2ParseResult
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Strongly-typed preference value carried in backup files and in-memory rollback snapshots. */
sealed class TypedPrefValue {
    abstract val type: PrefValueType

    data class StringVal(val value: String) : TypedPrefValue() {
        override val type: PrefValueType = PrefValueType.STRING
    }

    data class BooleanVal(val value: Boolean) : TypedPrefValue() {
        override val type: PrefValueType = PrefValueType.BOOLEAN
    }

    data class IntVal(val value: Int) : TypedPrefValue() {
        override val type: PrefValueType = PrefValueType.INT
    }

    data class LongVal(val value: Long) : TypedPrefValue() {
        override val type: PrefValueType = PrefValueType.LONG
    }

    data class FloatVal(val value: Float) : TypedPrefValue() {
        override val type: PrefValueType = PrefValueType.FLOAT
    }

    companion object {
        /** Converts a raw SharedPreferences entry value if it matches [expectedType]; returns null otherwise. */
        fun fromRaw(raw: Any?, expectedType: PrefValueType): TypedPrefValue? = when (expectedType) {
            PrefValueType.STRING -> (raw as? String)?.let { StringVal(it) }
            PrefValueType.BOOLEAN -> (raw as? Boolean)?.let { BooleanVal(it) }
            PrefValueType.INT -> (raw as? Int)?.let { IntVal(it) }
            PrefValueType.LONG -> (raw as? Long)?.let { LongVal(it) }
            PrefValueType.FLOAT -> (raw as? Float)?.takeIf { it.isFinite() }?.let { FloatVal(it) }
        }
    }
}

/** Parsed, validated representation of a versioned Linkpoint settings backup JSON document. */
data class SettingsBackupDocument(
    val schemaVersion: Int,
    val exportedAtUtc: String,
    val appVersion: String,
    val categories: Map<SettingsCategory, Map<String, TypedPrefValue>>,
) {
    /** Total number of allowlisted preference entries across all categories in this backup. */
    val totalEntryCount: Int
        get() = categories.values.sumOf { it.size }

    /** Entry count for a single [category]. */
    fun entryCountFor(category: SettingsCategory): Int = categories[category]?.size ?: 0

    /** Categories that have at least one entry in this backup. */
    fun nonEmptyCategories(): Set<SettingsCategory> = categories.filterValues { it.isNotEmpty() }.keys
}

/** Fail-closed error codes returned by [SettingsBackupCodec.decode]. */
enum class SettingsBackupError {
    MALFORMED_JSON,
    UNSUPPORTED_SCHEMA_VERSION,
    MISSING_CATEGORIES,
    UNKNOWN_CATEGORY,
    UNKNOWN_OR_FORBIDDEN_KEY,
    TYPE_MISMATCH,
}

/** Result of decoding and validating a settings backup JSON string. */
sealed class SettingsBackupParseResult {
    data class Success(val document: SettingsBackupDocument) : SettingsBackupParseResult()

    data class Failure(
        val error: SettingsBackupError,
        val detail: String,
    ) : SettingsBackupParseResult()
}

/** In-memory snapshot captured prior to a scoped/global reset or import for instant Undo rollback. */
data class SettingsRollbackSnapshot(
    val categories: Set<SettingsCategory>,
    val previousValues: Map<SettingsCategory, Map<String, TypedPrefValue>>,
) {
    val totalAffectedEntries: Int
        get() = previousValues.values.sumOf { it.size }
}

/** Summary returned after applying a validated [SettingsBackupDocument]. */
data class SettingsImportResult(
    val appliedCategories: Set<SettingsCategory>,
    val appliedEntryCount: Int,
    val rollbackSnapshot: SettingsRollbackSnapshot,
)

/**
 * Clean-room JSON codec for Linkpoint settings backup files using `kotlinx.serialization.json`.
 *
 * Enforces fail-closed validation: rejects malformed JSON, unsupported or future `schemaVersion`,
 * unknown categories, keys outside [PrefsKeyRegistry] (including all secret and device-bound keys),
 * keys placed under the wrong category, and primitive type mismatches.
 */
object SettingsBackupCodec {
    const val CURRENT_SCHEMA_VERSION: Int = SettingsBackupV2Envelope.SCHEMA_VERSION
    const val LEGACY_SCHEMA_VERSION_V1: Int = 1
    const val MIME_TYPE_JSON: String = "application/json"

    /** Maximum settings backup document size accepted during SAF restore (2 MiB). */
    const val MAX_BACKUP_FILE_BYTES: Long = 2L * 1024L * 1024L

    private const val SOURCE_PLATFORM_ANDROID = "android"
    private const val FIELD_SCHEMA_VERSION = "schemaVersion"
    private const val FIELD_EXPORTED_AT_UTC = "exportedAtUtc"
    private const val FIELD_APP_VERSION = "appVersion"
    private const val FIELD_CATEGORIES = "categories"
    private const val FIELD_TYPE = "type"
    private const val FIELD_VALUE = "value"
    private const val KEY_CUSTOM_GRIDS = "custom_grids"
    private const val KEY_SAVED_ACCOUNT_PROFILES = "saved_account_profiles"

    @OptIn(ExperimentalSerializationApi::class)
    private val backupJson = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
    }

    private val FILE_NAME_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneOffset.UTC)

    /** Builds the default SAF export filename (`linkpoint-settings-YYYYMMDD-HHMM.json`, UTC). */
    fun defaultBackupFileName(now: Instant = Instant.now()): String = "linkpoint-settings-${FILE_NAME_FORMATTER.format(now)}.json"

    /**
     * Encodes [document] into canonical pretty-printed Settings Backup v2 JSON via
     * [SettingsBackupV2Codec]. Any key failing [PrefsKeyRegistry.resolve] or
     * [SettingsBackupSecurityPolicy] or mismatched with its category/type is rejected before
     * serialization so secrets can never leak.
     */
    fun encode(document: SettingsBackupDocument): String {
        val portablePreferences = LinkedHashMap<String, Map<String, SettingsBackupTypedValue>>()
        var customGrids: List<SettingsBackupCustomGrid> = emptyList()
        var loginProfiles: List<SettingsBackupLoginProfile> = emptyList()

        for (category in SettingsCategory.entries) {
            val entries = document.categories[category] ?: continue
            val catMap = LinkedHashMap<String, SettingsBackupTypedValue>(entries.size)
            for (key in entries.keys.sorted()) {
                val resolved = PrefsKeyRegistry.resolve(key)
                    ?: throw IllegalArgumentException("Key '$key' is not allowlisted for settings export")
                require(!SettingsBackupSecurityPolicy.isForbiddenKey(key)) {
                    "Key '$key' is forbidden by shared backup security policy"
                }
                require(resolved.category == category) {
                    "Key '$key' belongs to ${resolved.category.wireKey}, not ${category.wireKey}"
                }
                val typed = entries.getValue(key)
                require(typed.type == resolved.valueType) {
                    "Key '$key' expects ${resolved.valueType.wireName}, got ${typed.type.wireName}"
                }
                catMap[key] = toV2TypedValue(key, typed)

                if (category == SettingsCategory.GRIDS_NAVIGATION) {
                    if (key == KEY_CUSTOM_GRIDS && typed is TypedPrefValue.StringVal) {
                        customGrids = Grid.decodeCustomList(typed.value).map { grid ->
                            SettingsBackupCustomGrid(
                                key = grid.key,
                                label = grid.label,
                                loginUrl = grid.loginUrl,
                                allowInsecureHttp = grid.allowCleartextCaps,
                                allowInsecureTls = grid.allowInsecureTls,
                                buyCurrencyUrl = grid.buyCurrencyUrl.ifBlank { null },
                                registerUrl = grid.registerUrl.ifBlank { null },
                                passwordUrl = grid.passwordUrl.ifBlank { null },
                                helpUrl = grid.helpUrl.ifBlank { null },
                                economyUrl = grid.helperUri.ifBlank { null },
                            )
                        }
                    } else if (key == KEY_SAVED_ACCOUNT_PROFILES && typed is TypedPrefValue.StringVal) {
                        loginProfiles = SavedAccountCodec.decode(typed.value).map { profile ->
                            SettingsBackupLoginProfile(
                                name = profile.residentName,
                                gridKey = profile.gridKey,
                                customGridLabel = profile.gridLabel,
                                start = profile.startLocation,
                                lastLoginMs = profile.lastLoginMs,
                            )
                        }
                    }
                }
            }
            portablePreferences[category.wireKey] = catMap
        }

        val envelope = SettingsBackupV2Envelope(
            formatIdentifier = SettingsBackupV2Envelope.FORMAT_IDENTIFIER,
            schemaVersion = CURRENT_SCHEMA_VERSION,
            exportedAtUtc = document.exportedAtUtc,
            sourcePlatform = SOURCE_PLATFORM_ANDROID,
            appVersion = document.appVersion,
            portablePreferences = portablePreferences,
            customGrids = customGrids,
            loginProfiles = loginProfiles,
        )
        return SettingsBackupV2Codec.encode(envelope)
    }

    /**
     * Parses and fail-closed validates a JSON backup string, supporting canonical v2 envelopes
     * (including cross-platform imports from Apple/web clients) and legacy Android v1 backups.
     */
    fun decode(rawJson: String): SettingsBackupParseResult {
        if (rawJson.isBlank()) {
            return SettingsBackupParseResult.Failure(
                error = SettingsBackupError.MALFORMED_JSON,
                detail = "Backup file is empty",
            )
        }
        val rootElement = try {
            backupJson.parseToJsonElement(rawJson)
        } catch (e: SerializationException) {
            return SettingsBackupParseResult.Failure(
                error = SettingsBackupError.MALFORMED_JSON,
                detail = e.message ?: "Invalid JSON syntax",
            )
        } catch (e: IllegalArgumentException) {
            return SettingsBackupParseResult.Failure(
                error = SettingsBackupError.MALFORMED_JSON,
                detail = e.message ?: "Invalid JSON syntax",
            )
        }
        val root = rootElement as? JsonObject
            ?: return SettingsBackupParseResult.Failure(
                error = SettingsBackupError.MALFORMED_JSON,
                detail = "Backup JSON root must be a JSON object",
            )

        val rawSchema = root[FIELD_SCHEMA_VERSION]
        val schemaVersion = parseStrictInt(rawSchema)
            ?: return SettingsBackupParseResult.Failure(
                error = SettingsBackupError.UNSUPPORTED_SCHEMA_VERSION,
                detail = "Missing or non-integer schemaVersion",
            )
        return when (schemaVersion) {
            CURRENT_SCHEMA_VERSION -> decodeV2(rawJson)

            LEGACY_SCHEMA_VERSION_V1 -> decodeLegacyV1(root, schemaVersion)

            else -> SettingsBackupParseResult.Failure(
                error = SettingsBackupError.UNSUPPORTED_SCHEMA_VERSION,
                detail = "Unsupported schemaVersion $schemaVersion (supported: $LEGACY_SCHEMA_VERSION_V1..$CURRENT_SCHEMA_VERSION)",
            )
        }
    }

    private fun decodeV2(rawJson: String): SettingsBackupParseResult {
        val v2Result = SettingsBackupV2Codec.decode(rawJson, maxBytes = MAX_BACKUP_FILE_BYTES)
        val envelope = when (v2Result) {
            is SettingsBackupV2ParseResult.Failure -> {
                val mappedError = when (v2Result.error) {
                    SettingsBackupV2Error.EMPTY_PAYLOAD,
                    SettingsBackupV2Error.PAYLOAD_TOO_LARGE,
                    SettingsBackupV2Error.MALFORMED_JSON,
                    SettingsBackupV2Error.INVALID_FORMAT_IDENTIFIER,
                    SettingsBackupV2Error.UNSAFE_PATH_COMPONENT,
                    -> SettingsBackupError.MALFORMED_JSON

                    SettingsBackupV2Error.UNSUPPORTED_SCHEMA_VERSION ->
                        SettingsBackupError.UNSUPPORTED_SCHEMA_VERSION

                    SettingsBackupV2Error.UNKNOWN_CATEGORY ->
                        SettingsBackupError.UNKNOWN_CATEGORY

                    SettingsBackupV2Error.FORBIDDEN_KEY ->
                        SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY

                    SettingsBackupV2Error.TYPE_MISMATCH ->
                        SettingsBackupError.TYPE_MISMATCH
                }
                return SettingsBackupParseResult.Failure(error = mappedError, detail = v2Result.detail)
            }

            is SettingsBackupV2ParseResult.Success -> v2Result.envelope
        }

        val isAndroidOrigin = envelope.sourcePlatform.isBlank() ||
            envelope.sourcePlatform.equals(SOURCE_PLATFORM_ANDROID, ignoreCase = true)
        val parsedCategories = LinkedHashMap<SettingsCategory, LinkedHashMap<String, TypedPrefValue>>()

        for ((catWireKey, rawEntries) in envelope.portablePreferences) {
            val category = SettingsCategory.fromWireKey(catWireKey)
                ?: return SettingsBackupParseResult.Failure(
                    error = SettingsBackupError.UNKNOWN_CATEGORY,
                    detail = "Unknown settings category '$catWireKey'",
                )
            val entries = LinkedHashMap<String, TypedPrefValue>()
            for ((prefKey, v2Entry) in rawEntries) {
                if (SettingsBackupSecurityPolicy.isForbiddenKey(prefKey) || PrefsKeyRegistry.isExcludedKey(prefKey)) {
                    return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY,
                        detail = "Key '$prefKey' is forbidden from settings backup",
                    )
                }
                val resolved = PrefsKeyRegistry.resolve(prefKey)
                if (resolved == null) {
                    if (isAndroidOrigin) {
                        return SettingsBackupParseResult.Failure(
                            error = SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY,
                            detail = "Key '$prefKey' is unknown or forbidden from settings backup",
                        )
                    }
                    // Cross-platform v2 key not applicable to Android; skip safely.
                    continue
                }
                if (resolved.category != category) {
                    return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY,
                        detail = "Key '$prefKey' is not allowed in category '${category.wireKey}'",
                    )
                }
                val declaredType = PrefValueType.fromWireName(v2Entry.type)
                if (declaredType != resolved.valueType) {
                    return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.TYPE_MISMATCH,
                        detail = "Key '$prefKey' expects type '${resolved.valueType.wireName}'",
                    )
                }
                val typedValue = decodeTypedValue(v2Entry.value, resolved.valueType)
                    ?: return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.TYPE_MISMATCH,
                        detail = "Key '$prefKey' has an invalid ${resolved.valueType.wireName} value",
                    )
                if (prefKey == Prefs.KEY_BUG_UPLOAD_ENDPOINT) {
                    val rawEndpoint = (typedValue as TypedPrefValue.StringVal).value.trim()
                    if (rawEndpoint.isNotEmpty() &&
                        !ViewerDataHostBridge.isValidBugReportEndpoint(rawEndpoint, EndpointPolicy.PUBLIC_ONLY)
                    ) {
                        return SettingsBackupParseResult.Failure(
                            error = SettingsBackupError.TYPE_MISMATCH,
                            detail = "Key '$prefKey' must be empty or a valid public HTTPS endpoint URL",
                        )
                    }
                }
                entries[prefKey] = typedValue
            }
            parsedCategories[category] = entries
        }

        // Hydrate structured v2 customGrids and loginProfiles into Android's GRIDS_NAVIGATION bucket
        // when importing cross-platform backups (e.g., exported from Apple or web clients).
        if (envelope.customGrids.isNotEmpty() || envelope.loginProfiles.isNotEmpty()) {
            val gridsBucket = parsedCategories.getOrPut(SettingsCategory.GRIDS_NAVIGATION) { LinkedHashMap() }
            if (KEY_CUSTOM_GRIDS !in gridsBucket && envelope.customGrids.isNotEmpty()) {
                val mappedGrids = envelope.customGrids.mapNotNull { item ->
                    val key = item.key.trim()
                    val label = item.label.trim()
                    val loginUrl = item.loginUrl.trim()
                    if (key.isEmpty() || label.isEmpty() || loginUrl.isEmpty()) {
                        null
                    } else {
                        val loginHost = runCatching { URI(loginUrl).host }.getOrNull()
                            ?: if ("://" !in loginUrl) {
                                runCatching { URI("https://$loginUrl") }.getOrNull()?.takeIf { it.userInfo == null }?.host
                            } else {
                                null
                            }
                        val isTrustedHost = EndpointPolicy.isTrustedGridHost(loginHost)
                        val allowCleartext = if (isTrustedHost) false else item.allowInsecureHttp
                        val allowInsecureTls = if (isTrustedHost) false else item.allowInsecureTls
                        Grid(
                            key = key,
                            label = label,
                            loginUrl = loginUrl,
                            buyCurrencyUrl = item.buyCurrencyUrl.orEmpty(),
                            helperUri = app.linkpoint.core.login.LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(
                                item.economyUrl.orEmpty(),
                                allowCleartext = allowCleartext,
                            ),
                            registerUrl = item.registerUrl.orEmpty(),
                            passwordUrl = item.passwordUrl.orEmpty(),
                            helpUrl = item.helpUrl.orEmpty(),
                            allowCleartextCaps = allowCleartext,
                            allowInsecureTls = allowInsecureTls,
                        )
                    }
                }
                if (mappedGrids.isNotEmpty()) {
                    gridsBucket[KEY_CUSTOM_GRIDS] = TypedPrefValue.StringVal(Grid.encodeCustomList(mappedGrids))
                }
            }
            if (KEY_SAVED_ACCOUNT_PROFILES !in gridsBucket && envelope.loginProfiles.isNotEmpty()) {
                val mappedProfiles = envelope.loginProfiles.mapNotNull { item ->
                    val gridKey = item.gridKey.trim()
                    val name = item.name.trim()
                    if (gridKey.isEmpty() || name.isEmpty()) {
                        null
                    } else {
                        SavedAccountProfile(
                            gridKey = gridKey,
                            gridLabel = item.customGridLabel.trim().ifBlank { gridKey },
                            residentName = name,
                            startLocation = item.start.trim().ifBlank { "last" },
                            lastLoginMs = item.lastLoginMs,
                        )
                    }
                }
                if (mappedProfiles.isNotEmpty()) {
                    gridsBucket[KEY_SAVED_ACCOUNT_PROFILES] = TypedPrefValue.StringVal(SavedAccountCodec.encode(mappedProfiles))
                }
            }
        }

        return SettingsBackupParseResult.Success(
            SettingsBackupDocument(
                schemaVersion = envelope.schemaVersion,
                exportedAtUtc = envelope.exportedAtUtc,
                appVersion = envelope.appVersion,
                categories = parsedCategories,
            ),
        )
    }

    private fun decodeLegacyV1(root: JsonObject, schemaVersion: Int): SettingsBackupParseResult {
        val exportedAtUtc = (root[FIELD_EXPORTED_AT_UTC] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.trim()
            ?: ""
        val appVersion = (root[FIELD_APP_VERSION] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.trim()
            ?: ""

        val categoriesObj = root[FIELD_CATEGORIES] as? JsonObject
            ?: return SettingsBackupParseResult.Failure(
                error = SettingsBackupError.MISSING_CATEGORIES,
                detail = "Backup JSON is missing the 'categories' object",
            )

        val parsedCategories = LinkedHashMap<SettingsCategory, Map<String, TypedPrefValue>>()
        for ((catKey, catElem) in categoriesObj) {
            val category = SettingsCategory.fromWireKey(catKey)
                ?: return SettingsBackupParseResult.Failure(
                    error = SettingsBackupError.UNKNOWN_CATEGORY,
                    detail = "Unknown settings category '$catKey'",
                )
            val catObj = catElem as? JsonObject
                ?: return SettingsBackupParseResult.Failure(
                    error = SettingsBackupError.MALFORMED_JSON,
                    detail = "Category '$catKey' must be a JSON object",
                )

            val entries = LinkedHashMap<String, TypedPrefValue>()
            for ((prefKey, entryElem) in catObj) {
                val resolved = PrefsKeyRegistry.resolve(prefKey)
                    ?: return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY,
                        detail = "Key '$prefKey' is unknown or forbidden from settings backup",
                    )
                if (resolved.category != category) {
                    return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY,
                        detail = "Key '$prefKey' is not allowed in category '${category.wireKey}'",
                    )
                }
                val entryObj = entryElem as? JsonObject
                    ?: return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.TYPE_MISMATCH,
                        detail = "Entry '$prefKey' must be a typed {type, value} object",
                    )
                val declaredTypeRaw = (entryObj[FIELD_TYPE] as? JsonPrimitive)
                    ?.takeIf { it !is JsonNull }
                    ?.content
                    ?: ""
                val declaredType = PrefValueType.fromWireName(declaredTypeRaw)
                if (declaredType != resolved.valueType) {
                    return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.TYPE_MISMATCH,
                        detail = "Key '$prefKey' expects type '${resolved.valueType.wireName}'",
                    )
                }
                val valueElem = entryObj[FIELD_VALUE]
                if (valueElem == null || valueElem is JsonNull) {
                    return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.TYPE_MISMATCH,
                        detail = "Key '$prefKey' is missing a non-null value",
                    )
                }
                val typedValue = decodeTypedValue(valueElem, resolved.valueType)
                    ?: return SettingsBackupParseResult.Failure(
                        error = SettingsBackupError.TYPE_MISMATCH,
                        detail = "Key '$prefKey' has an invalid ${resolved.valueType.wireName} value",
                    )
                if (prefKey == Prefs.KEY_BUG_UPLOAD_ENDPOINT) {
                    val rawEndpoint = (typedValue as TypedPrefValue.StringVal).value.trim()
                    if (rawEndpoint.isNotEmpty() &&
                        !ViewerDataHostBridge.isValidBugReportEndpoint(rawEndpoint, EndpointPolicy.PUBLIC_ONLY)
                    ) {
                        return SettingsBackupParseResult.Failure(
                            error = SettingsBackupError.TYPE_MISMATCH,
                            detail = "Key '$prefKey' must be empty or a valid public HTTPS endpoint URL",
                        )
                    }
                }
                entries[prefKey] = typedValue
            }
            parsedCategories[category] = entries
        }

        return SettingsBackupParseResult.Success(
            SettingsBackupDocument(
                schemaVersion = schemaVersion,
                exportedAtUtc = exportedAtUtc,
                appVersion = appVersion,
                categories = parsedCategories,
            ),
        )
    }

    private fun toV2TypedValue(key: String, typed: TypedPrefValue): SettingsBackupTypedValue = when (typed) {
        is TypedPrefValue.StringVal -> SettingsBackupTypedValue.string(typed.value)

        is TypedPrefValue.BooleanVal -> SettingsBackupTypedValue.boolean(typed.value)

        is TypedPrefValue.IntVal -> SettingsBackupTypedValue.int(typed.value)

        is TypedPrefValue.LongVal -> SettingsBackupTypedValue.long(typed.value)

        is TypedPrefValue.FloatVal -> {
            require(typed.value.isFinite()) { "Key '$key' has non-finite float value" }
            SettingsBackupTypedValue.float(typed.value)
        }
    }

    private fun decodeTypedValue(raw: JsonElement, expectedType: PrefValueType): TypedPrefValue? = when (expectedType) {
        PrefValueType.STRING -> (raw as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.let { TypedPrefValue.StringVal(it.content) }

        PrefValueType.BOOLEAN -> parseStrictBoolean(raw)?.let { TypedPrefValue.BooleanVal(it) }

        PrefValueType.INT -> parseStrictInt(raw)?.let { TypedPrefValue.IntVal(it) }

        PrefValueType.LONG -> parseStrictLong(raw)?.let { TypedPrefValue.LongVal(it) }

        PrefValueType.FLOAT -> parseFiniteFloat(raw)?.let { TypedPrefValue.FloatVal(it) }
    }

    private fun parseStrictBoolean(raw: JsonElement?): Boolean? {
        val primitive = raw as? JsonPrimitive ?: return null
        if (primitive.isString || primitive is JsonNull) return null
        return when (primitive.content) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun parseStrictInt(raw: JsonElement?): Int? {
        val primitive = raw as? JsonPrimitive ?: return null
        if (primitive.isString || primitive is JsonNull) return null
        val longVal = primitive.content.toLongOrNull() ?: return null
        return if (longVal in Int.MIN_VALUE..Int.MAX_VALUE) longVal.toInt() else null
    }

    private fun parseStrictLong(raw: JsonElement?): Long? {
        val primitive = raw as? JsonPrimitive ?: return null
        if (primitive.isString || primitive is JsonNull) return null
        return primitive.content.toLongOrNull()
    }

    private fun parseFiniteFloat(raw: JsonElement?): Float? {
        val primitive = raw as? JsonPrimitive ?: return null
        if (primitive.isString || primitive is JsonNull) return null
        if (primitive.content == "true" || primitive.content == "false") return null
        val number = primitive.doubleOrNull ?: return null
        val f = number.toFloat()
        return if (f.isFinite()) f else null
    }
}
