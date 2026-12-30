package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class TierFilteredMaterialLoadingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `CONSTRAINED coordinateRenderAttempt stages and warms only enabled optional materials`() = runBlocking {
        val prepared = mutableListOf<String>()
        val attached = mutableListOf<String>()
        val warmed = mutableListOf<String>()
        val optionalNames = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
            .filterOptionalMaterialNames(Materials.OPTIONAL_MATERIAL_NAMES)

        val engine = StagedMaterialPreloader.coordinateRenderAttempt(
            shouldTrack = true,
            isActive = MutableStateFlow(true),
            beginAttempt = {},
            completeAttempt = {},
            needsCorePreload = false,
            optionalNames = optionalNames,
            preloadCore = { emptyMap() },
            createEngine = { "filament-constrained" },
            requiresFirstFrame = { true },
            attachFirstFrameListener = { _, onRendered -> onRendered() },
            onEngineReady = {},
            prepareOptional = { name ->
                prepared += name
                PreparedMaterialPayload(name, ByteArray(8) { 1 }, MobileMaterialCompiler.SOURCE_ASSET, 0L)
            },
            attachOptional = { _, name, _ ->
                attached += name
                true
            },
            warmOptionalVariant = { _, name ->
                warmed += name
            },
        )

        assertEquals("filament-constrained", engine)
        assertEquals(listOf("beacon", "weather_precip", "avatar_silhouette"), prepared)
        assertEquals(listOf("beacon", "weather_precip", "avatar_silhouette"), attached)
        assertEquals(listOf("beacon", "weather_precip", "avatar_silhouette"), warmed)
        assertFalse(RenderTierPolicy.MATERIAL_AURORA_SKY in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_GOD_RAYS in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_MIRROR in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK in prepared)
        assertFalse(RenderTierPolicy.MATERIAL_WATER_LIT in prepared)
    }

    @Test
    fun `STANDARD and HIGH_END coordinateRenderAttempt stage water_lit and prim_mirror asynchronously`() = runBlocking {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val prepared = mutableListOf<String>()
            val attached = mutableListOf<String>()
            val warmed = mutableListOf<String>()
            val optionalNames = RenderTierPolicy.forTier(tier)
                .filterOptionalMaterialNames(Materials.OPTIONAL_MATERIAL_NAMES)

            val engine = StagedMaterialPreloader.coordinateRenderAttempt(
                shouldTrack = true,
                isActive = MutableStateFlow(true),
                beginAttempt = {},
                completeAttempt = {},
                needsCorePreload = false,
                optionalNames = optionalNames,
                preloadCore = { emptyMap() },
                createEngine = { "filament-${tier.name.lowercase()}" },
                requiresFirstFrame = { true },
                attachFirstFrameListener = { _, onRendered -> onRendered() },
                onEngineReady = {},
                prepareOptional = { name ->
                    prepared += name
                    PreparedMaterialPayload(name, ByteArray(8) { 1 }, MobileMaterialCompiler.SOURCE_ASSET, 0L)
                },
                attachOptional = { _, name, _ ->
                    attached += name
                    true
                },
                warmOptionalVariant = { _, name ->
                    warmed += name
                },
            )

            assertEquals("filament-${tier.name.lowercase()}", engine)
            assertEquals(Materials.OPTIONAL_MATERIAL_NAMES, prepared)
            assertEquals(Materials.OPTIONAL_MATERIAL_NAMES, attached)
            assertEquals(Materials.OPTIONAL_MATERIAL_NAMES, warmed)
            assertTrue("$tier must stage prim_mirror asynchronously", RenderTierPolicy.MATERIAL_PRIM_MIRROR in attached)
            assertTrue("$tier must stage prim_lit_refract asynchronously", RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT in attached)
            assertTrue("$tier must stage prim_lit_refract_thin asynchronously", RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN in attached)
            assertTrue("$tier must stage avatar_skin_sss asynchronously", RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS in attached)
            assertTrue("$tier must stage avatar_skin_sss_mask asynchronously", RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK in attached)
            assertTrue("$tier must stage water_lit asynchronously", RenderTierPolicy.MATERIAL_WATER_LIT in attached)
        }
    }

    @Test
    fun `coordinateRenderAttempt resolves optional materials after prepareAttempt downgrades tier to CONSTRAINED`() = runBlocking {
        var currentTier = DeviceTier.STANDARD
        val prepared = mutableListOf<String>()
        val attached = mutableListOf<String>()
        val warmed = mutableListOf<String>()

        val engine = StagedMaterialPreloader.coordinateRenderAttempt(
            shouldTrack = true,
            isActive = MutableStateFlow(true),
            beginAttempt = {},
            completeAttempt = {},
            needsCorePreload = false,
            prepareAttempt = {
                currentTier = DeviceTier.CONSTRAINED
            },
            resolveOptionalNames = {
                RenderTierPolicy.forTier(currentTier)
                    .filterOptionalMaterialNames(Materials.OPTIONAL_MATERIAL_NAMES)
            },
            preloadCore = { emptyMap() },
            createEngine = { "filament-downgraded-constrained" },
            requiresFirstFrame = { true },
            attachFirstFrameListener = { _, onRendered -> onRendered() },
            onEngineReady = {},
            prepareOptional = { name ->
                prepared += name
                PreparedMaterialPayload(name, ByteArray(8) { 1 }, MobileMaterialCompiler.SOURCE_ASSET, 0L)
            },
            attachOptional = { _, name, _ ->
                attached += name
                true
            },
            warmOptionalVariant = { _, name ->
                warmed += name
            },
        )

        assertEquals("filament-downgraded-constrained", engine)
        assertEquals(listOf("beacon", "weather_precip", "avatar_silhouette"), prepared)
        assertEquals(listOf("beacon", "weather_precip", "avatar_silhouette"), attached)
        assertEquals(listOf("beacon", "weather_precip", "avatar_silhouette"), warmed)
        for (disabled in listOf(
            RenderTierPolicy.MATERIAL_AURORA_SKY,
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_WATER_LIT,
        )) {
            assertFalse("$disabled must not be prepared after downgrade", disabled in prepared)
            assertFalse("$disabled must not be attached after downgrade", disabled in attached)
            assertFalse("$disabled must not be warmed after downgrade", disabled in warmed)
        }
    }

    @Test
    fun `Materials startup core and prim_mirror gating and warmCoreVariants filtering respect DeviceTier and isTwoPassBlendAllowed`() {
        assertFalse(Materials.shouldLoadPrimMirrorAtStartup(DeviceTier.CONSTRAINED))
        assertTrue(Materials.shouldLoadPrimMirrorAtStartup(DeviceTier.STANDARD))
        assertTrue(Materials.shouldLoadPrimMirrorAtStartup(DeviceTier.HIGH_END))
        assertFalse(Materials.shouldLoadPrimMirrorAtStartup(DeviceTier.CONSTRAINED, deferOptionalMaterials = true))
        assertFalse(Materials.shouldLoadPrimMirrorAtStartup(DeviceTier.STANDARD, deferOptionalMaterials = true))
        assertFalse(Materials.shouldLoadPrimMirrorAtStartup(DeviceTier.HIGH_END, deferOptionalMaterials = true))

        val constrainedStartupCore = Materials.selectCoreStartupMaterialNames(DeviceTier.CONSTRAINED)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in constrainedStartupCore)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in constrainedStartupCore)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in constrainedStartupCore)
        assertTrue("prim_blend" in constrainedStartupCore)
        assertEquals(Materials.CORE_MATERIAL_NAMES.size - 3, constrainedStartupCore.size)
        assertEquals(Materials.CORE_MATERIAL_NAMES, Materials.selectCoreStartupMaterialNames(DeviceTier.STANDARD))
        assertEquals(Materials.CORE_MATERIAL_NAMES, Materials.selectCoreStartupMaterialNames(DeviceTier.HIGH_END))

        val constrainedNormalWarmups = Materials.selectCoreWarmupMaterialNames(
            deviceTier = DeviceTier.CONSTRAINED,
            allowTwoPassBlend = WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            ),
        )
        assertFalse(
            "CONSTRAINED must omit prim_mirror from warmCoreVariants",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR in constrainedNormalWarmups,
        )
        assertFalse(
            "CONSTRAINED must omit water_lit from warmCoreVariants",
            RenderTierPolicy.MATERIAL_WATER_LIT in constrainedNormalWarmups,
        )
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in constrainedNormalWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in constrainedNormalWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in constrainedNormalWarmups)

        val batterySaverAllowed = WorldRenderOptimization.isTwoPassBlendAllowed(
            batterySaverActive = true,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertFalse(batterySaverAllowed)
        val batterySaverWarmups = Materials.selectCoreWarmupMaterialNames(
            deviceTier = DeviceTier.CONSTRAINED,
            allowTwoPassBlend = batterySaverAllowed,
        )
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_MIRROR in batterySaverWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_WATER_LIT in batterySaverWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in batterySaverWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in batterySaverWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in batterySaverWarmups)

        val conserveAllowed = WorldRenderOptimization.isTwoPassBlendAllowed(
            batterySaverActive = false,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertFalse(conserveAllowed)
        val conserveWarmups = Materials.selectCoreWarmupMaterialNames(
            deviceTier = DeviceTier.STANDARD,
            allowTwoPassBlend = conserveAllowed,
        )
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_MIRROR in conserveWarmups)
        assertTrue(RenderTierPolicy.MATERIAL_WATER_LIT in conserveWarmups)
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in conserveWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in conserveWarmups)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in conserveWarmups)

        val standardFullWarmups = Materials.selectCoreWarmupMaterialNames(
            deviceTier = DeviceTier.STANDARD,
            allowTwoPassBlend = WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertTrue(RenderTierPolicy.MATERIAL_WATER_LIT in MaterialVariantWarmupCoordinator.CORE_WARMUP_MATERIAL_NAMES)
        assertTrue(RenderTierPolicy.MATERIAL_WATER_LIT in Materials.TIER_STAGEABLE_MATERIAL_NAMES)
        assertEquals(MaterialVariantWarmupCoordinator.CORE_WARMUP_MATERIAL_NAMES, standardFullWarmups)
        assertEquals(
            MaterialVariantWarmupCoordinator.CORE_WARMUP_MATERIAL_NAMES,
            Materials.selectCoreWarmupMaterialNames(deviceTier = DeviceTier.HIGH_END),
        )
        assertFalse(
            "selectCoreWarmupMaterialNames must omit water_lit when hasWaterLit is false",
            RenderTierPolicy.MATERIAL_WATER_LIT in Materials.selectCoreWarmupMaterialNames(
                deviceTier = DeviceTier.STANDARD,
                hasWaterLit = false,
            ),
        )
    }

    @Test
    fun `runtime upgrade from CONSTRAINED to STANDARD stages missing optional, prim_mirror, and blend materials off main thread`() = runBlocking {
        val loaded = linkedSetOf("beacon", "weather_precip", "avatar_silhouette")
        val missing = RenderTierPolicy.forTier(DeviceTier.STANDARD).missingEnabledMaterials(
            candidateNames = Materials.TIER_STAGEABLE_MATERIAL_NAMES,
            loadedNames = loaded,
        )
        assertEquals(
            listOf(
                RenderTierPolicy.MATERIAL_AURORA_SKY,
                RenderTierPolicy.MATERIAL_GOD_RAYS,
                RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
                RenderTierPolicy.MATERIAL_PRIM_MIRROR,
                RenderTierPolicy.MATERIAL_WATER_LIT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
                RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            ),
            missing,
        )

        val workerExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "tier-upgrade-io-test") }
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "tier-upgrade-main-test") }
        val workerDispatcher = workerExecutor.asCoroutineDispatcher()
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val prepareThread = AtomicReference<String?>()
        val attachThread = AtomicReference<String?>()
        val warmed = CopyOnWriteArrayList<String>()

        try {
            val attached = withContext(mainDispatcher) {
                StagedMaterialPreloader.stageMissingMaterials(
                    engine = "world-renderer",
                    missingNames = missing,
                    prepareMaterial = { name ->
                        withContext(workerDispatcher) {
                            prepareThread.compareAndSet(null, Thread.currentThread().name)
                            PreparedMaterialPayload(name, ByteArray(16) { 2 }, MobileMaterialCompiler.SOURCE_ASSET, 1L)
                        }
                    },
                    attachMaterial = { _, name, _ ->
                        attachThread.compareAndSet(null, Thread.currentThread().name)
                        loaded.add(name)
                    },
                    warmMaterialVariant = { _, name ->
                        warmed += name
                    },
                )
            }

            assertEquals(missing, attached)
            assertEquals(missing, warmed)
            assertEquals(Materials.TIER_STAGEABLE_MATERIAL_NAMES.toSet(), loaded)
            assertTrue(
                "prepareMaterial must run off the main thread, got ${prepareThread.get()}",
                prepareThread.get()?.startsWith("tier-upgrade-io-test") == true,
            )
            assertTrue(
                "attachMaterial must run on the main thread, got ${attachThread.get()}",
                attachThread.get()?.startsWith("tier-upgrade-main-test") == true,
            )
        } finally {
            workerDispatcher.close()
            mainDispatcher.close()
            workerExecutor.shutdownNow()
            mainExecutor.shutdownNow()
        }
    }

    @Test
    fun `stageMissingMaterials isolates failures and cancels pending warmups on cancellation`() = runBlocking {
        val failures = mutableListOf<String>()
        val warmed = mutableListOf<String>()

        val attachedAfterFailure = StagedMaterialPreloader.stageMissingMaterials(
            engine = "world-renderer",
            missingNames = listOf(
                RenderTierPolicy.MATERIAL_AURORA_SKY,
                RenderTierPolicy.MATERIAL_GOD_RAYS,
                RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            ),
            prepareMaterial = { name ->
                if (name == RenderTierPolicy.MATERIAL_GOD_RAYS) {
                    throw IllegalStateException("simulated compile failure")
                }
                PreparedMaterialPayload(name, ByteArray(8) { 1 }, MobileMaterialCompiler.SOURCE_ASSET, 0L)
            },
            attachMaterial = { _, _, _ -> true },
            warmMaterialVariant = { _, name -> warmed += name },
            onMaterialFailure = { name, _ -> failures += name },
        )
        assertEquals(listOf(RenderTierPolicy.MATERIAL_GOD_RAYS), failures)
        assertEquals(
            listOf(RenderTierPolicy.MATERIAL_AURORA_SKY, RenderTierPolicy.MATERIAL_PRIM_MIRROR),
            attachedAfterFailure,
        )
        assertEquals(attachedAfterFailure, warmed)

        val startedSecond = CompletableDeferred<Unit>()
        var cancelledEngine: String? = null
        val job = launch(Dispatchers.Default) {
            val _ = StagedMaterialPreloader.stageMissingMaterials(
                engine = "world-renderer-cancel",
                missingNames = listOf(RenderTierPolicy.MATERIAL_AURORA_SKY, RenderTierPolicy.MATERIAL_PRIM_MIRROR),
                prepareMaterial = { name ->
                    if (name == RenderTierPolicy.MATERIAL_PRIM_MIRROR) {
                        val _ = startedSecond.complete(Unit)
                        delay(5_000L)
                    }
                    PreparedMaterialPayload(name, ByteArray(8) { 1 }, MobileMaterialCompiler.SOURCE_ASSET, 0L)
                },
                attachMaterial = { _, _, _ -> true },
                cancelPendingWarmups = { eng -> cancelledEngine = eng },
            )
        }
        startedSecond.await()
        job.cancel()
        job.join()
        assertEquals("world-renderer-cancel", cancelledEngine)
    }

    @Test
    fun `PlanetMaterials scopes shader catalog to prim_lit and flat with DeviceTier-bounded cache ceilings`() {
        assertEquals(
            listOf("prim_lit", "flat"),
            PlanetMaterials.REQUIRED_MATERIAL_NAMES,
        )
        assertEquals(2, PlanetMaterials.REQUIRED_MATERIAL_NAMES.size)
        assertEquals(
            RenderTierPolicy.CONSTRAINED_MAX_LIT_INSTANCES,
            PlanetMaterials.litCacheCapFor(DeviceTier.CONSTRAINED),
        )
        assertEquals(
            RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES,
            PlanetMaterials.litCacheCapFor(DeviceTier.STANDARD),
        )
        assertEquals(
            RenderTierPolicy.STANDARD_MAX_LIT_INSTANCES,
            PlanetMaterials.litCacheCapFor(DeviceTier.HIGH_END),
        )

        val retired = mutableListOf<Int>()
        val cache = BoundedMaterialCache<Int, Int>(
            maxEntries = PlanetMaterials.litCacheCapFor(DeviceTier.CONSTRAINED),
        ) { _, value ->
            retired += value
        }
        for (i in 0 until RenderTierPolicy.CONSTRAINED_MAX_LIT_INSTANCES + 10) {
            val _ = cache.getOrPut(i) { i }
        }
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_LIT_INSTANCES, cache.size)
        assertEquals(10, retired.size)
    }

    @Test
    fun `attachOptionalMaterial forceSync routing covers mirror, extended PBR, and all three deferred blend shaders`() {
        val expectedResync = setOf(
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
        )
        for (resyncMaterial in expectedResync) {
            assertTrue(
                "$resyncMaterial must trigger forceSync on attach",
                WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(resyncMaterial),
            )
        }
        val nonResyncOptional = Materials.OPTIONAL_MATERIAL_NAMES.filterNot {
            it in expectedResync
        }
        for (nonResyncMaterial in nonResyncOptional + listOf("unknown_material")) {
            assertFalse(
                "$nonResyncMaterial should not trigger forceSync on attach",
                WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(nonResyncMaterial),
            )
        }
    }

    @Test
    fun `staged CONSTRAINED to STANDARD upgrade resyncs on each blend shader attach and tolerates partial compile failure`() = runBlocking {
        val loaded = linkedSetOf("beacon", "weather_precip", "avatar_silhouette")
        val missing = RenderTierPolicy.forTier(DeviceTier.STANDARD).missingEnabledMaterials(
            candidateNames = Materials.TIER_STAGEABLE_MATERIAL_NAMES,
            loadedNames = loaded,
        )
        val forceSyncEvents = mutableListOf<String>()
        val failed = mutableListOf<String>()

        val attached = StagedMaterialPreloader.stageMissingMaterials(
            engine = "world-renderer",
            missingNames = missing,
            prepareMaterial = { name ->
                if (name == RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS) {
                    throw IllegalStateException("simulated prim_lit_blend_2pass compile error")
                }
                PreparedMaterialPayload(name, ByteArray(16) { 3 }, MobileMaterialCompiler.SOURCE_ASSET, 1L)
            },
            attachMaterial = { _, name, _ ->
                loaded += name
                if (WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(name)) {
                    forceSyncEvents += name
                }
                true
            },
            onMaterialFailure = { name, _ -> failed += name },
        )

        assertEquals(listOf(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS), failed)
        assertEquals(
            listOf(
                RenderTierPolicy.MATERIAL_PRIM_MIRROR,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
                RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            ),
            forceSyncEvents,
        )
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in attached)
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in attached)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in attached)

        val litAllowed = WorldRenderOptimization.isLitBlendAllowed(
            batterySaverActive = false,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            tierPolicy = RenderTierPolicy.STANDARD,
            primLitBlendReady = RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in loaded,
        )
        val twoPassAllowed = WorldRenderOptimization.isTwoPassBlendAllowed(
            batterySaverActive = false,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            tierPolicy = RenderTierPolicy.STANDARD,
            primBlend2PassReady = RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in loaded,
            primLitBlend2PassReady = RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in loaded,
            litBlendAllowed = litAllowed,
        )
        assertTrue("Lit blend should be enabled after prim_lit_blend attached", litAllowed)
        assertFalse("Two-pass blend must stay disabled when prim_lit_blend_2pass failed to compile", twoPassAllowed)
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND,
            Materials.selectLitBlendMaterialName(doubleSided = true, allowTwoPassBlend = twoPassAllowed),
        )
    }

    @Test
    fun `selectFilamentFaceShader routes transmissive lit faces to REFRACTIVE_LIT when allowed and falls back cleanly`() {
        val opaqueAlpha = AlphaResolver.resolve(
            hud = false,
            isInvisibleTexture = false,
            faceAlpha = 1f,
            isBom = false,
            textureHasAlpha = false,
            textureFullyTransparent = false,
        )
        val blendAlpha = AlphaResolver.resolve(
            hud = false,
            isInvisibleTexture = false,
            faceAlpha = 0.5f,
            isBom = false,
            textureHasAlpha = false,
            textureFullyTransparent = false,
        )

        assertTrue(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.STANDARD,
                primLitRefractReady = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = false,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.STANDARD,
                primLitRefractReady = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.STANDARD,
                primLitRefractReady = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                tierPolicy = RenderTierPolicy.STANDARD,
                primLitRefractReady = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.CONSTRAINED,
                primLitRefractReady = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.STANDARD,
                primLitRefractReady = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.STANDARD,
                primLitRefractReady = true,
                primLitRefractThinReady = false,
            ),
        )

        // thicknessFactor <= 0f selects thin-walled refraction (REFRACTIVE_THIN_LIT).
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = opaqueAlpha,
                fullbright = false,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = true,
                thicknessFactor = 0f,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = blendAlpha,
                fullbright = false,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = true,
                thicknessFactor = -0.1f,
            ),
        )
        // thicknessFactor > 0f selects solid refraction (REFRACTIVE_LIT).
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = opaqueAlpha,
                fullbright = false,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = true,
                thicknessFactor = 0.5f,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = blendAlpha,
                fullbright = false,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = true,
                thicknessFactor = 0.5f,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = opaqueAlpha,
                fullbright = false,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = blendAlpha,
                fullbright = false,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = opaqueAlpha,
                fullbright = true,
                glow = 0f,
                hud = false,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = opaqueAlpha,
                fullbright = false,
                glow = 0f,
                hud = true,
                allowLitBlend = true,
                allowLit = true,
                transmissionFactor = 0.8f,
                allowLitRefraction = true,
            ),
        )
    }

    @Test
    fun `Materials STUDIO load profile omits world, environment, and particle bundles across tiers and destroy helper`() {
        assertTrue(MaterialLoadProfile.WORLD.loadsWorldMaterials)
        assertFalse(MaterialLoadProfile.STUDIO.loadsWorldMaterials)

        val constrainedStudio = Materials.selectCoreStartupMaterialNames(
            deviceTier = DeviceTier.CONSTRAINED,
            loadProfile = MaterialLoadProfile.STUDIO,
        )
        assertEquals(
            listOf(
                "prim",
                "prim_mask",
                "prim_blend",
                Materials.MATERIAL_PRIM_LIT_LOW,
                Materials.MATERIAL_PRIM_LIT_MASK_LOW,
                "flat",
            ),
            constrainedStudio,
        )
        val excludedWorldNames = WORLD_ONLY_CORE_MATERIAL_NAMES + Materials.MATERIAL_TERRAIN_LOW
        for (excluded in excludedWorldNames) {
            assertFalse("CONSTRAINED STUDIO must omit $excluded", excluded in constrainedStudio)
        }

        val expectedStandardStudio = listOf(
            "prim",
            "prim_mask",
            "prim_blend",
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            Materials.MATERIAL_PRIM_LIT,
            Materials.MATERIAL_PRIM_LIT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            "flat",
        )
        assertEquals(
            expectedStandardStudio,
            Materials.selectCoreStartupMaterialNames(DeviceTier.STANDARD, MaterialLoadProfile.STUDIO),
        )
        assertEquals(
            expectedStandardStudio,
            Materials.selectCoreStartupMaterialNames(DeviceTier.HIGH_END, MaterialLoadProfile.STUDIO),
        )

        // Default WORLD profile matches explicit WORLD profile and retains all 16 / 19 core bundles.
        assertEquals(
            Materials.selectCoreStartupMaterialNames(DeviceTier.CONSTRAINED),
            Materials.selectCoreStartupMaterialNames(DeviceTier.CONSTRAINED, MaterialLoadProfile.WORLD),
        )
        assertEquals(16, Materials.selectCoreStartupMaterialNames(DeviceTier.CONSTRAINED, MaterialLoadProfile.WORLD).size)
        assertEquals(
            Materials.CORE_MATERIAL_NAMES,
            Materials.selectCoreStartupMaterialNames(DeviceTier.STANDARD, MaterialLoadProfile.WORLD),
        )
        assertEquals(
            Materials.CORE_MATERIAL_NAMES,
            Materials.selectCoreStartupMaterialNames(DeviceTier.HIGH_END, MaterialLoadProfile.WORLD),
        )

        // Destroy collection must only include the 6 loaded core handles under STUDIO.
        val studioDestroyHandles = collectLoadedCoreMaterialsForDestroy(
            prim = "prim",
            primMask = "prim_mask",
            primBlend = "prim_blend",
            primLit = "prim_lit_low",
            primLitMask = "prim_lit_mask_low",
            flat = "flat",
            worldMaterials = null,
        )
        assertEquals(
            listOf("prim", "prim_mask", "prim_blend", "prim_lit_low", "prim_lit_mask_low", "flat"),
            studioDestroyHandles,
        )

        val worldExtras = WORLD_ONLY_CORE_MATERIAL_NAMES.toList()
        val worldDestroyHandles = collectLoadedCoreMaterialsForDestroy(
            prim = "prim",
            primMask = "prim_mask",
            primBlend = "prim_blend",
            primLit = "prim_lit",
            primLitMask = "prim_lit_mask",
            flat = "flat",
            worldMaterials = worldExtras,
        )
        assertEquals(16, worldDestroyHandles.size)

        // Accessing a world-only material under STUDIO fails with a clear IllegalStateException.
        var failureMessage: String? = null
        try {
            val _ = requireWorldCoreMaterials<String>(
                worldMaterials = null,
                loadProfile = MaterialLoadProfile.STUDIO,
                materialName = "terrain",
            )
        } catch (e: IllegalStateException) {
            failureMessage = e.message
        }
        assertTrue(
            "Expected IllegalStateException naming material and loadProfile, got: $failureMessage",
            failureMessage != null && "terrain" in failureMessage && "STUDIO" in failureMessage,
        )
    }
}
