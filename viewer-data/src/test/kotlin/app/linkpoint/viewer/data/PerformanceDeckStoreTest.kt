package app.linkpoint.viewer.data

import app.linkpoint.core.login.AccountKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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

    @Test
    fun perGridBytesOnDiskGroupsByCanonicalGridIgnoresTmpAndZeroesAfterClear() {
        val missingRoot = File(tempFolder.root, "missing_perf_deck")
        assertEquals(emptyMap<String, Long>(), PerformanceDeckStore(missingRoot).perGridBytesOnDisk())

        val nonDirRoot = tempFolder.newFile("perf_deck_not_a_dir")
        assertEquals(emptyMap<String, Long>(), PerformanceDeckStore(nonDirRoot).perGridBytesOnDisk())

        val root = tempFolder.newFolder("perf_deck_bytes")
        val store = PerformanceDeckStore(root)
        val agniAlice = "agni_${AccountKey.of("agni", "alice.resident")}"
        val agniBob = "agni_${AccountKey.of("agni", "bob.resident")}"
        val osGridCarol = "osgrid_${AccountKey.of("osgrid", "carol.resident")}"

        assertTrue(store.save(agniAlice, PerformanceDeckConfig(announceChannel = 2, autoAnnounceEnabled = true)))
        assertTrue(store.save(agniBob, PerformanceDeckConfig(announceChannel = 5, cooldownSeconds = 60)))
        assertTrue(store.save(osGridCarol, PerformanceDeckConfig(announceChannel = 1, showNotificationSummary = false)))

        // Seed edge-case artifacts that must be ignored: empty dir, zero-byte config, .tmp sibling, root file.
        val emptyDir = File(root, "aditi_empty").apply { val _ = mkdirs() }
        assertTrue(emptyDir.isDirectory)
        val zeroDir = File(root, "aditi_zero").apply { val _ = mkdirs() }
        File(zeroDir, PerformanceDeckStore.CONFIG_FILE_NAME).writeBytes(ByteArray(0))
        File(store.accountDirectory(agniAlice), "${PerformanceDeckStore.CONFIG_FILE_NAME}.tmp")
            .writeText("orphan tmp payload", Charsets.UTF_8)
        File(root, "stray.txt").writeText("ignore me", Charsets.UTF_8)

        val expectedAgniBytes = store.configFile(agniAlice).length() + store.configFile(agniBob).length()
        val expectedOsGridBytes = store.configFile(osGridCarol).length()
        assertTrue(expectedAgniBytes > 0L)
        assertTrue(expectedOsGridBytes > 0L)

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(mapOf("agni" to expectedAgniBytes, "osgrid" to expectedOsGridBytes), perGrid)

        assertEquals(2, store.clearGrid("agni"))
        assertEquals(mapOf("osgrid" to expectedOsGridBytes), store.perGridBytesOnDisk())

        assertEquals(1, store.clearGrid("osgrid"))
        assertEquals(emptyMap<String, Long>(), store.perGridBytesOnDisk())
    }
}
