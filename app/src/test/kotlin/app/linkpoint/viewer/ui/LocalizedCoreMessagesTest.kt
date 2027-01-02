package app.linkpoint.viewer.ui

import android.app.Application
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.AvatarHealthActionResult
import app.linkpoint.core.AvatarHealthOutcome
import app.linkpoint.core.GuestHandoffBlockedAction
import app.linkpoint.core.MaterialAuthoringError
import app.linkpoint.core.MaterialAuthoringIoException
import app.linkpoint.core.MaterialAuthoringValidationException
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.AutoReplaceImportFailureReason
import app.linkpoint.core.inventory.DirectDeliveryClient
import app.linkpoint.core.inventory.DirectDeliveryError
import app.linkpoint.core.inventory.DirectDeliveryHttpException
import app.linkpoint.core.inventory.DirectDeliveryUnavailableException
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.inventory.LinkBulkFailureKind
import app.linkpoint.core.inventory.LinkBulkOperationError
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.AccountMaturityError
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.AppearanceUploadStage
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.CurrentOutfitItemAction
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.EditableInventoryItemIssue
import app.linkpoint.core.model.EditableInventoryItemKind
import app.linkpoint.core.model.GroupModerationFailureReason
import app.linkpoint.core.model.InvalidObjectSaleReason
import app.linkpoint.core.model.InventoryCreationKind
import app.linkpoint.core.model.InventoryMutationOp
import app.linkpoint.core.model.LibraryItemAction
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.OutfitFolderAction
import app.linkpoint.core.model.PathfindingError
import app.linkpoint.core.model.PathfindingException
import app.linkpoint.core.model.RegionDebugConsoleEntry
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.model.RegionDebugConsoleError
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WorldObjectAction
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.ProxyTestFailureKind
import app.linkpoint.core.net.ProxyTestResult
import app.linkpoint.core.net.ProxyValidationError
import app.linkpoint.core.net.ProxyValidationResult
import app.linkpoint.core.net.RecoveryErrorCode
import app.linkpoint.core.net.TerrainRawXferException
import app.linkpoint.core.net.TerrainRawXferFailure
import app.linkpoint.core.scene.StudioPlanParseException
import app.linkpoint.core.scene.StudioPlanParseFailure
import app.linkpoint.core.scene.StudioPlanRezFailureReason
import app.linkpoint.core.scene.StudioPlanRezInterruptionReason
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkValidationError
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class LocalizedCoreMessagesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun countableUiMessagesUseSingularAndPluralIndependently() {
        val enContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val resources = enContext.resources
        assertEquals(
            "Search 1 ability…",
            resources.getQuantityString(R.plurals.group_role_abilities_search_placeholder, 1, 1),
        )
        assertEquals(
            "Search 2 abilities…",
            resources.getQuantityString(R.plurals.group_role_abilities_search_placeholder, 2, 2),
        )
        assertEquals(
            "1 match. Top match: Cube",
            resources.getQuantityString(R.plurals.world_command_palette_matches_announcement, 1, 1, "Cube"),
        )
        assertEquals(
            "2 matches. Top match: Cube",
            resources.getQuantityString(R.plurals.world_command_palette_matches_announcement, 2, 2, "Cube"),
        )
        assertEquals(
            "1 asset failed to download; 2 content items failed to download.",
            enContext.getString(
                R.string.world_oxp_backup_failed_downloads_detail,
                resources.getQuantityString(R.plurals.world_oxp_backup_failed_downloads_assets, 1, 1),
                resources.getQuantityString(R.plurals.world_oxp_backup_failed_downloads_contents, 2, 2),
            ),
        )
        assertEquals(
            "0 assets failed to download; 1 content item failed to download.",
            enContext.getString(
                R.string.world_oxp_backup_failed_downloads_detail,
                resources.getQuantityString(R.plurals.world_oxp_backup_failed_downloads_assets, 0, 0),
                resources.getQuantityString(R.plurals.world_oxp_backup_failed_downloads_contents, 1, 1),
            ),
        )
        val textureId = UUID.fromString("12345678-1111-4222-8333-444444444444")
        val materialId = UUID.fromString("12345678-1111-4222-8333-444444444445")
        val single = StudioPlanRezFailureReason.MissingBundledAssetPayload(listOf(textureId), emptyList())
        val multiple = StudioPlanRezFailureReason.MissingBundledAssetPayload(listOf(textureId), listOf(materialId))
        assertTrue(single.formatLocalized(enContext).contains("1 referenced bundled asset payload is missing"))
        assertTrue(multiple.formatLocalized(enContext).contains("2 referenced bundled asset payloads are missing"))
    }

    @Test
    fun allLoginFailureReasonsFormatWithoutMissingPlaceholders() {
        val cases = listOf(
            LoginFailureReason.MfaChallenge(null),
            LoginFailureReason.MfaChallenge("Enter TOTP"),
            LoginFailureReason.BadCredentials,
            LoginFailureReason.AlreadyLoggedIn,
            LoginFailureReason.TermsOfServiceRequired,
            LoginFailureReason.TermsOfServiceNotAccepted("Second Life"),
            LoginFailureReason.UpdateRequired,
            LoginFailureReason.CriticalMessage(null),
            LoginFailureReason.CriticalMessage("Maintenance window"),
            LoginFailureReason.AccountDisabled,
            LoginFailureReason.MfaFailed(null),
            LoginFailureReason.MfaFailed("Code expired"),
            LoginFailureReason.XmlRpcFault("500 internal"),
            LoginFailureReason.TooManyRedirects,
            LoginFailureReason.GridRefused(null),
            LoginFailureReason.GridRefused("Grid busy"),
            LoginFailureReason.MissingAvatarName,
            LoginFailureReason.InvalidAvatarNameCharacters,
            LoginFailureReason.InvalidStartLocation,
            LoginFailureReason.MissingPassword,
            LoginFailureReason.InvalidInput,
            LoginFailureReason.RedirectInvalidInitialUrl,
            LoginFailureReason.RedirectInvalidTarget,
            LoginFailureReason.RedirectHttpsDowngrade,
            LoginFailureReason.RedirectCrossDomain("evil.example"),
            LoginFailureReason.RedirectDisallowedTarget("127.0.0.1"),
            LoginFailureReason.ResponseTooLarge(2 * 1024 * 1024),
            LoginFailureReason.HttpStatus(503),
            LoginFailureReason.Timeout(60),
            LoginFailureReason.ConnectionError("DNS failed"),
            LoginFailureReason.LocalGridFailed("Port busy"),
        )

        for (reason in cases) {
            val rendered = reason.formatLocalized(context)
            assertTrue("Expected non-blank text for $reason", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%1$"))
        }

        assertTrue(LoginFailureReason.HttpStatus(503).formatLocalized(context).contains("503"))
        assertTrue(LoginFailureReason.Timeout(60).formatLocalized(context).contains("60"))
        assertTrue(LoginFailureReason.RedirectCrossDomain("evil.example").formatLocalized(context).contains("evil.example"))
        assertTrue(LoginFailureReason.CriticalMessage("Maintenance window").formatLocalized(context).contains("Maintenance window"))
    }

    @Test
    fun recoveryErrorCodesFormatExpectedValues() {
        val exhausted = RecoveryErrorCode.RetriesExhausted(3).formatLocalized(context)
        assertTrue(exhausted.contains("3"))

        val custom = RecoveryErrorCode.Custom("CAPS_FETCH", 5).formatLocalized(context)
        assertTrue(custom.contains("CAPS_FETCH"))
        assertTrue(custom.contains("5"))
    }

    @Test
    fun allDisconnectReasonsFormatWithAndWithoutRegion() {
        val reasons = listOf(
            DisconnectReason.SimulatorUnresponsive,
            DisconnectReason.EventQueueExpired,
            DisconnectReason.CapabilitiesExpired,
            DisconnectReason.CapabilitiesUnreachable(null),
            DisconnectReason.CapabilitiesUnreachable("HTTP 502"),
            DisconnectReason.EventQueueUnresponsive,
            DisconnectReason.KickedByGrid("You were disconnected by the simulator"),
            DisconnectReason.KickedByGrid("Region restarting in 1 minute"),
            DisconnectReason.Other("Custom network drop"),
            DisconnectReason.Other(""),
        )

        for (reason in reasons) {
            val plain = reason.formatLocalized(context)
            val withRegion = reason.formatLocalized(context, regionName = "Ahern")
            assertTrue("Expected non-blank plain message for $reason", plain.isNotBlank())
            assertTrue("Expected region name in message for $reason -> $withRegion", withRegion.contains("Ahern"))
        }
    }

    @Test
    fun allSessionNoticeReasonsFormatCleanly() {
        val reasons = buildList {
            add(SessionNoticeReason.NotConnected)
            add(SessionNoticeReason.RlvaEnvironmentRestricted)
            add(SessionNoticeReason.RlvaPublicChatRestricted)
            add(SessionNoticeReason.RlvaImRestricted)
            add(SessionNoticeReason.RlvaGestureRestricted)
            add(SessionNoticeReason.RlvaTeleportLocationRestricted)
            add(SessionNoticeReason.RlvaTeleportHomeRestricted)
            add(SessionNoticeReason.RlvaTeleportLandmarkRestricted)
            add(SessionNoticeReason.RlvaTeleportSeatedRestricted)
            add(SessionNoticeReason.RlvaTeleportLureRestricted)
            add(SessionNoticeReason.RlvaTeleportRequestRestricted)
            add(SessionNoticeReason.RlvaFlyingRestricted)
            add(SessionNoticeReason.RlvaSittingRestricted)
            add(SessionNoticeReason.RlvaGroundSittingRestricted)
            add(SessionNoticeReason.RlvaStandingUpRestricted)
            add(SessionNoticeReason.RlvaAlwaysRunRestricted)
            add(SessionNoticeReason.RlvaOutfitRestricted)
            add(SessionNoticeReason.RlvaShapeRestricted)
            add(SessionNoticeReason.RlvaTouchDistanceExceeded(1.5f))
            add(SessionNoticeReason.RlvaTouchRestricted)
            add(SessionNoticeReason.RlvaEditRestricted)
            add(SessionNoticeReason.RlvaInventoryRestricted)
            add(SessionNoticeReason.RlvaSitDistanceExceeded(2.0f))
            add(SessionNoticeReason.RlvaRemoveWearableRestricted(WearableType.SHIRT))
            add(SessionNoticeReason.RlvaReorderWearableRestricted(WearableType.JACKET))
            add(SessionNoticeReason.RlvaAllClothingRestricted(1))
            add(SessionNoticeReason.RlvaAllClothingRestricted(3))
            add(SessionNoticeReason.RlvaAllOutfitItemsRestricted("Nightwear", 1))
            add(SessionNoticeReason.RlvaAllOutfitItemsRestricted("Nightwear", 4))
            add(SessionNoticeReason.RlvaAllAttachmentsRestricted(1))
            add(SessionNoticeReason.RlvaAllAttachmentsRestricted(2))
            add(SessionNoticeReason.RlvaAttachDefaultPointRestricted)
            add(SessionNoticeReason.RlvaAttachObjectsRestricted)
            add(SessionNoticeReason.RlvaAttachPointRestricted("Right Hand"))
            add(SessionNoticeReason.RlvaReplaceAttachmentsRestricted)
            add(SessionNoticeReason.RlvaReplaceAttachmentOnPointRestricted("Chest"))
            add(SessionNoticeReason.RlvaReplaceLockedAttachmentOnPointRestricted("Skull"))
            add(SessionNoticeReason.RlvaReplaceDefaultPointRestricted)
            add(SessionNoticeReason.RlvaDetachRestricted)
            add(SessionNoticeReason.RlvaDetachLockedAttachmentRestricted)
            add(SessionNoticeReason.RlvaDetachPointRestricted("Left Hand"))
            add(SessionNoticeReason.RlvaAttachSharedFolderRestricted("Outfits/Casual"))
            add(SessionNoticeReason.RlvaDetachSharedFolderRestricted("Outfits/Casual"))
            add(SessionNoticeReason.RlvaRezRestricted)
            add(SessionNoticeReason.RlvaShareRestricted)
            add(SessionNoticeReason.RlvaPayRestricted)
            add(SessionNoticeReason.RlvaBuyRestricted)
            add(SessionNoticeReason.RlvaInteractRestricted)
            add(SessionNoticeReason.RlvaLocationRestricted)
            add(SessionNoticeReason.TeleportTimedOut)
            add(SessionNoticeReason.TeleportFailed(null))
            add(SessionNoticeReason.TeleportFailed("Destination full"))
            add(SessionNoticeReason.CircuitRequestUnanswered)
            add(SessionNoticeReason.EventQueueGone)
            add(SessionNoticeReason.EventQueueError("502 Bad Gateway"))
            add(SessionNoticeReason.CapabilitiesExpiredRestoring)
            add(SessionNoticeReason.CapabilitiesUnreachable(null))
            add(SessionNoticeReason.CapabilitiesUnreachable("Timeout"))
            add(SessionNoticeReason.RegionCrossingFailed(null))
            add(SessionNoticeReason.RegionCrossingFailed("Neighbor offline"))
            add(SessionNoticeReason.RegionRestartCancelled(null))
            add(SessionNoticeReason.RegionRestartCancelled("Ahern"))
            add(SessionNoticeReason.StandUpBeforeFlying)
            add(SessionNoticeReason.StandUpBeforeMoving)
            add(SessionNoticeReason.UnableToSitOnObject)
            add(SessionNoticeReason.ResidentNotInRegion)
            add(SessionNoticeReason.ResidentNotNearbyToFollow)
            add(SessionNoticeReason.ParcelDetailsUnavailableForTeleport)
            add(SessionNoticeReason.DestinationCoordinatesUnavailable("Sandbox"))
            add(SessionNoticeReason.GroupEjectFailed)
            add(SessionNoticeReason.GroupJoinFailed)
            add(SessionNoticeReason.GroupLeaveFailed)
            add(SessionNoticeReason.GroupBanRequestHttpFailed(403))
            add(SessionNoticeReason.GroupBanRequestFailed(null))
            add(SessionNoticeReason.GroupBanRequestFailed("Forbidden"))
            add(SessionNoticeReason.GroupServerMessage("Group limit reached"))
            add(SessionNoticeReason.GroupLandContributionNegative)
            add(SessionNoticeReason.PaymentFailed(null))
            add(SessionNoticeReason.PaymentFailed("Transaction declined"))
            add(SessionNoticeReason.InsufficientLindenBalance(500, 120))
            WorldObjectAction.entries.forEach { action ->
                add(SessionNoticeReason.CannotTargetAvatar(action))
                add(SessionNoticeReason.CannotTargetWornAttachment(action))
            }
            add(SessionNoticeReason.NoModifyPermissionForObject)
            add(SessionNoticeReason.NoModifyPermissionForScript)
            add(SessionNoticeReason.LibraryFolderReadOnly(null))
            add(SessionNoticeReason.LibraryFolderReadOnly("Objects"))
            add(SessionNoticeReason.LibraryFolderCannotEmpty("Objects"))
            add(SessionNoticeReason.SystemFolderProtected("Clothing"))
            add(SessionNoticeReason.SystemFolderCannotEmpty("Clothing"))
            add(SessionNoticeReason.WornItemCannotTrash(null))
            add(SessionNoticeReason.WornItemCannotTrash("Demo Shirt"))
            add(SessionNoticeReason.WornItemCannotDelete(null))
            add(SessionNoticeReason.WornItemCannotDelete("Demo Shirt"))
            add(SessionNoticeReason.WornItemCannotShare(null))
            add(SessionNoticeReason.WornItemCannotShare("Demo Shirt"))
            add(SessionNoticeReason.WornItemCannotAddToObject(null))
            add(SessionNoticeReason.WornItemCannotAddToObject("Demo Shirt"))
            add(SessionNoticeReason.WornItemCannotRez(null))
            add(SessionNoticeReason.WornItemCannotRez("Demo Shirt"))
            app.linkpoint.core.model.WornItemBlockedAction.entries.forEach { action ->
                add(SessionNoticeReason.AncestorContainsWornItem("Drafts", "Demo Shirt", action))
            }
            add(SessionNoticeReason.CurrentOutfitFoldersProtected)
            InventoryCreationKind.entries.forEach { kind ->
                add(SessionNoticeReason.CannotCreateInLibrary(kind))
                add(SessionNoticeReason.CannotCreateInTrash(kind))
            }
            add(SessionNoticeReason.CannotCreateInCurrentOutfit)
            LibraryItemAction.entries.forEach { add(SessionNoticeReason.LibraryItemReadOnly(it)) }
            CurrentOutfitItemAction.entries.forEach { add(SessionNoticeReason.CurrentOutfitItemProtected(it)) }
            EditableInventoryItemIssue.entries.forEach {
                add(SessionNoticeReason.EditableInventoryItemError(EditableInventoryItemKind.NOTECARD, it))
            }
            add(SessionNoticeReason.DestinationFolderNotFound)
            add(SessionNoticeReason.CannotPlaceInLibrary)
            add(SessionNoticeReason.CannotPlaceInCurrentOutfit)
            add(SessionNoticeReason.UseMoveToTrashForTrash)
            add(SessionNoticeReason.CannotMoveFolderIntoSelf(null))
            add(SessionNoticeReason.CannotMoveFolderIntoSelf("Closet"))
            TrashBlockedAction.entries.forEach { add(SessionNoticeReason.ItemInTrashBeforeAction("Item", it)) }
            add(SessionNoticeReason.CannotCopyInventoryLink("My Link"))
            add(SessionNoticeReason.NoCopyPermission("Rare Coat"))
            add(SessionNoticeReason.NoTransferPermissionForObjectDrop("Personal HUD"))
            InventoryMutationOp.entries.forEach { add(SessionNoticeReason.InventoryMutationFailed(it)) }
            add(SessionNoticeReason.PersonalInventoryNotReady)
            add(SessionNoticeReason.InventoryRootUnavailable)
            add(SessionNoticeReason.CopyToMyInventoryFailed("Hat"))
            add(SessionNoticeReason.CopySkippedItems(1, "Library"))
            add(SessionNoticeReason.CopySkippedItems(5, "Library"))
            add(SessionNoticeReason.CreatePersonalFolderFailed("Props"))
            add(SessionNoticeReason.ItemCannotBeRezzed("Notecard"))
            add(SessionNoticeReason.RezLinkOpenOriginalFolderFirst("Chair"))
            add(SessionNoticeReason.ItemAlreadyBeingRezzed("Chair"))
            add(SessionNoticeReason.OutfitOperationInProgress)
            add(SessionNoticeReason.BrokenOutfitLinksSkipped(1))
            add(SessionNoticeReason.BrokenOutfitLinksSkipped(3))
            add(SessionNoticeReason.LibraryOutfitItemsSkipped(1))
            add(SessionNoticeReason.LibraryOutfitItemsSkipped(3))
            add(SessionNoticeReason.LinkedItemLoadFailed("Boots"))
            add(SessionNoticeReason.WearablesSyncingFromServer)
            add(SessionNoticeReason.MaxWornWearablesExceeded(60))
            add(SessionNoticeReason.CannotRemoveRequiredBodyPart(null))
            add(SessionNoticeReason.CannotRemoveRequiredBodyPart(WearableType.SHAPE))
            OutfitFolderAction.entries.forEach { action ->
                add(SessionNoticeReason.CurrentOutfitFolderActionDisallowed(action))
                add(SessionNoticeReason.FolderInTrashBeforeOutfitAction(action))
            }
            add(SessionNoticeReason.OutfitFolderLoadFailed())
            add(SessionNoticeReason.CofLoadFailedBeforeSave)
            add(SessionNoticeReason.CofLoadFailedBeforeUpdate)
            add(SessionNoticeReason.CreateOutfitFolderFailed("Evening"))
            add(SessionNoticeReason.SaveOutfitAllLinksFailed("Evening", 4))
            add(SessionNoticeReason.SaveOutfitPartiallySaved("Evening", 2, 1))
            add(SessionNoticeReason.UpdateOutfitPartiallyUpdated(3, 1))
            add(SessionNoticeReason.UpdateOutfitLinksFailed())
            add(SessionNoticeReason.UpdateOutfitLayerOrderFailed())
            add(SessionNoticeReason.RemoveStaleOutfitLinksFailed())
            add(SessionNoticeReason.SomeStaleOutfitLinksNotRemoved)
            add(SessionNoticeReason.OutfitUpdatedRefreshFailed("Evening"))
            add(SessionNoticeReason.SaveShapeFailed(isNewShape = false))
            add(SessionNoticeReason.SaveShapeFailed(isNewShape = true))
            CofSyncFailureKind.entries.forEach { add(SessionNoticeReason.CofSyncFailed(it)) }
            add(SessionNoticeReason.GesturesDisabled)
            GuestHandoffBlockedAction.entries.forEach { add(SessionNoticeReason.GuestHandoffBlocked(it)) }
            add(SessionNoticeReason.Generic("Simulator message"))
        }

        for (reason in reasons) {
            val rendered = reason.formatLocalized(context)
            assertTrue("Expected non-blank text for $reason", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%1$"))
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%2$"))
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%3$"))
        }

        assertTrue(SessionNoticeReason.DestinationCoordinatesUnavailable("Sandbox").formatLocalized(context).contains("Sandbox"))
        assertTrue(SessionNoticeReason.TeleportFailed("Destination full").formatLocalized(context).contains("Destination full"))
        assertTrue(SessionNoticeReason.RegionRestartCancelled("Ahern").formatLocalized(context).contains("Ahern"))
        val oneBroken = SessionNoticeReason.BrokenOutfitLinksSkipped(1).formatLocalized(context)
        val threeBroken = SessionNoticeReason.BrokenOutfitLinksSkipped(3).formatLocalized(context)
        assertTrue(oneBroken.contains("1"))
        assertTrue(threeBroken.contains("3"))
        assertNotEquals(oneBroken, threeBroken)

        val oneLibrary = SessionNoticeReason.LibraryOutfitItemsSkipped(1).formatLocalized(context)
        val threeLibrary = SessionNoticeReason.LibraryOutfitItemsSkipped(3).formatLocalized(context)
        assertTrue(oneLibrary.contains("1"))
        assertTrue(threeLibrary.contains("3"))
        assertNotEquals(oneLibrary, threeLibrary)
    }

    @Test
    fun allLinkBulkOperationErrorsFormatCleanly() {
        val folderId = UUID.randomUUID()
        for (kind in LinkBulkFailureKind.entries) {
            val withName = LinkBulkOperationError(
                kind = kind,
                folderId = folderId,
                folderName = "Winter Outfit",
                detail = "Raw debug message",
            ).formatLocalized(context)
            assertTrue("Expected non-blank for $kind", withName.isNotBlank())
            assertFalse("Unformatted placeholder for $kind -> $withName", withName.contains("%1$"))

            val withoutName = LinkBulkOperationError(
                kind = kind,
                folderId = null,
                folderName = null,
                detail = "Raw debug message",
            ).formatLocalized(context)
            assertTrue("Expected non-blank fallback for $kind", withoutName.isNotBlank())
            assertFalse("Unformatted placeholder for $kind -> $withoutName", withoutName.contains("%1$"))
        }
    }

    @Test
    fun allAutoReplaceImportFailureReasonsFormatCleanly() {
        val reasons = listOf(
            AutoReplaceImportFailureReason.EmptyInput,
            AutoReplaceImportFailureReason.MalformedXml,
            AutoReplaceImportFailureReason.RootElementNotMap,
            AutoReplaceImportFailureReason.MissingExpectedKeys,
            AutoReplaceImportFailureReason.NoValidLists,
        )
        for (reason in reasons) {
            val rendered = reason.formatLocalized(context)
            assertTrue("Expected non-blank text for $reason", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%1$"))
        }
    }

    @Test
    fun nonEnglishLocaleFormatsTypedReasonsWithoutEnglishFallback() {
        val deConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        val deContext = context.createConfigurationContext(deConfig)

        val enBroken = SessionNoticeReason.BrokenOutfitLinksSkipped(2).formatLocalized(context)
        val deBroken = SessionNoticeReason.BrokenOutfitLinksSkipped(2).formatLocalized(deContext)
        assertNotEquals(enBroken, deBroken)
        assertTrue(deBroken.contains("2"))

        val enLibrary = SessionNoticeReason.LibraryOutfitItemsSkipped(2).formatLocalized(context)
        val deLibrary = SessionNoticeReason.LibraryOutfitItemsSkipped(2).formatLocalized(deContext)
        assertNotEquals(enLibrary, deLibrary)
        assertTrue(deLibrary.contains("2"))

        val enLinkErr = LinkBulkOperationError(
            kind = LinkBulkFailureKind.DELETE_FAILED,
            folderName = "Closet",
            detail = "Failed to delete link in Closet",
        ).formatLocalized(context)
        val deLinkErr = LinkBulkOperationError(
            kind = LinkBulkFailureKind.DELETE_FAILED,
            folderName = "Closet",
            detail = "Failed to delete link in Closet",
        ).formatLocalized(deContext)
        assertNotEquals(enLinkErr, deLinkErr)
        assertTrue(deLinkErr.contains("Closet"))

        val enXmlErr = AutoReplaceImportFailureReason.MalformedXml.formatLocalized(context)
        val deXmlErr = AutoReplaceImportFailureReason.MalformedXml.formatLocalized(deContext)
        assertNotEquals(enXmlErr, deXmlErr)
    }

    @Test
    fun uploadValidationIssuesQuoteFailuresAndAssetKindsFormatCleanly() {
        val issues = listOf(
            UploadValidationIssue.SoundUnsupportedSampleRate(48000),
            UploadValidationIssue.SoundZeroDuration,
            UploadValidationIssue.SoundTooLong(42.5f),
            UploadValidationIssue.SoundInvalidOgg(null),
            UploadValidationIssue.SoundInvalidOgg("corrupt page"),
            UploadValidationIssue.SoundNonPcmWav(3),
            UploadValidationIssue.SoundUnrecognizedHeader,
            UploadValidationIssue.AnimationBvhEncodeFailed(null),
            UploadValidationIssue.AnimationBvhEncodeFailed("missing MOTION"),
            UploadValidationIssue.AnimationInvalidBinaryHeader,
            UploadValidationIssue.AnimationTooSmall,
            UploadValidationIssue.Custom("Transcoder error"),
        )
        for (issue in issues) {
            val rendered = issue.formatLocalized(context)
            assertTrue("Expected non-blank text for $issue", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $issue -> $rendered", rendered.contains("%1$"))
        }

        val quoteReasons = listOf(
            UploadQuoteFailureReason.QuoteFetchFailed(null),
            UploadQuoteFailureReason.QuoteFetchFailed("HTTP 500"),
            UploadQuoteFailureReason.QuoteExpired(null),
            UploadQuoteFailureReason.QuoteExpired("410 Gone"),
            UploadQuoteFailureReason.UploadFailed(null),
            UploadQuoteFailureReason.UploadFailed("Timeout"),
        )
        for (qr in quoteReasons) {
            val rendered = qr.formatLocalized(context)
            assertTrue("Expected non-blank text for $qr", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $qr -> $rendered", rendered.contains("%1$"))
        }

        for (kind in UploadAssetKind.entries) {
            assertTrue(kind.shortLabelLocalized(context).isNotBlank())
            assertTrue(kind.titleLocalized(context).isNotBlank())
            assertTrue(kind.hintLocalized(context).isNotBlank())
            assertTrue(kind.defaultFolderLabelLocalized(context).isNotBlank())
        }
    }

    @Test
    fun autoReconnectStatesFormatLocalizedStatus() {
        assertNull(AutoReconnectState.Idle.formatStatusLocalized(context))
        assertNull(AutoReconnectState.Exhausted(5).formatStatusLocalized(context))
        assertTrue(AutoReconnectState.WaitingForNetwork(attempt = 1, maxAttempts = 5).formatStatusLocalized(context)!!.isNotBlank())
        val scheduled = AutoReconnectState.Scheduled(attempt = 2, maxAttempts = 5, delayMs = 4000L)
            .formatStatusLocalized(context)!!
        assertTrue(scheduled.contains("2"))
        assertTrue(scheduled.contains("5"))
        val attempting = AutoReconnectState.Attempting(attempt = 3, maxAttempts = 5)
            .formatStatusLocalized(context)!!
        assertTrue(attempting.contains("3"))
        assertTrue(attempting.contains("5"))
    }

    @Test
    fun throwableToUserFacingErrorClassifiesCommonFailuresWithoutLeakingInternals() {
        val timeoutMsg = SocketTimeoutException("Read timed out after 30000ms on cap FetchInventory2")
            .toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_timeout), timeoutMsg)
        assertFalse(timeoutMsg.contains("FetchInventory2"))
        assertFalse(timeoutMsg.contains("30000ms"))

        val offlineDns = UnknownHostException("sim1234.agni.lindenlab.com")
            .toUserFacingError(context)
        assertEquals(context.getString(FeatureInventoryR.string.core_error_offline), offlineDns)
        assertFalse(offlineDns.contains("agni.lindenlab.com"))

        val offlineConnect = ConnectException("Failed to connect to /10.0.0.1:443")
            .toUserFacingError(context)
        assertEquals(context.getString(FeatureInventoryR.string.core_error_offline), offlineConnect)

        val httpFailure = IOException("HTTP 503 Service Unavailable for 11111111-2222-3333-4444-555555555555")
            .toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_server_request_failed), httpFailure)
        assertFalse(httpFailure.contains("503"))
        assertFalse(httpFailure.contains("11111111-2222-3333-4444-555555555555"))

        val missingCap = IOException("ViewerAsset capability not available for asset 11111111-2222-3333-4444-555555555555")
            .toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_capability_unavailable), missingCap)
        assertFalse(missingCap.contains("ViewerAsset"))
        assertFalse(missingCap.contains("11111111-2222-3333-4444-555555555555"))

        val missingExtEnv = IOException("This region does not advertise ExtEnvironment")
            .toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_capability_unavailable), missingExtEnv)
        assertFalse(missingExtEnv.contains("ExtEnvironment"))

        val extEnvHttpFailure = IOException("ExtEnvironment update failed (HTTP 503)")
            .toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_server_request_failed), extEnvHttpFailure)
        assertFalse(extEnvHttpFailure.contains("ExtEnvironment"))
        assertFalse(extEnvHttpFailure.contains("503"))

        val invFetchCapMissing = InventoryFetchException(
            message = "FetchInventoryDescendents2 capability is not available.",
        ).toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_capability_unavailable), invFetchCapMissing)
        assertFalse(invFetchCapMissing.contains("FetchInventoryDescendents2"))

        val invFetchHttp = InventoryFetchException(
            message = "Inventory service answered HTTP 502",
            statusCode = 502,
        ).toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_server_request_failed), invFetchHttp)
        assertFalse(invFetchHttp.contains("502"))

        val wrappedTimeout = RuntimeException(
            "Wrapper message",
            SocketTimeoutException("connect timed out"),
        ).toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_timeout), wrappedTimeout)

        val unknown = IllegalArgumentException("Internal stack detail: bad pcode=47")
            .toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_generic), unknown)
        assertFalse(unknown.contains("pcode=47"))

        val deConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        val deContext = context.createConfigurationContext(deConfig)
        val deTimeout = SocketTimeoutException("timed out").toUserFacingError(deContext)
        assertNotEquals(timeoutMsg, deTimeout)
    }

    @Test
    fun capabilityResourceErrorMapsWithoutLeakingHttpCodesOrInternalFields() {
        val httpErr = CapabilityResourceResult.Error(
            "LandResources HTTP 500: missing script_memory_used field",
        ).toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_server_request_failed), httpErr)
        assertFalse(httpErr.contains("500"))
        assertFalse(httpErr.contains("script_memory_used"))

        val capErr = CapabilityResourceResult.Error(
            "ObjectMedia capability is not available in this region.",
        ).toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_capability_unavailable), capErr)
        assertFalse(capErr.contains("ObjectMedia"))

        val unknownErr = CapabilityResourceResult.Error(
            "Unexpected LLSD map key: parcel_prim_capacity",
        ).toUserFacingError(context)
        assertEquals(context.getString(R.string.core_error_generic), unknownErr)
        assertFalse(unknownErr.contains("parcel_prim_capacity"))
    }

    @Test
    fun proxyValidationErrorsLocalizeAllCodesInEnglishAndGerman() {
        val enContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val deContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )

        for (error in ProxyValidationError.entries) {
            val invalid = ProxyValidationResult.Invalid(
                error = error,
                message = "Hardcoded English fallback",
                invalidHost = "bad host/1",
            )
            val enMsg = invalid.toLocalizedMessage(enContext)
            val deMsg = invalid.toLocalizedMessage(deContext)
            assertTrue("Expected non-blank English message for $error", enMsg.isNotBlank())
            assertTrue("Expected non-blank German message for $error", deMsg.isNotBlank())
            assertFalse("Unformatted placeholder in English $error: $enMsg", enMsg.contains("%1$"))
            assertFalse("Unformatted placeholder in German $error: $deMsg", deMsg.contains("%1$"))
            assertNotEquals("Expected localized German message for $error", enMsg, deMsg)
            assertFalse("Should not leak raw core message for $error", deMsg.contains("Hardcoded English fallback"))
            if (error == ProxyValidationError.HTTP_HOST_INVALID || error == ProxyValidationError.SOCKS5_HOST_INVALID) {
                assertTrue("Expected invalid host in English $error: $enMsg", enMsg.contains("bad host/1"))
                assertTrue("Expected invalid host in German $error: $deMsg", deMsg.contains("bad host/1"))
            }
            if (error == ProxyValidationError.HTTP_PORT_INVALID || error == ProxyValidationError.SOCKS5_PORT_INVALID) {
                assertTrue(enMsg.contains(ProxyConfig.MIN_PORT.toString()))
                assertTrue(enMsg.contains(ProxyConfig.MAX_PORT.toString()))
                assertTrue(deMsg.contains(ProxyConfig.MAX_PORT.toString()))
            }
            if (error == ProxyValidationError.SOCKS5_CREDENTIALS_TOO_LONG) {
                assertTrue(enMsg.contains(ProxyConfig.MAX_SOCKS5_CREDENTIAL_BYTES.toString()))
                assertTrue(deMsg.contains(ProxyConfig.MAX_SOCKS5_CREDENTIAL_BYTES.toString()))
            }
        }
    }

    @Test
    fun proxyTestResultsLocalizeOutcomesAndSanitizeExceptions() {
        val enContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val deContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )

        val direct = ProxyTestResult.Success(
            summary = "Direct connection active (no proxy enabled)",
            latencyMs = 0L,
            directConnection = true,
        )
        val enDirect = direct.toLocalizedMessage(enContext)
        val deDirect = direct.toLocalizedMessage(deContext)
        assertEquals(enContext.getString(R.string.settings_proxy_test_direct_active), enDirect)
        assertEquals(deContext.getString(R.string.settings_proxy_test_direct_active), deDirect)
        assertNotEquals(enDirect, deDirect)

        val combined = ProxyTestResult.Success(
            summary = "SOCKS5 handshake verified · HTTP proxy reachable",
            latencyMs = 42L,
            socks5Verified = true,
            httpReachable = true,
        )
        val enCombined = combined.toLocalizedMessage(enContext)
        val deCombined = combined.toLocalizedMessage(deContext)
        assertTrue(enCombined.contains(enContext.getString(R.string.settings_proxy_test_socks5_verified)))
        assertTrue(enCombined.contains(enContext.getString(R.string.settings_proxy_test_http_reachable)))
        assertTrue(enCombined.contains("42"))
        assertTrue(deCombined.contains(deContext.getString(R.string.settings_proxy_test_socks5_verified)))
        assertTrue(deCombined.contains(deContext.getString(R.string.settings_proxy_test_http_reachable)))
        assertTrue(deCombined.contains("42"))
        assertNotEquals(enCombined, deCombined)

        val invalidConfig = ProxyTestResult.Failure(
            message = "Enter a SOCKS5 proxy host.",
            kind = ProxyTestFailureKind.INVALID_CONFIG,
            validationError = ProxyValidationResult.Invalid(
                error = ProxyValidationError.SOCKS5_HOST_EMPTY,
                message = "Enter a SOCKS5 proxy host.",
            ),
        )
        assertEquals(
            deContext.getString(R.string.settings_proxy_error_socks5_host_empty),
            invalidConfig.toLocalizedMessage(deContext),
        )

        val socks5Timeout = ProxyTestResult.Failure(
            message = "SOCKS5 proxy (127.0.0.1:1080) failed: SocketTimeoutException",
            kind = ProxyTestFailureKind.SOCKS5_FAILED,
            host = "127.0.0.1",
            port = 1080,
            cause = SocketTimeoutException("connect timed out internal-detail-xyz"),
        )
        val enSocksTimeout = socks5Timeout.toLocalizedMessage(enContext)
        val deSocksTimeout = socks5Timeout.toLocalizedMessage(deContext)
        assertTrue(enSocksTimeout.contains("127.0.0.1:1080"))
        assertTrue(enSocksTimeout.contains(enContext.getString(R.string.core_error_timeout)))
        assertFalse(enSocksTimeout.contains("SocketTimeoutException"))
        assertFalse(enSocksTimeout.contains("internal-detail-xyz"))
        assertTrue(deSocksTimeout.contains(deContext.getString(R.string.core_error_timeout)))
        assertNotEquals(enSocksTimeout, deSocksTimeout)

        val socks5Unclassified = ProxyTestResult.Failure(
            message = "SOCKS5 proxy (proxy.campus.edu:1080) failed: auth status=0x01",
            kind = ProxyTestFailureKind.SOCKS5_FAILED,
            host = "proxy.campus.edu",
            port = 1080,
            cause = IOException("SOCKS5 RFC1929 auth rejected status=0x01"),
        )
        val deSocksGeneric = socks5Unclassified.toLocalizedMessage(deContext)
        assertTrue(deSocksGeneric.contains("proxy.campus.edu:1080"))
        assertTrue(deSocksGeneric.contains(deContext.getString(R.string.settings_proxy_test_failed_generic)))
        assertFalse(deSocksGeneric.contains("RFC1929"))
        assertFalse(deSocksGeneric.contains("0x01"))
        assertFalse(deSocksGeneric.contains("IOException"))

        val httpUnreachable = ProxyTestResult.Failure(
            message = "HTTP proxy (proxy.example.net:8080) unreachable: ConnectException",
            kind = ProxyTestFailureKind.HTTP_UNREACHABLE,
            host = "proxy.example.net",
            port = 8080,
            cause = ConnectException("Failed to connect to /10.0.0.99:8080"),
        )
        val deHttpUnreachable = httpUnreachable.toLocalizedMessage(deContext)
        assertTrue(deHttpUnreachable.contains("proxy.example.net:8080"))
        assertTrue(deHttpUnreachable.contains(deContext.getString(FeatureInventoryR.string.core_error_offline)))
        assertFalse(deHttpUnreachable.contains("ConnectException"))
        assertFalse(deHttpUnreachable.contains("10.0.0.99"))

        val httpNullCause = ProxyTestResult.Failure(
            message = "Raw internal message",
            kind = ProxyTestFailureKind.HTTP_UNREACHABLE,
            host = null,
            port = null,
            cause = null,
        )
        val deHttpNullCause = httpNullCause.toLocalizedMessage(deContext)
        assertTrue(deHttpNullCause.contains(deContext.getString(R.string.settings_proxy_test_failed_generic)))
        assertFalse(deHttpNullCause.contains("Raw internal message"))
    }

    @Test
    fun allAppearanceSyncStatesFormatLocalizedWithoutMissingPlaceholders() {
        val states = listOf(
            AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
            AppearanceSyncState.Uploading(AppearanceUploadStage.SavingNewShape),
            AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)),
            AppearanceSyncState.Uploading(AppearanceUploadStage.SavingNewWearable(WearableType.SHIRT)),
            AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE),
            AppearanceSyncState.Baking(AppearanceBakeStage.SYNCING_BODY_SHAPE),
            AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SyncedToGrid),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.BakedOnGrid),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SyncedBodyShape),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedNewShapeBaked("Athletic")),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedNewShapeSynced("Athletic")),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedBodyShape("Athletic")),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndEquippedNewShape("Athletic")),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearable(WearableType.TATTOO, "Tribal")),
            AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearableCopyBaked("Tribal Copy")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.NotConnected),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.RlvaShapeRestricted),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.WornShapeMetadataUnavailable),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.WornShapeNoModify),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeUploadedBakeFailed, persisted = true),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.WearableUploadedBakeFailed, persisted = true),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeHttpError(503)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed(null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed("timeout")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.LegacyBakeFailed(null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.LegacyBakeFailed("no cap")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed(null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed("rejected")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveShapeFailed(isNewShape = false, detail = null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveShapeFailed(isNewShape = false, detail = "403")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveShapeFailed(isNewShape = true, detail = null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveShapeFailed(isNewShape = true, detail = "quota")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveWearableFailed(isCopy = false, detail = null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveWearableFailed(isCopy = false, detail = "403")),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveWearableFailed(isCopy = true, detail = null)),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.SaveWearableFailed(isCopy = true, detail = "403")),
        )

        assertEquals("", AppearanceSyncState.Idle.formatLocalized(context))
        for (state in states) {
            val rendered = state.formatLocalized(context)
            assertTrue("Expected non-blank text for $state", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $state -> $rendered", rendered.contains("%1$"))
        }

        val httpRendered = AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeHttpError(503))
            .formatLocalized(context)
        assertTrue(httpRendered.contains("503"))

        val deContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )
        assertNotEquals(
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.NotConnected).formatLocalized(context),
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.NotConnected).formatLocalized(deContext),
        )
    }

    @Test
    fun avatarHealthOutcomesFormatLocalizedPluralsAcrossLocales() {
        val outcomes = listOf(
            AvatarHealthOutcome.Offline,
            AvatarHealthOutcome.OfflineLocalSkeletonReset,
            AvatarHealthOutcome.NoAnimationSelected,
            AvatarHealthOutcome.StoppedActiveAnimations(1),
            AvatarHealthOutcome.StoppedActiveAnimations(3),
            AvatarHealthOutcome.StoppedAnimationsAndRevokedObjects(1, 1),
            AvatarHealthOutcome.StoppedAnimationsAndRevokedObjects(2, 5),
            AvatarHealthOutcome.StoppedSingleAnimation,
            AvatarHealthOutcome.StoppedSingleAnimationAndRevokedSource(revokedSource = false),
            AvatarHealthOutcome.StoppedSingleAnimationAndRevokedSource(revokedSource = true),
            AvatarHealthOutcome.RefreshedAttachments(1),
            AvatarHealthOutcome.RefreshedAttachments(4),
            AvatarHealthOutcome.RequestedAppearanceUpdate,
            AvatarHealthOutcome.FullAvatarResetComplete,
            AvatarHealthOutcome.CharacterTestInProgress(CharacterTestGender.MALE),
            AvatarHealthOutcome.CharacterTestInProgress(CharacterTestGender.FEMALE),
            AvatarHealthOutcome.CharacterTestComplete(CharacterTestGender.MALE, "Male Shape & Outfit"),
            AvatarHealthOutcome.CharacterTestCompleteWithBackup(
                CharacterTestGender.FEMALE,
                "Female Shape & Outfit",
                "Character Test Backup 2026-12-30 14:00",
            ),
            AvatarHealthOutcome.CharacterTestBlockedByRlva(),
            AvatarHealthOutcome.CharacterTestBlockedByRlva("@remoutfit=n"),
            AvatarHealthOutcome.CharacterTestStarterFolderMissing(CharacterTestGender.MALE),
            AvatarHealthOutcome.CharacterTestStarterFolderMissing(CharacterTestGender.FEMALE),
            AvatarHealthOutcome.CharacterTestFailed(),
            AvatarHealthOutcome.CharacterTestFailed("Backup failed"),
        )

        for (outcome in outcomes) {
            val rendered = AvatarHealthActionResult(success = true, outcome = outcome).formatLocalized(context)
            assertTrue("Expected non-blank text for $outcome", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $outcome -> $rendered", rendered.contains("%1$"))
        }

        val oneAnim = AvatarHealthOutcome.StoppedActiveAnimations(1).formatLocalized(context)
        val manyAnims = AvatarHealthOutcome.StoppedActiveAnimations(3).formatLocalized(context)
        assertTrue(oneAnim.contains("1"))
        assertTrue(manyAnims.contains("3"))
        assertNotEquals(oneAnim, manyAnims)

        val composed = AvatarHealthOutcome.StoppedAnimationsAndRevokedObjects(1, 2).formatLocalized(context)
        assertTrue(composed.contains("1"))
        assertTrue(composed.contains("2"))

        for (locale in listOf(Locale.forLanguageTag("ar"), Locale.forLanguageTag("ru"))) {
            val locCtx = context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(locale) },
            )
            val locComposed = AvatarHealthOutcome.StoppedAnimationsAndRevokedObjects(2, 5).formatLocalized(locCtx)
            assertTrue("Expected non-blank localized plural in $locale", locComposed.isNotBlank())
            assertNotEquals(composed, locComposed)
        }
    }

    @Test
    fun contactLinkErrorsSaveOutfitFailedAndInvalidSaleFormatLocalized() {
        val deContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )

        for (err in LinkValidationError.entries) {
            val en = LinkResult.Error(err).formatLocalized(context)
            val de = LinkResult.Error(err).formatLocalized(deContext)
            assertTrue("Expected non-blank EN text for $err", en.isNotBlank())
            assertTrue("Expected non-blank DE text for $err", de.isNotBlank())
            assertNotEquals("Expected DE translation to differ from EN for $err", en, de)
        }

        val saveFailed = SaveOutfitResult.Failed(
            failureReason = SessionNoticeReason.SaveOutfitAllLinksFailed(
                outfitName = "Evening",
                linkCount = 4,
                detail = "HTTP 403",
            ),
            rolledBack = true,
        )
        val saveFailedEn = saveFailed.formatLocalized(context)
        val saveFailedDe = saveFailed.formatLocalized(deContext)
        assertTrue(saveFailedEn.contains("Evening"))
        assertTrue(saveFailedEn.contains("4"))
        assertNotEquals(saveFailedEn, saveFailedDe)
        assertEquals(saveFailedEn, saveFailed.toUiText().asString(context))

        val invalidSale = BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE)
        val invalidSaleEn = invalidSale.formatLocalized(context)
        val invalidSaleDe = invalidSale.formatLocalized(deContext)
        assertTrue(invalidSaleEn.isNotBlank())
        assertNotEquals(invalidSaleEn, invalidSaleDe)
    }

    @Test
    fun terrainRawXferAndStudioPlanFailuresFormatLocalizedAcrossLocales() {
        val deContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )
        val arContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("ar")) },
        )
        val ruContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("ru")) },
        )

        val terrainFailures = listOf(
            TerrainRawXferFailure.DownloadInitiateTimeout,
            TerrainRawXferFailure.DownloadPacketTimeout,
            TerrainRawXferFailure.UploadTimeout,
            TerrainRawXferFailure.InvalidFileSize(actualBytes = 1024, expectedBytes = 851_968),
            TerrainRawXferFailure.TruncatedHeaderPacket,
            TerrainRawXferFailure.DownloadSizeExceeded(declaredBytes = 5_000_000, maxBytes = 4_194_304),
            TerrainRawXferFailure.DownloadSizeExceeded(declaredBytes = null, maxBytes = 4_194_304),
            TerrainRawXferFailure.SimulatorAbortedDownload(abortCode = -3),
            TerrainRawXferFailure.SimulatorAbortedUpload(abortCode = -9),
            TerrainRawXferFailure.SessionDisconnected,
            TerrainRawXferFailure.UploadPacketStalled(packetNumber = 17),
        )
        for (failure in terrainFailures) {
            val en = TerrainRawXferException(failure).formatLocalized(context)
            val de = TerrainRawXferException(failure).formatLocalized(deContext)
            assertTrue("Expected non-blank EN text for $failure", en.isNotBlank())
            assertFalse("Unformatted placeholder in $failure -> $en", en.contains("%1$"))
            assertNotEquals("Expected DE translation to differ from EN for $failure", en, de)
        }
        assertTrue(
            TerrainRawXferFailure.InvalidFileSize(1024, 851_968).formatLocalized(context).contains("851968"),
        )
        assertTrue(
            TerrainRawXferFailure.SimulatorAbortedDownload(-3).formatLocalized(context).contains("-3"),
        )
        assertTrue(
            TerrainRawXferFailure.UploadPacketStalled(17).formatLocalized(context).contains("17"),
        )

        val parseFailures = listOf(
            StudioPlanParseFailure.EmptyFile,
            StudioPlanParseFailure.InvalidJson,
            StudioPlanParseFailure.InvalidArchive,
            StudioPlanParseFailure.UnsupportedSchemaVersion(version = 2, expectedVersion = 1),
            StudioPlanParseFailure.RootIndexOutOfRange(rootIndex = 4, primCount = 1),
            StudioPlanParseFailure.RootIndexOutOfRange(rootIndex = 4, primCount = 3),
            StudioPlanParseFailure.InvalidLocalTextureId,
            StudioPlanParseFailure.PrimLimitExceeded(primCount = 300, maxPrims = 256),
        )
        for (failure in parseFailures) {
            val en = StudioPlanParseException(failure).formatLocalized(context)
            val de = StudioPlanParseException(failure).formatLocalized(deContext)
            val ar = StudioPlanParseException(failure).formatLocalized(arContext)
            val ru = StudioPlanParseException(failure).formatLocalized(ruContext)
            assertTrue("Expected non-blank EN text for $failure", en.isNotBlank())
            assertFalse("Unformatted placeholder in $failure -> $en", en.contains("%1$"))
            assertNotEquals("Expected DE translation to differ from EN for $failure", en, de)
            assertNotEquals("Expected AR translation to differ from EN for $failure", en, ar)
            assertNotEquals("Expected RU translation to differ from EN for $failure", en, ru)
        }

        val interruptionReasons = listOf(
            StudioPlanRezInterruptionReason.DisconnectedBeforeTextureUpload(textureIndex = 2, totalTextures = 4),
            StudioPlanRezInterruptionReason.DisconnectedBeforeMaterialUpload(materialIndex = 1, totalMaterials = 3),
            StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(rezzedCount = 1, totalPrims = 1),
            StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(rezzedCount = 2, totalPrims = 5),
            StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate(primName = "Arch"),
            StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim(primName = "Pillar"),
            StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(rezzedCount = 1),
            StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(rezzedCount = 3),
            StudioPlanRezInterruptionReason.ConnectionLost,
        )
        for (reason in interruptionReasons) {
            val outcome = StudioPlanRezOutcome.Interrupted(rezzedCount = 2, localIds = listOf(1L, 2L), interruptionReason = reason)
            val en = outcome.formatLocalized(context)
            val de = outcome.formatLocalized(deContext)
            val ar = outcome.formatLocalized(arContext)
            assertTrue("Expected non-blank EN text for $reason", en.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $en", en.contains("%1$"))
            assertNotEquals("Expected DE translation to differ from EN for $reason", en, de)
            assertNotEquals("Expected AR translation to differ from EN for $reason", en, ar)
        }
        assertTrue(
            StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate("Arch").formatLocalized(context).contains("Arch"),
        )

        val rezFailureReasons = listOf(
            StudioPlanRezFailureReason.MissingBundledAssetPayload(
                missingTextureIds = listOf(UUID.fromString("12345678-1111-4222-8333-444444444444")),
                missingMaterialIds = emptyList(),
            ),
            StudioPlanRezFailureReason.RezBlockedBySession(primName = "Door"),
            StudioPlanRezFailureReason.ObjectUpdateTimedOut(primName = "Roof"),
            StudioPlanRezFailureReason.UnexpectedError,
        )
        for (reason in rezFailureReasons) {
            val outcome = StudioPlanRezOutcome.Failed(rezzedCount = 1, localIds = listOf(1L), failureReason = reason)
            val en = outcome.formatLocalized(context)
            val de = outcome.formatLocalized(deContext)
            assertTrue("Expected non-blank EN text for $reason", en.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $en", en.contains("%1$"))
            assertNotEquals("Expected DE translation to differ from EN for $reason", en, de)
        }

        // UnexpectedError with a network cause should map through toUserFacingError without leaking raw text.
        val timeoutOutcome = StudioPlanRezOutcome.Failed(
            rezzedCount = 0,
            localIds = emptyList(),
            failureReason = StudioPlanRezFailureReason.UnexpectedError,
            cause = SocketTimeoutException("RAW_SECRET_DETAIL"),
        )
        val timeoutRendered = timeoutOutcome.formatLocalized(context)
        assertTrue(timeoutRendered.isNotBlank())
        assertFalse(timeoutRendered.contains("RAW_SECRET_DETAIL"))
    }

    @Test
    fun allDirectDeliveryErrorsAndActionExceptionsFormatLocalized() {
        val deContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )
        val longSnippet = "A".repeat(300)
        val variants = listOf(
            DirectDeliveryError.UnsupportedGrid(GridPlatform.OPENSIM),
            DirectDeliveryError.UnsupportedGrid(GridPlatform.LOCAL),
            DirectDeliveryError.MissingCapability,
            DirectDeliveryError.HttpFailure(503, null),
            DirectDeliveryError.HttpFailure(422, "Version folder is empty"),
            DirectDeliveryError.HttpFailure(500, longSnippet),
            DirectDeliveryError.InvalidResponse,
            DirectDeliveryError.LoadFailed,
            DirectDeliveryError.MissingStockFolder,
            DirectDeliveryError.StockFolderFetchFailed,
        )

        for (error in variants) {
            val en = error.formatLocalized(context)
            val de = error.formatLocalized(deContext)
            assertTrue("Expected non-blank EN text for $error", en.isNotBlank())
            assertTrue("Expected non-blank DE text for $error", de.isNotBlank())
            assertFalse("Unformatted placeholder in EN for $error -> $en", en.contains("%1$"))
            assertFalse("Unformatted placeholder in DE for $error -> $de", de.contains("%1$"))
            assertNotEquals("Expected DE translation to differ from EN for $error", en, de)
            assertEquals(en, error.toUiText().asString(context))
            assertEquals(de, error.toUiText().asString(deContext))
        }

        val httpWithDetail = DirectDeliveryError.HttpFailure(422, "Version folder is empty").formatLocalized(deContext)
        assertTrue(httpWithDetail.contains("422"))
        assertTrue(httpWithDetail.contains("Version folder is empty"))

        val httpLong = DirectDeliveryError.HttpFailure(500, longSnippet).formatLocalized(context)
        assertTrue(httpLong.contains("A".repeat(DirectDeliveryClient.MAX_ERROR_SNIPPET_CHARS)))
        assertFalse(httpLong.contains("A".repeat(DirectDeliveryClient.MAX_ERROR_SNIPPET_CHARS + 1)))

        // Action exception mapping: typed DirectDeliveryHttpException preserves typed error, never raw message.
        val httpEx = DirectDeliveryHttpException(
            statusCode = 422,
            message = "RAW ENGLISH HTTP DIAGNOSTIC",
            error = DirectDeliveryError.HttpFailure(422, "Version folder is empty"),
        )
        val httpExDe = httpEx.formatDirectDeliveryError(deContext)
        assertEquals(httpWithDetail, httpExDe)
        assertFalse(httpExDe.contains("RAW ENGLISH HTTP DIAGNOSTIC"))

        val unavailableEx = DirectDeliveryUnavailableException(
            statusCode = 404,
            message = "RAW ENGLISH DIAGNOSTIC MESSAGE",
            error = DirectDeliveryError.MissingCapability,
        )
        val unavailableDe = unavailableEx.formatDirectDeliveryError(deContext)
        assertEquals(DirectDeliveryError.MissingCapability.formatLocalized(deContext), unavailableDe)
        assertFalse(unavailableDe.contains("RAW ENGLISH DIAGNOSTIC MESSAGE"))

        // Network/timeout/generic exceptions map to localized resources and never leak e.message.
        val timeoutDe = SocketTimeoutException("raw socket timeout text").formatDirectDeliveryError(deContext)
        assertEquals(deContext.getString(R.string.core_error_timeout), timeoutDe)
        assertFalse(timeoutDe.contains("raw socket timeout text"))

        val offlineDe = UnknownHostException("raw dns failure").formatDirectDeliveryError(deContext)
        assertEquals(deContext.getString(FeatureInventoryR.string.core_error_offline), offlineDe)
        assertFalse(offlineDe.contains("raw dns failure"))

        val genericDe = IllegalStateException("internal raw english stack text").formatDirectDeliveryError(deContext)
        assertEquals(DirectDeliveryError.LoadFailed.formatLocalized(deContext), genericDe)
        assertFalse(genericDe.contains("internal raw english stack text"))
    }

    @Test
    fun allGroupModerationFailureReasonsFormatLocalizedAcrossLocales() {
        val locales = listOf(
            Locale.GERMAN,
            Locale.FRENCH,
            Locale.forLanguageTag("es"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ru"),
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.SIMPLIFIED_CHINESE,
            Locale.ITALIAN,
            Locale.forLanguageTag("pt-BR"),
        )
        val localizedContexts = locales.map { locale ->
            locale to context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(locale) },
            )
        }

        for (reason in GroupModerationFailureReason.entries) {
            val en = reason.formatLocalized(context)
            assertTrue("Expected non-blank EN text for $reason", en.isNotBlank())
            assertFalse("Unformatted placeholder in EN for $reason -> $en", en.contains("%1$"))
            for ((locale, locCtx) in localizedContexts) {
                val translated = reason.formatLocalized(locCtx)
                assertTrue("Expected non-blank ${locale.toLanguageTag()} text for $reason", translated.isNotBlank())
                assertFalse(
                    "Unformatted placeholder in ${locale.toLanguageTag()} for $reason -> $translated",
                    translated.contains("%1$"),
                )
                assertNotEquals(
                    "Expected ${locale.toLanguageTag()} translation to differ from EN for $reason",
                    en,
                    translated,
                )
            }
        }
    }

    @Test
    fun inventoryAndAnimationExplorerLocalizationResolvesAcrossAllTenNonEnglishLocales() {
        val locales = listOf(
            Locale.GERMAN,
            Locale.FRENCH,
            Locale.forLanguageTag("es"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ru"),
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.SIMPLIFIED_CHINESE,
            Locale.ITALIAN,
            Locale.forLanguageTag("pt-BR"),
        )
        val localizedContexts = locales.map { locale ->
            locale to context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(locale) },
            )
        }

        // Verify InventoryActionLogic.formatRelativeAge and AnimationExplorerLogic.formatRelativeAge
        val nowSec = 1_765_100_000L
        val nowMs = nowSec * 1_000L
        assertNull(InventoryActionLogic.formatRelativeAge(0, nowSec, context, Locale.ENGLISH))
        assertEquals("—", AnimationExplorerLogic.formatRelativeAge(0L, nowMs, context, Locale.ENGLISH))
        assertEquals("Just now", InventoryActionLogic.formatRelativeAge((nowSec - 30L).toInt(), nowSec, context, Locale.ENGLISH))
        assertEquals("15m ago", InventoryActionLogic.formatRelativeAge((nowSec - 900L).toInt(), nowSec, context, Locale.ENGLISH))
        assertEquals("2h ago", InventoryActionLogic.formatRelativeAge((nowSec - 7_200L).toInt(), nowSec, context, Locale.ENGLISH))
        assertEquals("3d ago", InventoryActionLogic.formatRelativeAge((nowSec - 3L * 86_400L).toInt(), nowSec, context, Locale.ENGLISH))
        assertEquals("2mo ago", InventoryActionLogic.formatRelativeAge((nowSec - 65L * 86_400L).toInt(), nowSec, context, Locale.ENGLISH))
        assertEquals("65d ago", AnimationExplorerLogic.formatRelativeAge(nowMs - 65L * 86_400_000L, nowMs, context, Locale.ENGLISH))

        val enAges = listOf(30L, 900L, 7_200L, 3L * 86_400L, 65L * 86_400L).map { delta ->
            delta to InventoryActionLogic.formatRelativeAge((nowSec - delta).toInt(), nowSec, context, Locale.ENGLISH)!!
        }
        val enFolderAndItemMeta = listOf(
            FeatureInventoryR.string.inventory_item_subtitle_worn_layer to context.getString(FeatureInventoryR.string.inventory_item_subtitle_worn_layer, "Shirt"),
            FeatureInventoryR.string.inventory_item_subtitle_attached to context.getString(FeatureInventoryR.string.inventory_item_subtitle_attached, "Object"),
            R.string.inventory_folder_meta_library_readonly to context.getString(R.string.inventory_folder_meta_library_readonly, "Library"),
            R.string.inventory_folder_meta_system to context.getString(R.string.inventory_folder_meta_system, "My Inventory"),
            R.string.inventory_folder_meta_folder to context.getString(R.string.inventory_folder_meta_folder, "My Inventory"),
        )

        for ((locale, locCtx) in localizedContexts) {
            val tag = locale.toLanguageTag()
            for ((delta, enAge) in enAges) {
                val localizedAge = InventoryActionLogic.formatRelativeAge((nowSec - delta).toInt(), nowSec, locCtx, locale)!!
                assertTrue("Expected non-blank $tag age for delta=$delta", localizedAge.isNotBlank())
                assertFalse("Unformatted placeholder in $tag age: $localizedAge", localizedAge.contains("%1$"))
                assertNotEquals("Expected $tag age to differ from EN for delta=$delta", enAge, localizedAge)
            }
            val animLocalizedAge = AnimationExplorerLogic.formatRelativeAge(nowMs - 900_000L, nowMs, locCtx, locale)
            assertNotEquals("Expected $tag animation age to differ from EN", "15m ago", animLocalizedAge)
            if (locale.language == "ar") {
                assertTrue(
                    "Arabic relative age must include LRI/PDI BiDi isolation: $animLocalizedAge",
                    animLocalizedAge.contains(app.linkpoint.viewer.ui.components.LocaleFormatters.LRI) &&
                        animLocalizedAge.contains(app.linkpoint.viewer.ui.components.LocaleFormatters.PDI),
                )
            }

            // Verify AssetTypeFilterChip labelRes and assetTypeLabel(type, context)
            for (chip in InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS) {
                val chipLabel = locCtx.getString(chip.labelRes)
                assertTrue("Expected non-blank $tag chip label for ${chip.label}", chipLabel.isNotBlank())
                assertEquals(
                    "Chip labelRes should match assetTypeLabel for ${chip.label} in $tag",
                    InventoryActionLogic.assetTypeLabel(chip.assetType, locCtx),
                    chipLabel,
                )
            }
            assertNotEquals(
                "Expected $tag Clothing asset type to differ from EN",
                InventoryActionLogic.assetTypeLabel(InventoryActionLogic.ASSET_CLOTHING, context),
                InventoryActionLogic.assetTypeLabel(InventoryActionLogic.ASSET_CLOTHING, locCtx),
            )

            // Verify new worn/attached/folder metadata resources
            for ((resId, enValue) in enFolderAndItemMeta) {
                val arg = when (resId) {
                    FeatureInventoryR.string.inventory_item_subtitle_worn_layer -> "Shirt"
                    FeatureInventoryR.string.inventory_item_subtitle_attached -> "Object"
                    R.string.inventory_folder_meta_library_readonly -> "Library"
                    else -> "My Inventory"
                }
                val translated = locCtx.getString(resId, arg)
                assertTrue("Expected non-blank $tag text for resId=$resId", translated.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for resId=$resId -> $translated", translated.contains("%1$"))
                assertNotEquals("Expected $tag metadata to differ from EN for resId=$resId", enValue, translated)
            }
        }
    }

    @Test
    fun accountMaturityVideoBlockAndLovenseErrorsLocalizeAcrossAllTenLocales() {
        val enContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val nonEnglishLocales = listOf(
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("de"),
            Locale.forLanguageTag("es"),
            Locale.forLanguageTag("fr"),
            Locale.forLanguageTag("it"),
            Locale.forLanguageTag("ja"),
            Locale.forLanguageTag("ko"),
            Locale.forLanguageTag("pt-BR"),
            Locale.forLanguageTag("ru"),
            Locale.forLanguageTag("zh-CN"),
        )
        val localizedContexts = nonEnglishLocales.map { locale ->
            locale to context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(locale) },
            )
        }

        val maturityErrors = listOf(
            AccountMaturityError.Disconnected,
            AccountMaturityError.MissingGridLimit,
            AccountMaturityError.ExceedsEligibility(
                requested = MaturityRating.ADULT,
                maxAllowed = MaturityRating.MODERATE,
            ),
            AccountMaturityError.UnsupportedCapabilities,
            AccountMaturityError.HttpRejected(503),
            AccountMaturityError.Timeout,
            AccountMaturityError.NetworkUnavailable,
            AccountMaturityError.UpdateFailed,
        )
        val lovenseErrors = listOf(
            LovenseError.Disabled,
            LovenseError.CompanionUnreachable(),
            LovenseError.CompanionUnreachable("ECONNREFUSED"),
            LovenseError.HttpStatus(502),
            LovenseError.ApiError(402),
            LovenseError.ApiError(402, "Toy not found"),
            LovenseError.TestPulseFailed(),
            LovenseError.TestPulseFailed("Timed out"),
            LovenseError.CommandFailed(),
            LovenseError.CommandFailed("Socket closed"),
        )

        val enMaturity = maturityErrors.associateWith { it.formatLocalized(enContext) }
        val enLovense = lovenseErrors.associateWith { it.formatLocalized(enContext) }
        val enVideoBlocks = VideoPolicyBlockReason.entries.associateWith { enContext.getString(it.labelRes()) }
        val enLovensePrefix = enContext.getString(R.string.settings_lovense_error_status, "detail")

        // Verify English rendering includes expected dynamic arguments and no raw placeholders.
        for ((err, rendered) in enMaturity) {
            assertTrue("Expected non-blank EN maturity error for $err", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%1$"))
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%2$"))
        }
        assertTrue(enMaturity.getValue(AccountMaturityError.HttpRejected(503)).contains("503"))
        assertTrue(enMaturity.getValue(AccountMaturityError.Timeout).contains("timed out", ignoreCase = true))
        assertTrue(enMaturity.getValue(AccountMaturityError.NetworkUnavailable).contains("internet", ignoreCase = true))

        for ((err, rendered) in enLovense) {
            assertTrue("Expected non-blank EN lovense error for $err", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%1$"))
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%2$"))
        }
        assertTrue(enLovense.getValue(LovenseError.HttpStatus(502)).contains("502"))
        assertTrue(enLovense.getValue(LovenseError.ApiError(402, "Toy not found")).contains("402"))
        assertTrue(enLovense.getValue(LovenseError.ApiError(402, "Toy not found")).contains("Toy not found"))

        for ((locale, locCtx) in localizedContexts) {
            val tag = locale.toLanguageTag()

            // AccountMaturityError across all 10 locales
            val localizedAdult = locCtx.getString(MaturityRating.ADULT.labelRes())
            val localizedModerate = locCtx.getString(MaturityRating.MODERATE.labelRes())
            for ((err, enText) in enMaturity) {
                val localized = err.formatLocalized(locCtx)
                assertTrue("Expected non-blank $tag maturity error for $err", localized.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%1$"))
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%2$"))
                assertNotEquals("Expected $tag maturity error to differ from EN for $err", enText, localized)
                if (err is AccountMaturityError.ExceedsEligibility) {
                    assertTrue(
                        "Expected $tag ExceedsEligibility to contain localized Adult ($localizedAdult): $localized",
                        localized.contains(localizedAdult),
                    )
                    assertTrue(
                        "Expected $tag ExceedsEligibility to contain localized Moderate ($localizedModerate): $localized",
                        localized.contains(localizedModerate),
                    )
                }
            }

            // VideoPolicyBlockReason across all 10 locales
            for ((reason, enText) in enVideoBlocks) {
                val localized = locCtx.getString(reason.labelRes())
                assertTrue("Expected non-blank $tag video block for $reason", localized.isNotBlank())
                assertNotEquals("Expected $tag video block to differ from EN for $reason", enText, localized)
            }

            // LovenseError across all 10 locales
            for ((err, enText) in enLovense) {
                val localized = err.formatLocalized(locCtx)
                assertTrue("Expected non-blank $tag lovense error for $err", localized.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%1$"))
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%2$"))
                assertNotEquals("Expected $tag lovense error to differ from EN for $err", enText, localized)
            }

            // Localized "Error: %1$s" prefix
            val localizedPrefix = locCtx.getString(R.string.settings_lovense_error_status, "detail")
            assertTrue("Expected non-blank $tag lovense error status", localizedPrefix.isNotBlank())
            assertTrue("Expected detail in $tag lovense error status: $localizedPrefix", localizedPrefix.contains("detail"))
            assertNotEquals("Expected $tag lovense error prefix to differ from EN", enLovensePrefix, localizedPrefix)
        }
    }

    @Test
    fun materialPathfindingAndRegionDebugConsoleErrorsLocalizeAcrossAllTenLocales() {
        val enContext = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val nonEnglishLocales = listOf(
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("de"),
            Locale.forLanguageTag("es"),
            Locale.forLanguageTag("fr"),
            Locale.forLanguageTag("it"),
            Locale.forLanguageTag("ja"),
            Locale.forLanguageTag("ko"),
            Locale.forLanguageTag("pt-BR"),
            Locale.forLanguageTag("ru"),
            Locale.forLanguageTag("zh-CN"),
        )
        val localizedContexts = nonEnglishLocales.map { locale ->
            locale to context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(locale) },
            )
        }

        // 1. Every MaterialAuthoringError enum value (both unnamed/plain and with arguments)
        val enMaterialPlain = MaterialAuthoringError.entries.associateWith { it.formatLocalized(enContext) }
        val enMaterialRich = MaterialAuthoringError.entries.associateWith {
            it.formatLocalized(
                context = enContext,
                itemName = "Brushed Brass",
                httpStatus = 503,
                detail = "Quota exceeded",
            )
        }
        for ((err, rendered) in enMaterialPlain) {
            assertTrue("Expected non-blank EN material error for $err", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%1$"))
        }
        for ((err, rendered) in enMaterialRich) {
            assertTrue("Expected non-blank EN rich material error for $err", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%1$"))
        }
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.NOT_A_MATERIAL).contains("Brushed Brass"))
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.NO_MODIFY_PERMISSION).contains("Brushed Brass"))
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.CREATE_TIMEOUT).contains("Brushed Brass"))
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.UPDATE_REQUEST_HTTP_ERROR).contains("503"))
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.UPLOAD_HTTP_ERROR).contains("503"))
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.UPLOAD_DENIED_BY_REGION).contains("Quota exceeded"))
        assertTrue(enMaterialRich.getValue(MaterialAuthoringError.SAVE_FAILED_STATE).contains("Quota exceeded"))

        val validationEx = MaterialAuthoringValidationException(
            error = MaterialAuthoringError.NO_MODIFY_PERMISSION,
            itemName = "Brushed Brass",
            message = "Raw English validation message",
        )
        assertEquals(
            enMaterialRich.getValue(MaterialAuthoringError.NO_MODIFY_PERMISSION),
            validationEx.formatLocalizedMaterialError(enContext),
        )
        val ioEx = MaterialAuthoringIoException(
            error = MaterialAuthoringError.UPLOAD_HTTP_ERROR,
            httpStatus = 503,
            message = "Raw English IO message",
        )
        assertEquals(
            enMaterialRich.getValue(MaterialAuthoringError.UPLOAD_HTTP_ERROR),
            ioEx.formatLocalizedMaterialError(enContext),
        )
        val genericMaterialFallback = IllegalStateException("internal pcode=99")
            .formatLocalizedMaterialError(enContext, R.string.material_editor_save_failed)
        assertEquals(enContext.getString(R.string.material_editor_save_failed), genericMaterialFallback)
        assertFalse(genericMaterialFallback.contains("pcode=99"))

        // 2. Every PathfindingError subtype (14)
        val pathfindingErrors = listOf(
            PathfindingError.UnavailableInRegion,
            PathfindingError.PermissionDeniedNavMesh,
            PathfindingError.PermissionDeniedTerrain,
            PathfindingError.CapabilityUnavailable("NavMeshGenerationStatus"),
            PathfindingError.InvalidLinksetUseType,
            PathfindingError.HttpError("ObjectNavMeshProperties", 502),
            PathfindingError.AgentStateLoadFailed,
            PathfindingError.NavMeshStatusLoadFailed,
            PathfindingError.RefreshFailed,
            PathfindingError.RebakeFailed,
            PathfindingError.LinksetUpdateFailed,
            PathfindingError.TerrainWalkabilityUpdateFailed,
            PathfindingError.RlvaEditRestricted,
            PathfindingError.RlvaInteractRestricted,
        )
        val enPathfinding = pathfindingErrors.associateWith { it.formatLocalized(enContext) }
        for ((err, rendered) in enPathfinding) {
            assertTrue("Expected non-blank EN pathfinding error for $err", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%1$"))
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%2$"))
        }
        assertEquals(
            enContext.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted),
            enPathfinding.getValue(PathfindingError.RlvaEditRestricted),
        )
        assertEquals(
            enContext.getString(R.string.core_notice_rlva_interact_restricted),
            enPathfinding.getValue(PathfindingError.RlvaInteractRestricted),
        )
        assertTrue(
            enPathfinding.getValue(PathfindingError.CapabilityUnavailable("NavMeshGenerationStatus"))
                .contains("NavMeshGenerationStatus"),
        )
        val httpPathfindingEn = enPathfinding.getValue(PathfindingError.HttpError("ObjectNavMeshProperties", 502))
        assertTrue(httpPathfindingEn.contains("ObjectNavMeshProperties"))
        assertTrue(httpPathfindingEn.contains("502"))

        val pathfindingEx = PathfindingException(
            error = PathfindingError.PermissionDeniedNavMesh,
            message = "Raw English pathfinding error",
        )
        assertEquals(
            enPathfinding.getValue(PathfindingError.PermissionDeniedNavMesh),
            pathfindingEx.formatLocalizedPathfindingError(enContext, R.string.settings_estate_pathfinding_refresh_failed),
        )
        val genericPathfindingFallback = IllegalStateException("internal navmesh detail")
            .formatLocalizedPathfindingError(enContext, R.string.settings_estate_pathfinding_refresh_failed)
        assertEquals(
            enContext.getString(R.string.settings_estate_pathfinding_refresh_failed),
            genericPathfindingFallback,
        )
        assertFalse(genericPathfindingFallback.contains("navmesh detail"))

        // 3. Every RegionDebugConsoleError subtype (6, including with/without detail)
        val consoleErrors = listOf(
            RegionDebugConsoleError.NotConnected,
            RegionDebugConsoleError.PermissionDenied,
            RegionDebugConsoleError.CapabilityUnavailable,
            RegionDebugConsoleError.HttpError("SimConsoleAsync", 500),
            RegionDebugConsoleError.RequestFailed(),
            RegionDebugConsoleError.RequestFailed("Connection reset"),
            RegionDebugConsoleError.Unknown,
        )
        val enConsole = consoleErrors.associateWith { it.formatLocalized(enContext) }
        for ((err, rendered) in enConsole) {
            assertTrue("Expected non-blank EN console error for $err", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%1$"))
            assertFalse("Unformatted placeholder in $err -> $rendered", rendered.contains("%2$"))
        }
        val httpConsoleEn = enConsole.getValue(RegionDebugConsoleError.HttpError("SimConsoleAsync", 500))
        assertTrue(httpConsoleEn.contains("SimConsoleAsync"))
        assertTrue(httpConsoleEn.contains("500"))
        assertTrue(enConsole.getValue(RegionDebugConsoleError.RequestFailed("Connection reset")).contains("Connection reset"))

        // 4. Verify all 10 non-English locales differ from English for every error variant
        for ((locale, locCtx) in localizedContexts) {
            val tag = locale.toLanguageTag()
            for ((err, enText) in enMaterialPlain) {
                val localized = err.formatLocalized(locCtx)
                assertTrue("Expected non-blank $tag material error for $err", localized.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%1$"))
                assertNotEquals("Expected $tag material error to differ from EN for $err", enText, localized)
            }
            for ((err, enText) in enMaterialRich) {
                val localized = err.formatLocalized(
                    context = locCtx,
                    itemName = "Brushed Brass",
                    httpStatus = 503,
                    detail = "Quota exceeded",
                )
                assertTrue("Expected non-blank $tag rich material error for $err", localized.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%1$"))
                assertNotEquals("Expected $tag rich material error to differ from EN for $err", enText, localized)
            }
            for ((err, enText) in enPathfinding) {
                val localized = err.formatLocalized(locCtx)
                assertTrue("Expected non-blank $tag pathfinding error for $err", localized.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%1$"))
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%2$"))
                assertNotEquals("Expected $tag pathfinding error to differ from EN for $err", enText, localized)
            }
            for ((err, enText) in enConsole) {
                val localized = err.formatLocalized(locCtx)
                assertTrue("Expected non-blank $tag console error for $err", localized.isNotBlank())
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%1$"))
                assertFalse("Unformatted placeholder in $tag for $err -> $localized", localized.contains("%2$"))
                assertNotEquals("Expected $tag console error to differ from EN for $err", enText, localized)
            }
        }

        // 5. Verify formatRegionDebugConsoleCopyPayload localizes ERROR and REGION_DIVIDER while preserving RESPONSE verbatim
        val deContext = localizedContexts.first { it.first == Locale.GERMAN }.second
        val entries = listOf(
            RegionDebugConsoleEntry(
                id = 1L,
                timestampMs = 0L,
                kind = RegionDebugConsoleEntryKind.REGION_DIVIDER,
                text = "Ahern",
                regionName = "Ahern",
            ),
            RegionDebugConsoleEntry(
                id = 2L,
                timestampMs = 1_000L,
                kind = RegionDebugConsoleEntryKind.COMMAND,
                text = "get version",
            ),
            RegionDebugConsoleEntry(
                id = 3L,
                timestampMs = 2_000L,
                kind = RegionDebugConsoleEntryKind.RESPONSE,
                text = "Second Life Server 2026.04.01.12345",
            ),
            RegionDebugConsoleEntry(
                id = 4L,
                timestampMs = 3_000L,
                kind = RegionDebugConsoleEntryKind.ERROR,
                text = "Region Debug Console requires Estate Manager or God permission.",
                errorReason = RegionDebugConsoleError.PermissionDenied,
            ),
        )
        val enPayload = formatRegionDebugConsoleCopyPayload(
            context = enContext,
            entries = entries,
            zoneId = ZoneOffset.UTC,
            locale = Locale.ENGLISH,
        )
        val dePayload = formatRegionDebugConsoleCopyPayload(
            context = deContext,
            entries = entries,
            zoneId = ZoneOffset.UTC,
            locale = Locale.GERMAN,
        )
        assertTrue(dePayload.contains("Second Life Server 2026.04.01.12345"))
        assertTrue(dePayload.contains("Ahern"))
        assertFalse("German payload must not contain raw English error prose", dePayload.contains("requires Estate Manager or God permission"))
        assertFalse("German payload must not contain English ERROR prefix", dePayload.contains("] ERROR:"))
        assertFalse("German payload must not contain English divider", dePayload.contains("--- Entered Ahern ---"))
        assertNotEquals(enPayload, dePayload)
    }
}
