package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleEmitter
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedParticleStepCoordinatorTest {
    private val defaultTex = UUID(0x1111L, 0x2222L)
    private val secondTex = UUID(0x3333L, 0x4444L)

    private fun testParams(
        textureId: UUID = defaultTex,
        emissive: Boolean = false,
        burstRate: Float = 0.25f,
        burstPartCount: Int = 2,
        partMaxAge: Float = 5f,
        startColor: FloatArray = floatArrayOf(1f, 0f, 0f, 1f),
        endColor: FloatArray = floatArrayOf(0f, 0f, 1f, 0f),
    ): ParticleParams = ParticleParams(
        partFlags = 0L,
        pattern = ParticleParams.PATTERN_DROP,
        maxAge = 0f,
        startAge = 0f,
        innerAngle = 0f,
        outerAngle = 0f,
        burstRate = burstRate,
        burstRadius = 0f,
        burstSpeedMin = 0f,
        burstSpeedMax = 0f,
        burstPartCount = burstPartCount,
        angularVelocity = Vec3.ZERO,
        partAcceleration = Vec3.ZERO,
        textureId = textureId,
        targetId = UUID(0L, 0L),
        dataFlags = (if (emissive) 0x100L else 0L) or 0x001L,
        partMaxAge = partMaxAge,
        startColor = startColor,
        endColor = endColor,
        startScaleX = 0.5f,
        startScaleY = 0.5f,
        endScaleX = 0.5f,
        endScaleY = 0.5f,
    )

    private fun testPrim(
        localId: Long,
        position: Vec3,
        particles: ParticleParams? = testParams(),
        fullId: UUID = UUID(0L, localId),
        parentId: Long = 0L,
        attachmentPoint: Int = 0,
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        pcode = PCode.PRIM,
        parentId = parentId,
        attachmentPoint = attachmentPoint,
        position = position,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        particles = particles,
    )

    private fun testAvatar(
        localId: Long,
        position: Vec3,
        fullId: UUID = UUID(0xA000L, localId),
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        pcode = PCode.AVATAR,
        position = position,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
    )

    private fun forwardLookingCuller(): FrustumCuller = FrustumCuller.fromCamera(
        pose = CameraPose(
            eye = Vec3(0f, 0f, 0f),
            center = Vec3(0f, 10f, 0f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        ),
        aspect = 1.5f,
        near = 0.1f,
        far = 256f,
    )

    private fun newCoordinator(): SharedParticleStepCoordinator = SharedParticleStepCoordinator { ParticleEmitter(it, seed = 1L) }

    @Test
    fun `excludes HUD attachments while emitting body attachments at resolved attachment transform`() {
        val scene = SceneStore()
        val avatar = testAvatar(localId = 100L, position = Vec3(0f, 5f, 0f))
        val hudAttachment = testPrim(
            localId = 101L,
            position = Vec3.ZERO,
            parentId = 100L,
            attachmentPoint = AttachmentPoint.HUD_TOP,
            particles = testParams(textureId = secondTex),
        )
        val bodyAttachment = testPrim(
            localId = 102L,
            position = Vec3.ZERO,
            parentId = 100L,
            attachmentPoint = 2, // Skull
            particles = testParams(textureId = defaultTex),
        )
        scene.putForTest(avatar)
        scene.putForTest(hudAttachment)
        scene.putForTest(bodyAttachment)

        val resolvedPos = Vec3(3f, 6f, 1.75f)
        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            attachmentWorldTransform = { _, _, _, _, obj ->
                if (obj.localId == bodyAttachment.localId) resolvedPos to Quat.IDENTITY else null
            },
        )

        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(4, result.totalSprites)
        assertTrue(result.batches.contains(defaultTex, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(!result.batches.contains(secondTex, ParticleParams.DEFAULT_BLEND_MODE))
        val sprites = result.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        assertEquals(4, sprites.size)
        for (i in 0 until sprites.size) {
            assertEquals(resolvedPos.x, sprites.x(i), 1e-4f)
            assertEquals(resolvedPos.y, sprites.y(i), 1e-4f)
            assertEquals(resolvedPos.z, sprites.z(i), 1e-4f)
        }
    }

    @Test
    fun `suppresses particles for JellyDolled attachment owners`() {
        val scene = SceneStore()
        val avatar = testAvatar(localId = 200L, position = Vec3(0f, 5f, 0f))
        val bodyAttachment = testPrim(
            localId = 201L,
            position = Vec3.ZERO,
            parentId = 200L,
            attachmentPoint = 2,
        )
        scene.putForTest(avatar)
        scene.putForTest(bodyAttachment)

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            isJellyDolled = { it == avatar.localId },
        )

        assertEquals(0, result.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)
    }

    @Test
    fun `frustum culls emitters beyond 8m except self attachments and isolated objects`() {
        val scene = SceneStore()
        val culler = forwardLookingCuller()
        // Behind camera beyond 8m -> culled
        val behindFar = testPrim(localId = 1L, position = Vec3(0f, -15f, 0f))
        // Behind camera within 8m -> exempt by 8m near guard
        val behindNear = testPrim(localId = 2L, position = Vec3(0f, -5f, 0f))
        // Self avatar behind camera beyond 8m -> self attachment exempt from frustum culling
        val selfAvatar = testAvatar(localId = 3L, position = Vec3(0f, -15f, 0f))
        val selfAttach = testPrim(
            localId = 4L,
            position = Vec3.ZERO,
            parentId = 3L,
            attachmentPoint = 2,
        )
        scene.putForTest(behindFar)
        scene.putForTest(behindNear)
        scene.putForTest(selfAvatar)
        scene.putForTest(selfAttach)

        val coordinator = newCoordinator()
        val normalResult = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = culler,
            ownLocalId = selfAvatar.localId,
        )
        // behindNear + selfAttach emit (4 sprites each); behindFar is frustum-culled.
        assertEquals(2, coordinator.activeEmitterCount)
        assertEquals(8, normalResult.totalSprites)

        // Isolating behindFar bypasses both frustum culling and showParticles=false.
        val isolatedResult = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(showParticles = false, isolatedLocalId = behindFar.localId),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = culler,
            ownLocalId = selfAvatar.localId,
        )
        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(4, isolatedResult.totalSprites)
    }

    @Test
    fun `caps collected sprites at maxParticles across emitters`() {
        val scene = SceneStore()
        scene.putForTest(testPrim(localId = 10L, position = Vec3(0f, 4f, 0f), particles = testParams(burstPartCount = 3)))
        scene.putForTest(testPrim(localId = 11L, position = Vec3(1f, 4f, 0f), particles = testParams(textureId = secondTex, burstPartCount = 3)))

        val coordinator = newCoordinator()
        // Each emitter generates 6 sprites at dt=0.5f (burstRate=0.25f, burstPartCount=3); total would be 12.
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 7,
            particleStepDivisor = 1,
            frustumCuller = null,
        )

        assertEquals(7, result.totalSprites)
        assertEquals(7, result.batches.totalSprites)
        assertEquals(2, coordinator.activeEmitterCount)
    }

    @Test
    fun `steps emitters beyond 16m according to particleStepDivisor`() {
        val scene = SceneStore()
        // localId = 1L at y = 20m (d2 = 400 > 256). With divisor = 3:
        // frame 1: (1 + 1) % 3 = 2 -> skipped
        // frame 2: (2 + 1) % 3 = 0 -> stepped with dt * 3 = 0.75s -> 3 bursts * 2 = 6 sprites
        val farPrim = testPrim(localId = 1L, position = Vec3(0f, 20f, 0f), particles = testParams(burstRate = 0.25f, burstPartCount = 2))
        scene.putForTest(farPrim)

        val coordinator = newCoordinator()
        val frame1 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 3,
            frustumCuller = null,
        )
        assertEquals(0, frame1.totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)

        val frame2 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 3,
            frustumCuller = null,
        )
        assertEquals(6, frame2.totalSprites)
    }

    @Test
    fun `prunes cached emitters when particles are disabled or budget is zero`() {
        val scene = SceneStore()
        scene.putForTest(testPrim(localId = 20L, position = Vec3(0f, 5f, 0f)))

        val coordinator = newCoordinator()
        val active = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(showParticles = true),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(4, active.totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)

        val disabled = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(showParticles = false),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(0, disabled.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)

        // Re-activate, then zero budget must also prune emitters.
        val reactivated = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(showParticles = true),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(4, reactivated.totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)

        val zeroBudget = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(showParticles = true),
            isMouselook = false,
            maxParticles = 0,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(0, zeroBudget.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)
    }

    @Test
    fun `updates cached emitter in place when startColor or endColor changes`() {
        val scene = SceneStore()
        val redParams = testParams(startColor = floatArrayOf(1f, 0f, 0f, 1f))
        scene.putForTest(testPrim(localId = 30L, position = Vec3(0f, 5f, 0f), particles = redParams))

        var factoryCalls = 0
        val coordinator = SharedParticleStepCoordinator {
            factoryCalls++
            ParticleEmitter(it, seed = 1L)
        }
        val first = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        assertEquals(2, first.totalSprites)
        // At dt = 0.25f with partMaxAge = 5f (t = 0.05f), red interpolates from 1f -> 0f to 0.95f.
        assertEquals(0.95f, first.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!.r(0), 1e-4f)

        // Update only startColor contents on the same localId -> reuses cached emitter in place.
        val greenParams = redParams.copy(startColor = floatArrayOf(0f, 1f, 0f, 1f))
        scene.putForTest(testPrim(localId = 30L, position = Vec3(0f, 5f, 0f), particles = greenParams))

        val second = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        // Reused emitter preserves the 2 existing particles (t = 0.10f) and emits 2 new ones (t = 0.05f).
        assertEquals(4, second.totalSprites)
        val sprite = second.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        assertEquals(0f, sprite.r(0), 1e-4f)
        assertEquals(0.90f, sprite.g(0), 1e-4f)
        assertEquals(0f, sprite.r(2), 1e-4f)
        assertEquals(0.95f, sprite.g(2), 1e-4f)

        // Update only endColor contents on the same localId -> still reuses cached emitter in place.
        val endColorParams = greenParams.copy(endColor = floatArrayOf(1f, 0f, 0f, 0f))
        scene.putForTest(testPrim(localId = 30L, position = Vec3(0f, 5f, 0f), particles = endColorParams))

        val third = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        assertEquals(6, third.totalSprites)
        val thirdSprite = third.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        assertEquals(0.15f, thirdSprite.r(0), 1e-4f)
        assertEquals(0.85f, thirdSprite.g(0), 1e-4f)
        assertEquals(0.05f, thirdSprite.r(4), 1e-4f)
        assertEquals(0.95f, thirdSprite.g(4), 1e-4f)
    }

    @Test
    fun `recycled local id does not preserve another object's particles or elapsed age`() {
        val scene = SceneStore()
        val params = testParams(burstRate = 0.25f, burstPartCount = 2, partMaxAge = 5f)
        var factoryCalls = 0
        val coordinator = SharedParticleStepCoordinator {
            factoryCalls++
            ParticleEmitter(it, seed = 1L)
        }

        fun step() = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )

        scene.putForTest(testPrim(localId = 32L, position = Vec3(0f, 5f, 0f), particles = params))
        assertEquals(2, step().totalSprites)
        assertEquals(4, step().totalSprites)
        assertEquals(1, factoryCalls)

        // A different simulator object can occupy the same local ID before the next render frame.
        scene.putForTest(
            testPrim(
                localId = 32L,
                fullId = UUID(1L, 32L),
                position = Vec3(0f, 5f, 0f),
                particles = params.copy(startColor = floatArrayOf(0f, 1f, 0f, 1f)),
            ),
        )
        assertEquals(2, step().totalSprites)
        assertEquals(2, factoryCalls)
    }

    @Test
    fun `reuses cached emitter across startAge updates and respects finite expiry`() {
        val scene = SceneStore()
        val infiniteParams = testParams(burstRate = 0.25f, burstPartCount = 2, partMaxAge = 5f).copy(
            maxAge = 0f,
            startAge = 45f,
        )
        scene.putForTest(testPrim(localId = 31L, position = Vec3(0f, 5f, 0f), particles = infiniteParams))

        var factoryCalls = 0
        val coordinator = SharedParticleStepCoordinator {
            factoryCalls++
            ParticleEmitter(it, seed = 1L)
        }

        // Pre-existing infinite emitter with non-zero startAge emits immediately.
        val step1 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        assertEquals(2, step1.totalSprites)

        // Advancing startAge on object update reuses the emitter and keeps existing particles alive.
        scene.putForTest(
            testPrim(
                localId = 31L,
                position = Vec3(0f, 5f, 0f),
                particles = infiniteParams.copy(startAge = 60f),
            ),
        )
        val step2 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        assertEquals(4, step2.totalSprites)

        // Switching to a finite emitter whose startAge is near maxAge emits only the remaining burst
        // without discarding the 4 already-live sprites, then stops emitting once expired.
        scene.putForTest(
            testPrim(
                localId = 31L,
                position = Vec3(0f, 5f, 0f),
                particles = infiniteParams.copy(maxAge = 2f, startAge = 1.75f),
            ),
        )
        val step3 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        assertEquals(6, step3.totalSprites)

        val step4 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )
        assertEquals(1, factoryCalls)
        assertEquals(6, step4.totalSprites)
    }

    @Test
    fun `filters invisible textures, blacklisted textures, and derendered objects`() {
        val scene = SceneStore()
        val invisiblePrim = testPrim(
            localId = 40L,
            position = Vec3(0f, 5f, 0f),
            particles = testParams(textureId = AvatarTextureSlots.IMG_INVISIBLE),
        )
        val blacklistedTexPrim = testPrim(
            localId = 41L,
            position = Vec3(0f, 5f, 0f),
            particles = testParams(textureId = secondTex),
        )
        val derenderedUuid = UUID(0L, 42L)
        val derenderedPrim = testPrim(
            localId = 42L,
            position = Vec3(0f, 5f, 0f),
            fullId = derenderedUuid,
            particles = testParams(textureId = defaultTex),
        )
        val visiblePrim = testPrim(
            localId = 43L,
            position = Vec3(0f, 5f, 0f),
            particles = testParams(textureId = defaultTex),
        )
        scene.putForTest(invisiblePrim)
        scene.putForTest(blacklistedTexPrim)
        scene.putForTest(derenderedPrim)
        scene.putForTest(visiblePrim)

        val blacklist = AssetBlacklistSnapshot(
            temporaryEntries = listOf(
                AssetBlacklistEntry(secondTex, "BlockedTex", AssetBlacklistType.TEXTURE, "Test", 0L),
                AssetBlacklistEntry(derenderedUuid, "BlockedObj", AssetBlacklistType.OBJECT, "Test", 0L),
            ),
        )

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            assetBlacklist = blacklist,
        )

        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(4, result.totalSprites)

        coordinator.clear()
        assertEquals(0, coordinator.activeEmitterCount)
    }

    @Test
    fun `reuses ParticleBatchSet buffers across frames without discarding inner arrays`() {
        val scene = SceneStore()
        scene.putForTest(testPrim(localId = 50L, position = Vec3(0f, 5f, 0f), particles = testParams(textureId = defaultTex)))
        val coordinator = newCoordinator()
        val reusableBatches = ParticleBatchSet()

        val frame1 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            outBatches = reusableBatches,
        )
        assertEquals(2, frame1.totalSprites)
        val firstBuffer = reusableBatches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!

        val frame2 = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            outBatches = reusableBatches,
        )
        assertEquals(4, frame2.totalSprites)
        assertTrue(
            "Expected reused ParticleSpriteBuffer instance across frames",
            reusableBatches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE) === firstBuffer,
        )
    }

    @Test
    fun `resolves targetId via SceneStore findByFullId and keeps targeted beam unculled when source leaves frustum`() {
        val scene = SceneStore()
        val targetUuid = UUID(0xBEEFL, 1L)
        // Camera looks along +Y from origin (0,0,0).
        // Source is behind the camera at (0, -25, 0) (outside frustum & >8m near guard);
        // Target is in front of the camera at (0, 25, 0) (inside frustum).
        val targetPrim = testPrim(
            localId = 61L,
            fullId = targetUuid,
            position = Vec3(0f, 25f, 0f),
            particles = null,
        )
        val beamParams = testParams(
            textureId = defaultTex,
            burstRate = 0.5f,
            burstPartCount = 1,
            partMaxAge = 1f,
        ).copy(
            targetId = targetUuid,
            dataFlags = ParticleParams.FLAG_TARGET_LINEAR,
        )
        val sourcePrim = testPrim(
            localId = 60L,
            position = Vec3(0f, -25f, 0f),
            particles = beamParams,
        )
        scene.putForTest(targetPrim)
        scene.putForTest(sourcePrim)

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forwardLookingCuller(),
        )

        assertEquals("Targeted emitter must stay active while target is in frustum", 1, coordinator.activeEmitterCount)
        assertEquals(1, result.totalSprites)
        val buf = result.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        // At t = 0.5 / 1.0 = 0.5 along (-25 -> +25), particle lies at midpoint y = 0.
        assertEquals(0f, buf.y(0), 1e-3f)
    }

    @Test
    fun `batches sprites by textureId and blendMode independent of emissive flag`() {
        val scene = SceneStore()
        val addBlend = ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE)
        scene.putForTest(
            testPrim(
                localId = 70L,
                position = Vec3(0f, 5f, 0f),
                particles = testParams(textureId = defaultTex, emissive = false, burstRate = 0.5f, burstPartCount = 1),
            ),
        )
        scene.putForTest(
            testPrim(
                localId = 71L,
                position = Vec3(1f, 5f, 0f),
                particles = testParams(textureId = defaultTex, emissive = true, burstRate = 0.5f, burstPartCount = 1),
            ),
        )
        scene.putForTest(
            testPrim(
                localId = 72L,
                position = Vec3(2f, 5f, 0f),
                particles = testParams(textureId = defaultTex, emissive = false, burstRate = 0.5f, burstPartCount = 1).copy(
                    blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                    blendFuncDest = ParticleParams.BF_ONE,
                ),
            ),
        )

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
        )

        assertEquals(3, result.totalSprites)
        assertEquals("Expected 2 batches: default blend (emissive + non-emissive) and additive blend", 2, result.batches.batchCount)
        assertEquals(2, result.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!.size)
        assertEquals(1, result.batches.find(defaultTex, addBlend)!!.size)
    }

    @Test
    fun `suppresses rigged-head linkset particles on non-head slots in HIDE_HEAD_ONLY mouselook while keeping body attachment particles active`() {
        val scene = SceneStore()
        val selfAv = testAvatar(localId = 100L, position = Vec3(0f, 5f, 0f))
        val otherAv = testAvatar(localId = 200L, position = Vec3(2f, 5f, 0f))
        val headMeshId = UUID(0x7001L, 1L)
        val headRootTex = UUID(0x8001L, 1L)
        val headChildTex = UUID(0x8001L, 2L)
        val handTex = UUID(0x8001L, 3L)
        val otherHeadTex = UUID(0x8001L, 4L)

        // Self rigged mesh head worn on Avatar Center (non-head slot 40) + unrigged child prim emitter.
        val selfHeadRoot = SimObject(
            localId = 101L,
            fullId = UUID(0L, 101L),
            pcode = PCode.PRIM,
            parentId = selfAv.localId,
            attachmentPoint = 40,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            particles = testParams(textureId = headRootTex),
        )
        val selfHeadChild = testPrim(
            localId = 102L,
            position = Vec3.ZERO,
            parentId = selfHeadRoot.localId,
            attachmentPoint = 0,
            particles = testParams(textureId = headChildTex),
        )
        // Self non-head body attachment on Right Hand (slot 6) must keep emitting.
        val selfHand = testPrim(
            localId = 103L,
            position = Vec3.ZERO,
            parentId = selfAv.localId,
            attachmentPoint = 6,
            particles = testParams(textureId = handTex),
        )
        // Other avatar's rigged mesh head on Avatar Center (slot 40) must keep emitting.
        val otherHead = SimObject(
            localId = 201L,
            fullId = UUID(0L, 201L),
            pcode = PCode.PRIM,
            parentId = otherAv.localId,
            attachmentPoint = 40,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            particles = testParams(textureId = otherHeadTex),
        )

        scene.putForTest(selfAv)
        scene.putForTest(otherAv)
        scene.putForTest(selfHeadRoot)
        scene.putForTest(selfHeadChild)
        scene.putForTest(selfHand)
        scene.putForTest(otherHead)

        val filter = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)
        val snapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfAv.localId,
            selfAvatarId = selfAv.fullId,
            isHeadRiggedMesh = { it == headMeshId },
        )

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = filter,
            isMouselook = true,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            ownLocalId = selfAv.localId,
            selfUuid = selfAv.fullId,
            mouselookSelfVisibility = snapshot,
        )

        assertTrue(
            "Self rigged-head root particles must be suppressed in HIDE_HEAD_ONLY mouselook",
            !result.batches.contains(headRootTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertTrue(
            "Self rigged-head unrigged sibling particles must be suppressed in HIDE_HEAD_ONLY mouselook",
            !result.batches.contains(headChildTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertTrue(
            "Self non-head body attachment particles must continue emitting",
            result.batches.contains(handTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertTrue(
            "Other avatar rigged-head particles must continue emitting",
            result.batches.contains(otherHeadTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertEquals(2, coordinator.activeEmitterCount)
    }

    @Test
    fun `emits particles for non-head worn Animesh linksets in HIDE_HEAD_ONLY mouselook while suppressing head-slot Animesh and avatar rigged heads`() {
        val scene = SceneStore()
        val selfAv = testAvatar(localId = 100L, position = Vec3(0f, 5f, 0f))
        val headMeshId = UUID(0x7002L, 1L)
        val avatarHeadTex = UUID(0x8002L, 1L)
        val animeshRootTex = UUID(0x8002L, 2L)
        val animeshChildTex = UUID(0x8002L, 3L)
        val headSlotAnimeshTex = UUID(0x8002L, 4L)

        // Avatar-bound rigged head on Avatar Center (slot 40) -> suppressed.
        val avatarHead = SimObject(
            localId = 101L,
            fullId = UUID(0L, 101L),
            pcode = PCode.PRIM,
            parentId = selfAv.localId,
            attachmentPoint = 40,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            particles = testParams(textureId = avatarHeadTex),
        )
        // Non-head worn Animesh companion on Right Shoulder (slot 9): root carries isAnimesh = true,
        // child prim carries head-weighted mesh (isAnimesh = false). Both must emit.
        val animeshRoot = SimObject(
            localId = 102L,
            fullId = UUID(0L, 102L),
            pcode = PCode.PRIM,
            parentId = selfAv.localId,
            attachmentPoint = 9,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            particles = testParams(textureId = animeshRootTex),
            isAnimesh = true,
        )
        val animeshChild = SimObject(
            localId = 103L,
            fullId = UUID(0L, 103L),
            pcode = PCode.PRIM,
            parentId = animeshRoot.localId,
            attachmentPoint = 0,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.2f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            particles = testParams(textureId = animeshChildTex),
            isAnimesh = false,
        )
        // Head-slot worn Animesh on Skull (slot 2) -> suppressed by AttachmentPoint.isHeadRegion.
        val headSlotAnimesh = SimObject(
            localId = 104L,
            fullId = UUID(0L, 104L),
            pcode = PCode.PRIM,
            parentId = selfAv.localId,
            attachmentPoint = 2,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            particles = testParams(textureId = headSlotAnimeshTex),
            isAnimesh = true,
        )

        scene.putForTest(selfAv)
        scene.putForTest(avatarHead)
        scene.putForTest(animeshRoot)
        scene.putForTest(animeshChild)
        scene.putForTest(headSlotAnimesh)

        val filter = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)
        val snapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfAv.localId,
            selfAvatarId = selfAv.fullId,
            isHeadRiggedMesh = { it == headMeshId },
        )

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = filter,
            isMouselook = true,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            ownLocalId = selfAv.localId,
            selfUuid = selfAv.fullId,
            mouselookSelfVisibility = snapshot,
        )

        assertTrue(
            "Avatar-bound rigged head particles must remain suppressed in HIDE_HEAD_ONLY mouselook",
            !result.batches.contains(avatarHeadTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertTrue(
            "Non-head worn Animesh root particles must emit in HIDE_HEAD_ONLY mouselook",
            result.batches.contains(animeshRootTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertTrue(
            "Non-head worn Animesh child particles must emit in HIDE_HEAD_ONLY mouselook",
            result.batches.contains(animeshChildTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertTrue(
            "Head-slot worn Animesh particles must remain suppressed in HIDE_HEAD_ONLY mouselook",
            !result.batches.contains(headSlotAnimeshTex, ParticleParams.DEFAULT_BLEND_MODE),
        )
        assertEquals(2, coordinator.activeEmitterCount)
    }

    @Test
    fun `skips and prunes emitters matching muted object, linkset root, or owner UUID while preserving unmuted and self-owned emitters`() {
        val scene = SceneStore()
        val selfId = UUID(0x1000L, 0x0001L)
        val mutedObjId = UUID(0x2000L, 0x0001L)
        val mutedRootId = UUID(0x2000L, 0x0002L)
        val mutedOwnerId = UUID(0x2000L, 0x0003L)
        val mutedAvatarId = UUID(0x2000L, 0x0004L)
        val allowedOwnerId = UUID(0x3000L, 0x0001L)

        val texMutedObj = UUID(0x5001L, 0x0001L)
        val texMutedRootChild = UUID(0x5001L, 0x0002L)
        val texMutedOwner = UUID(0x5001L, 0x0003L)
        val texMutedAttached = UUID(0x5001L, 0x0004L)
        val texAllowed = UUID(0x5001L, 0x0005L)
        val texSelfOwned = UUID(0x5001L, 0x0006L)

        // 1. Direct muted object UUID
        val directMuted = testPrim(
            localId = 701L,
            position = Vec3(0f, 5f, 0f),
            fullId = mutedObjId,
            particles = testParams(textureId = texMutedObj),
        )
        // 2. Child prim of muted linkset root
        val mutedRoot = testPrim(
            localId = 702L,
            position = Vec3(1f, 5f, 0f),
            fullId = mutedRootId,
            particles = null,
        )
        val mutedRootChild = testPrim(
            localId = 703L,
            position = Vec3(0f, 0f, 0f),
            parentId = 702L,
            particles = testParams(textureId = texMutedRootChild),
        )
        // 3. Rezzed prim owned by muted owner UUID
        val ownedByMuted = testPrim(
            localId = 704L,
            position = Vec3(2f, 5f, 0f),
            particles = testParams(textureId = texMutedOwner),
        ).copy(ownerId = mutedOwnerId)
        // 4. Attached prim worn by muted avatar (even with null ownerId on the prim)
        val mutedAvatar = testAvatar(localId = 705L, position = Vec3(3f, 5f, 0f), fullId = mutedAvatarId)
        val attachedToMutedAvatar = testPrim(
            localId = 706L,
            position = Vec3.ZERO,
            parentId = 705L,
            attachmentPoint = 2,
            particles = testParams(textureId = texMutedAttached),
        )
        // 5. Unmuted emitter
        val allowedEmitter = testPrim(
            localId = 707L,
            position = Vec3(4f, 5f, 0f),
            particles = testParams(textureId = texAllowed),
        ).copy(ownerId = allowedOwnerId)
        // 6. Self-owned emitter (must never be skipped even if selfId is in mutedParticleIds)
        val selfOwnedEmitter = testPrim(
            localId = 708L,
            position = Vec3(5f, 5f, 0f),
            particles = testParams(textureId = texSelfOwned),
        ).copy(ownerId = selfId)

        scene.putForTest(directMuted)
        scene.putForTest(mutedRoot)
        scene.putForTest(mutedRootChild)
        scene.putForTest(ownedByMuted)
        scene.putForTest(mutedAvatar)
        scene.putForTest(attachedToMutedAvatar)
        scene.putForTest(allowedEmitter)
        scene.putForTest(selfOwnedEmitter)

        val coordinator = newCoordinator()

        // First step with no mutes: all 6 emitters are active and cached.
        val unmutedResult = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 200,
            particleStepDivisor = 1,
            frustumCuller = null,
            selfUuid = selfId,
            mutedParticleIds = emptySet(),
        )
        assertEquals(6, coordinator.activeEmitterCount)
        assertTrue(unmutedResult.totalSprites > 0)

        // Second step with mutedParticleIds including object, root, owner, wearing avatar, and selfId.
        val mutedResult = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 200,
            particleStepDivisor = 1,
            frustumCuller = null,
            selfUuid = selfId,
            mutedParticleIds = setOf(mutedObjId, mutedRootId, mutedOwnerId, mutedAvatarId, selfId),
        )

        assertEquals(2, coordinator.activeEmitterCount)
        assertTrue(!mutedResult.batches.contains(texMutedObj, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(!mutedResult.batches.contains(texMutedRootChild, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(!mutedResult.batches.contains(texMutedOwner, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(!mutedResult.batches.contains(texMutedAttached, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(mutedResult.batches.contains(texAllowed, ParticleParams.DEFAULT_BLEND_MODE))
        assertTrue(mutedResult.batches.contains(texSelfOwned, ParticleParams.DEFAULT_BLEND_MODE))
    }

    @Test
    fun `resolveMutedParticleIds includes only entries blocking MuteFlags PARTICLES`() {
        val fullMuteId = UUID(0x8001L, 0x0001L)
        val particlesOnlyId = UUID(0x8001L, 0x0002L)
        val particlesAllowedId = UUID(0x8001L, 0x0003L)
        val byNameId = UUID(0x8001L, 0x0004L)

        val entries = listOf(
            MuteEntry(id = fullMuteId, name = "Full Block", type = MuteType.AGENT, flags = MuteFlags.DEFAULT),
            MuteEntry(
                id = particlesOnlyId,
                name = "Particles Only",
                type = MuteType.AGENT,
                flags = MuteFlags.ALL and MuteFlags.PARTICLES.inv(),
            ),
            MuteEntry(
                id = particlesAllowedId,
                name = "Particles Allowed",
                type = MuteType.OBJECT,
                flags = MuteFlags.PARTICLES,
            ),
            MuteEntry(id = byNameId, name = "Legacy Name", type = MuteType.BY_NAME, flags = MuteFlags.DEFAULT),
            MuteEntry(id = MuteListCodec.NULL_UUID, name = "Null UUID", type = MuteType.AGENT, flags = MuteFlags.DEFAULT),
        )

        val resolved = SharedParticleStepCoordinator.resolveMutedParticleIds(entries)
        assertEquals(setOf(fullMuteId, particlesOnlyId), resolved)
    }

    @Test
    fun `resolveParticleWind maps finite weather drift and falls back to Vec3 ZERO without allocating`() {
        assertSame(Vec3.ZERO, SharedParticleStepCoordinator.resolveParticleWind(null))
        assertSame(Vec3.ZERO, SharedParticleStepCoordinator.resolveParticleWind(WeatherFrame.CLEAR))
        assertSame(
            Vec3.ZERO,
            SharedParticleStepCoordinator.resolveParticleWind(
                WeatherFrame.CLEAR.copy(windDriftX = Float.NaN, windDriftY = 2.5f),
            ),
        )
        assertSame(
            Vec3.ZERO,
            SharedParticleStepCoordinator.resolveParticleWind(
                WeatherFrame.CLEAR.copy(windDriftX = 1.5f, windDriftY = Float.POSITIVE_INFINITY),
            ),
        )
        assertSame(
            Vec3.ZERO,
            SharedParticleStepCoordinator.resolveParticleWind(
                WeatherFrame.CLEAR.copy(windDriftX = Float.NEGATIVE_INFINITY, windDriftY = 0f),
            ),
        )

        val resolved = SharedParticleStepCoordinator.resolveParticleWind(
            WeatherFrame.CLEAR.copy(windDriftX = 4.25f, windDriftY = -2.5f),
        )
        assertEquals(4.25f, resolved.x, 1e-5f)
        assertEquals(-2.5f, resolved.y, 1e-5f)
        assertEquals(0f, resolved.z, 1e-5f)
    }

    @Test
    fun `applies resolved weather wind to PSYS_PART_WIND_MASK emitters while leaving non-wind emitters unaffected`() {
        val scene = SceneStore()
        val origin = Vec3(0f, 5f, 0f)
        val windParams = testParams(
            textureId = defaultTex,
            burstRate = 0.25f,
            burstPartCount = 1,
            partMaxAge = 5f,
        ).copy(dataFlags = ParticleParams.FLAG_INTERP_COLOR or ParticleParams.FLAG_WIND)
        val calmParams = testParams(
            textureId = secondTex,
            burstRate = 0.25f,
            burstPartCount = 1,
            partMaxAge = 5f,
        ).copy(dataFlags = ParticleParams.FLAG_INTERP_COLOR)
        scene.putForTest(testPrim(localId = 301L, position = origin, particles = windParams))
        scene.putForTest(testPrim(localId = 302L, position = origin, particles = calmParams))

        val weatherWind = SharedParticleStepCoordinator.resolveParticleWind(
            WeatherFrame.CLEAR.copy(windDriftX = 6f, windDriftY = -4f),
        )
        val coordinator = newCoordinator()
        // Step 1 spawns particles at origin; step 2 integrates velocity with active weather wind.
        val first = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            wind = weatherWind,
        )
        assertEquals(2, first.totalSprites)

        val second = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            wind = weatherWind,
        )

        val windSprites = second.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        val calmSprites = second.batches.find(secondTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        // Step 1 (dt=0.25s, windBlend=0.25): vx=1.5, vy=-1.0 -> x=0.375, y=4.75.
        // Step 2 (dt=0.5s, windBlend=0.5): vx=3.75, vy=-2.5 -> x=2.25, y=3.5.
        assertEquals(2.25f, windSprites.x(0), 1e-4f)
        assertEquals(3.5f, windSprites.y(0), 1e-4f)
        assertEquals(0f, windSprites.z(0), 1e-4f)

        // Non-wind particle remains at the emitter origin.
        assertEquals(origin.x, calmSprites.x(0), 1e-4f)
        assertEquals(origin.y, calmSprites.y(0), 1e-4f)
        assertEquals(origin.z, calmSprites.z(0), 1e-4f)
    }

    @Test
    fun `resolves attached Animesh emitter world transform with isAnimesh true even when not yet in drawn`() {
        val scene = SceneStore()
        val avatarPos = Vec3(10f, 20f, 5f)
        val avatar = testAvatar(localId = 400L, position = avatarPos)
        val animeshRoot = SimObject(
            localId = 401L,
            fullId = UUID(0L, 401L),
            pcode = PCode.PRIM,
            parentId = avatar.localId,
            attachmentPoint = 9, // Right Shoulder
            position = Vec3(0.4f, 0.2f, 0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            isAnimesh = true,
        )
        val animeshChildEmitter = SimObject(
            localId = 402L,
            fullId = UUID(0L, 402L),
            pcode = PCode.PRIM,
            parentId = animeshRoot.localId,
            attachmentPoint = 0,
            position = Vec3(2.0f, -1.0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            particles = testParams(textureId = defaultTex, burstRate = 0.25f, burstPartCount = 1),
            isAnimesh = false,
        )
        scene.putForTest(avatar)
        scene.putForTest(animeshRoot)
        scene.putForTest(animeshChildEmitter)

        val poseCoordinator = SharedAvatarPoseCoordinator()
        val expectedAnimeshTransform = poseCoordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avatarPos,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = animeshRoot,
            member = animeshChildEmitter,
            scene = scene,
            isRigged = false,
            isAnimesh = true,
        )!!
        val nonAnimeshTransform = poseCoordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avatarPos,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = animeshRoot,
            member = animeshChildEmitter,
            scene = scene,
            isRigged = false,
            isAnimesh = false,
        )!!
        // Verify that isAnimesh = true produces a distinct world position from isAnimesh = false.
        assertTrue(
            "Expected Animesh attachment root transform to differ from non-Animesh child offset",
            expectedAnimeshTransform.first != nonAnimeshTransform.first,
        )

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = avatarPos.x,
            camY = avatarPos.y - 5f,
            camZ = avatarPos.z,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            attachmentWorldTransform = { ownerAvatar, avPos, avRot, attachRoot, o ->
                poseCoordinator.attachmentWorldTransform(
                    ownerAvatar,
                    avPos,
                    avRot,
                    attachRoot,
                    o,
                    scene,
                    isRigged = false,
                    isAnimesh = scene.animeshRoot(o) != null,
                )?.let { it.first to it.second }
            },
        )

        assertEquals(1, result.totalSprites)
        val sprites = result.batches.find(defaultTex, ParticleParams.DEFAULT_BLEND_MODE)!!
        assertEquals(expectedAnimeshTransform.first.x, sprites.x(0), 1e-4f)
        assertEquals(expectedAnimeshTransform.first.y, sprites.y(0), 1e-4f)
        assertEquals(expectedAnimeshTransform.first.z, sprites.z(0), 1e-4f)
    }

    private fun backwardLookingCuller(): FrustumCuller = FrustumCuller.fromCamera(
        pose = CameraPose(
            eye = Vec3(0f, 0f, 0f),
            center = Vec3(0f, -10f, 0f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        ),
        aspect = 1.5f,
        near = 0.1f,
        far = 256f,
    )

    @Test
    fun `off-screen prim with large cloud spread stays visible beyond 8m`() {
        val culler = forwardLookingCuller()
        val offscreenOrigin = Vec3(0f, -15f, 0f)
        val cases = listOf(
            "burstRadius" to (
                testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 1f).copy(
                    burstRadius = 18f,
                ) to Vec3.ZERO
                ),
            "burstSpeed" to (
                testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 5f).copy(
                    burstSpeedMax = 4f,
                ) to Vec3.ZERO
                ),
            "partAcceleration" to (
                testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 4f).copy(
                    partAcceleration = Vec3(0f, 2.5f, 0f),
                ) to Vec3.ZERO
                ),
            "windDrift" to (
                testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 5f).copy(
                    dataFlags = ParticleParams.FLAG_WIND,
                ) to Vec3(0f, 4f, 0f)
                ),
            "largeSpriteScale" to (
                testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 1f).copy(
                    dataFlags = ParticleParams.FLAG_INTERP_SCALE,
                    endScaleX = 24f,
                    endScaleY = 24f,
                ) to Vec3.ZERO
                ),
        )

        for ((label, pair) in cases) {
            val (params, wind) = pair
            val scene = SceneStore()
            scene.putForTest(testPrim(localId = 500L, position = offscreenOrigin, particles = params))
            val coordinator = newCoordinator()
            val result = coordinator.step(
                dt = 0.25f,
                scene = scene,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                drawDistanceMeters = 128f,
                filter = RenderDebugFilter(),
                isMouselook = false,
                maxParticles = 100,
                particleStepDivisor = 1,
                frustumCuller = culler,
                wind = wind,
            )
            assertEquals("Expected $label cloud to stay unculled", 1, coordinator.activeEmitterCount)
            assertEquals("Expected $label cloud to emit sprites", 1, result.totalSprites)
        }
    }

    @Test
    fun `targeted emitter pads segment sphere with burst and sprite margins`() {
        val scene = SceneStore()
        val targetUuid = UUID(0xCAFEBABEL, 1L)
        // Both source and target are behind the camera (-16m and -14m), so the segment midpoint
        // is at -15m with half-span 1m; burstRadius + sprite half-diagonal extends into the frustum.
        scene.putForTest(
            testPrim(
                localId = 510L,
                fullId = targetUuid,
                position = Vec3(0f, -14f, 0f),
                particles = null,
            ),
        )
        val paddedTargetParams = testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 2f).copy(
            targetId = targetUuid,
            dataFlags = ParticleParams.FLAG_TARGET_POS,
            burstRadius = 14f,
            startScaleX = 4f,
            startScaleY = 4f,
        )
        scene.putForTest(
            testPrim(
                localId = 511L,
                position = Vec3(0f, -16f, 0f),
                particles = paddedTargetParams,
            ),
        )

        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forwardLookingCuller(),
        )
        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(1, result.totalSprites)
    }

    @Test
    fun `followSrc excludes burstRadius from particle cloud radius and targeted cull margin`() {
        val baseParams = testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 1f).copy(
            burstRadius = 18f,
            burstSpeedMin = 0f,
            burstSpeedMax = 0f,
            startScaleX = 2f,
            startScaleY = 2f,
        )
        val followSrcParams = baseParams.copy(dataFlags = ParticleParams.FLAG_FOLLOW_SRC)
        val zeroBurstParams = baseParams.copy(burstRadius = 0f)

        val nonFollowCloudRadius = SharedParticleStepCoordinator.computeParticleCloudRadius(
            params = baseParams,
            wind = Vec3.ZERO,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
        )
        val followCloudRadius = SharedParticleStepCoordinator.computeParticleCloudRadius(
            params = followSrcParams,
            wind = Vec3.ZERO,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
        )
        val zeroBurstCloudRadius = SharedParticleStepCoordinator.computeParticleCloudRadius(
            params = zeroBurstParams,
            wind = Vec3.ZERO,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
        )
        assertEquals(zeroBurstCloudRadius, followCloudRadius, 1e-4f)
        assertTrue(
            "Expected non-FOLLOW_SRC cloud radius ($nonFollowCloudRadius) to exceed FOLLOW_SRC ($followCloudRadius)",
            nonFollowCloudRadius > followCloudRadius + 15f,
        )

        val targetUuid = UUID(0xCAFEBABEL, 2L)
        val targetedBase = baseParams.copy(
            targetId = targetUuid,
            dataFlags = ParticleParams.FLAG_TARGET_POS,
        )
        val targetedFollow = targetedBase.copy(
            dataFlags = ParticleParams.FLAG_TARGET_POS or ParticleParams.FLAG_FOLLOW_SRC,
        )
        val targetedZeroBurst = targetedBase.copy(burstRadius = 0f)

        val nonFollowMargin = SharedParticleStepCoordinator.computeTargetedCullMargin(
            params = targetedBase,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
        )
        val followMargin = SharedParticleStepCoordinator.computeTargetedCullMargin(
            params = targetedFollow,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
        )
        val zeroBurstMargin = SharedParticleStepCoordinator.computeTargetedCullMargin(
            params = targetedZeroBurst,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
        )
        assertEquals(zeroBurstMargin, followMargin, 1e-4f)
        assertTrue(
            "Expected non-FOLLOW_SRC targeted margin ($nonFollowMargin) to exceed FOLLOW_SRC ($followMargin)",
            nonFollowMargin > followMargin + 15f,
        )

        // End-to-end frustum culling: off-screen prim behind camera at -15m with large burstRadius
        // is culled when FOLLOW_SRC is enabled because burstRadius does not expand the cloud.
        val scene = SceneStore()
        scene.putForTest(testPrim(localId = 515L, position = Vec3(0f, -15f, 0f), particles = followSrcParams))
        val coordinator = newCoordinator()
        val result = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forwardLookingCuller(),
        )
        assertEquals(0, coordinator.activeEmitterCount)
        assertEquals(0, result.totalSprites)
    }

    @Test
    fun `culled live emitter retains state on look-back without stepping or reallocating`() {
        val scene = SceneStore()
        scene.putForTest(
            testPrim(
                localId = 520L,
                position = Vec3(0f, 15f, 0f),
                particles = testParams(burstRate = 0.25f, burstPartCount = 2, partMaxAge = 5f),
            ),
        )

        var factoryCalls = 0
        val coordinator = SharedParticleStepCoordinator {
            factoryCalls++
            ParticleEmitter(it, seed = 1L)
        }

        fun stepWith(culler: FrustumCuller) = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = culler,
        )

        val forward = forwardLookingCuller()
        val backward = backwardLookingCuller()

        // Visible for 2 frames -> 4 live particles accumulated.
        assertEquals(2, stepWith(forward).totalSprites)
        assertEquals(4, stepWith(forward).totalSprites)
        assertEquals(1, factoryCalls)
        assertEquals(1, coordinator.activeEmitterCount)

        // Pan away so the emitter is frustum-culled -> retained in cache, but not stepped or packed.
        assertEquals(0, stepWith(backward).totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(0, stepWith(backward).totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(1, factoryCalls)

        // Pan back -> existing emitter is reused with its 4 preserved particles plus 2 newly emitted.
        assertEquals(6, stepWith(forward).totalSprites)
        assertEquals(1, factoryCalls)
        assertEquals(1, coordinator.activeEmitterCount)
    }

    @Test
    fun `live particle extent keeps off-screen emitter visible after parameters shrink`() {
        val scene = SceneStore()
        val origin = Vec3(0f, -15f, 0f)
        val fastParams = testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 5f).copy(
            partAcceleration = Vec3(0f, 40f, 0f),
        )
        scene.putForTest(testPrim(localId = 530L, position = origin, particles = fastParams))

        val coordinator = newCoordinator()
        // Face -Y so the emitter is in view and emits a particle that accelerates far along +Y.
        val backward = backwardLookingCuller()
        val step1 = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = backward,
        )
        assertTrue(step1.totalSprites > 0)
        val step2 = coordinator.step(
            dt = 0.5f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = backward,
        )
        assertTrue(step2.totalSprites > 0)

        // Shrink parameters to zero spread while the already-live particles are >15m from origin.
        val calmParams = testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 5f)
        scene.putForTest(testPrim(localId = 530L, position = origin, particles = calmParams))

        // Look forward (+Y): source prim is behind camera at -15m, but live particle extent keeps it visible.
        val lookForward = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forwardLookingCuller(),
        )
        assertEquals(1, coordinator.activeEmitterCount)
        assertTrue(lookForward.totalSprites > 0)
    }

    @Test
    fun `extreme and non-finite parameters clamp safely without defeating frustum culling`() {
        val malformedParams = testParams(partMaxAge = Float.NaN).copy(
            burstRadius = Float.POSITIVE_INFINITY,
            burstSpeedMin = Float.NEGATIVE_INFINITY,
            burstSpeedMax = Float.NaN,
            partAcceleration = Vec3(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            startScaleX = Float.NaN,
            startScaleY = Float.POSITIVE_INFINITY,
            endScaleX = Float.NEGATIVE_INFINITY,
            endScaleY = Float.NaN,
            dataFlags = ParticleParams.FLAG_WIND or ParticleParams.FLAG_INTERP_SCALE,
        )
        val malformedRadius = SharedParticleStepCoordinator.computeParticleCloudRadius(
            params = malformedParams,
            wind = Vec3(Float.NaN, Float.POSITIVE_INFINITY, 0f),
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
            liveExtent = Float.NaN,
            maxRadius = 64f,
        )
        assertEquals(SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS, malformedRadius, 1e-4f)

        val negativeAgeParams = testParams(partMaxAge = -10f).copy(
            burstSpeedMax = 50f,
            partAcceleration = Vec3(0f, 100f, 0f),
            dataFlags = ParticleParams.FLAG_WIND,
        )
        val negativeAgeRadius = SharedParticleStepCoordinator.computeParticleCloudRadius(
            params = negativeAgeParams,
            wind = Vec3(50f, 0f, 0f),
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
            maxRadius = 64f,
        )
        assertEquals(SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS, negativeAgeRadius, 1e-4f)

        val hugeFiniteParams = testParams(partMaxAge = 1e6f).copy(
            burstRadius = 1e6f,
            burstSpeedMax = 1e6f,
            partAcceleration = Vec3(1e6f, 1e6f, 1e6f),
            startScaleX = 1e6f,
            startScaleY = 1e6f,
            dataFlags = ParticleParams.FLAG_WIND,
        )
        val clampedRadius = SharedParticleStepCoordinator.computeParticleCloudRadius(
            params = hugeFiniteParams,
            wind = Vec3(1e6f, 0f, 0f),
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
            liveExtent = 1e6f,
            maxRadius = 64f,
        )
        assertTrue(clampedRadius.isFinite())
        assertEquals(64f, clampedRadius, 1e-4f)

        val clampedTargetedMargin = SharedParticleStepCoordinator.computeTargetedCullMargin(
            params = hugeFiniteParams,
            baseRadius = SharedParticleStepCoordinator.MIN_FRUSTUM_RADIUS,
            maxRadius = 64f,
        )
        assertTrue(clampedTargetedMargin.isFinite())
        assertEquals(64f, clampedTargetedMargin, 1e-4f)

        // Malformed off-screen emitter behind camera must still be culled and not allocated.
        val scene = SceneStore()
        scene.putForTest(testPrim(localId = 540L, position = Vec3(0f, -15f, 0f), particles = malformedParams))
        var factoryCalls = 0
        val coordinator = SharedParticleStepCoordinator {
            factoryCalls++
            ParticleEmitter(it, seed = 1L)
        }
        val result = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forwardLookingCuller(),
        )
        assertEquals(0, result.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)
        assertEquals(0, factoryCalls)
    }

    @Test
    fun `recycled localId behind camera evicts stale cached emitter`() {
        val scene = SceneStore()
        val params = testParams(burstRate = 0.25f, burstPartCount = 2, partMaxAge = 5f)
        scene.putForTest(
            testPrim(
                localId = 550L,
                fullId = UUID(0L, 550L),
                position = Vec3(0f, 15f, 0f),
                particles = params,
            ),
        )

        var factoryCalls = 0
        val coordinator = SharedParticleStepCoordinator {
            factoryCalls++
            ParticleEmitter(it, seed = 1L)
        }

        val forward = forwardLookingCuller()
        val first = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forward,
        )
        assertEquals(2, first.totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)
        assertEquals(1, factoryCalls)

        // Reuse the same localId for a different object behind the camera -> stale emitter must be evicted.
        scene.putForTest(
            testPrim(
                localId = 550L,
                fullId = UUID(1L, 550L),
                position = Vec3(0f, -15f, 0f),
                particles = params,
            ),
        )
        val second = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = forward,
        )
        assertEquals(0, second.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)
        assertEquals(1, factoryCalls)
    }

    @Test
    fun `previewOverride emits on prim without simulator particles and clears immediately when null`() {
        val scene = SceneStore()
        scene.putForTest(
            testPrim(
                localId = 601L,
                fullId = UUID(0L, 601L),
                position = Vec3(0f, 5f, 0f),
                particles = null,
            ),
        )
        val coordinator = newCoordinator()
        val previewParams = testParams(burstRate = 0.25f, burstPartCount = 4, partMaxAge = 5f)

        val previewed = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            previewOverride = ParticlePreviewOverride(localId = 601L, params = previewParams),
        )
        assertEquals(4, previewed.totalSprites)
        assertEquals(1, coordinator.activeEmitterCount)

        // Clearing previewOverride immediately prunes the transient emitter.
        val cleared = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            previewOverride = null,
        )
        assertEquals(0, cleared.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)
    }

    @Test
    fun `previewOverride replaces existing prim particles and respects zero maxParticles budget`() {
        val scene = SceneStore()
        val originalParams = testParams(burstRate = 0.25f, burstPartCount = 1, partMaxAge = 5f)
        val previewParams = testParams(burstRate = 0.25f, burstPartCount = 5, partMaxAge = 5f)
        scene.putForTest(
            testPrim(
                localId = 602L,
                fullId = UUID(0L, 602L),
                position = Vec3(0f, 5f, 0f),
                particles = originalParams,
            ),
        )
        val coordinator = newCoordinator()

        val overridden = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 100,
            particleStepDivisor = 1,
            frustumCuller = null,
            previewOverride = ParticlePreviewOverride(localId = 602L, params = previewParams),
        )
        assertEquals(5, overridden.totalSprites)

        // Grief Panic Shield (maxParticles == 0) suppresses previewOverride too.
        val shielded = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 0,
            particleStepDivisor = 1,
            frustumCuller = null,
            previewOverride = ParticlePreviewOverride(localId = 602L, params = previewParams),
        )
        assertEquals(0, shielded.totalSprites)
        assertEquals(0, coordinator.activeEmitterCount)
    }
}
