package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AgentExperienceAction
import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.DeRezActionKind
import app.linkpoint.core.model.DetachBatchKind
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.InventoryOfferAutoDeclineReason
import app.linkpoint.core.model.LibraryCopyActionKind
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.ScriptPermissionActionKind
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class SystemChatLocalizationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val sampleId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val leakedPlaceholderRegex = Regex("%(\\d+\\$)?[sd]")

    private fun localizedContext(base: Context, languageTag: String): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(languageTag))
        return base.createConfigurationContext(config)
    }

    private fun labelsFor(context: Context, locale: Locale): ChatAnnouncementLabels = ChatAnnouncementLabels(
        unknownSender = context.getString(UiComponentsR.string.social_chat_announce_unknown_sender),
        whispersBody = context.getString(UiComponentsR.string.social_chat_announce_whispers_body),
        shoutsBody = context.getString(UiComponentsR.string.social_chat_announce_shouts_body),
        incomingMessageFrom = context.getString(UiComponentsR.string.social_chat_announce_incoming_message_from),
        systemNotice = context.getString(UiComponentsR.string.social_chat_announce_system_notice),
        incomingFrom = context.getString(UiComponentsR.string.social_chat_announce_incoming_from),
        youSender = context.getString(UiComponentsR.string.social_chat_announce_you_sender),
        incomingSender = context.getString(UiComponentsR.string.social_chat_announce_incoming_sender),
        systemSender = context.getString(UiComponentsR.string.social_chat_announce_system_sender),
        senderHeader = context.getString(UiComponentsR.string.social_chat_announce_sender_header),
        rowAnnouncement = context.getString(UiComponentsR.string.social_chat_announce_row_announcement),
        resolveSystemReason = { reason -> reason.formatLocalized(context, locale) },
    )

    private fun sampleForEverySealedSubclass(): List<SystemChatReason> = listOf(
        SystemChatReason.RawServerNotice("Simulator notice verbatim"),
        SystemChatReason.AvatarHealthStoppedAnimations(3),
        SystemChatReason.AvatarHealthStoppedAnimationsAndRevokedObjects(2, 1),
        SystemChatReason.AnimationExplorerStoppedSingle(sampleId),
        SystemChatReason.AnimationExplorerStoppedWithRevoke(sampleId, revokedSource = true),
        SystemChatReason.AvatarHealthRequestedAttachmentResync(4),
        SystemChatReason.AvatarHealthFullResetComplete,
        SystemChatReason.AvatarHealthCharacterTestNoStarter(CharacterTestGender.FEMALE),
        SystemChatReason.AvatarHealthCharacterTestBackupFailed(CharacterTestGender.MALE, "Timeout"),
        SystemChatReason.AvatarHealthCharacterTestApplied(CharacterTestGender.FEMALE, "Starter Girl", "Backup 1"),
        SystemChatReason.AvatarHealthCharacterTestBlockedByRlva(CharacterTestGender.MALE, "@detach=n"),
        SystemChatReason.AvatarHealthCharacterTestFailed(CharacterTestGender.FEMALE, "Missing folder"),
        SystemChatReason.PresenceTransition(PresenceStatus.AWAY, PresenceTransitionReason.AUTO_AWAY_INACTIVITY),
        SystemChatReason.PostedSnapshotToProfileFeed,
        SystemChatReason.SentSnapshotPostcard,
        SystemChatReason.UploadedAsset("Texture", "Skyline"),
        SystemChatReason.AlreadyLoadingLinkedItem("Jacket"),
        SystemChatReason.LoadingLinkedItem("Jacket"),
        SystemChatReason.AlreadyCopyingLibraryItem("Starter Shirt"),
        SystemChatReason.CopyingLibraryItem("Starter Shirt", LibraryCopyActionKind.WEAR),
        SystemChatReason.AttachingItem("HUD Compass", add = true),
        SystemChatReason.DetachedAttachment,
        SystemChatReason.DetachedBatch(3, DetachBatchKind.HUDS, skippedRlvaCount = 1, skippedUnknownCount = 1),
        SystemChatReason.AttachingWorldObject(42L),
        SystemChatReason.DroppingSceneObject(42L),
        SystemChatReason.DropRequestedForWornObject(42L),
        SystemChatReason.DetachingSceneObject(42L),
        SystemChatReason.DetachedWornObject(42L),
        SystemChatReason.WearingItemInSlot("Denim Jacket", WearableType.JACKET),
        SystemChatReason.TookOffWearable("Denim Jacket"),
        SystemChatReason.TookOffWearableSlotLayers(2, WearableType.TATTOO),
        SystemChatReason.TookOffWearableSlot(WearableType.SHIRT),
        SystemChatReason.UpdatedWearableLayerOrder(WearableType.TATTOO),
        SystemChatReason.RemovedClothingItems(4, skippedRlvaCount = 1),
        SystemChatReason.WearingFolderItems(5, "Summer"),
        SystemChatReason.CofSyncFailedForFolder("Summer"),
        SystemChatReason.CopiedLibraryOutfitAndApplied("Starter Outfit", 6, replace = true),
        SystemChatReason.AppliedOutfit("Summer", 5),
        SystemChatReason.AppliedOutfitShort("Summer"),
        SystemChatReason.RequestedAppearanceRebake,
        SystemChatReason.FailedToSaveOutfit("Summer", "Network error"),
        SystemChatReason.PartiallySavedOutfit("Summer", savedCount = 4, failedCount = 1),
        SystemChatReason.SavedOutfit("Summer", savedCount = 5, skippedBrokenLinkCount = 1, skippedLibraryItemCount = 1),
        SystemChatReason.UpdatedOutfit("Summer", linkedCount = 5, skippedBrokenLinkCount = 1),
        SystemChatReason.RemovedItemsFromOutfitFolder(2, "Summer", skippedRlvaCount = 1),
        SystemChatReason.RenamedFolder,
        SystemChatReason.DeletedFolder,
        SystemChatReason.RezzedItemInWorld("Campfire", atTargetPosition = true),
        SystemChatReason.RestoredItemToLastPosition("Campfire"),
        SystemChatReason.FollowingResident("Alice Resident"),
        SystemChatReason.AutoPilotWalkingTo("Central Plaza"),
        SystemChatReason.TargetNoLongerNearby("Alice Resident", isResident = true),
        SystemChatReason.AutoPilotArrivedAt("Central Plaza"),
        SystemChatReason.AutoPilotUnableToReach("Cliff Top"),
        SystemChatReason.UpdatedResidentProfile,
        SystemChatReason.SavedPick("Home Beach"),
        SystemChatReason.DeletedPick,
        SystemChatReason.PublishedClassified("Beach Shop"),
        SystemChatReason.DeletedClassified,
        SystemChatReason.SavedPrivateResidentNotes,
        SystemChatReason.RezzedPrimPreset(PrimPreset.BOX),
        SystemChatReason.RezzedSkyPlatform("20"),
        SystemChatReason.RezzedFoliage("Pine Tree"),
        SystemChatReason.DuplicatedObjects(3),
        SystemChatReason.CopiedObjectsOntoSurface(2),
        SystemChatReason.LinkedObjects(4, rootLocalId = 99L),
        SystemChatReason.DelinkedObjects(4),
        SystemChatReason.UpdatedObjectSaleInfo,
        SystemChatReason.CreatedScriptInObject("Greeter", 99L),
        SystemChatReason.DroppedItemIntoObject("Notecard", 99L, copied = true),
        SystemChatReason.RequestedObjectItemPermissionUpdate("Notecard", 99L),
        SystemChatReason.ResetScript,
        SystemChatReason.UpdatedBulkContentPermissions(5, 2),
        SystemChatReason.UpdatedObjectMetadata,
        SystemChatReason.ObjectPurchaseRequestSent("Magic Lamp", 150),
        SystemChatReason.AutoDeclinedInventoryOffer("Alice Resident", InventoryOfferAutoDeclineReason.BUSY),
        SystemChatReason.InventoryOfferedByResident("Alice Resident", "Rose"),
        SystemChatReason.GroupInviteReceived("Alice Resident", "Builders"),
        SystemChatReason.AutoAcceptedTeleportOffer("Alice Resident", rlvaForced = true),
        SystemChatReason.AutoDeclinedTeleportOfferWhileBusy("Alice Resident"),
        SystemChatReason.TeleportOfferReceived("Alice Resident", "Come see!"),
        SystemChatReason.AutoAcceptedTeleportRequestRlva("Alice Resident"),
        SystemChatReason.TeleportRequestReceived("Alice Resident", "TP me please"),
        SystemChatReason.FriendshipOfferAccepted("Alice Resident"),
        SystemChatReason.FriendshipOfferDeclined("Alice Resident"),
        SystemChatReason.FriendshipOfferReceived("Alice Resident", "Hi!"),
        SystemChatReason.ConferenceInviteReceived("Alice Resident", "Event Chat"),
        SystemChatReason.ConferenceClosed("Event Chat", "Ended"),
        SystemChatReason.FriendRequestSent,
        SystemChatReason.CallingCardOffered,
        SystemChatReason.CallingCardOfferAccepted("Alice Resident"),
        SystemChatReason.CallingCardOfferDeclined("Alice Resident"),
        SystemChatReason.TeleportOfferSent,
        SystemChatReason.TeleportRequestSent,
        SystemChatReason.RemovedFriend("Alice Resident"),
        SystemChatReason.JoinedGroup("Builders"),
        SystemChatReason.LeftGroup,
        SystemChatReason.FriendshipEnded("Alice Resident"),
        SystemChatReason.DeRezRejected(DeRezActionKind.MOVE_TO_TRASH),
        SystemChatReason.HomeLocationSet("Ahern", 128, 128, 25),
        SystemChatReason.CreatedLandmark("Ahern Plaza", pinnedToFavorites = true),
        SystemChatReason.TeleportingTo("Ahern", 128, 128, 25),
        SystemChatReason.UpdatedRegionCombatSettings,
        SystemChatReason.AppliedEepEnvironment(toParcel = true),
        SystemChatReason.ResetEepEnvironment(fromParcel = true),
        SystemChatReason.RequestedSimWideObjectReturn(sampleId),
        SystemChatReason.UpdatedEstateSettings,
        SystemChatReason.RequestedEstateObjectReturnById(sampleId),
        SystemChatReason.RequestedEstateObjectReturnByLocalId(99L),
        SystemChatReason.SentEstateCommand("restart"),
        SystemChatReason.SentParcelFreezeAction(sampleId, unfreeze = false),
        SystemChatReason.SentParcelEjectAction(sampleId, banFromParcel = true),
        SystemChatReason.SentParcelPurchaseRequest("Sunset Beach", 2500),
        SystemChatReason.BoughtParcelAccessPass("VIP Club", 100),
        SystemChatReason.SentParcelReclaimRequest,
        SystemChatReason.SentParcelReleaseRequest("Sunset Beach"),
        SystemChatReason.DeededParcelToGroup,
        SystemChatReason.SentParcelBoundaryRequest(true, 0, 64, 0, 64, 4096),
        SystemChatReason.UpdatedParcelSale("Sunset Beach", 2500),
        SystemChatReason.CanceledParcelSale("Sunset Beach"),
        SystemChatReason.RequestedParcelObjectReturn,
        SystemChatReason.TerraformedLand(TerraformAction.RAISE),
        SystemChatReason.RequestedTerrainUndo,
        SystemChatReason.UpdatedRegionPbrTerrainMaterials,
        SystemChatReason.ScriptPermissionDecisionNotice(
            action = ScriptPermissionActionKind.GRANTED,
            permissions = "Animate Avatar",
            objectName = "Dance Ball",
            ownerName = "Alice Resident",
            requiresCaution = false,
        ),
        SystemChatReason.ExperiencePermissionDecisionNotice(
            decision = ExperiencePermissionDecision.ALLOW,
            experienceTitle = "Quest World",
            objectName = "Portal",
            ownerName = "Alice Resident",
        ),
        SystemChatReason.AgentExperienceActionNotice(
            action = AgentExperienceAction.ALLOW,
            experienceTitle = "Quest World",
            ownerName = "Alice Resident",
        ),
        SystemChatReason.ReleasedAllScriptControls,
        SystemChatReason.ActivatedGesture("Wave"),
        SystemChatReason.CouldNotLoadGesture("Wave"),
        SystemChatReason.GesturePreview("waves hello"),
        SystemChatReason.ActiveGroupChanged("Builders"),
        SystemChatReason.SentGroupNotice("Meeting tonight"),
        SystemChatReason.InvitedResidentToGroup("Alice Resident"),
        SystemChatReason.EjectedResidentFromGroup("Alice Resident"),
        SystemChatReason.EjectedMembersFromGroup(3),
        SystemChatReason.UpdatedGroupBanList(2),
        SystemChatReason.RemovedFromGroupBanList(2),
        SystemChatReason.CreatedGroupRole("Moderator"),
        SystemChatReason.UpdatedGroupRole("Moderator"),
        SystemChatReason.DeletedGroupRole,
        SystemChatReason.UpdatedGroupInfo,
        SystemChatReason.CreatedGroup("Builders"),
        SystemChatReason.UpdatedGroupLandContribution(512),
        SystemChatReason.EmptiedFolder,
        SystemChatReason.RezzingItem("Campfire"),
        SystemChatReason.RestoringItemToLastPosition("Campfire"),
        SystemChatReason.OfferedItemToResident("Rose", "Alice Resident"),
        SystemChatReason.OfferedFolderToResident("Gift Box", "Alice Resident"),
        SystemChatReason.MutedTarget("Alice Resident"),
        SystemChatReason.UnmutedTarget("Alice Resident"),
        SystemChatReason.RegionRestartCancelledNotice(regionName = "Ahern"),
        SystemChatReason.RegionRestartingNotice(regionName = "Ahern", countdownText = "2m", subtitle = "Maintenance"),
        SystemChatReason.AlertNotice(senderIsObject = true, subtitle = "Vendor", serverMessage = "Thank you!"),
        SystemChatReason.WebLinkNotice(senderName = "Kiosk", host = "secondlife.com", url = "https://secondlife.com"),
        SystemChatReason.PaymentFailed(),
        SystemChatReason.PaidLinden(500, "Alice Resident", note = "Commission", isResident = true),
        SystemChatReason.SavedBodyShape(shapeName = "Athletic", isNewShape = true),
        SystemChatReason.SavedAndEquippedNewShape("Athletic"),
        SystemChatReason.SavedWearable(WearableType.SHIRT, "Blue Tee"),
        SystemChatReason.SavedCopyAndEquipped("Blue Tee Copy"),
    )

    @Test
    fun everySystemChatReasonSubclassLocalizesAcrossLocalesWithoutLeakedPlaceholders() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val samples = sampleForEverySealedSubclass()

        // Reflection check ensures any newly added sealed subclass is covered here.
        val sampleClasses = samples.map { it::class }.toSet()
        val sealedSubclasses =
            SystemChatReason::class.java.declaredClasses
                .filter {
                    SystemChatReason::class.java.isAssignableFrom(it) &&
                        !it.isInterface &&
                        !java.lang.reflect.Modifier.isAbstract(it.modifiers)
                }
                .map { it.kotlin }
                .toSet()
        assertEquals(
            "Every SystemChatReason sealed subclass must be covered by sampleForEverySealedSubclass()",
            sealedSubclasses,
            sampleClasses,
        )

        val enCtx = localizedContext(base, "en")
        val enLocale = Locale.ENGLISH
        val targetTags = listOf("de", "ar", "ru", "ja")

        for (tag in targetTags) {
            val ctx = localizedContext(base, tag)
            val locale = Locale.forLanguageTag(tag)
            for (reason in samples) {
                val enText = reason.formatLocalized(enCtx, enLocale)
                val localizedText = reason.formatLocalized(ctx, locale)
                assertTrue(
                    "Blank EN text for ${reason::class.simpleName}",
                    enText.isNotBlank(),
                )
                assertTrue(
                    "Blank $tag text for ${reason::class.simpleName}",
                    localizedText.isNotBlank(),
                )
                assertFalse(
                    "Leaked format placeholder in EN for ${reason::class.simpleName}: $enText",
                    leakedPlaceholderRegex.containsMatchIn(enText),
                )
                assertFalse(
                    "Leaked format placeholder in $tag for ${reason::class.simpleName}: $localizedText",
                    leakedPlaceholderRegex.containsMatchIn(localizedText),
                )
                if (reason is SystemChatReason.RawServerNotice) {
                    assertEquals(reason.text, localizedText)
                } else {
                    assertNotEquals(
                        "Expected $tag translation to differ from EN for ${reason::class.simpleName}: $localizedText",
                        enText,
                        localizedText,
                    )
                }
            }
        }
    }

    @Test
    fun pluralsAndRtlLindenFormattingWorkAcrossCldrLocales() {
        val base = ApplicationProvider.getApplicationContext<Context>()

        val ruCtx = localizedContext(base, "ru")
        val ru1 = SystemChatReason.DetachedBatch(1, DetachBatchKind.ALL_ATTACHMENTS).formatLocalized(ruCtx, Locale.forLanguageTag("ru"))
        val ru2 = SystemChatReason.DetachedBatch(2, DetachBatchKind.ALL_ATTACHMENTS).formatLocalized(ruCtx, Locale.forLanguageTag("ru"))
        val ru5 = SystemChatReason.DetachedBatch(5, DetachBatchKind.ALL_ATTACHMENTS).formatLocalized(ruCtx, Locale.forLanguageTag("ru"))
        assertTrue(ru1.contains("1"))
        assertTrue(ru2.contains("2"))
        assertTrue(ru5.contains("5"))
        assertNotEquals(ru1, ru2)
        assertNotEquals(ru2, ru5)

        val arCtx = localizedContext(base, "ar")
        val arLocale = Locale.forLanguageTag("ar")
        val paidAr = SystemChatReason.PaidLinden(1500, "Alice Resident", isResident = true).formatLocalized(arCtx, arLocale)
        assertTrue("Expected BiDi isolation around L$ in Arabic: $paidAr", paidAr.contains("\u2066L$"))
        assertTrue("Expected BiDi PDI closing mark in Arabic: $paidAr", paidAr.contains("\u2069"))
    }

    @Test
    fun liveLocaleSwitchReRendersSameChatEntryAcrossAllChatAndTalkBackSurfaces() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val reason = SystemChatReason.FriendRequestSent
        val entry = ChatEntry(
            id = 1L,
            fromId = null,
            fromName = "System",
            text = reason.toDiagnosticEnglish(),
            timestampMs = 1_000L,
            kind = ChatKind.SYSTEM,
            systemReason = reason,
        )

        val enCtx = localizedContext(base, "en")
        val deCtx = localizedContext(base, "de")
        val jaCtx = localizedContext(base, "ja")

        val enLabels = labelsFor(enCtx, Locale.ENGLISH)
        val deLabels = labelsFor(deCtx, Locale.GERMAN)
        val jaLabels = labelsFor(jaCtx, Locale.JAPANESE)

        // 1. ChatTranscript
        val enTranscript = entry.toTranscriptMessage(labels = enLabels)
        val deTranscript = entry.toTranscriptMessage(labels = deLabels)
        val jaTranscript = entry.toTranscriptMessage(labels = jaLabels)
        assertEquals("Friend request sent", enTranscript.bodyText)
        assertNotEquals(enTranscript.bodyText, deTranscript.bodyText)
        assertNotEquals(enTranscript.bodyText, jaTranscript.bodyText)
        assertNotEquals(deTranscript.bodyText, jaTranscript.bodyText)
        assertNotEquals(enTranscript.actionSenderName, deTranscript.actionSenderName)
        assertNotEquals(enTranscript.actionSenderName, jaTranscript.actionSenderName)

        // 2. WorldChatMiniFeed
        val (enMiniSender, enMiniBody) = formatWorldChatMiniFeedLine(entry, labels = enLabels)
        val (jaMiniSender, jaMiniBody) = formatWorldChatMiniFeedLine(entry, labels = jaLabels)
        assertNotEquals(enMiniSender, jaMiniSender)
        assertNotEquals(enMiniBody, jaMiniBody)

        // 3. NearbyChatOverlayStrip
        val (enToastSender, enToastBody) = formatNearbyChatToastPreview(
            entry = entry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "",
            redactedBody = "",
            labels = enLabels,
        )
        val (deToastSender, deToastBody) = formatNearbyChatToastPreview(
            entry = entry,
            translatedBody = null,
            privacyShieldActive = false,
            redactedSender = "",
            redactedBody = "",
            labels = deLabels,
        )
        assertNotEquals(enToastSender, deToastSender)
        assertNotEquals(enToastBody, deToastBody)

        // 4. TalkBack coalesced announcement
        val enTalkBack = AccessibleControlsDefaults.formatCoalescedChatAnnouncement(listOf(entry), labels = enLabels)
        val deTalkBack = AccessibleControlsDefaults.formatCoalescedChatAnnouncement(listOf(entry), labels = deLabels)
        assertNotEquals(enTalkBack, deTalkBack)
        assertTrue(deTalkBack.contains(deTranscript.bodyText))
    }

    @Test
    fun rlvaAndPrivacyShieldRedactionWorksInNonEnglishLocales() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val deCtx = localizedContext(base, "de")
        val deLabels = labelsFor(deCtx, Locale.GERMAN)

        val reason = SystemChatReason.FollowingResident("Secret Resident")
        val entry = ChatEntry(
            id = 2L,
            fromId = null,
            fromName = "System",
            text = reason.toDiagnosticEnglish(),
            timestampMs = 2_000L,
            kind = ChatKind.SYSTEM,
            systemReason = reason,
        )

        val transcript = entry.toTranscriptMessage(
            hideNames = true,
            localizedFallback = "Bewohner",
            labels = deLabels,
        )
        assertFalse("Resident name must be redacted in German transcript: ${transcript.bodyText}", transcript.bodyText.contains("Secret Resident"))
        assertTrue("Expected localized fallback in German transcript: ${transcript.bodyText}", transcript.bodyText.contains("Bewohner"))
        assertTrue(transcript.namesHidden)

        val (_, miniBody) = formatWorldChatMiniFeedLine(
            entry = entry,
            labels = deLabels,
            hideNames = true,
            anonymousResidentLabel = "Bewohner",
        )
        assertFalse("Resident name must be redacted in German mini-feed: $miniBody", miniBody.contains("Secret Resident"))
        assertTrue(miniBody.contains("Bewohner"))
    }

    @Test
    fun outfitActionResultSuccessFormatsLocalizedDetail() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val jaCtx = localizedContext(base, "ja")
        val enCtx = localizedContext(base, "en")

        val reason = SystemChatReason.RemovedClothingItems(3, skippedRlvaCount = 1)
        val result = OutfitActionResult.Success(
            itemCount = 3,
            detail = reason.toDiagnosticEnglish(),
            systemReason = reason,
        )

        val enDetail = result.formatLocalizedDetail(enCtx, "Fallback", Locale.ENGLISH)
        val jaDetail = result.formatLocalizedDetail(jaCtx, "Fallback", Locale.JAPANESE)
        assertNotEquals(enDetail, jaDetail)
        assertTrue(jaDetail.contains("3"))
        assertTrue(jaDetail.contains("1"))
    }
}
