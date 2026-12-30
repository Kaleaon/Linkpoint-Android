package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID

@Composable
fun BuildStudioTargetFaceSelector(
    faceIdx: Int,
    faceCount: Int,
    onFaceSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(viewerStringResource("world_build_section_target_face", "Target Face"))
        Text(
            text =
            if (faceIdx < 0) {
                viewerStringResource("world_build_studio_all_faces_count", "All Faces (%1\$d)", faceCount)
            } else {
                viewerStringResource("world_build_studio_face_selected", "Face F%1\$d", faceIdx)
            },
            style = MaterialTheme.typography.labelSmall,
            color = cs.primary,
            modifier = Modifier.testTag("build_target_face_summary"),
        )
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedChip(
            selected = faceIdx < 0,
            onClick = { onFaceSelect(-1) },
            label = { Text(viewerStringResource(ViewerHostStringKey.WORLD_BUILD_STUDIO_ALL_FACES)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_face_all"),
        )
        for (f in 0 until faceCount) {
            ThemedChip(
                selected = faceIdx == f,
                onClick = { onFaceSelect(f) },
                label = { Text(viewerStringResource("world_build_studio_f", "F%1\$s", f)) },
                modifier =
                Modifier
                    .defaultMinSize(
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                    ).testTag("build_face_$f"),
            )
        }
    }
}

@Composable
fun BuildStudioEditLinkedBar(
    liveSelectedObject: SimObject,
    linksetMembers: List<SimObject>,
    editLinkedEnabled: Boolean,
    onToggleEditLinked: (Boolean) -> Unit,
    onSelectObject: (SimObject) -> Unit,
    activePartName: String = "#${liveSelectedObject.localId}",
    outlinerExpanded: Boolean = false,
    onToggleOutlinerExpanded: () -> Unit = {},
    outlinerContent: @Composable () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val activePartIndex =
        linksetMembers
            .indexOfFirst { it.localId == liveSelectedObject.localId }
            .coerceAtLeast(0)
    val partBadgeText =
        if (activePartIndex == 0) {
            viewerStringResource("world_build_studio_part_root_badge", "Root (1 of %1\$d)", linksetMembers.size)
        } else {
            viewerStringResource(
                "world_build_studio_part_child_badge",
                "Child %1\$d of %2\$d",
                activePartIndex + 1,
                linksetMembers.size,
            )
        }
    val toggleCd = stringResource(
        if (outlinerExpanded) {
            ViewerResourceBridge.stringResByName("world_inspector_linkset_toggle_collapse_cd", "Collapse linkset parts")
        } else {
            ViewerResourceBridge.stringResByName("world_inspector_linkset_toggle_expand_cd", "Expand linkset parts")
        },
    )
    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        shape = LocalLinkpointLook.current.tileShape,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().testTag("build_edit_linked_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = densityTokens.microSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        ) {
            ThemedSwitchRow(
                title = viewerStringResource("world_build_studio_edit_linked", "Edit linked"),
                checked = editLinkedEnabled,
                onCheckedChange = onToggleEditLinked,
                modifier = Modifier.testTag("build_edit_linked_toggle"),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = densityTokens.microSpacing),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (editLinkedEnabled) {
                    ThemedFilledTonalIconButton(
                        onClick = {
                            val prevIndex = (activePartIndex - 1 + linksetMembers.size) % linksetMembers.size
                            onSelectObject(linksetMembers[prevIndex])
                        },
                        modifier = Modifier.testTag("build_edit_linked_prev"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronLeft,
                            contentDescription = viewerStringResource("world_build_studio_prev_part", "Previous part"),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("build_edit_linked_summary"),
                ) {
                    ThemedSurface(
                        onClick = onToggleOutlinerExpanded,
                        containerColor = contentCs.surfaceContainerHigh,
                        useDefaultBorder = true,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                role = Role.Button
                                contentDescription = toggleCd
                            }
                            .testTag("build_edit_linked_badge"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    vertical = densityTokens.microSpacing,
                                ),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = activePartName,
                                style = MaterialTheme.typography.labelLarge,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = "·",
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurfaceVariant,
                            )
                            Text(
                                text = partBadgeText,
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = if (outlinerExpanded) {
                                    LinkpointIcons.Nav.ChevronUp
                                } else {
                                    LinkpointIcons.Nav.ChevronDown
                                },
                                contentDescription = null,
                                tint = contentCs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (editLinkedEnabled) {
                    ThemedFilledTonalIconButton(
                        onClick = {
                            val nextIndex = (activePartIndex + 1) % linksetMembers.size
                            onSelectObject(linksetMembers[nextIndex])
                        },
                        modifier = Modifier.testTag("build_edit_linked_next"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = viewerStringResource("world_build_studio_next_part", "Next part"),
                        )
                    }
                }
            }
            if (outlinerExpanded) {
                outlinerContent()
            }
        }
    }
}

@Composable
fun BuildStudioObjectNameDescSection(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    name: String,
    desc: String,
    isConnected: Boolean = backend.canMutate,
    host: ViewerHost? = null,
    onNameChange: (String) -> Unit,
    onDescChange: (String) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onMetadataSaved: (String, String) -> Unit = { _, _ -> },
) {
    val resources = LocalContext.current.resources
    ThemedTextField(
        value = name,
        onValueChange = { onNameChange(it.take(63)) },
        label = { Text(viewerStringResource("world_build_studio_name", "Name")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier),
    )
    ThemedTextField(
        value = desc,
        onValueChange = { onDescChange(it.take(127)) },
        label = { Text(viewerStringResource("world_build_studio_description", "Description")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier),
    )
    ThemedButton(
        enabled = isConnected,
        onClick = {
            if (backend.renameObject(selectedObject.localId, name, desc, onError = { onStatus(it, true) })) {
                onMetadataSaved(name, desc)
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_saved_object_info", "Saved object info")), false)
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_meta"),
        variant = ThemedButtonVariant.OUTLINED,
    ) { Text(viewerStringResource("world_build_studio_update_name_description", "Update Name & Description")) }
}

@Composable
fun BuildStudioQuickPermissionsSection(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean = backend.canMutate,
    host: ViewerHost? = null,
    onSelectTab: (BuildStudioTab) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    ThemedHorizontalDivider()
    val ownerMask = inspectInfo?.ownerMask ?: ObjectPermissionsLogic.PERM_ALL
    val curNextMask =
        inspectInfo?.nextOwnerMask
            ?: (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(viewerStringResource("world_build_studio_quick_permissions", "Quick Permissions"))
        Text(
            text = viewerStringResource("world_build_studio_perms_next_owner", "Next Owner"),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
    val quickToggle: (Long) -> Unit = { bit ->
        val toggled =
            if ((curNextMask and bit) != 0L) {
                (curNextMask and bit.inv())
            } else {
                (curNextMask or bit)
            }
        val sanitized =
            ObjectPermissionsLogic.sanitizeNextOwnerMask(
                ownerMask = ownerMask,
                desiredNextOwnerMask = toggled,
                toggledBit = bit,
            )
        if (backend.setObjectPermissionMask(
                localId = selectedObject.localId,
                field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                newMask = sanitized,
                previousMask = curNextMask,
                onError = { onStatus(it, true) },
            )
        ) {
            onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_updated_next_owner_perms", "Updated Next Owner permissions")), false)
        }
    }
    val effectiveOwner = if (ownerMask == 0L) ObjectPermissionsLogic.PERM_ALL else ownerMask
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedChip(
            selected = (curNextMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
            onClick = { quickToggle(ObjectPermissionsLogic.PERM_MODIFY) },
            label = { Text(viewerStringResource("world_build_studio_perm_modify", "Modify")) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_mod"),
        )
        ThemedChip(
            selected = (curNextMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
            onClick = { quickToggle(ObjectPermissionsLogic.PERM_COPY) },
            label = { Text(viewerStringResource("world_build_studio_perm_copy", "Copy")) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_copy"),
        )
        ThemedChip(
            selected = (curNextMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
            onClick = { quickToggle(ObjectPermissionsLogic.PERM_TRANSFER) },
            label = { Text(viewerStringResource("world_build_studio_perm_transfer", "Transfer")) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_trans"),
        )
        ThemedButton(
            onClick = {
                host?.subViews?.select(
                    app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                    BuildStudioTab.PERMISSIONS.name.lowercase(),
                )
                onSelectTab(BuildStudioTab.PERMISSIONS)
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_open_full_perms"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(viewerStringResource("world_build_studio_open_full_perms", "Open Full Perms Tab"))
        }
    }
}

@Composable
fun BuildStudioPlanarAlignButton(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    effectiveSelectedIds: List<Long>,
    faceIdx: Int,
    texGen: Int,
    isConnected: Boolean = backend.canMutate,
    extendedFields: BuildStudioExtendedFields,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onApplyAlignedFace: (FaceAppearance) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    val isPlanarMapping = (texGen and FaceAppearance.TEM_TEX_GEN_MASK) == FaceAppearance.TEX_GEN_PLANAR
    ThemedButton(
        enabled = isConnected && isPlanarMapping,
        variant = ThemedButtonVariant.OUTLINED,
        onClick = {
            if (!isPlanarMapping) {
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_align_planar_requires_planar", "Switch mapping to Planar before aligning faces")), true)
                return@ThemedButton
            }
            if (effectiveSelectedIds.size < 2) {
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_align_planar_need_selection", "Select at least two prims with Planar mapping to align")), true)
                return@ThemedButton
            }
            val alignResult = backend.applyPlanarTextureAlign(
                selectedLocalIds = effectiveSelectedIds,
                faceIndex = faceIdx,
                onError = { onStatus(it, true) },
            ) ?: return@ThemedButton
            if (alignResult.updates.isEmpty()) {
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_align_planar_no_changes", "No planar faces required alignment")), false)
                return@ThemedButton
            }
            val selfUpdate = alignResult.updates.firstOrNull { it.localId == liveObject.localId }
            if (selfUpdate != null) {
                val prevTex = extendedFields.textureSnapshot
                val nextTex = BuildTextureSnapshot.from(selfUpdate.updatedTextureEntry)
                extendedFields.textureSnapshot = nextTex
                onRecordTextureEdit(prevTex, nextTex)
                val updatedFace = if (faceIdx < 0) {
                    selfUpdate.updatedTextureEntry.default
                } else {
                    selfUpdate.updatedTextureEntry.face(faceIdx)
                }
                onApplyAlignedFace(updatedFace)
            }
            onStatus(
                resources.getQuantityString(
                    ViewerResourceBridge.pluralResByName("world_build_studio_align_planar_applied_status", "Aligned planar faces on %1\$d object", "Aligned planar faces on %1\$d objects"),
                    alignResult.updates.size,
                    alignResult.updates.size,
                ),
                false,
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("build_align_planar_faces"),
    ) {
        Text(viewerStringResource("world_build_studio_align_planar_faces", "Align planar faces"))
    }
}

@Composable
fun BuildStudioGridFrameSection(
    backend: BuildMutationBackend,
    gridSettings: BuildGridSettings,
    effectiveSelectedIds: List<Long>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    selectedReferenceLocalId: Long?,
    enabled: Boolean,
    gridOptionsSavedStatus: String,
    host: ViewerHost? = null,
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit = { transform ->
        host?.updateBuildGridSettings(transform)
    },
    onSelectReferenceLocalId: (Long) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    var showGridOptionsDialog by remember { mutableStateOf(false) }
    val referenceCandidates = remember(effectiveSelectedIds, propsMap) {
        effectiveSelectedIds.distinct().map { localId ->
            val obj = backend.scene.get(localId)
            val label = obj?.fullId?.let { propsMap[it]?.name?.ifBlank { null } }
                ?: backend.inspectInfoFor(localId)?.name?.ifBlank { null }
                ?: resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_prim_number", "Prim #%1\$d"), localId)
            BuildReferenceCandidate(localId = localId, label = label)
        }
    }
    BuildStudioGridFrameBar(
        settings = gridSettings,
        referenceCandidates = referenceCandidates,
        selectedReferenceLocalId = selectedReferenceLocalId,
        enabled = enabled,
        onSelectFrame = { frame -> onUpdateGridSettings { it.copy(frame = frame) } },
        onToggleSnap = { snapOn -> onUpdateGridSettings { it.copy(snapEnabled = snapOn) } },
        onSelectReferenceLocalId = onSelectReferenceLocalId,
        onOpenGridOptions = { showGridOptionsDialog = true },
    )
    if (showGridOptionsDialog) {
        BuildStudioGridOptionsDialog(
            settings = gridSettings,
            onDismiss = { showGridOptionsDialog = false },
            onSave = { updated ->
                onUpdateGridSettings { updated }
                showGridOptionsDialog = false
                onStatus(gridOptionsSavedStatus, false)
            },
        )
    }
}
