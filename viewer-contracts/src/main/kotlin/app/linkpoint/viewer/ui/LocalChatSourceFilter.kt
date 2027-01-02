package app.linkpoint.viewer.ui

/** Transient source filter chips displayed above the nearby local chat transcript. */
enum class LocalChatSourceFilter(val wireKey: String) {
    ALL("all"),
    RESIDENTS("residents"),
    OBJECTS("objects"),
    ;

    companion object {
        fun fromWireKey(raw: String?): LocalChatSourceFilter = entries.firstOrNull {
            it.wireKey.equals(raw?.trim(), ignoreCase = true)
        } ?: ALL
    }
}
