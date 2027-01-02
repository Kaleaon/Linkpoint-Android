package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe
import java.util.IdentityHashMap

class PackedPbrCacheEvictionInvalidationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class Harness(
        val renderer: WorldRenderer,
        val scene: Scene,
        val evictedTexture: Texture,
        val dummyFace: GpuFace,
    ) {
        fun createDrawn(faceCount: Int = 2): Drawn = Drawn(
            entity = 0,
            signature = 1,
            faces = List(faceCount) { dummyFace },
            apps = List(faceCount) { null },
            owner = scene,
        ).apply {
            staticSingletonSynced = true
        }
    }

    private fun createHarness(): Harness {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null) as Unsafe

        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val engine = unsafe.allocateInstance(Engine::class.java) as Engine
        val scene = unsafe.allocateInstance(Scene::class.java) as Scene
        val dummyFace = unsafe.allocateInstance(GpuFace::class.java) as GpuFace
        val whiteTexture = unsafe.allocateInstance(Texture::class.java) as Texture
        val evictedTexture = unsafe.allocateInstance(Texture::class.java) as Texture
        val materials = unsafe.allocateInstance(Materials::class.java) as Materials
        val sharedPool = unsafe.allocateInstance(SharedRenderResourcePool::class.java) as SharedRenderResourcePool

        setField(materials, "white", whiteTexture)
        setField(materials, "textureBindings", IdentityHashMap<Texture, ArrayList<Any>>())
        setField(materials, "instanceTextures", IdentityHashMap<MaterialInstance, ArrayList<Texture>>())
        setField(materials, "projectorState", ProjectorUniformState<Texture>())
        setField(materials, "projectorGoboAtlas", ProjectorGoboAtlas.State<Texture>())
        setField(materials, "localBoxProbeState", LocalBoxProbeBindingState<Texture>())
        setField(materials, "localBoxProbeBuckets", LocalBoxProbeBucketCoordinator<MaterialInstance, Texture>())

        setField(sharedPool, "textureStagingPool", NativeBufferPool())

        setField(renderer, "engine", engine)
        setField(renderer, "materials", materials)
        setField(renderer, "textureDestroyer", FilamentTextureDestroyer(engine))
        setField(
            renderer,
            "syntheticPbrFormatProfile",
            SyntheticPbrFormatProfile(
                srgbFormat = TexturePixelFormat.RGBA8,
                srgbHardwareDecode = true,
                linearFormat = TexturePixelFormat.RGBA8,
                supportsSrgb8A8 = true,
            ),
        )
        setField(
            renderer,
            "lastResolvedBudget",
            MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * 1024L * 1024L,
                totalDeviceRamBytes = 4L * 1024L * 1024L * 1024L,
                vramBudgetMb = 256,
                isLowRamDevice = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        setField(renderer, "sharedPool", sharedPool)
        setField(renderer, "drawn", HashMap<Long, Drawn>())
        setField(renderer, "forceSync", false)

        return Harness(
            renderer = renderer,
            scene = scene,
            evictedTexture = evictedTexture,
            dummyFace = dummyFace,
        )
    }

    private fun setField(target: Any, name: String, value: Any?) {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        error("Field '$name' not found on ${target.javaClass.name}")
    }

    @Test
    fun splitSpecularEvictionClearsPackedFlagMaskAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedSpecularPacked[0] = true
            appliedSpecularChannelMask[0] = SpecularChannelMode.MASK_RGBA
            appliedSpecularPacked[1] = false
            appliedSpecularChannelMask[1] = SpecularChannelMode.MASK_RGB
            appliedOrmPacked[0] = true
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedSpecularPacked[0] = false
            appliedSpecularChannelMask[0] = SpecularChannelMode.MASK_ALPHA
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createSplitSpecularGpuCache()
        val callback = cache.onBeforeDestroyTexture
        assertNotNull(callback)
        callback!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedSpecularPacked[0])
        assertEquals(SpecularChannelMode.MASK_NONE, affected.appliedSpecularChannelMask[0], 0f)
        assertFalse(affected.appliedSpecularPacked[1])
        assertEquals(SpecularChannelMode.MASK_RGB, affected.appliedSpecularChannelMask[1], 0f)
        assertTrue(affected.appliedOrmPacked[0])
        assertFalse(affected.staticSingletonSynced)

        assertEquals(SpecularChannelMode.MASK_ALPHA, unaffected.appliedSpecularChannelMask[0], 0f)
        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun splitTransmissionThicknessEvictionClearsPackedFlagMaskAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedTransmissionThicknessPacked[0] = true
            appliedTransmissionThicknessChannelMask[0] = 3f
            appliedTransmissionThicknessPacked[1] = false
            appliedTransmissionThicknessChannelMask[1] = 1f
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedTransmissionThicknessPacked[0] = false
            appliedTransmissionThicknessChannelMask[0] = 2f
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createSplitTransmissionThicknessGpuCache()
        cache.onBeforeDestroyTexture!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedTransmissionThicknessPacked[0])
        assertEquals(0f, affected.appliedTransmissionThicknessChannelMask[0], 0f)
        assertEquals(1f, affected.appliedTransmissionThicknessChannelMask[1], 0f)
        assertFalse(affected.staticSingletonSynced)

        assertEquals(2f, unaffected.appliedTransmissionThicknessChannelMask[0], 0f)
        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun ormRepackEvictionClearsPackedFlagAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedOrmPacked[0] = true
            appliedOrmPacked[1] = false
            appliedSpecularPacked[0] = true
            appliedSpecularChannelMask[0] = SpecularChannelMode.MASK_RGBA
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedOrmPacked[0] = false
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createOrmRepackGpuCache()
        cache.onBeforeDestroyTexture!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedOrmPacked[0])
        assertFalse(affected.appliedOrmPacked[1])
        assertTrue(affected.appliedSpecularPacked[0])
        assertEquals(SpecularChannelMode.MASK_RGBA, affected.appliedSpecularChannelMask[0], 0f)
        assertFalse(affected.staticSingletonSynced)

        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun splitClearcoatEvictionClearsPackedFlagMaskAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedClearcoatPacked[0] = true
            appliedClearcoatChannelMask[0] = 3f
            appliedClearcoatPacked[1] = false
            appliedClearcoatChannelMask[1] = 1f
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedClearcoatPacked[0] = false
            appliedClearcoatChannelMask[0] = 2f
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createSplitClearcoatGpuCache()
        cache.onBeforeDestroyTexture!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedClearcoatPacked[0])
        assertEquals(0f, affected.appliedClearcoatChannelMask[0], 0f)
        assertEquals(1f, affected.appliedClearcoatChannelMask[1], 0f)
        assertFalse(affected.staticSingletonSynced)

        assertEquals(2f, unaffected.appliedClearcoatChannelMask[0], 0f)
        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun splitSheenEvictionClearsPackedFlagMaskAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedSheenPacked[0] = true
            appliedSheenChannelMask[0] = 3f
            appliedSheenPacked[1] = false
            appliedSheenChannelMask[1] = 1f
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedSheenPacked[0] = false
            appliedSheenChannelMask[0] = 2f
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createSplitSheenGpuCache()
        cache.onBeforeDestroyTexture!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedSheenPacked[0])
        assertEquals(0f, affected.appliedSheenChannelMask[0], 0f)
        assertEquals(1f, affected.appliedSheenChannelMask[1], 0f)
        assertFalse(affected.staticSingletonSynced)

        assertEquals(2f, unaffected.appliedSheenChannelMask[0], 0f)
        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun clearcoatIridescenceEvictionClearsPackedFlagBothMasksAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedClearcoatIridescencePacked[0] = true
            appliedIridescenceChannelMask[0] = 3f
            appliedClearcoatChannelMask[0] = 2f
            appliedClearcoatIridescencePacked[1] = false
            appliedIridescenceChannelMask[1] = 1f
            appliedClearcoatChannelMask[1] = 1f
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedClearcoatIridescencePacked[0] = false
            appliedIridescenceChannelMask[0] = 1f
            appliedClearcoatChannelMask[0] = 2f
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createClearcoatIridescenceGpuCache()
        cache.onBeforeDestroyTexture!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedClearcoatIridescencePacked[0])
        assertEquals(0f, affected.appliedIridescenceChannelMask[0], 0f)
        assertEquals(0f, affected.appliedClearcoatChannelMask[0], 0f)
        assertEquals(1f, affected.appliedIridescenceChannelMask[1], 0f)
        assertEquals(1f, affected.appliedClearcoatChannelMask[1], 0f)
        assertFalse(affected.staticSingletonSynced)

        assertEquals(1f, unaffected.appliedIridescenceChannelMask[0], 0f)
        assertEquals(2f, unaffected.appliedClearcoatChannelMask[0], 0f)
        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun diffuseTransmissionEvictionClearsPackedFlagMaskAndSyncedState() {
        val harness = createHarness()
        val affected = harness.createDrawn(faceCount = 2).apply {
            appliedDiffuseTransmissionPacked[0] = true
            appliedDiffuseTransmissionChannelMask[0] = 3f
            appliedDiffuseTransmissionPacked[1] = false
            appliedDiffuseTransmissionChannelMask[1] = 1f
        }
        val unaffected = harness.createDrawn(faceCount = 1).apply {
            appliedDiffuseTransmissionPacked[0] = false
            appliedDiffuseTransmissionChannelMask[0] = 2f
        }
        harness.renderer.drawn[1L] = affected
        harness.renderer.drawn[2L] = unaffected

        val cache = harness.renderer.createDiffuseTransmissionGpuCache()
        cache.onBeforeDestroyTexture!!.invoke(harness.evictedTexture)

        assertFalse(affected.appliedDiffuseTransmissionPacked[0])
        assertEquals(0f, affected.appliedDiffuseTransmissionChannelMask[0], 0f)
        assertEquals(1f, affected.appliedDiffuseTransmissionChannelMask[1], 0f)
        assertFalse(affected.staticSingletonSynced)

        assertEquals(2f, unaffected.appliedDiffuseTransmissionChannelMask[0], 0f)
        assertTrue(unaffected.staticSingletonSynced)
        assertTrue(harness.renderer.forceSync)
    }

    @Test
    fun invalidatePackedPbrFaceStateLeavesUnaffectedEntriesSynced() {
        val harness = createHarness()
        val cleanEntry = harness.createDrawn(faceCount = 2)

        invalidatePackedPbrFaceState(
            drawnEntries = listOf(cleanEntry),
            packedFlags = { it.appliedOrmPacked },
        )

        assertTrue(cleanEntry.staticSingletonSynced)
    }
}
