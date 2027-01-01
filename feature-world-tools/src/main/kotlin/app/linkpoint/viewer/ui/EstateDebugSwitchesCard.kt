package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EstateDebugSwitchesCard(
    disableScripts: Boolean,
    disableCollisions: Boolean,
    disablePhysics: Boolean,
    canEdit: Boolean,
    onDisableScriptsChange: (Boolean) -> Unit,
    onDisableCollisionsChange: (Boolean) -> Unit,
    onDisablePhysicsChange: (Boolean) -> Unit,
    onApply: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_DEBUG_SWITCHES))
    }
    val activeDebugCount = listOf(disableScripts, disableCollisions, disablePhysics).count { it }
    ThemedAccordionSection(
        title = stringResource(EstateAdminTab.DEBUG.labelRes),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = 3,
        activeCount = activeDebugCount,
        isDanger = isParcelEstateDangerSection(ParcelEstateSectionIds.ESTATE_DEBUG_SWITCHES),
        modifier = Modifier.testTag("estate_debug_switches_accordion"),
        containerModifier = Modifier.fillMaxWidth(),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                modifier = Modifier.padding(contentPadding),
            ) {
                EstateSwitchRow(
                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_disable_scripts),
                    checked = disableScripts,
                    enabled = canEdit,
                    testTag = "estate_debug_disable_scripts",
                    onCheckedChange = onDisableScriptsChange,
                )
                EstateSwitchRow(
                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_disable_collisions),
                    checked = disableCollisions,
                    enabled = canEdit,
                    testTag = "estate_debug_disable_collisions",
                    onCheckedChange = onDisableCollisionsChange,
                )
                EstateSwitchRow(
                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_disable_physics),
                    checked = disablePhysics,
                    enabled = canEdit,
                    testTag = "estate_debug_disable_physics",
                    onCheckedChange = onDisablePhysicsChange,
                )
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedButton(
                    onClick = onApply,
                    enabled = canEdit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_debug_apply_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_apply))
                }
            }
        }
    }
}
