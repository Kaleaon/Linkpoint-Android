package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.viewer.world.gles.GlesHudDrawOps
import app.linkpoint.viewer.world.gles.GlesHudDrawPlanner
import app.linkpoint.viewer.world.gles.GlesHudFaceCandidate
import app.linkpoint.viewer.world.gles.GlesTexture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GlesHudPassTest {
    private val identityMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun faceApp(textureId: UUID, alpha: Float = 1f): FaceAppearance = FaceAppearance(
        textureId = textureId,
        color = floatArrayOf(1f, 1f, 1f, alpha),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    @Test
    fun invisibleAndTransparentSentinelTexturesAreSkippedInPreloadAndDrawWithoutBindingWhiteTexture() {
        val visibleTexId = UUID.randomUUID()
        val resolvedIds = ArrayList<UUID>()

        val invisibleApp = faceApp(AvatarTextureSlots.IMG_INVISIBLE)
        val transparentApp = faceApp(AvatarTextureSlots.IMG_TRANSPARENT)
        val visibleApp = faceApp(visibleTexId)

        assertNull(GlesHudDrawPlanner.preloadTextureId(invisibleApp))
        assertNull(GlesHudDrawPlanner.preloadTextureId(transparentApp))
        assertEquals(visibleTexId, GlesHudDrawPlanner.preloadTextureId(visibleApp))

        val whiteTextureId = 999
        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "invisible-click-catcher", invisibleApp),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "transparent-click-catcher", transparentApp),
                GlesHudFaceCandidate(0, -0.01f, identityMatrix, "visible-button", visibleApp),
            ),
            whiteTextureId = whiteTextureId,
            resolveTexture = { id ->
                resolvedIds += id
                if (id == visibleTexId) GlesTexture(glId = 42, hasAlpha = false, width = 64, height = 64) else null
            },
        )

        assertEquals(listOf(visibleTexId), resolvedIds)
        assertEquals(listOf("visible-button"), plan.opaque.map { it.mesh })
        assertTrue(plan.blended.isEmpty())
        assertFalse(plan.opaque.any { it.glTextureId == whiteTextureId })
    }

    @Test
    fun opaqueFacesDrawBeforeBlendedFacesWithDepthMaskDisabledAndStateRestored() {
        val opaqueTexId = UUID.randomUUID()
        val alphaTexId = UUID.randomUUID()
        val whiteTextureId = 77

        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                // Blended face in front layer (submitted first to verify opaque still runs first)
                GlesHudFaceCandidate(
                    orderIndex = 1,
                    viewZ = 0.02f,
                    modelMatrix = identityMatrix,
                    mesh = "front-alpha-overlay",
                    appearance = faceApp(alphaTexId),
                ),
                // Semi-transparent color face in back layer
                GlesHudFaceCandidate(
                    orderIndex = 0,
                    viewZ = 0.0f,
                    modelMatrix = identityMatrix,
                    mesh = "back-translucent-panel",
                    appearance = faceApp(opaqueTexId, alpha = 0.5f),
                ),
                // Opaque face in back layer
                GlesHudFaceCandidate(
                    orderIndex = 0,
                    viewZ = -0.01f,
                    modelMatrix = identityMatrix,
                    mesh = "back-opaque-panel",
                    appearance = faceApp(opaqueTexId),
                ),
            ),
            whiteTextureId = whiteTextureId,
            resolveTexture = { id ->
                when (id) {
                    opaqueTexId -> GlesTexture(glId = 10, hasAlpha = false, width = 64, height = 64)
                    alphaTexId -> GlesTexture(glId = 20, hasAlpha = true, width = 64, height = 64)
                    else -> null
                }
            },
        )

        assertEquals(listOf("back-opaque-panel"), plan.opaque.map { it.mesh })
        assertEquals(listOf("back-translucent-panel", "front-alpha-overlay"), plan.blended.map { it.mesh })

        val events = ArrayList<String>()
        var depthMask = true
        var blendEnabled = false
        val ops = object : GlesHudDrawOps {
            override fun clearDepthBuffer() {
                events += "clearDepth"
            }
            override fun enableDepthTest() {
                events += "enableDepthTest"
            }
            override fun disableCullFace() {
                events += "disableCullFace"
            }
            override fun depthMask(flag: Boolean) {
                depthMask = flag
                events += "depthMask($flag)"
            }
            override fun enableBlend() {
                blendEnabled = true
                events += "enableBlend"
            }
            override fun disableBlend() {
                blendEnabled = false
                events += "disableBlend"
            }
            override fun blendFuncSrcAlphaOneMinusSrcAlpha() {
                events += "blendFunc"
            }
            override fun bindTexture2d(glTextureId: Int) {
                events += "bindTex($glTextureId)"
            }
        }

        GlesHudDrawPlanner.execute(
            plan = plan,
            ops = ops,
            onPrepareProgram = { events += "prepareProgram" },
            onDrawCommand = { cmd ->
                ops.bindTexture2d(cmd.glTextureId)
                events += "draw(${cmd.mesh},depthMask=$depthMask,blend=$blendEnabled)"
            },
        )

        val opaqueDrawIdx = events.indexOf("draw(back-opaque-panel,depthMask=true,blend=false)")
        val backBlendedDrawIdx = events.indexOf("draw(back-translucent-panel,depthMask=false,blend=true)")
        val frontBlendedDrawIdx = events.indexOf("draw(front-alpha-overlay,depthMask=false,blend=true)")
        assertTrue("Opaque face must draw with depthMask=true and blend=false", opaqueDrawIdx >= 0)
        assertTrue("Back blended face must draw with depthMask=false and blend=true", backBlendedDrawIdx > opaqueDrawIdx)
        assertTrue("Front blended face must draw after back blended face", frontBlendedDrawIdx > backBlendedDrawIdx)

        // State must be restored before returning.
        assertTrue("glDepthMask(true) must be restored before returning", depthMask)
        assertFalse("GL_BLEND must be disabled before returning", blendEnabled)
        assertEquals(listOf("depthMask(true)", "disableBlend"), events.takeLast(2))
    }

    @Test
    fun textureAnimUpdatesHudDrawCommandUvRepeatOffsetAndRotationAtElapsedTime() {
        val texId = UUID.randomUUID()
        val baseApp = FaceAppearance(
            textureId = texId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0.1f,
            offsetV = 0.2f,
            rotation = 0.25f,
        )
        val slideAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0f,
            length = 1f,
            rate = 0.5f,
        )
        val rotateAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
            face = TextureAnimParams.ALL_SIDES,
            sizeX = 1,
            sizeY = 1,
            start = 0.5f,
            length = 1f,
            rate = 2.0f,
        )
        val spriteAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP,
            face = 2,
            sizeX = 4,
            sizeY = 2,
            start = 0f,
            length = 8f,
            rate = 2.0f,
        )

        val elapsedSeconds = 1.5f
        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                GlesHudFaceCandidate(0, 0f, identityMatrix, "slide-face-0", baseApp, faceIndex = 0, textureAnim = slideAnim),
                GlesHudFaceCandidate(0, 0f, identityMatrix, "static-face-1", baseApp, faceIndex = 1, textureAnim = slideAnim),
                GlesHudFaceCandidate(0, 0f, identityMatrix, "rotate-face", baseApp, faceIndex = 0, textureAnim = rotateAnim),
                GlesHudFaceCandidate(0, 0f, identityMatrix, "sprite-face-2", baseApp, faceIndex = 2, textureAnim = spriteAnim),
            ),
            whiteTextureId = 1,
            resolveTexture = { GlesTexture(glId = 55, hasAlpha = false, width = 64, height = 64) },
            elapsedSeconds = elapsedSeconds,
        )

        val byMesh = plan.opaque.associateBy { it.mesh }
        val expectedSlide = slideAnim.applyTo(baseApp, 0, elapsedSeconds)
        val slideCmd = byMesh["slide-face-0"]!!
        assertEquals(expectedSlide.offsetU, slideCmd.offsetU, 1e-5f)
        assertEquals(expectedSlide.offsetV, slideCmd.offsetV, 1e-5f)

        // Face 1 is unaffected by face-0-only animation.
        val staticCmd = byMesh["static-face-1"]!!
        assertEquals(baseApp.offsetU, staticCmd.offsetU, 1e-5f)
        assertEquals(baseApp.rotation, staticCmd.rotation, 1e-5f)

        val expectedRotate = rotateAnim.applyTo(baseApp, 0, elapsedSeconds)
        val rotateCmd = byMesh["rotate-face"]!!
        assertEquals(expectedRotate.rotation, rotateCmd.rotation, 1e-5f)

        val expectedSprite = spriteAnim.applyTo(baseApp, 2, elapsedSeconds)
        val spriteCmd = byMesh["sprite-face-2"]!!
        assertEquals(expectedSprite.repeatU, spriteCmd.repeatU, 1e-5f)
        assertEquals(expectedSprite.repeatV, spriteCmd.repeatV, 1e-5f)
        assertEquals(expectedSprite.offsetU, spriteCmd.offsetU, 1e-5f)
        assertEquals(expectedSprite.offsetV, spriteCmd.offsetV, 1e-5f)
    }

    @Test
    fun mediaTextureIdTakesPrecedenceOverFaceTextureAndFallsBackOnNullIdOrMissingFrame() {
        val faceTexId = UUID.randomUUID()
        val mediaTexId = UUID.randomUUID()
        val pendingMediaTexId = UUID.randomUUID()
        val whiteTextureId = 777
        val resolvedIds = ArrayList<UUID>()

        val texturedFace = faceApp(faceTexId)
        val untexturedFace = faceApp(FaceAppearance.NULL_ID)

        // Preload: mediaTextureId wins over face texture (and works when face has no texture).
        assertEquals(mediaTexId, GlesHudDrawPlanner.preloadTextureId(texturedFace, mediaTexId))
        assertEquals(mediaTexId, GlesHudDrawPlanner.preloadTextureId(untexturedFace, mediaTexId))
        assertEquals(mediaTexId, GlesHudDrawPlanner.preloadTextureId(null, mediaTexId))
        // Preload: FaceAppearance.NULL_ID falls back to face texture (or null when untextured).
        assertEquals(faceTexId, GlesHudDrawPlanner.preloadTextureId(texturedFace, FaceAppearance.NULL_ID))
        assertNull(GlesHudDrawPlanner.preloadTextureId(untexturedFace, FaceAppearance.NULL_ID))
        // Preload: invisible sentinel media texture is skipped even when face texture is valid.
        assertNull(GlesHudDrawPlanner.preloadTextureId(texturedFace, AvatarTextureSlots.IMG_INVISIBLE))
        assertNull(GlesHudDrawPlanner.preloadTextureId(texturedFace, AvatarTextureSlots.IMG_TRANSPARENT))

        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "media-over-face", texturedFace, mediaTextureId = mediaTexId),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "media-over-null-app", null, mediaTextureId = mediaTexId),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "null-media-fallback", texturedFace, mediaTextureId = FaceAppearance.NULL_ID),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "pending-media-white", texturedFace, mediaTextureId = pendingMediaTexId),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "invisible-media", texturedFace, mediaTextureId = AvatarTextureSlots.IMG_INVISIBLE),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "transparent-media", texturedFace, mediaTextureId = AvatarTextureSlots.IMG_TRANSPARENT),
            ),
            whiteTextureId = whiteTextureId,
            resolveTexture = { id ->
                resolvedIds += id
                when (id) {
                    mediaTexId -> GlesTexture(glId = 101, hasAlpha = false, width = 256, height = 256)
                    faceTexId -> GlesTexture(glId = 202, hasAlpha = false, width = 64, height = 64)
                    else -> null
                }
            },
        )

        assertEquals(listOf(mediaTexId, mediaTexId, faceTexId, pendingMediaTexId), resolvedIds)
        assertTrue(plan.blended.isEmpty())
        val byMesh = plan.opaque.associateBy { it.mesh }
        assertEquals(setOf("media-over-face", "media-over-null-app", "null-media-fallback", "pending-media-white"), byMesh.keys)
        assertEquals(101, byMesh["media-over-face"]!!.glTextureId)
        assertEquals(101, byMesh["media-over-null-app"]!!.glTextureId)
        assertEquals(202, byMesh["null-media-fallback"]!!.glTextureId)
        assertEquals(whiteTextureId, byMesh["pending-media-white"]!!.glTextureId)
    }
}
