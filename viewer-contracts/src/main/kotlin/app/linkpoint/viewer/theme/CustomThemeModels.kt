package app.linkpoint.viewer.theme

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt

/**
 * Editable custom theme token definition matching upstream `EDITABLE_THEME_TOKENS`
 * in `linkpoint-design/docs/react/src/theme/customTheme.js`.
 */
data class EditableThemeToken(
    val key: String,
    @param:StringRes val labelRes: Int,
    val optional: Boolean = false,
)

/**
 * Audited foreground/background pair matching upstream `CUSTOM_THEME_CONTRAST_PAIRS`.
 */
data class ThemeContrastPair(
    @param:StringRes val labelRes: Int,
    val foregroundKey: String,
    val backgroundKey: String,
)

/**
 * Live contrast warning emitted when a raw token pair falls below WCAG AA (4.5:1).
 */
data class ThemeContrastWarning(
    @param:StringRes val labelRes: Int,
    val foregroundKey: String,
    val backgroundKey: String,
    val ratio: Double,
)

/**
 * Version 1 custom theme payload compatible with upstream `linkpoint-design`.
 */
data class CustomTheme(
    val version: Int = CustomThemeJsonCodec.SCHEMA_VERSION,
    val active: Boolean = true,
    val name: String = CustomThemeJsonCodec.DEFAULT_THEME_NAME,
    val colors: Map<String, String> = emptyMap(),
)

/**
 * Structured validation failure returned by [CustomThemeJsonCodec.validateThemeJson].
 * Formatted into localized user-facing text by Compose UI via `stringResource`.
 */
sealed interface ThemeValidationError {
    data object EmptyInput : ThemeValidationError
    data class FileTooLarge(val sizeKb: Int, val maxKb: Int) : ThemeValidationError
    data class InvalidJsonSyntax(val detail: String?) : ThemeValidationError
    data class NonObjectRoot(val actualType: String) : ThemeValidationError
    data class UnsupportedVersion(
        val version: String,
        val supportedVersion: Int = CustomThemeJsonCodec.SCHEMA_VERSION,
    ) : ThemeValidationError
    data object MissingColorsObject : ThemeValidationError
    data class MissingRequiredToken(
        val tokenKey: String,
        @param:StringRes val labelRes: Int,
    ) : ThemeValidationError
    data class NonStringToken(val tokenKey: String, val actualType: String) : ThemeValidationError
    data class InvalidHexColor(val tokenKey: String, val rawValue: String) : ThemeValidationError
}

/**
 * Diagnostic result returned by [CustomThemeJsonCodec.validateThemeJson].
 */
data class ThemeValidationResult(
    val valid: Boolean,
    val errors: List<ThemeValidationError>,
    val theme: CustomTheme?,
)

object CustomThemeJsonCodec {
    const val SCHEMA_VERSION: Int = 1
    const val MAX_THEME_FILE_SIZE: Int = 500 * 1024 // 500 KB
    const val MAX_THEME_NAME_LENGTH: Int = 48
    const val DEFAULT_THEME_NAME: String = "My Linkpoint theme"
    const val SHARE_LINK_PREFIX: String = "https://linkpoint.app/?theme="

    private val HEX_REGEX = Regex("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$")
    private val HEX_SHORT_REGEX = Regex("^#[0-9a-fA-F]{3}$")

    val OPTIONAL_THEME_TOKENS: Set<String> = setOf(
        "onerr",
        "onok",
        "onwarn",
        "muted",
    )

    val EDITABLE_THEME_TOKENS: List<EditableThemeToken> = listOf(
        EditableThemeToken("pri", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_PRI)),
        EditableThemeToken("sec", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_SEC)),
        EditableThemeToken("sec2", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_SEC2)),
        EditableThemeToken("bg", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_BG)),
        EditableThemeToken("surf", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_SURF)),
        EditableThemeToken("surf2", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_SURF2)),
        EditableThemeToken("ink", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_INK)),
        EditableThemeToken("ink2", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_INK2)),
        EditableThemeToken("ok", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_OK)),
        EditableThemeToken("warn", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_WARN)),
        EditableThemeToken("err", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_ERR)),
        EditableThemeToken("onerr", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_ONERR), optional = true),
        EditableThemeToken("onok", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_ONOK), optional = true),
        EditableThemeToken("onwarn", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_ONWARN), optional = true),
        EditableThemeToken("muted", ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_TOKEN_MUTED), optional = true),
    )

    /** Normalizes a 3-digit or 6-digit hex color (`#RGB` -> `#RRGGBB`, uppercase). */
    fun normalizeHexColor(hex: String): String {
        val trimmed = hex.trim()
        if (HEX_SHORT_REGEX.matches(trimmed)) {
            val r = trimmed[1]
            val g = trimmed[2]
            val b = trimmed[3]
            return "#$r$r$g$g$b$b".uppercase(Locale.US)
        }
        return trimmed.uppercase(Locale.US)
    }

    /** Returns true when [hex] is a valid `#RGB` or `#RRGGBB` color string. */
    fun isValidHexColor(hex: String): Boolean = HEX_REGEX.matches(hex.trim())

    /** Parses a `#RGB` or `#RRGGBB` string into an opaque ARGB [Long] (`0xFFRRGGBB`), or null if invalid. */
    fun parseHexToArgbLong(hex: String): Long? {
        if (!isValidHexColor(hex)) return null
        val normalized = normalizeHexColor(hex)
        val rgb = normalized.substring(1).toLongOrNull(16) ?: return null
        return 0xFF000000L or rgb
    }

    /** Formats an opaque ARGB [Long] (`0xFFRRGGBB`) as uppercase `#RRGGBB`. */
    fun argbLongToHex(argb: Long): String {
        val rgb = argb and 0xFFFFFFL
        return String.format(Locale.US, "#%06X", rgb)
    }

    /**
     * Trims and caps a custom theme name to [MAX_THEME_NAME_LENGTH] characters,
     * falling back to [localizedDefaultName] when blank. The English
     * [DEFAULT_THEME_NAME] default keeps JVM tests and previews stable; the
     * host passes the localized theme-studio placeholder so a blank name is
     * saved and displayed in the user's language.
     */
    fun normalizeThemeName(
        raw: String?,
        localizedDefaultName: String = DEFAULT_THEME_NAME,
    ): String {
        val fallback = localizedDefaultName.trim()
            .take(MAX_THEME_NAME_LENGTH)
            .ifEmpty { DEFAULT_THEME_NAME }
        return raw
            ?.trim()
            ?.take(MAX_THEME_NAME_LENGTH)
            ?.ifEmpty { fallback }
            ?: fallback
    }

    private val themeCompactJson = Json {
        encodeDefaults = true
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val themePrettyJson = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
    }

    @Serializable
    private data class CustomThemeDto(
        val version: Int,
        val active: Boolean,
        val name: String,
        val colors: Map<String, String>,
    )

    private fun rootTypeName(element: JsonElement): String = when (element) {
        is JsonNull -> "null"

        is JsonArray -> "Array"

        is JsonObject -> "JSONObject"

        is JsonPrimitive -> when {
            element.isString -> "String"
            element.content == "true" || element.content == "false" -> "Boolean"
            element.content.toIntOrNull() != null -> "Int"
            element.content.toLongOrNull() != null -> "Long"
            element.content.toDoubleOrNull() != null -> "Double"
            else -> "unknown"
        }
    }

    private fun tokenTypeName(element: JsonElement?): String = when (element) {
        null, is JsonNull -> "null"

        is JsonArray -> "JSONArray"

        is JsonObject -> "JSONObject"

        is JsonPrimitive -> when {
            element.isString -> "String"
            element.content == "true" || element.content == "false" -> "Boolean"
            element.content.toIntOrNull() != null -> "Integer"
            element.content.toLongOrNull() != null -> "Long"
            element.content.toDoubleOrNull() != null -> "Double"
            else -> "Object"
        }
    }

    /**
     * Validates a version 1 theme JSON payload matching upstream `validateThemeJson`.
     */
    fun validateThemeJson(
        jsonInput: String?,
        maxBytes: Int = MAX_THEME_FILE_SIZE,
        localizedDefaultName: String = DEFAULT_THEME_NAME,
    ): ThemeValidationResult {
        if (jsonInput.isNullOrEmpty()) {
            return ThemeValidationResult(
                valid = false,
                errors = listOf(ThemeValidationError.EmptyInput),
                theme = null,
            )
        }

        val byteLength = maxOf(jsonInput.length, jsonInput.toByteArray(Charsets.UTF_8).size)
        if (byteLength > maxBytes) {
            val sizeKb = (byteLength / 1024.0).roundToInt()
            val maxKb = (maxBytes / 1024.0).roundToInt()
            return ThemeValidationResult(
                valid = false,
                errors = listOf(ThemeValidationError.FileTooLarge(sizeKb = sizeKb, maxKb = maxKb)),
                theme = null,
            )
        }

        val parsedElem: JsonElement = try {
            themeCompactJson.parseToJsonElement(jsonInput)
        } catch (err: SerializationException) {
            return ThemeValidationResult(
                valid = false,
                errors = listOf(ThemeValidationError.InvalidJsonSyntax(detail = err.message)),
                theme = null,
            )
        } catch (err: IllegalArgumentException) {
            return ThemeValidationResult(
                valid = false,
                errors = listOf(ThemeValidationError.InvalidJsonSyntax(detail = err.message)),
                theme = null,
            )
        }

        if (parsedElem !is JsonObject) {
            return ThemeValidationResult(
                valid = false,
                errors = listOf(ThemeValidationError.NonObjectRoot(actualType = rootTypeName(parsedElem))),
                theme = null,
            )
        }

        val errors = mutableListOf<ThemeValidationError>()

        if ("version" in parsedElem) {
            val versionVal = parsedElem["version"]
            val isVersionOne = versionVal is JsonPrimitive &&
                !versionVal.isString &&
                versionVal !is JsonNull &&
                versionVal.doubleOrNull == SCHEMA_VERSION.toDouble()
            if (!isVersionOne) {
                val versionText = when (versionVal) {
                    null, is JsonNull -> "null"
                    is JsonPrimitive -> versionVal.content
                    else -> versionVal.toString()
                }
                errors += ThemeValidationError.UnsupportedVersion(
                    version = versionText,
                    supportedVersion = SCHEMA_VERSION,
                )
            }
        }

        val colorsVal = parsedElem["colors"]
        if (colorsVal !is JsonObject) {
            errors += ThemeValidationError.MissingColorsObject
        } else {
            for (token in EDITABLE_THEME_TOKENS) {
                val rawVal = colorsVal[token.key]
                val present = rawVal != null && rawVal !is JsonNull
                if (!present) {
                    if (!token.optional) {
                        errors += ThemeValidationError.MissingRequiredToken(
                            tokenKey = token.key,
                            labelRes = token.labelRes,
                        )
                    }
                } else if (rawVal !is JsonPrimitive || !rawVal.isString) {
                    errors += ThemeValidationError.NonStringToken(
                        tokenKey = token.key,
                        actualType = tokenTypeName(rawVal),
                    )
                } else if (!HEX_REGEX.matches(rawVal.content.trim())) {
                    errors += ThemeValidationError.InvalidHexColor(
                        tokenKey = token.key,
                        rawValue = rawVal.content,
                    )
                }
            }
        }

        if (errors.isNotEmpty()) {
            return ThemeValidationResult(
                valid = false,
                errors = errors,
                theme = null,
            )
        }

        val colorsObj = colorsVal as JsonObject
        val normalizedColors = LinkedHashMap<String, String>(EDITABLE_THEME_TOKENS.size)
        for (token in EDITABLE_THEME_TOKENS) {
            val rawVal = colorsObj[token.key]
            if (rawVal is JsonPrimitive && rawVal.isString) {
                normalizedColors[token.key] = normalizeHexColor(rawVal.content)
            }
        }

        val nameElem = parsedElem["name"]
        val rawName = when {
            nameElem == null || nameElem is JsonNull -> null
            nameElem is JsonPrimitive -> nameElem.content
            else -> nameElem.toString()
        }
        val themeName = normalizeThemeName(rawName, localizedDefaultName)

        return ThemeValidationResult(
            valid = true,
            errors = emptyList(),
            theme = CustomTheme(
                version = SCHEMA_VERSION,
                active = true,
                name = themeName,
                colors = normalizedColors,
            ),
        )
    }

    /** Serializes [theme] into version 1 JSON compatible with upstream `validateThemeJson`. */
    fun toJsonString(
        theme: CustomTheme,
        pretty: Boolean = true,
        localizedDefaultName: String = DEFAULT_THEME_NAME,
    ): String {
        val colorsMap = LinkedHashMap<String, String>(EDITABLE_THEME_TOKENS.size)
        for (token in EDITABLE_THEME_TOKENS) {
            val hex = theme.colors[token.key] ?: continue
            if (isValidHexColor(hex)) {
                colorsMap[token.key] = normalizeHexColor(hex)
            }
        }
        val dto = CustomThemeDto(
            version = SCHEMA_VERSION,
            active = theme.active,
            name = normalizeThemeName(theme.name, localizedDefaultName),
            colors = colorsMap,
        )
        return (if (pretty) themePrettyJson else themeCompactJson).encodeToString(CustomThemeDto.serializer(), dto)
    }

    /** Safely parses a persisted JSON string from [app.linkpoint.viewer.data.Prefs], returning null if absent or invalid. */
    fun parsePersistedOrNull(
        rawJson: String?,
        localizedDefaultName: String = DEFAULT_THEME_NAME,
    ): CustomTheme? {
        if (rawJson.isNullOrBlank()) return null
        val result = validateThemeJson(rawJson, localizedDefaultName = localizedDefaultName)
        return if (result.valid) result.theme else null
    }

    /** Encodes [theme] as an unpadded base64url string matching upstream `encodeSharedTheme`. */
    fun encodeSharedTheme(
        theme: CustomTheme,
        localizedDefaultName: String = DEFAULT_THEME_NAME,
    ): String {
        val compactJson = toJsonString(theme, pretty = false, localizedDefaultName = localizedDefaultName)
        return Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
            .encode(compactJson.toByteArray(Charsets.UTF_8))
    }

    /** Formats a shareable URL containing the base64url encoded theme payload. */
    fun encodeShareLink(theme: CustomTheme): String = "$SHARE_LINK_PREFIX${encodeSharedTheme(theme)}"

    /**
     * Decodes a raw base64url payload or a share link (`?theme=...` / `#theme=...`)
     * into a validated [CustomTheme], or returns null on any error.
     */
    fun decodeSharedTheme(value: String?): CustomTheme? {
        if (value.isNullOrBlank()) return null
        val trimmed = value.trim()
        val token = extractSharePayload(trimmed)
        if (token.isBlank()) return null
        return runCatching {
            val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(token)
            val json = bytes.toString(Charsets.UTF_8)
            val result = validateThemeJson(json)
            if (result.valid) result.theme else null
        }.getOrNull()
    }

    private fun extractSharePayload(input: String): String {
        val queryIndex = input.indexOf("theme=")
        if (queryIndex < 0) return input
        val after = input.substring(queryIndex + "theme=".length)
        return after.substringBefore('&').substringBefore('#').trim()
    }

    /** Produces a safe filename slug for SAF JSON export. */
    fun exportFileName(theme: CustomTheme): String {
        val slug = normalizeThemeName(theme.name)
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "linkpoint-theme" }
        return "$slug.linkpoint-theme.json"
    }
}
