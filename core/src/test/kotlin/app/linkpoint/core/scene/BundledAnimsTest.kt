package app.linkpoint.core.scene

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BundledAnimsTest {

    private class CountingHttp(
        private val responder: (String) -> HttpResponse,
    ) : Http {
        val requestedUrls = CopyOnWriteArrayList<String>()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requestedUrls += url
            return responder(url)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(501, ByteArray(0))
    }

    @Test
    fun `Canonical modern locomotion ids agree with bundled clips and inferred posture`() {
        val walk = UUID.fromString("33339176-7ddc-9397-94a4-bf3403cbc8f5")
        val run = UUID.fromString("85995026-eade-5d78-d364-94a64512cb66")
        val nonLocomotion = UUID.fromString("3147d815-6338-b932-f011-16b56d9ac18b")
        assertEquals("walk.anim", BundledAnims.MANIFEST[walk])
        assertEquals("run.anim", BundledAnims.MANIFEST[run])
        assertEquals(AvatarMotionPose.WALK, AvatarAnimations.classify(listOf(walk), 0f))
        assertEquals(AvatarMotionPose.RUN, AvatarAnimations.classify(listOf(run), 0f))
        assertEquals(AvatarMotionPose.STAND, AvatarAnimations.classify(listOf(nonLocomotion), 0f))
        assertNull(AvatarAnimations.inferPostureState(listOf(nonLocomotion)))
        assertNull(BundledAnims.MANIFEST[nonLocomotion])
        val sit = UUID.fromString("245f3c54-f1c0-bf2e-811f-46d8eeb386e7")
        val groundSit = UUID.fromString("1a2bd58e-87ff-0df8-0b4c-53e047b0bb6e")
        assertEquals(AvatarMotionPose.SIT, AvatarAnimations.classify(listOf(sit), 0f))
        assertEquals(AvatarMotionPose.SIT_GROUND, AvatarAnimations.classify(listOf(groundSit), 0f))
    }

    @Test
    fun `AnimFetcher resolves all bundled built-in UUIDs locally with zero HTTP requests`() = runBlocking {
        val http = CountingHttp { HttpResponse(404, ByteArray(0)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Even with null ViewerAsset capability, every bundled built-in UUID must decode locally.
            val fetcher = AnimFetcher(http, scope, capability = { null })
            assertTrue("Expected bundled animation manifest to be non-empty", BundledAnims.MANIFEST.isNotEmpty())

            for ((uuid, fileName) in BundledAnims.MANIFEST) {
                val deferred = fetcher.request(uuid)
                assertNotNull("Expected non-null Deferred for bundled $fileName ($uuid)", deferred)
                val anim = deferred!!.await().getOrThrow()
                assertEquals("Expected v1 .anim for $fileName", 1, anim.version)
                assertTrue("Expected positive duration for $fileName", anim.duration > 0f)
                assertTrue("Expected non-empty joint tracks for $fileName", anim.joints.isNotEmpty())
                assertSame("peek($uuid) should return cached bundled clip", anim, fetcher.peek(uuid))
                assertNull("failure($uuid) must be null for bundled clip", fetcher.failure(uuid))
            }

            assertTrue(
                "Bundled built-in animations must never issue ViewerAsset HTTP requests, got ${http.requestedUrls}",
                http.requestedUrls.isEmpty(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `BundledAnims resolves all dances and social Library gestures locally`() {
        val requiredDances = listOf(
            UUID.fromString("b68a3d7c-de9e-fc87-eec8-543d787e5b0d"), // ANIM_AGENT_DANCE1
            UUID.fromString("928cae18-e31d-76fd-9cc9-2f55160ff818"), // ANIM_AGENT_DANCE2
            UUID.fromString("30047778-10ea-1af7-6881-4db7a3a5a114"), // ANIM_AGENT_DANCE3
            UUID.fromString("951469f4-c7b2-c818-9dee-ad7eea8c30b7"), // ANIM_AGENT_DANCE4
            UUID.fromString("4bd69a1d-1114-a0b4-625f-84e0a5237155"), // ANIM_AGENT_DANCE5
            UUID.fromString("cd28b69b-9c95-bb78-3f94-8d605ff1bb12"), // ANIM_AGENT_DANCE6
            UUID.fromString("a54d8ee2-28bb-80a9-7f0c-7afbbe24a5d6"), // ANIM_AGENT_DANCE7
            UUID.fromString("b0dc417c-1f11-af36-2e80-7e7489fa7cdc"), // ANIM_AGENT_DANCE8
        )
        for (danceId in requiredDances) {
            assertTrue("Expected dance $danceId in BundledAnims", BundledAnims.contains(danceId))
            val anim = BundledAnims.decode(danceId)
            assertNotNull("Expected decoded dance clip for $danceId", anim)
            assertTrue("Dance $danceId must loop", anim!!.loop)
            assertTrue("Dance $danceId must have positive duration", anim.duration > 0f)
            assertTrue("Dance $danceId must have joint tracks", anim.joints.isNotEmpty())
        }

        val requiredSocialGestures = listOf(
            UUID.fromString("9b29cd61-c45b-5689-ded2-91756b8d76a9"), // ANIM_AGENT_HELLO
            UUID.fromString("9b0c1c4e-8ac7-7969-1494-28c874c4f668"), // ANIM_AGENT_CLAP
            UUID.fromString("82e99230-c906-1403-4d9c-3889dd98daba"), // ANIM_AGENT_BOW
            UUID.fromString("db84829b-462c-ee83-1e27-9bbee66bd624"), // ANIM_AGENT_BLOW_KISS
            UUID.fromString("cd7668a6-7011-d7e2-ead8-fc69eff1a104"), // ANIM_AGENT_SALUTE
            UUID.fromString("b312b10e-65ab-a0a4-8b3c-1326ea8e3ed9"), // ANIM_AGENT_PEACE
            UUID.fromString("15dd911d-be82-2856-26db-27659b142875"), // ANIM_AGENT_YES
            UUID.fromString("5a977ed9-7f72-44e9-4c4c-6e913df8ae74"), // ANIM_AGENT_NO
            UUID.fromString("70ea714f-3a97-d742-1b01-590a8fcd1db5"), // ANIM_AGENT_SHRUG
            UUID.fromString("18b3a4b5-b463-bd48-e4b6-71eaac76c515"), // ANIM_AGENT_BELLY_LAUGH
            UUID.fromString("c4ca6188-9127-4f31-0158-23c4e2f93304"), // ANIM_AGENT_BACKFLIP
        )
        for (gestureId in requiredSocialGestures) {
            assertTrue("Expected gesture $gestureId in BundledAnims", BundledAnims.contains(gestureId))
            val anim = BundledAnims.decode(gestureId)
            assertNotNull("Expected decoded gesture clip for $gestureId", anim)
            assertTrue("Gesture $gestureId must have joint tracks", anim!!.joints.isNotEmpty())
        }
    }

    @Test
    fun `All built-in ANIM_AGENT_EXPRESS emotes synthesize locally and blend Bento facial joints`() = runBlocking {
        val http = CountingHttp { HttpResponse(404, ByteArray(0)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = AnimFetcher(http, scope, capability = { null })
            assertEquals("Expected all 19 canonical ANIM_AGENT_EXPRESS_* emotes", 19, BundledAnims.EMOTE_MANIFEST.size)

            val workspace = AvatarPoseWorkspace()
            for ((emoteId, spec) in BundledAnims.EMOTE_MANIFEST) {
                assertTrue("BundledAnims.contains must be true for ${spec.emoteName} ($emoteId)", BundledAnims.contains(emoteId))
                val deferred = fetcher.request(emoteId)
                assertNotNull("Expected non-null Deferred for emote ${spec.emoteName}", deferred)
                val anim = deferred!!.await().getOrThrow()
                assertEquals(spec.emoteName, anim.emoteName)
                assertTrue("Expected positive duration for ${spec.emoteName}", anim.duration > 0f)
                assertNotNull(
                    "Expected non-null resolvedEmotePose for ${spec.emoteName} ($emoteId)",
                    anim.resolvedEmotePose,
                )
                assertSame("peek($emoteId) must return cached synthesized emote", anim, fetcher.peek(emoteId))
                assertNull("failure($emoteId) must be null for built-in emote", fetcher.failure(emoteId))

                val player = AnimationPlayer()
                player.syncActiveSequenced(listOf(emoteId to 1), nowSec = 0f)
                AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
                val applied = player.evaluateInto(nowSec = 0.5f, workspace = workspace) { fetcher.peek(it) }
                assertTrue("evaluateInto must apply Bento facial pose for ${spec.emoteName}", applied)

                val pose = anim.resolvedEmotePose!!
                val hasFaceRot = pose.rotJointNames.any { name ->
                    name.startsWith("mFace") &&
                        kotlin.math.abs(workspace.localRot[AvatarRig.JOINT_INDEX.getValue(name) * 4 + 3]) < 0.99999f
                }
                val hasFacePos = (0 until workspace.animPosCount).any { i ->
                    AvatarRig.JOINTS[workspace.animPosJointIndices[i]].name.startsWith("mFace")
                }
                assertTrue("Expected Bento mFace* joint change for ${spec.emoteName}", hasFaceRot || hasFacePos)
            }

            assertTrue(
                "Built-in emotes must never issue ViewerAsset HTTP requests, got ${http.requestedUrls}",
                http.requestedUrls.isEmpty(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `AnimFetcher still fetches unknown custom UUIDs from ViewerAsset capability`() = runBlocking {
        val customId = UUID.randomUUID()
        val customAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1.25f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1.25f,
            loop = true,
            easeInDuration = 0.2f,
            easeOutDuration = 0.2f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mTorso",
                    priority = 4,
                    rotations = listOf(KeyframeAnim.RotKey(0f, Quat.IDENTITY)),
                    positions = emptyList(),
                ),
            ),
        )
        val encoded = AnimDecoder.encode(customAnim)
        val http = CountingHttp { HttpResponse(200, encoded) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = AnimFetcher(http, scope, capability = { "https://sim.example/ViewerAsset" })
            val decoded = fetcher.request(customId)!!.await().getOrThrow()
            assertEquals(1.25f, decoded.duration, 1e-4f)
            assertEquals(1, http.requestedUrls.size)
            assertEquals("https://sim.example/ViewerAsset?animation_id=$customId", http.requestedUrls.single())
        } finally {
            scope.cancel()
        }
    }
}
