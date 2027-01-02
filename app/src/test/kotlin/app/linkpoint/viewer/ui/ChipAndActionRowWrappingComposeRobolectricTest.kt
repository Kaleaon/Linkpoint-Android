package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactLink
import app.linkpoint.core.tools.LinkService
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose layout regression tests verifying that the six migrated
 * [app.linkpoint.viewer.ui.components.ThemedFlowActionRow] chip and action rows wrap cleanly
 * at `360.dp` width under [DensityProfile.COMFORTABLE], `1.3f` font scale, localized labels
 * (Italian, French, Spanish, Arabic), and multi-link contact cards without clipping or overlap,
 * while maintaining `>= 48.dp` touch target height.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class ChipAndActionRowWrappingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val comfortableLayout = LayoutPacks.ALL.first {
        it.densityProfile == DensityProfile.COMFORTABLE
    }

    @Test
    fun poseCaptureDialogModeChipsAndCameraButtonWrapWithoutClippingAt360DpComfortableItalian() {
        RuntimeEnvironment.setQualifiers("+it")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    PoseCaptureDialog(
                        onLandmarksCaptured = { _, _ -> },
                        onFaceCaptured = { _, _ -> },
                        onDismiss = {},
                        hasCameraHardwareOverride = true,
                        cameraPermissionGrantedOverride = true,
                        liveCameraPreviewOverride = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "poser_capture_mode_body",
            "poser_capture_mode_face",
            "poser_capture_camera_switch_button",
        )
        val boundsByTag = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertWithinBoundsAndMinTouchHeight(tag, node, maxRight = 360.dp)
        }
        assertNoOverlappingBounds(boundsByTag)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun wardrobeLayerPickerActionButtonsWrapWithoutClippingAt360DpComfortableFrench() {
        RuntimeEnvironment.setQualifiers("+fr")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val jacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Velvet Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
        )
        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            ),
            items = mapOf(clothingId to listOf(jacket)),
            loaded = setOf(rootId, clothingId),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    WardrobeLayerPickerSheet(
                        host = host,
                        initialSlot = null,
                        initialCategory = LayerManagerCategory.ALL,
                        wornWearableIds = emptySet(),
                        attachedIds = emptySet(),
                        onWearItem = { _, _ -> },
                        onDismiss = {},
                        filterDispatcher = Dispatchers.Unconfined,
                    )
                }
            }
        }
        val replaceTag = "bom_pick_replace_${jacket.id}"
        val addTag = "bom_pick_add_${jacket.id}"
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(replaceTag).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag(addTag).fetchSemanticsNodes().isNotEmpty()
        }

        val boundsByTag = listOf(replaceTag, addTag).associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertWithinBoundsAndMinTouchHeight(tag, node, maxRight = 360.dp)
        }
        assertNoOverlappingBounds(boundsByTag)
    }

    @Test
    fun phototoolsCaptureModeChipsWrapWithoutClippingAt360DpComfortableItalian() {
        RuntimeEnvironment.setQualifiers("+it")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .fillMaxSize()
                            .testTag("wrap_viewport"),
                    ) {
                        PhototoolsDrawer(host = app.host, cameraRig = CameraRig())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewport = composeRule.onNodeWithTag("wrap_viewport").getUnclippedBoundsInRoot()
        val tags = listOf(
            "phototools_mode_photo",
            "phototools_mode_video",
            "phototools_mode_lens",
        )
        tags.forEach { tag ->
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        val boundsByTag = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            assertWithinBoundsAndMinTouchHeight(tag, node, minLeft = viewport.left, maxRight = viewport.right)
        }
        assertNoOverlappingBounds(boundsByTag)
    }

    @Test
    fun worldActionSheetRenderOverrideChipsWrapWithoutClippingAt360DpComfortableSpanish() {
        RuntimeEnvironment.setQualifiers("+es")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val avatarId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val avatarObj = SimObject(
            localId = 500L,
            fullId = avatarId,
            parentId = 0L,
            ownerId = avatarId,
            position = Vec3(128f, 128f, 25f),
        )
        val hit = PickHit(
            obj = avatarObj,
            distance = 4.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = avatarId,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .fillMaxSize()
                            .testTag("wrap_viewport"),
                    ) {
                        WorldActionSheet(
                            host = app.host,
                            hit = hit,
                            avatarComplexity = null,
                            onFocusCamera = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val accordion = composeRule.onNodeWithTag("world_action_accordion_render_override")
        val _ = accordion.performScrollTo().assertIsDisplayed()
        val _ = accordion.performClick()
        composeRule.waitForIdle()

        val viewport = composeRule.onNodeWithTag("wrap_viewport").getUnclippedBoundsInRoot()
        val tags = listOf(
            "avatar_override_auto",
            "avatar_override_always_render",
            "avatar_override_always_jellydoll",
        )
        tags.forEach { tag ->
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        val boundsByTag = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            assertWithinBoundsAndMinTouchHeight(tag, node, minLeft = viewport.left, maxRight = viewport.right)
        }
        assertNoOverlappingBounds(boundsByTag)
    }

    @Test
    fun assetBlacklistScopeChipsWrapWithoutClippingAt360DpComfortableSpanish() {
        assertAssetBlacklistScopeChipsWrapWithoutClipping("+es")
    }

    @Test
    fun assetBlacklistScopeChipsWrapWithoutClippingAt360DpComfortableArabic() {
        assertAssetBlacklistScopeChipsWrapWithoutClipping("+ar")
    }

    private fun assertAssetBlacklistScopeChipsWrapWithoutClipping(localeQualifier: String) {
        RuntimeEnvironment.setQualifiers(localeQualifier)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .fillMaxSize()
                            .testTag("wrap_viewport"),
                    ) {
                        AssetBlacklistScreen(host = app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewport = composeRule.onNodeWithTag("wrap_viewport").getUnclippedBoundsInRoot()
        val tags = listOf(
            "blacklist_scope_all",
            "blacklist_scope_temporary",
            "blacklist_scope_permanent",
        )
        val boundsByTag = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertWithinBoundsAndMinTouchHeight(tag, node, minLeft = viewport.left, maxRight = viewport.right)
        }
        assertNoOverlappingBounds(boundsByTag)
    }

    @Test
    fun contactsScreenMultiLinkChipsWrapAcrossMultipleLinesWithin360DpComfortable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val contactId = UUID.randomUUID().toString()
        val linkLabels = listOf(
            "Portfolio",
            "Marketplace",
            "Flickr Gallery",
            "Blog Archive",
            "Design Studio",
            "Community Hub",
        )
        val contact = Contact(
            id = contactId,
            name = "Multi Link Resident",
            links = linkLabels.mapIndexed { idx, label ->
                ContactLink(LinkService.WEB, label, "https://example.com/link-$idx")
            },
            savedAt = 1_000L,
            updatedAt = 1_000L,
        )

        app.host.saveContact(contact)
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                        Box(
                            modifier = Modifier
                                .width(360.dp)
                                .fillMaxSize()
                                .testTag("wrap_viewport"),
                        ) {
                            ContactsScreen(host = app.host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val viewport = composeRule.onNodeWithTag("wrap_viewport").getUnclippedBoundsInRoot()
            val boundsByLabel = linkLabels.associateWith { label ->
                val node = composeRule.onNode(
                    hasText(label) and hasClickAction() and !hasText("Multi Link Resident"),
                )
                val _ = node.assertIsDisplayed()
                assertWithinBoundsAndMinTouchHeight(
                    label = label,
                    node = node,
                    minLeft = viewport.left,
                    maxRight = viewport.right,
                )
            }
            assertNoOverlappingBounds(boundsByLabel)

            val distinctRowTops = boundsByLabel.values.map { (it.top.value / 4f).toInt() }.toSet()
            assertTrue(
                "Expected 6 contact link chips to wrap across multiple lines at 360dp, got row tops=${boundsByLabel.mapValues { it.value.top }}",
                distinctRowTops.size >= 2,
            )
        } finally {
            app.host.deleteContact(contactId)
        }
    }

    private fun assertWithinBoundsAndMinTouchHeight(
        label: String,
        node: SemanticsNodeInteraction,
        minLeft: Dp = 0.dp,
        maxRight: Dp = 360.dp,
    ): DpRect {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("Expected $label width > 0.dp, was ${bounds.width}", bounds.width > 0.dp)
        assertTrue(
            "Expected $label height >= 48.dp (WCAG 2.2 SC 2.5.8), was ${bounds.height}",
            bounds.height >= 48.dp - 0.5.dp,
        )
        assertTrue(
            "Expected $label left (${bounds.left}) >= $minLeft",
            bounds.left >= minLeft - 0.5.dp,
        )
        assertTrue(
            "Expected $label right (${bounds.right}) <= $maxRight",
            bounds.right <= maxRight + 0.5.dp,
        )
        return bounds
    }

    private fun assertNoOverlappingBounds(boundsByTag: Map<String, DpRect>) {
        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (labelA, rectA) = entries[i]
                val (labelB, rectB) = entries[j]
                val horizontalOverlap = rectA.left < rectB.right - 0.5.dp && rectB.left < rectA.right - 0.5.dp
                val verticalOverlap = rectA.top < rectB.bottom - 0.5.dp && rectB.top < rectA.bottom - 0.5.dp
                assertTrue(
                    "Expected $labelA ($rectA) and $labelB ($rectB) not to overlap",
                    !(horizontalOverlap && verticalOverlap),
                )
            }
        }
    }
}
