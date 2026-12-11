package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.*
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridService
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import java.io.File
import java.time.*
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class MoreBackResult<T>(
    val stack: List<T>,
    val restoredTab: Tab?,
)

internal object MoreRouteStack {
    fun <T> push(stack: List<T>, target: T): List<T> =
        if (stack.lastOrNull() == target) stack else stack + target

    fun <T> stepBack(stack: List<T>, returnTab: Tab?): MoreBackResult<T> {
        if (stack.isEmpty()) return MoreBackResult(emptyList(), null)
        val popped = stack.dropLast(1)
        val restored = if (popped.isEmpty()) returnTab else null
        return MoreBackResult(popped, restored)
    }

    fun <T : Enum<T>> encode(stack: List<T>): List<String> = stack.map { it.name }

    fun <T : Enum<T>> decode(names: List<String>, entries: List<T>): List<T> =
        names.mapNotNull { name -> entries.firstOrNull { it.name == name } }
}

private enum class MoreSection(val title: String) {
    AVATAR_CREATION("Avatar & Creation"),
    WORLD_SOCIAL("World & Social"),
    VIEWER_SYSTEM("Viewer & System"),
}

private enum class MoreScreen(
    val label: String,
    val shortTitle: String = label,
    val subtitle: String = "",
    val icon: ImageVector = Icons.Filled.Settings,
    val section: MoreSection? = null,
    val isQuickTile: Boolean = false,
) {
    INVENTORY(
        label = "Inventory",
        shortTitle = "Inventory",
        subtitle = "Folders, wearables & items",
        icon = Icons.Filled.Inventory2,
        isQuickTile = true,
    ),
    OUTFITS(
        label = "Outfits, wear & shape",
        shortTitle = "Outfits",
        subtitle = "Looks, attachments & shape",
        icon = Icons.Filled.Checkroom,
        isQuickTile = true,
    ),
    GROUPS(
        label = "Groups",
        shortTitle = "Groups",
        subtitle = "Notices, roles & tags",
        icon = Icons.Filled.Groups,
        isQuickTile = true,
    ),
    GRID_SEARCH(
        label = "Grid search",
        shortTitle = "Grid Search",
        subtitle = "Places, people & events",
        icon = Icons.Filled.Search,
        isQuickTile = true,
    ),
    GESTURES(
        label = "Gestures",
        subtitle = "Trigger animations, sounds & text",
        icon = Icons.Filled.RecordVoiceOver,
        section = MoreSection.AVATAR_CREATION,
    ),
    ASSET_UPLOAD(
        label = "Upload local assets",
        subtitle = "Import textures, sounds & animations",
        icon = Icons.Filled.CloudUpload,
        section = MoreSection.AVATAR_CREATION,
    ),
    CONTROLS(
        label = "Controls & keybindings",
        subtitle = "Movement pad, camera & shortcuts",
        icon = Icons.Filled.Gamepad,
        section = MoreSection.AVATAR_CREATION,
    ),
    AREA_SEARCH(
        label = "Area search",
        subtitle = "Find, inspect, touch & sit on nearby objects",
        icon = Icons.Filled.Radar,
        section = MoreSection.WORLD_SOCIAL,
    ),
    PARCEL(
        label = "Land & parcel admin",
        subtitle = "Parcel info, media & access tools",
        icon = Icons.Filled.Landscape,
        section = MoreSection.WORLD_SOCIAL,
    ),
    SOUND(
        label = "Sound, voice & media",
        subtitle = "Audio mix, parcel stream & WebRTC",
        icon = Icons.AutoMirrored.Filled.VolumeUp,
        section = MoreSection.WORLD_SOCIAL,
    ),
    CONTACTS(
        label = "Contacts",
        subtitle = "Saved resident notes & links",
        icon = Icons.Filled.Contacts,
        section = MoreSection.WORLD_SOCIAL,
    ),
    BLOCKED(
        label = "Blocked & muted",
        subtitle = "Manage muted residents & objects",
        icon = Icons.Filled.Block,
        section = MoreSection.WORLD_SOCIAL,
    ),
    CALENDAR(
        label = "Calendar event (.ics)",
        subtitle = "Create & export in-world invites",
        icon = Icons.Filled.Event,
        section = MoreSection.WORLD_SOCIAL,
    ),
    MCP_AGENT(
        label = "MCP Agent Server",
        subtitle = "Local AI bridge, permissions & kill switch",
        icon = Icons.Filled.SmartToy,
        section = MoreSection.VIEWER_SYSTEM,
    ),
    SETTINGS(
        label = "Settings & appearance",
        subtitle = "Themes, layout packs & graphics",
        icon = Icons.Filled.Settings,
        section = MoreSection.VIEWER_SYSTEM,
    ),
    DIAGNOSTICS(
        label = "Diagnostics & bug reports",
        subtitle = "Connection health, logs & reports",
        icon = Icons.Filled.BugReport,
        section = MoreSection.VIEWER_SYSTEM,
    ),
    DEVELOPER_SETTINGS(
        label = "Developer settings",
        icon = Icons.Filled.Build,
        section = null,
    ),
}

@Composable
fun MoreScreen(
    host: ViewerHost,
    returnTab: Tab? = null,
    onReturnToTab: (Tab) -> Unit = {},
    onClearReturnTab: () -> Unit = {},
) {
    var backStack by rememberSaveable(
        stateSaver = listSaver(
            save = { stack -> MoreRouteStack.encode(stack) },
            restore = { names -> MoreRouteStack.decode(names, MoreScreen.entries) },
        ),
    ) { mutableStateOf<List<MoreScreen>>(emptyList()) }
    val openSettingsRequested by host.openSettingsRequested.collectAsState()
    LaunchedEffect(openSettingsRequested) {
        if (openSettingsRequested) {
            backStack = listOf(MoreScreen.SETTINGS)
            host.openSettingsRequested.value = false
        }
    }
    val mcpMoreReq by host.pendingMoreNavigation.collectAsState()
    LaunchedEffect(mcpMoreReq) {
        val req = mcpMoreReq ?: return@LaunchedEffect
        val targetName = req.second
        if (targetName == null) {
            onClearReturnTab()
            backStack = emptyList()
        } else {
            MoreScreen.entries.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.let { target ->
                onClearReturnTab()
                backStack = listOf(target)
            }
        }
        host.consumeMoreNavigation(req.first)
    }
    val s = backStack.lastOrNull()
    LaunchedEffect(s) {
        host.reportMoreSubscreen(s?.name)
    }
    val navigateBack: () -> Unit = {
        val result = MoreRouteStack.stepBack(backStack, returnTab)
        backStack = result.stack
        result.restoredTab?.let(onReturnToTab)
    }
    BackHandler(enabled = s != null, onBack = navigateBack)
    if (s == null) {
        val cs = MaterialTheme.colorScheme
        val layout = LocalLinkpointLayout.current
        val navChrome = layout.navChrome
        val presence by host.session.presenceConfig.collectAsState()
        val quickTiles = remember { MoreScreen.entries.filter { it.isQuickTile } }
        val openItem: (MoreScreen) -> Unit = { target ->
            onClearReturnTab()
            backStack = MoreRouteStack.push(backStack, target)
        }

        val hubSpacing = SettingsThemeStyle.listSpacing(layout)
        val profileShape = when (navChrome) {
            NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
            NavChrome.PIP_BOY -> RoundedCornerShape(3.dp)
            NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(6.dp)
            NavChrome.LIQUID_GLASS -> RoundedCornerShape(26.dp)
            NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> RoundedCornerShape(14.dp)
            NavChrome.PSP_XMB -> RoundedCornerShape(10.dp)
            NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(24.dp)
            else -> MaterialTheme.shapes.large
        }
        val tileShape = when (navChrome) {
            NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
            NavChrome.PIP_BOY -> RoundedCornerShape(2.dp)
            NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(5.dp)
            NavChrome.LIQUID_GLASS -> RoundedCornerShape(20.dp)
            NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> RoundedCornerShape(12.dp)
            NavChrome.PSP_XMB -> RoundedCornerShape(10.dp)
            NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(18.dp)
            else -> MaterialTheme.shapes.medium
        }
        val sectionShape = when (navChrome) {
            NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
            NavChrome.PIP_BOY -> RoundedCornerShape(3.dp)
            NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(6.dp)
            NavChrome.LIQUID_GLASS -> RoundedCornerShape(22.dp)
            NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> RoundedCornerShape(14.dp)
            NavChrome.PSP_XMB -> RoundedCornerShape(10.dp)
            NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(20.dp)
            else -> MaterialTheme.shapes.medium
        }
        val profileSurfaceColor = when (navChrome) {
            NavChrome.PIP_BOY -> cs.background
            NavChrome.STARGATE_COMMAND -> cs.surfaceContainer
            NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> cs.surfaceContainer
            NavChrome.LIQUID_GLASS -> Color.Transparent
            NavChrome.FRUTIGER_AERO -> cs.surfaceContainerHigh.copy(alpha = 0.84f)
            NavChrome.PSP_XMB -> cs.surfaceContainerLow.copy(alpha = 0.78f)
            NavChrome.MAC_AQUA -> cs.surface
            NavChrome.M3_EXPRESSIVE -> cs.surfaceContainerHigh
            else -> cs.surfaceContainerHigh
        }
        val tileSurfaceColor = when (navChrome) {
            NavChrome.PIP_BOY -> cs.background
            NavChrome.STARGATE_COMMAND -> cs.surfaceContainerLow
            NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> cs.surfaceContainer
            NavChrome.LIQUID_GLASS -> Color.Transparent
            NavChrome.FRUTIGER_AERO -> cs.surfaceContainerHigh.copy(alpha = 0.80f)
            NavChrome.PSP_XMB -> cs.surfaceContainerLow.copy(alpha = 0.72f)
            NavChrome.MAC_AQUA -> cs.surfaceContainerLow
            NavChrome.M3_EXPRESSIVE -> cs.surfaceContainer
            else -> cs.surfaceContainer
        }
        val sectionSurfaceColor = when (navChrome) {
            NavChrome.PIP_BOY -> cs.background
            NavChrome.STARGATE_COMMAND -> cs.surfaceContainerLow
            NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> cs.surfaceContainer
            NavChrome.LIQUID_GLASS -> cs.surfaceContainerLow.copy(alpha = 0.76f)
            NavChrome.FRUTIGER_AERO -> cs.surfaceContainerLow.copy(alpha = 0.82f)
            NavChrome.PSP_XMB -> cs.surfaceContainerLow.copy(alpha = 0.70f)
            NavChrome.MAC_AQUA -> cs.surface
            NavChrome.M3_EXPRESSIVE -> cs.surfaceContainerLow
            else -> cs.surfaceContainerLow
        }
        val cardBorder = when (navChrome) {
            NavChrome.PIP_BOY -> BorderStroke(1.25.dp, cs.primary.copy(alpha = 0.70f))
            NavChrome.STARGATE_COMMAND -> BorderStroke(1.25.dp, cs.primary.copy(alpha = 0.48f))
            NavChrome.LIQUID_GLASS, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> null
            NavChrome.FRUTIGER_AERO -> BorderStroke(1.dp, Color.White.copy(alpha = 0.40f))
            NavChrome.PSP_XMB -> BorderStroke(0.75.dp, cs.primary.copy(alpha = 0.34f))
            NavChrome.MAC_AQUA -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.75f))
            NavChrome.M3_EXPRESSIVE -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f))
            else -> if (layout.borderWidth > 0.dp) BorderStroke(layout.borderWidth, cs.outlineVariant) else null
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(hubSpacing.coerceAtLeast(10.dp)),
        ) {
            item(key = "my_profile") {
                val dotColor = when (presence.status) {
                    PresenceStatus.ONLINE -> cs.primary
                    PresenceStatus.AWAY -> cs.tertiary
                    PresenceStatus.BUSY -> cs.error
                }
                val residentTitle = if (navChrome == NavChrome.PIP_BOY) {
                    "[ ${host.activeAccountLabel().uppercase()} ]"
                } else {
                    host.activeAccountLabel()
                }
                val profileDecor = when (navChrome) {
                    NavChrome.LIQUID_GLASS -> Modifier.themedLiquidGlass(cornerRadius = 26.dp, alpha = 0.80f, refractionStrength = 0.9f)
                    NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> Modifier.bevel3DFrame(raised = true, thickness = 2.dp)
                    NavChrome.FRUTIGER_AERO -> Modifier.frutigerAeroGloss(cornerRadius = 14.dp, tint = cs.surfaceContainerHigh)
                    else -> Modifier
                }
                Surface(
                    shape = profileShape,
                    color = profileSurfaceColor,
                    border = cardBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(profileDecor)
                        .clip(profileShape)
                        .clickable(role = Role.Button) { host.openOwnProfile() }
                        .testTag("more_item_my_profile"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(if (navChrome == NavChrome.PIP_BOY || navChrome == NavChrome.STARGATE_COMMAND || navChrome == NavChrome.TOP_PIVOT) RoundedCornerShape(0.dp) else CircleShape)
                                .background(cs.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AccountCircle,
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = residentTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (navChrome == NavChrome.PIP_BOY) cs.primary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                                Text(
                                    text = if (layout.uppercaseHeaders) presence.status.label.uppercase() else presence.status.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "My profile · Bio, picks, classifieds & notes",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = if (navChrome == NavChrome.PIP_BOY || navChrome == NavChrome.STARGATE_COMMAND) cs.primary else cs.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "quick_tiles") {
                val metroTileColors = listOf(
                    cs.primary to cs.onPrimary,
                    cs.secondary to cs.onSecondary,
                    cs.tertiary to cs.onTertiary,
                    cs.primaryContainer to cs.onPrimaryContainer,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("more_quick_tiles"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    quickTiles.chunked(2).forEachIndexed { rowIdx, rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowItems.forEachIndexed { colIdx, tile ->
                                val tileIndex = rowIdx * 2 + colIdx
                                if (navChrome == NavChrome.TOP_PIVOT) {
                                    // Authentic Windows Phone 7 / Metro 0dp solid-accent Live Tile
                                    val (liveBg, liveFg) = metroTileColors[tileIndex % metroTileColors.size]
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 96.dp)
                                            .background(liveBg, RectangleShape)
                                            .clickable(role = Role.Button) { openItem(tile) }
                                            .padding(12.dp)
                                            .testTag("more_item_${tile.name.lowercase()}"),
                                    ) {
                                        Icon(
                                            imageVector = tile.icon,
                                            contentDescription = null,
                                            tint = liveFg,
                                            modifier = Modifier
                                                .size(30.dp)
                                                .align(Alignment.Center),
                                        )
                                        Text(
                                            text = tile.shortTitle.lowercase(),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = liveFg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.align(Alignment.BottomStart),
                                        )
                                    }
                                } else {
                                    val tileDecor = when (navChrome) {
                                        NavChrome.LIQUID_GLASS -> Modifier.themedLiquidGlass(cornerRadius = 20.dp, alpha = 0.76f, refractionStrength = 0.85f)
                                        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> Modifier.bevel3DFrame(raised = true, thickness = 1.5.dp)
                                        NavChrome.FRUTIGER_AERO -> Modifier.frutigerAeroGloss(cornerRadius = 12.dp, tint = cs.surfaceContainerHigh)
                                        else -> Modifier
                                    }
                                    Surface(
                                        shape = tileShape,
                                        color = tileSurfaceColor,
                                        border = cardBorder,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 68.dp)
                                            .then(tileDecor)
                                            .clip(tileShape)
                                            .clickable(role = Role.Button) { openItem(tile) }
                                            .testTag("more_item_${tile.name.lowercase()}"),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(
                                                        when (navChrome) {
                                                            NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(12.dp)
                                                            NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
                                                            else -> MaterialTheme.shapes.small
                                                        },
                                                    )
                                                    .background(
                                                        if (navChrome == NavChrome.PIP_BOY) cs.primary.copy(alpha = 0.16f)
                                                        else cs.primaryContainer.copy(alpha = 0.72f),
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = tile.icon,
                                                    contentDescription = null,
                                                    tint = if (navChrome == NavChrome.PIP_BOY) cs.primary else cs.onPrimaryContainer,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = SettingsThemeStyle.formatTitle(tile.shortTitle, layout),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = tile.subtitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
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

            MoreSection.entries.forEach { section ->
                val sectionItems = MoreScreen.entries.filter { it.section == section }
                item(key = "section_${section.name}") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemedSectionTitle(section.title)
                        Surface(
                            shape = sectionShape,
                            color = sectionSurfaceColor,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                sectionItems.forEachIndexed { idx, m ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 56.dp)
                                            .clickable(role = Role.Button) { openItem(m) }
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                            .testTag("more_item_${m.name.lowercase()}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = m.icon,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = m.label,
                                                style = MaterialTheme.typography.bodyLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (m.subtitle.isNotBlank()) {
                                                Text(
                                                    text = m.subtitle,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    if (idx < sectionItems.lastIndex) {
                                        HorizontalDivider(
                                            color = cs.outlineVariant.copy(alpha = 0.55f),
                                            modifier = Modifier.padding(start = 48.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = navigateBack,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("more_back_button"),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (backStack.size == 1 && returnTab != null) {
                        "Back to ${returnTab.label}"
                    } else {
                        "Back"
                    },
                )
            }
            Text(
                text = s.label,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (returnTab != null && backStack.size == 1) {
                AssistChip(
                    onClick = navigateBack,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Public,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(returnTab.label) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("more_return_tab_chip"),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        when (s) {
            MoreScreen.GRID_SEARCH -> GridSearchScreen(host)
            MoreScreen.OUTFITS -> OutfitsAppearanceScreen(host)
            MoreScreen.INVENTORY -> InventoryScreen(host)
            MoreScreen.ASSET_UPLOAD -> AssetUploadScreen(host)
            MoreScreen.GESTURES -> GesturesScreen(host)
            MoreScreen.AREA_SEARCH -> Box(Modifier.fillMaxSize().padding(12.dp)) { AreaSearchPanel(host = host) }
            MoreScreen.CONTROLS -> ControlsSettingsScreen(host)
            MoreScreen.GROUPS -> GroupsScreen(host)
            MoreScreen.PARCEL -> ParcelAdminScreen(host)
            MoreScreen.SOUND -> SoundScreen(host)
            MoreScreen.BLOCKED -> BlockedListScreen(host)
            MoreScreen.CONTACTS -> ContactsScreen(host)
            MoreScreen.CALENDAR -> CalendarScreen()
            MoreScreen.SETTINGS -> SettingsScreen(
                host = host,
                onOpenControls = {
                    backStack = MoreRouteStack.push(backStack, MoreScreen.CONTROLS)
                },
                onOpenDeveloperSettings = {
                    backStack = MoreRouteStack.push(backStack, MoreScreen.DEVELOPER_SETTINGS)
                },
            )
            MoreScreen.DEVELOPER_SETTINGS -> DeveloperSettingsScreen(
                host = host,
                onOpenBugReports = {
                    backStack = MoreRouteStack.push(backStack, MoreScreen.DIAGNOSTICS)
                },
            )
            MoreScreen.MCP_AGENT -> McpControlCenterScreen(host)
            MoreScreen.DIAGNOSTICS -> DiagnosticsScreen(host)
        }
    }
}

@Composable
private fun ContactsScreen(host: ViewerHost) {
    val contacts by host.contacts.collectAsState()
    var editing by remember { mutableStateOf<Contact?>(null) }
    val ctx = LocalContext.current
    if (contacts.isEmpty()) { Empty("Save friends from the People tab to keep them here."); return }
    val e = editing
    if (e != null) { ContactEditor(e, onSave = { host.saveContact(it); editing = null }, onCancel = { editing = null }); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(contacts.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
            val contactUuid = remember(c.id) { runCatching { java.util.UUID.fromString(c.id) }.getOrNull() }
            SafeListItem(
                headlineContent = {
                    Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                supportingContent = {
                    Text(
                        text = listOf(
                            c.note.takeIf { it.isNotBlank() },
                            c.links.joinToString(", ") { it.label }.takeIf { it.isNotBlank() },
                        ).filterNotNull().joinToString(" · ").ifBlank { "No note or links" },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (contactUuid != null) {
                            IconButton(
                                onClick = { host.openProfile(contactUuid, c.name) },
                                modifier = Modifier.testTag("contact_open_profile_${c.id}"),
                            ) {
                                Icon(Icons.Filled.Person, contentDescription = "Open profile for ${c.name}")
                            }
                        }
                        IconButton({ host.deleteContact(c.id) }) { Icon(Icons.Filled.Delete, "Delete") }
                    }
                },
                modifier = Modifier.clickable(role = Role.Button) { editing = c },
            )
            Row(Modifier.padding(start = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in c.links.filter { it.url != null }) AssistChip(onClick = {
                    // Only validated http(s) links are ever stored, so this cannot open anything else.
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(l.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, label = { Text(l.label) })
            }
        }
    }
}

@Composable
private fun ContactEditor(c: Contact, onSave: (Contact) -> Unit, onCancel: () -> Unit) {
    var note by remember { mutableStateOf(c.note) }
    var links by remember { mutableStateOf(c.links) }
    var service by remember { mutableStateOf(LinkService.TELEGRAM) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(c.name, style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(note, { note = it.take(Contacts.MAX_NOTE) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
        Text("Links", style = MaterialTheme.typography.labelLarge)
        for (l in links) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${l.service.name.lowercase()}: ${l.label}", Modifier.weight(1f))
            TextButton({ links = links - l }) { Text("Remove") }
        }
        Row(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (s in LinkService.entries) FilterChip(service == s, { service = s }, label = { Text(s.name.lowercase()) })
        }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; error = null },
            label = { Text("Username, id or address") },
            singleLine = true,
            isError = error != null,
            supportingText = {
                error?.let {
                    Text(it, modifier = Modifier.linkpointPoliteStatus())
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton({
            when (val r = Contacts.normalizeLink(service, input)) {
                is LinkResult.Ok -> { links = links.filter { it.service != service } + r.link; input = "" }
                is LinkResult.Error -> error = r.message
            }
        }) { Text("Add link") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onSave(c.copy(note = note, links = links, updatedAt = System.currentTimeMillis())) }) { Text("Save") }
            TextButton(onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun CalendarScreen() {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf("") }
    var where by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("60") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Turn an event you read in a group notice into a calendar file for any calendar app.", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(start, { start = it; error = null }, label = { Text("Start (local, e.g. 2026-11-05 19:30)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) }, label = { Text("Length in minutes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(where, { where = it }, label = { Text("Where (region / SLurl)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(details, { details = it }, label = { Text("Details") }, modifier = Modifier.fillMaxWidth())
        error?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }
        Button(enabled = title.isNotBlank() && start.isNotBlank(), onClick = {
            try {
                val startAt = LocalDateTime.parse(start.trim().replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant()
                val len = minutes.toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("Enter a length in minutes.")
                val ics = Ics.build(IcsEvent(java.util.UUID.randomUUID().toString() + "@linkpoint", title.trim(), startAt, startAt.plusSeconds(len * 60), details.ifBlank { null }, where.ifBlank { null }, reminders = listOf(15)))
                shareCalendarIcs(ctx, Ics.fileName(title), ics)
            } catch (e: DateTimeParseException) { error = "Use the form 2026-11-05 19:30."
            } catch (e: IllegalArgumentException) { error = e.message }
        }) { Text("Create and share .ics") }
    }
}

internal fun shareCalendarIcs(ctx: Context, name: String, ics: String) {
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, name).apply { writeText(ics) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/calendar").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Save event").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
internal fun SettingsScreen(
    host: ViewerHost,
    onOpenControls: () -> Unit = {},
    onOpenDeveloperSettings: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activeLayout = LocalLinkpointLayout.current
    val currentPalette by host.palette.collectAsState()
    val currentLayout by host.layout.collectAsState()
    val activePalette = Palettes.byKey(currentPalette)
    val activeGroup = activePalette.family()

    val skyIbl by host.dynamicSkyIbl.collectAsState()
    val shadowDetail by host.shadowDetail.collectAsState()
    val shadowScale by host.shadowResolutionScale.collectAsState()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsState()
    val glowOn by host.glowOn.collectAsState()
    val drawDistanceMeters by host.drawDistanceMeters.collectAsState()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsState()
    val lodFactor by host.lodFactor.collectAsState()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsState()
    val batterySaver by host.batterySaverEnabled.collectAsState()
    val vramBudgetMb by host.vramBudgetMb.collectAsState()
    val maxArc by host.maxAvatarComplexity.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val lovenseConfig by host.lovenseConfig.collectAsState()
    val lovenseStatus by host.lovenseStatus.collectAsState()
    val lovenseScope = rememberCoroutineScope()
    var lovenseHostText by rememberSaveable(lovenseConfig.host) { mutableStateOf(lovenseConfig.host) }
    var lovenseHttpPortText by rememberSaveable(lovenseConfig.httpPort) { mutableStateOf(lovenseConfig.httpPort.toString()) }
    var lovenseHttpsPortText by rememberSaveable(lovenseConfig.httpsPort) { mutableStateOf(lovenseConfig.httpsPort.toString()) }
    var lovenseFeedback by remember { mutableStateOf<String?>(null) }
    var lovenseBusy by remember { mutableStateOf(false) }
    var showLovenseControl by remember { mutableStateOf(false) }
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsState()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsState()
    val autoSaveDownloads by host.bugReporter.autoSaveToDownloadsEnabled.collectAsState()
    val developerMode by host.developerModeEnabled.collectAsState()
    val performanceMonitor by host.performanceMonitorEnabled.collectAsState()
    val reportCount by host.bugReporter.reports.collectAsState()
    val settingsView = LocalView.current
    var showRlvaAudit by remember { mutableStateOf(false) }
    var showAppearanceSheet by rememberSaveable { mutableStateOf(false) }

    val graphicsLabel = remember(
        drawDistanceMeters,
        maxDrawnObjects,
        lodFactor,
        dynamicResolution,
        shadowDetail,
        shadowScale,
        glowOn,
        skyIbl,
        gpuSkinning,
        vramBudgetMb,
        maxArc,
        batterySaver,
    ) {
        val snap = GraphicsQualitySnapshot(
            drawDistanceMeters = drawDistanceMeters,
            maxDrawnObjects = maxDrawnObjects,
            lodFactor = lodFactor,
            dynamicResolutionEnabled = dynamicResolution,
            shadowDetail = shadowDetail,
            shadowResolutionScale = shadowScale,
            glowOn = glowOn,
            dynamicSkyIbl = skyIbl,
            gpuSkinningEnabled = gpuSkinning,
            vramBudgetMb = vramBudgetMb,
            maxAvatarComplexity = maxArc,
        )
        val base = WorldRenderOptimization.matchingPreset(snap)?.label
            ?: "Custom (~${GraphicsPreset.byLevel(WorldRenderOptimization.nearestPresetLevel(snap)).label})"
        if (batterySaver) "$base · 30 FPS Eco" else base
    }

    val listGap = SettingsThemeStyle.listSpacing(activeLayout)
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("settings_screen_root"),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(activeLayout.spacingUnit + 4.dp),
            verticalArrangement = Arrangement.spacedBy(listGap),
        ) {
            item(key = "settings_brand_header") {
                SettingsHeroBanner(
                    host = host,
                    palette = activePalette,
                    layout = activeLayout,
                    activeGraphicsLabel = graphicsLabel,
                )
            }
            item(key = "settings_appearance_panel") {
                val crtEnabled by host.crtEffectsEnabled.collectAsState()
                AppearanceStudioLauncherCard(
                    currentLayoutKey = currentLayout,
                    currentPaletteKey = currentPalette,
                    crtEffectsEnabled = crtEnabled,
                    onOpenStudio = { showAppearanceSheet = true },
                )
            }
            item(key = "settings_graphics_panel") {
                GraphicsSettingsPanel(
                    host = host,
                    presetGroup = activeGroup,
                )
            }
            item(key = "settings_local_region_panel") {
                LocalRegionSettingsPanel(
                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                )
            }
            item(key = "settings_controls_panel") {
                val inputCfg by host.worldInput.config.collectAsState()
                val connectedPads by host.worldInput.connectedGamepads.collectAsState()
                val presetName = remember(inputCfg) { inputCfg.matchingGamepadPreset()?.label ?: "Custom" }
                val jumpPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.JUMP_FLY_UP] ?: 0)
                val flyPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.TOGGLE_FLY] ?: 0)

                ThemedToolPanel(
                    title = "Controls & Input",
                    subtitle = if (connectedPads.isNotEmpty()) {
                        "${connectedPads.first()} · $presetName Gamepad"
                    } else if (hapticsEnabled) {
                        "Tactile haptics active · $presetName SL Controls"
                    } else {
                        "Tactile haptics off · $presetName SL Controls"
                    },
                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, activeGroup, cs, lp),
                ) {
                    ThemedSwitchRow(
                        title = "Tactile Haptic Feedback",
                        summary = if (hapticsEnabled) {
                            "Enabled — crisp touch feedback for 3D object picks, HUD taps, movement controls, and settings toggles (follows system haptic settings)"
                        } else {
                            "Disabled — no vibration feedback for 3D viewport or settings controls"
                        },
                        checked = hapticsEnabled,
                        onCheckedChange = { enabled ->
                            host.setHapticFeedbackEnabled(enabled)
                            if (enabled) {
                                // Immediate confirmation pulse when re-enabling haptics
                                LinkpointHaptics.performToggle(settingsView, checked = true, enabled = true)
                            }
                        },
                        modifier = Modifier.testTag("settings_haptics_toggle"),
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = cs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Controller: L-Stick Move · R-Stick Camera · Jump $jumpPad · Fly $flyPad",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    FilledTonalButton(
                        onClick = onOpenControls,
                        shape = buttonShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_open_controls"),
                    ) {
                        Icon(Icons.Filled.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Visual Game Controller & Key Mapping (SL Defaults)")
                    }
                }
            }
            item(key = "settings_advanced_panel") {
                ThemedToolPanel(
                    title = "Advanced & RLVa",
                    subtitle = if (rlvaEnabled) "RLVa active (${rlvaRestrictions.size} restrictions)" else "RLVa disabled",
                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                ) {
                    ThemedSwitchRow(
                        title = "Enable RLVa (RestrainedLove API)",
                        summary = if (rlvaEnabled) "Active (${rlvaRestrictions.size} restrictions) — objects you wear can issue @commands"
                        else "Off by default — all scripted viewer restrictions are ignored",
                        checked = rlvaEnabled,
                        onCheckedChange = { host.setRlvaEnabled(it) },
                        modifier = Modifier.testTag("settings_rlva_toggle"),
                    )
                    if (rlvaEnabled) {
                        OutlinedButton(
                            onClick = { showRlvaAudit = !showRlvaAudit },
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_rlva_audit_button"),
                        ) {
                            Text(if (showRlvaAudit) "Hide Active Restrictions" else "Inspect Active Restrictions (${rlvaRestrictions.size})")
                        }
                    }
                    if (showRlvaAudit) {
                        RlvaAuditSheet(host = host, onClose = { showRlvaAudit = false })
                    }
                }
            }
            item(key = "settings_lovense_panel") {
                ThemedToolPanel(
                    title = "Lovense Haptics (Standard API)",
                    subtitle = when {
                        !lovenseConfig.enabled -> "Disabled (opt-in)"
                        lovenseStatus.panicStopped -> "Paused · Panic stop active"
                        lovenseStatus.toys.isNotEmpty() -> "${lovenseStatus.toys.size} toy(s) · Cap ${lovenseConfig.intensityCap}/20"
                        else -> "Enabled · ${lovenseConfig.host} · Cap ${lovenseConfig.intensityCap}/20"
                    },
                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                ) {
                    ThemedSwitchRow(
                        title = "Enable Lovense Standard API",
                        summary = if (lovenseConfig.enabled) {
                            "Relays consented OwnerSay haptic commands to Lovense Remote / Connect on your phone or LAN"
                        } else {
                            "Off by default — no local network traffic and no Bluetooth permissions required"
                        },
                        checked = lovenseConfig.enabled,
                        onCheckedChange = { host.setLovenseEnabled(it) },
                        modifier = Modifier.testTag("settings_lovense_toggle"),
                    )
                    if (lovenseConfig.enabled) {
                        OutlinedTextField(
                            value = lovenseHostText,
                            onValueChange = { lovenseHostText = it },
                            label = { Text("Companion Host (127.0.0.1 or LAN IP)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_lovense_host_field"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = lovenseHttpPortText,
                                onValueChange = { lovenseHttpPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                label = { Text("HTTP Port") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_lovense_http_port_field"),
                            )
                            OutlinedTextField(
                                value = lovenseHttpsPortText,
                                onValueChange = { lovenseHttpsPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                label = { Text("HTTPS Port") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_lovense_https_port_field"),
                            )
                        }
                        ThemedSwitchRow(
                            title = "Use local .lovense.club HTTPS",
                            summary = "Uses scoped TLS only for loopback and private LAN *.lovense.club endpoints",
                            checked = lovenseConfig.useHttps,
                            onCheckedChange = { useHttps ->
                                host.updateLovenseEndpoint(
                                    host = lovenseHostText,
                                    httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                    httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                    useHttps = useHttps,
                                )
                            },
                            modifier = Modifier.testTag("settings_lovense_https_toggle"),
                        )
                        OutlinedButton(
                            onClick = {
                                val candidateHost = lovenseHostText.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
                                if (!LovenseLocalTlsPolicy.isAllowedLocalEndpointHost(candidateHost)) {
                                    lovenseFeedback = "Host must be 127.0.0.1, localhost, or a private LAN IP / .lovense.club host."
                                } else {
                                    host.updateLovenseEndpoint(
                                        host = candidateHost,
                                        httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                        httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                        useHttps = lovenseConfig.useHttps,
                                    )
                                    lovenseFeedback = "Saved endpoint: ${LovenseLocalTlsPolicy.buildCommandUrl(host.lovenseConfig.value)}"
                                }
                            },
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_lovense_save_endpoint_button"),
                        ) {
                            Text("Save Endpoint")
                        }
                        ThemedLabeledSlider(
                            label = "Intensity Cap",
                            value = lovenseConfig.intensityCap.toFloat(),
                            onValueChange = { host.setLovenseIntensityCap(it.roundToInt()) },
                            sliderModifier = Modifier.testTag("settings_lovense_intensity_slider"),
                            valueRange = LovenseConfig.MIN_INTENSITY_CAP.toFloat()..LovenseConfig.MAX_INTENSITY_CAP.toFloat(),
                            steps = LovenseConfig.MAX_INTENSITY_CAP - LovenseConfig.MIN_INTENSITY_CAP - 1,
                            unit = SliderValueUnit.INTEGER,
                            valueFormatter = { v -> "${v.roundToInt()} / 20 (${v.roundToInt() * 5}%)" },
                            summary = "Clamps all scripted Function and Pattern motor levels to this ceiling",
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                enabled = !lovenseBusy,
                                onClick = {
                                    lovenseBusy = true
                                    lovenseFeedback = "Discovering toys…"
                                    lovenseScope.launch {
                                        try {
                                            val res = host.discoverLovenseToys()
                                            lovenseFeedback = if (res.ok) {
                                                if (res.toys.isEmpty()) "Connected — no paired toys reported"
                                                else "Found ${res.toys.size} toy(s): ${res.toys.joinToString { it.displayName }}"
                                            } else {
                                                "Discovery failed: ${res.message}"
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            lovenseFeedback = "Discovery error: ${e.message ?: "unreachable"}"
                                        } finally {
                                            lovenseBusy = false
                                        }
                                    }
                                },
                                shape = buttonShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_lovense_discover_button"),
                            ) {
                                Text("Discover Toys")
                            }
                            OutlinedButton(
                                enabled = !lovenseBusy,
                                onClick = {
                                    lovenseBusy = true
                                    lovenseFeedback = "Sending test pulse…"
                                    lovenseScope.launch {
                                        try {
                                            val res = host.sendLovenseTestPulse()
                                            lovenseFeedback = if (res.ok) "Test pulse sent!" else "Test pulse failed: ${res.message}"
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            lovenseFeedback = "Test pulse error: ${e.message ?: "unreachable"}"
                                        } finally {
                                            lovenseBusy = false
                                        }
                                    }
                                },
                                shape = buttonShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_lovense_test_pulse_button"),
                            ) {
                                Text("Test Pulse")
                            }
                        }
                        val statusLine = lovenseFeedback ?: lovenseStatus.lastError?.let { "Error: $it" }
                        if (!statusLine.isNullOrBlank()) {
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (lovenseStatus.lastError != null) cs.error else cs.onSurfaceVariant,
                                modifier = Modifier.linkpointPoliteStatus(),
                            )
                        }
                        if (lovenseStatus.toys.isNotEmpty()) {
                            ThemedSectionTitle("Discovered Toys (${lovenseStatus.toys.size})")
                            for (toy in lovenseStatus.toys) {
                                val bat = if (toy.battery >= 0) "${toy.battery}%" else "—"
                                Text(
                                    text = "• ${toy.displayName} (${if (toy.connected) "Online" else "Offline"}, Battery: $bat)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                )
                            }
                        }
                        if (lovenseConfig.trustedOwners.isNotEmpty()) {
                            ThemedSectionTitle("Trusted Owners (${lovenseConfig.trustedOwners.size})")
                            for (ownerId in lovenseConfig.trustedOwners) {
                                val label = host.session.knownName(ownerId) ?: ownerId.toString().take(13)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { host.revokeLovenseOwner(ownerId) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    ) {
                                        Text("Revoke")
                                    }
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { showLovenseControl = !showLovenseControl },
                            shape = buttonShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_lovense_control_button"),
                        ) {
                            Text(if (showLovenseControl) "Hide Control & Panic Stop" else "Open Control & Panic Stop Sheet")
                        }
                        if (showLovenseControl) {
                            LovenseControlSheet(host = host, onClose = { showLovenseControl = false })
                        }
                    }
                }
            }
            storageAndCacheSettingsItems(host)
            item(key = "settings_diagnostics_panel") {
                ThemedToolPanel(
                    title = "Developer & Diagnostics",
                    subtitle = "${reportCount.size} recorded · ${if (autoCapture) "auto-capture on" else "auto-capture off"}",
                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.DIAGNOSTICS, activeGroup, cs, lp),
                ) {
                    FilledTonalButton(
                        onClick = onOpenDeveloperSettings,
                        shape = buttonShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .testTag("settings_open_developer_settings"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Developer Settings",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "3D HUD: ${if (developerMode) "On" else "Off"} · Log Export: ${if (autoSaveDownloads) "On" else "Off"} · Perf: ${if (performanceMonitor) "On" else "Off"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAppearanceSheet) {
        AppearanceBottomSheet(
            host = host,
            onDismiss = { showAppearanceSheet = false },
        )
    }
}

@Composable
private fun LocalRegionSettingsPanel(accentColor: androidx.compose.ui.graphics.Color) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val prefs = remember(context) { Prefs(context) }
    val status by LocalGridRuntime.status.collectAsState()
    var enabled by remember { mutableStateOf(prefs.localGridEnabled) }
    var shareable by remember { mutableStateOf(prefs.localGridShareable) }
    val loginUrl = (status as? LocalGridStatus.Hosting)?.loginUrl
    val inviteCode = (status as? LocalGridStatus.Hosting)?.inviteCode
    val effectiveEnabled = enabled || status is LocalGridStatus.Starting || status is LocalGridStatus.Hosting

    LaunchedEffect(status) {
        if (status is LocalGridStatus.Failed) enabled = false
    }

    fun applySettings(run: Boolean, lan: Boolean) {
        enabled = run
        shareable = lan
        prefs.localGridEnabled = run
        prefs.localGridShareable = lan
        val intent = Intent(context, LocalGridService::class.java)
            .putExtra(LocalGridService.EXTRA_ENABLED, run)
            .putExtra(LocalGridService.EXTRA_SHAREABLE, lan)
        if (run) {
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        } else {
            context.stopService(intent)
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
    }

    ThemedToolPanel(
        title = "Your Local Region",
        subtitle = when {
            status is LocalGridStatus.Starting -> "Starting the single-region simulator"
            status is LocalGridStatus.Hosting && shareable -> "Running · visitors on this Wi-Fi/LAN can join"
            status is LocalGridStatus.Hosting -> "Running · this device only"
            status is LocalGridStatus.Failed -> "Could not start · ${(status as LocalGridStatus.Failed).message}"
            else -> "Host the fixed Linkpoint single-region sandbox"
        },
        accentColor = accentColor,
    ) {
        Text(
            "A compact, single-region OpenSim-compatible sandbox with terrain, objects, local chat and a starter inventory. Resident names and inventory identities are saved on this device. After starting it, choose On-device Local Region on the login screen. Public-internet hosting, scripts and physics are not available in this first runtime.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = "Run local region",
            summary = if (effectiveEnabled) "A foreground notification keeps the region available while Linkpoint runs"
            else "Start or stop the simulator on this device",
            checked = effectiveEnabled,
            onCheckedChange = { applySettings(it, shareable) },
            modifier = Modifier.testTag("settings_local_region_toggle"),
        )
        Text("Access", style = MaterialTheme.typography.labelLarge)
        Column(Modifier.selectableGroup()) {
            listOf(false to "Device only", true to "Share on Wi-Fi/LAN").forEach { (lan, label) ->
                ThemedRadioRow(
                    title = label,
                    summary = if (lan) "Other Linkpoint viewers on the same local network can visit"
                    else "Only this app on this device can connect",
                    selected = shareable == lan,
                    onClick = { applySettings(effectiveEnabled, lan) },
                    modifier = Modifier.testTag(if (lan) "settings_local_region_lan" else "settings_local_region_device"),
                )
            }
        }
        if (loginUrl != null && status is LocalGridStatus.Hosting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(loginUrl, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { clipboard.setText(AnnotatedString(loginUrl)) }) {
                    Text("Copy")
                }
            }
            if (shareable && inviteCode != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Invite code: $inviteCode", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(inviteCode)) }) {
                        Text("Copy")
                    }
                }
                Text(
                    "Add this login URL as a custom grid on the visiting Linkpoint, then use the invite code as its password. Anyone with the shared code can choose a resident name. Use trusted Wi-Fi only; traffic is not encrypted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (status is LocalGridStatus.Failed) {
            Text(
                (status as LocalGridStatus.Failed).message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (shareable && effectiveEnabled) {
            Text(
                "The share address appears after the server starts. Visitors enter it as a custom grid login URL.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DiagnosticsScreen(host: ViewerHost) {
    DiagnosticsAndBugReportsContent(host)
}

private enum class BlockFilter(val label: String) {
    ALL("All"),
    RESIDENTS("Residents"),
    OBJECTS("Objects"),
}

@Composable
internal fun BlockedListScreen(host: ViewerHost) {
    val entries by host.session.muteList.collectAsState()
    var filter by rememberSaveable { mutableStateOf(BlockFilter.ALL) }
    var search by rememberSaveable { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filtered = remember(entries, filter, search) {
        val q = search.trim().lowercase()
        entries.filter { e ->
            val typeOk = when (filter) {
                BlockFilter.ALL -> true
                BlockFilter.RESIDENTS -> e.type == MuteType.AGENT || e.type == MuteType.BY_NAME
                BlockFilter.OBJECTS -> e.type == MuteType.OBJECT
            }
            val queryOk = q.isEmpty() ||
                e.name.lowercase().contains(q) ||
                (e.id != MuteListCodec.NULL_UUID && e.id.toString().lowercase().contains(q))
            typeOk && queryOk
        }.sortedWith(compareBy<MuteEntry> { it.type.code }.thenBy { it.name.lowercase() })
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (f in BlockFilter.entries) {
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = { Text(f.label) },
                            modifier = Modifier.testTag("blocked_filter_${f.name.lowercase()}"),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.testTag("blocked_add_button"),
                ) { Text("Add block") }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Filter blocked residents & objects") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("blocked_search_input"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (filtered.isEmpty()) {
            Empty(
                if (entries.isEmpty()) "Nobody and nothing is blocked."
                else "No blocked entries match the current filter.",
            )
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(
                    filtered,
                    key = { e -> "${e.type.code}:${e.id}:${e.name}" },
                ) { entry ->
                    val displayName = entry.name.ifBlank {
                        host.session.knownName(entry.id) ?: "—"
                    }
                    val detail = buildString {
                        append(entry.type.label)
                        if (entry.id != MuteListCodec.NULL_UUID) {
                            append(" · ")
                            append(entry.id)
                        }
                    }
                    SafeListItem(
                        headlineContent = {
                            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        trailingContent = {
                            OutlinedButton(
                                onClick = { host.session.unmuteEntry(entry) },
                                modifier = Modifier.testTag("blocked_unblock_${entry.id}_${entry.name}"),
                            ) { Text("Unblock") }
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    if (showAddDialog) {
        AddBlockDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { uuid, name, type ->
                when (type) {
                    MuteType.BY_NAME -> host.session.muteByName(name)
                    MuteType.OBJECT -> if (uuid != null) host.session.muteEntity(uuid, name, isObject = true)
                    else -> if (uuid != null) host.session.muteEntity(uuid, name, isObject = false)
                }
                showAddDialog = false
            },
        )
    }
}

@Composable
private fun AddBlockDialog(
    onDismiss: () -> Unit,
    onAdd: (uuid: java.util.UUID?, name: String, type: MuteType) -> Unit,
) {
    var selectedType by remember { mutableStateOf(MuteType.AGENT) }
    var name by remember { mutableStateOf("") }
    var uuidInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to block list") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (t in listOf(MuteType.AGENT, MuteType.OBJECT, MuteType.BY_NAME)) {
                        FilterChip(
                            selected = selectedType == t,
                            onClick = { selectedType = t; error = null },
                            label = { Text(t.label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(if (selectedType == MuteType.BY_NAME) "Exact object/resident name" else "Display name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (selectedType != MuteType.BY_NAME) {
                    OutlinedTextField(
                        value = uuidInput,
                        onValueChange = { uuidInput = it; error = null },
                        label = { Text("UUID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedType == MuteType.BY_NAME) {
                        if (name.isBlank()) {
                            error = "Enter a name to block."
                        } else {
                            onAdd(null, name.trim(), MuteType.BY_NAME)
                        }
                    } else {
                        val parsed = runCatching { java.util.UUID.fromString(uuidInput.trim()) }.getOrNull()
                        if (parsed == null || parsed == MuteListCodec.NULL_UUID) {
                            error = "Enter a valid non-null UUID."
                        } else {
                            onAdd(parsed, name.trim(), selectedType)
                        }
                    }
                },
            ) { Text("Block") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

