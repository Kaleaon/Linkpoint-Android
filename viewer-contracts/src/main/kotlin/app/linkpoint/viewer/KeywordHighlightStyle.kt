package app.linkpoint.viewer

/**
 * Themed highlight accent style for matched chat messages and inline keyword spans.
 * Resolved to Material 3 / Linkpoint palette tokens in the UI layer so all dark, light, and
 * custom palette families remain legible.
 */
enum class KeywordHighlightStyle(val key: String) {
    AMBER("amber"),
    PRIMARY("primary"),
    TERTIARY("tertiary"),
    ERROR("error"),
    ;

    companion object {
        fun fromKey(raw: String?): KeywordHighlightStyle = entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: AMBER
    }
}
