package app.linkpoint.viewer

import androidx.annotation.StringRes

/** One sub-view entry inside a screen's CSUB sub-view list. */
data class SubViewEntry(
    val id: String,
    val label: String = "",
    val shortLabel: String = label,
    val code: String = "",
    @param:StringRes @get:StringRes val labelRes: Int? = null,
    @param:StringRes @get:StringRes val shortLabelRes: Int? = labelRes,
)
