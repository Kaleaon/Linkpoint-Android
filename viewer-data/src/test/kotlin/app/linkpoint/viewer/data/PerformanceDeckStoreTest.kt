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
    fun supersededWriteCannotOverwriteNewestOfThreeUpdatesEvenWithinSameClearEpoch() {
        val store = PerformanceDeckStore(tempFolder.newFolder("perf_deck_write_order"))
        val account = "agni_dj_kael"
        val otherAccount = "agni_dj_other"
        val configA = PerformanceDeckConfig(announceChannel = 3)
        val configB = PerformanceDeckConfig(announceChannel = 7)
        val configC = PerformanceDeckConfig(announceChannel = 11)
        val otherConfig = PerformanceDeckConfig(announceChannel = 19)

        // A passed the coroutine activity check, B waits for A, and C supersedes B.
        // Reserve in request order, then enter the actual store in completion order.
        val epochA = store.reserveWriteEpoch(account)
        val otherEpoch = store.reserveWriteEpoch(otherAccount)
        val epochB = store.reserveWriteEpoch(account)
        val epochC = store.reserveWriteEpoch(account)
        assertEquals(epochA.globalEpoch, epochC.globalEpoch)
        assertEquals(epochA.gridEpoch, epochC.gridEpoch)
        assertEquals(epochA.accountEpoch, epochC.accountEpoch)
        assertTrue(epochA.writeRevision < epochB.writeRevision)
        assertTrue(epochB.writeRevision < epochC.writeRevision)

        // B must already be obsolete even before C has acquired the disk lock.
        assertFalse(store.save(account, configB, expectedEpoch = epochB))
        assertFalse(store.accountDirectory(account).exists())
        assertTrue(store.save(account, configC, expectedEpoch = epochC))
        assertTrue(store.configFile(account).isFile)

        // A finally reaches the disk lock after C; cancellation alone cannot protect this.
        assertFalse(store.save(account, configA, expectedEpoch = epochA))
        assertFalse(store.save(account, configB, expectedEpoch = epochB))
        assertEquals(configC, store.load(account))

        // Reservations are isolated to the same sanitized account, not the whole grid.
        assertTrue(store.save(otherAccount, otherConfig, expectedEpoch = otherEpoch))
        assertEquals(otherConfig, store.load(otherAccount))

        assertTrue(store.clearAccount(account))
        assertFalse(store.save(account, configC, expectedEpoch = epochC))
        assertFalse(store.accountDirectory(account).exists())
        val fresh = store.reserveWriteEpoch(account)
        assertTrue(store.save(account, configA, expectedEpoch = fresh))
        assertEquals(configA, store.load(account))
    }

    @Test
    fun staleWriteEpochIsRejectedAfterClearAccountWithoutRecreatingDirectory() {
        val store = PerformanceDeckStore(tempFolder.newFolder("perf_deck_epoch_account"))
        val agniAlice = "agni_alice123"
        val agniBob = "agni_bob456"
        val aliceConfig = PerformanceDeckConfig(announceChannel = 3, autoAnnounceEnabled = true)
        val bobConfig = PerformanceDeckConfig(announceChannel = 6, autoAnnounceEnabled = false)

        val aliceEpochBeforeClear = store.currentWriteEpoch(agniAlice)
        val bobEpochBeforeClear = store.currentWriteEpoch(agniBob)

        assertTrue(store.save(agniAlice, aliceConfig, expectedEpoch = aliceEpochBeforeClear))
        assertTrue(store.configFile(agniAlice).isFile)

        // Clearing Alice invalidates her epoch and removes her directory; Bob is unaffected.
        assertTrue(store.clearAccount(agniAlice))
        assertFalse(store.accountDirectory(agniAlice).exists())

        assertFalse(store.save(agniAlice, aliceConfig, expectedEpoch = aliceEpochBeforeClear))
        assertFalse(store.accountDirectory(agniAlice).exists())
        assertEquals(PerformanceDeckConfig(), store.load(agniAlice))

        // Bob's epoch remains valid, and a fresh epoch for Alice succeeds.
        assertTrue(store.save(agniBob, bobConfig, expectedEpoch = bobEpochBeforeClear))
        assertEquals(bobConfig, store.load(agniBob))

        val aliceFreshEpoch = store.currentWriteEpoch(agniAlice)
        assertTrue(store.save(agniAlice, aliceConfig, expectedEpoch = aliceFreshEpoch))
        assertEquals(aliceConfig, store.load(agniAlice))
    }

    @Test
    fun staleWriteEpochIsRejectedAfterClearGridForCanonicalAndLegacyKeys() {
        val store = PerformanceDeckStore(tempFolder.newFolder("perf_deck_epoch_grid"))
        val canonicalHash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val canonicalAgni = "agni_$canonicalHash"
        val legacyAgni = "agni_dj_kael"
        val legacyMultiUnderscore = "my_custom_grid_host_maya"
        val otherGrid = "osgrid_$canonicalHash"

        val customConfig = PerformanceDeckConfig(announceChannel = 8, autoAnnounceEnabled = true)
        val otherConfig = PerformanceDeckConfig(announceChannel = 2, autoAnnounceEnabled = false)

        // Capture epochs before any file exists on disk for legacyAgni and legacyMultiUnderscore,
        // and after an initial save for canonicalAgni.
        val canonicalEpoch = store.currentWriteEpoch(canonicalAgni)
        val legacyAgniEpoch = store.currentWriteEpoch(legacyAgni)
        val legacyCustomEpoch = store.currentWriteEpoch(legacyMultiUnderscore)
        val otherGridEpoch = store.currentWriteEpoch(otherGrid)

        assertTrue(store.save(canonicalAgni, customConfig, expectedEpoch = canonicalEpoch))
        assertTrue(store.configFile(canonicalAgni).isFile)

        assertEquals(1, store.clearGrid("agni"))
        assertFalse(store.accountDirectory(canonicalAgni).exists())

        // Both canonical and legacy Agni writes captured before clearGrid are rejected before mkdirs().
        assertFalse(store.save(canonicalAgni, customConfig, expectedEpoch = canonicalEpoch))
        assertFalse(store.accountDirectory(canonicalAgni).exists())
        assertFalse(store.save(legacyAgni, customConfig, expectedEpoch = legacyAgniEpoch))
        assertFalse(store.accountDirectory(legacyAgni).exists())

        // Multi-underscore legacy grid clear also rejects stale epoch without creating directory.
        assertEquals(0, store.clearGrid("my_custom_grid"))
        assertFalse(store.save(legacyMultiUnderscore, customConfig, expectedEpoch = legacyCustomEpoch))
        assertFalse(store.accountDirectory(legacyMultiUnderscore).exists())

        // Unrelated grid epoch remains valid, and fresh epochs on cleared grids succeed.
        assertTrue(store.save(otherGrid, otherConfig, expectedEpoch = otherGridEpoch))
        assertEquals(otherConfig, store.load(otherGrid))

        val freshLegacyEpoch = store.currentWriteEpoch(legacyAgni)
        assertTrue(store.save(legacyAgni, customConfig, expectedEpoch = freshLegacyEpoch))
        assertEquals(customConfig, store.load(legacyAgni))
    }

    @Test
    fun staleWriteEpochIsRejectedAfterClearAllGrids() {
        val store = PerformanceDeckStore(tempFolder.newFolder("perf_deck_epoch_all"))
        val agniAlice = "agni_alice123"
        val osGridCarol = "osgrid_carol789"
        val aliceConfig = PerformanceDeckConfig(announceChannel = 4, autoAnnounceEnabled = true)
        val carolConfig = PerformanceDeckConfig(announceChannel = 9, autoAnnounceEnabled = true)

        val aliceEpoch = store.currentWriteEpoch(agniAlice)
        val carolEpoch = store.currentWriteEpoch(osGridCarol)
        assertTrue(store.save(agniAlice, aliceConfig, expectedEpoch = aliceEpoch))

        assertEquals(1, store.clearAllGrids())
        assertFalse(store.accountDirectory(agniAlice).exists())

        assertFalse(store.save(agniAlice, aliceConfig, expectedEpoch = aliceEpoch))
        assertFalse(store.accountDirectory(agniAlice).exists())
        assertFalse(store.save(osGridCarol, carolConfig, expectedEpoch = carolEpoch))
        assertFalse(store.accountDirectory(osGridCarol).exists())

        val freshAliceEpoch = store.currentWriteEpoch(agniAlice)
        assertTrue(store.save(agniAlice, aliceConfig, expectedEpoch = freshAliceEpoch))
        assertEquals(aliceConfig, store.load(agniAlice))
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

    @Test
    fun codecNormalizesLegacyEnglishDefaultsWhilePreservingUserEditedTemplatesAndCues() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "announceChannel": 4,
              "autoAnnounceEnabled": true,
              "cooldownSeconds": 75,
              "trackTemplate": "Now Playing: {track} — {station}",
              "thankYouTemplate": "Thank you {supporter} for the L$ {amount} tip!",
              "cueMacros": [
                {
                  "id": "cue_welcome",
                  "label": "Welcome to the club!",
                  "message": "Welcome to the club! Grab a spot on the dance floor and enjoy the set!"
                },
                {
                  "id": "cue_requests",
                  "label": "My Custom Requests",
                  "message": "DM me for requests!"
                },
                {
                  "id": "cue_custom",
                  "label": "VIP Shoutout",
                  "message": "Shoutout to all VIPs!"
                }
              ],
              "showNotificationSummary": true
            }
        """.trimIndent()

        val decoded = PerformanceDeckCodec.decode(legacyJson)
        requireNotNull(decoded)
        assertEquals(4, decoded.announceChannel)
        assertTrue(decoded.autoAnnounceEnabled)
        assertEquals(75, decoded.cooldownSeconds)
        assertTrue(decoded.usesDefaultTrackTemplate)
        assertTrue(decoded.usesDefaultThankYouTemplate)
        assertEquals(3, decoded.cueMacros.size)

        val welcome = decoded.cueMacros[0]
        assertEquals(BuiltInHostCuePreset.WELCOME, welcome.preset)
        assertTrue(welcome.usesDefaultLabel)
        assertTrue(welcome.usesDefaultMessage)

        val requests = decoded.cueMacros[1]
        assertEquals(BuiltInHostCuePreset.REQUESTS, requests.preset)
        assertFalse(requests.usesDefaultLabel)
        assertFalse(requests.usesDefaultMessage)
        assertEquals("My Custom Requests", requests.label)
        assertEquals("DM me for requests!", requests.message)

        val custom = decoded.cueMacros[2]
        assertNull(custom.preset)
        assertEquals("VIP Shoutout", custom.label)
        assertEquals("Shoutout to all VIPs!", custom.message)

        // Round-trip re-encoding preserves default and custom entries cleanly.
        val redecoded = PerformanceDeckCodec.decode(PerformanceDeckCodec.encode(decoded))
        assertEquals(decoded, redecoded)
    }
}
