package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.data.CachedGroupNoticeEntry
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID

/**
 * Context-free display text model for UI state, coordinators, and pure-Kotlin logic.
 *
 * - [StringResource] resolves an Android `@StringRes` with optional positional format arguments
 *   (including nested [UiText] values).
 * - [PluralResource] resolves an Android `@PluralsRes` using CLDR quantity rules for the active
 *   locale with optional positional format arguments (including nested [UiText] values).
 * - [DynamicString] wraps server-supplied text, user-generated names, or exception details and
 *   must not be used for static English UI prose.
 */
sealed interface UiText {
    data class StringResource(
        @param:StringRes val resId: Int,
        val args: List<Any> = emptyList(),
    ) : UiText {
        constructor(@StringRes resId: Int, vararg args: Any) : this(resId, args.toList())
    }

    data class PluralResource(
        @param:PluralsRes val resId: Int,
        val quantity: Int,
        val args: List<Any> = emptyList(),
    ) : UiText {
        constructor(
            @PluralsRes resId: Int,
            quantity: Int,
            vararg args: Any,
        ) : this(resId, quantity, args.toList())
    }

    data class DynamicString(val value: String) : UiText

    @Composable
    fun asString(): String = when (this) {
        is DynamicString -> value

        is StringResource -> if (args.isEmpty()) {
            stringResource(resId)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString() else arg }
            stringResource(resId, *resolved.toTypedArray())
        }

        is PluralResource -> if (args.isEmpty()) {
            pluralStringResource(resId, quantity)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString() else arg }
            pluralStringResource(resId, quantity, *resolved.toTypedArray())
        }
    }

    fun asString(context: Context): String = when (this) {
        is DynamicString -> value

        is StringResource -> if (args.isEmpty()) {
            context.getString(resId)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString(context) else arg }
            context.getString(resId, *resolved.toTypedArray())
        }

        is PluralResource -> if (args.isEmpty()) {
            context.resources.getQuantityString(resId, quantity)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString(context) else arg }
            context.resources.getQuantityString(resId, quantity, *resolved.toTypedArray())
        }
    }
}

/**
 * Mirror c731: nearby-chat sender display under the existing RLVa
 * `@shownames` gate. Callers pass the same decision radar/people/
 * action-sheet already consume (`rlvaEnabled && !rlva.canShowNames()`
 * inverted to [canShowNames]); this policy never re-derives the gate
 * from raw restrictions.
 *
 * Pure display transform only: stored transcripts, ids, and message
 * bodies are never rewritten, so lifting the restriction restores
 * names on the next render with no data migration. Self and object
 * senders are exempt; every other resident collapses to the caller's
 * localized fallback while names are hidden.
 */
internal object NearbyChatNamePolicy {

    fun displaySender(
        name: String?,
        senderId: UUID?,
        selfId: UUID?,
        isObject: Boolean,
        canShowNames: Boolean,
        localizedFallback: String,
    ): String {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return localizedFallback
        if (senderId != null && senderId == selfId) return trimmed
        if (isObject) return trimmed
        return if (canShowNames) trimmed else localizedFallback
    }

    /**
     * Inline-link attribution: absent (null) while hidden for other
     * residents, so no fake fallback-named link is rendered. Self,
     * object, and shown senders keep their name; blank names are null.
     */
    fun inlineLinkSender(
        name: String?,
        senderId: UUID?,
        selfId: UUID?,
        isObject: Boolean,
        canShowNames: Boolean,
    ): String? {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (senderId != null && senderId == selfId) return trimmed
        if (isObject) return trimmed
        return if (canShowNames) trimmed else null
    }

    /** Mention completion is suppressed entirely while names are hidden. */
    fun <T> mentionCandidates(
        candidates: List<T>,
        canShowNames: Boolean,
    ): List<T> = if (canShowNames) candidates else emptyList()
}

enum class GroupNoticeSortMode {
    DATE_DESC,
    DATE_ASC,
    SUBJECT_ASC,
    SENDER_ASC,
}

/**
 * Unified cross-group notice digest item merging live [GroupNotice], archived [GroupNoticeSummary],
 * and cached [CachedGroupNoticeEntry] records by `noticeId`.
 */
data class GroupNoticeDigestItem(
    val noticeId: UUID,
    val groupId: UUID,
    val groupName: String,
    val subject: String,
    val fromName: String,
    val timestampMs: Long,
    val hasAttachment: Boolean,
    val attachmentAssetType: Int? = null,
    val attachmentName: String? = null,
    val attachmentState: NoticeAttachmentState = NoticeAttachmentState.AVAILABLE,
    val isRead: Boolean = false,
    val liveNotice: GroupNotice? = null,
    val fromCache: Boolean = false,
) {
    val attachmentTypeLabel: String?
        get() = if (hasAttachment) PendingOffer.assetTypeLabelFor(attachmentAssetType ?: -1) else null
}

/**
 * Pure filtering, sorting, merging, and timestamp-formatting helper for group notices
 * displayed in `GroupDetailTab.NOTICES` and the cross-group Notices digest sub-view.
 */
object GroupNoticeSortFilter {

    private val shortDateTimeFmt: DateTimeFormatter =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

    /**
     * Merge live [GroupNotice], archived [GroupNoticeSummary], and persisted
     * [CachedGroupNoticeEntry] records by `noticeId` into a single deduplicated list.
     *
     * Live notices supply full body/attachment metadata when present; local [readNoticeIds] and
     * [attachmentStates] markers overlay any `AVAILABLE` state so claimed/declined attachments
     * remain accurately marked across reconnects and on-demand body re-fetches.
     */
    fun mergeDigest(
        liveNotices: List<GroupNotice>,
        archivedByGroup: Map<UUID, List<GroupNoticeSummary>>,
        cachedNotices: List<CachedGroupNoticeEntry> = emptyList(),
        groupNames: Map<UUID, String> = emptyMap(),
        readNoticeIds: Set<UUID> = emptySet(),
        attachmentStates: Map<UUID, NoticeAttachmentState> = emptyMap(),
    ): List<GroupNoticeDigestItem> {
        val merged = LinkedHashMap<UUID, GroupNoticeDigestItem>()

        fun resolveGroupName(groupId: UUID, vararg fallbacks: String?): String {
            groupNames[groupId]?.takeIf { it.isNotBlank() && it != "—" }?.let { return it }
            for (fb in fallbacks) {
                if (!fb.isNullOrBlank() && fb != "—") return fb
            }
            return "—"
        }

        // 1. Seed with cached entries (available immediately after reconnect before network fetch completes).
        for (cached in cachedNotices) {
            val noticeId = runCatching { UUID.fromString(cached.noticeId) }.getOrNull() ?: continue
            val groupId = runCatching { UUID.fromString(cached.groupId) }.getOrNull() ?: continue
            val persistedState = attachmentStates[noticeId] ?: NoticeAttachmentState.AVAILABLE
            merged[noticeId] = GroupNoticeDigestItem(
                noticeId = noticeId,
                groupId = groupId,
                groupName = resolveGroupName(groupId, cached.groupName),
                subject = cached.subject,
                fromName = cached.fromName,
                timestampMs = cached.timestampMs,
                hasAttachment = cached.hasAttachment,
                attachmentAssetType = cached.attachmentAssetType,
                attachmentName = cached.attachmentName,
                attachmentState = persistedState,
                isRead = noticeId in readNoticeIds,
                liveNotice = null,
                fromCache = true,
            )
        }

        // 2. Overlay archived summaries fetched during the current session.
        for ((groupId, summaries) in archivedByGroup) {
            for (summary in summaries) {
                val prev = merged[summary.noticeId]
                val tsMs = if (summary.timestamp > 0L) summary.timestamp * 1000L else (prev?.timestampMs ?: 0L)
                val persistedState = attachmentStates[summary.noticeId]
                    ?: prev?.attachmentState
                    ?: NoticeAttachmentState.AVAILABLE
                merged[summary.noticeId] = GroupNoticeDigestItem(
                    noticeId = summary.noticeId,
                    groupId = summary.groupId,
                    groupName = resolveGroupName(summary.groupId, groupNames[groupId], prev?.groupName),
                    subject = summary.subject.ifBlank { prev?.subject.orEmpty() },
                    fromName = summary.fromName.ifBlank { prev?.fromName.orEmpty() },
                    timestampMs = tsMs,
                    hasAttachment = summary.hasAttachment || (prev?.hasAttachment == true),
                    attachmentAssetType = if (summary.hasAttachment) summary.assetType else prev?.attachmentAssetType,
                    attachmentName = prev?.attachmentName,
                    attachmentState = persistedState,
                    isRead = summary.noticeId in readNoticeIds,
                    liveNotice = prev?.liveNotice,
                    fromCache = false,
                )
            }
        }

        // 3. Overlay live notices (richest payload: body, attachment name, live state).
        for (live in liveNotices) {
            val prev = merged[live.id]
            val resolvedState = when {
                live.attachmentState != NoticeAttachmentState.AVAILABLE -> live.attachmentState
                attachmentStates[live.id] != null -> attachmentStates.getValue(live.id)
                prev != null && prev.attachmentState != NoticeAttachmentState.AVAILABLE -> prev.attachmentState
                else -> NoticeAttachmentState.AVAILABLE
            }
            val effectiveGroupName = resolveGroupName(live.groupId, live.groupName, prev?.groupName)
            val effectiveLive = if (live.attachmentState != resolvedState || live.groupName != effectiveGroupName) {
                live.copy(attachmentState = resolvedState, groupName = effectiveGroupName)
            } else {
                live
            }
            merged[live.id] = GroupNoticeDigestItem(
                noticeId = live.id,
                groupId = live.groupId,
                groupName = effectiveGroupName,
                subject = live.subject.ifBlank { prev?.subject.orEmpty() },
                fromName = live.senderName.ifBlank { prev?.fromName.orEmpty() },
                timestampMs = if (live.timestampMs > 0L) live.timestampMs else (prev?.timestampMs ?: 0L),
                hasAttachment = live.hasAttachment || (prev?.hasAttachment == true),
                attachmentAssetType = live.attachmentAssetType ?: prev?.attachmentAssetType,
                attachmentName = live.attachmentName ?: prev?.attachmentName,
                attachmentState = resolvedState,
                isRead = live.id in readNoticeIds,
                liveNotice = effectiveLive,
                fromCache = false,
            )
        }

        return merged.values.sortedWith(
            compareByDescending<GroupNoticeDigestItem> { it.timestampMs }
                .thenBy { it.noticeId.toString() },
        )
    }

    fun filterAndSortDigest(
        items: List<GroupNoticeDigestItem>,
        query: String = "",
        groupIdFilter: UUID? = null,
        attachmentsOnly: Boolean = false,
        unreadOnly: Boolean = false,
        sortMode: GroupNoticeSortMode = GroupNoticeSortMode.DATE_DESC,
        locale: Locale = Locale.getDefault(),
    ): List<GroupNoticeDigestItem> {
        val normalizedQuery = query.trim()
        val filtered = items.filter { item ->
            val matchesGroup = groupIdFilter == null || item.groupId == groupIdFilter
            val matchesAttachment = !attachmentsOnly || item.hasAttachment
            val matchesUnread = !unreadOnly || !item.isRead
            val matchesQuery = normalizedQuery.isEmpty() ||
                item.subject.contains(normalizedQuery, ignoreCase = true) ||
                item.fromName.contains(normalizedQuery, ignoreCase = true) ||
                item.groupName.contains(normalizedQuery, ignoreCase = true) ||
                (item.liveNotice?.body?.contains(normalizedQuery, ignoreCase = true) == true)
            matchesGroup && matchesAttachment && matchesUnread && matchesQuery
        }
        if (filtered.size <= 1) return filtered

        val textComparator = LocaleFormatters.stringComparator(locale = locale)
        val comparator = Comparator<GroupNoticeDigestItem> { a, b ->
            val primary = when (sortMode) {
                GroupNoticeSortMode.DATE_DESC -> b.timestampMs.compareTo(a.timestampMs)
                GroupNoticeSortMode.DATE_ASC -> a.timestampMs.compareTo(b.timestampMs)
                GroupNoticeSortMode.SUBJECT_ASC -> textComparator.compare(a.subject, b.subject)
                GroupNoticeSortMode.SENDER_ASC -> textComparator.compare(a.fromName, b.fromName)
            }
            if (primary != 0) return@Comparator primary

            val tsTie = b.timestampMs.compareTo(a.timestampMs)
            if (tsTie != 0) return@Comparator tsTie

            val subjectTie = textComparator.compare(a.subject, b.subject)
            if (subjectTie != 0) return@Comparator subjectTie

            val senderTie = textComparator.compare(a.fromName, b.fromName)
            if (senderTie != 0) return@Comparator senderTie

            a.noticeId.toString().compareTo(b.noticeId.toString())
        }

        return filtered.sortedWith(comparator)
    }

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

    /**
     * Formats Unix epoch milliseconds for display on a digest row or refresh banner, returning
     * `null` when [timestampMs] is non-positive.
     */
    fun formatTimestampMs(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String? {
        if (timestampMs <= 0L) return null
        return Instant.ofEpochMilli(timestampMs)
            .atZone(zoneId)
            .format(shortDateTimeFmt.withLocale(locale))
    }
}

/**
 * Safely launches an [ActivityResultLauncher], catching [ActivityNotFoundException] when the
 * device has no system document picker, photo picker, or target activity installed (for example on
 * XR headsets, minimal AOSP builds, or restricted work profiles).
 *
 * Unrelated runtime exceptions (such as [IllegalStateException] from an uninitialized launcher)
 * are intentionally not caught so programming bugs remain visible.
 *
 * @param input The input passed to [ActivityResultLauncher.launch].
 * @param onUnavailable Optional callback invoked when [ActivityNotFoundException] is caught.
 * @return `true` if [ActivityResultLauncher.launch] succeeded without throwing, or `false` if
 * [ActivityNotFoundException] was caught.
 */
fun <I> ActivityResultLauncher<I>.safeLaunch(
    input: I,
    onUnavailable: (ActivityNotFoundException) -> Unit = {},
): Boolean = try {
    launch(input)
    true
} catch (e: ActivityNotFoundException) {
    onUnavailable(e)
    false
}
