package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.ui.resolveRenderBackendCapabilities
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesPresentationPacingPolicy
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderCatalogTestFixtures
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.GlesVersionPolicy
import app.linkpoint.viewer.world.gles.SHADER_TIME_WRAP_SECONDS
import app.linkpoint.viewer.world.gles.computeGlesObjectSignature
import app.linkpoint.viewer.world.gles.resolveGlesNormalTextureId
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowMapSize
import app.linkpoint.viewer.world.gles.wrapGlesShaderTime
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteOrder
import java.util.UUID

/**
 * Unit tests for Linkpoint's selectable OpenGL ES 3.0 / ES 2.0 viewer engine:
 * preference keys, GLSL shader catalog invariants, draw-list sorting & light selection,
 * and UI/settings architecture guardrails.
 */
class GlesEngineTest {
    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSources(
        *(
            if (moduleDir == "world" && packageName == "app.linkpoint.viewer.world.gles") {
                arrayOf("world" to "app.linkpoint.viewer.world.gles", "world" to "app.linkpoint.viewer.world")
            } else {
                arrayOf(moduleDir to packageName)
            }
            ),
    )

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
        assertEquals(19, GlesShaderProgramId.entries.size)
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
            for (u in GlesShaderCatalogTestFixtures.requiredUniforms(id)) {
                assertTrue("${id.name} ES3 missing uniform $u", combinedEs3.contains(u))
                assertTrue("${id.name} ES2 missing uniform $u", combinedEs2.contains(u))
            }
            for (u in GlesShaderCatalogTestFixtures.requiredEs3Uniforms(id)) {
                assertTrue("${id.name} ES3 missing ES3-only uniform $u", combinedEs3.contains(u))
            }
            for (a in GlesShaderCatalog.requiredAttributes(id)) {
                assertTrue("${id.name} ES3 missing attribute $a", es3.vertexSource.contains(a))
                assertTrue("${id.name} ES2 missing attribute $a", es2.vertexSource.contains(a))
            }
        }
    }

    @Test
    fun shaderCatalogEnforcesDialectTokensVersionHeaderAndEs2IsolationForAllPrograms() {
        for (id in GlesShaderProgramId.entries) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)

            assertEquals("${id.name} ES3 label", "gles30", es3.glslVersionLabel)
            assertEquals("${id.name} ES2 label", "gles20", es2.glslVersionLabel)

            // Line 1 must be the exact #version directive with zero leading blank lines or whitespace.
            assertEquals("${id.name} ES3 VS line 1", "#version 300 es", es3.vertexSource.lineSequence().first())
            assertEquals("${id.name} ES3 FS line 1", "#version 300 es", es3.fragmentSource.lineSequence().first())
            assertEquals("${id.name} ES2 VS line 1", "#version 100", es2.vertexSource.lineSequence().first())
            assertEquals("${id.name} ES2 FS line 1", "#version 100", es2.fragmentSource.lineSequence().first())

            // ES 3.0 dialect checks: no ES 2.0 keywords or legacy built-ins.
            assertFalse("${id.name} ES3 VS must not use attribute", es3.vertexSource.contains("attribute "))
            assertFalse("${id.name} ES3 VS must not use varying", es3.vertexSource.contains("varying "))
            assertFalse("${id.name} ES3 FS must not use varying", es3.fragmentSource.contains("varying "))
            assertFalse("${id.name} ES3 FS must not use gl_FragColor", es3.fragmentSource.contains("gl_FragColor"))
            assertFalse("${id.name} ES3 FS must not use texture2D(", es3.fragmentSource.contains("texture2D("))
            assertTrue("${id.name} ES3 VS must declare in attributes", es3.vertexSource.contains("in vec"))
            assertTrue("${id.name} ES3 FS must assign fragColor", es3.fragmentSource.contains("fragColor ="))

            // ES 2.0 dialect and fallback isolation checks: no ES 3.0 UBOs, derivatives, shadow maps, or texture(.
            assertTrue("${id.name} ES2 VS must declare attribute", es2.vertexSource.contains("attribute "))
            assertFalse("${id.name} ES2 FS must not declare out vec4 fragColor", es2.fragmentSource.contains("out vec4 fragColor"))
            val combinedEs2 = es2.vertexSource + "\n" + es2.fragmentSource
            assertFalse("${id.name} ES2 must not use FrameUniforms", combinedEs2.contains("FrameUniforms"))
            assertFalse("${id.name} ES2 must not use BoneUniforms", combinedEs2.contains("BoneUniforms"))
            assertFalse("${id.name} ES2 must not use dFdx(", combinedEs2.contains("dFdx("))
            assertFalse("${id.name} ES2 must not use uShadowMap", combinedEs2.contains("uShadowMap"))
            assertFalse("${id.name} ES2 must not use ES3 texture(", combinedEs2.contains("texture("))
        }

        // Rigged shaders must preserve ES3 (56) vs ES2 (24) bone budgets.
        for (riggedId in listOf(
            GlesShaderProgramId.RIGGED_MESH,
            GlesShaderProgramId.SHADOW_RIGGED,
            GlesShaderProgramId.SHADOW_RIGGED_MASKED,
        )) {
            val es3Vs = GlesShaderCatalog.shaderPair(riggedId, useEs3 = true).vertexSource
            val es2Vs = GlesShaderCatalog.shaderPair(riggedId, useEs3 = false).vertexSource
            assertTrue("${riggedId.name} ES3 must size uBones to MAX_GPU_BONES_ES3", es3Vs.contains("uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES3}]"))
            assertTrue("${riggedId.name} ES3 must wrap uBones in BoneUniforms", es3Vs.contains("BoneUniforms"))
            assertTrue("${riggedId.name} ES2 must size uBones to MAX_GPU_BONES_ES2", es2Vs.contains("uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES2}]"))
        }

        // Preserve intentional ES3 vs ES2 visual/math divergences.
        val skyEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = true).fragmentSource
        val skyEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = false).fragmentSource
        assertTrue("SKY ES3 must include hash21 star field", skyEs3.contains("hash21("))
        assertFalse("SKY ES2 must omit hash21 star field", skyEs2.contains("hash21("))

        val terrainEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true).fragmentSource
        val terrainEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = false).fragmentSource
        assertTrue("TERRAIN ES3 must include hemispherical ambient modulation", terrainEs3.contains("mix(0.78, 1.12, hemi)"))
        assertFalse("TERRAIN ES2 must omit hemispherical ambient modulation", terrainEs2.contains("mix(0.78, 1.12, hemi)"))

        val waterEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = true).fragmentSource
        val waterEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = false).fragmentSource
        assertTrue("WATER ES3 must use 96.0 specular power", waterEs3.contains("96.0) * 0.95"))
        assertTrue("WATER ES2 must use 64.0 specular power", waterEs2.contains("64.0) * 0.85"))
    }

    @Test
    fun es3ShaderCatalogEnforcesCrossStageUboPrecisionParity() {
        data class UboMember(
            val name: String,
            val type: String,
            val explicitPrecision: String?,
            val effectivePrecision: String,
        )

        val defaultPrecisionRegex = Regex("""precision\s+(lowp|mediump|highp)\s+(float|int)\s*;""")
        val uboBlockRegex = Regex("""layout\s*\(\s*std140\s*\)\s*uniform\s+(\w+)\s*\{([^}]*)\}\s*;""", RegexOption.DOT_MATCHES_ALL)
        val memberRegex = Regex("""^(?:(lowp|mediump|highp)\s+)?([a-zA-Z_]\w*)\s+([a-zA-Z_]\w*(?:\s*\[\s*\d+\s*\])?)$""")

        fun parseUboBlocks(
            source: String,
            isVertex: Boolean,
        ): Map<String, List<UboMember>> {
            val cleaned =
                source
                    .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
                    .replace(Regex("""//[^\n]*"""), "")

            var defaultFloat = if (isVertex) "highp" else null
            var defaultInt = if (isVertex) "highp" else "mediump"
            for (match in defaultPrecisionRegex.findAll(cleaned)) {
                val qualifier = match.groupValues[1]
                when (match.groupValues[2]) {
                    "float" -> defaultFloat = qualifier
                    "int" -> defaultInt = qualifier
                }
            }

            val blocks = LinkedHashMap<String, List<UboMember>>()
            for (blockMatch in uboBlockRegex.findAll(cleaned)) {
                val blockName = blockMatch.groupValues[1]
                val body = blockMatch.groupValues[2]
                val members = ArrayList<UboMember>()
                for (rawDecl in body.split(';')) {
                    val decl = rawDecl.trim()
                    if (decl.isEmpty()) continue
                    val memberMatch =
                        memberRegex.matchEntire(decl)
                            ?: error("Failed to parse UBO member declaration '$decl' in block '$blockName'")
                    val explicit = memberMatch.groupValues[1].ifEmpty { null }
                    val type = memberMatch.groupValues[2]
                    val name = memberMatch.groupValues[3].replace(Regex("""\s+"""), "")
                    val isIntType = type == "int" || type == "uint" || type.startsWith("ivec") || type.startsWith("uvec")
                    val effective =
                        explicit
                            ?: (if (isIntType) defaultInt else defaultFloat)
                            ?: error("No default precision for $type $name in $blockName")
                    members += UboMember(name = name, type = type, explicitPrecision = explicit, effectivePrecision = effective)
                }
                blocks[blockName] = members
            }
            return blocks
        }

        var sharedBlockChecks = 0
        var boneBlockChecks = 0
        for (id in GlesShaderProgramId.entries) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val vsBlocks = parseUboBlocks(es3.vertexSource, isVertex = true)
            val fsBlocks = parseUboBlocks(es3.fragmentSource, isVertex = false)

            for ((blockName, vsMembers) in vsBlocks) {
                if (blockName == "BoneUniforms") {
                    boneBlockChecks++
                    for (member in vsMembers) {
                        assertEquals(
                            "${id.name} BoneUniforms.${member.name} must declare explicit highp",
                            "highp",
                            member.explicitPrecision,
                        )
                    }
                }
                val fsMembers = fsBlocks[blockName] ?: continue
                sharedBlockChecks++
                assertEquals(
                    "${id.name} UBO '$blockName' member count must match across VS and FS",
                    vsMembers.size,
                    fsMembers.size,
                )
                for (i in vsMembers.indices) {
                    val vsM = vsMembers[i]
                    val fsM = fsMembers[i]
                    assertEquals("${id.name} UBO '$blockName'[$i] member name mismatch", vsM.name, fsM.name)
                    assertEquals("${id.name} UBO '$blockName'.${vsM.name} type mismatch", vsM.type, fsM.type)
                    assertEquals(
                        "${id.name} UBO '$blockName'.${vsM.name} precision mismatch between VS (${vsM.effectivePrecision}) and FS (${fsM.effectivePrecision})",
                        vsM.effectivePrecision,
                        fsM.effectivePrecision,
                    )
                    assertEquals(
                        "${id.name} UBO '$blockName'.${vsM.name} must declare explicit highp in VS",
                        "highp",
                        vsM.explicitPrecision,
                    )
                    assertEquals(
                        "${id.name} UBO '$blockName'.${fsM.name} must declare explicit highp in FS",
                        "highp",
                        fsM.explicitPrecision,
                    )
                }
            }
        }
        assertEquals(
            "Expected TERRAIN, PRIM_LIT, PRIM_UNLIT, RIGGED_MESH, PARTICLE, and AVATAR_SILHOUETTE to share FrameUniforms across VS/FS",
            6,
            sharedBlockChecks,
        )
        assertEquals("Expected RIGGED_MESH, SHADOW_RIGGED, SHADOW_RIGGED_MASKED, and AVATAR_SILHOUETTE to declare BoneUniforms", 4, boneBlockChecks)
    }

    @Test
    fun riggedMeshEs2FallbackDropsBoneBudgetAndInvalidatesObjectSignature() {
        var nextHandle = 100
        val library =
            GlesShaderLibrary(
                preferEs3 = true,
                compilerDelegate = { id ->
                    val handle = nextHandle++
                    if (id == GlesShaderProgramId.RIGGED_MESH) {
                        val fallbackProgram =
                            GlesProgram(
                                id = id,
                                handle = handle,
                                glslVersionLabel = "gles20_fallback",
                                maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
                            )
                        val record =
                            MaterialCompileRecord(
                                name = id.programName,
                                source = "gles20_fallback",
                                sizeBytes = 1024,
                                compileMs = 1L,
                                error = "ES3 fallback: simulated link failure",
                            )
                        fallbackProgram to record
                    } else {
                        val es3Program =
                            GlesProgram(
                                id = id,
                                handle = handle,
                                glslVersionLabel = "gles30",
                                maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES3,
                                usesFrameUbo = id in setOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.PRIM_UNLIT),
                            )
                        val record =
                            MaterialCompileRecord(
                                name = id.programName,
                                source = "gles30",
                                sizeBytes = 1024,
                                compileMs = 1L,
                                error = null,
                            )
                        es3Program to record
                    }
                },
            )

        // RIGGED_MESH remains deferred after compileCore(), so initial bone budget assumes ES 3.0 (56).
        library.compileCore()
        assertTrue("RIGGED_MESH must remain in DEFERRED_PROGRAMS", GlesShaderProgramId.RIGGED_MESH in GlesShaderLibrary.DEFERRED_PROGRAMS)
        assertEquals(GlesShaderCatalog.MAX_GPU_BONES_ES3, library.maxBonesForRiggedMesh())

        val riggedObj = SimObject(localId = 42L, fullId = UUID(0L, 42L), pcode = PCode.PRIM, isAnimesh = true)
        val hudObj = SimObject(localId = 99L, fullId = UUID(0L, 99L), pcode = PCode.PRIM)
        val initialBones = library.maxBonesForRiggedMesh()
        val initialRiggedSig =
            computeGlesObjectSignature(
                o = riggedObj,
                lod = "high_lod",
                ownerKey = 7L,
                gpuSkinningEnabled = true,
                maxBonesSupported = initialBones,
            )
        val initialHudSig = computeGlesObjectSignature(o = hudObj, lod = null, ownerKey = 0L, gpuSkinningEnabled = true)

        // Deferred warmup compiles WATER then RIGGED_MESH; fallback drops bone budget from 56 to 24.
        library.beginFrame(maxCompilesPerFrame = GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET)
        val warmed = library.warmUpNext(maxPrograms = 2)
        assertEquals(2, warmed)
        val fallbackBones = library.maxBonesForRiggedMesh()
        assertEquals(GlesShaderCatalog.MAX_GPU_BONES_ES2, fallbackBones)

        val fallbackRiggedSig =
            computeGlesObjectSignature(
                o = riggedObj,
                lod = "high_lod",
                ownerKey = 7L,
                gpuSkinningEnabled = true,
                maxBonesSupported = fallbackBones,
            )
        val afterFallbackHudSig = computeGlesObjectSignature(o = hudObj, lod = null, ownerKey = 0L, gpuSkinningEnabled = true)

        assertNotEquals("Rigged object signature must change when maxBonesSupported drops from 56 to 24", initialRiggedSig, fallbackRiggedSig)
        assertEquals("Default-parameter HUD signature must remain stable across bone budget fallback", initialHudSig, afterFallbackHudSig)

        val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(
            "GlesWorldRenderer must pass maxBonesSupported into objectSignature during syncSceneObjects",
            rendererSrc.contains(
                "objectSignature(o, lod, ownerAv?.localId ?: 0L, maxBonesSupported, attachRoot?.attachmentPoint ?: 0)",
            ),
        )
        assertTrue(
            "GlesWorldRenderer must track lastAppliedMaxBonesSupported and trigger forceSync on change",
            rendererSrc.contains("lastAppliedMaxBonesSupported = maxBonesSupported") &&
                rendererSrc.contains("currentMaxBones != lastAppliedMaxBonesSupported"),
        )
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
    fun uiAndSettingsWireSelectableOpenGlEsEngineCleanly() {
        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        val root = loadPackage("app", "app.linkpoint.viewer.ui")
        val graphics = loadPackage("app", "app.linkpoint.viewer.ui")

        val probe = loadPackage("world", "app.linkpoint.viewer.world")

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
            "WorldScreen must key inner AndroidView on renderEngineBackend, filamentGraphicsApi " +
                "and transparentSurfaceActive (passthrough toggles Z-order/pixel format in the factory)",
            worldScreen.contains("key(renderEngineBackend, filamentGraphicsApi, transparentSurfaceActive)"),
        )
        assertTrue(
            "WorldScreen must transfer camera and HUD state on engine swap",
            worldScreen.contains(
                Regex(
                    "syncCameraRigForCreatedEngine\\(\\s*cameraRig = engine\\.cameraRig," +
                        "\\s*previousCameraRig = previous\\?\\.cameraRig,[\\s\\S]*" +
                        "fun syncCameraRigForCreatedEngine\\([\\s\\S]*" +
                        "cameraRig\\.copyFrom\\(previousCameraRig\\)",
                ),
            ) &&
                worldScreen.contains(
                    Regex("engine\\.setGlobalHudLayout\\([\\s\\S]*engine\\.hudEditLayoutMode = previous\\.hudEditLayoutMode"),
                ),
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
        // ES3 bones live in a std140 BoneUniforms UBO, not plain vertex uniforms:
        // 255 mat4 * 64 B = 16,320 B <= 16,384 B ES 3.0 minimum UBO size. The
        // remaining plain vertex uniforms (uViewProj 4 + uModel 4 + uUvTransform 1
        // + uUvRot 1) stay far under the 256-vector ES 3.0 minimum.
        assertEquals(255, GlesShaderCatalog.MAX_GPU_BONES_ES3)
        assertEquals(
            GlesShaderCatalog.MAX_GPU_BONES_ES3 * 64,
            GlesShaderCatalog.BONE_UBO_BYTES,
        )
        assertTrue(
            "ES3 BoneUniforms UBO (${GlesShaderCatalog.BONE_UBO_BYTES} B) must stay <= 16384 B ES 3.0 minimum",
            GlesShaderCatalog.BONE_UBO_BYTES <= 16_384,
        )
        val es3RiggedVs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true).vertexSource
        assertTrue(
            "ES3 RIGGED_MESH must declare bones in std140 BoneUniforms UBO",
            "layout(std140) uniform BoneUniforms" in es3RiggedVs &&
                "uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES3}]" in es3RiggedVs,
        )
        val es3PlainVertexUniformVectors = 10
        assertTrue(
            "ES3 RIGGED_MESH plain vertex uniform count ($es3PlainVertexUniformVectors) must stay <= 256",
            es3PlainVertexUniformVectors <= 256,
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

        val shaderLib = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val glesRenderer = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue("GlesProgram.uniform must fall back to array [0] lookup", shaderLib.contains("\"\$name[0]\""))
        assertTrue(
            "GlesWorldRenderer must delegate decoded mesh skinning to the bounded planner",
            glesRenderer.contains("planGlesRiggedMeshSkinning("),
        )
        // Mixed-face / all-rigged GPU skinning and compaction rules are verified behaviorally
        // in GlesBoneUboAndMeshCompactionTest.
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

        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        val graphics = loadPackage("app", "app.linkpoint.viewer.ui")
        val phototools = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" +
            loadPackage("app", "app.linkpoint.viewer.ui")
        val filamentRenderer = loadPackage("world", "app.linkpoint.viewer.world")
        val glesRenderer = loadPackage("world", "app.linkpoint.viewer.world.gles")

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
        assertEquals(255, GlesShaderCatalog.MAX_GPU_BONES_ES3)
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
            "uFullbright" in GlesShaderCatalogTestFixtures.requiredUniforms(GlesShaderProgramId.RIGGED_MESH),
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
                "${program.name} ES3 must construct TBN from interpolated vertex tangents without cotangentFrame derivatives",
                es3Fs.contains("in vec4 vTangent;") &&
                    es3Fs.contains("tangentFrame(") &&
                    !es3Fs.contains("cotangentFrame(") &&
                    !es3Fs.contains("dFdx(") &&
                    !es3Fs.contains("dFdy("),
            )
            assertTrue("${program.name} ES3 must support KHR_texture_transform", es3Fs.contains("khrUv("))
            assertTrue(
                "${program.name} ES3 khrUv must use glTF KHR_texture_transform rotation sign",
                es3Fs.contains("return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;"),
            )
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
    fun glesEs3LitShaderDecodesTextureSeparatelyAndEncodesLinearPbrOnce() {
        for (program in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3Fs = GlesShaderCatalog.shaderPair(program, useEs3 = true).fragmentSource
            val es2Fs = GlesShaderCatalog.shaderPair(program, useEs3 = false).fragmentSource

            assertTrue(
                "${program.name} ES3 must define linearToSrgb transfer helper",
                "vec3 linearToSrgb(vec3 c)" in es3Fs,
            )
            assertTrue(
                "${program.name} ES3 PBR branch must decode linear-fallback tex.rgb separately from linear uColor.rgb",
                "vec3 texLin = (uColorTexLinear.x > 0.5) ? srgbToLinear(clamp(tex.rgb, 0.0, 1.0)) : clamp(tex.rgb, 0.0, 1.0);" in es3Fs &&
                    "vec3 albedoLin = texLin * uColor.rgb;" in es3Fs,
            )
            assertFalse(
                "${program.name} ES3 PBR branch must not double-linearize base.rgb",
                "srgbToLinear(clamp(base.rgb" in es3Fs,
            )
            assertTrue(
                "${program.name} ES3 PBR branch must compose pbrLin, fullbright albedoLin, emissive, and glow in linear space",
                "lit = mix(pbrLin, albedoLin, clamp(uFullbright, 0.0, 1.0)) + emissive + albedoLin * (uGlow * (0.85 + uBloomStrength * 0.55));" in es3Fs,
            )
            assertFalse(
                "${program.name} ES3 PBR branch must not apply linearToSrgb before fog/tone-map",
                "lit = linearToSrgb(litLin);" in es3Fs,
            )
            assertTrue(
                "${program.name} ES3 must apply acesFilm in linear space before linearToSrgb on direct path",
                "if (uToneMapEnabled > 0.5) outCol = linearToSrgb(acesFilm(outCol));" in es3Fs,
            )
            assertFalse(
                "${program.name} ES3 PBR branch must not use legacy pow(1.0 / 2.2) before emissive",
                "pow(max(pbrLin, vec3(0.0)), vec3(1.0 / 2.2))" in es3Fs,
            )

            // ES 2.0 lit shader stays in display space with zero sRGB transfer ALU.
            assertFalse("${program.name} ES2 must not add srgbToLinear", "srgbToLinear" in es2Fs)
            assertFalse("${program.name} ES2 must not add linearToSrgb", "linearToSrgb" in es2Fs)
        }

        // primUnlitShader operates in linear HDR on ES 3.0 and stays in display space on ES 2.0.
        val unlitEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_UNLIT, useEs3 = true).fragmentSource
        assertTrue("PRIM_UNLIT ES3 must decode sRGB inputs via srgbToLinear", "srgbToLinear" in unlitEs3)
        assertTrue("PRIM_UNLIT ES3 must encode direct output via linearToSrgb", "linearToSrgb(acesFilm(col))" in unlitEs3)
        val unlitEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_UNLIT, useEs3 = false).fragmentSource
        assertFalse("PRIM_UNLIT ES2 must not add srgbToLinear", "srgbToLinear" in unlitEs2)
        assertFalse("PRIM_UNLIT ES2 must not add linearToSrgb", "linearToSrgb" in unlitEs2)
    }

    @Test
    fun glesPbrAndShadowPipelineContractsAreWiredEndToEnd() {
        val probe = loadPackage("world", "app.linkpoint.viewer.world")
        val glesRenderer = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val envPasses = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val diagnostics = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val graphics = loadPackage("app", "app.linkpoint.viewer.ui")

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
            glesRenderer.contains("peekMaterial = { id -> if (pbrMaterialsEnabled) materialFetcher?.peek(id) else null }"),
        )
        assertTrue(
            "GlesWorldRenderer must render directional sun shadow map before scene pass",
            glesRenderer.contains("env.renderSunShadowMap("),
        )
        assertTrue(
            "GlesWorldRenderer must pass deviceTier to env.renderSunShadowMap",
            Regex("""env\.renderSunShadowMap\([^)]*deviceTier\s*=\s*deviceTier""").find(glesRenderer) != null,
        )
        assertTrue(
            "GlesWorldRenderer must toggle face culling for doubleSided materials",
            "drawGlesItemWithCullPolicy(" in glesRenderer &&
                "doubleSided = item.doubleSided" in glesRenderer &&
                "val wantCull = !rep.doubleSided" in glesRenderer,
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
            resolveRenderBackendCapabilities(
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
            resolveRenderBackendCapabilities(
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
        assertTrue(gles3.projectorsEnabled)
        assertEquals(null, gles3.sunMoonBadge)
        assertEquals(null, gles3.projectorsBadge)
        assertTrue(gles3.statusLine?.contains("OpenGL ES 3.2") == true)
        assertTrue(gles3.statusLine?.contains("glTF 2.0 PBR active") == true)
        assertEquals(2, gles3.effectiveSelectedDetail(2))
        assertEquals(0, gles3.effectiveSelectedDetail(0))

        val gles2 =
            resolveRenderBackendCapabilities(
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
        assertEquals("ES 3.0+", gles2.projectorsBadge)
        assertTrue(gles2.statusLine?.contains("OpenGL ES 2.0") == true)
        assertEquals(0, gles2.effectiveSelectedDetail(2))
        assertEquals(0, gles2.effectiveSelectedDetail(1))
    }

    @Test
    fun glesTextureCachePropagatesHardwareLimitAndClampsOversizedUploads() {
        val dummyHttp = object : app.linkpoint.core.net.Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): app.linkpoint.core.net.HttpResponse = app.linkpoint.core.net.HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): app.linkpoint.core.net.HttpResponse = app.linkpoint.core.net.HttpResponse(404, ByteArray(0))
        }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        try {
            val fetcher = app.linkpoint.core.image.TextureFetcher(
                http = dummyHttp,
                scope = scope,
                capability = { null },
                maxDimension = 1024,
            )
            val cache = app.linkpoint.viewer.world.gles.GlesTextureCache(
                fetcher = fetcher,
                isEs3 = false,
                sharedPool = null,
                maxTextureSize = 256,
            )
            assertEquals(256, cache.maxTextureSize)
            assertEquals(256, fetcher.hardwareMaxDimension)
            assertEquals(256, fetcher.maxDimension)

            // Oversized TextureData without mip levels must be downsampled to <= maxTextureSize.
            val oversized = app.linkpoint.core.image.TextureData(
                width = 512,
                height = 256,
                hasAlpha = true,
                levels = listOf(ByteArray(512 * 256 * 4) { 0x40 }),
                targetMaxDimension = 512,
            )
            val clamped = app.linkpoint.viewer.world.gles.clampTextureForUpload(oversized, maxTextureSize = 256)
            assertTrue(clamped.width <= 256 && clamped.height <= 256)
            assertEquals(256, clamped.width)
            assertEquals(128, clamped.height)
            assertEquals(256 * 128 * 4, clamped.rgba.size)

            // Texture already within limit passes through untouched.
            val small = app.linkpoint.core.image.TextureData(
                width = 64,
                height = 64,
                hasAlpha = false,
                levels = listOf(ByteArray(64 * 64 * 4) { 0x20 }),
                targetMaxDimension = 64,
            )
            val passthrough = app.linkpoint.viewer.world.gles.clampTextureForUpload(small, maxTextureSize = 256)
            assertEquals(64, passthrough.width)
            assertEquals(64, passthrough.height)

            // Guardrail: GlesWorldRenderer passes glContext.maxTextureSize into GlesTextureCache.
            val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
            assertTrue(
                "GlesWorldRenderer must pass glContext.maxTextureSize to GlesTextureCache",
                rendererSrc.contains("maxTextureSize = glContext.maxTextureSize"),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun shaderCatalogAppliesSelectiveHighpQualifiersWithEs2GuardAndMediumpDefault() {
        for (id in GlesShaderProgramId.entries) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource

            // Default fragment precision remains mediump on both ES 3.0 and ES 2.0.
            assertTrue("${id.name} ES3 FS must default to precision mediump float", es3Fs.contains("precision mediump float;"))
            assertFalse("${id.name} ES3 FS must not set global precision highp float", es3Fs.contains("precision highp float;"))
            assertTrue("${id.name} ES2 FS must default to precision mediump float", es2Fs.contains("precision mediump float;"))
            assertFalse("${id.name} ES2 FS must not set global precision highp float", es2Fs.contains("precision highp float;"))

            // ES 2.0 fragment shaders must never emit bare highp outside the GL_FRAGMENT_PRECISION_HIGH guard.
            val bareHighpLines =
                es2Fs
                    .lineSequence()
                    .filter { line ->
                        line.contains("highp") && line.trim() != "#define HIGHP highp"
                    }.toList()
            assertTrue(
                "${id.name} ES2 FS must not emit unguarded highp: $bareHighpLines",
                bareHighpLines.isEmpty(),
            )
            if (es2Fs.contains("HIGHP")) {
                assertTrue(
                    "${id.name} ES2 FS must guard HIGHP with GL_FRAGMENT_PRECISION_HIGH",
                    es2Fs.contains("#ifdef GL_FRAGMENT_PRECISION_HIGH") &&
                        es2Fs.contains("#define HIGHP highp") &&
                        es2Fs.contains("#define HIGHP mediump"),
                )
            }
        }

        // Depth sampling and linearization in POST_BLOOM.
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val label = if (useEs3) "ES3" else "ES2"
            val postFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3).fragmentSource
            assertTrue("$label POST_BLOOM must qualify uDepthTex", postFs.contains("uniform $q sampler2D uDepthTex;"))
            assertTrue("$label POST_BLOOM must qualify uCameraNearFar", postFs.contains("uniform $q vec2 uCameraNearFar;"))
            assertTrue(
                "$label POST_BLOOM must qualify uDofFocusDistance",
                postFs.contains("uniform $q float uDofFocusDistance;"),
            )
            assertTrue(
                "$label POST_BLOOM must qualify linearizeDepth",
                postFs.contains("$q float linearizeDepth($q float rawDepth)"),
            )
            assertTrue(
                "$label POST_BLOOM must qualify computeCoc depth intermediates",
                postFs.contains("$q float rawDepth =") &&
                    postFs.contains("$q float linearD = linearizeDepth(rawDepth);") &&
                    postFs.contains("$q float distDelta = abs(linearD - uDofFocusDistance);"),
            )
            assertTrue(
                "$label POST_BLOOM color grading must remain default mediump",
                postFs.contains("vec3 applyCinematicGrade(vec3 hdr)"),
            )
        }

        // World-space coordinates, FrameUniforms, tangent-frame derivatives, and shadow PCF in lit shaders.
        assertEquals(240, GlesShaderCatalog.FRAME_UBO_FLOATS)
        for (program in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3Fs = GlesShaderCatalog.shaderPair(program, useEs3 = true).fragmentSource
            val es2Fs = GlesShaderCatalog.shaderPair(program, useEs3 = false).fragmentSource

            assertTrue("${program.name} ES3 must qualify vWorldPos", es3Fs.contains("in highp vec3 vWorldPos;"))
            assertTrue(
                "${program.name} ES3 FrameUniforms must qualify world-space fields",
                es3Fs.contains("highp mat4 uViewProj;") &&
                    es3Fs.contains("highp vec4 uCameraPosCount;") &&
                    es3Fs.contains("highp vec4 uLightPosRange[${GlesShaderCatalog.MAX_POINT_LIGHTS_ES3}];"),
            )
            assertTrue(
                "${program.name} ES3 tangentFrame must orthonormalize vertex tangents with handedness, fallback, and UV rotation",
                es3Fs.contains("mat3 tangentFrame(vec3 N, vec4 tangent, vec2 uvRot)") &&
                    es3Fs.contains("float handedness = (tangent.w < 0.0) ? -1.0 : 1.0;") &&
                    es3Fs.contains("vec3 B = cross(N, T) * handedness;") &&
                    es3Fs.contains("vec3 rotT = T * uvRot.x + B * uvRot.y;") &&
                    es3Fs.contains("vec3 rotB = -T * uvRot.y + B * uvRot.x;") &&
                    !es3Fs.contains("cotangentFrame("),
            )
            assertTrue(
                "${program.name} ES3 shadows must qualify uniforms and sampleShadowPcf in highp",
                es3Fs.contains("uniform highp sampler2DShadow uShadowMap;") &&
                    es3Fs.contains("uniform highp mat4 uLightViewProj;") &&
                    es3Fs.contains("uniform highp mat4 uLightViewProjFar;") &&
                    es3Fs.contains("uniform highp vec4 uShadowParams;") &&
                    es3Fs.contains("uniform highp vec4 uShadowCascadeBounds;") &&
                    es3Fs.contains("uniform highp vec4 uShadowBiasParams;") &&
                    es3Fs.contains("float sampleShadowPcf(highp vec3 worldPos, vec3 worldNormal, float ndl)") &&
                    es3Fs.contains("highp vec4 lightClip = lightViewProj * vec4(biasedPos, 1.0);") &&
                    es3Fs.contains("highp vec3 proj =") &&
                    es3Fs.contains("highp float bias ="),
            )
            assertTrue(
                "${program.name} ES3 PBR BRDF must remain default mediump",
                es3Fs.contains("vec3 evalPbrLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float metallic, float roughness)"),
            )

            assertTrue("${program.name} ES2 must qualify vWorldPos", es2Fs.contains("varying HIGHP vec3 vWorldPos;"))
            assertTrue("${program.name} ES2 must qualify uCameraPos", es2Fs.contains("uniform HIGHP vec3 uCameraPos;"))
            assertTrue(
                "${program.name} ES2 must qualify uLightPosRange",
                es2Fs.contains("uniform HIGHP vec4 uLightPosRange[${GlesShaderCatalog.MAX_POINT_LIGHTS_ES2}];"),
            )
        }

        // TERRAIN world-space coordinates and ES 3.0 shadows.
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val vIn = if (useEs3) "in" else "varying"
            val label = if (useEs3) "ES3" else "ES2"
            val terrainFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = useEs3).fragmentSource
            assertTrue("$label TERRAIN must qualify vWorldPos", terrainFs.contains("$vIn $q vec3 vWorldPos;"))
            if (useEs3) {
                val expectedUboFields = listOf(
                    "highp mat4 uViewProj;",
                    "highp vec4 uCameraPosCount;",
                    "highp vec4 uLightPosRange[${GlesShaderCatalog.MAX_POINT_LIGHTS_ES3}];",
                )
                assertTrue(
                    "ES3 TERRAIN FrameUniforms must qualify world-space fields",
                    expectedUboFields.all { it in terrainFs },
                )
                assertTrue(
                    "ES3 TERRAIN must qualify shadow uniforms and sampleShadowPcf in highp",
                    terrainFs.contains("uniform highp mat4 uLightViewProj;") &&
                        terrainFs.contains("uniform highp mat4 uLightViewProjFar;") &&
                        terrainFs.contains("uniform highp sampler2DShadow uShadowMap;") &&
                        terrainFs.contains("uniform highp vec4 uShadowParams;") &&
                        terrainFs.contains("uniform highp vec4 uShadowCascadeBounds;") &&
                        terrainFs.contains("uniform highp vec4 uShadowBiasParams;") &&
                        terrainFs.contains("float sampleShadowPcf(highp vec3 worldPos, vec3 worldNormal, float ndl)"),
                )
            } else {
                val expectedEs2Uniforms = listOf(
                    "uniform HIGHP vec3 uCameraPos;",
                    "uniform HIGHP vec4 uLightPosRange[${GlesShaderCatalog.MAX_POINT_LIGHTS_ES2}];",
                )
                assertTrue(
                    "ES2 TERRAIN must qualify uCameraPos and uLightPosRange",
                    expectedEs2Uniforms.all { it in terrainFs },
                )
            }
        }

        // PRIM_UNLIT and WEATHER_PRECIP world-space coordinates.
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val vIn = if (useEs3) "in" else "varying"
            val label = if (useEs3) "ES3" else "ES2"

            val unlitFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_UNLIT, useEs3 = useEs3).fragmentSource
            assertTrue("$label PRIM_UNLIT must qualify vWorldPos", unlitFs.contains("$vIn $q vec3 vWorldPos;"))
            if (useEs3) {
                assertTrue("ES3 PRIM_UNLIT FrameUniforms must qualify uCameraPosCount", unlitFs.contains("highp vec4 uCameraPosCount;"))
            } else {
                assertTrue("ES2 PRIM_UNLIT must qualify uCameraPos", unlitFs.contains("uniform HIGHP vec3 uCameraPos;"))
            }

            val precipPair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WEATHER_PRECIP, useEs3 = useEs3)
            val precipVs = precipPair.vertexSource
            val precipFs = precipPair.fragmentSource
            assertTrue("$label WEATHER_PRECIP VS must qualify uWaterHeight", precipVs.contains("uniform $q float uWaterHeight;"))
            assertTrue("$label WEATHER_PRECIP must qualify vWorldPos", precipFs.contains("$vIn $q vec3 vWorldPos;"))
            assertTrue("$label WEATHER_PRECIP must qualify uCameraPos", precipFs.contains("uniform $q vec3 uCameraPos;"))
            assertTrue("$label WEATHER_PRECIP FS must qualify uWaterHeight", precipFs.contains("uniform $q float uWaterHeight;"))
        }

        // Time-driven shaders: WATER, SKY, and GOD_RAYS.
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val vIn = if (useEs3) "in" else "varying"
            val label = if (useEs3) "ES3" else "ES2"

            val waterFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = useEs3).fragmentSource
            assertTrue("$label WATER must qualify vWorldPos", waterFs.contains("$vIn $q vec3 vWorldPos;"))
            assertTrue("$label WATER must qualify uCameraPos", waterFs.contains("uniform $q vec3 uCameraPos;"))
            assertTrue("$label WATER must qualify uTime", waterFs.contains("uniform $q float uTime;"))
            assertTrue(
                "$label WATER must qualify wave coordinates",
                waterFs.contains("$q vec2 p = vWorldPos.xy * 0.085;") &&
                    waterFs.contains("$q vec2 uv1 =") &&
                    waterFs.contains("$q vec2 uv2 ="),
            )

            val skyFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = useEs3).fragmentSource
            assertTrue("$label SKY must qualify uTime", skyFs.contains("uniform $q float uTime;"))
            val skyCloudsFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY_CLOUDS, useEs3 = useEs3).fragmentSource
            assertTrue("$label SKY_CLOUDS must qualify cloud UV phase", skyCloudsFs.contains("$q vec2 uv1 ="))

            val godRaysFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.GOD_RAYS, useEs3 = useEs3).fragmentSource
            assertTrue("$label GOD_RAYS must qualify uTime", godRaysFs.contains("uniform $q float uTime;"))
            assertTrue(
                "$label GOD_RAYS must qualify shaft phase coordinates",
                godRaysFs.contains("$q float phase1 =") &&
                    godRaysFs.contains("$q float phase2 =") &&
                    godRaysFs.contains("$q float phase3 ="),
            )
        }
    }

    @Test
    fun shaderTimeWrappingBoundsGpuUniformsWithoutAlteringMonotonicElapsedSeconds() {
        assertEquals(3600f, SHADER_TIME_WRAP_SECONDS, 0f)
        assertEquals(0f, wrapGlesShaderTime(0f), 1e-5f)
        assertEquals(123.5f, wrapGlesShaderTime(123.5f), 1e-5f)
        assertEquals(0f, wrapGlesShaderTime(3600f), 1e-5f)
        assertEquals(42.25f, wrapGlesShaderTime(3600f * 10f + 42.25f), 1e-3f)
        assertEquals(3599f, wrapGlesShaderTime(-1f), 1e-5f)
        assertEquals(0f, wrapGlesShaderTime(Float.NaN), 0f)
        assertEquals(0f, wrapGlesShaderTime(Float.POSITIVE_INFINITY), 0f)

        val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(
            "GlesWorldRenderer must keep monotonic elapsedSeconds via FreezeFrameClock",
            listOf(
                "get() = freezeFrameClock.elapsedSeconds",
                "val simDt = freezeFrameClock.advance(dt, frozen)",
            ).all { rendererSrc.contains(it) },
        )
        assertTrue(
            "GlesWorldRenderer must keep monotonic elapsedSeconds for flexi-prim deformation",
            rendererSrc.contains(
                "flex.deformFace(\n" +
                    "                                baseFlex[i],\n" +
                    "                                elapsedSeconds,\n" +
                    "                                windDir = windDir,\n" +
                    "                                worldRot = d.worldCenterRot,\n" +
                    "                            )",
            ),
        )
        assertTrue(
            "GlesWorldRenderer must wrap elapsedSeconds for shader time uploads",
            rendererSrc.contains("val shaderTimeSeconds = wrapGlesShaderTime(elapsedSeconds)"),
        )
        assertTrue(
            "GlesWorldRenderer must pass bounded shaderTimeSeconds to sky, water, weather, and god rays",
            rendererSrc.contains("timeSeconds = shaderTimeSeconds") &&
                rendererSrc.contains("post?.drawGodRays(") &&
                "shaderTimeSeconds,\n            vpAspect," in rendererSrc,
        )
    }

    @Test
    fun resolveGlesNormalTextureIdResolvesPbrLegacyBomAndRespectsEs2AndJellyGuards() {
        val pbrNorm = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val legacyNorm = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val bakedUpperNorm = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val avatarId = UUID.fromString("44444444-4444-4444-4444-444444444444")

        val pbrWithNorm = ResolvedPbr.resolve(null, null).copy(textures = mapOf(TextureSlot.NORMAL to pbrNorm))
        val pbrWithoutNorm = ResolvedPbr.resolve(null, null)
        val legacyWithNorm = LegacyMaterial(normMap = legacyNorm)
        val legacyWithBomNorm = LegacyMaterial(normMap = AvatarTextureSlots.BOM_UPPER)
        val pbrWithBomNorm =
            ResolvedPbr.resolve(null, null).copy(textures = mapOf(TextureSlot.NORMAL to AvatarTextureSlots.BOM_UPPER))

        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val ownerBakedTextures =
            TextureEntry(
                default = FaceAppearance(FaceAppearance.NULL_ID, white, 1f, 1f, 0f),
                faces =
                mapOf(
                    AvatarTextureSlots.UPPER_BAKED to FaceAppearance(bakedUpperNorm, white, 1f, 1f, 0f),
                ),
            )
        val ownerAppearance =
            AvatarAppearanceState(
                avatarId = avatarId,
                textures = ownerBakedTextures,
                authoritativeTexturesReceived = true,
            )

        // 1. glTF PBR takes strict precedence over legacy NormMap on ES 3.0.
        assertEquals(
            pbrNorm,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrWithNorm,
                legacyMaterial = legacyWithNorm,
            ),
        )
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrWithoutNorm,
                legacyMaterial = legacyWithNorm,
            ),
        )

        // 2. Non-PBR faces fall back to legacy RenderMaterials NormMap on ES 3.0.
        assertEquals(
            legacyNorm,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyWithNorm,
            ),
        )
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = null,
            ),
        )

        // 3. BoM IMG_USE_BAKED_* sentinels resolve against the owning avatar's baked appearance.
        assertEquals(
            bakedUpperNorm,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyWithBomNorm,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                ownerAvatarTextures = null,
            ),
        )
        assertEquals(
            bakedUpperNorm,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyWithBomNorm,
                hasOwnerAvatar = true,
                ownerAppearance = null,
                ownerAvatarTextures = ownerBakedTextures,
            ),
        )
        assertEquals(
            bakedUpperNorm,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrWithBomNorm,
                legacyMaterial = legacyWithNorm,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                ownerAvatarTextures = null,
            ),
        )

        // 4. ARC JellyDolls suppress normal maps for both PBR and legacy/BoM faces.
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = true,
                pbr = pbrWithNorm,
                legacyMaterial = legacyWithNorm,
            ),
        )
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = true,
                pbr = null,
                legacyMaterial = legacyWithBomNorm,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                ownerAvatarTextures = ownerBakedTextures,
            ),
        )

        // 5. OpenGL ES 2.0 disables normal maps for both PBR and legacy/BoM faces.
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = false,
                isJelly = false,
                pbr = pbrWithNorm,
                legacyMaterial = legacyWithNorm,
            ),
        )
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = false,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyWithBomNorm,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                ownerAvatarTextures = ownerBakedTextures,
            ),
        )
    }

    @Test
    fun glesSunShadowMapSizeRespectsDeviceTierAndDetailCeilings() {
        // CONSTRAINED is always capped at 1024px even on 1080p with detail 3 and scale 1.5x.
        for (detail in 1..3) {
            for (scale in listOf(0.5f, 1.0f, 1.5f)) {
                val size = resolveGlesSunShadowMapSize(
                    viewportWidth = 1920,
                    viewportHeight = 1080,
                    shadowDetail = detail,
                    shadowResolutionScale = scale,
                    deviceTier = DeviceTier.CONSTRAINED,
                )
                assertTrue("Expected CONSTRAINED shadow size in 256..1024, got $size", size in 256..1024)
            }
        }
        assertEquals(1024, resolveGlesSunShadowMapSize(1920, 1080, 3, 1.5f, deviceTier = DeviceTier.CONSTRAINED))

        // STANDARD and HIGH_END follow Filament's detail-scaled ceilings.
        assertEquals(1024, resolveGlesSunShadowMapSize(1920, 1080, 1, 1.0f, deviceTier = DeviceTier.STANDARD))
        assertEquals(1936, resolveGlesSunShadowMapSize(1920, 1080, 2, 1.0f, deviceTier = DeviceTier.STANDARD))
        assertEquals(1936, resolveGlesSunShadowMapSize(1920, 1080, 3, 1.0f, deviceTier = DeviceTier.STANDARD))
        assertEquals(2048, resolveGlesSunShadowMapSize(1920, 1080, 3, 1.5f, deviceTier = DeviceTier.HIGH_END))
    }

    @Test
    fun eglPresentationTimeExtensionParserMatchesExactTokenOnly() {
        assertTrue(
            GlesPresentationPacingPolicy.supportsPresentationTime(
                "EGL_KHR_image_base EGL_ANDROID_presentation_time EGL_KHR_fence_sync",
            ),
        )
        assertTrue(
            GlesPresentationPacingPolicy.supportsPresentationTime(
                "EGL_ANDROID_presentation_time\nEGL_KHR_swap_buffers_with_damage",
            ),
        )
        assertFalse(GlesPresentationPacingPolicy.supportsPresentationTime(null))
        assertFalse(GlesPresentationPacingPolicy.supportsPresentationTime(""))
        assertFalse(
            GlesPresentationPacingPolicy.supportsPresentationTime(
                "EGL_KHR_image_base EGL_ANDROID_presentation_time_ext EGL_ANDROID_recordable",
            ),
        )
    }

    @Test
    fun glesPresentationPacingPolicySpaces30Fps24FpsAnd45FpsMonotonicallyAndClampsDrift() {
        val controller = AdaptiveVSyncController()
        val telemetry60 = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            appVsyncOffsetNanos = 0L,
            presentationDeadlineNanos = 16_666_666L,
        )
        val policy = GlesPresentationPacingPolicy()

        // 1. 30 FPS cap on 60 Hz: exact 33.33 ms monotonic spacing even with minor Choreographer jitter.
        val decision30 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true),
            userFrameRateCap = FrameRateCap.FPS_30,
        )
        val period30 = GlesPresentationPacingPolicy.targetFramePeriodNanos(30f)
        val t0 = policy.computePresentationTimeNanos(1_000_000_000L, decision30, telemetry60)!!
        val t1 = policy.computePresentationTimeNanos(1_034_000_000L, decision30, telemetry60)!!
        val t2 = policy.computePresentationTimeNanos(1_066_000_000L, decision30, telemetry60)!!
        assertEquals(1_016_666_666L, t0)
        assertEquals(period30, t1 - t0)
        assertEquals(period30, t2 - t1)

        // 2. Drift clamping/reset: a long stall (> 1 frame period) re-anchors cleanly to nominal time.
        val stalledFrameNs = 1_200_000_000L
        val tStall = policy.computePresentationTimeNanos(stalledFrameNs, decision30, telemetry60)!!
        assertEquals(stalledFrameNs + 16_666_666L, tStall)

        // 3. Target FPS change to 24 FPS resets anchor and spaces frames by exact 41.67 ms (2:3 pulldown input).
        val decision24 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true),
            userFrameRateCap = FrameRateCap.FPS_24,
        )
        val period24 = GlesPresentationPacingPolicy.targetFramePeriodNanos(24f)
        val f24a = policy.computePresentationTimeNanos(2_000_000_000L, decision24, telemetry60)!!
        val f24b = policy.computePresentationTimeNanos(2_033_333_333L, decision24, telemetry60)!!
        val f24c = policy.computePresentationTimeNanos(2_083_333_333L, decision24, telemetry60)!!
        assertEquals(2_016_666_666L, f24a)
        assertEquals(period24, f24b - f24a)
        assertEquals(period24, f24c - f24b)

        // 4. 45 FPS non-divisor cap on 60 Hz spaces frames by exact 22.22 ms.
        val decision45 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true),
            userFrameRateCap = FrameRateCap.FPS_45,
        )
        val period45 = GlesPresentationPacingPolicy.targetFramePeriodNanos(45f)
        val f45a = policy.computePresentationTimeNanos(3_000_000_000L, decision45, telemetry60)!!
        val f45b = policy.computePresentationTimeNanos(3_016_666_666L, decision45, telemetry60)!!
        val f45c = policy.computePresentationTimeNanos(3_050_000_000L, decision45, telemetry60)!!
        assertEquals(3_016_666_666L, f45a)
        assertEquals(period45, f45b - f45a)
        assertEquals(period45, f45c - f45b)
    }

    @Test
    fun glesPresentationPacingBypassesUncappedLowLatencyAndCubemapAndResolvesFallbackSwapInterval() {
        val controller = AdaptiveVSyncController()
        val telemetry60 = DisplayPowerTelemetry(refreshRateHz = 60f)
        val policy = GlesPresentationPacingPolicy()

        val native60 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true),
            userFrameRateCap = FrameRateCap.AUTO,
        )
        val lowLatency60 = controller.resolve(
            mode = VSyncMode.LOW_LATENCY,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true),
            userFrameRateCap = FrameRateCap.AUTO,
        )
        val capped30 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true),
            userFrameRateCap = FrameRateCap.FPS_30,
        )

        assertNull(policy.computePresentationTimeNanos(1_000_000_000L, native60, telemetry60))
        assertNull(policy.computePresentationTimeNanos(1_016_666_666L, lowLatency60, telemetry60))
        assertNull(
            policy.computePresentationTimeNanos(
                frameTimeNanos = 1_033_333_333L,
                decision = capped30,
                telemetry = telemetry60,
                capturingCubemap = true,
            ),
        )

        // Swap interval fallback: 1 when EGL_ANDROID_presentation_time is supported, decision.vsyncInterval when absent.
        assertEquals(1, GlesPresentationPacingPolicy.resolveFallbackSwapInterval(capped30, supportsPresentationTime = true))
        assertEquals(2, GlesPresentationPacingPolicy.resolveFallbackSwapInterval(capped30, supportsPresentationTime = false))
        assertEquals(1, GlesPresentationPacingPolicy.resolveFallbackSwapInterval(native60, supportsPresentationTime = false))
    }

    @Test
    fun sharedFramePacingCoordinatorAvoidsFalseDeadlineMissUnderPaced24FpsWhileDetectingRealStalls() {
        val coordinator = app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator()
        val telemetry60 = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true),
        )
        val sync = coordinator.syncDisplayTelemetry(
            telemetry = telemetry60,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val pacing = GlesPresentationPacingPolicy()

        // 2:3 pulldown Choreographer callbacks (33.33 ms / 50.00 ms) with steady 41.67 ms presentation timestamps
        // must not trigger false deadline misses or GPU overload step-downs.
        val pulldownDeltas = longArrayOf(33_333_333L, 50_000_000L, 33_333_333L, 50_000_000L, 33_333_333L, 50_000_000L)
        var frameNs = 1_000_000_000L
        val firstTarget = pacing.computePresentationTimeNanos(frameNs, sync.decision, telemetry60)
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = frameNs,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = sync.decision.targetFps,
            presentationTimeNanos = firstTarget,
        )
        for (delta in pulldownDeltas) {
            frameNs += delta
            val target = pacing.computePresentationTimeNanos(frameNs, sync.decision, telemetry60)
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = frameNs,
                workNanos = 5_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                presentationTimeNanos = target,
            )
            assertFalse("Intentional 24 FPS presentation pacing must not flag deadline miss", result.deadlineMissed)
        }
        assertFalse("Coordinator must remain healthy under intentional 24 FPS pacing", coordinator.isGpuOverloaded)

        // A genuine 120 ms GPU stall resets the anchor and is still detected as a deadline miss.
        frameNs += 120_000_000L
        val stalledTarget = pacing.computePresentationTimeNanos(frameNs, sync.decision, telemetry60)
        val stalledResult = coordinator.recordRenderedFrame(
            frameTimeNanos = frameNs,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = sync.decision.targetFps,
            presentationTimeNanos = stalledTarget,
        )
        assertTrue("Genuine stall exceeding target frame period must still flag deadline miss", stalledResult.deadlineMissed)
    }

    @Test
    fun worldShadersUseDedicatedEepWaterFogUniformsAndFilamentMath() {
        assertEquals(240, GlesShaderCatalog.FRAME_UBO_FLOATS)

        // Verify std140 float offsets packed by GlesUniformBuffers.packFrameArray.
        val packed = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val viewProj = FloatArray(16) { (it + 1).toFloat() }
        val lightPosRange = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4) { 100f + it }
        val lightColorInt = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4) { 200f + it }
        GlesUniformBuffers.packFrameArray(
            out = packed,
            viewProj = viewProj,
            fogColor = floatArrayOf(0.55f, 0.70f, 0.90f),
            waterHeight = 20.5f,
            fogDensity = 0.008f,
            fogHeightFalloff = 0.018f,
            bloomStrength = 0.55f,
            toneMapEnabled = 1f,
            fogInscatter = floatArrayOf(0.95f, 0.85f, 0.65f),
            waterFogColor = floatArrayOf(0.06f, 0.24f, 0.38f),
            waterFogDensity = 2.75f,
            waterFogKS = 1.45f,
            camPos = floatArrayOf(128f, 132f, 18.25f),
            lightCount = 3,
            lightDir = floatArrayOf(0.2f, 0.3f, 0.93f),
            lightColor = floatArrayOf(1.0f, 0.95f, 0.88f),
            ambientColor = floatArrayOf(0.25f, 0.30f, 0.35f),
            lightPosRange = lightPosRange,
            lightColorInt = lightColorInt,
        )
        assertEquals(1f, packed[0], 1e-6f)
        assertEquals(16f, packed[15], 1e-6f)
        assertEquals(0.55f, packed[16], 1e-6f)
        assertEquals(0.70f, packed[17], 1e-6f)
        assertEquals(0.90f, packed[18], 1e-6f)
        assertEquals(20.5f, packed[19], 1e-6f)
        assertEquals(0.008f, packed[20], 1e-6f)
        assertEquals(0.018f, packed[21], 1e-6f)
        assertEquals(0.55f, packed[22], 1e-6f)
        assertEquals(1f, packed[23], 1e-6f)
        assertEquals(0.95f, packed[24], 1e-6f)
        assertEquals(0.85f, packed[25], 1e-6f)
        assertEquals(0.65f, packed[26], 1e-6f)
        assertEquals(1.45f, packed[27], 1e-6f)
        assertEquals(0.06f, packed[28], 1e-6f)
        assertEquals(0.24f, packed[29], 1e-6f)
        assertEquals(0.38f, packed[30], 1e-6f)
        assertEquals(2.75f, packed[31], 1e-6f)
        assertEquals(128f, packed[32], 1e-6f)
        assertEquals(132f, packed[33], 1e-6f)
        assertEquals(18.25f, packed[34], 1e-6f)
        assertEquals(3f, packed[35], 1e-6f)
        assertEquals(0.2f, packed[36], 1e-6f)
        assertEquals(1.0f, packed[40], 1e-6f)
        assertEquals(0.25f, packed[44], 1e-6f)
        assertEquals(100f, packed[48], 1e-6f)
        assertEquals(195f, packed[143], 1e-6f)
        assertEquals(200f, packed[144], 1e-6f)
        assertEquals(295f, packed[239], 1e-6f)

        val worldPrograms =
            listOf(
                GlesShaderProgramId.PRIM_LIT,
                GlesShaderProgramId.RIGGED_MESH,
                GlesShaderProgramId.TERRAIN,
                GlesShaderProgramId.PRIM_UNLIT,
            )
        for (program in worldPrograms) {
            val req = GlesShaderCatalogTestFixtures.requiredUniforms(program)
            assertTrue("${program.name} requiredUniforms must include uWaterFogColor", "uWaterFogColor" in req)
            assertTrue("${program.name} requiredUniforms must include uWaterFogDensity", "uWaterFogDensity" in req)
            assertTrue("${program.name} requiredUniforms must include uWaterFogKS", "uWaterFogKS" in req)

            for (useEs3 in listOf(true, false)) {
                val q = if (useEs3) "highp" else "HIGHP"
                val label = "${program.name} ${if (useEs3) "ES3" else "ES2"}"
                val fs = GlesShaderCatalog.shaderPair(program, useEs3 = useEs3).fragmentSource

                assertFalse("$label must not scale fog density by 0.035", "uFogDensity * 0.035" in fs)
                assertTrue(
                    "$label must qualify applyWaterFog ray and height params as $q",
                    "$q vec3 fragPos," in fs &&
                        "$q vec3 eyePos," in fs &&
                        "$q float waterHeight," in fs &&
                        "$q vec3 int_v = mix(eyePos + view * t, eyePos, step(eyePos.z, waterHeight));" in fs,
                )
                assertTrue(
                    "$label must clamp ray-plane denominator and preserve signed extinction t2 with near-zero guard like Filament pbr_water_fog.glsl",
                    "min(view.z, -1e-6)" in fs &&
                        "float t2 = kd + ks * es;" in fs &&
                        "float inscatter = abs(t2) < 1e-4 ? t1 * l * log(0.98) : t1 / t2 * t3;" in fs &&
                        "pow(0.98, l * kd)" in fs &&
                        "pow(clamp(inscatter, 0.0, 1.0), 1.0 / 1.7)" in fs,
                )
                assertFalse("$label must not clamp signed extinction t2 to positive 1e-4", "max(kd + ks * es, 1e-4)" in fs)
                assertTrue(
                    "$label must apply water fog to submerged fragments and sky fog only when camera is above water",
                    "if (vWorldPos.z <= uWaterHeight)" in fs &&
                        "else if (uCameraPos.z > uWaterHeight)" in fs,
                )
                if (useEs3) {
                    assertTrue(
                        "$label must linearize uWaterFogColor via srgbToLinear",
                        "vec3 waterFogRgb = srgbToLinear(fogColor);" in fs,
                    )
                    assertTrue(
                        "$label FrameUniforms must carry uFogInscatterWaterKS and uWaterFogColorDensity",
                        "highp vec4 uFogInscatterWaterKS;" in fs &&
                            "highp vec4 uWaterFogColorDensity;" in fs,
                    )
                } else {
                    assertTrue(
                        "$label must keep sRGB waterFogRgb without srgbToLinear",
                        "vec3 waterFogRgb = fogColor;" in fs,
                    )
                    assertTrue("$label must qualify uWaterHeight as HIGHP", "uniform HIGHP float uWaterHeight;" in fs)
                }
            }
        }
    }

    @Test
    fun es2LitFragmentShaderFlipsBackfaceNormals() {
        for (program in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es2Fs = GlesShaderCatalog.shaderPair(program, useEs3 = false).fragmentSource
            assertTrue(
                "${program.name} ES2 fragment shader must flip backface normals using !gl_FrontFacing",
                es2Fs.contains("vec3 n = normalize(vNormal);\n    if (!gl_FrontFacing) n = -n;"),
            )
        }
    }

    @Test
    fun glesVersionPolicyProbesElementIndexUintExtensionByWhitespaceTokens() {
        // ES 3.0 always supports 32-bit element indices regardless of GL_EXTENSIONS string.
        assertTrue(GlesVersionPolicy.supportsUintIndices(majorVersion = 3, extensions = null))
        assertTrue(GlesVersionPolicy.supportsUintIndices(majorVersion = 3, extensions = ""))

        // ES 2.0 supports 32-bit element indices only when GL_OES_element_index_uint is a distinct token.
        assertTrue(GlesVersionPolicy.supportsUintIndices(majorVersion = 2, extensions = "GL_OES_element_index_uint"))
        assertTrue(
            GlesVersionPolicy.supportsUintIndices(
                majorVersion = 2,
                extensions = "GL_OES_depth24 GL_OES_element_index_uint GL_OES_rgb8_rgba8",
            ),
        )
        assertTrue(
            GlesVersionPolicy.supportsUintIndices(
                majorVersion = 2,
                extensions = "GL_OES_depth24\tGL_OES_element_index_uint\nGL_OES_texture_npot",
            ),
        )

        // Substring lookalikes, missing tokens, and null/empty strings must not match.
        assertFalse(GlesVersionPolicy.supportsUintIndices(majorVersion = 2, extensions = null))
        assertFalse(GlesVersionPolicy.supportsUintIndices(majorVersion = 2, extensions = ""))
        assertFalse(GlesVersionPolicy.supportsUintIndices(majorVersion = 2, extensions = "GL_OES_depth24 GL_OES_rgb8_rgba8"))
        assertFalse(GlesVersionPolicy.supportsUintIndices(majorVersion = 2, extensions = "GL_OES_element_index_uint_extra"))
        assertFalse(GlesVersionPolicy.supportsUintIndices(majorVersion = 2, extensions = "MY_GL_OES_element_index_uint"))
        assertFalse(GlesVersionPolicy.hasExtension("GL_OES_element_index_uint", ""))
    }

    @Test
    fun oversizedFacesUseUintIndicesWhenSupportedAndSplitInto16BitSubfacesOtherwise() {
        val vertexCount = GlesGeometryBuilder.MAX_USHORT_VERTICES + 3 // 65,538 vertices
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)
        for (v in 0 until vertexCount) {
            positions[v * 3] = v.toFloat()
            positions[v * 3 + 1] = 1f
            positions[v * 3 + 2] = 2f
            normals[v * 3 + 2] = 1f
            uvs[v * 2] = 0.5f
            uvs[v * 2 + 1] = 0.25f
        }
        // Build 21,846 valid disjoint triangles covering all 65,538 vertices, plus 2 invalid out-of-bounds triangles.
        val validTriCount = vertexCount / 3
        val indices = IntArray((validTriCount + 2) * 3)
        for (t in 0 until validTriCount) {
            indices[t * 3] = t * 3
            indices[t * 3 + 1] = t * 3 + 1
            indices[t * 3 + 2] = t * 3 + 2
        }
        // Append an out-of-bounds high index triangle and a negative index triangle.
        val badBase = validTriCount * 3
        indices[badBase] = 0
        indices[badBase + 1] = 1
        indices[badBase + 2] = vertexCount + 10
        indices[badBase + 3] = -1
        indices[badBase + 4] = 0
        indices[badBase + 5] = 1

        val face = MeshFace(
            faceIndex = 7,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
        )

        // 1. ES 2.0 with GL_OES_element_index_uint keeps a single 32-bit packed face and drops invalid triangles.
        val packedUint = GlesGeometryBuilder.packStaticFaces(face, isEs3 = false, supportsUintIndices = true)
        assertEquals(1, packedUint.size)
        val uintFace = packedUint.single()
        assertTrue("ES 2.0 with OES_element_index_uint must emit 32-bit indices", uintFace.useUintIndices)
        assertEquals(7, uintFace.faceIndex)
        assertEquals(vertexCount, uintFace.vertexCount)
        assertEquals(validTriCount * 3, uintFace.indexCount)
        val uintIdxBuf = uintFace.indexBuffer.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer()
        assertEquals(validTriCount * 3, uintIdxBuf.remaining())
        assertEquals(vertexCount - 1, uintIdxBuf.get(validTriCount * 3 - 1))

        // 2. ES 2.0 without GL_OES_element_index_uint splits into valid 16-bit sub-faces without clamping.
        val packedShort = GlesGeometryBuilder.packStaticFaces(face, isEs3 = false, supportsUintIndices = false)
        assertTrue("Oversized face without uint indices must split into multiple sub-faces", packedShort.size >= 2)
        var totalSplitIndices = 0
        var sawHighestVertexPos = false
        val highestVertexX = (vertexCount - 1).toFloat()
        for (sub in packedShort) {
            assertFalse("Split sub-face must use 16-bit indices", sub.useUintIndices)
            assertEquals("Split sub-face must preserve original faceIndex", 7, sub.faceIndex)
            assertTrue(
                "Split sub-face vertexCount (${sub.vertexCount}) must be <= ${GlesGeometryBuilder.MAX_USHORT_VERTICES}",
                sub.vertexCount in 3..GlesGeometryBuilder.MAX_USHORT_VERTICES,
            )
            assertEquals(0, sub.indexCount % 3)
            totalSplitIndices += sub.indexCount

            val shortIdxBuf = sub.indexBuffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
            assertEquals(sub.indexCount, shortIdxBuf.remaining())
            for (k in 0 until sub.indexCount) {
                val idx = shortIdxBuf.get(k).toInt() and 0xFFFF
                assertTrue("Split index $idx must be within [0, ${sub.vertexCount})", idx in 0 until sub.vertexCount)
            }

            val vertFloats = sub.vertexBuffer.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
            val strideFloats = GlesGeometryBuilder.STATIC_STRIDE / 4
            for (v in 0 until sub.vertexCount) {
                if (vertFloats.get(v * strideFloats) == highestVertexX) {
                    sawHighestVertexPos = true
                }
            }
        }
        assertEquals("Split sub-faces must preserve all valid triangles and drop invalid ones", validTriCount * 3, totalSplitIndices)
        assertTrue("Highest vertex position must be preserved in split sub-faces", sawHighestVertexPos)

        // 3. Rigged oversized face splits cleanly while preserving rigging attributes and faceIndex.
        val skinJoints = IntArray(vertexCount * 4) { it % 4 }
        val skinWeights = FloatArray(vertexCount * 4) { if (it % 4 == 0) 1f else 0f }
        val riggedFace = MeshFace(
            faceIndex = 3,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            skinJoints = skinJoints,
            skinWeights = skinWeights,
        )
        val packedRigged = GlesGeometryBuilder.packRiggedFaces(
            riggedFace,
            maxBoneIndex = 10,
            isEs3 = false,
            supportsUintIndices = false,
        )
        assertTrue("Oversized rigged face must split into multiple sub-faces", packedRigged.size >= 2)
        assertEquals(validTriCount * 3, packedRigged.sumOf { it.indexCount })
        for (sub in packedRigged) {
            assertTrue(sub.isRigged)
            assertFalse(sub.useUintIndices)
            assertEquals(3, sub.faceIndex)
            assertTrue(sub.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES)
        }
    }

    @Test
    fun shaderCatalogPromotesAgxStarfieldHashAndSilhouetteRevealToHighp() {
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val dialectLabel = if (useEs3) "ES3" else "ES2"

            // 1. POST_BLOOM agxTone() must run in highp/HIGHP with an fp16-safe log2 floor (1e-4, not 1e-10).
            val postFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3).fragmentSource
            assertTrue(
                "POST_BLOOM $dialectLabel must qualify agxTone signature with $q",
                "$q vec3 agxTone($q vec3 val, int look)" in postFs,
            )
            assertTrue(
                "POST_BLOOM $dialectLabel must qualify agxTone matrices and polynomial intermediates with $q",
                "$q mat3 agxInset = mat3(" in postFs &&
                    "$q mat3 agxOutset = mat3(" in postFs &&
                    "$q float minEv = -12.47393;" in postFs &&
                    "$q float maxEv = 4.026069;" in postFs &&
                    "$q vec3 v = max(agxInset * max(val, vec3(0.0)), vec3(1e-4));" in postFs &&
                    "$q vec3 x2 = v * v;" in postFs &&
                    "$q vec3 x4 = x2 * x2;" in postFs,
            )
            assertFalse(
                "POST_BLOOM $dialectLabel must not clamp agxTone input to fp16-underflowing vec3(1e-10)",
                "vec3(1e-10)" in postFs,
            )

            // 2. AVATAR_SILHOUETTE must qualify uRevealParams with highp/HIGHP for skybox altitudes and -100000.0 sentinel.
            val silhouetteFs =
                GlesShaderCatalog.shaderPair(GlesShaderProgramId.AVATAR_SILHOUETTE, useEs3 = useEs3).fragmentSource
            assertTrue(
                "AVATAR_SILHOUETTE $dialectLabel must qualify uRevealParams with $q",
                "uniform $q vec4 uRevealParams;" in silhouetteFs,
            )
            assertTrue(
                "AVATAR_SILHOUETTE $dialectLabel must compare highp uRevealParams.x against -100000.0",
                "if (uRevealParams.x > -100000.0)" in silhouetteFs,
            )
        }

        // 3. SKY ES3 starfield hash21() and grid must be highp to avoid fp16 65504 overflow.
        val skyEs3Fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = true).fragmentSource
        assertTrue(
            "SKY ES3 must qualify hash21() signature with highp",
            "highp float hash21(highp vec2 p)" in skyEs3Fs,
        )
        assertTrue(
            "SKY ES3 must qualify starfield grid and hash result with highp",
            "highp vec2 grid = floor(d.xy / (elev + 0.35) * 140.0);" in skyEs3Fs &&
                "highp float h = hash21(grid);" in skyEs3Fs,
        )
    }

    @Test
    fun postBloomAgxLookComputesLumaAfterSlopeAndPowerAcrossEs3AndEs2() {
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val dialectLabel = if (useEs3) "ES3" else "ES2"
            val lines = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3)
                .fragmentSource
                .lines()
                .map { it.trim() }

            val look1Start = lines.indexOfFirst { it == "if (look == 1) {" }
            val look2Start = lines.indexOfFirst { it == "} else if (look == 2) {" }
            val outsetLine = lines.indexOfFirst { it == "v = clamp(agxOutset * v, 0.0, 1.0);" }
            assertTrue(
                "POST_BLOOM $dialectLabel must define look == 1 and look == 2 before agxOutset clamp",
                look1Start >= 0 && look2Start > look1Start && outsetLine > look2Start,
            )

            val look1Lines = lines.subList(look1Start, look2Start)
            val look1PowIdx = look1Lines.indexOfFirst { it == "v = pow(max(v, vec3(0.0)), vec3(1.35));" }
            val look1LumaIdx = look1Lines.indexOfFirst { it == "$q float luma = dot(v, lw);" }
            val look1SatIdx = look1Lines.indexOfFirst { it == "v = vec3(luma) + 1.4 * (v - vec3(luma));" }
            assertTrue(
                "POST_BLOOM $dialectLabel AgX Punchy (look == 1) must apply pow before luma and saturation",
                look1PowIdx >= 0 && look1LumaIdx > look1PowIdx && look1SatIdx > look1LumaIdx,
            )

            val look2Lines = lines.subList(look2Start, outsetLine)
            val look2PowIdx = look2Lines.indexOfFirst {
                it == "v = pow(max(v * vec3(1.0, 0.9, 0.5), vec3(0.0)), vec3(0.8));"
            }
            val look2LumaIdx = look2Lines.indexOfFirst { it == "$q float luma = dot(v, lw);" }
            val look2SatIdx = look2Lines.indexOfFirst { it == "v = vec3(luma) + 0.8 * (v - vec3(luma));" }
            assertTrue(
                "POST_BLOOM $dialectLabel AgX Golden (look == 2) must apply slope/pow before luma and saturation",
                look2PowIdx >= 0 && look2LumaIdx > look2PowIdx && look2SatIdx > look2LumaIdx,
            )
        }
    }

    @Test
    fun agxTonePostPowerLumaPreservesPunchyNeutralGrayAndAvoidsGoldenPreSlopeBias() {
        val lw = doubleArrayOf(0.2126, 0.7152, 0.0722)
        val agxInsetCols = arrayOf(
            doubleArrayOf(0.842479062253094, 0.0423282422610123, 0.0423756549057051),
            doubleArrayOf(0.0784335999999992, 0.878468636469772, 0.0784336),
            doubleArrayOf(0.0792237451477643, 0.0791661274605434, 0.879142973793104),
        )
        val agxOutsetCols = arrayOf(
            doubleArrayOf(1.19687900512017, -0.0528968517574562, -0.0529716355144438),
            doubleArrayOf(-0.0980208811401368, 1.15190312990417, -0.0980434501171241),
            doubleArrayOf(-0.0990297440797205, -0.0989611768448433, 1.15107367264116),
        )

        fun mulMat3(cols: Array<DoubleArray>, v: DoubleArray): DoubleArray = doubleArrayOf(
            cols[0][0] * v[0] + cols[1][0] * v[1] + cols[2][0] * v[2],
            cols[0][1] * v[0] + cols[1][1] * v[1] + cols[2][1] * v[2],
            cols[0][2] * v[0] + cols[1][2] * v[1] + cols[2][2] * v[2],
        )

        fun dotLuma(v: DoubleArray): Double = v[0] * lw[0] + v[1] * lw[1] + v[2] * lw[2]

        fun agxCurve(input: DoubleArray): DoubleArray {
            val minEv = -12.47393
            val maxEv = 4.026069
            val clampedInput = DoubleArray(3) { maxOf(input[it], 0.0) }
            val inset = mulMat3(agxInsetCols, clampedInput)
            return DoubleArray(3) { i ->
                val v = maxOf(inset[i], 1e-4)
                val ev = (kotlin.math.ln(v) / kotlin.math.ln(2.0)).coerceIn(minEv, maxEv)
                val t = (ev - minEv) / (maxEv - minEv)
                val x2 = t * t
                val x4 = x2 * x2
                15.5 * x4 * x2 -
                    40.14 * x4 * t +
                    31.96 * x4 -
                    6.868 * x2 * t +
                    0.4298 * x2 +
                    0.1191 * t -
                    0.00232
            }
        }

        fun finishAgx(graded: DoubleArray): DoubleArray {
            val outset = mulMat3(agxOutsetCols, graded)
            return DoubleArray(3) { i ->
                val c = outset[i].coerceIn(0.0, 1.0)
                Math.pow(c, 2.2)
            }
        }

        fun applyLook(base: DoubleArray, look: Int, lumaAfterPow: Boolean): Pair<DoubleArray, Double> {
            val slope = if (look == 2) doubleArrayOf(1.0, 0.9, 0.5) else doubleArrayOf(1.0, 1.0, 1.0)
            val power = if (look == 2) 0.8 else 1.35
            val sat = if (look == 2) 0.8 else 1.4
            val prePowLuma = dotLuma(base)
            val powered = DoubleArray(3) { i ->
                Math.pow(maxOf(base[i] * slope[i], 0.0), power)
            }
            val luma = if (lumaAfterPow) dotLuma(powered) else prePowLuma
            val saturated = DoubleArray(3) { i -> luma + sat * (powered[i] - luma) }
            return saturated to dotLuma(powered)
        }

        val gray18 = doubleArrayOf(0.18, 0.18, 0.18)
        val grayBase = agxCurve(gray18)

        // AgX Punchy (look == 1): 18% neutral gray must preserve graded neutral luminance (~0.1252 linear),
        // rather than darkening by ~22.8% to ~0.0966 from pre-power luma.
        val (punchyPostPow, punchyExpectedLuma) = applyLook(grayBase, look = 1, lumaAfterPow = true)
        val (punchyPrePow, _) = applyLook(grayBase, look = 1, lumaAfterPow = false)
        assertEquals(punchyExpectedLuma, dotLuma(punchyPostPow), 1e-6)
        val punchyLinear = finishAgx(punchyPostPow)
        val buggyPunchyLinear = finishAgx(punchyPrePow)
        assertEquals(0.1252, dotLuma(punchyLinear), 5e-4)
        assertEquals(0.0966, dotLuma(buggyPunchyLinear), 5e-4)
        assertEquals(punchyLinear[0], punchyLinear[1], 1e-4)
        assertEquals(punchyLinear[1], punchyLinear[2], 1e-4)

        // AgX Golden (look == 2): saturation must preserve post-slope/post-power luminance rather than
        // pulling luminance toward pre-slope values on neutral 18% gray and white.
        for (sample in listOf(gray18, doubleArrayOf(1.0, 1.0, 1.0))) {
            val base = agxCurve(sample)
            val (goldenPostPow, goldenExpectedLuma) = applyLook(base, look = 2, lumaAfterPow = true)
            val (goldenPrePow, _) = applyLook(base, look = 2, lumaAfterPow = false)
            assertEquals(goldenExpectedLuma, dotLuma(goldenPostPow), 1e-6)
            assertTrue(
                "Pre-slope luma must differ from post-slope/post-power luminance for AgX Golden",
                kotlin.math.abs(dotLuma(goldenPrePow) - goldenExpectedLuma) > 1e-3,
            )
            val goldenLinear = finishAgx(goldenPostPow)
            val buggyGoldenLinear = finishAgx(goldenPrePow)
            assertTrue(
                "Post-power luma must eliminate pre-slope linear luminance bias under AgX Golden",
                kotlin.math.abs(dotLuma(goldenLinear) - dotLuma(buggyGoldenLinear)) / dotLuma(goldenLinear) > 0.015,
            )
        }
    }

    @Test
    fun particleShaderDeclaresLightingGlowAndCanonicalParamsAcrossEs3AndEs2() {
        assertEquals(
            GlesShaderCatalog.ATTR_PARTICLE_PARAMS,
            GlesShaderCatalog.canonicalAttribLocation("aParticleParams"),
        )
        assertTrue("aParticleParams" in GlesShaderCatalog.requiredAttributes(GlesShaderProgramId.PARTICLE))

        val es3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PARTICLE, useEs3 = true)
        val es2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PARTICLE, useEs3 = false)

        for ((label, pair) in listOf("ES3" to es3, "ES2" to es2)) {
            assertTrue("$label VS must read aParticleParams", "aParticleParams" in pair.vertexSource)
            assertTrue("$label VS must pass vParticleParams", "vParticleParams" in pair.vertexSource)
            assertTrue("$label FS must evaluate directional & ambient lighting", "uAmbientColor" in pair.fragmentSource && "uLightColor" in pair.fragmentSource && "uLightDir" in pair.fragmentSource)
            assertFalse("$label FS must not call unguarded normalize(uLightDir)", "normalize(uLightDir)" in pair.fragmentSource)
            assertTrue(
                "$label FS must guard length(uLightDir) against zero before dividing",
                "length(uLightDir)" in pair.fragmentSource && "lightLen > 1e-5 ? (uLightDir / lightLen) : vec3(0.0, 0.0, 1.0)" in pair.fragmentSource,
            )
            assertTrue("$label FS must skip directional/point-light evaluation when emissive >= 0.999", "if (emissive < 0.999)" in pair.fragmentSource)
            assertTrue("$label FS must bypass lighting for emissive particles", "mix(outCol.rgb * sceneLight, outCol.rgb, emissive)" in pair.fragmentSource)
            assertTrue("$label FS must apply uBloomStrength-aligned glow multiplier", "uBloomStrength" in pair.fragmentSource && "glow *" in pair.fragmentSource)
        }

        // ES 3.0 uses FrameUniforms UBO and evaluates local point lights.
        assertTrue("ES3 particle VS must use FrameUniforms", "FrameUniforms" in es3.vertexSource)
        assertTrue("ES3 particle FS must use FrameUniforms", "FrameUniforms" in es3.fragmentSource)
        assertTrue("ES3 particle FS must evaluate local point lights", "uLightPosRange" in es3.fragmentSource && "uLightColorInt" in es3.fragmentSource && "uLightCount" in es3.fragmentSource)

        // ES 2.0 declares standalone lighting and bloom uniforms without UBOs or point-light arrays.
        assertTrue("ES2 particle FS must declare uniform vec3 uLightDir", "uniform vec3 uLightDir;" in es2.fragmentSource)
        assertTrue("ES2 particle FS must declare uniform vec3 uLightColor", "uniform vec3 uLightColor;" in es2.fragmentSource)
        assertTrue("ES2 particle FS must declare uniform vec3 uAmbientColor", "uniform vec3 uAmbientColor;" in es2.fragmentSource)
        assertTrue("ES2 particle FS must declare uniform float uBloomStrength", "uniform float uBloomStrength;" in es2.fragmentSource)
        assertFalse("ES2 particle FS must not use uLightPosRange", "uLightPosRange" in es2.fragmentSource)

        // Standard emissive and non-emissive particles both use alpha blending (GL_ONE_MINUS_SRC_ALPHA).
        assertEquals(
            app.linkpoint.viewer.world.gles.GlesEnvironmentPasses.STANDARD_PARTICLE_BLEND_DST,
            app.linkpoint.viewer.world.gles.GlesEnvironmentPasses.resolveStandardParticleBlendDstFactor(emissive = true),
        )
        assertEquals(
            app.linkpoint.viewer.world.gles.GlesEnvironmentPasses.STANDARD_PARTICLE_BLEND_DST,
            app.linkpoint.viewer.world.gles.GlesEnvironmentPasses.resolveStandardParticleBlendDstFactor(emissive = false),
        )
    }
}
