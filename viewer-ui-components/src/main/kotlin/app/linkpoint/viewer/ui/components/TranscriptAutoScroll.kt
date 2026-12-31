package app.linkpoint.viewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.UUID
/**
 * Lightweight descriptor of a single item in a live chat transcript.
 *
 * Tracking arrivals by stable [id] rather than list size ensures capped feeds
 * (such as `WorldChatMiniFeed` at its 12-line cap) accurately detect incoming messages
 * and outgoing overrides even when `items.size` stays constant.
 */
data class TranscriptScrollItem(
    val id: Any,
    val isOutgoing: Boolean = false,
)

/**
 * Pure boundary predicate determining whether a `LazyColumn` viewport is attached to the bottom.
 *
 * Call from inside `derivedStateOf` so scroll-offset reads never trigger full transcript
 * recompositions on every scroll frame.
 */
fun computeIsAtBottom(
    totalItemsCount: Int,
    lastVisibleItemIndex: Int?,
    lastVisibleItemEndOffset: Int?,
    viewportEndOffset: Int,
    canScrollForward: Boolean,
    bottomTolerancePx: Int = 4,
): Boolean {
    if (totalItemsCount <= 0 || lastVisibleItemIndex == null || lastVisibleItemEndOffset == null) {
        return true
    }
    if (!canScrollForward) return true
    return lastVisibleItemIndex >= totalItemsCount - 1 &&
        lastVisibleItemEndOffset <= viewportEndOffset + bottomTolerancePx
}

fun computeIsAtBottom(
    layoutInfo: LazyListLayoutInfo,
    canScrollForward: Boolean,
    bottomTolerancePx: Int = 4,
): Boolean {
    val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()
    return computeIsAtBottom(
        totalItemsCount = layoutInfo.totalItemsCount,
        lastVisibleItemIndex = lastVisible?.index,
        lastVisibleItemEndOffset = lastVisible?.let { it.offset + it.size },
        viewportEndOffset = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding,
        canScrollForward = canScrollForward,
        bottomTolerancePx = bottomTolerancePx,
    )
}

/**
 * Reusable scroll-attachment and unread-counter state holder for live chat transcripts.
 *
 * Pure-Kotlin transitions allow deterministic JVM unit testing without an Android runtime,
 * while Compose-backed state fields keep recompositions scoped only to readers of
 * [isAtBottom], [unreadBelowCount], or [showJumpPill].
 */
@Stable
class TranscriptAutoScrollState(
    initialAtBottom: Boolean = true,
) {
    var isAtBottom: Boolean by mutableStateOf(initialAtBottom)
        private set

    var unreadBelowCount: Int by mutableIntStateOf(0)
        private set

    val showJumpPill: Boolean
        get() = !isAtBottom

    internal var lastSeenNewestId: Any? = null
        private set

    var lastHandledItemCount: Int = 0
        private set

    internal var isProgrammaticScrollInProgress: Boolean = false

    private var knownItemIds: Set<Any> = emptySet()

    /**
     * Updates bottom-attachment state from the list viewport.
     * Reaching the bottom automatically clears [unreadBelowCount].
     */
    fun onAtBottomChanged(atBottom: Boolean) {
        isAtBottom = atBottom
        if (atBottom) {
            unreadBelowCount = 0
        }
    }

    /**
     * Processes an updated transcript snapshot and returns `true` when the list should
     * scroll to the newest item.
     *
     * Rules:
     * - Empty list resets tracking and keeps bottom-attachment pinned.
     * - Initial non-empty snapshot scrolls to bottom when [isAtBottom] is true.
     * - Subsequent arrivals scroll to bottom when [isAtBottom] is true OR when any newly
     *   arrived item is outgoing (sent or queued by the local user).
     * - Otherwise the viewport stays anchored and [unreadBelowCount] increments by the
     *   number of newly arrived items after [lastSeenNewestId].
     */
    fun onItemsUpdated(items: List<TranscriptScrollItem>): Boolean {
        if (items.isEmpty()) {
            lastSeenNewestId = null
            lastHandledItemCount = 0
            knownItemIds = emptySet()
            unreadBelowCount = 0
            isAtBottom = true
            return false
        }

        val newest = items.last()
        val previousNewestId = lastSeenNewestId
        val previousKnownIds = knownItemIds

        lastSeenNewestId = newest.id
        lastHandledItemCount = items.size
        knownItemIds = items.mapTo(HashSet(items.size)) { it.id }

        if (previousNewestId == null) {
            unreadBelowCount = 0
            return isAtBottom
        }

        val lastIndex = items.indexOfLast { it.id == previousNewestId }
        val newlyAppended = if (lastIndex >= 0) {
            items.subList(lastIndex + 1, items.size)
        } else {
            // The previous newest ID was evicted (e.g. >12 messages arrived in a 12-line capped feed).
            items
        }
        val hasMidListOutgoing = items.any { it.isOutgoing && it.id !in previousKnownIds }

        if (newlyAppended.isEmpty()) {
            if (hasMidListOutgoing) {
                isAtBottom = true
                unreadBelowCount = 0
                return true
            }
            return false
        }

        val hasNewOutgoing = hasMidListOutgoing || newlyAppended.any { it.isOutgoing }
        return if (isAtBottom || hasNewOutgoing) {
            isAtBottom = true
            unreadBelowCount = 0
            true
        } else {
            unreadBelowCount += newlyAppended.size
            false
        }
    }

    /**
     * Gates IME (soft keyboard) open/close auto-scroll so keyboard toggles only scroll
     * when the user is already attached to the bottom.
     */
    fun shouldScrollOnImeToggle(): Boolean = isAtBottom

    /**
     * Re-pins to the bottom and clears [unreadBelowCount] when the user taps the jump pill.
     */
    fun onJumpToBottom() {
        isAtBottom = true
        unreadBelowCount = 0
    }
}

/**
 * Controller returned by [rememberTranscriptAutoScrollState] bundling the state holder
 * with a ready-to-wire [jumpToBottom] action.
 */
@Stable
class TranscriptAutoScrollController internal constructor(
    val state: TranscriptAutoScrollState,
    val jumpToBottom: () -> Unit,
) {
    val isAtBottom: Boolean
        get() = state.isAtBottom

    val unreadBelowCount: Int
        get() = state.unreadBelowCount

    val showJumpPill: Boolean
        get() = state.showJumpPill
}

/** Non-message chrome participates in LazyColumn indices, but not unread-message accounting. */
fun transcriptLayoutItemCount(messageCount: Int, extraLayoutItems: Int): Int = messageCount.coerceAtLeast(0) + extraLayoutItems.coerceAtLeast(0)

/**
 * Remembers and wires a [TranscriptAutoScrollController] to [listState].
 *
 * Isolates all [LazyListState.layoutInfo] and [LazyListState.canScrollForward] reads inside
 * `derivedStateOf` and `snapshotFlow` so scrolling never triggers full transcript recompositions.
 */
@Composable
fun rememberTranscriptAutoScrollState(
    listState: LazyListState,
    items: List<TranscriptScrollItem>,
    imeOpen: Boolean = false,
    animateScroll: Boolean = true,
    conversationKey: Any? = null,
    paused: Boolean = false,
    initialAtBottom: Boolean = true,
    extraLayoutItems: Int = 0,
): TranscriptAutoScrollController {
    val autoScrollState = remember(listState, conversationKey) {
        TranscriptAutoScrollState(initialAtBottom = initialAtBottom)
    }
    val reducedMotion = rememberReducedMotionEnabled()
    val coroutineScope = rememberCoroutineScope()
    val useAnimation = animateScroll && !reducedMotion

    val derivedIsAtBottom by remember(listState) {
        derivedStateOf {
            computeIsAtBottom(
                layoutInfo = listState.layoutInfo,
                canScrollForward = listState.canScrollForward,
            )
        }
    }

    val currentItems by rememberUpdatedState(items)
    val currentExtraLayoutItems by rememberUpdatedState(extraLayoutItems)
    val currentImeOpen by rememberUpdatedState(imeOpen)
    val currentPaused by rememberUpdatedState(paused)
    var lastHandledImeOpen by remember(listState, conversationKey) { mutableStateOf(imeOpen) }
    var wasPaused by remember(listState, conversationKey) { mutableStateOf(paused) }
    var wasAtBottomBeforePause by remember(listState, conversationKey) { mutableStateOf(true) }

    LaunchedEffect(autoScrollState, paused) {
        if (paused && !wasPaused) {
            wasAtBottomBeforePause = autoScrollState.isAtBottom
        } else if (!paused && wasPaused) {
            if (wasAtBottomBeforePause) {
                autoScrollState.onAtBottomChanged(true)
            }
        }
        wasPaused = paused
    }

    LaunchedEffect(listState, autoScrollState) {
        snapshotFlow {
            Triple(
                derivedIsAtBottom,
                listState.isScrollInProgress,
                listState.layoutInfo.totalItemsCount,
            )
        }
            .distinctUntilChanged()
            .collect { (atBottom, scrollInProgress, layoutItemCount) ->
                if (currentPaused) return@collect
                when {
                    atBottom -> autoScrollState.onAtBottomChanged(true)

                    scrollInProgress -> autoScrollState.onAtBottomChanged(false)

                    !autoScrollState.isProgrammaticScrollInProgress &&
                        layoutItemCount == transcriptLayoutItemCount(autoScrollState.lastHandledItemCount, currentExtraLayoutItems) &&
                        currentItems.lastOrNull()?.id == autoScrollState.lastSeenNewestId &&
                        currentImeOpen == lastHandledImeOpen -> {
                        autoScrollState.onAtBottomChanged(false)
                    }
                }
            }
    }

    val newestItemId = items.lastOrNull()?.id
    LaunchedEffect(autoScrollState, newestItemId, items.size, extraLayoutItems) {
        val shouldScroll = autoScrollState.onItemsUpdated(items)
        if (!currentPaused && shouldScroll && items.isNotEmpty()) {
            val targetIndex = transcriptLayoutItemCount(items.size, extraLayoutItems) - 1
            autoScrollState.isProgrammaticScrollInProgress = true
            try {
                if (useAnimation) {
                    listState.animateScrollToItem(targetIndex)
                } else {
                    listState.scrollToItem(targetIndex)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                autoScrollState.isProgrammaticScrollInProgress = false
            }
        }
    }

    LaunchedEffect(autoScrollState, imeOpen) {
        if (imeOpen != lastHandledImeOpen) {
            val shouldScroll = autoScrollState.shouldScrollOnImeToggle()
            lastHandledImeOpen = imeOpen
            if (!currentPaused && shouldScroll && items.isNotEmpty()) {
                val targetIndex = transcriptLayoutItemCount(items.size, extraLayoutItems) - 1
                autoScrollState.isProgrammaticScrollInProgress = true
                try {
                    withFrameNanos { }
                    if (useAnimation) {
                        listState.animateScrollToItem(targetIndex)
                    } else {
                        listState.scrollToItem(targetIndex)
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    autoScrollState.isProgrammaticScrollInProgress = false
                }
            }
        }
    }

    val jumpToBottom = remember(listState, autoScrollState, items.size, useAnimation, extraLayoutItems) {
        {
            autoScrollState.onJumpToBottom()
            if (items.isNotEmpty()) {
                val targetIndex = transcriptLayoutItemCount(items.size, extraLayoutItems) - 1
                val _ = coroutineScope.launch {
                    autoScrollState.isProgrammaticScrollInProgress = true
                    try {
                        if (useAnimation) {
                            listState.animateScrollToItem(targetIndex)
                        } else {
                            listState.scrollToItem(targetIndex)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } finally {
                        autoScrollState.isProgrammaticScrollInProgress = false
                    }
                }
            }
        }
    }

    return remember(autoScrollState, jumpToBottom) {
        TranscriptAutoScrollController(
            state = autoScrollState,
            jumpToBottom = jumpToBottom,
        )
    }
}

/**
 * Floating jump-to-bottom pill overlaid at `Alignment.BottomEnd` inside a transcript `Box`.
 *
 * Uses [ThemedButton] and (in [compact] mode) [LinkpointBadge] so it respects all 21 `NavChrome`
 * layout packs and WCAG 2.2 AA contrast, enforces a `>= 48.dp` touch target, assigns
 * `Role.Button` with a localized `contentDescription`, and announces unread arrivals politely
 * via [linkpointPoliteStatus] without interrupting ongoing message reading.
 */
@Composable
fun TranscriptJumpToBottomPill(
    visible: Boolean,
    unreadBelowCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    testTag: String = "transcript_jump_to_bottom_pill",
) {
    val motion = rememberEffectiveLinkpointMotion()

    val pillContentDescription = if (unreadBelowCount > 0) {
        viewerPluralStringResource(
            "chat_jump_to_bottom_unread_cd",
            "%1\$d new message below. Jump to latest.",
            "%1\$d new messages below. Jump to latest.",
            unreadBelowCount,
            unreadBelowCount,
        )
    } else {
        viewerStringResource("chat_jump_to_bottom_cd", "Jump to latest messages")
    }

    if (visible && unreadBelowCount > 0) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(pillContentDescription),
        )
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (motion.isMotionCollapsed) {
            EnterTransition.None
        } else {
            fadeIn(animationSpec = motion.fadeInSpec()) + slideInVertically(animationSpec = motion.settleSpec()) { it / 2 }
        },
        exit = if (motion.isMotionCollapsed) {
            ExitTransition.None
        } else {
            fadeOut(animationSpec = motion.fadeOutSpec()) + slideOutVertically(animationSpec = motion.toggleSlideSpec()) { it / 2 }
        },
    ) {
        val horizontalPadding = when {
            unreadBelowCount <= 0 -> 12.dp
            compact -> 12.dp
            else -> 16.dp
        }
        ThemedButton(
            onClick = onClick,
            variant = ThemedButtonVariant.PRIMARY,
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = pillContentDescription
                }
                .testTag(testTag),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronDown,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            if (unreadBelowCount > 0) {
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                if (compact) {
                    LinkpointBadge(
                        count = unreadBelowCount,
                        contentDescription = pillContentDescription,
                        tag = "${testTag}_badge",
                    )
                } else {
                    Text(
                        text = viewerPluralStringResource(
                            "chat_jump_to_bottom_new_messages",
                            "%1\$d new message",
                            "%1\$d new messages",
                            unreadBelowCount,
                            unreadBelowCount,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Minimum transcript viewport height required to display [TranscriptJumpToBottomPill] without
 * overflowing or overlapping sibling chrome above or below the transcript.
 */
val MIN_TRANSCRIPT_HEIGHT_FOR_JUMP_PILL_DP: Dp = 112.dp

/**
 * Anchors [TranscriptJumpToBottomPill] to `Alignment.BottomEnd` inside a horizontally centered
 * container constrained by [readingMeasure] (defaults to [LocalLinkpointLook.current.measure]) so
 * the floating pill tracks the reading column edge on wide viewports.
 */
@Composable
fun BoxScope.TranscriptJumpToBottomOverlay(
    visible: Boolean,
    unreadBelowCount: Int,
    onClick: () -> Unit,
    readingMeasure: Dp? = LocalLinkpointLook.current.measure,
    compact: Boolean = false,
    availableHeight: Dp = Dp.Unspecified,
    testTag: String = "transcript_jump_to_bottom_pill",
) {
    val fitsInViewport = availableHeight == Dp.Unspecified || availableHeight >= MIN_TRANSCRIPT_HEIGHT_FOR_JUMP_PILL_DP
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .then(if (readingMeasure != null) Modifier.widthIn(max = readingMeasure) else Modifier)
            .fillMaxWidth(),
    ) {
        TranscriptJumpToBottomPill(
            visible = visible && fitsInViewport,
            unreadBelowCount = unreadBelowCount,
            onClick = onClick,
            compact = compact,
            testTag = testTag,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = LocalLinkpointDensity.current.sectionSpacing, bottom = LocalLinkpointDensity.current.cardPadding),
        )
    }
}

/**
 * Pure state machine that suppresses historical chat scrollback on mount, filters outgoing and
 * muted messages, and coalesces bursts of newly arrived chat/IM or group-chat messages into
 * rate-limited polite announcements (`throttleMs`, default 1.5s).
 */
class ChatAnnouncementCoalescer(
    val throttleMs: Long = AccessibleControlsDefaults.CHAT_ANNOUNCE_THROTTLE_MS,
    val labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
) {
    private sealed class PendingItem {
        data class Chat(val entry: ChatEntry, val displaySender: String? = null) : PendingItem()
        data class Group(val entry: GroupChatEntry, val groupName: String?) : PendingItem()
        data class Conference(val entry: ConferenceChatEntry, val conferenceTitle: String?) : PendingItem()
    }

    private var initialized = false
    private var lastSeenId: Long = Long.MIN_VALUE
    private var initializedGroup = false
    private val lastSeenGroupIds = HashMap<UUID, Long>()
    private var initializedConference = false
    private val lastSeenConferenceIds = HashMap<UUID, Long>()
    private var lastEmitMs: Long = Long.MIN_VALUE
    private val pending = ArrayList<PendingItem>()

    val hasPending: Boolean
        get() = pending.isNotEmpty()

    /** Clears any queued announcements without resetting the high-water marks. */
    fun discardPending() {
        pending.clear()
    }

    /**
     * Ingests the current transcript snapshot. On the first call, establishes the baseline high-water
     * mark so existing scrollback is not re-announced. When [suppress] is `true`, advances the
     * high-water mark and discards pending entries so suppressed messages are never replayed later.
     * Returns `true` when new announceable entries were queued.
     */
    fun ingest(
        entries: List<ChatEntry>,
        mutedIds: Set<UUID> = emptySet(),
        suppress: Boolean = false,
        senderDisplay: ((ChatEntry) -> String)? = null,
        entryFilter: ((ChatEntry) -> Boolean)? = null,
    ): Boolean {
        if (!initialized) {
            initialized = true
            var maxId = Long.MIN_VALUE
            for (idx in entries.lastIndex downTo 0) {
                val entry = entries[idx]
                if (entry.isHistorical) continue
                if (entry.id > maxId) maxId = entry.id
            }
            lastSeenId = maxId
            return false
        }
        var firstNewIndex = entries.size
        for (idx in entries.lastIndex downTo 0) {
            val entry = entries[idx]
            if (entry.isHistorical) continue
            if (entry.id <= lastSeenId) break
            firstNewIndex = idx
        }
        var added = false
        for (idx in firstNewIndex until entries.size) {
            val entry = entries[idx]
            if (entry.isHistorical) continue
            if (entry.id <= lastSeenId) continue
            lastSeenId = entry.id
            if (suppress) continue
            if (entryFilter != null && !entryFilter(entry)) continue
            if (entry.outgoing) continue
            if (entry.fromId != null && entry.fromId in mutedIds) continue
            if (entry.text.isBlank()) continue
            pending += PendingItem.Chat(entry, senderDisplay?.invoke(entry))
            added = true
        }
        if (suppress) {
            pending.clear()
            return false
        }
        return added
    }

    /**
     * Ingests a group-chat transcript snapshot ([GroupChatEntry] list). On the first call,
     * establishes per-group high-water marks so scrollback is not re-announced.
     */
    fun ingestGroupChat(
        entries: List<GroupChatEntry>,
        groupNames: Map<UUID, String> = emptyMap(),
        mutedIds: Set<UUID> = emptySet(),
        suppress: Boolean = false,
    ): Boolean {
        if (!initializedGroup) {
            initializedGroup = true
            for (entry in entries) {
                if (entry.isHistorical) continue
                val prev = lastSeenGroupIds[entry.groupId] ?: Long.MIN_VALUE
                if (entry.id > prev) lastSeenGroupIds[entry.groupId] = entry.id
            }
            return false
        }
        var added = false
        for (entry in entries) {
            if (entry.isHistorical) continue
            val prev = lastSeenGroupIds[entry.groupId] ?: Long.MIN_VALUE
            if (entry.id <= prev) continue
            lastSeenGroupIds[entry.groupId] = entry.id
            if (suppress) continue
            if (entry.outgoing) continue
            if (entry.fromId != null && entry.fromId in mutedIds) continue
            if (entry.text.isBlank()) continue
            pending += PendingItem.Group(entry, groupNames[entry.groupId])
            added = true
        }
        if (suppress) {
            pending.clear()
            return false
        }
        return added
    }

    /**
     * Incrementally ingests a per-group transcript map without flattening or sorting historical
     * entries. On the first call, establishes per-group high-water marks so scrollback is not
     * re-announced. On subsequent calls, skips unchanged groups in O(1) via each group's tail
     * entry ID, collects only newly arrived entries (`entry.id > prev`), and sorts only that new
     * delta by `id` so multi-group bursts announce in deterministic ID order.
     */
    fun ingestGroupChat(
        entriesByGroup: Map<UUID, List<GroupChatEntry>>,
        groupNames: Map<UUID, String> = emptyMap(),
        mutedIds: Set<UUID> = emptySet(),
        suppress: Boolean = false,
    ): Boolean {
        if (!initializedGroup) {
            initializedGroup = true
            for ((_, entries) in entriesByGroup) {
                for (entry in entries) {
                    if (entry.isHistorical) continue
                    val prev = lastSeenGroupIds[entry.groupId] ?: Long.MIN_VALUE
                    if (entry.id > prev) lastSeenGroupIds[entry.groupId] = entry.id
                }
            }
            return false
        }

        var delta: ArrayList<GroupChatEntry>? = null
        for ((groupId, entries) in entriesByGroup) {
            if (entries.isEmpty()) continue
            val prev = lastSeenGroupIds[groupId] ?: Long.MIN_VALUE
            val last = entries.last()
            if (!last.isHistorical && last.groupId == groupId && last.id <= prev) {
                continue
            }
            for (i in entries.lastIndex downTo 0) {
                val entry = entries[i]
                if (entry.isHistorical) continue
                val entryPrev = lastSeenGroupIds[entry.groupId] ?: Long.MIN_VALUE
                if (entry.id <= entryPrev) {
                    if (entry.groupId == groupId) break
                    continue
                }
                val collected = delta ?: ArrayList<GroupChatEntry>().also { delta = it }
                collected += entry
            }
        }

        val newEntries = delta
        if (newEntries == null) {
            if (suppress) {
                pending.clear()
            }
            return false
        }

        if (newEntries.size > 1) {
            newEntries.sortBy { it.id }
        }

        var added = false
        for (entry in newEntries) {
            val prev = lastSeenGroupIds[entry.groupId] ?: Long.MIN_VALUE
            if (entry.id <= prev) continue
            lastSeenGroupIds[entry.groupId] = entry.id
            if (suppress) continue
            if (entry.outgoing) continue
            if (entry.fromId != null && entry.fromId in mutedIds) continue
            if (entry.text.isBlank()) continue
            pending += PendingItem.Group(entry, groupNames[entry.groupId])
            added = true
        }
        if (suppress) {
            pending.clear()
            return false
        }
        return added
    }

    /**
     * Ingests a conference-chat transcript snapshot ([ConferenceChatEntry] list). On the first
     * call, establishes per-conference high-water marks so scrollback is not re-announced.
     */
    fun ingestConferenceChat(
        entries: List<ConferenceChatEntry>,
        conferenceTitles: Map<UUID, String> = emptyMap(),
        mutedIds: Set<UUID> = emptySet(),
        suppress: Boolean = false,
    ): Boolean {
        if (!initializedConference) {
            initializedConference = true
            for (entry in entries) {
                val prev = lastSeenConferenceIds[entry.sessionId] ?: Long.MIN_VALUE
                if (entry.id > prev) lastSeenConferenceIds[entry.sessionId] = entry.id
            }
            return false
        }
        var added = false
        for (entry in entries) {
            val prev = lastSeenConferenceIds[entry.sessionId] ?: Long.MIN_VALUE
            if (entry.id <= prev) continue
            lastSeenConferenceIds[entry.sessionId] = entry.id
            if (suppress) continue
            if (entry.outgoing) continue
            if (entry.fromId != null && entry.fromId in mutedIds) continue
            if (entry.text.isBlank()) continue
            pending += PendingItem.Conference(entry, conferenceTitles[entry.sessionId])
            added = true
        }
        if (suppress) {
            pending.clear()
            return false
        }
        return added
    }

    /**
     * Remaining delay in milliseconds before the next announcement may be emitted at [nowMs].
     */
    fun remainingDelayMs(nowMs: Long): Long {
        if (pending.isEmpty()) return 0L
        if (lastEmitMs == Long.MIN_VALUE) return throttleMs
        val elapsed = (nowMs - lastEmitMs).coerceAtLeast(0L)
        return (throttleMs - elapsed).coerceAtLeast(0L)
    }

    /**
     * Flushes all queued entries if the throttle window has elapsed (or when [force] is true after
     * a scheduled coroutine delay) and returns the coalesced polite announcement text.
     */
    fun flush(nowMs: Long, force: Boolean = false): String? {
        if (pending.isEmpty()) return null
        if (!force && lastEmitMs != Long.MIN_VALUE && (nowMs - lastEmitMs) < throttleMs) {
            return null
        }
        val snapshot = pending.toList()
        pending.clear()
        lastEmitMs = nowMs
        if (snapshot.all { it is PendingItem.Chat }) {
            val chatItems = snapshot.map { it as PendingItem.Chat }
            val displayById = chatItems.associate { it.entry.id to it.displaySender }
            return AccessibleControlsDefaults.formatCoalescedChatAnnouncement(
                chatItems.map { it.entry },
                { entry ->
                    displayById[entry.id] ?: entry.fromName.ifBlank { labels.unknownSender }
                },
                labels,
            )
        }
        if (snapshot.all { it is PendingItem.Group }) {
            val groupEntries = snapshot.map { (it as PendingItem.Group).entry }
            val names = buildMap {
                for (item in snapshot) {
                    val g = item as PendingItem.Group
                    if (!g.groupName.isNullOrBlank()) put(g.entry.groupId, g.groupName)
                }
            }
            return AccessibleControlsDefaults.formatCoalescedGroupChatAnnouncement(groupEntries, names, labels)
        }
        if (snapshot.all { it is PendingItem.Conference }) {
            val conferenceEntries = snapshot.map { (it as PendingItem.Conference).entry }
            val titles = buildMap {
                for (item in snapshot) {
                    val conf = item as PendingItem.Conference
                    if (!conf.conferenceTitle.isNullOrBlank()) put(conf.entry.sessionId, conf.conferenceTitle)
                }
            }
            return AccessibleControlsDefaults.formatCoalescedConferenceChatAnnouncement(conferenceEntries, titles, labels)
        }
        return when (val latest = snapshot.last()) {
            is PendingItem.Chat -> {
                val sender = latest.displaySender?.takeIf { it.isNotBlank() }
                    ?: latest.entry.fromName.ifBlank { labels.unknownSender }
                val body = AccessibleControlsDefaults.formatChatBodyText(latest.entry, labels)
                labels.newMessagesLatest(snapshot.size, sender, body)
            }

            is PendingItem.Group -> {
                val sender = latest.entry.fromName.ifBlank { labels.unknownSender }
                labels.newMessagesLatest(snapshot.size, sender, latest.entry.text)
            }

            is PendingItem.Conference -> {
                val sender = latest.entry.fromName.ifBlank { labels.unknownSender }
                labels.newMessagesLatest(snapshot.size, sender, latest.entry.text)
            }
        }
    }
}
