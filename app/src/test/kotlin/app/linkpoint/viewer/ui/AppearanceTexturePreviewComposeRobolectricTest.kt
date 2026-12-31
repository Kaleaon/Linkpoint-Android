package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AppearanceTexturePreviewComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun solidRgbaBytes(size: Int, r: Int, g: Int, b: Int, a: Int = 255): ByteArray {
        val out = ByteArray(size * size * 4)
        var i = 0
        while (i < out.size) {
            out[i] = r.toByte()
            out[i + 1] = g.toByte()
            out[i + 2] = b.toByte()
            out[i + 3] = a.toByte()
            i += 4
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: app.linkpoint.core.ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = app.linkpoint.core.ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply {
                isAccessible = true
            }
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
            val flow = field.get(store) as kotlinx.coroutines.flow.MutableStateFlow<T>
            flow.value = value
            return
        }
        val field = app.linkpoint.core.ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as kotlinx.coroutines.flow.MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun populatedSlotShowsDecodedThumbnailUnsetSlotShowsPlaceholderAndPickerRendersThumbnails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        val previousInv = host.session.inventory.value

        val (skinTexEntry, _) = host.session.localTextures.register(
            displayName = "test_skin_head",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 210, g = 140, b = 100),
            hasAlpha = false,
        )
        val (pickerTexEntry, _) = host.session.localTextures.register(
            displayName = "test_picker_fabric",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 40, g = 180, b = 220),
            hasAlpha = false,
        )

        val skinItemId = UUID.fromString("aaaaaaaa-0001-4001-8001-000000000001")
        val invItemId = UUID.fromString("aaaaaaaa-0002-4002-8002-000000000002")
        val invRootId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000000")

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Test Skin"),
                    ),
                ),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_inventory",
                InventoryState(
                    rootId = invRootId,
                    items = mapOf(
                        invRootId to listOf(
                            InventoryItem(
                                id = invItemId,
                                parentId = invRootId,
                                name = "Silk Fabric",
                                assetType = 0,
                                invType = 0,
                                description = "",
                                assetId = pickerTexEntry.id,
                            ),
                        ),
                    ),
                ),
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Test Skin")
                .withTexture(AvatarTextureSlots.HEAD_BODYPAINT, skinTexEntry.id)
                .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, AvatarTextureSlots.IMG_DEFAULT_AVATAR)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin,
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            var showEditor by mutableStateOf(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showEditor) {
                        AppearanceEditorTab(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Switch to Skin slot.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()

            // Expand Textures accordion (collapsed by default per disclosure contract).
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_textures_accordion"))
            val _ = composeRule.onNodeWithTag("appearance_textures_accordion").performClick()
            composeRule.waitForIdle()

            // Scroll to Head Texture (populated) and verify decoded thumbnail Image renders.
            val headImageTag = "appearance_texture_thumbnail_image_${AvatarTextureSlots.HEAD_BODYPAINT}"
            val headRowTag = "appearance_texture_thumbnail_${AvatarTextureSlots.HEAD_BODYPAINT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(headRowTag))
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag(headImageTag, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag(headImageTag, useUnmergedTree = true).assertIsDisplayed()

            // Verify unset Upper Body Texture keeps the placeholder icon.
            val upperPlaceholderTag = "appearance_texture_thumbnail_placeholder_${AvatarTextureSlots.UPPER_BODYPAINT}"
            val upperRowTag = "appearance_texture_thumbnail_${AvatarTextureSlots.UPPER_BODYPAINT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(upperRowTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(upperPlaceholderTag, useUnmergedTree = true).assertIsDisplayed()

            // Open picker for Upper Body Texture and verify decoded thumbnail renders alongside item name.
            val upperPickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_BODYPAINT}"
            val _ = composeRule.onNodeWithTag(upperPickTag).performClick()
            composeRule.waitForIdle()
            val pickerImageTag = "appearance_picker_thumbnail_image_$invItemId"
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag(pickerImageTag, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag(pickerImageTag, useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Silk Fabric").assertIsDisplayed()

            // Select the texture from the picker and verify a live BoM override is bound on UPPER_BAKED.
            val _ = composeRule.onNodeWithText("Silk Fabric").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            val initialOverrideId = host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
            assertNotNull(initialOverrideId)

            // Closing/disposing the AppearanceEditorTab keeps ephemeral BoM preview overrides bound while SKIN is dirty.
            composeRule.runOnUiThread { showEditor = false }
            composeRule.waitForIdle()
            assertTrue(
                "Expected SKIN to remain dirty across tab disposal, dirtySlots=${host.appearanceDraft.state.value.dirtySlots}",
                host.appearanceDraft.state.value.dirtySlots.any { it.first == WearableType.SKIN },
            )
            assertEquals(
                "UPPER_BAKED preview must remain bound after leaving AppearanceEditorTab",
                initialOverrideId,
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )

            // Re-entering AppearanceEditorTab while the override is still bound keeps the same owned preview ID.
            composeRule.runOnUiThread { showEditor = true }
            composeRule.waitForIdle()
            assertEquals(
                "Re-entering AppearanceEditorTab should not replace an already-active UPPER_BAKED preview",
                initialOverrideId,
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )

            // If the preview texture is externally evicted while away from the tab, re-entering restores it from the draft.
            composeRule.runOnUiThread { showEditor = false }
            composeRule.waitForIdle()
            host.removeLocalTexture(initialOverrideId!!)
            assertNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
            composeRule.runOnUiThread { showEditor = true }
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            assertNotNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            // Saving the wearable slot clears the UPPER_BAKED preview override.
            val editedSkin = host.appearanceDraft.state.value.activeWearableFor(WearableType.SKIN, skinItemId)!!
            recordAppearanceWearableSaved(
                host = host,
                selfId = selfId,
                slot = WearableType.SKIN,
                savedWearable = editedSkin,
                itemId = skinItemId,
            )
            composeRule.waitForIdle()
            assertNull(
                "Saving SKIN must clear UPPER_BAKED BoM preview",
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )

            // Re-editing and discarding the wearable slot clears the UPPER_BAKED preview override.
            val discardScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            try {
                val reEditedSkin = editedSkin.withTexture(AvatarTextureSlots.UPPER_BODYPAINT, skinTexEntry.id)
                val _ = host.appearanceDraft.onWearableEdited(
                    WearableType.SKIN,
                    reEditedSkin,
                    host.appearanceDraft.state.value.params,
                    skinItemId,
                )
                host.appearanceBomPreview.previewTextureSlotEdit(AvatarTextureSlots.UPPER_BODYPAINT)
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
                }
                discardAppearanceEditorSlot(
                    host = host,
                    context = app,
                    selfId = selfId,
                    slot = WearableType.SKIN,
                    itemId = skinItemId,
                    scope = discardScope,
                    snack = SnackbarHostState(),
                    onStatus = {},
                    onClearError = {},
                )
                composeRule.waitForIdle()
                assertNull(
                    "Discarding SKIN must clear UPPER_BAKED BoM preview",
                    host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
                )
            } finally {
                discardScope.cancel()
            }

            // Re-editing and resetting the draft clears the UPPER_BAKED preview override via the draft lifecycle observer.
            val resetSkin = editedSkin.withTexture(AvatarTextureSlots.UPPER_BODYPAINT, skinTexEntry.id)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                resetSkin,
                host.appearanceDraft.state.value.params,
                skinItemId,
            )
            host.appearanceBomPreview.previewTextureSlotEdit(AvatarTextureSlots.UPPER_BODYPAINT)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) == null
            }
            assertNull(
                "Resetting appearanceDraft must clear UPPER_BAKED BoM preview",
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )

            // Re-editing and disconnecting clears the UPPER_BAKED preview override.
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, editedSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                resetSkin,
                host.appearanceDraft.state.value.params,
                skinItemId,
            )
            host.appearanceBomPreview.previewTextureSlotEdit(AvatarTextureSlots.UPPER_BODYPAINT)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            setSessionStateFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) == null
            }
            assertNull(
                "Disconnecting must clear UPPER_BAKED BoM preview",
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(skinTexEntry.id)
            host.removeLocalTexture(pickerTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            setSessionStateFlow(host.session, "_inventory", previousInv)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun editingWearableTintSliderTriggersLiveBomPreviewWhileFitSliderDoesNot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val (shirtTexEntry, _) = host.session.localTextures.register(
            displayName = "test_white_shirt",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 200, g = 200, b = 200),
            hasAlpha = false,
        )
        val shirtItemId = UUID.fromString("bbbbbbbb-0001-4001-8001-000000000001")

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHIRT to listOf(
                        WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt"),
                    ),
                ),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Test Shirt")
                .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexEntry.id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { type, _ ->
                            if (type == WearableType.SHIRT) baseShirt else null
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to Shirt slot.
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            // Editing a non-tint fit slider (Sleeve Length = 800) must not trigger BoM compositing.
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_slider_800"))
            val _ = composeRule.onNodeWithTag("appearance_slider_800")
                .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0.5f)) }
            composeRule.waitForIdle()
            assertNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            // Editing Shirt tint via the unified Color Tint picker (#FF40FF: G ~ 0.25) triggers live BoM compositing.
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_accordion_${WearableType.SHIRT.code}"))
            val _ = composeRule.onNodeWithTag("appearance_tint_accordion_${WearableType.SHIRT.code}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_pick_button"))
            val _ = composeRule.onNodeWithTag("appearance_tint_pick_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextClearance()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextInput("#FF40FF")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }

            val overrideId = host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
            assertNotNull(overrideId)
            val level0 = host.session.localTextures.get(overrideId!!)!!.textureData.levels.first()
            val r = level0[0].toInt() and 0xFF
            val g = level0[1].toInt() and 0xFF
            val b = level0[2].toInt() and 0xFF
            assertTrue("Red channel should remain ~200, got $r", r in 195..205)
            assertTrue("Green channel should be tinted to ~50, got $g", g in 45..55)
            assertTrue("Blue channel should remain ~200, got $b", b in 195..205)
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(shirtTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun tintResetUndoAndBaselineColorSelectionClearAndRebindUpperBakedPreview() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val (shirtTexEntry, _) = host.session.localTextures.register(
            displayName = "test_tint_gate_shirt",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 200, g = 200, b = 200),
            hasAlpha = false,
        )
        val shapeItemId = UUID.fromString("cccccccc-0001-4001-8001-000000000001")
        val shirtItemId = UUID.fromString("cccccccc-0001-4001-8001-000000000002")

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHAPE to listOf(
                        WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "Test Shape"),
                    ),
                    WearableType.SHIRT to listOf(
                        WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt"),
                    ),
                ),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            // Keep SHAPE dirty so dirtySlots stays non-empty when SHIRT becomes clean.
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Test Shape")
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHAPE,
                baseShape.withParameter(33, 0.75f),
                host.appearanceDraft.state.value.params,
                shapeItemId,
            )
            val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Test Shirt")
                .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexEntry.id)
            host.appearanceDraft.onWearableLoaded(
                WearableType.SHIRT,
                baseShirt,
                shirtItemId,
                listOf(shirtItemId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, _ ->
                            when (slot) {
                                WearableType.SHAPE -> baseShape
                                WearableType.SHIRT -> baseShirt
                                else -> null
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            // 1. Pick non-baseline color (#FF40FF) -> SHIRT is dirty -> UPPER_BAKED is bound.
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_accordion_${WearableType.SHIRT.code}"))
            val _ = composeRule.onNodeWithTag("appearance_tint_accordion_${WearableType.SHIRT.code}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_pick_button"))
            val _ = composeRule.onNodeWithTag("appearance_tint_pick_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextClearance()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextInput("#FF40FF")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))

            // 2. Reset tint -> SHIRT becomes clean while SHAPE stays dirty -> UPPER_BAKED is cleared.
            val _ = composeRule.onNodeWithTag("appearance_tint_reset_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) == null
            }
            assertFalse(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHAPE, shapeItemId))
            assertNull(
                "Tint reset to clean baseline must clear UPPER_BAKED even when SHAPE stays dirty",
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )

            // 3. Undo tint reset -> SHIRT becomes dirty again -> UPPER_BAKED is re-bound.
            val undoLabel = app.getString(R.string.shell_undo_action)
            val _ = composeRule.onNodeWithText(undoLabel).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertNotNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            // 4. Pick baseline color (#FFFFFF) in picker -> SHIRT becomes clean -> UPPER_BAKED is cleared.
            val _ = composeRule.onNodeWithTag("appearance_tint_pick_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextClearance()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextInput("#FFFFFF")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) == null
            }
            assertFalse(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertNull(
                "Selecting baseline color in picker must clear UPPER_BAKED when SHIRT becomes clean",
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )

            // 5. Pick non-baseline color (#40FF40) -> SHIRT becomes dirty -> UPPER_BAKED is re-bound.
            val _ = composeRule.onNodeWithTag("appearance_tint_pick_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextClearance()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextInput("#40FF40")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertNotNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(shirtTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun resettingSavedNonWhiteTintKeepsPreviewAndUndoClearsWhenSlotBecomesClean() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val (shirtTexEntry, _) = host.session.localTextures.register(
            displayName = "test_saved_tinted_shirt",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 200, g = 200, b = 200),
            hasAlpha = false,
        )
        val shirtItemId = UUID.fromString("dddddddd-0001-4001-8001-000000000001")

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHIRT to listOf(
                        WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Blue Shirt"),
                    ),
                ),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val savedBlueShirt = LLWearable.createDefault(WearableType.SHIRT, "Blue Shirt")
                .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexEntry.id)
                .withTint(0x33 / 255f, 0x66 / 255f, 0xCC / 255f)
            host.appearanceDraft.onWearableLoaded(
                WearableType.SHIRT,
                savedBlueShirt,
                shirtItemId,
                listOf(shirtItemId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, _ ->
                            if (slot == WearableType.SHIRT) savedBlueShirt else null
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            // Resetting a saved non-white wearable to white leaves SHIRT dirty and binds UPPER_BAKED preview.
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_accordion_${WearableType.SHIRT.code}"))
            val _ = composeRule.onNodeWithTag("appearance_tint_accordion_${WearableType.SHIRT.code}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_reset_button"))
            val _ = composeRule.onNodeWithTag("appearance_tint_reset_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertNotNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            // Undoing restores the clean saved blue tint -> SHIRT is clean -> UPPER_BAKED is cleared.
            val undoLabel = app.getString(R.string.shell_undo_action)
            val _ = composeRule.onNodeWithText(undoLabel).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) == null
            }
            assertFalse(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertNull(
                "Undoing back to clean saved non-white tint must clear UPPER_BAKED",
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
            )
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(shirtTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceWearableFetchEffectReactsToLayerOrderChangesWithConstantSlotAndItemId() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shirt1Id = UUID.fromString("cccccccc-0001-4001-8001-000000000001")
        val shirt2Id = UUID.fromString("cccccccc-0002-4002-8002-000000000002")
        val shirt1AssetId = UUID.fromString("cccccccc-1001-4001-8001-000000000001")
        val sleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val initialOrder = listOf<UUID?>(shirt1Id, shirt2Id)
        val reordered = listOf<UUID?>(shirt2Id, shirt1Id)

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val shirt1 = LLWearable.createDefault(WearableType.SHIRT, "Shirt 1")
                .withSliderNormalized(sleeveSpec, 0.20f)
            val shirt2 = LLWearable.createDefault(WearableType.SHIRT, "Shirt 2")
                .withSliderNormalized(sleeveSpec, 0.85f)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, shirt1, shirt1Id, initialOrder)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, shirt2, shirt2Id, initialOrder)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                shirt1,
                shirt1.applyToVisualParams(host.appearanceDraft.state.value.params),
                shirt1Id,
            )

            var fetchCount = 0
            var layerOrder by mutableStateOf(initialOrder)
            composeRule.setContent {
                AppearanceWearableFetchEffect(
                    host = host,
                    selfId = selfId,
                    selectedSlot = WearableType.SHIRT,
                    wornItemId = shirt1Id,
                    wornAssetId = shirt1AssetId,
                    layerOrder = layerOrder,
                    loadRetryNonce = 0,
                    fetchWornWearableAction = { _, _ ->
                        fetchCount += 1
                        null
                    },
                    onClearError = {},
                )
            }
            composeRule.waitForIdle()
            assertEquals(initialOrder, host.appearanceDraft.state.value.wornLayerOrder[WearableType.SHIRT])
            assertEquals(0, fetchCount)

            // Change ONLY layerOrder while selectedSlot, wornItemId, wornAssetId, and loadRetryNonce stay constant.
            composeRule.runOnUiThread {
                layerOrder = reordered
            }
            composeRule.waitForIdle()

            assertEquals(
                "AppearanceWearableFetchEffect must sync wornLayerOrder when only layerOrder changes",
                reordered,
                host.appearanceDraft.state.value.wornLayerOrder[WearableType.SHIRT],
            )
            assertEquals("Cached wearable should not trigger a network refetch", 0, fetchCount)
        } finally {
            host.appearanceBomPreview.clearAll()
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun reorderingWornWearablesReactivelyUpdatesDraftOrderSceneStoreAndOwnedBomPreview() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("dddddddd-0000-4000-8000-000000000001")
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val (redTexEntry, _) = host.session.localTextures.register(
            displayName = "test_red_shirt",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 220, g = 10, b = 10),
            hasAlpha = false,
        )
        val (blueTexEntry, _) = host.session.localTextures.register(
            displayName = "test_blue_shirt",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 10, g = 10, b = 220),
            hasAlpha = false,
        )

        val shirt1Id = UUID.fromString("dddddddd-0001-4001-8001-000000000001")
        val shirt2Id = UUID.fromString("dddddddd-0002-4002-8002-000000000002")
        val wornShirt1 = WornWearable(WearableType.SHIRT, shirt1Id, UUID.randomUUID(), "Red Shirt")
        val wornShirt2 = WornWearable(WearableType.SHIRT, shirt2Id, UUID.randomUUID(), "Blue Shirt")
        val sleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHIRT to listOf(wornShirt1, wornShirt2)),
            )
            // Let the collector observe the baseline [shirt1, shirt2] order.
            ShadowLooper.idleMainLooper()

            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val redShirt = LLWearable.createDefault(WearableType.SHIRT, "Red Shirt")
                .withTexture(AvatarTextureSlots.UPPER_SHIRT, redTexEntry.id)
                .withSliderNormalized(sleeveSpec, 0.20f)
            val blueShirt = LLWearable.createDefault(WearableType.SHIRT, "Blue Shirt")
                .withTexture(AvatarTextureSlots.UPPER_SHIRT, blueTexEntry.id)
                .withSliderNormalized(sleeveSpec, 0.85f)
            val initialOrder = listOf<UUID?>(shirt1Id, shirt2Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, redShirt, shirt1Id, initialOrder)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, blueShirt, shirt2Id, initialOrder)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                redShirt,
                redShirt.applyToVisualParams(host.appearanceDraft.state.value.params),
                shirt1Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                blueShirt,
                blueShirt.applyToVisualParams(host.appearanceDraft.state.value.params),
                shirt2Id,
            )

            // Trigger an owned BoM preview on UPPER_BAKED (blueShirt is on top initially).
            host.appearanceBomPreview.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val id = host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
                    ?: return@waitUntil false
                val px = host.session.localTextures.get(id)?.textureData?.levels?.firstOrNull()
                    ?: return@waitUntil false
                (px[2].toInt() and 0xFF) > 180
            }

            // Reorder wornWearables to [wornShirt2, wornShirt1] so redShirt moves to the top.
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHIRT to listOf(wornShirt2, wornShirt1)),
            )

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val id = host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
                    ?: return@waitUntil false
                val px = host.session.localTextures.get(id)?.textureData?.levels?.firstOrNull()
                    ?: return@waitUntil false
                (px[0].toInt() and 0xFF) > 180 &&
                    host.appearanceDraft.state.value.wornLayerOrder[WearableType.SHIRT] == listOf<UUID?>(shirt2Id, shirt1Id)
            }

            val draftAfter = host.appearanceDraft.state.value
            assertEquals(listOf<UUID?>(shirt2Id, shirt1Id), draftAfter.wornLayerOrder[WearableType.SHIRT])
            assertEquals(
                setOf(WearableType.SHIRT to shirt1Id, WearableType.SHIRT to shirt2Id),
                draftAfter.dirtySlots,
            )
            val expectedRedSleeveByte = redShirt.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]
            assertEquals(expectedRedSleeveByte, draftAfter.previewParams[sleeveSpec.paramIndex])
            val currentSelfId = host.session.selfId
            if (currentSelfId != null) {
                val sceneAppearance = host.session.scene.avatarAppearance(currentSelfId)
                assertNotNull(sceneAppearance)
                assertEquals(expectedRedSleeveByte, sceneAppearance!!.visualParams[sleeveSpec.paramIndex])
            }
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(redTexEntry.id)
            host.removeLocalTexture(blueTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun nonShapeClothingSliderExposesNumericEntryAndPerSliderBaselineReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val shirtItemId = UUID.fromString("eeeeeeee-0001-4001-8001-000000000001")
        val sleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.id == 800 }
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Test Shirt")
            .withSliderNormalized(sleeveSpec, 0.25f)
        val initialParams = baseShirt.applyToVisualParams(VisualParams.defaultParams())

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHIRT to listOf(
                        WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt"),
                    ),
                ),
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = initialParams,
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId, listOf(shirtItemId))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, _ ->
                            if (slot == WearableType.SHIRT) baseShirt else null
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            // Scroll to Sleeve Length slider and open inline numeric entry via its value chip.
            val chipTag = "appearance_value_chip_${sleeveSpec.id}"
            val inputTag = "appearance_numeric_input_${sleeveSpec.id}"
            val resetTag = "appearance_slider_reset_${sleeveSpec.id}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag(chipTag))
            assertTrue(
                "Reset button must be hidden when slider matches baseline",
                composeRule.onAllNodesWithTag(resetTag).fetchSemanticsNodes().isEmpty(),
            )

            val _ = composeRule.onNodeWithTag(chipTag).performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(inputTag).assertIsDisplayed()
            composeRule.onNodeWithTag(inputTag).performTextClearance()
            composeRule.onNodeWithTag(inputTag).performTextInput("80")
            composeRule.onNodeWithTag(inputTag).performImeAction()
            composeRule.waitForIdle()

            val expected80Byte = VisualParams.writeSlider(VisualParams.defaultParams(), sleeveSpec, 0.80f)[sleeveSpec.paramIndex]
            val afterCommit = host.appearanceDraft.state.value
            assertTrue(afterCommit.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertEquals(expected80Byte, afterCommit.previewParams[sleeveSpec.paramIndex])

            // Per-slider reset button appears once modified and restores the baseline value.
            val _ = composeRule.onNodeWithTag(resetTag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val afterReset = host.appearanceDraft.state.value
            assertFalse(afterReset.isSliderModifiedFromBaseline(sleeveSpec, shirtItemId))
            assertFalse(afterReset.isSlotDirty(WearableType.SHIRT, shirtItemId))
            assertEquals(initialParams[sleeveSpec.paramIndex], afterReset.previewParams[sleeveSpec.paramIndex])
        } finally {
            host.appearanceBomPreview.clearAll()
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceVisualParamSliderTriggersDebouncedBomTintPreviewAcrossDragCommitAndReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val (shirtTexEntry, _) = host.session.localTextures.register(
            displayName = "test_tint_slider_shirt",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 200, g = 200, b = 200),
            hasAlpha = false,
        )
        val shirtItemId = UUID.fromString("ffffffff-0001-4001-8001-000000000001")
        val shirtTintSpec = requireNotNull(VisualParams.tintSpecFor(WearableType.SHIRT))
        val redTintSlider = ShapeSliderSpec(
            id = shirtTintSpec.redParamId,
            label = "Shirt Red",
            category = "Shirt Color",
            paramIndex = shirtTintSpec.redWireIndex,
            defaultNormalized = 1.0f,
            wearableType = WearableType.SHIRT,
        )
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Tint Slider Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexEntry.id)
            .withTint(1.0f, 1.0f, 1.0f)
        val initialParams = baseShirt.applyToVisualParams(VisualParams.defaultParams())

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHIRT to listOf(
                        WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Tint Slider Shirt"),
                    ),
                ),
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = initialParams,
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId, listOf(shirtItemId))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val editorState by host.appearanceDraft.state.collectAsStateWithLifecycle()
                    AppearanceVisualParamSlider(
                        host = host,
                        selfId = selfId,
                        selectedSlot = WearableType.SHIRT,
                        wornItemId = shirtItemId,
                        editorState = editorState,
                        activeWearable = editorState.activeWearableFor(WearableType.SHIRT, shirtItemId),
                        params = editorState.params,
                        spec = redTintSlider,
                        enabled = true,
                        onStatusChanged = {},
                        onErrorCleared = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // 1. Numeric commit triggers debounced BoM tint preview for UPPER_BAKED.
            val _ = composeRule.onNodeWithTag("appearance_value_chip_${redTintSlider.id}").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_numeric_input_${redTintSlider.id}").performTextClearance()
            composeRule.onNodeWithTag("appearance_numeric_input_${redTintSlider.id}").performTextInput("25")
            composeRule.onNodeWithTag("appearance_numeric_input_${redTintSlider.id}").performImeAction()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val id = host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
                    ?: return@waitUntil false
                val px = host.session.localTextures.get(id)?.textureData?.levels?.firstOrNull()
                    ?: return@waitUntil false
                (px[0].toInt() and 0xFF) in 45..55
            }

            // 2. Per-slider reset restores baseline tint and clears UPPER_BAKED when slot becomes clean.
            val _ = composeRule.onNodeWithTag("appearance_slider_reset_${redTintSlider.id}").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) == null
            }
            assertFalse(host.appearanceDraft.state.value.isSlotDirty(WearableType.SHIRT, shirtItemId))
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(shirtTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }
}
