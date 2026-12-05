package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesVersionPolicy
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for Linkpoint's selectable OpenGL ES 3.0 / ES 2.0 viewer engine:
 * preference keys, GLSL shader catalog invariants, draw-list sorting & light selection,
 * and UI/settings architecture guardrails.
 */
class GlesEngineTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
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
        assertEquals(8, GlesShaderProgramId.entries.size)
        for (id in GlesShaderProgramId.entries) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)

            assertTrue("${id.name} ES3 VS must declare #version 300 es", es3.vertexSource.startsWith("#version 300 es"))
            assertTrue("${id.name} ES3 FS must declare #version 300 es", es3.fragmentSource.startsWith("#version 300 es"))
            assertTrue("${id.name} ES2 VS must declare #version 100", es2.vertexSource.startsWith("#version 100"))
            assertTrue("${id.name} ES2 FS must declare #version 100", es2.fragmentSource.startsWith("#version 100"))

            assertTrue("${id.name} ES3 FS must declare out fragColor", es3.fragmentSource.contains("out vec4 fragColor"))
            assertTrue("${id.name} ES2 FS must write gl_FragColor", es2.fragmentSource.contains("gl_FragColor"))

            val combinedEs3 = es3.vertexSource + "\n" + es3.fragmentSource
            val combinedEs2 = es2.vertexSource + "\n" + es2.fragmentSource
            for (u in GlesShaderCatalog.requiredUniforms(id)) {
                assertTrue("${id.name} ES3 missing uniform $u", combinedEs3.contains(u))
                assertTrue("${id.name} ES2 missing uniform $u", combinedEs2.contains(u))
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
        val items = listOf(
            GlesDrawItem(localId = 1, mesh = "opaque_far", modelMatrix = identity, textureGlId = 2, colorR = 1f, colorG = 1f, colorB = 1f, colorA = 1f, isTransparent = false, distSq = 100f),
            GlesDrawItem(localId = 2, mesh = "opaque_near", modelMatrix = identity, textureGlId = 1, colorR = 1f, colorG = 1f, colorB = 1f, colorA = 1f, isTransparent = false, distSq = 4f),
            GlesDrawItem(localId = 3, mesh = "alpha_near", modelMatrix = identity, textureGlId = 3, colorR = 1f, colorG = 1f, colorB = 1f, colorA = 0.5f, isTransparent = true, distSq = 9f),
            GlesDrawItem(localId = 4, mesh = "alpha_far", modelMatrix = identity, textureGlId = 4, colorR = 1f, colorG = 1f, colorB = 1f, colorA = 0.5f, isTransparent = true, distSq = 64f),
            GlesDrawItem(localId = 5, mesh = "rigged_mid", modelMatrix = identity, textureGlId = 5, colorR = 1f, colorG = 1f, colorB = 1f, colorA = 1f, isTransparent = false, isRigged = true, distSq = 25f),
        )

        val buckets = GlesDrawListPlanner.planDrawLists(items)
        assertEquals(listOf("opaque_near", "opaque_far", "rigged_mid"), buckets.opaque.map { it.mesh })
        assertEquals(listOf("alpha_far", "alpha_near"), buckets.transparent.map { it.mesh })
    }

    @Test
    fun lightSelectorCapsAtMaxPointLightsAndFiltersInactiveLights() {
        val eye = Vec3(100f, 100f, 25f)
        val candidates = (1..12).map { i ->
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
        } + listOf(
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

        assertTrue("WorldScreen must instantiate engines via RenderBackendProbe", worldScreen.contains("RenderBackendProbe.createEngineWithFallback("))
        assertTrue("RenderBackendProbe must construct GlesWorldRenderer on OpenGL ES", probe.contains("GlesWorldRenderer("))
        assertTrue("RenderBackendProbe must construct WorldRenderer on Filament", probe.contains("WorldRenderer("))
        assertTrue("WorldScreen must hold renderer as WorldRenderEngine", worldScreen.contains("val renderer: WorldRenderEngine"))
        assertTrue("Root must key WorldScreen on renderEngineBackend", root.contains("key(renderEngineBackend)"))
        assertTrue("WorldDiagnosticsPanel must accept WorldRenderEngine", diagnostics.contains("renderer: WorldRenderEngine"))
        assertTrue("GraphicsSettingsSection must expose RenderEngineBackend radio selector", graphics.contains("settings_render_engine_"))
        assertTrue("GraphicsSettingsSection must use ThemedRadioRow for engine options", graphics.contains("ThemedRadioRow("))
        assertFalse("GraphicsSettingsSection must not hardcode Color(0x literals", graphics.contains("Color(0x"))
    }
}
