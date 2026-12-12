package app.linkpoint.viewer.ui

import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.ScreenSubViewRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class SystemDialogAndCsubTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun alertRecord(
        id: String = "alert:1",
        title: String = "Simulator Alert",
        body: String,
        status: NotificationStatus = NotificationStatus.UNREAD,
        kind: NotificationKind = NotificationKind.SIMULATOR_ALERT,
    ) = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = kind,
        title = title,
        subtitle = "Estate",
        body = body,
        timestampMs = 1_000L,
        status = status,
        modal = true,
    )

    @Test
    fun `region restart detector identifies restart and shutdown simulator alerts only`() {
        assertTrue(
            RegionRestartAlertDetector.isRegionRestartAlert(
                alertRecord(body = "Da Boom will restart in 2 minutes for maintenance."),
            ),
        )
        assertTrue(
            RegionRestartAlertDetector.isRegionRestartAlert(
                alertRecord(body = "This region is restarting in 5 minutes."),
            ),
        )
        assertTrue(
            RegionRestartAlertDetector.isRegionRestartAlert(
                alertRecord(body = "Simulator is shutting down for rolling restart."),
            ),
        )
        assertFalse(
            RegionRestartAlertDetector.isRegionRestartAlert(
                alertRecord(body = "Welcome to Da Boom! Enjoy your stay."),
            ),
        )
        assertFalse(
            RegionRestartAlertDetector.isRegionRestartAlert(
                alertRecord(
                    body = "Region restart in 2 minutes",
                    kind = NotificationKind.SCRIPT_DIALOG,
                ),
            ),
        )
    }

    @Test
    fun `queue prioritizes caution permissions, region restart, teleport lures, payments, offers, and dialogs deterministically`() {
        val cautionPerm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "Vendor",
            objectOwner = "Owner",
            questions = ScriptPermissionPrompt.PERM_DEBIT,
        )
        val normalPerm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "Dance Ball",
            objectOwner = "Owner",
            questions = ScriptPermissionPrompt.PERM_TRIGGER_ANIMATION,
        )
        val restartAlert = alertRecord(
            id = "alert:restart",
            body = "Da Boom will restart in 2 minutes for maintenance.",
        )
        val generalAlert = alertRecord(
            id = "alert:info",
            body = "Parcel music stream updated.",
        )
        val readRestartAlert = alertRecord(
            id = "alert:old",
            body = "Region restart in 1 minute.",
            status = NotificationStatus.DISMISSED,
        )
        val lure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Alex",
            text = "Join me at Da Boom",
        )
        val invOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Shop",
            text = "Gift Box",
            fromId = UUID.randomUUID(),
            assetType = 6,
        )
        val payment = PaymentTarget.Resident(UUID.randomUUID(), "Merchant")
        val dialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "HUD",
            ownerName = "Owner",
            message = "Choose option",
            channel = -42,
            imageId = UUID(0, 0),
            buttons = listOf("Yes", "No"),
        )

        val queue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = listOf(normalPerm, cautionPerm),
            notifications = listOf(generalAlert, readRestartAlert, restartAlert),
            offers = listOf(invOffer, lure),
            paymentTarget = payment,
            dialogs = listOf(dialog),
            doNotDisturb = false,
        )

        assertEquals(8, queue.size)
        assertTrue(queue[0] is SystemDialogMoment.CautionScriptPermission)
        assertTrue(queue[1] is SystemDialogMoment.RegionRestartAlert)
        assertTrue(queue[2] is SystemDialogMoment.TeleportOffer)
        assertTrue(queue[3] is SystemDialogMoment.PaymentPrompt)
        assertTrue(queue[4] is SystemDialogMoment.InventoryOrSocialOffer)
        assertTrue(queue[5] is SystemDialogMoment.ScriptPermission)
        assertTrue(queue[6] is SystemDialogMoment.SimulatorAlert)
        assertTrue(queue[7] is SystemDialogMoment.ScriptDialogPrompt)
    }

    @Test
    fun `do not disturb suppresses non-urgent prompts while preserving caution permissions, restart alerts, and payments`() {
        val cautionPerm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "Vendor",
            objectOwner = "Owner",
            questions = ScriptPermissionPrompt.PERM_DEBIT,
        )
        val normalPerm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "Chair",
            objectOwner = "Owner",
            questions = ScriptPermissionPrompt.PERM_TRIGGER_ANIMATION,
        )
        val restartAlert = alertRecord(
            id = "alert:restart",
            body = "Region will restart in 2 minutes.",
        )
        val lure = PendingOffer.Lure(UUID.randomUUID(), "Alex", "Come over")
        val payment = PaymentTarget.Resident(UUID.randomUUID(), "Merchant")
        val dialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "HUD",
            ownerName = "Owner",
            message = "Hi",
            channel = -1,
            imageId = UUID(0, 0),
            buttons = listOf("OK"),
        )

        val queue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = listOf(normalPerm, cautionPerm),
            notifications = listOf(restartAlert),
            offers = listOf(lure),
            paymentTarget = payment,
            dialogs = listOf(dialog),
            doNotDisturb = true,
        )

        assertEquals(3, queue.size)
        assertTrue(queue[0] is SystemDialogMoment.CautionScriptPermission)
        assertTrue(queue[1] is SystemDialogMoment.RegionRestartAlert)
        assertTrue(queue[2] is SystemDialogMoment.PaymentPrompt)
    }

    @Test
    fun `csub registry tracks active sub-views across screens, rejects unknown ids, and resets cleanly`() {
        val registry = ScreenSubViewRegistry()

        assertEquals("local", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals("all", registry.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))
        assertEquals("nearby", registry.activeSubView(ScreenSubViewRegistry.SCREEN_RADAR))
        assertEquals("cam", registry.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
        assertEquals("outfits", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals("create", registry.activeSubView(ScreenSubViewRegistry.SCREEN_BUILD))

        registry.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
        registry.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")
        assertEquals("group", registry.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT])
        assertEquals("appearance", registry.activeSubViews.value[ScreenSubViewRegistry.SCREEN_OUTFITS])
        assertEquals("gfx", registry.activeSubViews.value[ScreenSubViewRegistry.SCREEN_WORLD])

        // Removed redundant shape/studio sub-views must be rejected.
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "shape")
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "studio")
        assertEquals("appearance", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals(
            listOf("outfits", "appearance"),
            registry.entriesFor(ScreenSubViewRegistry.SCREEN_OUTFITS).map { it.id },
        )

        // Unknown sub-view id for a registered screen is ignored.
        registry.select(ScreenSubViewRegistry.SCREEN_CHAT, "nonexistent")
        assertEquals("group", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))

        registry.reset()
        assertEquals("local", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals("outfits", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals("cam", registry.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
    }

    @Test
    fun `root, notification center, and migrated screens wire unified sheet host and csub sub-view bar`() {
        val root = readAppSource("app/linkpoint/viewer/ui/Root.kt")
        assertTrue("Root must mount SystemDialogSheetHost", root.contains("SystemDialogSheetHost("))
        assertTrue("Root must mount AutoPilotFloatingChip overlay", root.contains("AutoPilotFloatingChip("))
        assertTrue("Root must keep movableContentOf for viewport", root.contains("movableContentOf"))
        assertTrue("LcarsSplitFrameShell must render indented sub-segments", root.contains("lcars_subview_"))
        assertFalse("Root activeContent must not stack OffersBanner inline", root.contains("OffersBanner(host)"))
        assertFalse("Root activeContent must not stack ScriptPermissionBanner inline", root.contains("ScriptPermissionBanner(host)"))
        assertFalse("Root activeContent must not stack ScriptDialogCard inline", root.contains("ScriptDialogCard(host)"))

        val notif = readAppSource("app/linkpoint/viewer/ui/NotificationCenterUi.kt")
        assertTrue("NotificationCenterUi must detect region restart alerts", notif.contains("RegionRestartAlertDetector.isRegionRestartAlert("))
        assertTrue("NotificationCenterUi must wire TELEPORT HOME", notif.contains("host.session.teleportHome()"))

        val chat = readAppSource("app/linkpoint/viewer/ui/ChatScreen.kt")
        assertTrue("ChatScreen must use ThemedSegmentedSubViewBar", chat.contains("ThemedSegmentedSubViewBar("))

        val outfits = readAppSource("app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        assertTrue("OutfitsAppearanceScreen must use ThemedSegmentedSubViewBar", outfits.contains("ThemedSegmentedSubViewBar("))

        val buildStudio = readAppSource("app/linkpoint/viewer/ui/BuildStudioSheet.kt")
        assertTrue("BuildStudioSheet must use ThemedSegmentedSubViewBar", buildStudio.contains("ThemedSegmentedSubViewBar("))

        val people = readAppSource("app/linkpoint/viewer/ui/PeopleScreens.kt")
        assertTrue("PeopleScreens must use ThemedSegmentedSubViewBar", people.contains("ThemedSegmentedSubViewBar("))
    }
}
