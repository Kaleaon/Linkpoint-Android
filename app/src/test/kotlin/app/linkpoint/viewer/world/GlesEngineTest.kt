package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ui.resolveShadowBackendCapability
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesVersionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit tests for Linkpoint's selectable OpenGL ES 3.0 / ES 2.0 viewer engine:
 * preference keys, GLSL shader catalog invariants, draw-list sorting & light selection,
 * and UI/settings architecture guardrails.
 */
class GlesEngineTest {
    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file =
            candidates.firstOrNull { it.exists() }
                ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun renderEngineBackendDefaultsToFilamentAndRoundTripsKeys() {
        assertEquals(RenderEngineBackend.FILAMENT, RenderEngineBackend.DEFAULT)
        assertEquals(RenderEngineBackend.FILAMENT, RenderEngineBackend.byKey(null))
        assertEquals(RenderEngineBackend.FILAMENT, RenderEngineBackend.byKey("unknown"))
        assertEquals(RenderEngineBackend.FILAMENT, RenderEngineBackend.byKey("filament"))
        assertEquals(RenderEngineBackend.OPENGL_ES, RenderEngineBackend.byKey("opengl_es"))
        assertEquals(RenderEngineBackend.OPENGL_ES, RenderEngineBackend.byKey("OPENGL_ES"))
    }

    @Test
    fun glesVersionPolicyLabelsAndHardwareSkinningCapabilities() {
        assertEquals("GLES 3.0", GlesVersionPolicy.engineLabel(3))
        assertEquals("GLES 2.0", GlesVersionPolicy.engineLabel(2))
        assertTrue(GlesVersionPolicy.supportsGpuSkinning(3, 512))
        assertFalse(GlesVersionPolicy.supportsGpuSkinning(2, 512))
        assertFalse(GlesVersionPolicy.supportsGpuSkinning(3, 128))
    }

    @Test
    fun shaderCatalogProvidesCompleteEs3AndEs2PairsForEveryProgram() {
        assertEquals(13, GlesShaderProgramId.entries.size)
        for (id in GlesShaderProgramId.entries) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)

            assertTrue("${id.name} ES3 VS must declare #version 300 es", es3.vertexSource.startsWith("#version 300 es"))
            assertTrue(
                "${id.name} ES3 FS must declare #version 300 es",
                es3.fragmentSource.startsWith("#version 300 es"),
            )
            assertTrue("${id.name} ES2 VS must declare #version 100", es2.vertexSource.startsWith("#version 100"))
            assertTrue("${id.name} ES2 FS must declare #version 100", es2.fragmentSource.startsWith("#version 100"))

            assertTrue(
                "${id.name} ES3 FS must declare out fragColor",
                es3.fragmentSource.contains("out vec4 fragColor"),
            )
            assertTrue("${id.name} ES2 FS must write gl_FragColor", es2.fragmentSource.contains("gl_FragColor"))

            val combinedEs3 = es3.vertexSource + "\n" + es3.fragmentSource
            val combinedEs2 = es2.vertexSource + "\n" + es2.fragmentSource
            for (u in GlesShaderCatalog.requiredUniforms(id)) {
                assertTrue("${id.name} ES3 missing uniform $u", combinedEs3.contains(u))
                assertTrue("${id.name} ES2 missing uniform $u", combinedEs2.contains(u))
            }
            for (u in GlesShaderCatalog.requiredEs3Uniforms(id)) {
                assertTrue("${id.name} ES3 missing ES3-only uniform $u", combinedEs3.contains(u))
            }
            for (a in GlesShaderCatalog.requiredAttributes(id)) {
                assertTrue("${id.name} ES3 missing attribute $a", es3.vertexSource.contains(a))
                assertTrue("${id.name} ES2 missing attribute $a", es2.vertexSource.contains(a))
            }
        }
    }

    @Test
    fun litGlesShadersUseInverseTransposeNormalsOnBothEsVersions() {
        for (program in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            for (useEs3 in listOf(true, false)) {
                val source = GlesShaderCatalog.shaderPair(program, useEs3).vertexSource
                assertTrue(source.contains("cross(y, z) * normal.x"))
                assertTrue(source.contains("transformNormal(uModel"))
                assertFalse(source.contains("mat3(uModel) *"))
            }
        }
    }

    @Test
    fun drawListPlannerSortsOpaqueFrontToBackAndTransparentBackToFront() {
        val identity = FloatArray(16)
        val items =
            listOf(
                GlesDrawItem(
                    localId = 1,
                    mesh = "opaque_far",
                    modelMatrix = identity,
                    textureGlId = 2,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    isTransparent = false,
                    distSq = 100f,
                ),
                GlesDrawItem(
                    localId = 2,
                    mesh = "opaque_near",
                    modelMatrix = identity,
                    textureGlId = 1,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    isTransparent = false,
                    distSq = 4f,
                ),
                GlesDrawItem(
                    localId = 3,
                    mesh = "alpha_near",
                    modelMatrix = identity,
                    textureGlId = 3,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 0.5f,
                    isTransparent = true,
                    distSq = 9f,
                ),
                GlesDrawItem(
                    localId = 4,
                    mesh = "alpha_far",
                    modelMatrix = identity,
                    textureGlId = 4,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 0.5f,
                    isTransparent = true,
                    distSq = 64f,
                ),
                GlesDrawItem(
                    localId = 5,
                    mesh = "rigged_mid",
                    modelMatrix = identity,
                    textureGlId = 5,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    isTransparent = false,
                    isRigged = true,
                    distSq = 25f,
                ),
            )

        val buckets = GlesDrawListPlanner.planDrawLists(items)
        assertEquals(listOf("opaque_near", "opaque_far", "rigged_mid"), buckets.opaque.map { it.mesh })
        assertEquals(listOf("alpha_far", "alpha_near"), buckets.transparent.map { it.mesh })
    }

    @Test
    fun lightSelectorCapsAtMaxPointLightsAndFiltersInactiveLights() {
        val eye = Vec3(100f, 100f, 25f)
        val candidates =
            (1..12).map { i ->
                GlesLightUniform(
                    x = 100f + i * 2f,
                    y = 100f,
                    z = 25f,
                    radius = 10f,
                    r = 1f,
                    g = 0.9f,
                    b = 0.8f,
                    intensity = 1f,
                )
            } +
                listOf(
                    GlesLightUniform(100f, 100f, 25f, radius = 0f, r = 1f, g = 1f, b = 1f, intensity = 1f),
                    GlesLightUniform(100f, 100f, 25f, radius = 10f, r = 1f, g = 1f, b = 1f, intensity = 0f),
                )

        val selected = GlesDrawListPlanner.selectNearestLights(candidates, eye)
        assertEquals(GlesShaderCatalog.MAX_POINT_LIGHTS, selected.size)
        assertEquals(102f, selected.first().x, 0.001f)
        assertEquals(116f, selected.last().x, 0.001f)
    }

    @Test
    fun uiAndSettingsWireSelectableOpenGlEsEngineCleanly() {
        val worldScreen = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        val root = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")
        val diagnostics = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldDiagnosticsPanel.kt")
        val graphics = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt")

        val probe = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/RenderBackendProbe.kt")

        assertTrue(
            "WorldScreen must instantiate engines via RenderBackendProbe",
            worldScreen.contains("RenderBackendProbe.createEngineWithFallback("),
        )
        assertTrue(
            "RenderBackendProbe must construct GlesWorldRenderer on OpenGL ES",
            probe.contains("GlesWorldRenderer("),
        )
        assertTrue("RenderBackendProbe must construct WorldRenderer on Filament", probe.contains("WorldRenderer("))
        assertTrue(
            "WorldScreen must hold renderer as WorldRenderEngine",
            worldScreen.contains("val renderer: WorldRenderEngine"),
        )
        assertFalse(
            "Root must not tear down WorldScreen via key(renderEngineBackend)",
            root.contains("key(renderEngineBackend)"),
        )
        assertTrue(
            "WorldScreen must key inner AndroidView on renderEngineBackend and filamentGraphicsApi",
            worldScreen.contains("key(renderEngineBackend, filamentGraphicsApi)"),
        )
        assertTrue(
            "WorldScreen must transfer camera and HUD state on engine swap",
            worldScreen.contains("engine.cameraRig.copyFrom(previous.cameraRig)") &&
                worldScreen.contains("engine.restoreHudLayout("),
        )
        assertTrue(
            "WorldDiagnosticsPanel must accept WorldRenderEngine",
            diagnostics.contains("renderer: WorldRenderEngine"),
        )
        assertTrue(
            "GraphicsSettingsSection must expose RenderEngineBackend radio selector",
            graphics.contains("settings_render_engine_"),
        )
        assertTrue(
            "GraphicsSettingsSection must use ThemedRadioRow for engine options",
            graphics.contains("ThemedRadioRow("),
        )
        assertFalse("GraphicsSettingsSection must not hardcode Color(0x literals", graphics.contains("Color(0x"))
    }

    @Test
    fun riggedMeshShadersStayWithinEs3UniformBudgetAndWireBomParity() {
        // uBones[N] (4*N) + uViewProj (4) + uModel (4) + uUvTransform (1) + uUvRot (1) <= 256 ES 3.0 minimum.
        val es3VertexUniformVectors = GlesShaderCatalog.MAX_GPU_BONES_ES3 * 4 + 10
        assertTrue(
            "ES3 RIGGED_MESH vertex uniform count ($es3VertexUniformVectors) must stay <= 256",
            es3VertexUniformVectors <= 256,
        )

        for (useEs3 in listOf(true, false)) {
            val rigged = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = useEs3)
            val label = if (useEs3) "ES3" else "ES2"
            assertTrue(
                "$label RIGGED_MESH must round joint indices with + 0.5",
                rigged.vertexSource.contains("aJoints.x + 0.5"),
            )
            assertTrue(
                "$label RIGGED_MESH must enforce affine w = 1.0 before uModel",
                rigged.vertexSource.contains("uModel * vec4(skinnedPos, 1.0)"),
            )
            assertTrue(
                "$label RIGGED_MESH must guard normal normalization against zero length",
                rigged.vertexSource.contains("transformedLength > 1e-5"),
            )
        }

        val shaderLib = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesShaderLibrary.kt")
        val glesRenderer = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")
        assertTrue("GlesProgram.uniform must fall back to array [0] lookup", shaderLib.contains("\"\$name[0]\""))
        assertTrue(
            "GlesWorldRenderer must require all faces rigged for GPU skinning",
            glesRenderer.contains("decoded.faces.all { it.isRigged }"),
        )
        assertTrue(
            "GlesWorldRenderer must map classic avatar body faces via FACE_TO_BAKED_SLOT",
            glesRenderer.contains("AvatarBodyMesh.FACE_TO_BAKED_SLOT"),
        )
        assertTrue(
            "GlesWorldRenderer must resolve BoM textures via AvatarAppearanceResolver",
            glesRenderer.contains("AvatarAppearanceResolver.resolveTexture("),
        )
        assertTrue(
            "GlesWorldRenderer must apply shared transparent-face hiding",
            glesRenderer.contains("WorldRenderOptimization.shouldHideTransparentFace("),
        )
    }

    private fun readCanonicalMat(name: String): String {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates =
            listOfNotNull(
                prop?.let { java.io.File(it, name) },
                java.io.File("materials/$name"),
                java.io.File("../materials/$name"),
            )
        val file =
            candidates.firstOrNull { it.isFile }
                ?: throw AssertionError("$name not found; tried: ${candidates.joinToString()}")
        return file.readText()
    }

    @Test
    fun auroraMaterialsAndControlsHaveBackendParityContracts() {
        val auroraMat = MatFileParser.parse(readCanonicalMat("aurora_sky.mat"))
        assertEquals("aurora_sky", auroraMat.name)
        assertEquals("unlit", auroraMat.shadingModel)
        assertEquals("add", auroraMat.blending)
        assertEquals(listOf("direction"), auroraMat.variables)
        assertTrue(auroraMat.parameters.any { it.name == "uAuroraStrength" })

        val godRaysMat = MatFileParser.parse(readCanonicalMat("god_rays.mat"))
        assertEquals("god_rays", godRaysMat.name)
        assertEquals("unlit", godRaysMat.shadingModel)
        assertEquals("add", godRaysMat.blending)
        assertEquals(listOf("uv0"), godRaysMat.requires)
        assertTrue(godRaysMat.parameters.any { it.name == "uRayStrength" })

        val worldScreen = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        val graphics = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt")
        val phototools = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsDrawer.kt")
        val filamentRenderer = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt")
        val glesRenderer = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")

        assertTrue("WorldScreen must expose quick Hover chip", worldScreen.contains("world_hover_chip"))
        assertTrue(
            "WorldScreen must sync auroraSettings",
            worldScreen.contains("renderer.auroraSettings = auroraSettings"),
        )
        assertTrue(
            "GraphicsSettingsSection must toggle progressive avatar streaming",
            graphics.contains("settings_progressive_avatar_toggle"),
        )
        assertTrue("GraphicsSettingsSection must toggle god rays", graphics.contains("settings_god_rays_toggle"))
        assertTrue(
            "PhototoolsDrawer must expose Force Sky Aurora Preview",
            phototools.contains("phototools_aurora_preview"),
        )
        assertTrue(
            "Filament WorldRenderer must evaluate AuroraAtmosphere",
            filamentRenderer.contains("AuroraAtmosphere.evaluate("),
        )
        assertTrue(
            "GLES GlesWorldRenderer must evaluate AuroraAtmosphere",
            glesRenderer.contains("AuroraAtmosphere.evaluate("),
        )
    }

    @Test
    fun riggedMeshSupportsFullbrightAndSharedPoolKeysCompactedBoneLimits() {
        assertEquals(56, GlesShaderCatalog.MAX_GPU_BONES_ES3)
        for (useEs3 in listOf(true, false)) {
            val rigged = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = useEs3)
            val label = if (useEs3) "ES3" else "ES2"
            assertTrue(
                "$label RIGGED_MESH fragment shader must declare uFullbright",
                rigged.fragmentSource.contains("uniform float uFullbright;"),
            )
            assertTrue(
                "$label RIGGED_MESH fragment shader must blend lit vs fullbright",
                rigged.fragmentSource.contains("mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0))"),
            )
        }
        assertTrue(
            "RIGGED_MESH requiredUniforms must include uFullbright",
            "uFullbright" in GlesShaderCatalog.requiredUniforms(GlesShaderProgramId.RIGGED_MESH),
        )

        val assetId = java.util.UUID.randomUUID()
        val keyFilament =
            app.linkpoint.viewer.world.shared.SharedGeometryKey.RiggedMesh(
                assetId,
                "high_lod",
                63,
                maxBonesLimit = 255,
            )
        val keyEs3 =
            app.linkpoint.viewer.world.shared.SharedGeometryKey.RiggedMesh(
                assetId,
                "high_lod",
                31,
                maxBonesLimit = 56,
            )
        val keyEs2 =
            app.linkpoint.viewer.world.shared.SharedGeometryKey.RiggedMesh(
                assetId,
                "high_lod",
                19,
                maxBonesLimit = 24,
            )
        assertFalse(keyFilament == keyEs3)
        assertFalse(keyEs3 == keyEs2)
    }

    @Test
    fun glesEs3ShadersImplementGltfPbrAndPcfShadowsWithGracefulEs2Fallback() {
        for (program in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3Fs = GlesShaderCatalog.shaderPair(program, useEs3 = true).fragmentSource
            val es2Fs = GlesShaderCatalog.shaderPair(program, useEs3 = false).fragmentSource

            assertTrue(
                "${program.name} ES3 must compute derivative cotangent frame",
                es3Fs.contains("cotangentFrame(") && es3Fs.contains("dFdx(") && es3Fs.contains("dFdy("),
            )
            assertTrue("${program.name} ES3 must support KHR_texture_transform", es3Fs.contains("khrUv("))
            assertTrue(
                "${program.name} ES3 must sample PBR normal/ORM/emissive maps",
                es3Fs.contains("uNormalMap") && es3Fs.contains("uMetallicRoughnessMap") &&
                    es3Fs.contains("uEmissiveMap"),
            )
            assertTrue(
                "${program.name} ES3 must flip normals for double-sided back faces",
                es3Fs.contains("gl_FrontFacing"),
            )
            assertTrue(
                "${program.name} ES3 must sample directional PCF shadow map",
                es3Fs.contains("sampleShadowPcf(") && es3Fs.contains("uShadowMap"),
            )

            assertTrue("${program.name} ES2 fallback must support uEmissiveFactor", es2Fs.contains("uEmissiveFactor"))
            assertFalse("${program.name} ES2 fallback must not use dFdx derivatives", es2Fs.contains("dFdx("))
            assertFalse("${program.name} ES2 fallback must not bind ES3 shadow map", es2Fs.contains("uShadowMap"))
        }

        val terrainEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true).fragmentSource
        val terrainEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = false).fragmentSource
        assertTrue(
            "TERRAIN ES3 must sample directional PCF shadow map",
            terrainEs3.contains("sampleShadowPcf(") && terrainEs3.contains("uShadowMap"),
        )
        assertFalse("TERRAIN ES2 fallback must not bind ES3 shadow map", terrainEs2.contains("uShadowMap"))

        val shadowDepthEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SHADOW_DEPTH, useEs3 = true).vertexSource
        val shadowRiggedEs3 =
            GlesShaderCatalog
                .shaderPair(
                    GlesShaderProgramId.SHADOW_RIGGED,
                    useEs3 = true,
                ).vertexSource
        assertTrue(
            "SHADOW_DEPTH must project with uLightViewProj * (uModel * ...)",
            shadowDepthEs3.contains("uLightViewProj * (uModel *"),
        )
        assertTrue(
            "SHADOW_RIGGED must skin joints before uLightViewProj",
            shadowRiggedEs3.contains("aJoints.x + 0.5") && shadowRiggedEs3.contains("uLightViewProj * (uModel *"),
        )
    }

    @Test
    fun glesPbrAndShadowPipelineContractsAreWiredEndToEnd() {
        val probe = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/RenderBackendProbe.kt")
        val glesRenderer = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")
        val envPasses = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesEnvironmentPasses.kt")
        val diagnostics = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesSceneDiagnostics.kt")
        val graphics = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt")

        assertTrue(
            "RenderBackendProbe must pass materialFetcher to GlesWorldRenderer",
            probe.contains("materialFetcher = materialFetcher"),
        )
        assertTrue(
            "GlesWorldRenderer must resolve glTF 2.0 PBR materials via ResolvedPbr.resolve",
            glesRenderer.contains("ResolvedPbr.resolve("),
        )
        assertTrue(
            "GlesWorldRenderer must preload PBR materials in predictive preload",
            glesRenderer.contains("peekMaterial = { id -> materialFetcher?.peek(id) }"),
        )
        assertTrue(
            "GlesWorldRenderer must render directional sun shadow map before scene pass",
            glesRenderer.contains("env.renderSunShadowMap("),
        )
        assertTrue(
            "GlesWorldRenderer must toggle face culling for doubleSided materials",
            glesRenderer.contains("!item.doubleSided"),
        )
        assertTrue(
            "GlesEnvironmentPasses must gate shadow pass on sunShadowsEnabled and batterySaverEnabled",
            envPasses.contains("sunShadowsEnabled(shadowDetail)") && envPasses.contains("batterySaverEnabled"),
        )
        assertTrue("GlesEnvironmentPasses must size shadow map via blurHappySize", envPasses.contains("blurHappySize("))
        assertTrue(
            "GlesSceneDiagnostics must report resolved pbrAlphaMode",
            diagnostics.contains("pbrAlphaMode = d.appliedPbrAlphaMode.getOrNull(i)"),
        )
        assertTrue(
            "GraphicsSettingsSection must expose OpenGL ES lighting status pill",
            graphics.contains("settings_lighting_gles_status"),
        )
    }

    @Test
    fun shadowBackendCapabilityGatesOptionsPerActiveEngine() {
        val filament =
            resolveShadowBackendCapability(
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
            )
        assertFalse(filament.isGlesActive)
        assertFalse(filament.isGles2Only)
        assertTrue(filament.sunMoonEnabled)
        assertTrue(filament.projectorsEnabled)
        assertEquals(null, filament.sunMoonBadge)
        assertEquals(null, filament.projectorsBadge)
        assertEquals(null, filament.statusLine)
        assertEquals(2, filament.effectiveSelectedDetail(2))

        val gles3 =
            resolveShadowBackendCapability(
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
            )
        assertTrue(gles3.isGlesActive)
        assertFalse(gles3.isGles2Only)
        assertTrue(gles3.sunMoonEnabled)
        assertFalse(gles3.projectorsEnabled)
        assertEquals(null, gles3.sunMoonBadge)
        assertEquals("Filament only", gles3.projectorsBadge)
        assertTrue(gles3.statusLine?.contains("OpenGL ES 3.2") == true)
        assertTrue(gles3.statusLine?.contains("glTF 2.0 PBR active") == true)
        assertEquals(1, gles3.effectiveSelectedDetail(2))
        assertEquals(0, gles3.effectiveSelectedDetail(0))

        val gles2 =
            resolveShadowBackendCapability(
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 2,
                    detectedGlesMinor = 0,
                ),
            )
        assertTrue(gles2.isGlesActive)
        assertTrue(gles2.isGles2Only)
        assertFalse(gles2.sunMoonEnabled)
        assertFalse(gles2.projectorsEnabled)
        assertEquals("ES 3.0+", gles2.sunMoonBadge)
        assertEquals("Filament only", gles2.projectorsBadge)
        assertTrue(gles2.statusLine?.contains("OpenGL ES 2.0") == true)
        assertEquals(0, gles2.effectiveSelectedDetail(2))
        assertEquals(0, gles2.effectiveSelectedDetail(1))
    }
}
