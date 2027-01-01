package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.EnvironmentSettingsParser
import app.linkpoint.core.env.KnownSkies
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class EepSerializerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test fun skyRoundTripsThroughLlsdAndNormalizeSky() {
        val customSky = EnvironmentSerializer.withSunAngles(
            base = Env.DEFAULT_SKY,
            azimuthDeg = 135.0,
            elevationDeg = 32.0,
            sunlight = doubleArrayOf(0.92, 0.65, 0.44),
            ambient = doubleArrayOf(0.28, 0.24, 0.26),
            blueHorizon = doubleArrayOf(0.75, 0.48, 0.36),
            starBrightness = 140.0,
        )
        val map = EnvironmentSerializer.skyToLlsd(customSky, "Golden Test Sky")
        val parsed = Llsd.parseXml(Llsd.toXml(map)).asLlsdMap()
        assertNotNull(parsed)
        val restored = Env.normalizeSky(parsed)
        assertEquals(0.92, restored.sunlightColor[0], 1e-4)
        assertEquals(0.65, restored.sunlightColor[1], 1e-4)
        assertEquals(140.0, restored.starBrightness, 1e-4)

        val (az, el) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(restored.sunRotation)
        assertEquals(135f, az, 0.5f)
        assertEquals(32f, el, 0.5f)
    }

    @Test fun withSunAnglesAppliesOptionalBlueDensityAndHazeHorizon() {
        val sky = EnvironmentSerializer.withSunAngles(
            base = Env.DEFAULT_SKY,
            azimuthDeg = 245.0,
            elevationDeg = 18.0,
            blueDensity = doubleArrayOf(0.32, 0.42, 0.64),
            hazeHorizon = 0.34,
        )
        assertEquals(0.32, sky.blueDensity[0], 1e-6)
        assertEquals(0.42, sky.blueDensity[1], 1e-6)
        assertEquals(0.64, sky.blueDensity[2], 1e-6)
        assertEquals(0.34, sky.hazeHorizon, 1e-6)
        assertEquals(Env.DEFAULT_SKY.hazeDensity, sky.hazeDensity, 1e-6)
        assertEquals(Env.DEFAULT_SKY.starBrightness, sky.starBrightness, 1e-6)
    }

    @Test fun waterAndDayCycleRoundTripThroughRegionEnvironment() {
        val cycle = EnvironmentSerializer.presetFourPointDayCycle(Env.DEFAULT_SKY, Env.DEFAULT_WATER)
        val payload = EnvironmentSerializer.extEnvironmentPayload(cycle, dayLength = 7200.0, dayOffset = 1800.0)
        val xml = EnvironmentSerializer.toSettingsAssetXml(payload)
        val parsed = Llsd.parseXml(xml).asLlsdMap()
        val regionEnv = RegionEnvironment.fromLlsd(parsed)
        assertNotNull(regionEnv)
        assertEquals(7200.0, regionEnv!!.dayLength, 1e-6)
        assertFalse(regionEnv.estimated)
        assertFalse(regionEnv.isFixed)
        val midnight = regionEnv.sample(0.0)
        val midday = regionEnv.sample(3600.0)
        assertTrue(abs(midnight.sky.starBrightness - midday.sky.starBrightness) > 10.0)
    }

    @Test fun applyEnvironmentToGridClearsLocalOverrideAndPublishesUpdatedEnvironment() = runBlocking {
        var putUrl: String? = null
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                putUrl = url
                return HttpResponse(200, ByteArray(0))
            }
        }
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(fakeHttp, scope)
            val stateField = ViewerSession::class.java.getDeclaredField("_state")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
            val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
            capsField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (capsField.get(session) as MutableStateFlow<Map<String, String>>).value =
                mapOf("ExtEnvironment" to "https://sim.example/cap/ExtEnvironment")

            // Install a local fixed preview override first (like previewLocally() does)
            session.setFixedEnvironment(Env.DEFAULT_SKY, Env.DEFAULT_WATER, KnownSkies.SUNSET)
            assertEquals(EnvironmentSelection.LOCAL, session.environmentSelection.value)
            assertTrue(session.environment.value.isFixed)
            assertEquals(KnownSkies.SUNSET, session.fixedSkyAssetId.value)

            val tunedSky = EnvironmentSerializer.withSunAngles(
                base = Env.DEFAULT_SKY,
                azimuthDeg = 180.0,
                elevationDeg = 45.0,
                sunlight = doubleArrayOf(1.1, 0.9, 0.7),
                ambient = doubleArrayOf(0.3, 0.3, 0.3),
                blueHorizon = doubleArrayOf(0.4, 0.6, 0.9),
                starBrightness = 75.0,
            )
            assertTrue(
                session.applyEnvironmentToGrid(
                    sky = tunedSky,
                    water = Env.DEFAULT_WATER,
                    parcelLocalId = 7,
                    dayLength = 21600.0,
                ),
            )

            assertEquals("https://sim.example/cap/ExtEnvironment?parcelid=7", putUrl)
            assertEquals(EnvironmentSelection.REGION, session.environmentSelection.value)
            assertNull(session.fixedSkyAssetId.value)
            assertFalse(session.environment.value.isFixed)
            assertEquals(21600.0, session.environment.value.dayLength, 1e-6)
            assertEquals(75.0, session.environment.value.sample(0.0).sky.starBrightness, 1e-2)
        } finally {
            scope.cancel()
        }
    }

    @Test fun applyEnvironmentToGridRejectsCleartextRemoteCapAndAllowsLoopback() = runBlocking {
        var putCount = 0
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                putCount++
                return HttpResponse(200, ByteArray(0))
            }
        }
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(fakeHttp, scope)
            val stateField = ViewerSession::class.java.getDeclaredField("_state")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
            val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
            capsField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val caps = capsField.get(session) as MutableStateFlow<Map<String, String>>

            caps.value = mapOf("ExtEnvironment" to "http://sim.example/cap/ExtEnvironment")
            var rejected = false
            try {
                val _ = session.applyEnvironmentToGrid(sky = Env.DEFAULT_SKY, water = Env.DEFAULT_WATER)
            } catch (e: IllegalArgumentException) {
                rejected = true
            }
            assertTrue("cleartext remote cap must be refused", rejected)
            assertEquals(0, putCount)

            caps.value = mapOf("ExtEnvironment" to "http://127.0.0.1:9000/cap/ExtEnvironment")
            assertTrue(session.applyEnvironmentToGrid(sky = Env.DEFAULT_SKY, water = Env.DEFAULT_WATER))
            assertEquals(1, putCount)
        } finally {
            scope.cancel()
        }
    }

    @Test fun setPreviewDayCycleUpdatesEnvironmentAndResetWorks() {
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }, scope)
            val cycle = EnvironmentSerializer.presetFourPointDayCycle(Env.DEFAULT_SKY, Env.DEFAULT_WATER)
            session.setPreviewDayCycle(cycle, dayLength = 14400.0, scrubFraction = 0.75)
            assertTrue(session.environment.value.isFixed)
            assertTrue(session.clearFixedEnvironment())
            assertFalse(session.environment.value.isFixed)
        } finally {
            scope.cancel()
        }
    }

    @Test fun quatToAzimuthAltitudeRoundTripHandlesNegativeElevation() {
        val q = Env.convertAzimuthAltitudeToQuat(Math.toRadians(265.0), Math.toRadians(-18.0))
        val (az, el) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(q)
        assertEquals(265f, az, 0.5f)
        assertEquals(-18f, el, 0.5f)
    }

    @Test fun httpPutDefaultCompilesForExtEnvironment() = runBlocking {
        val fake = object : Http {
            var lastMethod = ""
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(200, ByteArray(0))
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                lastMethod = "POST_FALLBACK"
                return HttpResponse(200, ByteArray(0))
            }
            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                lastMethod = "PUT"
                return HttpResponse(200, ByteArray(0))
            }
        }
        val resp = fake.put("https://sim.example/cap/ExtEnvironment?parcelid=4", "<llsd/>".toByteArray(), "application/llsd+xml")
        assertTrue(resp.ok)
        assertEquals("PUT", fake.lastMethod)
        assertNotNull(UUID.randomUUID())
    }

    @Test fun dayCycleToLlsdSerializesAllFiveTracksAndRoundTripsThroughParser() {
        val groundSky = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 120.0, 25.0, starBrightness = 42.0)
        val groundSkyMid = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 180.0, 45.0, starBrightness = 84.0)
        val sky2 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 140.0, 30.0, starBrightness = 128.0)
        val sky3 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 160.0, 35.0, starBrightness = 256.0)
        val sky4 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 200.0, 40.0, starBrightness = 384.0)
        val water0 = Env.normalizeWater(
            EnvironmentSerializer.waterToLlsd(Env.DEFAULT_WATER) + ("water_fog_density" to 5.5),
        )

        val llsd = EnvironmentSerializer.dayCycleToLlsd(
            skyFrames = listOf(0.0 to groundSky, 0.5 to groundSkyMid),
            waterFrames = listOf(0.0 to water0),
            name = "Five Track Cycle",
            skyTrack2Frames = listOf(0.25 to sky2),
            skyTrack3Frames = listOf(0.5 to sky3),
            skyTrack4Frames = listOf(0.75 to sky4),
        )
        val xml = EnvironmentSerializer.toSettingsAssetXml(llsd)
        val parsed = EnvironmentSettingsParser.parseXml(xml) as ParsedEnvironmentSettings.DayCycleSettings
        val tracks = EnvironmentSerializer.extractDayCycleTracks(parsed.dayCycle)

        assertEquals(1, tracks.waterTrack.size)
        assertEquals(5.5, tracks.waterTrack.first().second.fogDensity, 1e-4)
        assertEquals(2, tracks.skyTrack1.size)
        assertEquals(42.0, tracks.skyTrack1[0].second.starBrightness, 1e-4)
        assertEquals(84.0, tracks.skyTrack1[1].second.starBrightness, 1e-4)
        assertEquals(1, tracks.skyTrack2.size)
        assertEquals(0.25, tracks.skyTrack2.first().first, 1e-4)
        assertEquals(128.0, tracks.skyTrack2.first().second.starBrightness, 1e-4)
        assertEquals(1, tracks.skyTrack3.size)
        assertEquals(0.5, tracks.skyTrack3.first().first, 1e-4)
        assertEquals(256.0, tracks.skyTrack3.first().second.starBrightness, 1e-4)
        assertEquals(1, tracks.skyTrack4.size)
        assertEquals(0.75, tracks.skyTrack4.first().first, 1e-4)
        assertEquals(384.0, tracks.skyTrack4.first().second.starBrightness, 1e-4)
    }

    @Test fun applyEnvironmentToGridPreservesDayOffsetAndTrackAltitudes() = runBlocking {
        var putBody: ByteArray? = null
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                putBody = body
                return HttpResponse(200, ByteArray(0))
            }
        }
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(fakeHttp, scope)
            val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
            val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (capsField.get(session) as MutableStateFlow<Map<String, String>>).value =
                mapOf("ExtEnvironment" to "https://sim.example/cap/ExtEnvironment")

            val customAltitudes = listOf(1200.0, 2200.0, 3200.0)
            assertTrue(
                session.applyEnvironmentToGrid(
                    sky = Env.DEFAULT_SKY,
                    water = Env.DEFAULT_WATER,
                    dayLength = 21600.0,
                    dayOffset = 5400.0,
                    trackAltitudes = customAltitudes,
                ),
            )

            val parsedPayload = Llsd.parseXml(String(putBody!!, Charsets.UTF_8)).asLlsdMap()
            val roundTripped = RegionEnvironment.fromLlsd(parsedPayload)!!
            assertEquals(21600.0, roundTripped.dayLength, 1e-6)
            assertEquals(5400.0, roundTripped.dayOffset, 1e-6)
            assertEquals(customAltitudes, roundTripped.trackAltitudes)
            assertEquals(5400.0, session.environment.value.dayOffset, 1e-6)
            assertEquals(customAltitudes, session.environment.value.trackAltitudes)
        } finally {
            scope.cancel()
        }
    }

    @Test fun setPreviewDayCycleSamplesSelectedAltitudeTrack() {
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }, scope)
            val cycle = EnvironmentSerializer.dayCycleToLlsd(
                skyFrames = listOf(0.0 to EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 180.0, 45.0, starBrightness = 10.0)),
                waterFrames = listOf(0.0 to Env.DEFAULT_WATER),
                skyTrack2Frames = listOf(0.0 to EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 180.0, 45.0, starBrightness = 222.0)),
                skyTrack4Frames = listOf(0.0 to EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 180.0, 45.0, starBrightness = 444.0)),
            )
            session.setPreviewDayCycle(cycle, dayLength = 14400.0, scrubFraction = 0.0, previewTrack = 2)
            assertEquals(222.0, session.environment.value.sample(0.0).sky.starBrightness, 1e-2)

            session.setPreviewDayCycle(cycle, dayLength = 14400.0, scrubFraction = 0.0, previewTrack = 4)
            assertEquals(444.0, session.environment.value.sample(0.0).sky.starBrightness, 1e-2)
        } finally {
            scope.cancel()
        }
    }
}
