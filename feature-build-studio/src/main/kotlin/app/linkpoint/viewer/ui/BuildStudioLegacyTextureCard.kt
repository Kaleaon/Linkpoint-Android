package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID

@Composable
fun BuildStudioLegacyTextureCard(
    worldInput: WorldInputController?,
    supportsUploadPromotion: Boolean,
    enabled: Boolean = true,
    supportsInventoryBrowse: Boolean,
    canOpenLocalTexturePicker: Boolean,
    canRevertLocalTexture: Boolean,
    texUuidStr: String,
    pickedLegacyTexName: String?,
    assetDisplayNames: Map<UUID, String>,
    localTextureEntries: List<app.linkpoint.core.image.LocalTextureEntry>,
    showLegacyManualUuid: Boolean,
    legacyTexUuidError: String?,
    onToggleManualUuid: () -> Unit,
    onManualUuidChange: (String) -> Unit,
    onBrowseInventory: () -> Unit,
    onOpenLocalTexturePicker: () -> Unit,
    onPromoteLocalTexture: (UUID) -> Unit,
    onRevertLocalTexture: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val parsedLegacyUuid =
        remember(texUuidStr) {
            BuildStudioTextureLogic.parseRequiredUuid(texUuidStr)
        }
    val isLocalLegacyTexture =
        remember(parsedLegacyUuid) {
            parsedLegacyUuid != null && LocalTextureRegistry.isLocalTextureId(parsedLegacyUuid)
        }
    val activeLocalEntry =
        remember(parsedLegacyUuid, localTextureEntries) {
            parsedLegacyUuid?.let { id -> localTextureEntries.firstOrNull { it.id == id } }
        }
    val resolvedLegacyName =
        remember(assetDisplayNames, parsedLegacyUuid, pickedLegacyTexName, activeLocalEntry) {
            activeLocalEntry?.displayName
                ?: pickedLegacyTexName
                ?: BuildStudioTextureLogic.resolveAssetDisplayName(
                    assetDisplayNames,
                    parsedLegacyUuid,
                )
        }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        borderColor = if (isLocalLegacyTexture) cs.tertiary else null,
        modifier = Modifier.fillMaxWidth().testTag("build_legacy_texture_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointLook.current.densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Texture,
                    contentDescription = null,
                    tint = if (isLocalLegacyTexture) contentCs.tertiary else contentCs.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text =
                        resolvedLegacyName
                            ?: if (texUuidStr.isBlank()) {
                                viewerStringResource("world_build_studio_no_asset_selected", "None selected")
                            } else {
                                viewerStringResource("world_build_studio_custom_uuid", "Custom UUID")
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("build_legacy_tex_name"),
                    )
                    ThemedButton(
                        onClick = onToggleManualUuid,
                        variant = ThemedButtonVariant.TEXT,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_legacy_manual_uuid_toggle"),
                    ) {
                        Text(
                            stringResource(
                                if (showLegacyManualUuid) {
                                    ViewerResourceBridge.stringResByName("world_build_studio_hide_uuid", "Hide UUID")
                                } else {
                                    ViewerResourceBridge.stringResByName("world_build_studio_manual_uuid", "Manual UUID")
                                },
                            ),
                        )
                    }
                }
            }

            if (supportsInventoryBrowse || canOpenLocalTexturePicker) {
                AdaptiveActionButtonGroup(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { buttonModifier ->
                    if (supportsInventoryBrowse) {
                        ThemedButton(
                            enabled = enabled,
                            onClick = onBrowseInventory,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = buttonModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_legacy_tex_browse"),
                        ) {
                            Text(viewerStringResource("world_build_studio_browse", "Browse"))
                        }
                    }
                    if (canOpenLocalTexturePicker) {
                        ThemedButton(
                            enabled = enabled,
                            onClick = onOpenLocalTexturePicker,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = buttonModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_legacy_tex_local"),
                        ) {
                            Text(viewerStringResource("world_build_studio_local_texture", "Local Texture"))
                        }
                    }
                }
            }

            if (isLocalLegacyTexture && parsedLegacyUuid != null) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource("world_build_studio_local_texture_badge", "Local Preview · L\$0"),
                    tone = StatusBadgeTone.WARNING,
                    icon = null,
                    textStyle = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag("build_local_tex_banner"),
                    bottomAction = if (supportsUploadPromotion || canRevertLocalTexture) {
                        {
                            val localTextureActions = buildList {
                                if (supportsUploadPromotion) {
                                    add(
                                        AdaptiveCardButtonAction(
                                            label = viewerStringResource("world_build_studio_local_texture_upload", "Upload Texture"),
                                            onClick = { onPromoteLocalTexture(parsedLegacyUuid) },
                                            icon = LinkpointIcons.System.CloudUpload,
                                            testTag = "build_local_tex_upload",
                                        ),
                                    )
                                }
                                if (canRevertLocalTexture) {
                                    add(
                                        AdaptiveCardButtonAction(
                                            label = viewerStringResource("world_build_studio_local_texture_revert", "Revert"),
                                            onClick = onRevertLocalTexture,
                                            enabled = enabled,
                                            variant = ThemedButtonVariant.OUTLINED,
                                            icon = LinkpointIcons.Action.ResetUndo,
                                            weight = null,
                                            testTag = "build_local_tex_revert",
                                        ),
                                    )
                                }
                            }
                            AdaptiveCardActionBar(
                                actions = localTextureActions,
                                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                            )
                        }
                    } else {
                        null
                    },
                )
            }

            if (showLegacyManualUuid || legacyTexUuidError != null) {
                ThemedTextField(
                    value = texUuidStr,
                    onValueChange = onManualUuidChange,
                    enabled = enabled,
                    label = {
                        Text(
                            viewerStringResource("world_build_studio_texture_uuid", "Texture UUID"),
                        )
                    },
                    isError = legacyTexUuidError != null,
                    errorMessage = legacyTexUuidError,
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                        .testTag("build_legacy_tex_uuid"),
                )
            }
        }
    }
}
