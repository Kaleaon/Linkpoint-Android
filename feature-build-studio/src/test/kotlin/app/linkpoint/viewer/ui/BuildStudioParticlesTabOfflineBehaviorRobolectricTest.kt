package app.linkpoint.viewer.ui

import android.content.Context
import android.view.TextureView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioParticlesTabOfflineBehaviorRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sliderDragPreviewsTransientlyAndCommitsSingleUndoEntryOnRelease() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val initialHistoryRevision = state.historyRevision
        val previewEvents = mutableListOf<ParticlePreviewOverride?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    BuildStudioParticlesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        onUpdateParticlePreview = { val _ = previewEvents.add(it) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val burstRateSlider = composeRule.onNodeWithTag("particles_burst_rate")
        val _ = burstRateSlider.performScrollTo()
        var historyRevisionDuringDrag = -1L
        var committedDuringDrag: Any? = null

        val _ = burstRateSlider.performTouchInput {
            val start = Offset(left + width * 0.2f, centerY)
            val mid = Offset(left + width * 0.55f, centerY)
            val end = Offset(left + width * 0.8f, centerY)
            down(start)
            moveTo(mid)
            historyRevisionDuringDrag = state.historyRevision
            committedDuringDrag = state.scene.get(primId)?.particles
            moveTo(end)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Intermediate slider drag must not push undo history",
            initialHistoryRevision,
            historyRevisionDuringDrag,
        )
        assertNull(
            "Intermediate slider drag must not commit SimObject.particles",
            committedDuringDrag,
        )
        assertTrue(
            "Slider drag must emit transient preview overrides",
            previewEvents.any { it != null && it.localId == primId },
        )
        assertEquals(
            "Releasing slider must commit exactly one undo entry",
            initialHistoryRevision + 1,
            state.historyRevision,
        )
        assertNotNull(
            "Releasing slider must commit SimObject.particles",
            state.scene.get(primId)?.particles,
        )
    }

    @Test
    fun externalTexturePickAndUndoRedoSyncTabStateWhilePreviewActive() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val pickedTexture = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val previewEvents = mutableListOf<ParticlePreviewOverride?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    BuildStudioParticlesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        onUpdateParticlePreview = { val _ = previewEvents.add(it) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Apply a preset to activate previewActive = true.
        val _ = composeRule.onNodeWithTag("particles_preset_${ParticlePreset.FIRE.id}")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(ParticlePreset.FIRE.toParticleParams(), state.scene.get(primId)?.particles)

        // Simulate OfflineAssetPickerSlot.PARTICLE_TEXTURE updating SimObject.particles externally.
        val updatedWithTex = state.scene.get(primId)!!.particles!!.copy(textureId = pickedTexture)
        assertTrue(backend.updateObjectParticles(primId, updatedWithTex))
        composeRule.waitForIdle()

        // Expand Texture section and verify UUID text field reflects picked texture.
        val _ = composeRule.onNodeWithTag("particles_section_texture_header")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("particles_texture_uuid_input")
            .performScrollTo()
            .assertTextContains(pickedTexture.toString())

        // Undo reverts texture pick and tab syncs back without being blocked by previewActive.
        assertNotNull(state.undo())
        composeRule.waitForIdle()
        assertNotEquals(pickedTexture, state.scene.get(primId)?.particles?.textureId)

        // Redo restores texture pick and tab syncs again.
        assertNotNull(state.redo())
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("particles_texture_uuid_input")
            .performScrollTo()
            .assertTextContains(pickedTexture.toString())

        // Reset to Prim clears preview override.
        val _ = composeRule.onNodeWithTag("particles_reset_to_prim_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertNull("Reset to Prim must clear preview override", previewEvents.lastOrNull())
    }

    @Test
    fun lockToggleUpdatesReadOnlyStateImmediatelyAndDeployScriptIsAtomic() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        var revisionTrigger by mutableStateOf(0)
        val previewEvents = mutableListOf<ParticlePreviewOverride?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val _ = revisionTrigger
                    val selected = state.scene.get(primId)!!
                    BuildStudioParticlesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        onUpdateParticlePreview = { val _ = previewEvents.add(it) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Toggle prim lock on without switching selection.
        val infoBeforeLock = state.inspectInfoFor(primId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = primId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = infoBeforeLock.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = infoBeforeLock.ownerMask,
            ),
        )
        revisionTrigger++
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("particles_status_banner").assertIsDisplayed()

        // Unlock prim again and deploy script atomically.
        val lockedInfo = state.inspectInfoFor(primId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = primId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedInfo.ownerMask or InventoryPermissions.PERM_MOVE,
                previousMask = lockedInfo.ownerMask,
            ),
        )
        revisionTrigger++
        composeRule.waitForIdle()

        val historyBeforeDeploy = state.historyRevision
        val _ = composeRule.onNodeWithTag("particles_deploy_script_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Deploy Script in offline mode must create exactly one undo entry",
            historyBeforeDeploy + 1,
            state.historyRevision,
        )
        assertNotNull(state.scene.get(primId)?.particles)
        assertEquals(1, state.taskInventoryFor(primId).count { it.isScript })
        assertNull("Deploy Script must clear transient preview override", previewEvents.lastOrNull())
    }

    @Test
    fun offlineBuildStudioViewportForwardsParticlePreviewOverrideFromParticlesTabToRenderer() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val session = OfflineBuildStudioSession(state.scene)
        val appliedOverrides = mutableListOf<ParticlePreviewOverride?>()
        var currentOverride by mutableStateOf<ParticlePreviewOverride?>(null)
        var showViewport by mutableStateOf(true)

        val fakeRenderer = object : BuildStudioViewportRenderer {
            override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())
            override fun attach(textureView: TextureView) = Unit
            override fun setPaused(paused: Boolean) = Unit
            override fun updateSettings(settings: StudioRenderSettings) = Unit
            override fun updateCamera(next: BuildStudioCameraState) = Unit
            override fun setLightingPreset(preset: DressingRoomLightingPreset) = Unit
            override fun setParticlePreviewOverride(override: ParticlePreviewOverride?) {
                val _ = appliedOverrides.add(override)
            }
            override fun markSceneGeometryDirty() = Unit
            override fun markSceneTransformsDirty() = Unit
            override fun configureGizmo(config: ViewportGizmoConfig) = Unit
            override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) = Unit
            override fun onGizmoGrabDown(xPx: Float, yPx: Float, toolType: Int): Boolean = false
            override fun onGizmoGrabMove(xPx: Float, yPx: Float) = Unit
            override fun onGizmoGrabUp(xPx: Float, yPx: Float) = Unit
            override fun onGizmoGrabCancel() = Unit
            override fun pickAtPixels(xPx: Float, yPx: Float): PickHit? = null
            override fun trimMemory(tier: MemoryTrimTier) = Unit
            override fun invalidateGpuCaches(flushTextures: Boolean, flushGeometry: Boolean, flushMedia: Boolean) = Unit
            override fun applyDeviceTier(tier: DeviceTier) = Unit
            override fun destroy() = Unit
        }

        val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
            { _, engineBackend, _ ->
                BuildStudioPreFlightDecision(
                    activeBackend = engineBackend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
            }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    if (showViewport) {
                        OfflineBuildStudioViewport(
                            session = session,
                            deviceTier = DeviceTier.STANDARD,
                            memoryBudgetProfile = MemoryBudgetProfile.forDevice(
                                maxHeapBytes = 512L * 1024L * 1024L,
                                totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
                                isLowRamDevice = false,
                                deviceTier = DeviceTier.STANDARD,
                            ),
                            cameraState = BuildStudioCameraState(),
                            onCameraChange = {},
                            gizmoConfig = ViewportGizmoConfig(),
                            gizmoCallbacks = ViewportGizmoCallbacks(),
                            onGizmoModeChange = {},
                            onGizmoCoordFrameToggle = {},
                            onGizmoSnapToggle = {},
                            onPickHit = {},
                            viewportContentDescription = "Test Viewport",
                            modifier = Modifier.width(420.dp).height(200.dp),
                            particlePreviewOverride = currentOverride,
                            preFlightEvaluator = supportedPreFlight,
                            rendererFactory = { _, _ -> fakeRenderer },
                        )
                    }
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    BuildStudioParticlesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        onUpdateParticlePreview = { currentOverride = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("particles_preset_${ParticlePreset.FIRE.id}")
            .performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Expected OfflineBuildStudioViewport to forward ParticlePreviewOverride to BuildStudioViewportRenderer",
            appliedOverrides.any { it != null && it.localId == primId },
        )

        // Disposing the viewport clears the particle preview override on the renderer.
        showViewport = false
        composeRule.waitForIdle()
        assertNull(
            "Expected disposing OfflineBuildStudioViewport to clear particlePreviewOverride",
            appliedOverrides.lastOrNull(),
        )
    }
}
