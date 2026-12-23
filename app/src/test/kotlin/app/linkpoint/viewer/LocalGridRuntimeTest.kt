package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.sim.LocalGridOarCodec
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.OarLimitExceededException
import app.linkpoint.core.sim.OarLimitType
import app.linkpoint.core.sim.OarReadLimits
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class LocalGridRuntimeTest {

    @After
    fun tearDown() {
        LocalGridRuntime.update(LocalGridStatus.Stopped)
    }

    @Test
    fun generateLocalSecretProducesSixteenCharacterRandomTokens() {
        val first = LocalGridService.generateLocalSecret()
        val second = LocalGridService.generateLocalSecret()
        assertEquals(16, first.length)
        assertEquals(16, second.length)
        assertTrue(first.all { it.isLetterOrDigit() })
        assertNotEquals(first, second)
    }

    @Test
    fun runtimeStoresSecretOnlyWhileHostingAndKeepsDeviceOnlyInviteCodeNull() {
        val secret = LocalGridService.generateLocalSecret()
        LocalGridRuntime.update(
            LocalGridStatus.Hosting(loginUrl = "http://127.0.0.1:19000/login", shareable = false, inviteCode = null),
            secret = secret,
        )
        val hosting = LocalGridRuntime.status.value as LocalGridStatus.Hosting
        assertNull(hosting.inviteCode)
        assertEquals(secret, LocalGridRuntime.activeSecret())

        LocalGridRuntime.update(LocalGridStatus.Stopped)
        assertNull(LocalGridRuntime.activeSecret())

        LocalGridRuntime.update(
            LocalGridStatus.Hosting(loginUrl = "http://192.168.1.10:19000/login", shareable = true, inviteCode = "12345678"),
            secret = "12345678",
        )
        assertEquals("12345678", LocalGridRuntime.activeSecret())

        LocalGridRuntime.update(LocalGridStatus.Failed("bind failed"))
        assertNull(LocalGridRuntime.activeSecret())
    }

    @Test
    fun importOarForwardsCustomLimitsWithAndWithoutActiveServer() {
        val oarOut = ByteArrayOutputStream()
        val _ = LocalGridOarCodec.exportOar(
            regionName = "Limit Test",
            prims = listOf(
                LocalScenePrim(1L, "One", 128f, 128f, 25f, 1f, 1f, 1f),
                LocalScenePrim(2L, "Two", 130f, 128f, 25f, 1f, 1f, 1f),
            ),
            output = oarOut,
        )
        val oarBytes = oarOut.toByteArray()
        val strictLimits = OarReadLimits(
            maxEntries = 10,
            maxEntryBytes = 64 * 1024L,
            maxTotalDecompressedBytes = 256 * 1024L,
            maxPrims = 1,
        )

        // Without active server
        val offlineEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridRuntime.importOar(ByteArrayInputStream(oarBytes), limits = strictLimits)
        }
        assertEquals(OarLimitType.MAX_PRIMS, offlineEx.limitType)

        // With active server
        val dir = Files.createTempDirectory("local-grid-runtime-oar").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )
            val onlineEx = assertThrows(OarLimitExceededException::class.java) {
                val _ = LocalGridRuntime.importOar(ByteArrayInputStream(oarBytes), limits = strictLimits)
            }
            assertEquals(OarLimitType.MAX_PRIMS, onlineEx.limitType)

            // Verify trimMemory completes safely against an active server without disconnecting hosting state.
            LocalGridRuntime.trimMemory(MemoryTrimTier.NORMAL)
            LocalGridRuntime.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertTrue(LocalGridRuntime.status.value is LocalGridStatus.Hosting)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }
}
