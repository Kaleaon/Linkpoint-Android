package app.linkpoint.viewer.world

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesHudDrawOps
import app.linkpoint.viewer.world.gles.GlesHudPass
import app.linkpoint.viewer.world.gles.GlesHudUniformUploader
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

abstract class GlesHudPassTestBase {
    protected val identityMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    protected fun faceApp(textureId: UUID, alpha: Float = 1f): FaceAppearance = FaceAppearance(
        textureId = textureId,
        color = floatArrayOf(1f, 1f, 1f, alpha),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    protected fun pbrMaterial(
        baseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        alphaMode: AlphaMode = AlphaMode.OPAQUE,
        alphaCutoff: Float = 0.5f,
        textures: Map<TextureSlot, UUID> = emptyMap(),
        transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
    ): ResolvedPbr = ResolvedPbr(
        baseColor = baseColor,
        metallic = 0f,
        roughness = 1f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = alphaMode,
        alphaCutoff = alphaCutoff,
        doubleSided = false,
        textures = textures,
        transforms = transforms,
    )

    protected val stubHttp = object : Http {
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
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    protected fun sampleRgbaTexture(size: Int = 16): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = false,
        levels = listOf(ByteArray(size * size * 4) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = size,
        pixelFormat = TexturePixelFormat.RGBA8,
    )

    protected fun createResolvedHudProgram(): GlesProgram {
        val program = GlesProgram(
            id = GlesShaderProgramId.HUD,
            handle = 1,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val locations = mapOf(
            "uOrthoProj" to 1,
            "uTex" to 2,
            "uModel" to 3,
            "uTexFlipY" to 4,
            "uColor" to 5,
            "uUvTransform" to 6,
            "uUvRot" to 7,
            "uAlphaCutoff" to 8,
            "uKhrBaseXform" to 9,
            "uKhrBaseRot" to 10,
        )
        program.resolveDrawLocations(
            uniformLookup = { name -> locations[name] ?: -1 },
            attribLookup = { -1 },
        )
        return program
    }

    protected class RecordingHudDrawOps : GlesHudDrawOps {
        var clearDepthCount = 0
        override fun clearDepthBuffer() {
            clearDepthCount++
        }
        override fun enableDepthTest() = Unit
        override fun disableCullFace() = Unit
        override fun depthMask(flag: Boolean) = Unit
        override fun enableBlend() = Unit
        override fun disableBlend() = Unit
        override fun blendFuncSrcAlphaOneMinusSrcAlpha() = Unit
        override fun bindTexture2d(glTextureId: Int) = Unit
    }

    protected class RecordingUniformUploader : GlesHudUniformUploader {
        var bindTextureCalls = 0
        var bindEmissiveTextureCalls = 0
        var modelMatrixCalls = 0
        var texFlipYCalls = 0
        var emissiveFlipYCalls = 0
        var colorCalls = 0
        var uvTransformCalls = 0
        var uvRotCalls = 0
        var alphaCutoffCalls = 0
        var blendAlphaCalls = 0
        var khrBaseXformCalls = 0
        var khrBaseRotCalls = 0
        var emissiveFactorCalls = 0
        var khrEmissiveXformCalls = 0
        var khrEmissiveRotCalls = 0
        var glowCalls = 0

        var lastEmissiveGlTextureId = -1
        var lastGlTextureId = -1
        val boundGlTextureIds = ArrayList<Int>()
        val boundEmissiveGlTextureIds = ArrayList<Int>()
        var lastModelLoc = -1
        var lastTexFlipYLoc = -1
        var lastEmissiveFlipYLoc = -1
        var lastColorLoc = -1
        var lastUvTransformLoc = -1
        var lastUvRotLoc = -1
        var lastAlphaCutoffLoc = -1
        var lastBlendAlphaLoc = -1
        var lastKhrBaseXformLoc = -1
        var lastKhrBaseRotLoc = -1
        var lastEmissiveFactorLoc = -1
        var lastKhrEmissiveXformLoc = -1
        var lastKhrEmissiveRotLoc = -1
        var lastGlowLoc = -1

        var lastOffsetU = Float.NaN
        var lastOffsetV = Float.NaN
        var lastUvCos = Float.NaN
        var lastUvSin = Float.NaN
        var lastEmissiveR = Float.NaN
        var lastEmissiveG = Float.NaN
        var lastEmissiveB = Float.NaN
        var lastGlow = Float.NaN
        var lastBlendAlpha = Float.NaN
        var lastModelMatrix: FloatArray? = null

        val totalUniformCalls: Int
            get() = modelMatrixCalls + texFlipYCalls + emissiveFlipYCalls + colorCalls + uvTransformCalls +
                uvRotCalls + alphaCutoffCalls + blendAlphaCalls + khrBaseXformCalls + khrBaseRotCalls +
                emissiveFactorCalls + khrEmissiveXformCalls + khrEmissiveRotCalls + glowCalls

        fun resetCounts() {
            bindTextureCalls = 0
            bindEmissiveTextureCalls = 0
            boundGlTextureIds.clear()
            boundEmissiveGlTextureIds.clear()
            modelMatrixCalls = 0
            texFlipYCalls = 0
            emissiveFlipYCalls = 0
            colorCalls = 0
            uvTransformCalls = 0
            uvRotCalls = 0
            alphaCutoffCalls = 0
            blendAlphaCalls = 0
            khrBaseXformCalls = 0
            khrBaseRotCalls = 0
            emissiveFactorCalls = 0
            khrEmissiveXformCalls = 0
            khrEmissiveRotCalls = 0
            glowCalls = 0
        }

        override fun bindTexture2d(glTextureId: Int) {
            lastGlTextureId = glTextureId
            val _ = boundGlTextureIds.add(glTextureId)
            bindTextureCalls++
        }

        override fun bindEmissiveTexture2d(glTextureId: Int) {
            lastEmissiveGlTextureId = glTextureId
            val _ = boundEmissiveGlTextureIds.add(glTextureId)
            bindEmissiveTextureCalls++
        }

        override fun uniformModelMatrix(loc: Int, matrix: FloatArray) {
            lastModelLoc = loc
            lastModelMatrix = matrix.copyOf()
            modelMatrixCalls++
        }

        override fun uniformTexFlipY(loc: Int, value: Float) {
            lastTexFlipYLoc = loc
            texFlipYCalls++
        }

        override fun uniformEmissiveFlipY(loc: Int, value: Float) {
            lastEmissiveFlipYLoc = loc
            emissiveFlipYCalls++
        }

        override fun uniformColor(loc: Int, r: Float, g: Float, b: Float, a: Float) {
            lastColorLoc = loc
            colorCalls++
        }

        override fun uniformUvTransform(loc: Int, repeatU: Float, repeatV: Float, offsetU: Float, offsetV: Float) {
            lastUvTransformLoc = loc
            lastOffsetU = offsetU
            lastOffsetV = offsetV
            uvTransformCalls++
        }

        override fun uniformUvRot(loc: Int, cosVal: Float, sinVal: Float) {
            lastUvRotLoc = loc
            lastUvCos = cosVal
            lastUvSin = sinVal
            uvRotCalls++
        }

        override fun uniformAlphaCutoff(loc: Int, value: Float) {
            lastAlphaCutoffLoc = loc
            alphaCutoffCalls++
        }

        override fun uniformBlendAlpha(loc: Int, value: Float) {
            lastBlendAlphaLoc = loc
            lastBlendAlpha = value
            blendAlphaCalls++
        }

        override fun uniformKhrBaseXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) {
            lastKhrBaseXformLoc = loc
            khrBaseXformCalls++
        }

        override fun uniformKhrBaseRot(loc: Int, cosVal: Float, sinVal: Float) {
            lastKhrBaseRotLoc = loc
            khrBaseRotCalls++
        }

        override fun uniformEmissiveFactor(loc: Int, r: Float, g: Float, b: Float) {
            lastEmissiveFactorLoc = loc
            lastEmissiveR = r
            lastEmissiveG = g
            lastEmissiveB = b
            emissiveFactorCalls++
        }

        override fun uniformKhrEmissiveXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) {
            lastKhrEmissiveXformLoc = loc
            khrEmissiveXformCalls++
        }

        override fun uniformKhrEmissiveRot(loc: Int, cosVal: Float, sinVal: Float) {
            lastKhrEmissiveRotLoc = loc
            khrEmissiveRotCalls++
        }

        override fun uniformGlow(loc: Int, value: Float) {
            lastGlowLoc = loc
            lastGlow = value
            glowCalls++
        }
    }

    protected class HudPassHarness internal constructor(
        val scope: CoroutineScope,
        val pool: SharedRenderResourcePool,
        val session: ViewerSession,
        val textureFetcher: TextureFetcher,
        val textures: GlesTextureCache,
        val materials: MaterialFetcher,
        val ops: RecordingHudDrawOps,
        val uploader: RecordingUniformUploader,
        val drawnMeshes: MutableList<GlesMeshBuffer>,
        internal val hudPass: GlesHudPass,
        val program: GlesProgram,
    ) {
        fun close() {
            hudPass.destroy()
            pool.shutdown()
            scope.cancel()
        }
    }

    protected fun createHudPassHarness(
        facesPerPrim: Int = 2,
        http: Http = stubHttp,
        textureCapability: () -> String? = { null },
        createMediaTextureIdOverride: ((Int, Int, Int) -> Int)? = null,
        uploadMediaSubRectOverride: ((GlesTexture, app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame) -> Unit)? = null,
        deleteOverride: (Int) -> Unit = { _ -> },
    ): HudPassHarness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val session = ViewerSession(http, scope)
        val meshes = MeshFetcher(http, scope, { null })
        val sculpts = SculptFetcher(http, scope, { null })
        val materials = MaterialFetcher(http, scope, { null })
        val texFetcher = TextureFetcher(http, scope, textureCapability)
        val nextGlId = AtomicInteger(100)
        val textures = GlesTextureCache(
            fetcher = texFetcher,
            isEs3 = true,
            sharedPool = pool,
            uploadOverride = { _, data ->
                GlesTexture(
                    glId = nextGlId.getAndIncrement(),
                    hasAlpha = data.hasAlpha,
                    width = data.width,
                    height = data.height,
                    isFullyTransparent = data.isFullyTransparent,
                    isPreviewMip = data.isPreviewMip,
                    targetMaxDimension = data.targetMaxDimension,
                )
            },
            deleteOverride = deleteOverride,
            createMediaTextureIdOverride = createMediaTextureIdOverride,
            uploadMediaSubRectOverride = uploadMediaSubRectOverride,
            clockNs = { 1_000_000L },
        )
        val ops = RecordingHudDrawOps()
        val uploader = RecordingUniformUploader()
        val drawnMeshes = ArrayList<GlesMeshBuffer>()
        val hudPass = GlesHudPass(
            session = session,
            meshes = meshes,
            sculpts = sculpts,
            textures = textures,
            isEs3 = true,
            sharedPool = pool,
            uploadFacesOverride = { _, _ ->
                List(facesPerPrim) { faceIdx ->
                    GlesMeshBuffer(
                        vbo = 0,
                        ibo = 0,
                        indexCount = 6,
                        indexType = 0,
                        vertexCount = 4,
                        faceIndex = faceIdx,
                        isRigged = false,
                        boundsCenter = Vec3.ZERO,
                        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                    )
                }
            },
            materialFetcher = materials,
            drawOps = ops,
            uniformUploader = uploader,
            drawMeshOverride = { _, mesh -> val _ = drawnMeshes.add(mesh) },
        )
        hudPass.setViewport(1080, 1920)
        val program = createResolvedHudProgram()
        return HudPassHarness(scope, pool, session, texFetcher, textures, materials, ops, uploader, drawnMeshes, hudPass, program)
    }

    protected fun putHudPrim(
        harness: HudPassHarness,
        localId: Long,
        textureId: UUID,
        attachmentPoint: Int = AttachmentPoint.HUD_TOP_LEFT,
        textureAnim: TextureAnimParams? = null,
        mediaTextureIds: List<UUID> = emptyList(),
        materialIds: List<UUID> = emptyList(),
    ) {
        val obj = SimObject(
            localId = localId,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.2f),
            attachmentPoint = attachmentPoint,
            textures = TextureEntry(default = faceApp(textureId), faces = emptyMap()),
            textureAnim = textureAnim,
            mediaTextureIds = mediaTextureIds,
            materialIds = materialIds,
        )
        harness.session.scene.putForTest(obj)
    }
}
