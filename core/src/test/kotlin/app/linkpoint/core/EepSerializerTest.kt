package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EepSerializerTest {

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

    @Test fun waterAndDayCycleRoundTripThroughRegionEnvironment() {
        val cycle = EnvironmentSerializer.presetFourPointDayCycle(Env.DEFAULT_SKY, Env.DEFAULT_WATER)
        val payload = EnvironmentSerializer.extEnvironmentPayload(cycle, dayLength = 7200.0, dayOffset = 1800.0)
        val xml = EnvironmentSerializer.toSettingsAssetXml(payload)
        val parsed = Llsd.parseXml(xml).asLlsdMap()
        val regionEnv = RegionEnvironment.fromLlsd(parsed)
        assertNotNull(regionEnv)
        assertFalse(regionEnv!!.estimated)
        assertFalse(regionEnv.isFixed)
        val midnight = regionEnv.sample(0.0)
        val midday = regionEnv.sample(3600.0)
        assertTrue(abs(midnight.sky.starBrightness - midday.sky.starBrightness) > 10.0)
    }

    @Test fun setPreviewDayCycleUpdatesEnvironmentAndResetWorks() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = ViewerSession(FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }, scope)
            val cycle = EnvironmentSerializer.presetFourPointDayCycle(Env.DEFAULT_SKY, Env.DEFAULT_WATER)
            session.setPreviewDayCycle(cycle, dayLength = 14400.0, scrubFraction = 0.75)
            assertTrue(session.environment.value.isFixed)
            session.clearFixedEnvironment()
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
}
