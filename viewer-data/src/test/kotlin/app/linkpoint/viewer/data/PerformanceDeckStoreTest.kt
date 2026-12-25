package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PerformanceDeckStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun codecRoundTripPreservesCustomConfig() {
        val custom = PerformanceDeckConfig(
            announceChannel = 7,
            autoAnnounceEnabled = true,
            cooldownSeconds = 60,
            trackTemplate = "Spinning now: {track} on {station}",
            thankYouTemplate = "Big thanks to {supporter} for L$ {amount}!",
            cueMacros = listOf(
                HostCueMacro("c1", "Doors open", "Doors are open at Neon Pulse!"),
                HostCueMacro("c2", "Last song", "Last song of the set — thank you all!"),
            ),
            showNotificationSummary = false,
        )

        val encoded = PerformanceDeckCodec.encode(custom)
        val decoded = PerformanceDeckCodec.decode(encoded)

        assertEquals(custom, decoded)
    }

    @Test
    fun codecFailsClosedOnMalformedOrUnsupportedSchema() {
        assertNull(PerformanceDeckCodec.decode("not valid json"))
        assertNull(PerformanceDeckCodec.decode("[]"))
        assertNull(PerformanceDeckCodec.decode("""{"announceChannel": 0}"""))
        assertNull(PerformanceDeckCodec.decode("""{"schemaVersion": 99, "announceChannel": 0}"""))
    }

    @Test
    fun codecEnforcesMinimumCooldownFloorAndChannelBounds() {
        val raw = """
            {
              "schemaVersion": 1,
              "announceChannel": -4,
              "autoAnnounceEnabled": true,
              "cooldownSeconds": 3,
              "trackTemplate": "  ",
              "thankYouTemplate": "Thanks {supporter}!",
              "cueMacros": [],
              "showNotificationSummary": true
            }
        """.trimIndent()

        val decoded = PerformanceDeckCodec.decode(raw)
        requireNotNull(decoded)
        assertEquals(0, decoded.announceChannel)
        assertEquals(PerformanceDeckConfig.MIN_COOLDOWN_SECONDS, decoded.cooldownSeconds)
        assertEquals(PerformanceDeckConfig.DEFAULT_TRACK_TEMPLATE, decoded.trackTemplate)
        assertEquals(PerformanceDeckConfig.defaultCueMacros(), decoded.cueMacros)
    }

    @Test
    fun storeIsolatesAccountsAndSupportsClearAccountAndClearGrid() {
        val store = PerformanceDeckStore(tempFolder.newFolder("perf_deck"))
        val agniAlice = "agni_alice123"
        val agniBob = "agni_bob456"
        val osGridCarol = "osgrid_carol789"

        val aliceConfig = PerformanceDeckConfig(
            announceChannel = 2,
            autoAnnounceEnabled = true,
            cooldownSeconds = 30,
        )
        val bobConfig = PerformanceDeckConfig(
            announceChannel = 5,
            autoAnnounceEnabled = false,
            cooldownSeconds = 90,
        )
        val carolConfig = PerformanceDeckConfig(
            announceChannel = 1,
            autoAnnounceEnabled = true,
            cooldownSeconds = 20,
        )

        assertTrue(store.save(agniAlice, aliceConfig))
        assertTrue(store.save(agniBob, bobConfig))
        assertTrue(store.save(osGridCarol, carolConfig))

        assertEquals(aliceConfig, store.load(agniAlice))
        assertEquals(bobConfig, store.load(agniBob))
        assertEquals(carolConfig, store.load(osGridCarol))

        assertTrue(store.clearAccount(agniAlice))
        assertEquals(PerformanceDeckConfig(), store.load(agniAlice))
        assertEquals(bobConfig, store.load(agniBob))

        assertEquals(1, store.clearGrid("agni"))
        assertEquals(PerformanceDeckConfig(), store.load(agniBob))
        assertEquals(carolConfig, store.load(osGridCarol))
        assertFalse(store.save("   ", aliceConfig))
    }
}
