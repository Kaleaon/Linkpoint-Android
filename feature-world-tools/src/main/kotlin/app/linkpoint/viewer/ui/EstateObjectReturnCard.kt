package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EstateObjectReturnCard(
    targetInput: String,
    scriptedOnly: Boolean,
    othersLandOnly: Boolean,
    allEstateRegions: Boolean,
    canEdit: Boolean,
    hasResolvedTarget: Boolean,
    worldInput: WorldInputController,
    onTargetInputChange: (String) -> Unit,
    onChooseResident: () -> Unit,
    onScriptedOnlyChange: (Boolean) -> Unit,
    onOthersLandOnlyChange: (Boolean) -> Unit,
    onAllEstateRegionsChange: (Boolean) -> Unit,
    onReturnClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_OBJECT_RETURN))
    }
    val activeReturnOptions = listOf(scriptedOnly, othersLandOnly, allEstateRegions).count { it }
    ThemedAccordionSection(
        title = stringResource(ViewerResourceBridge.stringResByName("settings_estate_admin_debug_return_title", "Object Return")),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = 3,
        activeCount = activeReturnOptions,
        hasActiveOverride = hasResolvedTarget,
        isDanger = isParcelEstateDangerSection(ParcelEstateSectionIds.ESTATE_OBJECT_RETURN),
        modifier = Modifier.testTag("estate_object_return_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("estate_debug_object_return_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                modifier = Modifier.padding(contentPadding),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedTextField(
                        value = targetInput,
                        onValueChange = onTargetInputChange,
                        label = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_target_label)) },
                        singleLine = true,
                        enabled = canEdit,
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(worldInput)
                            .testTag("estate_debug_return_target_input"),
                    )
                    ThemedButton(
                        onClick = onChooseResident,
                        enabled = canEdit,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("estate_debug_return_choose_btn"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_choose))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    EstateSwitchRow(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_scripts_only),
                        checked = scriptedOnly,
                        enabled = canEdit,
                        testTag = "estate_debug_return_scripts_only",
                        onCheckedChange = onScriptedOnlyChange,
                    )
                    EstateSwitchRow(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_others_land),
                        checked = othersLandOnly,
                        enabled = canEdit,
                        testTag = "estate_debug_return_others_land",
                        onCheckedChange = onOthersLandOnlyChange,
                    )
                    EstateSwitchRow(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_all_estate),
                        checked = allEstateRegions,
                        enabled = canEdit,
                        testTag = "estate_debug_return_all_estate",
                        onCheckedChange = onAllEstateRegionsChange,
                    )
                }
                ThemedButton(
                    onClick = onReturnClick,
                    enabled = canEdit && hasResolvedTarget,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_debug_return_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_btn))
                }
            }
        }
    }
}
