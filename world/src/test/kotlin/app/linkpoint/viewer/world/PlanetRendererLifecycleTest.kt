package app.linkpoint.viewer.world

import android.view.Display
import android.view.SurfaceView
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesPlanetRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guards for [PlanetRenderer] and `PlanetScreen` surface and Filament teardown lifecycle:
 * 1. `PlanetScreen` detaches the [PlanetRenderer] callback from `SurfaceHolder` and clears `sv.tag`
 *    before calling `destroy()` in `AndroidView`'s `onRelease`.
 * 2. [PlanetRenderer] declares `destroyed` as `@Volatile` and guards `surfaceCreated`,
 *    `surfaceChanged`, and `surfaceDestroyed` against destroyed state and invalid surfaces.
 * 3. [PlanetRenderer] delegates `surfaceDestroyed` to `swapChainCoordinator.onSurfaceDestroyed()`,
 *    bounds `engine.flushAndWait(...)` calls (no zero-argument `engine.flushAndWait()`), and tears
 *    down swap chains via `swapChainCoordinator.destroyAll()` before `engine.destroy()`.
 */
class PlanetRendererLifecycleTest {

    private fun readAppKotlinFile(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/$relativePath"),
            File("app/src/main/kotlin/app/linkpoint/viewer/$relativePath"),
            File("../app/src/main/kotlin/app/linkpoint/viewer/$relativePath"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("$relativePath not found; tried: ${candidates.joinToString()}")
        return file.readText()
    }

    @Test
    fun `planetScreen onRelease removes SurfaceHolder callback and clears tag before destroy`() {
        val src = readAppKotlinFile("ui/PlanetScreen.kt")
        val onReleaseStart = src.indexOf("onRelease = {")
        val modifierAfter = src.indexOf("modifier = Modifier", onReleaseStart)
        assertTrue("onRelease block located in PlanetScreen.kt", onReleaseStart in 0 until modifierAfter)

        val onReleaseBody = src.substring(onReleaseStart, modifierAfter)
        val removeCallbackAt = onReleaseBody.indexOf("sv.holder.removeCallback(")
        val clearTagAt = onReleaseBody.indexOf("sv.tag = null")
        val destroyAt = onReleaseBody.indexOf(".destroy()")

        assertTrue(
            "onRelease removes SurfaceHolder callback before clearing tag",
            removeCallbackAt in 0 until clearTagAt,
        )
        assertTrue(
            "onRelease clears sv.tag before invoking destroy()",
            clearTagAt in 0 until destroyAt,
        )
    }

    @Test
    fun `planetRenderer marks destroyed volatile and guards all surface callbacks`() {
        val src = readAppKotlinFile("world/PlanetRenderer.kt")
        assertTrue(
            "PlanetRenderer declares destroyed as @Volatile",
            src.contains("@Volatile private var destroyed = false") ||
                src.contains("@Volatile\n    private var destroyed = false"),
        )

        val createdStart = src.indexOf("override fun surfaceCreated(")
        val changedStart = src.indexOf("override fun surfaceChanged(")
        val destroyedStart = src.indexOf("override fun surfaceDestroyed(")
        val doFrameStart = src.indexOf("override fun doFrame(")
        assertTrue(
            "surface callbacks located in expected order",
            createdStart in 0 until changedStart &&
                changedStart in 0 until destroyedStart &&
                destroyedStart in 0 until doFrameStart,
        )

        val createdBody = src.substring(createdStart, changedStart)
        val createdGuardAt = createdBody.indexOf("if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return")
        val createSwapChainAt = createdBody.indexOf("engine.createSwapChain(")
        assertTrue(
            "surfaceCreated guards with SurfaceCallbackPolicy.shouldHandleCallback before creating SwapChain",
            createdGuardAt in 0 until createSwapChainAt,
        )

        val changedBody = src.substring(changedStart, destroyedStart)
        val changedGuardAt = changedBody.indexOf("if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return")
        val setViewportAt = changedBody.indexOf("view.viewport =")
        assertTrue(
            "surfaceChanged guards with SurfaceCallbackPolicy.shouldHandleCallback before updating viewport",
            changedGuardAt in 0 until setViewportAt,
        )

        val destroyedBody = src.substring(destroyedStart, doFrameStart)
        val destroyedGuardAt = destroyedBody.indexOf("if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return")
        val removeCallbackAt = destroyedBody.indexOf("Choreographer.getInstance().removeFrameCallback(this)")
        assertTrue(
            "surfaceDestroyed guards with SurfaceCallbackPolicy.shouldHandleCallback before removing Choreographer callback",
            destroyedGuardAt in 0 until removeCallbackAt,
        )
    }

    @Test
    fun `planetRenderer surfaceCreated guards createSwapChain and checks destroyed, holder identity, and surface validity inside deferred lambda`() {
        val src = readAppKotlinFile("world/PlanetRenderer.kt")
        val surfaceCreatedBlock = Regex(
            """override\s+fun\s+surfaceCreated\b[\s\S]*?(?=\n\s*override\s+fun\s+surfaceChanged\b)""",
        ).find(src)?.value
            ?: throw AssertionError("surfaceCreated block not found in PlanetRenderer.kt")

        val onSurfaceCreatedLambda = Regex(
            """swapChainCoordinator\.onSurfaceCreated\s*\{[\s\S]*?\n\s*\}""",
        ).find(surfaceCreatedBlock)?.value
            ?: throw AssertionError("swapChainCoordinator.onSurfaceCreated lambda not found in PlanetRenderer.surfaceCreated")

        assertTrue(
            "PlanetRenderer.surfaceCreated must wrap engine.createSwapChain in createSwapChainGuarded inside onSurfaceCreated lambda",
            Regex("""createSwapChainGuarded\s*\(""").find(onSurfaceCreatedLambda) != null,
        )
        assertTrue(
            "PlanetRenderer.surfaceCreated must validate destroyed inside onSurfaceCreated lambda",
            Regex("""\bdestroyed\b""").find(onSurfaceCreatedLambda) != null,
        )
        assertTrue(
            "PlanetRenderer.surfaceCreated must validate attachedSurface?.holder !== holder inside onSurfaceCreated lambda",
            Regex("""attachedSurface\?\.holder\s*!==\s*holder""").find(onSurfaceCreatedLambda) != null,
        )
        assertTrue(
            "PlanetRenderer.surfaceCreated must validate holder.surface.isValid inside onSurfaceCreated lambda",
            Regex("""holder\.surface\??\.isValid""").find(onSurfaceCreatedLambda) != null,
        )
        assertTrue(
            "PlanetRenderer.surfaceCreated must invoke engine.createSwapChain(holder.surface) inside createSwapChainGuarded",
            Regex("""engine\.createSwapChain\s*\(\s*holder\.surface\s*\)""").find(onSurfaceCreatedLambda) != null,
        )
    }

    @Test
    fun `planetRenderer flushes GPU work before destroying swapChain and Filament resources`() {
        val src = readAppKotlinFile("world/PlanetRenderer.kt")

        val surfaceDestroyedStart = src.indexOf("override fun surfaceDestroyed(")
        val doFrameStart = src.indexOf("override fun doFrame(")
        assertTrue("surfaceDestroyed located", surfaceDestroyedStart in 0 until doFrameStart)
        val surfaceDestroyedBody = src.substring(surfaceDestroyedStart, doFrameStart)

        assertTrue(
            "surfaceDestroyed delegates swap-chain teardown to swapChainCoordinator.onSurfaceDestroyed()",
            surfaceDestroyedBody.contains("swapChainCoordinator.onSurfaceDestroyed()"),
        )
        assertFalse(
            "surfaceDestroyed must not call engine.destroySwapChain directly",
            surfaceDestroyedBody.contains("engine.destroySwapChain("),
        )
        assertFalse(
            "PlanetRenderer must not call unbounded zero-argument engine.flushAndWait()",
            src.contains("engine.flushAndWait()"),
        )

        val destroyStart = src.indexOf("fun destroy()")
        assertTrue("destroy() located", destroyStart >= 0)
        val doFrameBody = src.substring(doFrameStart, destroyStart)
        val doFrameSurfaceGuardAt = doFrameBody.indexOf("attachedHolder?.surface?.isValid != true || width <= 0 || height <= 0")
        val doFrameBeginAt = doFrameBody.indexOf("renderer.beginFrame(sc, frameTimeNs)")
        assertTrue(
            "doFrame verifies attachedHolder surface validity and positive dimensions before renderer.beginFrame(sc, frameTimeNs)",
            doFrameSurfaceGuardAt in 0 until doFrameBeginAt,
        )
        val destroyBody = src.substring(destroyStart)

        val idempotentGuardAt = destroyBody.indexOf("if (destroyed) return")
        val markDestroyedAt = destroyBody.indexOf("destroyed = true")
        val removeCallbackAt = destroyBody.indexOf("Choreographer.getInstance().removeFrameCallback(this)")
        val flushAt = destroyBody.indexOf("engine.flushAndWait(")
        val destroySwapChainAt = destroyBody.indexOf("swapChainCoordinator.destroyAll()")
        val destroyEntityAt = destroyBody.indexOf("engine.destroyEntity(")
        val destroyVbAt = destroyBody.indexOf("engine.destroyVertexBuffer(")
        val destroyIbAt = destroyBody.indexOf("engine.destroyIndexBuffer(")
        val destroyMaterialsAt = destroyBody.indexOf("materials.destroy()")
        val destroyEngineAt = destroyBody.indexOf("engine.destroy()")

        assertTrue("destroy() checks if (destroyed) return before setting destroyed = true", idempotentGuardAt in 0 until markDestroyedAt)
        assertTrue("destroy() sets destroyed = true before removing Choreographer callback", markDestroyedAt in 0 until removeCallbackAt)
        assertTrue("destroy() removes Choreographer callback before bounded engine.flushAndWait(", removeCallbackAt in 0 until flushAt)
        assertTrue("destroy() calls bounded engine.flushAndWait( before swapChainCoordinator.destroyAll()", flushAt in 0 until destroySwapChainAt)
        assertTrue("destroy() calls swapChainCoordinator.destroyAll() before engine.destroy()", destroySwapChainAt in 0 until destroyEngineAt)
        assertTrue("destroy() calls bounded engine.flushAndWait( before destroying entities", flushAt in 0 until destroyEntityAt)
        assertTrue("destroy() calls bounded engine.flushAndWait( before destroying vertex buffers", flushAt in 0 until destroyVbAt)
        assertTrue("destroy() calls bounded engine.flushAndWait( before destroying index buffers", flushAt in 0 until destroyIbAt)
        assertTrue("destroy() calls bounded engine.flushAndWait( before destroying materials", flushAt in 0 until destroyMaterialsAt)
        assertTrue("destroy() calls bounded engine.flushAndWait( before engine.destroy()", flushAt in 0 until destroyEngineAt)
    }

    @Test
    fun `planetRenderSurface contract and both backends declare attachSurface and updateDisplay`() {
        val contractTypes = listOf(
            PlanetRenderSurface::class.java,
            PlanetRenderer::class.java,
            GlesPlanetRenderer::class.java,
        )
        for (type in contractTypes) {
            val attachMethod = type.getMethod("attachSurface", SurfaceView::class.java)
            assertEquals("${type.simpleName}.attachSurface returns Unit", Void.TYPE, attachMethod.returnType)

            val updateDisplayMethod = type.getMethod("updateDisplay", Display::class.java)
            assertEquals("${type.simpleName}.updateDisplay returns Unit", Void.TYPE, updateDisplayMethod.returnType)
        }
        assertTrue(
            "PlanetRenderer implements PlanetRenderSurface",
            PlanetRenderSurface::class.java.isAssignableFrom(PlanetRenderer::class.java),
        )
        assertTrue(
            "GlesPlanetRenderer implements PlanetRenderSurface",
            PlanetRenderSurface::class.java.isAssignableFrom(GlesPlanetRenderer::class.java),
        )
    }

    @Test
    fun `planetRenderer bounded teardown contract handles healthy flush, initial timeout, and post-swapchain timeout`() {
        data class FakeSwapChain(val id: String)

        fun runPlanetTeardownScenario(
            flushResults: ArrayDeque<Boolean>,
        ): Triple<Boolean, Boolean, List<String>> {
            val events = mutableListOf<String>()
            val entities = mutableListOf(1, 2)
            var teardownAbandoned = false
            var coreHandlesCleared = false
            var backendDrained = true
            val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
                flushAndWait = { backendDrained },
                destroySwapChain = { events += "destroySwapChain:${it.id}" },
            )
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("planet-window") }
            val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("planet-pending") }
            backendDrained = false
            val _ = coordinator.onExternalSurfaceDestroyed()

            val completed = destroyFilamentRendererBounded(
                timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                flushAndWait = {
                    val ok = flushResults.removeFirst()
                    events += "flush:$ok"
                    ok
                },
                hasAnySwapChain = { coordinator.hasAnySwapChain },
                onInitialFlushTimeout = { events += "initialTimeout" },
                onPostSwapChainFlushTimeout = { events += "postTimeout" },
                destroySceneResources = {
                    entities.clear()
                    events += "destroySceneResources"
                    true
                },
                abandonResourcesCpuOnly = {
                    entities.clear()
                    coreHandlesCleared = true
                    events += "abandonPlanetResourcesCpuOnly"
                },
                destroyAllSwapChains = { coordinator.destroyAll() },
                abandonAllSwapChains = { coordinator.abandonAll() },
                releaseScratchBuffers = { events += "releaseScratchBuffers" },
                destroyEngineAndCoreHandles = {
                    coreHandlesCleared = true
                    events += "engine.destroy"
                },
                onAbandonStalledBackend = { stage ->
                    teardownAbandoned = true
                    coreHandlesCleared = true
                    events += "abandon:$stage"
                },
            )
            assertTrue("Planet entities must always be cleared on teardown", entities.isEmpty())
            assertTrue("Core handle references must always be cleared on teardown", coreHandlesCleared)
            assertFalse("SwapChain coordinator must have no retained handles after teardown", coordinator.hasAnySwapChain)
            return Triple(completed, teardownAbandoned, events)
        }

        // 1. Healthy backend: destroys scene resources, both swapchains, flushes, and destroys engine.
        val (healthyCompleted, healthyAbandoned, healthyEvents) =
            runPlanetTeardownScenario(ArrayDeque(listOf(true, true)))
        assertTrue(healthyCompleted)
        assertFalse(healthyAbandoned)
        assertEquals(
            listOf(
                "flush:true",
                "destroySceneResources",
                "destroySwapChain:planet-window",
                "destroySwapChain:planet-pending",
                "flush:true",
                "releaseScratchBuffers",
                "engine.destroy",
            ),
            healthyEvents,
        )

        // 2. Initial flush timeout: abandons CPU-only and SwapChains, skips native destroy and engine.destroy().
        val (initialTimeoutCompleted, initialTimeoutAbandoned, initialTimeoutEvents) =
            runPlanetTeardownScenario(ArrayDeque(listOf(false)))
        assertFalse(initialTimeoutCompleted)
        assertTrue(initialTimeoutAbandoned)
        assertEquals(
            listOf(
                "flush:false",
                "initialTimeout",
                "abandonPlanetResourcesCpuOnly",
                "releaseScratchBuffers",
                "abandon:initial-flush-timeout",
            ),
            initialTimeoutEvents,
        )

        // 3. Post-swapchain flush timeout: skips engine.destroy() and logs swapchain-flush-timeout.
        val (postTimeoutCompleted, postTimeoutAbandoned, postTimeoutEvents) =
            runPlanetTeardownScenario(ArrayDeque(listOf(true, false)))
        assertFalse(postTimeoutCompleted)
        assertTrue(postTimeoutAbandoned)
        assertEquals(
            listOf(
                "flush:true",
                "destroySceneResources",
                "destroySwapChain:planet-window",
                "destroySwapChain:planet-pending",
                "flush:false",
                "postTimeout",
                "releaseScratchBuffers",
                "abandon:swapchain-flush-timeout",
            ),
            postTimeoutEvents,
        )
    }

    private fun resolveMaterialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    @Test
    fun `planetMaterials faceLit binds every prim_lit sampler including uLocalProbeMap and destroy releases whiteCubemap after instances`() {
        val dir = resolveMaterialsDir()
        val primLitFile = File(dir, "prim_lit.mat")
        assertTrue("prim_lit.mat missing under $dir", primLitFile.isFile)
        val expanded = MatFileParser.expandIncludes(primLitFile.readBytes().decodeToString()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readBytes()?.decodeToString()
                ?: File(dir, includePath).takeIf { it.isFile }?.readBytes()?.decodeToString()
        }
        val parsed = MatFileParser.parse(expanded)
        val declaredParamNames = parsed.parameters.map { it.name }.toSet()
        val declaredSampler2d = parsed.parameters.filter { it.type == "sampler2d" }.map { it.name }.toSet()
        val declaredSamplerCubemap = parsed.parameters.filter { it.type == "samplerCubemap" }.map { it.name }.toSet()

        assertTrue("prim_lit.mat must declare uLocalProbeMap as samplerCubemap", LocalBoxProbeBindingLogic.PARAM_MAP in declaredSamplerCubemap)
        assertTrue("prim_lit.mat must declare at least one sampler2d", declaredSampler2d.isNotEmpty())

        val bound2d = mutableMapOf<String, String>()
        val boundCubemaps = mutableMapOf<String, String>()
        val boundFloats = mutableMapOf<String, Float>()

        val sampleAppearance = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val boundFloat2s = mutableMapOf<String, Pair<Float, Float>>()
        PlanetMaterials.applyFaceLitParameters(
            app = sampleAppearance,
            pbr = LitMaterial.LEGACY_PRIM_PBR,
            identityKhr = TextureTransform(),
            fallbackTexture2d = "white2d",
            fallbackCubemap = "whiteCubemap",
            shadowParamCaps = ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name -> name in declaredParamNames },
            localBoxProbeParamCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { name -> name in declaredParamNames },
            setFloat = { name, value -> boundFloats[name] = value },
            setFloat2 = { name, x, y -> boundFloat2s[name] = x to y },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { _, _, _, _, _ -> },
            setMat4 = { _, _ -> },
            setTexture2d = { name, tex -> bound2d[name] = tex },
            setShadowTexture2d = { name, tex -> bound2d[name] = tex },
            setCubemap = { name, tex -> boundCubemaps[name] = tex },
            setDoubleSided = {},
        )

        assertEquals(
            "PlanetMaterials.faceLit must bind every declared sampler2d in prim_lit.mat",
            emptySet<String>(),
            declaredSampler2d - bound2d.keys,
        )
        assertEquals(
            "PlanetMaterials.faceLit must bind every declared samplerCubemap in prim_lit.mat",
            emptySet<String>(),
            declaredSamplerCubemap - boundCubemaps.keys,
        )
        assertEquals("whiteCubemap", boundCubemaps[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, boundFloats[LocalBoxProbeBindingLogic.PARAM_WEIGHT]!!, 1e-6f)
        assertEquals(1f to 0f, boundFloat2s["uRotation"])
        assertEquals(1f to 0f, boundFloat2s["uKhrRotation"])
        assertEquals(1f to 0f, boundFloat2s["uKhrNormalRotation"])
        assertEquals(1f to 0f, boundFloat2s["uKhrMrRotation"])
        assertEquals(1f to 0f, boundFloat2s["uKhrOcclusionRotation"])
        assertEquals(1f to 0f, boundFloat2s["uKhrEmissiveRotation"])
        assertEquals(1f to 0f, boundFloat2s["uKhrSpecularRotation"])

        // Stripped shader variant without local box probe parameters skips probe bindings safely.
        val strippedCubemaps = mutableMapOf<String, String>()
        val strippedFloats = mutableMapOf<String, Float>()
        PlanetMaterials.applyFaceLitParameters(
            app = sampleAppearance,
            pbr = LitMaterial.LEGACY_PRIM_PBR,
            identityKhr = TextureTransform(),
            fallbackTexture2d = "white2d",
            fallbackCubemap = "whiteCubemap",
            shadowParamCaps = ProjectorShadowBindingLogic.ShadowParamCaps.resolve { false },
            localBoxProbeParamCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { false },
            setFloat = { name, value -> strippedFloats[name] = value },
            setFloat2 = { _, _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { _, _, _, _, _ -> },
            setMat4 = { _, _ -> },
            setTexture2d = { _, _ -> },
            setShadowTexture2d = { _, _ -> },
            setCubemap = { name, tex -> strippedCubemaps[name] = tex },
            setDoubleSided = {},
        )
        assertFalse(LocalBoxProbeBindingLogic.PARAM_MAP in strippedCubemaps)
        assertFalse(LocalBoxProbeBindingLogic.PARAM_WEIGHT in strippedFloats)

        // Teardown must destroy active and retired MaterialInstances before white/whiteCubemap and before primLit/flat.
        class FakeInstance(val id: String, val alive: Boolean)
        val active1 = FakeInstance("active1", alive = true)
        val retired1 = FakeInstance("retired1", alive = true)
        val dead1 = FakeInstance("dead1", alive = false)
        val events = mutableListOf<String>()

        PlanetMaterials.destroyResources(
            activeInstances = listOf(active1, dead1),
            retiredInstances = listOf(retired1, active1),
            clearCaches = { events += "clearCaches" },
            isInstanceAlive = { it.alive },
            destroyInstance = { events += "destroyInstance:${it.id}" },
            destroyWhiteTexture = { events += "destroyTexture:white" },
            destroyWhiteCubemap = { events += "destroyTexture:whiteCubemap" },
            destroyPrimLit = { events += "destroyMaterial:primLit" },
            destroyFlat = { events += "destroyMaterial:flat" },
        )

        val destroyedInstances = events.filter { it.startsWith("destroyInstance:") }.toSet()
        assertEquals(setOf("destroyInstance:active1", "destroyInstance:retired1"), destroyedInstances)
        assertEquals(2, events.count { it.startsWith("destroyInstance:") })

        val lastInstanceIdx = events.withIndex().last { it.value.startsWith("destroyInstance:") }.index
        val clearCachesIdx = events.withIndex().first { it.value == "clearCaches" }.index
        val destroyWhiteIdx = events.withIndex().first { it.value == "destroyTexture:white" }.index
        val destroyWhiteCubemapIdx = events.withIndex().first { it.value == "destroyTexture:whiteCubemap" }.index
        val destroyPrimLitIdx = events.withIndex().first { it.value == "destroyMaterial:primLit" }.index
        val destroyFlatIdx = events.withIndex().first { it.value == "destroyMaterial:flat" }.index

        assertTrue("All MaterialInstances destroyed before clearing caches", lastInstanceIdx < clearCachesIdx)
        assertTrue("Caches cleared before destroying white texture", clearCachesIdx < destroyWhiteIdx)
        assertTrue("whiteCubemap destroyed after all MaterialInstances", lastInstanceIdx < destroyWhiteCubemapIdx)
        assertTrue("whiteCubemap destroyed before primLit material", destroyWhiteCubemapIdx < destroyPrimLitIdx)
        assertTrue("primLit destroyed before flat material", destroyPrimLitIdx < destroyFlatIdx)
    }
}
