package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.refreshEntityTextures
import app.linkpoint.viewer.refreshSelfAvatarTextures
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI and [app.linkpoint.viewer.ViewerHost] tests for per-entity
 * Texture Refresh in [WorldActionSheet] (objects & avatars) and [AvatarHealthSheet] (self avatar).
 */
@RunWith(RobolectricTestRunner::class)
class TextureRefreshUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var registeredEngine: WorldRenderEngine? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        registeredEngine?.let { app.host.activeRenderEngineRegistry.unregister(it) }
        registeredEngine = null
        app.host.session.scene.clear()
        setSessionState(app.host.session, ConnectionState.DISCONNECTED, selfId = null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(
        session: ViewerSession,
        state: ConnectionState,
        selfId: UUID?,
        objectProps: Map<UUID, ObjectPropertiesInfo> = emptyMap(),
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = objectProps
    }

    private fun face(textureId: UUID): FaceAppearance = FaceAppearance(
        textureId = textureId,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    @Suppress("UNCHECKED_CAST")
    private fun registerEvictionRecorderEngine(app: TestLinkpointApp): MutableList<Set<UUID>> {
        val recorded = ArrayList<Set<UUID>>()
        val engine = Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { _, method, args ->
            if (method.name == "evictTextures" && args != null && args.isNotEmpty()) {
                val ids = args[0] as Collection<UUID>
                recorded.add(ids.toSet())
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                else -> null
            }
        } as WorldRenderEngine
        registeredEngine = engine
        app.host.activeRenderEngineRegistry.register(engine)
        return recorded
    }

    @Test
    fun worldActionSheetObjectTextureRefreshEvictsLinksetAndShowsLocalizedConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val rootFullId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val tex1 = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1")
        val tex2 = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa2")

        val rootPrim = SimObject(
            localId = 100L,
            fullId = rootFullId,
            parentId = 0L,
            ownerId = selfId,
            position = Vec3(128f, 128f, 25f),
            textures = TextureEntry(default = face(tex1), faces = mapOf(1 to face(tex2))),
        )
        app.host.session.scene.clear()
        app.host.session.scene.putForTest(rootPrim)
        setSessionState(
            session = app.host.session,
            state = ConnectionState.CONNECTED,
            selfId = selfId,
            objectProps = mapOf(rootFullId to ObjectPropertiesInfo(objectId = rootFullId, name = "Wooden Market Stall", ownerId = selfId)),
        )
        val recorded = registerEvictionRecorderEngine(app)

        val hit = PickHit(
            obj = rootPrim,
            distance = 4.2f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = rootFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        // Expand "More Actions" accordion if Texture Refresh overflowed into it.
        val _ = composeRule.onNodeWithTag("world_action_accordion_more_actions").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_texture_refresh").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(setOf(tex1, tex2)), recorded)
        val _ = composeRule.onNodeWithTag("world_action_status").performScrollTo().assertTextContains("Refreshed 2 textures")
    }

    @Test
    fun worldActionSheetAvatarTextureRefreshEvictsAvatarAndAttachments() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherAvatarId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val avatarTex = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb1")
        val attachmentTex = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2")

        val otherAvatar = SimObject(
            localId = 10L,
            fullId = otherAvatarId,
            pcode = PCode.AVATAR,
            position = Vec3(130f, 128f, 25f),
            textures = TextureEntry(default = face(avatarTex), faces = emptyMap()),
        )
        val wornAttachment = SimObject(
            localId = 11L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 2,
            textures = TextureEntry(default = face(attachmentTex), faces = emptyMap()),
        )
        app.host.session.scene.clear()
        app.host.session.scene.putForTest(otherAvatar)
        app.host.session.scene.putForTest(wornAttachment)
        setSessionState(app.host.session, ConnectionState.CONNECTED, selfId = selfId)
        val recorded = registerEvictionRecorderEngine(app)

        val hit = PickHit(
            obj = otherAvatar,
            distance = 3.0f,
            worldPoint = Vec3(130f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = otherAvatarId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_more_actions").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_texture_refresh").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(setOf(avatarTex, attachmentTex)), recorded)
        val _ = composeRule.onNodeWithTag("world_action_status").performScrollTo().assertTextContains("Refreshed 2 textures")
    }

    @Test
    fun avatarHealthSheetRefreshTexturesEvictsSelfAvatarAndHandlesMissingEngineSafely() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val selfTex = UUID.fromString("cccccccc-cccc-4ccc-8ccc-ccccccccccc1")

        val selfAvatar = SimObject(
            localId = 1L,
            fullId = selfId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            textures = TextureEntry(default = face(selfTex), faces = emptyMap()),
        )
        app.host.session.scene.clear()
        app.host.session.scene.putForTest(selfAvatar)

        // Offline returns 0 safely.
        setSessionState(app.host.session, ConnectionState.DISCONNECTED, selfId = selfId)
        assertEquals(0, app.host.refreshSelfAvatarTextures())

        // Connected without an active render engine returns 0 safely.
        setSessionState(app.host.session, ConnectionState.CONNECTED, selfId = selfId)
        assertEquals(0, app.host.refreshSelfAvatarTextures())

        // With an active render engine, tapping Refresh Textures evicts self textures and updates status.
        val recorded = registerEvictionRecorderEngine(app)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthSheet(
                    host = app.host,
                    onResetSkeleton = {},
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("avatar_health_refresh_textures").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(setOf(selfTex)), recorded)
        val _ = composeRule.onNodeWithTag("avatar_health_status").performScrollTo().assertTextContains("Refreshed 1 texture")
    }
}
