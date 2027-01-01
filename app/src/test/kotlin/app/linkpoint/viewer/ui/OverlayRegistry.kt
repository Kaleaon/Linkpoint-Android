package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.PendingInboundTextShare
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UriGroupInspectorState
import app.linkpoint.viewer.UriParcelInspectorState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.shadows.ShadowDialog
import java.util.UUID

/**
 * The canonical overlay archetypes defined in `linkpoint-design/docs/screen-catalog.json`
 * and mirrored in `app/src/test/resources/screen-catalog.json`.
 */
enum class OverlayArchetype(
    val catalogId: String,
    val displayName: String,
) {
    WORLD_HUD_DRAWER("world-hud-drawer", "World HUD Drawer"),
    CREATIVE_STUDIO_SHEET("creative-studio-sheet", "Creative Studio Sheet"),
    COMMERCE_CONFIRMATION_MODAL("commerce-confirmation-modal", "Commerce Confirmation Modal"),
    CONTENT_READER_SHEET("content-reader-sheet", "Content Reader Sheet"),
    TOP_OVERLAY_NOTIFICATIONS("top-overlay-notifications", "Top Overlay Notifications"),
}

/**
 * Canonical catalog overlay entry mapping one of the 22 `androidOverlays` in
 * `screen-catalog.json` (or the shared `ThemedCommerceConfirmationDialog` shell) to its
 * archetype, source file, deterministic fixture setup, root tag, and composable renderer.
 */
data class CatalogOverlayEntry(
    val catalogId: String,
    val surfaceId: String,
    val displayName: String,
    val archetype: OverlayArchetype,
    val sourceFile: String,
    val rootTag: String,
    val rendersAsDialog: Boolean = false,
    val setup: (TestLinkpointApp) -> Unit = { OverlayFixtureFactory.seedBaseHost(it) },
    val content: @Composable (ViewerHost) -> Unit,
)

/**
 * Declares how a [ConcreteOverlayEntry] provides its production modal/sheet/scroll shell inside
 * [OverlayMatrixHost].
 */
enum class OverlayShellPolicy {
    /**
     * Entry invokes a top-level production overlay composable that mounts its own sheet, dialog,
     * drawer, or deck shell.
     */
    PRODUCTION_SHELL,

    /**
     * Entry wraps a stateless `*Content` composable inside its production `ThemedBottomSheet` or
     * `ThemedToolPanel` scroll wrapper in the test harness.
     */
    WRAPPED_CONTENT_IN_PRODUCTION_SHELL,

    /**
     * Explicit opt-out for an overlay that intentionally renders without a dialog or vertical
     * scroll shell. Requires a non-blank [ConcreteOverlayEntry.shellOptOutReason].
     */
    EXPLICIT_UNWRAPPED_OPT_OUT,
}

/**
 * Concrete overlay entry registering every production `*Dialog(s).kt`, `*Sheet(s).kt`,
 * `*Modal(s).kt`, `*Drawer(s).kt`, standalone `*Host.kt`, and `*Deck.kt` file under
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` for automated layout-invariant verification
 * across form factors, postures, RTL, and font scales.
 */
data class ConcreteOverlayEntry(
    val surfaceId: String,
    val displayName: String,
    val relativeFilePath: String,
    val archetype: OverlayArchetype,
    val composableSymbol: String? = null,
    val variantId: String? = null,
    val catalogId: String? = null,
    val rootTag: String = "concrete_overlay_$surfaceId",
    val rendersAsDialog: Boolean = false,
    val shellPolicy: OverlayShellPolicy = OverlayShellPolicy.PRODUCTION_SHELL,
    val shellOptOutReason: String? = null,
    val setup: (TestLinkpointApp) -> Unit = { OverlayFixtureFactory.seedBaseHost(it) },
    val content: @Composable (ViewerHost) -> Unit,
) {
    /** Scanner key distinguishing multiple embedded overlays inside the same file. */
    val registryKey: String
        get() = composableSymbol?.let { "$relativeFilePath#$it" } ?: relativeFilePath

    /** Unique registration key distinguishing multi-dialog host variants sharing the same composable. */
    val uniqueRegistrationKey: String
        get() = variantId?.let { "$registryKey@$it" } ?: registryKey
}

/**
 * Viewport, posture, font-scale, layout-direction, and keypad-mode configuration used by
 * [OverlayMatrixHost], [CatalogOverlayVisualSnapshotTest], and
 * [OverlayFormFactorMatrixComposeRobolectricTest].
 */
data class OverlayMatrixConfig(
    val name: String,
    val viewportWidthDp: Float,
    val viewportHeightDp: Float,
    val postureKind: DevicePostureKind = DevicePostureKind.FLAT,
    val fontScale: Float = 1.0f,
    val layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    val palette: PaletteDef = Palettes.ALL.first(),
    val layoutPack: LayoutPack = LayoutPacks.DEFAULT,
    val imeBottomDp: Float = 0f,
    val statusBarTopDp: Float = 0f,
    val navigationBarBottomDp: Float = 0f,
    val displayCutoutTopDp: Float = 0f,
    val displayCutoutStartDp: Float = 0f,
    val displayCutoutEndDp: Float = 0f,
    val keypadActive: Boolean = false,
) {
    val hasDispatchedWindowInsets: Boolean
        get() = imeBottomDp > 0f ||
            statusBarTopDp > 0f ||
            navigationBarBottomDp > 0f ||
            displayCutoutTopDp > 0f ||
            displayCutoutStartDp > 0f ||
            displayCutoutEndDp > 0f

    fun buildPostureState(density: Float): WindowPostureState = CatalogScreenRegistry.buildPostureState(
        kind = postureKind,
        viewportWidthPx = (viewportWidthDp * density).toInt(),
        viewportHeightPx = (viewportHeightDp * density).toInt(),
        hingeThicknessPx = (24f * density).toInt(),
    )
}

private val ACTIVE_OVERLAY_KEYPAD_MODE = KeypadModeState(
    hasNoTouchscreen = true,
    hasDpadNavigation = true,
    has12KeyKeyboard = true,
)

/**
 * Shared deterministic host wrapper for rendering overlays in Robolectric layout-invariant and
 * Roborazzi snapshot tests with reduced motion, deterministic posture, font scale, RTL, and
 * optional flip-phone keypad/soft-key support.
 */
@Composable
fun OverlayMatrixHost(
    surfaceId: String,
    config: OverlayMatrixConfig,
    content: @Composable () -> Unit,
) {
    val baseDensity = LocalDensity.current
    val scaledDensity = Density(
        density = baseDensity.density,
        fontScale = config.fontScale,
    )
    val postureState = config.buildPostureState(baseDensity.density)
    val windowLayoutClass = remember(config.viewportWidthDp, config.viewportHeightDp, postureState) {
        classifyWindowLayout(
            widthDp = config.viewportWidthDp,
            heightDp = config.viewportHeightDp,
            posture = postureState,
        )
    }
    // Observe status bar, navigation bar, display cutout, and IME insets so Compose attaches its
    // OnApplyWindowInsetsListener to hostView before synthetic insets are dispatched.
    val _ = WindowInsets.statusBars
    val _ = WindowInsets.navigationBars
    val _ = WindowInsets.displayCutout
    val _ = WindowInsets.ime

    val hostView = LocalView.current
    val statusBarTopPx = with(baseDensity) { config.statusBarTopDp.dp.roundToPx() }
    val navBarBottomPx = with(baseDensity) { config.navigationBarBottomDp.dp.roundToPx() }
    val cutoutTopPx = with(baseDensity) { config.displayCutoutTopDp.dp.roundToPx() }
    val cutoutStartPx = with(baseDensity) { config.displayCutoutStartDp.dp.roundToPx() }
    val cutoutEndPx = with(baseDensity) { config.displayCutoutEndDp.dp.roundToPx() }
    val imeBottomPx = with(baseDensity) { config.imeBottomDp.dp.roundToPx() }
    val hasInsets = config.hasDispatchedWindowInsets
    val syntheticInsets = remember(
        hasInsets,
        statusBarTopPx,
        navBarBottomPx,
        cutoutTopPx,
        cutoutStartPx,
        cutoutEndPx,
        imeBottomPx,
        config.layoutDirection,
    ) {
        if (!hasInsets) {
            null
        } else {
            val cutoutLeftPx = if (config.layoutDirection == LayoutDirection.Rtl) cutoutEndPx else cutoutStartPx
            val cutoutRightPx = if (config.layoutDirection == LayoutDirection.Rtl) cutoutStartPx else cutoutEndPx
            WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBarBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, cutoutTopPx, cutoutRightPx, 0),
                )
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
                .build()
        }
    }
    DisposableEffect(hostView, syntheticInsets) {
        var applyObserverHandle: androidx.compose.runtime.snapshots.ObserverHandle? = null
        if (syntheticInsets != null) {
            var dispatchScheduled = false
            val scheduleDialogDispatch = {
                if (!dispatchScheduled) {
                    dispatchScheduled = true
                    val _ = hostView.post {
                        dispatchScheduled = false
                        dispatchOverlayWindowInsetsToShownDialogs(syntheticInsets)
                    }
                }
            }
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, syntheticInsets)
            dispatchOverlayWindowInsetsToShownDialogs(syntheticInsets)
            scheduleDialogDispatch()
            applyObserverHandle = Snapshot.registerApplyObserver { _, _ ->
                scheduleDialogDispatch()
            }
        }
        onDispose {
            applyObserverHandle?.dispose()
            if (syntheticInsets != null) {
                val cleared = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(hostView, cleared)
                dispatchOverlayWindowInsetsToShownDialogs(cleared)
            }
        }
    }
    if (syntheticInsets != null) {
        SideEffect {
            val _ = hostView.post {
                dispatchOverlayWindowInsetsToShownDialogs(syntheticInsets)
            }
        }
    }

    val softKeyHost = remember(config.keypadActive) {
        if (config.keypadActive) SoftKeyHost() else null
    }
    val hostBody: @Composable () -> Unit = {
        LinkpointTheme(
            palette = config.palette,
            layout = config.layoutPack,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${OverlayRegistry.HOST_ROOT_TAG_PREFIX}$surfaceId"),
                color = MaterialTheme.colorScheme.background,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .let {
                                if (config.imeBottomDp > 0f) {
                                    it
                                        .padding(bottom = config.imeBottomDp.dp)
                                        .consumeWindowInsets(PaddingValues(bottom = config.imeBottomDp.dp))
                                } else {
                                    it
                                }
                            },
                    ) {
                        content()
                    }
                    if (config.imeBottomDp > 0f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(config.imeBottomDp.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                                .testTag("ime_keyboard_scrim"),
                        )
                    }
                }
            }
        }
    }
    CompositionLocalProvider(
        LocalReduceMotionPreference provides true,
        LocalDensity provides scaledDensity,
        LocalLayoutDirection provides config.layoutDirection,
        LocalWindowPosture provides postureState,
        LocalWindowLayoutClass provides windowLayoutClass,
    ) {
        if (config.keypadActive && softKeyHost != null) {
            CompositionLocalProvider(
                LocalKeypadMode provides ACTIVE_OVERLAY_KEYPAD_MODE,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                hostBody()
            }
        } else {
            hostBody()
        }
    }
}

internal fun dispatchOverlayWindowInsetsToShownDialogs(insets: WindowInsetsCompat) {
    for (dialog in ShadowDialog.getShownDialogs()) {
        if (dialog.isShowing) {
            dialog.window?.decorView?.let { decor ->
                val _ = ViewCompat.dispatchApplyWindowInsets(decor, insets)
            }
        }
    }
}

/**
 * Deterministic fixture builders shared across [OverlayRegistry.CATALOG_ENTRIES] and
 * [OverlayRegistry.CONCRETE_ENTRIES]. All UUIDs, timestamps, balances, and strings are pinned so
 * Roborazzi snapshots and layout-invariant runs remain 100% deterministic.
 */
object OverlayFixtureFactory {
    const val BASE_EPOCH_MS: Long = 1_700_000_000_000L

    val SELF_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    val PARTNER_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
    val GROUP_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")
    val PARCEL_ID: UUID = UUID.fromString("44444444-5555-6666-7777-888888888888")
    val OBJECT_ID: UUID = UUID.fromString("55555555-6666-7777-8888-999999999999")
    val SCRIPT_ITEM_ID: UUID = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
    val TEXTURE_ITEM_ID: UUID = UUID.fromString("77777777-8888-9999-aaaa-bbbbbbbbbbbb")
    val LANDMARK_ITEM_ID: UUID = UUID.fromString("88888888-9999-aaaa-bbbb-cccccccccccc")
    val NOTECARD_ITEM_ID: UUID = UUID.fromString("99999999-aaaa-bbbb-cccc-dddddddddddd")
    val ROOT_FOLDER_ID: UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    val OUTFIT_FOLDER_ID: UUID = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")
    val UNPACK_CLOTHING_FOLDER_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000005")
    val UNPACK_OBJECTS_FOLDER_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000006")
    val UNPACK_BODY_PARTS_FOLDER_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000013")
    val UNPACK_TRASH_FOLDER_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000014")
    val UNPACK_RECEIVED_FOLDER_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000050")
    val UNPACK_TRIAGE_FOLDER_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000100")
    val UNPACK_SOURCE_BOX_ITEM_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000201")
    val UNPACK_WEARABLE_ITEM_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000202")
    val UNPACK_LANDMARK_ITEM_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000203")
    val UNPACK_NOTECARD_ITEM_ID: UUID = UUID.fromString("cccccccc-0000-4000-8000-000000000204")

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    fun seedBaseHost(app: TestLinkpointApp) {
        CatalogScreenRegistry.seedConnectedSessionBaseline(app)
        CatalogScreenRegistry.seedChatFixture(app)
        CatalogScreenRegistry.seedFriendsFixture(app)
        CatalogScreenRegistry.seedNearbyFixture(app)
        CatalogScreenRegistry.seedRegionFixture(app)
        CatalogScreenRegistry.seedParcelFixture(app)
    }

    fun seedLocalTexturePickerFixture(app: TestLinkpointApp) {
        seedBaseHost(app)
        val store = app.host.session.localTextures
        for (existing in store.activeEntries.value.toList()) {
            val _ = store.removeTexture(existing.id)
        }
        val solidRgba = ByteArray(4 * 4 * 4) { idx ->
            when (idx % 4) {
                0 -> 0x4C.toByte()
                1 -> 0x8A.toByte()
                2 -> 0xD2.toByte()
                else -> 0xFF.toByte()
            }
        }
        val pngBytes = MinimalRgbaPngCodec.encodePng(solidRgba, width = 4, height = 4)
        val _ = store.register(
            displayName = "Courtyard Stone Diffuse",
            width = 4,
            height = 4,
            rgbaBottomUp = solidRgba,
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        val _ = store.register(
            displayName = "Brass Trim Normal Map",
            width = 4,
            height = 4,
            rgbaBottomUp = solidRgba,
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        val _ = store.register(
            displayName = "Lantern Glass Roughness",
            width = 4,
            height = 4,
            rgbaBottomUp = solidRgba,
            hasAlpha = true,
            pngBytes = pngBytes,
        )
    }

    fun seedProtectedFoldersFixture(app: TestLinkpointApp) {
        seedBaseHost(app)
        val outfitsId = UUID.fromString("dddddddd-0000-4000-8000-000000000001")
        val favoriteWearablesId = UUID.fromString("dddddddd-0000-4000-8000-000000000002")
        val scriptsArchiveId = UUID.fromString("dddddddd-0000-4000-8000-000000000003")
        val folders = linkedMapOf(
            ROOT_FOLDER_ID to InventoryFolder(ROOT_FOLDER_ID, null, "My Inventory", 8, 1),
            outfitsId to InventoryFolder(outfitsId, ROOT_FOLDER_ID, "Signature Outfits", -1, 1),
            favoriteWearablesId to InventoryFolder(favoriteWearablesId, outfitsId, "Mesh Bodies & Heads", -1, 1),
            scriptsArchiveId to InventoryFolder(scriptsArchiveId, ROOT_FOLDER_ID, "Production LSL Scripts", -1, 1),
        )
        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = ROOT_FOLDER_ID,
                folders = folders,
                items = emptyMap(),
                loaded = folders.keys,
                userProtectedFolderIds = setOf(outfitsId, favoriteWearablesId, scriptsArchiveId),
            ),
        )
    }

    fun seedWardrobeLayerPickerFixture(app: TestLinkpointApp) {
        seedBaseHost(app)
        val clothingFolderId = UUID.fromString("eeeeeeee-0000-4000-8000-000000000001")
        val jacketFolderId = UUID.fromString("eeeeeeee-0000-4000-8000-000000000002")
        val folders = linkedMapOf(
            ROOT_FOLDER_ID to InventoryFolder(ROOT_FOLDER_ID, null, "My Inventory", 8, 1),
            clothingFolderId to InventoryFolder(clothingFolderId, ROOT_FOLDER_ID, "Clothing", 5, 1),
            jacketFolderId to InventoryFolder(jacketFolderId, clothingFolderId, "Outerwear", -1, 1),
        )
        val shirtItem = InventoryItem(
            id = UUID.fromString("eeeeeeee-1111-4000-8000-000000000001"),
            parentId = clothingFolderId,
            name = "Ahern Linen Shirt",
            description = "Breathable BoM shirt layer",
            assetId = UUID.fromString("eeeeeeee-2222-4000-8000-000000000001"),
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        val pantsItem = InventoryItem(
            id = UUID.fromString("eeeeeeee-1111-4000-8000-000000000002"),
            parentId = clothingFolderId,
            name = "Explorer Cargo Pants",
            description = "Everyday field pants",
            assetId = UUID.fromString("eeeeeeee-2222-4000-8000-000000000002"),
            assetType = 5,
            invType = 18,
            flags = WearableType.PANTS.code,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        val jacketItem = InventoryItem(
            id = UUID.fromString("eeeeeeee-1111-4000-8000-000000000003"),
            parentId = jacketFolderId,
            name = "Canvas Field Jacket",
            description = "Layered explorer jacket",
            assetId = UUID.fromString("eeeeeeee-2222-4000-8000-000000000003"),
            assetType = 5,
            invType = 18,
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = ROOT_FOLDER_ID,
                folders = folders,
                items = mapOf(
                    clothingFolderId to listOf(shirtItem, pantsItem),
                    jacketFolderId to listOf(jacketItem),
                ),
                loaded = folders.keys,
            ),
        )
    }

    fun seedPersonaStudioFixture(app: TestLinkpointApp) {
        seedBaseHost(app)
        CatalogScreenRegistry.seedInventoryAndOutfitsFixture(app)
        app.host.saveRoleplayPersona(
            RoleplayPersona(
                id = "fixture_persona_aria",
                displayName = "Aria Voss · Archivist",
                outfitFolderName = "Ahern Casual",
                titlerChannel = 42,
                titlerCommand = "title Archivist of Ahern",
            ),
        )
        app.host.saveRoleplayPersona(
            RoleplayPersona(
                id = "fixture_persona_captain",
                displayName = "Captain Vance",
                outfitFolderName = "Grid Explorer",
                titlerChannel = 42,
                titlerCommand = "title Airship Captain",
            ),
        )
    }

    fun seedSimulatorModalAlert(app: TestLinkpointApp) {
        seedBaseHost(app)
        app.host.notificationPresentation.onLiveNotification(
            NotificationRecord(
                id = "overlay_fixture_sim_alert",
                category = NotificationCategory.ALERTS,
                kind = NotificationKind.SIMULATOR_ALERT,
                title = "Region Restart Notice",
                subtitle = "Ahern Estate",
                body = "Ahern will restart in 5 minutes for scheduled maintenance.",
                timestampMs = BASE_EPOCH_MS,
                modal = true,
            ),
        )
    }

    fun seedPendingWebLinkModal(app: TestLinkpointApp) {
        seedBaseHost(app)
        app.host.notificationPresentation.reset()
        app.host.notificationPresentation.onLiveNotification(
            NotificationRecord(
                id = "overlay_fixture_web_link",
                category = NotificationCategory.LINKS,
                kind = NotificationKind.WEB_LINK,
                title = "Open External Link",
                subtitle = "Ahern Info Kiosk",
                body = "View the Ahern welcome guide in your browser.",
                timestampMs = BASE_EPOCH_MS,
                requiresCaution = true,
                url = "https://secondlife.com/destination/ahern",
                host = "secondlife.com",
            ),
        )
    }

    fun seedInboundShareFixture(app: TestLinkpointApp) {
        seedBaseHost(app)
        app.host.pendingInboundTextShare.value = PendingInboundTextShare(
            text = "secondlife://Ahern/128/128/24",
            subject = "Ahern Showcase",
            sourceAppLabel = "Browser",
        )
    }

    fun seedPostUnpackTriageFixture(app: TestLinkpointApp) {
        seedBaseHost(app)
        val folders = linkedMapOf(
            ROOT_FOLDER_ID to InventoryFolder(ROOT_FOLDER_ID, null, "My Inventory", 8, 1),
            UNPACK_CLOTHING_FOLDER_ID to InventoryFolder(UNPACK_CLOTHING_FOLDER_ID, ROOT_FOLDER_ID, "Clothing", 5, 1),
            UNPACK_OBJECTS_FOLDER_ID to InventoryFolder(UNPACK_OBJECTS_FOLDER_ID, ROOT_FOLDER_ID, "Objects", 6, 1),
            UNPACK_BODY_PARTS_FOLDER_ID to InventoryFolder(UNPACK_BODY_PARTS_FOLDER_ID, ROOT_FOLDER_ID, "Body Parts", 13, 1),
            UNPACK_TRASH_FOLDER_ID to InventoryFolder(UNPACK_TRASH_FOLDER_ID, ROOT_FOLDER_ID, "Trash", 14, 1),
            UNPACK_RECEIVED_FOLDER_ID to InventoryFolder(UNPACK_RECEIVED_FOLDER_ID, ROOT_FOLDER_ID, "Received Items", 50, 1),
            UNPACK_TRIAGE_FOLDER_ID to InventoryFolder(
                UNPACK_TRIAGE_FOLDER_ID,
                UNPACK_RECEIVED_FOLDER_ID,
                "Ahern Explorer Jacket Box",
                -1,
                1,
            ),
        )
        val wearable = InventoryItem(
            id = UNPACK_WEARABLE_ITEM_ID,
            parentId = UNPACK_TRIAGE_FOLDER_ID,
            name = "Ahern Explorer Jacket",
            description = "Mesh explorer jacket",
            assetId = UNPACK_WEARABLE_ITEM_ID,
            assetType = 5,
            invType = 5,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        val landmark = InventoryItem(
            id = UNPACK_LANDMARK_ITEM_ID,
            parentId = UNPACK_TRIAGE_FOLDER_ID,
            name = "Mainstore Landmark",
            description = "Store landmark",
            assetId = UNPACK_LANDMARK_ITEM_ID,
            assetType = 3,
            invType = 3,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        val notecard = InventoryItem(
            id = UNPACK_NOTECARD_ITEM_ID,
            parentId = UNPACK_TRIAGE_FOLDER_ID,
            name = "Styling Guide",
            description = "Unpack instructions",
            assetId = UNPACK_NOTECARD_ITEM_ID,
            assetType = 7,
            invType = 7,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        val sourceBox = InventoryItem(
            id = UNPACK_SOURCE_BOX_ITEM_ID,
            parentId = UNPACK_RECEIVED_FOLDER_ID,
            name = "Ahern Explorer Jacket Box",
            description = "Original delivery box",
            assetId = UNPACK_SOURCE_BOX_ITEM_ID,
            assetType = 6,
            invType = 6,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = ROOT_FOLDER_ID,
                folders = folders,
                items = linkedMapOf(
                    UNPACK_TRIAGE_FOLDER_ID to listOf(wearable, landmark, notecard),
                    UNPACK_RECEIVED_FOLDER_ID to listOf(sourceBox),
                ),
                loaded = folders.keys.toSet(),
            ),
        )
    }

    fun sampleSimObject(): SimObject = SimObject(
        localId = 1042L,
        fullId = OBJECT_ID,
        position = Vec3(128f, 128f, 24f),
        scale = Vec3(1.5f, 0.8f, 2.2f),
    )

    fun samplePickHit(): PickHit = PickHit(
        obj = sampleSimObject(),
        distance = 4.2f,
        worldPoint = Vec3(128f, 128f, 24f),
        localPoint = Vec3(0f, 0f, 0.5f),
        faceIndex = 0,
        uv = Vec3(0.5f, 0.5f, 0f),
        isAvatar = false,
        fullId = OBJECT_ID,
    )

    fun sampleParcelForSale(): ParcelInfo = ParcelInfo(
        localId = 7,
        name = "Ahern Commons Lot 7",
        description = "Central sandbox parcel near Ahern Welcome Hub with full build rights.",
        areaSqm = 1024,
        ownerId = PARTNER_ID,
        maxPrims = 351,
        totalPrims = 48,
        musicUrl = "",
        mediaUrl = "",
        groupId = GROUP_ID,
        isGroupOwned = false,
        salePrice = 1500,
        authBuyerId = null,
        parcelFlags = ParcelFlags.FOR_SALE,
    )

    fun sampleObjectInspectInfo(): ObjectInspectInfo = ObjectInspectInfo(
        objectId = OBJECT_ID,
        creatorId = PARTNER_ID,
        ownerId = PARTNER_ID,
        groupId = GROUP_ID,
        baseMask = InventoryPermissions.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        saleType = 2,
        salePrice = 250,
        name = "Ahern Plaza Lantern",
        description = "PBR brass lantern with warm flickering script.",
        touchName = "Toggle Light",
        sitName = "Sit",
    )

    fun sampleTextureItem(): InventoryItem = InventoryItem(
        id = TEXTURE_ITEM_ID,
        parentId = ROOT_FOLDER_ID,
        name = "Ahern Courtyard Cobblestone",
        description = "2048x2048 seamless PBR albedo texture",
        assetId = TEXTURE_ITEM_ID,
        assetType = 0,
        invType = 0,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
    )

    fun sampleLandmarkItem(): InventoryItem = InventoryItem(
        id = LANDMARK_ITEM_ID,
        parentId = ROOT_FOLDER_ID,
        name = "Ahern Welcome Hub",
        description = "Central mainland gathering plaza and sandbox.",
        assetId = LANDMARK_ITEM_ID,
        assetType = 3,
        invType = 3,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_ALL,
    )

    fun sampleNotecardItem(): InventoryItem = InventoryItem(
        id = NOTECARD_ITEM_ID,
        parentId = ROOT_FOLDER_ID,
        name = "Welcome Guide",
        description = "New resident tips and landmarks",
        assetId = NOTECARD_ITEM_ID,
        assetType = 7,
        invType = 7,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY,
    )

    fun sampleScriptItem(): InventoryItem = InventoryItem(
        id = SCRIPT_ITEM_ID,
        parentId = ROOT_FOLDER_ID,
        name = "LanternController.lsl",
        description = "Controls lantern warm glow on touch",
        assetId = SCRIPT_ITEM_ID,
        assetType = 10,
        invType = 10,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
    )

    fun sampleTaskScriptItem(): TaskInventoryItem = TaskInventoryItem(
        itemId = SCRIPT_ITEM_ID,
        parentId = OBJECT_ID,
        assetId = SCRIPT_ITEM_ID,
        name = "LanternController.lsl",
        description = "Controls lantern warm glow on touch",
        assetType = 10,
        invType = 10,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        ownerId = SELF_ID,
    )

    fun sampleOutfitFolder(): InventoryFolder = InventoryFolder(
        id = OUTFIT_FOLDER_ID,
        parentId = ROOT_FOLDER_ID,
        name = "Evening Explorer",
        typeDefault = 47,
        version = 1,
    )

    fun sampleGroupNotice(): GroupNotice = GroupNotice(
        id = NOTECARD_ITEM_ID,
        groupId = GROUP_ID,
        groupName = "Ahern Builders Guild",
        senderName = "Maya Linden",
        subject = "Weekend Sandbox Showcase",
        body = "Join us Saturday at 14:00 SLT in Ahern Commons for the PBR lighting showcase and build clinic.",
        timestampMs = BASE_EPOCH_MS,
        hasAttachment = true,
        attachmentAssetType = 3,
        attachmentName = "Showcase Landmark",
    )

    fun sampleScriptDebugState(): ScriptDebugState {
        val entry1 = ScriptDebugEntry(
            id = 1L,
            objectId = OBJECT_ID,
            objectName = "Ahern Plaza Kiosk",
            ownerId = PARTNER_ID,
            position = Vec3(128f, 128f, 24f),
            message = "Script run-time error: llGiveInventory could not find 'Brochure v2'.",
            timestampMs = BASE_EPOCH_MS - 30_000L,
        )
        val entry2 = ScriptDebugEntry(
            id = 2L,
            objectId = OBJECT_ID,
            objectName = "Ahern Plaza Kiosk",
            ownerId = PARTNER_ID,
            position = Vec3(128f, 128f, 24f),
            message = "Listener channel 42 re-registered after region restart.",
            timestampMs = BASE_EPOCH_MS - 5_000L,
        )
        return ScriptDebugState(
            entries = listOf(entry1, entry2),
            groups = listOf(
                ScriptDebugObjectGroup(
                    objectId = OBJECT_ID,
                    objectName = "Ahern Plaza Kiosk",
                    ownerId = PARTNER_ID,
                    position = Vec3(128f, 128f, 24f),
                    entries = listOf(entry1, entry2),
                    unreadCount = 2,
                    lastTimestampMs = entry2.timestampMs,
                ),
            ),
            unreadCount = 2,
        )
    }

    fun seedParcelInspector(app: TestLinkpointApp) {
        seedBaseHost(app)
        app.host.parcelInspectorState.value = UriParcelInspectorState.Loaded(
            ParcelDirectoryInfo(
                parcelId = PARCEL_ID,
                ownerId = PARTNER_ID,
                name = "Ahern Commons Lot 7",
                description = "Public mainland sandbox and community welcome pavilion.",
                actualArea = 1024,
                billableArea = 1024,
                flags = 0,
                globalX = 256_128f,
                globalY = 256_128f,
                globalZ = 24f,
                simName = "Ahern",
                snapshotId = TEXTURE_ITEM_ID,
                dwell = 184.5f,
                salePrice = 1500,
                auctionId = 0,
            ),
        )
    }

    fun seedGroupInspector(app: TestLinkpointApp) {
        seedBaseHost(app)
        app.host.groupInspectorState.value = UriGroupInspectorState.Loaded(
            GroupProfile(
                groupId = GROUP_ID,
                name = "Ahern Builders Guild",
                charter = "Open community for builders, scripters, and photographers exploring Ahern.",
                memberTitle = "Builder",
                founderId = PARTNER_ID,
                insigniaId = TEXTURE_ITEM_ID,
                membershipFee = 0,
                openEnrollment = true,
                memberCount = 412,
                roleCount = 5,
            ),
        )
    }
}

/**
 * Central overlay registry mirroring [CatalogScreenRegistry] for:
 * - All 22 canonical overlays in `screen-catalog.json` ([CATALOG_ENTRIES])
 * - The shared [ThemedCommerceConfirmationDialog] shell ([COMMERCE_CONFIRMATION_SHELL_ENTRY])
 * - All 91 concrete overlay files under `app/src/main/kotlin/app/linkpoint/viewer/ui/`
 *   ([CONCRETE_ENTRIES])
 */
@OptIn(ExperimentalMaterial3Api::class)
object OverlayRegistry {

    const val HOST_ROOT_TAG_PREFIX = "matrix_surface_host_root_"

    /**
     * Standalone snapshot entry for the shared [ThemedCommerceConfirmationDialog] shell so its
     * warning border, adaptive width, and button bar are directly visual-snapshot verified
     * alongside all four concrete commerce flows.
     */
    val COMMERCE_CONFIRMATION_SHELL_ENTRY: CatalogOverlayEntry = CatalogOverlayEntry(
        catalogId = "themed-commerce-confirmation-dialog",
        surfaceId = "themed_commerce_confirmation_dialog",
        displayName = "Commerce Confirmation Shell",
        archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
        sourceFile = "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedCommerceConfirmationDialog.kt",
        rootTag = "overlay_themed_commerce_confirmation_dialog",
        rendersAsDialog = true,
        content = { _ ->
            ThemedCommerceConfirmationDialog(
                title = "Confirm Linden Purchase",
                subtitle = "Ahern Plaza Lantern · L$ 250",
                onDismissRequest = {},
                dismissButton = {
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text("Cancel")
                    }
                },
                confirmButton = {
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.PRIMARY,
                    ) {
                        Text("Pay L$ 250")
                    }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "This Linden Dollar transfer cannot be reversed once confirmed.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "Remaining balance after purchase: L$ 4,000",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )

    /**
     * All 22 canonical overlays from `screen-catalog.json` (synced from
     * `linkpoint-design/docs/screen-catalog.json`).
     */
    /**
     * Primary 22 canonical overlays with committed Roborazzi golden PNGs.
     */
    val PRIMARY_CATALOG_ENTRIES: List<CatalogOverlayEntry> = listOf(
        // --- world-hud-drawer (5) ---
        CatalogOverlayEntry(
            catalogId = "phototools-drawer",
            surfaceId = "phototools_drawer",
            displayName = "Phototools Drawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsDrawer.kt",
            rootTag = "phototools_drawer",
            content = { host ->
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    onClose = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "places-drawer",
            surfaceId = "places_drawer",
            displayName = "Places Drawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/PlacesDrawer.kt",
            rootTag = "places_drawer",
            content = { host ->
                PlacesDrawer(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "poser-drawer",
            surfaceId = "poser_drawer",
            displayName = "Poser Drawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/PoserDrawer.kt",
            rootTag = "poser_drawer",
            content = { host ->
                PoserDrawer(
                    host = host,
                    onClose = {},
                    hasCameraHardwareOverride = false,
                    cameraPermissionGrantedOverride = false,
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "quick-prefs-drawer",
            surfaceId = "quick_prefs_drawer",
            displayName = "Quick Prefs Drawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/QuickPrefsDrawer.kt",
            rootTag = "quick_prefs_drawer",
            content = { host ->
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "world-ao-drawer",
            surfaceId = "world_ao_drawer",
            displayName = "World AO Drawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            sourceFile = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldAoDrawer.kt",
            rootTag = "world_ao_drawer",
            content = { host ->
                WorldAoDrawer(
                    host = host,
                    onClose = {},
                )
            },
        ),

        // --- creative-studio-sheet (6) ---
        CatalogOverlayEntry(
            catalogId = "build-studio-sheet",
            surfaceId = "build_studio_sheet",
            displayName = "Build Studio Sheet",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            sourceFile = "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioSheet.kt",
            rootTag = "build_studio_sheet",
            content = { host ->
                BuildStudioSheet(
                    host = host,
                    selectedObject = OverlayFixtureFactory.sampleSimObject(),
                    onClose = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "body-shape-studio",
            surfaceId = "body_shape_studio",
            displayName = "Body Shape Studio",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            sourceFile = "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/BodyShapeStudio.kt",
            rootTag = "body_shape_studio",
            content = { host ->
                BodyShapeStudioSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "bom-layer-manager",
            surfaceId = "bom_layer_manager",
            displayName = "Bakes on Mesh Layer Manager",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            sourceFile = "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/BomLayerManagerTab.kt",
            rootTag = "bom_layer_manager",
            rendersAsDialog = true,
            content = { host ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    sheetState = sheetState,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    title = "Bakes on Mesh Layers",
                ) {
                    BomLayerManagerTab(
                        host = host,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 520.dp),
                        onBackToOutfits = {},
                    )
                }
            },
        ),
        CatalogOverlayEntry(
            catalogId = "lsl-script-editor",
            surfaceId = "lsl_script_editor",
            displayName = "LSL Script Editor",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/LslScriptEditorDialog.kt",
            rootTag = "lsl_script_editor",
            rendersAsDialog = true,
            content = { host ->
                LslScriptEditorDialog(
                    host = host,
                    inventoryItem = OverlayFixtureFactory.sampleScriptItem(),
                    onDismiss = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "eep-editor-dialog",
            surfaceId = "eep_editor_dialog",
            displayName = "EEP Environment Editor",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            sourceFile = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/EepEditorDialog.kt",
            rootTag = "eep_editor_dialog",
            content = { host ->
                EepEditorDialog(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "custom-theme-studio",
            surfaceId = "custom_theme_studio",
            displayName = "Custom Theme Studio",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            sourceFile = "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/CustomThemeStudioSection.kt",
            rootTag = "custom_theme_studio",
            rendersAsDialog = true,
            content = { _ ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    sheetState = sheetState,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    title = "Custom Theme Studio",
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 520.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        CustomThemeStudioTabContent(
                            draftTheme = CustomTheme(
                                name = "Ahern Midnight",
                                colors = mapOf(
                                    "accent" to "#58A6FF",
                                    "background" to "#0E141B",
                                    "surface" to "#16202A",
                                ),
                            ),
                            fallbackColors = mapOf(
                                "accent" to "#58A6FF",
                                "background" to "#0E141B",
                                "surface" to "#16202A",
                            ),
                            contrastWarnings = emptyList(),
                            errorMessage = null,
                            statusMessage = "3 tokens customized",
                            onDismissError = {},
                            onRenameTheme = {},
                            onSelectToken = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
        ),

        // --- commerce-confirmation-modal (4) ---
        CatalogOverlayEntry(
            catalogId = "buy-land-modal",
            surfaceId = "buy_land_modal",
            displayName = "Buy Land Modal",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            sourceFile = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/BuyLandModal.kt",
            rootTag = "buy_land_modal",
            rendersAsDialog = true,
            content = { host ->
                BuyLandModal(
                    host = host,
                    parcel = OverlayFixtureFactory.sampleParcelForSale(),
                    onDismiss = {},
                    onStatus = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "sell-land-modal",
            surfaceId = "sell_land_modal",
            displayName = "Sell Land Modal",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            sourceFile = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/SellLandModal.kt",
            rootTag = "sell_land_modal",
            rendersAsDialog = true,
            content = { host ->
                SellLandModal(
                    host = host,
                    parcel = OverlayFixtureFactory.sampleParcelForSale(),
                    onDismiss = {},
                    onSubmitSale = { _, _, _ -> },
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "linden-payment-modal",
            surfaceId = "linden_payment_modal",
            displayName = "Linden Payment Modal",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/LindenPaymentModal.kt",
            rootTag = "linden_payment_modal",
            rendersAsDialog = true,
            content = { host ->
                LindenPaymentModal(
                    host = host,
                    target = PaymentTarget.Resident(
                        id = OverlayFixtureFactory.PARTNER_ID,
                        name = "Maya Linden",
                        prefilledAmountLinden = 250,
                        prefilledMemo = "Ahern showcase tip",
                    ),
                    onDismiss = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "object-buy-sheet",
            surfaceId = "object_buy_sheet",
            displayName = "Object Buy Sheet",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/ObjectBuySheet.kt",
            rootTag = "object_buy_sheet",
            rendersAsDialog = true,
            content = { host ->
                ObjectBuySheet(
                    host = host,
                    hit = OverlayFixtureFactory.samplePickHit(),
                    props = OverlayFixtureFactory.sampleObjectInspectInfo(),
                    displayName = "Ahern Plaza Lantern",
                    onDismiss = {},
                    onPurchased = {},
                )
            },
        ),

        // --- content-reader-sheet (7) ---
        CatalogOverlayEntry(
            catalogId = "notecard-viewer-sheet",
            surfaceId = "notecard_viewer_sheet",
            displayName = "Notecard Viewer Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/NotecardReaderSheet.kt",
            rootTag = "notecard_viewer_sheet",
            rendersAsDialog = true,
            content = { _ ->
                NotecardReaderBottomSheet(
                    notecardKey = OverlayFixtureFactory.NOTECARD_ITEM_ID,
                    title = "Welcome to Ahern Commons",
                    loading = false,
                    error = null,
                    body = "Welcome to Ahern Commons!\n\nExplore the central pavilion, test PBR materials in the sandbox, or pick up a landmark to the weekend showcase.",
                    embeddedItems = listOf(
                        NotecardEmbeddedItem(
                            extCharIndex = 0,
                            itemId = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                            name = "Ahern Welcome Hub",
                            description = "Mainland plaza landmark",
                            assetType = 3,
                            invType = 3,
                            assetId = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                        ),
                    ),
                    canEdit = true,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "texture-preview-sheet",
            surfaceId = "texture_preview_sheet",
            displayName = "Texture Preview Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryMediaPreviewSheet.kt",
            rootTag = "texture_preview_sheet",
            rendersAsDialog = true,
            content = { host ->
                InventoryMediaPreviewSheet(
                    item = OverlayFixtureFactory.sampleTextureItem(),
                    inv = host.session.inventory.value,
                    host = host,
                    onDismiss = {},
                    onOpenMoreActions = {},
                    onAddAnimationToAo = {},
                    selfAvatarIdOverride = OverlayFixtureFactory.SELF_ID,
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "landmark-detail-sheet",
            surfaceId = "landmark_detail_sheet",
            displayName = "Landmark Detail Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryLandmarkInspectorSheet.kt",
            rootTag = "landmark_detail_sheet",
            rendersAsDialog = true,
            content = { host ->
                InventoryLandmarkInspectorSheet(
                    landmark = OverlayFixtureFactory.sampleLandmarkItem(),
                    inv = host.session.inventory.value,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = {
                        app.linkpoint.core.tools.LandmarkAssetData(
                            version = 2,
                            regionId = UUID.fromString("00000000-0000-0000-0000-000000000901"),
                            regionHandle = null,
                            gridX = 1000,
                            gridY = 1000,
                            localX = 128f,
                            localY = 128f,
                            localZ = 24f,
                        )
                    },
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "script-output-sheet",
            surfaceId = "script_output_sheet",
            displayName = "Script Output Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/ScriptDebugConsoleSheet.kt",
            rootTag = "script_output_sheet",
            content = { _ ->
                ScriptDebugConsoleSheet(
                    state = OverlayFixtureFactory.sampleScriptDebugState(),
                    selectedObjectId = OverlayFixtureFactory.OBJECT_ID,
                    onSelectObjectTab = {},
                    canInspectObject = { true },
                    onInspectObject = {},
                    onMuteObject = { _, _ -> },
                    onClearObject = {},
                    onClearAll = {},
                    mirrorToLocalChat = false,
                    onToggleMirrorToLocalChat = {},
                    clearOnClose = false,
                    onToggleClearOnClose = {},
                    onClose = {},
                )
            },
        ),
        CatalogOverlayEntry(
            catalogId = "object-inspect-sheet",
            surfaceId = "object_inspect_sheet",
            displayName = "Object Inspect Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/ObjectInspectorCards.kt",
            rootTag = "object_inspect_sheet",
            rendersAsDialog = true,
            content = { _ ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    sheetState = sheetState,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    title = "Ahern Plaza Kiosk",
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ObjectInspectorHeroCard(
                            displayName = "Ahern Plaza Kiosk",
                            objectId = OverlayFixtureFactory.OBJECT_ID,
                            touchLabel = "Touch",
                            payEnabled = true,
                            resetScriptsEnabled = true,
                            derenderEnabled = true,
                            canTeleport = true,
                            canOpenOwnerProfile = true,
                            salePrice = 250,
                            buyEnabled = true,
                            onTouch = {},
                            onPay = {},
                            onResetScripts = {},
                            onDerenderTemporary = {},
                            onDerenderPermanent = {},
                            onTeleport = {},
                            onFocus = {},
                            onOwnerProfile = {},
                            onBuy = {},
                        )
                        ObjectInspectorCategorizedGrid(
                            hit = OverlayFixtureFactory.samplePickHit(),
                            props = null,
                            ownerName = "Maya Linden",
                            creatorName = "Maya Linden",
                            groupName = "Ahern Builders Guild",
                            description = "Welcome hub kiosk with landmark giver and visitor counter",
                            kind = "Primitive Linkset",
                            traits = "Scripted · Phantom",
                            effectiveCostState = null,
                            showWeightsBreakdown = false,
                            onToggleWeightsBreakdown = {},
                            onRefreshCost = null,
                            onEditPermissions = null,
                            compactSingleColumn = false,
                            primCount = 4,
                            scriptCount = 2,
                            mediaDetailsContent = null,
                        )
                    }
                }
            },
        ),
        CatalogOverlayEntry(
            catalogId = "group-notice-reader-sheet",
            surfaceId = "group_notice_reader_sheet",
            displayName = "Group Notice Reader Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/GroupNoticeCard.kt",
            rootTag = "group_notice_reader_sheet",
            rendersAsDialog = true,
            content = { host ->
                val scope = rememberCoroutineScope()
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    sheetState = sheetState,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    title = "Group Notice",
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        GroupNoticeCard(
                            notice = OverlayFixtureFactory.sampleGroupNotice(),
                            host = host,
                            exportScope = scope,
                            showGroupName = true,
                        )
                    }
                }
            },
        ),
        CatalogOverlayEntry(
            catalogId = "parcel-info-sheet",
            surfaceId = "parcel_info_sheet",
            displayName = "Parcel Info Sheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            sourceFile = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/UriParcelInspectorDialog.kt",
            rootTag = "parcel_info_sheet",
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedParcelInspector(it) },
            content = { host ->
                UriParcelInspectorDialog(host = host)
            },
        ),
    )

    /**
     * Extended 16 archetype-backed Android overlays cataloged in `screen-catalog.json`
     * beyond the 22 primary Roborazzi-snapshotted overlays.
     */
    val EXTENDED_CATALOG_ENTRIES: List<CatalogOverlayEntry> by lazy {
        val concreteByPath = CONCRETE_ENTRIES.associateBy { it.relativeFilePath }
        fun fromConcrete(
            catalogId: String,
            displayName: String,
            archetype: OverlayArchetype,
            relativeFilePath: String,
        ): CatalogOverlayEntry {
            val concrete = requireNotNull(concreteByPath[relativeFilePath]) {
                "Missing ConcreteOverlayEntry for extended catalog overlay '$catalogId' ($relativeFilePath)"
            }
            return CatalogOverlayEntry(
                catalogId = catalogId,
                surfaceId = concrete.surfaceId,
                displayName = displayName,
                archetype = archetype,
                sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/$relativeFilePath",
                rootTag = concrete.rootTag,
                rendersAsDialog = concrete.rendersAsDialog,
                setup = concrete.setup,
                content = concrete.content,
            )
        }
        listOf(
            fromConcrete(
                catalogId = "command-palette-sheet",
                displayName = "Command Palette Sheet",
                archetype = OverlayArchetype.WORLD_HUD_DRAWER,
                relativeFilePath = "CommandPaletteSheet.kt",
            ),
            fromConcrete(
                catalogId = "contact-sheet-studio-sheet",
                displayName = "Contact Sheet Studio Sheet",
                archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
                relativeFilePath = "ContactSheetStudioSheet.kt",
            ),
            fromConcrete(
                catalogId = "shared-media-sheet",
                displayName = "Shared Media Sheet",
                archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
                relativeFilePath = "SharedMediaSheet.kt",
            ),
            fromConcrete(
                catalogId = "snapshot-preview-sheet",
                displayName = "Snapshot Preview Sheet",
                archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
                relativeFilePath = "SnapshotPreviewSheet.kt",
            ),
            fromConcrete(
                catalogId = "area-search-filter-sheet",
                displayName = "Area Search Filter Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "AreaSearchFilterSheet.kt",
            ),
            fromConcrete(
                catalogId = "exploration-passport-sheet",
                displayName = "Exploration Passport Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "ExplorationPassportSheet.kt",
            ),
            fromConcrete(
                catalogId = "inbound-share-destination-sheet",
                displayName = "Inbound Share Destination Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "InboundShareDestinationSheet.kt",
            ),
            fromConcrete(
                catalogId = "inventory-bulk-permissions-sheet",
                displayName = "Inventory Bulk Permissions Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "InventoryBulkPermissionsSheet.kt",
            ),
            fromConcrete(
                catalogId = "inventory-create-menu-sheet",
                displayName = "Inventory Create Menu Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "InventoryCreateMenuSheet.kt",
            ),
            fromConcrete(
                catalogId = "inventory-filter-sheet",
                displayName = "Inventory Filter Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "InventoryFilterSheet.kt",
            ),
            CatalogOverlayEntry(
                catalogId = "inventory-gift-bundle-composer-sheet",
                surfaceId = "inventory_gift_bundle_composer_sheet",
                displayName = "Inventory Gift Bundle Composer Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryGiftBundleComposerSheet.kt",
                rootTag = "inventory_gift_bundle_composer_sheet",
                content = { host ->
                    InventoryGiftBundleComposerSheet(
                        targets = emptyList(),
                        inv = host.session.inventory.value,
                        host = host,
                        mutationGate = InventoryMutationGateState(),
                        onDismiss = {},
                        onDeliverySuccess = { _, _ -> },
                    )
                },
            ),
            fromConcrete(
                catalogId = "parcel-status-quick-sheet",
                displayName = "Parcel Status Quick Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "components/ParcelStatusQuickSheet.kt",
            ),
            fromConcrete(
                catalogId = "post-disconnect-chat-sheet",
                displayName = "Post Disconnect Chat Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "PostDisconnectChatSheet.kt",
            ),
            fromConcrete(
                catalogId = "post-unpack-triage-sheet",
                displayName = "Post Unpack Triage Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "PostUnpackTriageSheet.kt",
            ),
            fromConcrete(
                catalogId = "qr-pairing-sheet",
                displayName = "QR Pairing Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "qr/QrPairingSheet.kt",
            ),
            fromConcrete(
                catalogId = "world-map-photo-memory-sheet",
                displayName = "World Map Photo Memory Sheet",
                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                relativeFilePath = "WorldMapPhotoMemorySheet.kt",
            ),
        )
    }

    val CATALOG_ENTRIES: List<CatalogOverlayEntry> by lazy {
        PRIMARY_CATALOG_ENTRIES + EXTENDED_CATALOG_ENTRIES
    }

    val CATALOG_BY_ID: Map<String, CatalogOverlayEntry> by lazy {
        CATALOG_ENTRIES.associateBy { it.catalogId }
    }
    val CATALOG_BY_SURFACE_ID: Map<String, CatalogOverlayEntry> by lazy {
        CATALOG_ENTRIES.associateBy { it.surfaceId }
    }

    /**
     * All 22 primary canonical overlays plus the shared [ThemedCommerceConfirmationDialog] shell,
     * snapshotted by [CatalogOverlayVisualSnapshotTest].
     */
    val SNAPSHOT_ENTRIES: List<CatalogOverlayEntry> = PRIMARY_CATALOG_ENTRIES + COMMERCE_CONFIRMATION_SHELL_ENTRY

    /**
     * All concrete overlay files under `app/src/main/kotlin/app/linkpoint/viewer/ui/`
     * (excluding the 3 shared overlay shell primitives under `components/` and multi-overlay
     * coordinator hosts).
     */
    val CONCRETE_ENTRIES: List<ConcreteOverlayEntry> by lazy {
        buildConcreteOverlayEntries().also { entries ->
            val duplicateSurfaceIds = entries
                .groupingBy { it.surfaceId }
                .eachCount()
                .filterValues { it > 1 }
                .keys
                .sorted()
            require(duplicateSurfaceIds.isEmpty()) {
                "Duplicate surfaceId(s) detected in OverlayRegistry.CONCRETE_ENTRIES: $duplicateSurfaceIds"
            }
        }
    }

    /**
     * Runtime harness safeguard verifying that every `*Sheet(s).kt` entry renders inside a
     * production modal dialog/sheet shell (`isDialog`) or a vertical scroll container
     * (`VerticalScrollAxisRange`) unless explicitly opted out via
     * [OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT].
     */
    fun assertOverlayShellContract(
        composeRule: ComposeTestRule,
        entry: ConcreteOverlayEntry,
    ) {
        if (entry.shellPolicy == OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT) return
        val isSheetFile = entry.relativeFilePath.endsWith("Sheet.kt") ||
            entry.relativeFilePath.endsWith("Sheets.kt")
        if (!isSheetFile) return

        val roots = composeRule.onAllNodes(
            matcher = androidx.compose.ui.test.SemanticsMatcher("any") { true },
            useUnmergedTree = true,
        ).fetchSemanticsNodes(atLeastOneRootRequired = false)

        val hasDialogOrVerticalScroll = roots.any { node ->
            hasDialogOrScrollSemantics(node)
        }
        if (!hasDialogOrVerticalScroll) {
            throw AssertionError(
                "Sheet overlay '${entry.surfaceId}' (${entry.relativeFilePath}) rendered without " +
                    "a modal sheet/dialog root or vertical scroll container. Wrap bare *Content " +
                    "composables in their production ThemedBottomSheet / verticalScroll shell " +
                    "or declare shellPolicy = OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT with " +
                    "a documented shellOptOutReason.",
            )
        }
    }

    private fun hasDialogOrScrollSemantics(node: SemanticsNode): Boolean {
        val config = node.config
        if (SemanticsProperties.IsDialog in config) return true
        if (SemanticsProperties.VerticalScrollAxisRange in config) return true
        return false
    }
}
