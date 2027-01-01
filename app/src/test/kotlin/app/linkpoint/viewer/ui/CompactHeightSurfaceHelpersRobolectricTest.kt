package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.IncidentEvidenceDossier
import app.linkpoint.viewer.IncidentEvidenceSource
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactHeightSurfaceHelpersRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchImeInsets(view: View, visible: Boolean, bottomPx: Int) {
        composeRule.runOnUiThread {
            val imeInsets = if (bottomPx > 0) Insets.of(0, 0, 0, bottomPx) else Insets.NONE
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .setVisible(WindowInsetsCompat.Type.ime(), visible)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()
    }

    private fun buildOccupancySnapshot(
        entriesByPoint: Map<Int, List<OccupiedAttachmentEntry>>,
        totalWornOverride: Int? = null,
    ): AttachmentOccupancySnapshot {
        val slots = AttachmentPoint.ALL.map { pt ->
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = pt.name,
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = entriesByPoint[pt.id].orEmpty(),
            )
        }
        val total = totalWornOverride ?: entriesByPoint.values.sumOf { it.size }
        return AttachmentOccupancySnapshot(
            totalWorn = total,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = emptyList(),
        )
    }

    private fun sampleDossier(): IncidentEvidenceDossier = IncidentEvidenceDossier(
        id = "dossier-compact-test",
        source = IncidentEvidenceSource.PANIC_SHIELD,
        createdAtMs = 1_700_000_010_000L,
        updatedAtMs = 1_700_000_010_000L,
        regionName = "Sandcastle Central",
        regionId = UUID.fromString("33333333-3333-3333-3333-333333333333"),
        position = Vec3(128f, 64f, 25f),
        screenshotJ2kFileName = "dossier-compact-test.j2c",
        screenshotThumbFileName = null,
        screenshotCapturedAtMs = 1_700_000_010_000L,
        targets = emptyList(),
        selectedTargetId = null,
        chatClips = emptyList(),
        griefGuardIncidents = emptyList(),
        categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
        summary = "Compact height viewport test",
        details = "Captured during panic shield.",
        attachScreenshot = true,
        submission = null,
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionStateFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    private fun sampleTwelveLineText(): String = (1..12).joinToString("\n") { "line $it: llSay(0, \"hello $it\");" }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun lslScriptRevisionHistoryOnCompactLandscapeKeepsRevisionListAndDiffUncollapsed() {
        val revisions = listOf(
            ScriptRevision(
                id = "rev-3",
                scriptKey = "inv:door-controller",
                timestampMs = 3_000L,
                kind = ScriptRevisionKind.POST_COMPILE,
                target = "MONO",
                compileOutcome = ScriptCompileOutcome.SUCCESS,
                errorCount = 0,
                source = "default\n{\n    state_entry() { llSay(0, \"v3\"); }\n}\n",
            ),
            ScriptRevision(
                id = "rev-2",
                scriptKey = "inv:door-controller",
                timestampMs = 2_000L,
                kind = ScriptRevisionKind.POST_COMPILE,
                target = "MONO",
                compileOutcome = ScriptCompileOutcome.FAILURE,
                errorCount = 1,
                source = "default\n{\n    state_entry() { llSay(0, \"v2\" }\n}\n",
            ),
            ScriptRevision(
                id = "rev-1",
                scriptKey = "inv:door-controller",
                timestampMs = 1_000L,
                kind = ScriptRevisionKind.AUTOSAVE,
                target = "MONO",
                compileOutcome = ScriptCompileOutcome.NONE,
                errorCount = 0,
                source = "default\n{\n    state_entry() { llSay(0, \"v1\"); }\n}\n",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptRevisionHistoryDialog(
                    scriptName = "Door Controller.lsl",
                    revisions = revisions,
                    currentSource = "default\n{\n    state_entry() { llSay(0, \"current\"); }\n}\n",
                    baselineSource = "default\n{\n    state_entry() { llSay(0, \"live\"); }\n}\n",
                    readOnly = false,
                    onRollback = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_history_dialog").assertIsDisplayed()
        val listBounds = composeRule.onNodeWithTag("lsl_revision_list").getUnclippedBoundsInRoot()
        val diffBounds = composeRule.onNodeWithTag("lsl_revision_diff_preview").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected lsl_revision_list to remain uncollapsed on 640x360dp landscape, got ${listBounds.height}",
            listBounds.height >= 72.dp,
        )
        assertTrue(
            "Expected lsl_revision_diff_preview to remain uncollapsed on 640x360dp landscape, got ${diffBounds.height}",
            diffBounds.height >= 72.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun attachmentConflictResolverCapModeOnCompactLandscapeKeepsBannerAndDetachListUsable() {
        val wornItems = (1..6).map { index ->
            OccupiedAttachmentEntry(
                itemId = UUID.fromString("10000000-0000-4000-8000-0000000000%02d".format(index)),
                name = "Attachment Item $index",
            )
        }
        val snapshot = buildOccupancySnapshot(
            entriesByPoint = mapOf(AttachmentPoint.HUD_TOP_RIGHT to wornItems),
            totalWornOverride = 38,
        )
        val item = InventoryItem(
            id = UUID.fromString("11111111-1111-4111-8111-111111111111"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            name = "Tactical Torch",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
        )
        val preview = AttachConflictPreview(
            item = item,
            resolvedTargetId = item.id,
            targetPointId = 6,
            targetPointName = "Right Hand",
            add = true,
            currentWornCount = 38,
            projectedWornCount = 39,
            alreadyWorn = false,
            displacedItems = emptyList(),
            exceedsAttachmentCap = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AttachmentConflictResolverSheet(
                    preview = preview,
                    currentSnapshot = snapshot,
                    canMutate = true,
                    addStackBlockReason = "Blocked by RLVa (@addattach)",
                    onDismiss = {},
                    onAddStack = {},
                    onPickFreeSlot = {},
                    onConfirmReplace = {},
                    onDetachWornItem = { _, _ -> },
                    onRetryAttach = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("attachment_conflict_resolver_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conflict_action_retry_attach_block_reason").assertIsDisplayed()
        val detachListBounds = composeRule.onNodeWithTag("conflict_cap_detach_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected conflict_cap_detach_list to retain usable height on 640x360dp landscape, got ${detachListBounds.height}",
            detachListBounds.height >= 72.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun incidentEvidenceFrozenScenePreviewCapsHeightOnCompactLandscape() {
        val dossier = sampleDossier()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("evidence_locker_scene_card").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected evidence_locker_scene_card height to be viewport-capped on 640x360dp landscape (<= 240.dp), got ${cardBounds.height}",
            cardBounds.height <= 240.dp,
        )
        assertTrue(
            "Expected evidence_locker_scene_card height to stay readable (>= 140.dp), got ${cardBounds.height}",
            cardBounds.height >= 140.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun incidentEvidenceFrozenScenePreviewPreservesReadable16By9OnPortrait() {
        val dossier = sampleDossier()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                IncidentEvidenceLockerContent(
                    dossiers = listOf(dossier),
                    activeDossier = dossier,
                    thumbnailBytes = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onSelectDossier = {},
                    onCreateNewDraft = {},
                    onDeleteDossier = {},
                    onSelectTarget = { _, _ -> },
                    onToggleChatClip = { _, _, _ -> },
                    onSelectCategory = { _, _ -> },
                    onUpdateSummary = { _, _ -> },
                    onUpdateDetails = { _, _ -> },
                    onSubmitDossier = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("evidence_locker_scene_card").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected full-width card on 360x800dp portrait, got width=${cardBounds.width}",
            cardBounds.width >= 280.dp,
        )
        assertTrue(
            "Expected full 16:9 preview height + caption on portrait (>= 180.dp), got height=${cardBounds.height}",
            cardBounds.height >= 180.dp,
        )
    }

    private fun renderLandmarkInspectorWithParcel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.rlvaEnabled.value = false

        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000902")
        val landmarkItemId = UUID.fromString("10000000-0000-4000-8000-000000000911")
        val landmarkAssetId = UUID.fromString("20000000-0000-4000-8000-000000000911")
        val ownerId = UUID.fromString("40000000-0000-4000-8000-000000000944")
        val parcelId = UUID.fromString("50000000-0000-4000-8000-000000000955")
        val snapshotId = UUID.fromString("60000000-0000-4000-8000-000000000966")
        val regionId = UUID.fromString("70000000-0000-4000-8000-000000000977")

        val landmarkItem = InventoryItem(
            id = landmarkItemId,
            parentId = landmarksFolderId,
            name = "Caledon Oxbridge University",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = "Main courtyard landing point",
            assetId = landmarkAssetId,
        )
        val resolvedEntry = ResolvedLandmark(
            itemId = landmarkItemId,
            assetId = landmarkAssetId,
            name = landmarkItem.name,
            description = landmarkItem.description,
            isFavorite = false,
            regionHandle = MapTiles.regionHandle(1000, 1001),
            regionName = "Caledon Oxbridge",
            gridX = 1000,
            gridY = 1001,
            localX = 128f,
            localY = 128f,
            localZ = 26f,
            status = ResolvedLandmark.Status.RESOLVED,
            regionId = regionId,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
            ),
            items = mapOf(landmarksFolderId to listOf(landmarkItem)),
            loaded = setOf(rootId, landmarksFolderId),
        )
        val parcelInfo = ParcelDirectoryInfo(
            parcelId = parcelId,
            ownerId = ownerId,
            name = "Caledon Oxbridge Courtyard",
            description = "Welcome to Caledon Oxbridge University orientation campus.",
            actualArea = 16_384,
            billableArea = 16_384,
            flags = 0,
            globalX = 1000f * 256f + 128f,
            globalY = 1001f * 256f + 128f,
            globalZ = 26f,
            simName = "Caledon Oxbridge",
            snapshotId = snapshotId,
            dwell = 4_820f,
            salePrice = 0,
            auctionId = 0,
        )

        setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionStateFlow(host.session, "_inventory", inv)
        setSessionStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setSessionStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))
        setSessionStateFlow(host.session, "_knownNames", mapOf(ownerId to "Guinevere Oxbridge"))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> parcelId },
                    requestParcelInfoOverride = { parcelInfo },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landmarkInspectorParcelSnapshotCapsHeightOnCompactLandscape() {
        renderLandmarkInspectorWithParcel()
        val snapshotBounds = composeRule
            .onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_card")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected parcel snapshot height to be viewport-capped on 640x360dp landscape (<= 160.dp), got ${snapshotBounds.height}",
            snapshotBounds.height <= 160.dp,
        )
        assertTrue(
            "Expected parcel snapshot height to stay readable (>= 120.dp), got ${snapshotBounds.height}",
            snapshotBounds.height >= 120.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun landmarkInspectorParcelSnapshotPreservesFullWidth16By9OnPortrait() {
        renderLandmarkInspectorWithParcel()
        val snapshotBounds = composeRule
            .onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_card")
            .getUnclippedBoundsInRoot()
        val aspectRatio = snapshotBounds.width.value / snapshotBounds.height.value
        assertTrue(
            "Expected full-width parcel snapshot on portrait (>= 260.dp), got ${snapshotBounds.width}",
            snapshotBounds.width >= 260.dp,
        )
        assertTrue(
            "Expected 16:9 parcel snapshot aspect ratio on portrait (1.6..1.95), got $aspectRatio",
            aspectRatio in 1.6f..1.95f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun offlineLslScriptEditorPreservesPortraitMinHeightAndShrinksWhenImeOpens() {
        var hostView: View? = null
        val scriptText = sampleTwelveLineText()

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLslScriptEditorModal(
                    scriptName = "GateController.lsl",
                    initialSource = scriptText,
                    readOnly = false,
                    onDismiss = {},
                    onSave = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val portraitHeight = composeRule
            .onNodeWithTag("offline_script_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineLslScriptEditorModal to preserve >= 180.dp height on portrait, got $portraitHeight",
            portraitHeight >= 180.dp,
        )

        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 280)
        val imeHeight = composeRule
            .onNodeWithTag("offline_script_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineLslScriptEditorModal to shrink when IME opens ($imeHeight < $portraitHeight)",
            imeHeight < portraitHeight,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun offlineLslScriptEditorDropsFixedMinHeightOnCompactLandscape() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLslScriptEditorModal(
                    scriptName = "GateController.lsl",
                    initialSource = "default\n{\n    state_entry() {}\n}",
                    readOnly = false,
                    onDismiss = {},
                    onSave = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val landscapeHeight = composeRule
            .onNodeWithTag("offline_script_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineLslScriptEditorModal to drop 180.dp minHeight on 640x360dp landscape, got $landscapeHeight",
            landscapeHeight < 180.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun offlineNotecardAndOutboxEditorsShrinkOnImeAndStayBoundedAt2xFontScale() {
        var hostView: View? = null
        var showOutbox by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1.0f)
        val bodyText = sampleTwelveLineText()

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!showOutbox) {
                        OfflineNotecardEditorModal(
                            notecardName = "Welcome Note",
                            initialBody = bodyText,
                            readOnly = false,
                            onDismiss = {},
                            onSave = { _, _ -> true },
                        )
                    } else {
                        OfflineOutboxNotecardDialog(
                            initialTitle = "Welcome Note",
                            initialDescription = "Greeting",
                            initialBody = bodyText,
                            isEditing = true,
                            onDismiss = {},
                            onSave = { _, _, _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)

        // 1. OfflineNotecardEditorModal: portrait standard vs IME-open vs 2.0x font scale
        val notecardPortraitHeight = composeRule
            .onNodeWithTag("offline_notecard_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        dispatchImeInsets(view = view, visible = true, bottomPx = 280)
        val notecardImeHeight = composeRule
            .onNodeWithTag("offline_notecard_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineNotecardEditorModal to shrink when IME opens ($notecardImeHeight < $notecardPortraitHeight)",
            notecardImeHeight < notecardPortraitHeight,
        )

        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        composeRule.runOnIdle { fontScale = 2.0f }
        composeRule.waitForIdle()
        val notecard2xHeight = composeRule
            .onNodeWithTag("offline_notecard_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineNotecardEditorModal at 2.0x font scale to stay bounded (<= 420.dp), got $notecard2xHeight",
            notecard2xHeight <= 420.dp,
        )

        // 2. OfflineOutboxNotecardDialog: portrait standard vs IME-open vs 2.0x font scale
        composeRule.runOnIdle {
            fontScale = 1.0f
            showOutbox = true
        }
        composeRule.waitForIdle()

        val outboxPortraitHeight = composeRule
            .onNodeWithTag("offline_outbox_notecard_body_input")
            .getUnclippedBoundsInRoot()
            .height
        dispatchImeInsets(view = view, visible = true, bottomPx = 280)
        val outboxImeHeight = composeRule
            .onNodeWithTag("offline_outbox_notecard_body_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineOutboxNotecardDialog to shrink when IME opens ($outboxImeHeight < $outboxPortraitHeight)",
            outboxImeHeight < outboxPortraitHeight,
        )

        dispatchImeInsets(view = view, visible = false, bottomPx = 0)
        composeRule.runOnIdle { fontScale = 2.0f }
        composeRule.waitForIdle()
        val outbox2xHeight = composeRule
            .onNodeWithTag("offline_outbox_notecard_body_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineOutboxNotecardDialog at 2.0x font scale to stay bounded (<= 420.dp), got $outbox2xHeight",
            outbox2xHeight <= 420.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun offlineNotecardAndOutboxEditorsUseCompactBoundsOnLandscape() {
        var showOutbox by mutableStateOf(false)
        val bodyText = sampleTwelveLineText()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (!showOutbox) {
                    OfflineNotecardEditorModal(
                        notecardName = "Welcome Note",
                        initialBody = bodyText,
                        readOnly = false,
                        onDismiss = {},
                        onSave = { _, _ -> true },
                    )
                } else {
                    OfflineOutboxNotecardDialog(
                        initialTitle = "Welcome Note",
                        initialDescription = "Greeting",
                        initialBody = bodyText,
                        isEditing = true,
                        onDismiss = {},
                        onSave = { _, _, _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val notecardLandscapeHeight = composeRule
            .onNodeWithTag("offline_notecard_editor_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineNotecardEditorModal to use compact maxLines on 640x360dp landscape (<= 220.dp), got $notecardLandscapeHeight",
            notecardLandscapeHeight <= 220.dp,
        )

        composeRule.runOnIdle { showOutbox = true }
        composeRule.waitForIdle()

        val outboxLandscapeHeight = composeRule
            .onNodeWithTag("offline_outbox_notecard_body_input")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected OfflineOutboxNotecardDialog to use compact maxLines on 640x360dp landscape (<= 220.dp), got $outboxLandscapeHeight",
            outboxLandscapeHeight <= 220.dp,
        )
    }
}
