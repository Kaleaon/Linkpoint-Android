package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch

@Composable
fun AccountMaturitySettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == app.linkpoint.core.model.ConnectionState.CONNECTED
    val maturityState by host.session.accountMaturity.collectAsStateWithLifecycle()
    val cachedMaturityCode by host.lastSyncedMaturityRating.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmationMessage by remember { mutableStateOf<String?>(null) }

    val fallbackCached = remember(cachedMaturityCode) {
        app.linkpoint.core.model.MaturityRating.fromWire(cachedMaturityCode)
    }
    val displayCurrent = maturityState.current ?: fallbackCached
    val maxAllowed = maturityState.maxAllowed

    val currentLabel = displayCurrent?.let { stringResource(maturityRatingLabelResId(it)) }
    val maxLabel = maxAllowed?.let { stringResource(maturityRatingLabelResId(it)) }
    val subtitle = when {
        currentLabel != null && maxLabel != null ->
            viewerStringResource("settings_maturity_subtitle_current_max", "%1\$s · Eligible up to %2\$s", currentLabel, maxLabel)

        currentLabel != null ->
            viewerStringResource("settings_maturity_subtitle_current_only", "Active: %1\$s", currentLabel)

        else ->
            viewerStringResource("settings_maturity_subtitle_unavailable", "Unavailable on this grid")
    }

    val syncedTemplate = viewerStringResource("settings_maturity_synced", "Account maturity synced to %1\$s.", "%1\$s")
    val generalLabel = viewerStringResource("settings_maturity_option_general", "General")
    val moderateLabel = viewerStringResource("settings_maturity_option_moderate", "Moderate")
    val adultLabel = viewerStringResource("settings_maturity_option_adult", "Adult")

    ThemedToolPanel(
        title = viewerStringResource("settings_maturity_title", "Account maturity"),
        subtitle = subtitle,
        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, presetGroup, cs, lp),
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_MATURITY_PANEL_KEY),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            for (rating in app.linkpoint.core.model.MaturityRating.entries) {
                val permitted = maxAllowed != null && rating.level <= maxAllowed.level
                val rowEnabled = isConnected && maturityState.canUpdate && !maturityState.updating && permitted
                val optionLabel = when (rating) {
                    app.linkpoint.core.model.MaturityRating.GENERAL -> generalLabel
                    app.linkpoint.core.model.MaturityRating.MODERATE -> moderateLabel
                    app.linkpoint.core.model.MaturityRating.ADULT -> adultLabel
                }
                val summary = if (maxAllowed != null && !permitted && maxLabel != null) {
                    viewerStringResource("settings_maturity_ineligible", "Unavailable for this account (eligible up to %1\$s).", maxLabel)
                } else {
                    when (rating) {
                        app.linkpoint.core.model.MaturityRating.GENERAL ->
                            viewerStringResource("settings_maturity_desc_general", "General-rated regions, parcels, and search results only.")

                        app.linkpoint.core.model.MaturityRating.MODERATE ->
                            viewerStringResource("settings_maturity_desc_moderate", "General and Moderate regions, events, and search results.")

                        app.linkpoint.core.model.MaturityRating.ADULT ->
                            viewerStringResource("settings_maturity_desc_adult", "General, Moderate, and Adult regions and search results.")
                    }
                }
                ThemedRadioRow(
                    title = optionLabel,
                    summary = summary,
                    selected = displayCurrent == rating,
                    enabled = rowEnabled,
                    onClick = {
                        if (displayCurrent == rating || !rowEnabled) return@ThemedRadioRow
                        confirmationMessage = null
                        scope.launch {
                            val result = host.updateAccountMaturity(rating)
                            result.onSuccess { confirmed ->
                                val confirmedLabel = when (confirmed) {
                                    app.linkpoint.core.model.MaturityRating.GENERAL -> generalLabel
                                    app.linkpoint.core.model.MaturityRating.MODERATE -> moderateLabel
                                    app.linkpoint.core.model.MaturityRating.ADULT -> adultLabel
                                }
                                confirmationMessage = syncedTemplate.replace("%1\$s", confirmedLabel)
                            }
                        }
                    },
                    modifier = Modifier.testTag("settings_maturity_option_${rating.name.lowercase()}"),
                )
            }
        }

        if (maturityState.updating) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("settings_maturity_syncing", "Syncing account maturity with grid…"),
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_maturity_syncing"),
            )
        } else if (maturityState.lastErrorReason != null) {
            val errorText = maturityState.lastErrorReason?.formatLocalized().orEmpty()
            ThemedInlineStatusBanner(
                message = viewerStringResource("settings_maturity_sync_failed", "Could not update account maturity: %1\$s", errorText),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("settings_maturity_error"),
            )
        } else if (!confirmationMessage.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = confirmationMessage.orEmpty(),
                tone = StatusBadgeTone.PRIMARY,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_maturity_confirmed"),
            )
        }

        if (!isConnected) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("settings_maturity_notice_disconnected", "Connect to a grid to view or update your server-synced account maturity rating."),
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = null,
                modifier = Modifier.testTag("settings_maturity_notice"),
            )
        } else if (!maturityState.canUpdate || maxAllowed == null) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("settings_maturity_notice_unsupported", "This grid did not advertise maturity preference controls. Rating changes are unavailable here."),
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = null,
                modifier = Modifier.testTag("settings_maturity_notice"),
            )
        }
    }
}
