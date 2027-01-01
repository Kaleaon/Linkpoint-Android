package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class WearableColorTintComposeRobolectricTest {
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
    fun allElevenTintableWearablesRenderColorTintCardAndOmitRawRgbSliders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val tintableTypes = VisualParams.WEARABLE_TINT_SPECS.map { it.wearableType }
        assertEquals(11, tintableTypes.size)
        val itemIds = tintableTypes.associateWith { UUID.randomUUID() }

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                tintableTypes.associateWith { slot ->
                    listOf(WornWearable(slot, itemIds.getValue(slot), UUID.randomUUID(), "Test ${slot.label}"))
                },
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            for (slot in tintableTypes) {
                val itemId = itemIds.getValue(slot)
                host.appearanceDraft.onWearableLoaded(
                    slot,
                    LLWearable.createDefault(slot, "Test ${slot.label}"),
                    itemId,
                    listOf(itemId),
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, itemId ->
                            host.appearanceDraft.state.value.activeWearableFor(slot, itemId)
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            for (slot in tintableTypes) {
                val chipTag = "appearance_slot_${slot.name.lowercase()}"
                val _ = composeRule.onNodeWithTag("appearance_slot_chips").performScrollToNode(hasTestTag(chipTag))
                val _ = composeRule.onNodeWithTag(chipTag).performClick()
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("appearance_editor_list")
                    .performScrollToNode(hasTestTag("appearance_tint_accordion"))
                if (composeRule.onAllNodes(hasTestTag("appearance_tint_card")).fetchSemanticsNodes().isEmpty()) {
                    val _ = composeRule.onNodeWithTag("appearance_tint_accordion").performClick()
                    composeRule.waitForIdle()
                }
                val _ = composeRule.onNodeWithTag("appearance_editor_list")
                    .performScrollToNode(hasTestTag("appearance_tint_card"))
                val _ = composeRule.onNodeWithTag("appearance_tint_card").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("appearance_tint_swatch")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("appearance_tint_pick_button")
                    .assertHeightIsAtLeast(48.dp)
                    .assertIsEnabled()
                val _ = composeRule.onNodeWithTag("appearance_tint_reset_button")
                    .assertHeightIsAtLeast(48.dp)
                    .assertIsNotEnabled()
                val _ = composeRule.onNodeWithTag("appearance_tint_hex").assertTextEquals("#FFFFFF")

                assertTrue(
                    "Raw 'Tint Red' slider must not render for $slot",
                    composeRule.onAllNodesWithText("Tint Red").fetchSemanticsNodes().isEmpty(),
                )
            }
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
    fun tattooHexTintSelectionAppliesAtomicallyUpdatesBomPreviewAndResetsToWhite() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value

        val (tattooTexEntry, _) = host.session.localTextures.register(
            displayName = "test_tattoo_upper",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgbaBytes(16, r = 255, g = 255, b = 255),
            hasAlpha = false,
        )
        val tattooItemId = UUID.fromString("bbbbbbbb-0001-4001-8001-000000000001")
        val initialWireParams = VisualParams.defaultParams()

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.TATTOO to listOf(
                        WornWearable(WearableType.TATTOO, tattooItemId, UUID.randomUUID(), "Rose Tattoo"),
                    ),
                ),
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = initialWireParams,
                    revision = 1L,
                ),
            )
            val tattooWearable = LLWearable.createDefault(WearableType.TATTOO, "Rose Tattoo")
                .withTexture(AvatarTextureSlots.UPPER_TATTOO, tattooTexEntry.id)
            host.appearanceDraft.onWearableLoaded(
                WearableType.TATTOO,
                tattooWearable,
                tattooItemId,
                listOf(tattooItemId),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, itemId ->
                            if (slot == WearableType.TATTOO) tattooWearable else host.appearanceDraft.state.value.activeWearableFor(slot, itemId)
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Select Tattoo slot and open Color Tint picker.
            val _ = composeRule.onNodeWithTag("appearance_slot_chips")
                .performScrollToNode(hasTestTag("appearance_slot_tattoo"))
            val _ = composeRule.onNodeWithTag("appearance_slot_tattoo").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_accordion"))
            val _ = composeRule.onNodeWithTag("appearance_tint_accordion").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_tint_pick_button"))
            val _ = composeRule.onNodeWithTag("appearance_tint_pick_button").performClick()
            composeRule.waitForIdle()

            // Invalid hex disables Apply.
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextClearance()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextInput("ZZZZZZ")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_confirm").assertIsNotEnabled()

            // Valid hex enables Apply and commits all three tattoo tint params (1071..1073) atomically.
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextClearance()
            composeRule.onNodeWithTag("appearance_tint_hex_input").performTextInput("#3366CC")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_picker_confirm")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_tint_hex").assertTextEquals("#3366CC")
            val stateAfterPick = host.appearanceDraft.state.value
            assertTrue(stateAfterPick.isSlotDirty(WearableType.TATTOO, tattooItemId))
            assertTrue(
                "Tattoo tint must not alter 249-byte wire params",
                stateAfterPick.params.contentEquals(initialWireParams),
            )
            val updatedTint = AvatarLayerCompositor.extractWearableTint(
                WearableType.TATTOO,
                stateAfterPick.activeWearableFor(WearableType.TATTOO, tattooItemId)!!.parameters,
            )
            assertEquals(0x33 / 255f, updatedTint.first, 0.01f)
            assertEquals(0x66 / 255f, updatedTint.second, 0.01f)
            assertEquals(0xCC / 255f, updatedTint.third, 0.01f)

            // Live BoM preview override is registered for UPPER_BAKED.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED) != null
            }
            assertNotNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            // Reset restores saved white tint and clears dirty flag.
            val _ = composeRule.onNodeWithTag("appearance_tint_reset_button")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_tint_hex").assertTextEquals("#FFFFFF")
            assertFalse(host.appearanceDraft.state.value.isSlotDirty(WearableType.TATTOO, tattooItemId))
        } finally {
            host.appearanceBomPreview.clearAll()
            host.removeLocalTexture(tattooTexEntry.id)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun lcarsLayoutPackRendersWearableColorTintCardWithAccessibleControls() {
        var pickClicks = 0
        var resetClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                WearableColorTintCard(
                    tint = Triple(0x33 / 255f, 0x66 / 255f, 0xCC / 255f),
                    enabled = true,
                    canReset = true,
                    onPickColor = { pickClicks += 1 },
                    onResetTint = { resetClicks += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tint_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_tint_hex").assertTextEquals("#3366CC")
        val _ = composeRule.onNodeWithTag("appearance_tint_swatch")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("appearance_tint_pick_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("appearance_tint_reset_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, pickClicks)
        assertEquals(1, resetClicks)
    }
}
