package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleEntry
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.model.RegionDebugConsoleState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UriParcelInspectorState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.GroupNoticeCard
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryTexturePreviewDialog
import app.linkpoint.viewer.ui.ObjectDetailsDialog
import app.linkpoint.viewer.ui.RegionDebugConsoleSheet
import app.linkpoint.viewer.ui.TextureConsoleSheet
import app.linkpoint.viewer.ui.UriParcelInspectorDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DialogAndReaderTypographyToggleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun SemanticsNodeInteraction.renderedFontSize(): TextUnit {
        val results = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue("Expected GetTextLayoutResult semantics action on text node", action != null)
        val ok = action?.action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult to populate a TextLayoutResult", ok && results.isNotEmpty())
        return results.first().layoutInput.style.fontSize
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    @Suppress("UNCHECKED_CAST")
    private fun setStateFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun themedDialogOmitsTypographyToggleByDefault() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Confirm Action",
                    onDismissRequest = {},
                ) {
                    Text(
                        text = "Standard non-reader dialog body",
                        modifier = Modifier.testTag("non_reader_dialog_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("non_reader_dialog_body").assertIsDisplayed()
        composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun themedDialogTypographyToggleScalesBodyPrecedesHeaderActionsAndResetsCleanlyOnReopen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val normalLabel = app.getString(R.string.shell_reader_typography_normal)
        val largeLabel = app.getString(R.string.shell_reader_typography_large)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalBody = LayoutPacks.typographyFor(pack, false).bodyMedium.fontSize
        val expectedLargeBody = LayoutPacks.typographyFor(pack, true).bodyMedium.fontSize
        val expectedFooterFont = LayoutPacks.typographyFor(pack, false).labelLarge.fontSize

        var showDialog by mutableStateOf(true)
        var outerLargeTypeObserved: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                outerLargeTypeObserved = LocalLargeTypeEnabled.current
                if (showDialog) {
                    ThemedDialog(
                        title = "Reader Dialog",
                        onDismissRequest = { showDialog = false },
                        enableReaderTypographyToggle = true,
                        headerActions = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("dialog_custom_header_action"),
                            ) {
                                Text("Info")
                            }
                        },
                        confirmButton = {
                            ThemedButton(
                                onClick = { showDialog = false },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(
                                    text = "Close",
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.testTag("reader_dialog_footer_label"),
                                )
                            }
                        },
                    ) {
                        Text(
                            text = "Dialog reader body text",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("reader_dialog_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val customAction = composeRule.onNodeWithTag("dialog_custom_header_action")
        val bodyNode = composeRule.onNodeWithTag("reader_dialog_body")
        val footerNode = composeRule.onNodeWithTag("reader_dialog_footer_label", useUnmergedTree = true)

        val _ = toggle
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(normalLabel)
        val _ = customAction.assertIsDisplayed()
        assertTrue(
            "Expected ReaderTypographyToggle to precede caller headerActions in ThemedDialog",
            toggle.getUnclippedBoundsInRoot().right <= customAction.getUnclippedBoundsInRoot().left + 1.dp,
        )
        assertEquals(expectedNormalBody, bodyNode.renderedFontSize())
        assertEquals(expectedFooterFont, footerNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        val _ = toggle.assertTextEquals(largeLabel)
        assertEquals(expectedLargeBody, bodyNode.renderedFontSize())
        assertEquals(expectedFooterFont, footerNode.renderedFontSize())
        assertEquals(false, outerLargeTypeObserved)

        // Close and reopen dialog: local toggle resets cleanly to global LocalLargeTypeEnabled (false)
        showDialog = false
        composeRule.waitForIdle()
        showDialog = true
        composeRule.waitForIdle()

        val _ = toggle.assertTextEquals(normalLabel)
        assertEquals(expectedNormalBody, bodyNode.renderedFontSize())
        assertEquals(false, outerLargeTypeObserved)
    }

    @Test
    fun inventoryTexturePreviewDialogTogglesBodyTypography() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setLargeTypeEnabled(false)
        val normalLabel = app.getString(R.string.shell_reader_typography_normal)
        val largeLabel = app.getString(R.string.shell_reader_typography_large)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalLabelSmall = LayoutPacks.typographyFor(pack, false).labelSmall.fontSize
        val expectedLargeLabelSmall = LayoutPacks.typographyFor(pack, true).labelSmall.fontSize

        val folderId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1")
        val assetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb1")
        val item = InventoryItem(
            id = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc1"),
            parentId = folderId,
            name = "Cedar Planks",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setStateFlow(host.session, "_inventory", InventoryState(items = mapOf(folderId to listOf(item))))

        val rgba = byteArrayOf(
            0, 255.toByte(), 0, 255.toByte(), 0, 0, 255.toByte(), 255.toByte(),
            255.toByte(), 0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(),
        )
        val textureData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = true,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                InventoryTexturePreviewDialog(
                    host = host,
                    item = item,
                    onDismiss = {},
                    loadTexture = { textureData },
                    decodeDispatcher = Dispatchers.Main.immediate,
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasTestTag("texture_preview_save_as")).fetchSemanticsNodes().isNotEmpty()
        }

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(normalLabel)
        val uuidNode = composeRule.onNodeWithText(assetId.toString())
        assertEquals(expectedNormalLabelSmall, uuidNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        val _ = toggle.assertTextEquals(largeLabel)
        assertEquals(expectedLargeLabelSmall, uuidNode.renderedFontSize())
        assertFalse(host.largeTypeEnabled.value)
    }

    @Test
    fun objectDetailsDialogTogglesBodyTypography() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setLargeTypeEnabled(false)
        val normalLabel = app.getString(R.string.shell_reader_typography_normal)
        val largeLabel = app.getString(R.string.shell_reader_typography_large)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalSmall = LayoutPacks.typographyFor(pack, false).bodySmall.fontSize
        val expectedLargeSmall = LayoutPacks.typographyFor(pack, true).bodySmall.fontSize

        val objId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-ddddddddddd1")
        val ownerId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeee1")
        val creatorId = UUID.fromString("ffffffff-ffff-4fff-8fff-fffffffffff1")
        val descriptionText = "Physics shape: Convex Hull. Contains 2 scripts."
        val simObj = SimObject(
            localId = 42L,
            fullId = objId,
            ownerId = ownerId,
        )
        val hit = PickHit(
            obj = simObj,
            distance = 4.5f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = objId,
        )
        setStateFlow(
            host.session,
            "_objectProperties",
            mapOf(
                objId to ObjectPropertiesInfo(
                    objectId = objId,
                    creatorId = creatorId,
                    ownerId = ownerId,
                    groupId = Messages.NULL_UUID,
                    name = "Bay City Tram Shelter",
                    description = descriptionText,
                ),
            ),
        )
        setStateFlow(
            host.session,
            "_knownNames",
            mapOf(
                ownerId to "Kit Sandalwood",
                creatorId to "Nyx Vaher",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                ObjectDetailsDialog(
                    host = host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(normalLabel)
        val descriptionNode = composeRule.onNodeWithText(descriptionText)
        assertEquals(expectedNormalSmall, descriptionNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        val _ = toggle.assertTextEquals(largeLabel)
        assertEquals(expectedLargeSmall, descriptionNode.renderedFontSize())
        assertFalse(host.largeTypeEnabled.value)
    }

    @Test
    fun uriParcelInspectorDialogTogglesDescriptionTypography() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setLargeTypeEnabled(false)
        val normalLabel = app.getString(R.string.shell_reader_typography_normal)
        val largeLabel = app.getString(R.string.shell_reader_typography_large)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalBody = LayoutPacks.typographyFor(pack, false).bodyMedium.fontSize
        val expectedLargeBody = LayoutPacks.typographyFor(pack, true).bodyMedium.fontSize

        val parcelDescription = "Community sandbox parcel with public rez zones"
        host.parcelInspectorState.value = UriParcelInspectorState.Loaded(
            ParcelDirectoryInfo(
                parcelId = UUID.fromString("99999999-8888-7777-6666-555555555551"),
                ownerId = UUID.fromString("11111111-2222-3333-4444-555555555551"),
                name = "Bay City Plaza",
                description = parcelDescription,
                actualArea = 4096,
                billableArea = 4096,
                flags = 0,
                globalX = 256_040f,
                globalY = 256_050f,
                globalZ = 25f,
                simName = "Bay City",
                snapshotId = Messages.NULL_UUID,
                dwell = 12f,
                salePrice = 0,
                auctionId = 0,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                UriParcelInspectorDialog(host)
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(normalLabel)
        val descNode = composeRule.onNodeWithText(parcelDescription)
        assertEquals(expectedNormalBody, descNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        val _ = toggle.assertTextEquals(largeLabel)
        assertEquals(expectedLargeBody, descNode.renderedFontSize())
        assertFalse(host.largeTypeEnabled.value)
    }

    @Test
    fun groupNoticeCardTogglesOnlyOwnBodyAndKeepsCompactHeaderReadableAt2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setLargeTypeEnabled(false)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalBody = LayoutPacks.typographyFor(pack, false).bodyMedium.fontSize
        val expectedLargeBody = LayoutPacks.typographyFor(pack, true).bodyMedium.fontSize

        val firstId = UUID.fromString("10000000-0000-4000-8000-000000000101")
        val secondId = UUID.fromString("10000000-0000-4000-8000-000000000102")
        val firstBody = "First group notice body text for local scaling."
        val secondBody = "Second group notice body text that stays normal."
        val firstNotice = GroupNotice(
            id = firstId,
            groupId = UUID.fromString("20000000-0000-4000-8000-000000000101"),
            groupName = "Bay City Builders",
            senderName = "Alice Builder",
            subject = "Weekly Tram Maintenance",
            body = firstBody,
            timestampMs = 1_700_000_000_000L,
        )
        val secondNotice = GroupNotice(
            id = secondId,
            groupId = UUID.fromString("20000000-0000-4000-8000-000000000101"),
            groupName = "Bay City Builders",
            senderName = "Bob Architect",
            subject = "Sandbox Reset Schedule",
            body = secondBody,
            timestampMs = 1_700_000_100_000L,
        )

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = pack,
                    largeTypeEnabled = false,
                ) {
                    Box(modifier = Modifier.width(360.dp)) {
                        Column {
                            GroupNoticeCard(
                                notice = firstNotice,
                                host = host,
                                exportScope = scope,
                            )
                            GroupNoticeCard(
                                notice = secondNotice,
                                host = host,
                                exportScope = scope,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val firstToggle = composeRule.onNode(
            hasTestTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG) and hasAnyAncestor(hasTestTag("group_notice_card_$firstId")),
        )
        val firstSubject = composeRule.onNodeWithText("Weekly Tram Maintenance")
        val firstBodyNode = composeRule.onNodeWithText(firstBody)
        val secondBodyNode = composeRule.onNodeWithText(secondBody)

        val toggleBounds = firstToggle
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val subjectBounds = firstSubject
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertFalse(
            "GroupNoticeCard toggle ($toggleBounds) must not overlap subject ($subjectBounds) at 2.0x fontScale",
            rectsOverlap(toggleBounds, subjectBounds),
        )
        assertTrue("Toggle right=${toggleBounds.right} must fit within 360dp card", toggleBounds.right <= 361.dp)

        assertEquals(expectedNormalBody, firstBodyNode.renderedFontSize())
        assertEquals(expectedNormalBody, secondBodyNode.renderedFontSize())

        val _ = firstToggle.performClick()
        composeRule.waitForIdle()

        assertEquals(expectedLargeBody, firstBodyNode.renderedFontSize())
        assertEquals(expectedNormalBody, secondBodyNode.renderedFontSize())
        assertFalse(host.largeTypeEnabled.value)
    }

    @Test
    fun regionDebugConsoleSheetTogglesTranscriptMonospaceWhileKeepingFooterCompact() {
        val pack = LayoutPacks.ALL.first()
        val expectedNormalCode = LayoutPacks.typographyFor(pack, false).bodySmall.fontSize
        val expectedLargeCode = LayoutPacks.typographyFor(pack, true).bodySmall.fontSize

        val responseLine = "Region: Aurelia Sandbox (1000, 1000) FPS: 44.8"
        val consoleState = RegionDebugConsoleState(
            entries = listOf(
                RegionDebugConsoleEntry(
                    id = 1L,
                    kind = RegionDebugConsoleEntryKind.RESPONSE,
                    text = responseLine,
                    timestampMs = 1_700_000_000_500L,
                    regionName = "Aurelia Sandbox",
                ),
            ),
            commandHistory = listOf("get region_info"),
            regionName = "Aurelia Sandbox",
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                RegionDebugConsoleSheet(
                    state = consoleState,
                    regionName = "Aurelia Sandbox",
                    isConnected = true,
                    canManageEstate = true,
                    capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                    onSendCommand = {},
                    onClear = {},
                    onDismiss = {},
                    onCopyText = {},
                )
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val responseNode = composeRule.onNodeWithTag("region_debug_console_entry_1")
        val inputNode = composeRule.onNodeWithTag("region_debug_console_input")
        val initialInputHeight = inputNode.getUnclippedBoundsInRoot().let { it.bottom - it.top }

        assertEquals(expectedNormalCode, responseNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertEquals(expectedLargeCode, responseNode.renderedFontSize())
        val updatedInputHeight = inputNode.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals(
            "RegionDebugConsoleSheet footer command input height should remain unchanged when body scales",
            initialInputHeight,
            updatedInputHeight,
        )
    }

    @Test
    fun textureConsoleSheetTogglesMonospaceTelemetryAndRowTypography() {
        val pack = LayoutPacks.ALL.first()
        val expectedNormalLabelMedium = LayoutPacks.typographyFor(pack, false).labelMedium.fontSize
        val expectedLargeLabelMedium = LayoutPacks.typographyFor(pack, true).labelMedium.fontSize

        val texId = UUID.fromString("a4f9c2e1-0000-0000-0000-000000000001")
        val snapshot = TextureConsoleSnapshot(
            entries = listOf(
                TextureConsoleEntry(
                    id = texId,
                    width = 1024,
                    height = 1024,
                    targetMaxDimension = 1024,
                    streamState = TextureConsoleStreamState.POOLED_FULL,
                    priorityTier = TextureConsoleEntry.TIER_SELF_AVATAR,
                    distanceMeters = 1.2f,
                    isPreviewMip = false,
                    residentGpuBytes = 4L * 1024L * 1024L,
                ),
            ),
            totalResidentCount = 1,
            totalTrackedCount = 1,
            totalResidentGpuBytes = 4L * 1024L * 1024L,
            truncated = false,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                TextureConsoleSheet(
                    snapshot = snapshot,
                    trackedGpuMb = 184,
                    vramBudgetMb = 256,
                    assetTelemetry = AssetPipelineTelemetry(
                        textures = AssetFetcherTelemetry(ramHits = 82, diskHits = 14, misses = 4),
                    ),
                    streamerStats = TextureStreamerTelemetry(queuedCount = 4, activeCount = 2),
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                    onCopyText = {},
                )
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val vramNode = composeRule.onNodeWithTag("texture_console_vram_text")
        assertEquals(expectedNormalLabelMedium, vramNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertEquals(expectedLargeLabelMedium, vramNode.renderedFontSize())
    }
}
