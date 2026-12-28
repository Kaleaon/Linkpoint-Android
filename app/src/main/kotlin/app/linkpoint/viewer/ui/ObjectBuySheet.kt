package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.shoppingWishlistController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.CommerceLedgerBreakdownCard
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

/** Pure logic helpers for [ObjectBuySheet] affordability, permissions, and delivery copy. */
object ObjectBuySheetLogic {
    const val LOAD_TIMEOUT_MS = 10_000L
    const val SALE_TYPE_CONTENTS = 3

    private const val PERM_TRANSFER = 0x00002000L
    private const val PERM_MODIFY = 0x00004000L
    private const val PERM_COPY = 0x00008000L

    fun formatLinden(
        amount: Int,
        locale: Locale = Locale.getDefault(),
    ): String = LocaleFormatters.formatInteger(amount, locale)

    fun remainingBalance(balance: Int?, price: Int): Int? = balance?.let { it - price }

    fun isUnaffordable(balance: Int?, price: Int): Boolean = price > 0 && balance != null && balance < price

    fun shouldOfferBuyLinden(
        unaffordable: Boolean,
        insufficientBalanceError: Boolean,
        buyCurrencyUrl: String?,
    ): Boolean = !buyCurrencyUrl.isNullOrBlank() && (unaffordable || insufficientBalanceError)

    fun requiresVerifiedBalance(price: Int): Boolean = price > 0

    fun requiresVerifiedContents(saleType: Int): Boolean = saleType == SALE_TYPE_CONTENTS

    fun canConfirmPurchase(
        price: Int,
        saleType: Int,
        balance: Int?,
        contentsLoaded: Boolean,
        submitting: Boolean,
        guardrailBlocked: Boolean = false,
        requiresGuardrailAck: Boolean = false,
        guardrailAcknowledged: Boolean = false,
    ): Boolean {
        if (submitting) return false
        if (isUnaffordable(balance, price)) return false
        if (requiresVerifiedBalance(price) && balance == null) return false
        if (requiresVerifiedContents(saleType) && !contentsLoaded) return false
        if (guardrailBlocked) return false
        if (requiresGuardrailAck && !guardrailAcknowledged) return false
        return true
    }

    fun confirmBlockedReason(
        price: Int,
        saleType: Int,
        balance: Int?,
        contentsLoaded: Boolean,
        balanceError: String?,
        contentsError: String?,
    ): UiText? {
        if (isUnaffordable(balance, price)) return null
        if (requiresVerifiedBalance(price) && balance == null) {
            return if (balanceError != null) {
                UiText.StringResource(R.string.commerce_object_buy_err_verify_balance)
            } else {
                UiText.StringResource(R.string.commerce_object_buy_err_waiting_balance)
            }
        }
        if (requiresVerifiedContents(saleType) && !contentsLoaded) {
            return UiText.StringResource(R.string.commerce_object_buy_err_waiting_contents)
        }
        return null
    }

    fun contentsSectionHeader(contentsCount: Int?, contentsError: String?): UiText = when {
        contentsCount != null -> UiText.PluralResource(
            R.plurals.world_object_buy_contents_header,
            contentsCount,
            contentsCount,
        )

        contentsError != null -> UiText.StringResource(R.string.world_object_buy_contents_unavailable)

        else -> UiText.StringResource(R.string.world_object_buy_contents_loading)
    }

    fun formatNextOwnerPerms(
        mask: Long,
        copyLabel: String = "Copy",
        modifyLabel: String = "Modify",
        transferLabel: String = "Transfer",
        noTransferLabel: String = "No transfer",
    ): String {
        val parts = buildList {
            if ((mask and PERM_COPY) != 0L) add(copyLabel)
            if ((mask and PERM_MODIFY) != 0L) add(modifyLabel)
            if ((mask and PERM_TRANSFER) != 0L) add(transferLabel)
        }
        return if (parts.isEmpty()) noTransferLabel else parts.joinToString(" · ")
    }

    fun deliverySummary(saleType: Int, objectName: String): UiText = when (saleType) {
        1 -> UiText.StringResource(R.string.world_object_buy_delivery_original)

        3 -> if (objectName.isBlank()) {
            UiText.StringResource(R.string.world_object_buy_delivery_contents_default)
        } else {
            UiText.StringResource(R.string.world_object_buy_delivery_contents_named, objectName)
        }

        else -> UiText.StringResource(R.string.world_object_buy_delivery_received_items)
    }

    /**
     * Subscribes to [taskInventoryStates] before invoking [requestRefresh] and waits for a fresh
     * [TaskInventoryLoadState.Loaded] or [TaskInventoryLoadState.Failed] transition for [targetId].
     * Cached terminal states already present before [requestRefresh] do not satisfy the wait.
     */
    suspend fun awaitFreshTaskInventoryState(
        taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>>,
        targetId: UUID,
        timeoutMs: Long = LOAD_TIMEOUT_MS,
        requestRefresh: () -> Unit,
    ): TaskInventoryLoadState? = coroutineScope {
        val stateBeforeRequest = taskInventoryStates.value[targetId]
        var sawRefresh = stateBeforeRequest == null || stateBeforeRequest is TaskInventoryLoadState.Loading
        val result = CompletableDeferred<TaskInventoryLoadState>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            taskInventoryStates.collect { states ->
                val state = states[targetId]
                if (!sawRefresh) {
                    if (state == null || state is TaskInventoryLoadState.Loading || state !== stateBeforeRequest) {
                        sawRefresh = true
                    }
                }
                if (sawRefresh && (state is TaskInventoryLoadState.Loaded || state is TaskInventoryLoadState.Failed)) {
                    val _ = result.complete(state)
                }
            }
        }
        try {
            requestRefresh()
            withTimeoutOrNull(timeoutMs) {
                result.await()
            }
        } finally {
            collector.cancel()
        }
    }
}

private fun taskItemIcon(assetType: Int): ImageVector = when (assetType) {
    0 -> LinkpointIcons.Inventory.Texture
    1 -> Icons.Filled.Audiotrack
    3 -> LinkpointIcons.World.LocationPlace
    5, 13 -> LinkpointIcons.Avatar.Outfit
    6, 49 -> LinkpointIcons.World.Object3d
    7 -> LinkpointIcons.Inventory.Notecard
    10 -> LinkpointIcons.Inventory.LslScript
    else -> LinkpointIcons.System.Sliders
}

/**
 * Dedicated Material 3 purchase preview modal shared by [WorldActionSheet] and [ObjectDetailsDialog].
 * Requests task inventory and live L$ balance on open, displays contained items with next-owner
 * permissions, blocks unaffordable purchases, and dispatches `ObjectBuy` via `buyObjectAsync`.
 */
@Composable
fun ObjectBuySheet(
    host: ViewerHost,
    hit: PickHit,
    props: ObjectInspectInfo,
    displayName: String,
    onDismiss: () -> Unit,
    onPurchased: (String) -> Unit,
    modifier: Modifier = Modifier,
    requestTaskInventory: (Long) -> Unit = { host.session.requestTaskInventory(it) },
) {
    val session = host.session
    val context = LocalContext.current
    val resources = context.resources
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val balance by session.balance.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val ledgerNotices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }
    val activeGrid = remember(host.prefs.gridKey, customGrids) {
        Grid.byKey(host.prefs.gridKey, customGrids)
    }
    val buyCurrencyUrl = remember(activeGrid.buyCurrencyUrl) {
        BuyLandModalDefaults.validatedHttpsUrl(activeGrid.buyCurrencyUrl)
    }
    val liveObj = session.scene.get(hit.obj.localId) ?: hit.obj
    val resolvedHit = resolveLinksetRootHit(session.scene, hit, liveObj)
    val obj = resolvedHit.obj
    // The inspected sale is bound to its original UUID, not a recycled local prim ID.
    val targetId = props.objectId

    var submitting by remember(obj.localId) { mutableStateOf(false) }
    var feedbackError by remember(obj.localId) { mutableStateOf<String?>(null) }
    var insufficientBalanceError by remember(obj.localId) { mutableStateOf(false) }
    var loadAttempt by remember(obj.localId, targetId) { mutableIntStateOf(0) }
    var loadedContents by remember(obj.localId, targetId) { mutableStateOf<List<TaskInventoryItem>?>(null) }
    var contentsError by remember(obj.localId, targetId) { mutableStateOf<String?>(null) }
    var balanceError by remember(obj.localId, targetId) { mutableStateOf<String?>(null) }
    var guardrailAcknowledged by remember(obj.localId, targetId, props.salePrice) { mutableStateOf(false) }
    var showGuardrailsDialog by remember(obj.localId, targetId) { mutableStateOf(false) }
    val contents = loadedContents

    LaunchedEffect(balance != null) {
        if (balance != null) balanceError = null
    }

    LaunchedEffect(obj.localId, targetId, loadAttempt) {
        loadedContents = null
        contentsError = null
        if (targetId == UUID(0L, 0L) || obj.fullId != targetId) {
            contentsError = resources.getString(R.string.world_object_buy_error_missing_id)
            return@LaunchedEffect
        }
        val freshState = try {
            ObjectBuySheetLogic.awaitFreshTaskInventoryState(
                taskInventoryStates = session.taskInventoryStates,
                targetId = targetId,
                timeoutMs = ObjectBuySheetLogic.LOAD_TIMEOUT_MS,
            ) {
                requestTaskInventory(obj.localId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            contentsError = e.toUserFacingError(context, fallbackResId = R.string.world_object_buy_error_contents_timeout)
            return@LaunchedEffect
        }
        when (freshState) {
            is TaskInventoryLoadState.Loaded -> {
                loadedContents = freshState.items
                contentsError = null
            }

            is TaskInventoryLoadState.Failed -> {
                loadedContents = null
                contentsError = freshState.reason.ifBlank {
                    resources.getString(R.string.world_object_buy_error_contents_timeout)
                }
            }

            else -> {
                loadedContents = null
                contentsError = resources.getString(R.string.world_object_buy_error_contents_timeout)
            }
        }
    }

    LaunchedEffect(obj.localId, loadAttempt) {
        balanceError = null
        try {
            session.refreshBalance()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (session.balance.value == null) {
                balanceError = e.toUserFacingError(context, fallbackResId = R.string.world_object_buy_error_balance_timeout)
            }
            return@LaunchedEffect
        }
        val loaded = withTimeoutOrNull(ObjectBuySheetLogic.LOAD_TIMEOUT_MS) {
            session.balance.first { it != null }
        }
        if (loaded == null) {
            balanceError = resources.getString(R.string.world_object_buy_error_balance_timeout)
        }
    }

    val price = props.salePrice.coerceAtLeast(0)
    val objectTitle = props.name.ifBlank { displayName }
    val guardrailEvaluation = remember(price, targetId, objectTitle, ledgerNotices, spendGuardrails) {
        LindenSpendGuardrailEvaluator.evaluate(
            amount = price,
            targetId = targetId,
            targetName = objectTitle,
            ledger = ledgerNotices,
            config = spendGuardrails,
        )
    }
    val remaining = ObjectBuySheetLogic.remainingBalance(balance, price)
    val unaffordable = ObjectBuySheetLogic.isUnaffordable(balance, price)
    val offerBuyLinden = ObjectBuySheetLogic.shouldOfferBuyLinden(
        unaffordable = unaffordable,
        insufficientBalanceError = insufficientBalanceError,
        buyCurrencyUrl = buyCurrencyUrl,
    )
    LaunchedEffect(balance, price) {
        if (!ObjectBuySheetLogic.isUnaffordable(balance, price)) {
            insufficientBalanceError = false
        }
    }
    val canConfirm = obj.fullId == targetId && ObjectBuySheetLogic.canConfirmPurchase(
        price = price,
        saleType = props.saleType,
        balance = balance,
        contentsLoaded = contents != null,
        submitting = submitting,
        guardrailBlocked = guardrailEvaluation.isHardBlocked,
        requiresGuardrailAck = guardrailEvaluation.requiresExplicitConfirmation,
        guardrailAcknowledged = guardrailAcknowledged,
    )
    val blockedReason = ObjectBuySheetLogic.confirmBlockedReason(
        price = price,
        saleType = props.saleType,
        balance = balance,
        contentsLoaded = contents != null,
        balanceError = balanceError,
        contentsError = contentsError,
    )
    val priceFormatted = LocaleFormatters.formatLinden(price, template = "L$%s")
    val balanceFormatted = balance?.let { LocaleFormatters.formatLinden(it, template = "L$%s") } ?: "—"
    val remainingFormatted = remaining?.let {
        LocaleFormatters.formatSignedLinden(it, spaceAfterSymbol = false)
    } ?: "—"

    ThemedCommerceConfirmationDialog(
        title = LocaleFormatters.isolateBidi(objectTitle),
        subtitle = "${stringResource(R.string.commerce_object_buy_sale_type, LocaleFormatters.isolateBidi(stringResource(formatSaleTypeLabel(props.saleType))))}$priceFormatted",
        onDismissRequest = onDismiss,
        canDismiss = !submitting,
        onDismissBlocked = {
            feedbackError = resources.getString(R.string.commerce_object_buy_processing)
        },
        closeTestTag = "object_buy_close",
        closeContentDescription = stringResource(R.string.commerce_object_buy_close_preview),
        paneTitleText = objectTitle,
        modifier = modifier.testTag("object_buy_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            // Itemized Amount, Current Balance, and Projected Balance ledger card
            CommerceLedgerBreakdownCard(
                amountLabel = stringResource(R.string.commerce_ledger_amount),
                amountValue = priceFormatted,
                amountTestTag = "object_buy_amount",
                amountIsError = unaffordable,
                currentBalanceLabel = stringResource(R.string.commerce_linden_payment_modal_current_balance),
                currentBalanceValue = balanceFormatted,
                currentBalanceTestTag = "object_buy_current_balance",
                projectedBalanceLabel = stringResource(R.string.commerce_ledger_projected_balance),
                projectedBalanceValue = remainingFormatted,
                projectedBalanceTestTag = "object_buy_projected_balance",
                projectedBalanceIsError = unaffordable,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("object_buy_balance_strip"),
                warningCallout = if (unaffordable) {
                    {
                        ObjectBuyInsufficientBalanceCallout(
                            priceFormatted = priceFormatted,
                            balanceFormatted = balanceFormatted,
                            offerBuyLinden = offerBuyLinden,
                            buyCurrencyUrl = buyCurrencyUrl,
                        )
                    }
                } else {
                    null
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow, MaterialTheme.shapes.small)
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp)
                    .testTag("object_buy_daily_spend_summary"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (spendGuardrails.dailyCapLinden > 0) {
                        stringResource(
                            R.string.commerce_spend_today_with_cap,
                            guardrailEvaluation.todayOutflowLinden,
                            spendGuardrails.dailyCapLinden,
                        )
                    } else {
                        stringResource(
                            R.string.commerce_spend_today_summary,
                            guardrailEvaluation.todayOutflowLinden,
                        )
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (guardrailEvaluation.exceedsDailyCap) cs.error else cs.onSurfaceVariant,
                )
            }

            // Middle Section: Contents preview
            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val countLabel = when {
                    contents != null -> pluralStringResource(R.plurals.commerce_object_buy_contents_count, contents.size, contents.size)
                    contentsError != null -> stringResource(R.string.commerce_object_buy_contents_unavailable)
                    else -> stringResource(R.string.commerce_object_buy_contents_loading)
                }
                Text(
                    text = countLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .linkpointHeading(),
                )

                ThemedHorizontalDivider()
                when {
                    contents == null && contentsError != null -> {
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                            borderColor = cs.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.cardPadding)
                                .linkpointAssertiveAlert()
                                .testTag("object_buy_contents_error"),
                        ) {
                            Column(
                                modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Warning,
                                        contentDescription = null,
                                        tint = cs.error,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = contentsError!!,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onErrorContainer,
                                    )
                                }
                                ThemedButton(
                                    onClick = { loadAttempt++ },
                                    border = LocalLinkpointLook.current.borderStroke(cs.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("object_buy_contents_retry"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(
                                        text = stringResource(R.string.action_retry),
                                        color = cs.primary,
                                    )
                                }
                            }
                        }
                    }

                    contents == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                        ) {
                            LinkpointLoadingState(
                                layout = LinkpointLoadingLayout.Inline,
                                size = 18.dp,
                                label = stringResource(R.string.commerce_object_buy_loading_contents),
                            )
                        }
                    }

                    contents.isEmpty() -> {
                        Text(
                            text = if (props.saleType == 3) {
                                stringResource(R.string.commerce_object_buy_no_contained_items)
                            } else {
                                stringResource(R.string.commerce_object_buy_no_extra_items)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                        )
                    }

                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            contents.forEachIndexed { index, item ->
                                ObjectBuyTaskItemRow(
                                    name = item.name,
                                    assetType = item.assetType,
                                    nextOwnerMask = item.nextOwnerMask,
                                )
                                if (index < contents.lastIndex) {
                                    ThemedHorizontalDivider()
                                }
                            }
                        }
                    }
                }
                ThemedHorizontalDivider()

                // Delivery Info Line
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = LocalLinkpointDensity.current.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Object,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    val deliveryFolderName = props.name.ifBlank { displayName }
                        .ifBlank { stringResource(R.string.commerce_object_buy_purchased_contents_folder) }
                    Text(
                        text = when (props.saleType) {
                            1 -> stringResource(R.string.commerce_object_buy_delivery_original)
                            3 -> stringResource(R.string.commerce_object_buy_delivery_contents, LocaleFormatters.isolateBidi(deliveryFolderName))
                            else -> stringResource(R.string.commerce_object_buy_delivery_received_items)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }

                if (balance == null && balanceError != null) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                        borderColor = cs.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = LocalLinkpointDensity.current.rowVerticalPadding)
                            .linkpointAssertiveAlert()
                            .testTag("object_buy_balance_error"),
                    ) {
                        Column(
                            modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Warning,
                                    contentDescription = null,
                                    tint = cs.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = balanceError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onErrorContainer,
                                )
                            }
                            ThemedButton(
                                onClick = { loadAttempt++ },
                                border = LocalLinkpointLook.current.borderStroke(cs.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("object_buy_balance_retry"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(
                                    text = stringResource(R.string.action_retry),
                                    color = cs.primary,
                                )
                            }
                        }
                    }
                }

                if (guardrailEvaluation.hasAnyAlert && !unaffordable) {
                    SpendGuardrailBanner(
                        evaluation = guardrailEvaluation,
                        paymentAmount = price,
                        acknowledged = guardrailAcknowledged,
                        onAcknowledgedChange = { guardrailAcknowledged = it },
                        bannerTestTag = "object_buy_guardrail_banner",
                        ackToggleTestTag = "object_buy_guardrail_ack_toggle",
                        modifier = Modifier.padding(top = LocalLinkpointDensity.current.rowVerticalPadding),
                        onAdjustGuardrails = { showGuardrailsDialog = true },
                        adjustGuardrailsTestTag = "object_buy_guardrail_adjust_button",
                    )
                }

                feedbackError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.error,
                        modifier = Modifier
                            .padding(top = LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .linkpointPoliteStatus(),
                    )
                    if (!unaffordable && offerBuyLinden && buyCurrencyUrl != null) {
                        ThemedButton(
                            onClick = { launchValidatedHttpsUrl(context, buyCurrencyUrl) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("object_buy_buy_l_button"),
                        ) {
                            Text(stringResource(R.string.commerce_linden_payment_modal_buy_l))
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = LinkpointIcons.Action.OpenExternal,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Bottom Footer Bar
            blockedReason?.let { reason ->
                Text(
                    text = reason.asString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.sectionSpacing, top = 2.dp, bottom = 4.dp)
                        .linkpointPoliteStatus()
                        .testTag("object_buy_confirm_guard_reason"),
                )
            }
            AdaptiveActionButtonGroup(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = onDismiss,
                    enabled = !submitting,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("object_buy_cancel"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.commerce_object_buy_cancel))
                }
                ThemedButton(
                    onClick = {
                        if (!canConfirm) return@ThemedButton
                        submitting = true
                        feedbackError = null
                        insufficientBalanceError = false
                        scope.launch {
                            try {
                                when (
                                    val result = session.buyObjectAsync(
                                        localId = obj.localId,
                                        saleType = props.saleType,
                                        salePrice = price,
                                        objectName = props.name.ifBlank { displayName },
                                        objectId = targetId,
                                    )
                                ) {
                                    is BuyObjectResult.Sent -> {
                                        val _ = host.shoppingWishlistController.onVendorPurchased(
                                            vendorObjectId = targetId.toString(),
                                            objectName = objectTitle,
                                            salePrice = price,
                                        )
                                        onPurchased(
                                            resources.getString(
                                                R.string.commerce_object_buy_purchased,
                                                LocaleFormatters.isolateBidi(objectTitle),
                                                priceFormatted,
                                            ),
                                        )
                                        onDismiss()
                                    }

                                    is BuyObjectResult.InsufficientBalance -> {
                                        insufficientBalanceError = true
                                        feedbackError = resources.getString(
                                            R.string.commerce_object_buy_insufficient_balance_short,
                                            result.balance,
                                            result.price,
                                        )
                                    }

                                    is BuyObjectResult.InvalidSale -> {
                                        feedbackError = result.formatLocalized(context)
                                    }

                                    is BuyObjectResult.BlockedByRlva -> {
                                        feedbackError = result.typedReason.formatLocalized(context)
                                    }

                                    BuyObjectResult.Disconnected -> {
                                        feedbackError = resources.getString(R.string.commerce_object_buy_disconnected)
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                feedbackError = e.toUserFacingError(context, fallbackResId = R.string.commerce_object_buy_failed)
                            } finally {
                                submitting = false
                            }
                        }
                    },
                    enabled = canConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                    ),
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("object_buy_confirm"),
                ) {
                    Text(
                        if (submitting) {
                            stringResource(R.string.commerce_object_buy_processing)
                        } else {
                            stringResource(R.string.commerce_object_buy_confirm, priceFormatted)
                        },
                    )
                }
            }
        }
    }

    if (showGuardrailsDialog) {
        SpendGuardrailsConfigDialog(
            host = host,
            initialConfig = spendGuardrails,
            onDismiss = { showGuardrailsDialog = false },
            onSave = { updated ->
                host.updateLindenSpendGuardrails(updated)
                guardrailAcknowledged = false
                showGuardrailsDialog = false
            },
        )
    }
}

@Composable
private fun ObjectBuyTaskItemRow(
    name: String,
    assetType: Int,
    nextOwnerMask: Long,
) {
    val cs = MaterialTheme.colorScheme
    val typeLabel = InventoryActionLogic.assetTypeLabel(assetType, LocalContext.current)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainerHigh,
            useDefaultBorder = false,
            modifier = Modifier.size(32.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = taskItemIcon(assetType),
                    contentDescription = typeLabel,
                    tint = cs.secondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$typeLabel · " +
                    ObjectBuySheetLogic.formatNextOwnerPerms(
                        mask = nextOwnerMask,
                        copyLabel = stringResource(R.string.upload_perm_copy),
                        modifyLabel = stringResource(R.string.upload_perm_modify),
                        transferLabel = stringResource(R.string.upload_perm_transfer),
                        noTransferLabel = stringResource(
                            R.string.commerce_object_buy_perm_no_transfer,
                        ),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ObjectBuyInsufficientBalanceCallout(
    priceFormatted: String,
    balanceFormatted: String,
    offerBuyLinden: Boolean,
    buyCurrencyUrl: String?,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.errorContainer,
        border = LocalLinkpointLook.current.borderStroke(color = cs.error),
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("object_buy_insufficient_balance"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(
                    R.string.commerce_object_buy_insufficient_balance,
                    priceFormatted,
                    balanceFormatted,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onErrorContainer,
            )
            if (offerBuyLinden && buyCurrencyUrl != null) {
                ThemedButton(
                    onClick = {
                        val _ = launchValidatedHttpsUrl(context, buyCurrencyUrl)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("object_buy_buy_l_button"),
                ) {
                    Text(stringResource(R.string.commerce_linden_payment_modal_buy_l))
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
