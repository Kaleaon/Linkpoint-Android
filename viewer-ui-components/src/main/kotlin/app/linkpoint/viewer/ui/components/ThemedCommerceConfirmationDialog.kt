package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.rememberWindowWidthDp
import java.util.Locale
/**
 * Pure, JVM-testable contract helpers for [ThemedCommerceConfirmationDialog] matching the
 * canonical `commerce-confirmation-modal` archetype (`backdropTap: false`, `swipeDownOnPhone: false`,
 * `escapeKey: true`, `2.dp` warning top border, and responsive phone / `440.dp` tablet / `460.dp`
 * desktop widths).
 */
object CommerceConfirmationDialogDefaults {
    val PHONE_HORIZONTAL_MARGIN: Dp = 24.dp
    val MIN_PHONE_DIALOG_WIDTH: Dp = 280.dp
    val TABLET_MIN_WIDTH: Dp = 600.dp
    val DESKTOP_MIN_WIDTH: Dp = 840.dp
    val TABLET_MAX_WIDTH: Dp = 440.dp
    val DESKTOP_MAX_WIDTH: Dp = 460.dp
    val TOP_WARNING_BORDER_HEIGHT: Dp = 2.dp

    const val WARNING_BORDER_TEST_TAG: String = "commerce_dialog_warning_border"
    const val WARNING_ICON_TEST_TAG: String = "commerce_dialog_warning_icon"

    /**
     * Enforces explicit confirmation for irreversible Linden Dollar commerce flows:
     * backdrop taps never dismiss (`dismissOnClickOutside = false`), while system Back and
     * keyboard Escape remain enabled whenever [canDismiss] is true.
     */
    fun dialogProperties(canDismiss: Boolean = true): DialogProperties = DialogProperties(
        usePlatformDefaultWidth = false,
        dismissOnClickOutside = false,
        dismissOnBackPress = canDismiss,
        decorFitsSystemWindows = false,
    )

    /**
     * Computes adaptive dialog width from [windowWidthDp]:
     * - Phones (`< 600.dp`): full viewport width minus `24.dp` margin (clamped to >= `280.dp`).
     * - Tablets (`600.dp..839.dp`): centered dialog capped at `440.dp`.
     * - Desktops (`>= 840.dp`): centered dialog capped at `460.dp`.
     */
    fun adaptiveMaxWidth(windowWidthDp: Dp): Dp = when {
        windowWidthDp <= 0.dp -> TABLET_MAX_WIDTH
        windowWidthDp >= DESKTOP_MIN_WIDTH -> DESKTOP_MAX_WIDTH
        windowWidthDp >= TABLET_MIN_WIDTH -> TABLET_MAX_WIDTH
        else -> (windowWidthDp - PHONE_HORIZONTAL_MARGIN).coerceAtLeast(MIN_PHONE_DIALOG_WIDTH)
    }

    /** Formats a signed L$ integer using [formatNumber], preserving `-L$ X` for negative balances. */
    fun formatSignedLinden(
        amount: Int,
        locale: Locale = Locale.getDefault(),
        formatNumber: (Int) -> String = { LocaleFormatters.formatInteger(it, locale) },
    ): String {
        val raw = if (amount < 0) {
            "-L$ ${formatNumber(-amount)}"
        } else {
            "L$ ${formatNumber(amount)}"
        }
        return LocaleFormatters.isolateLtr(raw, locale)
    }
}

/**
 * Shared confirmation dialog shell for all four irreversible Linden Dollar commerce flows
 * (`BuyLandModal`, `SellLandModal`, `LindenPaymentModal`, and `ObjectBuySheet`).
 *
 * Wraps [ThemedDialog] with:
 * - `dismissOnClickOutside = false` and `dismissOnBackPress = canDismiss`
 * - `LocalLinkpoint.current.warn` accent chrome, a `2.dp` top warning border, and a
 *   warning-tinted header icon
 * - Adaptive width via [rememberWindowWidthDp] (full width minus `24.dp` on phones, `440.dp` on
 *   tablets, `460.dp` on desktops)
 */
@Composable
fun ThemedCommerceConfirmationDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showCloseButton: Boolean = true,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    headerActions: (@Composable () -> Unit)? = null,
    scrollableBody: Boolean = true,
    equalWidthButtons: Boolean = false,
    maxHeight: Dp = 680.dp,
    paneTitleText: String = title,
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    dismissOnBackPress: Boolean = canDismiss,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    dismissButton: (@Composable RowScope.() -> Unit)? = null,
    confirmButton: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val windowWidthDp = rememberWindowWidthDp()
    val adaptiveMaxWidth = CommerceConfirmationDialogDefaults.adaptiveMaxWidth(windowWidthDp)
    val properties = CommerceConfirmationDialogDefaults.dialogProperties(canDismiss = dismissOnBackPress)

    ThemedDialog(
        title = title,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        subtitle = subtitle,
        accentColor = lp.warn,
        showCloseButton = showCloseButton,
        closeTestTag = closeTestTag,
        closeContentDescription = closeContentDescription,
        headerActions = headerActions,
        scrollableBody = scrollableBody,
        equalWidthButtons = equalWidthButtons,
        maxWidth = adaptiveMaxWidth,
        maxHeight = maxHeight,
        widthFraction = 1f,
        paneTitleText = paneTitleText,
        properties = properties,
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        topAccentBarHeight = CommerceConfirmationDialogDefaults.TOP_WARNING_BORDER_HEIGHT,
        topAccentBarTestTag = CommerceConfirmationDialogDefaults.WARNING_BORDER_TEST_TAG,
        leadingHeaderContent = {
            val badgeLook = LocalLinkpointLook.current
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = cs.surfaceContainerHigh,
                border = LocalLinkpointLook.current.borderStroke(color = lp.warn, width = badgeLook.controlBorderWidth.coerceAtLeast(1.dp)),
                modifier = Modifier
                    .size(30.dp)
                    .testTag(CommerceConfirmationDialogDefaults.WARNING_ICON_TEST_TAG),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = lp.warn,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        dismissButton = dismissButton,
        confirmButton = confirmButton,
        content = content,
    )
}

/**
 * Shared itemized ledger breakdown card rendered inside [ThemedCommerceConfirmationDialog]
 * showing Amount, Current Balance, and Projected Balance rows plus an optional warning callout.
 */
@Composable
fun CommerceLedgerBreakdownCard(
    amountValue: String,
    currentBalanceValue: String,
    projectedBalanceValue: String,
    modifier: Modifier = Modifier,
    amountLabel: String = viewerStringResource("commerce_ledger_amount", "Amount"),
    currentBalanceLabel: String = viewerStringResource("commerce_linden_payment_modal_current_balance", "Current Balance"),
    projectedBalanceLabel: String = viewerStringResource("commerce_ledger_projected_balance", "Projected Balance"),
    amountTestTag: String? = null,
    currentBalanceTestTag: String? = null,
    projectedBalanceTestTag: String? = null,
    amountIsError: Boolean = false,
    currentBalanceIsError: Boolean = false,
    projectedBalanceIsError: Boolean = false,
    currentBalanceTrailingAction: (@Composable () -> Unit)? = null,
    warningCallout: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = amountLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(
                    text = amountValue,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (amountIsError) contentCs.error else contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (amountTestTag != null) Modifier.testTag(amountTestTag) else Modifier,
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            if (currentBalanceTrailingAction != null) {
                ThemedSectionHeaderRow(
                    titleContent = {
                        Column {
                            Text(
                                text = currentBalanceLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurfaceVariant,
                            )
                            Text(
                                text = currentBalanceValue,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (currentBalanceIsError) contentCs.error else contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (currentBalanceTestTag != null) {
                                    Modifier.testTag(currentBalanceTestTag)
                                } else {
                                    Modifier
                                },
                            )
                        }
                    },
                    horizontalSpacing = LocalLinkpointDensity.current.itemSpacing,
                    trailingAction = currentBalanceTrailingAction,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = currentBalanceLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                    Text(
                        text = currentBalanceValue,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (currentBalanceIsError) contentCs.error else contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (currentBalanceTestTag != null) {
                            Modifier.testTag(currentBalanceTestTag)
                        } else {
                            Modifier
                        },
                    )
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = projectedBalanceLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(
                    text = projectedBalanceValue,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (projectedBalanceIsError) contentCs.error else contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (projectedBalanceTestTag != null) {
                        Modifier.testTag(projectedBalanceTestTag)
                    } else {
                        Modifier
                    },
                )
            }

            if (warningCallout != null) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                warningCallout()
            }
        }
    }
}
