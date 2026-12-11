package app.linkpoint.viewer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class BuildStudioTab(
    val label: String,
) {
    CREATE("Create"),
    OBJECT("Object"),
    SHAPE("Shape"),
    TEXTURE("Texture"),
    CONTENTS("Contents"),
}

/**
 * Full Second Life / OpenSim Build Studio panel:
 * - Create / Rez primitives in front of the avatar
 * - Object transforms, flags (Physical / Phantom / Temp / Shadows), Duplicate, Delink, For Sale
 * - Shape parameters (cuts, hollow, twist, taper, shear, revolutions)
 * - Face Texture & Material parameters (UUID, RGBA tint, repeat U/V, offset U/V, rotation, glow, fullbright)
 * - Contents (Task Inventory) + Script IDE launcher
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun BuildStudioSheet(
    host: ViewerHost,
    selectedObject: SimObject?,
    modifier: Modifier = Modifier,
    initialFaceIndex: Int = -1,
    initialTab: BuildStudioTab = if (selectedObject == null) BuildStudioTab.CREATE else BuildStudioTab.OBJECT,
    onClose: () -> Unit,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val propsMap by session.objectProperties.collectAsState()
    val taskInventories by session.taskInventories.collectAsState()
    val scriptStatusMap by session.scriptRunningStates.collectAsState()

    val objId = selectedObject?.fullId
    val inspectInfo = if (objId != null) propsMap[objId] else null

    val availableTabs =
        if (selectedObject == null) {
            listOf(BuildStudioTab.CREATE)
        } else {
            listOf(
                BuildStudioTab.CREATE,
                BuildStudioTab.OBJECT,
                BuildStudioTab.SHAPE,
                BuildStudioTab.TEXTURE,
                BuildStudioTab.CONTENTS,
            )
        }
    var activeTab by remember(selectedObject?.localId, initialTab) {
        mutableStateOf(if (initialTab in availableTabs) initialTab else availableTabs.first())
    }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var editingScript by remember { mutableStateOf<TaskInventoryItem?>(null) }
    var viewingNotecard by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(selectedObject?.localId, activeTab) {
        if (selectedObject != null && activeTab == BuildStudioTab.CONTENTS) {
            runCatching { session.requestTaskInventory(selectedObject.localId) }
        }
    }

    ThemedToolPanel(
        title =
            if (selectedObject == null) {
                "Build Studio"
            } else {
                inspectInfo?.name?.ifBlank { null } ?: "Prim #${selectedObject.localId}"
            },
        subtitle =
            if (selectedObject == null) {
                "Create & Rez Primitives"
            } else {
                "Pos %.1f, %.1f, %.1f".format(
                    selectedObject.position.x,
                    selectedObject.position.y,
                    selectedObject.position.z,
                )
            },
        accentColor = cs.primary,
        onClose = onClose,
        modifier = modifier.testTag("build_studio_sheet"),
    ) {
        if (availableTabs.size > 1) {
            TabRow(selectedTabIndex = availableTabs.indexOf(activeTab).coerceAtLeast(0)) {
                availableTabs.forEach { tab ->
                    Tab(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        text = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("build_tab_${tab.name.lowercase()}"),
                    )
                }
            }
        }

        Column(
            modifier =
                Modifier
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
                                modifier =
                                    Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("build_rez_${preset.name.lowercase()}"),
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
                                label = "Delink",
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

                BuildStudioTab.OBJECT -> {
                    if (selectedObject != null) {
                        var name by remember(selectedObject.localId, inspectInfo?.name) {
                            mutableStateOf(inspectInfo?.name ?: "Object #${selectedObject.localId}")
                        }
                        var desc by remember(selectedObject.localId, inspectInfo?.description) {
                            mutableStateOf(inspectInfo?.description.orEmpty())
                        }
                        var px by remember(selectedObject.localId) {
                            mutableStateOf("%.3f".format(selectedObject.position.x))
                        }
                        var py by remember(selectedObject.localId) {
                            mutableStateOf("%.3f".format(selectedObject.position.y))
                        }
                        var pz by remember(selectedObject.localId) {
                            mutableStateOf("%.3f".format(selectedObject.position.z))
                        }
                        var sx by remember(selectedObject.localId) {
                            mutableStateOf("%.3f".format(selectedObject.scale.x))
                        }
                        var sy by remember(selectedObject.localId) {
                            mutableStateOf("%.3f".format(selectedObject.scale.y))
                        }
                        var sz by remember(selectedObject.localId) {
                            mutableStateOf("%.3f".format(selectedObject.scale.z))
                        }
                        var physics by remember(selectedObject.localId) {
                            mutableStateOf((selectedObject.updateFlags and 0x00000001L) != 0L)
                        }
                        var phantom by remember(selectedObject.localId) {
                            mutableStateOf((selectedObject.updateFlags and 0x00000400L) != 0L)
                        }
                        var temporary by remember(selectedObject.localId) {
                            mutableStateOf((selectedObject.updateFlags and 0x00000010L) != 0L)
                        }
                        var castShadows by remember(selectedObject.localId) {
                            mutableStateOf((selectedObject.updateFlags and 0x00800000L) != 0L)
                        }
                        var saleType by remember(selectedObject.localId, inspectInfo?.saleType) {
                            mutableIntStateOf(inspectInfo?.saleType ?: 0)
                        }
                        var salePrice by remember(selectedObject.localId, inspectInfo?.salePrice) {
                            mutableStateOf((inspectInfo?.salePrice ?: 0).toString())
                        }

                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it.take(63) },
                            label = { Text("Name") },
                            singleLine = true,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                        )
                        OutlinedTextField(
                            value = desc,
                            onValueChange = { desc = it.take(127) },
                            label = { Text("Description") },
                            singleLine = true,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                        )
                        OutlinedButton(
                            onClick = {
                                session.renameObject(selectedObject.localId, name, desc)
                                statusMsg = "Saved object info"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_meta"),
                        ) { Text("Update Name & Description") }

                        ThemedSectionTitle("Position & Dimensions (m)")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                px,
                                { px = it },
                                label = { Text("X") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                            OutlinedTextField(
                                py,
                                { py = it },
                                label = { Text("Y") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                            OutlinedTextField(
                                pz,
                                { pz = it },
                                label = { Text("Z") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                sx,
                                { sx = it },
                                label = { Text("Size X") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                            OutlinedTextField(
                                sy,
                                { sy = it },
                                label = { Text("Size Y") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                            OutlinedTextField(
                                sz,
                                { sz = it },
                                label = { Text("Size Z") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                        }
                        Button(
                            onClick = {
                                session.editObjectTransform(
                                    selectedObject.localId,
                                    position =
                                        Vec3(
                                            px.toFloatOrNull() ?: selectedObject.position.x,
                                            py.toFloatOrNull() ?: selectedObject.position.y,
                                            pz.toFloatOrNull() ?: selectedObject.position.z,
                                        ),
                                    scale =
                                        Vec3(
                                            (sx.toFloatOrNull() ?: selectedObject.scale.x).coerceIn(0.01f, 64f),
                                            (sy.toFloatOrNull() ?: selectedObject.scale.y).coerceIn(0.01f, 64f),
                                            (sz.toFloatOrNull() ?: selectedObject.scale.z).coerceIn(0.01f, 64f),
                                        ),
                                )
                                statusMsg = "Applied transform"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_apply_transform"),
                        ) { Text("Apply Position & Size") }

                        ThemedSectionTitle("Prim Flags")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FlagToggle("Physical", physics) {
                                physics = it
                                session.updateObjectFlags(
                                    selectedObject.localId,
                                    physics,
                                    temporary,
                                    phantom,
                                    castShadows,
                                )
                            }
                            FlagToggle("Phantom", phantom) {
                                phantom = it
                                session.updateObjectFlags(
                                    selectedObject.localId,
                                    physics,
                                    temporary,
                                    phantom,
                                    castShadows,
                                )
                            }
                            FlagToggle("Temporary", temporary) {
                                temporary = it
                                session.updateObjectFlags(
                                    selectedObject.localId,
                                    physics,
                                    temporary,
                                    phantom,
                                    castShadows,
                                )
                            }
                            FlagToggle("Shadows", castShadows) {
                                castShadows = it
                                session.updateObjectFlags(
                                    selectedObject.localId,
                                    physics,
                                    temporary,
                                    phantom,
                                    castShadows,
                                )
                            }
                        }

                        ThemedSectionTitle("For Sale")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                0 to "Not for sale",
                                1 to "Original",
                                2 to "Copy",
                                3 to "Contents",
                            ).forEach { (code, lbl) ->
                                FilterChip(
                                    selected = saleType == code,
                                    onClick = { saleType = code },
                                    label = { Text(lbl) },
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = salePrice,
                                onValueChange = { salePrice = it.filter(Char::isDigit).take(7) },
                                label = { Text("Price (L$)") },
                                enabled = saleType > 0,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                            )
                            OutlinedButton(
                                onClick = {
                                    session.updateObjectSale(
                                        selectedObject.localId,
                                        saleType,
                                        salePrice.toIntOrNull() ?: 0,
                                    )
                                    statusMsg = "Updated sale settings"
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_sale"),
                            ) { Text("Set Sale") }
                        }
                    }
                }

                BuildStudioTab.SHAPE -> {
                    if (selectedObject != null) {
                        var params by remember(selectedObject.localId) { mutableStateOf(selectedObject.params) }
                        ThemedSectionTitle("Prim Type Preset")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (preset in PrimPreset.entries) {
                                FilterChip(
                                    selected =
                                        params.pathCurve == preset.pathCurve &&
                                            (params.profileCurve and 0x0F) == preset.profileCurve,
                                    onClick = {
                                        params =
                                            params.copy(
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
                        ShapeSlider("Hollow", params.profileHollow, 0f..0.95f) {
                            params = params.copy(profileHollow = it)
                        }
                        ShapeSlider("Path Cut Begin", params.pathBegin, 0f..0.95f) {
                            params = params.copy(pathBegin = minOf(it, params.pathEnd - 0.02f))
                        }
                        ShapeSlider("Path Cut End", params.pathEnd, 0.05f..1f) {
                            params = params.copy(pathEnd = maxOf(it, params.pathBegin + 0.02f))
                        }
                        ShapeSlider("Profile Cut Begin", params.profileBegin, 0f..0.95f) {
                            params = params.copy(profileBegin = minOf(it, params.profileEnd - 0.02f))
                        }
                        ShapeSlider("Profile Cut End", params.profileEnd, 0.05f..1f) {
                            params = params.copy(profileEnd = maxOf(it, params.profileBegin + 0.02f))
                        }
                        ShapeSlider("Twist", params.twist, -1f..1f) { params = params.copy(twist = it) }
                        ShapeSlider("Twist Begin", params.twistBegin, -1f..1f) {
                            params = params.copy(twistBegin = it)
                        }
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
                        ) { Text("Apply Shape Parameters") }
                    }
                }

                BuildStudioTab.TEXTURE -> {
                    if (selectedObject != null) {
                        val te =
                            selectedObject.textures ?: TextureEntry(
                                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                                emptyMap(),
                            )
                        var faceIdx by remember(selectedObject.localId, initialFaceIndex) {
                            mutableIntStateOf(initialFaceIndex)
                        }
                        val curFace =
                            remember(selectedObject.localId, faceIdx, te) {
                                if (faceIdx < 0) te.default else te.face(faceIdx)
                            }
                        var texUuidStr by remember(faceIdx, selectedObject.localId) {
                            mutableStateOf(curFace.textureId.toString())
                        }
                        var repU by remember(faceIdx, selectedObject.localId) {
                            mutableStateOf("%.2f".format(curFace.repeatU))
                        }
                        var repV by remember(faceIdx, selectedObject.localId) {
                            mutableStateOf("%.2f".format(curFace.repeatV))
                        }
                        var offU by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.offsetU) }
                        var offV by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.offsetV) }
                        var glow by remember(faceIdx, selectedObject.localId) { mutableFloatStateOf(curFace.glow) }
                        var fullbright by remember(faceIdx, selectedObject.localId) {
                            mutableStateOf(curFace.fullbright)
                        }
                        var tintR by remember(faceIdx, selectedObject.localId) {
                            mutableFloatStateOf(curFace.color.getOrNull(0) ?: 1f)
                        }
                        var tintG by remember(faceIdx, selectedObject.localId) {
                            mutableFloatStateOf(curFace.color.getOrNull(1) ?: 1f)
                        }
                        var tintB by remember(faceIdx, selectedObject.localId) {
                            mutableFloatStateOf(curFace.color.getOrNull(2) ?: 1f)
                        }
                        var alpha by remember(faceIdx, selectedObject.localId) {
                            mutableFloatStateOf(curFace.color.getOrNull(3) ?: 1f)
                        }

                        ThemedSectionTitle("Target Face")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = faceIdx < 0,
                                onClick = { faceIdx = -1 },
                                label = { Text("All Faces") },
                            )
                            for (f in 0..7) {
                                FilterChip(selected = faceIdx == f, onClick = { faceIdx = f }, label = { Text("F$f") })
                            }
                        }
                        OutlinedTextField(
                            value = texUuidStr,
                            onValueChange = { texUuidStr = it.trim() },
                            label = { Text("Texture UUID") },
                            singleLine = true,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                repU,
                                { repU = it },
                                label = { Text("Repeat U") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                            OutlinedTextField(
                                repV,
                                { repV = it },
                                label = { Text("Repeat V") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier =
                                    Modifier.weight(1f).onFocusChanged {
                                        host.worldInput.textInputFocused = it.isFocused
                                    },
                            )
                            OutlinedButton(
                                onClick = { texUuidStr = FaceAppearance.BLANK_ID.toString() },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) { Text("Blank") }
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
                                val parsedTex =
                                    runCatching {
                                        UUID.fromString(texUuidStr)
                                    }.getOrDefault(curFace.textureId)
                                val updatedFace =
                                    curFace.copy(
                                        textureId = parsedTex,
                                        color = floatArrayOf(tintR, tintG, tintB, alpha),
                                        repeatU = repU.toFloatOrNull() ?: curFace.repeatU,
                                        repeatV = repV.toFloatOrNull() ?: curFace.repeatV,
                                        glow = glow,
                                        offsetU = offU,
                                        offsetV = offV,
                                        fullbright = fullbright,
                                    )
                                val updatedTe =
                                    if (faceIdx < 0) {
                                        te.copyWithDefault(updatedFace, clearExplicit = true)
                                    } else {
                                        te.withFace(faceIdx, updatedFace)
                                    }
                                session.updateObjectTextureEntry(selectedObject.localId, updatedTe)
                                statusMsg = "Updated texture & appearance"
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_apply_texture"),
                        ) { Text("Apply Texture & Color") }
                    }
                }

                BuildStudioTab.CONTENTS -> {
                    if (selectedObject != null) {
                        val items = objId?.let { taskInventories[it] }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedSectionTitle("Object Contents (${items?.size ?: "…"})")
                            IconButton(
                                onClick = { session.requestTaskInventory(selectedObject.localId) },
                                modifier =
                                    Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("contents_refresh"),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Refresh contents")
                            }
                        }
                        when {
                            items == null -> {
                                Text(
                                    "Loading object contents from simulator…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }

                            items.isEmpty() -> {
                                Text(
                                    "Object contains no items.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }

                            else -> {
                                for (item in items) {
                                    val runStatus = if (item.isScript) scriptStatusMap[objId to item.itemId] else null
                                    Surface(
                                        color = cs.surfaceContainerLow,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector =
                                                    if (item.isScript) {
                                                        Icons.Filled.Code
                                                    } else {
                                                        Icons.Filled.Description
                                                    },
                                                contentDescription = item.typeLabel,
                                                tint = if (item.isScript) cs.primary else cs.onSurfaceVariant,
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(item.name, style = MaterialTheme.typography.bodyMedium)
                                                val runSuffix =
                                                    runStatus
                                                        ?.let {
                                                            if (it.running) " · Running" else " · Stopped"
                                                        }.orEmpty()
                                                Text(
                                                    "${item.typeLabel}$runSuffix",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cs.onSurfaceVariant,
                                                )
                                            }
                                            if (item.isScript) {
                                                OutlinedButton(
                                                    onClick = { editingScript = item },
                                                    modifier =
                                                        Modifier
                                                            .defaultMinSize(minHeight = 40.dp)
                                                            .testTag("contents_edit_script"),
                                                ) { Text("Edit") }
                                            } else if (item.isNotecard && item.assetId != null) {
                                                OutlinedButton(
                                                    onClick = {
                                                        scope.launch {
                                                            runCatching {
                                                                session.fetchAssetText(item.assetId!!, assetType = 7)
                                                            }.onSuccess {
                                                                viewingNotecard = item.name to it
                                                            }.onFailure {
                                                                statusMsg = it.message ?: "Could not load notecard"
                                                            }
                                                        }
                                                    },
                                                    modifier =
                                                        Modifier
                                                            .defaultMinSize(minHeight = 40.dp)
                                                            .testTag("contents_read_notecard"),
                                                ) { Text("Read") }
                                            }
                                            IconButton(
                                                onClick = {
                                                    session.removeTaskInventoryItem(
                                                        selectedObject.localId,
                                                        objId,
                                                        item.itemId,
                                                    )
                                                    statusMsg = "Removed ${item.name}"
                                                },
                                                modifier =
                                                    Modifier
                                                        .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                                                        .testTag("contents_delete_item"),
                                            ) {
                                                Icon(
                                                    Icons.Filled.Delete,
                                                    contentDescription = "Remove item",
                                                    tint = cs.error,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        statusMsg?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = cs.primary)
        }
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
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewingNotecard = null },
            title = { Text(openNotecard.first) },
            text = {
                Text(
                    openNotecard.second.ifBlank { "(Empty notecard)" },
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                Button(onClick = { viewingNotecard = null }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun FlagToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Switch(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ShapeSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("%.2f".format(value), style = MaterialTheme.typography.labelSmall)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
        )
    }
}
