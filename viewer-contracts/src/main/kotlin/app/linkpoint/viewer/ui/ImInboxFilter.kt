package app.linkpoint.viewer.ui

/** Triage filter chips displayed in the IM inbox filter bar. */
enum class ImInboxFilter(val wireKey: String) {
    ALL("all"),
    UNREAD("unread"),
    PINNED("pinned"),
    SNOOZED("snoozed"),
    SAVED("saved"),
    ;

    companion object {
        fun fromWireKey(raw: String?): ImInboxFilter = entries.firstOrNull { it.wireKey.equals(raw?.trim(), ignoreCase = true) } ?: ALL
    }
}
