package app.linkpoint.viewer.ui

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class PbrPackUploadCoordinatorTest {

    private fun sampleSession(
        faceTargets: List<PbrPackFaceTarget> = emptyList(),
    ): PbrPackUploadSession {
        val rgba = ByteArray(16 * 16 * 4) { idx -> if (idx % 4 == 3) 255.toByte() else 128.toByte() }
        val maps = PbrMaterialSynthesizer.synthesize(size = 16, rgbaBottomUp = rgba, params = PbrSynthesisParams())
        return PbrPackUploadSession.fromSynthesizedMaps(
            packName = "Scanned Stone",
            maps = maps,
            faceTargets = faceTargets,
        )
    }

    private class FakePbrTransport(
        private val textureFee: Int = 10,
        private val materialFee: Int = 10,
        private val failTextureAtCall: Int? = null,
        private val failMaterialUpload: Boolean = false,
    ) : PbrPackUploadTransport {
        val quotedTextureNames = mutableListOf<String>()
        val quotedMaterialNames = mutableListOf<String>()
        val uploadedTextureNames = mutableListOf<String>()
        var uploadedMaterialJson: String? = null
        val committedFaces = mutableListOf<Pair<UUID, Int>>()
        private var textureUploadCount = 0

        override suspend fun requestTextureUploadQuote(
            name: String,
            description: String,
            targetFolderId: UUID?,
            nextOwnerMask: Int,
        ): AssetUploadQuote {
            quotedTextureNames += name
            return AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = targetFolderId ?: UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/tex/${quotedTextureNames.size}",
                uploadPrice = textureFee,
            )
        }

        override suspend fun requestMaterialUploadQuote(
            name: String,
            description: String,
            targetFolderId: UUID?,
            nextOwnerMask: Int,
        ): AssetUploadQuote {
            quotedMaterialNames += name
            return AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 25,
                folderId = targetFolderId ?: UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/mat/${quotedMaterialNames.size}",
                uploadPrice = materialFee,
            )
        }

        override suspend fun confirmTextureUpload(
            quote: AssetUploadQuote,
            j2cBytes: ByteArray,
        ): UploadedAssetResult {
            textureUploadCount++
            if (failTextureAtCall == textureUploadCount) {
                throw IllegalStateException("Simulated transient upload failure on ${quote.name}")
            }
            uploadedTextureNames += quote.name
            return UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun uploadMaterialAsset(
            name: String,
            gltfJsonBytes: ByteArray,
            description: String,
            targetFolderId: UUID?,
            nextOwnerMask: Int,
            quote: AssetUploadQuote,
        ): UploadedAssetResult {
            if (failMaterialUpload) {
                throw IllegalStateException("Simulated material upload failure")
            }
            uploadedMaterialJson = gltfJsonBytes.toString(Charsets.UTF_8)
            return UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun commitFaceMaterialEdit(
            objectId: UUID,
            side: Int,
            material: GltfMaterial,
        ): Boolean {
            committedFaces += objectId to side
            return true
        }
    }

    @Test
    fun `quotes all assets upfront, uploads textures before shared-ORM glTF material, and applies to face`() = runTest {
        val objectId = UUID.randomUUID()
        val transport = FakePbrTransport(textureFee = 10, materialFee = 10)
        val initial = sampleSession(faceTargets = listOf(PbrPackFaceTarget(objectId, 2)))

        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(initial, transport)
        assertTrue(quoted.isFullyQuoted)
        assertEquals(3, transport.quotedTextureNames.size)
        assertEquals(1, transport.quotedMaterialNames.size)
        assertEquals(4, quoted.remainingUploadCount)
        assertEquals(40, quoted.totalRemainingFeeLinden)

        val result = PbrPackUploadCoordinator.executeUpload(quoted, transport)
        assertTrue("Expected Success, got $result", result is PbrPackUploadResult.Success)
        val success = result as PbrPackUploadResult.Success

        assertEquals(3, transport.uploadedTextureNames.size)
        assertEquals(1, success.appliedFaceCount)
        assertEquals(listOf(objectId to 2), transport.committedFaces)

        // Verify ORM texture UUID is shared across METALLIC_ROUGHNESS and OCCLUSION in final glTF JSON
        val ormId = success.finalMaterial.textures[TextureSlot.METALLIC_ROUGHNESS]
        assertNotNull(ormId)
        assertEquals(ormId, success.finalMaterial.textures[TextureSlot.OCCLUSION])
        val gltfJson = requireNotNull(transport.uploadedMaterialJson)
        val parsed = GltfMaterial.parseGltf(gltfJson)
        assertEquals(ormId, parsed.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(ormId, parsed.textures[TextureSlot.OCCLUSION])
    }

    @Test
    fun `enforces LindenSpendGuardrails hard block on combined pack L$ total before transmitting`() = runTest {
        val transport = FakePbrTransport(textureFee = 10, materialFee = 10)
        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), transport)
        assertEquals(40, quoted.totalRemainingFeeLinden)

        val strictConfig = LindenSpendGuardrailConfig(
            dailyCapLinden = 30,
            mode = SpendGuardrailMode.HARD_BLOCK,
        )
        val outcome = PbrPackUploadCoordinator.executeUpload(
            session = quoted,
            transport = transport,
            guardrailConfig = strictConfig,
        )
        assertTrue("Expected BlockedByGuardrails, got $outcome", outcome is PbrPackUploadResult.BlockedByGuardrails)
        assertTrue("No texture uploads should execute when blocked by guardrails", transport.uploadedTextureNames.isEmpty())
        assertEquals(null, transport.uploadedMaterialJson)
    }

    @Test
    fun `partial upload failure retains confirmed texture UUIDs so retry skips already uploaded maps`() = runTest {
        // Fail on 3rd texture upload (ORM), after BaseColor and Normal succeed
        val failingTransport = FakePbrTransport(textureFee = 10, materialFee = 10, failTextureAtCall = 3)
        val quoted1 = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), failingTransport)
        val failed = PbrPackUploadCoordinator.executeUpload(quoted1, failingTransport)

        assertTrue("Expected Failed, got $failed", failed is PbrPackUploadResult.Failed)
        val failure = failed as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.ORM, failure.failedStage)
        assertTrue("Expected TransportError, got ${failure.reason}", failure.reason is PbrPackUploadFailureReason.TransportError)
        assertNotNull("TransportError should preserve cause for logging", failure.cause)
        val partialSession = failure.session
        assertEquals(2, partialSession.confirmedTextureIds.size)
        assertTrue(PbrPackMapSlot.BASE_COLOR in partialSession.confirmedTextureIds)
        assertTrue(PbrPackMapSlot.NORMAL in partialSession.confirmedTextureIds)
        assertFalse(PbrPackMapSlot.ORM in partialSession.confirmedTextureIds)
        assertEquals(listOf(PbrPackMapSlot.ORM), partialSession.remainingTextureSlots)

        // Retry with healthy transport: should quote & upload ONLY ORM + Material (L$20, not L$40)
        val retryTransport = FakePbrTransport(textureFee = 10, materialFee = 10)
        val quoted2 = PbrPackUploadCoordinator.quoteRemainingAssets(partialSession, retryTransport)
        assertEquals(1, retryTransport.quotedTextureNames.size)
        assertEquals(1, retryTransport.quotedMaterialNames.size)
        assertEquals(20, quoted2.totalRemainingFeeLinden)

        val retryOutcome = PbrPackUploadCoordinator.executeUpload(quoted2, retryTransport)
        assertTrue("Expected Success on retry, got $retryOutcome", retryOutcome is PbrPackUploadResult.Success)
        assertEquals(1, retryTransport.uploadedTextureNames.size)
        val finalMat = (retryOutcome as PbrPackUploadResult.Success).finalMaterial
        assertEquals(partialSession.confirmedTextureIds[PbrPackMapSlot.BASE_COLOR], finalMat.textures[TextureSlot.BASE_COLOR])
        assertEquals(partialSession.confirmedTextureIds[PbrPackMapSlot.NORMAL], finalMat.textures[TextureSlot.NORMAL])
    }

    @Test
    fun `missing texture quote returns typed stage and MissingTextureQuote reason`() = runTest {
        val transport = FakePbrTransport()
        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), transport)
        val missingBaseQuote = quoted.copy(quotedMaps = quoted.quotedMaps - PbrPackMapSlot.BASE_COLOR)

        val result = PbrPackUploadCoordinator.executeUpload(missingBaseQuote, transport)
        assertTrue("Expected Failed, got $result", result is PbrPackUploadResult.Failed)
        val failed = result as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.BASE_COLOR, failed.failedStage)
        assertEquals(PbrPackUploadFailureReason.MissingTextureQuote, failed.reason)
        assertNull(failed.cause)
    }

    @Test
    fun `missing texture payload returns typed stage and MissingTexturePayload reason`() = runTest {
        val transport = FakePbrTransport()
        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), transport)
        val missingNormalPayload = quoted.copy(encodedMapsJ2c = quoted.encodedMapsJ2c - PbrPackMapSlot.NORMAL)

        val result = PbrPackUploadCoordinator.executeUpload(missingNormalPayload, transport)
        assertTrue("Expected Failed, got $result", result is PbrPackUploadResult.Failed)
        val failed = result as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.NORMAL, failed.failedStage)
        assertEquals(PbrPackUploadFailureReason.MissingTexturePayload, failed.reason)
        assertNull(failed.cause)
        assertTrue(
            "Upfront validation must fail before uploading any texture slot",
            failed.session.confirmedTextureIds.isEmpty(),
        )
        assertTrue(
            "No texture upload network calls may start when any slot payload is missing",
            transport.uploadedTextureNames.isEmpty(),
        )

        val emptyNormalPayload = quoted.copy(
            encodedMapsJ2c = quoted.encodedMapsJ2c + (PbrPackMapSlot.NORMAL to ByteArray(0)),
        )
        val emptyResult = PbrPackUploadCoordinator.executeUpload(emptyNormalPayload, transport)
        assertTrue("Expected Failed for empty payload, got $emptyResult", emptyResult is PbrPackUploadResult.Failed)
        val emptyFailed = emptyResult as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.NORMAL, emptyFailed.failedStage)
        assertEquals(PbrPackUploadFailureReason.MissingTexturePayload, emptyFailed.reason)
        assertTrue(transport.uploadedTextureNames.isEmpty())
    }

    @Test
    fun `missing material quote returns MATERIAL stage and MissingMaterialQuote reason while preserving confirmed textures`() = runTest {
        val transport = FakePbrTransport()
        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), transport)
        val missingMatQuote = quoted.copy(quotedMaterial = null)

        val result = PbrPackUploadCoordinator.executeUpload(missingMatQuote, transport)
        assertTrue("Expected Failed, got $result", result is PbrPackUploadResult.Failed)
        val failed = result as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.MATERIAL, failed.failedStage)
        assertEquals(PbrPackUploadFailureReason.MissingMaterialQuote, failed.reason)
        assertNull(failed.cause)
        assertEquals(3, failed.session.confirmedTextureIds.size)
    }

    @Test
    fun `material transport failure returns MATERIAL stage and TransportError while preserving all confirmed textures`() = runTest {
        val failingTransport = FakePbrTransport(failMaterialUpload = true)
        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), failingTransport)

        val result = PbrPackUploadCoordinator.executeUpload(quoted, failingTransport)
        assertTrue("Expected Failed, got $result", result is PbrPackUploadResult.Failed)
        val failed = result as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.MATERIAL, failed.failedStage)
        assertTrue("Expected TransportError, got ${failed.reason}", failed.reason is PbrPackUploadFailureReason.TransportError)
        assertNotNull(failed.cause)
        assertEquals(3, failed.session.confirmedTextureIds.size)
        assertTrue(failed.session.remainingTextureSlots.isEmpty())
    }

    @Test
    fun `incomplete confirmed texture set fails buildFinalGltfMaterial and maps to IncompleteTextureSet reason`() {
        val partialSession = sampleSession().copy(
            confirmedTextureIds = mapOf(PbrPackMapSlot.BASE_COLOR to UUID.randomUUID()),
        )
        assertNull(partialSession.buildFinalGltfMaterial())
        assertTrue(PbrPackUploadFailureReason.IncompleteTextureSet.messageRes != 0)
        assertTrue(PbrPackUploadStage.MATERIAL.labelRes != 0)
    }

    @Test
    fun `formatPbrSliderReadouts formats decimals using active locale instead of Locale US`() {
        val params = PbrSynthesisParams(
            seamBlendWidth = 0.12f,
            normalStrength = 2.5f,
            roughnessBias = 0.65f,
            metallicFactor = 0.25f,
        )

        val de = formatPbrSliderReadouts(params, Locale.GERMANY)
        assertEquals("12%", de.seamBlendText)
        assertEquals("2,5", de.normalStrengthText)
        assertEquals("0,65", de.roughnessBiasText)
        assertEquals("0,25", de.metallicFactorText)

        val fr = formatPbrSliderReadouts(params, Locale.FRANCE)
        assertEquals("12%", fr.seamBlendText)
        assertEquals("2,5", fr.normalStrengthText)
        assertEquals("0,65", fr.roughnessBiasText)
        assertEquals("0,25", fr.metallicFactorText)

        val us = formatPbrSliderReadouts(params, Locale.US)
        assertEquals("12%", us.seamBlendText)
        assertEquals("2.5", us.normalStrengthText)
        assertEquals("0.65", us.roughnessBiasText)
        assertEquals("0.25", us.metallicFactorText)
    }

    @Test
    fun `fromSynthesizedMaps respects constrained maxDimension cap`() {
        val rgba = ByteArray(64 * 64 * 4) { idx -> if (idx % 4 == 3) 255.toByte() else 128.toByte() }
        val maps = PbrMaterialSynthesizer.synthesize(size = 64, rgbaBottomUp = rgba, params = PbrSynthesisParams())
        val session = PbrPackUploadSession.fromSynthesizedMaps(
            packName = "Constrained Stone",
            maps = maps,
            maxDimension = 32,
        )
        for (slot in PbrPackMapSlot.entries) {
            val encoded = session.encodedMapsJ2c[slot]
            assertNotNull("Expected encoded J2C for $slot", encoded)
            val decoded = J2kDecoder.decode(encoded!!)
            assertEquals("Width must respect maxDimension for $slot", 32, decoded.width)
            assertEquals("Height must respect maxDimension for $slot", 32, decoded.height)
        }
    }

    @Test
    fun `fromSynthesizedMaps reuses one shared row-flip scratch buffer across all three maps`() {
        val size = 32
        val rgba = ByteArray(size * size * 4) { idx -> if (idx % 4 == 3) 255.toByte() else (idx and 0xFF).toByte() }
        val maps = PbrMaterialSynthesizer.synthesize(size = size, rgbaBottomUp = rgba, params = PbrSynthesisParams())
        val observedBuffers = mutableListOf<ByteArray>()

        val session = PbrPackUploadSession.fromSynthesizedMaps(
            packName = "Shared Scratch Stone",
            maps = maps,
            encodeJ2c = { width, height, pixels, options ->
                val _ = observedBuffers.add(pixels)
                J2kEncoder.encode(
                    width = width,
                    height = height,
                    components = 4,
                    pixels = pixels,
                    options = options,
                ).bytes
            },
        )

        assertEquals(3, observedBuffers.size)
        assertSame(
            "Normal map encode must reuse the same row-flip scratch buffer as Base Color",
            observedBuffers[0],
            observedBuffers[1],
        )
        assertSame(
            "ORM map encode must reuse the same row-flip scratch buffer as Base Color",
            observedBuffers[0],
            observedBuffers[2],
        )
        for (slot in PbrPackMapSlot.entries) {
            assertTrue("Expected non-empty J2C bytes for $slot", session.encodedMapsJ2c[slot]?.isNotEmpty() == true)
        }
    }

    @Test
    fun `invalidateQuotes preserves confirmedTextureIds for partially paid PBR pack sessions`() {
        val baseId = UUID.randomUUID()
        val normalId = UUID.randomUUID()
        val session = sampleSession().copy(
            confirmedTextureIds = mapOf(
                PbrPackMapSlot.BASE_COLOR to baseId,
                PbrPackMapSlot.NORMAL to normalId,
            ),
            quotedMaps = mapOf(
                PbrPackMapSlot.ORM to AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    folderId = UUID.randomUUID(),
                    name = "ORM",
                    description = "",
                    nextOwnerMask = 0,
                    uploaderUrl = "https://example.invalid/upload/orm",
                    uploadPrice = 10,
                ),
            ),
            quotedMaterial = AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 25,
                folderId = UUID.randomUUID(),
                name = "Mat",
                description = "",
                nextOwnerMask = 0,
                uploaderUrl = "https://example.invalid/upload/mat",
                uploadPrice = 10,
            ),
        )

        val invalidated = session.invalidateQuotes()
        assertEquals(mapOf(PbrPackMapSlot.BASE_COLOR to baseId, PbrPackMapSlot.NORMAL to normalId), invalidated.confirmedTextureIds)
        assertEquals(listOf(PbrPackMapSlot.ORM), invalidated.remainingTextureSlots)
        assertTrue(invalidated.hasAllRemainingPayloads)
    }

    @Test
    fun `quoteRemainingAssets runs up to maxConcurrency quotes in parallel and preserves canonical order`() = runTest {
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)

        fun recordConcurrencyEnter() {
            val current = inFlight.incrementAndGet()
            peakInFlight.accumulateAndGet(current, Math::max)
        }

        val transport = object : PbrPackUploadTransport {
            override suspend fun requestTextureUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote {
                recordConcurrencyEnter()
                try {
                    // Stagger completion so ORM finishes before BASE_COLOR to verify canonical map order.
                    val delayMs = when {
                        name.endsWith("_BaseColor") -> 30L
                        name.endsWith("_Normal") -> 20L
                        else -> 10L
                    }
                    delay(delayMs)
                    return AssetUploadQuote(
                        assetType = "texture",
                        inventoryType = "texture",
                        assetTypeCode = 0,
                        invTypeCode = 0,
                        folderId = targetFolderId ?: UUID.randomUUID(),
                        name = name,
                        description = description,
                        nextOwnerMask = nextOwnerMask,
                        uploaderUrl = "https://sim.example/upload/$name",
                        uploadPrice = 10,
                    )
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }

            override suspend fun requestMaterialUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote {
                recordConcurrencyEnter()
                try {
                    delay(15L)
                    return AssetUploadQuote(
                        assetType = "material",
                        inventoryType = "material",
                        assetTypeCode = 57,
                        invTypeCode = 25,
                        folderId = targetFolderId ?: UUID.randomUUID(),
                        name = name,
                        description = description,
                        nextOwnerMask = nextOwnerMask,
                        uploaderUrl = "https://sim.example/upload/mat",
                        uploadPrice = 10,
                    )
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }

            override suspend fun confirmTextureUpload(quote: AssetUploadQuote, j2cBytes: ByteArray): UploadedAssetResult = error("unused")
            override suspend fun uploadMaterialAsset(
                name: String,
                gltfJsonBytes: ByteArray,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
                quote: AssetUploadQuote,
            ): UploadedAssetResult = error("unused")
            override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = error("unused")
        }

        // Standard concurrency (4) should overlap all 4 quotes.
        val quotedStandard = PbrPackUploadCoordinator.quoteRemainingAssets(
            session = sampleSession(),
            transport = transport,
            maxConcurrency = BULK_UPLOAD_CONCURRENCY_STANDARD,
        )
        assertTrue(quotedStandard.isFullyQuoted)
        assertTrue("Expected parallel quote concurrency > 1, got ${peakInFlight.get()}", peakInFlight.get() > 1)
        assertEquals(BULK_UPLOAD_CONCURRENCY_STANDARD, peakInFlight.get())
        assertEquals(PbrPackMapSlot.entries, quotedStandard.quotedMaps.keys.toList())

        // Constrained concurrency (2) must bound peak in-flight quotes to 2.
        peakInFlight.set(0)
        val quotedConstrained = PbrPackUploadCoordinator.quoteRemainingAssets(
            session = sampleSession(),
            transport = transport,
            maxConcurrency = BULK_UPLOAD_CONCURRENCY_CONSTRAINED,
        )
        assertTrue(quotedConstrained.isFullyQuoted)
        assertEquals(BULK_UPLOAD_CONCURRENCY_CONSTRAINED, peakInFlight.get())
        assertEquals(PbrPackMapSlot.entries, quotedConstrained.quotedMaps.keys.toList())
    }

    @Test
    fun `executeUpload uploads textures concurrently, retains sibling UUIDs on failure, and reconciles once`() = runTest {
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val normalFolderId = UUID.randomUUID()
        val ormFolderId = UUID.randomUUID()
        val normalAssetId = UUID.randomUUID()
        val ormAssetId = UUID.randomUUID()
        val reconcileCalls = mutableListOf<Set<UUID>>()
        val baseFailedGate = CompletableDeferred<Unit>()

        val transport = object : PbrPackUploadTransport {
            override suspend fun requestTextureUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote = AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = targetFolderId ?: UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/$name",
                uploadPrice = 10,
            )

            override suspend fun requestMaterialUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote = AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 25,
                folderId = targetFolderId ?: UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/mat",
                uploadPrice = 10,
            )

            override suspend fun confirmTextureUpload(
                quote: AssetUploadQuote,
                j2cBytes: ByteArray,
            ): UploadedAssetResult {
                val current = inFlight.incrementAndGet()
                peakInFlight.accumulateAndGet(current, Math::max)
                try {
                    return when {
                        quote.name.endsWith("_BaseColor") -> {
                            delay(10L)
                            val _ = baseFailedGate.complete(Unit)
                            throw IllegalStateException("BaseColor upload failed")
                        }

                        quote.name.endsWith("_Normal") -> {
                            // Finish AFTER BaseColor fails to prove sibling is not cancelled.
                            baseFailedGate.await()
                            delay(20L)
                            UploadedAssetResult(
                                assetId = normalAssetId,
                                inventoryItemId = UUID.randomUUID(),
                                folderId = normalFolderId,
                            )
                        }

                        else -> {
                            baseFailedGate.await()
                            delay(30L)
                            UploadedAssetResult(
                                assetId = ormAssetId,
                                inventoryItemId = UUID.randomUUID(),
                                folderId = ormFolderId,
                            )
                        }
                    }
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }

            override suspend fun uploadMaterialAsset(
                name: String,
                gltfJsonBytes: ByteArray,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
                quote: AssetUploadQuote,
            ): UploadedAssetResult = error("material upload should not run after texture failure")

            override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = error("unused")

            override suspend fun reconcileAfterUploads(touchedFolderIds: Set<UUID>) {
                reconcileCalls += touchedFolderIds.toSet()
            }
        }

        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), transport)
        val outcome = PbrPackUploadCoordinator.executeUpload(
            session = quoted,
            transport = transport,
            maxConcurrency = BULK_UPLOAD_CONCURRENCY_STANDARD,
        )

        assertTrue("Expected Failed, got $outcome", outcome is PbrPackUploadResult.Failed)
        val failed = outcome as PbrPackUploadResult.Failed
        assertEquals(PbrPackUploadStage.BASE_COLOR, failed.failedStage)
        assertTrue(failed.reason is PbrPackUploadFailureReason.TransportError)
        assertTrue("Expected concurrent texture upload peak > 1, got ${peakInFlight.get()}", peakInFlight.get() > 1)
        assertEquals(3, peakInFlight.get())
        assertEquals(
            mapOf(
                PbrPackMapSlot.NORMAL to normalAssetId,
                PbrPackMapSlot.ORM to ormAssetId,
            ),
            failed.session.confirmedTextureIds,
        )
        assertEquals(listOf(PbrPackMapSlot.BASE_COLOR), failed.session.remainingTextureSlots)
        assertEquals(1, reconcileCalls.size)
        assertEquals(setOf(normalFolderId, ormFolderId), reconcileCalls.single())
    }

    @Test
    fun `executeUpload batches multi-prim face commits into one call and reconciles once with all touched folders`() = runTest {
        val texFolderId = UUID.randomUUID()
        val matFolderId = UUID.randomUUID()
        val primA = UUID.randomUUID()
        val primB = UUID.randomUUID()
        val targets = listOf(
            PbrPackFaceTarget(primA, 0),
            PbrPackFaceTarget(primA, 1),
            PbrPackFaceTarget(primB, 2),
        )
        val reconcileCalls = mutableListOf<Set<UUID>>()
        val batchCalls = mutableListOf<List<PbrPackFaceTarget>>()
        var singleFaceCalls = 0

        val transport = object : PbrPackUploadTransport {
            override suspend fun requestTextureUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote = AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = texFolderId,
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/$name",
                uploadPrice = 10,
            )

            override suspend fun requestMaterialUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote = AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 25,
                folderId = matFolderId,
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/mat",
                uploadPrice = 10,
            )

            override suspend fun confirmTextureUpload(quote: AssetUploadQuote, j2cBytes: ByteArray): UploadedAssetResult = UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = texFolderId,
            )

            override suspend fun uploadMaterialAsset(
                name: String,
                gltfJsonBytes: ByteArray,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
                quote: AssetUploadQuote,
            ): UploadedAssetResult = UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = matFolderId,
            )

            override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean {
                singleFaceCalls++
                return true
            }

            override suspend fun commitFaceMaterialBatch(
                targets: List<PbrPackFaceTarget>,
                material: GltfMaterial,
            ): Int {
                batchCalls += targets
                return targets.size
            }

            override suspend fun reconcileAfterUploads(touchedFolderIds: Set<UUID>) {
                reconcileCalls += touchedFolderIds.toSet()
            }
        }

        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(faceTargets = targets), transport)
        val outcome = PbrPackUploadCoordinator.executeUpload(quoted, transport)
        assertTrue("Expected Success, got $outcome", outcome is PbrPackUploadResult.Success)
        val success = outcome as PbrPackUploadResult.Success
        assertEquals(3, success.appliedFaceCount)
        assertEquals(
            "Multi-prim face commits must use commitFaceMaterialBatch once, not per-face loop",
            0,
            singleFaceCalls,
        )
        assertEquals(listOf(targets), batchCalls)
        assertEquals(
            "reconcileAfterUploads must be invoked exactly once per upload attempt",
            1,
            reconcileCalls.size,
        )
        assertEquals(setOf(texFolderId, matFolderId), reconcileCalls.single())
    }

    @Test
    fun `executeUpload propagates CancellationException during upload and reconciliation`() = runTest {
        val cancelOnUploadTransport = object : PbrPackUploadTransport {
            override suspend fun requestTextureUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote = AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/$name",
                uploadPrice = 10,
            )

            override suspend fun requestMaterialUploadQuote(
                name: String,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
            ): AssetUploadQuote = AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 25,
                folderId = UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/mat",
                uploadPrice = 10,
            )

            override suspend fun confirmTextureUpload(quote: AssetUploadQuote, j2cBytes: ByteArray): UploadedAssetResult = throw CancellationException("cancelled during upload")

            override suspend fun uploadMaterialAsset(
                name: String,
                gltfJsonBytes: ByteArray,
                description: String,
                targetFolderId: UUID?,
                nextOwnerMask: Int,
                quote: AssetUploadQuote,
            ): UploadedAssetResult = error("unused")

            override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = error("unused")
        }

        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), cancelOnUploadTransport)
        var caughtCancellation = false
        try {
            val _ = PbrPackUploadCoordinator.executeUpload(quoted, cancelOnUploadTransport)
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue("CancellationException must propagate from executeUpload", caughtCancellation)
    }
}
