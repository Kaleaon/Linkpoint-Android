package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class VirtualTourStoreAndExporterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleEntry(
        id: UUID = UUID.randomUUID(),
        fileName: String = "pano_360.jpg",
        contentUri: String = "content://media/external/images/media/101",
        regionName: String? = "Ahern",
        parcelName: String? = "Welcome Plaza",
        x: Int? = 128,
        y: Int? = 64,
        z: Int? = 25,
        slurl: String? = "https://maps.secondlife.com/secondlife/Ahern/128/64/25",
    ): SnapshotJournalEntry = SnapshotJournalEntry(
        id = id,
        fileName = fileName,
        contentUri = contentUri,
        format = "JPEG",
        is360Panorama = true,
        capturedAtEpochMs = 1_700_000_000_000L,
        regionName = regionName,
        parcelName = parcelName,
        x = x,
        y = y,
        z = z,
        slurl = slurl,
        hasThumbnail = false,
    )

    @Test
    fun persistsMultiSceneTourWithHotspotsAcrossStoreRecreation() {
        val dir = tempFolder.newFolder("tours")
        val scopeA = "agni_alice_scope"
        val scopeB = "agni_bob_scope"

        val scene1Id = "scene-1"
        val scene2Id = "scene-2"
        val entry1 = sampleEntry(fileName = "courtyard.jpg")
        val entry2 = sampleEntry(fileName = "gallery.jpg", parcelName = "Art Gallery")

        val tour = VirtualTour(
            id = "tour-1",
            title = "  Skyline Plaza Tour  ",
            scenes = listOf(
                VirtualTourScene(
                    id = scene1Id,
                    journalEntryId = entry1.id.toString(),
                    title = "Courtyard",
                    initialYawDeg = 370f,
                    initialPitchDeg = 120f,
                    hotspots = listOf(
                        VirtualTourHotspot(
                            id = "hs-portal",
                            type = VirtualTourHotspotType.PORTAL,
                            yawDeg = -45f,
                            pitchDeg = -10f,
                            label = "Enter Gallery",
                            targetSceneId = scene2Id,
                        ),
                        VirtualTourHotspot(
                            id = "hs-info",
                            type = VirtualTourHotspotType.INFO,
                            yawDeg = 90f,
                            pitchDeg = 5f,
                            label = "Fountain",
                            note = "Built in 2024",
                            targetSceneId = "ignored-for-info",
                        ),
                    ),
                ),
                VirtualTourScene(
                    id = scene2Id,
                    journalEntryId = entry2.id.toString(),
                    title = "Art Gallery",
                ),
            ),
            createdAtEpochMs = 1_700_000_000_000L,
            updatedAtEpochMs = 1_700_000_500_000L,
        )

        val store1 = VirtualTourStore(dir)
        val saved = requireNotNull(store1.upsertTour(scopeA, tour))
        assertEquals("Skyline Plaza Tour", saved.title)
        assertEquals(10f, saved.scenes[0].initialYawDeg, 0.01f)
        assertEquals(85f, saved.scenes[0].initialPitchDeg, 0.01f)
        assertEquals(315f, saved.scenes[0].hotspots[0].yawDeg, 0.01f)
        assertNull(saved.scenes[0].hotspots[1].targetSceneId)

        // Simulate app restart with a fresh VirtualTourStore on the same directory
        val store2 = VirtualTourStore(dir)
        val loadedA = store2.loadTours(scopeA)
        assertEquals(1, loadedA.size)
        assertEquals(saved, loadedA[0])
        assertTrue(store2.loadTours(scopeB).isEmpty())

        assertTrue(store2.deleteTour(scopeA, "tour-1"))
        assertTrue(store2.loadTours(scopeA).isEmpty())
    }

    @Test
    fun resolveScenesFlagsDeletedAndUnresolvableScenesGracefully() {
        val present = sampleEntry(fileName = "ok.jpg", contentUri = "content://ok/1")
        val unreadable = sampleEntry(fileName = "gone_file.jpg", contentUri = "content://gone/2")
        val deletedId = UUID.randomUUID()

        val tour = VirtualTour(
            id = "tour-missing",
            title = "Recovery Test",
            scenes = listOf(
                VirtualTourScene(id = "s1", journalEntryId = present.id.toString(), title = "Present"),
                VirtualTourScene(id = "s2", journalEntryId = unreadable.id.toString(), title = "Unreadable"),
                VirtualTourScene(id = "s3", journalEntryId = deletedId.toString(), title = "Deleted"),
            ),
        )

        val resolved = VirtualTourStore.resolveScenes(
            tour = tour,
            journalEntries = listOf(present, unreadable),
            isUriResolvable = { uri -> uri == "content://ok/1" },
        )
        assertEquals(3, resolved.size)
        assertFalse(resolved[0].isMissing)
        assertNotNull(resolved[0].journalEntry)
        assertTrue(resolved[1].isMissing)
        assertTrue(resolved[2].isMissing)
        assertNull(resolved[2].journalEntry)
    }

    @Test
    fun htmlExporterEscapesScriptsValidatesSlurlsAndRespectsHiddenLocation() {
        val hiddenLocationEntry = sampleEntry(
            fileName = "private_studio.jpg",
            regionName = null,
            parcelName = null,
            x = null,
            y = null,
            z = null,
            slurl = null,
        )
        val publicEntry = sampleEntry(
            fileName = "plaza.jpg",
            regionName = "Ahern",
            parcelName = "Welcome Plaza",
            x = 128,
            y = 64,
            z = 25,
            slurl = "https://maps.secondlife.com/secondlife/Ahern/128/64/25",
        )
        val maliciousScene = VirtualTourScene(
            id = "s-hidden",
            journalEntryId = hiddenLocationEntry.id.toString(),
            title = "Studio </script><script>alert(1)</script>",
            hotspots = listOf(
                VirtualTourHotspot(
                    id = "hs-slurl-hidden",
                    type = VirtualTourHotspotType.SLURL,
                    yawDeg = 20f,
                    pitchDeg = 0f,
                    label = "Secret Teleport",
                ),
                VirtualTourHotspot(
                    id = "hs-info-xss",
                    type = VirtualTourHotspotType.INFO,
                    yawDeg = 40f,
                    pitchDeg = 0f,
                    label = "<img src=x onerror=alert(2)>",
                    note = "</script><svg onload=alert(3)>",
                ),
            ),
        )
        val publicScene = VirtualTourScene(
            id = "s-public",
            journalEntryId = publicEntry.id.toString(),
            title = "Public Plaza",
            hotspots = listOf(
                VirtualTourHotspot(
                    id = "hs-slurl-public",
                    type = VirtualTourHotspotType.SLURL,
                    yawDeg = 10f,
                    pitchDeg = 0f,
                    label = "Teleport Here",
                ),
            ),
        )

        val resolvedHidden = ResolvedVirtualTourScene(
            scene = maliciousScene,
            journalEntry = hiddenLocationEntry,
            isMissing = false,
        )
        val resolvedPublic = ResolvedVirtualTourScene(
            scene = publicScene,
            journalEntry = publicEntry,
            isMissing = false,
        )

        val hiddenPayload = VirtualTourHtmlExporter.buildScenePayload(resolvedHidden, byteArrayOf(1, 2, 3))
        assertFalse(hiddenPayload.hasExportableLocation)
        assertNull(hiddenPayload.regionName)
        assertNull(hiddenPayload.slurl)
        // SLURL hotspot must be stripped when location is hidden
        assertTrue(hiddenPayload.hotspots.none { it.type == VirtualTourHotspotType.SLURL })

        val publicPayload = VirtualTourHtmlExporter.buildScenePayload(resolvedPublic, byteArrayOf(4, 5, 6))
        assertTrue(publicPayload.hasExportableLocation)
        assertEquals("https://maps.secondlife.com/secondlife/Ahern/128/64/25", publicPayload.slurl)
        assertEquals(1, publicPayload.hotspots.size)

        val html = VirtualTourHtmlExporter.generateHtml(
            tourTitle = "Tour </script><script>evil()</script>",
            scenes = listOf(hiddenPayload, publicPayload),
        )

        // Must never contain raw script breakout tags inside JSON or title
        assertFalse(html.contains("<script>evil()</script>"))
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertFalse(html.contains("<svg onload=alert(3)>"))
        // Must not load external scripts/stylesheets/CDNs
        assertFalse(html.contains("https://cdn"))
        assertFalse(html.contains("<script src="))
        assertFalse(html.contains("<link rel=\"stylesheet\""))
        // Public SLURL is preserved, hidden scene SLURL is absent
        assertTrue(html.contains("https://maps.secondlife.com/secondlife/Ahern/128/64/25"))
        assertFalse(html.contains("Secret Teleport"))
        // Embeds base64 data URI for offline playback
        assertTrue(html.contains("data:image/jpeg;base64,"))
    }

    @Test
    fun sanitizeSlurlAllowsOnlyTrustedSecondLifeSchemes() {
        assertEquals(
            "https://maps.secondlife.com/secondlife/Ahern/128/64/25",
            VirtualTourHtmlExporter.sanitizeSlurl("https://maps.secondlife.com/secondlife/Ahern/128/64/25"),
        )
        assertEquals(
            "secondlife://Ahern/128/64/25",
            VirtualTourHtmlExporter.sanitizeSlurl("secondlife://Ahern/128/64/25"),
        )
        assertEquals(
            "hop://grid.example.org:8002/Welcome/128/128/25",
            VirtualTourHtmlExporter.sanitizeSlurl("hop://grid.example.org:8002/Welcome/128/128/25"),
        )
        assertNull(VirtualTourHtmlExporter.sanitizeSlurl("javascript:alert(1)"))
        assertNull(VirtualTourHtmlExporter.sanitizeSlurl("data:text/html,<script>alert(1)</script>"))
        assertNull(VirtualTourHtmlExporter.sanitizeSlurl("https://evil.example.com/phish"))
        assertNull(VirtualTourHtmlExporter.sanitizeSlurl("https://maps.secondlife.com/secondlife/Ahern\"onclick=x"))
    }
}
