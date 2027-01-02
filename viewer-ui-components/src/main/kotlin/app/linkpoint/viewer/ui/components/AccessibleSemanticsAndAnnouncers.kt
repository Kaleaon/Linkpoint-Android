package app.linkpoint.viewer.ui.components

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.input.TextInputFocusLease
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.ResolvedMotionTokens
import app.linkpoint.viewer.ui.formatLocalized
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * In-app `"Reduce motion"` preference propagated from [app.linkpoint.viewer.ViewerHost.reduceMotionEnabled].
 */
val LocalReduceMotionPreference = staticCompositionLocalOf { false }

/**
 * Live reduced-motion state backed by a [ContentObserver] on
 * [Settings.Global.ANIMATOR_DURATION_SCALE] plus the in-app [LocalReduceMotionPreference].
 * Responds immediately to system Remove Animations changes without restarting the activity.
 */
@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val inAppReduceMotion = LocalReduceMotionPreference.current
    val context = LocalContext.current
    var animatorScale by remember(context) {
        mutableFloatStateOf(AccessibleControlsDefaults.readSystemAnimatorDurationScale(context))
    }

    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                animatorScale = AccessibleControlsDefaults.readSystemAnimatorDurationScale(context)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val registered = uri != null && runCatching {
            resolver.registerContentObserver(uri, false, observer)
        }.isSuccess
        // Sync once after registering in case the setting changed between remember and effect.
        animatorScale = AccessibleControlsDefaults.readSystemAnimatorDurationScale(context)
        onDispose {
            if (registered) {
                val _ = runCatching { resolver.unregisterContentObserver(observer) }
            }
        }
    }

    return AccessibleControlsDefaults.isReducedMotionActive(
        animatorDurationScale = animatorScale,
        inAppReduceMotion = inAppReduceMotion,
    )
}

/**
 * Resolves effective [ResolvedMotionTokens] by combining [LocalLinkpointMotion] with live
 * [rememberReducedMotionEnabled] (and optional caller-supplied [reducedMotionOverride]).
 *
 * Returns [ResolvedMotionTokens.collapsed] whenever either the theme motion tokens are already
 * collapsed (for example `MotionProfile.REDUCED` or `UiEffectsState.powerOrThermalSuspended`)
 * or live system/in-app reduced motion is active.
 */
@Composable
fun rememberEffectiveLinkpointMotion(
    reducedMotionOverride: Boolean = false,
): ResolvedMotionTokens {
    val reducedMotion = reducedMotionOverride || rememberReducedMotionEnabled()
    val themeMotion = LocalLinkpointMotion.current
    return if (reducedMotion && !themeMotion.isMotionCollapsed) {
        themeMotion.collapsed()
    } else {
        themeMotion
    }
}

/**
 * Pure, JVM-testable order stabilizer for live-updating lists (WCAG 2.2 SC 2.2.2, Technique G186).
 *
 * - When [frozen] is `false`, returns [incoming] in live-sorted order and records the key sequence.
 * - When [frozen] is `true`, keeps existing items in their locked order (with refreshed payloads)
 *   and appends newly discovered items at the end without shifting earlier focused indices.
 */
class LiveListOrderStabilizer<K> {
    private var lockedKeys: List<K> = emptyList()

    fun <T> stabilize(
        incoming: List<T>,
        frozen: Boolean,
        keySelector: (T) -> K,
    ): List<T> {
        if (!frozen) {
            lockedKeys = incoming.map(keySelector)
            return incoming
        }
        if (incoming.isEmpty()) {
            lockedKeys = emptyList()
            return emptyList()
        }
        val byKey = LinkedHashMap<K, T>(incoming.size)
        for (item in incoming) {
            byKey[keySelector(item)] = item
        }
        val result = ArrayList<T>(incoming.size)
        val seen = HashSet<K>(incoming.size)
        for (key in lockedKeys) {
            val fresh = byKey[key]
            if (fresh != null && seen.add(key)) {
                result += fresh
            }
        }
        for (item in incoming) {
            val key = keySelector(item)
            if (seen.add(key)) {
                result += item
            }
        }
        lockedKeys = result.map(keySelector)
        return result
    }
}

/**
 * Remembers a [LiveListOrderStabilizer] so a live-updating list locks row order while [frozen]
 * is active (manual toggle, focus inside list, or active scroll).
 */
@Composable
fun <T, K> rememberFrozenOrderList(
    items: List<T>,
    frozen: Boolean,
    keySelector: (T) -> K,
    resetKey: Any? = Unit,
): List<T> {
    val stabilizer = remember(resetKey) { LiveListOrderStabilizer<K>() }
    return remember(items, frozen, stabilizer) {
        stabilizer.stabilize(items, frozen, keySelector)
    }
}

/** Localized TalkBack chat-announcement templates; English defaults preserve tests. */
data class ChatAnnouncementLabels(
    val unknownSender: String = "Unknown",
    val whispersBody: String = "(whispers) %1\$s",
    val shoutsBody: String = "(shouts) %1\$s",
    val incomingMessageFrom: String = "Incoming message from %1\$s: %2\$s",
    val systemNotice: String = "System notice: %1\$s",
    val incomingFrom: String = "Incoming from %1\$s: %2\$s",
    val newMessagesLatest: (count: Int, sender: String, body: String) -> String =
        { count, sender, body ->
            if (count == 1) {
                "%1\$d new message. Latest from %2\$s: %3\$s".announceFormat(count, sender, body)
            } else {
                "%1\$d new messages. Latest from %2\$s: %3\$s".announceFormat(count, sender, body)
            }
        },
    val incomingInFrom: String = "Incoming in %1\$s from %2\$s: %3\$s",
    val incomingGroupMessageFrom: String = "Incoming group message from %1\$s: %2\$s",
    val newGroupMessagesLatestIn: (count: Int, group: String, sender: String, body: String) -> String =
        { count, group, sender, body ->
            if (count == 1) {
                "%1\$d new group message. Latest in %2\$s from %3\$s: %4\$s"
                    .announceFormat(count, group, sender, body)
            } else {
                "%1\$d new group messages. Latest in %2\$s from %3\$s: %4\$s"
                    .announceFormat(count, group, sender, body)
            }
        },
    val newGroupMessagesLatest: (count: Int, sender: String, body: String) -> String =
        { count, sender, body ->
            if (count == 1) {
                "%1\$d new group message. Latest from %2\$s: %3\$s"
                    .announceFormat(count, sender, body)
            } else {
                "%1\$d new group messages. Latest from %2\$s: %3\$s"
                    .announceFormat(count, sender, body)
            }
        },
    val incomingConferenceMessageFrom: String =
        "Incoming conference message from %1\$s: %2\$s",
    val newConferenceMessagesLatestIn: (count: Int, conference: String, sender: String, body: String) -> String =
        { count, conference, sender, body ->
            if (count == 1) {
                "%1\$d new conference message. Latest in %2\$s from %3\$s: %4\$s"
                    .announceFormat(count, conference, sender, body)
            } else {
                "%1\$d new conference messages. Latest in %2\$s from %3\$s: %4\$s"
                    .announceFormat(count, conference, sender, body)
            }
        },
    val newConferenceMessagesLatest: (count: Int, sender: String, body: String) -> String =
        { count, sender, body ->
            if (count == 1) {
                "%1\$d new conference message. Latest from %2\$s: %3\$s"
                    .announceFormat(count, sender, body)
            } else {
                "%1\$d new conference messages. Latest from %2\$s: %3\$s"
                    .announceFormat(count, sender, body)
            }
        },
    val youSender: String = "You",
    val incomingSender: String = "Incoming",
    val systemSender: String = "System",
    val senderHeader: String = "%1\$s · %2\$s",
    val rowAnnouncement: String = "%1\$s, %2\$s: %3\$s",
    val resolveSystemReason: ((SystemChatReason) -> String)? = null,
)

/**
 * Production announcement labels from string resources. The counted
 * announcements are `<plurals>` resources, resolved with the count at
 * announcement time so each locale picks its CLDR quantity form. The
 * result is remembered on the resolved strings (and resources) so the
 * plural lambdas keep a stable identity across recompositions and
 * identity-keyed coalescers are not recreated.
 */
@Composable
fun chatAnnouncementLabels(): ChatAnnouncementLabels {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activeLocale = remember(configuration) {
        configuration.locales.get(0) ?: Locale.getDefault()
    }
    val resources = context.resources
    val unknownSender = stringResource(UiComponentsR.string.social_chat_announce_unknown_sender)
    val whispersBody = stringResource(UiComponentsR.string.social_chat_announce_whispers_body)
    val shoutsBody = stringResource(UiComponentsR.string.social_chat_announce_shouts_body)
    val incomingMessageFrom =
        stringResource(UiComponentsR.string.social_chat_announce_incoming_message_from)
    val systemNotice = stringResource(UiComponentsR.string.social_chat_announce_system_notice)
    val incomingFrom = stringResource(UiComponentsR.string.social_chat_announce_incoming_from)
    val incomingInFrom = stringResource(UiComponentsR.string.social_chat_announce_incoming_in_from)
    val incomingGroupMessageFrom =
        stringResource(UiComponentsR.string.social_chat_announce_incoming_group_message_from)
    val incomingConferenceMessageFrom =
        stringResource(UiComponentsR.string.social_chat_announce_incoming_conference_message_from)
    val youSender = stringResource(UiComponentsR.string.social_chat_announce_you_sender)
    val incomingSender = stringResource(UiComponentsR.string.social_chat_announce_incoming_sender)
    val systemSender = stringResource(UiComponentsR.string.social_chat_announce_system_sender)
    val senderHeader = stringResource(UiComponentsR.string.social_chat_announce_sender_header)
    val rowAnnouncement = stringResource(UiComponentsR.string.social_chat_announce_row_announcement)
    return remember(
        context,
        activeLocale,
        resources,
        unknownSender,
        whispersBody,
        shoutsBody,
        incomingMessageFrom,
        systemNotice,
        incomingFrom,
        incomingInFrom,
        incomingGroupMessageFrom,
        incomingConferenceMessageFrom,
        youSender,
        incomingSender,
        systemSender,
        senderHeader,
        rowAnnouncement,
    ) {
        ChatAnnouncementLabels(
            unknownSender = unknownSender,
            whispersBody = whispersBody,
            shoutsBody = shoutsBody,
            incomingMessageFrom = incomingMessageFrom,
            systemNotice = systemNotice,
            incomingFrom = incomingFrom,
            newMessagesLatest = { count, sender, body ->
                resources.getQuantityString(
                    UiComponentsR.plurals.social_chat_announce_new_messages_latest,
                    count,
                    count,
                    sender,
                    body,
                )
            },
            incomingInFrom = incomingInFrom,
            incomingGroupMessageFrom = incomingGroupMessageFrom,
            newGroupMessagesLatestIn = { count, group, sender, body ->
                resources.getQuantityString(
                    UiComponentsR.plurals.social_chat_announce_new_group_messages_latest_in,
                    count,
                    count,
                    group,
                    sender,
                    body,
                )
            },
            newGroupMessagesLatest = { count, sender, body ->
                resources.getQuantityString(
                    UiComponentsR.plurals.social_chat_announce_new_group_messages_latest,
                    count,
                    count,
                    sender,
                    body,
                )
            },
            incomingConferenceMessageFrom = incomingConferenceMessageFrom,
            newConferenceMessagesLatestIn = { count, conference, sender, body ->
                resources.getQuantityString(
                    UiComponentsR.plurals.social_chat_announce_new_conference_messages_latest_in,
                    count,
                    count,
                    conference,
                    sender,
                    body,
                )
            },
            newConferenceMessagesLatest = { count, sender, body ->
                resources.getQuantityString(
                    UiComponentsR.plurals.social_chat_announce_new_conference_messages_latest,
                    count,
                    count,
                    sender,
                    body,
                )
            },
            youSender = youSender,
            incomingSender = incomingSender,
            systemSender = systemSender,
            senderHeader = senderHeader,
            rowAnnouncement = rowAnnouncement,
            resolveSystemReason = { reason -> reason.formatLocalized(context, activeLocale) },
        )
    }
}

fun String.announceFormat(vararg args: Any): String = LocaleFormatters.format(this, *args)

/** Localized Auto-Pilot TalkBack announcement templates; English defaults preserve tests. */
data class AutoPilotAnnouncementLabels(
    val stopped: String = "Auto-Pilot stopped",
    val following: String = "Following %1\$s",
    val walkingTo: String = "Walking to %1\$s",
    val arrived: String = "Arrived at %1\$s",
    val walkingToWaypoint: String = "Walking to waypoint %1\$s",
    val waypointEnded: String = "Waypoint navigation ended",
)

/** Production Auto-Pilot announcement labels from string resources. */
@Composable
fun autoPilotAnnouncementLabels(): AutoPilotAnnouncementLabels = AutoPilotAnnouncementLabels(
    stopped = stringResource(UiComponentsR.string.world_minimap_autopilot_announce_stopped),
    following = stringResource(UiComponentsR.string.world_minimap_autopilot_announce_following),
    walkingTo = stringResource(UiComponentsR.string.world_minimap_autopilot_announce_walking_to),
    arrived = stringResource(UiComponentsR.string.world_minimap_autopilot_announce_arrived),
    walkingToWaypoint =
    stringResource(UiComponentsR.string.world_minimap_autopilot_announce_walking_to_waypoint),
    waypointEnded = stringResource(UiComponentsR.string.world_minimap_autopilot_announce_waypoint_ended),
)

private fun String.autoPilotAnnounceFormat(vararg args: Any): String = LocaleFormatters.format(this, *args)

/**
 * Pure transition-key and announcement helpers for Auto-Pilot and Mini-Map waypoint strips so
 * 10 Hz `distanceMeters` updates never re-trigger TalkBack speech (WCAG 2.2 SC 4.1.3).
 */
object AutoPilotAnnouncementHelper {
    data class TransitionSnapshot(
        val key: String,
        val active: Boolean,
        val activeAnnouncement: String?,
        val stoppedAnnouncement: String,
    )

    fun snapshotForAutoPilot(
        state: AutoPilotState,
        labels: AutoPilotAnnouncementLabels = AutoPilotAnnouncementLabels(),
    ): TransitionSnapshot = when (state) {
        AutoPilotState.Idle -> TransitionSnapshot(
            key = "autopilot:idle",
            active = false,
            activeAnnouncement = null,
            stoppedAnnouncement = labels.stopped,
        )

        is AutoPilotState.Following -> TransitionSnapshot(
            key = "autopilot:following:${state.targetId}",
            active = true,
            activeAnnouncement = labels.following.autoPilotAnnounceFormat(state.targetName),
            stoppedAnnouncement = labels.stopped,
        )

        is AutoPilotState.WalkingTo -> TransitionSnapshot(
            key = "autopilot:walking:${state.label}:${state.targetX.roundToInt()}:${state.targetY.roundToInt()}",
            active = true,
            activeAnnouncement = labels.walkingTo.autoPilotAnnounceFormat(state.label),
            stoppedAnnouncement = labels.arrived.autoPilotAnnounceFormat(state.label),
        )
    }

    fun snapshotForWaypoint(
        waypoint: WaypointTarget?,
        autoPilotState: AutoPilotState,
        labels: AutoPilotAnnouncementLabels = AutoPilotAnnouncementLabels(),
        hideLocation: Boolean = false,
        hiddenLocationLabel: String = "Location Hidden",
    ): TransitionSnapshot {
        if (waypoint != null) {
            val destLabel = waypoint.label?.takeIf { it.isNotBlank() }
                ?: if (hideLocation) {
                    hiddenLocationLabel
                } else {
                    "(${waypoint.x.roundToInt()}, ${waypoint.y.roundToInt()})"
                }
            val key = if (hideLocation) {
                "waypoint:hidden:$destLabel"
            } else {
                "waypoint:$destLabel:${waypoint.x.roundToInt()}:${waypoint.y.roundToInt()}"
            }
            return TransitionSnapshot(
                key = key,
                active = true,
                activeAnnouncement = labels.walkingToWaypoint.autoPilotAnnounceFormat(destLabel),
                stoppedAnnouncement = labels.waypointEnded,
            )
        }
        return snapshotForAutoPilot(autoPilotState, labels)
    }
}

/**
 * Pure transition-keyed state machine that emits polite speech only when navigation transitions
 * between discrete states (start, target change, arrival/stop), ignoring 10 Hz distance ticks.
 */
class AutoPilotAnnouncementTracker {
    private var lastKey: String? = null
    private var wasActive: Boolean = false
    private var lastStoppedMessage: String = "Auto-Pilot stopped"

    fun onTransition(snapshot: AutoPilotAnnouncementHelper.TransitionSnapshot): String? {
        if (snapshot.key == lastKey) return null
        val prevWasActive = wasActive
        lastKey = snapshot.key
        wasActive = snapshot.active
        return if (snapshot.active) {
            lastStoppedMessage = snapshot.stoppedAnnouncement
            snapshot.activeAnnouncement
        } else if (prevWasActive) {
            lastStoppedMessage
        } else {
            null
        }
    }
}

/**
 * Shared transition-keyed polite announcer composable for discrete navigation or status changes.
 * Only renders/updates its polite live-region node when [announcement] is non-blank.
 */
@Composable
fun TransitionPoliteAnnouncer(
    announcement: String,
    modifier: Modifier = Modifier,
) {
    if (announcement.isNotBlank()) {
        Box(
            modifier = modifier
                .size(1.dp)
                .linkpointPoliteStatus(announcement),
        )
    }
}

/**
 * Focus-managed panel or overlay heading composing [focusRequester], [linkpointFocusable], inner
 * [contentPadding], and `semantics { heading() }` so initial focus landings from
 * [NonModalPanelFocusEffect] and Tab navigation always display a visible focus ring without
 * clipping title glyphs in LTR or RTL (WCAG 2.2 SC 2.4.3, SC 2.4.7).
 *
 * When [shape] is `null`, delegates to [app.linkpoint.viewer.theme.LocalFocusRingShape] /
 * `look.tileShape` (Brutalist `RectangleShape`; LCARS inherits `tileShape` unless overridden).
 */
@Composable
fun Modifier.linkpointFocusableHeader(
    focusRequester: FocusRequester,
    shape: Shape? = null,
    enabled: Boolean = true,
    contentPadding: PaddingValues = AccessibleControlsDefaults.focusableHeaderContentPadding(
        focusRingStyle = LocalLinkpointLook.current.focusRingStyle,
        extraInset = LocalLinkpointLook.current.focusRingExtraInset,
    ),
): Modifier = this
    .focusRequester(focusRequester)
    .linkpointFocusable(
        shape = shape,
        enabled = enabled,
    )
    .padding(contentPadding)
    .semantics { heading() }

/**
 * Marks a visual title or section header as a programmatic TalkBack heading
 * (`SemanticsProperties.Heading`) without clearing descendant semantics
 * (WCAG 2.2 SC 1.3.1, SC 2.4.6, SC 2.4.10).
 */
fun Modifier.linkpointHeading(
    mergeDescendants: Boolean = false,
): Modifier = semantics(
    mergeDescendants = mergeDescendants,
    properties = AccessibleControlsDefaults.buildHeadingSemantics(),
)

/**
 * Attaches Android Autofill [ContentType] semantics to a form input (WCAG 2.2 SC 1.3.5).
 */
fun Modifier.linkpointAutofill(
    type: ContentType,
): Modifier = semantics(
    properties = AccessibleControlsDefaults.buildAutofillSemantics(type),
)

/**
 * Attaches TalkBack field-level error semantics (`SemanticsProperties.Error`) when [errorMessage]
 * is non-blank (WCAG 2.2 SC 3.3.1, Technique ARIA21).
 */
fun Modifier.linkpointFieldError(
    errorMessage: String?,
): Modifier = if (errorMessage.isNullOrBlank()) {
    this
} else {
    semantics(
        properties = AccessibleControlsDefaults.buildFieldErrorSemantics(errorMessage),
    )
}

/**
 * Attaches a persistent TalkBack accessible name (`SemanticsProperties.ContentDescription`) when
 * [accessibilityLabel] is non-blank (WCAG 2.2 SC 4.1.2, Technique G10 / G135).
 */
fun Modifier.linkpointFieldLabel(
    accessibilityLabel: String?,
): Modifier = if (accessibilityLabel.isNullOrBlank()) {
    this
} else {
    semantics(
        properties = AccessibleControlsDefaults.buildFieldLabelSemantics(accessibilityLabel),
    )
}

/**
 * Polite TalkBack live-region modifier (`LiveRegionMode.Polite`) for non-urgent status, filter
 * counts, validation feedback, and progress notices (WCAG 2.2 SC 4.1.3).
 */
fun Modifier.linkpointPoliteStatus(
    announcement: String? = null,
    mergeDescendants: Boolean = false,
): Modifier = semantics(
    mergeDescendants = mergeDescendants,
    properties = AccessibleControlsDefaults.buildPoliteStatusSemantics(announcement),
)

/**
 * Assertive TalkBack live-region modifier (`LiveRegionMode.Assertive`) for urgent security prompts
 * and failure alerts such as `ScriptPermissionSheetContent`, `LoginUi.Failed`, and teleport errors
 * (WCAG 2.2 SC 4.1.3, 3.3.1).
 */
fun Modifier.linkpointAssertiveAlert(
    announcement: String? = null,
    mergeDescendants: Boolean = false,
): Modifier = semantics(
    mergeDescendants = mergeDescendants,
    properties = AccessibleControlsDefaults.buildAssertiveAlertSemantics(announcement),
)

/**
 * Marks a modal drawer or sheet surface as an accessible overlay pane with a localized
 * [paneTitle] and focus traversal grouping (`isTraversalGroup = true`) so TalkBack announces
 * the pane when opened and groups focus traversal within it (WCAG 2.2 SC 2.4.3, 4.1.2).
 */
fun Modifier.accessibleOverlayPane(
    title: String,
): Modifier = semantics(
    properties = AccessibleControlsDefaults.buildOverlayPaneSemantics(title),
)

/**
 * Exposes expanded/collapsed `stateDescription` semantics on an expandable trigger such as an
 * accordion row, panel collapse button, or popup menu trigger (WCAG 2.2 SC 4.1.2, Techniques
 * G10 & G135, avoiding Failure F15). Callers must pass localized labels (for example
 * `ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")` / `ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")`); there is deliberately no
 * English default, so a trigger cannot silently announce English state in another locale.
 */
fun Modifier.linkpointExpandableState(
    expanded: Boolean,
    expandedStateLabel: String,
    collapsedStateLabel: String,
    mergeDescendants: Boolean = false,
): Modifier = semantics(
    mergeDescendants = mergeDescendants,
    properties = AccessibleControlsDefaults.buildExpandableStateSemantics(
        expanded = expanded,
        expandedStateLabel = expandedStateLabel,
        collapsedStateLabel = collapsedStateLabel,
    ),
)

/**
 * Composable modifier that exposes localized expanded/collapsed `stateDescription` (using
 * `ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")` and `ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")`), semantic [role], and
 * optional [onClickLabel] on an expandable trigger (WCAG 2.2 SC 4.1.2, SC 1.3.1).
 */
@Composable
fun Modifier.linkpointExpandableSemantics(
    expanded: Boolean,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    expandedStateLabel: String = viewerStringResource("a11y_state_expanded", "Expanded"),
    collapsedStateLabel: String = viewerStringResource("a11y_state_collapsed", "Collapsed"),
    mergeDescendants: Boolean = false,
): Modifier = semantics(
    mergeDescendants = mergeDescendants,
    properties = AccessibleControlsDefaults.buildExpandableSemantics(
        expanded = expanded,
        expandedStateLabel = expandedStateLabel,
        collapsedStateLabel = collapsedStateLabel,
        role = role,
        onClickLabel = onClickLabel,
    ),
)

/**
 * Pure key-event predicate for dismissing a modal overlay hosted in [AccessibleModalOverlayHost]
 * on hardware Escape or Back when dismissal is permitted (WCAG 2.2 SC 2.1.2, Technique G21).
 */
fun shouldDismissOverlayOnKeyEvent(
    key: Key,
    type: KeyEventType,
    canDismiss: Boolean,
): Boolean = canDismiss && type == KeyEventType.KeyDown && (key == Key.Escape || key == Key.Back)

/**
 * Pure key-event predicate for routing a hardware Escape press to a dialog's dismiss handler.
 * Escape routes when Back dismissal is enabled (the handler then dismisses or reports blocked),
 * and also whenever dismissal is currently locked ([canDismiss] false) so the handler can surface
 * blocked feedback instead of swallowing the key silently. A dialog that disables Back dismissal
 * while dismissal is otherwise allowed keeps Escape unrouted, exactly as before.
 */
fun shouldRouteOverlayEscapeToDismissHandler(
    key: Key,
    type: KeyEventType,
    dismissOnBackPress: Boolean,
    canDismiss: Boolean,
): Boolean = type == KeyEventType.KeyDown && key == Key.Escape && (dismissOnBackPress || !canDismiss)

/**
 * Per-field reference-counted focus handle backing [Modifier.worldTextInputFocus].
 *
 * Ensures [WorldInputController.textInputFocused] remains `true` while any tracked text field is
 * focused (including overlapping focus transfers where the next field focuses before the previous
 * field blurs or leaves composition), and immediately clears it once the last focused field blurs
 * or is disposed.
 */
class WorldTextInputFocusHandle(
    private val worldInput: TextInputFocusController,
) {
    private var lease: TextInputFocusLease? = null

    fun onFocusChanged(isFocused: Boolean) {
        if (isFocused) {
            if (lease == null) {
                lease = worldInput.acquireTextInputFocus()
            }
        } else {
            lease?.release()
            lease = null
        }
    }

    fun onDispose() {
        lease?.release()
        lease = null
    }

    companion object {
        fun activeFocusCount(worldInput: TextInputFocusController): Int = worldInput.activeTextInputFocusCount
    }
}

/**
 * CompositionLocal exposing the active [TextInputFocusController] so text inputs (such as
 * `ThemedTextField` and raw `BasicTextField` inputs) automatically guard hardware soft keys
 * and 3D movement hotkeys while focused without threading `host.worldInput` manually.
 */
val LocalWorldInputController = staticCompositionLocalOf<TextInputFocusController?> { null }
