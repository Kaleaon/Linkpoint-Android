package app.linkpoint.viewer.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class BuildStudioTab(val label: String) {
    CREATE("Create"),
    OBJECT("Object"),
    PERMISSIONS("Perms"),
    SHAPE("Shape"),
    TEXTURE("Texture"),
    CONTENTS("Contents"),
}

/**
 * Full Second Life / OpenSim Build Studio panel:
 * - Create / Rez primitives in front of the avatar + Multi-select & Link/Delink
 * - Object transforms (Position, Size, Rotation deg), Quick Permissions, flags, For Sale
 * - Permissions (Group, Everyone, Next Owner) with SL permission mask guardrails
 * - Shape parameters (cuts, hollow, twist, taper, shear, revolutions)
 * - Face Texture & Material parameters (UUID, RGBA tint, repeat U/V, offset U/V, rotation, glow, fullbright)
 * - Contents (Task Inventory: New Script, Add Item, Edit Script, Read Notecard, Remove)
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BuildStudioSheet(
    host: ViewerHost,
    selectedObject: SimObject?,
    modifier: Modifier = Modifier,
    initialFaceIndex: Int = -1,
    initialTab: BuildStudioTab = if (selectedObject == null) BuildStudioTab.CREATE else BuildStudioTab.OBJECT,
    multiSelectEnabled: Boolean = false,
    selectedLocalIds: List<Long> = selectedObject?.let { listOf(it.localId) } ?: emptyList(),
    onToggleMultiSelect: (Boolean) -> Unit = {},
    onLinkSelected: () -> Unit = {},
    onClearMultiSelect: () -> Unit = {},
    onClose: () -> Unit,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val propsMap by session.objectProperties.collectAsState()
    val taskInventories by session.taskInventories.collectAsState()
    val scriptStatusMap by session.scriptRunningStates.collectAsState()
    val inventoryState by session.inventory.collectAsState()

    val objId = selectedObject?.fullId
    val inspectInfo = if (objId != null) propsMap[objId] else null

    val availableTabs = if (selectedObject == null) {
        listOf(BuildStudioTab.CREATE)
    } else {
        listOf(
            BuildStudioTab.CREATE,
            BuildStudioTab.OBJECT,
            BuildStudioTab.PERMISSIONS,
            BuildStudioTab.SHAPE,
            BuildStudioTab.TEXTURE,
            BuildStudioTab.CONTENTS,
        )
    }
    var activeTab by remember(selectedObject?.localId, initialTab) {
        mutableStateOf(if (initialTab in availableTabs) initialTab else availableTabs.first())
    }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var copyingContents by remember { mutableStateOf(false) }
    var pendingDeleteItem by remember { mutableStateOf<TaskInventoryItem?>(null) }
    var editingScript by remember { mutableStateOf<TaskInventoryItem?>(null) }
    var viewingNotecard by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showAddItemDialog by remember { mutableStateOf(false) }

    LaunchedEffect(selectedObject?.localId, activeTab) {
        if (selectedObject != null && activeTab == BuildStudioTab.CONTENTS) {
            try {
                session.requestTaskInventory(selectedObject.localId)
            } catch (_: Exception) {
                // Ignore if disconnected
            }
        }
    }

    val effectiveSelectedIds = remember(selectedLocalIds, selectedObject?.localId) {
        when {
            selectedLocalIds.isNotEmpty() -> selectedLocalIds
            selectedObject != null -> listOf(selectedObject.localId)
            else -> emptyList()
        }
    }
    val canLink = effectiveSelectedIds.size >= 2
    val rootLocalId = effectiveSelectedIds.lastOrNull() ?: selectedObject?.localId

    ThemedToolPanel(
        title = if (selectedObject == null) "Build Studio" else (inspectInfo?.name?.ifBlank { null } ?: "Prim #${selectedObject.localId}"),
        subtitle = if (selectedObject == null) "Create & Rez Primitives" else "Pos %.1f, %.1f, %.1f".format(selectedObject.position.x, selectedObject.position.y, selectedObject.position.z),
        accentColor = cs.primary,
        onClose = onClose,
        modifier = modifier.testTag("build_studio_sheet"),
    ) {
        // Pinned compact single-row multi-select / Link & Delink strip
        if (selectedObject != null || multiSelectEnabled || effectiveSelectedIds.isNotEmpty()) {
            Surface(
                color = cs.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().testTag("build_multiselect_bar"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val summaryText = if (rootLocalId != null) {
                        val count = effectiveSelectedIds.size.coerceAtLeast(1)
                        pluralStringResource(R.plurals.world_build_studio_selection_summary, count, count, rootLocalId)
                    } else {
                        stringResource(R.string.world_build_studio_multi_select)
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            enabled = canLink,
                            onClick = {
                                onLinkSelected()
                                statusMsg = "Linked ${effectiveSelectedIds.size} prims (root #$rootLocalId)"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_link"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_link))
                        }
                        OutlinedButton(
                            enabled = selectedObject != null,
                            onClick = {
                                val ids = if (effectiveSelectedIds.isNotEmpty()) effectiveSelectedIds else listOfNotNull(selectedObject?.localId)
                                if (ids.isNotEmpty()) {
                                    session.delinkObjects(ids)
                                    statusMsg = "Delink requested"
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_delink"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_delink))
                        }
                    }
                }
            }
        }

        if (availableTabs.size > 1) {
            SecondaryScrollableTabRow(
                selectedTabIndex = availableTabs.indexOf(activeTab).coerceAtLeast(0),
                edgePadding = 8.dp,
            ) {
                availableTabs.forEach { tab ->
                    val tabLabel = when (tab) {
                        BuildStudioTab.CREATE -> stringResource(R.string.world_build_studio_tab_create)
                        BuildStudioTab.OBJECT -> stringResource(R.string.world_build_studio_tab_object)
                        BuildStudioTab.PERMISSIONS -> stringResource(R.string.world_build_studio_tab_perms)
                        BuildStudioTab.SHAPE -> stringResource(R.string.world_build_studio_tab_shape)
                        BuildStudioTab.TEXTURE -> stringResource(R.string.world_build_studio_tab_texture)
                        BuildStudioTab.CONTENTS -> stringResource(R.string.world_build_studio_tab_contents)
                    }
                    Tab(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        text = { Text(tabLabel, maxLines = 1) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_tab_${tab.name.lowercase()}"),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (activeTab) {
                BuildStudioTab.CREATE -> {
                    ThemedSectionTitle("Rez New Primitive (2m Ahead)")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (preset in PrimPreset.entries) {
                            ThemedHudChip(
                                label = preset.label,
                                icon = Icons.Filled.AddBox,
                                onClick = {
                                    session.rezPrim(preset)
                                    statusMsg = "Rezzed ${preset.label} 2m ahead"
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_rez_${preset.name.lowercase()}"),
                            )
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    ThemedSectionTitle("Multi-Select & Linking")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedHudChip(
                            label = stringResource(R.string.world_build_studio_multi_select),
                            icon = Icons.Filled.SelectAll,
                            active = multiSelectEnabled,
                            onClick = {
                                val next = !multiSelectEnabled
                                onToggleMultiSelect(next)
                                statusMsg = if (next) {
                                    "Multi-select on: tap prims in viewport (last tapped is root)"
                                } else {
                                    "Multi-select off"
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_multi_select_toggle"),
                        )
                        if (canLink) {
                            ThemedHudChip(
                                label = stringResource(R.string.world_build_studio_link),
                                icon = Icons.Filled.Link,
                                active = true,
                                onClick = {
                                    onLinkSelected()
                                    statusMsg = "Linked ${effectiveSelectedIds.size} prims (root #$rootLocalId)"
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_link"),
                            )
                        }
                        if (effectiveSelectedIds.size > 1) {
                            ThemedHudChip(
                                label = stringResource(R.string.world_build_studio_clear_selection),
                                icon = Icons.Filled.Refresh,
                                onClick = {
                                    onClearMultiSelect()
                                    statusMsg = "Cleared multi-select"
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_clear_multiselect"),
                            )
                        }
                    }
                    if (selectedObject != null) {
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                        ThemedSectionTitle("Selected Object Actions")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedHudChip(
                                label = "Duplicate",
                                icon = Icons.Filled.ContentCopy,
                                onClick = {
                                    session.duplicateObject(selectedObject.localId)
                                    statusMsg = "Duplicated object"
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_duplicate"),
                            )
                            ThemedHudChip(
                                label = stringResource(R.string.world_build_studio_delink),
                                icon = Icons.Filled.LinkOff,
                                onClick = {
                                    session.delinkObjects(listOf(selectedObject.localId))
                                    statusMsg = "Delink requested"
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_delink"),
                            )
                            ThemedHudChip(
                                label = "Delete",
                                icon = Icons.Filled.Delete,
                                accent = cs.error,
                                onClick = {
                                    session.deleteObject(selectedObject.localId)
                                    onClose()
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_delete"),
                            )
                        }
                    }
                }

                BuildStudioTab.OBJECT -> if (selectedObject != null) {
                    val initialEuler = remember(selectedObject.localId, selectedObject.rotation) {
                        selectedObject.rotation.toEulerDegrees()
                    }
                    var name by remember(selectedObject.localId, inspectInfo?.name) {
                        mutableStateOf(inspectInfo?.name ?: "Object #${selectedObject.localId}")
                    }
                    var desc by remember(selectedObject.localId, inspectInfo?.description) {
                        mutableStateOf(inspectInfo?.description.orEmpty())
                    }
                    var px by remember(selectedObject.localId) { mutableStateOf("%.3f".format(selectedObject.position.x)) }
                    var py by remember(selectedObject.localId) { mutableStateOf("%.3f".format(selectedObject.position.y)) }
                    var pz by remember(selectedObject.localId) { mutableStateOf("%.3f".format(selectedObject.position.z)) }
                    var sx by remember(selectedObject.localId) { mutableStateOf("%.3f".format(selectedObject.scale.x)) }
                    var sy by remember(selectedObject.localId) { mutableStateOf("%.3f".format(selectedObject.scale.y)) }
                    var sz by remember(selectedObject.localId) { mutableStateOf("%.3f".format(selectedObject.scale.z)) }
                    var rx by remember(selectedObject.localId) { mutableStateOf("%.1f".format(initialEuler.x)) }
                    var ry by remember(selectedObject.localId) { mutableStateOf("%.1f".format(initialEuler.y)) }
                    var rz by remember(selectedObject.localId) { mutableStateOf("%.1f".format(initialEuler.z)) }

                    var physics by remember(selectedObject.localId) { mutableStateOf((selectedObject.updateFlags and 0x00000001L) != 0L) }
                    var phantom by remember(selectedObject.localId) { mutableStateOf((selectedObject.updateFlags and 0x00000400L) != 0L) }
                    var temporary by remember(selectedObject.localId) { mutableStateOf((selectedObject.updateFlags and 0x00000010L) != 0L) }
                    var castShadows by remember(selectedObject.localId) { mutableStateOf((selectedObject.updateFlags and 0x00800000L) != 0L) }
                    var saleType by remember(selectedObject.localId, inspectInfo?.saleType) { mutableIntStateOf(inspectInfo?.saleType ?: 0) }
                    var salePrice by remember(selectedObject.localId, inspectInfo?.salePrice) { mutableStateOf((inspectInfo?.salePrice ?: 0).toString()) }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(63) },
                        label = { Text(stringResource(R.string.world_build_studio_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput),
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it.take(127) },
                        label = { Text(stringResource(R.string.world_build_studio_description)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput),
                    )
                    OutlinedButton(
                        onClick = {
                            session.renameObject(selectedObject.localId, name, desc)
                            statusMsg = "Saved object info"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_meta"),
                    ) { Text(stringResource(R.string.world_build_studio_update_name_description)) }

                    ThemedSectionTitle(stringResource(R.string.world_build_studio_position_section))
                    ResponsiveAxisTripleRow(
                        firstValue = px,
                        onFirstChange = { px = it },
                        firstLabel = "X",
                        secondValue = py,
                        onSecondChange = { py = it },
                        secondLabel = "Y",
                        thirdValue = pz,
                        onThirdChange = { pz = it },
                        thirdLabel = "Z",
                        host = host,
                    )
                    ThemedSectionTitle(stringResource(R.string.world_build_studio_size_section))
                    ResponsiveAxisTripleRow(
                        firstValue = sx,
                        onFirstChange = { sx = it },
                        firstLabel = stringResource(R.string.world_build_studio_size_x),
                        secondValue = sy,
                        onSecondChange = { sy = it },
                        secondLabel = stringResource(R.string.world_build_studio_size_y),
                        thirdValue = sz,
                        onThirdChange = { sz = it },
                        thirdLabel = stringResource(R.string.world_build_studio_size_z),
                        host = host,
                    )
                    ThemedSectionTitle(stringResource(R.string.world_build_studio_rotation_section))
                    ResponsiveAxisTripleRow(
                        firstValue = rx,
                        onFirstChange = { rx = it },
                        firstLabel = stringResource(R.string.world_build_studio_rot_x),
                        secondValue = ry,
                        onSecondChange = { ry = it },
                        secondLabel = stringResource(R.string.world_build_studio_rot_y),
                        thirdValue = rz,
                        onThirdChange = { rz = it },
                        thirdLabel = stringResource(R.string.world_build_studio_rot_z),
                        host = host,
                        firstTag = "build_rot_x",
                        secondTag = "build_rot_y",
                        thirdTag = "build_rot_z",
                    )
                    Button(
                        onClick = {
                            val targetRot = Quat.fromEulerDegrees(
                                xDeg = rx.toFloatOrNull() ?: initialEuler.x,
                                yDeg = ry.toFloatOrNull() ?: initialEuler.y,
                                zDeg = rz.toFloatOrNull() ?: initialEuler.z,
                            ).toPackedXyz()
                            session.editObjectTransform(
                                selectedObject.localId,
                                position = Vec3(
                                    px.toFloatOrNull() ?: selectedObject.position.x,
                                    py.toFloatOrNull() ?: selectedObject.position.y,
                                    pz.toFloatOrNull() ?: selectedObject.position.z,
                                ),
                                rotationXyz = targetRot,
                                scale = Vec3(
                                    (sx.toFloatOrNull() ?: selectedObject.scale.x).coerceIn(0.01f, 64f),
                                    (sy.toFloatOrNull() ?: selectedObject.scale.y).coerceIn(0.01f, 64f),
                                    (sz.toFloatOrNull() ?: selectedObject.scale.z).coerceIn(0.01f, 64f),
                                ),
                            )
                            statusMsg = "Applied transform & rotation"
                        },
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("build_apply_transform"),
                    ) { Text(stringResource(R.string.world_build_studio_apply_transform)) }

                    // Quick Permissions (Next Owner) matching approved Stitch mockup
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    val ownerMask = inspectInfo?.ownerMask ?: ObjectPermissionsLogic.PERM_ALL
                    val curNextMask = inspectInfo?.nextOwnerMask ?: (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE)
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
                        val toggled = if ((curNextMask and bit) != 0L) (curNextMask and bit.inv()) else (curNextMask or bit)
                        val sanitized = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                            ownerMask = ownerMask,
                            desiredNextOwnerMask = toggled,
                            toggledBit = bit,
                        )
                        session.setObjectPermissionMask(
                            localId = selectedObject.localId,
                            field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                            newMask = sanitized,
                            previousMask = curNextMask,
                        )
                        statusMsg = "Updated Next Owner permissions"
                    }
                    val effectiveOwner = if (ownerMask == 0L) ObjectPermissionsLogic.PERM_ALL else ownerMask
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = (curNextMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
                            enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
                            onClick = { quickToggle(ObjectPermissionsLogic.PERM_MODIFY) },
                            label = { Text(stringResource(R.string.world_build_studio_perm_modify)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_mod"),
                        )
                        FilterChip(
                            selected = (curNextMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
                            enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
                            onClick = { quickToggle(ObjectPermissionsLogic.PERM_COPY) },
                            label = { Text(stringResource(R.string.world_build_studio_perm_copy)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_copy"),
                        )
                        FilterChip(
                            selected = (curNextMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
                            enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
                            onClick = { quickToggle(ObjectPermissionsLogic.PERM_TRANSFER) },
                            label = { Text(stringResource(R.string.world_build_studio_perm_transfer)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_quick_perm_trans"),
                        )
                        OutlinedButton(
                            onClick = { activeTab = BuildStudioTab.PERMISSIONS },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_open_full_perms"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_open_full_perms))
                        }
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    ThemedSectionTitle("Prim Flags")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FlagToggle("Physical", physics) { physics = it; session.updateObjectFlags(selectedObject.localId, physics, temporary, phantom, castShadows) }
                        FlagToggle("Phantom", phantom) { phantom = it; session.updateObjectFlags(selectedObject.localId, physics, temporary, phantom, castShadows) }
                        FlagToggle("Temporary", temporary) { temporary = it; session.updateObjectFlags(selectedObject.localId, physics, temporary, phantom, castShadows) }
                        FlagToggle("Shadows", castShadows) { castShadows = it; session.updateObjectFlags(selectedObject.localId, physics, temporary, phantom, castShadows) }
                    }

                    ThemedSectionTitle("For Sale")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Not for sale", 1 to "Original", 2 to "Copy", 3 to "Contents").forEach { (code, lbl) ->
                            FilterChip(selected = saleType == code, onClick = { saleType = code }, label = { Text(lbl) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = salePrice,
                            onValueChange = { salePrice = it.filter(Char::isDigit).take(7) },
                            label = { Text(stringResource(R.string.world_build_studio_price_l)) },
                            enabled = saleType > 0,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput),
                        )
                        OutlinedButton(
                            onClick = {
                                session.updateObjectSale(selectedObject.localId, saleType, salePrice.toIntOrNull() ?: 0)
                                statusMsg = "Updated sale settings"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_sale"),
                        ) { Text(stringResource(R.string.world_build_studio_set_sale)) }
                    }
                }

                BuildStudioTab.PERMISSIONS -> if (selectedObject != null) {
                    val ownerMask = inspectInfo?.ownerMask ?: ObjectPermissionsLogic.PERM_ALL
                    val effectiveOwner = if (ownerMask == 0L) ObjectPermissionsLogic.PERM_ALL else ownerMask
                    val groupMask = inspectInfo?.groupMask ?: 0L
                    val everyoneMask = inspectInfo?.everyoneMask ?: 0L
                    val nextOwnerMask = inspectInfo?.nextOwnerMask ?: (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE)

                    val shareWithGroup = (groupMask and ObjectPermissionsLogic.PERM_MOVE) != 0L ||
                        (groupMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L ||
                        (groupMask and ObjectPermissionsLogic.PERM_COPY) != 0L
                    val everyoneCopy = (everyoneMask and ObjectPermissionsLogic.PERM_COPY) != 0L
                    val everyoneMove = (everyoneMask and ObjectPermissionsLogic.PERM_MOVE) != 0L
                    val nextMod = (nextOwnerMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L
                    val nextCopy = (nextOwnerMask and ObjectPermissionsLogic.PERM_COPY) != 0L
                    val nextTrans = (nextOwnerMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L

                    val ownerSummary = buildList {
                        if ((effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L) add("Modify")
                        if ((effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L) add("Copy")
                        if ((effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L) add("Transfer")
                    }.ifEmpty { listOf("None") }.joinToString(" · ")

                    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_owner_summary))
                    Text(ownerSummary, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_group))
                    PermissionSwitchRow(
                        label = stringResource(R.string.world_build_studio_perms_share_group),
                        checked = shareWithGroup,
                        enabled = true,
                        testTag = "build_perm_group_share",
                    ) { enabled ->
                        val nextGroupMask = ObjectPermissionsLogic.sanitizeGroupMask(ownerMask, enabled)
                        session.setObjectPermissionMask(
                            localId = selectedObject.localId,
                            field = ObjectPermissionsLogic.FIELD_GROUP,
                            newMask = nextGroupMask,
                            previousMask = groupMask,
                        )
                        statusMsg = "Updated Group permissions"
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_everyone))
                    PermissionSwitchRow(
                        label = stringResource(R.string.world_build_studio_perms_everyone_copy),
                        checked = everyoneCopy,
                        enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
                        testTag = "build_perm_everyone_copy",
                    ) { allowCopy ->
                        val nextEveryone = ObjectPermissionsLogic.sanitizeEveryoneMask(ownerMask, allowCopy, everyoneMove)
                        session.setObjectPermissionMask(
                            localId = selectedObject.localId,
                            field = ObjectPermissionsLogic.FIELD_EVERYONE,
                            newMask = nextEveryone,
                            previousMask = everyoneMask,
                        )
                        statusMsg = "Updated Everyone permissions"
                    }
                    PermissionSwitchRow(
                        label = stringResource(R.string.world_build_studio_perms_everyone_move),
                        checked = everyoneMove,
                        enabled = true,
                        testTag = "build_perm_everyone_move",
                    ) { allowMove ->
                        val nextEveryone = ObjectPermissionsLogic.sanitizeEveryoneMask(ownerMask, everyoneCopy, allowMove)
                        session.setObjectPermissionMask(
                            localId = selectedObject.localId,
                            field = ObjectPermissionsLogic.FIELD_EVERYONE,
                            newMask = nextEveryone,
                            previousMask = everyoneMask,
                        )
                        statusMsg = "Updated Everyone permissions"
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_next_owner))
                    val updateNextOwner: (Long, Boolean) -> Unit = { bit, checked ->
                        val desired = if (checked) (nextOwnerMask or bit) else (nextOwnerMask and bit.inv())
                        val sanitized = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                            ownerMask = ownerMask,
                            desiredNextOwnerMask = desired,
                            toggledBit = bit,
                        )
                        session.setObjectPermissionMask(
                            localId = selectedObject.localId,
                            field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                            newMask = sanitized,
                            previousMask = nextOwnerMask,
                        )
                        statusMsg = "Updated Next Owner permissions"
                    }
                    PermissionSwitchRow(
                        label = stringResource(R.string.world_build_studio_perm_modify),
                        checked = nextMod,
                        enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
                        testTag = "build_perm_next_modify",
                    ) { updateNextOwner(ObjectPermissionsLogic.PERM_MODIFY, it) }
                    PermissionSwitchRow(
                        label = stringResource(R.string.world_build_studio_perm_copy),
                        checked = nextCopy,
                        enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
                        testTag = "build_perm_next_copy",
                    ) { updateNextOwner(ObjectPermissionsLogic.PERM_COPY, it) }
                    PermissionSwitchRow(
                        label = stringResource(R.string.world_build_studio_perm_transfer),
                        checked = nextTrans,
                        enabled = (effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
                        testTag = "build_perm_next_transfer",
                    ) { updateNextOwner(ObjectPermissionsLogic.PERM_TRANSFER, it) }
                    Text(
                        text = stringResource(R.string.world_build_studio_perms_rule_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }

                BuildStudioTab.SHAPE -> if (selectedObject != null) {
                    var params by remember(selectedObject.localId) { mutableStateOf(selectedObject.params) }
                    ThemedSectionTitle("Prim Type Preset")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (preset in PrimPreset.entries) {
                            FilterChip(
                                selected = params.pathCurve == preset.pathCurve && (params.profileCurve and 0x0F) == preset.profileCurve,
                                onClick = {
                                    params = params.copy(
                                        pathCurve = preset.pathCurve,
                                        profileCurve = preset.profileCurve,
                                        pathScaleX = (200 - preset.pathScaleX) * 0.01f,
                                        pathScaleY = (200 - preset.pathScaleY) * 0.01f,
                                    )
                                    session.updateObjectShape(selectedObject.localId, params)
                                    statusMsg = "Changed shape to ${preset.label}"
                                },
                                label = { Text(preset.label) },
                            )
                        }
                    }
                    ShapeSlider("Hollow", params.profileHollow, 0f..0.95f) { params = params.copy(profileHollow = it) }
                    ShapeSlider("Path Cut Begin", params.pathBegin, 0f..0.95f) { params = params.copy(pathBegin = minOf(it, params.pathEnd - 0.02f)) }
                    ShapeSlider("Path Cut End", params.pathEnd, 0.05f..1f) { params = params.copy(pathEnd = maxOf(it, params.pathBegin + 0.02f)) }
                    ShapeSlider("Profile Cut Begin", params.profileBegin, 0f..0.95f) { params = params.copy(profileBegin = minOf(it, params.profileEnd - 0.02f)) }
                    ShapeSlider("Profile Cut End", params.profileEnd, 0.05f..1f) { params = params.copy(profileEnd = maxOf(it, params.profileBegin + 0.02f)) }
                    ShapeSlider("Twist", params.twist, -1f..1f) { params = params.copy(twist = it) }
                    ShapeSlider("Twist Begin", params.twistBegin, -1f..1f) { params = params.copy(twistBegin = it) }
                    ShapeSlider("Taper X", params.taperX, -1f..1f) { params = params.copy(taperX = it) }
                    ShapeSlider("Taper Y", params.taperY, -1f..1f) { params = params.copy(taperY = it) }
                    ShapeSlider("Top Shear X", params.shearX, -0.5f..0.5f) { params = params.copy(shearX = it) }
                    ShapeSlider("Top Shear Y", params.shearY, -0.5f..0.5f) { params = params.copy(shearY = it) }
                    Button(
                        onClick = {
                            session.updateObjectShape(selectedObject.localId, params)
                            statusMsg = "Sent shape update"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_apply_shape"),
                    ) { Text(stringResource(R.string.world_build_studio_apply_shape_parameters)) }
                }

                BuildStudioTab.TEXTURE -> if (selectedObject != null) {
                    val te = selectedObject.textures ?: TextureEntry(
                        FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        emptyMap(),
                    )
                    var faceIdx by remember(selectedObject.localId, initialFaceIndex) { mutableIntStateOf(initialFaceIndex) }
                    val curFace = remember(selectedObject.localId, faceIdx, te) {
                        if (faceIdx < 0) te.default else te.face(faceIdx)
                    }
                    var texUuidStr by remember(faceIdx, selectedObject.localId) { mutableStateOf(curFace.textureId.toString()) }
                    var repU by remember(faceIdx, selectedObject.localId) { mutableStateOf("%.2f".format(curFace.repeatU)) }
                    var repV by remember(faceIdx, selectedObject.localId) { mutableStateOf("%.2f".format(curFace.repeatV)) }
                    var offU by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.offsetU) }
                    var offV by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.offsetV) }
                    var glow by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.glow) }
                    var fullbright by remember(faceIdx, selectedObject.localId) { mutableStateOf(curFace.fullbright) }
                    var tintR by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.color.getOrNull(0) ?: 1f) }
                    var tintG by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.color.getOrNull(1) ?: 1f) }
                    var tintB by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.color.getOrNull(2) ?: 1f) }
                    var alpha by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.color.getOrNull(3) ?: 1f) }

                    ThemedSectionTitle("Target Face")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = faceIdx < 0, onClick = { faceIdx = -1 }, label = { Text(stringResource(R.string.world_build_studio_all_faces)) })
                        for (f in 0..7) {
                            FilterChip(selected = faceIdx == f, onClick = { faceIdx = f }, label = { Text(stringResource(R.string.world_build_studio_f, f)) })
                        }
                    }
                    OutlinedTextField(
                        value = texUuidStr,
                        onValueChange = { texUuidStr = it.trim() },
                        label = { Text(stringResource(R.string.world_build_studio_texture_uuid)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(repU, { repU = it }, label = { Text(stringResource(R.string.world_build_studio_repeat_u)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput))
                        OutlinedTextField(repV, { repV = it }, label = { Text(stringResource(R.string.world_build_studio_repeat_v)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput))
                        OutlinedButton(onClick = { texUuidStr = FaceAppearance.BLANK_ID.toString() }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text(stringResource(R.string.world_build_studio_blank)) }
                    }
                    ShapeSlider("Offset U", offU, -1f..1f) { offU = it }
                    ShapeSlider("Offset V", offV, -1f..1f) { offV = it }
                    ShapeSlider("Glow", glow, 0f..1f) { glow = it }
                    ShapeSlider("Red", tintR, 0f..1f) { tintR = it }
                    ShapeSlider("Green", tintG, 0f..1f) { tintG = it }
                    ShapeSlider("Blue", tintB, 0f..1f) { tintB = it }
                    ShapeSlider("Opacity", alpha, 0f..1f) { alpha = it }
                    FlagToggle("Fullbright", fullbright) { fullbright = it }
                    Button(
                        onClick = {
                            val parsedTex = runCatching { UUID.fromString(texUuidStr) }.getOrDefault(curFace.textureId)
                            val updatedFace = curFace.copy(
                                textureId = parsedTex,
                                color = floatArrayOf(tintR, tintG, tintB, alpha),
                                repeatU = repU.toFloatOrNull() ?: curFace.repeatU,
                                repeatV = repV.toFloatOrNull() ?: curFace.repeatV,
                                glow = glow,
                                offsetU = offU,
                                offsetV = offV,
                                fullbright = fullbright,
                            )
                            val updatedTe = if (faceIdx < 0) te.copyWithDefault(updatedFace, clearExplicit = true) else te.withFace(faceIdx, updatedFace)
                            session.updateObjectTextureEntry(selectedObject.localId, updatedTe)
                            statusMsg = "Updated texture & appearance"
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_apply_texture"),
                    ) { Text(stringResource(R.string.world_build_studio_apply_texture_color)) }
                }

                BuildStudioTab.CONTENTS -> if (selectedObject != null) {
                    val items = objId?.let { taskInventories[it] }
                    val boxName = inspectInfo?.name?.ifBlank { null } ?: "Object #${selectedObject.localId}"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedSectionTitle("Object Contents (${items?.size ?: "…"})")
                        IconButton(
                            onClick = { session.requestTaskInventory(selectedObject.localId) },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("contents_refresh"),
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh contents")
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                session.createTaskScript(selectedObject.localId)
                                statusMsg = "Created New Script in prim"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_new_script"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text(stringResource(R.string.world_build_studio_new_script))
                        }
                        OutlinedButton(
                            onClick = { showAddItemDialog = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_add_item"),
                        ) {
                            Icon(Icons.Filled.Inventory2, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text(stringResource(R.string.world_build_studio_add_item))
                        }
                    }
                    if (!items.isNullOrEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                enabled = !copyingContents,
                                onClick = {
                                    scope.launch {
                                        copyingContents = true
                                        runCatching {
                                            val parentId = session.receivedItemsOrObjectsFolderId()
                                            val destFolderId = runCatching {
                                                session.createInventoryFolderAsync(parentId, boxName)
                                            }.getOrElse { parentId }
                                            for (entry in items) {
                                                session.copyTaskInventoryToFolder(selectedObject.localId, destFolderId, entry.itemId)
                                                delay(40L)
                                            }
                                            runCatching { session.fetchInventoryFolder(destFolderId) }
                                            statusMsg = "Copied ${items.size} item${if (items.size == 1) "" else "s"} to \"$boxName\""
                                        }.onFailure { err ->
                                            statusMsg = err.message ?: "Failed to copy contents to inventory"
                                        }
                                        copyingContents = false
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("contents_copy_to_inventory"),
                            ) {
                                Text("Copy to Inventory")
                            }
                            Button(
                                enabled = !copyingContents,
                                onClick = {
                                    scope.launch {
                                        copyingContents = true
                                        runCatching {
                                            val parentId = session.receivedItemsOrObjectsFolderId()
                                            val destFolderId = runCatching {
                                                session.createInventoryFolderAsync(parentId, boxName)
                                            }.getOrElse { parentId }
                                            for (entry in items) {
                                                session.copyTaskInventoryToFolder(selectedObject.localId, destFolderId, entry.itemId)
                                                delay(40L)
                                            }
                                            delay(350L)
                                            runCatching { session.fetchInventoryFolder(destFolderId) }
                                            val worn = runCatching { session.wearFolderOutfitItems(destFolderId) }.getOrDefault(0)
                                            statusMsg = if (worn > 0) {
                                                "Copied to \"$boxName\" and wearing $worn item${if (worn == 1) "" else "s"}"
                                            } else {
                                                "Copied ${items.size} item${if (items.size == 1) "" else "s"} to \"$boxName\""
                                            }
                                        }.onFailure { err ->
                                            statusMsg = err.message ?: "Failed to copy & wear contents"
                                        }
                                        copyingContents = false
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("contents_copy_and_wear"),
                            ) {
                                Text("Copy & Wear")
                            }
                        }
                    }
                    when {
                        items == null -> Text(
                            stringResource(R.string.world_build_studio_loading_object_contents_from_simulator),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                        items.isEmpty() -> Text(
                            stringResource(R.string.world_build_studio_object_contains_no_items),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        else -> for (item in items) {
                            val runStatus = if (item.isScript) scriptStatusMap[objId to item.itemId] else null
                            Surface(
                                color = cs.surfaceContainerLow,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = if (item.isScript) Icons.Filled.Code else Icons.Filled.Description,
                                        contentDescription = item.typeLabel,
                                        tint = if (item.isScript) cs.primary else cs.onSurfaceVariant,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(item.name, style = MaterialTheme.typography.bodyMedium)
                                        val runSuffix = runStatus?.let { if (it.running) " · Running" else " · Stopped" }.orEmpty()
                                        Text("${item.typeLabel}$runSuffix", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                    }
                                    if (item.isScript) {
                                        OutlinedButton(
                                            onClick = { editingScript = item },
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_edit_script"),
                                        ) { Text(stringResource(R.string.world_build_studio_edit)) }
                                    } else if (item.isNotecard && item.assetId != null) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching { session.fetchAssetText(item.assetId!!, assetType = 7) }
                                                        .onSuccess { viewingNotecard = item.name to it }
                                                        .onFailure { statusMsg = it.message ?: "Could not load notecard" }
                                                }
                                            },
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_read_notecard"),
                                        ) { Text(stringResource(R.string.world_build_studio_read)) }
                                    }
                                    IconButton(
                                        onClick = {
                                            val destFolderId = session.receivedItemsOrObjectsFolderId()
                                            runCatching {
                                                session.copyTaskInventoryToFolder(selectedObject.localId, destFolderId, item.itemId)
                                                statusMsg = "Copied ${item.name} to Inventory"
                                            }.onFailure { err ->
                                                statusMsg = err.message ?: "Failed to copy ${item.name}"
                                            }
                                        },
                                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("contents_copy_item"),
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copy item to inventory", tint = cs.primary)
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteItem = item },
                                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("contents_delete_item"),
                                    ) {
                                        Icon(Icons.Filled.Delete, contentDescription = "Remove item", tint = cs.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        statusMsg?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }
    }

    val deleteTarget = pendingDeleteItem
    if (deleteTarget != null && selectedObject != null && objId != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = { Text("Remove from object?") },
            text = { Text("Permanently remove \"${deleteTarget.name}\" from this object's contents?") },
            dismissButton = {
                OutlinedButton(
                    onClick = { pendingDeleteItem = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.world_build_studio_close))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        session.removeTaskInventoryItem(selectedObject.localId, objId, deleteTarget.itemId)
                        statusMsg = "Removed ${deleteTarget.name}"
                        pendingDeleteItem = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_delete_confirm"),
                ) {
                    Text(stringResource(R.string.shell_more_remove))
                }
            },
        )
    }

    val openScript = editingScript
    if (openScript != null && objId != null) {
        LslScriptEditorDialog(
            host = host,
            objectId = objId,
            scriptItem = openScript,
            onDismiss = { editingScript = null },
        )
    }

    val openNotecard = viewingNotecard
    if (openNotecard != null) {
        AlertDialog(
            onDismissRequest = { viewingNotecard = null },
            title = { Text(openNotecard.first) },
            text = {
                Text(
                    openNotecard.second.ifBlank { "(Empty notecard)" },
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                Button(onClick = { viewingNotecard = null }) { Text(stringResource(R.string.world_build_studio_close)) }
            },
        )
    }

    if (showAddItemDialog && selectedObject != null) {
        var filter by remember { mutableStateOf("") }
        val candidates = remember(inventoryState, filter) {
            val all = inventoryState.items.values.flatten().filterNot { it.isLink }
            val q = filter.trim()
            val filtered = if (q.isEmpty()) all else all.filter {
                it.name.contains(q, ignoreCase = true) ||
                    InventoryActionLogic.assetTypeLabel(it.assetType).contains(q, ignoreCase = true)
            }
            filtered.sortedBy { it.name.lowercase() }.take(80)
        }
        AlertDialog(
            onDismissRequest = { showAddItemDialog = false },
            title = { Text(stringResource(R.string.world_build_studio_add_item_title)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = { Text(stringResource(R.string.world_build_studio_add_item_search)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("contents_add_item_filter"),
                    )
                    if (candidates.isEmpty()) {
                        Text(
                            text = stringResource(R.string.world_build_studio_add_item_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (invItem in candidates) {
                                Surface(
                                    color = cs.surfaceContainerLow,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable {
                                            session.copyInventoryToTask(selectedObject.localId, invItem)
                                            statusMsg = "Added ${invItem.name}"
                                            showAddItemDialog = false
                                        },
                                ) {
                                    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                        Text(invItem.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            text = InventoryActionLogic.assetTypeLabel(invItem.assetType),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddItemDialog = false }) {
                    Text(stringResource(R.string.world_build_studio_close))
                }
            },
        )
    }
}

@Composable
private fun PermissionSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun ResponsiveAxisTripleRow(
    firstValue: String,
    onFirstChange: (String) -> Unit,
    firstLabel: String,
    secondValue: String,
    onSecondChange: (String) -> Unit,
    secondLabel: String,
    thirdValue: String,
    onThirdChange: (String) -> Unit,
    thirdLabel: String,
    host: ViewerHost,
    firstTag: String? = null,
    secondTag: String? = null,
    thirdTag: String? = null,
) {
    val firstTagModifier = if (firstTag != null) Modifier.testTag(firstTag) else Modifier
    val secondTagModifier = if (secondTag != null) Modifier.testTag(secondTag) else Modifier
    val thirdTagModifier = if (thirdTag != null) Modifier.testTag(thirdTag) else Modifier
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 360.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(firstValue, onFirstChange, label = { Text(firstLabel) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput).then(firstTagModifier))
                OutlinedTextField(secondValue, onSecondChange, label = { Text(secondLabel) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput).then(secondTagModifier))
                OutlinedTextField(thirdValue, onThirdChange, label = { Text(thirdLabel) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput).then(thirdTagModifier))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(firstValue, onFirstChange, label = { Text(firstLabel) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput).then(firstTagModifier))
                    OutlinedTextField(secondValue, onSecondChange, label = { Text(secondLabel) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput).then(secondTagModifier))
                }
                OutlinedTextField(thirdValue, onThirdChange, label = { Text(thirdLabel) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput).then(thirdTagModifier))
            }
        }
    }
}

@Composable
private fun FlagToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Switch(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ShapeSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onValueChange: (Float) -> Unit) {
    ThemedLabeledSlider(
        label = label,
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        valueRange = range,
        valueFormatter = { "%.2f".format(it) },
    )
}
