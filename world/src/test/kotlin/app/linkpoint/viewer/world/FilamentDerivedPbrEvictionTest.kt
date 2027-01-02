package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackCache
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.OrmRepackCache
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.OrmRepackResult
import app.linkpoint.viewer.world.shared.PackedClearcoatIridescenceResult
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedDiffuseTransmissionResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class FilamentDerivedPbrEvictionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class FakeTexture(val label: String)

    private fun localTextureId(name: String): UUID {
        val registry = LocalTextureRegistry()
        val (entry, _) = registry.register(
            displayName = name,
            width = 2,
            height = 2,
            rgbaBottomUp = ByteArray(2 * 2 * 4) { 0x7F },
            hasAlpha = true,
            pngBytes = byteArrayOf(1, 2, 3, 4),
        )
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))
        return entry.id
    }

    private fun dummyTextureData(format: TexturePixelFormat = TexturePixelFormat.RGBA8): TextureData {
        val bpp = if (format == TexturePixelFormat.RG8) 2 else 4
        return TextureData(
            width = 2,
            height = 2,
            levels = listOf(ByteArray(2 * 2 * bpp) { 0x40 }),
            hasAlpha = format == TexturePixelFormat.RGBA8,
            isTopDown = false,
            pixelFormat = format,
        )
    }

    private fun ormResult(bytes: Long = 64L) = OrmRepackResult(
        data = dummyTextureData(TexturePixelFormat.RGBA8),
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    private fun clearcoatIridescenceResult(bytes: Long = 64L) = PackedClearcoatIridescenceResult(
        data = dummyTextureData(TexturePixelFormat.RGBA8),
        bakedTransforms = false,
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    private fun diffuseTransmissionResult(bytes: Long = 64L) = PackedDiffuseTransmissionResult(
        data = dummyTextureData(TexturePixelFormat.RGBA8),
        bakedTransforms = false,
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    private fun splitSpecularResult(bytes: Long = 64L) = PackedSpecularResult(
        data = dummyTextureData(TexturePixelFormat.RGBA8),
        bakedTransforms = false,
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    private fun splitTransmissionThicknessResult(bytes: Long = 64L) = PackedTransmissionThicknessResult(
        data = dummyTextureData(TexturePixelFormat.RG8),
        bakedTransforms = false,
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    private fun splitClearcoatResult(bytes: Long = 64L) = PackedClearcoatResult(
        data = dummyTextureData(TexturePixelFormat.RG8),
        bakedTransforms = false,
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    private fun splitSheenResult(bytes: Long = 64L) = PackedSheenResult(
        data = dummyTextureData(TexturePixelFormat.RGBA8),
        bakedTransforms = false,
        outputTransform = TextureTransform(),
        estimatedBytes = bytes,
    )

    @Test
    fun `all 7 Filament derived PBR GPU cache bases evict local textures with deferred disposal and callbacks`() {
        val localA = localTextureId("local-a")
        val localB = localTextureId("local-b")
        val remoteA = UUID(1L, 101L)
        val remoteB = UUID(1L, 102L)
        val remoteC = UUID(1L, 103L)
        val t = TextureTransform()
        val entryBytes = 64L

        // 1. FilamentOrmRepackCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentOrmRepackCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentOrmRepackCacheBase.Entry(FakeTexture("orm-${++seq}"), t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kMrLocal = OrmRepackKey(localA, remoteA, 64)
            val kOccLocal = OrmRepackKey(remoteA, localB, 64)
            val kBothLocal = OrmRepackKey(localA, localB, 64)
            val kRemote = OrmRepackKey(remoteA, remoteB, 64)
            val e1 = checkNotNull(cache.getOrUpload(kMrLocal, ormResult()))
            val e2 = checkNotNull(cache.getOrUpload(kOccLocal, ormResult()))
            val e3 = checkNotNull(cache.getOrUpload(kBothLocal, ormResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, ormResult()))

            assertEquals(3, cache.evictLocalTextures())
            assertNull(cache.peek(kMrLocal))
            assertNull(cache.peek(kOccLocal))
            assertNull(cache.peek(kBothLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                    "before:${e3.texture.label}",
                    "destroy:${e3.texture.label}",
                ),
                events,
            )
        }

        // 2. FilamentClearcoatIridescenceCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentClearcoatIridescenceCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentClearcoatIridescenceCacheBase.Entry(FakeTexture("ccir-${++seq}"), t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kCcLocal = ClearcoatIridescencePackKey(localA, t, remoteA, t, remoteB, t, 64)
            val kIrLocal = ClearcoatIridescencePackKey(remoteA, t, localA, t, remoteB, t, 64)
            val kThLocal = ClearcoatIridescencePackKey(remoteA, t, remoteB, t, localB, t, 64)
            val kRemote = ClearcoatIridescencePackKey(remoteA, t, remoteB, t, remoteC, t, 64)
            val e1 = checkNotNull(cache.getOrUpload(kCcLocal, clearcoatIridescenceResult()))
            val e2 = checkNotNull(cache.getOrUpload(kIrLocal, clearcoatIridescenceResult()))
            val e3 = checkNotNull(cache.getOrUpload(kThLocal, clearcoatIridescenceResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, clearcoatIridescenceResult()))

            assertEquals(3, cache.evictLocalTextures())
            assertNull(cache.peek(kCcLocal))
            assertNull(cache.peek(kIrLocal))
            assertNull(cache.peek(kThLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                    "before:${e3.texture.label}",
                    "destroy:${e3.texture.label}",
                ),
                events,
            )
        }

        // 3. FilamentDiffuseTransmissionCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentDiffuseTransmissionCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentDiffuseTransmissionCacheBase.Entry(FakeTexture("dt-${++seq}"), false, t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kColorLocal = DiffuseTransmissionPackKey(localA, t, remoteA, t, 64)
            val kFactorLocal = DiffuseTransmissionPackKey(remoteA, t, localB, t, 64)
            val kRemote = DiffuseTransmissionPackKey(remoteA, t, remoteB, t, 64)
            val e1 = checkNotNull(cache.getOrUpload(kColorLocal, diffuseTransmissionResult()))
            val e2 = checkNotNull(cache.getOrUpload(kFactorLocal, diffuseTransmissionResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, diffuseTransmissionResult()))

            assertEquals(2, cache.evictLocalTextures())
            assertNull(cache.peek(kColorLocal))
            assertNull(cache.peek(kFactorLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                ),
                events,
            )
        }

        // 4. FilamentSplitSpecularCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentSplitSpecularCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentSplitSpecularCacheBase.Entry(FakeTexture("spec-${++seq}"), false, t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kFirstLocal = SplitSpecularKey(localA, t, remoteA, t, 64)
            val kSecondLocal = SplitSpecularKey(remoteA, t, localB, t, 64)
            val kRemote = SplitSpecularKey(remoteA, t, remoteB, t, 64)
            val e1 = checkNotNull(cache.getOrUpload(kFirstLocal, splitSpecularResult()))
            val e2 = checkNotNull(cache.getOrUpload(kSecondLocal, splitSpecularResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, splitSpecularResult()))

            assertEquals(2, cache.evictLocalTextures())
            assertNull(cache.peek(kFirstLocal))
            assertNull(cache.peek(kSecondLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                ),
                events,
            )
        }

        // 5. FilamentSplitTransmissionThicknessCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentSplitTransmissionThicknessCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentSplitTransmissionThicknessCacheBase.Entry(FakeTexture("tt-${++seq}"), t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kFirstLocal = SplitTransmissionThicknessKey(localA, t, remoteA, t, 64)
            val kSecondLocal = SplitTransmissionThicknessKey(remoteA, t, localB, t, 64)
            val kRemote = SplitTransmissionThicknessKey(remoteA, t, remoteB, t, 64)
            val e1 = checkNotNull(cache.getOrUpload(kFirstLocal, splitTransmissionThicknessResult()))
            val e2 = checkNotNull(cache.getOrUpload(kSecondLocal, splitTransmissionThicknessResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, splitTransmissionThicknessResult()))

            assertEquals(2, cache.evictLocalTextures())
            assertNull(cache.peek(kFirstLocal))
            assertNull(cache.peek(kSecondLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                ),
                events,
            )
        }

        // 6. FilamentSplitClearcoatCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentSplitClearcoatCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentSplitClearcoatCacheBase.Entry(FakeTexture("cc-${++seq}"), t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kFirstLocal = SplitClearcoatKey(localA, t, remoteA, t, 64)
            val kSecondLocal = SplitClearcoatKey(remoteA, t, localB, t, 64)
            val kRemote = SplitClearcoatKey(remoteA, t, remoteB, t, 64)
            val e1 = checkNotNull(cache.getOrUpload(kFirstLocal, splitClearcoatResult()))
            val e2 = checkNotNull(cache.getOrUpload(kSecondLocal, splitClearcoatResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, splitClearcoatResult()))

            assertEquals(2, cache.evictLocalTextures())
            assertNull(cache.peek(kFirstLocal))
            assertNull(cache.peek(kSecondLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                ),
                events,
            )
        }

        // 7. FilamentSplitSheenCacheBase
        run {
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            var seq = 0
            val cache = FilamentSplitSheenCacheBase(
                maxEntries = 16,
                maxBytes = 4096L,
                uploadTexture = { FilamentSplitSheenCacheBase.Entry(FakeTexture("sheen-${++seq}"), false, t, entryBytes) },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.label}"
                    immediateFlags += immediate
                },
            ).apply {
                onBeforeDestroyTexture = { tex -> events += "before:${tex.label}" }
            }
            val kFirstLocal = SplitSheenKey(localA, t, remoteA, t, 64)
            val kSecondLocal = SplitSheenKey(remoteA, t, localB, t, 64)
            val kRemote = SplitSheenKey(remoteA, t, remoteB, t, 64)
            val e1 = checkNotNull(cache.getOrUpload(kFirstLocal, splitSheenResult()))
            val e2 = checkNotNull(cache.getOrUpload(kSecondLocal, splitSheenResult()))
            val _ = checkNotNull(cache.getOrUpload(kRemote, splitSheenResult()))

            assertEquals(2, cache.evictLocalTextures())
            assertNull(cache.peek(kFirstLocal))
            assertNull(cache.peek(kSecondLocal))
            assertNotNull(cache.peek(kRemote))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${e1.texture.label}",
                    "destroy:${e1.texture.label}",
                    "before:${e2.texture.label}",
                    "destroy:${e2.texture.label}",
                ),
                events,
            )
        }
    }

    @Test
    fun `shared Filament eviction helpers clear all 7 CPU and GPU cache pairs on direct flush and destroy callbacks`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val targetId = UUID(2L, 201L)
            val localId = localTextureId("local-flush")
            val otherId = UUID(2L, 202L)
            val keepA = UUID(2L, 203L)
            val keepB = UUID(2L, 204L)
            val t = TextureTransform()
            val destroyedEvents = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()

            var seq = 0
            val ormGpu = FilamentOrmRepackCacheBase(
                uploadTexture = { FilamentOrmRepackCacheBase.Entry(FakeTexture("orm-${++seq}"), t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val ccIrGpu = FilamentClearcoatIridescenceCacheBase(
                uploadTexture = { FilamentClearcoatIridescenceCacheBase.Entry(FakeTexture("ccir-${++seq}"), t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val dtGpu = FilamentDiffuseTransmissionCacheBase(
                uploadTexture = { FilamentDiffuseTransmissionCacheBase.Entry(FakeTexture("dt-${++seq}"), false, t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val specGpu = FilamentSplitSpecularCacheBase(
                uploadTexture = { FilamentSplitSpecularCacheBase.Entry(FakeTexture("spec-${++seq}"), false, t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val ttGpu = FilamentSplitTransmissionThicknessCacheBase(
                uploadTexture = { FilamentSplitTransmissionThicknessCacheBase.Entry(FakeTexture("tt-${++seq}"), t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val ccGpu = FilamentSplitClearcoatCacheBase(
                uploadTexture = { FilamentSplitClearcoatCacheBase.Entry(FakeTexture("cc-${++seq}"), t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val sheenGpu = FilamentSplitSheenCacheBase(
                uploadTexture = { FilamentSplitSheenCacheBase.Entry(FakeTexture("sheen-${++seq}"), false, t, 64L) },
                destroyTextureFn = { tex, imm ->
                    destroyedEvents += "destroy:${tex.label}"
                    immediateFlags += imm
                },
            ).apply { onBeforeDestroyTexture = { tex -> destroyedEvents += "before:${tex.label}" } }

            val ormGpuLazy = lazyOf(ormGpu)
            val ccIrGpuLazy = lazyOf(ccIrGpu)
            val dtGpuLazy = lazyOf(dtGpu)
            val specGpuLazy = lazyOf(specGpu)
            val ttGpuLazy = lazyOf(ttGpu)
            val ccGpuLazy = lazyOf(ccGpu)
            val sheenGpuLazy = lazyOf(sheenGpu)

            val ormCpu = OrmRepackCache(workerScope = scope, ownsScope = false)
            val ccIrCpu = ClearcoatIridescencePackCache(workerScope = scope, ownsScope = false)
            val dtCpu = DiffuseTransmissionPackCache(workerScope = scope, ownsScope = false)
            val specCpu = SplitSpecularPackCache(workerScope = scope, ownsScope = false)
            val ttCpu = SplitTransmissionThicknessPackCache(workerScope = scope, ownsScope = false)
            val ccCpu = SplitClearcoatPackCache(workerScope = scope, ownsScope = false)
            val sheenCpu = SplitSheenPackCache(workerScope = scope, ownsScope = false)

            // Seed target, local, and remote-keep entries in all 7 GPU and 7 CPU caches.
            val ormTarget = OrmRepackKey(targetId, otherId, 64)
            val ormLocal = OrmRepackKey(localId, otherId, 64)
            val ormKeep = OrmRepackKey(keepA, keepB, 64)
            val _ = checkNotNull(ormGpu.getOrUpload(ormTarget, ormResult()))
            val _ = checkNotNull(ormGpu.getOrUpload(ormLocal, ormResult()))
            val _ = checkNotNull(ormGpu.getOrUpload(ormKeep, ormResult()))
            val _ = ormCpu.put(ormTarget, ormResult())
            val _ = ormCpu.put(ormLocal, ormResult())
            val _ = ormCpu.put(ormKeep, ormResult())

            val ccIrTarget = ClearcoatIridescencePackKey(targetId, t, otherId, t, null, t, 64)
            val ccIrLocal = ClearcoatIridescencePackKey(localId, t, otherId, t, null, t, 64)
            val ccIrKeep = ClearcoatIridescencePackKey(keepA, t, keepB, t, null, t, 64)
            val _ = checkNotNull(ccIrGpu.getOrUpload(ccIrTarget, clearcoatIridescenceResult()))
            val _ = checkNotNull(ccIrGpu.getOrUpload(ccIrLocal, clearcoatIridescenceResult()))
            val _ = checkNotNull(ccIrGpu.getOrUpload(ccIrKeep, clearcoatIridescenceResult()))
            val _ = ccIrCpu.put(ccIrTarget, clearcoatIridescenceResult())
            val _ = ccIrCpu.put(ccIrLocal, clearcoatIridescenceResult())
            val _ = ccIrCpu.put(ccIrKeep, clearcoatIridescenceResult())

            val dtTarget = DiffuseTransmissionPackKey(targetId, t, otherId, t, 64)
            val dtLocal = DiffuseTransmissionPackKey(localId, t, otherId, t, 64)
            val dtKeep = DiffuseTransmissionPackKey(keepA, t, keepB, t, 64)
            val _ = checkNotNull(dtGpu.getOrUpload(dtTarget, diffuseTransmissionResult()))
            val _ = checkNotNull(dtGpu.getOrUpload(dtLocal, diffuseTransmissionResult()))
            val _ = checkNotNull(dtGpu.getOrUpload(dtKeep, diffuseTransmissionResult()))
            val _ = dtCpu.put(dtTarget, diffuseTransmissionResult())
            val _ = dtCpu.put(dtLocal, diffuseTransmissionResult())
            val _ = dtCpu.put(dtKeep, diffuseTransmissionResult())

            val specTarget = SplitSpecularKey(targetId, t, otherId, t, 64)
            val specLocal = SplitSpecularKey(localId, t, otherId, t, 64)
            val specKeep = SplitSpecularKey(keepA, t, keepB, t, 64)
            val _ = checkNotNull(specGpu.getOrUpload(specTarget, splitSpecularResult()))
            val _ = checkNotNull(specGpu.getOrUpload(specLocal, splitSpecularResult()))
            val _ = checkNotNull(specGpu.getOrUpload(specKeep, splitSpecularResult()))
            val _ = specCpu.put(specTarget, splitSpecularResult())
            val _ = specCpu.put(specLocal, splitSpecularResult())
            val _ = specCpu.put(specKeep, splitSpecularResult())

            val ttTarget = SplitTransmissionThicknessKey(targetId, t, otherId, t, 64)
            val ttLocal = SplitTransmissionThicknessKey(localId, t, otherId, t, 64)
            val ttKeep = SplitTransmissionThicknessKey(keepA, t, keepB, t, 64)
            val _ = checkNotNull(ttGpu.getOrUpload(ttTarget, splitTransmissionThicknessResult()))
            val _ = checkNotNull(ttGpu.getOrUpload(ttLocal, splitTransmissionThicknessResult()))
            val _ = checkNotNull(ttGpu.getOrUpload(ttKeep, splitTransmissionThicknessResult()))
            val _ = ttCpu.put(ttTarget, splitTransmissionThicknessResult())
            val _ = ttCpu.put(ttLocal, splitTransmissionThicknessResult())
            val _ = ttCpu.put(ttKeep, splitTransmissionThicknessResult())

            val ccTarget = SplitClearcoatKey(targetId, t, otherId, t, 64)
            val ccLocal = SplitClearcoatKey(localId, t, otherId, t, 64)
            val ccKeep = SplitClearcoatKey(keepA, t, keepB, t, 64)
            val _ = checkNotNull(ccGpu.getOrUpload(ccTarget, splitClearcoatResult()))
            val _ = checkNotNull(ccGpu.getOrUpload(ccLocal, splitClearcoatResult()))
            val _ = checkNotNull(ccGpu.getOrUpload(ccKeep, splitClearcoatResult()))
            val _ = ccCpu.put(ccTarget, splitClearcoatResult())
            val _ = ccCpu.put(ccLocal, splitClearcoatResult())
            val _ = ccCpu.put(ccKeep, splitClearcoatResult())

            val sheenTarget = SplitSheenKey(targetId, t, otherId, t, 64)
            val sheenLocal = SplitSheenKey(localId, t, otherId, t, 64)
            val sheenKeep = SplitSheenKey(keepA, t, keepB, t, 64)
            val _ = checkNotNull(sheenGpu.getOrUpload(sheenTarget, splitSheenResult()))
            val _ = checkNotNull(sheenGpu.getOrUpload(sheenLocal, splitSheenResult()))
            val _ = checkNotNull(sheenGpu.getOrUpload(sheenKeep, splitSheenResult()))
            val _ = sheenCpu.put(sheenTarget, splitSheenResult())
            val _ = sheenCpu.put(sheenLocal, splitSheenResult())
            val _ = sheenCpu.put(sheenKeep, splitSheenResult())

            // 1. Progressive resolution upgrade (non-null replacement) must NOT evict derived PBR caches.
            assertEquals(
                0,
                evictFilamentDerivedPbrCachesOnTextureDestroy(
                    textureId = targetId,
                    replacement = FakeTexture("upgraded"),
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )
            assertTrue(destroyedEvents.isEmpty())

            // 2. Direct targeted flush eviction (even when gpuTextures misses and never fires onBeforeDestroyTexture)
            //    evicts all 7 GPU + 7 CPU entries for targetId.
            assertEquals(
                14,
                evictFilamentDerivedPbrCachesBySourceTextureId(
                    sourceId = targetId,
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )
            assertNull(ormGpu.peek(ormTarget))
            assertNull(ormCpu.get(ormTarget))
            assertNull(ccIrGpu.peek(ccIrTarget))
            assertNull(ccIrCpu.get(ccIrTarget))
            assertNull(dtGpu.peek(dtTarget))
            assertNull(dtCpu.get(dtTarget))
            assertNull(specGpu.peek(specTarget))
            assertNull(specCpu.get(specTarget))
            assertNull(ttGpu.peek(ttTarget))
            assertNull(ttCpu.get(ttTarget))
            assertNull(ccGpu.peek(ccTarget))
            assertNull(ccCpu.get(ccTarget))
            assertNull(sheenGpu.peek(sheenTarget))
            assertNull(sheenCpu.get(sheenTarget))
            assertEquals(14, destroyedEvents.size)
            assertTrue(immediateFlags.all { !it })

            // 3. Re-seed targetId and verify null-replacement destroy callback helper evicts all 14 entries.
            destroyedEvents.clear()
            immediateFlags.clear()
            val _ = checkNotNull(ormGpu.getOrUpload(ormTarget, ormResult()))
            val _ = ormCpu.put(ormTarget, ormResult())
            val _ = checkNotNull(ccIrGpu.getOrUpload(ccIrTarget, clearcoatIridescenceResult()))
            val _ = ccIrCpu.put(ccIrTarget, clearcoatIridescenceResult())
            val _ = checkNotNull(dtGpu.getOrUpload(dtTarget, diffuseTransmissionResult()))
            val _ = dtCpu.put(dtTarget, diffuseTransmissionResult())
            val _ = checkNotNull(specGpu.getOrUpload(specTarget, splitSpecularResult()))
            val _ = specCpu.put(specTarget, splitSpecularResult())
            val _ = checkNotNull(ttGpu.getOrUpload(ttTarget, splitTransmissionThicknessResult()))
            val _ = ttCpu.put(ttTarget, splitTransmissionThicknessResult())
            val _ = checkNotNull(ccGpu.getOrUpload(ccTarget, splitClearcoatResult()))
            val _ = ccCpu.put(ccTarget, splitClearcoatResult())
            val _ = checkNotNull(sheenGpu.getOrUpload(sheenTarget, splitSheenResult()))
            val _ = sheenCpu.put(sheenTarget, splitSheenResult())

            assertEquals(
                14,
                evictFilamentDerivedPbrCachesOnTextureDestroy(
                    textureId = targetId,
                    replacement = null,
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )
            assertEquals(14, destroyedEvents.size)
            assertTrue(immediateFlags.all { !it })

            // 4. Direct local texture flush evicts all 7 GPU + 7 CPU local entries while preserving remote entries.
            destroyedEvents.clear()
            immediateFlags.clear()
            assertEquals(
                14,
                evictFilamentDerivedPbrLocalTextures(
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )
            assertEquals(14, destroyedEvents.size)
            assertTrue(immediateFlags.all { !it })

            assertNull(ormGpu.peek(ormLocal))
            assertNull(ccIrGpu.peek(ccIrLocal))
            assertNull(dtGpu.peek(dtLocal))
            assertNull(specGpu.peek(specLocal))
            assertNull(ttGpu.peek(ttLocal))
            assertNull(ccGpu.peek(ccLocal))
            assertNull(sheenGpu.peek(sheenLocal))
            assertNull(ormCpu.get(ormLocal))
            assertNull(ccIrCpu.get(ccIrLocal))
            assertNull(dtCpu.get(dtLocal))
            assertNull(specCpu.get(specLocal))
            assertNull(ttCpu.get(ttLocal))
            assertNull(ccCpu.get(ccLocal))
            assertNull(sheenCpu.get(sheenLocal))

            // Remote entries remain intact in all 7 GPU and 7 CPU caches.
            assertNotNull(ormGpu.peek(ormKeep))
            assertNotNull(ccIrGpu.peek(ccIrKeep))
            assertNotNull(dtGpu.peek(dtKeep))
            assertNotNull(specGpu.peek(specKeep))
            assertNotNull(ttGpu.peek(ttKeep))
            assertNotNull(ccGpu.peek(ccKeep))
            assertNotNull(sheenGpu.peek(sheenKeep))
            assertNotNull(ormCpu.get(ormKeep))
            assertNotNull(ccIrCpu.get(ccIrKeep))
            assertNotNull(dtCpu.get(dtKeep))
            assertNotNull(specCpu.get(specKeep))
            assertNotNull(ttCpu.get(ttKeep))
            assertNotNull(ccCpu.get(ccKeep))
            assertNotNull(sheenCpu.get(sheenKeep))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `uninitialized lazy Filament GPU caches remain uninitialized while CPU pack caches are evicted`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val targetId = UUID(3L, 301L)
            val localId = localTextureId("local-uninit")
            val otherId = UUID(3L, 302L)
            val t = TextureTransform()

            val ormGpuLazy = lazy<FilamentOrmRepackCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("ormRepackGpuCacheLazy must not be initialized during eviction")
            }
            val ccIrGpuLazy = lazy<FilamentClearcoatIridescenceCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("clearcoatIridescenceGpuCacheLazy must not be initialized during eviction")
            }
            val dtGpuLazy = lazy<FilamentDiffuseTransmissionCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("diffuseTransmissionGpuCacheLazy must not be initialized during eviction")
            }
            val specGpuLazy = lazy<FilamentSplitSpecularCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("splitSpecularGpuCacheLazy must not be initialized during eviction")
            }
            val ttGpuLazy = lazy<FilamentSplitTransmissionThicknessCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("splitTransmissionThicknessGpuCacheLazy must not be initialized during eviction")
            }
            val ccGpuLazy = lazy<FilamentSplitClearcoatCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("splitClearcoatGpuCacheLazy must not be initialized during eviction")
            }
            val sheenGpuLazy = lazy<FilamentSplitSheenCacheBase<FakeTexture>>(LazyThreadSafetyMode.NONE) {
                error("splitSheenGpuCacheLazy must not be initialized during eviction")
            }

            val ormCpu = OrmRepackCache(workerScope = scope, ownsScope = false)
            val ccIrCpu = ClearcoatIridescencePackCache(workerScope = scope, ownsScope = false)
            val dtCpu = DiffuseTransmissionPackCache(workerScope = scope, ownsScope = false)
            val specCpu = SplitSpecularPackCache(workerScope = scope, ownsScope = false)
            val ttCpu = SplitTransmissionThicknessPackCache(workerScope = scope, ownsScope = false)
            val ccCpu = SplitClearcoatPackCache(workerScope = scope, ownsScope = false)
            val sheenCpu = SplitSheenPackCache(workerScope = scope, ownsScope = false)

            val ormTarget = OrmRepackKey(targetId, otherId, 64)
            val ormLocal = OrmRepackKey(localId, otherId, 64)
            val ccIrTarget = ClearcoatIridescencePackKey(targetId, t, otherId, t, null, t, 64)
            val ccIrLocal = ClearcoatIridescencePackKey(localId, t, otherId, t, null, t, 64)
            val dtTarget = DiffuseTransmissionPackKey(targetId, t, otherId, t, 64)
            val dtLocal = DiffuseTransmissionPackKey(localId, t, otherId, t, 64)
            val specTarget = SplitSpecularKey(targetId, t, otherId, t, 64)
            val specLocal = SplitSpecularKey(localId, t, otherId, t, 64)
            val ttTarget = SplitTransmissionThicknessKey(targetId, t, otherId, t, 64)
            val ttLocal = SplitTransmissionThicknessKey(localId, t, otherId, t, 64)
            val ccTarget = SplitClearcoatKey(targetId, t, otherId, t, 64)
            val ccLocal = SplitClearcoatKey(localId, t, otherId, t, 64)
            val sheenTarget = SplitSheenKey(targetId, t, otherId, t, 64)
            val sheenLocal = SplitSheenKey(localId, t, otherId, t, 64)

            val _ = ormCpu.put(ormTarget, ormResult())
            val _ = ormCpu.put(ormLocal, ormResult())
            val _ = ccIrCpu.put(ccIrTarget, clearcoatIridescenceResult())
            val _ = ccIrCpu.put(ccIrLocal, clearcoatIridescenceResult())
            val _ = dtCpu.put(dtTarget, diffuseTransmissionResult())
            val _ = dtCpu.put(dtLocal, diffuseTransmissionResult())
            val _ = specCpu.put(specTarget, splitSpecularResult())
            val _ = specCpu.put(specLocal, splitSpecularResult())
            val _ = ttCpu.put(ttTarget, splitTransmissionThicknessResult())
            val _ = ttCpu.put(ttLocal, splitTransmissionThicknessResult())
            val _ = ccCpu.put(ccTarget, splitClearcoatResult())
            val _ = ccCpu.put(ccLocal, splitClearcoatResult())
            val _ = sheenCpu.put(sheenTarget, splitSheenResult())
            val _ = sheenCpu.put(sheenLocal, splitSheenResult())

            assertEquals(
                7,
                evictFilamentDerivedPbrCachesBySourceTextureId(
                    sourceId = targetId,
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )
            assertEquals(
                7,
                evictFilamentDerivedPbrLocalTextures(
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )
            assertEquals(
                0,
                evictFilamentDerivedPbrCachesOnTextureDestroy(
                    textureId = targetId,
                    replacement = null,
                    ormRepackGpuCacheLazy = ormGpuLazy,
                    ormRepackPackCache = ormCpu,
                    clearcoatIridescenceGpuCacheLazy = ccIrGpuLazy,
                    clearcoatIridescencePackCache = ccIrCpu,
                    diffuseTransmissionGpuCacheLazy = dtGpuLazy,
                    diffuseTransmissionPackCache = dtCpu,
                    splitSpecularGpuCacheLazy = specGpuLazy,
                    splitSpecularPackCache = specCpu,
                    splitTransmissionThicknessGpuCacheLazy = ttGpuLazy,
                    splitTransmissionThicknessPackCache = ttCpu,
                    splitClearcoatGpuCacheLazy = ccGpuLazy,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCacheLazy = sheenGpuLazy,
                    splitSheenPackCache = sheenCpu,
                ),
            )

            assertFalse(ormGpuLazy.isInitialized())
            assertFalse(ccIrGpuLazy.isInitialized())
            assertFalse(dtGpuLazy.isInitialized())
            assertFalse(specGpuLazy.isInitialized())
            assertFalse(ttGpuLazy.isInitialized())
            assertFalse(ccGpuLazy.isInitialized())
            assertFalse(sheenGpuLazy.isInitialized())

            assertNull(ormCpu.get(ormTarget))
            assertNull(ormCpu.get(ormLocal))
            assertNull(ccIrCpu.get(ccIrTarget))
            assertNull(ccIrCpu.get(ccIrLocal))
            assertNull(dtCpu.get(dtTarget))
            assertNull(dtCpu.get(dtLocal))
            assertNull(specCpu.get(specTarget))
            assertNull(specCpu.get(specLocal))
            assertNull(ttCpu.get(ttTarget))
            assertNull(ttCpu.get(ttLocal))
            assertNull(ccCpu.get(ccTarget))
            assertNull(ccCpu.get(ccLocal))
            assertNull(sheenCpu.get(sheenTarget))
            assertNull(sheenCpu.get(sheenLocal))
        } finally {
            scope.cancel()
        }
    }
}
