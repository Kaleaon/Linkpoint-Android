package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeLayoutPack
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.*
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.buildLcarsElbowPath
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.drawTopHairlineRule
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.crystal.LinkpointCrystal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private val PRESET_GROUP_ORDER = listOf(
    PaletteFamily.TERMINAL_NEON,
    PaletteFamily.CONSOLE_AMBER,
    PaletteFamily.METAL_JEWEL,
    PaletteFamily.DAYLIGHT,
)

private val STATIC_PALETTE_FILTER_FAMILIES = listOf(PaletteFamily.ALL) + PRESET_GROUP_ORDER

private enum class ThemeStudioTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
    val tag: String,
) {
    CUSTOMIZE(R.string.theme_studio_tab_customize, LinkpointIcons.System.Sliders, "appearance_tab_customize"),
    PALETTES(R.string.theme_studio_tab_palettes, LinkpointIcons.System.ThemeStudio, "appearance_tab_palettes"),
    LAYOUTS(R.string.theme_studio_tab_layouts, LinkpointIcons.Nav.TilesGrid, "appearance_tab_layouts"),
}

internal fun isCustomThemeDraftDirty(
    draftTheme: CustomTheme,
    persistedTheme: CustomTheme?,
    activePalette: PaletteDef,
): Boolean {
    val fallbackColors = CustomThemeCodec.fallbackColorsForPalette(activePalette)
    val baseline = persistedTheme
        ?: CustomThemeCodec.themeFromPalette(activePalette, name = activePalette.name)
    if (draftTheme.name != baseline.name) return true
    for (token in CustomThemeCodec.EDITABLE_THEME_TOKENS) {
        val draftHex = CustomThemeCodec.normalizeHexColor(
            draftTheme.colors[token.key] ?: fallbackColors[token.key] ?: "#FFFFFF",
        )
        val baseHex = CustomThemeCodec.normalizeHexColor(
            baseline.colors[token.key] ?: fallbackColors[token.key] ?: "#FFFFFF",
        )
        if (draftHex != baseHex) return true
    }
    return false
}

/**
 * Reusable three-tab Theme Studio (`Customize`, `Palettes`, `Layouts`) rendered inside a
 * [ModalBottomSheet], accessible from both the Login screen and Settings / viewer header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceBottomSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val savedCustomTheme by host.customTheme.collectAsStateWithLifecycle()
    val activeLayout by host.activeLayoutPack.collectAsStateWithLifecycle()
    val layoutKey = activeLayout.key
    val crtEffectsEnabled by host.crtEffectsEnabled.collectAsStateWithLifecycle()
    val glassEffectsEnabled by host.glassEffectsEnabled.collectAsStateWithLifecycle()
    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    var family by remember { mutableStateOf(PaletteFamily.ALL) }
    var activeTab by rememberSaveable { mutableStateOf(ThemeStudioTab.CUSTOMIZE) }
    val context = LocalContext.current
    val systemDarkTheme = isSystemInDarkTheme()
    val uiMode = LocalConfiguration.current.uiMode
    val activePalette = Palettes.byKey(paletteKey)
    val resolvedActivePalette = remember(context, activePalette.key, activeLayout.key, systemDarkTheme, uiMode) {
        if (!activePalette.isDynamicPalette()) {
            activePalette
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val rawDynamicScheme = if (systemDarkTheme) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
            val dynamicScheme = buildLinkpointColorScheme(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = activeLayout,
            )
            val dynamicExtra = buildLinkpointExtraColors(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = activeLayout,
                scheme = dynamicScheme,
            )
            CustomThemeCodec.paletteFromDynamicColors(
                scheme = dynamicScheme,
                extra = dynamicExtra,
                darkTheme = systemDarkTheme,
            )
        } else {
            val fallback = Palettes.dynamicFallbackFor(darkTheme = systemDarkTheme)
            PaletteDef(
                key = activePalette.key,
                name = activePalette.name,
                light = fallback.light,
                note = activePalette.note,
                c = fallback.c,
                surfaceDim = fallback.surfaceDim,
                surfaceContainerLowest = fallback.surfaceContainerLowest,
                surfaceContainerLow = fallback.surfaceContainerLow,
                surfaceContainer = fallback.surfaceContainer,
                surfaceContainerHigh = fallback.surfaceContainerHigh,
                surfaceContainerHighest = fallback.surfaceContainerHighest,
                surfaceBright = fallback.surfaceBright,
                effects = fallback.effects,
                desktopAdaptation = fallback.desktopAdaptation,
            )
        }
    }
    val fallbackColors = remember(resolvedActivePalette) {
        CustomThemeCodec.fallbackColorsForPalette(resolvedActivePalette)
    }
    var persistedRevision by remember { mutableIntStateOf(0) }
    val persistedCustomTheme = remember(savedCustomTheme, paletteKey, persistedRevision) {
        CustomThemeCodec.parsePersistedOrNull(host.prefs.customThemeJson)
    }
    var draftTheme by remember(resolvedActivePalette) {
        mutableStateOf(
            savedCustomTheme ?: CustomThemeCodec.themeFromPalette(
                resolvedActivePalette,
                name = resolvedActivePalette.name,
            ),
        )
    }
    LaunchedEffect(savedCustomTheme, resolvedActivePalette) {
        val external = savedCustomTheme
        if (external != null && external != draftTheme) {
            draftTheme = external
        } else if (external == null && draftTheme.active) {
            draftTheme = CustomThemeCodec.themeFromPalette(
                resolvedActivePalette,
                name = resolvedActivePalette.name,
            )
        }
    }

    val isDirty = remember(draftTheme, persistedCustomTheme, resolvedActivePalette) {
        isCustomThemeDraftDirty(
            draftTheme = draftTheme,
            persistedTheme = persistedCustomTheme,
            activePalette = resolvedActivePalette,
        )
    }
    val latestIsDirty by rememberUpdatedState(isDirty)

    var showUnsavedChangesDialog by remember { mutableStateOf(false) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var editingToken by remember { mutableStateOf<EditableThemeToken?>(null) }
    var editingTokenPreEditDraft by remember { mutableStateOf<CustomTheme?>(null) }
    var editingTokenPreEditLiveTheme by remember { mutableStateOf<CustomTheme?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var validationErrors by remember { mutableStateOf<List<ThemeValidationError>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val performUiAudio = rememberUiAudioPerformer()
    val performHaptic = rememberHapticPerformer()

    val requestDismiss: () -> Unit = {
        if (latestIsDirty) {
            showUnsavedChangesDialog = true
        } else {
            onDismiss()
        }
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            if (targetValue == SheetValue.Hidden && latestIsDirty) {
                showUnsavedChangesDialog = true
                false
            } else {
                true
            }
        },
    )

    fun applyPaletteSelection(
        nextPaletteKey: String,
        nextLayoutKey: String? = null,
    ) {
        val prevPaletteKey = host.palette.value
        val prevLayoutKey = host.layout.value
        val prevSavedTheme = CustomThemeCodec.parsePersistedOrNull(host.prefs.customThemeJson)
        val prevLiveTheme = host.customTheme.value
        val prevDraftTheme = draftTheme
        val hadCustomTheme = prevSavedTheme != null || prevLiveTheme != null
        val nextPaletteName = Palettes.byKey(nextPaletteKey).name

        if (nextLayoutKey != null) {
            host.setLayout(nextLayoutKey)
        }
        host.setPalette(nextPaletteKey)
        persistedRevision++

        if (hadCustomTheme) {
            scope.launch {
                val _ = showUndoSnackbar(
                    hostState = snackbarHostState,
                    message = context.getString(R.string.theme_studio_palette_switched_snackbar, nextPaletteName),
                    undoLabel = context.getString(R.string.theme_studio_action_undo),
                ) {
                    if (nextLayoutKey != null) {
                        host.setLayout(prevLayoutKey)
                    }
                    host.setPalette(prevPaletteKey)
                    if (prevSavedTheme != null) {
                        host.saveCustomTheme(prevSavedTheme)
                    }
                    if (prevLiveTheme != null && prevLiveTheme != prevSavedTheme) {
                        host.setCustomThemePreview(prevLiveTheme)
                        draftTheme = prevDraftTheme
                    } else if (prevSavedTheme != null) {
                        draftTheme = prevSavedTheme
                    }
                    persistedRevision++
                }
            }
        }
    }

    val useVoidBackground = activeLayout.useVoidBackground
    val isLightPaletteDraft = remember(draftTheme.colors, fallbackColors, resolvedActivePalette.light) {
        CustomThemeCodec.isLightPalette(
            colors = draftTheme.colors,
            fallbackColors = fallbackColors,
            fallbackLight = resolvedActivePalette.light,
        )
    }
    val contrastWarnings = remember(
        draftTheme.colors,
        fallbackColors,
        useVoidBackground,
        resolvedActivePalette.light,
    ) {
        CustomThemeCodec.auditCustomThemeContrast(
            colors = draftTheme.colors,
            fallbackColors = fallbackColors,
            useVoidBackground = useVoidBackground,
            fallbackLight = resolvedActivePalette.light,
        )
    }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri != null && json != null) {
            scope.launch {
                val writeOutcome = withContext(Dispatchers.IO) {
                    writeThemeTextToUri(context, uri, json)
                }
                writeOutcome.fold(
                    onSuccess = {
                        errorMessage = null
                        validationErrors = emptyList()
                        statusMessage = context.getString(R.string.theme_studio_status_exported)
                    },
                    onFailure = { err ->
                        statusMessage = null
                        validationErrors = emptyList()
                        errorMessage = context.getString(
                            R.string.theme_studio_error_export_failed,
                            err.toUserFacingError(
                                context = context,
                                fallbackResId = R.string.core_error_generic,
                                logTag = "ThemeStudio",
                            ),
                        )
                    },
                )
            }
        }
    }

    val importDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val readOutcome = withContext(Dispatchers.IO) {
                    readThemeTextFromUri(context, uri, maxBytes = CustomThemeCodec.MAX_THEME_FILE_SIZE)
                }
                readOutcome.fold(
                    onSuccess = { raw ->
                        val validation = host.importCustomThemeJson(raw)
                        val importedTheme = validation.theme
                        if (validation.valid && importedTheme != null) {
                            draftTheme = importedTheme
                            persistedRevision++
                            errorMessage = null
                            validationErrors = emptyList()
                            statusMessage = context.getString(R.string.theme_studio_status_imported, importedTheme.name)
                        } else {
                            statusMessage = null
                            errorMessage = null
                            validationErrors = validation.errors
                        }
                    },
                    onFailure = { err ->
                        statusMessage = null
                        validationErrors = emptyList()
                        errorMessage = context.getString(
                            R.string.theme_studio_error_file_import,
                            err.toUserFacingError(
                                context = context,
                                fallbackResId = R.string.theme_studio_error_unable_read_file,
                                logTag = "ThemeStudio",
                            ),
                        )
                    },
                )
            }
        }
    }

    val subtitlePaletteName = savedCustomTheme?.name ?: activePalette.name
    val sheetTitle = SettingsThemeStyle.formatTitle(stringResource(R.string.theme_studio_sheet_title), activeLayout)
    val resolvedErrorMessage = errorMessage ?: validationErrors
        .takeIf { it.isNotEmpty() }
        ?.map { it.formatLocalized() }
        ?.joinToString("; ")

    ThemedBottomSheet(
        onDismissRequest = requestDismiss,
        sheetState = sheetState,
        paneTitleText = sheetTitle,
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        canDismiss = !isDirty,
        onDismissBlocked = { showUnsavedChangesDialog = true },
    ) {
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        val sheetMaxWidth = if (adaptiveSpec.maxWidth != androidx.compose.ui.unit.Dp.Unspecified) {
            adaptiveSpec.maxWidth
        } else {
            640.dp
        }
        Box(
            modifier = Modifier
                .widthIn(max = sheetMaxWidth)
                .fillMaxWidth()
                .fillMaxHeight(0.88f),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                val sheetPad = activeLayout.spacingUnit.coerceIn(10.dp, 18.dp)
                val sheetGap = activeLayout.look.gap.coerceIn(8.dp, 16.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceBright.copy(alpha = 0.35f))
                        .padding(horizontal = sheetPad, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LinkpointCrystal(
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("appearance_sheet_crystal"),
                        animated = true,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = sheetTitle,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${activeLayout.name} · $subtitlePaletteName",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedIconButton(
                        onClick = {
                            if (!latestIsDirty) {
                                emitModalCloseAudio?.invoke()
                            }
                            requestDismiss()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("appearance_sheet_close"),
                        playInteractionSound = false,
                    ) {
                        Icon(
                            LinkpointIcons.Action.Close,
                            contentDescription = stringResource(R.string.theme_studio_close_sheet_cd),
                        )
                    }
                }
                val isCompactStudioViewport = rememberIsCompactViewport()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = sheetPad)
                        .selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (tab in ThemeStudioTab.entries) {
                        val selected = activeTab == tab
                        val tabColor = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val density = LocalDensity.current
                        val containerWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
                        val compactTabLayout = currentEffectiveFontScale() >= 1.5f || containerWidthDp < 360.dp
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .audioSelectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    sound = UiInteractionSound.TAB_SWITCH,
                                    onClick = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        activeTab = tab
                                    },
                                )
                                .testTag(tab.tag),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    vertical = 8.dp,
                                    horizontal = if (compactTabLayout) 2.dp else 4.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(
                                    if (compactTabLayout) 2.dp else LocalLinkpointLook.current.densityTokens.compactSpacing,
                                ),
                            ) {
                                if (!compactTabLayout && !isCompactStudioViewport) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        tint = tabColor,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Text(
                                    text = stringResource(tab.labelRes),
                                    style = if (compactTabLayout) {
                                        MaterialTheme.typography.labelSmall
                                    } else {
                                        MaterialTheme.typography.labelLarge
                                    },
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = tabColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    ),
                            )
                        }
                    }
                }
                ThemedHorizontalDivider()

                when (activeTab) {
                    ThemeStudioTab.CUSTOMIZE -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(sheetPad),
                            verticalArrangement = Arrangement.spacedBy(sheetGap),
                        ) {
                            item(key = "custom_theme_studio_body") {
                                CustomThemeStudioTabContent(
                                    draftTheme = draftTheme,
                                    fallbackColors = fallbackColors,
                                    contrastWarnings = contrastWarnings,
                                    errorMessage = resolvedErrorMessage,
                                    statusMessage = statusMessage,
                                    onDismissError = {
                                        errorMessage = null
                                        validationErrors = emptyList()
                                    },
                                    onRenameTheme = { nextName ->
                                        val updated = draftTheme.copy(
                                            active = true,
                                            name = nextName.take(CustomThemeCodec.MAX_THEME_NAME_LENGTH),
                                        )
                                        draftTheme = updated
                                        statusMessage = null
                                        host.setCustomThemePreview(updated)
                                    },
                                    onSelectToken = { token ->
                                        editingTokenPreEditDraft = draftTheme
                                        editingTokenPreEditLiveTheme = host.customTheme.value
                                        editingToken = token
                                    },
                                    useVoidBackground = useVoidBackground,
                                    activeLayoutName = activeLayout.name,
                                    isLightPalette = isLightPaletteDraft,
                                )
                            }
                        }
                        CustomThemeStudioFooter(
                            onSave = {
                                val toSave = draftTheme.copy(
                                    version = CustomThemeCodec.SCHEMA_VERSION,
                                    active = true,
                                    name = CustomThemeCodec.normalizeThemeName(draftTheme.name),
                                )
                                draftTheme = toSave
                                host.saveCustomTheme(toSave)
                                persistedRevision++
                                errorMessage = null
                                validationErrors = emptyList()
                                statusMessage = context.getString(R.string.theme_studio_status_saved)
                            },
                            onShareLink = {
                                val link = CustomThemeCodec.encodeShareLink(draftTheme.copy(version = CustomThemeCodec.SCHEMA_VERSION, active = true))
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.theme_studio_clipboard_label), link))
                                errorMessage = null
                                validationErrors = emptyList()
                                statusMessage = context.getString(R.string.theme_studio_status_share_copied)
                            },
                            onExportJson = {
                                val toExport = draftTheme.copy(version = CustomThemeCodec.SCHEMA_VERSION, active = true)
                                pendingExportJson = CustomThemeCodec.toJsonString(toExport, pretty = true)
                                val _ = exportDocLauncher.safeLaunch(CustomThemeCodec.exportFileName(toExport)) {
                                    pendingExportJson = null
                                    statusMessage = null
                                    validationErrors = emptyList()
                                    errorMessage = context.getString(R.string.picker_file_unavailable)
                                }
                            },
                            onImportJson = {
                                errorMessage = null
                                validationErrors = emptyList()
                                val _ = importDocLauncher.safeLaunch(arrayOf("application/json", "text/plain", "*/*")) {
                                    statusMessage = null
                                    validationErrors = emptyList()
                                    errorMessage = context.getString(R.string.picker_file_unavailable)
                                }
                            },
                            onReset = {
                                val hasThemeToReset = persistedCustomTheme != null || isDirty || savedCustomTheme != null
                                if (hasThemeToReset) {
                                    showResetConfirmDialog = true
                                } else {
                                    host.resetCustomTheme()
                                    persistedRevision++
                                    draftTheme = CustomThemeCodec.themeFromPalette(
                                        resolvedActivePalette,
                                        name = resolvedActivePalette.name,
                                    )
                                    errorMessage = null
                                    validationErrors = emptyList()
                                    statusMessage = context.getString(R.string.theme_studio_status_reset, activePalette.name)
                                }
                            },
                        )
                    }

                    ThemeStudioTab.PALETTES -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("appearance_palettes_list"),
                            contentPadding = PaddingValues(sheetPad),
                            verticalArrangement = Arrangement.spacedBy(sheetGap),
                        ) {
                            item(key = "palettes_live_preview") {
                                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                    LiveDesignPreviewCard(
                                        activeLayout = activeLayout,
                                        activePalette = activePalette,
                                        crtEffectsEnabled = uiEffects.crtEffectsEnabled,
                                        glassEffectsEnabled = glassEffectsEnabled && !uiEffects.glassPausedByPowerPolicy,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                        glassPausedByPowerPolicy = uiEffects.glassPausedByPowerPolicy,
                                        largeTypeEnabled = largeTypeEnabled,
                                    )
                                    FeaturedDesignCombosStrip(
                                        currentLayoutKey = layoutKey,
                                        currentPaletteKey = paletteKey,
                                        onSelectCombo = { combo ->
                                            applyPaletteSelection(
                                                nextPaletteKey = combo.paletteKey,
                                                nextLayoutKey = combo.layoutKey,
                                            )
                                        },
                                    )
                                }
                            }
                            item(key = "section_colour_packs") {
                                AppearanceColourPackSection(
                                    currentPaletteKey = paletteKey,
                                    selectedFamily = family,
                                    onSelectFamily = { family = it },
                                    onSelectPalette = { nextKey ->
                                        applyPaletteSelection(nextPaletteKey = nextKey)
                                    },
                                )
                            }
                        }
                    }

                    ThemeStudioTab.LAYOUTS -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(sheetPad),
                            verticalArrangement = Arrangement.spacedBy(sheetGap),
                        ) {
                            item(key = "layouts_live_preview") {
                                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                    LiveDesignPreviewCard(
                                        activeLayout = activeLayout,
                                        activePalette = activePalette,
                                        crtEffectsEnabled = uiEffects.crtEffectsEnabled,
                                        glassEffectsEnabled = glassEffectsEnabled && !uiEffects.glassPausedByPowerPolicy,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                        glassPausedByPowerPolicy = uiEffects.glassPausedByPowerPolicy,
                                        largeTypeEnabled = largeTypeEnabled,
                                    )
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(R.string.settings_compact_density_title),
                                            summary = stringResource(
                                                if (compactDensityEnabled) {
                                                    R.string.settings_compact_density_summary_on
                                                } else {
                                                    R.string.settings_compact_density_summary_off
                                                },
                                            ),
                                            checked = compactDensityEnabled,
                                            onCheckedChange = {
                                                performHaptic(HapticEffect.CHIP_TAP)
                                                host.setCompactDensityEnabled(it)
                                            },
                                            modifier = Modifier
                                                .padding(horizontal = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding)
                                                .testTag("appearance_compact_density_switch"),
                                        )
                                    }
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(R.string.settings_large_type_title),
                                            summary = stringResource(
                                                if (largeTypeEnabled) {
                                                    R.string.settings_large_type_summary_on
                                                } else {
                                                    R.string.settings_large_type_summary_off
                                                },
                                            ),
                                            checked = largeTypeEnabled,
                                            onCheckedChange = {
                                                performHaptic(HapticEffect.CHIP_TAP)
                                                host.setLargeTypeEnabled(it)
                                            },
                                            modifier = Modifier
                                                .padding(horizontal = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding)
                                                .testTag("appearance_large_type_switch"),
                                        )
                                    }
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(R.string.settings_desktop_floaters_title),
                                            summary = stringResource(
                                                if (desktopFloatersEnabled) {
                                                    R.string.settings_desktop_floaters_summary_on
                                                } else {
                                                    R.string.settings_desktop_floaters_summary_off
                                                },
                                            ),
                                            checked = desktopFloatersEnabled,
                                            onCheckedChange = {
                                                performHaptic(HapticEffect.CHIP_TAP)
                                                host.setDesktopFloatersEnabled(it)
                                            },
                                            modifier = Modifier
                                                .padding(horizontal = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding)
                                                .testTag("appearance_desktop_floaters_switch"),
                                        )
                                    }
                                }
                            }
                            item(key = "section_layout_packs") {
                                AppearanceLayoutPackSection(
                                    currentLayoutKey = layoutKey,
                                    crtEffectsEnabled = crtEffectsEnabled,
                                    glassEffectsEnabled = glassEffectsEnabled,
                                    crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                    glassPausedByPowerPolicy = uiEffects.glassPausedByPowerPolicy,
                                    onSelectLayout = host::setLayout,
                                    onToggleCrtEffects = host::setCrtEffectsEnabled,
                                    onToggleGlassEffects = host::setGlassEffectsEnabled,
                                )
                            }
                        }
                    }
                }
            }
            LinkpointSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .testTag("appearance_sheet_snackbar_host"),
            )
        }
    }

    if (showUnsavedChangesDialog) {
        ThemedDialog(
            title = stringResource(R.string.theme_studio_unsaved_title),
            onDismissRequest = { showUnsavedChangesDialog = false },
            dismissButton = {
                ThemedButton(
                    onClick = { showUnsavedChangesDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_studio_unsaved_keep_editing"),
                ) {
                    Text(stringResource(R.string.theme_studio_unsaved_keep_editing))
                }
                ThemedButton(
                    onClick = {
                        showUnsavedChangesDialog = false
                        host.discardCustomThemePreview()
                        persistedRevision++
                        performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                        onDismiss()
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_studio_unsaved_discard"),
                ) {
                    Text(stringResource(R.string.theme_studio_unsaved_discard))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        val toSave = draftTheme.copy(
                            version = CustomThemeCodec.SCHEMA_VERSION,
                            active = true,
                            name = CustomThemeCodec.normalizeThemeName(draftTheme.name),
                        )
                        draftTheme = toSave
                        host.saveCustomTheme(toSave)
                        persistedRevision++
                        showUnsavedChangesDialog = false
                        performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                        onDismiss()
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_studio_unsaved_save"),
                ) {
                    Text(stringResource(R.string.theme_studio_unsaved_save))
                }
            },
        ) {
            Text(
                text = stringResource(R.string.theme_studio_unsaved_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (showResetConfirmDialog) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.theme_studio_reset_confirm_title),
            message = stringResource(R.string.theme_studio_reset_confirm_message, activePalette.name),
            confirmLabel = stringResource(R.string.theme_studio_action_reset),
            dismissLabel = stringResource(R.string.theme_studio_color_picker_cancel),
            confirmTestTag = "theme_studio_reset_confirm",
            dismissTestTag = "theme_studio_reset_cancel",
            onConfirm = {
                val prevSavedTheme = CustomThemeCodec.parsePersistedOrNull(host.prefs.customThemeJson)
                val prevLiveTheme = host.customTheme.value
                val prevDraftTheme = draftTheme
                val resetStatus = context.getString(R.string.theme_studio_status_reset, activePalette.name)
                showResetConfirmDialog = false
                host.resetCustomTheme()
                persistedRevision++
                draftTheme = CustomThemeCodec.themeFromPalette(
                    resolvedActivePalette,
                    name = resolvedActivePalette.name,
                )
                errorMessage = null
                validationErrors = emptyList()
                statusMessage = resetStatus
                scope.launch {
                    val _ = showUndoSnackbar(
                        hostState = snackbarHostState,
                        message = resetStatus,
                        undoLabel = context.getString(R.string.theme_studio_action_undo),
                    ) {
                        if (prevSavedTheme != null) {
                            host.saveCustomTheme(prevSavedTheme)
                        }
                        if (prevLiveTheme != null && prevLiveTheme != prevSavedTheme) {
                            host.setCustomThemePreview(prevLiveTheme)
                        }
                        draftTheme = prevDraftTheme
                        statusMessage = null
                        persistedRevision++
                    }
                }
            },
            onDismiss = { showResetConfirmDialog = false },
        )
    }

    val tokenBeingEdited = editingToken
    if (tokenBeingEdited != null) {
        val currentHex = draftTheme.colors[tokenBeingEdited.key]
            ?: fallbackColors[tokenBeingEdited.key]
            ?: draftTheme.colors["ink"]
            ?: "#FFFFFF"
        TokenColorPickerDialog(
            token = tokenBeingEdited,
            initialHex = currentHex,
            onColorChange = { nextHex ->
                val updatedColors = LinkedHashMap(draftTheme.colors).apply {
                    put(tokenBeingEdited.key, CustomThemeCodec.normalizeHexColor(nextHex))
                }
                val updated = draftTheme.copy(
                    version = CustomThemeCodec.SCHEMA_VERSION,
                    active = true,
                    colors = updatedColors,
                )
                draftTheme = updated
                statusMessage = null
                host.setCustomThemePreview(updated)
            },
            onCancel = {
                val preEditDraft = editingTokenPreEditDraft
                val preEditLive = editingTokenPreEditLiveTheme
                if (preEditDraft != null) {
                    draftTheme = preEditDraft
                }
                host.setCustomThemePreview(preEditLive)
                editingToken = null
                editingTokenPreEditDraft = null
                editingTokenPreEditLiveTheme = null
            },
            onDismiss = {
                editingToken = null
                editingTokenPreEditDraft = null
                editingTokenPreEditLiveTheme = null
            },
        )
    }
}

private fun writeThemeTextToUri(context: Context, uri: Uri, text: String): Result<Unit> = SafDocumentWriter.writeText(
    context = context,
    uri = uri,
    content = text,
    openErrorMessage = context.getString(R.string.theme_studio_error_unable_open_dest),
)

private fun readThemeTextFromUri(context: Context, uri: Uri, maxBytes: Int): Result<String> = runCatching {
    val input = context.contentResolver.openInputStream(uri)
        ?: error(context.getString(R.string.theme_studio_error_unable_open_selected))
    input.use { stream ->
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        val limit = maxBytes + 1
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            val remaining = limit - out.size()
            if (remaining <= 0) break
            out.write(buffer, 0, minOf(read, remaining))
        }
        out.toByteArray().toString(Charsets.UTF_8)
    }
}

/**
 * Compact Appearance & Theme Studio launcher card for [SettingsScreen].
 * Displays the miniature layout wireframe, active layout pack, palette, and CRT status,
 * and opens [AppearanceBottomSheet] for full pack/palette selection.
 */
@Composable
internal fun AppearanceStudioLauncherCard(
    currentLayoutKey: String,
    currentPaletteKey: String,
    crtEffectsEnabled: Boolean,
    onOpenStudio: () -> Unit,
    modifier: Modifier = Modifier,
    crtPausedByPowerPolicy: Boolean = false,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activePalette = Palettes.byKey(currentPaletteKey)
    val activeLayout = LayoutPacks.byKey(currentLayoutKey)
    val activeGroup = activePalette.family()
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp)
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)
    val isEffectiveLight = if (activePalette.isDynamicPalette()) lp.isLight else activePalette.light
    val modeLabel = stringResource(
        if (isEffectiveLight) {
            R.string.settings_appearance_mode_light
        } else {
            R.string.settings_appearance_mode_dark
        },
    )
    val isPipBoy = activeLayout.navChrome == NavChrome.PIP_BOY
    val crtLabel = if (isPipBoy) {
        stringResource(
            when {
                crtPausedByPowerPolicy -> R.string.settings_appearance_badge_crt_paused
                crtEffectsEnabled -> R.string.settings_appearance_badge_crt_on
                else -> R.string.settings_appearance_badge_crt_off
            },
        )
    } else {
        null
    }
    val subtitle = if (crtLabel != null) {
        "${activeLayout.name} · ${activePalette.name} ($modeLabel) · $crtLabel"
    } else {
        "${activeLayout.name} · ${activePalette.name} ($modeLabel)"
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_appearance_panel_title),
        subtitle = subtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag("settings_appearance_launcher_card"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            LayoutWireframePreview(
                chrome = activeLayout.navChrome,
                selected = true,
                modifier = Modifier.size(width = 64.dp, height = 48.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = "${activeLayout.name} · ${activePalette.name}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsAccentBadge(text = stringResource(activeGroup.labelRes), accent = cs.secondary)
                    if (crtLabel != null) {
                        SettingsAccentBadge(
                            text = crtLabel,
                            accent = when {
                                crtPausedByPowerPolicy -> lp.warn
                                crtEffectsEnabled -> lp.ok
                                else -> cs.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("settings_appearance_crt_badge"),
                        )
                    }
                }
            }
        }
        ThemedButton(
            onClick = onOpenStudio,
            shape = buttonShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_open_appearance_studio"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(LinkpointIcons.System.ThemeStudio, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(R.string.social_info_open_theme_layout_studio))
        }
    }
}

internal fun previewCardUsesShaderBackdrop(
    previewCardChrome: PreviewCardChrome,
    glassEnabled: Boolean = true,
): Boolean = when (previewCardChrome) {
    PreviewCardChrome.LIQUID_GLASS -> glassEnabled

    PreviewCardChrome.FRUTIGER_AERO_GLOSS,
    PreviewCardChrome.MAC_AQUA_PINSTRIPE,
    PreviewCardChrome.PSP_XMB_FROSTED,
    -> true

    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.BRUTALIST_FRAME,
    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.CYBERPUNK_CHAMFER,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.LCARS_CAP,
    PreviewCardChrome.CRT_TERMINAL,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> false
}

internal fun previewCardContainerColor(
    previewCardChrome: PreviewCardChrome,
    cardSurface: Color,
    glassEnabled: Boolean = true,
): Color = when {
    previewCardUsesShaderBackdrop(previewCardChrome, glassEnabled) -> Color.Transparent

    previewCardChrome == PreviewCardChrome.LIQUID_GLASS && !glassEnabled && cardSurface != Color.Transparent ->
        cardSurface.copy(alpha = 1f)

    else -> cardSurface
}

/**
 * Returns `true` when [LiveDesignPreviewCard] must draw the preview card's backdrop decoration
 * inside `Surface` content so `Surface`'s `previewShape` clips full-bounds geometry (such as
 * `MAC_AQUA`'s horizontal pinstripes or `PSP_XMB`'s silk wave ribbons) to the card's rounded
 * corners.
 */
internal fun previewCardAppliesBackdropInsideSurfaceClip(
    previewCardChrome: PreviewCardChrome,
): Boolean = when (previewCardChrome) {
    PreviewCardChrome.MAC_AQUA_PINSTRIPE,
    PreviewCardChrome.PSP_XMB_FROSTED,
    -> true

    PreviewCardChrome.LIQUID_GLASS,
    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.FRUTIGER_AERO_GLOSS,
    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.BRUTALIST_FRAME,
    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.CYBERPUNK_CHAMFER,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.LCARS_CAP,
    PreviewCardChrome.CRT_TERMINAL,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> false
}

internal fun previewCardBorder(
    previewLook: ResolvedLook,
    colorScheme: androidx.compose.material3.ColorScheme,
    @Suppress("UNUSED_PARAMETER") activeLayout: LayoutPack,
    glassEnabled: Boolean = true,
): BorderStroke? = when (previewLook.previewCardChrome) {
    PreviewCardChrome.LIQUID_GLASS -> if (glassEnabled) null else previewLook.cardBorder

    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.FRUTIGER_AERO_GLOSS,
    -> null

    PreviewCardChrome.BRUTALIST_FRAME -> previewLook.borderStroke()

    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> previewLook.cardBorder

    PreviewCardChrome.CYBERPUNK_CHAMFER -> previewLook.borderStroke(colorScheme.primary, width = 1.5.dp)

    PreviewCardChrome.LCARS_CAP -> previewLook.borderStroke(previewLook.cardAccentBarColor, width = previewLook.controlBorderWidth)

    PreviewCardChrome.CRT_TERMINAL ->
        previewLook.borderStroke(colorScheme.primary, width = previewLook.controlBorderWidth)

    PreviewCardChrome.MAC_AQUA_PINSTRIPE -> previewLook.borderStroke(previewLook.controlBorder, width = 1.dp)

    PreviewCardChrome.PSP_XMB_FROSTED ->
        previewLook.borderStroke(ColorContrast.resolveXmbFrostedCardBorder(colorScheme), width = 1.dp)
}

internal fun previewCardTopRuleWidth(previewLook: ResolvedLook): Dp = if (previewLook.previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE) {
    previewLook.cardTopRuleWidth
} else {
    0.dp
}

internal fun previewCardUsesEditorialInkRules(
    previewCardChrome: PreviewCardChrome,
    navChrome: NavChrome,
): Boolean = previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE && navChrome == NavChrome.BOTTOM_EDITORIAL

internal fun previewCardUsesHairlineInnerFrame(
    previewCardChrome: PreviewCardChrome,
    navChrome: NavChrome,
): Boolean = previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE &&
    (navChrome == NavChrome.SWISS_GRID || navChrome == NavChrome.BOTTOM_EDITORIAL)

internal fun previewCardInnerContainerColor(
    useEditorialInkRules: Boolean,
    colorScheme: ColorScheme,
): Color = if (useEditorialInkRules) Color.Transparent else colorScheme.surfaceBright.copy(alpha = 0.85f)

internal fun previewCardInnerBorder(
    useEditorialInkRules: Boolean,
    previewLook: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke? = if (useEditorialInkRules) {
    null
} else {
    previewLook.borderStroke(colorScheme.outlineVariant, width = 0.75.dp)
}

internal fun previewCardTitleStyle(
    useEditorialInkRules: Boolean,
    activeLayout: LayoutPack,
    typography: Typography,
): TextStyle = if (useEditorialInkRules) {
    LayoutPacks.editorialMastheadTitleStyle(activeLayout, typography)
} else {
    typography.labelLarge
}

@Composable
internal fun LiveDesignPreviewCardForTest(
    activeLayout: LayoutPack,
    activePalette: PaletteDef,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
    crtPausedByPowerPolicy: Boolean = false,
    glassPausedByPowerPolicy: Boolean = false,
    largeTypeEnabled: Boolean = false,
) {
    LiveDesignPreviewCard(
        activeLayout = activeLayout,
        activePalette = activePalette,
        crtEffectsEnabled = crtEffectsEnabled,
        glassEffectsEnabled = glassEffectsEnabled,
        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
        glassPausedByPowerPolicy = glassPausedByPowerPolicy,
        largeTypeEnabled = largeTypeEnabled,
    )
}

/** Live visual card showing the currently selected Layout Pack × Palette and optional CRT overlay. */
@Composable
internal fun LiveDesignPreviewCard(
    activeLayout: LayoutPack,
    activePalette: PaletteDef,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
    crtPausedByPowerPolicy: Boolean = false,
    glassPausedByPowerPolicy: Boolean = false,
    largeTypeEnabled: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current
    val previewTypography = remember(activeLayout.key, largeTypeEnabled) {
        LayoutPacks.typographyFor(activeLayout, largeTypeEnabled)
    }
    val chrome = activeLayout.navChrome
    val previewLook = remember(activeLayout, cs, lp, look) {
        if (look.layoutKey == activeLayout.key) look else LookResolver.resolve(activeLayout, cs, lp)
    }
    val previewShape = previewLook.cardShape
    val isPipBoy = chrome == NavChrome.PIP_BOY
    val supportsGlass = chrome.supportsGlassEffects()
    val effectiveCrtEnabled = crtEffectsEnabled && !crtPausedByPowerPolicy && !highContrast
    val effectiveGlassEnabled = glassEffectsEnabled && !glassPausedByPowerPolicy

    val useEditorialInkRules = previewCardUsesEditorialInkRules(previewLook.previewCardChrome, chrome)
    val useHairlineInnerFrame = previewCardUsesHairlineInnerFrame(previewLook.previewCardChrome, chrome)
    val cardColor = previewCardContainerColor(
        previewCardChrome = previewLook.previewCardChrome,
        cardSurface = previewLook.cardSurface,
        glassEnabled = effectiveGlassEnabled,
    )

    val cardModifier = when (previewLook.previewCardChrome) {
        PreviewCardChrome.LIQUID_GLASS -> if (effectiveGlassEnabled) {
            Modifier
                .fillMaxWidth()
                .themedLiquidGlass(cornerRadius = activeLayout.cornerMedium, alpha = 0.80f, refractionStrength = 1.0f)
        } else {
            Modifier.fillMaxWidth()
        }

        PreviewCardChrome.BEVEL_3D -> {
            val retroBevel = previewLook.retroControlBevel
            Modifier
                .fillMaxWidth()
                .bevel3DFrame(
                    raised = retroBevel.raisedPolarity,
                    thickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp,
                    doubleBevel = retroBevel.doubleBevel,
                )
        }

        PreviewCardChrome.FRUTIGER_AERO_GLOSS ->
            Modifier
                .fillMaxWidth()
                .frutigerAeroGloss(cornerRadius = activeLayout.cornerMedium, tint = cs.surfaceContainerHigh)

        PreviewCardChrome.ART_DECO_STEPPED ->
            Modifier
                .fillMaxWidth()
                .artDecoSteppedFrame(
                    metallic = activePalette.effects?.metallic,
                    fallbackAccent = cs.primary,
                )

        PreviewCardChrome.SWISS_HAIRLINE -> if (useEditorialInkRules) {
            Modifier
                .fillMaxWidth()
                .drawTopHairlineRule(width = 1.dp, color = previewLook.headerDividerColor)
                .drawWithContent {
                    drawContent()
                    val rulePx = 1.dp.toPx()
                    drawRect(
                        color = previewLook.headerDividerColor,
                        topLeft = Offset(0f, size.height - rulePx),
                        size = Size(size.width, rulePx),
                    )
                }
        } else {
            Modifier.fillMaxWidth()
        }

        PreviewCardChrome.STARGATE_COMMAND -> {
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = cardColor,
            )
            Modifier
                .fillMaxWidth()
                .stargateTacticalFrame(
                    borderColor = tactical.border,
                    chevronColor = tactical.chevronActive,
                    chamferSize = activeLayout.cornerMedium.coerceAtLeast(6.dp),
                )
        }

        PreviewCardChrome.CYBERPUNK_CHAMFER -> {
            Modifier
                .fillMaxWidth()
                .cyberpunkTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = cardColor,
                    colorScheme = cs,
                    cutSize = activeLayout.cornerMedium.coerceAtLeast(6.dp),
                    highContrast = LocalLinkpointLook.current.highContrast,
                )
        }

        PreviewCardChrome.MAC_AQUA_PINSTRIPE,
        PreviewCardChrome.PSP_XMB_FROSTED,
        PreviewCardChrome.BRUTALIST_FRAME,
        PreviewCardChrome.SKEUOMORPH_TACTILE,
        PreviewCardChrome.LCARS_CAP,
        PreviewCardChrome.CRT_TERMINAL,
        PreviewCardChrome.METRO_FLAT,
        PreviewCardChrome.STANDARD,
        -> Modifier.fillMaxWidth()
    }

    val cardBorder = previewCardBorder(
        previewLook = previewLook,
        colorScheme = cs,
        activeLayout = activeLayout,
        glassEnabled = effectiveGlassEnabled,
    )
    val topRuleWidth = previewCardTopRuleWidth(previewLook)
    val cardElevation = when (previewLook.previewCardChrome) {
        PreviewCardChrome.SKEUOMORPH_TACTILE,
        PreviewCardChrome.STARGATE_COMMAND,
        PreviewCardChrome.CYBERPUNK_CHAMFER,
        -> previewLook.cardElevation

        else -> 0.dp
    }

    val outerCardIsFrostedHost = previewLook.previewCardChrome == PreviewCardChrome.LIQUID_GLASS && effectiveGlassEnabled
    val isFrostedPreview = previewLook.surfaceTreatment == SurfaceTreatment.FROSTED && effectiveGlassEnabled

    MaterialTheme(
        colorScheme = cs,
        shapes = MaterialTheme.shapes,
        typography = previewTypography,
    ) {
        CompositionLocalProvider(
            LocalGlassEffectsEnabled provides effectiveGlassEnabled,
            LocalLinkpointLook provides previewLook,
            LocalLinkpointLayout provides activeLayout,
            LocalFrostedBackdropHost provides false,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = previewShape,
                    containerColor = cardColor,
                    contentColor = if (outerCardIsFrostedHost) previewLook.liquidGlassForeground else null,
                    border = cardBorder,
                    useDefaultBorder = false,
                    tonalElevation = cardElevation,
                    applySurfaceTreatment = false,
                    modifier = cardModifier.testTag("appearance_live_preview_card"),
                ) {
                    val clippedBackdropModifier = if (
                        previewCardAppliesBackdropInsideSurfaceClip(previewLook.previewCardChrome) &&
                        previewLook.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE
                    ) {
                        Modifier.macAquaPinstripe()
                    } else {
                        Modifier
                    }
                    CompositionLocalProvider(
                        LocalFrostedBackdropHost provides outerCardIsFrostedHost,
                        LocalContentColor provides if (outerCardIsFrostedHost) {
                            previewLook.liquidGlassForeground
                        } else {
                            LocalContentColor.current
                        },
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().then(clippedBackdropModifier)) {
                            if (
                                previewCardAppliesBackdropInsideSurfaceClip(previewLook.previewCardChrome) &&
                                previewLook.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED
                            ) {
                                XmbSilkWaveBackdrop(
                                    modifier = Modifier.matchParentSize(),
                                    animate = false,
                                    testTag = "appearance_live_preview_xmb_wave",
                                )
                            }
                            if (topRuleWidth > 0.dp && !useEditorialInkRules) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(topRuleWidth)
                                        .drawTopHairlineRule(
                                            width = topRuleWidth,
                                            color = previewLook.headerDividerColor,
                                        )
                                        .align(Alignment.TopCenter)
                                        .testTag("appearance_live_preview_top_rule"),
                                )
                            }
                            val previewPad = activeLayout.spacingUnit.coerceIn(10.dp, 16.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(previewPad),
                                verticalArrangement = Arrangement.spacedBy(activeLayout.look.gap.coerceIn(6.dp, 16.dp)),
                            ) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.CARD,
                                    shape = previewLook.cardShape,
                                    containerColor = previewCardInnerContainerColor(useHairlineInnerFrame, cs),
                                    contentColor = if (isFrostedPreview) previewLook.liquidGlassForeground else null,
                                    border = previewCardInnerBorder(useHairlineInnerFrame, previewLook, cs),
                                    useDefaultBorder = false,
                                    applySurfaceTreatment = !useHairlineInnerFrame,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (useEditorialInkRules) {
                                                Modifier.testTag("appearance_live_preview_editorial_frame")
                                            } else if (useHairlineInnerFrame) {
                                                Modifier.testTag("appearance_live_preview_swiss_frame")
                                            } else {
                                                Modifier
                                            },
                                        ),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = previewPad, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    ) {
                                        LayoutWireframePreview(
                                            chrome = chrome,
                                            selected = true,
                                            modifier = Modifier.size(width = 72.dp, height = 48.dp),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                        ) {
                                            val activeLayoutName = activeLayout.localizedName()
                                            val activePaletteName = activePalette.localizedName()
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                            ) {
                                                if (chrome == NavChrome.MAC_AQUA) {
                                                    MacAquaTrafficLights()
                                                }
                                                val useBracketedTitle = isPipBoy || chrome == NavChrome.BOTTOM_TERMINAL
                                                val titleStyle = previewCardTitleStyle(
                                                    useEditorialInkRules = useEditorialInkRules,
                                                    activeLayout = activeLayout,
                                                    typography = MaterialTheme.typography,
                                                )
                                                Text(
                                                    text = SettingsThemeStyle.formatTitle(
                                                        if (useBracketedTitle) "[ $activeLayoutName · $activePaletteName ]" else "$activeLayoutName · $activePaletteName",
                                                        activeLayout,
                                                    ),
                                                    style = titleStyle,
                                                    fontWeight = if (useEditorialInkRules) titleStyle.fontWeight else FontWeight.Bold,
                                                    color = resolveFrostedAccentInk(
                                                        isFrosted = isFrostedPreview,
                                                        look = previewLook,
                                                        fallback = cs.primary,
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("appearance_live_preview_title"),
                                                )
                                            }
                                            Text(
                                                text = activeLayout.localizedSubtitle(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = resolveFrostedSecondaryInk(
                                                    isFrosted = isFrostedPreview,
                                                    look = previewLook,
                                                    fallback = cs.onSurfaceVariant,
                                                ),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (chrome == NavChrome.WINAMP_CLASSIC) {
                                                // Omitted levels is intentional here: appearance picker renders a static theme preview.
                                                WinampEqVisualizer(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(14.dp),
                                                    bars = 12,
                                                )
                                            }
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                            ) {
                                                SettingsAccentBadge(text = stringResource(activePalette.family().labelRes), accent = cs.secondary)
                                                if (LayoutPacks.isCanonical(activeLayout.key)) {
                                                    SettingsAccentBadge(text = stringResource(R.string.shell_appearance_canonical_badge), accent = cs.primary)
                                                }
                                                if (largeTypeEnabled) {
                                                    SettingsAccentBadge(
                                                        text = stringResource(R.string.settings_large_type_badge_on),
                                                        accent = cs.primary,
                                                    )
                                                }
                                                when {
                                                    isPipBoy -> SettingsAccentBadge(
                                                        text = stringResource(
                                                            when {
                                                                crtPausedByPowerPolicy ->
                                                                    R.string.settings_appearance_badge_crt_paused

                                                                effectiveCrtEnabled ->
                                                                    R.string.settings_appearance_badge_crt_on

                                                                else -> R.string.settings_appearance_badge_crt_off
                                                            },
                                                        ),
                                                        accent = when {
                                                            crtPausedByPowerPolicy -> lp.warn
                                                            effectiveCrtEnabled -> lp.ok
                                                            else -> cs.onSurfaceVariant
                                                        },
                                                    )

                                                    supportsGlass -> SettingsAccentBadge(
                                                        text = stringResource(
                                                            when {
                                                                glassPausedByPowerPolicy ->
                                                                    R.string.settings_appearance_badge_glass_paused

                                                                glassEffectsEnabled ->
                                                                    R.string.settings_appearance_badge_glass_on

                                                                else -> R.string.settings_appearance_badge_glass_off
                                                            },
                                                        ),
                                                        accent = when {
                                                            glassPausedByPowerPolicy -> lp.warn
                                                            glassEffectsEnabled -> lp.info
                                                            else -> cs.onSurfaceVariant
                                                        },
                                                    )

                                                    else -> SettingsAccentBadge(
                                                        text = stringResource(
                                                            if (if (activePalette.isDynamicPalette()) lp.isLight else activePalette.light) {
                                                                R.string.enum_palette_family_daylight
                                                            } else {
                                                                R.string.settings_appearance_mode_dark
                                                            },
                                                        ),
                                                        accent = lp.info,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (activeLayout.look.chips) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("appearance_preview_chips"),
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val previewChips = listOf(
                                            stringResource(R.string.settings_appearance_preview_chip_nearby),
                                            stringResource(R.string.settings_appearance_preview_chip_friends),
                                            stringResource(R.string.settings_appearance_preview_chip_groups),
                                        )
                                        previewChips.forEachIndexed { idx, chipLabel ->
                                            val isSelectedChip = idx == 0
                                            ThemedSurface(
                                                role = ThemedSurfaceRole.BADGE,
                                                shape = previewLook.chipShape,
                                                containerColor = if (isSelectedChip) {
                                                    previewLook.chipActiveContainer
                                                } else {
                                                    previewLook.chipInactiveContainer
                                                },
                                                border = previewLook.borderStroke(
                                                    color = if (isSelectedChip) {
                                                        previewLook.chipActiveContainer
                                                    } else {
                                                        previewLook.chipBorderColor
                                                    },
                                                ),
                                            ) {
                                                Text(
                                                    text = SettingsThemeStyle.formatTitle(chipLabel, activeLayout),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (isSelectedChip) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = if (isSelectedChip) {
                                                        previewLook.chipActiveContent
                                                    } else {
                                                        previewLook.chipInactiveContent
                                                    },
                                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (isPipBoy && effectiveCrtEnabled) {
                                CrtScanlineOverlay(
                                    enabled = true,
                                    modifier = Modifier.matchParentSize(),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .testTag("appearance_v3_profile_summary"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_appearance_corners_value, stringResource(activeLayout.cornerProfile.labelRes)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outlineVariant,
                    )
                    Text(
                        text = stringResource(R.string.settings_appearance_density_value, stringResource(activeLayout.densityProfile.labelRes)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outlineVariant,
                    )
                    Text(
                        text = stringResource(R.string.settings_appearance_motion_value, stringResource(activeLayout.motionProfile.labelRes)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

internal data class FeaturedComboChipColors(
    val containerColor: Color,
    val contentColor: Color,
    val labelColor: Color,
    val borderColor: Color,
)

internal fun resolveFeaturedComboChipColors(
    colorScheme: ColorScheme,
    selected: Boolean,
): FeaturedComboChipColors = FeaturedComboChipColors(
    containerColor = if (selected) {
        colorScheme.subtleContainerTint(ContainerTone.PRIMARY)
    } else {
        colorScheme.surfaceContainerLow
    },
    contentColor = colorScheme.onSurface,
    labelColor = if (selected) colorScheme.primary else colorScheme.onSurface,
    borderColor = if (selected) colorScheme.primary else colorScheme.outlineVariant,
)

@Composable
internal fun rememberMaterialYouPreviewSwatches(): List<Color> {
    val systemDarkTheme = isSystemInDarkTheme()
    val dynamicScheme = rememberPlatformDynamicColorScheme(darkTheme = systemDarkTheme)
    return remember(dynamicScheme, systemDarkTheme) {
        if (dynamicScheme != null) {
            listOf(
                dynamicScheme.background,
                dynamicScheme.surface,
                dynamicScheme.primary,
                dynamicScheme.secondary,
                dynamicScheme.tertiary,
            )
        } else {
            val fallback = Palettes.dynamicFallbackFor(darkTheme = systemDarkTheme)
            listOf("bg", "surf", "pri", "sec", "sec2").map { Color(fallback.c.getValue(it)) }
        }
    }
}

/**
 * Resolves the container and clip shape for a featured design combo chip.
 *
 * Art Deco stepped chips always use [RectangleShape] so the surface fill and clip align with
 * [Modifier.artDecoSteppedFrame]'s sharp rectangular border and stepped corner brackets even when
 * a rounded active layout (such as Liquid Glass or M3 Expressive) is selected.
 */
internal fun resolveFeaturedComboChipShape(
    activeLayout: LayoutPack,
    comboLayout: LayoutPack,
): Shape = if (LookResolver.previewCardChromeFor(comboLayout) == PreviewCardChrome.ART_DECO_STEPPED) {
    RectangleShape
} else {
    SettingsThemeStyle.buttonShape(activeLayout)
}

/** One-tap curated design combos (Pip-Boy 3000, Mojave Amber, Stargate Atlantis, Liquid Glass, etc.). */
@Composable
private fun FeaturedDesignCombosStrip(
    currentLayoutKey: String,
    currentPaletteKey: String,
    onSelectCombo: (FeaturedDesignCombo) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val materialYouSwatches = rememberMaterialYouPreviewSwatches()

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        ThemedSectionTitle(stringResource(R.string.settings_appearance_featured_combos_title))
        FocusableHorizontalStrip(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("appearance_featured_combos"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (combo in LayoutPacks.FEATURED_COMBOS) {
                val comboLayout = LayoutPacks.byKey(combo.layoutKey)
                val comboPalette = Palettes.byKey(combo.paletteKey)
                val isSelected = currentLayoutKey == combo.layoutKey && currentPaletteKey == combo.paletteKey
                val isArtDecoStepped = LookResolver.previewCardChromeFor(comboLayout) == PreviewCardChrome.ART_DECO_STEPPED
                val shape = resolveFeaturedComboChipShape(
                    activeLayout = layout,
                    comboLayout = comboLayout,
                )
                val chipColors = resolveFeaturedComboChipColors(cs, isSelected)
                val comboSwatches = if (comboPalette.isDynamicPalette()) {
                    listOf(materialYouSwatches[0], materialYouSwatches[2], materialYouSwatches[3])
                } else {
                    listOf("bg", "pri", "sec").map { Color(comboPalette.c.getValue(it)) }
                }
                val comboAccent = comboSwatches[1]
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = shape,
                    containerColor = chipColors.containerColor,
                    contentColor = chipColors.contentColor,
                    border = if (isArtDecoStepped) {
                        null
                    } else {
                        LocalLinkpointLook.current.borderStroke(
                            color = chipColors.borderColor,
                            width = if (isSelected) 1.5.dp else 1.dp,
                        )
                    },
                    useDefaultBorder = !isArtDecoStepped,
                    modifier = Modifier
                        .stripFocusableItem()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(shape)
                        .then(
                            if (isArtDecoStepped) {
                                Modifier.artDecoSteppedFrame(
                                    metallic = comboPalette.effects?.metallic,
                                    fallbackAccent = if (isSelected) cs.primary else comboAccent,
                                    outerStrokeWidth = if (isSelected) 1.5.dp else 1.dp,
                                    bracketStrokeWidth = 1.5.dp,
                                    stepOuterLength = 7.dp,
                                    stepInnerLength = 3.5.dp,
                                    stepInset = 2.dp,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .audioClickable(role = Role.Button) {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onSelectCombo(combo)
                        }
                        .testTag("featured_combo_${combo.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                            for (swatch in comboSwatches) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(swatch)
                                        .themedBorder(color = cs.outlineVariant, width = 0.5.dp, shape = MaterialTheme.shapes.extraSmall),
                                )
                            }
                        }
                        Text(
                            text = SettingsThemeStyle.formatTitle(combo.localizedLabel(), layout),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = chipColors.labelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceLayoutPackSection(
    currentLayoutKey: String,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
    onSelectLayout: (String) -> Unit,
    onToggleCrtEffects: ((Boolean) -> Unit)? = null,
    onToggleGlassEffects: ((Boolean) -> Unit)? = null,
    crtPausedByPowerPolicy: Boolean = false,
    glassPausedByPowerPolicy: Boolean = false,
) {
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val activeChrome = LayoutPacks.byKey(currentLayoutKey).navChrome
    val isPipBoy = activeChrome == NavChrome.PIP_BOY
    val supportsGlass = activeChrome.supportsGlassEffects()

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        ThemedSectionTitle(stringResource(R.string.settings_appearance_layout_pack_title, LayoutPacks.ALL.size))
        Text(
            text = stringResource(R.string.settings_appearance_picker_structural_geometry_framing_typography_a, Palettes.ALL.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(
            visible = isPipBoy && onToggleCrtEffects != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            if (onToggleCrtEffects != null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_appearance_crt_title),
                            summary = stringResource(R.string.settings_appearance_crt_summary),
                            checked = crtEffectsEnabled,
                            onCheckedChange = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onToggleCrtEffects(it)
                            },
                            modifier = Modifier
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                                .testTag("appearance_crt_scanlines_switch"),
                        )
                        if (crtPausedByPowerPolicy) {
                            Text(
                                text = stringResource(R.string.settings_appearance_effects_paused_note),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.sectionSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                                    .testTag("appearance_crt_paused_note"),
                            )
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = supportsGlass && onToggleGlassEffects != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            if (onToggleGlassEffects != null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_appearance_glass_title),
                            summary = stringResource(R.string.settings_appearance_glass_summary),
                            checked = glassEffectsEnabled,
                            onCheckedChange = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onToggleGlassEffects(it)
                            },
                            modifier = Modifier
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                                .testTag("appearance_glass_effects_switch"),
                        )
                        if (glassPausedByPowerPolicy) {
                            Text(
                                text = stringResource(R.string.settings_appearance_effects_paused_note),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.sectionSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                                    .testTag("appearance_glass_paused_note"),
                            )
                        }
                    }
                }
            }
        }
        val activeLayout = LayoutPacks.byKey(currentLayoutKey)
        val gridPad = (activeLayout.spacingUnit * 0.65f).coerceIn(6.dp, 12.dp)
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = MaterialTheme.colorScheme.surfaceDim.copy(alpha = 0.45f),
            useDefaultBorder = false,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("appearance_layout_packs_recessed_container"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(gridPad)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (pair in LayoutPacks.ALL.chunked(2)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        for (pack in pair) {
                            val isSelected = currentLayoutKey == pack.key
                            LayoutPackTile(
                                pack = pack,
                                selected = isSelected,
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    if (isSelected) {
                                        performUiAudio(UiInteractionSound.SELECTION_TICK)
                                    }
                                    onSelectLayout(pack.key)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceColourPackSection(
    currentPaletteKey: String,
    selectedFamily: PaletteFamily,
    onSelectFamily: (PaletteFamily) -> Unit,
    onSelectPalette: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val activePalette = Palettes.byKey(currentPaletteKey)
    val isMaterialYouActive = activePalette.isDynamicPalette()
    val activeGroup = activePalette.family()
    val materialYouSwatches = rememberMaterialYouPreviewSwatches()

    // All colour preset groups start minimized and clearly labelled; users expand any group on demand.
    var expandedGroupKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val groupsToRender = if (selectedFamily == PaletteFamily.ALL) {
        PRESET_GROUP_ORDER
    } else {
        listOf(selectedFamily)
    }
    val allVisibleExpanded = groupsToRender.isNotEmpty() && groupsToRender.all { it.name in expandedGroupKeys }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.settings_appearance_colour_presets_title, Palettes.ALL.size),
                modifier = Modifier.weight(1f),
            )
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    expandedGroupKeys = if (allVisibleExpanded) {
                        expandedGroupKeys.filterNot { k -> groupsToRender.any { it.name == k } }
                    } else {
                        (expandedGroupKeys + groupsToRender.map { it.name }).distinct()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("colour_presets_expand_all_toggle"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(
                    text = stringResource(
                        if (allVisibleExpanded) {
                            R.string.settings_appearance_minimize_all
                        } else {
                            R.string.settings_appearance_expand_all
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        // Compact active colour preset indicator visible even when all preset groups are minimized.
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("colour_presets_active_summary"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    val activeSwatches = if (isMaterialYouActive) {
                        materialYouSwatches
                    } else {
                        listOf("bg", "surf", "pri", "sec", "sec2").map { Color(activePalette.c.getValue(it)) }
                    }
                    for (swatch in activeSwatches) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(swatch)
                                .themedBorder(color = cs.outlineVariant, width = 0.75.dp, shape = MaterialTheme.shapes.extraSmall),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            R.string.settings_appearance_picker_active,
                            SettingsThemeStyle.formatTitle(activePalette.localizedName(), layout),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isMaterialYouActive) {
                            stringResource(
                                if (isDynamicColorSupported()) {
                                    R.string.settings_theme_palette_material_you_note
                                } else {
                                    R.string.settings_theme_palette_material_you_fallback_note
                                },
                            )
                        } else {
                            stringResource(R.string.settings_appearance_picker_tap_any_preset_group_below, stringResource(activeGroup.labelRes))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        MaterialYouPaletteTile(
            selected = currentPaletteKey == Palettes.MATERIAL_YOU_KEY,
            swatches = materialYouSwatches,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                onSelectPalette(Palettes.MATERIAL_YOU_KEY)
            },
        )

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
        ) {
            for (fam in STATIC_PALETTE_FILTER_FAMILIES) {
                ThemedHudChip(
                    label = stringResource(fam.labelRes),
                    selected = selectedFamily == fam,
                    accent = SettingsThemeStyle.presetGroupAccent(fam, cs, lp),
                    role = Role.RadioButton,
                    onClick = { onSelectFamily(fam) },
                    modifier = Modifier.testTag("palette_family_${fam.name.lowercase()}"),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (group in groupsToRender) {
                val palettesInGroup = Palettes.ALL.filter { it.family() == group }
                if (palettesInGroup.isEmpty()) continue
                val groupAccent = SettingsThemeStyle.presetGroupAccent(group, cs, lp)
                val isExpanded = group.name in expandedGroupKeys
                val containsActive = !isMaterialYouActive && activeGroup == group
                val previewSwatches = remember(group, palettesInGroup, activePalette.key, containsActive) {
                    if (containsActive) {
                        listOf("bg", "surf", "pri", "sec", "sec2").map { Color(activePalette.c.getValue(it)) }
                    } else {
                        palettesInGroup.take(6).map { Color(it.c.getValue("pri")) }
                    }
                }

                val groupLook = LocalLinkpointLook.current
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = if (isExpanded) cs.surfaceContainer else cs.surfaceContainerLow,
                    contentColor = cs.onSurface,
                    border = resolvePresetGroupCardBorder(
                        look = groupLook,
                        containsActive = containsActive,
                        isExpanded = isExpanded,
                        groupAccent = groupAccent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        val groupLabel = stringResource(group.labelRes)
                        val groupClickLabel = if (isExpanded) {
                            stringResource(R.string.settings_appearance_minimize_group_action, groupLabel)
                        } else {
                            stringResource(R.string.settings_appearance_expand_group_action, groupLabel)
                        }
                        val groupStateDescription = if (isExpanded) {
                            stringResource(R.string.settings_panel_state_expanded)
                        } else {
                            stringResource(R.string.settings_panel_state_minimized)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minHeight = 56.dp)
                                .audioClickable(
                                    role = Role.Button,
                                    onClickLabel = groupClickLabel,
                                    sound = if (!isExpanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
                                ) {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    val nextExpanded = !isExpanded
                                    expandedGroupKeys = if (nextExpanded) {
                                        expandedGroupKeys + group.name
                                    } else {
                                        expandedGroupKeys - group.name
                                    }
                                }
                                .semantics {
                                    stateDescription = groupStateDescription
                                }
                                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                .testTag("preset_group_toggle_${group.name.lowercase()}"),
                        ) {
                            PresetGroupHeaderStrip(
                                family = group,
                                count = palettesInGroup.size,
                                expanded = isExpanded,
                                activePresetName = if (containsActive) activePalette.name else null,
                                previewColors = previewSwatches,
                                modifier = Modifier.testTag("preset_group_header_${group.name.lowercase()}"),
                            )
                        }

                        AnimatedVisibility(
                            visible = isExpanded,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = LocalLinkpointDensity.current.listSpacing, end = LocalLinkpointDensity.current.listSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                for (p in palettesInGroup) {
                                    PaletteRow(
                                        palette = p,
                                        groupAccent = groupAccent,
                                        selected = currentPaletteKey == p.key,
                                        onClick = {
                                            performHaptic(HapticEffect.CHIP_TAP)
                                            onSelectPalette(p.key)
                                        },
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

internal data class LayoutPackTileTypography(
    val formattedTitle: String,
    val titleStyle: TextStyle,
    val subtitleStyle: TextStyle,
)

internal fun resolveLayoutPackTileTypography(
    pack: LayoutPack,
    baseTitleStyle: TextStyle,
    baseSubtitleStyle: TextStyle,
    displayName: String = pack.name,
): LayoutPackTileTypography = LayoutPackTileTypography(
    formattedTitle = SettingsThemeStyle.formatTitle(displayName, pack),
    titleStyle = baseTitleStyle.copy(
        fontFamily = pack.displayFontFamily,
        letterSpacing = pack.headerLetterSpacing.sp,
    ),
    subtitleStyle = baseSubtitleStyle.copy(
        fontFamily = pack.bodyFontFamily,
    ),
)

internal fun layoutPackTileBorderWidth(
    activeLayout: LayoutPack,
    selected: Boolean,
): Dp = when {
    selected && activeLayout.navChrome == NavChrome.BRUTALIST -> activeLayout.borderWidth
    selected -> 2.dp
    activeLayout.navChrome == NavChrome.TOP_PIVOT -> 0.5.dp
    else -> activeLayout.borderWidth.coerceAtLeast(1.dp)
}

internal fun paletteRowSelectedBorderWidth(activeLayout: LayoutPack): Dp = if (activeLayout.navChrome == NavChrome.BRUTALIST) activeLayout.borderWidth else 2.dp

internal fun resolvePresetGroupCardBorder(
    look: ResolvedLook,
    containsActive: Boolean,
    isExpanded: Boolean,
    groupAccent: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL || (!containsActive && !isExpanded)) {
    null
} else {
    look.borderStroke(
        color = groupAccent.copy(alpha = 0.72f),
        width = look.emphasisBorderWidth(1.5.dp),
    )
}

internal fun resolveLayoutPackTileBorder(
    activeLayout: LayoutPack,
    look: ResolvedLook,
    selected: Boolean,
    colorScheme: ColorScheme,
): BorderStroke? = if (look.look.card == CardStyle.TONAL) {
    null
} else {
    val borderColor = if (selected) colorScheme.primary else colorScheme.outlineVariant
    look.borderStroke(borderColor, width = layoutPackTileBorderWidth(activeLayout, selected))
}

internal fun resolveMaterialYouPaletteTileBorder(
    look: ResolvedLook,
    selected: Boolean,
    colorScheme: ColorScheme,
): BorderStroke? = if (look.look.card == CardStyle.TONAL) {
    null
} else {
    val borderColor = if (selected) colorScheme.primary else colorScheme.outlineVariant
    look.borderStroke(
        color = borderColor,
        width = if (selected) 2.dp else 1.dp,
    )
}

internal fun resolvePaletteRowBorder(
    activeLayout: LayoutPack,
    look: ResolvedLook,
    selected: Boolean,
    groupAccent: Color,
): BorderStroke? = if (!selected || look.look.card == CardStyle.TONAL) {
    null
} else {
    look.borderStroke(
        color = groupAccent,
        width = paletteRowSelectedBorderWidth(activeLayout),
    )
}

@Composable
private fun LayoutPackTile(
    pack: LayoutPack,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLayout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val containerColor = when {
        selected -> cs.subtleContainerTint(ContainerTone.PRIMARY)
        activeLayout.navChrome == NavChrome.LCARS_SPLIT_FRAME -> cs.surfaceContainerLow
        else -> cs.surfaceContainerLow
    }

    val tileLook = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(tileLook.tileShape)
            .audioSelectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
                sound = null,
            )
            .testTag("layout_pack_${pack.key}"),
        containerColor = containerColor,
        contentColor = cs.onSurface,
        border = resolveLayoutPackTileBorder(
            activeLayout = activeLayout,
            look = tileLook,
            selected = selected,
            colorScheme = cs,
        ),
    ) {
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LayoutWireframePreview(
                    chrome = pack.navChrome,
                    selected = selected,
                    modifier = Modifier.size(width = 48.dp, height = 32.dp),
                )
                if (selected) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = SettingsThemeStyle.badgeShape(activeLayout),
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary,
                    ) {
                        Icon(
                            LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(3.dp)
                                .size(14.dp),
                        )
                    }
                }
            }
            val tileTypography = resolveLayoutPackTileTypography(
                pack = pack,
                baseTitleStyle = MaterialTheme.typography.labelLarge,
                baseSubtitleStyle = MaterialTheme.typography.labelSmall,
                displayName = pack.localizedName(),
            )
            Text(
                text = tileTypography.formattedTitle,
                style = tileTypography.titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pack.localizedSubtitle(),
                style = tileTypography.subtitleStyle,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun wireframeOuterCornerRadius(
    chrome: NavChrome,
    density: Float = 1f,
): CornerRadius = when (chrome) {
    NavChrome.BOTTOM_DOCK -> CornerRadius(6f, 6f)

    NavChrome.ORBITAL_HUD,
    NavChrome.LIQUID_GLASS,
    -> CornerRadius(10f, 10f)

    NavChrome.M3_EXPRESSIVE,
    NavChrome.SKEUOMORPH,
    NavChrome.MAC_AQUA,
    -> CornerRadius(9f, 9f)

    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.FRUTIGER_AERO,
    NavChrome.PSP_XMB,
    -> CornerRadius(8f, 8f)

    NavChrome.COMPACT_DOCK -> (3f * density.coerceAtLeast(0f)).let { CornerRadius(it, it) }

    NavChrome.TOP_PIVOT,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.LEFT_RAIL,
    NavChrome.CYBERPUNK,
    NavChrome.STARGATE_COMMAND,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.PIP_BOY,
    -> CornerRadius(0f, 0f)

    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    -> CornerRadius(2f, 2f)
}

internal fun macAquaWireframeTrafficLightColors(
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
): List<Color> = listOf(colorScheme.error, linkpointColors.warn, linkpointColors.ok)

internal data class LcarsWireframeElbowColors(
    val topElbow: Color,
    val lowerElbow: Color,
)

internal fun lcarsWireframeElbowColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.scrim,
): LcarsWireframeElbowColors {
    val rawTopElbow = if (selected) colorScheme.primary else colorScheme.secondary
    return LcarsWireframeElbowColors(
        topElbow = ColorContrast.ensureMinContrast(
            rawTopElbow,
            frameBg,
            ColorContrast.WCAG_AA_CHROME,
        ),
        lowerElbow = ColorContrast.ensureMinContrast(
            colorScheme.tertiary,
            frameBg,
            ColorContrast.WCAG_AA_CHROME,
        ),
    )
}

/** Populates [this] [Path] with a closed 45-degree chamfered rectangle polygon. */
internal fun Path.setChamferedRect(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cut: Float,
) {
    reset()
    if (width <= 0f || height <= 0f) return
    val c = cut.coerceIn(0f, minOf(width, height) / 2f)
    val right = left + width
    val bottom = top + height
    moveTo(left + c, top)
    lineTo(right - c, top)
    lineTo(right, top + c)
    lineTo(right, bottom - c)
    lineTo(right - c, bottom)
    lineTo(left + c, bottom)
    lineTo(left, bottom - c)
    lineTo(left, top + c)
    close()
}

private fun DrawScope.drawChamferedRect(
    path: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cut: Float,
    fillColor: Color,
    strokeColor: Color,
    strokeWidth: Float,
) {
    path.setChamferedRect(left = left, top = top, width = width, height = height, cut = cut)
    drawPath(path = path, color = fillColor)
    drawPath(path = path, color = strokeColor, style = Stroke(width = strokeWidth))
}

internal data class CompactDockWireframeRects(
    val railTopLeft: Offset,
    val railSize: Size,
    val dividerX: Float,
    val topBarTopLeft: Offset,
    val topBarSize: Size,
    val contentTopLeft: Offset,
    val contentSize: Size,
)

/**
 * Computes density-scaled start-rail + compact top/content wireframe geometry for
 * [NavChrome.COMPACT_DOCK], mirrored horizontally when [isRtl] is true.
 */
internal fun computeCompactDockWireframeRects(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
): CompactDockWireframeRects {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)
    val padX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val padY = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val gap = 1.5f * safeDensity
    val railWidth = minOf(7f * safeDensity, (safeWidth - padX * 2f).coerceAtLeast(0f))
    val railHeight = (safeHeight - padY * 2f).coerceAtLeast(0f)
    val contentWidth = (safeWidth - padX * 2f - railWidth - gap * 2f).coerceAtLeast(0f)
    val topBarHeight = minOf(3f * safeDensity, railHeight)
    val contentTop = (padY + topBarHeight + gap).coerceAtMost(safeHeight - padY)
    val contentHeight = (safeHeight - contentTop - padY).coerceAtLeast(0f)
    val railLeft = if (isRtl) (safeWidth - padX - railWidth).coerceAtLeast(0f) else padX
    val dividerX = if (isRtl) {
        (railLeft - gap).coerceIn(0f, safeWidth)
    } else {
        (railLeft + railWidth + gap).coerceIn(0f, safeWidth)
    }
    val contentLeft = if (isRtl) {
        padX
    } else {
        (dividerX + gap).coerceIn(0f, safeWidth)
    }
    return CompactDockWireframeRects(
        railTopLeft = Offset(railLeft, padY),
        railSize = Size(railWidth, railHeight),
        dividerX = dividerX,
        topBarTopLeft = Offset(contentLeft, padY),
        topBarSize = Size(contentWidth, topBarHeight),
        contentTopLeft = Offset(contentLeft, contentTop),
        contentSize = Size(contentWidth, contentHeight),
    )
}

internal data class TerminalWireframeGeometry(
    val strokePx: Float,
    val headerTopLeft: Offset,
    val headerSize: Size,
    val bodyTopLeft: Offset,
    val bodySize: Size,
    val bodyVerticalDividerStart: Offset,
    val bodyVerticalDividerEnd: Offset,
    val bodyHorizontalDividerStart: Offset,
    val bodyHorizontalDividerEnd: Offset,
    val footerTopLeft: Offset,
    val footerSize: Size,
    val footerPromptStart: Offset,
    val footerPromptEnd: Offset,
)

/**
 * Computes density-scaled header, split body, and footer prompt wireframe geometry for
 * [NavChrome.BOTTOM_TERMINAL].
 */
internal fun computeTerminalWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float,
): TerminalWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val strokePx = 1f * safeDensity
    val horizontalInset = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val verticalInset = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val contentLeft = horizontalInset
    val contentRight = (safeWidth - horizontalInset).coerceAtLeast(contentLeft)
    val contentWidth = (contentRight - contentLeft).coerceAtLeast(0f)

    val availableHeight = (safeHeight - verticalInset * 2f).coerceAtLeast(0f)
    val headerTop = verticalInset
    val headerHeight = (6f * safeDensity).coerceAtMost(availableHeight)
    val headerBottom = headerTop + headerHeight

    val remainingAfterHeader = (availableHeight - headerHeight).coerceAtLeast(0f)
    val footerHeight = (6f * safeDensity).coerceAtMost(remainingAfterHeader)
    val footerTop = (safeHeight - verticalInset - footerHeight).coerceAtLeast(headerBottom)

    val spaceBetween = (footerTop - headerBottom).coerceAtLeast(0f)
    val gap = (2f * safeDensity).coerceAtMost(spaceBetween * 0.5f)
    val bodyTop = headerBottom + gap
    val bodyHeight = (footerTop - gap - bodyTop).coerceAtLeast(0f)

    val bodyDividerX = (safeWidth * 0.42f).coerceIn(contentLeft, contentRight)
    val bodyDividerY = bodyTop + bodyHeight * 0.5f

    val footerPromptY = footerTop + footerHeight * 0.5f
    val footerPromptStartX = (5f * safeDensity).coerceIn(contentLeft, contentRight)
    val footerPromptEndX = (safeWidth * 0.32f).coerceIn(footerPromptStartX, contentRight)

    return TerminalWireframeGeometry(
        strokePx = strokePx,
        headerTopLeft = Offset(contentLeft, headerTop),
        headerSize = Size(contentWidth, headerHeight),
        bodyTopLeft = Offset(contentLeft, bodyTop),
        bodySize = Size(contentWidth, bodyHeight),
        bodyVerticalDividerStart = Offset(bodyDividerX, bodyTop),
        bodyVerticalDividerEnd = Offset(bodyDividerX, bodyTop + bodyHeight),
        bodyHorizontalDividerStart = Offset(contentLeft, bodyDividerY),
        bodyHorizontalDividerEnd = Offset(contentRight, bodyDividerY),
        footerTopLeft = Offset(contentLeft, footerTop),
        footerSize = Size(contentWidth, footerHeight),
        footerPromptStart = Offset(footerPromptStartX, footerPromptY),
        footerPromptEnd = Offset(footerPromptEndX, footerPromptY),
    )
}

/** Shared miniature wireframe rect for [LayoutWireframePreview] schematics. */
private fun DrawScope.drawWireframeRoundRect(
    color: Color,
    topLeft: Offset,
    size: Size,
    cornerRadius: CornerRadius,
) {
    drawRoundRect(color = color, topLeft = topLeft, size = size, cornerRadius = cornerRadius)
}

/** Miniature schematic showing where navigation & chrome live for each layout pack. */
@Composable
internal fun LayoutWireframePreview(
    chrome: NavChrome,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val frameBg = if (chrome == NavChrome.LCARS_SPLIT_FRAME) cs.scrim else cs.background
    val accent = if (selected) cs.primary else cs.secondary
    val muted = cs.outlineVariant
    val surface = cs.surfaceVariant
    val aquaTrafficLights = macAquaWireframeTrafficLightColors(cs, lp)
    val reusablePath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = wireframeOuterCornerRadius(chrome, density)
        drawRoundRect(color = frameBg, cornerRadius = r)
        when (chrome) {
            NavChrome.BOTTOM_DOCK -> {
                drawWireframeRoundRect(color = surface, topLeft = Offset(3f, 3f), size = Size(w - 6f, h - 13f), cornerRadius = CornerRadius(4f, 4f))
                drawWireframeRoundRect(color = accent, topLeft = Offset(6f, h - 8f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.ORBITAL_HUD -> {
                drawRoundRect(color = muted, topLeft = Offset(8f, 2f), size = Size(w - 16f, 3f), cornerRadius = CornerRadius(3f, 3f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 7f), size = Size(w - 6f, h - 15f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = accent, topLeft = Offset(9f, h - 6f), size = Size(w - 18f, 4f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.COMPACT_DOCK -> {
                // Ultra-slim start rail + hairline divider + compact top header + maximized viewport
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeCompactDockWireframeRects(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                )
                val innerCornerPx = 2.dp.toPx()
                val innerCorner = CornerRadius(innerCornerPx, innerCornerPx)
                drawRoundRect(
                    color = accent,
                    topLeft = layout.railTopLeft,
                    size = layout.railSize,
                    cornerRadius = innerCorner,
                )
                if (layout.contentSize.width > 0f) {
                    drawLine(
                        color = muted,
                        start = Offset(layout.dividerX, layout.railTopLeft.y),
                        end = Offset(layout.dividerX, layout.railTopLeft.y + layout.railSize.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawRect(
                        color = muted,
                        topLeft = layout.topBarTopLeft,
                        size = layout.topBarSize,
                    )
                    drawRoundRect(
                        color = surface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                        cornerRadius = innerCorner,
                    )
                }
            }

            NavChrome.BOTTOM_TERMINAL -> {
                val strokePx = 1.dp.toPx()
                val stroke = Stroke(width = strokePx)
                val frameStrokeColor = ColorContrast.ensureMinContrast(
                    accent,
                    frameBg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                val gridLineColor = ColorContrast.ensureMinContrast(
                    muted,
                    frameBg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                val layout = computeTerminalWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                )

                if (layout.headerSize.width > 0f && layout.headerSize.height > 0f) {
                    drawRect(
                        color = frameStrokeColor,
                        topLeft = layout.headerTopLeft,
                        size = layout.headerSize,
                        style = stroke,
                    )
                }
                if (layout.bodySize.width > 0f && layout.bodySize.height > 0f) {
                    drawRect(
                        color = frameStrokeColor,
                        topLeft = layout.bodyTopLeft,
                        size = layout.bodySize,
                        style = stroke,
                    )
                    drawLine(
                        color = gridLineColor,
                        start = layout.bodyVerticalDividerStart,
                        end = layout.bodyVerticalDividerEnd,
                        strokeWidth = strokePx,
                    )
                    drawLine(
                        color = gridLineColor,
                        start = layout.bodyHorizontalDividerStart,
                        end = layout.bodyHorizontalDividerEnd,
                        strokeWidth = strokePx,
                    )
                }
                if (layout.footerSize.width > 0f && layout.footerSize.height > 0f) {
                    drawRect(
                        color = frameStrokeColor,
                        topLeft = layout.footerTopLeft,
                        size = layout.footerSize,
                        style = stroke,
                    )
                    if (layout.footerPromptEnd.x > layout.footerPromptStart.x) {
                        drawLine(
                            color = frameStrokeColor,
                            start = layout.footerPromptStart,
                            end = layout.footerPromptEnd,
                            strokeWidth = strokePx,
                        )
                    }
                }
            }

            NavChrome.LCARS_SPLIT_FRAME -> {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                )
                val pad = 2f
                val elbowW = (w - pad * 2f).coerceAtLeast(0f)
                val elbowH = (h * 0.48f).coerceAtLeast(0f)
                val spineW = (w * 0.22f).coerceAtLeast(8f)
                val barH = (h * 0.16f).coerceAtLeast(4f)
                val outerR = (barH * 1.1f).coerceAtMost(elbowH * 0.5f)
                val innerR = (barH * 0.7f).coerceAtMost((elbowH - barH).coerceAtLeast(0f))
                val topElbow = buildLcarsElbowPath(
                    widthPx = elbowW,
                    heightPx = elbowH,
                    spineWidthPx = spineW,
                    barHeightPx = barH,
                    outerRadiusPx = outerR,
                    innerRadiusPx = innerR,
                    mirrorHorizontal = isRtl,
                )
                translate(left = pad, top = pad) {
                    drawPath(topElbow, color = elbowColors.topElbow)
                }
                val lowerTop = pad + elbowH + 2f
                val lowerH = (h - lowerTop - pad).coerceAtLeast(0f)
                if (lowerH > 0f) {
                    val lowerW = (spineW + innerR).coerceAtMost(elbowW)
                    val lowerElbow = buildLcarsElbowPath(
                        widthPx = lowerW,
                        heightPx = lowerH,
                        spineWidthPx = spineW,
                        barHeightPx = barH * 0.65f,
                        outerRadiusPx = outerR * 0.7f,
                        innerRadiusPx = innerR * 0.6f,
                        flipVertical = true,
                        mirrorHorizontal = isRtl,
                    )
                    val lowerLeft = if (isRtl) (w - pad - lowerW).coerceAtLeast(pad) else pad
                    translate(left = lowerLeft, top = lowerTop) {
                        drawPath(lowerElbow, color = elbowColors.lowerElbow)
                    }
                }
                val surfaceWidth = (w - pad * 2f - spineW - 3f).coerceAtLeast(0f)
                val surfaceLeft = if (isRtl) pad else pad + spineW + 3f
                drawRect(
                    color = surface,
                    topLeft = Offset(surfaceLeft, pad + barH + 3f),
                    size = Size(
                        surfaceWidth,
                        (h - pad * 2f - barH - 3f).coerceAtLeast(0f),
                    ),
                )
            }

            NavChrome.TOP_PIVOT -> {
                drawRect(color = accent, topLeft = Offset(2f, 3f), size = Size(w * 0.45f, 4f))
                drawRect(color = muted, topLeft = Offset(w * 0.52f, 3f), size = Size(w * 0.35f, 4f))
                drawRect(color = accent, topLeft = Offset(2f, 9f), size = Size(w * 0.35f, 2f))
                drawRect(color = surface, topLeft = Offset(2f, 13f), size = Size(w - 4f, h - 15f))
            }

            NavChrome.LEFT_RAIL -> {
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(10f, h - 4f))
                drawLine(color = muted, start = Offset(14f, 2f), end = Offset(14f, h - 2f), strokeWidth = 1.5f)
                drawRect(color = surface, topLeft = Offset(16f, 2f), size = Size(w - 18f, h - 4f))
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                drawLine(color = accent, start = Offset(3f, 7f), end = Offset(w - 3f, 7f), strokeWidth = 1.5f)
                drawRect(color = surface, topLeft = Offset(3f, 10f), size = Size(w - 6f, h - 18f))
                drawLine(color = accent, start = Offset(3f, h - 6f), end = Offset(w - 3f, h - 6f), strokeWidth = 2f)
            }

            NavChrome.PIP_BOY -> {
                // Notched top CRT tab bar + phosphor scanline screen + segmented bottom telemetry footer
                drawLine(color = accent, start = Offset(2f, 7f), end = Offset(w - 2f, 7f), strokeWidth = 1.5f)
                drawRect(color = accent, topLeft = Offset(4f, 3f), size = Size(w * 0.28f, 4f))
                drawRect(color = surface, topLeft = Offset(2f, 9f), size = Size(w - 4f, h - 16f))
                drawLine(color = accent.copy(alpha = 0.25f), start = Offset(3f, h * 0.42f), end = Offset(w - 3f, h * 0.42f), strokeWidth = 1f)
                drawLine(color = accent.copy(alpha = 0.25f), start = Offset(3f, h * 0.58f), end = Offset(w - 3f, h * 0.58f), strokeWidth = 1f)
                // 3 bottom segmented telemetry blocks
                val segW = (w - 8f) / 3f
                for (i in 0..2) {
                    drawRect(color = if (i == 0) accent else muted, topLeft = Offset(2f + i * (segW + 2f), h - 5f), size = Size(segW, 3f))
                }
            }

            NavChrome.STARGATE_COMMAND -> {
                // 7-chevron strip at top + chamfered angular viewport + chamfered tactical bottom dock
                val segW = (w - 10f) / 7f
                for (i in 0..6) {
                    drawRect(color = if (i == 2) accent else muted, topLeft = Offset(2f + i * (segW + 1f), 2f), size = Size(segW, 3f))
                }
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = 7f,
                    width = w - 4f,
                    height = h - 14f,
                    cut = 3f,
                    fillColor = surface,
                    strokeColor = muted,
                    strokeWidth = 1f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = h - 5f,
                    width = w - 4f,
                    height = 3f,
                    cut = 1.5f,
                    fillColor = accent,
                    strokeColor = accent,
                    strokeWidth = 0.8f,
                )
            }

            NavChrome.LIQUID_GLASS -> {
                // Floating translucent capsule canopy + floating capsule dock island
                drawRoundRect(color = accent.copy(alpha = 0.45f), topLeft = Offset(5f, 2f), size = Size(w - 10f, 5f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 9f), size = Size(w - 6f, h - 17f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = accent, topLeft = Offset(6f, h - 7f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(8f, 8f))
            }

            NavChrome.M3_EXPRESSIVE -> {
                // Sculpted rounded viewport + bold oversized pill indicator inside bottom NavigationBar
                drawRoundRect(color = surface, topLeft = Offset(2f, 3f), size = Size(w - 4f, h - 11f), cornerRadius = CornerRadius(6f, 6f))
                drawRect(color = muted.copy(alpha = 0.5f), topLeft = Offset(2f, h - 7f), size = Size(w - 4f, 5f))
                drawRoundRect(color = accent, topLeft = Offset(w * 0.16f, h - 6f), size = Size(w * 0.28f, 3.5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.WINAMP_CLASSIC -> {
                // Beveled dark player deck + glowing green LCD EQ spectrum + bottom transport keys
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 4f))
                drawRect(color = cs.scrim, topLeft = Offset(3f, 7f), size = Size(w - 6f, h - 15f))
                val barW = (w - 14f) / 6f
                val heights = floatArrayOf(0.55f, 0.85f, 0.65f, 0.95f, 0.50f, 0.72f)
                for (i in 0..5) {
                    val bh = (h - 19f) * heights[i]
                    drawRect(color = accent, topLeft = Offset(5f + i * (barW + 1f), h - 9f - bh), size = Size(barW, bh))
                }
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 4f))
            }

            NavChrome.WIN95_CLASSIC -> {
                // Classic blue titlebar + beveled 3D window + bottom Start taskbar
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 5f))
                drawRect(color = surface, topLeft = Offset(2f, 8f), size = Size(w - 4f, h - 15f))
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f))
                drawRect(color = accent, topLeft = Offset(3f, h - 5f), size = Size(w * 0.26f, 3f))
            }

            NavChrome.FRUTIGER_AERO -> {
                // Wet-glass Aurora reflection band + glossy orb bottom taskbar
                drawRoundRect(color = accent.copy(alpha = 0.55f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 9f), size = Size(w - 6f, h - 16f), cornerRadius = CornerRadius(5f, 5f))
                drawRoundRect(color = accent.copy(alpha = 0.45f), topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f), cornerRadius = CornerRadius(4f, 4f))
                drawCircle(color = accent, radius = 3.2f, center = Offset(8f, h - 3.5f))
            }

            NavChrome.PSP_XMB -> {
                // Flowing sine ribbon backdrop + top 5-dot pivot axis + bottom thumb crossbar dock
                val wave = Path().apply {
                    moveTo(2f, h * 0.60f)
                    cubicTo(w * 0.35f, h * 0.32f, w * 0.65f, h * 0.78f, w - 2f, h * 0.48f)
                }
                drawPath(path = wave, color = accent.copy(alpha = 0.65f), style = Stroke(width = 2f))
                for (i in 0..4) {
                    drawCircle(
                        color = if (i == 2) accent else muted,
                        radius = if (i == 2) 3.2f else 2f,
                        center = Offset(7f + i * ((w - 14f) / 4f), 9f),
                    )
                }
                drawRoundRect(
                    color = muted.copy(alpha = 0.55f),
                    topLeft = Offset(3f, h - 7f),
                    size = Size(w - 6f, 5f),
                    cornerRadius = CornerRadius(3f, 3f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.36f, h - 6f),
                    size = Size(w * 0.28f, 3f),
                    cornerRadius = CornerRadius(2f, 2f),
                )
            }

            NavChrome.MAC_AQUA -> {
                // Brushed pinstripe header with 3 traffic lights + floating bottom Aqua dock
                drawRoundRect(color = muted.copy(alpha = 0.7f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(4f, 4f))
                drawCircle(color = aquaTrafficLights[0], radius = 1.6f, center = Offset(6f, 5f))
                drawCircle(color = aquaTrafficLights[1], radius = 1.6f, center = Offset(10.5f, 5f))
                drawCircle(color = aquaTrafficLights[2], radius = 1.6f, center = Offset(15f, 5f))
                val viewportTop = 10f
                val viewportHeight = h - 17f
                drawRoundRect(color = surface, topLeft = Offset(3f, viewportTop), size = Size(w - 6f, viewportHeight), cornerRadius = CornerRadius(4f, 4f))
                val pinstripeColor = muted.copy(alpha = 0.28f)
                for (fraction in floatArrayOf(0.28f, 0.52f, 0.76f)) {
                    val y = viewportTop + viewportHeight * fraction
                    drawLine(
                        color = pinstripeColor,
                        start = Offset(4f, y),
                        end = Offset(w - 4f, y),
                        strokeWidth = 0.8f,
                    )
                }
                drawRoundRect(color = accent.copy(alpha = 0.7f), topLeft = Offset(7f, h - 6f), size = Size(w - 14f, 4.5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.SWISS_GRID -> {
                // Strict left rail + sharp 2-column grid with hairline rules
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(9f, h - 4f))
                drawLine(color = muted, start = Offset(12.5f, 2f), end = Offset(12.5f, h - 2f), strokeWidth = 1f)
                val gridX = 14.5f
                val gridW = w - gridX - 2f
                val halfW = (gridW - 2f) / 2f
                val topH = (h - 6f) * 0.48f
                drawRect(color = surface, topLeft = Offset(gridX, 2f), size = Size(halfW, topH))
                drawRect(color = surface, topLeft = Offset(gridX + halfW + 2f, 2f), size = Size(halfW, topH))
                drawRect(color = muted.copy(alpha = 0.65f), topLeft = Offset(gridX, 4f + topH), size = Size(gridW, h - 6f - topH))
            }

            NavChrome.BRUTALIST -> {
                // Raw 1px sharp boxes: exposed top header + 3-column hard-bordered grid
                drawRect(color = muted.copy(alpha = 0.7f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f))
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), style = Stroke(width = 1f))
                val colW = (w - 8f) / 3f
                val rowY = 10f
                val rowH = h - 12f
                for (i in 0..2) {
                    val x = 2f + i * (colW + 2f)
                    drawRect(color = surface, topLeft = Offset(x, rowY), size = Size(colW, rowH))
                    drawRect(color = accent, topLeft = Offset(x, rowY), size = Size(colW, rowH), style = Stroke(width = 1f))
                }
            }

            NavChrome.SKEUOMORPH -> {
                // Tactile rounded top header + rounded content surface + filled segmented bottom dock
                val skeuoChromeBars = listOf(
                    Triple(muted.copy(alpha = 0.7f), Offset(3f, 2.5f), Size(w - 6f, 5f)),
                    Triple(muted.copy(alpha = 0.55f), Offset(3f, h - 7.5f), Size(w - 6f, 5.5f)),
                )
                for ((barColor, topLeft, barSize) in skeuoChromeBars) {
                    drawRoundRect(
                        color = barColor,
                        topLeft = topLeft,
                        size = barSize,
                        cornerRadius = CornerRadius(4f, 4f),
                    )
                }
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(3f, 9.5f),
                    size = Size(w - 6f, (h - 19f).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(5f, 5f),
                )
                val segGap = 1.5f
                val segW = ((w - 9f - segGap * 2f) / 3f).coerceAtLeast(0f)
                for (i in 0..2) {
                    drawRoundRect(
                        color = if (i == 0) accent else surface,
                        topLeft = Offset(4.5f + i * (segW + segGap), h - 6.5f),
                        size = Size(segW, 3.5f),
                        cornerRadius = CornerRadius(2.5f, 2.5f),
                    )
                }
            }

            NavChrome.CYBERPUNK -> {
                // Chamfered telemetry left rail + wireframe top HUD bar + main viewport
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = 2f,
                    width = 8f,
                    height = h - 4f,
                    cut = 2.5f,
                    fillColor = accent.copy(alpha = 0.25f),
                    strokeColor = accent,
                    strokeWidth = 1.2f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 12f,
                    top = 2f,
                    width = w - 14f,
                    height = 5.5f,
                    cut = 2f,
                    fillColor = cs.secondary.copy(alpha = 0.22f),
                    strokeColor = cs.secondary,
                    strokeWidth = 1f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 12f,
                    top = 9.5f,
                    width = w - 14f,
                    height = h - 11.5f,
                    cut = 3.5f,
                    fillColor = surface,
                    strokeColor = muted,
                    strokeWidth = 1f,
                )
            }
        }
    }
}

@Composable
private fun PalettePolarityIcon(
    isLight: Boolean,
    tint: Color,
) {
    Icon(
        imageVector = if (isLight) Icons.Filled.LightMode else Icons.Filled.DarkMode,
        contentDescription = stringResource(
            if (isLight) {
                R.string.settings_appearance_palette_light_cd
            } else {
                R.string.settings_appearance_palette_dark_cd
            },
        ),
        modifier = Modifier.size(13.dp),
        tint = tint,
    )
}

@Composable
private fun MaterialYouPaletteTile(
    selected: Boolean,
    swatches: List<Color>,
    onClick: () -> Unit,
) {
    val activeLayout = LocalLinkpointLayout.current
    val tileLook = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val systemDarkTheme = isSystemInDarkTheme()
    val bgColor = if (selected) cs.subtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
        containerColor = bgColor,
        contentColor = cs.onSurface,
        border = resolveMaterialYouPaletteTileBorder(
            look = tileLook,
            selected = selected,
            colorScheme = cs,
        ),
    ) {
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(Palettes.MATERIAL_YOU.localizedName(), activeLayout),
            summary = stringResource(
                if (isDynamicColorSupported()) {
                    R.string.settings_theme_palette_material_you_note
                } else {
                    R.string.settings_theme_palette_material_you_fallback_note
                },
            ),
            selected = selected,
            onClick = onClick,
            modifier = Modifier
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("palette_${Palettes.MATERIAL_YOU_KEY}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    for (swatch in swatches) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(swatch)
                                .themedBorder(color = cs.outlineVariant, width = 0.75.dp, shape = MaterialTheme.shapes.extraSmall),
                        )
                    }
                }
            },
            titleAccessory = {
                PalettePolarityIcon(
                    isLight = !systemDarkTheme,
                    tint = if (selected) cs.primary else cs.onSurfaceVariant,
                )
            },
        )
    }
}

@Composable
private fun PaletteRow(
    palette: PaletteDef,
    groupAccent: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val activeLayout = LocalLinkpointLayout.current
    val tileLook = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val bgColor = if (selected) cs.subtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
        containerColor = bgColor,
        contentColor = cs.onSurface,
        border = resolvePaletteRowBorder(
            activeLayout = activeLayout,
            look = tileLook,
            selected = selected,
            groupAccent = groupAccent,
        ),
    ) {
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(palette.localizedName(), activeLayout),
            summary = palette.localizedNote(),
            selected = selected,
            onClick = onClick,
            modifier = Modifier
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("palette_${palette.key}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(Color(palette.c.getValue(k)))
                                .themedBorder(color = cs.outlineVariant, width = 0.75.dp, shape = MaterialTheme.shapes.extraSmall),
                        )
                    }
                }
            },
            titleAccessory = {
                PalettePolarityIcon(
                    isLight = palette.light,
                    tint = if (selected) groupAccent else cs.onSurfaceVariant,
                )
            },
        )
    }
}
