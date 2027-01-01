package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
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
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

class GlesSplitMaterialEvictionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingGlOps(
        private var nextHandle: Int = 700,
    ) : GlesTextureGlOps {
        var boundTextureId: Int = 0
        val deletedIds = ArrayList<Int>()
        val floatParams = ArrayList<Triple<Int, Int, Float>>()

        override fun glGenTexture(): Int = nextHandle++

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedIds.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) {
            boundTextureId = texture
        }

        override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit

        override fun glTexParameterf(target: Int, pname: Int, param: Float) {
            val _ = floatParams.add(Triple(boundTextureId, pname, param))
        }

        override fun glPixelStorei(pname: Int, param: Int) = Unit

        override fun glTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) = Unit

        override fun glCompressedTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            imageSize: Int,
            data: ByteBuffer,
        ) = Unit

        override fun glGenerateMipmap(target: Int) = Unit

        override fun glGetError(): Int = GLES20.GL_NO_ERROR
    }

    private fun localTextureId(): UUID {
        val registry = LocalTextureRegistry()
        val (entry, _) = registry.register(
            displayName = "LocalTex",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4) { 0x7F },
            hasAlpha = true,
            pngBytes = byteArrayOf(1, 2, 3, 4),
        )
        return entry.id
    }

    private fun mipData(
        format: TexturePixelFormat,
        usage: TextureUsage,
        bytesPerPixel: Int,
    ): TextureData = TextureData(
        width = 4,
        height = 4,
        hasAlpha = bytesPerPixel == 4,
        levels = listOf(
            ByteArray(4 * 4 * bytesPerPixel) { 0x40 },
            ByteArray(2 * 2 * bytesPerPixel) { 0x40 },
            ByteArray(1 * 1 * bytesPerPixel) { 0x40 },
        ),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = 4,
        pixelFormat = format,
        usage = usage,
        isTopDown = false,
    )

    private fun packedSpecular(): PackedSpecularResult {
        val data = mipData(TexturePixelFormat.RGBA8, TextureUsage.SRGB_COLOR, 4)
        return PackedSpecularResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = data.levels.sumOf { it.size.toLong() },
        )
    }

    private fun packedClearcoat(): PackedClearcoatResult {
        val data = mipData(TexturePixelFormat.RG8, TextureUsage.LINEAR_DATA, 2)
        return PackedClearcoatResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = data.levels.sumOf { it.size.toLong() },
        )
    }

    private fun packedSheen(): PackedSheenResult {
        val data = mipData(TexturePixelFormat.RGBA8, TextureUsage.SRGB_COLOR, 4)
        return PackedSheenResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = data.levels.sumOf { it.size.toLong() },
        )
    }

    private fun packedTransmissionThickness(): PackedTransmissionThicknessResult {
        val data = mipData(TexturePixelFormat.RG8, TextureUsage.LINEAR_DATA, 2)
        return PackedTransmissionThicknessResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = data.levels.sumOf { it.size.toLong() },
        )
    }

    private fun packedDiffuseTransmission(): PackedDiffuseTransmissionResult {
        val data = mipData(TexturePixelFormat.RGBA8, TextureUsage.SRGB_COLOR, 4)
        return PackedDiffuseTransmissionResult(
            data = data,
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = data.levels.sumOf { it.size.toLong() },
        )
    }

    private fun solidRgba8(): TextureData = TextureData(
        width = 4,
        height = 4,
        hasAlpha = true,
        levels = listOf(ByteArray(4 * 4 * 4) { 0x55 }),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = 4,
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.LINEAR_DATA,
        isTopDown = false,
    )

    private fun drawItemWithSplitTextures(
        specularGlId: Int = 0,
        clearcoatGlId: Int = 0,
        sheenGlId: Int = 0,
        transmissionThicknessGlId: Int = 0,
        diffuseTransmissionChannelMask: Float = DiffuseTransmissionChannelMask.NONE,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = 1L,
        mesh = "mesh",
        modelMatrix = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        },
        textureGlId = 1,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        repeatU = 1f,
        repeatV = 1f,
        offsetU = 0f,
        offsetV = 0f,
        cosRot = 1f,
        sinRot = 0f,
        alphaCutoff = 0f,
        glow = 0f,
        fullbright = false,
        isTransparent = false,
        isRigged = false,
        boneMatrices = null,
        boneCount = 0,
        distSq = 1f,
        isPbr = true,
        specularTexGlId = specularGlId,
        hasSpecularMap = specularGlId != 0,
        clearcoatTexGlId = clearcoatGlId,
        hasClearcoatMap = clearcoatGlId != 0,
        sheenTexGlId = sheenGlId,
        hasSheenMap = sheenGlId != 0,
        transmissionThicknessTexGlId = transmissionThicknessGlId,
        hasTransmissionThicknessMap = transmissionThicknessGlId != 0,
        diffuseTransmissionChannelMask = diffuseTransmissionChannelMask,
    )

    @Test
    fun `split material keys match either source UUID slot and local texture IDs`() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val c = UUID.randomUUID()
        val local = localTextureId()
        val t = TextureTransform()

        val specKey = SplitSpecularKey(a, t, b, t, 4)
        assertTrue(specKey.referencesSourceTexture(a))
        assertTrue(specKey.referencesSourceTexture(b))
        assertFalse(specKey.referencesSourceTexture(c))
        assertFalse(specKey.referencesLocalTexture())
        assertTrue(SplitSpecularKey(local, t, b, t, 4).referencesLocalTexture())
        assertTrue(SplitSpecularKey(a, t, local, t, 4).referencesLocalTexture())

        val ccKey = SplitClearcoatKey(a, t, b, t, 4)
        assertTrue(ccKey.referencesSourceTexture(a))
        assertTrue(ccKey.referencesSourceTexture(b))
        assertFalse(ccKey.referencesSourceTexture(c))
        assertFalse(ccKey.referencesLocalTexture())
        assertTrue(SplitClearcoatKey(local, t, b, t, 4).referencesLocalTexture())
        assertTrue(SplitClearcoatKey(a, t, local, t, 4).referencesLocalTexture())

        val sheenKey = SplitSheenKey(a, t, b, t, 4)
        assertTrue(sheenKey.referencesSourceTexture(a))
        assertTrue(sheenKey.referencesSourceTexture(b))
        assertFalse(sheenKey.referencesSourceTexture(c))
        assertFalse(sheenKey.referencesLocalTexture())
        assertTrue(SplitSheenKey(local, t, b, t, 4).referencesLocalTexture())
        assertTrue(SplitSheenKey(a, t, local, t, 4).referencesLocalTexture())

        val ttKey = SplitTransmissionThicknessKey(a, t, b, t, 4)
        assertTrue(ttKey.referencesSourceTexture(a))
        assertTrue(ttKey.referencesSourceTexture(b))
        assertFalse(ttKey.referencesSourceTexture(c))
        assertFalse(ttKey.referencesLocalTexture())
        assertTrue(SplitTransmissionThicknessKey(local, t, b, t, 4).referencesLocalTexture())
        assertTrue(SplitTransmissionThicknessKey(a, t, local, t, 4).referencesLocalTexture())

        val dtKey = DiffuseTransmissionPackKey(a, t, b, t, 4)
        assertTrue(dtKey.referencesSourceTexture(a))
        assertTrue(dtKey.referencesSourceTexture(b))
        assertFalse(dtKey.referencesSourceTexture(c))
        assertFalse(dtKey.referencesLocalTexture())
        assertTrue(DiffuseTransmissionPackKey(local, t, b, t, 4).referencesLocalTexture())
        assertTrue(DiffuseTransmissionPackKey(a, t, local, t, 4).referencesLocalTexture())
    }

    @Test
    fun `all five GLES GPU split-material caches evict selectively, update anisotropy set, invoke callback, and delete GL texture`() {
        val targetId = UUID.randomUUID()
        val otherA = UUID.randomUUID()
        val otherB = UUID.randomUUID()
        val localId = localTextureId()
        val t = TextureTransform()

        // 1. GlesSplitSpecularCache
        run {
            val glOps = RecordingGlOps(nextHandle = 100)
            val cache = GlesSplitSpecularCache(glOps = glOps, isEs3 = true, maxTextureAnisotropy = 8f)
            val beforeDestroy = ArrayList<Int>()
            cache.onBeforeDestroyTexture = { beforeDestroy += it }

            val matchingFirst = SplitSpecularKey(targetId, t, otherA, t, 4)
            val matchingSecond = SplitSpecularKey(otherA, t, targetId, t, 4)
            val localKey = SplitSpecularKey(localId, t, otherB, t, 4)
            val unrelated = SplitSpecularKey(otherA, t, otherB, t, 4)

            val e1 = checkNotNull(cache.getOrUpload(matchingFirst, packedSpecular(), useSrgbInternalFormat = true))
            val e2 = checkNotNull(cache.getOrUpload(matchingSecond, packedSpecular(), useSrgbInternalFormat = true))
            val eLocal = checkNotNull(cache.getOrUpload(localKey, packedSpecular(), useSrgbInternalFormat = true))
            val eKeep = checkNotNull(cache.getOrUpload(unrelated, packedSpecular(), useSrgbInternalFormat = true))

            assertEquals(2, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(matchingFirst))
            assertNull(cache.peek(matchingSecond))
            assertNotNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(e1.glId, e2.glId), beforeDestroy)
            assertEquals(listOf(e1.glId, e2.glId), glOps.deletedIds)

            assertEquals(1, cache.evictLocalTextures())
            assertNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(e1.glId, e2.glId, eLocal.glId), beforeDestroy)
            assertEquals(listOf(e1.glId, e2.glId, eLocal.glId), glOps.deletedIds)

            glOps.floatParams.clear()
            assertTrue(cache.setAnisotropy(4f))
            assertEquals(listOf(eKeep.glId), glOps.floatParams.map { it.first })
        }

        // 2. GlesSplitClearcoatCache
        run {
            val glOps = RecordingGlOps(nextHandle = 200)
            val cache = GlesSplitClearcoatCache(glOps = glOps, isEs3 = true, maxTextureAnisotropy = 8f)
            val beforeDestroy = ArrayList<Int>()
            cache.onBeforeDestroyTexture = { beforeDestroy += it }

            val matching = SplitClearcoatKey(otherA, t, targetId, t, 4)
            val localKey = SplitClearcoatKey(localId, t, otherB, t, 4)
            val unrelated = SplitClearcoatKey(otherA, t, otherB, t, 4)

            val eMatch = checkNotNull(cache.getOrUpload(matching, packedClearcoat()))
            val eLocal = checkNotNull(cache.getOrUpload(localKey, packedClearcoat()))
            val eKeep = checkNotNull(cache.getOrUpload(unrelated, packedClearcoat()))

            assertEquals(1, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(matching))
            assertEquals(listOf(eMatch.glId), beforeDestroy)
            assertEquals(listOf(eMatch.glId), glOps.deletedIds)

            assertEquals(1, cache.evictLocalTextures())
            assertNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(eMatch.glId, eLocal.glId), glOps.deletedIds)

            glOps.floatParams.clear()
            assertTrue(cache.setAnisotropy(4f))
            assertEquals(listOf(eKeep.glId), glOps.floatParams.map { it.first })
        }

        // 3. GlesSplitSheenCache
        run {
            val glOps = RecordingGlOps(nextHandle = 300)
            val cache = GlesSplitSheenCache(glOps = glOps, isEs3 = true, maxTextureAnisotropy = 8f)
            val beforeDestroy = ArrayList<Int>()
            cache.onBeforeDestroyTexture = { beforeDestroy += it }

            val matching = SplitSheenKey(targetId, t, otherA, t, 4)
            val localKey = SplitSheenKey(otherB, t, localId, t, 4)
            val unrelated = SplitSheenKey(otherA, t, otherB, t, 4)

            val eMatch = checkNotNull(cache.getOrUpload(matching, packedSheen(), useSrgbInternalFormat = true))
            val eLocal = checkNotNull(cache.getOrUpload(localKey, packedSheen(), useSrgbInternalFormat = true))
            val eKeep = checkNotNull(cache.getOrUpload(unrelated, packedSheen(), useSrgbInternalFormat = true))

            assertEquals(1, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(matching))
            assertEquals(listOf(eMatch.glId), beforeDestroy)
            assertEquals(listOf(eMatch.glId), glOps.deletedIds)

            assertEquals(1, cache.evictLocalTextures())
            assertNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(eMatch.glId, eLocal.glId), glOps.deletedIds)

            glOps.floatParams.clear()
            assertTrue(cache.setAnisotropy(4f))
            assertEquals(listOf(eKeep.glId), glOps.floatParams.map { it.first })
        }

        // 4. GlesSplitTransmissionThicknessCache
        run {
            val glOps = RecordingGlOps(nextHandle = 400)
            val cache = GlesSplitTransmissionThicknessCache(glOps = glOps, isEs3 = true, maxTextureAnisotropy = 8f)
            val beforeDestroy = ArrayList<Int>()
            cache.onBeforeDestroyTexture = { beforeDestroy += it }

            val matching = SplitTransmissionThicknessKey(otherA, t, targetId, t, 4)
            val localKey = SplitTransmissionThicknessKey(localId, t, otherB, t, 4)
            val unrelated = SplitTransmissionThicknessKey(otherA, t, otherB, t, 4)

            val eMatch = checkNotNull(cache.getOrUpload(matching, packedTransmissionThickness()))
            val eLocal = checkNotNull(cache.getOrUpload(localKey, packedTransmissionThickness()))
            val eKeep = checkNotNull(cache.getOrUpload(unrelated, packedTransmissionThickness()))

            assertEquals(1, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(matching))
            assertEquals(listOf(eMatch.glId), beforeDestroy)
            assertEquals(listOf(eMatch.glId), glOps.deletedIds)

            assertEquals(1, cache.evictLocalTextures())
            assertNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(eMatch.glId, eLocal.glId), glOps.deletedIds)

            glOps.floatParams.clear()
            assertTrue(cache.setAnisotropy(4f))
            assertEquals(listOf(eKeep.glId), glOps.floatParams.map { it.first })
        }

        // 5. GlesDiffuseTransmissionCache
        run {
            val glOps = RecordingGlOps(nextHandle = 500)
            val cache = GlesDiffuseTransmissionCache(glOps = glOps, isEs3 = true, maxTextureAnisotropy = 8f)
            val beforeDestroy = ArrayList<Int>()
            cache.onBeforeDestroyTexture = { beforeDestroy += it }

            val matchingFirst = DiffuseTransmissionPackKey(targetId, t, otherA, t, 4)
            val matchingSecond = DiffuseTransmissionPackKey(otherA, t, targetId, t, 4)
            val localKey = DiffuseTransmissionPackKey(localId, t, otherB, t, 4)
            val unrelated = DiffuseTransmissionPackKey(otherA, t, otherB, t, 4)

            val e1 = checkNotNull(cache.getOrUpload(matchingFirst, packedDiffuseTransmission(), useSrgbInternalFormat = true))
            val e2 = checkNotNull(cache.getOrUpload(matchingSecond, packedDiffuseTransmission(), useSrgbInternalFormat = true))
            val eLocal = checkNotNull(cache.getOrUpload(localKey, packedDiffuseTransmission(), useSrgbInternalFormat = true))
            val eKeep = checkNotNull(cache.getOrUpload(unrelated, packedDiffuseTransmission(), useSrgbInternalFormat = true))

            assertEquals(2, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(matchingFirst))
            assertNull(cache.peek(matchingSecond))
            assertNotNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(e1.glId, e2.glId), beforeDestroy)
            assertEquals(listOf(e1.glId, e2.glId), glOps.deletedIds)

            assertEquals(1, cache.evictLocalTextures())
            assertNull(cache.peek(localKey))
            assertNotNull(cache.peek(unrelated))
            assertEquals(listOf(e1.glId, e2.glId, eLocal.glId), beforeDestroy)
            assertEquals(listOf(e1.glId, e2.glId, eLocal.glId), glOps.deletedIds)

            glOps.floatParams.clear()
            assertTrue(cache.setAnisotropy(4f))
            assertEquals(listOf(eKeep.glId), glOps.floatParams.map { it.first })
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `all five CPU pack caches evict matching entries and cancel matching in-flight jobs while preserving unrelated work`() = runTest {
        val targetId = UUID.randomUUID()
        val otherA = UUID.randomUUID()
        val otherB = UUID.randomUUID()
        val t = TextureTransform()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))

        try {
            // 1. SplitSpecularPackCache
            run {
                val cache = SplitSpecularPackCache(workerScope = scope, ownsScope = false)
                val cachedMatch = SplitSpecularKey(targetId, t, otherA, t, 4)
                val cachedKeep = SplitSpecularKey(otherA, t, otherB, t, 4)
                val _ = cache.put(cachedMatch, packedSpecular())
                val _ = cache.put(cachedKeep, packedSpecular())

                val startedTarget = CompletableDeferred<Unit>()
                val canceledTarget = CompletableDeferred<Unit>()
                val gateKeep = CompletableDeferred<Unit>()
                val readyKeep = CompletableDeferred<Unit>()

                val inFlightMatch = SplitSpecularKey(otherB, t, targetId, t, 8)
                val inFlightKeep = SplitSpecularKey(otherA, t, otherB, t, 8)

                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightMatch,
                        fetchUncompressed = { _, _ ->
                            val _ = startedTarget.complete(Unit)
                            try {
                                CompletableDeferred<TextureData?>().await()
                            } catch (e: CancellationException) {
                                val _ = canceledTarget.complete(Unit)
                                throw e
                            }
                        },
                    ),
                )
                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightKeep,
                        fetchUncompressed = { _, _ ->
                            gateKeep.await()
                            solidRgba8()
                        },
                        onReady = { val _ = readyKeep.complete(Unit) },
                    ),
                )

                startedTarget.await()
                assertEquals(1, cache.evictBySourceTextureId(targetId))
                canceledTarget.await()

                assertNull(cache.get(cachedMatch))
                assertNotNull(cache.get(cachedKeep))

                val _ = gateKeep.complete(Unit)
                readyKeep.await()
                assertNotNull(cache.get(inFlightKeep))
                assertNull(cache.get(inFlightMatch))
            }

            // 2. SplitClearcoatPackCache
            run {
                val cache = SplitClearcoatPackCache(workerScope = scope, ownsScope = false)
                val cachedMatch = SplitClearcoatKey(targetId, t, otherA, t, 4)
                val cachedKeep = SplitClearcoatKey(otherA, t, otherB, t, 4)
                val _ = cache.put(cachedMatch, packedClearcoat())
                val _ = cache.put(cachedKeep, packedClearcoat())

                val startedTarget = CompletableDeferred<Unit>()
                val canceledTarget = CompletableDeferred<Unit>()
                val inFlightMatch = SplitClearcoatKey(otherB, t, targetId, t, 8)

                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightMatch,
                        fetchUncompressed = { _, _ ->
                            val _ = startedTarget.complete(Unit)
                            try {
                                CompletableDeferred<TextureData?>().await()
                            } catch (e: CancellationException) {
                                val _ = canceledTarget.complete(Unit)
                                throw e
                            }
                        },
                    ),
                )
                startedTarget.await()
                assertEquals(1, cache.evictBySourceTextureId(targetId))
                canceledTarget.await()
                assertNull(cache.get(cachedMatch))
                assertNotNull(cache.get(cachedKeep))
            }

            // 3. SplitSheenPackCache
            run {
                val cache = SplitSheenPackCache(workerScope = scope, ownsScope = false)
                val cachedMatch = SplitSheenKey(targetId, t, otherA, t, 4)
                val cachedKeep = SplitSheenKey(otherA, t, otherB, t, 4)
                val _ = cache.put(cachedMatch, packedSheen())
                val _ = cache.put(cachedKeep, packedSheen())

                val startedTarget = CompletableDeferred<Unit>()
                val canceledTarget = CompletableDeferred<Unit>()
                val inFlightMatch = SplitSheenKey(otherB, t, targetId, t, 8)

                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightMatch,
                        fetchUncompressed = { _, _ ->
                            val _ = startedTarget.complete(Unit)
                            try {
                                CompletableDeferred<TextureData?>().await()
                            } catch (e: CancellationException) {
                                val _ = canceledTarget.complete(Unit)
                                throw e
                            }
                        },
                    ),
                )
                startedTarget.await()
                assertEquals(1, cache.evictBySourceTextureId(targetId))
                canceledTarget.await()
                assertNull(cache.get(cachedMatch))
                assertNotNull(cache.get(cachedKeep))
            }

            // 4. SplitTransmissionThicknessPackCache
            run {
                val cache = SplitTransmissionThicknessPackCache(workerScope = scope, ownsScope = false)
                val cachedMatch = SplitTransmissionThicknessKey(targetId, t, otherA, t, 4)
                val cachedKeep = SplitTransmissionThicknessKey(otherA, t, otherB, t, 4)
                val _ = cache.put(cachedMatch, packedTransmissionThickness())
                val _ = cache.put(cachedKeep, packedTransmissionThickness())

                val startedTarget = CompletableDeferred<Unit>()
                val canceledTarget = CompletableDeferred<Unit>()
                val inFlightMatch = SplitTransmissionThicknessKey(otherB, t, targetId, t, 8)

                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightMatch,
                        fetchUncompressed = { _, _ ->
                            val _ = startedTarget.complete(Unit)
                            try {
                                CompletableDeferred<TextureData?>().await()
                            } catch (e: CancellationException) {
                                val _ = canceledTarget.complete(Unit)
                                throw e
                            }
                        },
                    ),
                )
                startedTarget.await()
                assertEquals(1, cache.evictBySourceTextureId(targetId))
                canceledTarget.await()
                assertNull(cache.get(cachedMatch))
                assertNotNull(cache.get(cachedKeep))
            }

            // 5. DiffuseTransmissionPackCache
            run {
                val localId = localTextureId()
                val cache = DiffuseTransmissionPackCache(workerScope = scope, ownsScope = false)
                val cachedMatch = DiffuseTransmissionPackKey(targetId, t, otherA, t, 4)
                val cachedLocal = DiffuseTransmissionPackKey(localId, t, otherA, t, 4)
                val cachedKeep = DiffuseTransmissionPackKey(otherA, t, otherB, t, 4)
                val _ = cache.put(cachedMatch, packedDiffuseTransmission())
                val _ = cache.put(cachedLocal, packedDiffuseTransmission())
                val _ = cache.put(cachedKeep, packedDiffuseTransmission())

                val startedTarget = CompletableDeferred<Unit>()
                val canceledTarget = CompletableDeferred<Unit>()
                val gateKeep = CompletableDeferred<Unit>()
                val readyKeep = CompletableDeferred<Unit>()

                val inFlightMatch = DiffuseTransmissionPackKey(otherB, t, targetId, t, 8)
                val inFlightKeep = DiffuseTransmissionPackKey(otherA, t, otherB, t, 8)

                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightMatch,
                        fetchUncompressed = { _, _ ->
                            val _ = startedTarget.complete(Unit)
                            try {
                                CompletableDeferred<TextureData?>().await()
                            } catch (e: CancellationException) {
                                val _ = canceledTarget.complete(Unit)
                                throw e
                            }
                        },
                    ),
                )
                assertNull(
                    cache.getOrEnqueue(
                        key = inFlightKeep,
                        fetchUncompressed = { _, _ ->
                            gateKeep.await()
                            solidRgba8()
                        },
                        onReady = { val _ = readyKeep.complete(Unit) },
                    ),
                )

                startedTarget.await()
                assertEquals(1, cache.evictBySourceTextureId(targetId))
                canceledTarget.await()
                assertNull(cache.get(cachedMatch))
                assertNotNull(cache.get(cachedLocal))
                assertNotNull(cache.get(cachedKeep))

                assertEquals(1, cache.evictLocalTextures())
                assertNull(cache.get(cachedLocal))
                assertNotNull(cache.get(cachedKeep))

                val _ = gateKeep.complete(Unit)
                readyKeep.await()
                assertNotNull(cache.get(inFlightKeep))
                assertNull(cache.get(inFlightMatch))
            }
        } finally {
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `lifecycle eviction ignores progressive upgrades, evicts on null or zero replacement, evicts local textures, and scrubs retained draw items`() = runTest {
        val targetId = UUID.randomUUID()
        val localId = localTextureId()
        val serverA = UUID.randomUUID()
        val serverB = UUID.randomUUID()
        val t = TextureTransform()

        val glOps = RecordingGlOps(nextHandle = 900)
        val specGpu = GlesSplitSpecularCache(glOps = glOps, isEs3 = true)
        val ccGpu = GlesSplitClearcoatCache(glOps = glOps, isEs3 = true)
        val sheenGpu = GlesSplitSheenCache(glOps = glOps, isEs3 = true)
        val ttGpu = GlesSplitTransmissionThicknessCache(glOps = glOps, isEs3 = true)
        val dtGpu = GlesDiffuseTransmissionCache(glOps = glOps, isEs3 = true)

        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val specCpu = SplitSpecularPackCache(workerScope = scope, ownsScope = false)
        val ccCpu = SplitClearcoatPackCache(workerScope = scope, ownsScope = false)
        val sheenCpu = SplitSheenPackCache(workerScope = scope, ownsScope = false)
        val ttCpu = SplitTransmissionThicknessPackCache(workerScope = scope, ownsScope = false)
        val dtCpu = DiffuseTransmissionPackCache(workerScope = scope, ownsScope = false)

        try {
            val specTarget = SplitSpecularKey(targetId, t, serverA, t, 4)
            val ccTarget = SplitClearcoatKey(targetId, t, serverA, t, 4)
            val sheenTarget = SplitSheenKey(targetId, t, serverA, t, 4)
            val ttTarget = SplitTransmissionThicknessKey(targetId, t, serverA, t, 4)
            val dtTarget = DiffuseTransmissionPackKey(targetId, t, serverA, t, 4)

            val specLocal = SplitSpecularKey(localId, t, serverA, t, 4)
            val ccLocal = SplitClearcoatKey(localId, t, serverA, t, 4)
            val sheenLocal = SplitSheenKey(localId, t, serverA, t, 4)
            val ttLocal = SplitTransmissionThicknessKey(localId, t, serverA, t, 4)
            val dtLocal = DiffuseTransmissionPackKey(localId, t, serverA, t, 4)

            val specKeep = SplitSpecularKey(serverA, t, serverB, t, 4)
            val ccKeep = SplitClearcoatKey(serverA, t, serverB, t, 4)
            val sheenKeep = SplitSheenKey(serverA, t, serverB, t, 4)
            val ttKeep = SplitTransmissionThicknessKey(serverA, t, serverB, t, 4)
            val dtKeep = DiffuseTransmissionPackKey(serverA, t, serverB, t, 4)

            val eSpecTarget = checkNotNull(specGpu.getOrUpload(specTarget, packedSpecular(), true))
            val eCcTarget = checkNotNull(ccGpu.getOrUpload(ccTarget, packedClearcoat()))
            val eSheenTarget = checkNotNull(sheenGpu.getOrUpload(sheenTarget, packedSheen(), true))
            val eTtTarget = checkNotNull(ttGpu.getOrUpload(ttTarget, packedTransmissionThickness()))
            val eDtTarget = checkNotNull(dtGpu.getOrUpload(dtTarget, packedDiffuseTransmission(), true))

            val _ = specGpu.getOrUpload(specLocal, packedSpecular(), true)
            val _ = ccGpu.getOrUpload(ccLocal, packedClearcoat())
            val _ = sheenGpu.getOrUpload(sheenLocal, packedSheen(), true)
            val _ = ttGpu.getOrUpload(ttLocal, packedTransmissionThickness())
            val _ = dtGpu.getOrUpload(dtLocal, packedDiffuseTransmission(), true)

            val eSpecKeep = checkNotNull(specGpu.getOrUpload(specKeep, packedSpecular(), true))
            val eCcKeep = checkNotNull(ccGpu.getOrUpload(ccKeep, packedClearcoat()))
            val eSheenKeep = checkNotNull(sheenGpu.getOrUpload(sheenKeep, packedSheen(), true))
            val eTtKeep = checkNotNull(ttGpu.getOrUpload(ttKeep, packedTransmissionThickness()))
            val eDtKeep = checkNotNull(dtGpu.getOrUpload(dtKeep, packedDiffuseTransmission(), true))

            val _ = specCpu.put(specTarget, packedSpecular())
            val _ = ccCpu.put(ccTarget, packedClearcoat())
            val _ = sheenCpu.put(sheenTarget, packedSheen())
            val _ = ttCpu.put(ttTarget, packedTransmissionThickness())
            val _ = dtCpu.put(dtTarget, packedDiffuseTransmission())
            val _ = specCpu.put(specLocal, packedSpecular())
            val _ = ccCpu.put(ccLocal, packedClearcoat())
            val _ = sheenCpu.put(sheenLocal, packedSheen())
            val _ = ttCpu.put(ttLocal, packedTransmissionThickness())
            val _ = dtCpu.put(dtLocal, packedDiffuseTransmission())
            val _ = specCpu.put(specKeep, packedSpecular())
            val _ = ccCpu.put(ccKeep, packedClearcoat())
            val _ = sheenCpu.put(sheenKeep, packedSheen())
            val _ = ttCpu.put(ttKeep, packedTransmissionThickness())
            val _ = dtCpu.put(dtKeep, packedDiffuseTransmission())

            val drawItems = mutableListOf(
                drawItemWithSplitTextures(
                    specularGlId = eSpecTarget.glId,
                    clearcoatGlId = eCcTarget.glId,
                    sheenGlId = eSheenTarget.glId,
                    transmissionThicknessGlId = eTtTarget.glId,
                ),
                drawItemWithSplitTextures(
                    specularGlId = eSpecKeep.glId,
                    clearcoatGlId = eCcKeep.glId,
                    sheenGlId = eSheenKeep.glId,
                    transmissionThicknessGlId = eTtKeep.glId,
                ),
                drawItemWithSplitTextures(
                    sheenGlId = eDtTarget.glId,
                    diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
                ),
                drawItemWithSplitTextures(
                    sheenGlId = eDtKeep.glId,
                    diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
                ),
            )
            val onAuxDestroy: (Int) -> Unit = { oldGlId ->
                val _ = rebindOrClearDrawItemsTexture(
                    items = drawItems,
                    oldGlId = oldGlId,
                    replacementGlId = null,
                    whiteTextureId = 1,
                )
            }
            specGpu.onBeforeDestroyTexture = onAuxDestroy
            ccGpu.onBeforeDestroyTexture = onAuxDestroy
            sheenGpu.onBeforeDestroyTexture = onAuxDestroy
            ttGpu.onBeforeDestroyTexture = onAuxDestroy
            dtGpu.onBeforeDestroyTexture = onAuxDestroy

            // Progressive resolution upgrade (non-zero replacementGlId) must NOT evict split-material caches.
            assertEquals(
                0,
                evictGlesSplitMaterialCachesOnTextureDestroy(
                    textureId = targetId,
                    replacementGlId = 1234,
                    splitSpecularGpuCache = specGpu,
                    splitSpecularPackCache = specCpu,
                    splitClearcoatGpuCache = ccGpu,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCache = sheenGpu,
                    splitSheenPackCache = sheenCpu,
                    splitTransmissionThicknessGpuCache = ttGpu,
                    splitTransmissionThicknessPackCache = ttCpu,
                    diffuseTransmissionGpuCache = dtGpu,
                    diffuseTransmissionPackCache = dtCpu,
                ),
            )
            assertNotNull(specGpu.peek(specTarget))
            assertNotNull(specCpu.get(specTarget))
            assertNotNull(dtGpu.peek(dtTarget))
            assertNotNull(dtCpu.get(dtTarget))

            // Real eviction (replacementGlId == null) evicts all 5 GPU + 5 CPU entries for targetId and scrubs target draw items.
            assertEquals(
                10,
                evictGlesSplitMaterialCachesOnTextureDestroy(
                    textureId = targetId,
                    replacementGlId = null,
                    splitSpecularGpuCache = specGpu,
                    splitSpecularPackCache = specCpu,
                    splitClearcoatGpuCache = ccGpu,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCache = sheenGpu,
                    splitSheenPackCache = sheenCpu,
                    splitTransmissionThicknessGpuCache = ttGpu,
                    splitTransmissionThicknessPackCache = ttCpu,
                    diffuseTransmissionGpuCache = dtGpu,
                    diffuseTransmissionPackCache = dtCpu,
                ),
            )
            assertEquals(0, drawItems[0].specularTexGlId)
            assertEquals(0, drawItems[0].clearcoatTexGlId)
            assertEquals(0, drawItems[0].sheenTexGlId)
            assertEquals(0, drawItems[0].transmissionThicknessTexGlId)
            assertFalse(drawItems[0].hasSpecularMap)
            assertFalse(drawItems[0].hasClearcoatMap)
            assertFalse(drawItems[0].hasSheenMap)
            assertFalse(drawItems[0].hasTransmissionThicknessMap)
            assertEquals(0, drawItems[2].sheenTexGlId)
            assertFalse(drawItems[2].hasSheenMap)
            assertEquals(DiffuseTransmissionChannelMask.NONE, drawItems[2].diffuseTransmissionChannelMask)

            // Unrelated draw items and caches remain intact.
            assertEquals(eSpecKeep.glId, drawItems[1].specularTexGlId)
            assertEquals(eCcKeep.glId, drawItems[1].clearcoatTexGlId)
            assertEquals(eSheenKeep.glId, drawItems[1].sheenTexGlId)
            assertEquals(eTtKeep.glId, drawItems[1].transmissionThicknessTexGlId)
            assertEquals(eDtKeep.glId, drawItems[3].sheenTexGlId)
            assertTrue(drawItems[3].hasSheenMap)
            assertEquals(DiffuseTransmissionChannelMask.FACTOR_AND_COLOR, drawItems[3].diffuseTransmissionChannelMask)

            // replacementGlId == 0 also triggers eviction (re-seed specular and diffuse-transmission entries to verify).
            val _ = specGpu.getOrUpload(specTarget, packedSpecular(), true)
            val _ = specCpu.put(specTarget, packedSpecular())
            val _ = dtGpu.getOrUpload(dtTarget, packedDiffuseTransmission(), true)
            val _ = dtCpu.put(dtTarget, packedDiffuseTransmission())
            assertEquals(
                4,
                evictGlesSplitMaterialCachesOnTextureDestroy(
                    textureId = targetId,
                    replacementGlId = 0,
                    splitSpecularGpuCache = specGpu,
                    splitSpecularPackCache = specCpu,
                    splitClearcoatGpuCache = ccGpu,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCache = sheenGpu,
                    splitSheenPackCache = sheenCpu,
                    splitTransmissionThicknessGpuCache = ttGpu,
                    splitTransmissionThicknessPackCache = ttCpu,
                    diffuseTransmissionGpuCache = dtGpu,
                    diffuseTransmissionPackCache = dtCpu,
                ),
            )
            assertNull(specGpu.peek(specTarget))
            assertNull(specCpu.get(specTarget))
            assertNull(dtGpu.peek(dtTarget))
            assertNull(dtCpu.get(dtTarget))

            // Local texture eviction clears all 5 GPU + 5 CPU local-texture entries while preserving non-local server entries.
            assertEquals(
                10,
                evictGlesSplitMaterialLocalTextures(
                    splitSpecularGpuCache = specGpu,
                    splitSpecularPackCache = specCpu,
                    splitClearcoatGpuCache = ccGpu,
                    splitClearcoatPackCache = ccCpu,
                    splitSheenGpuCache = sheenGpu,
                    splitSheenPackCache = sheenCpu,
                    splitTransmissionThicknessGpuCache = ttGpu,
                    splitTransmissionThicknessPackCache = ttCpu,
                    diffuseTransmissionGpuCache = dtGpu,
                    diffuseTransmissionPackCache = dtCpu,
                ),
            )
            assertNull(specGpu.peek(specLocal))
            assertNull(ccGpu.peek(ccLocal))
            assertNull(sheenGpu.peek(sheenLocal))
            assertNull(ttGpu.peek(ttLocal))
            assertNull(dtGpu.peek(dtLocal))
            assertNull(specCpu.get(specLocal))
            assertNull(ccCpu.get(ccLocal))
            assertNull(sheenCpu.get(sheenLocal))
            assertNull(ttCpu.get(ttLocal))
            assertNull(dtCpu.get(dtLocal))

            assertNotNull(specGpu.peek(specKeep))
            assertNotNull(ccGpu.peek(ccKeep))
            assertNotNull(sheenGpu.peek(sheenKeep))
            assertNotNull(ttGpu.peek(ttKeep))
            assertNotNull(dtGpu.peek(dtKeep))
            assertNotNull(specCpu.get(specKeep))
            assertNotNull(ccCpu.get(ccKeep))
            assertNotNull(sheenCpu.get(sheenKeep))
            assertNotNull(ttCpu.get(ttKeep))
            assertNotNull(dtCpu.get(dtKeep))
        } finally {
            scope.cancel()
        }
    }
}
