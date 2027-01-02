package app.linkpoint.viewer.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceValidationCode
import app.linkpoint.core.inventory.MarketplaceValidationFinding
import app.linkpoint.core.inventory.MarketplaceValidationReport
import app.linkpoint.core.inventory.MarketplaceValidationSeverity
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarketplaceComplianceAndFeeDismissContractsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fallbackStringId = FeatureInventoryR.string.inventory_marketplace_action_check_listing
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(), "string", app.packageName)
                if (id != 0) id else fallbackStringId
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else fallbackStringId
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun sampleRow(): MarketplaceListingRow = MarketplaceListingRow(
        folderId = UUID.fromString("00000000-0000-4000-8000-000000000301"),
        folderName = "Cyberpunk Jacket Pack",
        listingId = null,
        versionFolderId = UUID.fromString("00000000-0000-4000-8000-000000000302"),
        versionFolderCount = 1,
        stockFolderId = null,
        localStockCount = null,
        slmStockCount = null,
        status = MarketplaceListingStatus.UNASSOCIATED,
        editUrl = null,
    )

    private fun sampleReport(): MarketplaceValidationReport = MarketplaceValidationReport(
        listingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301"),
        listingFolderName = "Cyberpunk Jacket Pack",
        versionFolderId = UUID.fromString("00000000-0000-4000-8000-000000000302"),
        versionFolderCount = 1,
        stockFolderId = null,
        stockItemCount = null,
        totalItemCount = 3,
        findings = List(8) { index ->
            MarketplaceValidationFinding(
                code = if (index == 0) {
                    MarketplaceValidationCode.VERSION_FOLDER_READY
                } else {
                    MarketplaceValidationCode.TRANSFER_PERMISSIONS_VALID
                },
                severity = if (index == 0) {
                    MarketplaceValidationSeverity.PASS
                } else {
                    MarketplaceValidationSeverity.WARNING
                },
                count = index + 1,
            )
        },
    )

    private fun assertNodeVisible(tag: String) {
        val node = composeRule.onNodeWithTag(tag)
        try {
            val _ = node.performScrollTo()
        } catch (_: AssertionError) {
            // Node is pinned outside any scroll container and directly visible.
        }
        val _ = node.assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun marketplaceComplianceReportSheet_rendersLoadingStateWhenChecking() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = null,
                        isChecking = true,
                        busy = false,
                        onCreateListing = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_loading").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_compliance_findings").assertDoesNotExist()
        composeRule.onNodeWithTag("marketplace_compliance_create_button").assertDoesNotExist()
        assertNodeVisible("marketplace_compliance_close_button")
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun marketplaceComplianceReportSheet_rendersFindingsAndInvokesCreateListingAction() {
        var createListingClicked = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = false,
                        onCreateListing = { createListingClicked = true },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_findings").assertExists()
        assertNodeVisible("marketplace_finding_version_folder_ready")
        assertNodeVisible("marketplace_compliance_create_button")
        val _ = composeRule.onNodeWithTag("marketplace_compliance_create_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected Create Listing action to invoke onCreateListing", createListingClicked)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun marketplaceComplianceReportSheet_rendersCompactUnifiedScrollOn320dpAt1_5xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = false,
                        onCreateListing = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_findings").assertExists()
        assertNodeVisible("marketplace_compliance_create_button")
        assertNodeVisible("marketplace_compliance_close_button")
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun marketplaceComplianceReportSheet_rendersCompactUnifiedScrollOn320dpAt2_0xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = false,
                        onCreateListing = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_findings").assertExists()
        assertNodeVisible("marketplace_compliance_create_button")
        assertNodeVisible("marketplace_compliance_close_button")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun marketplaceComplianceReportSheet_rendersCrashFreeAt640x360Landscape() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = false,
                        onCreateListing = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_findings").assertExists()
        assertNodeVisible("marketplace_compliance_create_button")
        assertNodeVisible("marketplace_compliance_close_button")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun marketplaceComplianceReportSheet_rendersCrashFreeAt1_5xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = false,
                        onCreateListing = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        assertNodeVisible("marketplace_compliance_create_button")
        assertNodeVisible("marketplace_compliance_close_button")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun marketplaceComplianceReportSheet_rendersCrashFreeAt2_0xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = false,
                        onCreateListing = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_title").assertIsDisplayed()
        assertNodeVisible("marketplace_compliance_create_button")
        assertNodeVisible("marketplace_compliance_close_button")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun marketplaceComplianceReportSheet_blocksDismissWhileBusy() {
        var dismissed = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MarketplaceComplianceReportSheet(
                        row = sampleRow(),
                        report = sampleReport(),
                        isChecking = false,
                        busy = true,
                        onCreateListing = {},
                        onDismiss = { dismissed = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_close_icon").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_close_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_close_icon").performClick()
        val _ = composeRule.onNodeWithTag("marketplace_compliance_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse("Expected busy MarketplaceComplianceReportSheet to block dismiss", dismissed)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun changeThumbnailFeeConfirmDialog_blocksDismissWhileBusy() {
        var dismissed = false
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            val upload = PendingThumbnailUpload(
                previewBitmap = bitmap,
                j2cBytes = byteArrayOf(1, 2, 3, 4),
                quote = AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    folderId = UUID.fromString("00000000-0000-4000-8000-000000000301"),
                    name = "Thumbnail",
                    description = "Thumbnail upload",
                    nextOwnerMask = 0x7FFFFFFF,
                    uploaderUrl = "https://sim.example/upload",
                    uploadPrice = 10,
                ),
            )
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ChangeThumbnailFeeConfirmDialog(
                            targetName = "Cyber Jacket",
                            upload = upload,
                            balanceLinden = 250,
                            busy = true,
                            onDismiss = { dismissed = true },
                            onConfirm = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("change_thumbnail_fee_cancel").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("change_thumbnail_fee_confirm").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("change_thumbnail_fee_cancel").performClick()
            composeRule.waitForIdle()
            assertFalse("Expected busy ChangeThumbnailFeeConfirmDialog to block dismiss", dismissed)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}
