package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PlanarTextureAlignSolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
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
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID

@Composable
internal fun BuildStudioTargetFaceSelector(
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
        ThemedSectionTitle(stringResource(R.string.world_build_section_target_face))
        Text(
            text =
            if (faceIdx < 0) {
                stringResource(R.string.world_build_studio_all_faces_count, faceCount)
            } else {
                stringResource(R.string.world_build_studio_face_selected, faceIdx)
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
            label = { Text(stringResource(R.string.world_build_studio_all_faces)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_face_all"),
        )
        for (f in 0 until faceCount) {
            ThemedChip(
                selected = faceIdx == f,
                onClick = { onFaceSelect(f) },
                label = { Text(stringResource(R.string.world_build_studio_f, f)) },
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
internal fun BuildStudioEditLinkedBar(
    liveSelectedObject: SimObject,
    linksetMembers: List<SimObject>,
    editLinkedEnabled: Boolean,
    onToggleEditLinked: (Boolean) -> Unit,
    onSelectObject: (SimObject) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val activePartIndex =
        linksetMembers
            .indexOfFirst { it.localId == liveSelectedObject.localId }
            .coerceAtLeast(0)
    val partBadgeText =
        if (activePartIndex == 0) {
            stringResource(R.string.world_build_studio_part_root_badge, linksetMembers.size)
        } else {
            stringResource(
                R.string.world_build_studio_part_child_badge,
                activePartIndex + 1,
                linksetMembers.size,
            )
        }
    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        shape = MaterialTheme.shapes.small,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().testTag("build_edit_linked_bar"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_build_studio_edit_linked),
                checked = editLinkedEnabled,
                onCheckedChange = onToggleEditLinked,
                modifier = Modifier.testTag("build_edit_linked_toggle"),
            )
            if (editLinkedEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedFilledTonalIconButton(
                        onClick = {
                            val prevIndex = (activePartIndex - 1 + linksetMembers.size) % linksetMembers.size
                            onSelectObject(linksetMembers[prevIndex])
                        },
                        modifier = Modifier.testTag("build_edit_linked_prev"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.world_build_studio_prev_part),
                        )
                    }
                    Text(
                        text = partBadgeText,
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp).testTag("build_edit_linked_badge"),
                    )
                    ThemedFilledTonalIconButton(
                        onClick = {
                            val nextIndex = (activePartIndex + 1) % linksetMembers.size
                            onSelectObject(linksetMembers[nextIndex])
                        },
                        modifier = Modifier.testTag("build_edit_linked_next"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.world_build_studio_next_part),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BuildStudioObjectNameDescSection(
    host: ViewerHost,
    session: ViewerSession,
    selectedObject: SimObject,
    name: String,
    desc: String,
    isConnected: Boolean,
    disconnectedMsg: String,
    onNameChange: (String) -> Unit,
    onDescChange: (String) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    ThemedTextField(
        value = name,
        onValueChange = { onNameChange(it.take(63)) },
        label = { Text(stringResource(R.string.world_build_studio_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput),
    )
    ThemedTextField(
        value = desc,
        onValueChange = { onDescChange(it.take(127)) },
        label = { Text(stringResource(R.string.world_build_studio_description)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput),
    )
    ThemedButton(
        enabled = isConnected,
        onClick = {
            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    session.renameObject(selectedObject.localId, name, desc)
                }
            ) {
                onStatus(resources.getString(R.string.world_build_studio_status_saved_object_info), false)
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_meta"),
        variant = ThemedButtonVariant.OUTLINED,
    ) { Text(stringResource(R.string.world_build_studio_update_name_description)) }
}

@Composable
internal fun BuildStudioQuickPermissionsSection(
    host: ViewerHost,
    session: ViewerSession,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean,
    disconnectedMsg: String,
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
        ThemedSectionTitle(stringResource(R.string.world_build_studio_quick_permissions))
        Text(
            text = stringResource(R.string.world_build_studio_perms_next_owner),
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
        if (runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { onStatus(it, true) },
            ) {
                session.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                    newMask = sanitized,
                    previousMask = curNextMask,
                )
            }
        ) {
            onStatus(resources.getString(R.string.world_build_studio_status_updated_next_owner_perms), false)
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
            label = { Text(stringResource(R.string.world_build_studio_perm_modify)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_mod"),
        )
        ThemedChip(
            selected = (curNextMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
            onClick = { quickToggle(ObjectPermissionsLogic.PERM_COPY) },
            label = { Text(stringResource(R.string.world_build_studio_perm_copy)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_copy"),
        )
        ThemedChip(
            selected = (curNextMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
            onClick = { quickToggle(ObjectPermissionsLogic.PERM_TRANSFER) },
            label = { Text(stringResource(R.string.world_build_studio_perm_transfer)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_trans"),
        )
        ThemedButton(
            onClick = {
                host.subViews.select(
                    app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                    BuildStudioTab.PERMISSIONS.name.lowercase(),
                )
                onSelectTab(BuildStudioTab.PERMISSIONS)
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_open_full_perms"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(R.string.world_build_studio_open_full_perms))
        }
    }
}

@Composable
internal fun BuildStudioPlanarAlignButton(
    session: ViewerSession,
    liveObject: SimObject,
    effectiveSelectedIds: List<Long>,
    faceIdx: Int,
    texGen: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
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
                onStatus(resources.getString(R.string.world_build_studio_align_planar_requires_planar), true)
                return@ThemedButton
            }
            if (effectiveSelectedIds.size < 2) {
                onStatus(resources.getString(R.string.world_build_studio_align_planar_need_selection), true)
                return@ThemedButton
            }
            val alignResult = PlanarTextureAlignSolver.solve(
                scene = session.scene,
                selectedLocalIds = effectiveSelectedIds,
                faceIndex = faceIdx,
            )
            if (alignResult.updates.isEmpty()) {
                onStatus(resources.getString(R.string.world_build_studio_align_planar_no_changes), false)
                return@ThemedButton
            }
            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    for (update in alignResult.updates) {
                        session.updateObjectTextureEntry(update.localId, update.updatedTextureEntry)
                    }
                }
            ) {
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
                        R.plurals.world_build_studio_align_planar_applied_status,
                        alignResult.updates.size,
                        alignResult.updates.size,
                    ),
                    false,
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("build_align_planar_faces"),
    ) {
        Text(stringResource(R.string.world_build_studio_align_planar_faces))
    }
}

@Composable
internal fun BuildStudioGridFrameSection(
    host: ViewerHost,
    session: ViewerSession,
    gridSettings: BuildGridSettings,
    effectiveSelectedIds: List<Long>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    selectedReferenceLocalId: Long?,
    enabled: Boolean,
    gridOptionsSavedStatus: String,
    onSelectReferenceLocalId: (Long) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    var showGridOptionsDialog by remember { mutableStateOf(false) }
    val referenceCandidates = remember(effectiveSelectedIds, propsMap) {
        effectiveSelectedIds.distinct().map { localId ->
            val obj = session.scene.get(localId)
            val label = obj?.fullId?.let { propsMap[it]?.name?.ifBlank { null } }
                ?: resources.getString(R.string.world_build_studio_prim_number, localId)
            BuildReferenceCandidate(localId = localId, label = label)
        }
    }
    BuildStudioGridFrameBar(
        settings = gridSettings,
        referenceCandidates = referenceCandidates,
        selectedReferenceLocalId = selectedReferenceLocalId,
        enabled = enabled,
        onSelectFrame = { frame -> host.updateBuildGridSettings { it.copy(frame = frame) } },
        onToggleSnap = { snapOn -> host.updateBuildGridSettings { it.copy(snapEnabled = snapOn) } },
        onSelectReferenceLocalId = onSelectReferenceLocalId,
        onOpenGridOptions = { showGridOptionsDialog = true },
    )
    if (showGridOptionsDialog) {
        BuildStudioGridOptionsDialog(
            host = host,
            settings = gridSettings,
            onDismiss = { showGridOptionsDialog = false },
            onSave = { updated ->
                host.updateBuildGridSettings { updated }
                showGridOptionsDialog = false
                onStatus(gridOptionsSavedStatus, false)
            },
        )
    }
}
