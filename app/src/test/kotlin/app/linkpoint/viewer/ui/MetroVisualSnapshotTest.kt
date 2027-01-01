package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.chat.AutoReplaceEdit
import app.linkpoint.core.chat.MentionCandidate
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.QuickReplyToastHost
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import app.linkpoint.viewer.voice.DictationState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ProjectedAvatarSilhouette
import app.linkpoint.viewer.world.shared.ProjectedClearanceSpan
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedMeasurePin
import app.linkpoint.viewer.world.shared.ProjectedMeasureRuler
import app.linkpoint.viewer.world.shared.ProjectedMeasureState
import app.linkpoint.viewer.world.shared.ProjectedTerrainBrushRing
import com.github.takahirom.roborazzi.RoborazziOptions
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone
import java.util.UUID
import android.graphics.Color as AndroidColor

object MetroVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "MetroVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpMetroChatTranscriptDark",
        "compactPhone360dpMetroDropdownOverlayDark",
        "compactPhone360dpMetroDropdownOverlayLight",
        "compactPhone360dpMetroFloatingBannersAndChatAssistDark",
        "compactPhone360dpMetroFloatingBannersAndChatAssistLight",
        "compactPhone360dpMetroGizmoBadgesDark",
        "compactPhone360dpMetroGizmoBadgesLight",
        "compactPhone360dpMetroMoreLiveTilesDark",
        "compactPhone360dpMetroNotificationCenterDark",
        "compactPhone360dpMetroNotificationCenterLight",
        "compactPhone360dpMetroOverlaysDark",
        "compactPhone360dpMetroOverlaysLight",
        "compactPhone360dpMetroPeopleRadarDark",
        "compactPhone360dpMetroPivotSubViewDark",
        "compactPhone360dpMetroShellWorldDark",
        "compactPhone360dpMetroShellWorldLight",
        "compactPhone360dpMetroViewportOverlaysAndToastsDark",
        "compactPhone360dpMetroViewportOverlaysAndToastsLight",
        "compactPhone360dpMetroVisualLensCropOverlayDark",
        "compactPhone360dpMetroVisualLensCropOverlayLight",
        "compactPhone360dpMetroWorldHudDark",
        "compactPhone360dpMetroWorldToolsSheetDark",
        "tablet1024dpMetroDesktopChromeDark",
        "tablet1024dpMetroDesktopChromeLight",
        "tablet1024dpMetroDesktopWorkspaceDark",
        "tablet1024dpMetroDesktopWorkspaceFrutigerAeroPalette",
        "tablet1024dpMetroPlacesDrawerTileGridDark",
        "tablet1024dpMetroTwoPaneSplitDark",
        "tablet1024dpMetroWideRailAndLiveTilesDark",
        "tablet1024dpMetroWideRailAndLiveTilesLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Metro ([LayoutPacks.METRO] /
 * [NavChrome.TOP_PIVOT]) across compact phone (`w360dp-h800dp`) and wide tablet
 * (`w1024dp-h768dp-land`) form factors, covering the 96 dp compact shell chrome,
 * [MoreScreen] Live Tiles, [ThemedSegmentedSubViewBar], live World HUD overlays
 * ([WorldHudTopOverlay] and [WorldCamFlyActionCluster] via [WorldScreenHudTestHost]),
 * live chat transcripts ([TranscriptList]), wide text-only rail, tablet two-pane split
 * ([NonWorldSplitHost]), desktop-mode chrome ([DesktopWorkspaceShell], [DesktopMenuBar],
 * [DesktopTaskbar], [FloaterWindowFrame], and [DesktopCameraHud]), overlay surfaces
 * ([ThemedToolPanel], [ThemedHudSurface], [ThemedDropdownMenu], and [LinkpointSnackbarHost]),
 * [NotificationCenterDrawer] active and alert states, [RadarScreen] rows, [PlacesDrawer] adaptive
 * tile grid, and [WorldToolsMenuSheetContent] flat tiles in dark and light palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, UTC timezone, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a strict 0.2% perceptual diff threshold (`changeThreshold = 0.002f`) so small header,
 *   subtitle, typography, and `3.dp x 20.dp` `section_title_metro_bar` regressions fail
 *   verification on both compact phone (`360x800dp`) and tablet (`1024x768dp`) canvases.
 *   Animated or popup surfaces may define a separate per-surface [RoborazziOptions] constant
 *   only if required.
 *
 * Local commands:
 * - Record / update ONLY Metro golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*MetroVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*MetroVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MetroVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }
    private val lightPalette by lazy { Palettes.ALL.first { it.light } }
    private lateinit var previousTimeZone: TimeZone

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceDeterministicFrames(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        if (settleTimeMs > 0L) {
            composeRule.mainClock.advanceTimeBy(settleTimeMs)
        }
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
        useDialogRootIfPresent: Boolean = false,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = MetroVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = useDialogRootIfPresent,
            roborazziOptions = SNAPSHOT_OPTIONS,
        )
    }

    private fun capturePopupSnapshot(
        frameCount: Int = 6,
        settleTimeMs: Long = 300L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = MetroVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNode(isPopup()),
            invariantRootNode = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode(),
            roborazziOptions = SNAPSHOT_OPTIONS,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val (owner, field) = try {
            session to session.javaClass.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            // Decomposed session state lives on *State delegates.
            session.javaClass.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<T>).value = value
    }

    private fun seedDeterministicLiveTilesHost(host: ViewerHost) {
        host.networkMonitor.setOnlineStatus(true)
        host.setPrivacyShieldManualEnabled(false)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val scope = host.activeAccountKey()
        val outboxItem = (
            host.offlineOutboxStore.enqueueNotecardDraft(
                scope,
                "Trip Note",
                "",
                "See you in world",
            ) as OfflineOutboxResult.Ok
            ).value
        host.pendingOutboxItems.value = listOf(outboxItem)

        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = 1099511628032000L,
            ),
        )
        setSessionFlow(host.session, "_balance", 2450)
        setSessionFlow(host.session, "_unreadNoticeCount", 4)
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "n-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region notice",
                    body = "Restarting soon",
                    timestampMs = 1_700_000_000_001L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "n-2",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builder meetup",
                    body = "Tonight",
                    timestampMs = 1_700_000_000_002L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "n-3",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "System status",
                    body = "All green",
                    timestampMs = 1_700_000_000_003L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )
    }

    @Composable
    private fun MetroThemeFixture(
        light: Boolean,
        content: @Composable () -> Unit,
    ) {
        val palette = if (light) lightPalette else darkPalette
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
        ) {
            LinkpointTheme(palette = palette, layout = LayoutPacks.METRO) {
                content()
            }
        }
    }

    @Composable
    private fun MetroShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        light: Boolean,
        selected: NavDestination,
        title: String = "Welcome Island",
        subtitle: String = "Welcome Island · 128,128",
        balance: String = "L$1,250",
        content: @Composable () -> Unit,
    ) {
        MetroThemeFixture(light = light) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = balance,
                isWide = isWide,
                snack = remember { SnackbarHostState() },
                host = host,
                destinationBadges = mapOf(NavDestination.CHAT to 3),
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
            )
            LinkpointNavChromeShell(
                navChrome = NavChrome.TOP_PIVOT,
                state = state,
                content = content,
            )
        }
    }

    @Composable
    private fun MetroOverlaysFixture(light: Boolean) {
        val snackHostState = remember { SnackbarHostState() }
        MetroThemeFixture(light = light) {
            LaunchedEffect(Unit) {
                val _ = snackHostState.showSnackbar(
                    message = "Landmark saved to Ahern favorites",
                    actionLabel = "Undo",
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedToolPanel(
                        title = "Region Telemetry",
                        subtitle = "Ahern · 128, 128 · 45.0 FPS",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Simulator dilation: 1.00 · Script time: 4.2 ms",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Active avatars: 14 · Parcel audio: Connected",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedHudSurface(
                        showTopStrip = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "METRO HUD STRIP",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Camera: Orbit · Fly: Off · Voice: Ready",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                LinkpointSnackbarHost(
                    hostState = snackHostState,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @Composable
    private fun MetroViewportOverlaysAndToastsFixture(
        light: Boolean,
        host: ViewerHost,
        quickReplyController: QuickReplyToastController,
    ) {
        val macros = remember {
            listOf(
                HudTapMacro(
                    id = "macro-ao-sit",
                    label = "AO Sit",
                    hudKey = HudStableKey.ObjectUuid(CHAT_SENDER_ID),
                    hudLabel = "AO HUD",
                ),
                HudTapMacro(
                    id = "macro-alpha-feet",
                    label = "Alpha: Feet",
                    hudKey = HudStableKey.ObjectUuid(AVATAR_GUIDE_ID),
                    hudLabel = "Body HUD",
                ),
            )
        }
        MetroThemeFixture(light = light) {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(12.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AlertToastHost(
                            host = host,
                            applyTopInsetPadding = false,
                        )
                        QuickReplyToastHost(
                            controller = quickReplyController,
                            onSend = { _, _ -> QuickReplySendResult.Sent },
                            onOpen = {},
                            applyTopInsetPadding = false,
                        )
                        DiagnosticPickModeBanner(
                            onInspectReticle = {},
                            onCancel = {},
                        )
                        WorldFrozenBanner(
                            onResume = {},
                        )
                    }
                    HudMacroStripOverlay(
                        macros = macros,
                        canShowHuds = true,
                        recordModeEnabled = false,
                        onTriggerMacro = {},
                        onToggleRecordMode = {},
                        onCollapse = {},
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }

    @Composable
    private fun MetroFloatingBannersAndChatAssistFixture(light: Boolean) {
        val boomboxId = remember { UUID.fromString("aaaaaaaa-0000-4000-8000-000000000420") }
        val soundBlip = remember {
            SoundRadarBlip(
                id = "sound:boombox",
                kind = SoundRadarBlipKind.OBJECT_SOUND,
                azimuthRad = 0f,
                elevationRad = 0f,
                distanceMeters = 4.5f,
                intensity = 0.72f,
                label = "Plaza Boombox",
                sourceId = boomboxId,
                mixerSourceKey = boomboxId,
                looping = true,
            )
        }
        val griefIncident = remember {
            GriefGuardIncident(
                id = 42L,
                targetId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000421"),
                targetType = AssetBlacklistType.OBJECT,
                offenderName = "Particle Spammer",
                reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
                detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 900, budgetSharePercent = 65),
                timestampMs = FIXED_TIMESTAMP_MS,
                regionName = "Ahern",
                position = Vec3(128f, 128f, 25f),
            )
        }
        val tryOnState = remember {
            TryOnSessionState(
                activeDemoName = "Cyber Jacket Demo",
                triedFolderIds = listOf(UUID.fromString("40000000-0000-4000-8000-000000000001")),
                baseline = TryOnOutfitSnapshot(
                    capturedAtMs = 1_000L,
                    baseOutfitFolderId = null,
                    cofTargetIds = emptySet(),
                    wearableOrderDescriptions = emptyMap(),
                    wearablesBySlot = emptyMap(),
                    attachmentsByItemId = emptyMap(),
                    totalArcScore = 40_000,
                ),
                diff = TryOnOutfitDiff(
                    attachmentDiffs = emptyList(),
                    wearableDiffs = emptyList(),
                    complexity = TryOnComplexitySummary(
                        baselineArc = 40_000,
                        currentArc = 52_000,
                        deltaArc = 12_000,
                        percentDelta = 30,
                    ),
                ),
            )
        }
        val autoReplaceController = remember {
            ChatAutoReplaceController(
                fieldValue = TextFieldValue("on my way "),
                pendingUndo = AutoReplaceEdit(
                    text = "on my way ",
                    cursorPosition = 10,
                    replacementStart = 0,
                    replacementEnd = 9,
                    originalKeyword = "omw",
                    replacementText = "on my way",
                    listName = "Default",
                    originalText = "omw ",
                    originalCursorPosition = 4,
                ),
                onFieldValueChange = {},
                replaceFieldValue = {},
                onUndo = {},
                expandForSend = { it },
                resetTransientState = {},
            )
        }
        val assistController = remember {
            ChatComposerAssistController(
                mentionSuggestions = listOf(
                    MentionCandidate(
                        id = CHAT_SENDER_ID,
                        displayName = "Alice Resident",
                        distanceMeters = 6.0,
                    ),
                ),
                activeMentionQuery = null,
                emojiSuggestions = emptyList(),
                activeEmojiQuery = null,
                hasHistory = false,
                isRecalling = false,
                canRecallPrevious = false,
                canRecallNext = false,
                onFieldValueChange = {},
                handlePreviewKeyEvent = { false },
                onRecallPrevious = {},
                onRecallNext = {},
                onSelectMention = {},
                onSelectEmoji = {},
                onInsertEmoji = {},
                recordSent = {},
            )
        }

        MetroThemeFixture(light = light) {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    WorldCaptureStatusBanner(
                        status = "Saved 360 snapshot",
                        captureInProgress = false,
                        onDismiss = {},
                    )
                    GriefGuardHudBanner(
                        panicShield = GriefPanicShieldState(active = false),
                        griefGuardState = GriefGuardState(
                            incidents = listOf(griefIncident),
                            latestBannerIncident = griefIncident,
                        ),
                        onOpenQuarantineTray = {},
                        onTurnOffPanicShield = {},
                        onUndoIncident = {},
                        onDismissBanner = {},
                    )
                    SafeArrivalHudBanner(
                        safeArrivalState = SafeArrivalOverrideState(
                            active = true,
                            targetRegionName = "Ahern",
                        ),
                        onRestoreNormalVisuals = {},
                    )
                    TryOnFloatingBar(
                        state = tryOnState,
                        onExpandDiff = {},
                        onRevert = {},
                        onKeep = {},
                    )
                    SoundRadarQuickMutePopover(
                        blip = soundBlip,
                        sourceKey = boomboxId,
                        overrides = SoundSourceOverrides(),
                        headerFocusRequester = remember { FocusRequester() },
                        onSetSourceGain = {},
                        onToggleSessionMute = {},
                        onOpenMixer = {},
                        onDismiss = {},
                    )
                    WorldChatDictationStatusBanner(
                        listeningState = DictationState.Listening(
                            partialText = "",
                            voiceMicTemporarilyMuted = false,
                        ),
                    )
                    WorldChatBarBanners(
                        commandError = "Unknown slash command: /foo",
                        autoReplace = autoReplaceController,
                        composerAssist = assistController,
                        replyTranslateEnabled = true,
                        effectiveReplyLanguage = "es",
                        outgoingPreview = OutgoingTranslationPreviewState(
                            translatedText = "Hola desde Ahern",
                            sourceText = "Hello from Ahern",
                        ),
                        onPickLanguage = {},
                        onCloseReplyTranslate = {},
                    )
                }
            }
        }
    }

    @Composable
    private fun MetroGizmoBadgesFixture(light: Boolean) {
        val deltaFlow = remember {
            MutableStateFlow(
                ProjectedGizmoState(
                    active = true,
                    isPoserMode = true,
                    mode = GizmoMode.TRANSLATE,
                    coordFrame = GizmoCoordFrame.WORLD,
                    pivotScreenX = 180f,
                    pivotScreenY = 260f,
                    deltaLabel = "+0.25m X",
                ),
            )
        }
        val terrainBrushFlow = remember {
            MutableStateFlow(
                ProjectedGizmoState(
                    active = true,
                    terrainBrush = ProjectedTerrainBrushRing(
                        centerWorld = Vec3(128f, 128f, 25f),
                        centerScreenX = 180f,
                        centerScreenY = 335f,
                        radiusMeters = 4.0f,
                        outerRingPoints = listOf(140f to 335f, 180f to 315f, 220f to 335f, 180f to 355f),
                        innerRingPoints = listOf(160f to 335f, 180f to 325f, 200f to 335f, 180f to 345f),
                        actionLabel = "Raise",
                    ),
                ),
            )
        }
        val hintFlow = remember {
            MutableStateFlow(
                ProjectedGizmoState(
                    active = true,
                    isPoserMode = false,
                    mode = GizmoMode.MEASURE,
                    coordFrame = GizmoCoordFrame.WORLD,
                    measureState = ProjectedMeasureState(
                        ruler = ProjectedMeasureRuler(
                            pointA = ProjectedMeasurePin(
                                pin = MeasurePinId.POINT_A,
                                worldPoint = Vec3(0f, 0f, 0f),
                                screenX = 180f,
                                screenY = 235f,
                                depth = 5f,
                            ),
                            pointB = null,
                            hasSegment = false,
                            totalMeters = 0f,
                            deltaX = 0f,
                            deltaY = 0f,
                            deltaZ = 0f,
                            midpointScreenX = 180f,
                            midpointScreenY = 235f,
                        ),
                    ),
                ),
            )
        }
        val measureFlow = remember {
            MutableStateFlow(
                ProjectedGizmoState(
                    active = true,
                    isPoserMode = false,
                    mode = GizmoMode.MEASURE,
                    coordFrame = GizmoCoordFrame.WORLD,
                    measureState = ProjectedMeasureState(
                        ruler = ProjectedMeasureRuler(
                            pointA = ProjectedMeasurePin(
                                pin = MeasurePinId.POINT_A,
                                worldPoint = Vec3(0f, 0f, 0f),
                                screenX = 80f,
                                screenY = 345f,
                                depth = 5f,
                            ),
                            pointB = ProjectedMeasurePin(
                                pin = MeasurePinId.POINT_B,
                                worldPoint = Vec3(1.5f, 2.0f, 0f),
                                screenX = 280f,
                                screenY = 345f,
                                depth = 5f,
                            ),
                            hasSegment = true,
                            totalMeters = 2.5f,
                            deltaX = 1.5f,
                            deltaY = 2.0f,
                            deltaZ = 0f,
                            midpointScreenX = 180f,
                            midpointScreenY = 345f,
                        ),
                        clearanceSpans = listOf(
                            ProjectedClearanceSpan(
                                fromLocalId = 1L,
                                toLocalId = 2L,
                                axis = GizmoAxis.Z,
                                gapMeters = 1.85f,
                                startWorld = Vec3(0f, 0f, 0f),
                                endWorld = Vec3(0f, 0f, 1.85f),
                                startScreenX = 100f,
                                startScreenY = 240f,
                                endScreenX = 260f,
                                endScreenY = 240f,
                                midpointScreenX = 180f,
                                midpointScreenY = 240f,
                            ),
                        ),
                        avatarSilhouette = ProjectedAvatarSilhouette(
                            anchorWorld = Vec3(0f, 0f, 0f),
                            heightMeters = 2.0f,
                            shoulderWidthMeters = 0.48f,
                            footScreenX = 110f,
                            footScreenY = 450f,
                            headScreenX = 180f,
                            headScreenY = 440f,
                            shoulderLeftScreenX = 90f,
                            shoulderLeftScreenY = 400f,
                            shoulderRightScreenX = 130f,
                            shoulderRightScreenY = 400f,
                            hipLeftScreenX = 96f,
                            hipLeftScreenY = 425f,
                            hipRightScreenX = 124f,
                            hipRightScreenY = 425f,
                            screenHeightPx = 120f,
                            clearanceInsufficient = true,
                            measuredVerticalClearanceMeters = 1.85f,
                        ),
                        showAvatarSilhouette = true,
                        avatarHeightMeters = 2.0f,
                    ),
                ),
            )
        }

        MetroThemeFixture(light = light) {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.42f),
                    ) {
                        ViewportGizmoOverlay(
                            stateFlow = deltaFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                        ViewportGizmoOverlay(
                            stateFlow = hintFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                        ViewportGizmoOverlay(
                            stateFlow = terrainBrushFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.58f),
                    ) {
                        ViewportGizmoOverlay(
                            stateFlow = measureFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun MetroVisualLensCropOverlayFixture(light: Boolean) {
        val snapshotBitmap = remember {
            createBitmap(360, 800, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this)
                canvas.drawColor(AndroidColor.rgb(28, 44, 62))
                val paint = Paint().apply {
                    color = AndroidColor.rgb(72, 112, 148)
                    style = Paint.Style.FILL
                }
                canvas.drawRect(60f, 220f, 300f, 540f, paint)
            }.asImageBitmap()
        }
        MetroThemeFixture(light = light) {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                VisualLensCropOverlay(
                    snapshotImage = snapshotBitmap,
                    cropRect = NormalizedCropRect(0.18f, 0.28f, 0.82f, 0.66f),
                    onCropChange = {},
                    onConfirmScan = {},
                    onRecapture = {},
                    onCancel = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    @Composable
    private fun MetroDropdownFixture(light: Boolean) {
        MetroThemeFixture(light = light) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(16.dp),
            ) {
                Box {
                    ThemedButton(
                        onClick = {},
                        playInteractionSound = false,
                    ) {
                        Text("Region Actions")
                    }
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Set Home Here") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Copy SLURL") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Region Restart Status") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroShellWorldDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = false,
                light = false,
                selected = NavDestination.WORLD,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "METRO // WORLD VIEWPORT",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Compact phone World view collapses header row and locks top pivot plus bottom app bar to 96 dp.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroShellWorldLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = false,
                light = true,
                selected = NavDestination.WORLD,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "METRO // WORLD VIEWPORT",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Compact phone World view collapses header row and locks top pivot plus bottom app bar to 96 dp.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroMoreLiveTilesDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroPivotSubViewDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        val subViews = listOf(
            SubViewEntry(id = "local", label = "Local Chat", shortLabel = "LOCAL"),
            SubViewEntry(id = "im", label = "Instant Messages", shortLabel = "IM"),
            SubViewEntry(id = "groups", label = "Groups", shortLabel = "GRP"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = false,
                light = false,
                selected = NavDestination.CHAT,
                title = "Chat",
                subtitle = "Ahern · 128,128",
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = "local",
                        onSelect = {},
                    )
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "LOCAL CHAT TRANSCRIPT",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Secondary pivot tier renders flat uppercase tabs above the active conversation body.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroWideRailAndLiveTilesDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = true,
                light = false,
                selected = NavDestination.MORE,
                title = "More",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
            ) {
                MoreScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroWideRailAndLiveTilesLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = true,
                light = true,
                selected = NavDestination.MORE,
                title = "More",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
            ) {
                MoreScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroOverlaysDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroOverlaysFixture(light = false)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroOverlaysLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroOverlaysFixture(light = true)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroViewportOverlaysAndToastsDark() {
        captureMetroViewportOverlaysAndToasts(light = false)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroViewportOverlaysAndToastsLight() {
        captureMetroViewportOverlaysAndToasts(light = true)
    }

    private fun captureMetroViewportOverlaysAndToasts(light: Boolean) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val alertId = "metro-viewport-overlay-alert-$light"
        host.session.setDoNotDisturb(false)
        host.setPresenceStatus(PresenceStatus.ONLINE)
        host.notificationPresentation.reset()
        val quickReplyController = QuickReplyToastController()
        val nowMs = System.currentTimeMillis() + 60_000L
        val _ = quickReplyController.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = "im:$CHAT_SENDER_ID",
                senderId = CHAT_SENDER_ID.toString(),
                messageTimestampMs = nowMs,
            ),
            title = "Alice Resident",
            text = "Meet by the sandbox plaza fountain?",
            context = QuickReplyToastContext(
                nowMs = nowMs,
                appInForeground = true,
                doNotDisturb = false,
            ),
            replyTargetId = CHAT_SENDER_ID,
            replyPeerName = "Alice Resident",
        )
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                MetroViewportOverlaysAndToastsFixture(
                    light = light,
                    host = host,
                    quickReplyController = quickReplyController,
                )
            }
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Notice",
                    body = "Ahern rolling restart in 15 minutes.",
                    timestampMs = FIXED_TIMESTAMP_MS,
                    modal = false,
                ),
            )
            captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
        } finally {
            host.dismissAlertToast(alertId)
            host.notificationPresentation.reset()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroDropdownOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDropdownFixture(light = false)
        }
        capturePopupSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroDropdownOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDropdownFixture(light = true)
        }
        capturePopupSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroWorldHudDark() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroChatTranscriptDark() {
        val contactSet = ContactSet(id = "vip", name = "VIP", colorArgb = 0xFF00A2EDL)
        val messages = listOf(
            TranscriptMessage(
                id = 201L,
                senderId = CHAT_SENDER_ID,
                senderHeader = "Alice Resident",
                actionSenderName = "Alice Resident",
                bodyText = "Region handoff to Ahern completed with clean frame pacing.",
                outgoing = false,
                timestampMs = FIXED_TIMESTAMP_MS,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 202L,
                senderId = null,
                senderHeader = "You",
                actionSenderName = "You",
                bodyText = "Copy that, meeting near the sandbox plaza in a minute.",
                outgoing = true,
                timestampMs = FIXED_TIMESTAMP_MS + 60_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 203L,
                senderId = AVATAR_GUIDE_ID,
                senderHeader = "Grid Guide",
                actionSenderName = "Grid Guide",
                bodyText = "Parcel audio is online and build permissions are enabled.",
                outgoing = false,
                timestampMs = FIXED_TIMESTAMP_MS + 120_000L,
                isObject = false,
                isHistorical = false,
            ),
        )
        val matcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "Ahern",
                watchLocalChat = true,
            ),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    TranscriptList(
                        messages = messages,
                        emptyMessage = "No messages",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "local_chat_row_",
                        resolveContactSet = { id, _ ->
                            if (id == CHAT_SENDER_ID) {
                                ResolvedContactSetInfo(
                                    sets = listOf(contactSet),
                                    primarySet = contactSet,
                                    colorArgb = contactSet.colorArgb,
                                    alias = null,
                                )
                            } else {
                                ResolvedContactSetInfo()
                            }
                        },
                        keywordMatcher = matcher,
                        keywordScope = KeywordAlertScope.LOCAL_CHAT,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroTwoPaneSplitDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = true,
                light = false,
                selected = NavDestination.MORE,
                title = "More",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
            ) {
                NonWorldSplitHost(
                    host = host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun MetroDesktopChromeFixture(
        host: ViewerHost,
        light: Boolean,
    ) {
        MetroThemeFixture(light = light) {
            val desktopFloaters = listOf(
                DesktopFloaterEntry(
                    id = "chat",
                    titleRes = R.string.shell_desktop_floater_chat,
                    shortcutLabel = "Ctrl+H",
                    isOpen = true,
                    isFocused = true,
                ),
                DesktopFloaterEntry(
                    id = "inventory",
                    titleRes = R.string.shell_desktop_floater_inventory,
                    shortcutLabel = "Ctrl+I",
                    isOpen = true,
                    isFocused = false,
                ),
                DesktopFloaterEntry(
                    id = "friends",
                    titleRes = R.string.shell_desktop_floater_friends,
                    shortcutLabel = "Ctrl+P",
                    isOpen = true,
                    isMinimized = true,
                    isFocused = false,
                ),
            )
            val state = ShellChromeState(
                title = "Ahern",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
                isWide = true,
                snack = remember { SnackbarHostState() },
                host = host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.WORLD,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
                desktopChrome = DesktopChromeState(
                    enabled = true,
                    floaters = desktopFloaters,
                    camHudActive = true,
                    clockText = "14:30",
                ),
            )
            val viewport = LpViewport(widthDp = 1024, heightDp = 700)
            DesktopWorkspaceShell(state = state) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    FloaterWindowFrame(
                        panelId = "inventory",
                        title = "Inventory",
                        rect = LpRect(xDp = 24, yDp = 24, widthDp = 320, heightDp = 240),
                        viewport = viewport,
                        stackIndex = 0,
                        isFocused = false,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Clothing & Outfits",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Metro Sharp 0dp Inactive Floater",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(xDp = 280, yDp = 120, widthDp = 360, heightDp = 260),
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Alice Resident: Ahern sandbox is live.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Metro Sharp 0dp Active Floater",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun MetroDesktopWorkspaceFixture(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
        ) {
            LinkpointTheme(palette = palette, layout = LayoutPacks.METRO) {
                val floaters = defaultDesktopFloaters().map { entry ->
                    when (entry.id) {
                        "chat" -> entry.copy(isOpen = true, isFocused = true)
                        "inventory" -> entry.copy(isOpen = true, isFocused = false)
                        else -> entry
                    }
                }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Ahern · 128,128",
                    balance = "L$2,450",
                    isWide = true,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        floaters = floaters,
                        camHudActive = true,
                        clockText = "14:25",
                    ),
                )
                val viewport = LpViewport(widthDp = 1024, heightDp = 700)
                DesktopWorkspaceShell(state = state) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        FloaterWindowFrame(
                            panelId = "inventory",
                            title = "Inventory",
                            rect = LpRect(xDp = 360, yDp = 44, widthDp = 340, heightDp = 260),
                            viewport = viewport,
                            stackIndex = 1,
                            isFocused = false,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "My Inventory · 1,420 items",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Calling Cards · Landmarks · Outfits · Scripts",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Nearby Chat",
                            rect = LpRect(xDp = 24, yDp = 24, widthDp = 320, heightDp = 280),
                            viewport = viewport,
                            stackIndex = 2,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Aria Linden: Welcome to Ahern sandbox.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "You: Sharp 0dp Metro tiles active.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(12.dp),
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopChromeDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopChromeFixture(host = host, light = false)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopChromeLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopChromeFixture(host = host, light = true)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopWorkspaceDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopWorkspaceFixture(
                host = host,
                palette = Palettes.byKey("metro"),
            )
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopWorkspaceFrutigerAeroPalette() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopWorkspaceFixture(
                host = host,
                palette = Palettes.byKey("aero"),
            )
        }
        captureRootSnapshot(frameCount = 6)
    }

    private fun seedDeterministicWorkflowNotifications(host: ViewerHost) {
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "metro-notif-caution",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.SCRIPT_PERMISSION,
                    title = "Script Permission Request",
                    subtitle = "Tip Jar · Ahern Plaza",
                    body = "Requests PERMISSION_DEBIT to transfer L$ on click.",
                    timestampMs = FIXED_TIMESTAMP_MS + 180_000L,
                    status = NotificationStatus.UNREAD,
                    requiresCaution = true,
                ),
                NotificationRecord(
                    id = "metro-notif-alert",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Restart Warning",
                    subtitle = "Ahern · Grid Operations",
                    body = "Rolling simulator restart scheduled in 5 minutes.",
                    timestampMs = FIXED_TIMESTAMP_MS + 120_000L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "metro-notif-group",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builders Meetup Tonight",
                    subtitle = "Metro Design Guild",
                    body = "Bring mesh prototypes to Ahern sandbox at 19:00 SLT.",
                    timestampMs = FIXED_TIMESTAMP_MS + 60_000L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "metro-notif-read",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.FRIEND_PRESENCE,
                    title = "Alice Resident Online",
                    subtitle = "Friends",
                    body = "Signed in at Ahern Central Plaza.",
                    timestampMs = FIXED_TIMESTAMP_MS,
                    status = NotificationStatus.READ,
                ),
            ),
        )
    }

    private fun samplePlacesInventory(): InventoryState {
        val root = InventoryFolder(
            id = PLACES_ROOT_ID,
            parentId = UUID(0L, 0L),
            name = "My Inventory",
            typeDefault = 8,
            version = 1,
        )
        val favorites = InventoryFolder(
            id = PLACES_FAVORITES_ID,
            parentId = PLACES_ROOT_ID,
            name = "Favorites",
            typeDefault = 23,
            version = 1,
        )
        val landmarks = InventoryFolder(
            id = PLACES_LANDMARKS_ID,
            parentId = PLACES_ROOT_ID,
            name = "Landmarks",
            typeDefault = 3,
            version = 1,
        )
        val favoriteItems = listOf(
            "Ahern Central Plaza" to "Sandbox and welcome hub",
            "Morris Harbor" to "Waterfront sailing dock",
            "Caledon Oxbridge" to "Victorian campus courtyard",
            "Bay City Fairgrounds" to "Elevated tram station",
        ).mapIndexed { index, (name, description) ->
            InventoryItem(
                id = UUID(0x7000L, index.toLong() + 1L),
                parentId = PLACES_FAVORITES_ID,
                name = name,
                description = description,
                assetType = 3,
                invType = 3,
                assetId = UUID(0x7100L, index.toLong() + 1L),
            )
        }
        return InventoryState(
            rootId = PLACES_ROOT_ID,
            folders = mapOf(
                PLACES_ROOT_ID to root,
                PLACES_FAVORITES_ID to favorites,
                PLACES_LANDMARKS_ID to landmarks,
            ),
            items = mapOf(
                PLACES_FAVORITES_ID to favoriteItems,
                PLACES_LANDMARKS_ID to emptyList(),
            ),
            loaded = setOf(PLACES_ROOT_ID, PLACES_FAVORITES_ID, PLACES_LANDMARKS_ID),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroNotificationCenterDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        seedDeterministicWorkflowNotifications(host)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                MetroThemeFixture(light = false) {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        ) {
                            NotificationCenterDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            captureRootSnapshot(frameCount = 6, useDialogRootIfPresent = true)
        } finally {
            setSessionFlow(host.session, "_notifications", emptyList<NotificationRecord>())
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroNotificationCenterLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        seedDeterministicWorkflowNotifications(host)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                MetroThemeFixture(light = true) {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        ) {
                            NotificationCenterDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            captureRootSnapshot(frameCount = 6, useDialogRootIfPresent = true)
        } finally {
            setSessionFlow(host.session, "_notifications", emptyList<NotificationRecord>())
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroPeopleRadarDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = CHAT_SENDER_ID,
                    name = "Alice Resident",
                    x = 130,
                    y = 128,
                    z = 25,
                    distance = 6.0,
                ),
                NearbyAvatar(
                    id = AVATAR_GUIDE_ID,
                    name = "Grid Guide",
                    x = 144,
                    y = 132,
                    z = 25,
                    distance = 18.0,
                ),
                NearbyAvatar(
                    id = RADAR_THIRD_ID,
                    name = "Marcus Vance",
                    x = 190,
                    y = 148,
                    z = 28,
                    distance = 64.0,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                MetroThemeFixture(light = false) {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        ) {
                            RadarScreen(host = host)
                        }
                    }
                }
            }
            captureRootSnapshot(frameCount = 6)
        } finally {
            setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroPlacesDrawerTileGridDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.prefs.sp.edit { remove(Prefs.KEY_PLACES_LAYOUT_MODE) }
        setSessionFlow(host.session, "_inventory", samplePlacesInventory())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.openPlacesDrawer(PlacesTab.FAVORITES)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                MetroThemeFixture(light = false) {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        ) {
                            PlacesDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            captureRootSnapshot(frameCount = 6, useDialogRootIfPresent = true)
        } finally {
            host.closePlacesDrawer()
            setSessionFlow(host.session, "_inventory", InventoryState())
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroWorldToolsSheetDark() {
        val recentTeleports = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = 1099511628032000L,
                x = 128f,
                y = 128f,
                z = 25f,
                timestampMs = FIXED_TIMESTAMP_MS,
            ),
            TeleportHistoryEntry(
                regionName = "Morris",
                regionHandle = 1099511628032256L,
                x = 164f,
                y = 92f,
                z = 22f,
                timestampMs = FIXED_TIMESTAMP_MS - 300_000L,
            ),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = stringResource(R.string.world_tools_sheet_title),
                            sheetState = sheetState,
                            onClose = {},
                            closeTestTag = "world_tools_close_button",
                            scrollableBody = true,
                            archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                            modifier = Modifier.testTag("world_tools_drawer"),
                        ) {
                            WorldToolsMenuSheetContent(
                                avatarPoseEnabled = false,
                                aoEnabled = true,
                                aoSlotShortLabel = "AO",
                                activeTool = ActiveWorldTool.TOOLS_MENU,
                                miniMapVisible = true,
                                quickTouch = false,
                                statsVisible = true,
                                lagMeterVisible = false,
                                pictureInPictureEnabled = false,
                                developerMode = false,
                                diagnosticPickMode = false,
                                rlvaEnabled = false,
                                rlvaRestrictionsCount = 0,
                                lovenseEnabled = true,
                                lovensePanicStopped = false,
                                mcpActiveOrKilled = true,
                                recentTeleports = recentTeleports,
                                canTeleportNow = true,
                                rlvaTeleportBlocked = false,
                                isOffline = false,
                                onSelectTool = {},
                                onToggleMiniMap = {},
                                onToggleQuickTouch = {},
                                onTogglePictureInPicture = {},
                                onToggleStats = {},
                                onToggleDiagnosticPick = {},
                                onPanicStopLovense = {},
                                onTriggerMcpKillSwitch = {},
                                onOpenMoreDestination = {},
                                onOpenAreaSearch = {},
                                onOpenDiagnosticsMore = {},
                                onTeleportHistoryEntry = {},
                                onOpenFullTeleportHistory = {},
                                onClose = {},
                                onHapticChipTap = {},
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 1_000L, useDialogRootIfPresent = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroFloatingBannersAndChatAssistDark() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w360dp-h960dp")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroFloatingBannersAndChatAssistFixture(light = false)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroFloatingBannersAndChatAssistLight() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w360dp-h960dp")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroFloatingBannersAndChatAssistFixture(light = true)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroGizmoBadgesDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroGizmoBadgesFixture(light = false)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroGizmoBadgesLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroGizmoBadgesFixture(light = true)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroVisualLensCropOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroVisualLensCropOverlayFixture(light = false)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroVisualLensCropOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroVisualLensCropOverlayFixture(light = true)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    private companion object {
        const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L
        val CHAT_SENDER_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000104")
        val AVATAR_GUIDE_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000105")
        val RADAR_THIRD_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000106")
        val PLACES_ROOT_ID: UUID = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val PLACES_FAVORITES_ID: UUID = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val PLACES_LANDMARKS_ID: UUID = UUID.fromString("40000000-0000-4000-8000-000000000003")

        val SNAPSHOT_OPTIONS: RoborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS
    }
}
