package app.linkpoint.viewer.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException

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

    @Test
    fun shapeSyncActionGuardsDisconnectedCatchesExceptionsAndRethrowsCancellation() = runBlocking {
        assertEquals(
            "Disconnected",
            executeShapeSyncAction(isConnected = false, disconnectedError = "Disconnected") {
                error("Should not execute when disconnected")
            },
        )
        assertNull(
            executeShapeSyncAction(isConnected = true) { true },
        )
        assertEquals(
            "Upload timed out",
            executeShapeSyncAction(isConnected = true) {
                throw IOException("Upload timed out")
            },
        )
        try {
            executeShapeSyncAction(isConnected = true) {
                throw CancellationException("cancelled")
            }
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected structured-concurrency behavior.
        }
    }

    @Test
    fun rebakeActionGuardsDisconnectedAndCatchesExceptions() {
        assertEquals(
            "Offline",
            executeRebakeAction(isConnected = false, disconnectedError = "Offline") {
                error("Should not run when offline")
            },
        )
        assertNull(executeRebakeAction(isConnected = true) { /* ok */ })
        assertEquals(
            "Sim unavailable",
            executeRebakeAction(isConnected = true) {
                throw IllegalStateException("Sim unavailable")
            },
        )
    }

    @Test
    fun bodyShapeAndBomCardEnforceLiveStatusAndInteractiveWearableChips() {
        val screenSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        val dialogSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitBomDialogs.kt")

        assertTrue(
            "BodyShapeSlidersTab must observe appearanceSyncState",
            screenSrc.contains("host.session.appearanceSyncState.collectAsState()"),
        )
        assertTrue(
            "BodyShapeSlidersTab must route shape sync through executeShapeSyncAction",
            screenSrc.contains("executeShapeSyncAction("),
        )
        assertTrue(
            "BodyShapeSlidersTab must offer Save as New Shape",
            screenSrc.contains("shape_save_as_new"),
        )
        assertTrue(
            "BomWearablesStatusCard must observe appearanceSyncState",
            dialogSrc.contains("host.session.appearanceSyncState.collectAsState()"),
        )
        assertTrue(
            "BomWearablesStatusCard must provide a Retry button on bake failure",
            dialogSrc.contains("outfits_rebake_retry_button"),
        )
        assertTrue(
            "BomWearablesStatusCard must open a wearable quick action ModalBottomSheet",
            dialogSrc.contains("ModalBottomSheet(") && dialogSrc.contains("wearable_quick_action_sheet"),
        )
        assertTrue(
            "BomWearablesStatusCard must not leave worn wearable chips with an empty onClick handler",
            !dialogSrc.contains("onClick = {}"),
        )
    }
}
