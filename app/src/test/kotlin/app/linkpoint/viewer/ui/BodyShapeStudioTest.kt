package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.AppearanceUploadStage
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import app.linkpoint.core.scene.parseOverridePayload
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.WorldTextInputFocusHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class BodyShapeStudioTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun readAppSource(relativePath: String): String {
        val file = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../viewer-data/$relativePath"),
            File("viewer-data/$relativePath"),
            File("../media-audio/$relativePath"),
            File("media-audio/$relativePath"),
            File("../viewer-host/$relativePath"),
            File("viewer-host/$relativePath"),
        ).firstOrNull { it.exists() } ?: File("app/$relativePath")
        assertTrue("Expected source file to exist: ${file.path}", file.exists())
        if (file.name == "ViewerHost.kt") {
            return loadPackage("viewer-host", "app.linkpoint.viewer")
        }
        if (file.name == "WorldScreen.kt") {
            return loadPackage("app", "app.linkpoint.viewer.ui")
        }
        if (file.name == "GlesWorldRenderer.kt") {
            return loadPackage("world", "app.linkpoint.viewer.world.gles")
        }
        return file.readText()
    }

    @Test
    fun editorStateHydratesWhenAppearanceArrivesAndPreservesUnsavedEdits() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }

        // Starts unhydrated when AvatarAppearance has not arrived yet.
        var state = BodyShapeEditorState.initial(null)
        assertFalse("Must start unhydrated when appearance is null", state.hydrated)
        assertFalse("Must not allow revert before hydration", state.canRevert)

        // Arrival of authoritative AvatarAppearance hydrates params and captures baseline snapshot.
        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 190.toByte()
            it[VisualParams.IDX_TORSO_LENGTH] = 160.toByte()
        }
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = serverParams,
                revision = 1L,
            ),
        )
        assertTrue("Must hydrate once non-empty visualParams arrive", state.hydrated)
        assertFalse("Freshly hydrated state must not be dirty", state.dirty)
        assertFalse("Freshly hydrated state must not enable Revert yet", state.canRevert)
        assertEquals(190.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(160.toByte(), state.params[VisualParams.IDX_TORSO_LENGTH])

        // Clean state refreshes if an external rebake arrives before the user touches a slider.
        val rebakedParams = serverParams.copyOf().also { it[VisualParams.IDX_HEIGHT] = 205.toByte() }
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = rebakedParams,
                revision = 2L,
            ),
        )
        assertEquals(205.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(205.toByte(), state.baselineParams!![VisualParams.IDX_HEIGHT])

        // Once the user edits a slider, subsequent appearance updates must NOT clobber unsaved edits.
        state = state.onSliderChanged(heightSpec, 0.15f)
        assertTrue(state.dirty)
        assertTrue(state.canRevert)
        val editedHeightByte = state.params[VisualParams.IDX_HEIGHT]
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = serverParams,
                revision = 3L,
            ),
        )
        assertEquals("Unsaved user edit must survive external appearance update", editedHeightByte, state.params[VisualParams.IDX_HEIGHT])

        // Reset Neutral changes params to neutral defaults while keeping baseline so Revert still works.
        state = state.onResetNeutral()
        assertEquals(VisualParams.defaultParams()[VisualParams.IDX_HEIGHT], state.params[VisualParams.IDX_HEIGHT])
        assertTrue("Revert must remain available after Reset Neutral", state.canRevert)

        // Revert restores the pre-edit baseline snapshot (205), not neutral defaults.
        state = state.onRevert()
        assertFalse(state.dirty)
        assertFalse(state.canRevert)
        assertEquals(205.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(160.toByte(), state.params[VisualParams.IDX_TORSO_LENGTH])

        // Edit + Sync to Grid advances the baseline to the synced values.
        state = state.onSliderChanged(torsoSpec, 0.90f)
        assertTrue(state.canRevert)
        val syncedTorsoByte = state.params[VisualParams.IDX_TORSO_LENGTH]
        state = state.onSyncedToGrid()
        assertFalse(state.dirty)
        assertFalse(state.canRevert)
        assertNotNull(state.baselineParams)
        assertEquals(syncedTorsoByte, state.baselineParams!![VisualParams.IDX_TORSO_LENGTH])
    }

    @Test
    fun filterShapeSlidersMatchesByLabelAndCategoryCaseInsensitively() {
        val allGrouped = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "")
        assertEquals(VisualParams.EDITABLE_SLIDERS.size, allGrouped.values.sumOf { it.size })

        val torsoMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "torso")
        assertTrue("Category/label match must include Torso Length", torsoMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_TORSO_LENGTH })
        assertTrue("Category match must include Shoulder Width in Torso", torsoMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_SHOULDER_WIDTH })

        val heightMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "  HEIGHT ")
        assertTrue(heightMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_HEIGHT })
        val hoverMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "  HOVER ")
        assertTrue(hoverMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_HOVER })

        val emptyMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "zzzz-nonexistent")
        assertTrue(emptyMatches.isEmpty())
    }

    @Test
    fun dualLanguageSliderSearchMatchesBothLocalizedAndCanonicalEnglishTerms() {
        val localizedLabels = mapOf(
            33 to "Körpergröße",
            36 to "Schultern",
            VisualParams.PARAM_ID_HOVER to "Tragbare Form-Schwebehöhe",
        )
        val localizedCategories = mapOf(
            "Body" to "Körper",
            "Torso" to "Oberkörper",
        )
        val labelResolver: (ShapeSliderSpec) -> String = { localizedLabels[it.id] ?: it.label }
        val categoryResolver: (String) -> String = { localizedCategories[it] ?: it }

        // filterShapeSliders matches localized label, localized category, and canonical English
        val localizedLabelMatch = filterShapeSliders(
            sliders = VisualParams.EDITABLE_SLIDERS,
            query = "körpergröße",
            labelResolver = labelResolver,
            categoryResolver = categoryResolver,
        )
        assertTrue(localizedLabelMatch.values.flatten().any { it.id == 33 })

        val localizedCategoryMatch = filterShapeSliders(
            sliders = VisualParams.EDITABLE_SLIDERS,
            query = "oberkörper",
            labelResolver = labelResolver,
            categoryResolver = categoryResolver,
        )
        assertTrue(localizedCategoryMatch.values.flatten().any { it.id == 36 })

        val canonicalEnglishStillMatches = filterShapeSliders(
            sliders = VisualParams.EDITABLE_SLIDERS,
            query = "HEIGHT",
            labelResolver = labelResolver,
            categoryResolver = categoryResolver,
        )
        assertTrue(canonicalEnglishStillMatches.values.flatten().any { it.id == 33 })

        // BodyShapeEditorLogic.visibleSliders matches both localized and canonical English queries
        val visibleByLocalizedHover = BodyShapeEditorLogic.visibleSliders(
            slot = WearableType.SHAPE,
            selectedCategory = "Head",
            query = "schwebehöhe",
            isMale = false,
            labelResolver = labelResolver,
            categoryResolver = categoryResolver,
        )
        assertTrue(visibleByLocalizedHover.any { it.id == VisualParams.PARAM_ID_HOVER })

        val visibleByEnglishHover = BodyShapeEditorLogic.visibleSliders(
            slot = WearableType.SHAPE,
            selectedCategory = "Head",
            query = "hover",
            isMale = false,
            labelResolver = labelResolver,
            categoryResolver = categoryResolver,
        )
        assertTrue(visibleByEnglishHover.any { it.id == VisualParams.PARAM_ID_HOVER })

        // BodyShapeEditorLogic.visibleGroupedSliders groups under canonical category keys
        val groupedByLocalizedCategory = BodyShapeEditorLogic.visibleGroupedSliders(
            slot = WearableType.SHAPE,
            selectedCategory = "Head",
            query = "oberkörper",
            isMale = false,
            labelResolver = labelResolver,
            categoryResolver = categoryResolver,
        )
        assertTrue(groupedByLocalizedCategory.containsKey("Torso"))
        assertTrue(groupedByLocalizedCategory["Torso"].orEmpty().any { it.id == 36 })
    }

    @Test
    fun uiContractsPreserveTestTagsUseBodyAttachmentsAndWireLivePreviewSheet() {
        val studioSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val outfitsSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        val bomDialogsSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue("Must keep shape_reset_defaults testTag", studioSrc.contains("\"shape_reset_defaults\""))
        assertTrue("Must keep shape_sync_grid testTag", studioSrc.contains("\"shape_sync_grid\""))
        assertTrue("Must keep shape_slider_<id> testTag", studioSrc.contains("\"shape_slider_\${spec.id}\""))
        assertTrue("Must expose shape_revert testTag", studioSrc.contains("\"shape_revert\""))
        assertTrue("Must expose shape_slider_search testTag", studioSrc.contains("\"shape_slider_search\""))
        assertTrue("Must preserve shape_category_row testTag", studioSrc.contains("\"shape_category_row\""))
        assertTrue("Must preserve shape_cat_chip_<category> testTag", studioSrc.contains("\"shape_cat_chip_\$category\""))
        assertTrue("Search field must wire worldTextInputFocus", studioSrc.contains(".worldTextInputFocus(host.worldInput)"))
        assertTrue("Sync button must be gated on editorState.hydrated", studioSrc.contains("enabled = editorState.hydrated"))

        assertTrue(
            "OutfitsAppearanceScreen must expose 48dp Live 3D Preview launcher to BODY_SHAPE",
            outfitsSrc.contains("shape_open_live_preview") && outfitsSrc.contains("worldTool = \"BODY_SHAPE\""),
        )
        assertFalse("OutfitsAppearanceScreen must remove BodyShapeSlidersTab", outfitsSrc.contains("BodyShapeSlidersTab"))
        assertFalse("OutfitsAppearanceScreen must remove BodyShapeStudioTab", outfitsSrc.contains("BodyShapeStudioTab"))
        assertTrue("BomWearablesStatusCard must use SceneStore.bodyAttachmentsOf", bomDialogsSrc.contains("bodyAttachmentsOf(me.localId)"))
        assertFalse("BomWearablesStatusCard must not scan snapshot().filter { it.parentId == me.localId }", bomDialogsSrc.contains("snapshot().filter { it.parentId == me.localId }"))

        assertTrue("WorldScreen must register ActiveWorldTool.BODY_SHAPE", worldSrc.contains("BODY_SHAPE"))
        assertTrue("WorldScreen must host BodyShapeStudioSheet", worldSrc.contains("BodyShapeStudioSheet("))
        assertTrue("WorldScreen tools menu must expose world_body_shape_chip", worldSrc.contains("\"world_body_shape_chip\""))

        // Unified state, load-failure protection, reactive BoM, and per-item take-off contracts
        assertTrue("BodyShapeStudio must expose shape_sync_retry_button", studioSrc.contains("\"shape_sync_retry_button\""))
        assertTrue("BodyShapeStudio must observe appearanceSyncState", studioSrc.contains("appearanceSyncState"))
        assertTrue("OutfitsAppearanceScreen must expose appearance_load_error_banner", outfitsSrc.contains("\"appearance_load_error_banner\""))
        assertTrue("OutfitsAppearanceScreen must expose appearance_load_retry_button", outfitsSrc.contains("\"appearance_load_retry_button\""))
        assertFalse(
            "AppearanceEditorTab must never synthesize LLWearable.createDefault on load failure",
            outfitsSrc.contains("LLWearable.createDefault"),
        )
        assertTrue("BomWearablesStatusCard must observe selfAttachmentRevision", bomDialogsSrc.contains("selfAttachmentRevision"))
        assertTrue("BomWearablesStatusCard must pass baseColorResolver to hiddenClassicSlots", bomDialogsSrc.contains("baseColorResolver"))
        assertTrue("OutfitsAppearanceScreen must call takeOffWearableItemResult", outfitsSrc.contains("takeOffWearableItemResult"))
    }

    @Test
    fun syncLifecycleClearsDirtyOnlyOnSucceededAndPreservesDirtyOnFailure() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555556")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        state = state.onSliderChanged(heightSpec, 0.85f)
        val editedByte = state.params[VisualParams.IDX_HEIGHT]
        assertTrue(state.dirty)

        // Start sync -> pending, still dirty.
        state = state.onSyncStarted()
        assertTrue(state.syncPending)
        assertTrue(state.dirty)

        // Uploading / Baking -> still dirty and pending.
        state = state.onSyncStateChanged(AppearanceSyncState.Uploading())
        assertTrue(state.dirty)
        assertTrue(state.syncPending)
        state = state.onSyncStateChanged(AppearanceSyncState.Baking())
        assertTrue(state.dirty)
        assertTrue(state.syncPending)

        // Failure -> no longer pending, but edits remain dirty and unsaved.
        state = state.onSyncStateChanged(AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed("Bake timed out")))
        assertFalse(state.syncPending)
        assertTrue("Failed sync must preserve dirty state", state.dirty)
        assertEquals(editedByte, state.params[VisualParams.IDX_HEIGHT])

        // Retry -> Succeeded clears dirty and advances baseline.
        state = state.onSyncStarted()
        state = state.onSyncStateChanged(AppearanceSyncState.Succeeded())
        assertFalse(state.syncPending)
        assertFalse("Succeeded sync must clear dirty state", state.dirty)
        assertEquals(editedByte, state.baselineParams!![VisualParams.IDX_HEIGHT])
    }

    @Test
    fun wearableLoadStateBlocksInPlaceSaveOnLoadingAndFailureAndTracksPerSlotDirty() {
        val skinWearable = LLWearable.createDefault(WearableType.SKIN, "Test Skin")
        var state = BodyShapeEditorState.initial(null)

        state = state.onWearableLoading(WearableType.SKIN)
        assertTrue(state.loadStateFor(WearableType.SKIN) is WearableLoadState.Loading)
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = state.loadStateFor(WearableType.SKIN),
                isSlotDirty = true,
                canModify = true,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        state = state.onWearableLoadFailed(WearableType.SKIN, "Asset timeout")
        assertTrue(state.loadStateFor(WearableType.SKIN) is WearableLoadState.LoadFailed)
        assertFalse(
            "LoadFailed must block in-place save to prevent clobbering worn asset",
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = state.loadStateFor(WearableType.SKIN),
                isSlotDirty = true,
                canModify = true,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        state = state.onWearableLoaded(WearableType.SKIN, skinWearable)
        assertTrue(state.loadStateFor(WearableType.SKIN) is WearableLoadState.Loaded)
        assertFalse(state.isSlotDirty(WearableType.SKIN))

        val editedSkin = skinWearable.withParameter(108, 0.7f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, editedSkin.applyToVisualParams(state.params))
        assertTrue(state.isSlotDirty(WearableType.SKIN))
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = state.loadStateFor(WearableType.SKIN),
                isSlotDirty = state.isSlotDirty(WearableType.SKIN),
                canModify = true,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        state = state.onWearableSaved(WearableType.SKIN, editedSkin)
        assertFalse(state.isSlotDirty(WearableType.SKIN))
    }

    @Test
    fun multiLayerEditorStateIsolatesDraftsLoadStatesAndDirtyFlagsPerLayer() {
        val layer1Id = UUID.fromString("11111111-1111-4111-8111-111111111101")
        val layer2Id = UUID.fromString("11111111-1111-4111-8111-111111111102")
        val copiedLayer1Id = UUID.fromString("11111111-1111-4111-8111-111111111199")
        val tex1 = UUID.fromString("22222222-2222-4222-8222-222222222201")
        val tex2 = UUID.fromString("22222222-2222-4222-8222-222222222202")

        val layer1 = LLWearable.createDefault(WearableType.TATTOO, "Base Rose Ink")
        val layer2 = LLWearable.createDefault(WearableType.TATTOO, "Sleeve Tribal")

        var state = BodyShapeEditorState.initial(null)
        state = state.onWearableLoading(WearableType.TATTOO, layer1Id)
        assertTrue(state.loadStateFor(WearableType.TATTOO, layer1Id) is WearableLoadState.Loading)
        assertEquals(null, state.loadStateFor(WearableType.TATTOO, layer2Id))

        state = state.onWearableLoaded(WearableType.TATTOO, layer1, layer1Id)
        state = state.onWearableLoaded(WearableType.TATTOO, layer2, layer2Id)
        assertEquals("Base Rose Ink", state.activeWearableFor(WearableType.TATTOO, layer1Id)?.name)
        assertEquals("Sleeve Tribal", state.activeWearableFor(WearableType.TATTOO, layer2Id)?.name)

        // Editing layer 1 marks only layer 1 dirty; layer 2 stays clean and untouched.
        val editedLayer1 = layer1.withTexture(AvatarTextureSlots.UPPER_TATTOO, tex1)
        state = state.onWearableEdited(WearableType.TATTOO, editedLayer1, state.params, layer1Id)
        assertTrue(state.isSlotDirty(WearableType.TATTOO, layer1Id))
        assertFalse(state.isSlotDirty(WearableType.TATTOO, layer2Id))
        assertTrue(state.hasDirtyLayerInSlot(WearableType.TATTOO))
        assertEquals(tex1, state.activeWearableFor(WearableType.TATTOO, layer1Id)?.textures?.get(AvatarTextureSlots.UPPER_TATTOO))
        assertEquals(null, state.activeWearableFor(WearableType.TATTOO, layer2Id)?.textures?.get(AvatarTextureSlots.UPPER_TATTOO))

        // Editing and then discarding layer 2 preserves layer 1's unsaved draft.
        val editedLayer2 = layer2.withTexture(AvatarTextureSlots.UPPER_TATTOO, tex2)
        state = state.onWearableEdited(WearableType.TATTOO, editedLayer2, state.params, layer2Id)
        assertTrue(state.isSlotDirty(WearableType.TATTOO, layer2Id))
        state = state.onWearableDiscarded(WearableType.TATTOO, layer2Id)
        assertFalse(state.isSlotDirty(WearableType.TATTOO, layer2Id))
        assertTrue("Discarding layer 2 must preserve layer 1 dirty flag", state.isSlotDirty(WearableType.TATTOO, layer1Id))
        assertEquals(tex1, state.activeWearableFor(WearableType.TATTOO, layer1Id)?.textures?.get(AvatarTextureSlots.UPPER_TATTOO))

        // Saving layer 1 as copy transitions saved/loaded state to copiedLayer1Id and clears dirty.
        val savedCopy = editedLayer1.copy(name = "Base Rose Ink (Copy)")
        state = state.onWearableSaved(WearableType.TATTOO, savedCopy, itemId = layer1Id, newItemId = copiedLayer1Id)
        assertFalse(state.isSlotDirty(WearableType.TATTOO, layer1Id))
        assertFalse(state.isSlotDirty(WearableType.TATTOO, copiedLayer1Id))
        assertFalse(state.hasDirtyLayerInSlot(WearableType.TATTOO))
        assertEquals("Base Rose Ink (Copy)", state.activeWearableFor(WearableType.TATTOO, copiedLayer1Id)?.name)
        assertEquals("Sleeve Tribal", state.activeWearableFor(WearableType.TATTOO, layer2Id)?.name)
    }

    @Test
    fun visibleSlidersUpdatesWhenSwitchingSlotsAndFiltersByAvatarSex() {
        val skinSliders =
            BodyShapeEditorLogic.visibleSliders(
                slot = WearableType.SKIN,
                selectedCategory = "Body",
                query = "",
                isMale = false,
            )
        val femaleBodySliders =
            BodyShapeEditorLogic.visibleSliders(
                slot = WearableType.SHAPE,
                selectedCategory = "Body",
                query = "",
                isMale = false,
            )
        val maleTorsoSliders =
            BodyShapeEditorLogic.visibleSliders(
                slot = WearableType.SHAPE,
                selectedCategory = "Torso",
                query = "",
                isMale = true,
            )
        val femaleTorsoSliders =
            BodyShapeEditorLogic.visibleSliders(
                slot = WearableType.SHAPE,
                selectedCategory = "Torso",
                query = "",
                isMale = false,
            )

        assertTrue("Switching back to Shape must return Body sliders", femaleBodySliders.any { it.paramIndex == VisualParams.IDX_HEIGHT })
        assertFalse("Skin sliders must not leak into Shape Body list", skinSliders.any { it.paramIndex == VisualParams.IDX_HEIGHT })
        assertTrue("Female Torso sliders include Breast Size (105)", femaleTorsoSliders.any { it.id == 105 })
        assertFalse("Male Torso sliders exclude Breast Size (105)", maleTorsoSliders.any { it.id == 105 })
        assertTrue("Male Torso sliders include Pectorals (678)", maleTorsoSliders.any { it.id == 678 })
        assertFalse("Female Torso sliders exclude Pectorals (678)", femaleTorsoSliders.any { it.id == 678 })
    }

    @Test
    fun resolveBomHiddenClassicSlotsDetectsClassicPbrMaterialAndOverrideBomTextures() {
        val pbrMaterialId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0001")
        val scene = SceneStore()
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val headAttachment =
            SimObject(
                localId = 501L,
                fullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0002"),
                parentId = 1L,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                textures =
                TextureEntry(
                    default = FaceAppearance(AvatarTextureSlots.BOM_HEAD, white, 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            )
        val pbrBodyAttachment =
            SimObject(
                localId = 502L,
                fullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0003"),
                parentId = 1L,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                materialIds = listOf(pbrMaterialId),
            )
        val overrideAttachment =
            SimObject(
                localId = 503L,
                fullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0004"),
                parentId = 1L,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            )
        scene.applyOverride(
            parseOverridePayload(
                "{'id':i503,'te':[i0],'od':[{'tex':[u${AvatarTextureSlots.BOM_LOWER}]}]}".toByteArray(Charsets.UTF_8),
            ),
        )

        val hidden =
            resolveBomHiddenClassicSlots(
                attachments = listOf(headAttachment, pbrBodyAttachment, overrideAttachment),
                scene = scene,
                peekBaseColorMaterial = { id -> if (id == pbrMaterialId) AvatarTextureSlots.BOM_UPPER else null },
            )

        assertTrue("Classic TextureEntry BoM HEAD must be detected", AvatarTextureSlots.HEAD_BAKED in hidden)
        assertTrue("glTF GltfMaterial BASE_COLOR BoM UPPER must be detected", AvatarTextureSlots.UPPER_BAKED in hidden)
        assertTrue("glTF MaterialOverride BASE_COLOR BoM LOWER must be detected", AvatarTextureSlots.LOWER_BAKED in hidden)
    }

    @Test
    fun syncGatingDisablesWhenDisconnectedUnhydratedOrInProgress() {
        assertFalse(canSyncBodyShapeToGrid(hydrated = false, isConnected = true, syncState = AppearanceSyncState.Idle))
        assertFalse(canSyncBodyShapeToGrid(hydrated = true, isConnected = false, syncState = AppearanceSyncState.Idle))
        assertFalse(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Uploading()))
        assertFalse(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Baking()))
        assertTrue(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Idle))
        assertTrue(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Succeeded()))
        assertTrue(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed())))
    }

    @Test
    fun bodyShapeStudioWiresSyncStateUndoSnackbarAnd48dpTouchTargets() {
        val studioSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val outfitsSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        val buyLandSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        // Real appearanceSyncState & connection state wiring (no optimistic syncedMessage).
        assertTrue("BodyShapeStudio must collect appearanceSyncState", studioSrc.contains("host.session.appearanceSyncState.collectAsStateWithLifecycle()"))
        assertTrue("BodyShapeStudio must collect session state", studioSrc.contains("host.session.state.collectAsStateWithLifecycle()"))
        assertTrue("BodyShapeStudio must render Succeeded banner", studioSrc.contains("AppearanceSyncState.Succeeded") && studioSrc.contains("shape_sync_success_banner"))
        assertTrue("BodyShapeStudio must render Failed banner with Retry", studioSrc.contains("AppearanceSyncState.Failed") && studioSrc.contains("shape_sync_retry_button"))
        assertFalse("BodyShapeStudio must not use optimistic syncedMessage", studioSrc.contains("syncedMessage"))

        // 5-second Undo snackbar on Revert / Reset Neutral restoring only the SHAPE slot & scene preview.
        assertTrue("BodyShapeStudio must wrap Revert / Reset Neutral with showUndoSnackbar", studioSrc.contains("showUndoSnackbar("))
        assertTrue(
            "BodyShapeStudio must restore SHAPE slot snapshot on Undo",
            studioSrc.contains("host.appearanceDraft.restoreSlotSnapshot(") &&
                studioSrc.contains("applyParamsToScene(restored.params)"),
        )

        // 48dp minimum touch targets (no 40.dp / 44.dp sub-48dp chips/buttons).
        val sub48MinHeight = Regex("""minHeight\s*=\s*4[0-7]\.dp""")
        assertFalse("BodyShapeStudio must not have sub-48dp minHeight", sub48MinHeight.containsMatchIn(studioSrc))
        assertFalse("OutfitsAppearanceScreen must not have sub-48dp minHeight", sub48MinHeight.containsMatchIn(outfitsSrc))
        assertFalse("BuyLandModal must not have sub-48dp minHeight", sub48MinHeight.containsMatchIn(buyLandSrc))
    }

    @Test
    fun discardResetNeutralAndUndoPreserveActiveGridHoverHeightInSceneStore() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val initialParams = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 180.toByte() }
        scene.applyAvatarAppearance(
            avatarId = selfId,
            textureEntryBytes = ByteArray(0),
            visualParams = initialParams,
            appearanceVersion = 1,
            cofVersion = 1,
            hoverHeight = Vec3(0f, 0f, 0.25f),
        )
        scene.setAvatarHoverHeight(selfId, 0.25f)

        // User edits Height slider while +0.25m Grid Hover Offset is active.
        val editedParams = VisualParams.writeSlider(initialParams, heightSpec, 0.90f)
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = editedParams,
            activeGridHoverZ = 0.25f,
            editedSpec = heightSpec,
        )
        assertEquals(0.25f, scene.avatarAppearance(selfId)!!.hoverHeight.z, 1e-4f)

        // User drags wearable Shape Hover slider while +0.25m Grid Hover Offset is active:
        // SceneStore.hoverHeight must remain pure Grid Hover (+0.25m) while visualParams[IDX_HOVER] carries Shape Hover.
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val hoverEditedParams = VisualParams.writeSlider(editedParams, hoverSpec, 0.75f)
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = hoverEditedParams,
            activeGridHoverZ = 0.25f,
            editedSpec = hoverSpec,
        )
        val afterHoverSlider = scene.avatarAppearance(selfId)!!
        assertEquals(
            "Dragging Shape Hover slider must not overwrite SceneStore.hoverHeight",
            0.25f,
            afterHoverSlider.hoverHeight.z,
            1e-4f,
        )
        assertEquals(
            VisualParams.hoverHeightZ(hoverEditedParams),
            VisualParams.decode(afterHoverSlider.visualParams).shapeHoverZ,
            1e-4f,
        )

        // Reset Neutral (editedSpec = null, neutral params) must preserve active +0.25m Grid Hover Offset.
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = VisualParams.defaultParams(),
            activeGridHoverZ = 0.25f,
            editedSpec = null,
        )
        assertEquals(
            "Reset Neutral must preserve active AgentPreferences hover offset",
            0.25f,
            scene.avatarAppearance(selfId)!!.hoverHeight.z,
            1e-4f,
        )

        // Undo (editedSpec = null, previous params) must preserve active +0.25m Grid Hover Offset.
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = editedParams,
            activeGridHoverZ = 0.25f,
            editedSpec = null,
        )
        assertEquals(
            "Undo must preserve active AgentPreferences hover offset",
            0.25f,
            scene.avatarAppearance(selfId)!!.hoverHeight.z,
            1e-4f,
        )

        // Discard (editedSpec = null, baseline params) must preserve active +0.25m Grid Hover Offset.
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = initialParams,
            activeGridHoverZ = 0.25f,
            editedSpec = null,
        )
        assertEquals(
            "Discard must preserve active AgentPreferences hover offset",
            0.25f,
            scene.avatarAppearance(selfId)!!.hoverHeight.z,
            1e-4f,
        )
    }

    @Test
    fun multiSlotSaveAndDiscardIsolatePerWearableParameters() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555563")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val skinParamIdx = skinSpec.paramIndex

        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 120.toByte()
            it[skinParamIdx] = 90.toByte()
        }
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape")
            .withSliderNormalized(heightSpec, 120f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
            .withSliderNormalized(skinSpec, 90f / 255f)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L),
        )
        state = state.onWearableLoaded(WearableType.SHAPE, baseShape)
        state = state.onWearableLoaded(WearableType.SKIN, baseSkin)
        val originalSkinByte = state.baselineParams!![skinParamIdx]

        // Edit both Shape and Skin.
        val editedShape = baseShape.withSliderNormalized(heightSpec, 0.90f)
        val afterShapeParams = VisualParams.writeSlider(state.params, heightSpec, 0.90f)
        state = state.onWearableEdited(WearableType.SHAPE, editedShape, afterShapeParams)
        val savedHeightByte = state.params[VisualParams.IDX_HEIGHT]

        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.95f)
        val afterSkinParams = VisualParams.writeSlider(state.params, skinSpec, 0.95f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, afterSkinParams)
        val editedSkinByte = state.params[skinParamIdx]

        assertEquals(setOf(WearableType.SHAPE to null, WearableType.SKIN to null), state.dirtySlots)

        // Save Shape -> updates only Shape bytes in baselineParams and keeps Skin dirty.
        state = state.onWearableSaved(WearableType.SHAPE, editedShape)
        assertEquals(setOf(WearableType.SKIN to null), state.dirtySlots)
        assertTrue("Skin must remain dirty after saving Shape", state.hasAnyDirty)
        assertEquals(savedHeightByte, state.baselineParams!![VisualParams.IDX_HEIGHT])
        assertEquals(
            "Saving Shape must NOT copy unsaved Skin bytes into baselineParams",
            originalSkinByte,
            state.baselineParams!![skinParamIdx],
        )
        assertEquals(
            "Saving Shape must preserve unsaved Skin live preview bytes",
            editedSkinByte,
            state.params[skinParamIdx],
        )

        // Discard Skin -> restores only Skin bytes and preserves the saved Shape.
        state = state.onWearableDiscarded(WearableType.SKIN)
        assertTrue("Discarding last dirty slot must clear dirtySlots", state.dirtySlots.isEmpty())
        assertFalse("Discarding last dirty slot must clear hasAnyDirty", state.hasAnyDirty)
        assertEquals(
            "Discarding Skin must restore Skin bytes to baseline",
            originalSkinByte,
            state.params[skinParamIdx],
        )
        assertEquals(
            "Discarding Skin must preserve saved Shape bytes",
            savedHeightByte,
            state.params[VisualParams.IDX_HEIGHT],
        )
    }

    @Test
    fun hoverHeightUiControlsSupportFullTwoMeterRangeAndAuthoritativeSync() {
        val outfitsSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")
        val prefsSrc = loadPackage("viewer-data", "app.linkpoint.viewer.data")
        val stringsSrc = readAppSource("src/main/res/values/strings.xml")

        // OutfitsAppearanceScreen: Grid Hover Offset card (-2.00m..+2.00m), +/-0.01m steppers, Wearable Shape Hover label.
        assertTrue("strings.xml must define Grid Hover Offset title", stringsSrc.contains(">Grid Hover Offset<"))
        assertTrue("strings.xml must define Wearable Shape Hover label", stringsSrc.contains(">Wearable Shape Hover<"))
        assertTrue("OutfitsAppearanceScreen must use -2.0f..2.0f hover slider range", outfitsSrc.contains("valueRange = -2.0f..2.0f"))
        assertTrue("OutfitsAppearanceScreen must expose shape_hover_minus stepper", outfitsSrc.contains("\"shape_hover_minus\""))
        assertTrue("OutfitsAppearanceScreen must expose shape_hover_plus stepper", outfitsSrc.contains("\"shape_hover_plus\""))
        assertTrue("OutfitsAppearanceScreen must differentiate PARAM_ID_HOVER", outfitsSrc.contains("VisualParams.PARAM_ID_HOVER"))

        // WorldScreen: widened -2.0f..2.0f hover slider range.
        assertTrue("WorldScreen must use -2.0f..2.0f hover slider range", worldSrc.contains("valueRange = -2.0f..2.0f"))
        assertFalse("WorldScreen must not clamp hover slider to -0.5f..0.5f", worldSrc.contains("localHoverHeight.coerceIn(-0.5f, 0.5f)"))

        // Prefs & ViewerHost: -2.0f..2.0f clamp, never push saved hover height on connect, sync authoritative self hover height to UI and Prefs.
        assertTrue("Prefs must clamp avatarHoverHeight to -2.0f..2.0f", prefsSrc.contains("coerceIn(-2.0f, 2.0f)"))
        assertFalse("ViewerHost must not read saved hover height to override server on connect", hostSrc.contains("prefs.avatarHoverHeight("))
        assertTrue("ViewerHost must collect session.authoritativeSelfHoverHeight", hostSrc.contains("session.authoritativeSelfHoverHeight.collect"))
    }

    @Test
    fun saveAsNewAndFailedBakeContractsAreWired() {
        val studioSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val outfitsSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui") +
            loadPackage("viewer-host", "app.linkpoint.viewer.ui")

        assertTrue("BodyShapeStudio must expose shape_error_save_as_new", studioSrc.contains("\"shape_error_save_as_new\""))
        assertTrue("BodyShapeStudio must wire SaveShapeAsDialog", studioSrc.contains("SaveShapeAsDialog("))
        assertTrue("BodyShapeStudio must check requiresSaveAsNew", studioSrc.contains("requiresSaveAsNew"))

        assertTrue(
            "OutfitsAppearanceScreen must check AppearanceSyncState.Failed after wearable saves",
            outfitsSrc.contains("host.session.appearanceSyncState.value") &&
                outfitsSrc.contains("is AppearanceSyncState.Failed"),
        )
    }

    @Test
    fun sharedAppearanceDraftControllerPersistsAcrossScreensAndSyncsDirtyFlagOnTransitions() {
        val selfA = UUID.fromString("11111111-2222-3333-4444-555555555501")
        val selfB = UUID.fromString("11111111-2222-3333-4444-555555555502")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val dirtyTransitions = mutableListOf<Boolean>()
        val controller = AppearanceDraftController(setSessionEditingDirty = { dirtyTransitions += it })

        val baselineA = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 200.toByte() }
        val appearanceA = AvatarAppearanceState(avatarId = selfA, visualParams = baselineA, revision = 1L)
        controller.bindSelfId(selfA, appearanceA)
        assertTrue(controller.state.value.hydrated)
        assertFalse(controller.state.value.hasAnyDirty)
        assertTrue("Hydrating clean appearance must not emit dirty transitions", dirtyTransitions.isEmpty())

        // 1. Edit in AppearanceEditorTab -> Live 3D Preview -> Revert restores baseline and clears dirty.
        val editedParams = VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.2f)
        val _ = controller.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = editedParams)
        assertTrue(controller.state.value.hasAnyDirty)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHAPE))
        assertEquals(listOf(true), dirtyTransitions)

        // Repeated edits while already dirty must not emit duplicate dirty transitions.
        val editedAgain = VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.1f)
        val _ = controller.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = editedAgain)
        assertEquals(listOf(true), dirtyTransitions)

        // Switching to Live 3D Preview binds the same selfId and sees the unsaved edit + original baseline.
        controller.bindSelfId(selfA, appearanceA)
        assertTrue(controller.state.value.canRevert)
        assertEquals(editedAgain[VisualParams.IDX_HEIGHT], controller.state.value.params[VisualParams.IDX_HEIGHT])
        assertEquals(200.toByte(), controller.state.value.baselineParams!![VisualParams.IDX_HEIGHT])

        val reverted = controller.onRevert()
        assertEquals(200.toByte(), reverted.params[VisualParams.IDX_HEIGHT])
        assertFalse(reverted.hasAnyDirty)
        assertFalse(reverted.isSlotDirty(WearableType.SHAPE))
        assertEquals(listOf(true, false), dirtyTransitions)

        // 2. Edit in AppearanceEditorTab -> Live 3D Preview -> Sync to Grid (Failed preserves dirty, Succeeded clears dirty).
        val syncEdited = VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.85f)
        val _ = controller.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = syncEdited)
        assertEquals(listOf(true, false, true), dirtyTransitions)

        controller.onSyncStarted()
        controller.onSyncStateChanged(AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed("Bake timed out")))
        assertTrue("Failed sync must preserve dirty state", controller.state.value.hasAnyDirty)
        assertEquals(listOf(true, false, true), dirtyTransitions)

        controller.onSyncStarted()
        controller.onSyncStateChanged(AppearanceSyncState.Succeeded())
        assertFalse("Succeeded sync must clear dirty state", controller.state.value.hasAnyDirty)
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHAPE))
        assertEquals(syncEdited[VisualParams.IDX_HEIGHT], controller.state.value.baselineParams!![VisualParams.IDX_HEIGHT])
        assertEquals(listOf(true, false, true, false), dirtyTransitions)

        // 3. Edit -> navigate away & return to AppearanceEditorTab -> Discard stays enabled and restores baseline.
        val beforeDiscard = controller.state.value.baselineParams!![VisualParams.IDX_HEIGHT]
        val discardEdit = VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.3f)
        val _ = controller.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = discardEdit)
        controller.bindSelfId(selfA, appearanceA)
        assertTrue("Returning to AppearanceEditorTab must keep Discard enabled", controller.state.value.isSlotDirty(WearableType.SHAPE))
        val discarded = controller.onWearableDiscarded(WearableType.SHAPE)
        assertEquals(beforeDiscard, discarded.params[VisualParams.IDX_HEIGHT])
        assertFalse(discarded.hasAnyDirty)
        assertEquals(listOf(true, false, true, false, true, false), dirtyTransitions)

        // 4. selfId change and explicit reset both clear dirty state and draft edits.
        val dirtyForSwitch = controller.onSliderChanged(heightSpec, 0.95f)
        assertTrue(dirtyForSwitch.hasAnyDirty)
        assertTrue(dirtyForSwitch.isSlotDirty(WearableType.SHAPE))
        val baselineB = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 95.toByte() }
        controller.bindSelfId(selfB, AvatarAppearanceState(avatarId = selfB, visualParams = baselineB, revision = 1L))
        assertFalse("Changing selfId must clear dirty state", controller.state.value.hasAnyDirty)
        assertEquals(95.toByte(), controller.state.value.params[VisualParams.IDX_HEIGHT])

        val _ = controller.onSliderChanged(heightSpec, 0.5f)
        assertTrue(controller.state.value.hasAnyDirty)
        controller.reset(selfId = null, appearance = null)
        assertFalse("Disconnect reset must clear dirty state", controller.state.value.hasAnyDirty)
        assertFalse(controller.state.value.hydrated)
        assertEquals(listOf(true, false, true, false, true, false, true, false, true, false), dirtyTransitions)
    }

    @Test
    fun appearanceDraftControllerSyncsDirtySlotsPerWearableAndReconcilesSessionDivergence() {
        val selfA = UUID.fromString("11111111-2222-3333-4444-555555555511")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        var sessionSlots: Set<WearableType> = emptySet()
        val reportedSlots = mutableListOf<Set<WearableType>>()
        val controller = AppearanceDraftController(
            setSessionDirtySlots = { slots ->
                sessionSlots = slots
                reportedSlots += slots
            },
            getSessionDirtySlots = { sessionSlots },
        )

        val baseline = VisualParams.defaultParams()
        controller.bindSelfId(selfA, AvatarAppearanceState(avatarId = selfA, visualParams = baseline, revision = 1L))
        assertTrue("Clean hydration must not push dirty slot updates", reportedSlots.isEmpty())

        // 1. Editing SHAPE then SKIN must push {SHAPE} then {SHAPE, SKIN} without boolean suppression.
        val shapeEdited = VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.8f)
        val _ = controller.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = shapeEdited)
        val skinEdited = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.7f)
        val _ = controller.onWearableEdited(WearableType.SKIN, nextWearable = null, nextParams = skinEdited)
        assertEquals(
            listOf(setOf(WearableType.SHAPE), setOf(WearableType.SHAPE, WearableType.SKIN)),
            reportedSlots,
        )

        // 2. Saving SKIN pushes {SHAPE} while SHAPE remains dirty.
        controller.onWearableSaved(WearableType.SKIN, savedWearable = null)
        assertEquals(setOf(WearableType.SHAPE), sessionSlots)
        assertEquals(
            listOf(
                setOf(WearableType.SHAPE),
                setOf(WearableType.SHAPE, WearableType.SKIN),
                setOf(WearableType.SHAPE),
            ),
            reportedSlots,
        )

        // 3. If session state diverges externally, the next commit reconciles by re-pushing the dirty slot set.
        sessionSlots = emptySet()
        val shapeEditedAgain = VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.9f)
        val _ = controller.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = shapeEditedAgain)
        assertEquals(setOf(WearableType.SHAPE), sessionSlots)
        assertEquals(4, reportedSlots.size)

        // 4. Saving the last remaining dirty wearable pushes emptySet().
        controller.onWearableSaved(WearableType.SHAPE, savedWearable = null)
        assertTrue(sessionSlots.isEmpty())
        assertFalse(controller.state.value.hasAnyDirty)
        assertEquals(emptySet<WearableType>(), reportedSlots.last())
    }

    @Test
    fun sharedAppearanceDraftContractRemovesLocalStateAndDisposableEffectLeak() {
        val studioSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val outfitsSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

        assertTrue("ViewerHost must own shared AppearanceDraftController", hostSrc.contains("val appearanceDraft = AppearanceDraftController("))
        assertTrue(
            "AppearanceEditorTab must use host.appearanceDraft",
            outfitsSrc.contains("host.appearanceDraft.state.collectAsStateWithLifecycle()"),
        )
        assertFalse("AppearanceEditorTab must not own local BodyShapeEditorState", outfitsSrc.contains("BodyShapeEditorState.initial("))
        assertFalse("AppearanceEditorTab must remove DisposableEffect cleanup leak", outfitsSrc.contains("DisposableEffect(host.session)"))
        assertFalse("AppearanceEditorTab must not call setAppearanceEditingDirty directly", outfitsSrc.contains("setAppearanceEditingDirty("))
        assertTrue("BodyShapeStudioContent must use host.appearanceDraft", studioSrc.contains("host.appearanceDraft.state.collectAsStateWithLifecycle()"))
        assertFalse("BodyShapeStudioContent must not own local BodyShapeEditorState", studioSrc.contains("BodyShapeEditorState.initial("))
    }

    @Test
    fun canEditWearableSlidersRequiresLoadedActiveWearableAndIdleSync() {
        val wearable = LLWearable.createDefault(WearableType.SHAPE, "Test Shape")
        val loaded = WearableLoadState.Loaded(wearable)

        assertFalse(
            "Null loadState must disable wearable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = null,
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            "Loading state must disable wearable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = WearableLoadState.Loading,
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            "LoadFailed state must disable wearable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = WearableLoadState.LoadFailed("timeout"),
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            "Loaded state without active wearable must disable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = loaded,
                hasActiveWearable = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            "Active save must disable wearable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = loaded,
                hasActiveWearable = true,
                saving = true,
                syncActive = false,
            ),
        )
        assertFalse(
            "Active sync must disable wearable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = loaded,
                hasActiveWearable = true,
                saving = false,
                syncActive = true,
            ),
        )
        assertTrue(
            "Loaded state with active wearable and idle save/sync must enable sliders",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = loaded,
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
    }

    @Test
    fun onWearableEditedIgnoresNullWearableDuringLoadingAndLoadFailed() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555570")
        val itemId = UUID.fromString("11111111-2222-3333-4444-555555555571")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseParams = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 150.toByte() }
        val editedParams = VisualParams.writeSlider(baseParams, heightSpec, 0.90f)

        val hydrated =
            BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams, revision = 1L),
            )

        // Loading + null wearable -> ignored.
        val loadingState = hydrated.onWearableLoading(WearableType.SHAPE, itemId)
        val afterLoadingEdit = loadingState.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = editedParams, itemId = itemId)
        assertEquals("Null-wearable edit during Loading must leave state unchanged", loadingState, afterLoadingEdit)
        assertFalse(afterLoadingEdit.isSlotDirty(WearableType.SHAPE, itemId))
        assertEquals(150.toByte(), afterLoadingEdit.params[VisualParams.IDX_HEIGHT])

        // LoadFailed + null wearable -> ignored.
        val failedState = loadingState.onWearableLoadFailed(WearableType.SHAPE, "Asset fetch failed", itemId)
        val afterFailedEdit = failedState.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = editedParams, itemId = itemId)
        assertEquals("Null-wearable edit during LoadFailed must leave state unchanged", failedState, afterFailedEdit)
        assertFalse(afterFailedEdit.isSlotDirty(WearableType.SHAPE, itemId))
        assertEquals(150.toByte(), afterFailedEdit.params[VisualParams.IDX_HEIGHT])

        // Null loadState (hydrated shape-only edit) + null wearable -> still allowed.
        val afterUnloadedShapeEdit = hydrated.onWearableEdited(WearableType.SHAPE, nextWearable = null, nextParams = editedParams)
        assertTrue(afterUnloadedShapeEdit.isSlotDirty(WearableType.SHAPE))
        assertEquals(editedParams[VisualParams.IDX_HEIGHT], afterUnloadedShapeEdit.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun onWearableLoadedRebasesDirtySlotOntoDraftWearablesWhenMissingDraft() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555572")
        val itemId = UUID.fromString("11111111-2222-3333-4444-555555555573")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }
        val serverParams =
            VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 128.toByte()
                it[VisualParams.IDX_TORSO_LENGTH] = 128.toByte()
            }
        val serverWearable =
            LLWearable.createDefault(WearableType.SHAPE, "Server Shape")
                .withSliderNormalized(heightSpec, 128f / 255f)
                .withSliderNormalized(torsoSpec, 128f / 255f)

        // Simulate loading started in AppearanceEditorTab, then user edits Height in BodyShapeStudio
        // (creating a dirty slot without a draftWearables entry) before the fetch completes.
        var state =
            BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L),
            )
        state = state.onWearableLoading(WearableType.SHAPE, itemId)
        state = state.onSliderChanged(heightSpec, 0.90f)
        assertTrue(state.isSlotDirty(WearableType.SHAPE, itemId))
        assertEquals(null, state.draftWearables[WearableType.SHAPE to itemId])

        // When the wearable finishes loading, draftWearables[key] must be populated by rebasing params
        // onto the loaded wearable instead of falling back to unedited savedWearables.
        state = state.onWearableLoaded(WearableType.SHAPE, serverWearable, itemId)
        val rebasedDraft = state.draftWearables[WearableType.SHAPE to itemId]
        assertNotNull("onWearableLoaded must populate draftWearables when dirty slot lacks a draft", rebasedDraft)
        assertEquals(
            "Active wearable must reflect the edited Height rather than unedited server wearable",
            VisualParams.readSlider(state.params, heightSpec),
            state.activeWearableFor(WearableType.SHAPE, itemId)!!.readSliderNormalized(heightSpec),
            1e-3f,
        )
        assertEquals(
            "savedWearables must retain the unedited server wearable for Discard",
            128f / 255f,
            state.savedWearables[WearableType.SHAPE to itemId]!!.readSliderNormalized(heightSpec),
            1e-3f,
        )

        // Subsequent load when draftWearables already exists must preserve the existing draft.
        val existingDraft = rebasedDraft!!.withSliderNormalized(torsoSpec, 0.15f)
        state = state.onWearableEdited(WearableType.SHAPE, existingDraft, VisualParams.writeSlider(state.params, torsoSpec, 0.15f), itemId)
        state = state.onWearableLoaded(WearableType.SHAPE, serverWearable, itemId)
        assertEquals(
            "Existing draftWearables entry must be preserved on reload",
            0.15f,
            state.activeWearableFor(WearableType.SHAPE, itemId)!!.readSliderNormalized(torsoSpec),
            1e-3f,
        )
    }

    @Test
    fun composeInlineNumericEntryCommitsValueOnImeDoneAndTogglesWorldInputFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }
        val selfId = host.session.selfId
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )

        var showStudio by mutableStateOf(true)
        fun settleComposeFrame() {
            Snapshot.sendApplyNotifications()
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showStudio) {
                        BodyShapeStudioContent(host = host)
                    }
                }
            }
            composeRule.waitForIdle()
            assertFalse("worldInput.textInputFocused must start false", host.worldInput.textInputFocused)

            // Tap value chip for Height -> inline numeric field appears and focuses.
            val valueChipTag = "shape_value_chip_${heightSpec.id}"
            val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(valueChipTag))
            val valueChip = composeRule.onNodeWithTag(valueChipTag)
            val _ = valueChip.assertHeightIsAtLeast(48.dp)
            val _ = valueChip.assertWidthIsAtLeast(48.dp)

            // Disable autoAdvance while the focused inline numeric text field is mounted so its
            // cursor-blink animation cannot cause Compose waitForIdle() to hang for 60s.
            composeRule.mainClock.autoAdvance = false
            val _ = valueChip.performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()

            val numericField = composeRule.onNodeWithTag("shape_numeric_input_${heightSpec.id}")
            val _ = numericField.assertIsDisplayed()
            val _ = numericField.assertHeightIsAtLeast(48.dp)
            assertTrue(
                "Focusing inline numeric field must set worldInput.textInputFocused = true",
                host.worldInput.textInputFocused,
            )

            // Enter 75 and commit with IME Done -> params updates and focus clears.
            numericField.performTextReplacement("75")
            settleComposeFrame()
            numericField.performImeAction()
            settleComposeFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            numericField.assertDoesNotExist()
            assertEquals(0, WorldTextInputFocusHandle.activeFocusCount(host.worldInput))
            val expectedByte = (0.75f * 255f).roundToInt().toByte()
            assertEquals(expectedByte, host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
            assertFalse(
                "Dismissing inline numeric field on IME Done must clear worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )

            // Re-open inline numeric field, then dispose the whole composable -> focus clears on dispose.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("shape_value_chip_${heightSpec.id}").performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()
            assertTrue(host.worldInput.textInputFocused)
            assertEquals(1, WorldTextInputFocusHandle.activeFocusCount(host.worldInput))

            composeRule.runOnUiThread {
                showStudio = false
            }
            settleComposeFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse(
                "Disposing focused inline numeric field must clear worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )
            assertEquals(0, WorldTextInputFocusHandle.activeFocusCount(host.worldInput))
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun composeInlineNumericEntryCommitsValueOnTapOutsideBlurAndClearsWorldInputFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }
        val selfId = host.session.selfId
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )

        fun settleComposeFrame() {
            Snapshot.sendApplyNotifications()
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val focusManager = LocalFocusManager.current
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clickable { focusManager.clearFocus() }
                                .testTag("shape_outside_non_text_target"),
                        )
                        BodyShapeStudioContent(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val valueChipTag = "shape_value_chip_${heightSpec.id}"
            val numericFieldTag = "shape_numeric_input_${heightSpec.id}"
            val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(valueChipTag))

            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag(valueChipTag).performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()

            val numericField = composeRule.onNodeWithTag(numericFieldTag)
            val _ = numericField.assertIsDisplayed()
            assertTrue(host.worldInput.textInputFocused)

            numericField.performTextReplacement("64")
            settleComposeFrame()

            val _ = composeRule.onNodeWithTag("shape_outside_non_text_target").performClick()
            settleComposeFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            val expectedByte = (0.64f * 255f).roundToInt().toByte()
            assertEquals(
                "Tap-outside blur must commit the edited numeric draft",
                expectedByte,
                host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT],
            )
            val _ = composeRule.onAllNodesWithTag(numericFieldTag).assertCountEquals(0)
            assertFalse(
                "Tap-outside blur to non-text UI must clear worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )
            val _ = composeRule.onNodeWithTag("shape_slider_search").assertIsNotFocused()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun composeInlineNumericEntryCommitsValueAndKeepsSearchFocusWhenTappingSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }
        val selfId = host.session.selfId
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )

        fun settleComposeFrame() {
            Snapshot.sendApplyNotifications()
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            val valueChipTag = "shape_value_chip_${heightSpec.id}"
            val numericFieldTag = "shape_numeric_input_${heightSpec.id}"
            val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(valueChipTag))

            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag(valueChipTag).performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()

            val numericField = composeRule.onNodeWithTag(numericFieldTag)
            val _ = numericField.assertIsDisplayed()
            assertTrue(host.worldInput.textInputFocused)

            numericField.performTextReplacement("82")
            settleComposeFrame()

            // Tap shape_slider_search while editing -> slider draft commits and search keeps focus.
            val searchField = composeRule.onNodeWithTag("shape_slider_search")
            val _ = searchField.performClick()
            composeRule.mainClock.advanceTimeBy(200L)
            settleComposeFrame()

            val expectedByte = (0.82f * 255f).roundToInt().toByte()
            assertEquals(
                "Tapping shape_slider_search while editing must commit the slider draft",
                expectedByte,
                host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT],
            )
            val _ = composeRule.onAllNodesWithTag(numericFieldTag).assertCountEquals(0)
            val _ = searchField.assertIsFocused()
            assertTrue(
                "worldInput.textInputFocused must remain true while shape_slider_search holds focus",
                host.worldInput.textInputFocused,
            )
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun composeInlineNumericEntryEscapeDragAndResetReleaseFocusWithoutFocusingSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baselineByte = 100.toByte()
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = baselineByte }
        val selfId = host.session.selfId
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )

        fun settleComposeFrame() {
            Snapshot.sendApplyNotifications()
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            val valueChipTag = "shape_value_chip_${heightSpec.id}"
            val numericFieldTag = "shape_numeric_input_${heightSpec.id}"
            val sliderTag = "shape_slider_${heightSpec.id}"
            val resetTag = "shape_slider_reset_${heightSpec.id}"
            val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(valueChipTag))

            // 1. Escape key cancels without committing and releases focus without focusing search.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag(valueChipTag).performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()
            val escapeField = composeRule.onNodeWithTag(numericFieldTag)
            val _ = escapeField.assertIsDisplayed()
            assertTrue(host.worldInput.textInputFocused)
            escapeField.performTextReplacement("90")
            settleComposeFrame()
            val _ = escapeField.performKeyInput { pressKey(Key.Escape) }
            settleComposeFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodesWithTag(numericFieldTag).assertCountEquals(0)
            assertEquals(
                "Escape must cancel inline numeric editing without committing draft",
                baselineByte,
                host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT],
            )
            assertFalse(
                "Escape must clear worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )
            val _ = composeRule.onNodeWithTag("shape_slider_search").assertIsNotFocused()

            // 2. Slider drag start closes inline numeric editing and releases focus without focusing search.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag(valueChipTag).performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()
            val dragField = composeRule.onNodeWithTag(numericFieldTag)
            val _ = dragField.assertIsDisplayed()
            assertTrue(host.worldInput.textInputFocused)
            dragField.performTextReplacement("12")
            settleComposeFrame()
            val _ = composeRule.onNodeWithTag(sliderTag).performTouchInput { swipeRight() }
            settleComposeFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodesWithTag(numericFieldTag).assertCountEquals(0)
            assertNotEquals(
                "Slider drag must update value from baseline",
                baselineByte,
                host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT],
            )
            assertFalse(
                "Slider drag start must clear worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )
            val _ = composeRule.onNodeWithTag("shape_slider_search").assertIsNotFocused()

            // 3. Reset button closes inline numeric editing, restores baseline, and releases focus without focusing search.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag(valueChipTag).performClick()
            composeRule.mainClock.advanceTimeBy(500L)
            settleComposeFrame()
            val resetField = composeRule.onNodeWithTag(numericFieldTag)
            val _ = resetField.assertIsDisplayed()
            assertTrue(host.worldInput.textInputFocused)
            resetField.performTextReplacement("15")
            settleComposeFrame()
            val _ = composeRule.onNodeWithTag(resetTag).performClick()
            settleComposeFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodesWithTag(numericFieldTag).assertCountEquals(0)
            assertEquals(
                "Reset button must restore baseline parameter value",
                baselineByte,
                host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT],
            )
            assertFalse(
                "Reset button must clear worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )
            val _ = composeRule.onNodeWithTag("shape_slider_search").assertIsNotFocused()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun onWearableLoadedPromotesUnkeyedDirtySlotAndRebasesStudioEdits() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555574")
        val itemId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val serverParams = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 128.toByte() }
        val serverWearable =
            LLWearable.createDefault(WearableType.SHAPE, "Server Shape")
                .withSliderNormalized(heightSpec, 128f / 255f)

        // User opens BodyShapeStudio BEFORE opening AppearanceEditorTab, so onSliderChanged runs
        // before onWearableLoading/onWearableLoaded and marks the unkeyed (SHAPE to null) slot dirty.
        var state =
            BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L),
            )
        state = state.onSliderChanged(heightSpec, 0.90f)
        assertTrue(state.isSlotDirty(WearableType.SHAPE, null))
        assertEquals(setOf(WearableType.SHAPE to null), state.dirtySlots)

        // User then opens AppearanceEditorTab, which fetches the keyed worn wearable.
        state = state.onWearableLoading(WearableType.SHAPE, itemId)
        state = state.onWearableLoaded(WearableType.SHAPE, serverWearable, itemId)

        assertTrue(
            "Unkeyed dirty slot must be promoted to keyed (SHAPE to itemId) on load",
            state.isSlotDirty(WearableType.SHAPE, itemId),
        )
        assertEquals(
            "Stale unkeyed (SHAPE to null) dirty entry must be replaced by keyed (SHAPE to itemId) after promotion",
            setOf(WearableType.SHAPE to itemId),
            state.dirtySlots,
        )
        assertNotNull(
            "Rebased draft wearable must be populated for promoted dirty key",
            state.draftWearables[WearableType.SHAPE to itemId],
        )
        assertEquals(
            "Active wearable must reflect the BodyShapeStudio edit instead of snapping back to server value",
            VisualParams.readSlider(state.params, heightSpec),
            state.activeWearableFor(WearableType.SHAPE, itemId)!!.readSliderNormalized(heightSpec),
            1e-3f,
        )
        assertEquals(
            "savedWearables must retain the unedited server value for Discard",
            128f / 255f,
            state.savedWearables[WearableType.SHAPE to itemId]!!.readSliderNormalized(heightSpec),
            1e-3f,
        )

        // Saving the keyed wearable must cleanly clear dirty state without leaving an unkeyed entry behind.
        val saved = state.onWearableSaved(WearableType.SHAPE, state.activeWearableFor(WearableType.SHAPE, itemId), itemId)
        assertFalse("Dirty state must clear completely after saving promoted keyed wearable", saved.hasAnyDirty)
        assertTrue(saved.dirtySlots.isEmpty())
    }

    @Test
    fun shouldSkipWearableFetchRequiresLoadedActiveWearableForDirtySlot() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555576")
        val itemId = UUID.fromString("11111111-2222-3333-4444-555555555577")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val serverParams = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 128.toByte() }
        val serverWearable =
            LLWearable.createDefault(WearableType.SHAPE, "Server Shape")
                .withSliderNormalized(heightSpec, 128f / 255f)

        // Simulate AppearanceEditorTab starting a fetch, getting cancelled when opening BodyShapeStudioSheet,
        // and the user editing Height in BodyShapeStudioSheet before returning to AppearanceEditorTab.
        var state =
            BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L),
            )
        state = state.onWearableLoading(WearableType.SHAPE, itemId)
        state = state.onSliderChanged(heightSpec, 0.85f)

        assertTrue(state.isSlotDirty(WearableType.SHAPE, itemId))
        assertFalse(
            "Dirty slot stuck in Loading after cancelled fetch must NOT skip re-fetch",
            BodyShapeEditorLogic.shouldSkipWearableFetch(state, WearableType.SHAPE, itemId),
        )

        // LoadFailed dirty slot must also NOT skip re-fetch.
        val failedState = state.onWearableLoadFailed(WearableType.SHAPE, "cancelled", itemId)
        assertFalse(
            "Dirty slot in LoadFailed must NOT skip re-fetch",
            BodyShapeEditorLogic.shouldSkipWearableFetch(failedState, WearableType.SHAPE, itemId),
        )

        // Loaded state without an active wearable must NOT skip re-fetch.
        val loadedWithoutActive =
            state.copy(
                wearableLoadStates = state.wearableLoadStates + ((WearableType.SHAPE to itemId) to WearableLoadState.Loaded(serverWearable)),
            )
        assertFalse(
            "Dirty slot with Loaded state but missing active wearable must NOT skip re-fetch",
            BodyShapeEditorLogic.shouldSkipWearableFetch(loadedWithoutActive, WearableType.SHAPE, itemId),
        )

        // Clean loaded slot must NOT skip re-fetch (allows fresh reload on key/retry change).
        val cleanLoaded =
            BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L),
            ).onWearableLoaded(WearableType.SHAPE, serverWearable, itemId)
        assertFalse(
            "Clean loaded slot must NOT skip fetch",
            BodyShapeEditorLogic.shouldSkipWearableFetch(cleanLoaded, WearableType.SHAPE, itemId),
        )

        // Once re-fetch completes via onWearableLoaded, the dirty slot is Loaded with a rebased active wearable,
        // so sliders unlock and subsequent effect runs skip overwriting the active dirty draft.
        val recovered = state.onWearableLoaded(WearableType.SHAPE, serverWearable, itemId)
        assertTrue(
            "Dirty slot with Loaded state and active wearable must skip redundant fetch",
            BodyShapeEditorLogic.shouldSkipWearableFetch(recovered, WearableType.SHAPE, itemId),
        )
        assertTrue(
            "Sliders must unlock once recovered wearable finishes loading",
            BodyShapeEditorLogic.canEditWearableSliders(
                loadState = recovered.loadStateFor(WearableType.SHAPE, itemId),
                hasActiveWearable = recovered.activeWearableFor(WearableType.SHAPE, itemId) != null,
                saving = false,
                syncActive = false,
            ),
        )
    }

    @Test
    fun composeHistoryAndPerSliderResetButtonsExistWith48dpTargetsInBodyShapeStudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }
        val selfId = host.session.selfId
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )
        // Commit an edit so Undo, Compare, and per-slider reset are active.
        val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f)
        assertTrue(
            "Seeded height edit must be undoable before composing",
            host.appearanceDraft.state.value.canUndo,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioContent(host = host)
            }
        }
        composeRule.waitForIdle()
        // Pin the Body category: selectedCategory is rememberSaveable and may be
        // restored from an earlier test, hiding the Height slider (and its reset).
        val _ = composeRule.onNodeWithTag("shape_cat_chip_Body").performScrollTo().performClick()
        composeRule.waitForIdle()

        for (tag in listOf("shape_undo", "shape_redo", "shape_compare")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertExists()
            val _ = node.assertHeightIsAtLeast(48.dp)
            val _ = node.assertWidthIsAtLeast(48.dp)
        }

        val resetTag = "shape_slider_reset_${heightSpec.id}"
        val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(resetTag))
        val resetBtn = composeRule.onNodeWithTag(resetTag)
        val _ = resetBtn.assertHeightIsAtLeast(48.dp)
        val _ = resetBtn.assertWidthIsAtLeast(48.dp)
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(100.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun composeHistoryAndPerSliderResetButtonsExistWith48dpTargetsInAppearanceEditorTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }
        val selfId = host.session.selfId
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )
        val baselineWearable = LLWearable.createDefault(WearableType.SHAPE, "Test Shape")
            .withSliderNormalized(heightSpec, 100f / 255f)
        host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baselineWearable)
        val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceEditorTab(host = host)
            }
        }
        composeRule.waitForIdle()

        val listNode = composeRule.onNodeWithTag("appearance_editor_list")
        val _ = listNode.performScrollToNode(hasTestTag("shape_history_bar"))
        for (tag in listOf("shape_undo", "shape_redo", "shape_compare")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertExists()
            val _ = node.assertHeightIsAtLeast(48.dp)
            val _ = node.assertWidthIsAtLeast(48.dp)
        }

        val resetTag = "appearance_slider_reset_${heightSpec.id}"
        val _ = listNode.performScrollToNode(hasTestTag(resetTag))
        val resetBtn = composeRule.onNodeWithTag(resetTag)
        val _ = resetBtn.assertHeightIsAtLeast(48.dp)
        val _ = resetBtn.assertWidthIsAtLeast(48.dp)
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(100.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun studioToAppearanceHandoffReconcilesPreLoadEditsAndSavesCleanly() {
        val selfId = UUID.fromString("22222222-3333-4444-5555-666666666601")
        val wornShapeId = UUID.fromString("22222222-3333-4444-5555-666666666602")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }
        val dirtyTransitions = mutableListOf<Boolean>()
        val controller = AppearanceDraftController(setSessionEditingDirty = { dirtyTransitions += it })

        val serverShape = LLWearable.createDefault(WearableType.SHAPE, name = "My Tall Shape")
            .withSliderNormalized(heightSpec, 0.4f)
            .withSliderNormalized(torsoSpec, 0.35f)
        val initialParams = serverShape.applyToVisualParams(VisualParams.defaultParams())
        controller.bindSelfId(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )

        // Edit in Body Shape Studio before AppearanceEditorTab has fetched the wearable asset.
        val afterStudio = controller.onSliderChanged(heightSpec, 0.85f, itemId = wornShapeId)
        assertTrue(afterStudio.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertNull("Studio edits must not require pre-fetching wearable", afterStudio.activeWearableFor(WearableType.SHAPE, wornShapeId))
        assertEquals(setOf(WearableType.SHAPE to wornShapeId), afterStudio.dirtySlots)
        assertEquals(listOf(true), dirtyTransitions)

        // AppearanceEditorTab sees activeWearableFor == null, fetches serverShape, and calls onWearableLoaded.
        controller.onWearableLoading(WearableType.SHAPE, wornShapeId)
        controller.onWearableLoaded(WearableType.SHAPE, serverShape, wornShapeId)

        val reconciled = controller.state.value
        assertTrue("Loaded state must be recorded under wornShapeId", reconciled.loadStateFor(WearableType.SHAPE, wornShapeId) is WearableLoadState.Loaded)
        assertTrue("Slot must remain dirty after reconciling Studio edits", reconciled.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertEquals(setOf(WearableType.SHAPE to wornShapeId), reconciled.dirtySlots)
        assertEquals(
            "Saved wearable must keep unedited server height",
            0.4f,
            reconciled.savedWearables[WearableType.SHAPE to wornShapeId]!!.readSliderNormalized(heightSpec),
            0.02f,
        )
        val mergedDraft = reconciled.activeWearableFor(WearableType.SHAPE, wornShapeId)
        assertNotNull(mergedDraft)
        assertEquals(
            "Draft wearable must contain Studio height edit",
            0.85f,
            mergedDraft!!.readSliderNormalized(heightSpec),
            0.02f,
        )
        assertEquals(
            "Draft wearable must preserve untouched server sliders",
            0.35f,
            mergedDraft.readSliderNormalized(torsoSpec),
            0.02f,
        )
        assertEquals("My Tall Shape", mergedDraft.name)
        assertTrue(
            "Save in place must be enabled after Studio handoff",
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = reconciled.loadStateFor(WearableType.SHAPE, wornShapeId),
                isSlotDirty = reconciled.isSlotDirty(WearableType.SHAPE, wornShapeId),
                canModify = true,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        // Also verify placeholder (SHAPE, null) migration when Studio edited before wornItemId was known.
        val nullController = AppearanceDraftController(setSessionEditingDirty = {})
        nullController.bindSelfId(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val _ = nullController.onSliderChanged(heightSpec, 0.9f, itemId = null)
        assertTrue(nullController.state.value.isSlotDirty(WearableType.SHAPE, wornShapeId))
        nullController.onWearableLoaded(WearableType.SHAPE, serverShape, wornShapeId)
        val migrated = nullController.state.value
        assertEquals(setOf(WearableType.SHAPE to wornShapeId), migrated.dirtySlots)
        assertEquals(0.9f, migrated.activeWearableFor(WearableType.SHAPE, wornShapeId)!!.readSliderNormalized(heightSpec), 0.02f)

        // Saving in AppearanceEditorTab clears all SHAPE dirty keys and resets session dirty flag.
        controller.onWearableSaved(WearableType.SHAPE, mergedDraft, itemId = wornShapeId)
        val saved = controller.state.value
        assertFalse(saved.hasAnyDirty)
        assertFalse(saved.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertTrue(saved.dirtySlots.none { it.first == WearableType.SHAPE })
        assertEquals(listOf(true, false), dirtyTransitions)

        // Server appearance updates resume cleanly once saved.
        val serverUpdatedParams = VisualParams.writeSlider(saved.params, heightSpec, 0.25f)
        controller.onAppearanceUpdate(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = serverUpdatedParams, revision = 2L),
        )
        assertEquals(serverUpdatedParams[VisualParams.IDX_HEIGHT], controller.state.value.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun discardAfterStudioEditRestoresSavedWearableAndResumesAppearanceUpdates() {
        val selfId = UUID.fromString("22222222-3333-4444-5555-666666666611")
        val wornShapeId = UUID.fromString("22222222-3333-4444-5555-666666666612")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val dirtyTransitions = mutableListOf<Boolean>()
        val controller = AppearanceDraftController(setSessionEditingDirty = { dirtyTransitions += it })

        val serverShape = LLWearable.createDefault(WearableType.SHAPE, name = "Baseline Shape")
            .withSliderNormalized(heightSpec, 0.3f)
        val initialParams = serverShape.applyToVisualParams(VisualParams.defaultParams())
        controller.bindSelfId(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )

        // Edit in Studio (with null placeholder key) -> open Appearance -> load -> Discard.
        val _ = controller.onSliderChanged(heightSpec, 0.92f)
        controller.onWearableLoaded(WearableType.SHAPE, serverShape, wornShapeId)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertEquals(listOf(true), dirtyTransitions)

        val discarded = controller.onWearableDiscarded(WearableType.SHAPE, wornShapeId)
        assertFalse(discarded.hasAnyDirty)
        assertFalse(discarded.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertTrue(discarded.dirtySlots.isEmpty())
        assertEquals(initialParams[VisualParams.IDX_HEIGHT], discarded.params[VisualParams.IDX_HEIGHT])
        assertEquals(
            0.3f,
            discarded.activeWearableFor(WearableType.SHAPE, wornShapeId)!!.readSliderNormalized(heightSpec),
            0.02f,
        )
        assertEquals(listOf(true, false), dirtyTransitions)

        // Server appearance updates resume after Discard.
        val nextServerParams = VisualParams.writeSlider(discarded.params, heightSpec, 0.7f)
        controller.onAppearanceUpdate(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = nextServerParams, revision = 2L),
        )
        assertEquals(nextServerParams[VisualParams.IDX_HEIGHT], controller.state.value.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun saveAsNewShapeRekeysDraftMapsInBothEditors() {
        val selfId = UUID.fromString("22222222-3333-4444-5555-666666666621")
        val oldShapeId = UUID.fromString("22222222-3333-4444-5555-666666666622")
        val newShapeId = UUID.fromString("22222222-3333-4444-5555-666666666623")
        val studioNewShapeId = UUID.fromString("22222222-3333-4444-5555-666666666624")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val dirtyTransitions = mutableListOf<Boolean>()
        val controller = AppearanceDraftController(setSessionEditingDirty = { dirtyTransitions += it })

        val originalShape = LLWearable.createDefault(WearableType.SHAPE, name = "Read-Only Shape")
            .withSliderNormalized(heightSpec, 0.5f)
        val initialParams = originalShape.applyToVisualParams(VisualParams.defaultParams())
        controller.bindSelfId(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHAPE, originalShape, oldShapeId)

        // 1. Edit in Studio, then Save as New Shape via AppearanceEditorTab (onWearableSaved with newItemId).
        val _ = controller.onSliderChanged(heightSpec, 0.8f, itemId = oldShapeId)
        val editedCopy = controller.state.value.activeWearableFor(WearableType.SHAPE, oldShapeId)!!.copy(name = "My New Shape")
        controller.onWearableSaved(
            slot = WearableType.SHAPE,
            savedWearable = editedCopy,
            itemId = oldShapeId,
            newItemId = newShapeId,
        )

        val afterAppearanceSaveAs = controller.state.value
        assertFalse(afterAppearanceSaveAs.hasAnyDirty)
        assertEquals(setOf(WearableType.SHAPE to newShapeId), afterAppearanceSaveAs.wearableLoadStates.keys)
        assertEquals(setOf(WearableType.SHAPE to newShapeId), afterAppearanceSaveAs.savedWearables.keys)
        assertEquals(setOf(WearableType.SHAPE to newShapeId), afterAppearanceSaveAs.draftWearables.keys)
        assertTrue(afterAppearanceSaveAs.dirtySlots.isEmpty())
        assertNull(afterAppearanceSaveAs.activeWearableFor(WearableType.SHAPE, oldShapeId))
        assertEquals("My New Shape", afterAppearanceSaveAs.activeWearableFor(WearableType.SHAPE, newShapeId)?.name)
        assertEquals(listOf(true, false), dirtyTransitions)

        // 2. Continue editing in Studio under newShapeId, then Save as New Shape via BodyShapeStudio sync collector.
        val _ = controller.onSliderChanged(heightSpec, 0.65f, itemId = newShapeId)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHAPE, newShapeId))
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHAPE, oldShapeId))
        controller.onSyncStarted()
        controller.onSyncStateChanged(AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedNewShapeSynced("My Shape")), shapeItemId = studioNewShapeId)

        val afterStudioSaveAs = controller.state.value
        assertFalse(afterStudioSaveAs.hasAnyDirty)
        assertEquals(setOf(WearableType.SHAPE to studioNewShapeId), afterStudioSaveAs.wearableLoadStates.keys)
        assertEquals(setOf(WearableType.SHAPE to studioNewShapeId), afterStudioSaveAs.savedWearables.keys)
        assertEquals(setOf(WearableType.SHAPE to studioNewShapeId), afterStudioSaveAs.draftWearables.keys)
        assertTrue(afterStudioSaveAs.dirtySlots.isEmpty())
        assertNull(afterStudioSaveAs.activeWearableFor(WearableType.SHAPE, newShapeId))
        assertEquals(
            0.65f,
            afterStudioSaveAs.activeWearableFor(WearableType.SHAPE, studioNewShapeId)!!.readSliderNormalized(heightSpec),
            0.02f,
        )
        assertEquals(listOf(true, false, true, false), dirtyTransitions)
    }

    @Test
    fun multiLayerClothingDraftsRemainIsolatedAcrossLoadEditSaveAndDiscard() {
        val shirtLayerA = UUID.fromString("22222222-3333-4444-5555-666666666631")
        val shirtLayerB = UUID.fromString("22222222-3333-4444-5555-666666666632")
        val shirtCopyA = UUID.fromString("22222222-3333-4444-5555-666666666633")
        val texA = UUID.fromString("22222222-3333-4444-5555-666666666634")
        val texB = UUID.fromString("22222222-3333-4444-5555-666666666635")

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Base Tee")
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Over Shirt")
        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB)

        // Edit layer A; layer B must stay clean and untouched.
        val editedA = baseShirtA.withTexture(AvatarTextureSlots.UPPER_SHIRT, texA)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, state.params, shirtLayerA)
        assertTrue(state.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertFalse(state.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertFalse("Multi-layer null query must not match non-null dirty layer", state.isSlotDirty(WearableType.SHIRT, null))
        assertEquals(texA, state.activeWearableFor(WearableType.SHIRT, shirtLayerA)?.textures?.get(AvatarTextureSlots.UPPER_SHIRT))
        assertNull(state.activeWearableFor(WearableType.SHIRT, shirtLayerB)?.textures?.get(AvatarTextureSlots.UPPER_SHIRT))

        // Edit layer B and discard layer B; layer A must keep its dirty draft.
        val editedB = baseShirtB.withTexture(AvatarTextureSlots.UPPER_SHIRT, texB)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, state.params, shirtLayerB)
        state = state.onWearableDiscarded(WearableType.SHIRT, shirtLayerB)
        assertFalse(state.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertTrue(state.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertEquals(texA, state.activeWearableFor(WearableType.SHIRT, shirtLayerA)?.textures?.get(AvatarTextureSlots.UPPER_SHIRT))

        // Save layer A as a copy; layer B loadState, saved, and draft must stay intact.
        val savedCopyA = editedA.copy(name = "Base Tee (Copy)")
        state = state.onWearableSaved(WearableType.SHIRT, savedCopyA, itemId = shirtLayerA, newItemId = shirtCopyA)
        assertFalse(state.hasAnyDirty)
        assertNull(state.activeWearableFor(WearableType.SHIRT, shirtLayerA))
        assertEquals("Base Tee (Copy)", state.activeWearableFor(WearableType.SHIRT, shirtCopyA)?.name)
        assertEquals("Over Shirt", state.activeWearableFor(WearableType.SHIRT, shirtLayerB)?.name)
        assertTrue(state.loadStateFor(WearableType.SHIRT, shirtLayerB) is WearableLoadState.Loaded)
    }

    @Test
    fun multiLayerDiscardPreservesDirtySiblingVisualParamsAndSkipsMissingDrafts() {
        val shirtLayerA = UUID.fromString("22222222-3333-4444-5555-666666666641")
        val shirtLayerB = UUID.fromString("22222222-3333-4444-5555-666666666642")
        val missingDraftLayer = UUID.fromString("22222222-3333-4444-5555-666666666643")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Base Tee")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.40f)
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Over Shirt")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.40f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB)
        val initialBaseline = requireNotNull(state.baselineParams)
        val baselineSleeveByte = initialBaseline[sleeveSpec.paramIndex]
        val baselineBottomByte = initialBaseline[bottomSpec.paramIndex]

        // Edit Sleeve Length on layer A and Bottom Length on layer B.
        val editedA = baseShirtA.withSliderNormalized(sleeveSpec, 0.90f)
        val paramsAfterA = VisualParams.writeSlider(state.params, sleeveSpec, 0.90f)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, paramsAfterA, shirtLayerA)
        val editedSleeveByte = state.params[sleeveSpec.paramIndex]

        val editedB = baseShirtB.withSliderNormalized(bottomSpec, 0.10f)
        val paramsAfterB = VisualParams.writeSlider(state.params, bottomSpec, 0.10f)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, paramsAfterB, shirtLayerB)
        val editedBottomByte = state.params[bottomSpec.paramIndex]
        assertNotEquals(baselineSleeveByte, editedSleeveByte)
        assertNotEquals(baselineBottomByte, editedBottomByte)

        // Include a dirty sibling key that has no draftWearables entry; discard must skip it safely.
        state = state.copy(dirtySlots = state.dirtySlots + (WearableType.SHIRT to missingDraftLayer))

        // Discard layer B: layer B's parameter reverts to its saved/baseline value, while layer A's preview value survives.
        val afterDiscardB = state.onWearableDiscarded(WearableType.SHIRT, shirtLayerB)
        assertFalse(afterDiscardB.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertTrue(afterDiscardB.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertEquals(
            "Discarding layer B must keep dirty sibling layer A's visual param in params",
            editedSleeveByte,
            afterDiscardB.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Discarding layer B must restore layer B's visual param to its saved value",
            baselineBottomByte,
            afterDiscardB.params[bottomSpec.paramIndex],
        )
    }

    @Test
    fun multiLayerSaveKeepsBaselineFreeOfDirtySiblingVisualParams() {
        val shirtLayerA = UUID.fromString("22222222-3333-4444-5555-666666666651")
        val shirtLayerB = UUID.fromString("22222222-3333-4444-5555-666666666652")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Base Tee")
            .withSliderNormalized(sleeveSpec, 0.30f)
            .withSliderNormalized(bottomSpec, 0.45f)
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Over Shirt")
            .withSliderNormalized(sleeveSpec, 0.30f)
            .withSliderNormalized(bottomSpec, 0.45f)

        val wornOrder = listOf<UUID?>(shirtLayerB, shirtLayerA)
        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA, wornOrder)
        val initialBaseline = requireNotNull(state.baselineParams)
        val baselineSleeveByte = initialBaseline[sleeveSpec.paramIndex]
        val baselineBottomByte = initialBaseline[bottomSpec.paramIndex]

        // Edit Sleeve Length on layer A and Bottom Length on layer B.
        val editedA = baseShirtA.withSliderNormalized(sleeveSpec, 0.85f)
        val paramsAfterA = VisualParams.writeSlider(state.params, sleeveSpec, 0.85f)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, paramsAfterA, shirtLayerA)
        val editedSleeveByte = state.params[sleeveSpec.paramIndex]

        val editedB = baseShirtB.withSliderNormalized(bottomSpec, 0.05f)
        val paramsAfterB = VisualParams.writeSlider(state.params, bottomSpec, 0.05f)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, paramsAfterB, shirtLayerB)
        val editedBottomByte = state.params[bottomSpec.paramIndex]
        assertNotEquals(baselineSleeveByte, editedSleeveByte)
        assertNotEquals(baselineBottomByte, editedBottomByte)

        // Save layer A while layer B is still dirty: baseline gets layer A's saved value, NOT layer B's unsaved edit.
        val afterSaveA = state.onWearableSaved(WearableType.SHIRT, editedA, itemId = shirtLayerA)
        val afterSaveABaseline = requireNotNull(afterSaveA.baselineParams)
        assertFalse(afterSaveA.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertTrue(afterSaveA.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertEquals(
            "Saving layer A must record layer A's saved visual param in baselineParams",
            editedSleeveByte,
            afterSaveABaseline[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Saving layer A must not copy dirty sibling layer B's unsaved visual param into baselineParams",
            baselineBottomByte,
            afterSaveABaseline[bottomSpec.paramIndex],
        )

        // Saving layer A with null savedWearable while layer B is still dirty must preserve currentBaseline cleanly.
        val afterNullSaveA = state.onWearableSaved(WearableType.SHIRT, savedWearable = null, itemId = shirtLayerA)
        val afterNullSaveABaseline = requireNotNull(afterNullSaveA.baselineParams)
        assertEquals(
            "Null savedWearable with dirty sibling must keep baseline Sleeve Length clean",
            baselineSleeveByte,
            afterNullSaveABaseline[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Null savedWearable with dirty sibling must keep baseline Bottom Length clean",
            baselineBottomByte,
            afterNullSaveABaseline[bottomSpec.paramIndex],
        )

        // Discarding layer B after saving layer A restores layer B to baseline while keeping layer A's saved value.
        val afterDiscardB = afterSaveA.onWearableDiscarded(WearableType.SHIRT, shirtLayerB)
        assertFalse(afterDiscardB.hasAnyDirty)
        assertEquals(baselineBottomByte, afterDiscardB.params[bottomSpec.paramIndex])
    }

    @Test
    fun singleLayerSaveWithNullWearableStillCopiesLiveSlotBytesIntoBaseline() {
        val skinItemId = UUID.fromString("22222222-3333-4444-5555-666666666661")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, name = "Base Skin")
            .withSliderNormalized(skinSpec, 0.25f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.80f)
        val editedParams = VisualParams.writeSlider(state.params, skinSpec, 0.80f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, editedParams, skinItemId)
        val editedSkinByte = state.params[skinSpec.paramIndex]

        val afterNullSave = state.onWearableSaved(WearableType.SKIN, savedWearable = null, itemId = skinItemId)
        assertFalse(afterNullSave.hasAnyDirty)
        assertEquals(
            "Single-layer save with null savedWearable must still copy live slot bytes into baselineParams",
            editedSkinByte,
            requireNotNull(afterNullSave.baselineParams)[skinSpec.paramIndex],
        )
    }

    @Test
    fun resetNeutralPreservesCleanHydratedNonShapeBytesAndHandlesShortParams() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555571")
        val skinParamIdx = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }.paramIndex
        val hairParamIdx = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }.paramIndex
        val eyesParamIdx = VisualParams.slidersFor(WearableType.EYES).first { it.paramIndex >= 0 }.paramIndex
        val neutralDefaults = VisualParams.defaultParams()

        val hydratedParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 210.toByte()
            it[VisualParams.IDX_TORSO_LENGTH] = 45.toByte()
            it[skinParamIdx] = 201.toByte()
            it[hairParamIdx] = 77.toByte()
            it[eyesParamIdx] = 188.toByte()
        }
        val cleanState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = hydratedParams, revision = 1L),
        )
        assertFalse(cleanState.hasAnyDirty)

        // Reset Neutral with no dirty slots must reset only SHAPE bytes and preserve all non-shape bytes.
        val afterReset = cleanState.onResetNeutral()
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(neutralDefaults[VisualParams.IDX_TORSO_LENGTH], afterReset.params[VisualParams.IDX_TORSO_LENGTH])
        assertEquals("Clean hydrated Skin byte must survive Reset Neutral", 201.toByte(), afterReset.params[skinParamIdx])
        assertEquals("Clean hydrated Hair byte must survive Reset Neutral", 77.toByte(), afterReset.params[hairParamIdx])
        assertEquals("Clean hydrated Eyes byte must survive Reset Neutral", 188.toByte(), afterReset.params[eyesParamIdx])
        assertTrue("SHAPE must be dirty when baseline shape differed from neutral", afterReset.isSlotDirty(WearableType.SHAPE))
        assertEquals(setOf(WearableType.SHAPE to null), afterReset.dirtySlots)

        // When baseline shape bytes already match neutral defaults, Reset Neutral keeps SHAPE clean while preserving non-shape bytes.
        val alreadyNeutralShapeParams = neutralDefaults.copyOf().also {
            it[skinParamIdx] = 144.toByte()
            it[hairParamIdx] = 33.toByte()
        }
        val neutralBaselineState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = alreadyNeutralShapeParams, revision = 2L),
        )
        val afterNeutralReset = neutralBaselineState.onResetNeutral()
        assertFalse("SHAPE must remain clean when neutral bytes match baseline", afterNeutralReset.hasAnyDirty)
        assertTrue(afterNeutralReset.dirtySlots.isEmpty())
        assertEquals(144.toByte(), afterNeutralReset.params[skinParamIdx])
        assertEquals(33.toByte(), afterNeutralReset.params[hairParamIdx])

        // Short/unhydrated params arrays are padded safely before copying only SHAPE bytes.
        val shortParams = ByteArray(10) { 99.toByte() }
        val shortState = BodyShapeEditorState(params = shortParams)
        val afterShortReset = shortState.onResetNeutral()
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, afterShortReset.params.size)
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterShortReset.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun resetNeutralPreservesDirtySkinAndHairSlotsAndDraftWearables() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555572")
        val shapeItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111102")
        val hairItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val serverParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 175.toByte()
            it[skinSpec.paramIndex] = 80.toByte()
            it[hairSpec.paramIndex] = 60.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape").withSliderNormalized(heightSpec, 175f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin").withSliderNormalized(skinSpec, 80f / 255f)
        val baseHair = LLWearable.createDefault(WearableType.HAIR, "My Hair").withSliderNormalized(hairSpec, 60f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        controller.onWearableLoaded(WearableType.HAIR, baseHair, hairItemId)

        // Edit Shape, Skin, and Hair.
        val editedShape = baseShape.withSliderNormalized(heightSpec, 0.92f)
        val _ = controller.onWearableEdited(
            WearableType.SHAPE,
            editedShape,
            VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.92f),
            shapeItemId,
        )
        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.85f)
        val _ = controller.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.85f),
            skinItemId,
        )
        val editedHair = baseHair.withSliderNormalized(hairSpec, 0.15f)
        val _ = controller.onWearableEdited(
            WearableType.HAIR,
            editedHair,
            VisualParams.writeSlider(controller.state.value.params, hairSpec, 0.15f),
            hairItemId,
        )

        val preReset = controller.state.value
        val editedHeightByte = preReset.params[VisualParams.IDX_HEIGHT]
        val editedSkinByte = preReset.params[skinSpec.paramIndex]
        val editedHairByte = preReset.params[hairSpec.paramIndex]

        // Reset Neutral with shapeItemId resets only SHAPE bytes and draft wearable, keeping Skin and Hair dirty and intact.
        val afterReset = controller.onResetNeutral(shapeItemId)
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals("Dirty Skin byte must survive Reset Neutral", editedSkinByte, afterReset.params[skinSpec.paramIndex])
        assertEquals("Dirty Hair byte must survive Reset Neutral", editedHairByte, afterReset.params[hairSpec.paramIndex])
        assertTrue(afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue(afterReset.isSlotDirty(WearableType.SKIN, skinItemId))
        assertTrue(afterReset.isSlotDirty(WearableType.HAIR, hairItemId))
        assertEquals(editedSkin, afterReset.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals(editedHair, afterReset.activeWearableFor(WearableType.HAIR, hairItemId))
        assertEquals(
            heightSpec.defaultNormalized,
            afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId)!!.readSliderNormalized(heightSpec),
            1e-3f,
        )

        // Undo restores SHAPE bytes and draft wearable while leaving Skin and Hair untouched.
        val afterUndo = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preReset.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = preReset.params,
            wasSlotDirty = true,
            itemId = shapeItemId,
        )
        assertEquals(editedHeightByte, afterUndo.params[VisualParams.IDX_HEIGHT])
        assertEquals(editedSkinByte, afterUndo.params[skinSpec.paramIndex])
        assertEquals(editedHairByte, afterUndo.params[hairSpec.paramIndex])
        assertEquals(editedShape, afterUndo.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(editedSkin, afterUndo.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals(editedHair, afterUndo.activeWearableFor(WearableType.HAIR, hairItemId))
    }

    @Test
    fun resetNeutralPreservesMaleAvatarSexInWireParamsAndDraftWearable() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555574")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val maleParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
            it[VisualParams.IDX_HEIGHT] = 215.toByte()
            it[VisualParams.IDX_TORSO_LENGTH] = 40.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = maleParams, revision = 1L))
        val maleShape = LLWearable.createDefault(WearableType.SHAPE, "Male Shape")
            .withSliderNormalized(maleSpec, 1f)
            .withSliderNormalized(heightSpec, 215f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, maleShape, shapeItemId)
        assertTrue(controller.state.value.isMale)

        val afterReset = controller.onResetNeutral(shapeItemId)
        assertTrue("Male avatar must remain male after Reset Neutral", afterReset.isMale)
        assertEquals(255.toByte(), afterReset.params[VisualParams.IDX_MALE])
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(neutralDefaults[VisualParams.IDX_TORSO_LENGTH], afterReset.params[VisualParams.IDX_TORSO_LENGTH])
        val resetWearable = requireNotNull(afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(1f, resetWearable.readSliderNormalized(maleSpec), 1e-3f)
        assertEquals(heightSpec.defaultNormalized, resetWearable.readSliderNormalized(heightSpec), 1e-3f)
        assertTrue("SHAPE must be dirty when male proportions differed from neutral", afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertEquals(1, afterReset.undoStack.size)
    }

    @Test
    fun resetNeutralPreservesFemaleAvatarSexInWireParamsAndDraftWearable() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val femaleParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 0.toByte()
            it[VisualParams.IDX_HEIGHT] = 220.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = femaleParams, revision = 1L))
        val femaleShape = LLWearable.createDefault(WearableType.SHAPE, "Female Shape")
            .withSliderNormalized(maleSpec, 0f)
            .withSliderNormalized(heightSpec, 220f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, femaleShape, shapeItemId)
        assertFalse(controller.state.value.isMale)

        val afterReset = controller.onResetNeutral(shapeItemId)
        assertFalse("Female avatar must remain female after Reset Neutral", afterReset.isMale)
        assertEquals(0.toByte(), afterReset.params[VisualParams.IDX_MALE])
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        val resetWearable = requireNotNull(afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(0f, resetWearable.readSliderNormalized(maleSpec), 1e-3f)
        assertEquals(heightSpec.defaultNormalized, resetWearable.readSliderNormalized(heightSpec), 1e-3f)
        assertTrue(afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
    }

    @Test
    fun resetNeutralKeepsCleanNeutralMaleBaselineCleanWithoutNoOpUndo() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555576")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111103")
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val neutralMaleParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
        }

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = neutralMaleParams, revision = 1L))
        var neutralMaleShape = LLWearable.createDefault(WearableType.SHAPE, "Neutral Male Shape")
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            neutralMaleShape = neutralMaleShape.withSliderNormalized(
                spec,
                if (spec.paramIndex == VisualParams.IDX_MALE) 1f else spec.defaultNormalized,
            )
        }
        controller.onWearableLoaded(WearableType.SHAPE, neutralMaleShape, shapeItemId)

        val afterReset = controller.onResetNeutral(shapeItemId)
        assertTrue(afterReset.isMale)
        assertEquals(255.toByte(), afterReset.params[VisualParams.IDX_MALE])
        assertEquals(
            1f,
            requireNotNull(afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId)).readSliderNormalized(maleSpec),
            1e-3f,
        )
        assertFalse("Already-neutral male baseline must stay clean", afterReset.hasAnyDirty)
        assertTrue(afterReset.dirtySlots.isEmpty())
        assertTrue("Already-neutral male reset must not push a no-op undo entry", afterReset.undoStack.isEmpty())
    }

    @Test
    fun resetNeutralClearsActiveMorphBlendSessionAndPreviewParams() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555577")
        val targetItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111104")
        val neutralDefaults = VisualParams.defaultParams()
        val maleParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
            it[VisualParams.IDX_HEIGHT] = 190.toByte()
        }
        val targetParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
            it[VisualParams.IDX_HEIGHT] = 250.toByte()
        }

        val initialState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = maleParams, revision = 1L),
        ).copy(
            morphBlend = BodyShapeMorphBlendState(
                active = true,
                targetItemId = targetItemId,
                targetName = "Tall Male Target",
                targetParams = targetParams,
                targetIsMale = true,
                blendFactor = 0.75f,
            ),
        )
        assertTrue(initialState.morphBlend.active)
        assertNotEquals(initialState.params[VisualParams.IDX_HEIGHT], initialState.previewParams[VisualParams.IDX_HEIGHT])

        val afterReset = initialState.onResetNeutral()
        assertEquals(BodyShapeMorphBlendState(), afterReset.morphBlend)
        assertFalse(afterReset.morphBlend.active)
        assertTrue(afterReset.isMale)
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(
            "previewParams must reflect neutral params without stale morph target blending",
            neutralDefaults[VisualParams.IDX_HEIGHT],
            afterReset.previewParams[VisualParams.IDX_HEIGHT],
        )
        assertTrue(afterReset.params.contentEquals(afterReset.previewParams))
    }

    @Test
    fun undoAfterResetNeutralPreservesConcurrentNonShapeEdits() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555573")
        val shapeItemId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val serverParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 150.toByte()
            it[skinSpec.paramIndex] = 70.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Studio Shape").withSliderNormalized(heightSpec, 150f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Studio Skin").withSliderNormalized(skinSpec, 70f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

        // Edit Shape, capture slot snapshot (as BodyShapeStudio.handleResetNeutral does), then Reset Neutral.
        val editedShapeState = controller.onSliderChanged(heightSpec, 0.85f)
        val preResetHeightByte = editedShapeState.params[VisualParams.IDX_HEIGHT]
        val previousWearable = editedShapeState.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val previousParams = editedShapeState.params.copyOf()
        val wasSlotDirty = editedShapeState.hasDirtyLayerInSlot(WearableType.SHAPE)

        val resetState = controller.onResetNeutral()
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], resetState.params[VisualParams.IDX_HEIGHT])
        assertEquals(70.toByte(), resetState.params[skinSpec.paramIndex])

        // Before Undo is pressed, user makes a concurrent Skin edit.
        val concurrentSkin = baseSkin.withSliderNormalized(skinSpec, 0.92f)
        val concurrentParams = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.92f)
        val _ = controller.onWearableEdited(WearableType.SKIN, concurrentSkin, concurrentParams, skinItemId)
        val concurrentSkinByte = controller.state.value.params[skinSpec.paramIndex]

        // Undo Reset Neutral via slot-scoped restoreSlotSnapshot (without explicit itemId, resolving via activeKeyFor).
        val restored = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
        )
        assertEquals("Undo must restore pre-reset Shape byte", preResetHeightByte, restored.params[VisualParams.IDX_HEIGHT])
        assertEquals("Undo must preserve concurrent Skin edit byte", concurrentSkinByte, restored.params[skinSpec.paramIndex])
        assertTrue("Undo must preserve Shape dirty flag", restored.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue("Undo must preserve concurrent Skin dirty flag", restored.isSlotDirty(WearableType.SKIN, skinItemId))
        assertEquals(previousWearable, restored.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(concurrentSkin, restored.activeWearableFor(WearableType.SKIN, skinItemId))

        // Short previousParams passed to restoreSlotSnapshot is padded safely without wiping non-shape bytes.
        val restoredFromShort = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = ByteArray(4),
            wasSlotDirty = true,
            itemId = shapeItemId,
        )
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, restoredFromShort.params.size)
        assertEquals("Short previousParams must not wipe concurrent Skin byte", concurrentSkinByte, restoredFromShort.params[skinSpec.paramIndex])
    }

    @Test
    fun undoAfterRevertPreservesConcurrentNonShapeEditsSavesAndLoadStates() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val hairItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val serverParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 145.toByte()
            it[skinSpec.paramIndex] = 60.toByte()
            it[hairSpec.paramIndex] = 80.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Studio Shape").withSliderNormalized(heightSpec, 145f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Studio Skin").withSliderNormalized(skinSpec, 60f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        controller.onWearableLoading(WearableType.HAIR, hairItemId)

        // Edit SHAPE, capture slot snapshot (as BodyShapeStudio.handleRevert does), then revert SHAPE.
        val editedShapeState = controller.onSliderChanged(heightSpec, 0.88f, shapeItemId)
        val preRevertHeightByte = editedShapeState.params[VisualParams.IDX_HEIGHT]
        val previousWearable = editedShapeState.activeWearableFor(WearableType.SHAPE, shapeItemId)
            ?: editedShapeState.activeWearableFor(WearableType.SHAPE)
        val previousParams = editedShapeState.params.copyOf()
        val wasSlotDirty = editedShapeState.hasDirtyLayerInSlot(WearableType.SHAPE)

        val revertedState = controller.onRevert()
        assertEquals(145.toByte(), revertedState.params[VisualParams.IDX_HEIGHT])
        assertFalse(revertedState.hasDirtyLayerInSlot(WearableType.SHAPE))

        // While the 5-second Undo snackbar is visible:
        // 1. User makes a concurrent Skin edit.
        val concurrentSkin = baseSkin.withSliderNormalized(skinSpec, 0.90f)
        val concurrentSkinParams = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.90f)
        val _ = controller.onWearableEdited(WearableType.SKIN, concurrentSkin, concurrentSkinParams, skinItemId)
        val concurrentSkinByte = controller.state.value.params[skinSpec.paramIndex]

        // 2. Hair finishes loading, is edited, and is saved (updating load state, savedWearables, and baselineParams).
        val loadedHair = LLWearable.createDefault(WearableType.HAIR, "Studio Hair").withSliderNormalized(hairSpec, 80f / 255f)
        controller.onWearableLoaded(WearableType.HAIR, loadedHair, hairItemId)
        val savedHair = loadedHair.withSliderNormalized(hairSpec, 0.25f)
        val savedHairParams = VisualParams.writeSlider(controller.state.value.params, hairSpec, 0.25f)
        val _ = controller.onWearableEdited(WearableType.HAIR, savedHair, savedHairParams, hairItemId)
        controller.onWearableSaved(WearableType.HAIR, savedHair, hairItemId)
        val savedHairByte = controller.state.value.params[hairSpec.paramIndex]
        val expectedBaseline = controller.state.value.baselineParams?.copyOf()

        // 3. Another sync starts (syncPending becomes true).
        controller.onSyncStarted()
        assertTrue(controller.state.value.syncPending)

        // Undo Revert via slot-scoped restoreSlotSnapshot with explicit shapeItemId.
        val restored = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
            itemId = shapeItemId,
        )
        assertEquals("Undo must restore pre-revert Shape byte", preRevertHeightByte, restored.params[VisualParams.IDX_HEIGHT])
        assertEquals("Undo must preserve concurrent Skin edit byte", concurrentSkinByte, restored.params[skinSpec.paramIndex])
        assertEquals("Undo must preserve saved Hair byte", savedHairByte, restored.params[hairSpec.paramIndex])
        assertTrue("Undo must restore Shape dirty flag", restored.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue("Undo must preserve concurrent Skin dirty flag", restored.isSlotDirty(WearableType.SKIN, skinItemId))
        assertFalse("Undo must preserve clean saved Hair slot", restored.isSlotDirty(WearableType.HAIR, hairItemId))
        assertEquals(previousWearable, restored.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(concurrentSkin, restored.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals(savedHair, restored.savedWearables[WearableType.HAIR to hairItemId])
        assertEquals(WearableLoadState.Loaded(savedHair), restored.wearableLoadStates[WearableType.HAIR to hairItemId])
        assertTrue("Undo must preserve updated baselineParams", restored.baselineParams.contentEquals(expectedBaseline))
        assertTrue("Undo must preserve syncPending", restored.syncPending)

        // Also verify null shapeItemId resolves active SHAPE key via activeKeyFor without clobbering other slots.
        val _ = controller.onRevert()
        controller.onSyncStarted()
        val restoredWithNullId = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
            itemId = null,
        )
        assertEquals(preRevertHeightByte, restoredWithNullId.params[VisualParams.IDX_HEIGHT])
        assertEquals(concurrentSkinByte, restoredWithNullId.params[skinSpec.paramIndex])
        assertEquals(savedHairByte, restoredWithNullId.params[hairSpec.paramIndex])
        assertTrue(restoredWithNullId.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue(restoredWithNullId.isSlotDirty(WearableType.SKIN, skinItemId))
        assertFalse(restoredWithNullId.isSlotDirty(WearableType.HAIR, hairItemId))
        assertEquals(WearableLoadState.Loaded(savedHair), restoredWithNullId.wearableLoadStates[WearableType.HAIR to hairItemId])
        assertTrue(restoredWithNullId.syncPending)
    }

    @Test
    fun appearanceDraftControllerCanUndoTracksActiveDragAndUndoDuringDrag() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555574")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val initialParams = VisualParams.defaultParams()
        val initialHeightByte = initialParams[VisualParams.IDX_HEIGHT]

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        assertFalse(controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(controller.state.value.canUndo, controller.canUndo.value)
        assertEquals(controller.state.value.canRedo, controller.canRedo.value)

        // First drag tick must enable canUndo immediately and stay in sync with state.canUndo.
        val dragged = controller.onSliderChanged(heightSpec, 0.85f)
        assertTrue("canUndo flow must turn true during an active first drag", controller.canUndo.value)
        assertEquals(dragged.canUndo, controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(dragged.canRedo, controller.canRedo.value)
        assertTrue("Active drag should not push to undoStack before release", dragged.undoStack.isEmpty())

        // Calling undo() during an active drag restores pre-drag params and updates both flows.
        val undone = controller.undo()
        assertNotNull("undo() must succeed during an active drag", undone)
        assertEquals(initialHeightByte, undone!!.params[VisualParams.IDX_HEIGHT])
        assertFalse(controller.canUndo.value)
        assertEquals(undone.canUndo, controller.canUndo.value)
        assertTrue(controller.canRedo.value)
        assertEquals(undone.canRedo, controller.canRedo.value)

        // Redoing re-applies the undone drag value and updates flows accordingly.
        val redone = controller.redo()
        assertNotNull(redone)
        assertEquals(dragged.params[VisualParams.IDX_HEIGHT], redone!!.params[VisualParams.IDX_HEIGHT])
        assertTrue(controller.canUndo.value)
        assertEquals(redone.canUndo, controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(redone.canRedo, controller.canRedo.value)
    }

    @Test
    fun appearanceDraftControllerCanUndoClearsOnNoOpDragAndStaysFalseWhenUnhydrated() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val initialParams = VisualParams.defaultParams()
        val startNormalized = VisualParams.readSlider(initialParams, heightSpec)

        // Unhydrated controller must keep canUndo/canRedo false even when a slider drag sets dragStartSnapshot.
        val unhydratedController = AppearanceDraftController(setSessionEditingDirty = {})
        val unhydratedDragged = unhydratedController.onSliderChanged(heightSpec, 0.9f)
        assertNotNull(unhydratedDragged.dragStartSnapshot)
        assertFalse("Unhydrated state must keep canUndo false during drag", unhydratedController.canUndo.value)
        assertEquals(unhydratedDragged.canUndo, unhydratedController.canUndo.value)
        assertFalse(unhydratedController.canRedo.value)
        assertEquals(unhydratedDragged.canRedo, unhydratedController.canRedo.value)

        // Hydrated no-op drag: drag away, return to starting value, then release -> canUndo returns to false.
        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        val _ = controller.onSliderChanged(heightSpec, 0.9f)
        assertTrue(controller.canUndo.value)
        assertEquals(controller.state.value.canUndo, controller.canUndo.value)

        val _ = controller.onSliderChanged(heightSpec, startNormalized)
        assertTrue("canUndo remains true while dragStartSnapshot is active", controller.canUndo.value)

        controller.onSliderDragFinished()
        assertNull(controller.state.value.dragStartSnapshot)
        assertTrue("No-op drag must not push an undo step", controller.state.value.undoStack.isEmpty())
        assertFalse("canUndo must return to false after a no-op drag finishes", controller.canUndo.value)
        assertEquals(controller.state.value.canUndo, controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(controller.state.value.canRedo, controller.canRedo.value)
    }

    @Test
    fun savingNoModifyWearableAsCopyPromotesPermissionsAndEnablesInPlaceSaveOnNextEdit() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555581")
        val originalItemId = UUID.fromString("22222222-2222-3333-4444-555555555581")
        val copiedItemId = UUID.fromString("33333333-2222-3333-4444-555555555581")
        val creatorId = UUID.fromString("44444444-2222-3333-4444-555555555581")
        val jacketSlider = VisualParams.slidersFor(WearableType.JACKET).first()

        val readOnlyJacket =
            LLWearable(
                name = "Locked Jacket",
                typeCode = WearableType.JACKET.code,
                permissions = WearablePermissions(
                    baseMask = WearablePermissions.PERM_COPY or WearablePermissions.PERM_TRANSFER,
                    ownerMask = WearablePermissions.PERM_COPY,
                    creatorId = creatorId,
                    ownerId = avatarId,
                ),
                saleInfo = WearableSaleInfo(saleType = "copy", salePrice = 99),
            )
        assertFalse(readOnlyJacket.permissions.isModifiable)

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.JACKET, readOnlyJacket, originalItemId)

        // User edits a slider on the read-only jacket; in-place save must be blocked.
        val editedJacket = readOnlyJacket.withSliderNormalized(jacketSlider, 0.8f)
        val editedParams = VisualParams.writeSlider(controller.state.value.params, jacketSlider, 0.8f)
        val _ = controller.onWearableEdited(WearableType.JACKET, editedJacket, editedParams, originalItemId)
        val beforeSave = controller.state.value
        val activeBeforeSave = beforeSave.activeWearableFor(WearableType.JACKET, originalItemId)!!
        assertFalse(activeBeforeSave.permissions.isModifiable)
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = beforeSave.loadStateFor(WearableType.JACKET, originalItemId),
                isSlotDirty = beforeSave.isSlotDirty(WearableType.JACKET, originalItemId),
                canModify = activeBeforeSave.permissions.isModifiable,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        // Save as Copy promotes permissions, resets saleInfo, updates name, and moves cache entries to copiedItemId.
        val savedCopy = activeBeforeSave.asOwnedEditableCopy(newName = "Locked Jacket (Copy)", ownerId = avatarId)
        controller.onWearableSaved(
            slot = WearableType.JACKET,
            savedWearable = savedCopy,
            itemId = originalItemId,
            newItemId = copiedItemId,
        )

        val afterSave = controller.state.value
        val key = WearableType.JACKET to copiedItemId
        val loadedAfter = (afterSave.wearableLoadStates[key] as WearableLoadState.Loaded).wearable
        val savedAfter = afterSave.savedWearables[key]!!
        val draftAfter = afterSave.draftWearables[key]!!
        for (wearable in listOf(loadedAfter, savedAfter, draftAfter)) {
            assertTrue(wearable.permissions.isModifiable)
            assertEquals("Locked Jacket (Copy)", wearable.name)
            assertEquals(avatarId, wearable.permissions.ownerId)
            assertEquals(WearableSaleInfo(), wearable.saleInfo)
        }
        assertFalse(afterSave.isSlotDirty(WearableType.JACKET, copiedItemId))

        // On the next edit to the new copy, Read-Only is cleared and in-place Save is enabled.
        val nextEdited = draftAfter.withSliderNormalized(jacketSlider, 0.4f)
        val nextParams = VisualParams.writeSlider(afterSave.params, jacketSlider, 0.4f)
        val _ = controller.onWearableEdited(WearableType.JACKET, nextEdited, nextParams, copiedItemId)
        val afterNextEdit = controller.state.value
        val activeAfterNextEdit = afterNextEdit.activeWearableFor(WearableType.JACKET, copiedItemId)!!
        assertTrue(activeAfterNextEdit.permissions.isModifiable)
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = afterNextEdit.loadStateFor(WearableType.JACKET, copiedItemId),
                isSlotDirty = afterNextEdit.isSlotDirty(WearableType.JACKET, copiedItemId),
                canModify = activeAfterNextEdit.permissions.isModifiable,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )
    }

    @Test
    fun savingNoModifyShapeAsNewViaSyncStatePromotesPermissionsEvenWhenPreviousItemIdWasNull() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555582")
        val oldShapeId = UUID.fromString("22222222-2222-3333-4444-555555555582")
        val newShapeId = UUID.fromString("33333333-2222-3333-4444-555555555582")
        val creatorId = UUID.fromString("44444444-2222-3333-4444-555555555582")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }

        val readOnlyShape =
            LLWearable(
                name = "Starter Shape",
                typeCode = WearableType.SHAPE.code,
                permissions = WearablePermissions(
                    baseMask = WearablePermissions.PERM_COPY,
                    ownerMask = WearablePermissions.PERM_COPY,
                    creatorId = creatorId,
                    ownerId = avatarId,
                ),
                saleInfo = WearableSaleInfo(saleType = "original", salePrice = 50),
            )

        // Case 1: previous shape key had a non-null itemId and sync transitions to newShapeId.
        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHAPE, readOnlyShape, oldShapeId)
        val _ = controller.onSliderCommitted(heightSpec, 0.75f, oldShapeId)
        controller.onSyncStarted(saveAsNew = true)
        controller.onSyncStateChanged(
            syncState = AppearanceSyncState.Succeeded(),
            shapeItemId = newShapeId,
            shapeName = "Starter Shape (Edited)",
            ownerId = avatarId,
        )

        val syncedState = controller.state.value
        val newKey = WearableType.SHAPE to newShapeId
        assertFalse(syncedState.dirty)
        assertFalse(syncedState.syncSaveAsNewPending)
        for (wearable in listOf(
            (syncedState.wearableLoadStates[newKey] as WearableLoadState.Loaded).wearable,
            syncedState.savedWearables[newKey]!!,
            syncedState.draftWearables[newKey]!!,
        )) {
            assertTrue(wearable.permissions.isModifiable)
            assertEquals("Starter Shape (Edited)", wearable.name)
            assertEquals(avatarId, wearable.permissions.ownerId)
            assertEquals(WearableSaleInfo(), wearable.saleInfo)
        }

        val _ = controller.onSliderCommitted(heightSpec, 0.60f, newShapeId)
        val reEdited = controller.state.value
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = reEdited.loadStateFor(WearableType.SHAPE, newShapeId),
                isSlotDirty = reEdited.isSlotDirty(WearableType.SHAPE, newShapeId),
                canModify = reEdited.activeWearableFor(WearableType.SHAPE, newShapeId)?.permissions?.isModifiable == true,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        // Case 2: previous shape key had a null itemId before first save-as-new sync.
        val nullIdController = AppearanceDraftController(setSessionEditingDirty = {})
        nullIdController.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        nullIdController.onWearableLoaded(WearableType.SHAPE, readOnlyShape, itemId = null)
        val _ = nullIdController.onSliderCommitted(heightSpec, 0.7f, itemId = null)
        nullIdController.onSyncStarted(saveAsNew = true)
        nullIdController.onSyncStateChanged(
            syncState = AppearanceSyncState.Succeeded(),
            shapeItemId = newShapeId,
            shapeName = "Starter Shape (Edited)",
            ownerId = avatarId,
        )

        val promoted = nullIdController.state.value.activeWearableFor(WearableType.SHAPE, newShapeId)!!
        assertTrue(promoted.permissions.isModifiable)
        assertEquals("Starter Shape (Edited)", promoted.name)
        assertEquals(WearableSaleInfo(), promoted.saleInfo)
    }

    @Test
    fun inPlaceShapeSyncPreservesExistingPermissionsSaleInfoAndName() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555583")
        val shapeId = UUID.fromString("22222222-2222-3333-4444-555555555583")
        val creatorId = UUID.fromString("44444444-2222-3333-4444-555555555583")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }

        val customPerms = WearablePermissions(
            baseMask = WearablePermissions.PERM_ALL,
            ownerMask = WearablePermissions.PERM_MODIFY or WearablePermissions.PERM_COPY,
            groupMask = WearablePermissions.PERM_TRANSFER,
            everyoneMask = 0L,
            nextOwnerMask = WearablePermissions.PERM_TRANSFER,
            creatorId = creatorId,
            ownerId = avatarId,
            lastOwnerId = creatorId,
        )
        val customSaleInfo = WearableSaleInfo(saleType = "copy", salePrice = 75)
        val editableShape =
            LLWearable(
                name = "Original Shape Name",
                typeCode = WearableType.SHAPE.code,
                permissions = customPerms,
                saleInfo = customSaleInfo,
            )

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHAPE, editableShape, shapeId)
        val _ = controller.onSliderCommitted(heightSpec, 0.65f, shapeId)
        controller.onSyncStarted(saveAsNew = false)
        controller.onSyncStateChanged(
            syncState = AppearanceSyncState.Succeeded(),
            shapeItemId = shapeId,
            shapeName = "Ignored Different Name",
            ownerId = avatarId,
            savedAsNew = false,
        )

        val afterInPlace = controller.state.value
        val activeAfter = afterInPlace.activeWearableFor(WearableType.SHAPE, shapeId)!!
        assertEquals("Original Shape Name", activeAfter.name)
        assertEquals(customPerms, activeAfter.permissions)
        assertEquals(customSaleInfo, activeAfter.saleInfo)
    }

    @Test
    fun bodyShapeStudioSheetClosesImmediatelyWhenOnlyNonShapeSlotsAreDirty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        val nonShapeCases = listOf(
            Triple(WearableType.SKIN, skinSpec, UUID.fromString("cccccccc-1111-4111-8111-111111111101")),
            Triple(WearableType.HAIR, hairSpec, UUID.fromString("cccccccc-1111-4111-8111-111111111102")),
            Triple(WearableType.SHIRT, shirtSpec, UUID.fromString("cccccccc-1111-4111-8111-111111111103")),
        )

        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )

        var closeCount = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioSheet(
                    host = host,
                    onClose = { closeCount += 1 },
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        for ((index, triple) in nonShapeCases.withIndex()) {
            val (slot, spec, itemId) = triple
            val baseline = VisualParams.defaultParams().also {
                it[spec.paramIndex] = 80.toByte()
            }
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = (index + 2).toLong(),
                ),
            )
            val baseWearable = LLWearable.createDefault(slot, "Base ${slot.name}")
                .withSliderNormalized(spec, 80f / 255f)
            host.appearanceDraft.onWearableLoaded(slot, baseWearable, itemId)
            val editedWearable = baseWearable.withSliderNormalized(spec, 0.85f)
            val editedParams = VisualParams.writeSlider(host.appearanceDraft.state.value.params, spec, 0.85f)
            val _ = host.appearanceDraft.onWearableEdited(slot, editedWearable, editedParams, itemId)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()

            assertTrue("Expected $slot to be dirty", host.appearanceDraft.state.value.isSlotDirty(slot, itemId))
            assertFalse("Expected SHAPE to remain clean", host.appearanceDraft.state.value.hasDirtyLayerInSlot(WearableType.SHAPE))

            val beforeCloseCount = closeCount
            val _ = composeRule.onNodeWithTag("shape_sheet_close").performClick()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()

            assertEquals("Closing sheet with only $slot dirty must close immediately", beforeCloseCount + 1, closeCount)
            composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertDoesNotExist()
            assertTrue("$slot dirty flag must remain intact after closing sheet", host.appearanceDraft.state.value.isSlotDirty(slot, itemId))
            assertEquals(editedWearable, host.appearanceDraft.state.value.activeWearableFor(slot, itemId))
            assertEquals(editedParams[spec.paramIndex], host.appearanceDraft.state.value.previewParams[spec.paramIndex])
        }
    }

    @Test
    fun bodyShapeStudioSheetDiscardConfirmRevertsOnlyShapeAndPreservesDirtySkin() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 110.toByte()
            it[skinSpec.paramIndex] = 75.toByte()
        }
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Baseline Shape")
            .withSliderNormalized(heightSpec, 110f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Baseline Skin")
            .withSliderNormalized(skinSpec, 75f / 255f)
        host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.88f)
        val skinEditedParams = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 0.88f)
        val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin, skinEditedParams, skinItemId)
        val editedSkinByte = host.appearanceDraft.state.value.params[skinSpec.paramIndex]

        val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.90f)
        assertTrue(host.appearanceDraft.state.value.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId))
        assertNotEquals(110.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])

        var closed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioSheet(
                    host = host,
                    onClose = { closed = true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_sheet_close").performClick()
        composeRule.waitForIdle()

        assertFalse("Closing with dirty SHAPE must prompt before closing", closed)
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue("Confirming discard must invoke onClose", closed)
        val after = host.appearanceDraft.state.value
        assertFalse("SHAPE must be clean after discard confirm", after.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertEquals("SHAPE height must revert to baseline", 110.toByte(), after.previewParams[VisualParams.IDX_HEIGHT])
        assertEquals(baseShape, after.activeWearableFor(WearableType.SHAPE, shapeItemId))

        assertTrue("SKIN dirty flag must be preserved after shape discard", after.isSlotDirty(WearableType.SKIN, skinItemId))
        assertTrue("hasAnyDirty must stay true while SKIN is still dirty", after.hasAnyDirty)
        assertEquals("SKIN draft wearable must be preserved", editedSkin, after.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals("SKIN preview param byte must be preserved", editedSkinByte, after.previewParams[skinSpec.paramIndex])
    }

    @Test
    fun appearanceDraftControllerOnRevertPreservesSessionDirtySkinSlot() {
        val avatarId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val shapeItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val skinItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        var reportedSlots: Set<WearableType> = emptySet()
        val controller = AppearanceDraftController(
            setSessionEditingDirty = {},
            setSessionDirtySlots = { reportedSlots = it },
            getSessionDirtySlots = { reportedSlots },
        )
        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 120.toByte()
            it[skinSpec.paramIndex] = 64.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L))
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Ctrl Shape").withSliderNormalized(heightSpec, 120f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Ctrl Skin").withSliderNormalized(skinSpec, 64f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.80f)
        val editedParams = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.80f)
        val _ = controller.onWearableEdited(WearableType.SKIN, editedSkin, editedParams, skinItemId)
        val editedSkinByte = controller.state.value.params[skinSpec.paramIndex]
        val _ = controller.onSliderCommitted(heightSpec, 0.85f)
        assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), reportedSlots)

        val reverted = controller.onRevert()
        assertEquals(setOf(WearableType.SKIN), reportedSlots)
        assertFalse(reverted.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertTrue(reverted.isSlotDirty(WearableType.SKIN, skinItemId))
        assertEquals(120.toByte(), reverted.previewParams[VisualParams.IDX_HEIGHT])
        assertEquals(editedSkinByte, reverted.previewParams[skinSpec.paramIndex])
        assertEquals(editedSkin, reverted.activeWearableFor(WearableType.SKIN, skinItemId))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply { isAccessible = true }
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
            val flow = field.get(store) as MutableStateFlow<T>
            flow.value = value
            return
        }
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun composeSlotAndLayerChipsDisableDuringActiveSyncAndReEnableWhenIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val shirtLayer0Id = UUID.fromString("cccccccc-1111-4111-8111-111111111103")
        val shirtLayer1Id = UUID.fromString("cccccccc-1111-4111-8111-111111111104")
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "Test Shape")),
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Test Skin")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Over Shirt"),
            ),
        )

        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, LLWearable.createDefault(WearableType.SHAPE, "Test Shape"), shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, LLWearable.createDefault(WearableType.SKIN, "Test Skin"), skinItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, LLWearable.createDefault(WearableType.SHIRT, "Base Tee"), shirtLayer0Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, LLWearable.createDefault(WearableType.SHIRT, "Over Shirt"), shirtLayer1Id)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            // Switch to stacked SHIRT slot so both slot chips and layer chips are visible.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsEnabled()

            // Active Uploading sync disables both horizontal slot chips and stacked layer chips.
            // Disable autoAdvance while the indeterminate sync spinner is visible so waitForIdle does not spin.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)))
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsNotEnabled()

            // Active Baking sync keeps them disabled.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE))
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsNotEnabled()

            // Returning to Idle re-enables both horizontal slot chips and stacked layer chips.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeInPlaceSaveCapturesOriginatingSlotAndDisablesChipsDuringMidSaveSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "My Skin")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val baseline = VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 100.toByte()
                it[skinSpec.paramIndex] = 80.toByte()
            }
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
                .withSliderNormalized(heightSpec, 100f / 255f)
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
                .withSliderNormalized(skinSpec, 80f / 255f)
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

            // Dirty SHAPE with undo history, and dirty SKIN.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f, itemId = shapeItemId)
            val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.90f)
            val paramsWithSkinEdit = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 0.90f)
            val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin, paramsWithSkinEdit, skinItemId)
            val expectedSavedSkinByte = host.appearanceDraft.state.value.params[skinSpec.paramIndex]
            assertTrue("SHAPE must have undo history before save", host.appearanceDraft.state.value.canUndo)

            var focusShapeSlotNonce by mutableIntStateOf(0)
            val saveGate = CompletableDeferred<UUID>()
            var recordedSlot: WearableType? = null
            var recordedWearable: LLWearable? = null
            var recordedItemId: UUID? = null
            var recordedParams: ByteArray? = ByteArray(1)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        focusShapeSlotNonce = focusShapeSlotNonce,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { slot, wearable, visualParams, itemId ->
                            recordedSlot = slot
                            recordedWearable = wearable
                            recordedItemId = itemId
                            recordedParams = visualParams
                            saveGate.await()
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to SKIN and start an in-place save.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            // While save is suspended, slot chips must be disabled.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsNotEnabled()

            // Force an external mid-save slot switch back to SHAPE via focusShapeSlotNonce.
            focusShapeSlotNonce = 1
            composeRule.waitForIdle()

            // Complete the suspended SKIN save after selectedSlot has already changed to SHAPE.
            val _ = saveGate.complete(UUID.randomUUID())
            composeRule.waitForIdle()

            assertEquals(WearableType.SKIN, recordedSlot)
            assertEquals(skinItemId, recordedItemId)
            assertNull("AppearanceEditorTab must not pass combined editorState.params on save", recordedParams)
            assertEquals(
                expectedSavedSkinByte,
                recordedWearable?.applyToVisualParams(baseline)?.get(skinSpec.paramIndex),
            )

            val afterSave = host.appearanceDraft.state.value
            assertFalse("Originating SKIN slot must be cleared from dirtySlots", afterSave.isSlotDirty(WearableType.SKIN, skinItemId))
            assertEquals("My Skin", afterSave.activeWearableFor(WearableType.SKIN, skinItemId)?.name)
            assertTrue("SHAPE slot must remain dirty", afterSave.isSlotDirty(WearableType.SHAPE, shapeItemId))
            assertEquals("SHAPE draft must not be overwritten by SKIN", "My Shape", afterSave.activeWearableFor(WearableType.SHAPE, shapeItemId)?.name)
            assertTrue("SHAPE undo history must be preserved when SKIN finishes saving", afterSave.canUndo)

            // Chips re-enable after save completes.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsEnabled()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeSaveAsCopyCapturesOriginatingSlotAndLayerDuringMidSaveSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val shirtLayer0Id = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val shirtLayer1Id = UUID.fromString("eeeeeeee-1111-4111-8111-111111111103")
        val copiedShirtId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111104")
        val shirtTexId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111105")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Over Shirt"),
            ),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 110.toByte() }
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
                .withSliderNormalized(heightSpec, 110f / 255f)
            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Base Tee")
            val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Over Shirt")
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id)

            // Dirty SHAPE with undo history, plus dirty SHIRT layers 0 and 1.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.78f, itemId = shapeItemId)
            val editedShirt0 = baseShirt0.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
            val editedShirt1 = baseShirt1.withTexture(AvatarTextureSlots.UPPER_SHIRT, UUID.fromString("eeeeeeee-1111-4111-8111-111111111106"))
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                host.appearanceDraft.state.value.params,
                shirtLayer0Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt1,
                host.appearanceDraft.state.value.params,
                shirtLayer1Id,
            )
            assertTrue("SHAPE must have undo history before copy", host.appearanceDraft.state.value.canUndo)

            var focusShapeSlotNonce by mutableIntStateOf(0)
            val copyGate = CompletableDeferred<WornWearable>()
            var recordedSlot: WearableType? = null
            var recordedItemId: UUID? = null

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        focusShapeSlotNonce = focusShapeSlotNonce,
                        saveWearableAsCopyAction = { slot, _, _, _, itemId ->
                            recordedSlot = slot
                            recordedItemId = itemId
                            copyGate.await()
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to SHIRT, select layer 0, open Save As Copy dialog, and confirm.
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            // While save-as-copy is suspended, both slot chips and stacked layer chips must be disabled.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsNotEnabled()

            // Force an external mid-save slot switch to SHAPE via focusShapeSlotNonce.
            focusShapeSlotNonce = 1
            composeRule.waitForIdle()

            // Complete the suspended SHIRT copy after selectedSlot has changed to SHAPE.
            val _ = copyGate.complete(
                WornWearable(
                    wearableType = WearableType.SHIRT,
                    itemId = copiedShirtId,
                    assetId = UUID.randomUUID(),
                    name = "Base Tee (Copy)",
                ),
            )
            composeRule.waitForIdle()

            assertEquals(WearableType.SHIRT, recordedSlot)
            assertEquals(shirtLayer0Id, recordedItemId)

            val afterCopy = host.appearanceDraft.state.value
            assertFalse("Original SHIRT layer 0 must be cleared from dirtySlots", afterCopy.isSlotDirty(WearableType.SHIRT, shirtLayer0Id))
            assertFalse("Copied SHIRT layer must be clean", afterCopy.isSlotDirty(WearableType.SHIRT, copiedShirtId))
            assertEquals("Base Tee (Copy)", afterCopy.activeWearableFor(WearableType.SHIRT, copiedShirtId)?.name)
            assertEquals("Sibling SHIRT layer 1 must remain intact", "Over Shirt", afterCopy.activeWearableFor(WearableType.SHIRT, shirtLayer1Id)?.name)
            assertTrue("SHAPE slot must remain dirty", afterCopy.isSlotDirty(WearableType.SHAPE, shapeItemId))
            assertEquals("SHAPE draft must not be overwritten by SHIRT copy", "My Shape", afterCopy.activeWearableFor(WearableType.SHAPE, shapeItemId)?.name)
            assertTrue("SHAPE undo history must be preserved when SHIRT copy completes", afterCopy.canUndo)

            // Chips re-enable after save-as-copy completes.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsEnabled()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeSaveAsCopyReconcilesDraftAndSelectionEvenWhenBakeFails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111101")
        val shirtLayer0Id = UUID.fromString("ffffffff-1111-4111-8111-111111111102")
        val shirtLayer1Id = UUID.fromString("ffffffff-1111-4111-8111-111111111103")
        val copiedShirtId = UUID.fromString("ffffffff-1111-4111-8111-111111111104")
        val shirtTexId = UUID.fromString("ffffffff-1111-4111-8111-111111111105")
        val copiedWorn = WornWearable(
            wearableType = WearableType.SHIRT,
            itemId = copiedShirtId,
            assetId = UUID.randomUUID(),
            name = "Base Tee (Copy)",
        )
        val initialWornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Over Shirt"),
            ),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", initialWornMap)
            // Seed a stale Failed state beforehand to verify clearAppearanceSyncStatus runs before save.
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed("Stale sync failure")),
            )

            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Base Tee")
            val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Over Shirt")
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id)
            val editedShirt0 = baseShirt0.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
            val editedShirt1 = baseShirt1.withTexture(
                AvatarTextureSlots.UPPER_SHIRT,
                UUID.fromString("ffffffff-1111-4111-8111-111111111106"),
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                host.appearanceDraft.state.value.params,
                shirtLayer0Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt1,
                host.appearanceDraft.state.value.params,
                shirtLayer1Id,
            )

            var syncStateBeforeCopyAction: AppearanceSyncState? = null
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        saveWearableAsCopyAction = { _, _, _, _, _ ->
                            syncStateBeforeCopyAction = host.session.appearanceSyncState.value
                            // Mirror ViewerSession.saveWearableAsCopy: fail SSA bake while still returning newWorn.
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed("Bake timed out"), retryable = true),
                            )
                            copiedWorn
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Stale sync status must be cleared before saveWearableAsCopyAction runs",
                AppearanceSyncState.Idle,
                syncStateBeforeCopyAction,
            )

            val afterCopy = host.appearanceDraft.state.value
            assertFalse("Replaced item dirty flag must be cleared on bake failure", afterCopy.isSlotDirty(WearableType.SHIRT, shirtLayer0Id))
            assertFalse("Newly worn copy must be clean after save", afterCopy.isSlotDirty(WearableType.SHIRT, copiedShirtId))
            assertEquals("Base Tee (Copy)", afterCopy.activeWearableFor(WearableType.SHIRT, copiedShirtId)?.name)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("Bake timed out", substring = true)[0].assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeCopySaveCapOverflowShowsErrorWithoutSelectingUnwornCopy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111201")
        val shirtLayer0Id = UUID.fromString("ffffffff-1111-4111-8111-111111111202")
        val shirtTexId = UUID.fromString("ffffffff-1111-4111-8111-111111111204")
        val initialWornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", initialWornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Base Tee")
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)
            val editedShirt0 = baseShirt0.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                host.appearanceDraft.state.value.params,
                shirtLayer0Id,
            )

            var copySaveCalls = 0
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        saveWearableAsCopyAction = { _, _, _, _, _ ->
                            copySaveCalls += 1
                            // Mirror ViewerSession.saveWearableAsCopyImpl on CopyWearableCommitOutcome.MaxWearablesExceeded.
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                                        isCopy = true,
                                        detail = "Maximum 60 worn wearables reached",
                                    ),
                                    retryable = false,
                                    persisted = true,
                                ),
                            )
                            throw IllegalStateException("Maximum 60 worn wearables reached")
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val afterCopy = host.appearanceDraft.state.value
            assertEquals(
                "Cap overflow must keep the original worn SHIRT layer active",
                "Base Tee",
                afterCopy.activeWearableFor(WearableType.SHIRT, shirtLayer0Id)?.name,
            )
            assertTrue(
                "Original SHIRT layer must remain dirty when unworn copy is not selected",
                afterCopy.isSlotDirty(WearableType.SHIRT, shirtLayer0Id),
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Retry must not upload a duplicate copy when persisted = true",
                1,
                copySaveCalls,
            )
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeCopySaveAndTexturePickRespectOfflineAndBusyGuards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shirtItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222201")
        val shirtTexId = UUID.fromString("ffffffff-2222-4222-8222-222222222202")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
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
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId)
            // Keep SHIRT loaded + dirty so offline Robolectric does not replace the draft via fetchWornWearable.
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                baseShirt.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId),
                host.appearanceDraft.state.value.params,
                shirtItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            // Switch to SHIRT while connected and idle: Save As Copy and texture Pick are enabled.
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled()

            val pickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_SHIRT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(pickTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(pickTag).assertIsEnabled()

            // Active Uploading sync disables texture Pick button.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag(pickTag).assertIsNotEnabled()

            // Returning to Idle re-enables texture Pick button.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(pickTag).assertIsEnabled()

            // Scroll back to Save As Copy, open dialog, and verify disconnecting disables confirm & copy buttons.
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_save_as_copy"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled()

            setSessionStateFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsNotEnabled()

            val _ = composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsNotEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceEditor_defaultAndNullTextureSlots_displayAsUnsetAndOpenEmptyPicker() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222211")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Test Skin")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Test Skin")
            val editedSkin = baseSkin
                .withTexture(AvatarTextureSlots.HEAD_BODYPAINT, AvatarTextureSlots.IMG_DEFAULT_AVATAR)
                .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, FaceAppearance.NULL_ID)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                editedSkin,
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()

            val headPickTag = "appearance_pick_texture_${AvatarTextureSlots.HEAD_BODYPAINT}"
            val upperPickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_BODYPAINT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(headPickTag))
            composeRule.waitForIdle()

            // Neither IMG_DEFAULT_AVATAR nor NULL_ID should render as a short UUID; both display as "—".
            val _ = composeRule.onAllNodesWithText(AvatarTextureSlots.IMG_DEFAULT_AVATAR.toString().take(8))
                .assertCountEquals(0)
            val _ = composeRule.onAllNodesWithText(FaceAppearance.NULL_ID.toString().take(8))
                .assertCountEquals(0)
            assertTrue(
                "Expected unset texture placeholder '—' to be displayed",
                composeRule.onAllNodesWithText("—").fetchSemanticsNodes().size >= 2,
            )

            val cancelLabel = app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)

            // Opening Pick for IMG_DEFAULT_AVATAR slot must leave the UUID field empty behind disclosure.
            val _ = composeRule.onNodeWithTag(headPickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val headFieldText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals("", headFieldText)
            val _ = composeRule.onNodeWithText(cancelLabel).performClick()
            composeRule.waitForIdle()

            // Opening Pick for FaceAppearance.NULL_ID slot must also leave the UUID field empty behind disclosure.
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(upperPickTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(upperPickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val upperFieldText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals("", upperFieldText)
            val _ = composeRule.onNodeWithText(cancelLabel).performClick()
            composeRule.waitForIdle()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceEditor_clearTexture_writesImgDefaultAvatarAndDisplaysUnset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shirtItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222221")
        val customTexId = UUID.fromString("12345678-2222-4222-8222-222222222222")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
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
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                baseShirt.withTexture(AvatarTextureSlots.UPPER_SHIRT, customTexId),
                host.appearanceDraft.state.value.params,
                shirtItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            val pickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_SHIRT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(pickTag))
            composeRule.waitForIdle()

            // Assigned custom texture displays its short UUID and pre-fills the picker UUID input behind disclosure.
            val _ = composeRule.onNodeWithText(customTexId.toString().take(8)).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag(pickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val prefilledText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals(customTexId.toString(), prefilledText)

            // Tapping Clear Texture writes IMG_DEFAULT_AVATAR into the wearable draft and displays "—".
            val clearLabel = app.getString(R.string.settings_outfits_appearance_clear_texture)
            val _ = composeRule.onNodeWithText(clearLabel).performClick()
            composeRule.waitForIdle()

            val updatedWearable = host.appearanceDraft.state.value.activeWearableFor(WearableType.SHIRT, shirtItemId)
            assertEquals(
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                updatedWearable?.textures?.get(AvatarTextureSlots.UPPER_SHIRT),
            )
            val _ = composeRule.onAllNodesWithText(customTexId.toString().take(8)).assertCountEquals(0)
            val _ = composeRule.onAllNodesWithText(AvatarTextureSlots.IMG_DEFAULT_AVATAR.toString().take(8))
                .assertCountEquals(0)
            val _ = composeRule.onNodeWithText("—").assertIsDisplayed()

            // Re-opening Pick after clearing leaves the UUID field empty behind disclosure.
            val _ = composeRule.onNodeWithTag(pickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val clearedFieldText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals("", clearedFieldText)
            val cancelLabel = app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)
            val _ = composeRule.onNodeWithText(cancelLabel).performClick()
            composeRule.waitForIdle()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioSlidersDisableDuringActiveSyncAndReEnableWhenIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val sliderTag = "shape_slider_${heightSpec.id}"

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(sliderTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(sliderTag).assertIsEnabled()

            // Active Baking sync disables BodyShapeStudio sliders.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag(sliderTag).assertIsNotEnabled()

            // Returning to Idle re-enables sliders.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(sliderTag).assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioContentRendersSingleUndoAndRedoControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shape_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_redo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_sheet_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_sheet_redo_button").assertDoesNotExist()
            val _ = composeRule.onAllNodesWithTag("shape_undo").assertCountEquals(1)
            val _ = composeRule.onAllNodesWithTag("shape_redo").assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_undo))
                .assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_redo))
                .assertCountEquals(1)
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioSheetRendersSingleUndoRedoAndRunsHandlers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f)
            val editedByte = host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT]
            assertTrue(
                "Seeded height edit must be undoable before composing",
                host.appearanceDraft.state.value.canUndo,
            )
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Idle,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioSheet(host = host, onClose = {})
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shape_sheet_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_sheet_redo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_redo_button").assertDoesNotExist()
            val _ = composeRule.onAllNodesWithTag("shape_undo").assertCountEquals(1)
            val _ = composeRule.onAllNodesWithTag("shape_redo").assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_undo))
                .assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_redo))
                .assertCountEquals(1)

            // Tapping Undo in BodyShapeHistoryBar runs handleUndo() and updates localStatus.
            val _ = composeRule.onNodeWithTag("shape_undo").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(100.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
            val _ = composeRule
                .onNodeWithText(app.getString(R.string.settings_outfits_appearance_undid_edit))
                .assertExists()

            // Tapping Redo in BodyShapeHistoryBar runs handleRedo() and updates localStatus.
            val _ = composeRule.onNodeWithTag("shape_redo").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(editedByte, host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
            val _ = composeRule
                .onNodeWithText(app.getString(R.string.settings_outfits_appearance_redid_edit))
                .assertExists()
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioSaveAsNewOpensDialogAndRespectsGuards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            // Unhydrated and disconnected -> Save as New Shape exists inside overflow menu with >= 48dp target and is disabled.
            val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
            composeRule.waitForIdle()
            val saveAsNode = composeRule.onNodeWithTag("shape_save_as_new")
            val _ = saveAsNode.assertExists()
            val _ = saveAsNode.assertHeightIsAtLeast(48.dp)
            val _ = saveAsNode.assertIsNotEnabled()

            // Hydrated but disconnected -> still disabled.
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsNotEnabled()

            // Hydrated and connected while idle -> enabled.
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled()

            // Active sync -> disabled.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsNotEnabled()

            // Returning to Idle re-enables Save as New Shape and tapping opens SaveShapeAsDialog.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_name_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioSheetAllowsCloseDuringActiveSyncWithoutDiscardPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId

        val previousSync = host.session.appearanceSyncState.value
        var closeCount = 0
        var closeAudioCount = 0
        try {
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            // Make shape dirty so a non-saving close would normally prompt to discard.
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.85f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(
                        LocalModalTransitionCloseAudio provides { closeAudioCount += 1 },
                    ) {
                        BodyShapeStudioSheet(
                            host = host,
                            onClose = { closeCount += 1 },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Active Uploading sync -> close button stays enabled and closes cleanly without discard prompt.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sheet_close").assertIsEnabled().performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals("Active save close must invoke onClose cleanly", 1, closeCount)
            assertEquals("Active save close must emit modal close audio", 1, closeAudioCount)
            composeRule.onAllNodesWithTag("shape_sheet_discard_confirm").assertCountEquals(0)

            // Active Baking sync -> close button remains enabled.
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Baking(AppearanceBakeStage.SYNCING_BODY_SHAPE),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sheet_close").assertIsEnabled().performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals(2, closeCount)
            composeRule.onAllNodesWithTag("shape_sheet_discard_confirm").assertCountEquals(0)

            // Returning to Idle with dirty edits still shows the discard guard on close.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_sheet_close").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals("Dirty Idle close must prompt instead of closing immediately", 2, closeCount)
            val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun syncStateIdleClearsSyncPendingAndSaveAsNewPendingWhilePreservingDirty() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555599")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        state = state.onSliderChanged(heightSpec, 0.85f)
        state = state.onSyncStarted(saveAsNew = true)
        assertTrue(state.syncPending)
        assertTrue(state.syncSaveAsNewPending)
        assertTrue(state.dirty)

        state = state.onSyncStateChanged(AppearanceSyncState.Uploading())
        assertTrue(state.syncPending)
        assertTrue(state.syncSaveAsNewPending)

        state = state.onSyncStateChanged(AppearanceSyncState.Idle)
        assertFalse("Idle transition must clear syncPending", state.syncPending)
        assertFalse("Idle transition must clear syncSaveAsNewPending", state.syncSaveAsNewPending)
        assertTrue("Idle transition after cancellation must keep unsaved edits dirty", state.dirty)
    }

    @Test
    fun composeBodyShapeStudioDismissDuringSaveCompletesInSessionScopeAndUnlocksOnReopen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        val saveStarted = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<Unit>()
        var cancelled = false
        var completed = false
        var sheetOpen by mutableStateOf(true)

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.80f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (sheetOpen) {
                        BodyShapeStudioContent(
                            host = host,
                            saveAndSyncShapeAction = { _, _, _ ->
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
                                )
                                val _ = saveStarted.complete(Unit)
                                try {
                                    releaseSave.await()
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                                    )
                                    completed = true
                                    true
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    cancelled = true
                                    throw e
                                }
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Start save, verify button disables while active.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { saveStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsNotEnabled()

            // Simulate Back dismissal removing BodyShapeStudioSheet from composition.
            sheetOpen = false
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse("Dismissing sheet must not cancel the session-scoped save", cancelled)

            // Allow background save to complete while sheet is closed.
            val _ = releaseSave.complete(Unit)
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                completed && !host.session.appearanceSaveActive.value && !host.appearanceDraft.state.value.dirty
            }
            assertFalse("Session-scoped save must not be cancelled", cancelled)
            assertFalse("Draft syncPending must be cleared after background completion", host.appearanceDraft.state.value.syncPending)

            // Reopen editor -> controls are unlocked and ready.
            sheetOpen = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            val _ = releaseSave.complete(Unit)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabSwitchDuringWearableSavesCompletesAndUnlocksOnReturn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val copyItemId = UUID.randomUUID()
        val copyAssetId = UUID.randomUUID()
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Editable Skin")
            .withSliderNormalized(skinSpec, 80f / 255f)

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        val previousWorn = host.session.wornWearables.value

        val inPlaceStarted = CompletableDeferred<Unit>()
        val inPlaceRelease = CompletableDeferred<Unit>()
        var inPlaceCancelled = false

        val copyStarted = CompletableDeferred<Unit>()
        val copyRelease = CompletableDeferred<Unit>()
        var copyCancelled = false

        var tabVisible by mutableStateOf(true)

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(
                            wearableType = WearableType.SKIN,
                            itemId = skinItemId,
                            assetId = skinAssetId,
                            name = "Editable Skin",
                        ),
                    ),
                ),
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams().also { it[skinSpec.paramIndex] = 80.toByte() },
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.90f)
            val editedParams = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 0.90f)
            val _ = host.appearanceDraft.onWearableEdited(
                slot = WearableType.SKIN,
                nextWearable = editedSkin,
                nextParams = editedParams,
                itemId = skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (tabVisible) {
                        AppearanceEditorTab(
                            host = host,
                            canModifyWearableOverride = { _, _ -> true },
                            canSaveWearableInPlaceOverride = { _, _ -> true },
                            saveWearableInPlaceAction = { _, _, _, _ ->
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)),
                                )
                                val _ = inPlaceStarted.complete(Unit)
                                try {
                                    inPlaceRelease.await()
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearable(WearableType.SKIN, "My Skin")),
                                    )
                                    UUID.randomUUID()
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    inPlaceCancelled = true
                                    throw e
                                }
                            },
                            saveWearableAsCopyAction = { slot, _, newName, _, _ ->
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Uploading(AppearanceUploadStage.SavingNewWearable(WearableType.SKIN)),
                                )
                                val _ = copyStarted.complete(Unit)
                                try {
                                    copyRelease.await()
                                    val worn = WornWearable(
                                        wearableType = slot,
                                        itemId = copyItemId,
                                        assetId = copyAssetId,
                                        name = newName,
                                    )
                                    setSessionStateFlow(
                                        host.session,
                                        "_wornWearables",
                                        mapOf(WearableType.SKIN to listOf(worn)),
                                    )
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearableCopyBaked("Saved copy")),
                                    )
                                    worn
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    copyCancelled = true
                                    throw e
                                }
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Select SKIN slot and trigger in-place save.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { inPlaceStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsNotEnabled()

            // Switch away from AppearanceEditorTab while in-place save is in flight.
            tabVisible = false
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse("Tab switch must not cancel in-place wearable save", inPlaceCancelled)

            // Finish in-place save in background and verify draft clears SKIN dirty state.
            val _ = inPlaceRelease.complete(Unit)
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                !host.session.appearanceSaveActive.value &&
                    !host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId)
            }
            assertFalse(inPlaceCancelled)

            // Return to tab -> controls are unlocked; make a new SKIN edit and start a copy save, then switch tabs again.
            val _ = host.appearanceDraft.onWearableEdited(
                slot = WearableType.SKIN,
                nextWearable = editedSkin,
                nextParams = editedParams,
                itemId = skinItemId,
            )
            tabVisible = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { copyStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()

            tabVisible = false
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse("Tab switch must not cancel wearable copy save", copyCancelled)

            val _ = copyRelease.complete(Unit)
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                !host.session.appearanceSaveActive.value &&
                    host.appearanceDraft.state.value.activeWearableFor(WearableType.SKIN, copyItemId) != null
            }
            assertFalse(copyCancelled)

            // Return to tab -> Save As Copy control is unlocked again on the newly equipped copy.
            val savedCopyWearable = host.appearanceDraft.state.value.activeWearableFor(WearableType.SKIN, copyItemId)!!
            val _ = host.appearanceDraft.onWearableEdited(
                slot = WearableType.SKIN,
                nextWearable = savedCopyWearable,
                nextParams = editedParams,
                itemId = copyItemId,
            )
            tabVisible = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            val _ = inPlaceRelease.complete(Unit)
            val _ = copyRelease.complete(Unit)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeForcedSessionCancellationResetsSyncStateClearsPendingAndUnlocksControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        val saveStarted = CompletableDeferred<Unit>()
        val neverComplete = CompletableDeferred<Unit>()

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.75f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, _, _ ->
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
                            )
                            val _ = saveStarted.complete(Unit)
                            neverComplete.await()
                            true
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { saveStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsNotEnabled()
            assertTrue(host.appearanceDraft.state.value.syncPending)

            // Forced session cancellation via logout resets sync state to Idle, clears pending flags,
            // and triggers the draft reset collector.
            runBlocking { host.session.logout() }
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                host.session.appearanceSyncState.value is AppearanceSyncState.Idle &&
                    !host.session.appearanceSaveActive.value &&
                    !host.appearanceDraft.state.value.syncPending &&
                    !host.appearanceDraft.state.value.hydrated
            }
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            // Reconnect and re-hydrate appearance -> editor controls are automatically unlocked.
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            host.appearanceDraft.onAppearanceUpdate(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = host.session.selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 2L,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 3_000L) { host.appearanceDraft.state.value.hydrated }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            neverComplete.cancel()
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioBlankSyncFailureUsesLocalizedFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, _, _ ->
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed()),
                            )
                            false
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val expectedFallback = app.getString(R.string.core_appearance_failed_shape_sync)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedFallback).assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun onSyncStateChangedPostUploadRebakeFailurePromotesNewShapeCopyAndClearsDirty() {
        val ownerId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
        val oldShapeId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002")
        val newShapeId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000003")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val readOnlyShape = LLWearable.createDefault(WearableType.SHAPE, "Locked Shape").copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                nextOwnerMask = WearablePermissions.PERM_COPY,
                creatorId = UUID.randomUUID(),
                ownerId = ownerId,
            ),
        )
        assertFalse(readOnlyShape.permissions.isModifiable)

        var state = BodyShapeEditorState.initial(null).onWearableLoaded(
            slot = WearableType.SHAPE,
            wearable = readOnlyShape,
            itemId = oldShapeId,
        )
        val editedParams = VisualParams.writeSlider(state.params, heightSpec, 0.85f)
        state = state.onWearableEdited(
            slot = WearableType.SHAPE,
            nextWearable = readOnlyShape.withSliderNormalized(heightSpec, 0.85f),
            nextParams = editedParams,
            itemId = oldShapeId,
        )
        assertTrue(state.dirty)
        assertTrue(state.isSlotDirty(WearableType.SHAPE, oldShapeId))

        state = state.onSyncStarted(saveAsNew = true)
        state = state.onSyncStateChanged(
            syncState = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.ShapeUploadedBakeFailed,
                retryable = true,
                persisted = true,
            ),
            shapeItemId = newShapeId,
            shapeName = "My Editable Shape",
            ownerId = ownerId,
        )

        assertFalse("Post-upload rebake failure must clear syncPending", state.syncPending)
        assertFalse("Post-upload rebake failure must clear dirty state", state.dirty)
        assertFalse("Post-upload rebake failure must clear shape dirty slot", state.isSlotDirty(WearableType.SHAPE, newShapeId))
        val promoted = state.activeWearableFor(WearableType.SHAPE, newShapeId)
        assertNotNull("Expected promoted shape wearable for new itemId", promoted)
        assertTrue("Promoted new shape copy must be modifiable", promoted!!.permissions.isModifiable)
        assertEquals("My Editable Shape", promoted.name)
    }

    @Test
    fun onWearableLoadedDoesNotCopyStaleReadOnlyDraftOntoNewlyWornItemId() {
        val ownerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001")
        val oldShapeId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002")
        val newShapeId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000003")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val readOnlyShape = LLWearable.createDefault(WearableType.SHAPE, "Locked Shape").copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                nextOwnerMask = WearablePermissions.PERM_COPY,
                creatorId = UUID.randomUUID(),
                ownerId = ownerId,
            ),
        )
        val editableNewShape = LLWearable.createDefault(WearableType.SHAPE, "Editable Copy").copy(
            permissions = WearablePermissions.forNewOwnedCopy(ownerId = ownerId),
        )
        assertFalse(readOnlyShape.permissions.isModifiable)
        assertTrue(editableNewShape.permissions.isModifiable)

        var state = BodyShapeEditorState.initial(null).onWearableLoaded(
            slot = WearableType.SHAPE,
            wearable = readOnlyShape,
            itemId = oldShapeId,
        )
        state = state.onWearableEdited(
            slot = WearableType.SHAPE,
            nextWearable = readOnlyShape.withSliderNormalized(heightSpec, 0.8f),
            nextParams = VisualParams.writeSlider(state.params, heightSpec, 0.8f),
            itemId = oldShapeId,
        )
        assertTrue(state.isSlotDirty(WearableType.SHAPE, oldShapeId))

        state = state.onWearableLoaded(
            slot = WearableType.SHAPE,
            wearable = editableNewShape,
            itemId = newShapeId,
        )

        val active = state.activeWearableFor(WearableType.SHAPE, newShapeId)
        assertNotNull(active)
        assertTrue(
            "Newly worn shape with different itemId must retain modifiable permissions",
            active!!.permissions.isModifiable,
        )
        assertEquals("Editable Copy", active.name)
        assertFalse("Stale dirty flag from old itemId must not carry over to new itemId", state.isSlotDirty(WearableType.SHAPE, newShapeId))
        assertFalse(state.dirty)
    }

    @Test
    fun composeNonShapeInPlaceRebakeFailureClearsDirtyAndRetryClearsBannerOnRecovery() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "My Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
        val rebakeErrorMsg = "Wearable uploaded, but the grid bake request failed. Tap Retry to rebake."
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { _, _, _, _ ->
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed(rebakeErrorMsg),
                                    retryable = true,
                                    persisted = true,
                                ),
                            )
                            UUID.randomUUID()
                        },
                        rebakeAction = {
                            rebakeCalls++
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.BakedOnGrid),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertFalse(
                "In-place save with post-upload rebake failure must clear dirtySlots",
                host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId),
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Retry must trigger rebakeAvatarTextures once", 1, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
            composeRule.onNodeWithText(rebakeErrorMsg).assertDoesNotExist()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioPostUploadRebakeFailureRetryRebakesWithoutReuploading() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("dddddddd-1111-4111-8111-111111111100")
        val oldShapeId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val newShapeId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        val rebakeErrorMsg = "Shape uploaded, but the grid bake request failed. Tap Retry to rebake."
        val readOnlyShape = LLWearable.createDefault(WearableType.SHAPE, "Locked Shape").copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                nextOwnerMask = WearablePermissions.PERM_COPY,
                creatorId = UUID.randomUUID(),
                ownerId = selfId,
            ),
        )
        var uploadCalls = 0
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, oldShapeId, UUID.randomUUID(), "Locked Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, readOnlyShape, oldShapeId)
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHAPE,
                readOnlyShape.withSliderNormalized(heightSpec, 0.8f),
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, heightSpec, 0.8f),
                oldShapeId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, _, newName ->
                            uploadCalls++
                            setSessionStateFlow(
                                host.session,
                                "_wornWearables",
                                mapOf(
                                    WearableType.SHAPE to listOf(
                                        WornWearable(
                                            WearableType.SHAPE,
                                            newShapeId,
                                            UUID.randomUUID(),
                                            newName ?: "Locked Shape (Edited)",
                                        ),
                                    ),
                                ),
                            )
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed(rebakeErrorMsg),
                                    retryable = true,
                                    persisted = true,
                                ),
                            )
                            false
                        },
                        rebakeAction = {
                            rebakeCalls++
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.BakedOnGrid),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(1, uploadCalls)
            assertFalse("Post-upload rebake failure must clear dirty state", host.appearanceDraft.state.value.dirty)
            assertTrue(
                "Newly saved shape copy must be modifiable even after rebake failure",
                host.appearanceDraft.state.value.activeWearableFor(WearableType.SHAPE, newShapeId)?.permissions?.isModifiable == true,
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Retry on post-upload rebake failure must not re-upload", 1, uploadCalls)
            assertEquals("Retry on post-upload rebake failure must invoke rebakeAction", 1, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioShowsNoPreviewNoteOnlyOnClassicMorphSliders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val noPreviewNote = app.getString(R.string.settings_outfits_appearance_classic_morph_no_preview)

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            // Default Body category contains only active sliders -> no classic-morph note.
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Searching for a classic facial vertex morph slider no longer displays the no-preview note.
            composeRule.onNodeWithTag("shape_slider_search").performTextReplacement("Eyelash Length")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Eyelash Length (Eyes)").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Searching for an active slider keeps the note absent.
            composeRule.onNodeWithTag("shape_slider_search").performTextReplacement("Height")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Height (Body)").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioSingleColumnSearchScrollsToFirstMatchingCategoryAccordion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val query = "Length"

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            val isMale = host.appearanceDraft.state.value.isMale
            val matchingGroups = BodyShapeEditorLogic.visibleGroupedSliders(
                slot = WearableType.SHAPE,
                selectedCategory = "Body",
                query = query,
                isMale = isMale,
                labelResolver = { visualParamLabel(app, it) },
                categoryResolver = { appearanceCategoryLabel(app, it) },
            )
            assertTrue(
                "Expected query '$query' to match multiple categories, got ${matchingGroups.keys}",
                matchingGroups.size > 1,
            )
            val firstCategory = matchingGroups.keys.first()
            val firstSlider = matchingGroups.getValue(firstCategory).first()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shape_slider_search").performTextReplacement(query)
            composeRule.waitForIdle()

            // Single-column search must scroll to index 3 (the first matching category accordion),
            // keeping both the first matching accordion and its first slider visible without manual scrolling.
            val _ = composeRule.onNodeWithTag("shape_cat_accordion_$firstCategory").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_slider_${firstSlider.id}").assertIsDisplayed()
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabShowsNoPreviewNoteOnlyOnClassicMorphSlidersAndPreservesHoverSummary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val noPreviewNote = app.getString(R.string.settings_outfits_appearance_classic_morph_no_preview)
        val hoverSummary = app.getString(R.string.appearance_wearable_shape_hover_summary)

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baselineWearable = LLWearable.createDefault(WearableType.SHAPE, "Test Shape")
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baselineWearable)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNodeWithTag("appearance_editor_list")

            // Default Body category: Hover preserves its summary and no classic-morph note appears.
            val _ = listNode.performScrollToNode(hasTestTag("appearance_slider_${VisualParams.PARAM_ID_HOVER}"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(hoverSummary).assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Switch to Eyes category: classic vertex morph sliders (Eyelash Length, Eye Pop) no longer show the note.
            val _ = listNode.performScrollToNode(hasTestTag("appearance_shape_category_row"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_shape_category_row")
                .performScrollToNode(hasTestTag("appearance_shape_cat_chip_Eyes"))
            val _ = composeRule.onNodeWithTag("appearance_shape_cat_chip_Eyes").performClick()
            composeRule.waitForIdle()
            val _ = listNode.performScrollToNode(hasTestTag("appearance_slider_518"))
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Switch back to Body category: note disappears on active sliders.
            val _ = listNode.performScrollToNode(hasTestTag("appearance_shape_category_row"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_shape_category_row")
                .performScrollToNode(hasTestTag("appearance_shape_cat_chip_Body"))
            val _ = composeRule.onNodeWithTag("appearance_shape_cat_chip_Body").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeSkinSaveAndCopyOmitCombinedParamsAndKeepDirtyShapePreviewInScene() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = host.session.selfId ?: UUID.fromString("ffffffff-2222-4222-8222-222222222200")
        val shapeItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222201")
        val skinItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222202")
        val copiedSkinId = UUID.fromString("ffffffff-2222-4222-8222-222222222203")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "My Skin")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val previousSelfId = selfIdField.get(host.session) as UUID?
        try {
            selfIdField.set(host.session, avatarId)
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val persistedBaseline = VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 100.toByte()
                it[skinSpec.paramIndex] = 60.toByte()
            }
            val _ = host.session.scene.applyAvatarAppearance(
                avatarId = avatarId,
                textureEntryBytes = ByteArray(0),
                visualParams = persistedBaseline,
                appearanceVersion = 1,
                cofVersion = 2,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
            )
            host.appearanceDraft.reset(
                selfId = avatarId,
                appearance = host.session.scene.avatarAppearance(avatarId),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
                .withSliderNormalized(heightSpec, 100f / 255f)
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
                .withSliderNormalized(skinSpec, 60f / 255f)
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

            // Dirty SHAPE height -> 220 and SKIN -> 195.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 220f / 255f, itemId = shapeItemId)
            val editedSkin = baseSkin.withSliderNormalized(skinSpec, 195f / 255f)
            val combinedDraft = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 195f / 255f)
            val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin, combinedDraft, skinItemId)
            applyShapePreviewToScene(host = host, selfId = avatarId, nextParams = combinedDraft, authoritative = false)

            var inPlaceRecordedParams: ByteArray? = ByteArray(1)
            var copyRecordedParams: ByteArray? = ByteArray(1)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { _, wearable, visualParams, _ ->
                            inPlaceRecordedParams = visualParams
                            val persistedNext = wearable.applyToVisualParams(
                                host.session.scene.avatarAppearance(avatarId)!!.persistedVisualParams,
                            )
                            host.session.scene.commitPersistedVisualParams(
                                avatarId = avatarId,
                                persistedVisualParams = persistedNext,
                                previewVisualParams = persistedNext,
                            )
                            UUID.randomUUID()
                        },
                        saveWearableAsCopyAction = { _, wearable, newName, visualParams, _ ->
                            copyRecordedParams = visualParams
                            val persistedNext = wearable.applyToVisualParams(
                                host.session.scene.avatarAppearance(avatarId)!!.persistedVisualParams,
                            )
                            host.session.scene.commitPersistedVisualParams(
                                avatarId = avatarId,
                                persistedVisualParams = persistedNext,
                                previewVisualParams = persistedNext,
                            )
                            WornWearable(WearableType.SKIN, copiedSkinId, UUID.randomUUID(), newName)
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to SKIN and tap Save.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertNull("Save must not pass combined editorState.params", inPlaceRecordedParams)
            assertFalse("SKIN dirty state must clear after save", host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId))
            assertTrue("SHAPE must remain dirty after SKIN save", host.appearanceDraft.state.value.isSlotDirty(WearableType.SHAPE, shapeItemId))
            val sceneAfterSave = host.session.scene.avatarAppearance(avatarId)!!
            assertEquals("Local 3D preview must keep dirty SHAPE height", 220, sceneAfterSave.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must keep original SHAPE height", 100, sceneAfterSave.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must reflect saved SKIN", 195, sceneAfterSave.persistedVisualParams[skinSpec.paramIndex].toInt() and 0xFF)

            // Edit SKIN again and Save As Copy while SHAPE stays dirty.
            val editedSkin2 = editedSkin.withSliderNormalized(skinSpec, 211f / 255f)
            val combinedDraft2 = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 211f / 255f)
            val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin2, combinedDraft2, skinItemId)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertNull("Save As Copy must not pass combined editorState.params", copyRecordedParams)
            assertFalse("Copied SKIN must be clean", host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, copiedSkinId))
            assertTrue("SHAPE must remain dirty after SKIN copy", host.appearanceDraft.state.value.isSlotDirty(WearableType.SHAPE, shapeItemId))
            val sceneAfterCopy = host.session.scene.avatarAppearance(avatarId)!!
            assertEquals("Local 3D preview must still keep dirty SHAPE height after copy", 220, sceneAfterCopy.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must still keep original SHAPE height after copy", 100, sceneAfterCopy.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must reflect copied SKIN", 211, sceneAfterCopy.persistedVisualParams[skinSpec.paramIndex].toInt() and 0xFF)
        } finally {
            selfIdField.set(host.session, previousSelfId)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = previousSelfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeNonShapeInPlaceUploadFailureRetryReuploadsWithoutRebaking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "My Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
        val uploadErrorMsg = "Skin asset upload failed before persistence."
        var saveInPlaceCalls = 0
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { _, _, _, _ ->
                            saveInPlaceCalls++
                            if (saveInPlaceCalls == 1) {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.SaveWearableFailed(isCopy = false, detail = uploadErrorMsg),
                                        retryable = true,
                                        persisted = false,
                                    ),
                                )
                            } else {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearable(WearableType.SKIN, "My Skin")),
                                )
                            }
                            UUID.randomUUID()
                        },
                        rebakeAction = {
                            rebakeCalls++
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Initial save must invoke saveWearableInPlaceAction once", 1, saveInPlaceCalls)
            assertTrue(
                "Pre-persistence upload failure must keep skin slot dirty",
                host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId),
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Retry must re-run saveWearableInPlaceAction", 2, saveInPlaceCalls)
            assertEquals("Retry must NOT invoke rebakeAction when persisted = false", 0, rebakeCalls)
            assertFalse(
                "Successful retry must clear skin dirty state",
                host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId),
            )
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeNonShapeCopySaveUploadFailureRetryReuploadsSameNameWithoutRebaking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("ffffffff-1111-4111-8111-111111111102")
        val newSkinItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111103")
        val newSkinAssetId = UUID.fromString("ffffffff-1111-4111-8111-111111111104")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "Locked Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Locked Skin")
        val copyNames = mutableListOf<String>()
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> false },
                        canSaveWearableInPlaceOverride = { _, _ -> false },
                        saveWearableAsCopyAction = { _, _, newName, _, _ ->
                            copyNames += newName
                            if (copyNames.size == 1) {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.SaveWearableFailed(isCopy = true, detail = "Copy upload failed"),
                                        retryable = true,
                                        persisted = false,
                                    ),
                                )
                                throw java.io.IOException("Copy upload failed")
                            }
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearableCopyBaked("Saved copy")),
                            )
                            WornWearable(WearableType.SKIN, newSkinItemId, newSkinAssetId, newName)
                        },
                        rebakeAction = {
                            rebakeCalls++
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf("Locked Skin (Copy)"), copyNames)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Retry must re-run saveWearableAsCopyAction with the same chosenName",
                listOf("Locked Skin (Copy)", "Locked Skin (Copy)"),
                copyNames,
            )
            assertEquals("Retry must NOT invoke rebakeAction when copy upload failed", 0, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeNonShapeCopySavePostUploadFailureRetryRebakesWithoutDuplicatingCopy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "Locked Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Locked Skin")
        val copyNames = mutableListOf<String>()
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> false },
                        canSaveWearableInPlaceOverride = { _, _ -> false },
                        saveWearableAsCopyAction = { _, _, newName, _, _ ->
                            copyNames += newName
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                                        isCopy = true,
                                        detail = "COF sync failed",
                                    ),
                                    retryable = true,
                                    persisted = true,
                                ),
                            )
                            throw java.io.IOException("COF sync failed")
                        },
                        rebakeAction = {
                            rebakeCalls++
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SyncedToGrid),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf("Locked Skin (Copy)"), copyNames)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Retry must NOT re-run saveWearableAsCopyAction when post-upload failure is persisted",
                listOf("Locked Skin (Copy)"),
                copyNames,
            )
            assertEquals("Retry must invoke rebakeAction once when post-upload copy failure is persisted", 1, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioSaveAsNewPrePersistenceAndOfflineRetryReplaysSaveAsNewAndCustomName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("12121212-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("12121212-1111-4111-8111-111111111101")
        val newShapeId = UUID.fromString("12121212-1111-4111-8111-111111111102")
        val customShapeName = "Studio Custom Copy"
        val modifiableShape = LLWearable.createDefault(WearableType.SHAPE, "Original Modifiable Shape")
        val recordedCalls = mutableListOf<Pair<Boolean, String?>>()

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Original Modifiable Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, modifiableShape, wornShapeId)
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHAPE,
                modifiableShape.withSliderNormalized(heightSpec, 0.78f),
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, heightSpec, 0.78f),
                wornShapeId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, saveAsNew, newName ->
                            recordedCalls += saveAsNew to newName
                            when (recordedCalls.size) {
                                1 -> {
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Failed(
                                            failureReason = AppearanceSyncFailureReason.SaveShapeFailed(
                                                isNewShape = true,
                                                detail = "Transient upload error",
                                            ),
                                            retryable = true,
                                            persisted = false,
                                        ),
                                    )
                                    false
                                }

                                2 -> {
                                    // Simulate an offline/network exception without a persisted upload.
                                    throw java.io.IOException("Offline while uploading shape")
                                }

                                else -> {
                                    setSessionStateFlow(
                                        host.session,
                                        "_wornWearables",
                                        mapOf(
                                            WearableType.SHAPE to listOf(
                                                WornWearable(
                                                    WearableType.SHAPE,
                                                    newShapeId,
                                                    UUID.randomUUID(),
                                                    newName ?: customShapeName,
                                                ),
                                            ),
                                        ),
                                    )
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(
                                            AppearanceSyncSuccessReason.SavedAndEquippedNewShape(customShapeName),
                                        ),
                                    )
                                    true
                                }
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Open Save as New dialog, enter custom name, and confirm.
            val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_shape_name_input").performTextReplacement(customShapeName)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(true to customShapeName), recordedCalls)
            assertFalse("syncSaveAsNewPending must be cleared after pre-persistence failure", host.appearanceDraft.state.value.syncSaveAsNewPending)
            assertEquals(
                ShapeSyncRetryRequest(saveAsNew = true, newShapeName = customShapeName),
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )

            // First retry hits offline/IO exception; must still send saveAsNew = true and customShapeName.
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(
                listOf(true to customShapeName, true to customShapeName),
                recordedCalls,
            )
            assertEquals(
                ShapeSyncRetryRequest(saveAsNew = true, newShapeName = customShapeName),
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )

            // Second retry succeeds and clears stored retry intent.
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(
                listOf(true to customShapeName, true to customShapeName, true to customShapeName),
                recordedCalls,
            )
            assertNull(
                "Successful retry must clear stored shapeSyncRetryRequest",
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabSaveAsNewRetryWorksWhenShapeNotLoadedAndPreservesCustomName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("34343434-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("34343434-1111-4111-8111-111111111101")
        val newShapeId = UUID.fromString("34343434-1111-4111-8111-111111111102")
        val customShapeName = "Unloaded Shape Recovery"
        val recordedCalls = mutableListOf<Pair<Boolean, String?>>()

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Unloaded Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            // Simulate worn shape failing to load so slotLoadState is not WearableLoadState.Loaded.
            host.appearanceDraft.onWearableLoadFailed(WearableType.SHAPE, "Asset fetch timed out", wornShapeId)
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.72f, wornShapeId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        saveAndSyncShapeAction = { _, saveAsNew, newName ->
                            recordedCalls += saveAsNew to newName
                            if (recordedCalls.size == 1) {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.SaveShapeFailed(
                                            isNewShape = true,
                                            detail = "Upload failed before persistence",
                                        ),
                                        retryable = true,
                                        persisted = false,
                                    ),
                                )
                                false
                            } else {
                                setSessionStateFlow(
                                    host.session,
                                    "_wornWearables",
                                    mapOf(
                                        WearableType.SHAPE to listOf(
                                            WornWearable(
                                                WearableType.SHAPE,
                                                newShapeId,
                                                UUID.randomUUID(),
                                                newName ?: customShapeName,
                                            ),
                                        ),
                                    ),
                                )
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Succeeded(
                                        AppearanceSyncSuccessReason.SavedAndEquippedNewShape(customShapeName),
                                    ),
                                )
                                true
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Confirm Save as New dialog with custom name.
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_shape_name_input").performTextReplacement(customShapeName)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(true to customShapeName), recordedCalls)
            assertEquals(
                ShapeSyncRetryRequest(saveAsNew = true, newShapeName = customShapeName),
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )

            // Retry must replay saveAsNew = true with customShapeName even though slotLoadState is LoadFailed.
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Retry must invoke saveAndSyncShapeAction with saveAsNew = true and original custom name",
                listOf(true to customShapeName, true to customShapeName),
                recordedCalls,
            )
            assertNull(
                "Successful retry must clear stored shapeSyncRetryRequest",
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun slotScopedInvalidationPreservesUnrelatedShapeDraftAndUndoHistory() {
        val selfId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first()

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 128.toByte()
            it[shirtSpec.paramIndex] = 90.toByte()
        }
        val reportedDirtySlots = mutableListOf<Set<WearableType>>()
        var sessionDirtySlots: Set<WearableType> = emptySet()
        val controller = AppearanceDraftController(
            setSessionDirtySlots = { slots ->
                sessionDirtySlots = slots
                val _ = reportedDirtySlots.add(slots)
            },
            getSessionDirtySlots = { sessionDirtySlots },
        )
        controller.bindSelfId(
            selfId = selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "My Shirt")
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
        controller.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtId)

        // Edit SHAPE (recording undo history) and edit SHIRT.
        val _ = controller.onSliderCommitted(heightSpec, 0.85f, itemId = shapeId)
        val editedHeightByte = controller.state.value.params[heightSpec.paramIndex]
        val _ = controller.onSliderCommitted(shirtSpec, 0.90f, itemId = shirtId)
        assertTrue(controller.canUndo.value)
        assertEquals(setOf(WearableType.SHAPE, WearableType.SHIRT), sessionDirtySlots)

        // Invalidating SHIRT must drop SHIRT draft/load state and restore SHIRT params to baseline
        // without wiping SHAPE edits or SHAPE undo history.
        sessionDirtySlots = setOf(WearableType.SHAPE)
        controller.invalidateSlots(slots = setOf(WearableType.SHIRT), selfId = selfId, appearance = null)

        val afterShirtInvalidation = controller.state.value
        assertNull("SHIRT load state must be dropped", afterShirtInvalidation.loadStateFor(WearableType.SHIRT, shirtId))
        assertFalse("SHIRT must no longer be dirty", afterShirtInvalidation.hasDirtyLayerInSlot(WearableType.SHIRT))
        assertTrue("SHAPE must remain dirty", afterShirtInvalidation.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertEquals("SHAPE edited height must survive SHIRT invalidation", editedHeightByte, afterShirtInvalidation.params[heightSpec.paramIndex])
        assertEquals("SHIRT param must revert to baseline", afterShirtInvalidation.baselineParams!![shirtSpec.paramIndex], afterShirtInvalidation.params[shirtSpec.paramIndex])
        assertTrue("SHAPE undo history must survive SHIRT invalidation", afterShirtInvalidation.canUndo)
        assertEquals(setOf(WearableType.SHAPE), sessionDirtySlots)

        // Invalidating SHAPE must clear SHAPE draft, dirty state, and undo/redo history.
        sessionDirtySlots = emptySet()
        controller.invalidateSlots(slots = setOf(WearableType.SHAPE), selfId = selfId, appearance = null)
        val afterShapeInvalidation = controller.state.value
        assertNull("SHAPE load state must be dropped", afterShapeInvalidation.loadStateFor(WearableType.SHAPE, shapeId))
        assertFalse("SHAPE must no longer be dirty", afterShapeInvalidation.hasAnyDirty)
        assertFalse("SHAPE undo stack must be cleared", afterShapeInvalidation.canUndo)
        assertFalse("SHAPE redo stack must be cleared", afterShapeInvalidation.canRedo)
    }

    @Test
    fun stackableClothingLayerInvalidationKeepsRemainingDirtySiblingAndSyncsSessionDirtySlots() {
        val selfId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val shirtAId = UUID.randomUUID()
        val shirtBId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT)
        val shirtSpecA = shirtSliders[0]
        val shirtSpecB = shirtSliders.getOrElse(1) { shirtSliders[0] }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 120.toByte()
            it[shirtSpecA.paramIndex] = 80.toByte()
            it[shirtSpecB.paramIndex] = 90.toByte()
        }
        var sessionDirtySlots: Set<WearableType> = emptySet()
        val controller = AppearanceDraftController(
            setSessionDirtySlots = { slots -> sessionDirtySlots = slots },
            getSessionDirtySlots = { sessionDirtySlots },
        )
        controller.bindSelfId(
            selfId = selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val shirtA = LLWearable.createDefault(WearableType.SHIRT, "Shirt A")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)
        val shirtB = LLWearable.createDefault(WearableType.SHIRT, "Shirt B")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)

        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
        controller.onWearableLoaded(WearableType.SHIRT, shirtA, shirtAId)
        controller.onWearableLoaded(WearableType.SHIRT, shirtB, shirtBId)

        val _ = controller.onSliderCommitted(heightSpec, 0.80f, itemId = shapeId)
        val editedHeightByte = controller.state.value.params[heightSpec.paramIndex]
        val _ = controller.onSliderCommitted(shirtSpecA, 0.95f, itemId = shirtAId)
        val _ = controller.onSliderCommitted(shirtSpecB, 0.10f, itemId = shirtBId)
        val editedShirtBByte = controller.state.value.params[shirtSpecB.paramIndex]
        assertEquals(setOf(WearableType.SHAPE, WearableType.SHIRT), sessionDirtySlots)

        // Simulate ViewerSession clearing SHIRT on removing shirtA while shirtB remains worn and dirty.
        sessionDirtySlots = setOf(WearableType.SHAPE)
        controller.invalidateSlots(
            slots = setOf(WearableType.SHIRT),
            selfId = selfId,
            appearance = null,
            itemIds = setOf(shirtAId),
        )

        val next = controller.state.value
        assertNull("Removed shirtA load state must be dropped", next.loadStateFor(WearableType.SHIRT, shirtAId))
        assertFalse("Removed shirtA must not remain dirty", next.isSlotDirty(WearableType.SHIRT, shirtAId))
        assertTrue("Remaining shirtB must stay dirty", next.isSlotDirty(WearableType.SHIRT, shirtBId))
        assertTrue("Unrelated SHAPE must stay dirty", next.isSlotDirty(WearableType.SHAPE, shapeId))
        assertEquals("SHAPE edit must be preserved", editedHeightByte, next.params[heightSpec.paramIndex])
        assertEquals("Remaining shirtB edit must be preserved", editedShirtBByte, next.params[shirtSpecB.paramIndex])
        if (shirtSpecA.paramIndex != shirtSpecB.paramIndex) {
            assertEquals(
                "Removed shirtA stale byte must not remain in params",
                80.toByte(),
                next.params[shirtSpecA.paramIndex],
            )
        }
        assertEquals(
            "AppearanceDraftController must re-sync session dirtyAppearanceSlots with remaining dirty SHIRT layer",
            setOf(WearableType.SHAPE, WearableType.SHIRT),
            sessionDirtySlots,
        )
    }

    @Test
    fun partialAppearanceUpdateRefreshesCleanSlotsWhilePreservingDirtySlotAndBaseline() {
        val avatarId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtIdx = VisualParams.wireIndicesFor(WearableType.SHIRT).first()

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 128.toByte()
            it[shirtIdx] = 100.toByte()
        }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        state = state.onSliderCommitted(heightSpec, 0.90f)
        val editedHeightByte = state.params[heightSpec.paramIndex]

        // Incoming revision updates both SHAPE and SHIRT; SHAPE is dirty while SHIRT is clean.
        val incomingParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 55.toByte()
            it[shirtIdx] = 195.toByte()
        }
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = incomingParams, revision = 2L),
        )

        val baseline = state.baselineParams!!
        assertEquals("Dirty SHAPE param must be preserved", editedHeightByte, state.params[heightSpec.paramIndex])
        assertEquals("Dirty SHAPE pre-edit baseline must be preserved", 128.toByte(), baseline[heightSpec.paramIndex])
        assertEquals("Clean SHIRT param must refresh from incoming appearance", 195.toByte(), state.params[shirtIdx])
        assertEquals("Clean SHIRT baseline must refresh from incoming appearance", 195.toByte(), baseline[shirtIdx])
        assertEquals(2L, state.lastAppearanceRevision)

        // Reverting SHAPE restores SHAPE to 128 while keeping the refreshed SHIRT byte (195).
        val reverted = state.onRevert()
        assertEquals(128.toByte(), reverted.params[heightSpec.paramIndex])
        assertEquals(195.toByte(), reverted.params[shirtIdx])
    }

    @Test
    fun stackableOnWearableSavedExplicitNullNewItemIdPreservesItemKeyAndDirtySibling() {
        val shirtLayerA = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111101")
        val shirtLayerB = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111102")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Shirt A")
            .withSliderNormalized(sleeveSpec, 0.25f)
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Shirt B")
            .withSliderNormalized(bottomSpec, 0.70f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB)

        val editedA = baseShirtA.withSliderNormalized(sleeveSpec, 0.85f)
        val paramsAfterA = VisualParams.writeSlider(state.params, sleeveSpec, 0.85f)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, paramsAfterA, shirtLayerA)

        val editedB = baseShirtB.withSliderNormalized(bottomSpec, 0.15f)
        val paramsAfterB = VisualParams.writeSlider(state.params, bottomSpec, 0.15f)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, paramsAfterB, shirtLayerB)

        val afterSave = state.onWearableSaved(
            slot = WearableType.SHIRT,
            savedWearable = editedA,
            itemId = shirtLayerA,
            newItemId = null,
        )

        assertEquals(
            WearableLoadState.Loaded(editedA),
            afterSave.loadStateFor(WearableType.SHIRT, shirtLayerA),
        )
        assertEquals(editedA, afterSave.activeWearableFor(WearableType.SHIRT, shirtLayerA))
        assertFalse(afterSave.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertNull(afterSave.loadStateFor(WearableType.SHIRT, null))
        assertNull(afterSave.activeWearableFor(WearableType.SHIRT, null))
        assertEquals(
            WearableLoadState.Loaded(baseShirtB),
            afterSave.loadStateFor(WearableType.SHIRT, shirtLayerB),
        )
        assertEquals(editedB, afterSave.activeWearableFor(WearableType.SHIRT, shirtLayerB))
        assertTrue(afterSave.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertTrue(afterSave.hasAnyDirty)
    }

    @Test
    fun stackableOnWearableSavedDistinctNewItemIdMigratesKeyWhilePreservingDirtySibling() {
        val tattooLayerA = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222201")
        val tattooLayerB = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222202")
        val tattooCopyA = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222203")

        val baseTattooA = LLWearable.createDefault(WearableType.TATTOO, name = "Tattoo A")
        val baseTattooB = LLWearable.createDefault(WearableType.TATTOO, name = "Tattoo B")
        val editedA = baseTattooA.withTexture(14, UUID.fromString("cccccccc-3333-4333-8333-333333333301"))
        val editedB = baseTattooB.withTexture(14, UUID.fromString("cccccccc-3333-4333-8333-333333333302"))
        val savedCopyA = editedA.copy(name = "Tattoo A Copy")

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.TATTOO, baseTattooA, tattooLayerA)
            .onWearableLoaded(WearableType.TATTOO, baseTattooB, tattooLayerB)
        state = state.onWearableEdited(WearableType.TATTOO, editedA, state.params, tattooLayerA)
        state = state.onWearableEdited(WearableType.TATTOO, editedB, state.params, tattooLayerB)

        val afterCopySave = state.onWearableSaved(
            slot = WearableType.TATTOO,
            savedWearable = savedCopyA,
            itemId = tattooLayerA,
            newItemId = tattooCopyA,
        )

        assertNull(afterCopySave.loadStateFor(WearableType.TATTOO, tattooLayerA))
        assertNull(afterCopySave.activeWearableFor(WearableType.TATTOO, tattooLayerA))
        assertFalse(afterCopySave.isSlotDirty(WearableType.TATTOO, tattooLayerA))
        assertEquals(
            WearableLoadState.Loaded(savedCopyA),
            afterCopySave.loadStateFor(WearableType.TATTOO, tattooCopyA),
        )
        assertEquals(savedCopyA, afterCopySave.activeWearableFor(WearableType.TATTOO, tattooCopyA))
        assertFalse(afterCopySave.isSlotDirty(WearableType.TATTOO, tattooCopyA))
        assertEquals(
            WearableLoadState.Loaded(baseTattooB),
            afterCopySave.loadStateFor(WearableType.TATTOO, tattooLayerB),
        )
        assertEquals(editedB, afterCopySave.activeWearableFor(WearableType.TATTOO, tattooLayerB))
        assertTrue(afterCopySave.isSlotDirty(WearableType.TATTOO, tattooLayerB))
    }

    @Test
    fun nonStackableOnWearableSavedWithNullItemIdsPreservesFallbackBehavior() {
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, name = "Base Skin")
            .withSliderNormalized(skinSpec, 0.30f)
        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.75f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SKIN, baseSkin, itemId = null)
        val editedParams = VisualParams.writeSlider(state.params, skinSpec, 0.75f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, editedParams, itemId = null)

        val afterSave = state.onWearableSaved(
            slot = WearableType.SKIN,
            savedWearable = editedSkin,
            itemId = null,
            newItemId = null,
        )

        assertEquals(WearableLoadState.Loaded(editedSkin), afterSave.loadStateFor(WearableType.SKIN, null))
        assertEquals(editedSkin, afterSave.activeWearableFor(WearableType.SKIN, null))
        assertFalse(afterSave.isSlotDirty(WearableType.SKIN, null))
        assertFalse(afterSave.hasAnyDirty)
    }

    @Test
    fun appearanceDraftControllerSyncsLayerScopedDirtyKeysAndPreservesSiblingDrafts() {
        val selfId = UUID.randomUUID()
        val shirtAId = UUID.randomUUID()
        val shirtBId = UUID.randomUUID()
        val shirtCId = UUID.randomUUID()
        val copiedShirtBId = UUID.randomUUID()
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT)
        val shirtSpecA = shirtSliders[0]
        val shirtSpecB = shirtSliders.getOrElse(1) { shirtSliders[0] }

        val initialParams = VisualParams.defaultParams().also {
            it[shirtSpecA.paramIndex] = 80.toByte()
            it[shirtSpecB.paramIndex] = 90.toByte()
        }
        var sessionDirtyLayers: Set<Pair<WearableType, UUID?>> = emptySet()
        val reportedLayerSets = mutableListOf<Set<Pair<WearableType, UUID?>>>()
        val controller = AppearanceDraftController(
            setSessionDirtyLayers = { layers ->
                sessionDirtyLayers = layers
                val _ = reportedLayerSets.add(layers)
            },
            getSessionDirtyLayers = { sessionDirtyLayers },
        )
        controller.bindSelfId(
            selfId = selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val shirtA = LLWearable.createDefault(WearableType.SHIRT, "Shirt A")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)
        val shirtB = LLWearable.createDefault(WearableType.SHIRT, "Shirt B")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)

        controller.onWearableLoaded(WearableType.SHIRT, shirtA, shirtAId)
        controller.onWearableLoaded(WearableType.SHIRT, shirtB, shirtBId)
        val _ = controller.onSliderCommitted(shirtSpecA, 0.92f, itemId = shirtAId)
        val editedShirtADraft = controller.state.value.draftWearables[WearableType.SHIRT to shirtAId]
        val _ = controller.onSliderCommitted(shirtSpecB, 0.12f, itemId = shirtBId)
        val editedShirtBDraft = controller.state.value.draftWearables[WearableType.SHIRT to shirtBId]
        val editedShirtBByte = controller.state.value.params[shirtSpecB.paramIndex]

        assertEquals(
            setOf(WearableType.SHIRT to shirtAId, WearableType.SHIRT to shirtBId),
            sessionDirtyLayers,
        )

        // Additive wear of shirtC emits item-scoped invalidation for shirtCId only;
        // both untouched sibling drafts (shirtA, shirtB) and session dirty layers stay intact.
        controller.invalidateSlots(
            slots = setOf(WearableType.SHIRT),
            selfId = selfId,
            appearance = null,
            itemIds = setOf(shirtCId),
        )
        val afterAdditive = controller.state.value
        assertTrue("shirtA must remain dirty after additive wear of shirtC", afterAdditive.isSlotDirty(WearableType.SHIRT, shirtAId))
        assertTrue("shirtB must remain dirty after additive wear of shirtC", afterAdditive.isSlotDirty(WearableType.SHIRT, shirtBId))
        assertNotNull("shirtA load state must survive additive wear", afterAdditive.loadStateFor(WearableType.SHIRT, shirtAId))
        assertNotNull("shirtB load state must survive additive wear", afterAdditive.loadStateFor(WearableType.SHIRT, shirtBId))
        assertEquals("shirtA draft wearable must survive additive wear", editedShirtADraft, afterAdditive.draftWearables[WearableType.SHIRT to shirtAId])
        assertEquals("shirtB draft wearable must survive additive wear", editedShirtBDraft, afterAdditive.draftWearables[WearableType.SHIRT to shirtBId])
        assertEquals(editedShirtBByte, afterAdditive.params[shirtSpecB.paramIndex])
        assertEquals(
            setOf(WearableType.SHIRT to shirtAId, WearableType.SHIRT to shirtBId),
            sessionDirtyLayers,
        )

        // Saving shirtB as copy drops only shirtB from dirty layers while keeping shirtA dirty.
        controller.onWearableSaved(
            slot = WearableType.SHIRT,
            savedWearable = shirtB,
            itemId = shirtBId,
            newItemId = copiedShirtBId,
        )
        assertEquals(setOf(WearableType.SHIRT to shirtAId), sessionDirtyLayers)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHIRT, shirtAId))
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHIRT, shirtBId))
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHIRT, copiedShirtBId))

        // Legacy (slot, null) dirty entry is dropped cleanly when item-scoped invalidation arrives.
        controller.onWearableLoaded(WearableType.SHIRT, shirtB, itemId = null)
        val _ = controller.onSliderCommitted(shirtSpecB, 0.30f, itemId = null)
        assertTrue(WearableType.SHIRT to null in sessionDirtyLayers)
        controller.invalidateSlots(
            slots = setOf(WearableType.SHIRT),
            selfId = selfId,
            appearance = null,
            itemIds = setOf(shirtCId),
        )
        assertFalse("Legacy (SHIRT, null) entry must drop on item-scoped invalidation", WearableType.SHIRT to null in sessionDirtyLayers)
        assertEquals(setOf(WearableType.SHIRT to shirtAId), sessionDirtyLayers)
    }

    @Test
    fun composeAppearanceEditorTabRefetchesEvictedActiveSlotAndPreservesServerUpdatesOnInPlaceSave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val avatarId = selfId ?: UUID.fromString("88888888-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("88888888-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }

        val initialParams = VisualParams.writeSlider(
            VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.50f),
            torsoSpec,
            0.50f,
        )
        val updatedServerParams = VisualParams.writeSlider(
            VisualParams.writeSlider(initialParams, heightSpec, 0.80f),
            torsoSpec,
            0.20f,
        )
        val shapeV1 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v1")
            .withSliderNormalized(heightSpec, 0.50f)
            .withSliderNormalized(torsoSpec, 0.50f)
        val shapeV2 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v2")
            .withSliderNormalized(heightSpec, 0.80f)
            .withSliderNormalized(torsoSpec, 0.20f)

        var currentServerShape = shapeV1
        val fetchedCalls = mutableListOf<Pair<WearableType, UUID?>>()
        var savedWearable: LLWearable? = null

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Server Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = initialParams,
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        fetchWornWearableAction = { slot, itemId ->
                            fetchedCalls += slot to itemId
                            currentServerShape
                        },
                        saveWearableInPlaceAction = { _, wearable, _, _ ->
                            savedWearable = wearable
                            UUID.fromString("88888888-1111-4111-8111-111111111199")
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            assertEquals(listOf(WearableType.SHAPE to wornShapeId), fetchedCalls)
            assertEquals(shapeV1, host.appearanceDraft.state.value.activeWearableFor(WearableType.SHAPE, wornShapeId))

            // Server save echo with new revision and identical slot bytes must NOT trigger a re-fetch.
            host.appearanceDraft.onAppearanceUpdate(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = initialParams.copyOf(),
                    revision = 2L,
                ),
            )
            composeRule.waitForIdle()
            assertEquals("Identical slot bytes must not trigger redundant wearable fetch", 1, fetchedCalls.size)
            assertEquals(0L, host.appearanceDraft.state.value.wearableInvalidationRevision)

            // External server update changes SHAPE visualParams: stale cache evicts and AppearanceEditorTab re-fetches shapeV2.
            currentServerShape = shapeV2
            host.appearanceDraft.onAppearanceUpdate(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = updatedServerParams,
                    revision = 3L,
                ),
            )
            composeRule.waitForIdle()

            assertEquals(
                "Evicted active SHAPE slot must trigger a second fetch",
                listOf(WearableType.SHAPE to wornShapeId, WearableType.SHAPE to wornShapeId),
                fetchedCalls,
            )
            val reloadedState = host.appearanceDraft.state.value
            val reloadedWearable = reloadedState.activeWearableFor(WearableType.SHAPE, wornShapeId)
            assertEquals(shapeV2, reloadedWearable)
            assertEquals(
                "AppearanceEditorTab slider value must match BodyShapeStudio params after reload",
                VisualParams.readSlider(reloadedState.params, heightSpec),
                BodyShapeEditorLogic.resolveSliderNormalized(reloadedWearable, reloadedState.params, heightSpec),
                0.01f,
            )
            assertEquals(
                "AppearanceEditorTab torso slider must reflect server update",
                VisualParams.readSlider(reloadedState.params, torsoSpec),
                BodyShapeEditorLogic.resolveSliderNormalized(reloadedWearable, reloadedState.params, torsoSpec),
                0.01f,
            )

            // User edits ONLY height and saves in-place: uploaded wearable must preserve the server-updated torso parameter.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.92f, wornShapeId)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val uploaded = savedWearable
            assertNotNull("In-place save must upload the edited wearable", uploaded)
            assertEquals(
                "Uploaded wearable must contain the user's height edit",
                0.92f,
                uploaded!!.readSliderNormalizedOrNull(heightSpec)!!,
                0.01f,
            )
            assertEquals(
                "Uploaded wearable must preserve server-updated torso parameter instead of reverting to stale 0.50",
                0.20f,
                uploaded.readSliderNormalizedOrNull(torsoSpec)!!,
                0.01f,
            )
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabDoesNotRefetchActiveSlotWhenUnrelatedCleanSlotEvicts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val avatarId = selfId ?: UUID.fromString("99999999-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("99999999-1111-4111-8111-111111111101")
        val wornSkinId = UUID.fromString("99999999-1111-4111-8111-111111111102")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.writeSlider(VisualParams.defaultParams(), skinSpec, 0.30f)
        val updatedSkinOnlyParams = VisualParams.writeSlider(initialParams, skinSpec, 0.85f)
        val shapeV1 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v1")
        val skinV1 = LLWearable.createDefault(WearableType.SKIN, "Server Skin v1")
            .withSliderNormalized(skinSpec, 0.30f)
        val fetchedCalls = mutableListOf<Pair<WearableType, UUID?>>()

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Server Shape")),
                    WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, wornSkinId, UUID.randomUUID(), "Server Skin")),
                ),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = initialParams,
                    revision = 1L,
                ),
            )
            // Pre-cache clean SKIN wearable while SHAPE is the selected slot in AppearanceEditorTab.
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, skinV1, wornSkinId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, itemId ->
                            fetchedCalls += slot to itemId
                            if (slot == WearableType.SHAPE) shapeV1 else skinV1
                        },
                    )
                }
            }
            composeRule.waitForIdle()
            assertEquals(listOf(WearableType.SHAPE to wornShapeId), fetchedCalls)

            // Appearance update changes ONLY SKIN bytes: SKIN is evicted, wearableInvalidationRevision increments,
            // but active SHAPE slot stays Loaded and must NOT be spuriously re-fetched.
            host.appearanceDraft.onAppearanceUpdate(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = updatedSkinOnlyParams,
                    revision = 2L,
                ),
            )
            composeRule.waitForIdle()

            val stateAfter = host.appearanceDraft.state.value
            assertEquals(1L, stateAfter.wearableInvalidationRevision)
            assertNull("Changed clean SKIN slot must be evicted", stateAfter.loadStateFor(WearableType.SKIN, wornSkinId))
            assertEquals(WearableLoadState.Loaded(shapeV1), stateAfter.loadStateFor(WearableType.SHAPE, wornShapeId))
            assertEquals("Evicting unrelated SKIN slot must not re-fetch active SHAPE slot", 1, fetchedCalls.size)
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeCachedLayerChipSwitchRefreshesParamsAndLiveScenePreviewImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("eeeeeeee-4444-4444-8444-111111111101")
        val shapeItemId = UUID.fromString("eeeeeeee-4444-4444-8444-111111111102")
        val shirtLayer0Id = UUID.fromString("eeeeeeee-4444-4444-8444-111111111103")
        val shirtLayer1Id = UUID.fromString("eeeeeeee-4444-4444-8444-111111111104")
        val sleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Inner Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Outer Shirt"),
            ),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val previousSelfId = selfIdField.get(host.session) as UUID?
        try {
            selfIdField.set(host.session, avatarId)
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Inner Tee")
                .withSliderNormalized(sleeveSpec, 0.20f)
            val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
                .withSliderNormalized(sleeveSpec, 0.50f)
            val editedShirt0 = baseShirt0.withSliderNormalized(sleeveSpec, 0.12f)
            val editedShirt1 = baseShirt1.withSliderNormalized(sleeveSpec, 0.88f)
            val expectedLayer0Byte = editedShirt0.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]
            val expectedLayer1Byte = editedShirt1.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]

            val _ = host.session.scene.applyAvatarAppearance(
                avatarId = avatarId,
                textureEntryBytes = ByteArray(0),
                visualParams = baseShirt1.applyToVisualParams(VisualParams.defaultParams()),
                appearanceVersion = 1,
                cofVersion = 2,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
            )
            host.appearanceDraft.reset(
                selfId = avatarId,
                appearance = host.session.scene.avatarAppearance(avatarId),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
            val wornOrder = listOf<UUID?>(shirtLayer0Id, shirtLayer1Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id, wornOrder)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id, wornOrder)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, sleeveSpec, 0.12f),
                shirtLayer0Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt1,
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, sleeveSpec, 0.88f),
                shirtLayer1Id,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            // Switch to SHIRT slot (defaults to last layer, Layer 1).
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            // Tap cached Layer 0 chip -> params and live SceneStore preview refresh immediately without slider move.
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping cached Layer 0 chip must update BodyShapeEditorState.params immediately",
                expectedLayer0Byte,
                host.appearanceDraft.state.value.params[sleeveSpec.paramIndex],
            )
            assertEquals(
                "Tapping cached Layer 0 chip must push previewParams to SceneStore immediately",
                expectedLayer0Byte,
                host.session.scene.avatarAppearance(avatarId)!!.visualParams[sleeveSpec.paramIndex],
            )

            // Tap cached Layer 1 chip -> params and live SceneStore preview switch immediately to Layer 1.
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping cached Layer 1 chip must update BodyShapeEditorState.params immediately",
                expectedLayer1Byte,
                host.appearanceDraft.state.value.params[sleeveSpec.paramIndex],
            )
            assertEquals(
                "Tapping cached Layer 1 chip must push previewParams to SceneStore immediately",
                expectedLayer1Byte,
                host.session.scene.avatarAppearance(avatarId)!!.visualParams[sleeveSpec.paramIndex],
            )
        } finally {
            selfIdField.set(host.session, previousSelfId)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = previousSelfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun reconnectDoesNotPushSavedNonZeroHoverHeightAndSyncsAuthoritativeServerUpdatesToPrefs() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("hover_height_reconnect_sync_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555566")
        val seedUrl = "https://198.51.100.42/caps/seed"
        val agentPrefsUrl = "https://198.51.100.42/caps/agent-prefs"
        val activitySignal = TestSignal()
        val agentPreferencesHoverPosts = CopyOnWriteArrayList<Double>()
        val agentSetAppearanceCount = AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == seedUrl) {
                    val caps = mapOf("AgentPreferences" to agentPrefsUrl)
                    activitySignal.signal()
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }
                if (url == agentPrefsUrl) {
                    val parsed = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    (parsed["hover_height"] as? Number)?.toDouble()?.let {
                        agentPreferencesHoverPosts += it
                    }
                    activitySignal.signal()
                    return HttpResponse(200, Llsd.toXml(mapOf("ok" to true)).toByteArray())
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val sim = object : AutoCloseable {
            val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }

            @Volatile var running = true

            @Volatile var client: SocketAddress? = null
            var seq = 0

            val thread = Thread {
                val buf = ByteArray(4096)
                while (running) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        return@Thread
                    }
                    client = dp.socketAddress
                    val pkt = PacketCodec.decode(buf, dp.length)
                    if (pkt.reliable) send(Messages.packetAck(listOf(pkt.sequence)))
                    when (pkt.messageId) {
                        Msg.CompleteAgentMovement -> {
                            send(
                                Outgoing(
                                    Msg.AgentMovementComplete,
                                    WireWriter()
                                        .uuid(agentId)
                                        .uuid(UUID.randomUUID())
                                        .vec3(128f, 128f, 30f)
                                        .vec3(1f, 0f, 0f)
                                        .u64((1000L * 256 shl 32) or (1001L * 256))
                                        .u32(0)
                                        .u16(0)
                                        .toByteArray(),
                                    true,
                                ),
                            )
                        }

                        Msg.AgentSetAppearance -> {
                            agentSetAppearanceCount.incrementAndGet()
                            activitySignal.signal()
                        }

                        Msg.LogoutRequest -> {
                            send(
                                Outgoing(
                                    Msg.LogoutReply,
                                    WireWriter().uuid(agentId).uuid(UUID.randomUUID()).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                    true,
                                ),
                            )
                        }
                    }
                    activitySignal.signal()
                }
            }.apply {
                isDaemon = true
                start()
            }

            fun send(out: Outgoing) {
                val dest = client ?: return
                val encoded = PacketCodec.encode(++seq, if (out.reliable) PacketFlags.RELIABLE else 0, out.id, out.body)
                val _ = runCatching { socket.send(DatagramPacket(encoded, encoded.size, dest)) }
            }

            fun injectAvatarAppearance(cofVersion: Int, hoverZ: Float) {
                val w = WireWriter()
                    .uuid(agentId)
                    .u8(0) // IsTrial
                    .bin2(ByteArray(0)) // TextureEntry
                    .u8(0) // VisualParam count
                    .u8(1) // AppearanceData count
                    .u8(1) // AppearanceVersion
                    .u32(cofVersion.toLong()) // CofVersion
                    .u32(0L) // Flags
                    .u8(1) // AppearanceHover count
                    .vec3(0f, 0f, hoverZ)
                send(Outgoing(Msg.AvatarAppearance, w.toByteArray(), reliable = false))
            }

            override fun close() {
                running = false
                socket.close()
                thread.join(1_000)
            }
        }

        // Pre-populate stale non-zero hover height in Prefs before connecting.
        prefs.setAvatarHoverHeight(agentId, 0.75f)
        assertEquals(0.75f, prefs.avatarHoverHeight(agentId), 1e-4f)

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = http,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            networkMonitorOverride = BasicNetworkMonitor(initialOnline = true),
        )
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 88,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = seedUrl,
                firstName = "Hover",
                lastName = "Tester",
                regionX = 1000,
                regionY = 1001,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            )
            host.session.connect(login, grid = Grid.AGNI)
            val _ = host.observedConnectedForTesting.awaitState(timeoutMs = 5_000L, what = "ViewerHost observed CONNECTED") { it }
            val _ = host.session.capabilitiesSettled.awaitState(timeoutMs = 5_000L, what = "capabilities settled") { it }

            // Reconnect must NOT push the stale saved hover height to AgentPreferences or AgentSetAppearance.
            assertFalse("Reconnect must not arm a pending hover height override", host.session.hasPendingHoverHeightOverride)
            assertTrue(
                "Reconnect must not POST stale saved hover_height to AgentPreferences",
                agentPreferencesHoverPosts.isEmpty(),
            )
            assertEquals(
                "Reconnect must not send fallback AgentSetAppearance for saved hover height",
                0,
                agentSetAppearanceCount.get(),
            )
            assertEquals(
                "localHoverHeight must start at server appearance default (0f) rather than stale Prefs",
                0f,
                host.localHoverHeight.value,
                1e-4f,
            )

            // Authoritative server AvatarAppearance updates both localHoverHeight and Prefs.
            sim.injectAvatarAppearance(cofVersion = 1, hoverZ = -0.35f)
            val _ = host.localHoverHeight.awaitState(timeoutMs = 5_000L, what = "server hover -0.35m") {
                abs(it - (-0.35f)) < 1e-4f
            }
            assertEquals(-0.35f, host.localHoverHeight.value, 1e-4f)
            assertEquals(
                "Authoritative server hover update must refresh Prefs",
                -0.35f,
                prefs.avatarHoverHeight(agentId),
                1e-4f,
            )

            // Near-zero authoritative server hover snaps to 0f in both localHoverHeight and Prefs.
            sim.injectAvatarAppearance(cofVersion = 2, hoverZ = 0.002f)
            val _ = host.localHoverHeight.awaitState(timeoutMs = 5_000L, what = "server hover snapped to 0f") {
                it == 0f
            }
            assertEquals(0f, host.localHoverHeight.value, 1e-4f)
            assertEquals(
                "Near-zero authoritative server hover update must snap Prefs to 0f",
                0f,
                prefs.avatarHoverHeight(agentId),
                1e-4f,
            )

            // Explicit user edits still apply locally, persist to Prefs, and sync to AgentPreferences.
            host.setLocalHoverHeight(0.45f, syncImmediately = true)
            activitySignal.awaitCondition(timeoutMs = 5_000L, what = "explicit hover_height POST") {
                agentPreferencesHoverPosts.any { abs(it - 0.45) < 1e-4 }
            }
            assertEquals(0.45f, host.localHoverHeight.value, 1e-4f)
            assertEquals(0.45f, prefs.avatarHoverHeight(agentId), 1e-4f)
        } finally {
            host.session.logout()
            sim.close()
        }
    }

    @Test
    fun snackbarUndoAfterRevertAndResetNeutralSyncsUndoStackAndHandlesMidDrag() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555591")
        val shapeItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 100.toByte()
        }
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Studio Shape")
            .withSliderNormalized(heightSpec, 100f / 255f)

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)

        // Edit A (committed) -> Edit B (in-progress drag, dragStartSnapshot != null).
        val afterEditA = controller.onSliderCommitted(heightSpec, 0.60f, shapeItemId)
        val heightA = afterEditA.params[VisualParams.IDX_HEIGHT]
        val afterDragB = controller.onSliderChanged(heightSpec, 0.85f, shapeItemId)
        val heightB = afterDragB.params[VisualParams.IDX_HEIGHT]
        assertTrue(afterDragB.dragStartSnapshot != null)

        // Capture settled pre-revert history and revert.
        val settledPreRevert = afterDragB.onSliderDragFinished()
        val preRevertWearable = afterDragB.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val preRevertParams = afterDragB.params.copyOf()
        val afterRevert = controller.onRevert()
        assertEquals(100.toByte(), afterRevert.params[VisualParams.IDX_HEIGHT])
        val revertRevision = afterRevert.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        assertTrue(revertRevision > afterDragB.slotRevisionFor(WearableType.SHAPE, shapeItemId))

        // Snackbar Undo restores B without leaving a duplicate B on top of undoStack.
        val restoredAfterRevert = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revertRevision,
            previousUndoStack = settledPreRevert.undoStack,
            previousRedoStack = settledPreRevert.redoStack,
        )
        assertEquals(heightB, restoredAfterRevert.params[VisualParams.IDX_HEIGHT])
        assertEquals(null, restoredAfterRevert.dragStartSnapshot)
        assertEquals(settledPreRevert.undoStack, restoredAfterRevert.undoStack)
        assertEquals(settledPreRevert.redoStack, restoredAfterRevert.redoStack)

        // Follow-up toolbar Undo must immediately step back from B -> A -> baseline (no silent no-op).
        val undoToA = controller.onUndo()
        assertEquals("First onUndo after snackbar Undo must step back to Edit A", heightA, undoToA.params[VisualParams.IDX_HEIGHT])
        val undoToBase = controller.onUndo()
        assertEquals("Second onUndo must step back to baseline", 100.toByte(), undoToBase.params[VisualParams.IDX_HEIGHT])

        // Redo back to B, then test Reset Neutral + snackbar Undo with explicit history.
        val _ = controller.onRedo()
        val backAtB = controller.onRedo()
        assertEquals(heightB, backAtB.params[VisualParams.IDX_HEIGHT])
        val preResetWearable = backAtB.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val preResetParams = backAtB.params.copyOf()
        val preResetUndo = backAtB.undoStack
        val preResetRedo = backAtB.redoStack
        val afterReset = controller.onResetNeutral(shapeItemId)
        val resetRevision = afterReset.slotRevisionFor(WearableType.SHAPE, shapeItemId)

        val restoredAfterReset = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preResetWearable,
            previousParams = preResetParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = resetRevision,
            previousUndoStack = preResetUndo,
            previousRedoStack = preResetRedo,
        )
        assertEquals(heightB, restoredAfterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(preResetUndo, restoredAfterReset.undoStack)
        val undoAfterResetRestore = controller.onUndo()
        assertEquals(heightA, undoAfterResetRestore.params[VisualParams.IDX_HEIGHT])

        // Legacy callers omitting previousUndoStack also drop a duplicate top undoStack entry.
        val _ = controller.onRedo()
        val atBAgain = controller.state.value
        val _ = controller.onResetNeutral(shapeItemId)
        val restoredLegacy = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = atBAgain.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = atBAgain.params.copyOf(),
            wasSlotDirty = true,
            itemId = shapeItemId,
        )
        assertEquals(heightB, restoredLegacy.params[VisualParams.IDX_HEIGHT])
        assertEquals(atBAgain.undoStack.size, restoredLegacy.undoStack.size)
        assertEquals(heightA, controller.onUndo().params[VisualParams.IDX_HEIGHT])

        // Defensive onUndo deduplication: if a duplicate current snapshot is ever on top of undoStack, skip it.
        val dupTop = controller.state.value
        val currentSnapshot = dupTop.onRevert().undoStack.last()
        val withDup = dupTop.copy(undoStack = dupTop.undoStack + currentSnapshot)
        val skippedDup = withDup.onUndo()
        assertEquals(100.toByte(), skippedDup.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun snackbarUndoRejectsStaleTapsAfterEditSyncResetAndDoubleTapWhileAllowingOtherSlots() {
        val avatarA = UUID.fromString("11111111-2222-3333-4444-555555555592")
        val avatarB = UUID.fromString("11111111-2222-3333-4444-555555555593")
        val shapeItemId = UUID.fromString("dddddddd-2222-4111-8111-111111111101")
        val skinItemId = UUID.fromString("dddddddd-2222-4111-8111-111111111102")
        val hairItemId = UUID.fromString("dddddddd-2222-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }

        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 120.toByte()
            it[skinSpec.paramIndex] = 60.toByte()
            it[hairSpec.paramIndex] = 80.toByte()
        }
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Shape").withSliderNormalized(heightSpec, 120f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Skin").withSliderNormalized(skinSpec, 60f / 255f)
        val baseHair = LLWearable.createDefault(WearableType.HAIR, "Hair").withSliderNormalized(hairSpec, 80f / 255f)

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(avatarA, AvatarAppearanceState(avatarId = avatarA, visualParams = serverParams, revision = 1L))
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        controller.onWearableLoaded(WearableType.HAIR, baseHair, hairItemId)

        // 1. Concurrent SKIN edit, HAIR save, and onSyncStarted must NOT invalidate SHAPE snackbar undo.
        val editedShape = controller.onSliderCommitted(heightSpec, 0.85f, shapeItemId)
        val preRevertWearable = editedShape.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val preRevertParams = editedShape.params.copyOf()
        val preRevertUndo = editedShape.undoStack
        val afterRevert = controller.onRevert()
        val revertRev = afterRevert.slotRevisionFor(WearableType.SHAPE, shapeItemId)

        val _ = controller.onSliderCommitted(skinSpec, 0.90f, skinItemId)
        val editedHair = baseHair.withSliderNormalized(hairSpec, 0.25f)
        val _ = controller.onWearableEdited(WearableType.HAIR, editedHair, VisualParams.writeSlider(controller.state.value.params, hairSpec, 0.25f), hairItemId)
        controller.onWearableSaved(WearableType.HAIR, editedHair, hairItemId)
        controller.onSyncStarted()

        assertEquals(revertRev, controller.state.value.slotRevisionFor(WearableType.SHAPE, shapeItemId))
        val restored = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revertRev,
            previousUndoStack = preRevertUndo,
            previousRedoStack = emptyList(),
        )
        assertEquals(editedShape.params[VisualParams.IDX_HEIGHT], restored.params[VisualParams.IDX_HEIGHT])
        assertTrue(restored.isSlotDirty(WearableType.SKIN, skinItemId))
        assertTrue(restored.syncPending)

        // 2. Double-tapping the same snackbar Undo is ignored because restoreSlotSnapshot bumped revision.
        val doubleTap = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revertRev,
            previousUndoStack = preRevertUndo,
            previousRedoStack = emptyList(),
        )
        assertTrue("Second tap on same snackbar must be a no-op", doubleTap === restored)

        // 3. Stale snackbar after a newer SHAPE edit must be ignored.
        val preReset = controller.state.value
        val afterReset = controller.onResetNeutral(shapeItemId)
        val resetRev = afterReset.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        val newerEdit = controller.onSliderCommitted(heightSpec, 0.30f, shapeItemId)
        val staleAfterEdit = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preReset.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = preReset.params.copyOf(),
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = resetRev,
            previousUndoStack = preReset.undoStack,
            previousRedoStack = preReset.redoStack,
        )
        assertTrue("Stale snackbar after newer shape edit must be ignored", staleAfterEdit === newerEdit)
        assertEquals(newerEdit.params[VisualParams.IDX_HEIGHT], staleAfterEdit.params[VisualParams.IDX_HEIGHT])

        // 4. Stale snackbar after grid sync (onSyncedToGrid) must be ignored.
        val afterRevert2 = controller.onRevert()
        val revert2Rev = afterRevert2.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        controller.onSyncStarted()
        controller.onSyncStateChanged(AppearanceSyncState.Succeeded(), shapeItemId = shapeItemId)
        val afterSync = controller.state.value
        val staleAfterSync = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = newerEdit.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = newerEdit.params.copyOf(),
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revert2Rev,
        )
        assertTrue("Stale snackbar after grid sync must be ignored", staleAfterSync === afterSync)

        // 5. Stale snackbar after avatar switch (bindSelfId) or reset() must be ignored (slotRevisions resets to 0L).
        controller.bindSelfId(avatarB, AvatarAppearanceState(avatarId = avatarB, visualParams = serverParams, revision = 1L))
        val afterAvatarSwitch = controller.state.value
        assertEquals(0L, afterAvatarSwitch.slotRevisionFor(WearableType.SHAPE, shapeItemId))
        val staleAfterSwitch = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revert2Rev,
        )
        assertTrue("Stale snackbar after avatar switch must be ignored", staleAfterSwitch === afterAvatarSwitch)
    }
}
