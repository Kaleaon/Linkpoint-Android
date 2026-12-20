package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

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

internal data class PlanetPadDescriptor(
    val glyph: String,
    val contentDescription: String,
    val tag: String,
)

/**
 * Pure, JVM-testable accessibility semantics and pad descriptor helpers for [PlanetScreen]
 * (WCAG 2.2 SC 1.1.1, SC 1.4.4, SC 2.1.1, SC 2.4.7, SC 4.1.2).
 * Hardware keyboard movement and flight actions are handled by `WorldInputController`.
 */
internal object PlanetScreenAccessibility {
    const val TURN_YAW_RATE_RAD_PER_SEC: Double = 1.8
    const val LOOK_PITCH_RATE_RAD_PER_SEC: Double = 1.2
    const val FLY_LABEL: String = "Fly"
    const val FLY_STATE_ON: String = "Flying on"
    const val FLY_STATE_OFF: String = "Flying off"

    val TURN_LEFT_PAD = PlanetPadDescriptor("⟲", "Turn left", "planet_turn_left")
    val TURN_RIGHT_PAD = PlanetPadDescriptor("⟳", "Turn right", "planet_turn_right")
    val LOOK_UP_PAD = PlanetPadDescriptor("Look ↑", "Look up", "planet_look_up")
    val LOOK_DOWN_PAD = PlanetPadDescriptor("Look ↓", "Look down", "planet_look_down")
    val STRAFE_LEFT_PAD = PlanetPadDescriptor("◀", "Strafe left", "planet_strafe_left")
    val STRAFE_RIGHT_PAD = PlanetPadDescriptor("▶", "Strafe right", "planet_strafe_right")
    val MOVE_FORWARD_PAD = PlanetPadDescriptor("▲", "Move forward", "planet_forward")
    val MOVE_BACKWARD_PAD = PlanetPadDescriptor("▼", "Move backward", "planet_back")

    val MOVEMENT_PADS: List<PlanetPadDescriptor> = listOf(
        TURN_LEFT_PAD,
        TURN_RIGHT_PAD,
        LOOK_UP_PAD,
        LOOK_DOWN_PAD,
        STRAFE_LEFT_PAD,
        STRAFE_RIGHT_PAD,
        MOVE_FORWARD_PAD,
        MOVE_BACKWARD_PAD,
    )

    fun viewportContentDescription(planetName: String): String {
        val trimmed = planetName.trim()
        return if (trimmed.isNotEmpty()) {
            "3D planet viewport: $trimmed"
        } else {
            "3D planet viewport"
        }
    }

    fun flyStateDescription(flying: Boolean): String = if (flying) FLY_STATE_ON else FLY_STATE_OFF

    fun buildFlyToggleSemantics(flying: Boolean): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Switch
        contentDescription = FLY_LABEL
        stateDescription = flyStateDescription(flying)
        toggleableState = ToggleableState(flying)
    }

    fun releaseHeldAxes(input: MoveInput): MoveInput = input.copy(
        strafe = 0.0,
        forward = 0.0,
        yawRate = 0.0,
        pitchRate = 0.0,
        jump = false,
        descend = false,
    )
}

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

internal const val ANALOG_TURN_THRESHOLD = 0.01f

internal fun analogTurnDirection(turnRate: Float): Int = when {
    turnRate > ANALOG_TURN_THRESHOLD -> 1
    turnRate < -ANALOG_TURN_THRESHOLD -> -1
    else -> 0
}

/**
 * Persists accumulated decoupled avatar yaw across 16ms/33ms control ticks in [WorldScreen]
 * so intermediate ticks between 96ms simulator dispatches are never discarded, and discrete
 * turn pulses apply deltas without zeroing active forward/strafe/vertical movement.
 */
internal class DecoupledYawAccumulator(initialYaw: Float = 0f) {
    var yaw: Float = CameraRig.wrapAngle(initialYaw)
        private set
    private var lastSyncedSessionYaw: Float = yaw
    private var hasUnflushedDelta: Boolean = false

    fun reset(sessionBodyYaw: Float) {
        val wrapped = CameraRig.wrapAngle(sessionBodyYaw)
        yaw = wrapped
        lastSyncedSessionYaw = wrapped
        hasUnflushedDelta = false
    }

    fun applyPulse(deltaYaw: Float, sessionBodyYaw: Float): Float {
        syncExternalIfChanged(sessionBodyYaw)
        if (deltaYaw != 0f) {
            yaw = CameraRig.wrapAngle(yaw + deltaYaw)
            hasUnflushedDelta = true
        }
        return yaw
    }

    fun step(
        sessionBodyYaw: Float,
        coupled: Boolean,
        activeTurnRate: Float,
        turnSpeedRadPerSec: Float,
        dt: Float,
        decoupledTurnActive: Boolean,
    ): Float {
        val wrappedSession = CameraRig.wrapAngle(sessionBodyYaw)
        val externalChanged = abs(CameraRig.wrapAngle(wrappedSession - lastSyncedSessionYaw)) > 1e-4f
        if (coupled || externalChanged) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            hasUnflushedDelta = false
            return yaw
        }
        if (!decoupledTurnActive && !hasUnflushedDelta) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            return yaw
        }
        if (abs(activeTurnRate) > ANALOG_TURN_THRESHOLD) {
            yaw = CameraRig.wrapAngle(yaw + activeTurnRate * turnSpeedRadPerSec * dt)
            hasUnflushedDelta = true
        }
        return yaw
    }

    fun onDispatched(dispatchedYaw: Float) {
        val wrapped = CameraRig.wrapAngle(dispatchedYaw)
        lastSyncedSessionYaw = wrapped
        hasUnflushedDelta = false
    }

    private fun syncExternalIfChanged(sessionBodyYaw: Float) {
        val wrappedSession = CameraRig.wrapAngle(sessionBodyYaw)
        if (abs(CameraRig.wrapAngle(wrappedSession - lastSyncedSessionYaw)) > 1e-4f) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            hasUnflushedDelta = false
        }
    }
}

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
