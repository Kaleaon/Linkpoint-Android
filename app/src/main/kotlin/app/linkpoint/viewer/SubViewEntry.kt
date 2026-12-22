package app.linkpoint.viewer

/** One sub-view entry inside a screen's CSUB sub-view list. */
data class SubViewEntry(
    val id: String,
    val label: String,
    val shortLabel: String = label,
    val code: String = "",
)
