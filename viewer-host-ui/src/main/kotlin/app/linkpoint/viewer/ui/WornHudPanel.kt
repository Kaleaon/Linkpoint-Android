package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudTapMacro
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Formats read-only HUD layout size metadata from [HudOption.widthMeters] and [HudOption.heightMeters].
 * Returns pixel dimensions when [viewportHeightPx] > 0, viewport percentage otherwise, or `null` when
 * dimensions are unavailable (per FAKE_DATA_POLICY).
 */
fun formatHudSizeMetadata(
    option: HudOption,
    viewportHeightPx: Int,
    scaleFactor: Float = 1f,
): String? {
    val widthM = option.widthMeters?.takeIf { it.isFinite() && it > 0f } ?: return null
    val heightM = option.heightMeters?.takeIf { it.isFinite() && it > 0f } ?: return null
    val safeScale = scaleFactor.takeIf { it.isFinite() && it > 0f } ?: 1f
    return if (viewportHeightPx > 0) {
        val wPx = (widthM * safeScale * viewportHeightPx).roundToInt().coerceAtLeast(1)
        val hPx = (heightM * safeScale * viewportHeightPx).roundToInt().coerceAtLeast(1)
        "$wPx×$hPx px"
    } else {
        val wPct = (widthM * safeScale * 100f).roundToInt().coerceAtLeast(1)
        val hPct = (heightM * safeScale * 100f).roundToInt().coerceAtLeast(1)
        "$wPct% × $hPct%"
    }
}

private fun hudIdentityKey(option: HudOption): String = option.attachItemId?.toString()
    ?: option.fullId?.toString()
    ?: "local:${option.localId}"

/** Records a HUD detached during the current session, deduplicated by item/object identity. */
fun recordDetachedHud(
    detached: List<HudOption>,
    option: HudOption,
): List<HudOption> {
    if (option.isTemporaryOnRez) return detached
    val key = hudIdentityKey(option)
    return listOf(option) + detached.filterNot { hudIdentityKey(it) == key }
}

/** Removes any detached HUD entry that has since been re-attached and appears in [worn]. */
fun reconcileDetachedSessionHuds(
    detached: List<HudOption>,
    worn: List<HudOption>,
): List<HudOption> {
    if (detached.isEmpty() || worn.isEmpty()) return detached
    val wornAttachIds = worn.mapNotNull { it.attachItemId }.toHashSet()
    val wornFullIds = worn.mapNotNull { it.fullId }.toHashSet()
    val wornLocalIds = worn.map { it.localId }.toHashSet()
    return detached.filterNot { item ->
        (item.attachItemId != null && item.attachItemId in wornAttachIds) ||
            (item.fullId != null && item.fullId in wornFullIds) ||
            item.localId in wornLocalIds
    }
}

/**
 * Selects the subset of [hudsBeforeDetach] confirmed detached by [result]'s exact detached
 * scene local IDs and attachment item IDs.
 */
fun selectDetachedHudsFromBatchResult(
    hudsBeforeDetach: List<HudOption>,
    result: OutfitActionResult.Success,
): List<HudOption> {
    if (hudsBeforeDetach.isEmpty()) return emptyList()
    if (result.detachedLocalIds.isEmpty() && result.detachedItemIds.isEmpty()) return emptyList()
    return hudsBeforeDetach.filter { option ->
        !option.isTemporaryOnRez && (
            option.localId in result.detachedLocalIds ||
                (option.attachItemId != null && option.attachItemId != ZERO_HUD_ITEM_UUID && option.attachItemId in result.detachedItemIds) ||
                (option.fullId != null && option.fullId != ZERO_HUD_ITEM_UUID && option.fullId in result.detachedItemIds)
            )
    }
}

/** Per-item re-attach eligibility for a detached HUD entry. */
enum class HudReattachAvailability {
    Available,
    Loading,
    NotInInventory,
    InTrash,
}

/** Snapshot of per-sheet on-demand detached HUD inventory hydration state. */
data class DetachedHudHydrationState(
    val hydratingItemIds: Set<UUID> = emptySet(),
    val attemptedItemIds: Set<UUID> = emptySet(),
)

/**
 * Coordinates per-sheet on-demand hydration of detached HUD inventory items via
 * `ViewerSession.fetchInventoryItems`, deduplicating in-flight requests per `attachItemId`
 * and resetting cleanly when disconnected.
 */
class DetachedHudInventoryHydrator(
    private val scope: CoroutineScope,
    private val isConnected: () -> Boolean,
    private val inventoryProvider: () -> InventoryState,
    private val fetchInventoryItems: suspend (Collection<UUID>) -> List<InventoryItem>,
) {
    private val lock = Any()
    private val inFlightByItemId = LinkedHashMap<UUID, Deferred<Unit>>()
    private var generation = 0L

    private val _state = MutableStateFlow(DetachedHudHydrationState())
    val state: StateFlow<DetachedHudHydrationState> = _state.asStateFlow()

    /**
     * Triggers on-demand hydration for any [options] with a non-null, non-zero `attachItemId`
     * that is missing from [InventoryState], not already in flight, and not yet attempted.
     */
    fun hydrateMissing(options: Collection<HudOption>) {
        if (!isConnected()) return
        val inv = inventoryProvider()
        val candidateIds = options.asSequence()
            .filterNot { it.isTemporaryOnRez }
            .mapNotNull { it.attachItemId }
            .filter { it != ZERO_UUID && inv.findItem(it) == null }
            .distinct()
            .toList()
        if (candidateIds.isEmpty()) return
        val _ = startHydrationIfNeeded(candidateIds)
    }

    /**
     * Awaits any in-flight hydration for [option] (or starts one if not yet attempted while
     * connected) and returns the latest [InventoryState] once hydration finishes.
     */
    suspend fun ensureHydrated(option: HudOption): InventoryState {
        if (option.isTemporaryOnRez) return inventoryProvider()
        val itemId = option.attachItemId ?: return inventoryProvider()
        if (itemId == ZERO_UUID) return inventoryProvider()
        val current = inventoryProvider()
        if (current.findItem(itemId) != null) return current
        if (!isConnected()) return current

        val deferred = synchronized(lock) { inFlightByItemId[itemId] }
            ?: startHydrationIfNeeded(listOf(itemId))
        deferred?.await()
        return inventoryProvider()
    }

    /** Cancels in-flight hydration jobs and clears per-sheet tracking (e.g. on disconnect). */
    fun clear() {
        val jobsToCancel = synchronized(lock) {
            generation++
            val active = inFlightByItemId.values.distinct()
            inFlightByItemId.clear()
            _state.value = DetachedHudHydrationState()
            active
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun startHydrationIfNeeded(candidateIds: List<UUID>): Deferred<Unit>? {
        val toFetch: List<UUID>
        val requestGeneration: Long
        synchronized(lock) {
            val currentState = _state.value
            toFetch = candidateIds.filter { id ->
                id !in inFlightByItemId && id !in currentState.attemptedItemIds
            }
            if (toFetch.isEmpty()) return null
            requestGeneration = generation
            _state.value = currentState.copy(
                hydratingItemIds = currentState.hydratingItemIds + toFetch,
            )
        }

        val deferred = scope.async {
            try {
                val fetched = fetchInventoryItems(toFetch)
                // Also hydrate unresolved AT_LINK (assetType == 24) targets so Trash checks stay accurate.
                val latestInv = inventoryProvider()
                val missingLinkTargets = fetched.asSequence()
                    .filter { it.assetType == ASSET_TYPE_LINK }
                    .mapNotNull { it.assetId }
                    .filter { it != ZERO_UUID && latestInv.findItem(it) == null }
                    .distinct()
                    .toList()
                if (missingLinkTargets.isNotEmpty() && isConnected()) {
                    val _ = fetchInventoryItems(missingLinkTargets)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Leave item unresolved so availability transitions from Loading to NotInInventory.
            } finally {
                synchronized(lock) {
                    if (generation == requestGeneration) {
                        for (id in toFetch) {
                            val _ = inFlightByItemId.remove(id)
                        }
                        val currentState = _state.value
                        _state.value = currentState.copy(
                            hydratingItemIds = currentState.hydratingItemIds - toFetch.toSet(),
                            attemptedItemIds = currentState.attemptedItemIds + toFetch,
                        )
                    }
                }
            }
        }

        val shouldCancel = synchronized(lock) {
            if (generation != requestGeneration) {
                true
            } else {
                for (id in toFetch) {
                    inFlightByItemId[id] = deferred
                }
                false
            }
        }
        if (shouldCancel) {
            deferred.cancel()
            return null
        }
        return deferred
    }

    private companion object {
        private const val ASSET_TYPE_LINK = 24
        private val ZERO_UUID = UUID(0L, 0L)
    }
}

private val ZERO_HUD_ITEM_UUID = UUID(0L, 0L)

/**
 * Evaluates whether a detached [HudOption] can be re-attached from [inventoryState],
 * distinguishing active on-demand hydration, missing inventory items, and items
 * (or `AT_LINK` targets) in Trash.
 */
fun resolveHudReattachAvailability(
    option: HudOption,
    inventoryState: InventoryState,
    hydratingItemIds: Set<UUID> = emptySet(),
    hydrationAttemptedItemIds: Set<UUID> = emptySet(),
    canHydrateUnloaded: Boolean = false,
): HudReattachAvailability {
    if (option.isTemporaryOnRez) return HudReattachAvailability.NotInInventory
    val itemId = option.attachItemId ?: return HudReattachAvailability.NotInInventory
    if (itemId == ZERO_HUD_ITEM_UUID) return HudReattachAvailability.NotInInventory
    val item = inventoryState.findItem(itemId)
    if (item != null) {
        return if (inventoryState.isItemOrTargetInTrash(item)) {
            HudReattachAvailability.InTrash
        } else {
            HudReattachAvailability.Available
        }
    }
    if (itemId in hydratingItemIds) {
        return HudReattachAvailability.Loading
    }
    if (canHydrateUnloaded && itemId !in hydrationAttemptedItemIds) {
        return HudReattachAvailability.Loading
    }
    return HudReattachAvailability.NotInInventory
}

/**
 * Formats a non-success [OutfitActionResult] from HUD detach or re-attach actions using the shared
 * localized [InventoryActionLogic.formatOutfitActionResult] formatter, or returns `null` on success.
 */
fun formatHudOutfitActionError(
    context: Context,
    result: OutfitActionResult,
): String? = if (result is OutfitActionResult.Success) {
    null
} else {
    InventoryActionLogic.formatOutfitActionResult(context, result) { "" }
}

/**
 * Structured worn HUD management bottom sheet modeled on PR #225 `WornHudPanel.jsx`.
 * Provides bulk visibility/layout actions, per-HUD visibility switches with attachment slot and
 * size metadata, dedicated `Adjust` and error-styled `Detach` buttons, and a session `DETACHED`
 * section with one-tap `Re-attach`.
 */
@Composable
fun WornHudPanel(
    wornHuds: List<HudOption>,
    visibleHudIds: List<Long>,
    detachedHuds: List<HudOption>,
    viewportHeightPx: Int,
    hudScaleFor: (Long) -> Float,
    canReattach: (HudOption) -> Boolean,
    hasSharedMedia: (HudOption) -> Boolean,
    statusMessage: String?,
    statusIsError: Boolean,
    onShowAll: () -> Unit,
    onHideAll: () -> Unit,
    onOpenScaleAndPadding: () -> Unit,
    onToggleHudVisibility: (HudOption) -> Unit,
    onOpenHudMedia: (HudOption) -> Unit,
    onAdjustHud: (HudOption) -> Unit,
    onDetachHud: (HudOption) -> Unit,
    onReattachHud: (HudOption) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onBringHudToFront: (HudOption) -> Unit = {},
    canShowHuds: Boolean = true,
    canTouchHud: (HudOption) -> Boolean = { true },
    rlvaRestrictionNotice: String? = null,
    mouselookHiddenNotice: String? = null,
    canMutateAttachments: Boolean = true,
    mutationBlockedNotice: String? = null,
    reattachAvailability: (HudOption) -> HudReattachAvailability = { option ->
        if (canReattach(option)) HudReattachAvailability.Available else HudReattachAvailability.NotInInventory
    },
    canDropHud: (HudOption) -> Boolean = { true },
    rlvaAllowsRez: Boolean = true,
    onDropHud: (HudOption) -> Unit = {},
    showAllTestTag: String = "world_hud_show_all",
    hideAllTestTag: String = "world_hud_hide_all",
    loupeModeEnabled: Boolean = false,
    onToggleLoupeMode: () -> Unit = {},
    macroRecordModeEnabled: Boolean = false,
    onToggleMacroRecordMode: () -> Unit = {},
    macroStripVisible: Boolean = true,
    onToggleMacroStripVisible: (Boolean) -> Unit = {},
    hudTapMacros: List<HudTapMacro> = emptyList(),
    onTriggerMacro: (HudTapMacro) -> Unit = {},
    onRenameMacro: (String, String) -> Unit = { _, _ -> },
    onMoveMacro: (String, Int) -> Unit = { _, _ -> },
    onDeleteMacro: (String) -> Unit = {},
    onDetachAllHuds: () -> Unit = {},
    macroNameFieldModifier: Modifier = Modifier,
    includePanelChrome: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    var pendingDropHud by remember { mutableStateOf<HudOption?>(null) }
    var pendingDetachAllHuds by remember { mutableStateOf(false) }
    var renamingMacro by remember { mutableStateOf<HudTapMacro?>(null) }
    var pendingDeleteMacro by remember { mutableStateOf<HudTapMacro?>(null) }
    LaunchedEffect(hudTapMacros, pendingDeleteMacro) {
        val target = pendingDeleteMacro
        if (target != null && hudTapMacros.none { it.id == target.id }) {
            pendingDeleteMacro = null
        }
    }
    val visibleDetachedHuds = remember(detachedHuds, wornHuds) {
        reconcileDetachedSessionHuds(detachedHuds, wornHuds)
    }
    val panelBody: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        if (!rlvaRestrictionNotice.isNullOrBlank()) {
            Text(
                text = rlvaRestrictionNotice,
                style = MaterialTheme.typography.labelMedium,
                color = cs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_rlva_notice"),
            )
        }
        if (!mouselookHiddenNotice.isNullOrBlank()) {
            Text(
                text = mouselookHiddenNotice,
                style = MaterialTheme.typography.labelMedium,
                color = cs.secondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_mouselook_notice"),
            )
        }
        if (!mutationBlockedNotice.isNullOrBlank()) {
            Text(
                text = mutationBlockedNotice,
                style = MaterialTheme.typography.labelMedium,
                color = cs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_mutation_blocked_notice"),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = onShowAll,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(showAllTestTag),
            ) {
                Icon(LinkpointIcons.Action.VisibilityOn, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_show_all", "Show All")))
            }
            ThemedButton(
                onClick = onHideAll,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(hideAllTestTag),
            ) {
                Icon(LinkpointIcons.Action.VisibilityOff, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_hide_all", "Hide All")))
            }
            ThemedButton(
                onClick = onOpenScaleAndPadding,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_open_layout_settings"),
            ) {
                Icon(LinkpointIcons.System.Sliders, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(UiComponentsR.string.world_hud_menu_scale_padding))
            }
            ThemedButton(
                onClick = onToggleLoupeMode,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = if (loupeModeEnabled) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                checked = loupeModeEnabled,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_loupe_toggle"),
            ) {
                Icon(LinkpointIcons.Action.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_loupe_toggle", "4x Loupe")))
            }
            ThemedButton(
                onClick = onToggleMacroRecordMode,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = if (macroRecordModeEnabled) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                checked = macroRecordModeEnabled,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_record_toggle"),
            ) {
                Icon(LinkpointIcons.Action.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(UiComponentsR.string.world_hud_loupe_pin_macro))
            }
            ThemedButton(
                onClick = { pendingDetachAllHuds = true },
                enabled = canMutateAttachments && wornHuds.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                border = LocalLinkpointLook.current.borderStroke(cs.error),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_detach_all"),
            ) {
                Icon(LinkpointIcons.Action.Decrease, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_detach_all", "Detach All")))
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.labelMedium,
                color = if (statusIsError) cs.error else cs.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_panel_status"),
            )
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Text(
            text = "${stringResource(UiComponentsR.string.world_hud_attached_section)} (${wornHuds.size})",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_hud_attached_section"),
        )

        if (wornHuds.isEmpty()) {
            Text(
                text = stringResource(UiComponentsR.string.world_hud_empty_attached),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_empty_attached"),
            )
        } else {
            val effectiveVisibleIds = if (canShowHuds) visibleHudIds else emptyList()
            val frontHudId = effectiveVisibleIds.lastOrNull()
            val hasMultipleVisibleHuds = effectiveVisibleIds.size > 1
            val frontBadgeLabel = stringResource(UiComponentsR.string.world_hud_front_badge)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (option in wornHuds) {
                    val isShown = canShowHuds && option.localId in visibleHudIds
                    val isFrontHud = isShown && hasMultipleVisibleHuds && option.localId == frontHudId
                    val showBringToFront = isShown && hasMultipleVisibleHuds && option.localId != frontHudId
                    val statusLabel = stringResource(
                        if (isShown) UiComponentsR.string.world_hud_shown_badge else UiComponentsR.string.world_hud_hidden_badge,
                    )
                    val toggleCd = stringResource(UiComponentsR.string.world_hud_toggle_cd, option.label)
                    val bringToFrontCd = stringResource(UiComponentsR.string.world_hud_action_front_cd, option.label)
                    val sizeText = formatHudSizeMetadata(
                        option = option,
                        viewportHeightPx = viewportHeightPx,
                        scaleFactor = hudScaleFor(option.localId),
                    )
                    val metaText = listOfNotNull(
                        statusLabel,
                        if (isFrontHud) frontBadgeLabel else null,
                        option.pointName,
                        sizeText,
                    ).joinToString(" · ")

                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_hud_row_${option.localId}"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedSwitch(
                                    checked = isShown,
                                    onCheckedChange = { onToggleHudVisibility(option) },
                                    enabled = canShowHuds,
                                    modifier = Modifier
                                        .semantics {
                                            contentDescription = toggleCd
                                            stateDescription = statusLabel
                                        }
                                        .testTag("world_hud_toggle_${option.localId}"),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = metaText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("world_hud_meta_${option.localId}"),
                                    )
                                }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                if (showBringToFront) {
                                    ThemedButton(
                                        onClick = { onBringHudToFront(option) },
                                        enabled = canShowHuds,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .semantics {
                                                contentDescription = bringToFrontCd
                                            }
                                            .testTag("world_hud_front_${option.localId}"),
                                    ) {
                                        Icon(
                                            LinkpointIcons.Layout.BringToFront,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(stringResource(UiComponentsR.string.world_hud_action_front))
                                    }
                                }
                                if (hasSharedMedia(option)) {
                                    ThemedButton(
                                        onClick = { onOpenHudMedia(option) },
                                        enabled = canShowHuds && canTouchHud(option),
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("world_hud_media_${option.localId}"),
                                    ) {
                                        Icon(
                                            LinkpointIcons.Media.OndemandVideo,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(stringResource(ViewerResourceBridge.stringResByName("world_shared_media_chip_label", "Media")))
                                    }
                                }
                                ThemedButton(
                                    onClick = { onAdjustHud(option) },
                                    enabled = canShowHuds,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_adjust_${option.localId}"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.MoveObject,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(stringResource(UiComponentsR.string.world_hud_action_adjust))
                                }
                                if (canDropHud(option)) {
                                    ThemedButton(
                                        onClick = { pendingDropHud = option },
                                        enabled = canMutateAttachments && rlvaAllowsRez,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("world_hud_drop_${option.localId}"),
                                    ) {
                                        Icon(
                                            LinkpointIcons.Nav.ArrowDownward,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_action_drop", "Drop")))
                                    }
                                }
                                ThemedButton(
                                    onClick = { onDetachHud(option) },
                                    enabled = canMutateAttachments,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                                    border = LocalLinkpointLook.current.borderStroke(color = contentCs.error),
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_detach_${option.localId}"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.RemoveCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_action_detach", "Detach")))
                                }
                            }
                        }
                    }
                }
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        AdaptiveCompactEntityHeader(
            trailingSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            title = {
                Text(
                    text = "${stringResource(UiComponentsR.string.world_hud_macros_section)} (${hudTapMacros.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("world_hud_macros_section"),
                )
            },
            trailing = {
                Text(
                    text = stringResource(UiComponentsR.string.world_hud_macro_strip_toggle_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val stripToggleCd = stringResource(UiComponentsR.string.world_hud_macro_strip_toggle_label)
                ThemedSwitch(
                    checked = macroStripVisible,
                    onCheckedChange = onToggleMacroStripVisible,
                    modifier = Modifier
                        .semantics { contentDescription = stripToggleCd }
                        .testTag("world_hud_macro_strip_switch"),
                )
            },
        )

        if (hudTapMacros.isEmpty()) {
            Text(
                text = stringResource(UiComponentsR.string.world_hud_macros_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_macros_empty"),
            )
        } else {
            val moveUpCd = stringResource(UiComponentsR.string.world_hud_macro_move_up_cd)
            val moveDownCd = stringResource(UiComponentsR.string.world_hud_macro_move_down_cd)
            val renameCd = stringResource(UiComponentsR.string.world_hud_macro_rename_cd)
            val deleteCd = stringResource(UiComponentsR.string.world_hud_macro_delete_cd)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
            ) {
                hudTapMacros.forEachIndexed { idx, macro ->
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_hud_macro_row_${macro.id}"),
                        contentPadding = PaddingValues(
                            horizontal = resolveThemedCardHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.listSpacing,
                            ),
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                    ) {
                        AdaptiveContentActionRow(
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                            content = {
                                ThemedChip(
                                    onClick = { onTriggerMacro(macro) },
                                    enabled = canShowHuds,
                                    label = {
                                        Text(
                                            text = macro.label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_trigger_${macro.id}"),
                                )
                            },
                            actions = {
                                ThemedIconButton(
                                    onClick = { onMoveMacro(macro.id, -1) },
                                    enabled = idx > 0,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_up_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronUp,
                                        contentDescription = moveUpCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onMoveMacro(macro.id, 1) },
                                    enabled = idx < hudTapMacros.lastIndex,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_down_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronDown,
                                        contentDescription = moveDownCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { renamingMacro = macro },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_rename_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Edit,
                                        contentDescription = renameCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { pendingDeleteMacro = macro },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_delete_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Trash,
                                        contentDescription = deleteCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        if (visibleDetachedHuds.isNotEmpty()) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Text(
                text = "${stringResource(ViewerResourceBridge.stringResByName("world_hud_detached_section", "Detached")).uppercase(
                    LocalConfiguration.current.locales.get(0)
                        ?: LocaleFormatters.defaultLocale(),
                )} (${visibleDetachedHuds.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_detached_section"),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (option in visibleDetachedHuds) {
                    val availability = reattachAvailability(option)
                    val reattachEnabled = canMutateAttachments && availability == HudReattachAvailability.Available
                    val unavailableReason = when (availability) {
                        HudReattachAvailability.Available,
                        HudReattachAvailability.Loading,
                        -> null

                        HudReattachAvailability.NotInInventory -> stringResource(ViewerResourceBridge.stringResByName("world_hud_reattach_unavailable", "Re-attach unavailable (not in inventory)"))

                        HudReattachAvailability.InTrash -> stringResource(ViewerResourceBridge.stringResByName("core_notice_item_in_trash_attach", "Cannot attach %1\$s while it is in Trash."), option.label)
                    }
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_hud_detached_row_${option.localId}"),
                    ) {
                        val frostedCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = frostedCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = option.pointName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = frostedCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (availability == HudReattachAvailability.Loading) {
                                    LinkpointLoadingState(
                                        layout = LinkpointLoadingLayout.Inline,
                                        label = stringResource(ViewerResourceBridge.stringResByName("world_hud_reattach_loading", "Checking inventory…")),
                                        labelStyle = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.testTag("world_hud_reattach_loading_${option.localId}"),
                                    )
                                } else if (unavailableReason != null) {
                                    Text(
                                        text = unavailableReason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = frostedCs.onSurfaceVariant,
                                        modifier = Modifier.testTag("world_hud_reattach_unavailable_${option.localId}"),
                                    )
                                }
                            }
                            ThemedButton(
                                onClick = { onReattachHud(option) },
                                enabled = reattachEnabled,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("world_hud_reattach_${option.localId}"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(UiComponentsR.string.world_hud_action_reattach))
                            }
                        }
                    }
                }
            }
        }
    }

    if (includePanelChrome) {
        ThemedToolPanel(
            title = stringResource(ViewerResourceBridge.stringResByName("world_hud_panel_title", "Worn HUDs")),
            accentColor = cs.primary,
            onClose = onClose,
            closeTestTag = "world_hud_panel_close",
            closeContentDescription = stringResource(ViewerResourceBridge.stringResByName("world_hud_panel_close_cd", "Close Worn HUDs")),
            scrollableBody = true,
            embeddedInSheet = true,
            modifier = modifier
                .fillMaxWidth()
                .testTag("world_worn_hud_panel"),
            content = panelBody,
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag("world_worn_hud_panel"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            content = panelBody,
        )
    }

    if (pendingDetachAllHuds) {
        DetachAllHudsConfirmDialog(
            confirmEnabled = canMutateAttachments && wornHuds.isNotEmpty(),
            confirmTestTag = "world_hud_detach_all_confirm",
            cancelTestTag = "world_hud_detach_all_cancel",
            onConfirm = {
                pendingDetachAllHuds = false
                onDetachAllHuds()
            },
            onDismiss = { pendingDetachAllHuds = false },
        )
    }

    pendingDropHud?.let { target ->
        val isStillWorn = wornHuds.any { it.localId == target.localId }
        DropHudConfirmDialog(
            hudName = target.label,
            confirmEnabled = canMutateAttachments && rlvaAllowsRez && isStillWorn && canDropHud(target),
            confirmTestTag = "world_hud_drop_confirm",
            cancelTestTag = "world_hud_drop_cancel",
            onConfirm = {
                pendingDropHud = null
                onDropHud(target)
            },
            onDismiss = { pendingDropHud = null },
        )
    }

    renamingMacro?.let { target ->
        HudTapMacroNameDialog(
            title = stringResource(UiComponentsR.string.world_hud_macro_rename_title),
            initialLabel = target.label,
            hudLabel = target.hudLabel.ifBlank { target.label },
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_hud_macro_save_button", "Save")),
            onConfirm = { nextLabel ->
                renamingMacro = null
                onRenameMacro(target.id, nextLabel)
            },
            onDismiss = { renamingMacro = null },
            modifier = macroNameFieldModifier,
        )
    }

    val activePendingDeleteMacro = pendingDeleteMacro?.let { pending ->
        hudTapMacros.firstOrNull { it.id == pending.id }
    }
    activePendingDeleteMacro?.let { target ->
        DeleteHudMacroConfirmDialog(
            macroLabel = target.label,
            confirmTestTag = "world_hud_macro_delete_confirm",
            cancelTestTag = "world_hud_macro_delete_cancel",
            onConfirm = {
                pendingDeleteMacro = null
                onDeleteMacro(target.id)
            },
            onDismiss = { pendingDeleteMacro = null },
        )
    }
}

/** Shared confirmation dialog shown before dropping a worn HUD onto land via `ObjectDrop`. */
@Composable
fun DropHudConfirmDialog(
    hudName: String,
    confirmEnabled: Boolean = true,
    confirmTestTag: String,
    cancelTestTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.world_hud_drop_confirm_title),
        text = {
            Text(
                text = stringResource(
                    UiComponentsR.string.world_hud_drop_confirm_body,
                    LocaleFormatters.isolateBidi(hudName),
                ),
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(confirmTestTag),
            ) {
                Text(stringResource(UiComponentsR.string.world_hud_drop_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(cancelTestTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    )
}

/** Confirmation dialog shown before detaching all worn HUDs in one batch. */
@Composable
fun DetachAllHudsConfirmDialog(
    confirmEnabled: Boolean = true,
    confirmTestTag: String,
    cancelTestTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.world_hud_detach_all_confirm_title),
        text = { Text(stringResource(UiComponentsR.string.world_hud_detach_all_confirm_body)) },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(confirmTestTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_hud_detach_all", "Detach All")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(cancelTestTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    )
}

/** Confirmation dialog shown before deleting a recorded HUD tap macro. */
@Composable
fun DeleteHudMacroConfirmDialog(
    macroLabel: String,
    confirmTestTag: String,
    cancelTestTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.world_hud_macro_delete_confirm_title),
        text = {
            Text(
                text = stringResource(
                    UiComponentsR.string.world_hud_macro_delete_confirm_body,
                    LocaleFormatters.isolateBidi(macroLabel),
                ),
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(confirmTestTag),
            ) {
                Text(stringResource(UiComponentsR.string.world_hud_macro_delete_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(cancelTestTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    )
}
