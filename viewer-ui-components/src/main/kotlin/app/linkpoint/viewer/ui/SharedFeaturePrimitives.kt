package app.linkpoint.viewer.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class HudOverlayCornerStyle {
    CHAMFER,
    SHARP,
    ROUNDED,
}

const val SOUND_VOICE_PANEL_KEY = "voice_sheet"
const val SOUND_UI_SOUNDS_PANEL_KEY = "local_ui_sounds"
const val SOUND_NOTIFICATIONS_PANEL_KEY = "sound_notifications_panel"
const val SOUND_LOCAL_3D_PANEL_KEY = "sound_local_3d_panel"

/**
 * Subtle phosphor CRT scanline + bezel vignette overlay used by `PipBoyConsoleShell` and
 * Appearance Studio live previews when [enabled] is true.
 */
@Composable
fun CrtScanlineOverlay(
    modifier: Modifier = Modifier,
    enabled: Boolean = LocalCrtEffectsEnabled.current,
) {
    if (!enabled) return
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isLight = lp.isLight
    val lineColor = if (isLight) {
        cs.primary.copy(alpha = 0.045f)
    } else {
        lp.overlayScrim.copy(alpha = 0.14f)
    }
    val glowColor = cs.primary.copy(alpha = if (isLight) 0.03f else 0.045f)
    val vignetteEdge = if (isLight) cs.onSurface.copy(alpha = 0.06f) else lp.overlayScrim.copy(alpha = 0.22f)

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .testTag("pipboy_crt_scanline_overlay")
            .drawWithCache {
                val widthPx = size.width
                val heightPx = size.height
                val stepPx = 3.dp.toPx().roundToInt().coerceAtLeast(3)
                val strokePx = 1.dp.toPx().coerceAtLeast(1f)
                val scanlineBrush = if (widthPx >= 1f && heightPx >= 1f && stepPx >= 1) {
                    val tile = ImageBitmap(width = 1, height = stepPx)
                    val tileCanvas = ComposeCanvas(tile)
                    val linePaint = Paint().apply { color = lineColor }
                    tileCanvas.drawRect(
                        left = 0f,
                        top = 0f,
                        right = 1f,
                        bottom = strokePx.coerceAtMost(stepPx.toFloat()),
                        paint = linePaint,
                    )
                    ShaderBrush(
                        ImageShader(
                            image = tile,
                            tileModeX = TileMode.Repeated,
                            tileModeY = TileMode.Repeated,
                        ),
                    )
                } else {
                    null
                }
                val radius = maxOf(widthPx, heightPx) * 0.78f
                val vignetteBrush = if (widthPx >= 1f && heightPx >= 1f && radius > 1f) {
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to glowColor,
                            0.68f to Color.Transparent,
                            1.0f to vignetteEdge,
                        ),
                        center = Offset(widthPx * 0.5f, heightPx * 0.45f),
                        radius = radius,
                    )
                } else {
                    null
                }
                onDrawBehind {
                    if (scanlineBrush != null) {
                        drawRect(brush = scanlineBrush)
                    }
                    if (vignetteBrush != null) {
                        drawRect(brush = vignetteBrush)
                    }
                }
            },
    )
}

@Composable
fun rlvaPresetDisplayName(preset: RlvaTrustPreset): String = when (preset) {
    RlvaTrustPreset.STRICT_OWNER_ONLY -> stringResource(UiComponentsR.string.social_rlva_preset_strict_owner_only)
    RlvaTrustPreset.FURNITURE_SAFE -> stringResource(UiComponentsR.string.social_rlva_preset_furniture_safe)
    RlvaTrustPreset.ROLEPLAY_RELAY -> stringResource(UiComponentsR.string.social_rlva_preset_roleplay_relay)
    RlvaTrustPreset.CUSTOM -> stringResource(UiComponentsR.string.social_rlva_preset_custom)
}

@Composable
fun pendingInboundUploadBannerLabel(upload: PendingInboundUpload): String = when (upload) {
    is PendingInboundUpload.StagedImage ->
        stringResource(UiComponentsR.string.inbound_share_login_ready_image, upload.displayName)

    is PendingInboundUpload.StagedImageBatch ->
        pluralStringResource(
            UiComponentsR.plurals.inbound_share_login_ready_image_batch,
            upload.items.size,
            upload.items.size,
        )

    PendingInboundUpload.OpenTextureMode ->
        stringResource(UiComponentsR.string.inbound_share_login_ready_texture_mode)

    is PendingInboundUpload.SharedText ->
        stringResource(UiComponentsR.string.inbound_share_login_ready_text)

    is PendingInboundUpload.LocalTexturePromotion ->
        stringResource(UiComponentsR.string.inbound_share_login_ready_image, upload.displayName)

    is PendingInboundUpload.LocalPbrMaterialPromotion ->
        viewerStringResource("upload_pbr_pack_banner", "Ready to upload PBR pack: %1\$s", upload.displayName)

    is PendingInboundUpload.LocalMeshPromotion ->
        stringResource(UiComponentsR.string.world_local_mesh_promotion_banner, upload.displayName)
}

private val PhysicsLegendPrimColor = Color(0xFF38BDF8) // guardrail-allow-hardcoded-color: matches 3D Physics Shapes Prim fill
private val PhysicsLegendConvexHullColor = Color(0xFF0566D9) // guardrail-allow-hardcoded-color: matches 3D Physics Shapes Convex Hull fill
private val PhysicsLegendNoneColor = Color(0xFFBDA2FF) // guardrail-allow-hardcoded-color: matches 3D Physics Shapes None fill

@Composable
fun PhysicsShapesLegendRow(modifier: Modifier = Modifier) {
    val look = LocalLinkpointLook.current
    val swatchShape = look.swatchShape
    val density = look.densityTokens
    val entries = listOf(
        Triple(PhysicsLegendPrimColor, stringResource(UiComponentsR.string.world_physics_legend_prim), "prim"),
        Triple(PhysicsLegendConvexHullColor, stringResource(UiComponentsR.string.world_physics_legend_convex_hull), "convex_hull"),
        Triple(PhysicsLegendNoneColor, stringResource(UiComponentsR.string.world_physics_legend_none), "none"),
    )
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        for ((swatchColor, label, tagSuffix) in entries) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                modifier = Modifier.testTag("physics_legend_$tagSuffix"),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(swatchShape)
                        .background(swatchColor),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val ObjectUpdateLegendTerseColor = Color(0xFF3B82F6) // guardrail-allow-hardcoded-color: matches 3D Object Update Terse blip
private val ObjectUpdateLegendFullColor = Color(0xFFEF4444) // guardrail-allow-hardcoded-color: matches 3D Object Update Full blip
private val ObjectUpdateLegendKillColor = Color(0xFF22C55E) // guardrail-allow-hardcoded-color: matches 3D Object Update Kill blip
private val ObjectUpdateLegendMaterialColor = Color(0xFF06B6D4) // guardrail-allow-hardcoded-color: matches 3D Object Update Material blip

@Composable
fun ObjectUpdatesLegendRow(modifier: Modifier = Modifier) {
    val look = LocalLinkpointLook.current
    val swatchShape = look.swatchShape
    val density = look.densityTokens
    val entries = listOf(
        Triple(ObjectUpdateLegendTerseColor, stringResource(UiComponentsR.string.world_object_updates_legend_terse), "terse"),
        Triple(ObjectUpdateLegendFullColor, stringResource(UiComponentsR.string.world_object_updates_legend_full), "full"),
        Triple(ObjectUpdateLegendKillColor, stringResource(UiComponentsR.string.world_object_updates_legend_kill), "kill"),
        Triple(ObjectUpdateLegendMaterialColor, stringResource(UiComponentsR.string.world_object_updates_legend_material), "material"),
    )
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        for ((swatchColor, label, tagSuffix) in entries) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                modifier = Modifier.testTag("object_updates_legend_$tagSuffix"),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(swatchShape)
                        .background(swatchColor),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ObjectUpdatesCompactLegendPill(modifier: Modifier = Modifier) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val cs = MaterialTheme.colorScheme
    val entries = listOf(
        Triple(ObjectUpdateLegendTerseColor, stringResource(UiComponentsR.string.world_object_updates_legend_terse), "terse"),
        Triple(ObjectUpdateLegendFullColor, stringResource(UiComponentsR.string.world_object_updates_legend_full), "full"),
        Triple(ObjectUpdateLegendKillColor, stringResource(UiComponentsR.string.world_object_updates_legend_kill), "kill"),
        Triple(ObjectUpdateLegendMaterialColor, stringResource(UiComponentsR.string.world_object_updates_legend_material), "material"),
    )
    ThemedSurface(
        modifier = modifier,
        shape = look.chipShape,
        containerColor = cs.hudOverlaySurface(look),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            for ((swatchColor, label, tagSuffix) in entries) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    modifier = Modifier.testTag("world_object_updates_pill_$tagSuffix"),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(look.swatchShape)
                            .background(swatchColor),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Scope for [FocusableHorizontalStrip] providing [stripFocusableItem] so each focusable child
 * automatically scrolls into the horizontal viewport when it (or any descendant) gains focus.
 */
interface FocusableHorizontalStripScope : RowScope {
    @Composable
    fun Modifier.stripFocusableItem(): Modifier
}

/**
 * Shared focus-aware horizontally scrollable strip container for tool pills, filter chips,
 * breadcrumbs, and horizontal carousels. Groups focus traversal with [Modifier.focusGroup] and
 * ensures every focused child stays visible inside the viewport via [BringIntoViewRequester] on
 * `focusState.hasFocus` (WCAG 2.2 SC 2.4.7, SC 2.4.11).
 */
@Composable
fun FocusableHorizontalStrip(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable FocusableHorizontalStripScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    Row(
        modifier = modifier
            .focusGroup()
            .horizontalScroll(scrollState)
            .padding(contentPadding),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
    ) {
        val rowScope: RowScope = this
        val stripScope = remember(rowScope, scope) {
            object : FocusableHorizontalStripScope, RowScope by rowScope {
                @Composable
                override fun Modifier.stripFocusableItem(): Modifier {
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    return this
                        .bringIntoViewRequester(bringIntoViewRequester)
                        .onFocusChanged { focusState ->
                            if (focusState.hasFocus) {
                                val _ = scope.launch { bringIntoViewRequester.bringIntoView() }
                            }
                        }
                }
            }
        }
        stripScope.content()
    }
}

/** Returns the Material icon representing [app.linkpoint.core.tools.PresenceStatus]. */
fun app.linkpoint.core.tools.PresenceStatus.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    app.linkpoint.core.tools.PresenceStatus.ONLINE -> app.linkpoint.viewer.theme.LinkpointIcons.Status.CheckCircle
    app.linkpoint.core.tools.PresenceStatus.AWAY -> app.linkpoint.viewer.theme.LinkpointIcons.Status.PresenceAway
    app.linkpoint.core.tools.PresenceStatus.BUSY -> app.linkpoint.viewer.theme.LinkpointIcons.Status.DoNotDisturb
}
