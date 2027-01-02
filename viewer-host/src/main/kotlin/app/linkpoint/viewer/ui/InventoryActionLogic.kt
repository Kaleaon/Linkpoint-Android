package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.env.EnvironmentSettingsKind
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCopyBatchResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryLinkBatchResult
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitLinkDiff
import app.linkpoint.core.model.PreparedInventoryQuery
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.Locale
import java.util.UUID

/**
 * Pure, testable UI rules for `InventoryScreen` search, tabs, recent/type/permission filter chips,
 * primary item taps, sharing/giving guards, and long-press organization actions.
 */
object InventoryActionLogic {
    const val ASSET_TEXTURE = 0

    const val ASSET_SOUND = 1

    const val ASSET_CALLING_CARD = 2

    const val ASSET_LANDMARK = 3

    const val ASSET_CLOTHING = 5

    const val ASSET_OBJECT = 6

    const val ASSET_NOTECARD = 7

    const val ASSET_SCRIPT = 10

    const val ASSET_BODY_PART = 13

    const val ASSET_ANIMATION = 20

    const val ASSET_GESTURE = 21

    const val ASSET_LINK = 24

    const val ASSET_LINK_FOLDER = 25

    const val ASSET_MESH = 49

    const val ASSET_SETTINGS = 56

    const val ASSET_MATERIAL = 57

    const val ATTACHMENT_ADD_FLAG = 0x80

    val ASSET_TYPE_FILTER_CHIPS: List<AssetTypeFilterChip> = listOf(
        AssetTypeFilterChip("Calling card", ASSET_CALLING_CARD, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CALLING_CARD)),
        AssetTypeFilterChip("Clothing", ASSET_CLOTHING, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CLOTHING)),
        AssetTypeFilterChip("Object", ASSET_OBJECT, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_OBJECT)),
        AssetTypeFilterChip("Landmark", ASSET_LANDMARK, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_LANDMARK)),
        AssetTypeFilterChip("Notecard", ASSET_NOTECARD, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_NOTECARD)),
        AssetTypeFilterChip("Texture", ASSET_TEXTURE, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_TEXTURE)),
        AssetTypeFilterChip("Animation", ASSET_ANIMATION, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_ANIMATION)),
        AssetTypeFilterChip("Gesture", ASSET_GESTURE, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_GESTURE)),
        AssetTypeFilterChip("Script", ASSET_SCRIPT, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SCRIPT)),
        AssetTypeFilterChip("Sound", ASSET_SOUND, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SOUND)),
        AssetTypeFilterChip("Settings", ASSET_SETTINGS, ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SETTINGS)),
    )

    /**
     * Localized human-readable asset type label resolved through `notecard_asset_type_*` and
     * `inventory_asset_type_*` string resources.
     */
    fun assetTypeLabel(
        type: Int,
        context: Context? = null,
    ): String {
        if (context == null) {
            return when (type) {
                ASSET_TEXTURE -> "Texture"
                ASSET_SOUND -> "Sound"
                ASSET_CALLING_CARD -> "Calling card"
                ASSET_LANDMARK -> "Landmark"
                ASSET_CLOTHING -> "Clothing"
                ASSET_OBJECT -> "Object"
                ASSET_NOTECARD -> "Notecard"
                8 -> "Folder"
                ASSET_SCRIPT, 11 -> "Script"
                ASSET_BODY_PART -> "Body part"
                ASSET_ANIMATION -> "Animation"
                ASSET_GESTURE -> "Gesture"
                ASSET_LINK -> "Link"
                ASSET_LINK_FOLDER -> "Folder link"
                ASSET_MESH -> "Mesh"
                ASSET_SETTINGS -> "Settings"
                ASSET_MATERIAL -> "Material"
                else -> "Item ($type)"
            }
        }
        return when (type) {
            ASSET_TEXTURE -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_TEXTURE))
            ASSET_SOUND -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SOUND))
            ASSET_CALLING_CARD -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CALLING_CARD))
            ASSET_LANDMARK -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_LANDMARK))
            ASSET_CLOTHING -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_CLOTHING))
            ASSET_OBJECT -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_OBJECT))
            ASSET_NOTECARD -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_NOTECARD))
            8 -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_FOLDER))
            ASSET_SCRIPT, 11 -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SCRIPT))
            ASSET_BODY_PART -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_BODY_PART))
            ASSET_ANIMATION -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_ANIMATION))
            ASSET_GESTURE -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_GESTURE))
            ASSET_LINK -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_LINK))
            ASSET_LINK_FOLDER -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_FOLDER_LINK))
            ASSET_MESH -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_MESH))
            ASSET_SETTINGS -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_SETTINGS))
            ASSET_MATERIAL -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTECARD_ASSET_TYPE_MATERIAL))
            else -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_ITEM_WITH_CODE), type)
        }
    }

    /** Localized human-readable asset type label that unwraps `AT_LINK` items when possible. */
    fun assetTypeLabel(
        state: InventoryState,
        item: InventoryItem,
        context: Context,
    ): String {
        val resolved = state.resolveItem(item)
        return if (item.assetType == ASSET_LINK) {
            val eff = state.effectiveAssetType(item)
            if (eff == ASSET_LINK) {
                assetTypeLabel(eff, context)
            } else {
                context.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_ASSET_TYPE_LINK_SUFFIX),
                    assetTypeLabel(eff, context),
                )
            }
        } else {
            assetTypeLabel(resolved.assetType, context)
        }
    }

    /**
     * Non-localized English asset type label for pure-JVM search matching and unit tests.
     * UI surfaces must call [assetTypeLabel] with a non-null [Context] instead.
     */
    fun assetTypeLabelEnglish(type: Int): String = when (type) {
        ASSET_TEXTURE -> "Texture"
        ASSET_SOUND -> "Sound"
        ASSET_CALLING_CARD -> "Calling card"
        ASSET_LANDMARK -> "Landmark"
        ASSET_CLOTHING -> "Clothing"
        ASSET_OBJECT -> "Object"
        ASSET_NOTECARD -> "Notecard"
        ASSET_SCRIPT -> "Script"
        ASSET_BODY_PART -> "Body part"
        ASSET_ANIMATION -> "Animation"
        ASSET_GESTURE -> "Gesture"
        ASSET_LINK -> "Link"
        ASSET_LINK_FOLDER -> "Folder link"
        ASSET_MESH -> "Mesh"
        ASSET_SETTINGS -> "Settings"
        ASSET_MATERIAL -> "Material"
        else -> "Item ($type)"
    }

    /**
     * Non-localized English asset type label unwrapping `AT_LINK` items for pure-JVM tests.
     * UI surfaces must call [assetTypeLabel] with a non-null [Context] instead.
     */
    fun assetTypeLabelEnglish(
        state: InventoryState,
        item: InventoryItem,
    ): String {
        val resolved = state.resolveItem(item)
        return if (item.assetType == ASSET_LINK) {
            val eff = state.effectiveAssetType(item)
            if (eff == ASSET_LINK) {
                assetTypeLabelEnglish(eff)
            } else {
                "${assetTypeLabelEnglish(eff)} link"
            }
        } else {
            assetTypeLabelEnglish(resolved.assetType)
        }
    }

    /**
     * Returns the resident [UUID] represented by a Calling Card [item], or `null` when the item is
     * not a Calling Card, is in Trash, or has no valid `creatorId`.
     */
    fun callingCardRecipientId(
        state: InventoryState,
        item: InventoryItem,
    ): UUID? {
        if (state.isItemInTrash(item)) return null
        val resolved = state.resolveItem(item)
        if (resolved.assetType != ASSET_CALLING_CARD) return null
        val creatorId = resolved.creatorId
        if (creatorId.mostSignificantBits == 0L && creatorId.leastSignificantBits == 0L) return null
        return creatorId
    }

    /**
     * Returns distinct non-self resident [UUID]s from Calling Card items inside [folderId]
     * (excluding folders inside Trash) suitable for starting an ad-hoc conference chat.
     */
    fun callingCardConferenceParticipantIds(
        state: InventoryState,
        folderId: UUID,
        selfId: UUID? = null,
    ): List<UUID> {
        val folder = state.folders[folderId]
        val trashId = state.trashFolderId()
        if (folder?.typeDefault == FOLDER_TYPE_TRASH || (trashId != null && folderId == trashId) || state.isFolderInTrash(folderId)) {
            return emptyList()
        }
        val items = state.items[folderId].orEmpty()
        return items.asSequence()
            .mapNotNull { callingCardRecipientId(state, it) }
            .filter { selfId == null || it != selfId }
            .distinct()
            .toList()
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) is a clothing or body-part wearable. */
    fun isWearable(state: InventoryState, item: InventoryItem): Boolean {
        val eff = state.effectiveAssetType(item)
        return eff == ASSET_CLOTHING || eff == ASSET_BODY_PART
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) is an attachable object or mesh. */
    fun isAttachableObject(state: InventoryState, item: InventoryItem): Boolean = state.isAttachableItem(item)

    /**
     * Filter Current Outfit Folder entries to worn attachable objects and meshes (`6` / `49`),
     * excluding wearables, gestures (`21`), folder links (`25`), and unresolved non-attachable links.
     */
    fun filterCofWornAttachments(
        state: InventoryState,
        cofItems: List<InventoryItem>,
        wornWearableItemIds: Set<UUID>,
        isSessionWearable: (InventoryItem) -> Boolean = { false },
    ): List<InventoryItem> = cofItems.filter { item ->
        val targetId = state.linkTargetId(item)
        state.isAttachableItem(item) &&
            item.id !in wornWearableItemIds &&
            targetId !in wornWearableItemIds &&
            (item.assetId == null || item.assetId !in wornWearableItemIds) &&
            !isWearable(state, item) &&
            !isSessionWearable(item)
    }

    /** Returns true when [item] (or its resolved `AT_LINK` target) can be worn or attached. */
    fun isWearableOrAttachable(state: InventoryState, item: InventoryItem): Boolean = isWearable(state, item) || isAttachableObject(state, item)

    /** Resolves an active [WornWearable] matching [item] or its `AT_LINK` target UUID. */
    fun findWornWearable(
        state: InventoryState,
        item: InventoryItem,
        wornWearables: Map<WearableType, List<WornWearable>>,
    ): WornWearable? {
        val targetId = state.linkTargetId(item)
        return wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == targetId || it.itemId == item.id }
    }

    /** Returns true when either a session-level outfit mutation or a folder outfit swap is in progress. */
    fun isOutfitMutationBusy(
        isSessionOutfitMutationBusy: Boolean,
        activeOutfitOperationFolderId: UUID?,
    ): Boolean = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null

    /**
     * Shared UI guard for outfit and attachment mutation controls.
     * Returns true only when the session is connected, no outfit mutation is in flight,
     * and the target is not a mandatory body part.
     */
    fun canMutateOutfit(
        isConnected: Boolean,
        isOutfitMutationBusy: Boolean,
        isMandatory: Boolean = false,
    ): Boolean = isConnected && !isOutfitMutationBusy && !isMandatory

    /** Shared UI guard for taking off a worn wearable, blocking mandatory body parts even when connected and idle. */
    fun canTakeOffWearable(
        isConnected: Boolean,
        isOutfitMutationBusy: Boolean,
        isMandatory: Boolean,
    ): Boolean = canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        isMandatory = isMandatory,
    )

    /** Standard alpha for enabled (`1f`) vs. disabled (`0.45f`, matching `ThemedControlStateTokens.DISABLED_ALPHA`) outfit action rows. */
    fun outfitActionAlpha(enabled: Boolean): Float = if (enabled) 1f else DISABLED_ACTION_ALPHA

    private const val DISABLED_ACTION_ALPHA: Float = 0.45f

    /** Encodes an SL attachment point ID with the `0x80` Add flag when [add] is true. */
    fun encodeAttachmentPoint(attachmentPt: Int, add: Boolean): Int {
        val basePoint = attachmentPt and 0x7F
        return if (add) basePoint or ATTACHMENT_ADD_FLAG else basePoint
    }

    /** Resolves a typed [OutfitActionResult] into a localized-resource or verbatim [OutfitActionFeedback]. */
    fun resolveOutfitActionResult(
        result: OutfitActionResult,
        successFeedback: (OutfitActionResult.Success) -> OutfitActionFeedback,
    ): OutfitActionFeedback = when (result) {
        is OutfitActionResult.Success -> successFeedback(result)

        OutfitActionResult.NotConnected -> OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_NOT_CONNECTED))

        is OutfitActionResult.BlockedByRlva -> result.reason?.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_BLOCKED_BY_RLVA))

        is OutfitActionResult.MandatoryBodyPart -> result.wearableType?.let { wt ->
            OutfitActionFeedback.Resource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_MANDATORY_BODY_PART),
                listOf(wt.label),
            )
        } ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_MANDATORY_BODY_PART_GENERIC))

        is OutfitActionResult.UnsupportedItem -> result.detail?.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_UNSUPPORTED_ITEM))

        is OutfitActionResult.NotWorn -> result.detail?.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_NOT_WORN))

        is OutfitActionResult.AttachmentLimitReached -> OutfitActionFeedback.Text(result.toUserMessage())

        is OutfitActionResult.Failed -> result.reason.takeIf { it.isNotBlank() }
            ?.let(OutfitActionFeedback::Text)
            ?: OutfitActionFeedback.Resource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED))
    }

    /**
     * Pure outcome-routing helper pairing [resolveOutfitActionResult] with `isError = !result.isSuccess`,
     * substituting [fallbackErrorFeedback] if a failure resolves to blank text.
     */
    fun routeOutfitActionResult(
        result: OutfitActionResult,
        fallbackErrorFeedback: OutfitActionFeedback? = null,
        successFeedback: (OutfitActionResult.Success) -> OutfitActionFeedback,
    ): OutfitActionOutcome {
        val isError = !result.isSuccess
        val resolved = resolveOutfitActionResult(result, successFeedback)
        val effectiveFeedback = if (
            isError &&
            fallbackErrorFeedback != null &&
            resolved is OutfitActionFeedback.Text &&
            resolved.message.isBlank()
        ) {
            fallbackErrorFeedback
        } else {
            resolved
        }
        return OutfitActionOutcome(
            feedback = effectiveFeedback,
            isError = isError,
        )
    }

    /**
     * Applies [fallbackErrorMessage] when [isError] is true and [rawMessage] is blank.
     */
    fun resolveOutfitActionMessage(
        rawMessage: String,
        isError: Boolean,
        fallbackErrorMessage: String? = null,
    ): String = if (isError && rawMessage.isBlank() && !fallbackErrorMessage.isNullOrBlank()) {
        fallbackErrorMessage
    } else {
        rawMessage
    }

    /** Formats a typed [OutfitActionResult] into a localized user-facing status message. */
    fun formatOutfitActionResult(
        context: Context,
        result: OutfitActionResult,
        successMessage: (OutfitActionResult.Success) -> String,
    ): String = resolveOutfitActionResult(result) { ok ->
        OutfitActionFeedback.Text(successMessage(ok))
    }.resolve(context)

    /**
     * Formats a typed [OutfitActionResult] into a [FormattedOutfitActionOutcome] with
     * `isError = !result.isSuccess`, falling back to [fallbackErrorMessage] when a failure
     * formats to a blank string.
     */
    fun formatOutfitActionOutcome(
        context: Context,
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ): FormattedOutfitActionOutcome {
        val outcome = routeOutfitActionResult(
            result = result,
            fallbackErrorFeedback = fallbackErrorMessage?.takeIf { it.isNotBlank() }?.let(OutfitActionFeedback::Text),
            successFeedback = { ok -> OutfitActionFeedback.Text(successMessage(ok)) },
        )
        val message = resolveOutfitActionMessage(
            rawMessage = outcome.feedback.resolve(context),
            isError = outcome.isError,
            fallbackErrorMessage = fallbackErrorMessage,
        )
        return FormattedOutfitActionOutcome(
            message = message,
            isError = outcome.isError,
        )
    }

    /** Dispatches [outcome] to [onError] when [FormattedOutfitActionOutcome.isError] is true, or [onNotice] otherwise. */
    fun dispatchOutfitActionOutcome(
        outcome: FormattedOutfitActionOutcome,
        onNotice: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (outcome.isError) {
            onError(outcome.message)
        } else {
            onNotice(outcome.message)
        }
    }

    /**
     * Resolves user-facing failure details for a [BulkInventoryResult] into deduplicated [OutfitActionFeedback] items.
     *
     * Maps typed [BulkInventoryResult.outfitFailures] through [resolveOutfitActionResult] so localized resources are
     * used when available, and falls back to non-blank [BulkInventoryResult.errors] when no outfit failures are present.
     */
    fun resolveBulkFailureDetails(result: BulkInventoryResult): List<OutfitActionFeedback> {
        val outfitFailures = result.outfitFailures.filterNot { it.isSuccess }
        if (outfitFailures.isNotEmpty()) {
            return outfitFailures
                .map { failure ->
                    resolveOutfitActionResult(failure) { ok ->
                        OutfitActionFeedback.Text(ok.toUserMessage())
                    }
                }
                .distinct()
        }
        return result.errors
            .filter { it.isNotBlank() }
            .distinct()
            .map(OutfitActionFeedback::Text)
    }

    /**
     * Formats user-facing failure details for a [BulkInventoryResult] using localized string resources when typed
     * [BulkInventoryResult.outfitFailures] are present, falling back to [BulkInventoryResult.errors] otherwise.
     */
    fun formatBulkFailureDetails(
        context: Context,
        result: BulkInventoryResult,
    ): List<String> {
        val outfitFailures = result.outfitFailures.filterNot { it.isSuccess }
        if (outfitFailures.isNotEmpty()) {
            return outfitFailures
                .map { failure ->
                    formatOutfitActionResult(context, failure) { ok -> ok.toUserMessage() }
                }
                .filter { it.isNotBlank() }
                .distinct()
        }
        return result.errors
            .filter { it.isNotBlank() }
            .distinct()
    }

    /** Formats a typed [SaveOutfitResult] into a clear user-facing status message. */
    fun formatSaveOutfitResult(result: SaveOutfitResult): UiText = ViewerHostBridge.formatSaveOutfitResult(result)

    /**
     * Format a non-negative elapsed duration in seconds using localized `relative_age_*`
     * string templates and [LocaleFormatters.formatRelativeAgeSeconds].
     */
    fun formatRelativeAgeSecondsLocalized(
        elapsedSeconds: Long,
        context: Context,
        includeMonths: Boolean = true,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String = LocaleFormatters.formatRelativeAgeSeconds(
        elapsedSeconds = elapsedSeconds,
        justNowLabel = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_JUST_NOW)),
        minutesTemplate = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_MINUTES_AGO)),
        hoursTemplate = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_HOURS_AGO)),
        daysTemplate = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_DAYS_AGO)),
        monthsTemplate = if (includeMonths) context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_MONTHS_AGO)) else null,
        locale = locale,
    )

    /**
     * Compact localized relative age label for a positive Unix-epoch [creationDateSec]
     * (e.g. `"2h ago"`), or `null` when unknown (`<= 0`).
     */
    fun formatRelativeAge(
        creationDateSec: Int,
        nowEpochSec: Long,
        context: Context,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String? {
        if (creationDateSec <= 0) return null
        val diff = (nowEpochSec - creationDateSec.toLong()).coerceAtLeast(0L)
        return formatRelativeAgeSecondsLocalized(
            elapsedSeconds = diff,
            context = context,
            includeMonths = true,
            locale = locale,
        )
    }

    /**
     * Gate notecard saving:
     * - Requires an active simulator connection ([isConnected]).
     * - Requires the UTF-8 body byte count ([byteCount]) to stay within [maxBytes] (Second Life's 65,536-byte limit).
     * - New notecards require a non-blank title.
     * - Existing notecards require actual edits (`body != initialBody` or `attachmentsChanged`).
     * - Disabled while a save is already in progress.
     */
    fun canSaveNotecard(
        isCreate: Boolean,
        title: String,
        body: String,
        initialBody: String,
        saving: Boolean,
        attachmentsChanged: Boolean = false,
        byteCount: Int = 0,
        maxBytes: Int = NotecardParser.MAX_NOTECARD_BODY_BYTES,
        isConnected: Boolean = true,
    ): Boolean = !saving &&
        isConnected &&
        byteCount <= maxBytes &&
        if (isCreate) title.isNotBlank() else (body != initialBody || attachmentsChanged)

    /** Formats a Second Life permission bitmask as `Copy · Modify · Transfer` / `No ...`. */
    fun permissionMaskSummary(mask: Long): String {
        val copy = if ((mask and InventoryItem.PERM_COPY) != 0L) "Copy" else "No Copy"
        val modify = if ((mask and InventoryItem.PERM_MODIFY) != 0L) "Modify" else "No Modify"
        val transfer = if ((mask and InventoryItem.PERM_TRANSFER) != 0L) "Transfer" else "No Transfer"
        return "$copy · $modify · $transfer"
    }

    /** Human-readable current-owner permission summary for an [InventoryItem]. */
    fun permissionSummary(item: InventoryItem): String = permissionMaskSummary(item.ownerMask)

    /** True when [item] can be offered to another resident via `Give to Resident`. */
    fun canGiveItem(item: InventoryItem): Boolean = !item.isLink && item.canTransfer

    /**
     * True when [item] (resolving `AT_LINK` targets when loaded) can be edited in place:
     * - link must resolve to a concrete non-link item
     * - neither [item] nor its resolved target may live in the read-only Library
     * - neither [item] nor its resolved target may live in Trash
     * - the resolved target must grant owner modify permission (`PERM_MODIFY`)
     */
    fun canEditInventoryItem(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean {
        val resolved = state.resolveItem(item)
        return !resolved.isLink &&
            !state.isLibraryItem(item) &&
            !state.isLibraryItem(resolved) &&
            !state.isItemInTrash(item) &&
            !state.isItemInTrash(resolved) &&
            resolved.canOwnerModify
    }

    /** True when an attachable [item] (or its link target) is tracked as currently attached or linked in Current Outfit. */
    fun isItemAttached(
        item: InventoryItem,
        state: InventoryState,
        wornAttachmentIds: Set<UUID>,
    ): Boolean {
        if (!isAttachableObject(state, item)) return false
        val targetId = state.linkTargetId(item)
        if (item.id in wornAttachmentIds || targetId in wornAttachmentIds) return true
        val cofId = state.currentOutfitFolderId() ?: return false
        return state.items[cofId].orEmpty().any { cofItem ->
            cofItem.id == item.id ||
                cofItem.id == targetId ||
                (cofItem.assetType == ASSET_LINK && (cofItem.assetId == item.id || cofItem.assetId == targetId))
        }
    }

    /**
     * Resolves the live attached [SimObject] worn by the local avatar ([selfId]) matching
     * [targetId] or, when distinct, [itemId]. Returns `null` when [selfId] is `null` or
     * the local avatar is not yet present in [scene] to prevent cross-avatar UUID collisions.
     */
    fun findSelfAttachedSceneObject(
        scene: SceneStore,
        selfId: UUID?,
        targetId: UUID,
        itemId: UUID,
    ): SimObject? {
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId } ?: return null
        return scene.findByAttachItemId(targetId, ownerLocalId = selfLocalId)
            ?: if (itemId != targetId) {
                scene.findByAttachItemId(itemId, ownerLocalId = selfLocalId)
            } else {
                null
            }
    }

    /**
     * Validates full parent ancestry for [path] starting from [InventoryState.rootId].
     * - Returns [path] unchanged when every segment exists and its `parentId` matches the prior segment.
     * - If an ancestor or leaf folder was moved, follows the deepest existing folder reachable from `rootId`.
     * - If folders were deleted or orphaned, truncates safely to the deepest valid ancestor (or empty list).
     */
    fun reconcileNavigationPath(
        state: InventoryState,
        path: List<UUID>,
        rootId: UUID? = state.rootId,
    ): List<UUID> = reconcileNavigationPathImpl(state = state, path = path, rootId = rootId)

    /**
     * Allocates a single-sort-pass locale-collated [Comparator] for [InventoryFolder] names
     * (`Collator.SECONDARY`, tie-broken deterministically by folder UUID).
     */
    fun folderNameComparator(
        locale: Locale = Locale.getDefault(),
    ): Comparator<InventoryFolder> = folderNameComparatorImpl(locale = locale)

    /**
     * Allocates a single-sort-pass [Comparator] for [InventoryFolder] entries supporting:
     * - [systemFoldersToTop]: places protected default system folders ([InventoryFolder.isProtectedDefault])
     *   before custom folders.
     * - [alwaysSortFoldersByName]: when `false` and [sortOrder] is [InventorySortOrder.NEWEST_FIRST],
     *   sorts folders within each partition by the newest loaded item `creationDate` in the folder
     *   subtree descending (defaulting empty/unloaded folders to `0`), tie-broken by locale-collated
     *   name ascending and folder UUID ascending.
     */
    fun folderComparator(
        state: InventoryState? = null,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
        locale: Locale = Locale.getDefault(),
    ): Comparator<InventoryFolder> = folderComparatorImpl(state = state, sortOrder = sortOrder, systemFoldersToTop = systemFoldersToTop, alwaysSortFoldersByName = alwaysSortFoldersByName, locale = locale)

    /**
     * Allocates a single-sort-pass locale-collated [Comparator] for [InventoryItem] names
     * (`Collator.SECONDARY`, tie-broken deterministically by item UUID).
     */
    fun itemNameComparator(
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Comparator<InventoryItem> = itemNameComparatorImpl(locale = locale, descending = descending)

    /** True when the UI is in direct-folder browse mode (ALL or LIBRARY tab, blank query, and no active filters). */
    fun isBrowseMode(
        query: String,
        filter: InventoryFilterState,
        selectedAssetTypes: Set<Int> = emptySet(),
    ): Boolean = isBrowseModeImpl(query = query, filter = filter, selectedAssetTypes = selectedAssetTypes)

    /**
     * Returns direct child folders of [folderId] sorted according to [sortOrder], [systemFoldersToTop],
     * [alwaysSortFoldersByName], and [locale] using [state]'s incremental parent-to-children index
     * (O(K log K) for K direct children instead of O(F)).
     */
    fun directChildren(
        state: InventoryState,
        folderId: UUID,
        locale: Locale = Locale.getDefault(),
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
        emptyFolderVisibility: EmptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
    ): List<InventoryFolder> = directChildrenImpl(
        state = state,
        folderId = folderId,
        locale = locale,
        sortOrder = sortOrder,
        systemFoldersToTop = systemFoldersToTop,
        alwaysSortFoldersByName = alwaysSortFoldersByName,
        emptyFolderVisibility = emptyFolderVisibility,
    )

    /** Sorts [items] using per-pass locale collation (`Collator.SECONDARY`). */
    fun sortItemsByOrder(
        items: List<InventoryItem>,
        sortOrder: InventorySortOrder,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = sortItemsByOrderImpl(items = items, sortOrder = sortOrder, locale = locale)

    /** Coalescing delay for off-main-thread inventory queries during typing or background crawling. */
    fun queryCoalescingDelayMs(
        queryChanged: Boolean,
        isCrawling: Boolean,
        hasPreviousResult: Boolean,
    ): Long = queryCoalescingDelayMsImpl(queryChanged = queryChanged, isCrawling = isCrawling, hasPreviousResult = hasPreviousResult)

    /** Default maximum item count for the quick-recents strip. */
    const val DEFAULT_QUICK_RECENTS_LIMIT: Int = 12

    /**
     * Resolves the bounded quick-recents strip off the main thread on [dispatcher]
     * (defaults to [Dispatchers.Default]) with optional crawl coalescing delay.
     */
    suspend fun resolveQuickRecentItemsOffMainThread(
        state: InventoryState,
        minCreationDateSec: Int,
        limit: Int = DEFAULT_QUICK_RECENTS_LIMIT,
        isCrawling: Boolean = false,
        hasPreviousResult: Boolean = false,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<InventoryItem> = resolveQuickRecentItemsOffMainThreadImpl(state = state, minCreationDateSec = minCreationDateSec, limit = limit, isCrawling = isCrawling, hasPreviousResult = hasPreviousResult, dispatcher = dispatcher)

    /** Runs [resolveVisibleEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun resolveVisibleEntriesOffMainThread(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        filter: InventoryFilterState,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
        knownNames: Map<UUID, String> = emptyMap(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
        itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    ): InventoryVisibleEntries = resolveVisibleEntriesOffMainThreadImpl(state = state, currentFolderId = currentFolderId, query = query, filter = filter, wornWearables = wornWearables, wornAttachmentIds = wornAttachmentIds, selectedAssetTypes = selectedAssetTypes, minCreationDateSec = minCreationDateSec, sortOrder = sortOrder, knownNames = knownNames, dispatcher = dispatcher, locale = locale, nowEpochSec = nowEpochSec, lastLogoffEpochSec = lastLogoffEpochSec, loginEpochSec = loginEpochSec, systemFoldersToTop = systemFoldersToTop, alwaysSortFoldersByName = alwaysSortFoldersByName, itemTags = itemTags)

    /**
     * Counts known Library folders (the Library root and its descendants present in [InventoryState.folders])
     * whose contents have not yet been loaded. Returns `0` when the grid provides no Library tree.
     */
    fun unloadedLibraryFolderCount(state: InventoryState): Int = unloadedLibraryFolderCountImpl(state = state)

    /**
     * Returns `true` when no background inventory folder crawl is actively running and every known
     * personal and Library folder in [state] has been loaded.
     */
    fun isFullCrawlComplete(
        state: InventoryState,
        crawlProgress: InventoryCrawlProgress = InventoryCrawlProgress(),
    ): Boolean = isFullCrawlCompleteImpl(state = state, crawlProgress = crawlProgress)

    /**
     * Projects loaded inventory items matching [assetType], deduplicated by [InventoryItem.id]
     * and sorted by locale collation without flattening [items].
     */
    fun projectItemsByAssetType(
        items: Map<UUID, List<InventoryItem>>,
        assetType: Int,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = projectItemsByAssetTypeImpl(items = items, assetType = assetType, locale = locale)

    /** Runs [projectItemsByAssetType] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun projectItemsByAssetTypeOffMainThread(
        items: Map<UUID, List<InventoryItem>>,
        assetType: Int,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = projectItemsByAssetTypeOffMainThreadImpl(items = items, assetType = assetType, dispatcher = dispatcher, locale = locale)

    /**
     * Selects up to [limit] inventory items ordered first by [itemNameComparator]
     * using a bounded max-heap of size [limit], avoiding full-inventory flattening and sorting.
     */
    fun selectTopAttachableItems(
        items: Map<UUID, List<InventoryItem>>,
        limit: Int = 100,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = selectTopAttachableItemsImpl(items = items, limit = limit, locale = locale)

    /** Runs [selectTopAttachableItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun selectTopAttachableItemsOffMainThread(
        items: Map<UUID, List<InventoryItem>>,
        limit: Int = 100,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = selectTopAttachableItemsOffMainThreadImpl(items = items, limit = limit, dispatcher = dispatcher, locale = locale)

    /**
     * Resolves the target system folder UUID to eagerly fetch for [tab] (`INBOX` -> Received Items,
     * `WORN` -> Current Outfit, `MARKETPLACE` -> Marketplace Listings), or `null` for tabs without
     * a dedicated eager-load folder.
     */
    fun eagerLoadTargetFolderId(
        state: InventoryState,
        tab: InventoryTab,
    ): UUID? = eagerLoadTargetFolderIdImpl(state = state, tab = tab)

    /**
     * Resolves the active folder target, safety guards, toolbar/outfit capabilities, and refresh
     * targets for [tab] without relying on the `ALL` tab navigation stack when another tab is active.
     */
    fun resolveTabFolderContext(
        state: InventoryState,
        tab: InventoryTab,
        allTabFolderId: UUID?,
        visible: InventoryVisibleEntries,
    ): InventoryTabFolderContext = resolveTabFolderContextImpl(state = state, tab = tab, allTabFolderId = allTabFolderId, visible = visible)

    /**
     * Resolves the effective [InventoryItemTagEntry] for [item], preferring any direct color label
     * on an `AT_LINK` over its target's color label and merging direct and target tags without
     * duplicates up to [InventoryItemTagEntry.MAX_TAGS_PER_ITEM].
     */
    fun resolveEffectiveTagEntry(
        state: InventoryState,
        item: InventoryItem,
        itemTags: Map<UUID, InventoryItemTagEntry>,
    ): InventoryItemTagEntry? = resolveEffectiveTagEntryImpl(state = state, item = item, itemTags = itemTags)

    /** Returns true when [item] matches [query], [filter.assetFilter], [filter.permissionFilters], [filter.dateFilter], and optional [itemTags]. */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        query: String,
        filter: InventoryFilterState,
        knownNames: Map<UUID, String> = emptyMap(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    ): Boolean = matchesFiltersImpl(state = state, item = item, query = query, filter = filter, knownNames = knownNames, nowEpochSec = nowEpochSec, lastLogoffEpochSec = lastLogoffEpochSec, loginEpochSec = loginEpochSec, itemTags = itemTags)

    /**
     * Returns true when [item] matches [query], [filter], optional [selectedAssetTypes], and optional [itemTags],
     * resolving `AT_LINK` targets at most once per item.
     */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        query: String,
        filter: InventoryFilterState,
        selectedAssetTypes: Set<Int>,
        knownNames: Map<UUID, String> = emptyMap(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    ): Boolean = matchesFiltersImpl(state = state, item = item, query = query, filter = filter, selectedAssetTypes = selectedAssetTypes, knownNames = knownNames, nowEpochSec = nowEpochSec, lastLogoffEpochSec = lastLogoffEpochSec, loginEpochSec = loginEpochSec, itemTags = itemTags)

    /**
     * Partitioned plan for bulk-moving demo items and folders to Trash, strictly excluding
     * actively worn items, folders containing worn items, Current Outfit, Library,
     * protected system folders, and already-trashed entries.
     */
    data class DemoTrashPlan(
        val folderIds: List<UUID>,
        val itemIds: List<UUID>,
        val skippedCount: Int = 0,
        val skippedWornCount: Int = 0,
    ) {
        val totalTrashableCount: Int get() = folderIds.size + itemIds.size
        val isEmpty: Boolean get() = totalTrashableCount == 0
    }

    /**
     * Returns true when the bulk "Trash demos" action chip should be shown for [filterState].
     * Always hidden on [InventoryTab.LIBRARY] (read-only) and [InventoryTab.WORN] (every entry is actively worn).
     */
    fun shouldShowBulkDemoTrashAction(
        filterState: InventoryFilterState,
        isConnected: Boolean,
    ): Boolean = shouldShowBulkDemoTrashActionImpl(filterState = filterState, isConnected = isConnected)

    /**
     * Pure deterministic matcher checking [text] for standard Second Life demo markers
     * (whole-word `demo`, `[demo]`, `(demo)`, `try me`, `try-me`, `try_me`) while avoiding
     * false positives like `"Demon"`, `"Demolition"`, or `"Pandemonium"`.
     */
    fun isDemoText(text: String?): Boolean = isDemoTextImpl(text = text)

    /** Returns true when [folder]'s name matches a standard demo marker. */
    fun isDemoFolder(folder: InventoryFolder): Boolean = isDemoFolderImpl(folder = folder)

    /**
     * Returns true when [item] (or its resolved link target, description, or a non-protected
     * ancestor user folder) matches a standard demo marker.
     */
    fun isDemoItem(
        state: InventoryState,
        item: InventoryItem,
        resolved: InventoryItem = state.resolveItem(item),
    ): Boolean = isDemoItemImpl(state = state, item = item, resolved = resolved)

    /**
     * Builds a safe bulk Move to Trash plan from [targets], strictly skipping actively worn items,
     * folders containing actively worn descendants, items and folders in Current Outfit, Library,
     * protected system folders, or already inside Trash, and omitting items/subfolders already
     * covered by a trashable ancestor folder in the same batch.
     */
    fun planBulkDemoTrash(
        state: InventoryState,
        targets: List<InventoryTarget>,
        activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
    ): DemoTrashPlan = planBulkDemoTrashImpl(state = state, targets = targets, activeWornItemIds = activeWornItemIds)

    /**
     * Returns true when [item] matches [preparedQuery], [filter], optional [selectedAssetTypes], and optional [itemTags],
     * resolving `AT_LINK` targets at most once per item and reusing the pre-validated query.
     */
    fun matchesFilters(
        state: InventoryState,
        item: InventoryItem,
        preparedQuery: PreparedInventoryQuery,
        filter: InventoryFilterState,
        selectedAssetTypes: Set<Int> = emptySet(),
        knownNames: Map<UUID, String> = emptyMap(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    ): Boolean = matchesFiltersImpl(state = state, item = item, preparedQuery = preparedQuery, filter = filter, selectedAssetTypes = selectedAssetTypes, knownNames = knownNames, nowEpochSec = nowEpochSec, lastLogoffEpochSec = lastLogoffEpochSec, loginEpochSec = loginEpochSec, itemTags = itemTags)

    /**
     * Collects all loaded inventory items whose effective asset type (unwrapping `AT_LINK`) is
     * [ASSET_SETTINGS], filtered by optional [query] on name or description and sorted by name.
     */
    fun collectSettingsItems(
        state: InventoryState,
        query: String = "",
        excludeTrash: Boolean = true,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = collectSettingsItemsImpl(state = state, query = query, excludeTrash = excludeTrash, locale = locale)

    /** Runs [collectSettingsItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun collectSettingsItemsOffMainThread(
        state: InventoryState,
        query: String = "",
        excludeTrash: Boolean = true,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = collectSettingsItemsOffMainThreadImpl(state = state, query = query, excludeTrash = excludeTrash, dispatcher = dispatcher, locale = locale)

    /**
     * Resolves the [EnvironmentSettingsKind] for an EEP Settings [InventoryItem] using a cached
     * parsed asset when available, falling back to Second Life's `II_FLAGS_SUBTYPE_MASK` (`0xFF`:
     * `0 = Sky`, `1 = Water`, `2 = Day Cycle`).
     */
    fun inferSettingsKind(
        item: InventoryItem,
        cached: ParsedEnvironmentSettings? = null,
    ): EnvironmentSettingsKind = inferSettingsKindImpl(item = item, cached = cached)

    /**
     * Resolves visible folders and items:
     * - When [viewMode] is [InventoryViewMode.RECENT], shows loaded non-trashed items matching
     *   [minCreationDateSec], [selectedAssetTypes] (or [assetFilter]), and optional [query], sorted by [sortOrder].
     * - When [viewMode] is [InventoryViewMode.ALL] and [query] is blank, shows the direct children
     *   (unless type filters are active) and filtered/sorted items of [currentFolderId].
     * - When [viewMode] is [InventoryViewMode.ALL] and [query] is non-blank, searches across ALL
     *   loaded folders (unless type filters are active) and items in [state], excluding Trash by
     *   default unless [includeTrash] is true.
     */
    fun resolveVisibleEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        viewMode: InventoryViewMode = InventoryViewMode.ALL,
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        assetFilter: InventoryAssetFilter? = null,
        includeTrash: Boolean = false,
        knownNames: Map<UUID, String> = emptyMap(),
        locale: Locale = Locale.getDefault(),
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
    ): InventoryVisibleEntries = resolveVisibleEntriesImpl(state = state, currentFolderId = currentFolderId, query = query, viewMode = viewMode, selectedAssetTypes = selectedAssetTypes, minCreationDateSec = minCreationDateSec, sortOrder = sortOrder, assetFilter = assetFilter, includeTrash = includeTrash, knownNames = knownNames, locale = locale, systemFoldersToTop = systemFoldersToTop, alwaysSortFoldersByName = alwaysSortFoldersByName)

    /**
     * Resolves visible folders and items for the active [InventoryTab], search [query], and
     * asset-type / permission [filter] chips, aligned with Official Viewer `llinventoryfilter.cpp`.
     */
    fun resolveVisibleEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        filter: InventoryFilterState,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
        knownNames: Map<UUID, String> = emptyMap(),
        locale: Locale = Locale.getDefault(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
        itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    ): InventoryVisibleEntries = resolveVisibleEntriesImpl(state = state, currentFolderId = currentFolderId, query = query, filter = filter, wornWearables = wornWearables, wornAttachmentIds = wornAttachmentIds, selectedAssetTypes = selectedAssetTypes, minCreationDateSec = minCreationDateSec, sortOrder = sortOrder, knownNames = knownNames, locale = locale, nowEpochSec = nowEpochSec, lastLogoffEpochSec = lastLogoffEpochSec, loginEpochSec = loginEpochSec, systemFoldersToTop = systemFoldersToTop, alwaysSortFoldersByName = alwaysSortFoldersByName, itemTags = itemTags)

    fun resolveVisibleEntriesInternal(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        filter: InventoryFilterState,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        selectedAssetTypes: Set<Int> = emptySet(),
        minCreationDateSec: Int = 0,
        sortOrder: InventorySortOrder? = null,
        knownNames: Map<UUID, String> = emptyMap(),
        onSort: ((Int) -> Unit)? = null,
        locale: Locale = Locale.getDefault(),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        lastLogoffEpochSec: Long? = null,
        loginEpochSec: Long? = null,
        systemFoldersToTop: Boolean = false,
        alwaysSortFoldersByName: Boolean = true,
        itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    ): InventoryVisibleEntries = resolveVisibleEntriesInternalImpl(
        state = state,
        currentFolderId = currentFolderId,
        query = query,
        filter = filter,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        selectedAssetTypes = selectedAssetTypes,
        minCreationDateSec = minCreationDateSec,
        sortOrder = sortOrder,
        knownNames = knownNames,
        onSort = onSort,
        locale = locale,
        nowEpochSec = nowEpochSec,
        lastLogoffEpochSec = lastLogoffEpochSec,
        loginEpochSec = loginEpochSec,
        systemFoldersToTop = systemFoldersToTop,
        alwaysSortFoldersByName = alwaysSortFoldersByName,
        itemTags = itemTags,
    )

    /** Primary single-tap behavior on an [InventoryItem]. */
    fun primaryTapDecision(item: InventoryItem): InventoryPrimaryTapDecision = primaryTapDecisionImpl(item = item)

    /** Primary single-tap behavior on an [InventoryItem], following loaded `AT_LINK` and `AT_LINK_FOLDER` targets. */
    fun primaryTapDecision(state: InventoryState, item: InventoryItem): InventoryPrimaryTapDecision = primaryTapDecisionImpl(state = state, item = item)

    /** True when the current region advertises `UpdateMaterialAgentInventory` for standalone PBR material authoring. */
    fun hasUpdateMaterialCapability(capabilities: Map<String, String>): Boolean = hasUpdateMaterialCapabilityImpl(capabilities = capabilities)

    /** Formats an audio duration in milliseconds as `m:ss`, or `"—"` if unknown or non-positive. */
    fun formatAudioDuration(durationMs: Long): String = formatAudioDurationImpl(durationMs = durationMs)

    /**
     * Returns `true` when [folder] can be worn, added to, or removed from the avatar's outfit.
     *
     * Excludes the Trash root folder, any folder inside Trash, and Current Outfit (or any
     * descendant of Current Outfit), while allowing both personal folders and read-only Library
     * folders.
     */
    fun canWearFolder(
        state: InventoryState,
        folder: InventoryFolder,
    ): Boolean = canWearFolderImpl(state = state, folder = folder)

    /**
     * Computes which organization, sharing, and properties actions are permitted for [target]:
     * - Protected system folders (`typeDefault != -1 && typeDefault != 47`, or `rootId`) can NEVER
     *   be renamed, moved, deleted, or shared.
     * - Items require `PERM_TRANSFER` (`0x00002000L`) and must not be links or in Trash to share;
     *   no-copy transferable items flag [InventoryActionCapabilities.requiresNoCopyTransferConfirm].
     * - Deleting user folders or items moves them to Trash first when Trash exists and they are not
     *   already in Trash; permanent deletion is only offered (with confirmation) once in Trash or
     *   when the grid has no Trash folder.
     * - Giving an item to another resident requires transfer permission (`PERM_TRANSFER = 0x2000L`),
     *   excludes links, and excludes items in Trash.
     */
    fun capabilitiesFor(
        state: InventoryState,
        target: InventoryTarget,
        rlvaAllowsRez: Boolean = true,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
        isSecondLifeGrid: Boolean = true,
        allowNoCopyRestoreToWorld: Boolean = false,
    ): InventoryActionCapabilities = capabilitiesForImpl(state = state, target = target, rlvaAllowsRez = rlvaAllowsRez, rlvaAllowsShare = rlvaAllowsShare, activeWornItemIds = activeWornItemIds, isSecondLifeGrid = isSecondLifeGrid, allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld)

    /**
     * Resolves the copyable asset [UUID] for [item], following loaded `AT_LINK` chains and
     * requiring full owner permissions (Modify, Copy, and Transfer) on a knowable non-zero asset.
     */
    fun resolveCopyableAssetUuid(
        state: InventoryState,
        item: InventoryItem,
    ): UUID? = resolveCopyableAssetUuidImpl(state = state, item = item)

    /**
     * Resolves an `ASSET_LINK` (`assetType == 24`) or `ASSET_LINK_FOLDER` (`assetType == 25`) item
     * to its original target in [state], distinguishing resolved targets, targets not yet loaded
     * while background folder sync is incomplete, and broken/purged links.
     */
    fun resolveFindOriginal(
        state: InventoryState,
        item: InventoryItem,
        isCrawlComplete: Boolean = isFullCrawlComplete(state),
    ): FindOriginalResolution = resolveFindOriginalImpl(state = state, item = item, isCrawlComplete = isCrawlComplete)

    /**
     * Resolves an inventory item or folder UUID (such as a worn wearable, worn attachment, saved
     * outfit link, bloated folder, or broken link entry) to its reveal target in [InventoryScreen].
     */
    fun resolveRevealTargetById(
        state: InventoryState,
        itemId: UUID,
        isCrawlComplete: Boolean = isFullCrawlComplete(state),
        isFolder: Boolean = false,
        followLinks: Boolean = true,
    ): FindOriginalResolution = resolveRevealTargetByIdImpl(
        state = state,
        itemId = itemId,
        isCrawlComplete = isCrawlComplete,
        isFolder = isFolder,
        followLinks = followLinks,
    )

    /** Folder type constants for Trash, Lost and Found, Outfits, Received Items, and Marketplace Listings. */
    const val FOLDER_TYPE_TRASH = 14

    const val FOLDER_TYPE_LOST_AND_FOUND = 16

    const val FOLDER_TYPE_OUTFIT = 47

    const val FOLDER_TYPE_MY_OUTFITS = 48

    const val FOLDER_TYPE_RECEIVED_ITEMS = 50

    const val FOLDER_TYPE_MARKETPLACE_LISTINGS = 53

    /**
     * Returns the single shared parent folder ID for [targets] when all selected entries reside in
     * the same personal folder outside Trash, Current Outfit, Received Items, Marketplace Listings,
     * and Library; returns `null` otherwise.
     */
    fun commonParentFolderIdForSelection(
        state: InventoryState,
        targets: List<InventoryTarget>,
    ): UUID? = commonParentFolderIdForSelectionImpl(state = state, targets = targets)

    /** Result of creating a new folder from a bulk selection and moving the selected entries into it. */
    data class CreateFolderFromSelectionResult(
        val createdFolderId: UUID,
        val moveResult: BulkInventoryResult,
        val cleanedUpEmptyFolder: Boolean,
        val undoCommand: InventoryUndoCommand.Move?,
    )

    /**
     * Creates a new subfolder named [folderName] inside [parentId], moves [targets] into it,
     * trashes the newly created empty folder if every move fails, and builds an
     * [InventoryUndoCommand.Move] for the entries that moved successfully.
     */
    suspend fun executeCreateFolderFromSelection(
        parentId: UUID,
        folderName: String,
        targets: List<InventoryTarget>,
        createFolder: suspend (parentId: UUID, name: String) -> UUID,
        moveTargetsBulk: suspend (
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
            onProgress: (Int, Int) -> Unit,
        ) -> BulkInventoryResult,
        trashFolder: suspend (folderId: UUID) -> Unit,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): CreateFolderFromSelectionResult = executeCreateFolderFromSelectionImpl(
        parentId = parentId,
        folderName = folderName,
        targets = targets,
        createFolder = createFolder,
        moveTargetsBulk = moveTargetsBulk,
        trashFolder = trashFolder,
        onProgress = onProgress,
    )

    /** Outcome of ungrouping a folder's direct children into its parent folder. */
    sealed interface UngroupFolderOutcome {
        /** The folder had no direct child folders or items after ensuring it was loaded. */
        data object Empty : UngroupFolderOutcome

        /** Direct children were processed; [wrapperTrashed] is true only when moves and wrapper trash succeed. */
        data class Completed(
            val moveResult: BulkInventoryResult,
            val wrapperTrashed: Boolean,
            val undoCommand: InventoryUndoCommand?,
        ) : UngroupFolderOutcome
    }

    /**
     * Fetches [folder] if not yet loaded, aborts with [UngroupFolderOutcome.Empty] when it has no
     * direct children, moves direct child folders and items into `folder.parentId`, trashes
     * [folder] only when zero child moves fail, and builds a reversible [InventoryUndoCommand]
     * (`Batch(Move, Trash)` on full success, or `Move` on partial success or wrapper trash failure).
     */
    suspend fun executeUngroupFolder(
        folder: InventoryFolder,
        currentState: () -> InventoryState,
        fetchFolder: suspend (UUID) -> Unit,
        moveTargetsBulk: suspend (
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
            onProgress: (Int, Int) -> Unit,
        ) -> BulkInventoryResult,
        trashFolder: suspend (UUID) -> Unit,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        formatError: (Throwable) -> String = { "Could not move folder to Trash." },
    ): UngroupFolderOutcome = executeUngroupFolderImpl(
        folder = folder,
        currentState = currentState,
        fetchFolder = fetchFolder,
        moveTargetsBulk = moveTargetsBulk,
        trashFolder = trashFolder,
        onProgress = onProgress,
        formatError = formatError,
    )

    /**
     * Returns true when [folder] is a protected system folder, user-protected folder, ancestor of a
     * user-protected folder, root folder, Trash root, Lost and Found root, or inside Current Outfit
     * and must never be bulk-deleted or moved.
     */
    fun isProtectedForBulkDelete(state: InventoryState, folder: InventoryFolder): Boolean = isProtectedForBulkDeleteImpl(state = state, folder = folder)

    /** Projection entry for the Protected Folders manager sheet. */
    data class ProtectedFolderEntry(
        val folder: InventoryFolder,
        val parentPath: String,
    )

    /**
     * Resolves and filters all existing user-protected personal folders in [state] by [query]
     * (case-insensitive match on folder name or breadcrumb path). Stale UUIDs missing from
     * [InventoryState.folders] or pointing to system/Library folders are ignored safely.
     */
    fun filterProtectedFolders(
        state: InventoryState,
        query: String = "",
        locale: Locale = Locale.getDefault(),
        folderFallback: String = "Folder",
    ): List<ProtectedFolderEntry> = filterProtectedFoldersImpl(state = state, query = query, locale = locale, folderFallback = folderFallback)

    /**
     * Computes the next [InventorySelectionState] after a bulk inventory operation completes.
     *
     * Non-selection bulk operations (such as bulk demo trash, where [syncSelection] is `false`)
     * and operations invoked outside multi-select mode leave [selectionState] unchanged so
     * failed IDs never leak into hidden selection state.
     */
    fun resolveSelectionAfterBulkOperation(
        selectionState: InventorySelectionState,
        result: BulkInventoryResult,
        syncSelection: Boolean = true,
    ): InventorySelectionState = resolveSelectionAfterBulkOperationImpl(selectionState = selectionState, result = result, syncSelection = syncSelection)

    /**
     * Maps failed item IDs from a bulk permissions update back to the visible targets that were
     * selected before the operation ran.
     *
     * Directly selected failed items are retained while still present in [state], and failed
     * descendant items are mapped to their nearest selected ancestor folder by walking `parentId`
     * with cycle protection. Exits multi-select mode when no selected targets remain.
     */
    fun resolveSelectionAfterBulkPermissionsFailure(
        selectionState: InventorySelectionState,
        state: InventoryState,
        failedIds: Set<UUID>,
    ): InventorySelectionState = resolveSelectionAfterBulkPermissionsFailureImpl(selectionState = selectionState, state = state, failedIds = failedIds)

    /**
     * Resolves [selectedIds] to concrete [InventoryTarget]s present in [state], preserving order.
     */
    fun pruneSelection(
        selectionState: InventorySelectionState,
        state: InventoryState,
    ): InventorySelectionState = pruneSelectionImpl(selectionState = selectionState, state = state)

    fun resolveSelectedTargets(
        state: InventoryState,
        selectedIds: Set<UUID>,
    ): List<InventoryTarget> = resolveSelectedTargetsImpl(state = state, selectedIds = selectedIds)

    /**
     * Computes the intersection of allowed bulk actions for [targets]:
     * - [InventoryBulkCapabilities.canMove]: every selected target can be moved (excludes protected system folders).
     * - [InventoryBulkCapabilities.canMoveToTrash]: every selected target can move to Trash (excludes protected
     *   system folders, Trash/Lost and Found roots, and entries already in Trash).
     * - [InventoryBulkCapabilities.canWearOrAdd]: every selected target is a non-trashed wearable or attachable item.
     * - [InventoryBulkCapabilities.canDetach]: every selected target is a currently worn (non-mandatory body part)
     *   or attached item.
     * - [InventoryBulkCapabilities.canShare]: every selected target can be shared (transferable non-link items
     *   or non-protected folders outside Trash).
     */
    fun bulkCapabilitiesFor(
        state: InventoryState,
        targets: List<InventoryTarget>,
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
        rlvaAllowsShare: Boolean = true,
        rlvaAllowsRez: Boolean = true,
        isSecondLifeGrid: Boolean = true,
        allowNoCopyRestoreToWorld: Boolean = false,
    ): InventoryBulkCapabilities = bulkCapabilitiesForImpl(state = state, targets = targets, wornWearables = wornWearables, wornAttachmentIds = wornAttachmentIds, rlvaAllowsShare = rlvaAllowsShare, rlvaAllowsRez = rlvaAllowsRez, isSecondLifeGrid = isSecondLifeGrid, allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld)

    /**
     * Partitions [items] into copyable items and Second Life guarded no-copy items for the
     * Restore to Last Position safety guard dialog.
     */
    fun partitionRestoreToWorldItems(
        state: InventoryState,
        items: List<InventoryItem>,
        isSecondLifeGrid: Boolean,
        allowNoCopyRestoreToWorld: Boolean = false,
    ): RestoreToWorldPartition = partitionRestoreToWorldItemsImpl(state = state, items = items, isSecondLifeGrid = isSecondLifeGrid, allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld)

    /**
     * Returns true when [item] is eligible for bulk permission updates (excludes Library,
     * inventory links, Trash, and Current Outfit entries).
     */
    fun isItemEditableForBulkPermissions(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean = isItemEditableForBulkPermissionsImpl(state = state, item = item)

    /**
     * Returns true when [folder] is a non-protected folder outside Library, Trash, and
     * Current Outfit whose subtree can be traversed for bulk permission updates.
     */
    fun isFolderEligibleForBulkPermissions(
        state: InventoryState,
        folder: InventoryFolder,
    ): Boolean = isFolderEligibleForBulkPermissionsImpl(state = state, folder = folder)

    /**
     * Recursively resolves [selectedTargets] into deduplicated editable items and read-only
     * skip counts for `InventoryBulkPermissionsSheet`.
     */
    fun resolveBulkPermissionTargets(
        state: InventoryState,
        selectedTargets: List<InventoryTarget>,
    ): BulkPermissionsResolution = resolveBulkPermissionTargetsImpl(state = state, selectedTargets = selectedTargets)

    /**
     * Filters [items] by [selectedCategories]; an empty [selectedCategories] set represents "All".
     */
    fun filterBulkPermissionItems(
        items: List<InventoryItem>,
        selectedCategories: Set<BulkPermissionAssetCategory>,
    ): List<InventoryItem> = filterBulkPermissionItemsImpl(items = items, selectedCategories = selectedCategories)

    /**
     * Returns a typed, `@StringRes`-backed explanation when [target] cannot be shared from [state],
     * or `null` when sharing is currently permitted.
     */
    fun shareValidationError(
        state: InventoryState,
        target: InventoryTarget,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = emptySet(),
    ): InventoryShareBlockedReason? = shareValidationErrorImpl(state = state, target = target, rlvaAllowsShare = rlvaAllowsShare, activeWornItemIds = activeWornItemIds)

    /**
     * Returns a typed, `@StringRes`-backed explanation when [item] cannot be attached to a group
     * notice from [state], or `null` when attaching is permitted.
     *
     * Second Life group notices require both owner Copy and owner Transfer permissions and do not
     * support inventory links, Library items, Trash items, or Current Outfit items.
     */
    fun groupNoticeAttachmentValidationError(
        state: InventoryState,
        item: InventoryItem,
        rlvaAllowsShare: Boolean = true,
    ): GroupNoticeAttachmentBlockedReason? = groupNoticeAttachmentValidationErrorImpl(state = state, item = item, rlvaAllowsShare = rlvaAllowsShare)

    /**
     * Returns the first typed blocking reason when [targets] cannot be bulk-shared from
     * [state], or `null` when all selected targets are shareable.
     */
    fun bulkShareValidationError(
        state: InventoryState,
        targets: List<InventoryTarget>,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = emptySet(),
    ): InventoryShareBlockedReason? = bulkShareValidationErrorImpl(state = state, targets = targets, rlvaAllowsShare = rlvaAllowsShare, activeWornItemIds = activeWornItemIds)

    /**
     * Classifies each selected target in [targets] as copyable transferable, no-copy transferable,
     * or blocked with a typed [InventoryShareBlockedReason] for the Gift Bundle Composer.
     */
    fun resolveGiftBundlePreflight(
        state: InventoryState,
        targets: List<InventoryTarget>,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
    ): GiftBundlePreflightResult = resolveGiftBundlePreflightImpl(
        state = state,
        targets = targets,
        rlvaAllowsShare = rlvaAllowsShare,
        activeWornItemIds = activeWornItemIds,
    )

    /**
     * Eligible destination folders when bulk-moving [targets]: excludes Trash and its descendants,
     * and excludes every selected folder and its descendants to prevent cycles.
     */
    fun eligibleBulkMoveTargets(
        state: InventoryState,
        targets: List<InventoryTarget>,
    ): List<InventoryFolder> = eligibleBulkMoveTargetsImpl(state = state, targets = targets)

    /**
     * Formats a concise completion summary for bulk operations, reporting both succeeded and failed
     * counts when partial failures occur.
     */
    fun formatBulkActionSummary(
        actionPastTense: String,
        succeeded: Int,
        failed: Int,
    ): UiText = formatBulkActionSummaryImpl(actionPastTense = actionPastTense, succeeded = succeeded, failed = failed)

    /**
     * Resolve the active base outfit folder UUID from Current Outfit Folder `AT_LINK_FOLDER`
     * entries via [InventoryState.activeBaseOutfitFolderId], excluding folders inside Trash.
     */
    fun resolveActiveBaseOutfitFolderId(
        state: InventoryState,
        cofId: UUID?,
    ): UUID? = resolveActiveBaseOutfitFolderIdImpl(state = state, cofId = cofId)

    /**
     * Filter saved outfit [folders] by optional [selectedTag], optional [targetColorArgb] (ranked
     * by ascending perceptual CIE-Lab distance against [dominantColorsByFolderId]), and
     * case-insensitive substring [query] against the folder name, saved semantic [tagsByFolderId],
     * or any already-loaded child item name (without crawling unloaded folders).
     */
    fun filterSavedOutfits(
        folders: List<InventoryFolder>,
        state: InventoryState,
        query: String,
        tagsByFolderId: Map<UUID, List<OutfitTag>> = emptyMap(),
        selectedTag: OutfitTag? = null,
        dominantColorsByFolderId: Map<UUID, List<Int>> = emptyMap(),
        targetColorArgb: Int? = null,
        maxColorDeltaE: Double = app.linkpoint.viewer.data.OutfitColorPalette.DEFAULT_MAX_DELTA_E,
        relativePathsByFolderId: Map<UUID, String> = emptyMap(),
    ): List<InventoryFolder> = filterSavedOutfitsImpl(
        folders = folders,
        state = state,
        query = query,
        tagsByFolderId = tagsByFolderId,
        selectedTag = selectedTag,
        dominantColorsByFolderId = dominantColorsByFolderId,
        targetColorArgb = targetColorArgb,
        maxColorDeltaE = maxColorDeltaE,
        relativePathsByFolderId = relativePathsByFolderId,
    )

    /**
     * Filter currently worn [wearables] by case-insensitive substring [query] against item name
     * or wearable slot label.
     */
    fun filterWornWearables(
        wearables: List<WornWearable>,
        query: String,
    ): List<WornWearable> = filterWornWearablesImpl(wearables = wearables, query = query)

    /**
     * Filter currently worn [attachments] by case-insensitive substring [query] against item name
     * or resolved attachment slot label.
     */
    fun filterWornAttachments(
        attachments: List<InventoryItem>,
        query: String,
        slotLabelFor: (InventoryItem) -> String,
    ): List<InventoryItem> = filterWornAttachmentsImpl(attachments = attachments, query = query, slotLabelFor = slotLabelFor)

    /**
     * Resolve a concise human-readable type or wearable slot label for an item inside a saved
     * outfit folder (e.g., `"Shirt"`, `"Shape"`, `"Object link"`).
     */
    fun resolveOutfitContentLabel(
        state: InventoryState,
        item: InventoryItem,
        context: Context? = null,
    ): String = resolveOutfitContentLabelImpl(state = state, item = item, context = context)

    /** Compute the minimal link diff to reconcile an existing outfit folder with [desiredTargetIds]. */
    fun computeOutfitLinkDiff(
        existingItems: List<InventoryItem>,
        desiredTargetIds: Collection<UUID>,
    ): OutfitLinkDiff = computeOutfitLinkDiffImpl(existingItems = existingItems, desiredTargetIds = desiredTargetIds)

    /**
     * Compute live worn status and available inline/overflow actions for an individual item entry
     * inside an expanded saved outfit folder, resolving `AT_LINK` targets via [findWornWearable]
     * and [isItemAttached].
     */
    fun resolveSavedOutfitItemActions(
        state: InventoryState,
        item: InventoryItem,
        wornWearables: Map<WearableType, List<WornWearable>>,
        wornAttachmentIds: Set<UUID>,
        context: Context? = null,
    ): SavedOutfitItemActionState = resolveSavedOutfitItemActionsImpl(state = state, item = item, wornWearables = wornWearables, wornAttachmentIds = wornAttachmentIds, context = context)

    /** Cross-pane transfer eligibility for a single inventory target against a destination folder. */
    data class CrossPaneTransferEligibility(
        val canMove: Boolean = false,
        val canCopy: Boolean = false,
        val canLink: Boolean = false,
    )

    /** Filtered bulk cross-pane transfer plan derived from [crossPaneEligibilityFor]. */
    data class CrossPaneBulkTransferPlan(
        val movableFolders: List<InventoryFolder> = emptyList(),
        val movableItems: List<InventoryItem> = emptyList(),
        val copyableItems: List<InventoryItem> = emptyList(),
        val linkableItems: List<InventoryItem> = emptyList(),
    ) {
        val canMove: Boolean get() = movableFolders.isNotEmpty() || movableItems.isNotEmpty()
        val canCopy: Boolean get() = copyableItems.isNotEmpty()
        val canLink: Boolean get() = linkableItems.isNotEmpty()
        val totalMovableCount: Int get() = movableFolders.size + movableItems.size
    }

    /** Adapted bulk transfer outcome combining [BulkInventoryResult] with ordered succeeded names. */
    data class CrossPaneBulkBatchOutcome(
        val bulkResult: BulkInventoryResult,
        val succeededNames: List<String>,
    )

    /**
     * Evaluates single-target cross-pane move, copy, and link eligibility against [destFolderId].
     *
     * Folder moves allow moving upward to any non-root ancestor while blocking self, immediate
     * parent, protected folders, and descendant cycles (`folder.id !in state.navigationPathTo(destFolderId)`).
     * Copy and link eligibility delegate to [capabilitiesFor] and [InventoryState.canCreateLinkTo]
     * so Trash, Current Outfit, and Library rules stay consistent across single-item and bulk flows.
     */
    fun crossPaneEligibilityFor(
        state: InventoryState,
        target: InventoryTarget,
        destFolderId: UUID,
        capabilities: InventoryActionCapabilities = capabilitiesFor(state, target),
    ): CrossPaneTransferEligibility = crossPaneEligibilityForImpl(state = state, target = target, destFolderId = destFolderId, capabilities = capabilities)

    /**
     * Evaluates bulk cross-pane move, copy, and link eligibility for [targets] against [destFolderId]
     * using [crossPaneEligibilityFor].
     */
    fun planCrossPaneBulkTransfer(
        state: InventoryState,
        targets: List<InventoryTarget>,
        destFolderId: UUID,
    ): CrossPaneBulkTransferPlan = planCrossPaneBulkTransferImpl(state = state, targets = targets, destFolderId = destFolderId)

    /** Adapts [InventoryCopyBatchResult] into [CrossPaneBulkBatchOutcome] for shared bulk result handling. */
    fun adaptCopyBatchResult(
        items: List<InventoryItem>,
        batch: InventoryCopyBatchResult,
        formatError: (InventoryItem, Exception?) -> String,
    ): CrossPaneBulkBatchOutcome = adaptCopyBatchResultImpl(items = items, batch = batch, formatError = formatError)

    /** Builds [InventoryLinkBatchRequest] entries for [items] using [ASSET_LINK] (`AT_LINK`). */
    fun buildLinkBatchRequests(items: List<InventoryItem>): List<InventoryLinkBatchRequest> = buildLinkBatchRequestsImpl(items = items)

    /** Adapts [InventoryLinkBatchResult] into [CrossPaneBulkBatchOutcome] for shared bulk result handling. */
    fun adaptLinkBatchResult(
        batch: InventoryLinkBatchResult,
        formatError: (InventoryLinkBatchRequest, Exception?) -> String,
    ): CrossPaneBulkBatchOutcome = adaptLinkBatchResultImpl(batch = batch, formatError = formatError)

    /**
     * Formats the completion notice for a bulk cross-pane copy into [folderName], or returns `null`
     * when no items succeeded. Uses [succeededNames] rather than the first input item.
     */
    fun formatCrossPaneCopyNotice(
        succeededNames: List<String>,
        failedCount: Int,
        folderName: String,
        pastTenseLabel: String,
    ): UiText? = formatCrossPaneCopyNoticeImpl(succeededNames = succeededNames, failedCount = failedCount, folderName = folderName, pastTenseLabel = pastTenseLabel)

    /**
     * Formats the completion notice for a bulk cross-pane link batch into [folderName], or returns
     * `null` when no items succeeded. Follows [InventoryClipboardPolicy.formatPasteLinkNotice]
     * patterns and formats singular notices from [succeededNames] rather than the input list.
     */
    fun formatCrossPaneLinkNotice(
        succeededNames: List<String>,
        failedCount: Int,
        folderName: String,
    ): UiText? = formatCrossPaneLinkNoticeImpl(succeededNames = succeededNames, failedCount = failedCount, folderName = folderName)
}
