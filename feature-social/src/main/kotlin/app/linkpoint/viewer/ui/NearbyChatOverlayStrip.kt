package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastChromeStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.cyberpunkCornerTicks
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberSkeuomorphBevelRaised
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import kotlinx.coroutines.flow.map
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Pure, JVM-testable queue for transient nearby local chat overlay pills above the collapsed
 * [WorldChatBar]. Suppresses pre-existing scrollback loaded before mount, filters outgoing
 * and muted lines, caps visible items to [maxVisible] (default 3), and auto-expires each line
 * after [timeoutMs] (default 8 seconds).
 */
class NearbyChatToastQueue(
    val maxVisible: Int = DEFAULT_MAX_VISIBLE,
    timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    var timeoutMs: Long = timeoutMs.coerceAtLeast(0L)
        private set

    private var initialized = false
    private var lastSeenId: Long = Long.MIN_VALUE
    private val active = ArrayList<NearbyChatToastItem>()

    /** Updates the timeout applied to newly ingested toasts without resetting [lastSeenId]. */
    fun updateTimeoutMs(newTimeoutMs: Long) {
        timeoutMs = newTimeoutMs.coerceAtLeast(0L)
    }

    private fun computeExpiresAtMs(nowMs: Long): Long = if (timeoutMs == Long.MAX_VALUE || nowMs > Long.MAX_VALUE - timeoutMs) {
        Long.MAX_VALUE
    } else {
        nowMs + timeoutMs
    }

    /** Returns a snapshot of currently active toast items from oldest to newest. */
    fun activeItems(): List<NearbyChatToastItem> = active.toList()

    /** Clears active toast items without resetting the high-water mark. */
    fun clear(): List<NearbyChatToastItem> {
        active.clear()
        return emptyList()
    }

    /**
     * Ingests a snapshot of chat entries at [nowMs]. On the first call, records the high-water
     * mark so pre-existing scrollback never triggers fading toasts. When [suppress] is `true`,
     * advances the high-water mark and clears any active toasts so messages read while the
     * mini-feed or full Chat tab is open never replay later.
     */
    fun ingest(
        entries: List<ChatEntry>,
        mutedIds: Set<UUID> = emptySet(),
        nowMs: Long,
        suppress: Boolean = false,
    ): List<NearbyChatToastItem> {
        if (!initialized) {
            initialized = true
            lastSeenId = entries.maxOfOrNull { it.id } ?: Long.MIN_VALUE
            active.clear()
            return emptyList()
        }

        active.removeAll { item ->
            (item.expiresAtMs < Long.MAX_VALUE && item.expiresAtMs <= nowMs) ||
                (item.entry.fromId != null && item.entry.fromId in mutedIds)
        }

        var firstNewIndex = entries.size
        for (idx in entries.lastIndex downTo 0) {
            if (entries[idx].id <= lastSeenId) break
            firstNewIndex = idx
        }

        for (idx in firstNewIndex until entries.size) {
            val entry = entries[idx]
            if (entry.id <= lastSeenId) continue
            lastSeenId = entry.id
            if (suppress) continue
            if (!isWorldChatLocalKind(entry.kind)) {
                continue
            }
            if (entry.outgoing) continue
            if (entry.fromId != null && entry.fromId in mutedIds) continue
            if (entry.text.isBlank()) continue
            active += NearbyChatToastItem(entry = entry, expiresAtMs = computeExpiresAtMs(nowMs))
        }

        if (suppress) {
            active.clear()
            return emptyList()
        }

        while (active.size > maxVisible) {
            active.removeAt(0)
        }
        return active.toList()
    }

    /** Removes all toast items whose expiry timestamp is `<= nowMs` and returns remaining items. */
    fun pruneExpired(nowMs: Long): List<NearbyChatToastItem> {
        active.removeAll { it.expiresAtMs < Long.MAX_VALUE && it.expiresAtMs <= nowMs }
        return active.toList()
    }

    /** Returns milliseconds until the earliest expiring active toast, or `null` when none expire. */
    fun nextExpiryDelayMs(nowMs: Long): Long? {
        val earliest = active.asSequence()
            .map { it.expiresAtMs }
            .filter { it < Long.MAX_VALUE }
            .minOrNull() ?: return null
        return (earliest - nowMs).coerceAtLeast(0L)
    }

    companion object {
        const val DEFAULT_MAX_VISIBLE = 3
        const val DEFAULT_TIMEOUT_MS = 8_000L
    }
}

const val WORLD_CHAT_MINI_FEED_LIMIT = 12

fun isWorldChatLocalKind(kind: ChatKind): Boolean = kind == ChatKind.LOCAL || kind == ChatKind.OBJECT_IM || kind == ChatKind.SYSTEM

/**
 * Collects up to [limit] most recent unmuted local/object/system chat entries in chronological
 * order by scanning backward from the tail of [allChat], avoiding a full-history filtered copy.
 */
fun collectRecentLocalLines(
    allChat: List<ChatEntry>,
    mutedIds: Set<UUID>,
    limit: Int = WORLD_CHAT_MINI_FEED_LIMIT,
): List<ChatEntry> {
    if (limit <= 0 || allChat.isEmpty()) return emptyList()
    val recent = ArrayList<ChatEntry>(minOf(limit, allChat.size))
    var idx = allChat.lastIndex
    while (idx >= 0 && recent.size < limit) {
        val entry = allChat[idx]
        if (isWorldChatLocalKind(entry.kind) && (entry.fromId == null || entry.fromId !in mutedIds)) {
            recent += entry
        }
        idx--
    }
    if (recent.size > 1) {
        recent.reverse()
    }
    return recent
}

/**
 * Formats the unread badge label for `world_chat_history_toggle` (`"1"`..`"99"`, `"99+"`),
 * returning `null` when [showFeed] is `true` or [localUnreadCount] is `<= 0`.
 */
fun worldChatUnreadBadgeLabel(
    localUnreadCount: Int,
    showFeed: Boolean,
): String? = if (showFeed) null else formatShellBadgeCount(localUnreadCount)

fun formatNearbyChatToastPreview(
    entry: ChatEntry,
    translatedBody: String?,
    privacyShieldActive: Boolean,
    redactedSender: String,
    redactedBody: String,
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    hideNames: Boolean = false,
    selfId: UUID? = null,
    anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): Pair<String, String> = if (privacyShieldActive) {
    redactedSender to redactedBody
} else {
    val displaySender = NearbyChatNamePolicy.displayChatEntrySender(
        entry = entry,
        selfId = selfId,
        canShowNames = !hideNames,
        localizedFallback = anonymousResidentLabel,
        systemNoticeLabel = labels.systemSender,
    )
    val sender = AccessibleControlsDefaults.formatChatSenderHeader(
        fromName = displaySender,
        outgoing = entry.outgoing,
        labels = labels,
    )
    val rawBody = translatedBody ?: AccessibleControlsDefaults.formatChatBodyText(
        entry = entry,
        labels = labels,
        hideNames = hideNames,
        residentFallback = anonymousResidentLabel,
    )
    val needsLegacySystemRedaction = entry.kind == ChatKind.SYSTEM && hideNames &&
        (entry.systemReason == null || entry.systemReason is app.linkpoint.core.model.SystemChatReason.RawServerNotice)
    val body = if (needsLegacySystemRedaction) {
        PrivacyShieldPolicy.redactSystemChatText(
            rawText = rawBody,
            hideNames = true,
            residentFallback = anonymousResidentLabel,
        )
    } else {
        rawBody
    }
    sender to body
}

data class NearbyChatToastCyberpunkTickSpec(
    val cutSize: Dp,
    val strokeWidth: Dp,
)

fun resolveNearbyChatToastCyberpunkTickSpec(
    pack: LayoutPack,
    look: ResolvedLook,
    highContrast: Boolean = look.highContrast,
): NearbyChatToastCyberpunkTickSpec = NearbyChatToastCyberpunkTickSpec(
    cutSize = resolveChamferCutSize(pack, ChamferSurfaceRole.FEED),
    strokeWidth = look.cornerTickStrokeWidth(
        baseWidth = 1.5.dp,
        highContrast = highContrast || look.highContrast,
    ),
)

@Composable
fun NearbyChatOverlayStrip(
    toasts: List<NearbyChatToastItem>,
    translationStates: Map<Long, MessageTranslationState>,
    privacyShieldActive: Boolean,
    shape: Shape,
    onTapToast: () -> Unit,
    modifier: Modifier = Modifier,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    hideNames: Boolean = LocalDisplayPrivacyPolicy.current.hideNames,
    selfId: UUID? = null,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = rememberHighContrastEnabled()
    val effectiveHighContrast = highContrast || look.highContrast
    val toastColors = resolveNearbyChatToastColors(
        colorScheme = cs,
        look = look,
        extra = lp,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
    )
    val chatAnnounceLabels = chatAnnouncementLabels()
    val openHistoryActionLabel = stringResource(FeatureSocialR.string.world_chat_toast_open_history_action)
    val redactedSender = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_redacted_chat_sender", "Private chat"))
    val redactedBody = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_redacted_chat_body", "Message hidden while Privacy Shield is active"))
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_fading_overlay"),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(resolveNearbyChatToastSpacing(pack = pack, look = look)),
    ) {
        val count = toasts.size
        toasts.forEachIndexed { index, toast ->
            val toastInteractionSource = remember(toast.entry.id) { MutableInteractionSource() }
            val ageFromNewest = (count - 1 - index).coerceAtLeast(0)
            val borderAlpha = when (ageFromNewest) {
                0 -> 0.55f
                1 -> 0.45f
                else -> 0.35f
            }
            val translationState = translationStates[toast.entry.id]
            val translatedBody = if (
                translationState is MessageTranslationState.Translated &&
                !translationState.showingOriginal
            ) {
                translationState.translatedText
            } else {
                null
            }
            val (sender, body) = formatNearbyChatToastPreview(
                entry = toast.entry,
                translatedBody = translatedBody,
                privacyShieldActive = privacyShieldActive,
                redactedSender = redactedSender,
                redactedBody = redactedBody,
                labels = chatAnnounceLabels,
                hideNames = hideNames,
                selfId = selfId,
                anonymousResidentLabel = anonymousResidentLabel,
            )
            val basePillContainerAlpha = resolveNearbyChatToastSurfaceAlpha(
                pack = pack,
                look = look,
                ageFromNewest = ageFromNewest,
                highContrast = effectiveHighContrast,
            )
            val forceOpaqueContainer = look.usesWireframeChromePolicy || basePillContainerAlpha >= 1f
            val rawPillContainerColor = if (forceOpaqueContainer) {
                look.panelSurface.copy(alpha = 1f)
            } else {
                look.panelSurface.copy(alpha = basePillContainerAlpha)
            }
            val pillContainerColor = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                resolveNearbyChatToastGlossContainerColor(
                    containerColor = rawPillContainerColor,
                    colorScheme = cs,
                    extra = lp,
                    highContrast = highContrast,
                    brutalist = look.usesWireframeChromePolicy,
                )
            } else {
                rawPillContainerColor
            }
            val pillContainerAlpha = pillContainerColor.alpha
            val pillBorder: BorderStroke? = resolveNearbyChatToastBorder(
                pack = pack,
                look = look,
                borderAlpha = borderAlpha,
                surfaceBackground = pillContainerColor,
            )
            val isMacAquaGel = look.worldChatChrome.toastChromeStyle == NearbyChatToastChromeStyle.MAC_AQUA_GEL
            val pillElevation = if (pack.navChrome == NavChrome.SKEUOMORPH && !highContrast && !look.highContrast) {
                look.cardElevation
            } else {
                0.dp
            }
            val pillChromeModifier = if (nearbyChatToastChromeDelegatesToSurfaceTreatment(look.worldChatChrome.toastChromeStyle)) {
                Modifier
            } else {
                when (look.worldChatChrome.toastChromeStyle) {
                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical retro bevel frame.
                    NearbyChatToastChromeStyle.BEVEL_3D -> Modifier

                    NearbyChatToastChromeStyle.SKEUOMORPH_BEVEL -> {
                        val toastBevelRaised = rememberSkeuomorphBevelRaised(
                            look = look,
                            interactionSource = toastInteractionSource,
                        )
                        Modifier.roundedTactileBevel(
                            cornerRadius = pack.cornerMedium,
                            raised = toastBevelRaised,
                            drawRim = false,
                        )
                    }

                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical Frutiger Aero gloss pass.
                    NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS -> Modifier

                    NearbyChatToastChromeStyle.PSP_XMB_FROSTED -> if (glassEnabled && !effectiveHighContrast) {
                        Modifier.themedLiquidGlass(
                            cornerRadius = pack.cornerMedium.coerceAtLeast(8.dp),
                            alpha = pillContainerAlpha,
                            refractionStrength = 0.85f,
                            drawRim = false,
                        )
                    } else {
                        Modifier
                    }

                    NearbyChatToastChromeStyle.MAC_AQUA_GEL -> {
                        val aquaGel = resolveNearbyChatToastAquaGelStyle(
                            containerColor = pillContainerColor,
                            colorScheme = cs,
                            extra = lp,
                            policy = MacAquaAccessibilityPolicy.from(
                                highContrast = highContrast || look.highContrast,
                                glassEnabled = glassEnabled,
                                textFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else look.textFloor,
                                chromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else look.chromeFloor,
                            ),
                            cornerRadius = pack.cornerMedium,
                        )
                        Modifier.macAquaGel(
                            base = aquaGel.base,
                            highlight = aquaGel.highlight,
                            cornerRadius = aquaGel.cornerRadius,
                        )
                    }

                    NearbyChatToastChromeStyle.PIP_BOY_BRACKETS ->
                        Modifier.pipBoyCornerBrackets(
                            color = resolvePipBoyTacticalAccentColor(
                                accentColor = cs.primary,
                                surfaceBackground = pillContainerColor,
                                highContrast = effectiveHighContrast,
                            ),
                            armLength = 6.dp,
                            strokeWidth = 1.5.dp,
                        )

                    NearbyChatToastChromeStyle.STARGATE_FRAME -> {
                        val tactical = stargateTacticalColors(
                            colorScheme = cs,
                            accentColor = cs.primary,
                            surfaceBackground = pillContainerColor,
                            highContrast = effectiveHighContrast,
                        )
                        Modifier.stargateTacticalFrame(
                            borderColor = tactical.border,
                            chevronColor = tactical.chevronActive,
                            chamferSize = resolveChamferCutSize(pack, ChamferSurfaceRole.FEED),
                            strokeWidth = 1.25.dp,
                            showChevronNotches = false,
                            highContrast = effectiveHighContrast,
                        )
                    }

                    NearbyChatToastChromeStyle.CYBERPUNK_TICKS -> {
                        val tickSpec = resolveNearbyChatToastCyberpunkTickSpec(
                            pack = pack,
                            look = look,
                            highContrast = effectiveHighContrast,
                        )
                        Modifier.cyberpunkCornerTicks(
                            color = resolveWorldChatBarCyberpunkTickColor(
                                colorScheme = cs,
                                surfaceBackground = pillContainerColor,
                                inputFocused = false,
                                highContrast = effectiveHighContrast,
                            ),
                            cutSize = tickSpec.cutSize,
                            armLength = 6.dp,
                            strokeWidth = tickSpec.strokeWidth,
                        )
                    }

                    NearbyChatToastChromeStyle.ART_DECO_STEPPED ->
                        Modifier.artDecoSteppedFrame(
                            fallbackAccent = look.inputUnfocusedBorder.copy(alpha = borderAlpha),
                            outerStrokeWidth = 1.dp,
                            bracketStrokeWidth = 1.25.dp,
                            stepOuterLength = 7.dp,
                            stepInnerLength = 3.5.dp,
                            stepInset = 2.dp,
                            isFocused = false,
                            surfaceBackground = pillContainerColor,
                        )

                    NearbyChatToastChromeStyle.STANDARD -> Modifier
                }
            }

            val isPspXmbFrostedToast =
                !nearbyChatToastChromeDelegatesToSurfaceTreatment(look.worldChatChrome.toastChromeStyle) &&
                    look.worldChatChrome.toastChromeStyle == NearbyChatToastChromeStyle.PSP_XMB_FROSTED &&
                    glassEnabled &&
                    !effectiveHighContrast
            ThemedSurface(
                onClick = onTapToast,
                role = ThemedSurfaceRole.BADGE,
                shape = shape,
                containerColor = if (isMacAquaGel || isPspXmbFrostedToast) Color.Transparent else pillContainerColor,
                contentColor = toastColors.body,
                border = pillBorder,
                useDefaultBorder = false,
                tonalElevation = if (pack.navChrome == NavChrome.SKEUOMORPH) pillElevation else null,
                shadowElevation = if (pack.navChrome == NavChrome.SKEUOMORPH) pillElevation else null,
                applySurfaceTreatment = resolveNearbyChatToastApplySurfaceTreatment(
                    navChrome = pack.navChrome,
                    toastChromeStyle = look.worldChatChrome.toastChromeStyle,
                    glassEnabled = glassEnabled,
                    highContrast = effectiveHighContrast,
                ),
                interactionSource = toastInteractionSource,
                modifier = Modifier
                    .padding(end = LocalLinkpointDensity.current.controlHorizontalPadding)
                    .defaultMinSize(minHeight = 48.dp)
                    .minimumInteractiveComponentSize()
                    .then(
                        if (isMacAquaGel) {
                            Modifier
                                .clip(shape)
                                .then(pillChromeModifier)
                        } else {
                            pillChromeModifier.clip(shape)
                        },
                    )
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick(label = openHistoryActionLabel, action = null)
                    }
                    .testTag("world_chat_toast_item_${toast.entry.id}"),
            ) {
                FrostedBackdropScope(
                    active = isPspXmbFrostedToast,
                    containerTint = cs.surfaceContainerHigh,
                    rawContentColor = toastColors.body,
                    glassAlpha = pillContainerAlpha,
                    refractionStrength = 0.85f,
                ) {
                    val dyslexiaReadingModeEnabled = app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled.current
                    val baseToastStyle = MaterialTheme.typography.bodySmall.scaledBy(
                        chatFontSize,
                        dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                    )
                    val rangeBodyStyle = if (!privacyShieldActive && toast.entry.kind == ChatKind.LOCAL) {
                        baseToastStyle.withChatRangeTypography(
                            chatType = toast.entry.chatType,
                            channel = TranscriptChatChannel.LOCAL,
                            isSystem = false,
                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                        )
                    } else {
                        baseToastStyle
                    }
                    val formattedLine = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                color = toastColors.sender,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        ) {
                            append("$sender: ")
                        }
                        if (rangeBodyStyle.fontStyle != baseToastStyle.fontStyle || rangeBodyStyle.fontWeight != baseToastStyle.fontWeight) {
                            withStyle(
                                SpanStyle(
                                    fontStyle = rangeBodyStyle.fontStyle,
                                    fontWeight = rangeBodyStyle.fontWeight,
                                ),
                            ) {
                                append(body)
                            }
                        } else {
                            append(body)
                        }
                    }
                    Box(
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = formattedLine,
                            style = baseToastStyle,
                            color = toastColors.body,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
