package app.linkpoint.wear

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.wear.compose.material3.Text
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.linkpoint.compose.testsupport.LayoutInteractionMode
import app.linkpoint.compose.testsupport.LayoutInvariantCore
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.complication.LinkpointComplicationService
import app.linkpoint.wear.complication.buildLinkpointComplicationData
import app.linkpoint.wear.complication.resolveComplicationIconRes
import app.linkpoint.wear.tile.ACTION_TOGGLE_AWAY
import app.linkpoint.wear.tile.ACTION_TOGGLE_VOICE_MUTE
import app.linkpoint.wear.tile.TILE_ICON_AWAY_ID
import app.linkpoint.wear.tile.TILE_ICON_CAMERA_ID
import app.linkpoint.wear.tile.TILE_ICON_SYNC_ID
import app.linkpoint.wear.tile.TILE_ICON_VOICE_ID
import app.linkpoint.wear.tile.buildLinkpointTileLayout
import app.linkpoint.wear.tile.mapWearTileModel
import app.linkpoint.wear.ui.LinkpointWearTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearTileAndComplicationSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun buildDeviceParams(
        viewportDp: Int,
        fontScale: Float = 1.0f,
    ): DeviceParametersBuilders.DeviceParameters = DeviceParametersBuilders.DeviceParameters.Builder()
        .setScreenWidthDp(viewportDp)
        .setScreenHeightDp(viewportDp)
        .setScreenDensity(2.0f)
        .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
        .setFontScale(fontScale)
        .build()

    @Test
    fun tileQuickActionsAdaptToIconOnlyOn192dpRoundAndShowLabelsOn227dpRound() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 6,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
            updatedAtMs = FIXED_NOW_MS,
        )
        val model = mapWearTileModel(snapshot, nowMs = FIXED_NOW_MS)
        val voiceLabel = context.getString(model.voiceActionLabelRes)
        val awayLabel = context.getString(model.awayActionLabelRes)

        val narrowLayout = buildLinkpointTileLayout(context, model, buildDeviceParams(192, 1.0f))
        assertTrue(
            "Expected voice and away quick actions in a horizontal Row on 192dp round viewport",
            containsHorizontalQuickActions(narrowLayout),
        )
        val narrowTexts = collectTexts(narrowLayout)
        assertTrue(
            "Expected icon-only compactButtons (no inline text labels) on 192dp round viewport, got $narrowTexts",
            voiceLabel !in narrowTexts && awayLabel !in narrowTexts,
        )

        val largeFontWideLayout = buildLinkpointTileLayout(context, model, buildDeviceParams(227, 1.3f))
        val largeFontTexts = collectTexts(largeFontWideLayout)
        assertTrue(
            "Expected icon-only compactButtons at 1.3x font scale, got $largeFontTexts",
            voiceLabel !in largeFontTexts && awayLabel !in largeFontTexts,
        )

        val wideLayout = buildLinkpointTileLayout(context, model, buildDeviceParams(227, 1.0f))
        assertTrue(
            "Expected voice and away quick actions in a horizontal Row on 227dp round at 1.0x font scale",
            containsHorizontalQuickActions(wideLayout),
        )
        val wideTexts = collectTexts(wideLayout)
        assertTrue(
            "Expected labeled compactButtons on 227dp round at 1.0x font scale, got $wideTexts",
            voiceLabel in wideTexts && awayLabel in wideTexts,
        )
    }

    @Test
    fun renderedTile192dpAnd227dpRoundPassInvariantsAndSnapshots() {
        val cases = listOf(
            Triple(
                "wear_tile_connected_active_192dp",
                192,
                WearPresenceSnapshot(
                    connected = true,
                    regionName = "Ahern",
                    onlineFriendsCount = 6,
                    unreadImCount = 2,
                    voiceActive = true,
                    voiceMuted = false,
                    presenceStatus = PresenceStatus.ONLINE,
                    updatedAtMs = FIXED_NOW_MS,
                ),
            ),
            Triple(
                "wear_tile_connected_inactive_voice_192dp",
                192,
                WearPresenceSnapshot(
                    connected = true,
                    regionName = "Morris",
                    onlineFriendsCount = 3,
                    unreadImCount = 0,
                    voiceActive = false,
                    voiceMuted = false,
                    presenceStatus = PresenceStatus.AWAY,
                    updatedAtMs = FIXED_NOW_MS,
                ),
            ),
            Triple(
                "wear_tile_offline_192dp",
                192,
                WearPresenceSnapshot.OFFLINE.copy(updatedAtMs = FIXED_NOW_MS),
            ),
            Triple(
                "wear_tile_connected_active_227dp",
                227,
                WearPresenceSnapshot(
                    connected = true,
                    regionName = "Ahern",
                    onlineFriendsCount = 6,
                    unreadImCount = 2,
                    voiceActive = true,
                    voiceMuted = false,
                    presenceStatus = PresenceStatus.ONLINE,
                    updatedAtMs = FIXED_NOW_MS,
                ),
            ),
        )

        var activeTile by mutableStateOf<Triple<String, Int, LayoutElementBuilders.LayoutElement>?>(null)
        composeRule.setContent {
            val current = activeTile
            if (current != null) {
                val (id, viewportDp, layout) = current
                LinkpointWearTheme {
                    Box(
                        modifier = Modifier
                            .size(viewportDp.dp)
                            .clip(CircleShape)
                            .background(Color.Black)
                            .testTag("wear_tile_host_$id"),
                        contentAlignment = Alignment.Center,
                    ) {
                        RenderProtoLayoutElement(layout)
                    }
                }
            }
        }

        for ((id, viewportDp, snapshot) in cases) {
            val model = mapWearTileModel(snapshot, nowMs = FIXED_NOW_MS)
            val layout = buildLinkpointTileLayout(context, model, buildDeviceParams(viewportDp))
            activeTile = Triple(id, viewportDp, layout)
            composeRule.waitForIdle()

            val violations = LayoutInvariantCore.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = id,
                surfaceDisplayName = "LinkpointTileService($id)",
                configName = "round_${viewportDp}dp_1x",
                viewportWidthDp = viewportDp.toFloat(),
                viewportHeightDp = viewportDp.toFloat(),
                interactionMode = LayoutInteractionMode.TOUCH,
                checkMidWordWrap = true,
                hostRootTagPrefixes = listOf("wear_tile_host_"),
            )
            assertTrue(
                "Expected zero layout invariant violations for $id, got ${violations.size}:\n" +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )

            composeRule.onNodeWithTag("wear_tile_host_$id")
                .captureRoboImage("src/test/snapshots/$id.png")
        }
    }

    @Test
    fun renderedComplicationPreviewsPassInvariantsAndSnapshots() {
        val service = Robolectric.setupService(LinkpointComplicationService::class.java)
        val serviceShortPreview = service.getPreviewData(ComplicationType.SHORT_TEXT)
        assertNotNull(serviceShortPreview)

        val complicationCases = listOf(
            Triple(
                "wear_complication_short_unread_im",
                ComplicationType.SHORT_TEXT,
                WearPresenceSnapshot(
                    connected = true,
                    regionName = "Ahern",
                    onlineFriendsCount = 5,
                    unreadImCount = 3,
                    updatedAtMs = FIXED_NOW_MS,
                ),
            ),
            Triple(
                "wear_complication_long_friends",
                ComplicationType.LONG_TEXT,
                WearPresenceSnapshot(
                    connected = true,
                    regionName = "Ahern",
                    onlineFriendsCount = 8,
                    unreadImCount = 0,
                    updatedAtMs = FIXED_NOW_MS,
                ),
            ),
            Triple(
                "wear_complication_ranged_unread_im",
                ComplicationType.RANGED_VALUE,
                WearPresenceSnapshot(
                    connected = true,
                    regionName = "Ahern",
                    onlineFriendsCount = 4,
                    unreadImCount = 12,
                    updatedAtMs = FIXED_NOW_MS,
                ),
            ),
            Triple(
                "wear_complication_short_offline",
                ComplicationType.SHORT_TEXT,
                WearPresenceSnapshot.OFFLINE,
            ),
        )

        var activeComplication by mutableStateOf<Triple<String, ComplicationData, Int>?>(null)
        composeRule.setContent {
            val current = activeComplication
            if (current != null) {
                val (id, data, iconRes) = current
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.0f),
                ) {
                    LinkpointWearTheme {
                        Box(
                            modifier = Modifier
                                .size(192.dp)
                                .clip(CircleShape)
                                .background(Color.Black)
                                .testTag("wear_complication_host_$id"),
                            contentAlignment = Alignment.Center,
                        ) {
                            RenderComplicationPreview(
                                data = data,
                                iconRes = iconRes,
                            )
                        }
                    }
                }
            }
        }

        for ((id, type, snapshot) in complicationCases) {
            val data = buildLinkpointComplicationData(context, type, snapshot, tapAction = null)
            assertNotNull("Expected ComplicationData for $id", data)
            val iconRes = resolveComplicationIconRes(snapshot)
            assertEquals(type, data!!.type)

            activeComplication = Triple(id, data, iconRes)
            composeRule.waitForIdle()

            val violations = LayoutInvariantCore.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = id,
                surfaceDisplayName = "LinkpointComplicationService($id)",
                configName = "round_192dp_1x",
                viewportWidthDp = 192f,
                viewportHeightDp = 192f,
                interactionMode = LayoutInteractionMode.TOUCH,
                checkMidWordWrap = true,
                hostRootTagPrefixes = listOf("wear_complication_host_"),
            )
            assertTrue(
                "Expected zero layout invariant violations for $id, got ${violations.size}:\n" +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )

            composeRule.onNodeWithTag("wear_complication_host_$id")
                .captureRoboImage("src/test/snapshots/$id.png")
        }
    }

    @Composable
    private fun RenderComplicationPreview(
        data: ComplicationData,
        iconRes: Int,
    ) {
        val now = Instant.ofEpochMilli(FIXED_NOW_MS)
        when (data) {
            is ShortTextComplicationData -> {
                Column(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1A222D))
                        .border(1.dp, Color(0xFF3E4C5E), CircleShape)
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Image(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(Color.White),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = data.text.getTextAt(context.resources, now).toString(),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    data.title?.let { title ->
                        Text(
                            text = title.getTextAt(context.resources, now).toString(),
                            color = Color(0xFFB0BEC5),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            is LongTextComplicationData -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF1A222D))
                        .border(1.dp, Color(0xFF3E4C5E), RoundedCornerShape(24.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Image(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(Color.White),
                        modifier = Modifier.size(16.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        data.title?.let { title ->
                            Text(
                                text = title.getTextAt(context.resources, now).toString(),
                                color = Color(0xFF81D4FA),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = data.text.getTextAt(context.resources, now).toString(),
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            is RangedValueComplicationData -> {
                val fraction = if (data.max > data.min) {
                    ((data.value - data.min) / (data.max - data.min)).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    modifier = Modifier.size(104.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawArc(
                            color = Color(0xFF2B3644),
                            startAngle = 135f,
                            sweepAngle = 270f,
                            useCenter = false,
                            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                        )
                        drawArc(
                            color = Color(0xFF4FC3F7),
                            startAngle = 135f,
                            sweepAngle = 270f * fraction,
                            useCenter = false,
                            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Image(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(Color.White),
                            modifier = Modifier.size(16.dp),
                        )
                        data.text?.let { txt ->
                            Text(
                                text = txt.getTextAt(context.resources, now).toString(),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        data.title?.let { title ->
                            Text(
                                text = title.getTextAt(context.resources, now).toString(),
                                color = Color(0xFFB0BEC5),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            else -> Unit
        }
    }

    @Composable
    private fun RenderProtoLayoutElement(
        element: LayoutElementBuilders.LayoutElement,
        extraModifier: Modifier = Modifier,
    ) {
        when (element) {
            is LayoutElementBuilders.Column -> {
                val baseModifier = applyProtoModifiers(extraModifier, element.modifiers)
                val horiz = when (element.horizontalAlignment?.value) {
                    LayoutElementBuilders.HORIZONTAL_ALIGN_START -> Alignment.Start
                    LayoutElementBuilders.HORIZONTAL_ALIGN_END -> Alignment.End
                    else -> Alignment.CenterHorizontally
                }
                Column(
                    modifier = baseModifier,
                    horizontalAlignment = horiz,
                    verticalArrangement = Arrangement.Center,
                ) {
                    for (child in element.contents) {
                        val childMod = if (hasExpandedHeight(child)) Modifier.weight(1f) else Modifier
                        RenderProtoLayoutElement(child, childMod)
                    }
                }
            }

            is LayoutElementBuilders.Row -> {
                val baseModifier = applyProtoModifiers(extraModifier, element.modifiers)
                val vert = when (element.verticalAlignment?.value) {
                    LayoutElementBuilders.VERTICAL_ALIGN_TOP -> Alignment.Top
                    LayoutElementBuilders.VERTICAL_ALIGN_BOTTOM -> Alignment.Bottom
                    else -> Alignment.CenterVertically
                }
                Row(
                    modifier = baseModifier,
                    verticalAlignment = vert,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    for (child in element.contents) {
                        val childMod = if (hasExpandedWidth(child)) Modifier.weight(1f) else Modifier
                        RenderProtoLayoutElement(child, childMod)
                    }
                }
            }

            is LayoutElementBuilders.Box -> {
                var boxModifier = applyProtoModifiers(extraModifier, element.modifiers)
                val wProp = element.width
                if (wProp is DimensionBuilders.DpProp) {
                    boxModifier = boxModifier.width(wProp.value.dp)
                } else if (wProp is DimensionBuilders.ExpandedDimensionProp) {
                    boxModifier = boxModifier.fillMaxWidth()
                }
                val hProp = element.height
                if (hProp is DimensionBuilders.DpProp) {
                    boxModifier = boxModifier.height(hProp.value.dp)
                }
                Box(
                    modifier = boxModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    for (child in element.contents) {
                        RenderProtoLayoutElement(child)
                    }
                }
            }

            is LayoutElementBuilders.Spacer -> {
                val wDp = (element.width as? DimensionBuilders.DpProp)?.value ?: 0f
                val hDp = (element.height as? DimensionBuilders.DpProp)?.value ?: 0f
                Spacer(modifier = Modifier.size(width = wDp.dp, height = hDp.dp))
            }

            is LayoutElementBuilders.Text -> {
                val textStr = element.text?.value.orEmpty()
                val argb = element.fontStyle?.color?.argb ?: 0xFFFFFFFF.toInt()
                val spSize = element.fontStyle?.size?.value?.takeIf { it > 0f } ?: 12f
                val clampedSp = spSize.coerceIn(10f, 15f)
                val maxLines = element.maxLines?.value?.takeIf { it > 0 } ?: 2
                Text(
                    text = textStr,
                    color = Color(argb),
                    fontSize = clampedSp.sp,
                    lineHeight = (clampedSp + 2f).sp,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }

            is LayoutElementBuilders.Image -> {
                val resId = resolveTileDrawableRes(element.resourceId?.value)
                val tint = element.colorFilter?.tint?.argb
                if (resId != null) {
                    Image(
                        painter = painterResource(resId),
                        contentDescription = null,
                        colorFilter = tint?.let { ColorFilter.tint(Color(it)) },
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            else -> Unit
        }
    }

    private fun applyProtoModifiers(
        modifier: Modifier,
        protoModifiers: androidx.wear.protolayout.ModifiersBuilders.Modifiers?,
    ): Modifier {
        if (protoModifiers == null) return modifier
        var result = modifier
        val clickableId = protoModifiers.clickable?.id
        if (!clickableId.isNullOrBlank()) {
            result = result
                .widthIn(min = 48.dp)
                .heightIn(min = 48.dp)
                .clickable(onClick = {})
                .semantics(mergeDescendants = true) {}
                .testTag("tile_action_$clickableId")
        }
        val bg = protoModifiers.background
        if (bg != null) {
            val radius = (bg.corner?.radius?.value ?: 16f).coerceAtLeast(0f).dp
            val shape = RoundedCornerShape(radius)
            result = result.clip(shape)
            bg.color?.argb?.let { argb ->
                result = result.background(Color(argb), shape)
            }
            protoModifiers.border?.let { border ->
                val widthDp = border.width?.value ?: 0f
                val colorArgb = border.color?.argb
                if (widthDp > 0f && colorArgb != null) {
                    result = result.border(widthDp.dp, Color(colorArgb), shape)
                }
            }
        }
        protoModifiers.padding?.let { pad ->
            val start = (pad.start?.value ?: 0f).coerceAtMost(12f).dp
            val end = (pad.end?.value ?: 0f).coerceAtMost(12f).dp
            val top = (pad.top?.value ?: 0f).coerceAtMost(8f).dp
            val bottom = (pad.bottom?.value ?: 0f).coerceAtMost(8f).dp
            if (start > 0.dp || end > 0.dp || top > 0.dp || bottom > 0.dp) {
                result = result.padding(start = start, end = end, top = top, bottom = bottom)
            }
        }
        return result
    }

    private fun hasExpandedHeight(element: LayoutElementBuilders.LayoutElement): Boolean = when (element) {
        is LayoutElementBuilders.Box -> element.height is DimensionBuilders.ExpandedDimensionProp
        is LayoutElementBuilders.Column -> element.height is DimensionBuilders.ExpandedDimensionProp
        is LayoutElementBuilders.Row -> element.height is DimensionBuilders.ExpandedDimensionProp
        else -> false
    }

    private fun hasExpandedWidth(element: LayoutElementBuilders.LayoutElement): Boolean = when (element) {
        is LayoutElementBuilders.Box -> element.width is DimensionBuilders.ExpandedDimensionProp
        is LayoutElementBuilders.Column -> element.width is DimensionBuilders.ExpandedDimensionProp
        is LayoutElementBuilders.Row -> element.width is DimensionBuilders.ExpandedDimensionProp
        else -> false
    }

    private fun resolveTileDrawableRes(resourceId: String?): Int? = when (resourceId) {
        TILE_ICON_VOICE_ID -> R.drawable.ic_wear_tile_action_voice
        TILE_ICON_AWAY_ID -> R.drawable.ic_wear_tile_action_away
        TILE_ICON_CAMERA_ID -> R.drawable.ic_wear_tile_action_camera
        TILE_ICON_SYNC_ID -> R.drawable.ic_wear_tile_action_sync
        else -> null
    }

    private fun collectClickableIds(element: LayoutElementBuilders.LayoutElement): Set<String> {
        val ids = mutableSetOf<String>()
        fun visit(el: LayoutElementBuilders.LayoutElement) {
            val id = when (el) {
                is LayoutElementBuilders.Column -> el.modifiers?.clickable?.id
                is LayoutElementBuilders.Row -> el.modifiers?.clickable?.id
                is LayoutElementBuilders.Box -> el.modifiers?.clickable?.id
                else -> null
            }
            if (!id.isNullOrBlank()) ids += id
            val children = when (el) {
                is LayoutElementBuilders.Column -> el.contents
                is LayoutElementBuilders.Row -> el.contents
                is LayoutElementBuilders.Box -> el.contents
                else -> emptyList()
            }
            children.forEach(::visit)
        }
        visit(element)
        return ids
    }

    private fun collectTexts(element: LayoutElementBuilders.LayoutElement): Set<String> {
        val texts = mutableSetOf<String>()
        fun visit(el: LayoutElementBuilders.LayoutElement) {
            if (el is LayoutElementBuilders.Text) {
                el.text?.value?.let(texts::add)
            }
            val children = when (el) {
                is LayoutElementBuilders.Column -> el.contents
                is LayoutElementBuilders.Row -> el.contents
                is LayoutElementBuilders.Box -> el.contents
                else -> emptyList()
            }
            children.forEach(::visit)
        }
        visit(element)
        return texts
    }

    private fun containsHorizontalQuickActions(element: LayoutElementBuilders.LayoutElement): Boolean {
        if (element is LayoutElementBuilders.Row) {
            val hasVoiceChild = element.contents.any { ACTION_TOGGLE_VOICE_MUTE in collectClickableIds(it) }
            val hasAwayChild = element.contents.any { ACTION_TOGGLE_AWAY in collectClickableIds(it) }
            if (hasVoiceChild && hasAwayChild) return true
            return element.contents.any(::containsHorizontalQuickActions)
        }
        val children = when (element) {
            is LayoutElementBuilders.Column -> element.contents
            is LayoutElementBuilders.Box -> element.contents
            else -> emptyList()
        }
        return children.any(::containsHorizontalQuickActions)
    }

    private companion object {
        const val FIXED_NOW_MS: Long = 1_700_000_000_000L
    }
}
