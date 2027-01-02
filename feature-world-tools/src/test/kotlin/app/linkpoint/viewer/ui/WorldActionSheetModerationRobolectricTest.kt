package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [WorldActionSheet]'s Danger & Moderation
 * section exposes "Block Particle Owner" only for particle-emitting objects with a valid non-self
 * owner, toggles [MuteFlags.PARTICLES] while preserving other mute flags, and resolves wearing
 * avatar ownership for attached emitters.
 */
@RunWith(RobolectricTestRunner::class)
class WorldActionSheetModerationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val session = app.host.session
        session.scene.clear()
        setMuteList(session, emptyList())
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setMuteList(session: ViewerSession, entries: List<MuteEntry>) {
        val muteListField = ViewerSession::class.java.getDeclaredField("_muteList")
        muteListField.isAccessible = true
        (muteListField.get(session) as MutableStateFlow<List<MuteEntry>>).value = entries
    }

    private fun testParticleParams(): ParticleParams = ParticleParams(
        partFlags = 0L,
        pattern = ParticleParams.PATTERN_DROP,
        maxAge = 0f,
        startAge = 0f,
        innerAngle = 0f,
        outerAngle = 0f,
        burstRate = 0.25f,
        burstRadius = 0f,
        burstSpeedMin = 0f,
        burstSpeedMax = 0f,
        burstPartCount = 2,
        angularVelocity = Vec3.ZERO,
        partAcceleration = Vec3.ZERO,
        textureId = UUID(0x1111L, 0x2222L),
        targetId = UUID(0L, 0L),
        dataFlags = 0L,
        partMaxAge = 5f,
        startColor = floatArrayOf(1f, 1f, 1f, 1f),
        endColor = floatArrayOf(1f, 1f, 1f, 0f),
        startScaleX = 0.5f,
        startScaleY = 0.5f,
        endScaleX = 0.5f,
        endScaleY = 0.5f,
    )

    private fun objectHit(obj: SimObject, fullId: UUID): PickHit = PickHit(
        obj = obj,
        distance = 3f,
        worldPoint = Vec3(0f, 3f, 0f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3.ZERO,
        isAvatar = false,
        fullId = fullId,
    )

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        selfId: UUID,
        objectProps: Map<UUID, ObjectPropertiesInfo> = emptyMap(),
        knownNames: Map<UUID, String> = emptyMap(),
        muteEntries: List<MuteEntry> = emptyList(),
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = objectProps

        val namesField = ViewerSession::class.java.getDeclaredField("_knownNames")
        namesField.isAccessible = true
        (namesField.get(session) as MutableStateFlow<Map<UUID, String>>).value = knownNames

        setMuteList(session, muteEntries)

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9002),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    @Test
    fun blockParticleOwnerHiddenForNonParticleObjectAndSelfOwnedEmitter() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val selfId = UUID(0xA101L, 0x0001L)
        val otherOwnerId = UUID(0xA101L, 0x0002L)
        val plainObjId = UUID(0xA101L, 0x0003L)
        configureConnectedSession(host.session, selfId = selfId)

        val plainObj = SimObject(
            localId = 101L,
            fullId = plainObjId,
            ownerId = otherOwnerId,
            particles = null,
        )
        host.session.scene.putForTest(plainObj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = objectHit(plainObj, plainObjId),
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_danger_moderation")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_mute")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_block_particle_owner").assertDoesNotExist()
    }

    @Test
    fun blockParticleOwnerTogglesParticlesOnlyEntryAndShowsConfirmationStatus() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val selfId = UUID(0xA102L, 0x0001L)
        val ownerId = UUID(0xA102L, 0x0002L)
        val emitterId = UUID(0xA102L, 0x0003L)

        configureConnectedSession(
            session = host.session,
            selfId = selfId,
            knownNames = mapOf(ownerId to "ChaosMaker Resident"),
            objectProps = mapOf(
                emitterId to ObjectPropertiesInfo(
                    objectId = emitterId,
                    name = "Sparkle Griefing Emitter",
                    ownerId = ownerId,
                ),
            ),
        )

        val emitterObj = SimObject(
            localId = 201L,
            fullId = emitterId,
            ownerId = ownerId,
            particles = testParticleParams(),
        )
        host.session.scene.putForTest(emitterObj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = objectHit(emitterObj, emitterId),
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_danger_moderation")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val blockChip = composeRule.onNodeWithTag("world_action_block_particle_owner")
        val _ = blockChip
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Block Particle Owner")
            .performClick()
        composeRule.waitForIdle()

        val createdEntry = host.session.muteList.value.firstOrNull { it.id == ownerId }
        assertNotNull("Expected particle owner mute entry to be persisted", createdEntry)
        assertEquals(MuteType.AGENT, createdEntry!!.type)
        assertEquals("ChaosMaker Resident", createdEntry.name)
        assertEquals(PARTICLES_ONLY_MUTE_FLAGS, createdEntry.flags)
        assertTrue(createdEntry.blocksProperty(MuteFlags.PARTICLES))
        assertFalse(createdEntry.blocksProperty(MuteFlags.TEXT_CHAT))

        val _ = composeRule.onNodeWithTag("world_action_status")
            .performScrollTo()
            .assertTextContains("Particles from ChaosMaker Resident will be hidden")

        // Chip switches to Unblock Particle Owner and tapping removes the particles-only entry.
        val _ = composeRule.onNodeWithTag("world_action_block_particle_owner")
            .performScrollTo()
            .assertTextContains("Unblock Particle Owner")
            .performClick()
        composeRule.waitForIdle()

        assertNull(
            "Unblocking particles-only entry should remove the mute entry",
            host.session.muteList.value.firstOrNull { it.id == ownerId },
        )
        val _ = composeRule.onNodeWithTag("world_action_status")
            .performScrollTo()
            .assertTextContains("Particles from ChaosMaker Resident allowed")
    }

    @Test
    fun blockParticleOwnerPreservesExistingMuteFlagsAndResolvesWearingAvatarForAttachedEmitter() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val selfId = UUID(0xA103L, 0x0001L)
        val wearerId = UUID(0xA103L, 0x0002L)
        val attachmentId = UUID(0xA103L, 0x0003L)

        // Resident already has VOICE_CHAT muted (flag bit 0), while PARTICLES is allowed (bit 1).
        val initialFlags = MuteFlags.ALL and MuteFlags.VOICE_CHAT.inv()
        configureConnectedSession(
            session = host.session,
            selfId = selfId,
            knownNames = mapOf(wearerId to "Wearer Resident"),
            muteEntries = listOf(
                MuteEntry(
                    id = wearerId,
                    name = "Wearer Resident",
                    type = MuteType.AGENT,
                    flags = initialFlags,
                ),
            ),
        )

        val wearer = SimObject(localId = 300L, fullId = wearerId, pcode = PCode.AVATAR)
        val attachedEmitter = SimObject(
            localId = 301L,
            fullId = attachmentId,
            parentId = 300L,
            attachmentPoint = 2,
            ownerId = null, // uncached prim ownerId -> must resolve wearerId
            particles = testParticleParams(),
        )
        host.session.scene.putForTest(wearer)
        host.session.scene.putForTest(attachedEmitter)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = objectHit(attachedEmitter, attachmentId),
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_danger_moderation")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Tap Block Particle Owner -> clears PARTICLES bit while preserving VOICE_CHAT mute.
        val _ = composeRule.onNodeWithTag("world_action_block_particle_owner")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val afterBlock = host.session.muteList.value.firstOrNull { it.id == wearerId }
        assertNotNull(afterBlock)
        assertTrue(afterBlock!!.blocksProperty(MuteFlags.PARTICLES))
        assertTrue(afterBlock.blocksProperty(MuteFlags.VOICE_CHAT))
        assertFalse(afterBlock.blocksProperty(MuteFlags.TEXT_CHAT))

        // Tap Unblock Particle Owner -> restores PARTICLES allow-bit without removing the entry.
        val _ = composeRule.onNodeWithTag("world_action_block_particle_owner")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val afterUnblock = host.session.muteList.value.firstOrNull { it.id == wearerId }
        assertNotNull("Entry with remaining VOICE_CHAT mute must be preserved on particle unblock", afterUnblock)
        assertFalse(afterUnblock!!.blocksProperty(MuteFlags.PARTICLES))
        assertTrue(afterUnblock.blocksProperty(MuteFlags.VOICE_CHAT))
        assertEquals(initialFlags, afterUnblock.flags)
    }
}
