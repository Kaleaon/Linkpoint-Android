package app.linkpoint.viewer.ui

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Behavioral and source-contract tests ensuring inventory service IOExceptions (such as Issue #88's
 * `IOException("Inventory service returned an item without an ID.")`) are caught at the UI
 * coroutine boundary and surfaced as user-facing status messages instead of crashing the main thread.
 */
class OutfitsAppearanceErrorHandlingTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun wearOutfitActionCatchesInventoryIoExceptionWithoutCrashing() = runBlocking {
        val status = executeOutfitWearAction(folderName = "Formal", replace = true) {
            throw IOException("Inventory service returned an item without an ID.")
        }
        assertEquals("Inventory service returned an item without an ID.", status)
    }

    @Test
    fun addOutfitActionCatchesBlankExceptionWithFallbackMessage() = runBlocking {
        val status = executeOutfitWearAction(folderName = "Jacket", replace = false) {
            throw IOException("")
        }
        assertEquals("Could not add Jacket", status)
    }

    @Test
    fun wearOutfitActionReportsSuccessAndRlvaBlock() = runBlocking {
        assertEquals(
            "Wearing Casual",
            executeOutfitWearAction(folderName = "Casual", replace = true) { true },
        )
        assertEquals(
            "Added Hat",
            executeOutfitWearAction(folderName = "Hat", replace = false) { true },
        )
        assertEquals(
            "Blocked by RLVa",
            executeOutfitWearAction(folderName = "Casual", replace = true) { false },
        )
    }

    @Test
    fun wearOutfitActionRethrowsCancellationException() = runBlocking {
        try {
            executeOutfitWearAction(folderName = "Casual", replace = true) {
                throw CancellationException("scope cancelled")
            }
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected structured-concurrency behavior.
        }
    }

    @Test
    fun folderFetchActionCatchesIoExceptionAndRethrowsCancellation() = runBlocking {
        assertNull(executeInventoryFolderFetch { /* success */ })
        assertEquals(
            "Inventory service answered HTTP 503",
            executeInventoryFolderFetch {
                throw IOException("Inventory service answered HTTP 503")
            },
        )
        assertEquals(
            "Could not load My Outfits folder.",
            executeInventoryFolderFetch("Could not load My Outfits folder.") {
                throw IllegalStateException("   ")
            },
        )
        try {
            executeInventoryFolderFetch {
                throw CancellationException("cancelled")
            }
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected.
        }
    }

    @Test
    fun outfitsScreenRoutesWearOutfitThroughSafeErrorBoundary() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        assertTrue(
            "Wear button must route wearOutfitFolder through executeOutfitWearAction",
            src.contains("executeOutfitWearAction(folder.name, replace = true)"),
        )
        assertTrue(
            "Add button must route wearOutfitFolder through executeOutfitWearAction",
            src.contains("executeOutfitWearAction(folder.name, replace = false)"),
        )
        assertTrue(
            "OutfitsAppearanceScreen must rethrow CancellationException in error handlers",
            src.contains("catch (e: CancellationException)"),
        )
    }
}
