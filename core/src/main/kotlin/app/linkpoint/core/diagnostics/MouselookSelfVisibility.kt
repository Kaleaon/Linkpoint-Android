package app.linkpoint.core.diagnostics

/** Controls which parts of the self avatar and self attachments remain visible in Mouselook. */
enum class MouselookSelfVisibility(val storageKey: String) {
    /** Hide the self avatar and all self body attachments in Mouselook. */
    HIDE_ALL("hide_all"),

    /** Hide the classic head/eyes and the 14 head-region attachment slots while keeping body and held attachments visible. */
    HIDE_HEAD_ONLY("hide_head_only"),

    /** Render the entire self avatar and all self body attachments in Mouselook. */
    SHOW_ALL("show_all"),
    ;

    companion object {
        fun fromKey(key: String?): MouselookSelfVisibility = entries.firstOrNull {
            it.storageKey.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true)
        } ?: HIDE_ALL
    }
}
