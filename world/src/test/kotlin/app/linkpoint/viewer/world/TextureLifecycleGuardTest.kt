package app.linkpoint.viewer.world

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression guards for Filament 1.81's strict texture-destruction precondition
 * (`Precondition in commit:232 — Invalid texture still bound to MaterialInstance`).
 *
 * Ensures every Filament `Texture` destroyed during runtime (preview-mip promotion,
 * media texture resize, media pruning, VRAM LRU eviction, IBL/reflection toggle,
 * terrain composition rebuild, and engine teardown) is rebound to a valid placeholder
 * or replacement across all live MaterialInstances BEFORE `engine.destroyTexture(...)`.
 */
class TextureLifecycleGuardTest {

    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)

    @Test
    fun gpuTexturesNotifiesBeforeEveryRuntimeDestroy() {
        val src = loadPackage("world", "app.linkpoint.viewer.world", "GpuTextures")
        assertTrue("onBeforeDestroyTexture hook declared", src.contains("var onBeforeDestroyTexture:"))
        val hookMatches = Regex("""onBeforeDestroyTexture\?\.invoke\(""").findAll(src).map { it.range.first }.toList()
        val destroyMatches = Regex("""engine\.destroyTexture\(""").findAll(src).map { it.range.first }.toList()
        // GpuTextures has 4 runtime destroy sites (preview upgrade, media recreate, media prune, LRU evict)
        // plus teardown destroy() where all MaterialInstances are already destroyed.
        assertTrue("Expected at least 4 pre-destroy notifications, found ${hookMatches.size}", hookMatches.size >= 4)
        assertTrue("Expected at least 4 destroyTexture calls, found ${destroyMatches.size}", destroyMatches.size >= 4)
        for (i in 0 until 4) {
            assertTrue(
                "Pre-destroy notification #$i must precede engine.destroyTexture #$i",
                hookMatches[i] < destroyMatches[i],
            )
        }
    }

    @Test
    fun materialsTracksBindingsAndRebindsOnDestroyAndProjectorUnbind() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue("Materials tracks textureBindings map", src.contains("IdentityHashMap<Texture, ArrayList<BoundTextureSlot>>"))
        assertTrue("Materials exposes onBeforeDestroyTexture", src.contains("fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?)"))
        assertTrue("Materials initializes uProjMap to white", src.contains("mi.setParameter(\"uProjMap\", white, sampler)"))
        val reprojectStart = src.indexOf("fun Materials.reprojectInternal(")
        val reprojectEnd = src.indexOf("fun Materials.reamblitImpl(")
        assertTrue("reproject located before reamblit", reprojectStart in 0 until reprojectEnd)
        val reprojectBody = src.substring(reprojectStart, reprojectEnd)
        assertTrue(
            "reproject always binds uProjMap to white when projector is cleared",
            reprojectBody.contains("if (projector == null || texture == null)") &&
                reprojectBody.contains("mi.setParameter(\"uProjMap\", white, sampler)"),
        )
    }

    @Test
    fun worldRendererWiresCallbackUnbindsReflectionsFirstAndDestroysGpuTexturesAfterMaterials() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue("WorldRenderer wires gpuTextures.onBeforeDestroyTexture", src.contains("gpuTextures.onBeforeDestroyTexture ="))
        assertTrue("WorldRenderer forwards to materials.onBeforeDestroyTexture", src.contains("materials.onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode, replacementIsRg8)"))
        assertTrue("WorldRenderer forwards to environmentRenderer.onBeforeDestroyTexture", src.contains("environmentRenderer.onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)"))
        assertTrue("WorldRenderer forwards to waterPrimRenderer.onBeforeDestroyTexture", src.contains("waterPrimRenderer.onBeforeDestroyTexture(oldTexture, replacement)"))
        assertTrue("WorldRenderer forwards to terrain.onBeforeDestroyTexture", src.contains("terrain.onBeforeDestroyTexture(oldTexture, replacement)"))

        // Reflections uninstall must happen AFTER water renderers unbind uEnvironmentMap.
        assertTrue(
            "bindWaterEnvironmentMap forwards to environmentRenderer",
            src.contains("environmentRenderer.bindEnvironmentMap(texture)"),
        )
        assertTrue(
            "bindWaterEnvironmentMap forwards to waterPrimRenderer",
            src.contains("waterPrimRenderer.bindEnvironmentMap(texture)"),
        )
        val syncEnvStart = src.indexOf("fun syncEnvironment(")
        val syncEnvEnd = src.indexOf("fun syncSunShadows() {")
        assertTrue("syncEnvironment located", syncEnvStart in 0 until syncEnvEnd)
        val syncEnv = src.substring(syncEnvStart, syncEnvEnd)
        val unbindEnvAt = syncEnv.indexOf("bindWaterEnvironmentMap(null)")
        val uninstallReflAt = syncEnv.indexOf("reflections.uninstall(")
        assertTrue("water renderers unbind cubemap before reflections.uninstall", unbindEnvAt in 0 until uninstallReflAt)

        // Engine teardown must destroy all MaterialInstances BEFORE gpuTextures.destroy().
        val destroyStart = src.indexOf("fun destroy()")
        assertTrue("destroy() located", destroyStart >= 0)
        val destroyBody = src.substring(destroyStart)
        val terrainDestroy = Regex("""(?m)^\s+terrainCoordinator\.destroyAll\(\)""").find(destroyBody)?.range?.first ?: -1
        val envDestroy = Regex("""(?m)^\s+environmentRenderer\.destroy\(\)""").find(destroyBody)?.range?.first ?: -1
        val waterDestroy = Regex("""(?m)^\s+waterPrimRenderer\.destroy\(\)""").find(destroyBody)?.range?.first ?: -1
        val matsDestroy = Regex("""(?m)^\s+materials\.destroy\(\)""").find(destroyBody)?.range?.first ?: -1
        val gpuTexDestroy = Regex("""(?m)^\s+gpuTextures\.destroy\(\)""").find(destroyBody)?.range?.first ?: -1
        assertTrue("terrain destroyed before gpuTextures", terrainDestroy in 0 until gpuTexDestroy)
        assertTrue("environmentRenderer destroyed before gpuTextures", envDestroy in 0 until gpuTexDestroy)
        assertTrue("waterPrimRenderer destroyed before gpuTextures", waterDestroy in 0 until gpuTexDestroy)
        assertTrue("materials destroyed before gpuTextures", matsDestroy in 0 until gpuTexDestroy)
    }

    @Test
    fun terrainReusesCompositionTextureAndDestroysInstanceFirst() {
        val src = loadPackage("world", "app.linkpoint.viewer.world", "TerrainRenderer")
        val updateStart = src.indexOf("fun update(")
        val destroyStart = src.indexOf("fun destroy()")
        assertTrue("Terrain.update() located", updateStart >= 0)
        assertTrue("Terrain.destroy() located", destroyStart > updateStart)

        val updateBody = src.substring(updateStart, destroyStart)
        assertTrue(
            "Terrain binds uComposition on persistent composition texture creation",
            updateBody.contains("instance.setParameter(\"uComposition\", created, clampSampler)"),
        )
        assertFalse(
            "Terrain.update() must reuse composition texture in place instead of destroying it",
            updateBody.contains("engine.destroyTexture("),
        )

        val destroyBody = src.substring(destroyStart)
        val destroyInstMatch = Regex(
            """materialOwnership\.destroy\([\s\S]*?destroyInstance\s*=\s*\{\s*engine\.destroyMaterialInstance\(""",
        ).find(destroyBody)
        val destroyCompAt = destroyBody.indexOf("composition?.let { engine.destroyTexture(it) }")
        assertTrue(
            "Terrain destroys MaterialInstance before composition texture",
            destroyInstMatch != null && destroyInstMatch.range.last < destroyCompAt,
        )
    }

    @Test
    fun worldRendererWiresLazyActiveTextureCollectorAndTouchesUnboundTextures() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue(
            "WorldRenderer wires gpuTextures.collectActiveTextureIds",
            src.contains("gpuTextures.collectActiveTextureIds = ::collectActiveTextureIds"),
        )
        val modelsSrc = loadPackage("world", "app.linkpoint.viewer.world", "Drawn")
        val drawnStart = modelsSrc.indexOf("internal class Drawn(")
        val drawnEnd = modelsSrc.indexOf("internal data class PrimCacheKey(", drawnStart)
        assertTrue("Drawn class located", drawnStart in 0 until drawnEnd)
        val drawnBody = modelsSrc.substring(drawnStart, drawnEnd)
        val appliedUuidArrays = Regex("""\bval\s+(applied\w*)\s*=\s*arrayOfNulls<UUID>\(""")
            .findAll(drawnBody)
            .map { it.groupValues[1] }
            .toList()
        assertTrue(
            "Expected at least 20 applied* UUID arrays on Drawn, found ${appliedUuidArrays.size}",
            appliedUuidArrays.size >= 20,
        )
        val forEachStart = drawnBody.indexOf("inline fun forEachAppliedTextureId(action: (UUID) -> Unit) {")
        assertTrue("forEachAppliedTextureId located on Drawn", forEachStart >= 0)
        val forEachEnd = drawnBody.indexOf("\n    }", forEachStart)
        assertTrue("forEachAppliedTextureId closing brace located", forEachEnd > forEachStart)
        val forEachBody = drawnBody.substring(forEachStart, forEachEnd)
        for (arrayName in appliedUuidArrays) {
            assertTrue(
                "forEachAppliedTextureId must visit Drawn.$arrayName",
                forEachBody.contains("for (id in $arrayName)"),
            )
        }

        val collectorStart = src.indexOf("fun collectActiveTextureIds(): Set<UUID> {")
        assertTrue("collectActiveTextureIds located", collectorStart >= 0)
        val collectorEnd = src.indexOf("fun reclaimRetiredGeometry() {", collectorStart)
        assertTrue("reclaimRetiredGeometry located after collectActiveTextureIds", collectorEnd > collectorStart)
        val collectorBody = src.substring(collectorStart, collectorEnd)
        assertTrue(
            "collector delegates drawn texture iteration to forEachAppliedTextureId",
            collectorBody.contains("d.forEachAppliedTextureId { active += it }"),
        )
        assertTrue("collector gathers staticInstancePool", collectorBody.contains("staticInstancePool.collectActiveTextures(active)"))
        assertTrue("collector gathers hudRenderer", collectorBody.contains("hudRenderer.collectActiveTextures(active)"))
        assertTrue("collector gathers terrain", collectorBody.contains("terrainCoordinator.collectActiveTextures(active)"))
        assertTrue("collector gathers environmentRenderer", collectorBody.contains("environmentRenderer.collectActiveTextures(active)"))
        assertTrue("collector gathers waterPrimRenderer", collectorBody.contains("waterPrimRenderer.collectActiveTextures(active)"))
        assertTrue(
            "collector gathers particleBatches",
            collectorBody.contains("particleBatches") && collectorBody.contains("active += slot.textureId"),
        )

        val touchDrawnStart = src.indexOf("fun touchDrawnTextures(d: Drawn) {")
        val destroyDrawnStart = src.indexOf("fun destroyDrawn(d: Drawn) {")
        assertTrue("touchDrawnTextures located before destroyDrawn", touchDrawnStart in 0 until destroyDrawnStart)
        val touchDrawnBody = src.substring(touchDrawnStart, destroyDrawnStart)
        assertTrue(
            "touchDrawnTextures delegates to forEachAppliedTextureId",
            touchDrawnBody.contains("d.forEachAppliedTextureId { gpuTextures.touch(it) }"),
        )
        val destroyDrawnBody = src.substring(destroyDrawnStart, destroyDrawnStart + 200)
        assertTrue("destroyDrawn touches bound textures before removal", destroyDrawnBody.contains("touchDrawnTextures(d)"))
    }
}
