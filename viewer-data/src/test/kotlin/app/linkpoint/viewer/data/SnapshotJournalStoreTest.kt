package app.linkpoint.viewer.data

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SnapshotJournalStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testBitmap(width: Int = 64, height: Int = 48): Bitmap = createBitmap(width, height).apply {
        eraseColor(Color.BLUE)
    }

    @Test
    fun recordAndLoadGeoTaggedSnapshotsWithThumbnailsForJpegPngAnd360() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal"))
        val scope = "agni_alice_hash"
        val bmp = testBitmap(640, 360)
        try {
            val jpeg = store.recordSnapshot(
                accountScope = scope,
                saved = SavedMediaStoreSnapshot("snap1.jpg", Uri.parse("content://media/external/images/media/1")),
                format = SnapshotFormat.JPEG,
                is360Panorama = false,
                metadata = SnapshotMetadata(
                    regionName = "Ahern",
                    parcelName = "Welcome Plaza",
                    x = 128,
                    y = 64,
                    z = 25,
                    gridX = 1000,
                    gridY = 1000,
                    includeLocation = true,
                    capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
                ),
                thumbnailBitmap = bmp,
            )
            val png = store.recordSnapshot(
                accountScope = scope,
                saved = SavedMediaStoreSnapshot("snap2.png", Uri.parse("content://media/external/images/media/2")),
                format = SnapshotFormat.PNG,
                is360Panorama = false,
                metadata = SnapshotMetadata(
                    regionName = "Morris",
                    x = 200,
                    y = 150,
                    z = 30,
                    gridX = 1001,
                    gridY = 1000,
                    includeLocation = true,
                    capturedAt = Instant.ofEpochMilli(1_700_000_100_000L),
                ),
                thumbnailBitmap = bmp,
            )
            val pano = store.recordSnapshot(
                accountScope = scope,
                saved = SavedMediaStoreSnapshot("snap360.jpg", Uri.parse("content://media/external/images/media/3")),
                format = SnapshotFormat.JPEG,
                is360Panorama = true,
                metadata = SnapshotMetadata(
                    regionName = "Ahern",
                    x = 130,
                    y = 70,
                    z = 26,
                    gridX = 1000,
                    gridY = 1000,
                    includeLocation = true,
                    capturedAt = Instant.ofEpochMilli(1_700_000_200_000L),
                ),
                thumbnailBitmap = bmp,
            )

            assertTrue(jpeg.hasThumbnail)
            assertTrue(png.hasThumbnail)
            assertTrue(pano.hasThumbnail)
            assertTrue(pano.is360Panorama)

            val loaded = store.loadEntries(scope)
            assertEquals(3, loaded.size)
            // Newest-first order
            assertEquals(pano.id, loaded[0].id)
            assertEquals(png.id, loaded[1].id)
            assertEquals(jpeg.id, loaded[2].id)
            assertEquals("Ahern", loaded[2].regionName)
            assertEquals("Welcome Plaza", loaded[2].parcelName)
            assertEquals(1000, loaded[2].gridX)
            assertEquals(1000, loaded[2].gridY)
            assertEquals("https://maps.secondlife.com/secondlife/Ahern/128/64/25", loaded[2].slurl)
            assertEquals(3, store.loadGeoTaggedEntries(scope).size)
            assertTrue(store.thumbnailFile(scope, jpeg.id).isFile)
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun includeLocationFalseRedactsAllLocationFieldsAndProducesNoGeoTaggedEntry() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_private"))
        val scope = "agni_private_hash"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("private.jpg", Uri.parse("content://media/external/images/media/99")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Secret Island",
                parcelName = "Private Home",
                x = 42,
                y = 84,
                z = 500,
                gridX = 1234,
                gridY = 5678,
                includeLocation = false,
                capturedAt = Instant.ofEpochMilli(1_700_000_300_000L),
            ),
            thumbnailWebpBytes = byteArrayOf(1, 2, 3, 4),
        )

        assertNull(entry.regionName)
        assertNull(entry.parcelName)
        assertNull(entry.x)
        assertNull(entry.y)
        assertNull(entry.z)
        assertNull(entry.gridX)
        assertNull(entry.gridY)
        assertNull(entry.slurl)
        assertFalse(entry.isGeoTagged)

        val reloaded = store.loadEntries(scope).single()
        assertNull(reloaded.regionName)
        assertNull(reloaded.parcelName)
        assertNull(reloaded.x)
        assertNull(reloaded.y)
        assertNull(reloaded.z)
        assertNull(reloaded.gridX)
        assertNull(reloaded.gridY)
        assertNull(reloaded.slurl)
        assertTrue(store.loadGeoTaggedEntries(scope).isEmpty())
    }

    @Test
    fun perAccountIsolationAndClearAccountAndClearGridCleanup() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_isolation"))
        val aliceAgni = "agni_aaaa1111"
        val bobAgni = "agni_bbbb2222"
        val aliceOsgrid = "osgrid_cccc3333"

        val meta = SnapshotMetadata(
            regionName = "Sandboxes",
            x = 128,
            y = 128,
            z = 25,
            gridX = 1000,
            gridY = 1000,
            includeLocation = true,
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            aliceAgni,
            SavedMediaStoreSnapshot("a1.jpg", Uri.parse("content://media/1")),
            SnapshotFormat.JPEG,
            false,
            meta,
            byteArrayOf(1, 2, 3),
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            bobAgni,
            SavedMediaStoreSnapshot("b1.jpg", Uri.parse("content://media/2")),
            SnapshotFormat.JPEG,
            false,
            meta,
            byteArrayOf(4, 5, 6),
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            aliceOsgrid,
            SavedMediaStoreSnapshot("o1.jpg", Uri.parse("content://media/3")),
            SnapshotFormat.JPEG,
            false,
            meta,
            byteArrayOf(7, 8, 9),
        )

        assertEquals(1, store.loadEntries(aliceAgni).size)
        assertEquals(1, store.loadEntries(bobAgni).size)
        assertEquals(1, store.loadEntries(aliceOsgrid).size)

        // clearAccount only removes aliceAgni
        assertTrue(store.clearAccount(aliceAgni))
        assertTrue(store.loadEntries(aliceAgni).isEmpty())
        assertEquals(1, store.loadEntries(bobAgni).size)
        assertEquals(1, store.loadEntries(aliceOsgrid).size)

        // clearGrid("agni") removes remaining agni accounts but preserves osgrid
        assertEquals(1, store.clearGrid("agni"))
        assertTrue(store.loadEntries(bobAgni).isEmpty())
        assertEquals(1, store.loadEntries(aliceOsgrid).size)
    }

    @Test
    fun enforcesMaxEntriesAndByteBudgetAndLoads200EntriesQuickly() {
        val store = SnapshotJournalStore(
            rootDir = tempFolder.newFolder("journal_perf"),
            maxTotalBytes = 1024L * 1024L,
            maxEntriesPerAccount = 200,
        )
        val scope = "agni_perf_test"
        val entries = (1..200).map { idx ->
            SnapshotJournalEntry(
                id = UUID.randomUUID(),
                contentUri = "content://media/external/images/media/$idx",
                fileName = "Linkpoint_$idx.jpg",
                format = SnapshotFormat.JPEG.name,
                is360Panorama = idx % 10 == 0,
                capturedAtEpochMs = 1_700_000_000_000L + idx * 1000L,
                regionName = "Region_${idx % 20}",
                parcelName = "Parcel $idx",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000 + (idx % 20),
                gridY = 1000,
                slurl = "https://maps.secondlife.com/secondlife/Region_${idx % 20}/128/128/25",
            )
        }
        val accDir = store.accountDirectory(scope)
        val _ = accDir.mkdirs()
        store.indexFile(scope).writeText(SnapshotJournalCodec.encode(entries))

        val loaded = store.loadEntries(scope)
        assertEquals(200, loaded.size)
        assertNotNull(loaded.first().slurl)

        // Recording 201st entry evicts oldest to stay within maxEntriesPerAccount = 200
        val _ = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("newest.jpg", Uri.parse("content://media/201")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "NewestRegion",
                gridX = 1050,
                gridY = 1050,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_800_000_000_000L),
            ),
            thumbnailWebpBytes = byteArrayOf(1, 2, 3),
        )
        val afterEviction = store.loadEntries(scope)
        assertEquals(200, afterEviction.size)
        assertEquals("newest.jpg", afterEviction.first().fileName)
    }

    @Test
    fun missingExternalMediaStoreUriDoesNotCrash() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(SnapshotJournalStore.isContentUriResolvable(app, "content://media/external/images/media/999999999"))
        assertFalse(SnapshotJournalStore.isContentUriResolvable(app, ""))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loadThumbnailBitmapBoundsOversizedOnDiskWebpToMaxThumbEdge() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_oversized"))
        val scope = "agni_oversized_journal"
        val entryId = UUID.randomUUID()
        val oversized = testBitmap(width = 1024, height = 1024)
        val webpBytes = try {
            SnapshotJournalStore.encodeWebp(oversized, quality = 85)
        } finally {
            oversized.recycle()
        }
        assertTrue(webpBytes.isNotEmpty())

        val targetFile = store.thumbnailFile(scope, entryId)
        val _ = targetFile.parentFile?.mkdirs()
        targetFile.writeBytes(webpBytes)

        val decoded = store.loadThumbnailBitmap(scope, entryId)
        assertNotNull(decoded)
        try {
            val bmp = decoded!!
            assertFalse(bmp.isRecycled)
            assertTrue(
                "Decoded width ${bmp.width} must fit within ${SnapshotJournalStore.MAX_THUMB_EDGE_PX}",
                bmp.width <= SnapshotJournalStore.MAX_THUMB_EDGE_PX,
            )
            assertTrue(
                "Decoded height ${bmp.height} must fit within ${SnapshotJournalStore.MAX_THUMB_EDGE_PX}",
                bmp.height <= SnapshotJournalStore.MAX_THUMB_EDGE_PX,
            )
            assertEquals(256, bmp.width)
            assertEquals(256, bmp.height)
        } finally {
            decoded?.recycle()
        }
    }

    @Test
    fun updateLimitsImmediatelyTrimsExcessEntriesAndOldestThumbnails() {
        val store = SnapshotJournalStore(
            rootDir = tempFolder.newFolder("journal_update_limits"),
            maxTotalBytes = 1024L * 1024L,
            maxEntriesPerAccount = 10,
        )
        val scope = "agni_${"a".repeat(64)}"
        val recorded = (1..5).map { idx ->
            val entry = store.recordSnapshotWithThumbnailBytes(
                accountScope = scope,
                saved = SavedMediaStoreSnapshot("snap_$idx.jpg", Uri.parse("content://media/$idx")),
                format = SnapshotFormat.JPEG,
                is360Panorama = false,
                metadata = SnapshotMetadata(
                    regionName = "Ahern",
                    includeLocation = true,
                    capturedAt = Instant.ofEpochMilli(1_700_000_000_000L + idx * 1_000L),
                ),
                thumbnailWebpBytes = ByteArray(1_000) { idx.toByte() },
            )
            val _ = store.thumbnailFile(scope, entry.id).setLastModified(1_700_000_000_000L + idx * 1_000L)
            entry
        }
        assertEquals(5, store.loadEntries(scope).size)
        assertEquals(5, store.loadEntries(scope).count { it.hasThumbnail })

        val revisionBefore = store.revision.value
        // Tighten to max 3 entries per account and max 1,500 bytes of thumbnails total (fits only 1 newest thumbnail).
        store.updateLimits(maxTotalBytes = 1_500L, maxEntriesPerAccount = 3)

        assertEquals(1_500L, store.maxTotalBytes)
        assertEquals(3, store.maxEntriesPerAccount)
        assertTrue(store.revision.value > revisionBefore)

        val afterEntries = store.loadEntries(scope)
        assertEquals(3, afterEntries.size)
        assertEquals(listOf(recorded[4].id, recorded[3].id, recorded[2].id), afterEntries.map { it.id })
        // Only the newest thumbnail remains on disk after byte-budget trim.
        assertTrue(afterEntries[0].hasThumbnail)
        assertFalse(afterEntries[1].hasThumbnail)
        assertFalse(afterEntries[2].hasThumbnail)
        assertFalse(store.thumbnailFile(scope, recorded[0].id).exists())
        assertFalse(store.thumbnailFile(scope, recorded[1].id).exists())
    }

    @Test
    fun clearThumbnailsForGridAndAllThumbnailsPreserveJournalIndexAndBumpRevision() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_thumbs_only"))
        val aliceAgni = "agni_${"a".repeat(64)}"
        val bobAgni = "agni_${"b".repeat(64)}"
        val aliceOsgrid = "osgrid_${"c".repeat(64)}"
        val meta = SnapshotMetadata(
            regionName = "Ahern",
            parcelName = "Plaza",
            x = 128,
            y = 128,
            z = 25,
            gridX = 1000,
            gridY = 1000,
            includeLocation = true,
            capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
        )
        val aEntry = store.recordSnapshotWithThumbnailBytes(
            aliceAgni,
            SavedMediaStoreSnapshot("a.jpg", Uri.parse("content://media/1")),
            SnapshotFormat.JPEG,
            false,
            meta,
            ByteArray(256) { 1 },
        )
        val bEntry = store.recordSnapshotWithThumbnailBytes(
            bobAgni,
            SavedMediaStoreSnapshot("b.jpg", Uri.parse("content://media/2")),
            SnapshotFormat.JPEG,
            false,
            meta,
            ByteArray(384) { 2 },
        )
        val oEntry = store.recordSnapshotWithThumbnailBytes(
            aliceOsgrid,
            SavedMediaStoreSnapshot("o.jpg", Uri.parse("content://media/3")),
            SnapshotFormat.JPEG,
            false,
            meta,
            ByteArray(512) { 3 },
        )

        // Blank gridScope must be a no-op.
        val revBeforeBlank = store.revision.value
        assertEquals(0, store.clearThumbnailsForGrid(""))
        assertEquals(0, store.clearThumbnailsForGrid("   "))
        assertEquals(revBeforeBlank, store.revision.value)
        assertTrue(store.thumbnailFile(aliceAgni, aEntry.id).isFile)

        // Clearing agni thumbnails deletes only agni .webp files and keeps all journal.tsv indices.
        val revBeforeAgni = store.revision.value
        assertEquals(2, store.clearThumbnailsForGrid("agni"))
        assertTrue(store.revision.value > revBeforeAgni)
        assertFalse(store.thumbnailFile(aliceAgni, aEntry.id).exists())
        assertFalse(store.thumbnailFile(bobAgni, bEntry.id).exists())
        assertTrue(store.thumbnailFile(aliceOsgrid, oEntry.id).isFile)
        assertEquals(1, store.loadEntries(aliceAgni).size)
        assertEquals(1, store.loadGeoTaggedEntries(aliceAgni).size)
        assertEquals(1, store.loadEntries(bobAgni).size)
        assertEquals(1, store.loadGeoTaggedEntries(bobAgni).size)
        assertEquals(1, store.loadEntries(aliceOsgrid).size)

        // Clearing all thumbnails deletes osgrid thumbnail too while preserving all journal.tsv indices.
        val revBeforeAll = store.revision.value
        assertEquals(1, store.clearAllThumbnails())
        assertTrue(store.revision.value > revBeforeAll)
        assertFalse(store.thumbnailFile(aliceOsgrid, oEntry.id).exists())
        assertEquals(1, store.loadEntries(aliceOsgrid).size)
        assertEquals(1, store.loadGeoTaggedEntries(aliceOsgrid).size)
        assertEquals(0, store.clearAllThumbnails())
    }

    @Test
    fun perGridThumbnailAndIndexBytesSplitTotalAccurately() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_byte_split"))
        val agniA = "agni_${"1".repeat(64)}"
        val agniB = "agni_${"2".repeat(64)}"
        val osgridA = "osgrid_${"3".repeat(64)}"
        val meta = SnapshotMetadata(
            regionName = "Sandboxes",
            x = 64,
            y = 64,
            z = 24,
            gridX = 1000,
            gridY = 1000,
            includeLocation = true,
            capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            agniA,
            SavedMediaStoreSnapshot("a1.jpg", Uri.parse("content://media/10")),
            SnapshotFormat.JPEG,
            false,
            meta,
            ByteArray(120) { 7 },
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            agniB,
            SavedMediaStoreSnapshot("b1.jpg", Uri.parse("content://media/11")),
            SnapshotFormat.JPEG,
            false,
            meta,
            ByteArray(240) { 8 },
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            osgridA,
            SavedMediaStoreSnapshot("o1.jpg", Uri.parse("content://media/12")),
            SnapshotFormat.JPEG,
            false,
            meta,
            ByteArray(360) { 9 },
        )

        val thumbs = store.perGridThumbnailBytesOnDisk()
        val indices = store.perGridIndexBytesOnDisk()
        val combined = store.perGridBytesOnDisk()

        assertEquals(360L, thumbs["agni"])
        assertEquals(360L, thumbs["osgrid"])
        assertTrue((indices["agni"] ?: 0L) > 0L)
        assertTrue((indices["osgrid"] ?: 0L) > 0L)
        assertEquals(combined["agni"], (thumbs["agni"] ?: 0L) + (indices["agni"] ?: 0L))
        assertEquals(combined["osgrid"], (thumbs["osgrid"] ?: 0L) + (indices["osgrid"] ?: 0L))

        val _ = store.clearThumbnailsForGrid("agni")
        assertFalse(store.perGridThumbnailBytesOnDisk().containsKey("agni"))
        assertEquals(360L, store.perGridThumbnailBytesOnDisk()["osgrid"])
        assertEquals(indices["agni"], store.perGridIndexBytesOnDisk()["agni"])
    }

    @Test
    fun clearGridIgnoresBlankScopesAndPreservesDefaultGrid() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_blank_grid"))
        val defaultDirect = "default"
        val defaultAccount = "default_${"a".repeat(64)}"
        val agniAccount = "agni_${"b".repeat(64)}"
        val meta = SnapshotMetadata(
            regionName = "Ahern",
            includeLocation = true,
            capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            defaultDirect,
            SavedMediaStoreSnapshot("d0.jpg", Uri.parse("content://media/20")),
            SnapshotFormat.JPEG,
            false,
            meta,
            byteArrayOf(1, 2, 3),
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            defaultAccount,
            SavedMediaStoreSnapshot("d1.jpg", Uri.parse("content://media/21")),
            SnapshotFormat.JPEG,
            false,
            meta,
            byteArrayOf(4, 5, 6),
        )
        val _ = store.recordSnapshotWithThumbnailBytes(
            agniAccount,
            SavedMediaStoreSnapshot("a1.jpg", Uri.parse("content://media/22")),
            SnapshotFormat.JPEG,
            false,
            meta,
            byteArrayOf(7, 8, 9),
        )

        val revisionBeforeBlank = store.revision.value
        assertEquals(0, store.clearGrid(""))
        assertEquals(0, store.clearGrid("   "))
        assertEquals(revisionBeforeBlank, store.revision.value)
        assertEquals(1, store.loadEntries(defaultDirect).size)
        assertEquals(1, store.loadEntries(defaultAccount).size)
        assertEquals(1, store.loadEntries(agniAccount).size)

        assertEquals(2, store.clearGrid("default"))
        assertTrue(store.revision.value > revisionBeforeBlank)
        assertTrue(store.loadEntries(defaultDirect).isEmpty())
        assertTrue(store.loadEntries(defaultAccount).isEmpty())
        assertEquals(1, store.loadEntries(agniAccount).size)
    }

    @Test
    fun outfitCreditsPersistAcrossReloadAndEscapeSpecialDelimiters() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_outfit_credits"))
        val scope = "agni_fashion_hash"
        val creatorId = UUID.fromString("11111111-2222-3333-4444-555555555555").toString()
        val credits = listOf(
            SnapshotOutfitCredit(
                itemName = """Silk|Gown;Rose~Edition\v2""",
                slot = "Jacket|Outer",
                creatorName = """Atelier;Luna~Studio\SL""",
                creatorId = creatorId,
                isHud = false,
                included = true,
            ),
            SnapshotOutfitCredit(
                itemName = "Hidden Scarf",
                slot = "Neck",
                creatorName = "Unchecked Maker",
                isHud = false,
                included = false,
            ),
            SnapshotOutfitCredit(
                itemName = "Secret AO HUD",
                slot = "HUD · Center",
                creatorName = "HUD Maker",
                isHud = true,
                included = false,
            ),
        )
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("fashion.jpg", Uri.parse("content://media/external/images/media/701")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                includeOutfitCredits = true,
                outfitCredits = credits,
                capturedAt = Instant.ofEpochMilli(1_700_005_000_000L),
            ),
            thumbnailWebpBytes = byteArrayOf(1, 2, 3),
        )

        assertTrue(entry.hasOutfitCredits)
        assertEquals(1, entry.outfitCredits.size)

        val reloaded = store.loadEntries(scope).single()
        assertTrue(reloaded.hasOutfitCredits)
        assertEquals(1, reloaded.outfitCredits.size)
        val savedCredit = reloaded.outfitCredits.single()
        assertEquals("""Silk|Gown;Rose~Edition\v2""", savedCredit.itemName)
        assertEquals("Jacket|Outer", savedCredit.slot)
        assertEquals("""Atelier;Luna~Studio\SL""", savedCredit.creatorName)
        assertEquals(creatorId, savedCredit.creatorId)
        assertTrue(savedCredit.included)
    }

    @Test
    fun includeOutfitCreditsFalseRedactsOutfitCreditsInJournal() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_outfit_redacted"))
        val scope = "agni_outfit_private"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("private_outfit.jpg", Uri.parse("content://media/external/images/media/702")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                includeLocation = true,
                includeOutfitCredits = false,
                outfitCredits = listOf(
                    SnapshotOutfitCredit(
                        itemName = "Private Jacket",
                        slot = "Jacket",
                        creatorName = "Luna Studio",
                        included = true,
                    ),
                ),
            ),
            thumbnailWebpBytes = byteArrayOf(1, 2, 3),
        )

        assertFalse(entry.hasOutfitCredits)
        assertTrue(entry.outfitCredits.isEmpty())
        val reloaded = store.loadEntries(scope).single()
        assertTrue(reloaded.outfitCredits.isEmpty())
    }

    @Test
    fun decodeV1JournalAlongsideV2EntriesPreservesBackwardCompatibility() {
        val store = SnapshotJournalStore(tempFolder.newFolder("journal_v1_migration"))
        val scope = "agni_legacy_v1"
        val legacyId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val legacyV1 = buildString {
            appendLine("v1")
            appendLine(
                "$legacyId|content://media/external/images/media/10|legacy.jpg|JPEG|0|1700000000000|Ahern|Plaza|128|64|25|1000|1000|https://maps.secondlife.com/secondlife/Ahern/128/64/25",
            )
        }
        val accDir = store.accountDirectory(scope)
        val _ = accDir.mkdirs()
        store.indexFile(scope).writeText(legacyV1)

        val beforeNewSave = store.loadEntries(scope)
        assertEquals(1, beforeNewSave.size)
        assertEquals(legacyId, beforeNewSave.single().id)
        assertEquals("Ahern", beforeNewSave.single().regionName)
        assertTrue(beforeNewSave.single().outfitCredits.isEmpty())

        val newEntry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("modern.jpg", Uri.parse("content://media/external/images/media/11")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Morris",
                x = 100,
                y = 100,
                z = 30,
                gridX = 1001,
                gridY = 1000,
                includeLocation = true,
                includeOutfitCredits = true,
                outfitCredits = listOf(
                    SnapshotOutfitCredit(
                        itemName = "Starlight Hair",
                        slot = "Skull",
                        creatorName = "Nova Hair",
                        included = true,
                    ),
                ),
                capturedAt = Instant.ofEpochMilli(1_700_009_000_000L),
            ),
            thumbnailWebpBytes = byteArrayOf(4, 5, 6),
        )

        val reloaded = store.loadEntries(scope)
        assertEquals(2, reloaded.size)
        assertEquals(newEntry.id, reloaded[0].id)
        assertEquals(1, reloaded[0].outfitCredits.size)
        assertEquals("Starlight Hair", reloaded[0].outfitCredits.single().itemName)
        assertEquals(legacyId, reloaded[1].id)
        assertEquals("Ahern", reloaded[1].regionName)
        assertTrue(reloaded[1].outfitCredits.isEmpty())
    }
}
