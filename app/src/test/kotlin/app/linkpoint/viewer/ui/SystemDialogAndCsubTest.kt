package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.content.res.Configuration
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.net.TelemetryEntry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.diagnostics.BugReportExporter
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.panelChromeStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SystemDialogAndCsubTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun readUiSymbol(symbolName: String): String = try {
        KotlinPackageSourceLookup.readSymbolSource("app", "app.linkpoint.viewer.ui", symbolName)
    } catch (e: IllegalStateException) {
        KotlinPackageSourceLookup.readSymbolSourceAcrossModules("app.linkpoint.viewer.ui", symbolName)
    }

    private class FakeDownloadsMediaStoreProvider : ContentProvider() {
        val insertedUris = mutableListOf<Uri>()
        val insertedValues = mutableListOf<ContentValues>()
        val updatedValues = mutableListOf<Pair<Uri, ContentValues>>()
        val deletedUris = mutableListOf<Uri>()
        var nextId: Long = 1L
        var insertReturnsNull: Boolean = false
        var openFileBehavior: (Uri) -> ParcelFileDescriptor? = { null }
        var updateBehavior: ((Uri, ContentValues?) -> Int)? = null

        override fun onCreate(): Boolean = true

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? {
            insertedUris.add(uri)
            values?.let { insertedValues.add(ContentValues(it)) }
            if (insertReturnsNull) return null
            return Uri.withAppendedPath(uri, (nextId++).toString())
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            updateBehavior?.let { return it(uri, values) }
            values?.let { updatedValues.add(uri to ContentValues(it)) }
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            deletedUris.add(uri)
            return 1
        }

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? = openFileBehavior(uri)

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null
    }

    private fun setupFakeDownloadsMediaStore(): Pair<Context, FakeDownloadsMediaStoreProvider> {
        val info = ProviderInfo().apply { authority = MediaStore.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeDownloadsMediaStoreProvider::class.java)
            .create(info)
            .get()
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        return appContext to provider
    }

    private fun readAppSource(relativePath: String): String {
        val file = KotlinPackageSourceLookup.resolveAppSourceFile("src/main/kotlin/$relativePath")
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
    fun `worn HUD dialogs bypass do not disturb and zen mode while world dialogs remain suppressed`() {
        val hudDialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "AO HUD",
            ownerName = "Self Resident",
            message = "Select walk",
            channel = -100,
            imageId = UUID(0, 0),
            buttons = listOf("Walk 1", "Walk 2"),
            isFromWornHud = true,
        )
        val worldDialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "Shop Kiosk",
            ownerName = "Merchant",
            message = "Pick item",
            channel = -200,
            imageId = UUID(0, 0),
            buttons = listOf("Buy"),
            isFromWornHud = false,
        )

        val dndQueue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = emptyList(),
            notifications = emptyList(),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = listOf(worldDialog, hudDialog),
            doNotDisturb = true,
            isZen = false,
        )
        assertEquals(1, dndQueue.size)
        val dndPrompt = dndQueue.single() as SystemDialogMoment.ScriptDialogPrompt
        assertEquals(hudDialog, dndPrompt.dialog)

        val zenQueue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = emptyList(),
            notifications = emptyList(),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = listOf(worldDialog, hudDialog),
            doNotDisturb = false,
            isZen = true,
        )
        assertEquals(1, zenQueue.size)
        val zenPrompt = zenQueue.single() as SystemDialogMoment.ScriptDialogPrompt
        assertEquals(hudDialog, zenPrompt.dialog)
    }

    @Test
    fun `experience permissions order ahead of simulator alerts and defer under do not disturb and zen mode`() {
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
        val expPrompt = ExperiencePermissionPrompt(
            experienceId = UUID.randomUUID(),
            objectName = "Welcome Teleporter",
            experienceName = "Welcome Hub",
            ownerName = "Governor Linden",
        )
        val generalAlert = alertRecord(
            id = "alert:info",
            body = "Parcel music stream updated.",
        )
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
            notifications = listOf(generalAlert),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = listOf(dialog),
            doNotDisturb = false,
            experiencePermissions = listOf(expPrompt),
        )

        assertEquals(5, queue.size)
        assertTrue(queue[0] is SystemDialogMoment.CautionScriptPermission)
        assertTrue(queue[1] is SystemDialogMoment.ScriptPermission)
        assertTrue(queue[2] is SystemDialogMoment.ExperiencePermission)
        assertEquals(expPrompt, (queue[2] as SystemDialogMoment.ExperiencePermission).prompt)
        assertTrue(queue[3] is SystemDialogMoment.SimulatorAlert)
        assertTrue(queue[4] is SystemDialogMoment.ScriptDialogPrompt)

        val dndQueue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = listOf(cautionPerm),
            notifications = emptyList(),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = emptyList(),
            doNotDisturb = true,
            experiencePermissions = listOf(expPrompt),
        )
        assertEquals(1, dndQueue.size)
        assertTrue(dndQueue.single() is SystemDialogMoment.CautionScriptPermission)

        val zenQueue = SystemDialogQueueBuilder.buildQueue(
            scriptPermissions = emptyList(),
            notifications = emptyList(),
            offers = emptyList(),
            paymentTarget = null,
            dialogs = emptyList(),
            doNotDisturb = false,
            isZen = true,
            experiencePermissions = listOf(expPrompt),
        )
        assertTrue(zenQueue.isEmpty())
    }

    @Test
    fun `csub registry covers all 21 canonical screens plus build, tracks active sub-views, rejects unknown ids, and resets cleanly`() {
        assertEquals(21, ScreenSubViewRegistry.CANONICAL_SCREENS.size)
        for (screen in ScreenSubViewRegistry.CANONICAL_SCREENS) {
            val entries = ScreenSubViewRegistry.CSUB[screen]
            assertTrue("Canonical screen $screen must be registered in CSUB", !entries.isNullOrEmpty())
        }
        assertTrue(
            "Android BUILD screen must remain registered in CSUB",
            !ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_BUILD].isNullOrEmpty(),
        )

        val registry = ScreenSubViewRegistry()

        assertEquals("local", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals("all", registry.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))
        assertEquals("avatar", registry.activeSubView(ScreenSubViewRegistry.SCREEN_RADAR))
        assertEquals("world", registry.activeSubView(ScreenSubViewRegistry.SCREEN_MAP))
        assertEquals("cam", registry.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
        assertEquals("outfits", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals("status", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID))
        assertEquals("all", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE))
        assertEquals("create", registry.activeSubView(ScreenSubViewRegistry.SCREEN_BUILD))

        // Every entry across all registered screens can be selected cleanly and resolves string resources.
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        for ((screen, entries) in ScreenSubViewRegistry.CSUB) {
            for (entry in entries) {
                val labelRes = requireNotNull(entry.labelRes) { "$screen/${entry.id} must define labelRes" }
                val shortLabelRes = requireNotNull(entry.shortLabelRes) { "$screen/${entry.id} must define shortLabelRes" }
                assertTrue("$screen/${entry.id} labelRes must resolve", context.getString(labelRes).isNotBlank())
                assertTrue("$screen/${entry.id} shortLabelRes must resolve", context.getString(shortLabelRes).isNotBlank())
                registry.select(screen, entry.id)
                assertEquals(entry.id, registry.activeSubView(screen))
            }
            // Unknown sub-view id is ignored without altering state.
            val before = registry.activeSubView(screen)
            registry.select(screen, "nonexistent_subview_id")
            assertEquals(before, registry.activeSubView(screen))
        }

        // Removed redundant shape/studio sub-views must be rejected.
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "shape")
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "studio")
        assertEquals("appearance", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        val outfitsEntries = registry.entriesFor(ScreenSubViewRegistry.SCREEN_OUTFITS)
        assertEquals(
            listOf("outfits", "saved", "favorites", "starters", "appearance"),
            outfitsEntries.map { it.id },
        )
        assertEquals(
            listOf("WORN", "SAVED", "FAVORITES", "STARTERS", "APP"),
            outfitsEntries.map { entry ->
                context.getString(requireNotNull(entry.shortLabelRes)).uppercase(Locale.US)
            },
        )
        assertEquals(
            listOf("01", "02", "03", "04", "05"),
            outfitsEntries.map { it.code },
        )

        registry.reset()
        assertEquals("local", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals("avatar", registry.activeSubView(ScreenSubViewRegistry.SCREEN_RADAR))
        assertEquals("world", registry.activeSubView(ScreenSubViewRegistry.SCREEN_MAP))
        assertEquals("outfits", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals("status", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID))
        assertEquals("all", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE))
        assertEquals("cam", registry.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
    }

    @Test
    fun `resolveSubViewKey maps destinations, more subscreens, world tools, and people hub tabs consistently`() {
        assertEquals(ScreenSubViewRegistry.SCREEN_CHAT, resolveSubViewKey(NavDestination.CHAT, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_MAP, resolveSubViewKey(NavDestination.MAP, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_RADAR, resolveSubViewKey(NavDestination.RADAR, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_INVENTORY, resolveSubViewKey(NavDestination.INVENTORY, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_OUTFITS, resolveSubViewKey(NavDestination.OUTFITS, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_OBJECTS, resolveSubViewKey(NavDestination.OBJECTS, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_PARCEL, resolveSubViewKey(NavDestination.PARCEL, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, resolveSubViewKey(NavDestination.TRANSACTIONS, null, null))
        assertEquals(ScreenSubViewRegistry.SCREEN_MUTE_LIST, resolveSubViewKey(NavDestination.MUTE_LIST, null, null))

        // Self-managed 3D overlays (WORLD, BUILD) are explicitly excluded from shell sub-view resolution
        assertNull(resolveSubViewKey(NavDestination.WORLD, null, null))
        assertNull(resolveSubViewKey(NavDestination.WORLD, null, "BUILD_STUDIO"))

        // People hub owns its parent tabs and child filter strips inside each sub-screen
        assertNull(resolveSubViewKey(NavDestination.FRIENDS, null, null, null))
        for (tab in PeopleHubTab.entries) {
            assertNull(resolveSubViewKey(NavDestination.FRIENDS, null, null, tab.name))
        }

        // More subscreen routing
        assertEquals(ScreenSubViewRegistry.SCREEN_GROUPS, resolveSubViewKey(NavDestination.MORE, "GROUPS", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, resolveSubViewKey(NavDestination.MORE, "OFFLINE_GRID", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, resolveSubViewKey(NavDestination.MORE, "GRID_CONSOLE", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_OUTFITS, resolveSubViewKey(NavDestination.MORE, "OUTFITS", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_INVENTORY, resolveSubViewKey(NavDestination.MORE, "INVENTORY", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_SEARCH, resolveSubViewKey(NavDestination.MORE, "GRID_SEARCH", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_OBJECTS, resolveSubViewKey(NavDestination.MORE, "AREA_SEARCH", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_PARCEL, resolveSubViewKey(NavDestination.MORE, "PARCEL", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, resolveSubViewKey(NavDestination.MORE, "TRANSACTIONS", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_TELEPORT, resolveSubViewKey(NavDestination.MORE, "TELEPORT", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_MUTE_LIST, resolveSubViewKey(NavDestination.MORE, "BLOCKED", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_SETTINGS, resolveSubViewKey(NavDestination.MORE, "SETTINGS", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_DIAGNOSTICS, resolveSubViewKey(NavDestination.MORE, "DIAGNOSTICS", null))
        assertNull(resolveSubViewKey(NavDestination.MORE, null, null))
    }

    @Test
    fun `radar elevation logic computes delta meters, formats badges, and derives compass bearings`() {
        assertEquals(14, RadarElevationLogic.computeElevationDeltaMeters(36.2f, 22.0f))
        assertEquals(-5, RadarElevationLogic.computeElevationDeltaMeters(17.1f, 22.0f))
        assertEquals(0, RadarElevationLogic.computeElevationDeltaMeters(22.2f, 22.0f))

        assertEquals("+14m", RadarElevationLogic.formatElevationDelta(14))
        assertEquals("-5m", RadarElevationLogic.formatElevationDelta(-5))
        assertEquals("LEVEL", RadarElevationLogic.formatElevationDelta(0))

        assertEquals(R.string.social_radar_compass_north, RadarElevationLogic.computeCompassBearing(0f, 10f))
        assertEquals(R.string.social_radar_compass_east, RadarElevationLogic.computeCompassBearing(10f, 0f))
        assertEquals(R.string.social_radar_compass_south, RadarElevationLogic.computeCompassBearing(0f, -10f))
        assertEquals(R.string.social_radar_compass_west, RadarElevationLogic.computeCompassBearing(-10f, 0f))
        assertEquals(R.string.social_radar_compass_north_east, RadarElevationLogic.computeCompassBearing(10f, 10f))

        // Non-finite wire values are unknown, never a crash or a
        // fabricated LEVEL/North; extreme deltas saturate.
        assertNull(RadarElevationLogic.computeElevationDeltaMeters(Float.NaN, 22.0f))
        assertNull(RadarElevationLogic.computeElevationDeltaMeters(22.0f, Float.NaN))
        assertEquals(
            Int.MAX_VALUE,
            RadarElevationLogic.computeElevationDeltaMeters(Float.POSITIVE_INFINITY, 22.0f),
        )
        assertEquals(
            Int.MIN_VALUE,
            RadarElevationLogic.computeElevationDeltaMeters(Float.NEGATIVE_INFINITY, 22.0f),
        )
        assertNull(RadarElevationLogic.computeCompassBearing(0f, 0f))
        assertNull(RadarElevationLogic.computeCompassBearing(Float.NaN, 10f))
        assertNull(RadarElevationLogic.computeCompassBearing(10f, Float.POSITIVE_INFINITY))
    }

    @Test
    fun `grid console logic classifies severities, summarizes counts, filters all vs errors, and formats export`() {
        val info = TelemetryEntry(
            timestamp = "12:00:01",
            category = "NET",
            code = "CONNECTED",
            message = "Circuit established",
        )
        val warn = TelemetryEntry(
            timestamp = "12:00:02",
            category = "NET",
            code = "RETRY_SCHEDULED",
            message = "Retrying UDP handshake",
        )
        val error = TelemetryEntry(
            timestamp = "12:00:03",
            category = "ERROR",
            code = "CAPS_FAIL",
            message = "Seed capability failed",
            details = mapOf("status" to "503"),
        )
        val logs = listOf(info, warn, error)

        assertEquals(GridConsoleSeverity.INFO, GridConsoleLogic.classifySeverity(info))
        assertEquals(GridConsoleSeverity.WARN, GridConsoleLogic.classifySeverity(warn))
        assertEquals(GridConsoleSeverity.ERROR, GridConsoleLogic.classifySeverity(error))

        val summary = GridConsoleLogic.summarize(logs)
        assertEquals(3, summary.entries)
        assertEquals(1, summary.info)
        assertEquals(1, summary.warnings)
        assertEquals(1, summary.errors)

        assertEquals(3, GridConsoleLogic.filterLogs(logs, "all", "").size)
        assertEquals(listOf(error), GridConsoleLogic.filterLogs(logs, "errors", ""))
        assertEquals(listOf(warn), GridConsoleLogic.filterLogs(logs, "all", "handshake"))
        assertEquals(listOf(error), GridConsoleLogic.filterLogs(logs, "errors", "503"))
        assertTrue(GridConsoleLogic.filterLogs(logs, "errors", "handshake").isEmpty())

        // Multi-severity filtering with explicit active level sets.
        assertEquals(
            listOf(warn, error),
            GridConsoleLogic.filterLogs(logs, setOf(GridConsoleSeverity.WARN, GridConsoleSeverity.ERROR), ""),
        )
        assertEquals(
            listOf(info),
            GridConsoleLogic.filterLogs(logs, setOf(GridConsoleSeverity.INFO), ""),
        )
        assertTrue(GridConsoleLogic.filterLogs(logs, emptySet(), "").isEmpty())
        assertEquals(
            listOf(warn),
            GridConsoleLogic.filterLogs(logs, setOf(GridConsoleSeverity.INFO, GridConsoleSeverity.WARN), "UDP"),
        )

        // Pause snapshot buffered-count tracking (newest-first storage).
        val newest = TelemetryEntry(
            timestamp = "12:00:04",
            category = "NET",
            code = "PING",
            message = "Heartbeat",
        )
        val newest2 = TelemetryEntry(
            timestamp = "12:00:05",
            category = "NET",
            code = "PONG",
            message = "Heartbeat ack",
        )
        val snapshotNewestFirst = listOf(error, warn, info)
        assertEquals(0, GridConsoleLogic.countBufferedSincePause(snapshotNewestFirst, snapshotNewestFirst))
        assertEquals(
            2,
            GridConsoleLogic.countBufferedSincePause(listOf(newest2, newest, error, warn, info), snapshotNewestFirst),
        )
        assertEquals(
            2,
            GridConsoleLogic.countBufferedSincePause(listOf(newest2, newest), emptyList()),
        )
        // Evicted head (e.g. >100 entries rolled past buffer cap) reports full live buffer size.
        assertEquals(
            2,
            GridConsoleLogic.countBufferedSincePause(listOf(newest2, newest), snapshotNewestFirst),
        )
        assertEquals(0, GridConsoleLogic.countBufferedSincePause(emptyList(), snapshotNewestFirst))

        // Empty-state cause resolution.
        assertEquals(
            GridConsoleEmptyState.NO_LOGS,
            GridConsoleLogic.resolveEmptyState(0, GridConsoleLogic.ALL_SEVERITIES, ""),
        )
        assertEquals(
            GridConsoleEmptyState.ALL_SEVERITIES_OFF,
            GridConsoleLogic.resolveEmptyState(3, emptySet(), ""),
        )
        assertEquals(
            GridConsoleEmptyState.QUERY_NO_MATCH,
            GridConsoleLogic.resolveEmptyState(3, GridConsoleLogic.ALL_SEVERITIES, "nomatch"),
        )
        assertEquals(
            GridConsoleEmptyState.FILTER_NO_MATCH,
            GridConsoleLogic.resolveEmptyState(3, setOf(GridConsoleSeverity.ERROR), ""),
        )
        assertEquals(
            GridConsoleEmptyState.FILTER_NO_MATCH,
            GridConsoleLogic.resolveEmptyState(3, setOf(GridConsoleSeverity.WARN), "nomatch"),
        )

        val exported = GridConsoleLogic.formatLogsForExport(listOf(info, error))
        assertTrue(exported.contains("[12:00:01] [INFO] [CONNECTED] Circuit established"))
        assertTrue(exported.contains("[12:00:03] [ERROR] [CAPS_FAIL] Seed capability failed"))
    }

    @Test
    fun `grid console exportLogsToDownloads writes logs to MediaStore Downloads and publishes row`() {
        val (context, provider) = setupFakeDownloadsMediaStore()
        val tempFile = File.createTempFile("grid_console_export_ok_", ".log")
        try {
            provider.openFileBehavior = {
                ParcelFileDescriptor.open(
                    tempFile,
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE,
                )
            }
            val payload = "[12:00:01] [INFO] [CONNECTED] Circuit established"

            val relativePath = GridConsoleLogic.exportLogsToDownloads(
                context = context,
                content = payload,
                fileName = "grid-console-1000.log",
            )

            val expectedDir = "${Environment.DIRECTORY_DOWNLOADS}/${BugReportExporter.DOWNLOADS_SUBFOLDER}"
            assertEquals("$expectedDir/grid-console-1000.log", relativePath)
            assertEquals(payload, tempFile.readBytes().toString(Charsets.UTF_8))
            assertEquals(listOf(MediaStore.Downloads.EXTERNAL_CONTENT_URI), provider.insertedUris)
            val inserted = provider.insertedValues.single()
            assertEquals("grid-console-1000.log", inserted.getAsString(MediaStore.Downloads.DISPLAY_NAME))
            assertEquals("text/plain", inserted.getAsString(MediaStore.Downloads.MIME_TYPE))
            assertEquals(expectedDir, inserted.getAsString(MediaStore.Downloads.RELATIVE_PATH))
            assertEquals(1, inserted.getAsInteger(MediaStore.Downloads.IS_PENDING))
            assertEquals(1, provider.updatedValues.size)
            assertEquals(0, provider.updatedValues.single().second.getAsInteger(MediaStore.Downloads.IS_PENDING))
            assertTrue(provider.deletedUris.isEmpty())
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun `grid console exportLogsToDownloads deletes pending row when openOutputStream returns null`() {
        val (context, provider) = setupFakeDownloadsMediaStore()
        provider.openFileBehavior = { null }

        try {
            val _ = GridConsoleLogic.exportLogsToDownloads(
                context = context,
                content = "log line",
                fileName = "grid-console-null-stream.log",
            )
            fail("Expected IOException when openOutputStream returns null")
        } catch (e: IOException) {
            assertEquals("Could not open Downloads output stream for grid-console-null-stream.log.", e.message)
        }

        assertEquals(1, provider.insertedValues.size)
        assertEquals(1, provider.deletedUris.size)
        assertTrue(provider.updatedValues.isEmpty())
    }

    @Test
    fun `grid console exportLogsToDownloads deletes pending row when write throws IOException`() {
        val (context, provider) = setupFakeDownloadsMediaStore()
        val tempFile = File.createTempFile("grid_console_readonly_", ".log")
        try {
            provider.openFileBehavior = {
                ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }

            try {
                val _ = GridConsoleLogic.exportLogsToDownloads(
                    context = context,
                    content = "log line",
                    fileName = "grid-console-write-fail.log",
                )
                fail("Expected IOException when writing to read-only stream")
            } catch (_: IOException) {
                // expected
            }

            assertEquals(1, provider.insertedValues.size)
            assertEquals(1, provider.deletedUris.size)
            assertTrue(provider.updatedValues.isEmpty())
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun `grid console exportLogsToDownloads deletes pending row when publish update throws`() {
        val (context, provider) = setupFakeDownloadsMediaStore()
        val tempFile = File.createTempFile("grid_console_update_fail_", ".log")
        try {
            provider.openFileBehavior = {
                ParcelFileDescriptor.open(
                    tempFile,
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE,
                )
            }
            provider.updateBehavior = { _, _ -> throw IllegalStateException("MediaStore publish failed") }

            try {
                val _ = GridConsoleLogic.exportLogsToDownloads(
                    context = context,
                    content = "log line",
                    fileName = "grid-console-update-fail.log",
                )
                fail("Expected IllegalStateException when publish update fails")
            } catch (_: IllegalStateException) {
                // expected
            }

            assertEquals(1, provider.insertedValues.size)
            assertEquals(1, provider.deletedUris.size)
            assertTrue(provider.updatedValues.isEmpty())
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun `grid console exportLogsToDownloads throws IOException when insert returns null`() {
        val (context, provider) = setupFakeDownloadsMediaStore()
        provider.insertReturnsNull = true

        try {
            val _ = GridConsoleLogic.exportLogsToDownloads(
                context = context,
                content = "log line",
                fileName = "grid-console-insert-null.log",
            )
            fail("Expected IOException when MediaStore insert returns null")
        } catch (e: IOException) {
            assertEquals("MediaStore declined creating grid-console-insert-null.log in Downloads.", e.message)
        }

        assertTrue(provider.deletedUris.isEmpty())
        assertTrue(provider.updatedValues.isEmpty())
    }

    @Test
    fun `grid console runDownloadExport formats notices and rethrows CancellationException`() = runBlocking {
        val successNotice = GridConsoleLogic.runDownloadExport(
            ioDispatcher = Dispatchers.Unconfined,
            export = { "Download/Linkpoint/grid-console-1.log" },
            formatSuccess = { path -> "Exported logs to $path" },
            formatFailure = { reason -> "Failed to export logs: $reason" },
        )
        assertEquals("Exported logs to Download/Linkpoint/grid-console-1.log", successNotice)

        val failureNotice = GridConsoleLogic.runDownloadExport(
            ioDispatcher = Dispatchers.Unconfined,
            export = { throw IOException("No space left on device") },
            formatSuccess = { path -> "Exported logs to $path" },
            formatFailure = { reason -> "Failed to export logs: $reason" },
            unknownError = "Storage error",
        )
        assertEquals("Failed to export logs: Storage error", failureNotice)

        val mappedFailureNotice = GridConsoleLogic.runDownloadExport(
            ioDispatcher = Dispatchers.Unconfined,
            export = { throw IOException("No space left on device") },
            formatSuccess = { path -> "Exported logs to $path" },
            formatFailure = { reason -> "Failed to export logs: $reason" },
            mapError = { "Localized export failure" },
        )
        assertEquals("Failed to export logs: Localized export failure", mappedFailureNotice)

        try {
            val _ = GridConsoleLogic.runDownloadExport(
                ioDispatcher = Dispatchers.Unconfined,
                export = { throw CancellationException("screen left composition") },
                formatSuccess = { path -> "Exported logs to $path" },
                formatFailure = { reason -> "Failed to export logs: $reason" },
            )
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun `root, notification center, and migrated screens wire unified shell csub bar and parity views`() {
        val root = listOf(
            "app/linkpoint/viewer/ui/Root.kt",
            "app/linkpoint/viewer/ui/RootMainEffects.kt",
            "app/linkpoint/viewer/ui/RootMainActiveContent.kt",
            "app/linkpoint/viewer/ui/RootMainShellHost.kt",
            "app/linkpoint/viewer/ui/RootNavigationEffects.kt",
            "app/linkpoint/viewer/ui/RootModalAndOverlayHosts.kt",
            "app/linkpoint/viewer/ui/RootDestinationRouting.kt",
            "app/linkpoint/viewer/ui/RootHeaderActions.kt",
            "app/linkpoint/viewer/ui/RootSubViewBarHost.kt",
            "app/linkpoint/viewer/ui/RootLcarsShell.kt",
            "app/linkpoint/viewer/ui/LcarsSplitFrameSections.kt",
        ).joinToString("\n", transform = ::readAppSource)
        assertTrue("Root must mount SystemDialogSheetHost", root.contains("SystemDialogSheetHost("))
        assertTrue("Root must mount AutoPilotFloatingChip overlay", root.contains("AutoPilotFloatingChip("))
        assertTrue("Root must keep movableContentOf for viewport", root.contains("movableContentOf"))
        assertTrue("LcarsSplitFrameShell must render indented sub-segments", root.contains("lcars_subview_"))
        assertTrue("Root must host unified ThemedSegmentedSubViewBar", root.contains("ThemedSegmentedSubViewBar("))
        assertTrue("Root must share resolveSubViewKey helper", root.contains("resolveSubViewKey("))
        assertFalse("Root activeContent must not stack OffersBanner inline", root.contains("OffersBanner(host)"))
        assertFalse("Root activeContent must not stack ScriptPermissionBanner inline", root.contains("ScriptPermissionBanner(host)"))
        assertFalse("Root activeContent must not stack ScriptDialogCard inline", root.contains("ScriptDialogCard(host)"))

        val notif = listOf(
            "app/linkpoint/viewer/ui/NotificationCenterUi.kt",
            "app/linkpoint/viewer/ui/NotificationCardActionRows.kt",
        ).joinToString("\n", transform = ::readAppSource)
        assertTrue("NotificationCenterUi must detect region restart alerts", notif.contains("RegionRestartAlertDetector.isRegionRestartAlert("))
        assertTrue("NotificationCenterUi must wire TELEPORT HOME", notif.contains("host.session.teleportHome()"))

        val chat = listOf("ChatScreen", "LocalChat", "Messages")
            .joinToString("\n", transform = ::readUiSymbol)
        assertFalse("ChatScreen must rely on shell-hosted ThemedSegmentedSubViewBar", chat.contains("ThemedSegmentedSubViewBar("))

        val outfits = listOf(
            "OutfitsAppearanceScreen",
            "OutfitsSavedSubView",
            "OutfitsWornSubView",
            "AppearanceEditorTab",
        ).joinToString("\n", transform = ::readUiSymbol)
        assertFalse("OutfitsAppearanceScreen must rely on shell-hosted ThemedSegmentedSubViewBar", outfits.contains("ThemedSegmentedSubViewBar("))

        val buildStudio = readAppSource("app/linkpoint/viewer/ui/BuildStudioSheet.kt") + "\n" + readAppSource("app/linkpoint/viewer/ui/BuildStudioSections.kt")
        assertTrue("BuildStudioSheet must use ThemedSegmentedSubViewBar", buildStudio.contains("ThemedSegmentedSubViewBar("))

        val people = listOf(
            "PeopleScreens.kt",
            "PeopleFriendsTab.kt",
            "PeopleRadarTab.kt",
            "PeopleRadarPlotCanvas.kt",
            "PeopleRadarListSections.kt",
        ).joinToString("\n") { readAppSource("app/linkpoint/viewer/ui/$it") }
        assertTrue("PeopleHubScreen must use ThemedSegmentedSubViewBar", people.contains("ThemedSegmentedSubViewBar("))
        assertFalse("PeopleScreens must not use raw SecondaryScrollableTabRow", people.contains("SecondaryScrollableTabRow"))
        assertTrue("RadarScreen must render RadarElevationBadge", people.contains("RadarElevationBadge("))
        assertTrue("RadarScreen must wire SCREEN_RADAR", people.contains("ScreenSubViewRegistry.SCREEN_RADAR"))

        val map = readUiSymbol("MapScreen")
        assertTrue("MapScreen must wire SCREEN_MAP", map.contains("ScreenSubViewRegistry.SCREEN_MAP"))
        assertTrue("MapScreen must render mini view", map.contains("map_mini_view"))
        assertTrue("MapScreen must render world view", map.contains("map_world_view"))

        val destinations = readAppSource("app/linkpoint/viewer/ui/DestinationScreens.kt") +
            readAppSource("app/linkpoint/viewer/ui/GridConsoleScreen.kt") +
            readAppSource("app/linkpoint/viewer/ui/OfflineGridScreen.kt")
        assertTrue("OfflineGridScreen must wire SCREEN_OFFLINE_GRID", destinations.contains("ScreenSubViewRegistry.SCREEN_OFFLINE_GRID"))
        assertTrue("GridConsoleScreen must wire SCREEN_GRID_CONSOLE", destinations.contains("ScreenSubViewRegistry.SCREEN_GRID_CONSOLE"))
        assertTrue("GridConsoleScreen must provide download action", destinations.contains("grid_console_download_button"))
        assertTrue("GridConsoleScreen must provide clear action", destinations.contains("grid_console_clear_button"))
        assertTrue("TransactionsScreen must wire SCREEN_TRANSACTIONS", destinations.contains("ScreenSubViewRegistry.SCREEN_TRANSACTIONS"))
        assertFalse("TransactionsScreen must not render duplicate in-body sub-view tabs", destinations.contains("transactions_subview_tabs"))

        assertTrue("Root must extract shared SubViewBarHost", root.contains("internal fun SubViewBarHost("))
        assertTrue("Root must gate shell and LCARS bars on hasLiveShellConsumer", root.contains("ScreenSubViewRegistry.hasLiveShellConsumer("))

        val cockpit = readAppSource("app/linkpoint/viewer/ui/AdaptiveSplitCockpit.kt")
        assertTrue("AdaptiveSplitCockpitPane must mount SubViewBarHost", cockpit.contains("SubViewBarHost("))
        assertTrue("AdaptiveSplitCockpitPane must show SubViewBarHost on LCARS", cockpit.contains("hideOnLcars = false"))
        assertTrue("AdaptiveSplitCockpitPane must resolve split cockpit sub-view keys", cockpit.contains("resolveSplitCockpitSubViewKey("))
    }

    @Test
    fun `aligned csub entries match real screen categories for inventory, mute list, parcel, and search`() {
        assertEquals(
            listOf("all", "recent", "worn", "inbox", "marketplace", "library"),
            ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_INVENTORY]?.map { it.id },
        )
        assertEquals(
            listOf("all", "residents", "objects", "sounds"),
            ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_MUTE_LIST]?.map { it.id },
        )
        assertEquals(
            listOf("general", "media", "permissions", "objects", "access", "terraform", "estate", "experiences", "environment"),
            ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_PARCEL]?.map { it.id },
        )
        assertEquals(
            listOf("destinations", "places", "land_sales", "events", "groups", "people", "classifieds"),
            ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_SEARCH]?.map { it.id },
        )
    }

    @Test
    fun `every screen key returned by resolveSubViewKey has an active screen consumer and no duplicate local tab bars`() {
        val moreSubscreens = listOf(
            null,
            "INVENTORY",
            "OUTFITS",
            "GRID_SEARCH",
            "AREA_SEARCH",
            "GROUPS",
            "PARCEL",
            "TRANSACTIONS",
            "BLOCKED",
            "SETTINGS",
            "CACHE",
            "NOTICES",
            "TELEPORT",
            "PROFILE",
            "DIAGNOSTICS",
            "OFFLINE_GRID",
            "GRID_CONSOLE",
            "CALENDAR",
            "SOUND",
            "ASSET_BLACKLIST",
            "DESTINATIONS",
            "GESTURES",
        )
        val mappedKeys = buildSet {
            for (dest in NavDestination.entries) {
                resolveSubViewKey(dest, null, null, null)?.let(::add)
            }
            for (tab in PeopleHubTab.entries) {
                resolveSubViewKey(NavDestination.FRIENDS, null, null, tab.name)?.let(::add)
            }
            resolveSubViewKey(NavDestination.WORLD, null, "BUILD_STUDIO", null)?.let(::add)
            for (sub in moreSubscreens) {
                resolveSubViewKey(NavDestination.MORE, sub, null, null)?.let(::add)
            }
        }
        // SCREEN_PEOPLE, SCREEN_CONTACTS, and SCREEN_ROUTINES_AND_RULES are hosted directly inside
        // their own parent containers (PeopleHubScreen / RoutinesAndRulesDialog) rather than top-level shell routes.
        val expectedShellMappedKeys = ScreenSubViewRegistry.LIVE_SHELL_SCREENS - setOf(
            ScreenSubViewRegistry.SCREEN_PEOPLE,
            ScreenSubViewRegistry.SCREEN_CONTACTS,
            ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES,
        )
        assertEquals(24, mappedKeys.size)
        assertEquals(expectedShellMappedKeys, mappedKeys)

        val consumerFilesByKey = mapOf(
            ScreenSubViewRegistry.SCREEN_CHAT to "app/linkpoint/viewer/ui/ChatScreen.kt",
            ScreenSubViewRegistry.SCREEN_PEOPLE to "app/linkpoint/viewer/ui/PeopleScreens.kt",
            ScreenSubViewRegistry.SCREEN_CONTACTS to "app/linkpoint/viewer/ui/ContactsScreen.kt",
            ScreenSubViewRegistry.SCREEN_RADAR to "app/linkpoint/viewer/ui/PeopleRadarTab.kt",
            ScreenSubViewRegistry.SCREEN_PROFILE to "app/linkpoint/viewer/ui/ProfileScreen.kt",
            ScreenSubViewRegistry.SCREEN_GROUPS to "app/linkpoint/viewer/ui/GroupsScreen.kt",
            ScreenSubViewRegistry.SCREEN_NOTICES to "app/linkpoint/viewer/ui/NotificationCenterUi.kt",
            ScreenSubViewRegistry.SCREEN_TELEPORT to "app/linkpoint/viewer/ui/TeleportScreen.kt",
            ScreenSubViewRegistry.SCREEN_MAP to "app/linkpoint/viewer/ui/MapScreen.kt",
            ScreenSubViewRegistry.SCREEN_INVENTORY to "app/linkpoint/viewer/ui/InventoryScreen.kt",
            ScreenSubViewRegistry.SCREEN_OUTFITS to "app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt",
            ScreenSubViewRegistry.SCREEN_OBJECTS to "app/linkpoint/viewer/ui/AreaSearchPanel.kt",
            ScreenSubViewRegistry.SCREEN_PARCEL to "app/linkpoint/viewer/ui/ParcelAdminScreen.kt",
            ScreenSubViewRegistry.SCREEN_TRANSACTIONS to "app/linkpoint/viewer/ui/DestinationScreens.kt",
            ScreenSubViewRegistry.SCREEN_MUTE_LIST to "app/linkpoint/viewer/ui/BlockedListScreen.kt",
            ScreenSubViewRegistry.SCREEN_SEARCH to "app/linkpoint/viewer/ui/GridSearchScreen.kt",
            ScreenSubViewRegistry.SCREEN_SETTINGS to "app/linkpoint/viewer/ui/SettingsScreen.kt",
            ScreenSubViewRegistry.SCREEN_CACHE to "app/linkpoint/viewer/ui/MoreUtilityScreens.kt",
            ScreenSubViewRegistry.SCREEN_DIAGNOSTICS to "app/linkpoint/viewer/ui/MoreUtilityScreens.kt",
            ScreenSubViewRegistry.SCREEN_OFFLINE_GRID to "app/linkpoint/viewer/ui/OfflineGridScreen.kt",
            ScreenSubViewRegistry.SCREEN_GRID_CONSOLE to "app/linkpoint/viewer/ui/GridConsoleScreen.kt",
            ScreenSubViewRegistry.SCREEN_CALENDAR to "app/linkpoint/viewer/ui/CalendarScreen.kt",
            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST to "app/linkpoint/viewer/ui/AssetBlacklistScreen.kt",
            ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES to "app/linkpoint/viewer/ui/RoutinesAndRulesScreen.kt",
            ScreenSubViewRegistry.SCREEN_SOUND to "app/linkpoint/viewer/ui/SoundScreen.kt",
            ScreenSubViewRegistry.SCREEN_DESTINATIONS to "app/linkpoint/viewer/ui/PlacesDestinationsTab.kt",
            ScreenSubViewRegistry.SCREEN_GESTURES to "app/linkpoint/viewer/ui/GesturesScreen.kt",
        )

        val sourceCache = mutableMapOf<String, String>()
        for (key in mappedKeys) {
            val consumerFile = consumerFilesByKey[key]
                ?: error("No screen consumer registered for resolveSubViewKey result: $key")
            val source = sourceCache.getOrPut(consumerFile) { readAppSource(consumerFile) }
            assertTrue(
                "$consumerFile must collect host.subViews.activeSubViews for $key",
                source.contains("subViews.activeSubViews") ||
                    source.contains("subViews?.activeSubViews") ||
                    source.contains("subViews.activeSubViewFlow(") ||
                    source.contains("subViews?.activeSubViewFlow("),
            )
            assertTrue(
                "$consumerFile must consume ScreenSubViewRegistry.SCREEN_$key",
                source.contains("ScreenSubViewRegistry.SCREEN_$key"),
            )
        }

        // Verify duplicate local tab bars are removed on the 4 migrated screens
        val infoScreens = sourceCache.getValue("app/linkpoint/viewer/ui/InventoryScreen.kt")
        assertFalse("InventoryScreen must not render duplicate local PrimaryTabRow", infoScreens.contains("inventory_tab_row"))

        val blockedListScreen = sourceCache.getValue("app/linkpoint/viewer/ui/BlockedListScreen.kt")
        assertFalse("BlockedListScreen must not render duplicate local BlockFilter chips", blockedListScreen.contains("blocked_filter_"))

        val parcelScreen = sourceCache.getValue("app/linkpoint/viewer/ui/ParcelAdminScreen.kt")
        assertFalse("ParcelAdminScreen must not render duplicate local ParcelAdminTab chips", parcelScreen.contains("parcel_tab_general"))

        val gridSearchScreen = sourceCache.getValue("app/linkpoint/viewer/ui/GridSearchScreen.kt")
        assertFalse("GridSearchScreen must not render duplicate local GridSearchTab chips", gridSearchScreen.contains("grid_search_tab_"))

        val soundScreen = sourceCache.getValue("app/linkpoint/viewer/ui/SoundScreen.kt")
        assertFalse("SoundScreen must not render duplicate inline SoundScreenTabStrip", soundScreen.contains("SoundScreenTabStrip("))

        // Verify Root hosts the live Inventory Inbox badge and gates shell bar on hasLiveShellConsumer (excluding WORLD/BUILD)
        val root = listOf(
            "app/linkpoint/viewer/ui/RootHeaderActions.kt",
            "app/linkpoint/viewer/ui/RootSubViewBarHost.kt",
        ).joinToString("\n", transform = ::readAppSource)
        assertTrue("Root must wire live inbox unread badge tag", root.contains("inventory_tab_inbox_badge"))
        assertTrue("Root must gate shell sub-view bar on hasLiveShellConsumer", root.contains("ScreenSubViewRegistry.hasLiveShellConsumer("))
        assertFalse("SCREEN_WORLD must be excluded from top shell bar", ScreenSubViewRegistry.hasLiveShellConsumer(ScreenSubViewRegistry.SCREEN_WORLD))
        assertFalse("SCREEN_BUILD must be excluded from top shell bar", ScreenSubViewRegistry.hasLiveShellConsumer(ScreenSubViewRegistry.SCREEN_BUILD))
    }

    @Test
    fun `transactions and diagnostics sub-view filters separate entries deterministically`() {
        val outgoing = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Merchant",
            isResident = true,
            amount = 50,
            timestampMs = 1_000L,
        )
        val incoming = PaymentNotice(
            id = 2L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Tipper",
            isResident = true,
            amount = 25,
            timestampMs = 2_000L,
        )
        val system = PaymentNotice(
            id = 3L,
            direction = PaymentDirection.SYSTEM,
            status = PaymentStatus.CONFIRMED,
            targetId = null,
            targetName = "Second Life",
            isResident = false,
            amount = 0,
            simulatorMessage = "Balance updated",
            timestampMs = 3_000L,
        )
        val allNotices = listOf(outgoing, incoming, system)
        assertEquals(allNotices, filterTransactionNotices(allNotices, "all"))
        assertEquals(listOf(outgoing, incoming), filterTransactionNotices(allNotices, "payments"))

        assertTrue(matchesDiagnosticsGridProfile("Second Life (Agni)", "agni"))
        assertTrue(matchesDiagnosticsGridProfile("—", "agni"))
        assertFalse(matchesDiagnosticsGridProfile("Second Life Beta (Aditi)", "agni"))
        assertTrue(matchesDiagnosticsGridProfile("Second Life Beta (Aditi)", "aditi"))
        assertFalse(matchesDiagnosticsGridProfile("Second Life (Agni)", "aditi"))
    }

    @Test
    fun `live shell consumer gating includes all wired shell consumers and excludes self-managed or non-shell keys`() {
        val expectedLive = setOf(
            ScreenSubViewRegistry.SCREEN_CHAT,
            ScreenSubViewRegistry.SCREEN_PEOPLE,
            ScreenSubViewRegistry.SCREEN_CONTACTS,
            ScreenSubViewRegistry.SCREEN_RADAR,
            ScreenSubViewRegistry.SCREEN_PROFILE,
            ScreenSubViewRegistry.SCREEN_GROUPS,
            ScreenSubViewRegistry.SCREEN_NOTICES,
            ScreenSubViewRegistry.SCREEN_TELEPORT,
            ScreenSubViewRegistry.SCREEN_MAP,
            ScreenSubViewRegistry.SCREEN_INVENTORY,
            ScreenSubViewRegistry.SCREEN_OUTFITS,
            ScreenSubViewRegistry.SCREEN_OBJECTS,
            ScreenSubViewRegistry.SCREEN_PARCEL,
            ScreenSubViewRegistry.SCREEN_TRANSACTIONS,
            ScreenSubViewRegistry.SCREEN_MUTE_LIST,
            ScreenSubViewRegistry.SCREEN_SEARCH,
            ScreenSubViewRegistry.SCREEN_SETTINGS,
            ScreenSubViewRegistry.SCREEN_CACHE,
            ScreenSubViewRegistry.SCREEN_DIAGNOSTICS,
            ScreenSubViewRegistry.SCREEN_OFFLINE_GRID,
            ScreenSubViewRegistry.SCREEN_GRID_CONSOLE,
            ScreenSubViewRegistry.SCREEN_CALENDAR,
            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST,
            ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES,
            ScreenSubViewRegistry.SCREEN_SOUND,
            ScreenSubViewRegistry.SCREEN_DESTINATIONS,
            ScreenSubViewRegistry.SCREEN_GESTURES,
        )
        assertEquals(expectedLive, ScreenSubViewRegistry.LIVE_SHELL_SCREENS)

        for (liveKey in expectedLive) {
            assertTrue("$liveKey must be a live shell consumer", ScreenSubViewRegistry.hasLiveShellConsumer(liveKey))
            assertTrue(
                "$liveKey must match case-insensitively",
                ScreenSubViewRegistry.hasLiveShellConsumer(liveKey.lowercase()),
            )
            assertTrue("$liveKey must remain in CSUB", !ScreenSubViewRegistry.CSUB[liveKey].isNullOrEmpty())
        }

        val excludedKeys = listOf(
            ScreenSubViewRegistry.SCREEN_WORLD,
            ScreenSubViewRegistry.SCREEN_BUILD,
        )
        for (excludedKey in excludedKeys) {
            assertFalse(
                "$excludedKey must NOT render a shell or LCARS spine sub-view bar",
                ScreenSubViewRegistry.hasLiveShellConsumer(excludedKey),
            )
        }
        assertFalse(ScreenSubViewRegistry.hasLiveShellConsumer(null))
        assertFalse(ScreenSubViewRegistry.hasLiveShellConsumer("UNKNOWN"))
    }

    @Test
    fun `resolveSplitCockpitSubViewKey maps live panes and hides bar for non-live panes`() {
        assertEquals(
            ScreenSubViewRegistry.SCREEN_CHAT,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.CHAT),
        )
        assertNull(resolveSplitCockpitSubViewKey(SplitCockpitPane.PEOPLE, null))
        for (tab in PeopleHubTab.entries) {
            assertNull(resolveSplitCockpitSubViewKey(SplitCockpitPane.PEOPLE, tab.name))
        }
        assertEquals(
            ScreenSubViewRegistry.SCREEN_INVENTORY,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.INVENTORY),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_MAP,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.MAP),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_SEARCH,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.SEARCH),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_OUTFITS,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.OUTFITS),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_OBJECTS,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.OBJECTS),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_PARCEL,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.PARCEL),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_SOUND,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.SOUND),
        )

        val nonLivePanes = listOf(
            SplitCockpitPane.PEOPLE,
        )
        for (pane in nonLivePanes) {
            val resolved = resolveSplitCockpitSubViewKey(pane)
            assertNull("Pane $pane must not resolve a split-cockpit sub-view key", resolved)
            assertFalse(ScreenSubViewRegistry.hasLiveShellConsumer(resolved))
        }

        // Verify every live split-cockpit key is accepted by hasLiveShellConsumer
        for (pane in listOf(
            SplitCockpitPane.CHAT,
            SplitCockpitPane.INVENTORY,
            SplitCockpitPane.MAP,
            SplitCockpitPane.SEARCH,
            SplitCockpitPane.OUTFITS,
            SplitCockpitPane.OBJECTS,
            SplitCockpitPane.PARCEL,
            SplitCockpitPane.SOUND,
        )) {
            val resolved = resolveSplitCockpitSubViewKey(pane)
            assertTrue("Pane $pane must resolve a live consumer key", ScreenSubViewRegistry.hasLiveShellConsumer(resolved))
        }

        // Verify Outfits <-> Appearance round-trip in the shared registry
        val registry = ScreenSubViewRegistry()
        assertEquals("outfits", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
        assertEquals("appearance", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
        registry.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
        assertEquals("outfits", registry.activeSubView(ScreenSubViewRegistry.SCREEN_OUTFITS))
    }

    @Test
    fun `experience permission TalkBack accessibility strings resolve and localize across locales`() {
        val baseContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val title = "Welcome Hub"
        val owner = "Governor Linden"

        fun localizedContext(locale: Locale): Context {
            val config = Configuration(baseContext.resources.configuration)
            config.setLocale(locale)
            return baseContext.createConfigurationContext(config)
        }

        val enContext = localizedContext(Locale.US)
        val enExplanation = enContext.getString(R.string.system_dialog_experience_permission_explanation)
        val enAnnouncement = enContext.getString(
            R.string.system_dialog_experience_permission_announcement,
            title,
            owner,
            enExplanation,
        )
        val enAllow = enContext.getString(R.string.system_dialog_experience_allow_cd, title, owner)
        val enIgnore = enContext.getString(R.string.system_dialog_experience_ignore_cd, title, owner)
        val enBlock = enContext.getString(R.string.system_dialog_experience_block_cd, title, owner)

        assertTrue(title in enAnnouncement)
        assertTrue(owner in enAnnouncement)
        assertTrue(enExplanation in enAnnouncement)
        assertEquals("Allow Experience $title (Owner: $owner)", enAllow)
        assertEquals("Ignore Experience $title (Owner: $owner)", enIgnore)
        assertEquals("Block Experience $title (Owner: $owner)", enBlock)

        val localizedLocales = listOf(
            Locale.forLanguageTag("ar"),
            Locale.GERMAN,
            Locale.forLanguageTag("es"),
            Locale.FRENCH,
            Locale.ITALIAN,
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.forLanguageTag("pt-BR"),
            Locale.forLanguageTag("ru"),
            Locale.SIMPLIFIED_CHINESE,
        )
        for (locale in localizedLocales) {
            val ctx = localizedContext(locale)
            val explanation = ctx.getString(R.string.system_dialog_experience_permission_explanation)
            val announcement = ctx.getString(
                R.string.system_dialog_experience_permission_announcement,
                title,
                owner,
                explanation,
            )
            val allow = ctx.getString(R.string.system_dialog_experience_allow_cd, title, owner)
            val ignore = ctx.getString(R.string.system_dialog_experience_ignore_cd, title, owner)
            val block = ctx.getString(R.string.system_dialog_experience_block_cd, title, owner)

            assertTrue("Announcement in $locale must contain title", title in announcement)
            assertTrue("Announcement in $locale must contain owner", owner in announcement)
            assertTrue("Announcement in $locale must contain explanation", explanation in announcement)
            assertFalse("Announcement in $locale must be localized", announcement == enAnnouncement)

            assertTrue("Allow CD in $locale must contain title", title in allow)
            assertTrue("Allow CD in $locale must contain owner", owner in allow)
            assertFalse("Allow CD in $locale must be localized", allow == enAllow)

            assertTrue("Ignore CD in $locale must contain title", title in ignore)
            assertTrue("Ignore CD in $locale must contain owner", owner in ignore)
            assertFalse("Ignore CD in $locale must be localized", ignore == enIgnore)

            assertTrue("Block CD in $locale must contain title", title in block)
            assertTrue("Block CD in $locale must contain owner", owner in block)
            assertFalse("Block CD in $locale must be localized", block == enBlock)
        }
    }

    private fun uiSourceRootDir(): File = listOf(
        File("src/main/kotlin/app/linkpoint/viewer/ui"),
        File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
    ).firstOrNull { it.isDirectory }
        ?: error("Could not locate ui source directory from ${File(".").absolutePath}")

    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var inString = false
        while (i < source.length) {
            val c = source[i]
            if (inString) {
                out.append(c)
                if (c == '\\' && i + 1 < source.length) {
                    out.append(source[i + 1])
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
            } else if (c == '/' && i + 1 < source.length && source[i + 1] == '/') {
                i += 2
                while (i < source.length && source[i] != '\n') i++
            } else if (c == '/' && i + 1 < source.length && source[i + 1] == '*') {
                i += 2
                while (i + 1 < source.length && !(source[i] == '*' && source[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(source.length)
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun findBalancedDelimiterEnd(
        source: String,
        openIdx: Int,
        openChar: Char,
        closeChar: Char,
    ): Int {
        var depth = 0
        var idx = openIdx
        var inString = false
        while (idx < source.length) {
            val c = source[idx]
            if (inString) {
                if (c == '\\' && idx + 1 < source.length) {
                    idx += 2
                    continue
                }
                if (c == '"') inString = false
                idx++
                continue
            }
            when (c) {
                '"' -> inString = true

                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return idx + 1
                }
            }
            idx++
        }
        return source.length
    }

    private fun stripApprovedSegmentedCalls(source: String): String {
        val approvedCallRegex = Regex("""\b(?:ThemedSegmentedSelector|ThemedSegmentedSubViewBar)\s*\(""")
        val sb = StringBuilder(source.length)
        var cursor = 0
        for (match in generateSequence(approvedCallRegex.find(source)) { it.next() }) {
            if (match.range.first < cursor) continue
            sb.append(source, cursor, match.range.first)
            cursor = findBalancedDelimiterEnd(source, match.range.last, '(', ')')
        }
        if (cursor < source.length) {
            sb.append(source, cursor, source.length)
        }
        return sb.toString()
    }

    private fun hasThemedSegmentedSelectorCall(source: String): Boolean = THEMED_SEGMENTED_SELECTOR_REGEX.find(stripKotlinComments(source)) != null

    private fun hasCustomRoleTabCall(source: String): Boolean {
        val stripped = stripApprovedSegmentedCalls(stripKotlinComments(source))
        return ROLE_TAB_REGEX.find(stripped) != null
    }

    private fun hasBorderedRoleRadioButtonCall(source: String): Boolean {
        val code = stripKotlinComments(source)
        if (ROLE_RADIO_REGEX.find(code) == null) return false
        return generateSequence(CONTAINER_CALL_REGEX.find(code)) { it.next() }.any { match ->
            val paramsEnd = findBalancedDelimiterEnd(code, match.range.last, '(', ')')
            val params = code.slice(match.range.first until paramsEnd)
            val hasRadioInParams = ROLE_RADIO_REGEX.find(params) != null
            val hasBorderInParams = BORDER_TOKEN_REGEX.find(params) != null
            if (hasRadioInParams && hasBorderInParams) {
                return@any true
            }
            var bodyStart = paramsEnd
            while (bodyStart < code.length && code[bodyStart].isWhitespace()) {
                bodyStart++
            }
            if (bodyStart < code.length && code[bodyStart] == '{') {
                val bodyEnd = findBalancedDelimiterEnd(code, bodyStart, '{', '}')
                val body = code.slice(bodyStart until bodyEnd)
                if (body.length <= BORDERED_RADIO_WRAPPER_MAX_CHARS && "ThemedSegmentedSelector(" !in body) {
                    if (hasBorderInParams && ROLE_RADIO_REGEX.find(body) != null) return@any true
                    if (hasRadioInParams && BORDER_TOKEN_REGEX.find(body) != null) return@any true
                }
            }
            false
        }
    }

    private fun findUnapprovedCustomTabStripFiles(
        uiSources: Map<String, String>,
        allowlist: Set<String> = CUSTOM_ROLE_TAB_ALLOWLIST,
    ): List<String> = uiSources.entries
        .sortedBy { it.key }
        .filter { (relPath, source) ->
            relPath !in CUSTOM_ROLE_TAB_COMPONENT_FILES &&
                relPath !in allowlist &&
                hasCustomRoleTabCall(source)
        }
        .map { it.key }

    private fun findUnapprovedBorderedRadioButtonFiles(
        uiSources: Map<String, String>,
        allowlist: Set<String> = BORDERED_ROLE_RADIO_ALLOWLIST,
    ): List<String> = uiSources.entries
        .sortedBy { it.key }
        .filter { (relPath, source) ->
            relPath !in CUSTOM_ROLE_TAB_COMPONENT_FILES &&
                relPath !in allowlist &&
                hasBorderedRoleRadioButtonCall(source)
        }
        .map { it.key }

    private fun hasSelectableGroupChipStripCall(source: String): Boolean {
        val clean = stripKotlinComments(source)
        return SELECTABLE_GROUP_REGEX.findAll(clean).any { match ->
            var parenDepth = 0
            var openParen = -1
            var i = match.range.first - 1
            while (i >= 0) {
                when (clean[i]) {
                    ')' -> parenDepth++

                    '(' -> {
                        if (parenDepth == 0) {
                            openParen = i
                            break
                        }
                        parenDepth--
                    }

                    '{', '}', ';' -> if (parenDepth == 0) break
                }
                i--
            }
            if (openParen < 0) return@any false

            parenDepth = 0
            var closeParen = -1
            i = openParen
            while (i < clean.length) {
                when (clean[i]) {
                    '(' -> parenDepth++

                    ')' -> {
                        parenDepth--
                        if (parenDepth == 0) {
                            closeParen = i
                            break
                        }
                    }
                }
                i++
            }
            if (closeParen < 0) return@any false

            if (THEMED_CHIP_OR_HUD_CHIP_REGEX.containsMatchIn(clean.substring(openParen, closeParen + 1))) {
                return@any true
            }

            var j = closeParen + 1
            while (j < clean.length && clean[j].isWhitespace()) j++
            if (j < clean.length && clean[j] == '{') {
                var braceDepth = 0
                var k = j
                while (k < clean.length) {
                    when (clean[k]) {
                        '{' -> braceDepth++

                        '}' -> {
                            braceDepth--
                            if (braceDepth == 0) break
                        }
                    }
                    k++
                }
                val body = clean.substring(j, (k + 1).coerceAtMost(clean.length))
                if (THEMED_CHIP_OR_HUD_CHIP_REGEX.containsMatchIn(body)) {
                    return@any true
                }
            }
            false
        }
    }

    private fun findUnapprovedSelectableGroupChipStripFiles(
        uiSources: Map<String, String>,
        allowlist: Set<String> = SELECTABLE_GROUP_CHIP_STRIP_ALLOWLIST,
    ): List<String> = uiSources.entries
        .sortedBy { it.key }
        .filter { (relPath, source) ->
            relPath !in CUSTOM_ROLE_TAB_COMPONENT_FILES &&
                relPath !in allowlist &&
                hasSelectableGroupChipStripCall(source)
        }
        .map { it.key }

    private fun findStaleAllowlistEntries(
        uiSources: Map<String, String>,
        allowlist: Set<String>,
        detector: (String) -> Boolean,
    ): List<String> = allowlist
        .sorted()
        .filter { relPath ->
            val source = uiSources[relPath]
            source == null || !detector(source)
        }

    @Test
    fun `migrated dialogs and sheets use ThemedSegmentedSelector and reject unapproved custom Role Tab strips`() {
        val migratedTabFiles = listOf(
            "DefaultCreationPermissionsDialog.kt",
            "InventoryLinkManagerComponents.kt",
            "BuildStudioAlignUi.kt",
            "WorldTouchCockpit.kt",
            "GridSplashPanel.kt",
            "ProfileExtrasTabBar.kt",
            "TerrainSculptStudio.kt",
            "BuildStudioControlRows.kt",
            "ChatEmojiPickerSheet.kt",
            "AppearancePicker.kt",
            "ScriptDebugConsoleSheet.kt",
            "WorldCameraPassthroughOverlay.kt",
            "CommandPaletteSheet.kt",
            "BuildStudioArrayUi.kt",
            "ChatLogHistorySheet.kt",
            "ChatMessagesSection.kt",
            "EepEditorDialog.kt",
            "GroupChatPanels.kt",
            "LoginAuthAndLayoutHelpers.kt",
            "LoginFormSections.kt",
            "LoginModeAndProfileSections.kt",
            "MeshUploadDialog.kt",
            "OfflineBuildStudioInspectorPane.kt",
            "OfflineChatLogsTab.kt",
            "OfflineColladaExportDialog.kt",
            "OfflineCompanionHubScreen.kt",
            "OfflineOutfitsTab.kt",
            "PhototoolsStudioLightRig.kt",
            "PipBoyInventoryTerminal.kt",
            "PostDisconnectChatSheet.kt",
            "VoiceControlsSheet.kt",
            "WorldInlineSubViewOverlay.kt",
            "WorldMapPhotoMemorySheet.kt",
        )
        for (file in migratedTabFiles) {
            assertFalse(
                "$file was migrated to ThemedSegmentedSelector and must not be on the custom Role.Tab allowlist",
                file in CUSTOM_ROLE_TAB_ALLOWLIST,
            )
            val src = readAppSource("app/linkpoint/viewer/ui/$file")
            assertTrue(
                "$file must use ThemedSegmentedSelector",
                hasThemedSegmentedSelectorCall(src),
            )
            assertFalse(
                "$file must not declare custom Role.Tab outside ThemedSegmentedSelector",
                hasCustomRoleTabCall(src),
            )
        }

        val migratedRadioFiles = listOf(
            "SellLandModal.kt",
            "AvatarRenderSettingsScreen.kt",
            "BuildStudioAlignUi.kt",
        )
        for (file in migratedRadioFiles) {
            assertFalse(
                "$file was migrated to ThemedSegmentedSelector and must not be on the bordered Role.RadioButton allowlist",
                file in BORDERED_ROLE_RADIO_ALLOWLIST,
            )
            val src = readAppSource("app/linkpoint/viewer/ui/$file")
            assertTrue(
                "$file must use ThemedSegmentedSelector",
                hasThemedSegmentedSelectorCall(src),
            )
            assertFalse(
                "$file must not declare bordered custom Role.RadioButton strips",
                hasBorderedRoleRadioButtonCall(src),
            )
        }

        val profileSocialSrc = readAppSource("app/linkpoint/viewer/ui/ProfileSocialSheets.kt")
        assertFalse(
            "ProfileSocialSheets.kt group picker rows must not use explicit bordered Role.RadioButton chrome",
            hasBorderedRoleRadioButtonCall(profileSocialSrc),
        )

        val removedHelpers = listOf(
            "InventoryLinkManagerSheet.kt" to "fun SegmentedTabButton(",
            "InventoryLinkManagerComponents.kt" to "fun SegmentedTabButton(",
            "BuildStudioAlignUi.kt" to "fun AlignModeChip(",
            "BuildStudioAlignUi.kt" to "fun AlignAxisButton(",
            "TerrainSculptStudio.kt" to "fun TerrainSegmentButton(",
            "ScriptDebugConsoleSheet.kt" to "fun ScriptDebugTabItem(",
            "WorldCameraPassthroughOverlay.kt" to "fun ArCaptureModeSegment(",
            "SellLandModal.kt" to "fun BuyerScopeChip(",
            "AvatarRenderSettingsScreen.kt" to "fun AvatarRenderSegmentButton(",
        )
        for ((file, signature) in removedHelpers) {
            val src = readAppSource("app/linkpoint/viewer/ui/$file")
            assertFalse(
                "$file must remove custom helper `$signature`",
                signature in src,
            )
        }

        val uiSources = loadAllUiSources()

        val violations = findUnapprovedCustomTabStripFiles(uiSources)
        assertTrue(
            "Unapproved custom Role.Tab strips found (use ThemedSegmentedSelector or ThemedSegmentedSubViewBar): $violations",
            violations.isEmpty(),
        )

        val staleTabAllowlist = findStaleAllowlistEntries(
            uiSources = uiSources,
            allowlist = CUSTOM_ROLE_TAB_ALLOWLIST,
            detector = ::hasCustomRoleTabCall,
        )
        assertTrue(
            "Stale CUSTOM_ROLE_TAB_ALLOWLIST entries no longer trigger the scanner (remove them): $staleTabAllowlist",
            staleTabAllowlist.isEmpty(),
        )

        val radioViolations = findUnapprovedBorderedRadioButtonFiles(uiSources)
        assertTrue(
            "Unapproved bordered Role.RadioButton controls found (use ThemedSegmentedSelector(role = Role.RadioButton) or remove explicit borderStroke): $radioViolations",
            radioViolations.isEmpty(),
        )

        val staleRadioAllowlist = findStaleAllowlistEntries(
            uiSources = uiSources,
            allowlist = BORDERED_ROLE_RADIO_ALLOWLIST,
            detector = ::hasBorderedRoleRadioButtonCall,
        )
        assertTrue(
            "Stale BORDERED_ROLE_RADIO_ALLOWLIST entries no longer trigger the scanner (remove them): $staleRadioAllowlist",
            staleRadioAllowlist.isEmpty(),
        )

        val selectableGroupChipViolations = findUnapprovedSelectableGroupChipStripFiles(uiSources)
        assertTrue(
            "Unapproved selectableGroup() + ThemedChip/ThemedHudChip strips found (use ThemedSegmentedSelector): $selectableGroupChipViolations",
            selectableGroupChipViolations.isEmpty(),
        )

        val staleSelectableGroupChipAllowlist = findStaleAllowlistEntries(
            uiSources = uiSources,
            allowlist = SELECTABLE_GROUP_CHIP_STRIP_ALLOWLIST,
            detector = ::hasSelectableGroupChipStripCall,
        )
        assertTrue(
            "Stale SELECTABLE_GROUP_CHIP_STRIP_ALLOWLIST entries no longer trigger the scanner (remove them): $staleSelectableGroupChipAllowlist",
            staleSelectableGroupChipAllowlist.isEmpty(),
        )
    }

    @Test
    fun `untyped selected ThemedChip calls require explicit role or frozen allowlist`() {
        val repoRoot = KotlinPackageSourceLookup.findRepoRoot()
        val uiSources = linkedMapOf<String, String>()
        for (module in KotlinPackageSourceLookup.androidModules(repoRoot)) {
            val uiRoot = File(repoRoot, "$module/src/main/kotlin/app/linkpoint/viewer/ui")
            if (!uiRoot.isDirectory) continue
            uiRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val relPath = file.relativeTo(uiRoot).invariantSeparatorsPath
                    uiSources[relPath] = file.readText()
                }
        }

        val untypedSelectedChipViolations = findUnapprovedUntypedSelectedThemedChipFiles(uiSources)
        assertTrue(
            "Unapproved ThemedChip(selected = ...) calls omitting an explicit role found (use ThemedRadioChipGroup/Strip/Row/LazyRow, ThemedToggleChip, or pass role = Role.RadioButton/Role.Checkbox): $untypedSelectedChipViolations",
            untypedSelectedChipViolations.isEmpty(),
        )

        val staleUntypedSelectedChipAllowlist = findStaleAllowlistEntries(
            uiSources = uiSources,
            allowlist = UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST,
            detector = ::hasUntypedSelectedThemedChipCall,
        )
        assertTrue(
            "Stale UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST entries no longer trigger the scanner (remove them): $staleUntypedSelectedChipAllowlist",
            staleUntypedSelectedChipAllowlist.isEmpty(),
        )
    }

    private fun hasUntypedSelectedThemedChipCall(source: String): Boolean {
        val clean = stripKotlinComments(source)
        return THEMED_CHIP_CALL_REGEX.findAll(clean).any { match ->
            val openParen = match.range.last
            var depth = 0
            var closeParen = -1
            var i = openParen
            while (i < clean.length) {
                when (clean[i]) {
                    '(' -> depth++

                    ')' -> {
                        depth--
                        if (depth == 0) {
                            closeParen = i
                            break
                        }
                    }
                }
                i++
            }
            if (closeParen < 0) return@any false
            val args = clean.substring(openParen, closeParen + 1)
            CHIP_SELECTED_ARG_REGEX.containsMatchIn(args) &&
                !CHIP_SELECTED_NULL_ARG_REGEX.containsMatchIn(args) &&
                !CHIP_ROLE_ARG_REGEX.containsMatchIn(args)
        }
    }

    private fun findUnapprovedUntypedSelectedThemedChipFiles(
        uiSources: Map<String, String>,
        allowlist: Set<String> = UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST,
    ): List<String> = uiSources.entries
        .sortedBy { it.key }
        .filter { (relPath, source) ->
            relPath !in UNTYPED_SELECTED_THEMED_CHIP_COMPONENT_FILES &&
                relPath !in allowlist &&
                hasUntypedSelectedThemedChipCall(source)
        }
        .map { it.key }

    private fun loadAllUiSources(): Map<String, String> {
        val repoRoot = KotlinPackageSourceLookup.findRepoRoot()
        val sources = linkedMapOf<String, String>()
        for (module in KotlinPackageSourceLookup.androidModules(repoRoot)) {
            val uiRoot = File(repoRoot, "$module/src/main/kotlin/app/linkpoint/viewer/ui")
            if (!uiRoot.isDirectory) continue
            for (file in KotlinPackageSourceLookup.listPackageFiles(module, "app.linkpoint.viewer.ui", includeSubpackages = true, repoRoot = repoRoot)) {
                val relPath = file.relativeTo(uiRoot).invariantSeparatorsPath
                sources[relPath] = file.readText()
            }
        }
        return sources
    }

    private fun loadUiSources(): Map<String, String> {
        val uiRoot = uiSourceRootDir()
        return uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { file ->
                val relPath = file.relativeTo(uiRoot).invariantSeparatorsPath
                relPath to readAppSource("app/linkpoint/viewer/ui/$relPath")
            }
    }

    @Test
    fun `selectableGroup chip strip scanner flags unallowlisted fixtures and detects stale allowlist entries`() {
        val fixtureSources = mapOf(
            "components/ThemedSingleSelectChipGroup.kt" to "ThemedFlowActionRow(Modifier.selectableGroup()) { ThemedChip(label = \"A\", selected = true, onClick = {}) }",
            "OfflineInventoryTab.kt" to "ThemedFlowActionRow(Modifier.selectableGroup()) { ThemedChip(label = \"A\", selected = true, onClick = {}) }",
            "NewFilterDialog.kt" to "ThemedFlowActionRow(modifier = Modifier.fillMaxWidth().selectableGroup()) { ThemedChip(label = \"One\", selected = true, onClick = {}) }",
            "NewHudFilterStrip.kt" to "Row(Modifier.selectableGroup()) { ThemedHudChip(label = \"Hud\", selected = true, onClick = {}) }",
            "CleanSegmentedSheet.kt" to "Row(Modifier.selectableGroup()) { ThemedSegmentedSelector(options = emptyList(), selectedValue = 0, onSelect = {}) }",
            "CommentOnlyChipSheet.kt" to "/* selectableGroup() ThemedChip() */ Row { Text(\"OK\") }",
        )
        val violations = findUnapprovedSelectableGroupChipStripFiles(fixtureSources)
        assertEquals(
            listOf("NewFilterDialog.kt", "NewHudFilterStrip.kt"),
            violations,
        )
        val staleEntries = findStaleAllowlistEntries(
            uiSources = fixtureSources,
            allowlist = setOf("OfflineInventoryTab.kt", "CleanSegmentedSheet.kt", "DeletedLegacyFile.kt"),
            detector = ::hasSelectableGroupChipStripCall,
        )
        assertEquals(
            listOf("CleanSegmentedSheet.kt", "DeletedLegacyFile.kt"),
            staleEntries,
        )
    }

    @Test
    fun `untyped selected ThemedChip scanner flags missing role and detects stale allowlist entries`() {
        val fixtureSources = mapOf(
            "components/ThemedRadioAndToggleChipPrimitives.kt" to "ThemedChip(selected = true, onClick = {}, label = {})",
            "LegacyAllowedSheet.kt" to "ThemedChip(selected = true, onClick = {}, label = {})",
            "NewUntypedPickerSheet.kt" to "ThemedChip(selected = true, onClick = {}, label = { Text(\"Option\") })",
            "ExplicitRadioRoleSheet.kt" to "ThemedChip(selected = true, role = Role.RadioButton, onClick = {}, label = { Text(\"Option\") })",
            "StatelessActionSheet.kt" to "ThemedChip(selected = null, onClick = {}, label = { Text(\"Run\") })",
            "MigratedRadioGroupSheet.kt" to "ThemedRadioChipGroup { RadioChip(selected = true, onClick = {}, label = { Text(\"One\") }) }",
            "MigratedToggleSheet.kt" to "ThemedToggleChip(checked = true, onClick = {}, label = { Text(\"Flag\") })",
            "CommentOnlyUntypedChipSheet.kt" to "/* ThemedChip(selected = true, onClick = {}, label = {}) */ Row {}",
        )
        val violations = findUnapprovedUntypedSelectedThemedChipFiles(
            uiSources = fixtureSources,
            allowlist = setOf("LegacyAllowedSheet.kt"),
        )
        assertEquals(
            listOf("NewUntypedPickerSheet.kt"),
            violations,
        )
        val staleEntries = findStaleAllowlistEntries(
            uiSources = fixtureSources,
            allowlist = setOf("LegacyAllowedSheet.kt", "MigratedRadioGroupSheet.kt", "DeletedPickerSheet.kt"),
            detector = ::hasUntypedSelectedThemedChipCall,
        )
        assertEquals(
            listOf("DeletedPickerSheet.kt", "MigratedRadioGroupSheet.kt"),
            staleEntries,
        )
    }

    @Test
    fun `custom Role Tab scanner flags trailing lambdas, raw containers, and unallowlisted fixtures`() {
        val fixtureSources = mapOf(
            "AltMonitorSheet.kt" to "ThemedSurface(modifier = Modifier.audioClickable(role = Role.Tab)) {}",
            "OfflineInventoryTab.kt" to "ThemedHudChip(label = \"All\", role = Role.Tab, onClick = {})",
            "CommandPaletteSheet.kt" to "ThemedSegmentedSelector(options = emptyList(), selectedValue = 0, onSelect = {}, role = Role.Tab)",
            "NewExampleDialog.kt" to "ThemedHudChip(label = \"Tab\", selected = true, role = Role.Tab, onClick = {})",
            "AnotherCustomSheet.kt" to "ThemedSurface(modifier = Modifier.audioSelectable(selected = true, role = Role.Tab, onClick = {})) {}",
            "TrailingLambdaTabSheet.kt" to "ThemedSurface(role = ThemedSurfaceRole.BADGE) { Box(Modifier.audioClickable(role = Role.Tab) {}) {} }",
            "RawBoxTabSheet.kt" to "Box(modifier = Modifier.audioClickable(role = Role.Tab) {}) { Text(\"Tab\") }",
            "RawColumnTabSheet.kt" to "Column(modifier = Modifier.audioSelectable(selected = true, role = Role.Tab, onClick = {})) { Text(\"Tab\") }",
            "CommentOnlySheet.kt" to "/* Role.Tab in doc comment */ ThemedSegmentedSelector(options = emptyList(), selectedValue = 0, onSelect = {}, role = Role.Tab)",
        )
        val violations = findUnapprovedCustomTabStripFiles(fixtureSources)
        assertEquals(
            listOf(
                "AnotherCustomSheet.kt",
                "NewExampleDialog.kt",
                "RawBoxTabSheet.kt",
                "RawColumnTabSheet.kt",
                "TrailingLambdaTabSheet.kt",
            ),
            violations,
        )
    }

    @Test
    fun `bordered Role RadioButton scanner flags unallowlisted bordered strips and detects stale allowlist entries`() {
        val fixtureSources = mapOf(
            "CleanSegmentedRadioSheet.kt" to "ThemedSegmentedSelector(options = emptyList(), selectedValue = 0, onSelect = {}, role = Role.RadioButton)",
            "BorderedBoxRadioSheet.kt" to "Box(modifier = Modifier.themedBorder(color = cs.primary, shape = shape).audioSelectable(selected = true, role = Role.RadioButton, onClick = {})) {}",
            "BorderedSurfaceRadioSheet.kt" to "ThemedSurface(border = look.borderStroke(color = cs.primary), modifier = Modifier.audioSelectable(selected = true, role = Role.RadioButton, onClick = {})) {}",
            "BorderedWrapperRadioSheet.kt" to "ThemedSurface(borderColor = cs.primary) { Box(Modifier.audioClickable(role = Role.RadioButton) {}) {} }",
            "InviteGroupMemberDialog.kt" to "ThemedSurface(borderColor = cs.outlineVariant, modifier = Modifier.audioSelectable(selected = false, role = Role.RadioButton, onClick = {})) {}",
        )
        val violations = findUnapprovedBorderedRadioButtonFiles(fixtureSources)
        assertEquals(
            listOf(
                "BorderedBoxRadioSheet.kt",
                "BorderedSurfaceRadioSheet.kt",
                "BorderedWrapperRadioSheet.kt",
            ),
            violations,
        )

        val staleTabEntries = findStaleAllowlistEntries(
            uiSources = mapOf(
                "MigratedTabSheet.kt" to "ThemedSegmentedSelector(options = emptyList(), selectedValue = 0, onSelect = {}, role = Role.Tab)",
                "StillLegacyTabSheet.kt" to "ThemedHudChip(label = \"Tab\", role = Role.Tab, onClick = {})",
            ),
            allowlist = setOf("MigratedTabSheet.kt", "StillLegacyTabSheet.kt", "DeletedTabSheet.kt"),
            detector = ::hasCustomRoleTabCall,
        )
        assertEquals(
            listOf("DeletedTabSheet.kt", "MigratedTabSheet.kt"),
            staleTabEntries,
        )

        val staleRadioEntries = findStaleAllowlistEntries(
            uiSources = mapOf(
                "MigratedRadioSheet.kt" to "ThemedSegmentedSelector(options = emptyList(), selectedValue = 0, onSelect = {}, role = Role.RadioButton)",
                "StillBorderedRadioSheet.kt" to "Box(modifier = Modifier.themedBorder(color = cs.primary, shape = shape).audioSelectable(selected = true, role = Role.RadioButton, onClick = {})) {}",
            ),
            allowlist = setOf("MigratedRadioSheet.kt", "StillBorderedRadioSheet.kt"),
            detector = ::hasBorderedRoleRadioButtonCall,
        )
        assertEquals(
            listOf("MigratedRadioSheet.kt"),
            staleRadioEntries,
        )
    }

    private fun findNonHudThemedHudChipFiles(
        uiSources: Map<String, String>,
        approvedHudFiles: Set<String> = APPROVED_FLOATING_HUD_CHIP_FILES,
    ): List<String> {
        val callRegex = Regex("""(?<![A-Za-z0-9_.])ThemedHudChip\s*\(""")
        return uiSources.entries
            .sortedBy { it.key }
            .filter { (relPath, source) ->
                relPath !in approvedHudFiles && callRegex.find(source) != null
            }
            .map { it.key }
    }

    @Test
    fun `non-HUD UI files must not call ThemedHudChip outside approved floating 3D HUD overlays`() {
        val violations = findNonHudThemedHudChipFiles(loadUiSources())
        assertTrue(
            "Non-HUD UI files must use ThemedChip or ThemedSegmentedSelector instead of ThemedHudChip: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun `non-HUD ThemedHudChip scanner rejects synthetic non-HUD fixture and allows approved HUD files`() {
        val fixtureSources = mapOf(
            "WorldHudTopOverlay.kt" to "ThemedHudChip(label = \"Stats\", checked = true, onClick = {})",
            "WorldCamFlyActionCluster.kt" to "ThemedHudChip(label = \"Fly\", selected = false, onClick = {})",
            "GridSearchScreen.kt" to "ThemedChip(label = \"G\", checked = true, onClick = {})",
            "SyntheticSettingsScreen.kt" to "ThemedHudChip(label = \"VSync\", selected = true, role = Role.RadioButton, onClick = {})",
        )
        val violations = findNonHudThemedHudChipFiles(fixtureSources)
        assertEquals(
            listOf("SyntheticSettingsScreen.kt"),
            violations,
        )
    }

    private fun categoryHeaderLayout(): TextLayoutResult {
        val node = composeRule.onNodeWithTag("system_dialog_category_label", useUnmergedTree = true)
        val _ = node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on category label", action.action?.invoke(layouts) == true)
        assertTrue("Expected non-empty TextLayoutResult on category label", layouts.isNotEmpty())
        return layouts.first()
    }

    @Test
    fun `system dialog sheet container renders themed tool panel with LCARS spine, queue badge, 18dp icon, and accent override`() {
        var activePack by mutableStateOf(LayoutPacks.LCARS)
        var accentOverride by mutableStateOf<Color?>(null)
        var queueSize by mutableIntStateOf(1)
        var expectedTitleColor = Color.Unspecified
        var expectedPrimary = Color.Unspecified
        var expectedTertiary = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = activePack,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                expectedPrimary = cs.primary
                expectedTertiary = cs.tertiary
                expectedTitleColor = panelChromeStyle(
                    pack = activePack,
                    accentColor = accentOverride ?: cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    resolvedLook = look,
                ).titleColor
                SystemDialogSheetContainer(
                    categoryLabel = "Scripted Object",
                    icon = LinkpointIcons.System.DebugConsole,
                    queueSize = queueSize,
                    onClose = {},
                    accentColorOverride = accentOverride,
                ) {}
            }
        }
        composeRule.waitForIdle()

        assertTrue("Test palette must distinguish primary and tertiary", expectedPrimary != expectedTertiary)
        val sheetBounds = composeRule.onNodeWithTag("system_dialog_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val lcarsLeadingOffset = headerBounds.left - sheetBounds.left
        assertTrue(
            "Expected LCARS panel spine leading offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $lcarsLeadingOffset",
            lcarsLeadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )
        assertEquals("LCARS title color must follow panelChromeStyle", expectedTitleColor, categoryHeaderLayout().layoutInput.style.color)

        val iconBounds = composeRule.onNodeWithTag("system_dialog_category_icon", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Header icon width must be 18.dp (got ${iconBounds.width})", iconBounds.width in 17.5.dp..18.5.dp)
        assertTrue("Header icon height must be 18.dp (got ${iconBounds.height})", iconBounds.height in 17.5.dp..18.5.dp)
        val _ = composeRule.onNodeWithTag("system_dialog_close", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Queue badge hidden when queueSize == 1, shown when queueSize > 1.
        composeRule.onNodeWithTag("system_dialog_queue_badge", useUnmergedTree = true).assertDoesNotExist()
        queueSize = 3
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("system_dialog_queue_badge", useUnmergedTree = true).assertIsDisplayed()

        // Accent override flows into ThemedToolPanel chrome (HeadStyle.RULE uses accent directly for header title).
        activePack = LayoutPacks.ALL.first { it.look.head == HeadStyle.RULE }
        accentOverride = null
        composeRule.waitForIdle()
        val defaultArtDecoTitleColor = categoryHeaderLayout().layoutInput.style.color
        assertEquals("Art Deco default title color must match panelChromeStyle", expectedTitleColor, defaultArtDecoTitleColor)

        accentOverride = expectedTertiary
        composeRule.waitForIdle()
        val overrideArtDecoTitleColor = categoryHeaderLayout().layoutInput.style.color
        assertEquals("Explicit accentColorOverride must be applied to panel chrome", expectedTitleColor, overrideArtDecoTitleColor)
        assertTrue("Accent override must change Art Deco title color", overrideArtDecoTitleColor != defaultArtDecoTitleColor)

        // Non-LCARS default pack renders without LCARS elbow spine offset.
        accentOverride = null
        activePack = LayoutPacks.DEFAULT
        composeRule.waitForIdle()
        val defaultSheetBounds = composeRule.onNodeWithTag("system_dialog_sheet", useUnmergedTree = true).getBoundsInRoot()
        val defaultHeaderBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(
            "Default pack should not reserve LCARS spine offset (got ${defaultHeaderBounds.left - defaultSheetBounds.left})",
            defaultHeaderBounds.left - defaultSheetBounds.left < 4.dp,
        )
        assertEquals("Default pack title color must match panelChromeStyle", expectedTitleColor, categoryHeaderLayout().layoutInput.style.color)
    }

    @Test
    fun `system dialog metadata box uses LCARS tileShape, calibrates border contrast, and hides when blank`() {
        var metaText by mutableStateOf("   ")
        var highContrast by mutableStateOf(false)
        var capturedTileShape: Shape? = null
        var capturedBorderColor = Color.Unspecified
        var capturedBg = Color.Unspecified
        var capturedChromeFloor = 0.0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                capturedTileShape = look.tileShape
                capturedBg = cs.surfaceContainerLow
                capturedChromeFloor = look.chromeFloor
                capturedBorderColor = resolveSystemDialogMetadataBorderColor(
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerLow = cs.surfaceContainerLow,
                    chromeFloor = look.chromeFloor,
                )
                SystemDialogMetadataBox(text = metaText)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("system_dialog_metadata_box").assertDoesNotExist()

        assertEquals("LCARS metadata box must use 22dp tileShape", RoundedCornerShape(22.dp), capturedTileShape)
        val standardContrast = ColorContrast.contrastRatio(capturedBorderColor, capturedBg)
        assertTrue(
            "Standard contrast dashed border must clear chromeFloor ($capturedChromeFloor), got $standardContrast",
            standardContrast >= capturedChromeFloor - 0.05,
        )

        metaText = "Owner: Governor Linden\nObject: Portal Pad\nExperience ID: 11111111-2222-3333-4444-555555555555"
        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("system_dialog_metadata_box").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(metaText).assertIsDisplayed()
        val highContrastRatio = ColorContrast.contrastRatio(capturedBorderColor, capturedBg)
        assertTrue(
            "High-contrast dashed border must clear chromeFloor ($capturedChromeFloor), got $highContrastRatio",
            highContrastRatio >= capturedChromeFloor - 0.05,
        )
    }

    @Test
    fun `restart, alert, offer, permission, and script sheets render through ThemedToolPanel with LCARS spine and conditional metadata box`() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var sheetKind by mutableStateOf("restart")
        var activePack by mutableStateOf(LayoutPacks.LCARS)
        var scriptOwner by mutableStateOf("Kit Sandalwood")
        var expectedTitleColor = Color.Unspecified
        val expId = UUID.fromString("11111111-2222-3333-4444-555555555555")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = activePack) {
                expectedTitleColor = panelChromeStyle(
                    pack = activePack,
                    accentColor = MaterialTheme.colorScheme.primary,
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography,
                    resolvedLook = LocalLinkpointLook.current,
                ).titleColor
                when (sheetKind) {
                    "restart" -> RegionRestartSheetContent(
                        record = alertRecord(id = "r1", body = "Region will restart in 2 minutes."),
                        restartState = null,
                        landmarks = emptyList(),
                        isConnected = true,
                        reconnectingNotice = null,
                        queueSize = 1,
                        onTeleportToLandmark = {},
                        onTeleportHome = {},
                        onStay = {},
                        onDismiss = {},
                    )

                    "alert_non_modal" -> SimulatorAlertSheetContent(
                        record = alertRecord(id = "a1", body = "Parcel stream updated.").copy(modal = false),
                        queueSize = 1,
                        onDismiss = {},
                    )

                    "offer_inventory" -> OfferSheetContent(
                        host = host,
                        offer = PendingOffer.InventoryOffer(
                            id = UUID.randomUUID(),
                            fromName = "Shop Bot",
                            text = "Sunset Lamp",
                            fromId = UUID.randomUUID(),
                            assetType = 6,
                        ),
                        queueSize = 1,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        reconnectingNotice = null,
                        onDisconnected = {},
                    )

                    "script_perm" -> ScriptPermissionSheetContent(
                        host = host,
                        prompt = ScriptPermissionPrompt(
                            taskId = UUID.randomUUID(),
                            itemId = UUID.randomUUID(),
                            objectName = "Dance Ball",
                            objectOwner = "Owner Name",
                            questions = ScriptPermissionPrompt.PERM_TRIGGER_ANIMATION,
                        ),
                        queueSize = 1,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        reconnectingNotice = null,
                        onDisconnected = {},
                    )

                    "exp_perm" -> ExperiencePermissionSheetContent(
                        host = host,
                        prompt = ExperiencePermissionPrompt(
                            experienceId = expId,
                            objectName = "Portal Pad",
                            experienceName = "Welcome Hub",
                            ownerName = "Governor Linden",
                        ),
                        queueSize = 1,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        reconnectingNotice = null,
                        onDisconnected = {},
                    )

                    "script_dialog" -> ScriptDialogSheetContent(
                        host = host,
                        dialog = ScriptDialog(
                            objectId = UUID.randomUUID(),
                            objectName = "Vendor",
                            ownerName = scriptOwner,
                            message = "Touch a swatch.",
                            channel = -142,
                            imageId = UUID(0, 0),
                            buttons = listOf("Brass"),
                        ),
                        queueSize = 1,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        reconnectingNotice = null,
                        onDisconnected = {},
                    )
                }
            }
        }

        val sheetTagByKind = mapOf(
            "restart" to "region_restart_sheet",
            "alert_non_modal" to "simulator_alert_sheet",
            "offer_inventory" to "pending_offers_banner",
            "script_perm" to "script_permission_banner",
            "exp_perm" to "experience_permission_banner",
            "script_dialog" to "script_dialog_card",
        )
        for (pack in listOf(LayoutPacks.LCARS, LayoutPacks.DEFAULT)) {
            activePack = pack
            for ((kind, sheetTag) in sheetTagByKind) {
                sheetKind = kind
                composeRule.waitForIdle()
                val headerColor = categoryHeaderLayout().layoutInput.style.color
                assertEquals("$kind in ${pack.key} must match panelChromeStyle titleColor", expectedTitleColor, headerColor)
                val sheetBounds = composeRule.onNodeWithTag(sheetTag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                if (pack == LayoutPacks.LCARS) {
                    val spineOffset = headerBounds.left - sheetBounds.left
                    assertTrue(
                        "$kind in LCARS must render LcarsPanelSpine leading offset >= ${LcarsChromeTokens.Default.wideSpineWidth} (got $spineOffset)",
                        spineOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
                    )
                }
                if (kind in setOf("offer_inventory", "script_perm", "exp_perm", "script_dialog")) {
                    val _ = composeRule.onNodeWithTag("system_dialog_metadata_box").assertIsDisplayed()
                }
            }
        }

        scriptOwner = ""
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("system_dialog_metadata_box").assertDoesNotExist()
    }

    @Test
    fun `resolveSystemDialogShellOverlayBottomDp applies dock clearance except trailing book pane and relocated tabletop`() {
        assertEquals(
            70.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = 70.dp,
                leadingPaneBottomDockOnly = false,
                isConstrained = false,
                postureKind = DevicePostureKind.FLAT,
                isRelocatedAboveHinge = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = 0.dp,
                leadingPaneBottomDockOnly = false,
                isConstrained = false,
                postureKind = DevicePostureKind.FLAT,
                isRelocatedAboveHinge = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = (-4).dp,
                leadingPaneBottomDockOnly = false,
                isConstrained = false,
                postureKind = DevicePostureKind.FLAT,
                isRelocatedAboveHinge = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = 70.dp,
                leadingPaneBottomDockOnly = true,
                isConstrained = true,
                postureKind = DevicePostureKind.BOOK,
                isRelocatedAboveHinge = false,
            ),
        )
        assertEquals(
            70.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = 70.dp,
                leadingPaneBottomDockOnly = false,
                isConstrained = true,
                postureKind = DevicePostureKind.BOOK,
                isRelocatedAboveHinge = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = 70.dp,
                leadingPaneBottomDockOnly = false,
                isConstrained = true,
                postureKind = DevicePostureKind.TABLETOP,
                isRelocatedAboveHinge = true,
            ),
        )
        assertEquals(
            70.dp,
            resolveSystemDialogShellOverlayBottomDp(
                shellOverlayBottomDp = 70.dp,
                leadingPaneBottomDockOnly = false,
                isConstrained = true,
                postureKind = DevicePostureKind.TABLETOP,
                isRelocatedAboveHinge = false,
            ),
        )
    }

    @Test
    fun `resolveSystemDialogSheetHeights preserves upper-pane height on below-hinge IME and clears top insets`() {
        // 720dp tabletop with 24dp status bar, hinge at 352..368dp, 340dp IME below hinge (unconsumed = 0dp)
        val tabletop720 = resolveSystemDialogSheetHeights(
            windowHeightDp = 720.dp,
            topSafeInsetDp = 24.dp,
            remainingTopClearanceDp = 24.dp,
            unconsumedBottomInsetDp = 0.dp,
            effectiveShellOverlayBottomDp = 0.dp,
            dragHandleHeightDp = 48.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            paneHeightDp = 352.dp,
        )
        assertEquals(328.dp, tabletop720.outerMaxHeight)
        assertEquals(280.dp, tabletop720.constrainedMaxHeight)

        // 800dp edge-to-edge tabletop with 48dp status bar, hinge at 390..410dp, 220dp IME below hinge
        val tabletop800 = resolveSystemDialogSheetHeights(
            windowHeightDp = 800.dp,
            topSafeInsetDp = 48.dp,
            remainingTopClearanceDp = 48.dp,
            unconsumedBottomInsetDp = 0.dp,
            effectiveShellOverlayBottomDp = 0.dp,
            dragHandleHeightDp = 48.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            paneHeightDp = 390.dp,
        )
        assertEquals(342.dp, tabletop800.outerMaxHeight)
        assertEquals(294.dp, tabletop800.constrainedMaxHeight)

        // Tall IME intruding 52dp above the horizontal hinge still reserves space in the upper pane
        val intrudingIme = resolveSystemDialogSheetHeights(
            windowHeightDp = 720.dp,
            topSafeInsetDp = 24.dp,
            remainingTopClearanceDp = 24.dp,
            unconsumedBottomInsetDp = 52.dp,
            effectiveShellOverlayBottomDp = 0.dp,
            dragHandleHeightDp = 48.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            paneHeightDp = 352.dp,
        )
        assertEquals(328.dp, intrudingIme.outerMaxHeight)
        assertEquals(228.dp, intrudingIme.constrainedMaxHeight)

        // Very small pane clamps outerMaxHeight and constrainedMaxHeight safely to 0.dp
        val tinyPane = resolveSystemDialogSheetHeights(
            windowHeightDp = 720.dp,
            topSafeInsetDp = 48.dp,
            remainingTopClearanceDp = 48.dp,
            unconsumedBottomInsetDp = 0.dp,
            effectiveShellOverlayBottomDp = 0.dp,
            dragHandleHeightDp = 48.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            paneHeightDp = 32.dp,
        )
        assertEquals(0.dp, tinyPane.outerMaxHeight)
        assertEquals(0.dp, tinyPane.constrainedMaxHeight)

        // Lower-pane TABLETOP (non-relocated, remainingTopClearance = 0dp) preserves bottom clearance
        val lowerPane = resolveSystemDialogSheetHeights(
            windowHeightDp = 800.dp,
            topSafeInsetDp = 48.dp,
            remainingTopClearanceDp = 0.dp,
            unconsumedBottomInsetDp = 24.dp,
            effectiveShellOverlayBottomDp = 70.dp,
            dragHandleHeightDp = 48.dp,
            isConstrained = true,
            postureKind = DevicePostureKind.TABLETOP,
            paneHeightDp = 390.dp,
        )
        assertEquals(390.dp, lowerPane.outerMaxHeight)
        assertEquals(272.dp, lowerPane.constrainedMaxHeight)

        // Unconstrained FLAT posture preserves existing viewport-relative limits
        val flat = resolveSystemDialogSheetHeights(
            windowHeightDp = 800.dp,
            topSafeInsetDp = 24.dp,
            remainingTopClearanceDp = 24.dp,
            unconsumedBottomInsetDp = 48.dp,
            effectiveShellOverlayBottomDp = 0.dp,
            dragHandleHeightDp = 48.dp,
            isConstrained = false,
            postureKind = DevicePostureKind.FLAT,
            paneHeightDp = 800.dp,
        )
        assertEquals(776.dp, flat.outerMaxHeight)
        assertEquals(flat.maxSheetHeight, flat.constrainedMaxHeight)
    }

    companion object {
        private val THEMED_SEGMENTED_SELECTOR_REGEX = Regex("""\bThemedSegmentedSelector\s*\(""")
        private val ROLE_TAB_REGEX = Regex("""\bRole\.Tab\b""")
        private val ROLE_RADIO_REGEX = Regex("""\bRole\.RadioButton\b""")
        private val SELECTABLE_GROUP_REGEX = Regex("""\bselectableGroup\s*\(\s*\)""")
        private val THEMED_CHIP_OR_HUD_CHIP_REGEX = Regex("""\bThemed(?:Hud)?Chip\s*\(""")
        private val THEMED_CHIP_CALL_REGEX = Regex("""\bThemedChip\s*\(""")
        private val CHIP_SELECTED_ARG_REGEX = Regex("""\bselected\s*=""")
        private val CHIP_SELECTED_NULL_ARG_REGEX = Regex("""\bselected\s*=\s*null\b""")
        private val CHIP_ROLE_ARG_REGEX = Regex("""\brole\s*=""")
        private val CONTAINER_CALL_REGEX = Regex("""\b(?:ThemedSurface|Box|Row|Column)\s*\(""")
        private val BORDER_TOKEN_REGEX = Regex("""(?:\b(?:border|borderColor)\s*=|\.\s*(?:themedBorder|border)\s*\(|\bborderStroke\s*\()""")
        private const val BORDERED_RADIO_WRAPPER_MAX_CHARS = 1800

        private val APPROVED_FLOATING_HUD_CHIP_FILES = setOf(
            "components/ThemedHudChip.kt",
            "DesktopCameraHud.kt",
            "DesktopFloatersHost.kt",
            "LookCompareOverlay.kt",
            "McpHudOverlays.kt",
            "ViewportGizmoOverlay.kt",
            "WorldCamFlyActionCluster.kt",
            "WorldHudTopEssentialsChips.kt",
            "WorldHudTopOverlay.kt",
            "WorldHudWayfindingChips.kt",
            "WorldInlineSubViewOverlay.kt",
            "WorldMinimapControlsAndCallouts.kt",
            "WorldMinimapOverlay.kt",
            "WorldScriptDebugAndGyro.kt",
            "WorldStatusBanners.kt",
            "WorldTouchCockpit.kt",
            "WorldZenToggleAndRenderReasons.kt",
            "lens/VisualLensCropOverlay.kt",
            "poser/LiveFaceHudChip.kt",
        )

        private val CUSTOM_ROLE_TAB_COMPONENT_FILES = setOf(
            "ShellChromePrimitives.kt",
            "components/ThemedControls.kt",
            "components/ThemedHairlineChipTab.kt",
            "components/ThemedSegmentedSubViewBar.kt",
            "components/ThemedHudChip.kt",
            "components/ThemedSelectionControls.kt",
            "components/ThemedSingleSelectChipGroup.kt",
        )

        /**
         * Explicit documented allowlist for UI files declaring [androidx.compose.ui.semantics.Role.Tab]
         * outside approved shared components:
         * - Vertical split-pane tabs & axis keypad buttons: `AdaptiveSplitCockpit.kt`, `components/BlockKeypad.kt`
         * - Rich multi-line cards: `AltMonitorSheet.kt`
         * - Single-list filters: `OfflineInventoryTab.kt`
         *
         * Do not add new files here; new multi-tab strips must use `ThemedSegmentedSelector` or `ThemedSegmentedSubViewBar`.
         */
        private val CUSTOM_ROLE_TAB_ALLOWLIST = setOf(
            // Non-horizontal structural tab/keypad layouts
            "AdaptiveSplitCockpit.kt",
            "components/BlockKeypad.kt",
            // Rich multi-line status cards
            "AltMonitorSheet.kt",
            // Single-list filters
            "OfflineInventoryTab.kt",
        )

        /**
         * Frozen shrinking baseline for UI files hosting `ThemedChip` or `ThemedHudChip` inside a
         * `selectableGroup()` container outside approved shared components.
         * Do not add new files here; new single-select option/tab strips must use `ThemedSegmentedSelector`.
         */
        private val SELECTABLE_GROUP_CHIP_STRIP_ALLOWLIST = setOf(
            "AlphaBodyMapSheet.kt",
            "AltAccountSwitcherDialog.kt",
            "AppearancePackSections.kt",
            "ArSpatialInspectorSheet.kt",
            "AssetBlacklistScreen.kt",
            "AssetUploadBulkQueue.kt",
            "AssetUploadPreviewCards.kt",
            "AvatarComplexityComponents.kt",
            "AvatarRenderSettingsScreen.kt",
            "BlockedListScreen.kt",
            "BugReportDiagnosticsSections.kt",
            "BuildStudioBulkContentPermissionsSheet.kt",
            "BuildStudioControlRows.kt",
            "BuildStudioGridControls.kt",
            "BuildStudioLinksetOutliner.kt",
            "BuildStudioMediaSection.kt",
            "BuildStudioScriptRecompileSheet.kt",
            "CacheSettingsSection.kt",
            "ChatIntelligenceUi.kt",
            "CombatSettingsDialog.kt",
            "ConnectionSettingsPanel.kt",
            "ControllerMappingDiagram.kt",
            "ControlsSettingsScreen.kt",
            "DeveloperSettingsScreen.kt",
            "EstateAdminTabs.kt",
            "EstatePathfindingTab.kt",
            "ExperiencesScreen.kt",
            "FavoriteWearablesTab.kt",
            "GraphicsSettingsTabs.kt",
            "GridSearchFiltersSection.kt",
            "GroupBulkTriageComponents.kt",
            "GroupListSortFilter.kt",
            "GroupNotificationRulesSheet.kt",
            "GroupsNoticesDigestSubView.kt",
            "GroupsRolesSubView.kt",
            "HudOverlayLayoutControls.kt",
            "HudToolbarToyboxSheet.kt",
            "InspectAvatarAttachmentsSheet.kt",
            "InventoryLinkManagerTabs.kt",
            "InventoryTexturePreviewDialog.kt",
            "LandExperiencesPanel.kt",
            "LindenPaymentModalSections.kt",
            "LindenSpendGuardrailUi.kt",
            "LocalMeshManagerSheet.kt",
            "MaxNonImpostorAvatarsControl.kt",
            "McpControlCenterScreen.kt",
            "MeshAssetIntegrityScannerPanel.kt",
            "MeshUploadDialog.kt",
            "MeshUploadStudioCard.kt",
            "MyEnvironmentsPickerSheet.kt",
            "OfflineBuildStudioInspectorPane.kt",
            "OfflineDressingRoomSheet.kt",
            "OfflineInventoryTab.kt",
            "OfflineOutboxUi.kt",
            "OfflineStudioOutboxQueueDialog.kt",
            "OutfitBomDialogs.kt",
            "OutfitColorMatcherUi.kt",
            "ParcelAdminTabs.kt",
            "PhototoolsCameraTab.kt",
            "PhototoolsCaptureTab.kt",
            "PhototoolsEnvironmentTab.kt",
            "PhototoolsLookTab.kt",
            "PhototoolsSnapshotAndVideoSections.kt",
            "PhototoolsStudioLightRig.kt",
            "PoserDrawer.kt",
            "PresenceSettingsDialog.kt",
            "ProfileExtrasPicksAndClassifiedsTabs.kt",
            "ProxySettingsSheet.kt",
            "RecentPeopleScreen.kt",
            "RoleplayStudioUi.kt",
            "RootHeaderActions.kt",
            "SettingsFilterBar.kt",
            "SharedMediaSheet.kt",
            "SnapshotPreviewSections.kt",
            "SoundSpatialAndExplorerSections.kt",
            "SpatialPinSheets.kt",
            "TerrainSculptStudio.kt",
            "TextureConsoleSheet.kt",
            "ViewportGizmoOverlay.kt",
            "VoiceActionCoordinator.kt",
            "VoiceAudioOutputSection.kt",
            "VoiceControlsSheet.kt",
            "WorldActionAvatarComplexitySection.kt",
            "WorldGesturesSoundboardUi.kt",
            "components/PoseStandControlCard.kt",
            "poser/PoseCaptureDialog.kt",
            "poser/PoserPublishDialog.kt",
        )

        /**
         * Explicit shrinking allowlist for UI files declaring bordered [androidx.compose.ui.semantics.Role.RadioButton]
         * controls (vertical list rows, layout-pack preview cards, color swatches, or legacy wrappers).
         * New horizontal option strips must use `ThemedSegmentedSelector(role = Role.RadioButton)`.
         */
        private val BORDERED_ROLE_RADIO_ALLOWLIST = setOf(
            "AppearancePackSections.kt",
            "CommandPaletteSheet.kt",
            "ContactSheetStudioComponents.kt",
            "GraphicsSettingsTabs.kt",
            "InviteGroupMemberDialog.kt",
            "LocalTextureSketchpadDialog.kt",
            "OutfitColorMatcherUi.kt",
            "SpatialPinSheets.kt",
        )

        private val UNTYPED_SELECTED_THEMED_CHIP_COMPONENT_FILES = setOf(
            "components/ThemedChipOverloads.kt",
            "components/ThemedRadioAndToggleChipPrimitives.kt",
            "components/ThemedSelectionControls.kt",
            "components/ThemedSingleSelectChipGroup.kt",
        )

        /**
         * Frozen shrinking baseline for legacy UI files calling `ThemedChip(selected = ...)` without
         * an explicit `role` parameter. Do not add new files here; use `ThemedRadioChipGroup`,
         * `ThemedRadioChipStrip`, `ThemedRadioChipRow`, `ThemedRadioChipLazyRow`,
         * `ThemedToggleChip`, or pass an explicit `role` (`Role.RadioButton` / `Role.Checkbox`).
         */
        private val UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST = setOf(
            "AdaptiveNonWorldSplitHost.kt",
            "AlphaBodyMapSheet.kt",
            "AppearanceEditorTab.kt",
            "AreaSearchFilterSheet.kt",
            "AreaSearchFilterStrip.kt",
            "AssetBlacklistScreen.kt",
            "AvatarComplexityComponents.kt",
            "AvatarRenderSettingsScreen.kt",
            "BatteryThresholdEditor.kt",
            "BlockedListScreen.kt",
            "BomLayerManagerTab.kt",
            "BuildStudioContentsPreflightSection.kt",
            "BuildStudioControlRows.kt",
            "BuildStudioGridControls.kt",
            "BuildStudioLinksetOutliner.kt",
            "BuildStudioMaterialSwatchTray.kt",
            "BuildStudioMediaSection.kt",
            "BuildStudioScriptRecompileSheet.kt",
            "BuildStudioSheet.kt",
            "CacheSettingsSection.kt",
            "CalendarScreen.kt",
            "CameraTextureCaptureDialog.kt",
            "ChatComposerAssistUi.kt",
            "ChatIntelligenceUi.kt",
            "ChatTranslationSettingsSection.kt",
            "CombatSettingsDialog.kt",
            "ControllerMappingDiagram.kt",
            "ControlsSettingsScreen.kt",
            "CrowdThresholdEditor.kt",
            "DebugSettingsScreen.kt",
            "DestinationScreens.kt",
            "DeveloperSettingsScreen.kt",
            "EepCameraLightingCaptureDialog.kt",
            "EstateAdminTabs.kt",
            "EstatePathfindingTab.kt",
            "EstateTerrainTab.kt",
            "ExperiencesScreen.kt",
            "FavoriteWearablesTab.kt",
            "FloorplanEditorDialog.kt",
            "FriendOrContactSetEditor.kt",
            "GesturesScreen.kt",
            "GraphicsSettingsTabs.kt",
            "GridSearchFiltersSection.kt",
            "GroupBulkTriageComponents.kt",
            "GroupDetailItems.kt",
            "GroupListSortFilter.kt",
            "GroupRoleAndBanDialogs.kt",
            "GroupsNoticesDigestSubView.kt",
            "GroupsRolesSubView.kt",
            "GroupsTitlesSubView.kt",
            "Hud2dSnapGridOverlay.kt",
            "HudOverlayLayoutControls.kt",
            "HudPrecisionLoupeOverlay.kt",
            "HudToolbarToyboxSheet.kt",
            "InspectAvatarAttachmentsSheet.kt",
            "InventoryAssetPickerSheet.kt",
            "InventoryBulkPermissionsSheet.kt",
            "InventoryDialogs.kt",
            "InventoryFilterSheet.kt",
            "InventoryGiftBundleComposerSheet.kt",
            "InventoryHeaderAndBreadcrumbs.kt",
            "InventoryLinkManagerTabs.kt",
            "InventoryMediaPreviewSheet.kt",
            "InventorySearchHighlight.kt",
            "InventorySharePickerSheet.kt",
            "LandExperiencesPanel.kt",
            "LandWatchdogLeaseEditors.kt",
            "LindenBudgetAnalyticsUi.kt",
            "LocalMeshManagerSheet.kt",
            "LocalTextureSketchpadDialog.kt",
            "LslPreprocessorEditorUi.kt",
            "LslScriptEditorDialog.kt",
            "LslScriptEditorExperienceStrip.kt",
            "LslScriptEditorToolbars.kt",
            "LslScriptRevisionHistorySheet.kt",
            "MarketplaceListingsView.kt",
            "MaterialEditorCards.kt",
            "McpControlCenterScreen.kt",
            "MediaFilterDialogs.kt",
            "MyEnvironmentsPickerSheet.kt",
            "OfflineBuildStudioContentEditors.kt",
            "OfflineBuildStudioInspectorPane.kt",
            "OfflineBuildStudioInspectorToolbars.kt",
            "OfflineBuildViewportControls.kt",
            "OfflineGridCards.kt",
            "OfflineInventoryTab.kt",
            "OfflineOutboxUi.kt",
            "OfflineStudioOutboxQueueDialog.kt",
            "OutfitBomDialogs.kt",
            "OutfitsStartersSubView.kt",
            "OutfitsWornSubView.kt",
            "ParcelAdminTabs.kt",
            "ParcelBanDurationDialog.kt",
            "PeopleRadarPlotCanvas.kt",
            "PeopleRadarTab.kt",
            "PerformanceDeckScreen.kt",
            "PhototoolsCameraTab.kt",
            "PhototoolsEnvironmentTab.kt",
            "PhototoolsLookTab.kt",
            "PhototoolsScenePresetsStrip.kt",
            "PhototoolsSnapshotAndVideoSections.kt",
            "PhototoolsStudioLightRig.kt",
            "PipBoyInventoryCommandBar.kt",
            "PipBoyInventoryRowsAndControls.kt",
            "PoserDrawer.kt",
            "PoserTargetAvatarPickerSection.kt",
            "PostGroupNoticeDialogContent.kt",
            "PostUnpackTriageSheet.kt",
            "ProfileInventoryTexturePicker.kt",
            "QuickPrefsDrawer.kt",
            "QuickPrefsEditMode.kt",
            "RecentPeopleScreen.kt",
            "RoutineBuilderUi.kt",
            "RoutinesAndRulesScreen.kt",
            "ScheduleWindowEditor.kt",
            "ScriptDebugConsoleSheet.kt",
            "SettingsFilterBar.kt",
            "SharedMediaSheet.kt",
            "ShoppingWishlistDrawer.kt",
            "SnapshotPreviewOutfitCreditsSection.kt",
            "SnapshotPreviewSections.kt",
            "SocialAndRlvaUi.kt",
            "SoundRadarOverlay.kt",
            "SoundSpatialAndExplorerSections.kt",
            "SpatialPinSheets.kt",
            "TeleportScreen.kt",
            "TerrainSculptStudio.kt",
            "TextureConsoleSheet.kt",
            "TransactionsComponents.kt",
            "ViewerUriActionSheets.kt",
            "VoiceActionCoordinator.kt",
            "VoiceControlsSheet.kt",
            "WardrobeLayerPickerSheet.kt",
            "WorldActionAvatarComplexitySection.kt",
            "WorldActionObjectDangerModerationSection.kt",
            "WorldAoDrawer.kt",
            "WorldGesturesSoundboardUi.kt",
            "WorldMapLandmarksPanel.kt",
            "WorldTouchCockpitDriveDeck.kt",
            "components/AccessibleEntityStatusControls.kt",
            "components/BuyLindenSheet.kt",
            "lens/VisualLensSheet.kt",
            "poser/PoseCaptureDialog.kt",
            "poser/PoserPublishDialog.kt",
            "poser/PoserSilhouettePickerSection.kt",
        )
    }
}
