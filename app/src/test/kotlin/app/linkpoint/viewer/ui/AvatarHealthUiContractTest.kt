package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Contract tests for the dedicated Avatar Health recovery sheet, World Tools entry chip,
 * Outfits & Appearance entry shortcut, and Filament + OpenGL ES skeleton reset wiring.
 */
class AvatarHealthUiContractTest {

    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)

    private fun loadFiles(vararg files: String): String =
        files.joinToString("\n") { KotlinPackageSourceLookup.readAppSource("app/linkpoint/viewer/ui/$it") }

    @Test
    fun avatarHealthToolUsesModalSheetPresentationAndIsReachableFromWorldTools() {
        assertEquals(WorldToolPresentationMode.MODAL_SHEET, ActiveWorldTool.AVATAR_HEALTH.presentationMode)

        val worldScreen = loadFiles("WorldToolsMenuSheet.kt", "WorldOverlaySheetHost.kt")
        assertTrue(
            "World Tools menu must include Avatar Health chip",
            worldScreen.contains("world_avatar_health_chip") &&
                worldScreen.contains("onClick = { onSelectTool(ActiveWorldTool.AVATAR_HEALTH) }"),
        )
        assertTrue(
            "WorldScreen modal sheet must render AvatarHealthSheet",
            worldScreen.contains("ActiveWorldTool.AVATAR_HEALTH -> AvatarHealthSheet("),
        )
        assertTrue(
            "Reset skeleton callback must reset both ViewerHost pose state and active WorldRenderEngine",
            worldScreen.contains("host.avatarPoser.resetAvatarPose()") &&
                worldScreen.contains("renderer.resetAvatarSkeleton(host.session.selfId)"),
        )
    }

    @Test
    fun avatarHealthSheetIncludesAllFiveRecoveryActionsLiveCountsPoliteStatusAndTouchTargets() {
        val sheet = loadPackage("feature-world-tools", "app.linkpoint.viewer.ui", "AvatarHealthSheet")
        val requiredTags = listOf(
            "avatar_health_sheet",
            "avatar_health_diagnostic_strip",
            "avatar_health_active_anims_count",
            "avatar_health_animating_objects_count",
            "avatar_health_captured_controls_count",
            "avatar_health_stop_anims",
            "avatar_health_stop_and_revoke",
            "avatar_health_reset_skeleton",
            "avatar_health_refresh_attachments",
            "avatar_health_force_appearance",
            "avatar_health_status",
            "avatar_health_full_reset",
        )
        for (tag in requiredTags) {
            assertTrue("AvatarHealthSheet must expose testTag($tag)", sheet.contains("\"$tag\""))
        }
        assertTrue("AvatarHealthSheet must announce status via linkpointPoliteStatus", sheet.contains(".linkpointPoliteStatus()"))
        assertTrue("AvatarHealthSheet action rows must meet >= 48dp touch target", sheet.contains("minHeight = 52.dp"))
        assertTrue("Full Avatar Reset CTA must meet >= 48dp touch target", sheet.contains("minHeight = 48.dp"))
    }

    @Test
    fun outfitsScreenExposesAvatarHealthEntryShortcutNextToBomCard() {
        val outfits = loadFiles("OutfitsWornSubView.kt", "OutfitsAppearanceScreen.kt")
        assertTrue(
            "OutfitsAppearanceScreen must include Avatar Health shortcut button",
            outfits.contains("outfits_open_avatar_health_button") &&
                outfits.contains("worldTool = \"AVATAR_HEALTH\""),
        )
    }

    @Test
    fun bothFilamentAndGlesRenderersImplementResetAvatarSkeleton() {
        val filament = loadPackage("world", "app.linkpoint.viewer.world")
        val gles = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue("Filament WorldRenderer must implement resetAvatarSkeleton", filament.contains("override fun resetAvatarSkeleton("))
        assertTrue("GLES GlesWorldRenderer must implement resetAvatarSkeleton", gles.contains("override fun resetAvatarSkeleton("))
    }

    @Test
    fun avatarHealthDetachGuardBlocksOfflineSessionBusyAndActiveFolderSwap() {
        val activeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val idleBusy = InventoryActionLogic.isOutfitMutationBusy(
            isSessionOutfitMutationBusy = false,
            activeOutfitOperationFolderId = null,
        )
        val sessionBusy = InventoryActionLogic.isOutfitMutationBusy(
            isSessionOutfitMutationBusy = true,
            activeOutfitOperationFolderId = null,
        )
        val folderBusy = InventoryActionLogic.isOutfitMutationBusy(
            isSessionOutfitMutationBusy = false,
            activeOutfitOperationFolderId = activeFolderId,
        )

        assertFalse(idleBusy)
        assertTrue(sessionBusy)
        assertTrue(folderBusy)

        assertTrue(InventoryActionLogic.canMutateOutfit(isConnected = true, isOutfitMutationBusy = idleBusy))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = false, isOutfitMutationBusy = idleBusy))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = true, isOutfitMutationBusy = sessionBusy))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = true, isOutfitMutationBusy = folderBusy))
    }
}
