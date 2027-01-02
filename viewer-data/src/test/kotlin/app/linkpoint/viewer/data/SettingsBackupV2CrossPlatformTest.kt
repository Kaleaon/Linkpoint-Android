package app.linkpoint.viewer.data

import app.linkpoint.core.login.Grid
import app.linkpoint.core.settings.SettingsBackupCategory
import app.linkpoint.core.settings.SettingsBackupCustomGrid
import app.linkpoint.core.settings.SettingsBackupLoginProfile
import app.linkpoint.core.settings.SettingsBackupTypedValue
import app.linkpoint.core.settings.SettingsBackupV2Codec
import app.linkpoint.core.settings.SettingsBackupV2Envelope
import app.linkpoint.core.settings.SettingsBackupV2ParseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class SettingsBackupV2CrossPlatformTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun androidEncodeEmitsCanonicalV2EnvelopeWithStructuredGridsAndProfiles() {
        val customGrid = Grid(
            key = "custom:osgrid-comm",
            label = "OSGrid Community",
            loginUrl = "https://login.osgrid.org/",
            buyCurrencyUrl = "https://osgrid.org/currency",
            allowCleartextCaps = false,
            allowInsecureTls = false,
        )
        val profile = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
            startLocation = "home",
            lastLoginMs = 1_700_000_000_000L,
        )
        val doc = SettingsBackupDocument(
            schemaVersion = SettingsBackupCodec.CURRENT_SCHEMA_VERSION,
            exportedAtUtc = "2026-12-31T12:00:00Z",
            appVersion = "2.6.0",
            categories = mapOf(
                SettingsCategory.APPEARANCE_UI to mapOf(
                    "palette" to TypedPrefValue.StringVal("synthwave"),
                ),
                SettingsCategory.GRAPHICS_PHOTOTOOLS to mapOf(
                    "draw_distance_meters" to TypedPrefValue.FloatVal(192f),
                ),
                SettingsCategory.GRIDS_NAVIGATION to mapOf(
                    "custom_grids" to TypedPrefValue.StringVal(Grid.encodeCustomList(listOf(customGrid))),
                    "saved_account_profiles" to TypedPrefValue.StringVal(SavedAccountCodec.encode(listOf(profile))),
                ),
            ),
        )

        val rawJson = SettingsBackupCodec.encode(doc)
        val v2Parsed = SettingsBackupV2Codec.decode(rawJson)
        assertTrue("Expected valid v2 envelope, got $v2Parsed", v2Parsed is SettingsBackupV2ParseResult.Success)
        val envelope = (v2Parsed as SettingsBackupV2ParseResult.Success).envelope
        assertEquals(SettingsBackupV2Envelope.FORMAT_IDENTIFIER, envelope.formatIdentifier)
        assertEquals(2, envelope.schemaVersion)
        assertEquals("android", envelope.sourcePlatform)
        assertEquals(1, envelope.customGrids.size)
        assertEquals("custom:osgrid-comm", envelope.customGrids.first().key)
        assertEquals(1, envelope.loginProfiles.size)
        assertEquals("Alice Resident", envelope.loginProfiles.first().name)

        val roundTripped = SettingsBackupCodec.decode(rawJson)
        assertTrue("Expected decode success, got $roundTripped", roundTripped is SettingsBackupParseResult.Success)
        val decodedDoc = (roundTripped as SettingsBackupParseResult.Success).document
        assertEquals(2, decodedDoc.schemaVersion)
        assertEquals(
            TypedPrefValue.StringVal("synthwave"),
            decodedDoc.categories[SettingsCategory.APPEARANCE_UI]?.get("palette"),
        )
    }

    @Test
    fun appleExportedV2EnvelopeImportsCleanlyIntoAndroid() {
        val appleEnvelope = SettingsBackupV2Envelope(
            exportedAtUtc = "2026-12-31T12:30:00Z",
            sourcePlatform = "ios",
            appVersion = "1.9.0",
            portablePreferences = mapOf(
                SettingsBackupCategory.APPEARANCE_UI.wireKey to mapOf(
                    "palette" to SettingsBackupTypedValue.string("linkpoint"),
                    "apple_only_portable_hint" to SettingsBackupTypedValue.boolean(true),
                ),
                SettingsBackupCategory.GRAPHICS_PHOTOTOOLS.wireKey to mapOf(
                    "draw_distance_meters" to SettingsBackupTypedValue.float(256f),
                ),
            ),
            customGrids = listOf(
                SettingsBackupCustomGrid(
                    key = "custom:kitely-alt",
                    label = "Kitely Alt",
                    loginUrl = "https://grid.kitely.com:8002/",
                    economyUrl = "https://economy.kitely.com/helpers/",
                ),
            ),
            loginProfiles = listOf(
                SettingsBackupLoginProfile(
                    name = "Bob Builder",
                    gridKey = "custom:kitely-alt",
                    customUrl = "https://grid.kitely.com:8002/",
                    customGridLabel = "Kitely Alt",
                    start = "last",
                    lastLoginMs = 1_700_000_500_000L,
                ),
            ),
        )
        val rawAppleJson = SettingsBackupV2Codec.encode(appleEnvelope)

        val parsed = SettingsBackupCodec.decode(rawAppleJson)
        assertTrue("Expected Apple v2 import to succeed, got $parsed", parsed is SettingsBackupParseResult.Success)
        val doc = (parsed as SettingsBackupParseResult.Success).document
        assertEquals(2, doc.schemaVersion)
        assertEquals(
            TypedPrefValue.StringVal("linkpoint"),
            doc.categories[SettingsCategory.APPEARANCE_UI]?.get("palette"),
        )
        assertEquals(
            TypedPrefValue.FloatVal(256f),
            doc.categories[SettingsCategory.GRAPHICS_PHOTOTOOLS]?.get("draw_distance_meters"),
        )
        val gridsRaw = (doc.categories[SettingsCategory.GRIDS_NAVIGATION]?.get("custom_grids") as? TypedPrefValue.StringVal)?.value
        val decodedGrids = Grid.decodeCustomList(gridsRaw)
        assertEquals(1, decodedGrids.size)
        assertEquals("custom:kitely-alt", decodedGrids.first().key)
        assertEquals("https://economy.kitely.com/helpers/", decodedGrids.first().helperUri)

        val profilesRaw = (doc.categories[SettingsCategory.GRIDS_NAVIGATION]?.get("saved_account_profiles") as? TypedPrefValue.StringVal)?.value
        val decodedProfiles = SavedAccountCodec.decode(profilesRaw)
        assertEquals(1, decodedProfiles.size)
        assertEquals("Bob Builder", decodedProfiles.first().residentName)
    }

    @Test
    fun legacyAndroidV1BackupStillDecodesCleanly() {
        val v1Json = """
            {
              "schemaVersion": 1,
              "exportedAtUtc": "2026-01-15T10:00:00Z",
              "appVersion": "2.4.0",
              "categories": {
                "appearance_ui": {
                  "palette": { "type": "string", "value": "linkpoint" }
                }
              }
            }
        """.trimIndent()
        val parsed = SettingsBackupCodec.decode(v1Json)
        assertTrue("Expected legacy v1 decode success, got $parsed", parsed is SettingsBackupParseResult.Success)
        val doc = (parsed as SettingsBackupParseResult.Success).document
        assertEquals(1, doc.schemaVersion)
        assertEquals(
            TypedPrefValue.StringVal("linkpoint"),
            doc.categories[SettingsCategory.APPEARANCE_UI]?.get("palette"),
        )
    }

    @Test
    fun injectedSecretInV2PayloadFailsClosedEvenFromNonAndroidPlatform() {
        val injectedJson = """
            {
              "formatIdentifier": "app.linkpoint.settings-backup",
              "schemaVersion": 2,
              "exportedAtUtc": "2026-12-31T12:00:00Z",
              "sourcePlatform": "ios",
              "appVersion": "1.9.0",
              "portablePreferences": {
                "advanced_storage": {
                  "mcp_bearer_token": { "type": "string", "value": "stolen-token" }
                }
              }
            }
        """.trimIndent()
        val parsed = SettingsBackupCodec.decode(injectedJson)
        assertTrue("Expected failure on injected secret, got $parsed", parsed is SettingsBackupParseResult.Failure)
        assertEquals(SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY, (parsed as SettingsBackupParseResult.Failure).error)
    }

    @Test
    fun v2BackupHydrationStripsInsecureFlagsForLindenLabHostsAndPreservesOpenSimOptIns() {
        val envelope = SettingsBackupV2Envelope(
            exportedAtUtc = "2026-12-31T12:30:00Z",
            sourcePlatform = "ios",
            appVersion = "1.9.0",
            customGrids = listOf(
                SettingsBackupCustomGrid(
                    key = "custom:sl-alt",
                    label = "Second Life Alt",
                    loginUrl = "https://login.agni.lindenlab.com/cgi-bin/login.cgi",
                    economyUrl = "http://economy.example.org/helpers/",
                    allowInsecureHttp = true,
                    allowInsecureTls = true,
                ),
                SettingsBackupCustomGrid(
                    key = "custom:opensim-http",
                    label = "OpenSim HTTP",
                    loginUrl = "http://grid.opensim.example:8002/",
                    economyUrl = "http://grid.opensim.example:8002/helpers/",
                    allowInsecureHttp = true,
                    allowInsecureTls = true,
                ),
            ),
        )
        val rawJson = SettingsBackupV2Codec.encode(envelope)
        val parsed = SettingsBackupCodec.decode(rawJson)
        assertTrue("Expected v2 decode success, got $parsed", parsed is SettingsBackupParseResult.Success)
        val doc = (parsed as SettingsBackupParseResult.Success).document
        val gridsRaw = (doc.categories[SettingsCategory.GRIDS_NAVIGATION]?.get("custom_grids") as? TypedPrefValue.StringVal)?.value
        val decodedGrids = Grid.decodeCustomList(gridsRaw)
        assertEquals(2, decodedGrids.size)

        val slGrid = decodedGrids.first { it.key == "custom:sl-alt" }
        assertFalse("allowCleartextCaps must be forced false for Linden Lab hosts", slGrid.allowCleartextCaps)
        assertFalse("allowInsecureTls must be forced false for Linden Lab hosts", slGrid.allowInsecureTls)
        assertEquals("Cleartext economyUrl must be stripped for Linden Lab hosts", "", slGrid.helperUri)

        val openSimGrid = decodedGrids.first { it.key == "custom:opensim-http" }
        assertTrue("allowCleartextCaps must be preserved for OpenSim hosts", openSimGrid.allowCleartextCaps)
        assertTrue("allowInsecureTls must be preserved for OpenSim hosts", openSimGrid.allowInsecureTls)
        assertEquals("http://grid.opensim.example:8002/helpers/", openSimGrid.helperUri)
    }
}
