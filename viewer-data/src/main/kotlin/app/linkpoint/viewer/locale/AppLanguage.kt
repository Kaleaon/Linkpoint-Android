package app.linkpoint.viewer.locale

import app.linkpoint.core.util.LocaleCollation
import java.util.Locale

/**
 * Supported viewer UI language entry.
 *
 * [nativeName] is always written in the language's own script (autonym) so users can recover
 * from an unfamiliar active UI language without needing to translate menu labels.
 */
data class AppLanguage(
    val tag: String,
    val shortCode: String,
    val nativeName: String,
    val searchKeywords: List<String>,
    val isRtl: Boolean = false,
) {
    /**
     * Resolves the language name in [displayLocale] using [Locale.forLanguageTag], falling back
     * to [nativeName] if the runtime locale data lacks a localized entry for [tag].
     */
    fun localizedDisplayName(displayLocale: Locale = Locale.getDefault()): String {
        val locale = Locale.forLanguageTag(tag)
        val resolved = locale.getDisplayLanguage(displayLocale).trim()
        if (
            resolved.isEmpty() ||
            resolved.equals(tag, ignoreCase = true) ||
            resolved.equals(locale.language, ignoreCase = true)
        ) {
            return nativeName
        }
        return resolved.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(displayLocale) else ch.toString()
        }
    }

    /**
     * Returns the localized language name in [displayLocale] for use as a picker subtitle, or
     * `null` when it matches [nativeName] case-insensitively so rows do not repeat identical text.
     */
    fun localizedSubtitle(displayLocale: Locale = Locale.getDefault()): String? {
        val localized = localizedDisplayName(displayLocale)
        return localized.takeUnless { it.equals(nativeName, ignoreCase = true) }
    }
}

/**
 * Canonical catalog and pure JVM-testable lookup/filter helpers for Linkpoint's in-app
 * language selector (`LoginScreen` globe pill, `SettingsScreen` language panel, and
 * `LanguagePickerSheet`).
 */
object AppLanguages {
    const val SYSTEM_DEFAULT_TAG: String = ""

    val ALL: List<AppLanguage> = listOf(
        AppLanguage(
            tag = "en",
            shortCode = "EN",
            nativeName = "English",
            searchKeywords = listOf("English", "en"),
        ),
        AppLanguage(
            tag = "es",
            shortCode = "ES",
            nativeName = "Español",
            searchKeywords = listOf("Spanish", "Espanol", "Español", "es"),
        ),
        AppLanguage(
            tag = "fr",
            shortCode = "FR",
            nativeName = "Français",
            searchKeywords = listOf("French", "Francais", "Français", "fr"),
        ),
        AppLanguage(
            tag = "de",
            shortCode = "DE",
            nativeName = "Deutsch",
            searchKeywords = listOf("German", "Deutsch", "de"),
        ),
        AppLanguage(
            tag = "it",
            shortCode = "IT",
            nativeName = "Italiano",
            searchKeywords = listOf("Italian", "Italiano", "it"),
        ),
        AppLanguage(
            tag = "pt-BR",
            shortCode = "PT",
            nativeName = "Português",
            searchKeywords = listOf("Portuguese", "Portugues", "Português", "Brazilian Portuguese", "pt", "pt-BR"),
        ),
        AppLanguage(
            tag = "ru",
            shortCode = "RU",
            nativeName = "Русский",
            searchKeywords = listOf("Russian", "Russkiy", "Русский", "ru"),
        ),
        AppLanguage(
            tag = "ja",
            shortCode = "JA",
            nativeName = "日本語",
            searchKeywords = listOf("Japanese", "Nihongo", "日本語", "ja"),
        ),
        AppLanguage(
            tag = "ko",
            shortCode = "KO",
            nativeName = "한국어",
            searchKeywords = listOf("Korean", "Hangul", "한국어", "ko"),
        ),
        AppLanguage(
            tag = "zh-CN",
            shortCode = "ZH",
            nativeName = "简体中文",
            searchKeywords = listOf("Chinese", "Simplified Chinese", "简体中文", "中文", "zh", "zh-Hans", "zh-CN"),
        ),
        AppLanguage(
            tag = "ar",
            shortCode = "AR",
            nativeName = "العربية",
            searchKeywords = listOf("Arabic", "العربية", "ar"),
            isRtl = true,
        ),
    )

    val DEFAULT: AppLanguage = ALL.first()

    /**
     * Normalizes a raw BCP-47 tag into either [SYSTEM_DEFAULT_TAG] (empty) or one of the
     * canonical tags in [ALL]. Regional variants (for example `es-MX`, `pt-BR`, `zh-CN`)
     * resolve to their matching supported entry.
     */
    fun normalizeTag(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return SYSTEM_DEFAULT_TAG
        return byTag(trimmed)?.tag ?: SYSTEM_DEFAULT_TAG
    }

    /** Looks up a supported [AppLanguage] by exact or primary-language BCP-47 match. */
    fun byTag(raw: String?): AppLanguage? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val normalized = trimmed.replace('_', '-')
        ALL.firstOrNull { it.tag.equals(normalized, ignoreCase = true) }?.let { return it }
        val primary = normalized.substringBefore('-').lowercase(Locale.ROOT)
        return ALL.firstOrNull { it.tag.substringBefore('-').equals(primary, ignoreCase = true) }
    }

    /**
     * Resolves the active [AppLanguage] for display (falling back to [systemLocale] when
     * [selectedTag] is empty, and to [DEFAULT] when the system locale is not in [ALL]).
     */
    fun resolveActive(
        selectedTag: String,
        systemLocale: Locale = Locale.getDefault(),
    ): AppLanguage {
        byTag(selectedTag)?.let { return it }
        byTag(systemLocale.toLanguageTag())?.let { return it }
        byTag(systemLocale.language)?.let { return it }
        return DEFAULT
    }

    /**
     * Returns the short uppercase code shown inside the `LoginScreen` top-bar globe pill
     * (e.g., `EN`, `ES`, `JA`, `AR`).
     */
    fun pillCode(
        selectedTag: String,
        systemLocale: Locale = Locale.getDefault(),
    ): String = resolveActive(selectedTag, systemLocale).shortCode

    /**
     * Maps the active viewer language selection (or [systemLocale] when [selectedTag] is empty)
     * to the standard lowercase two-letter language code expected by Second Life's
     * `UpdateAgentLanguage` capability (for example `pt-BR` -> `pt`, `zh-CN` -> `zh`).
     */
    fun toSecondLifeLanguageCode(
        selectedTag: String,
        systemLocale: Locale = Locale.getDefault(),
    ): String = resolveActive(selectedTag, systemLocale)
        .tag
        .substringBefore('-')
        .lowercase(Locale.ROOT)

    /**
     * Returns the native-script name of the system default locale (e.g. `English`, `Español`).
     * Falls back to `systemLocale.getDisplayLanguage(systemLocale)` if the device is set to a
     * locale outside [ALL].
     */
    fun systemDefaultNativeName(systemLocale: Locale = Locale.getDefault()): String {
        byTag(systemLocale.toLanguageTag())?.let { return it.nativeName }
        byTag(systemLocale.language)?.let { return it.nativeName }
        val display = systemLocale.getDisplayLanguage(systemLocale).trim()
        return display.ifEmpty { DEFAULT.nativeName }
    }

    /** Returns `true` when the active language tag (or system default) is Right-to-Left. */
    fun isRtl(
        selectedTag: String,
        systemLocale: Locale = Locale.getDefault(),
    ): Boolean {
        val explicit = byTag(selectedTag)
        if (explicit != null) return explicit.isRtl
        byTag(systemLocale.toLanguageTag())?.let { return it.isRtl }
        val primary = systemLocale.language.lowercase(Locale.ROOT)
        return primary in RTL_LANGUAGE_CODES
    }

    /** Converts a non-empty BCP-47 tag into a [Locale]. */
    fun toLocale(tag: String): Locale = Locale.forLanguageTag(tag)

    /**
     * Filters and collates the picker rows for [query] in [displayLocale].
     *
     * Returns a pair of `(includeSystemDefault, matchingLanguages)` with `matchingLanguages`
     * sorted using [LocaleCollation.stringComparator] for [displayLocale] and [AppLanguage.tag]
     * as a deterministic tie-breaker.
     */
    fun filter(
        query: String,
        systemDefaultLabel: String,
        systemLocale: Locale = Locale.getDefault(),
        displayLocale: Locale = Locale.getDefault(),
    ): Pair<Boolean, List<AppLanguage>> {
        val q = query.trim()
        val collator = LocaleCollation.stringComparator(displayLocale)
        val comparator = Comparator<AppLanguage> { a, b ->
            val cmp = collator.compare(a.localizedDisplayName(displayLocale), b.localizedDisplayName(displayLocale))
            if (cmp != 0) cmp else a.tag.compareTo(b.tag)
        }
        if (q.isEmpty()) return true to ALL.sortedWith(comparator)
        val systemNative = systemDefaultNativeName(systemLocale)
        val systemMatch = systemDefaultLabel.contains(q, ignoreCase = true) ||
            systemNative.contains(q, ignoreCase = true) ||
            "system default".contains(q, ignoreCase = true)
        val normalizedQuery = q.lowercase(displayLocale)
        val matched = ALL.filter { lang ->
            lang.nativeName.contains(q, ignoreCase = true) ||
                lang.localizedDisplayName(displayLocale).lowercase(displayLocale).contains(normalizedQuery) ||
                lang.shortCode.contains(q, ignoreCase = true) ||
                lang.tag.contains(q, ignoreCase = true) ||
                lang.searchKeywords.any { it.contains(q, ignoreCase = true) }
        }.sortedWith(comparator)
        return systemMatch to matched
    }

    private val RTL_LANGUAGE_CODES = setOf("ar", "fa", "he", "iw", "ps", "ur", "yi")
}
