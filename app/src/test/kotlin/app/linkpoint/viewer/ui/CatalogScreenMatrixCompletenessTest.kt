package app.linkpoint.viewer.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CI completeness gate validating that [CatalogScreenRegistry] covers every canonical screen
 * synced from `linkpoint-design/docs/screen-catalog.json` (`canonical-screen-catalog.json`).
 *
 * Fails immediately if a new canonical screen is added to `canonical-screen-catalog.json` without
 * registering its composable, setup, and root test tag in [CatalogScreenRegistry].
 */
class CatalogScreenMatrixCompletenessTest {

    @Serializable
    private data class CanonicalScreenCatalogFixture(
        val schemaVersion: Int,
        val source: String,
        val canonicalScreenCount: Int,
        val screens: List<CanonicalScreenFixtureEntry>,
    )

    @Serializable
    private data class CanonicalScreenFixtureEntry(
        val id: String,
        val name: String,
        val tier: String,
    )

    private val json = Json { ignoreUnknownKeys = false }

    private fun loadCanonicalCatalog(): CanonicalScreenCatalogFixture {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("canonical-screen-catalog.json"),
        ) {
            "Missing test resource canonical-screen-catalog.json"
        }
        val raw = stream.bufferedReader().use { it.readText() }
        return json.decodeFromString(CanonicalScreenCatalogFixture.serializer(), raw)
    }

    @Test
    fun matrixRegistryMatchesAll23CanonicalCatalogScreens() {
        val catalog = loadCanonicalCatalog()
        assertEquals(
            "Expected canonical-screen-catalog.json to declare 23 canonical screens",
            23,
            catalog.canonicalScreenCount,
        )
        assertEquals(
            "Expected screens array size to match canonicalScreenCount",
            catalog.canonicalScreenCount,
            catalog.screens.size,
        )

        val catalogIds = catalog.screens.map { it.id }
        assertEquals(
            "Duplicate screen IDs found in canonical-screen-catalog.json",
            catalogIds.size,
            catalogIds.toSet().size,
        )

        val registeredIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        assertEquals(
            "Duplicate screen IDs found in CatalogScreenRegistry.ENTRIES",
            registeredIds.size,
            registeredIds.toSet().size,
        )

        val missingIds = catalogIds.toSet() - registeredIds.toSet()
        val unmappedExtraIds = registeredIds.toSet() - catalogIds.toSet()
        assertTrue(
            "Missing canonical screen IDs in CatalogScreenRegistry: $missingIds",
            missingIds.isEmpty(),
        )
        assertTrue(
            "Unmapped extra screen IDs in CatalogScreenRegistry not in canonical-screen-catalog.json: $unmappedExtraIds",
            unmappedExtraIds.isEmpty(),
        )

        for (catalogScreen in catalog.screens) {
            val entry = CatalogScreenRegistry.BY_ID[catalogScreen.id]
            assertNotNull("Missing registry entry for '${catalogScreen.id}'", entry)
            assertEquals(
                "Display name mismatch for '${catalogScreen.id}'",
                catalogScreen.name,
                entry!!.displayName,
            )
            assertEquals(
                "Tier mismatch for '${catalogScreen.id}'",
                catalogScreen.tier,
                entry.tier,
            )
            assertFalse(
                "Registry entry '${entry.id}' must declare a non-blank composableName",
                entry.composableName.isBlank(),
            )
            assertFalse(
                "Registry entry '${entry.id}' must declare a non-blank primaryRootTag",
                entry.primaryRootTag.isBlank(),
            )
        }
    }

    @Test
    fun registryExplicitlyDocumentsObjectsWorldAndDiagnosticsMappings() {
        val objectsEntry = requireNotNull(CatalogScreenRegistry.BY_ID["objects"])
        assertEquals("RadarScreen", objectsEntry.composableName)
        assertTrue(
            "Objects entry must document consolidation into RadarScreen and AreaSearchPanel",
            objectsEntry.consolidationNote?.contains("AreaSearchPanel") == true,
        )

        val worldEntry = requireNotNull(CatalogScreenRegistry.BY_ID["world"])
        assertEquals("WorldScreenHudTestHost", worldEntry.composableName)
        assertEquals("world_screen_hud_root", worldEntry.primaryRootTag)

        val diagnosticsEntry = requireNotNull(CatalogScreenRegistry.BY_ID["diagnostics"])
        assertEquals("DiagnosticsScreen", diagnosticsEntry.composableName)
        assertEquals("diagnostics_bug_list", diagnosticsEntry.primaryRootTag)
    }
}
