package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.LindenLedgerController
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.ZoneId
import java.util.Locale
import kotlin.math.floor
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

data class ComposerDictationTestHooks(
    val isAvailable: Boolean,
    val controllerFactory: () -> ChatVoiceDictationController,
)

val LocalComposerDictationTestHooks =
    staticCompositionLocalOf<ComposerDictationTestHooks?> { null }

fun validatedExternalParcelMediaUrl(url: String): String? {
    val trimmed = url.trim()
    return if (StreamUrlResolver.isPlayableHttpUrl(trimmed)) trimmed else null
}

data class BlacklistDisplayRow(
    val entry: AssetBlacklistEntry,
    val isPermanent: Boolean,
)

fun formatBlacklistTimestamp(
    timestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = if (timestampMs <= 0L) {
    "—"
} else {
    runCatching {
        LocaleFormatters.formatLocalizedDateTime(
            timestampMs = timestampMs,
            zoneId = zoneId,
            locale = locale,
        )
    }.getOrDefault("—")
}

/** Localized region-rating label; English resources are byte-identical to core labels. */
@Composable
fun localizedRegionRatingLabel(kind: RegionRatingKind): String = stringResource(
    when (kind) {
        RegionRatingKind.GENERAL -> UiComponentsR.string.world_map_sim_rating_general
        RegionRatingKind.MODERATE -> UiComponentsR.string.world_map_sim_rating_moderate
        RegionRatingKind.ADULT -> UiComponentsR.string.world_map_sim_rating_adult
        RegionRatingKind.OFFLINE -> UiComponentsR.string.world_map_sim_status_offline
        RegionRatingKind.WATER -> UiComponentsR.string.world_map_sim_status_water
        RegionRatingKind.UNKNOWN -> UiComponentsR.string.world_map_sim_rating_unknown
    },
)

const val AREA_SEARCH_DEBOUNCE_MS = 150L
val DEFAULT_AREA_SEARCH_REFERENCE_POS = Vec3(128f, 128f, 30f)

private fun normalizeZero(value: Float): Float = if (value == 0f) 0f else value

/** Quantizes a world position to a 1.0 m grid so sub-meter movement does not trigger recomposition or re-search. */
fun quantizePosition1m(pos: Vec3?): Vec3? = pos?.let {
    Vec3(
        x = normalizeZero(floor(it.x)),
        y = normalizeZero(floor(it.y)),
        z = normalizeZero(floor(it.z)),
    )
}

/** Emits 1.0 m quantized world positions, suppressing sub-meter jitter via [distinctUntilChanged]. */
fun Flow<Vec3?>.quantizedPosition1m(
    defaultPosition: Vec3 = DEFAULT_AREA_SEARCH_REFERENCE_POS,
): Flow<Vec3> = map { pos -> quantizePosition1m(pos) ?: defaultPosition }.distinctUntilChanged()

/** Collects [agentPositionFlow] quantized to a 1.0 m grid without recomposing on sub-meter updates. */
@Composable
fun rememberQuantizedAgentPosition(
    agentPositionFlow: StateFlow<Vec3?>,
    defaultPosition: Vec3 = DEFAULT_AREA_SEARCH_REFERENCE_POS,
): State<Vec3> {
    val initial = remember(agentPositionFlow, defaultPosition) {
        quantizePosition1m(agentPositionFlow.value) ?: defaultPosition
    }
    val quantizedFlow = remember(agentPositionFlow, defaultPosition) {
        agentPositionFlow.quantizedPosition1m(defaultPosition)
    }
    return quantizedFlow.collectAsStateWithLifecycle(initialValue = initial)
}

/**
 * Debounces updates to [value] by [delayMillis] while publishing the initial value immediately
 * so first composition is not delayed.
 */
@Composable
fun <T> rememberDebouncedValue(
    value: T,
    delayMillis: Long = AREA_SEARCH_DEBOUNCE_MS,
): State<T> {
    val debounced = remember { mutableStateOf(value) }
    LaunchedEffect(value, delayMillis) {
        if (debounced.value != value) {
            delay(delayMillis)
            debounced.value = value
        }
    }
    return debounced
}

/**
 * Collects [LindenLedgerController.ledgerEntries] while binding the panel open/close lifecycle so
 * disk hydration triggers on demand and aggressive memory trims preserve the open panel.
 */
@Composable
fun rememberHydratedLindenLedgerEntries(
    ledger: LindenLedgerController,
): State<List<PaymentNotice>> {
    DisposableEffect(ledger) {
        ledger.onPanelOpened()
        onDispose { ledger.onPanelClosed() }
    }
    return ledger.ledgerEntries.collectAsStateWithLifecycle()
}

enum class GroupDetailTab {
    OVERVIEW,
    NOTICES,
    MEMBERS,
    ROLES,
    BANS,
    LAND_AND_MONEY,
    EXPERIENCES,
}

@Composable
fun rememberPendingGroupLandTab(
    host: ViewerHost,
    groups: List<GroupInfo>,
    activeSubView: String,
    selectedGroup: GroupInfo?,
    onSelectGroup: (GroupInfo) -> Unit,
): GroupDetailTab {
    var pendingTab by remember { mutableStateOf<GroupDetailTab?>(null) }
    val pendingGroupLandNav by host.pendingGroupLandNavigation.collectAsStateWithLifecycle()
    val pendingGroupNoticesNav by host.pendingGroupNoticesNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(pendingGroupLandNav, groups) {
        val request = pendingGroupLandNav ?: return@LaunchedEffect
        val target = groups.firstOrNull { it.id == request.second } ?: return@LaunchedEffect
        if (activeSubView != "groups") {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")
        }
        onSelectGroup(target)
        pendingTab = GroupDetailTab.LAND_AND_MONEY
        if (host.pendingGroupLandNavigation.value?.first == request.first) {
            host.pendingGroupLandNavigation.value = null
        }
    }
    LaunchedEffect(pendingGroupNoticesNav, groups) {
        val request = pendingGroupNoticesNav ?: return@LaunchedEffect
        val target = groups.firstOrNull { it.id == request.second } ?: return@LaunchedEffect
        if (activeSubView != "groups") {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")
        }
        onSelectGroup(target)
        pendingTab = GroupDetailTab.NOTICES
        if (host.pendingGroupNoticesNavigation.value?.first == request.first) {
            host.pendingGroupNoticesNavigation.value = null
        }
    }
    LaunchedEffect(selectedGroup) {
        if (selectedGroup == null) {
            pendingTab = null
        }
    }
    return pendingTab ?: GroupDetailTab.OVERVIEW
}
