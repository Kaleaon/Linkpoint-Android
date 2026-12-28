package app.linkpoint.viewer.ui

enum class EmptyFolderVisibility(val prefValue: String) {
    HIDE_EMPTY("hide_empty"),
    SHOW_EMPTY_SYSTEM("show_empty_system"),
    ALWAYS_SHOW("always_show"),
    ;

    companion object {
        val DEFAULT: EmptyFolderVisibility = SHOW_EMPTY_SYSTEM

        fun fromPrefValue(raw: String?): EmptyFolderVisibility = entries.firstOrNull {
            it.prefValue == raw || it.name.equals(raw, ignoreCase = true)
        } ?: DEFAULT
    }
}

enum class InventoryDateDirection {
    NEWER_THAN,
    OLDER_THAN,
}

enum class InventoryLinkFilter {
    SHOW_LINKS,
    HIDE_LINKS,
    ONLY_LINKS,
    ;

    fun matches(isLink: Boolean): Boolean = when (this) {
        SHOW_LINKS -> true
        HIDE_LINKS -> !isLink
        ONLY_LINKS -> isLink
    }

    companion object {
        fun defaultFor(tab: InventoryTab): InventoryLinkFilter = when (tab) {
            InventoryTab.RECENT -> HIDE_LINKS
            else -> SHOW_LINKS
        }
    }
}

data class InventoryDateFilter(
    val sinceLogoff: Boolean = false,
    val direction: InventoryDateDirection = InventoryDateDirection.NEWER_THAN,
    val hoursAgo: Int = 0,
    val daysAgo: Int = 0,
) {
    val sanitizedHoursAgo: Int
        get() = hoursAgo.coerceAtLeast(0)

    val sanitizedDaysAgo: Int
        get() = daysAgo.coerceAtLeast(0)

    val totalAgeSeconds: Long
        get() = sanitizedHoursAgo.toLong() * 3_600L + sanitizedDaysAgo.toLong() * 86_400L

    val isActive: Boolean
        get() = sinceLogoff || sanitizedHoursAgo > 0 || sanitizedDaysAgo > 0

    fun matches(
        creationDateSec: Int,
        nowEpochSec: Long,
        lastLogoffEpochSec: Long?,
        loginEpochSec: Long?,
    ): Boolean {
        if (!isActive) return true
        if (sinceLogoff) {
            val anchor = (lastLogoffEpochSec ?: loginEpochSec ?: 0L).coerceAtLeast(0L)
            return creationDateSec.toLong() >= anchor
        }
        val cutoff = (nowEpochSec - totalAgeSeconds).coerceAtLeast(0L)
        return when (direction) {
            InventoryDateDirection.NEWER_THAN -> creationDateSec.toLong() >= cutoff
            InventoryDateDirection.OLDER_THAN -> creationDateSec.toLong() <= cutoff
        }
    }

    companion object {
        const val MAX_AGE_UNITS = 99_999

        fun parseAgeInput(raw: String): Int = raw.trim().toLongOrNull()?.coerceIn(0L, MAX_AGE_UNITS.toLong())?.toInt() ?: 0
    }
}
