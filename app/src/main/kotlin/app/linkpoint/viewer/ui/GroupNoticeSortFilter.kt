package app.linkpoint.viewer.ui

import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

enum class GroupNoticeSortMode {
    DATE_DESC,
    DATE_ASC,
    SUBJECT_ASC,
    SENDER_ASC,
}

/**
 * Pure filtering, sorting, and timestamp-formatting helper for archived group notices
 * displayed in `GroupDetailTab.NOTICES`.
 */
object GroupNoticeSortFilter {

    private val shortDateTimeFmt: DateTimeFormatter =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

    fun filterAndSort(
        notices: List<GroupNoticeSummary>,
        query: String = "",
        attachmentsOnly: Boolean = false,
        sortMode: GroupNoticeSortMode = GroupNoticeSortMode.DATE_DESC,
        locale: Locale = Locale.getDefault(),
    ): List<GroupNoticeSummary> {
        val normalizedQuery = query.trim()
        val filtered = notices.filter { notice ->
            val matchesAttachment = !attachmentsOnly || notice.hasAttachment
            val matchesQuery = normalizedQuery.isEmpty() ||
                notice.subject.contains(normalizedQuery, ignoreCase = true) ||
                notice.fromName.contains(normalizedQuery, ignoreCase = true)
            matchesAttachment && matchesQuery
        }
        if (filtered.size <= 1) return filtered

        val textComparator = LocaleFormatters.stringComparator(locale = locale)
        val comparator = Comparator<GroupNoticeSummary> { a, b ->
            val primary = when (sortMode) {
                GroupNoticeSortMode.DATE_DESC -> b.timestamp.compareTo(a.timestamp)
                GroupNoticeSortMode.DATE_ASC -> a.timestamp.compareTo(b.timestamp)
                GroupNoticeSortMode.SUBJECT_ASC -> textComparator.compare(a.subject, b.subject)
                GroupNoticeSortMode.SENDER_ASC -> textComparator.compare(a.fromName, b.fromName)
            }
            if (primary != 0) return@Comparator primary

            val tsTie = b.timestamp.compareTo(a.timestamp)
            if (tsTie != 0) return@Comparator tsTie

            val subjectTie = textComparator.compare(a.subject, b.subject)
            if (subjectTie != 0) return@Comparator subjectTie

            val senderTie = textComparator.compare(a.fromName, b.fromName)
            if (senderTie != 0) return@Comparator senderTie

            a.noticeId.toString().compareTo(b.noticeId.toString())
        }

        return filtered.sortedWith(comparator)
    }

    /**
     * Formats Unix epoch seconds for display on an archived notice row, returning `null`
     * when [timestampSec] is non-positive so missing timestamps never render 1970 dates.
     */
    fun formatTimestamp(
        timestampSec: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String? {
        if (timestampSec <= 0L) return null
        return Instant.ofEpochSecond(timestampSec)
            .atZone(zoneId)
            .format(shortDateTimeFmt.withLocale(locale))
    }
}
