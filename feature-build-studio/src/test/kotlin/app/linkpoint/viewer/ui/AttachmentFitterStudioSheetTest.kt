package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.AttachmentCameraFraming
import app.linkpoint.core.scene.AttachmentLocalTransform
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.data.AttachmentFitPresetStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-port")
class AttachmentFitterStudioSheetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private data class TransformCall(
        val localId: Long,
        val position: Vec3?,
        val rotation: Quat?,
        val scale: Vec3?,
    )

    private class RecordingBuildBackend(
        private val sceneStore: SceneStore = SceneStore(),
        override val canMutate: Boolean = true,
        private val movableIds: Set<Long> = emptySet(),
    ) : BuildMutationBackend by OfflineSceneBuildBackend(
        state = OfflineBuildStudioState(scene = sceneStore),
    ) {
        val transformCalls = mutableListOf<TransformCall>()

        override fun isObjectMovable(obj: SimObject): Boolean = movableIds.isEmpty() || obj.localId in movableIds

        override fun editObjectTransform(
            localId: Long,
            position: Vec3?,
            rotation: Quat?,
            scale: Vec3?,
            onError: (String) -> Unit,
        ): Boolean {
            val _ = transformCalls.add(TransformCall(localId, position, rotation, scale))
            return true
        }
    }

    @Test
    fun nudgePadMirrorCopyUndoResetAndPresetsWorkEndToEnd() {
        val leftId = 1001L
        val rightId = 1002L
        val leftUuid = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val rightUuid = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val itemUuid = UUID.fromString("33333333-3333-4333-8333-333333333333")

        val initialPos = Vec3(0.01f, 0.04f, -0.02f)
        val initialRot = Quat.fromEulerDegrees(10f, -15f, 20f).normalized()
        val initialScale = Vec3(0.03f, 0.02f, 0.05f)

        val leftAttachment = SimObject(
            localId = leftId,
            fullId = leftUuid,
            parentId = 1L,
            attachmentPoint = 13, // Left Ear
            attachItemId = itemUuid,
            position = initialPos,
            rotation = initialRot,
            scale = initialScale,
        )
        val rightAttachment = SimObject(
            localId = rightId,
            fullId = rightUuid,
            parentId = 1L,
            attachmentPoint = 14, // Right Ear
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = initialScale,
        )

        val backend = RecordingBuildBackend()
        val presetFile = File(tempFolder.root, "presets.json")
        val presetStore = AttachmentFitPresetStore(presetFile)
        val key = AttachmentFitPresetStore.attachmentKeyFor(itemUuid, "Moonstone Drop Earring (L)")
        val savedPreset = presetStore.savePreset(
            attachmentKey = key,
            name = "Lobe Default",
            attachmentPoint = 13,
            transform = AttachmentLocalTransform(
                position = Vec3(0.025f, 0.055f, -0.012f),
                rotation = Quat.fromEulerDegrees(5f, 0f, 15f).normalized(),
                scale = Vec3(0.035f, 0.022f, 0.06f),
            ),
            nowMs = 5_000L,
        )

        var lastFraming: AttachmentCameraFraming? = null
        var copiedClipboard: BuildTransformClipboard? = null
        var openedBuildStudioId: Long? = null
        var nowMs = 10_000L

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentFitterStudioSheet(
                    backend = backend,
                    attachment = leftAttachment,
                    attachmentName = "Moonstone Drop Earring (L)",
                    inspectInfo = ObjectInspectInfo(
                        objectId = leftUuid,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                    ),
                    pairedAttachment = rightAttachment,
                    pairedInspectInfo = ObjectInspectInfo(
                        objectId = rightUuid,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                    ),
                    rlvaEngine = RlvaEngine(enabled = true),
                    presetStore = presetStore,
                    avatarPosition = Vec3(128f, 128f, 25f),
                    avatarYawRadians = 0f,
                    poseFrozen = true,
                    onTogglePoseFrozen = {},
                    onApplyCameraFraming = { lastFraming = it },
                    onCopyMirroredTransform = { copiedClipboard = it },
                    onOpenBuildStudio = { openedBuildStudioId = it },
                    onClose = {},
                    nowMsProvider = {
                        nowMs += 200L
                        nowMs
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Auto-framed camera on Head zone for Left Ear.
        assertNotNull(lastFraming)
        assertEquals(leftId, lastFraming?.focusTarget?.localId)

        // Drag the 2D touch nudge pad to move the attachment.
        val _ = composeRule.onNodeWithTag("attachment_fitter_nudge_pad")
            .assertIsDisplayed()
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()

        val moveCalls = backend.transformCalls.filter { it.localId == leftId }
        assertTrue("Expected transform commit after touch-pad drag", moveCalls.isNotEmpty())
        assertTrue(requireNotNull(moveCalls.last().position).x > initialPos.x)

        // Mirror to paired Right Ear updates rightId with mirrored Y.
        val _ = composeRule.onNodeWithTag("attachment_fitter_mirror_paired")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val mirrorCall = backend.transformCalls.lastOrNull { it.localId == rightId }
        assertNotNull("Expected Mirror to Paired Item commit on Right Ear", mirrorCall)
        assertEquals(-requireNotNull(moveCalls.last().position).y, requireNotNull(mirrorCall?.position).y, 1e-5f)

        // Copy Mirrored Transform populates clipboard.
        val _ = composeRule.onNodeWithTag("attachment_fitter_copy_mirrored").performClick()
        composeRule.waitForIdle()
        assertNotNull(copiedClipboard?.position)

        // Undo & Reset buttons are enabled after edits.
        val _ = composeRule.onNodeWithTag("attachment_fitter_undo").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("attachment_fitter_redo").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("attachment_fitter_reset").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(initialPos, backend.transformCalls.last { it.localId == leftId }.position)

        // Apply saved preset chip restores exact stored transform.
        val _ = composeRule.onNodeWithTag("attachment_fitter_preset_${savedPreset.id}")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        val afterPreset = backend.transformCalls.last { it.localId == leftId }
        assertEquals(0.025f, requireNotNull(afterPreset.position).x, 1e-5f)
        assertEquals(0.055f, requireNotNull(afterPreset.position).y, 1e-5f)

        // Save new preset via "+ Save Fit" chip and verify persistence across a fresh store instance.
        val _ = composeRule.onNodeWithTag("attachment_fitter_save_preset")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("attachment_fitter_preset_name_input").performTextClearance()
        composeRule.onNodeWithTag("attachment_fitter_preset_name_input").performTextInput("High Piercing")
        val _ = composeRule.onNodeWithTag("attachment_fitter_preset_save_confirm").performClick()
        composeRule.waitForIdle()
        val reloaded = AttachmentFitPresetStore(presetFile).presetsFor(key)
        assertTrue(reloaded.any { it.name == "High Piercing" })

        // Build Studio fallback button invokes onOpenBuildStudio.
        val _ = composeRule.onNodeWithTag("attachment_fitter_open_build_studio").performClick()
        composeRule.waitForIdle()
        assertEquals(leftId, openedBuildStudioId)
    }

    @Test
    fun rlvaLockedOrMissingPairedItemDisablesForbiddenControlsWithInlineReasons() {
        val leftUuid = UUID.fromString("44444444-4444-4444-8444-444444444441")
        val controllerId = UUID.fromString("44444444-4444-4444-8444-444444444449")
        val rlva = RlvaEngine(enabled = true)
        val _ = rlva.processCommand(controllerId, "Collar", "@remattach:left ear=n")

        val leftAttachment = SimObject(
            localId = 2001L,
            fullId = leftUuid,
            parentId = 1L,
            attachmentPoint = 13, // Left Ear
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentFitterStudioSheet(
                    backend = RecordingBuildBackend(),
                    attachment = leftAttachment,
                    attachmentName = "Locked Earring",
                    inspectInfo = ObjectInspectInfo(
                        objectId = leftUuid,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                    ),
                    pairedAttachment = null,
                    pairedInspectInfo = null,
                    rlvaEngine = rlva,
                    presetStore = null,
                    avatarPosition = Vec3.ZERO,
                    avatarYawRadians = 0f,
                    poseFrozen = false,
                    onTogglePoseFrozen = {},
                    onApplyCameraFraming = {},
                    onCopyMirroredTransform = {},
                    onOpenBuildStudio = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("attachment_fitter_lock_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("attachment_fitter_mirror_paired").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("attachment_fitter_paired_hint").assertIsDisplayed()
    }

    @Test
    fun hudAttachmentUses2dHudModeAndSkips3dCameraFraming() {
        val hudAttachment = SimObject(
            localId = 3001L,
            fullId = UUID.fromString("55555555-5555-4555-8555-555555555551"),
            parentId = 1L,
            attachmentPoint = 32, // HUD Top Right
        )
        var framingCalled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentFitterStudioSheet(
                    backend = RecordingBuildBackend(),
                    attachment = hudAttachment,
                    attachmentName = "Dance HUD",
                    inspectInfo = null,
                    pairedAttachment = null,
                    pairedInspectInfo = null,
                    rlvaEngine = null,
                    presetStore = null,
                    avatarPosition = Vec3.ZERO,
                    avatarYawRadians = 0f,
                    poseFrozen = false,
                    onTogglePoseFrozen = {},
                    onApplyCameraFraming = { framingCalled = true },
                    onCopyMirroredTransform = {},
                    onOpenBuildStudio = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(false, framingCalled)
        val _ = composeRule.onNodeWithTag("attachment_fitter_mode_subtitle")
            .assertIsDisplayed()
            .assertTextEquals("2D HUD Mode")
        composeRule.onNodeWithTag("attachment_fitter_z_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("attachment_fitter_cam_front").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun renderAttachmentFitterStudioSheetScreenshot() {
        val leftUuid = UUID.fromString("66666666-6666-4666-8666-666666666661")
        val rightUuid = UUID.fromString("66666666-6666-4666-8666-666666666662")
        val itemUuid = UUID.fromString("66666666-6666-4666-8666-666666666663")
        val presetStore = AttachmentFitPresetStore(File(tempFolder.root, "shot_presets.json"))
        val key = AttachmentFitPresetStore.attachmentKeyFor(itemUuid, "Moonstone Drop Earring (L)")
        val _ = presetStore.savePreset(
            attachmentKey = key,
            name = "Lobe Default",
            attachmentPoint = 13,
            transform = AttachmentLocalTransform(Vec3(0.015f, -0.005f, 0f), Quat.IDENTITY, Vec3(0.04f, 0.04f, 0.04f)),
            nowMs = 1_000L,
        )
        val _ = presetStore.savePreset(
            attachmentKey = key,
            name = "High Piercing",
            attachmentPoint = 13,
            transform = AttachmentLocalTransform(Vec3(0.012f, -0.002f, 0.01f), Quat.IDENTITY, Vec3(0.04f, 0.04f, 0.04f)),
            nowMs = 2_000L,
        )

        val leftAttachment = SimObject(
            localId = 4001L,
            fullId = leftUuid,
            parentId = 1L,
            attachmentPoint = 13,
            attachItemId = itemUuid,
            position = Vec3(0.015f, -0.005f, 0f),
        )
        val rightAttachment = SimObject(
            localId = 4002L,
            fullId = rightUuid,
            parentId = 1L,
            attachmentPoint = 14,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(412.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    AttachmentFitterStudioSheet(
                        backend = RecordingBuildBackend(),
                        attachment = leftAttachment,
                        attachmentName = "Moonstone Drop Earring (L)",
                        inspectInfo = ObjectInspectInfo(
                            objectId = leftUuid,
                            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                        ),
                        pairedAttachment = rightAttachment,
                        pairedInspectInfo = ObjectInspectInfo(
                            objectId = rightUuid,
                            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                        ),
                        rlvaEngine = RlvaEngine(enabled = true),
                        presetStore = presetStore,
                        avatarPosition = Vec3(128f, 128f, 25f),
                        avatarYawRadians = 0f,
                        poseFrozen = true,
                        onTogglePoseFrozen = {},
                        onApplyCameraFraming = {},
                        onCopyMirroredTransform = {},
                        onOpenBuildStudio = {},
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("attachment_fitter_studio_sheet").fetchSemanticsNode().boundsInRoot
        val rootView = composeRule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content)
        val width = rootView.width.coerceAtLeast(1)
        val height = rootView.height.coerceAtLeast(1)
        val fullBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val cropHeight = sheetBounds.height.toInt().coerceIn(1, height)
        val bitmap = Bitmap.createBitmap(fullBitmap, 0, 0, width, cropHeight)
        val outFile = File("/tmp/attachment_fitter_studio.png")
        FileOutputStream(outFile).use { stream ->
            val _ = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        assertTrue(outFile.isFile && outFile.length() > 0L)
    }
}
