package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MediaNavigateResult
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.media.HudSharedMediaSurface
import app.linkpoint.viewer.media.HudSharedMediaWebViewProducer
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Regression tests for scoped reactive media streaming, worn HUD ownership resolution before
 * ObjectProperties arrives, live ObjectMedia updates, stream-driven dismissal, and decoupling
 * sheet dismissal / face-tab switching from [ViewerSession.stopObjectMedia].
 */
@RunWith(RobolectricTestRunner::class)
class SharedMediaSheetReactiveAndDismissalComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeOffscreenSurface(
        initialWidth: Int,
        initialHeight: Int,
    ) : HudSharedMediaSurface {
        override var width: Int = initialWidth
            private set
        override var height: Int = initialHeight
            private set
        override var loadedUrl: String? = null
            private set
        override var isDestroyed: Boolean = false
            private set

        var isMuted: Boolean = true
            private set
        var captureCount: Int = 0
            private set

        override fun resize(width: Int, height: Int) {
            this.width = width
            this.height = height
        }

        override fun loadUrl(url: String) {
            loadedUrl = url
        }

        override fun ensureMuted() {
            isMuted = true
        }

        override fun captureRgba(backgroundColorArgb: Int): ByteArray? {
            if (isDestroyed) return null
            captureCount++
            return ByteArray(width * height * 4) { 0x3C }
        }

        override fun destroy() {
            isDestroyed = true
        }
    }

    private fun setAgentId(session: ViewerSession, id: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, id)
    }

    @Suppress("UNCHECKED_CAST")
    private fun emitObjectProperties(session: ViewerSession, props: Map<UUID, ObjectPropertiesInfo>) {
        val flowField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        flowField.isAccessible = true
        val flow = flowField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
        flow.value = props
    }

    private fun buildHit(
        obj: SimObject,
        faceIndex: Int = 0,
    ): PickHit = PickHit(
        obj = obj,
        distance = 2.0f,
        worldPoint = Vec3(128f, 128f, 25f),
        localPoint = Vec3.ZERO,
        faceIndex = faceIndex,
        uv = Vec3(0.5f, 0.5f, 0f),
        isAvatar = false,
        fullId = obj.fullId,
    )

    @Test
    fun wornHudOwnerOnlyMediaShowsControlsAndAllowsNavigationBeforeObjectPropertiesArrives() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID(0xAAAA_0001L, 0xBBBB_0001L)
        val targetId = UUID(0x1111_0001L, 0x2222_0001L)
        setAgentId(session, selfId)
        emitObjectProperties(session, emptyMap())

        val ownerOnlyEntry = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_OWNER,
            permsInteract = ObjectMediaPlayback.PERM_OWNER,
            autoPlay = true,
        )
        val hudObj = SimObject(
            localId = 4101L,
            fullId = targetId,
            ownerId = null,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            mediaEntries = listOf(ownerOnlyEntry),
            mediaTextureIds = listOf(UUID.randomUUID()),
        )
        session.scene.putForTest(hudObj)
        session.focusObjectMedia(targetId, 0)
        session.playObjectMedia(targetId, 0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SharedMediaSheet(
                    host = app.host,
                    hit = buildHit(hudObj, faceIndex = 0),
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = {},
                    isHud = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("shared_media_url_input").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_home").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_play_pause").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("shared_media_stop").assertIsEnabled()

        composeRule.onNodeWithTag("shared_media_url_input").performTextReplacement("https://example.com/hud-ok")
        composeRule.onNodeWithTag("shared_media_url_input").performImeAction()
        composeRule.waitForIdle()

        assertEquals("https://example.com/hud-ok", session.mediaImplFor(targetId, 0)?.currentUrl)
        composeRule.onNodeWithTag("shared_media_status_banner").assertDoesNotExist()
    }

    @Test
    fun deliveringDifferentOwnerObjectPropertiesRevokesHudOwnerControlsAndEnforcesBounceBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID(0xAAAA_0002L, 0xBBBB_0002L)
        val otherOwnerId = UUID(0xCCCC_0002L, 0xDDDD_0002L)
        val targetId = UUID(0x1111_0002L, 0x2222_0002L)
        setAgentId(session, selfId)
        emitObjectProperties(session, emptyMap())

        val ownerOnlyEntry = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_OWNER,
            permsInteract = ObjectMediaPlayback.PERM_OWNER,
            autoPlay = true,
        )
        val hudObj = SimObject(
            localId = 4102L,
            fullId = targetId,
            ownerId = null,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            mediaEntries = listOf(ownerOnlyEntry),
            mediaTextureIds = listOf(UUID.randomUUID()),
        )
        session.scene.putForTest(hudObj)
        session.focusObjectMedia(targetId, 0)
        session.playObjectMedia(targetId, 0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SharedMediaSheet(
                    host = app.host,
                    hit = buildHit(hudObj, faceIndex = 0),
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = {},
                    isHud = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("shared_media_url_input").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_play_pause").assertIsEnabled()

        emitObjectProperties(
            session,
            mapOf(
                targetId to ObjectPropertiesInfo(
                    objectId = targetId,
                    ownerId = otherOwnerId,
                    name = "Someone Else's HUD",
                ),
            ),
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shared_media_url_input").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shared_media_url_readonly").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_play_pause").assertIsNotEnabled()

        val (isOwnerAfter, isGroupAfter) = session.mediaActorRelationFor(hudObj, targetId, assumeWornHudOwner = true)
        assertFalse(isOwnerAfter)
        val navResult = session.onMediaLocationChanged(
            objectId = targetId,
            faceIndex = 0,
            newUrl = "https://example.com/denied",
            isOwner = isOwnerAfter,
            isGroupMember = isGroupAfter,
        )
        assertTrue(navResult is MediaNavigateResult.BounceBack)
    }

    @Test
    fun liveApplyObjectMediaUpdatesUrlPermissionsAndFaceChipsWithoutReopening() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val targetId = UUID(0x1111_0003L, 0x2222_0003L)
        emitObjectProperties(session, emptyMap())

        val initialEntry = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_MINI,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            permsInteract = ObjectMediaPlayback.PERM_ALL,
        )
        val obj = SimObject(
            localId = 4103L,
            fullId = targetId,
            mediaEntries = listOf(initialEntry),
            mediaTextureIds = listOf(UUID.randomUUID()),
            mediaVersion = "x-mv:0000000001/00000000-0000-0000-0000-000000000000",
        )
        session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SharedMediaSheet(
                    host = app.host,
                    hit = buildHit(obj, faceIndex = 0),
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("shared_media_url_readonly").assertExists()
        composeRule.onNodeWithTag("shared_media_face_row").assertDoesNotExist()

        val updatedFace0 = MediaEntry(
            homeUrl = "https://example.com/updated-face-0",
            currentUrl = "https://example.com/updated-face-0",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            permsInteract = ObjectMediaPlayback.PERM_ALL,
        )
        val addedFace1 = MediaEntry(
            homeUrl = "https://example.com/face-1",
            currentUrl = "https://example.com/face-1",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            permsInteract = ObjectMediaPlayback.PERM_ALL,
        )
        session.scene.applyObjectMedia(
            fullId = targetId,
            entries = listOf(updatedFace0, addedFace1),
            version = "x-mv:0000000002/00000000-0000-0000-0000-000000000000",
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shared_media_url_input").assertExists()
        val _ = composeRule.onNodeWithText("https://example.com/updated-face-0").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_face_row").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_face_0").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_face_1").assertExists()
    }

    @Test
    fun removingTargetObjectFromSceneStopsPlaybackAndCallsOnDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val targetId = UUID(0x1111_0004L, 0x2222_0004L)
        emitObjectProperties(session, emptyMap())

        val entry = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            autoPlay = true,
        )
        val obj = SimObject(
            localId = 4104L,
            fullId = targetId,
            mediaEntries = listOf(entry),
            mediaTextureIds = listOf(UUID.randomUUID()),
        )
        session.scene.putForTest(obj)
        session.focusObjectMedia(targetId, 0)
        session.playObjectMedia(targetId, 0)

        var dismissed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SharedMediaSheet(
                    host = app.host,
                    hit = buildHit(obj, faceIndex = 0),
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)

        val _ = session.scene.removeObjectLocal(4104L)
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertEquals(MediaPlaybackState.STOPPED, session.mediaImplFor(targetId, 0)?.state)
    }

    @Test
    fun dismissingSheetAndSwitchingFaceTabsPreservePlayingStateAndProducerSlotWhileExplicitStopEvicts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val targetId = UUID(0x1111_0005L, 0x2222_0005L)
        emitObjectProperties(session, emptyMap())

        val face0 = MediaEntry(
            homeUrl = "https://example.com/hud-face-0",
            currentUrl = "https://example.com/hud-face-0",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            autoPlay = true,
            widthPx = 256,
            heightPx = 256,
        )
        val face1 = MediaEntry(
            homeUrl = "https://example.com/hud-face-1",
            currentUrl = "https://example.com/hud-face-1",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            autoPlay = true,
            widthPx = 256,
            heightPx = 256,
        )
        val obj = SimObject(
            localId = 4105L,
            fullId = targetId,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            mediaEntries = listOf(face0, face1),
            mediaTextureIds = listOf(UUID.randomUUID(), UUID.randomUUID()),
        )
        session.scene.putForTest(obj)
        session.focusObjectMedia(targetId, 1)
        session.playObjectMedia(targetId, 1)
        session.focusObjectMedia(targetId, 0)
        session.playObjectMedia(targetId, 0)

        var nowMs = 1_000L
        val createdSurfaces = mutableListOf<FakeOffscreenSurface>()
        val producer = HudSharedMediaWebViewProducer(
            session = session,
            surfaceFactory = { w, h, _ -> FakeOffscreenSurface(w, h).also(createdSurfaces::add) },
            clockMs = { nowMs },
            deviceTierProvider = { DeviceTier.HIGH_END },
            mediaEnabledProvider = { true },
            captureIntervalMs = 0L,
            lowPriorityCaptureIntervalMs = 0L,
            referencePositionProvider = { Vec3(128f, 128f, 25f) },
        )

        val initialSubmitted = producer.pollAndProduce()
        assertTrue(initialSubmitted >= 1)
        assertEquals(2, createdSurfaces.size)
        val face0Surface = createdSurfaces.first { it.loadedUrl == "https://example.com/hud-face-0" }
        assertFalse(face0Surface.isDestroyed)
        assertTrue(face0Surface.isMuted)

        var showSheet by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    SharedMediaSheet(
                        host = app.host,
                        hit = buildHit(obj, faceIndex = 0),
                        initialFaceIndex = 0,
                        onFocusCamera = {},
                        onDismiss = {
                            showSheet = false
                            session.clearObjectMediaFocus()
                        },
                        isHud = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Switching face tabs must leave face 0 active (not STOPPED).
        val _ = composeRule.onNodeWithTag("shared_media_face_1").performClick()
        composeRule.waitForIdle()
        assertEquals(MediaPlaybackState.PLAYING, session.mediaImplFor(targetId, 0)?.state)

        // Dismissing the sheet must leave both faces PLAYING and keep producer submitting muted frames.
        val _ = composeRule.onNodeWithTag("shared_media_close").performClick()
        composeRule.waitForIdle()
        assertFalse(showSheet)
        assertEquals(MediaPlaybackState.PLAYING, session.mediaImplFor(targetId, 0)?.state)
        assertEquals(MediaPlaybackState.PLAYING, session.mediaImplFor(targetId, 1)?.state)

        val capturesBeforeDismissTick = face0Surface.captureCount
        nowMs += 500L
        val afterDismissSubmitted = producer.pollAndProduce()
        assertTrue(afterDismissSubmitted >= 1)
        assertFalse(face0Surface.isDestroyed)
        assertTrue(face0Surface.captureCount > capturesBeforeDismissTick)
        assertTrue(face0Surface.isMuted)

        // Re-open sheet on face 0 and explicitly tap Stop -> transitions face 0 to STOPPED and evicts slot.
        showSheet = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shared_media_stop").performClick()
        composeRule.waitForIdle()
        assertEquals(MediaPlaybackState.STOPPED, session.mediaImplFor(targetId, 0)?.state)

        nowMs += 500L
        val _ = producer.pollAndProduce()
        assertTrue(face0Surface.isDestroyed)
        producer.dispose()
    }

    @Test
    fun switchingFaceChipsReEvaluatesPermsInteractImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val targetId = UUID(0x1111_0006L, 0x2222_0006L)
        emitObjectProperties(session, emptyMap())

        val interactiveFace = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            permsInteract = ObjectMediaPlayback.PERM_ALL,
        )
        val displayOnlyFace = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            permsInteract = 0,
        )
        val obj = SimObject(
            localId = 4106L,
            fullId = targetId,
            mediaEntries = listOf(interactiveFace, displayOnlyFace),
            mediaTextureIds = listOf(UUID.randomUUID(), UUID.randomUUID()),
        )
        session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SharedMediaSheet(
                    host = app.host,
                    hit = buildHit(obj, faceIndex = 0),
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Face 0 allows interaction -> editable URL bar and navigation buttons visible.
        val _ = composeRule.onNodeWithTag("shared_media_url_input").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_home").assertExists()

        // Switching to display-only face 1 immediately revokes URL editing and navigation controls.
        val _ = composeRule.onNodeWithTag("shared_media_face_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shared_media_url_input").assertDoesNotExist()
        composeRule.onNodeWithTag("shared_media_home").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shared_media_url_readonly").assertExists()

        // Switching back to interactive face 0 restores navigation controls.
        val _ = composeRule.onNodeWithTag("shared_media_face_0").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shared_media_url_input").assertExists()
        val _ = composeRule.onNodeWithTag("shared_media_home").assertExists()
    }
}
