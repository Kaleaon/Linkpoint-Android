package app.linkpoint.viewer.ui

import android.app.Application
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.chat.AutoReplaceImportFailureReason
import app.linkpoint.core.inventory.LinkBulkFailureKind
import app.linkpoint.core.inventory.LinkBulkOperationError
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.CurrentOutfitItemAction
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.EditableInventoryItemIssue
import app.linkpoint.core.model.EditableInventoryItemKind
import app.linkpoint.core.model.InventoryCreationKind
import app.linkpoint.core.model.InventoryMutationOp
import app.linkpoint.core.model.LibraryItemAction
import app.linkpoint.core.model.OutfitFolderAction
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WorldObjectAction
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.RecoveryErrorCode
import app.linkpoint.viewer.TestLinkpointApp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class LocalizedCoreMessagesTest {

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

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
            add(SessionNoticeReason.RlvaTeleportLocationRestricted)
            add(SessionNoticeReason.RlvaTeleportHomeRestricted)
            add(SessionNoticeReason.RlvaTeleportLandmarkRestricted)
            add(SessionNoticeReason.RlvaTeleportSeatedRestricted)
            add(SessionNoticeReason.RlvaTeleportLureRestricted)
            add(SessionNoticeReason.RlvaFlyingRestricted)
            add(SessionNoticeReason.RlvaSittingRestricted)
            add(SessionNoticeReason.RlvaGroundSittingRestricted)
            add(SessionNoticeReason.RlvaStandingUpRestricted)
            add(SessionNoticeReason.RlvaAlwaysRunRestricted)
            add(SessionNoticeReason.RlvaOutfitRestricted)
            add(SessionNoticeReason.RlvaShapeRestricted)
            add(SessionNoticeReason.RlvaTouchDistanceExceeded(1.5f))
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
}
