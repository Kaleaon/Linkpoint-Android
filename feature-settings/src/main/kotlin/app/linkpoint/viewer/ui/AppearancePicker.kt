package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeLayoutPack
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.*
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.LinkpointCrystal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import app.linkpoint.feature.settings.R as FeatureSettingsR

val PRESET_GROUP_ORDER = listOf(
    PaletteFamily.TERMINAL_NEON,
    PaletteFamily.CONSOLE_AMBER,
    PaletteFamily.METAL_JEWEL,
    PaletteFamily.MODERN_DARK,
    PaletteFamily.DAYLIGHT,
)

val STATIC_PALETTE_FILTER_FAMILIES = listOf(PaletteFamily.ALL) + PRESET_GROUP_ORDER

private enum class ThemeStudioTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
    val tag: String,
) {
    CUSTOMIZE(FeatureSettingsR.string.theme_studio_tab_customize, LinkpointIcons.System.Sliders, "appearance_tab_customize"),
    PALETTES(FeatureSettingsR.string.theme_studio_tab_palettes, LinkpointIcons.System.ThemeStudio, "appearance_tab_palettes"),
    LAYOUTS(FeatureSettingsR.string.theme_studio_tab_layouts, LinkpointIcons.Nav.TilesGrid, "appearance_tab_layouts"),
}

fun isCustomThemeDraftDirty(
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
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    var family by remember { mutableStateOf(PaletteFamily.ALL) }
    var activeTab by rememberSaveable { mutableStateOf(ThemeStudioTab.CUSTOMIZE) }
    val context = LocalContext.current
    val systemDarkTheme = isSystemInDarkTheme()
    val highContrast = LocalHighContrastEnabled.current
    val colorVisionMode = LocalColorVisionMode.current
    val activePalette = Palettes.byKey(paletteKey)
    val rawDynamicScheme = if (activePalette.isDynamicPalette()) rememberPlatformDynamicColorScheme(darkTheme = systemDarkTheme) else null
    val resolvedActivePalette = remember(
        activePalette.key,
        activeLayout.key,
        systemDarkTheme,
        rawDynamicScheme,
        highContrast,
        colorVisionMode,
    ) {
        if (!activePalette.isDynamicPalette()) {
            activePalette
        } else if (rawDynamicScheme != null) {
            val dynamicScheme = buildLinkpointColorScheme(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = activeLayout,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
            )
            val dynamicExtra = buildLinkpointExtraColors(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = activeLayout,
                scheme = dynamicScheme,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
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
                colorScheme = fallback.colorScheme,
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
        val nextPalette = Palettes.byKey(nextPaletteKey)
        val nextPaletteName = nextPalette.localizedNameResOrNull()
            ?.takeIf { it != 0 }
            ?.let { resId -> ViewerResourceBridge.resolveStringById(context, resId) }
            ?: nextPalette.name

        if (nextLayoutKey != null) {
            host.setLayout(nextLayoutKey)
        }
        host.setPalette(nextPaletteKey)
        persistedRevision++

        if (hadCustomTheme) {
            scope.launch {
                val _ = showUndoSnackbar(
                    hostState = snackbarHostState,
                    message = context.getString(FeatureSettingsR.string.theme_studio_palette_switched_snackbar, nextPaletteName),
                    undoLabel = context.getString(FeatureSettingsR.string.theme_studio_action_undo),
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
    val contrastAudit = remember(
        draftTheme.colors,
        resolvedActivePalette,
        fallbackColors,
        activeLayout,
        highContrast,
        colorVisionMode,
    ) {
        CustomThemeCodec.auditRenderedThemeContrast(
            draftColors = draftTheme.colors,
            basePalette = resolvedActivePalette,
            fallbackColors = fallbackColors,
            layout = activeLayout,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
    }

    val exportDocLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/json",
    ) { uri, token, _ ->
        val _ = scope.launch {
            val writeOutcome = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = context,
                    uri = uri,
                    token = token,
                )
            }
            writeOutcome.fold(
                onSuccess = {
                    errorMessage = null
                    validationErrors = emptyList()
                    statusMessage = context.getString(FeatureSettingsR.string.theme_studio_status_exported)
                },
                onFailure = { err ->
                    statusMessage = null
                    validationErrors = emptyList()
                    errorMessage = context.getString(
                        FeatureSettingsR.string.theme_studio_error_export_failed,
                        err.toUserFacingError(
                            context = context,
                            fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                            logTag = "ThemeStudio",
                        ),
                    )
                },
            )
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
                            statusMessage = context.getString(FeatureSettingsR.string.theme_studio_status_imported, importedTheme.name)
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
                            FeatureSettingsR.string.theme_studio_error_file_import,
                            err.toUserFacingError(
                                context = context,
                                fallbackResId = FeatureSettingsR.string.theme_studio_error_unable_read_file,
                                logTag = "ThemeStudio",
                            ),
                        )
                    },
                )
            }
        }
    }

    val activeLayoutName = activeLayout.localizedName()
    val activePaletteName = activePalette.localizedName()
    val subtitlePaletteName = savedCustomTheme?.name ?: activePaletteName
    val sheetTitleRaw = stringResource(FeatureSettingsR.string.theme_studio_sheet_title)
    val sheetTitle = SettingsThemeStyle.formatTitle(sheetTitleRaw, activeLayout)
    val resolvedErrorMessage = errorMessage ?: validationErrors
        .takeIf { it.isNotEmpty() }
        ?.map { it.formatLocalized() }
        ?.joinToString("; ")

    ThemedBottomSheet(
        onDismissRequest = requestDismiss,
        title = sheetTitleRaw,
        subtitle = "$activeLayoutName · $subtitlePaletteName",
        onClose = requestDismiss,
        closeTestTag = "appearance_sheet_close",
        closeContentDescription = stringResource(FeatureSettingsR.string.theme_studio_close_sheet_cd),
        playHeaderCloseSound = false,
        leadingHeaderContent = {
            LinkpointCrystal(
                modifier = Modifier
                    .size(40.dp)
                    .testTag("appearance_sheet_crystal"),
                animated = true,
                contentDescription = null,
            )
        },
        sheetState = sheetState,
        paneTitleText = sheetTitle,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = if (activeTab == ThemeStudioTab.CUSTOMIZE) 320.dp else 120.dp,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        canDismiss = !isDirty,
        onDismissBlocked = { showUnsavedChangesDialog = true },
    ) {
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val sheetMaxWidth = adaptiveSpec.maxWidth.takeIf { it != androidx.compose.ui.unit.Dp.Unspecified } ?: 640.dp
        Box(
            modifier = Modifier
                .widthIn(max = sheetMaxWidth)
                .fillMaxWidth()
                .then(if (!unifiedScroll) Modifier.adaptiveSheetFillHeight(0.88f) else Modifier)
                .testTag("appearance_sheet_body"),
        ) {
            Column(
                modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            ) {
                val sheetPad = activeLayout.spacingUnit.coerceIn(10.dp, 18.dp)
                val sheetGap = activeLayout.look.gap.coerceIn(8.dp, 16.dp)
                val isCompactStudioViewport = rememberIsCompactViewport()
                val windowClass = currentLinkpointWindowClass()
                val compactTabLayout = shouldUseCompactThemeStudioTabs(
                    windowClass = windowClass,
                    effectiveFontScale = currentEffectiveFontScale(),
                )
                ThemedSegmentedSelector(
                    options = ThemeStudioTab.entries.map { tab ->
                        ThemedSegmentedOption(
                            value = tab,
                            label = stringResource(tab.labelRes),
                            icon = if (!compactTabLayout && !isCompactStudioViewport) tab.icon else null,
                            testTag = tab.tag,
                        )
                    },
                    selectedValue = activeTab,
                    onSelect = { tab ->
                        performHaptic(HapticEffect.CHIP_TAP)
                        activeTab = tab
                    },
                    modifier = Modifier.padding(horizontal = sheetPad),
                    role = Role.Tab,
                    fillMaxWidth = true,
                    compact = true,
                    hapticEffect = null,
                )
                ThemedHorizontalDivider()

                when (activeTab) {
                    ThemeStudioTab.CUSTOMIZE -> {
                        val customizeContent: @Composable () -> Unit = {
                            CustomThemeStudioTabContent(
                                draftTheme = draftTheme,
                                fallbackColors = fallbackColors,
                                contrastWarnings = contrastAudit.renderedWarnings,
                                adjustedContrastWarnings = contrastAudit.adjustedUserEditWarnings,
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
                                activeLayoutName = activeLayoutName,
                                isLightPalette = isLightPaletteDraft,
                            )
                        }
                        val latestCustomizeContent by rememberUpdatedState(customizeContent)
                        val movableCustomizeContent = remember {
                            movableContentOf { latestCustomizeContent() }
                        }
                        if (unifiedScroll) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(sheetPad),
                                verticalArrangement = Arrangement.spacedBy(sheetGap),
                            ) {
                                movableCustomizeContent()
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(sheetPad),
                                verticalArrangement = Arrangement.spacedBy(sheetGap),
                            ) {
                                item(key = "custom_theme_studio_body") {
                                    movableCustomizeContent()
                                }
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
                                statusMessage = context.getString(FeatureSettingsR.string.theme_studio_status_saved)
                            },
                            onShareLink = {
                                val link = CustomThemeCodec.encodeShareLink(draftTheme.copy(version = CustomThemeCodec.SCHEMA_VERSION, active = true))
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(FeatureSettingsR.string.theme_studio_clipboard_label), link))
                                errorMessage = null
                                validationErrors = emptyList()
                                statusMessage = context.getString(FeatureSettingsR.string.theme_studio_status_share_copied)
                            },
                            onExportJson = {
                                val toExport = draftTheme.copy(version = CustomThemeCodec.SCHEMA_VERSION, active = true)
                                val json = CustomThemeCodec.toJsonString(toExport, pretty = true)
                                exportDocLauncher.launchWithStagedText(
                                    suggestedFileName = CustomThemeCodec.exportFileName(toExport),
                                    content = json,
                                    onStageFailed = { err ->
                                        statusMessage = null
                                        validationErrors = emptyList()
                                        errorMessage = context.getString(
                                            FeatureSettingsR.string.theme_studio_error_export_failed,
                                            err.toUserFacingError(
                                                context = context,
                                                fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                                                logTag = "ThemeStudio",
                                            ),
                                        )
                                    },
                                    onUnavailable = {
                                        statusMessage = null
                                        validationErrors = emptyList()
                                        errorMessage = context.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                    },
                                )
                            },
                            onImportJson = {
                                errorMessage = null
                                validationErrors = emptyList()
                                val _ = importDocLauncher.safeLaunch(arrayOf("application/json", "text/plain", "*/*")) {
                                    statusMessage = null
                                    validationErrors = emptyList()
                                    errorMessage = context.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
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
                                    statusMessage = context.getString(FeatureSettingsR.string.theme_studio_status_reset, activePaletteName)
                                }
                            },
                        )
                    }

                    ThemeStudioTab.PALETTES -> {
                        AppearanceStudioTwoPaneTab(
                            twoColumn = adaptiveSpec.twoColumn,
                            sheetPad = sheetPad,
                            sheetGap = sheetGap,
                            twoColumnRowTag = "appearance_palettes_two_column_row",
                            previewPaneTag = "appearance_palettes_preview_pane",
                            listTag = "appearance_palettes_list",
                            unifiedScroll = unifiedScroll,
                            modifier = if (unifiedScroll) Modifier else Modifier.weight(1f),
                            previewContent = { paneModifier ->
                                Column(
                                    modifier = paneModifier,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    LiveDesignPreviewCard(
                                        activeLayout = activeLayout,
                                        activePalette = activePalette,
                                        crtEffectsEnabled = crtEffectsEnabled,
                                        glassEffectsEnabled = glassEffectsEnabled && !uiEffects.glassPausedByPowerPolicy,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                        glassPausedByPowerPolicy = uiEffects.glassPausedByPowerPolicy,
                                        largeTypeEnabled = largeTypeEnabled,
                                        crtPausedByReducedMotion = uiEffects.crtPausedByReducedMotion,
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
                            },
                            packsContent = { paneModifier ->
                                Box(modifier = paneModifier) {
                                    AppearanceColourPackSection(
                                        currentPaletteKey = paletteKey,
                                        selectedFamily = family,
                                        onSelectFamily = { family = it },
                                        onSelectPalette = { nextKey ->
                                            applyPaletteSelection(nextPaletteKey = nextKey)
                                        },
                                    )
                                }
                            },
                        )
                    }

                    ThemeStudioTab.LAYOUTS -> {
                        AppearanceStudioTwoPaneTab(
                            twoColumn = adaptiveSpec.twoColumn,
                            sheetPad = sheetPad,
                            sheetGap = sheetGap,
                            twoColumnRowTag = "appearance_layouts_two_column_row",
                            previewPaneTag = "appearance_layouts_preview_pane",
                            listTag = "appearance_layouts_list",
                            unifiedScroll = unifiedScroll,
                            modifier = if (unifiedScroll) Modifier else Modifier.weight(1f),
                            previewContent = { paneModifier ->
                                Column(
                                    modifier = paneModifier,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    LiveDesignPreviewCard(
                                        activeLayout = activeLayout,
                                        activePalette = activePalette,
                                        crtEffectsEnabled = crtEffectsEnabled,
                                        glassEffectsEnabled = glassEffectsEnabled && !uiEffects.glassPausedByPowerPolicy,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                        glassPausedByPowerPolicy = uiEffects.glassPausedByPowerPolicy,
                                        largeTypeEnabled = largeTypeEnabled,
                                        crtPausedByReducedMotion = uiEffects.crtPausedByReducedMotion,
                                    )
                                    AppearanceLayoutsDisplayToggles(
                                        compactDensityEnabled = compactDensityEnabled,
                                        largeTypeEnabled = largeTypeEnabled,
                                        desktopFloatersEnabled = desktopFloatersEnabled,
                                        reduceMotionEnabled = reduceMotionEnabled,
                                        onToggleCompactDensity = host::setCompactDensityEnabled,
                                        onToggleLargeType = host::setLargeTypeEnabled,
                                        onToggleDesktopFloaters = host::setDesktopFloatersEnabled,
                                        onToggleReduceMotion = host::setReduceMotionEnabled,
                                        performHaptic = performHaptic,
                                    )
                                }
                            },
                            packsContent = { paneModifier ->
                                Box(modifier = paneModifier) {
                                    AppearanceLayoutPackSection(
                                        currentLayoutKey = layoutKey,
                                        crtEffectsEnabled = crtEffectsEnabled,
                                        glassEffectsEnabled = glassEffectsEnabled,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                        glassPausedByPowerPolicy = uiEffects.glassPausedByPowerPolicy,
                                        crtPausedByReducedMotion = uiEffects.crtPausedByReducedMotion,
                                        onSelectLayout = host::setLayout,
                                        onToggleCrtEffects = host::setCrtEffectsEnabled,
                                        onToggleGlassEffects = host::setGlassEffectsEnabled,
                                    )
                                }
                            },
                        )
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
            title = stringResource(FeatureSettingsR.string.theme_studio_unsaved_title),
            onDismissRequest = { showUnsavedChangesDialog = false },
            dismissButton = {
                ThemedButton(
                    onClick = { showUnsavedChangesDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_studio_unsaved_keep_editing"),
                ) {
                    Text(viewerStringResource("theme_studio_unsaved_keep_editing", "Keep editing"))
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
                    Text(viewerStringResource("theme_studio_unsaved_discard", "Discard"))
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
                    Text(viewerStringResource("theme_studio_unsaved_save", "Save"))
                }
            },
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.theme_studio_unsaved_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (showResetConfirmDialog) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSettingsR.string.theme_studio_reset_confirm_title),
            message = stringResource(FeatureSettingsR.string.theme_studio_reset_confirm_message, activePaletteName),
            confirmLabel = stringResource(FeatureSettingsR.string.theme_studio_action_reset),
            dismissLabel = stringResource(FeatureSettingsR.string.theme_studio_color_picker_cancel),
            confirmTestTag = "theme_studio_reset_confirm",
            dismissTestTag = "theme_studio_reset_cancel",
            onConfirm = {
                val prevSavedTheme = CustomThemeCodec.parsePersistedOrNull(host.prefs.customThemeJson)
                val prevLiveTheme = host.customTheme.value
                val prevDraftTheme = draftTheme
                val resetStatus = context.getString(FeatureSettingsR.string.theme_studio_status_reset, activePaletteName)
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
                        undoLabel = context.getString(FeatureSettingsR.string.theme_studio_action_undo),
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

@Composable
private fun AppearanceStudioTwoPaneTab(
    twoColumn: Boolean,
    sheetPad: Dp,
    sheetGap: Dp,
    twoColumnRowTag: String,
    previewPaneTag: String,
    listTag: String,
    modifier: Modifier = Modifier,
    unifiedScroll: Boolean = false,
    previewContent: @Composable (Modifier) -> Unit,
    packsContent: @Composable (Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val previewScrollState = rememberScrollState()
    val packsScrollState = rememberScrollState()
    val singleColumnScrollState = rememberScrollState()
    MovableTwoPaneLayout(
        primaryContent = previewContent,
        secondaryContent = packsContent,
        layoutKey = Pair(unifiedScroll, twoColumn),
    ) { movablePreview, movablePacks ->
        if (unifiedScroll) {
            // Unified scroll: the sheet itself scrolls, so panes render
            // non-lazily with no nested verticalScroll, weight, or fillMaxHeight.
            if (twoColumn) {
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .padding(horizontal = sheetPad)
                        .testTag(twoColumnRowTag),
                    horizontalArrangement = Arrangement.spacedBy(sheetGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    movablePreview(
                        Modifier
                            .weight(1f)
                            .padding(vertical = sheetPad)
                            .testTag(previewPaneTag),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = sheetPad)
                            .testTag(listTag),
                        verticalArrangement = Arrangement.spacedBy(sheetGap),
                    ) {
                        movablePacks(Modifier.fillMaxWidth())
                    }
                }
            } else {
                Column(
                    modifier = modifier
                        .fillMaxWidth()
                        .padding(sheetPad)
                        .testTag(listTag),
                    verticalArrangement = Arrangement.spacedBy(sheetGap),
                ) {
                    movablePreview(Modifier.fillMaxWidth())
                    movablePacks(Modifier.fillMaxWidth())
                }
            }
        } else if (twoColumn) {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = sheetPad)
                    .testTag(twoColumnRowTag),
                horizontalArrangement = Arrangement.spacedBy(sheetGap),
                verticalAlignment = Alignment.Top,
            ) {
                movablePreview(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(previewScrollState)
                        .padding(vertical = sheetPad)
                        .testTag(previewPaneTag),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(packsScrollState)
                        .semantics {
                            scrollToIndex { index ->
                                if (index == 0) {
                                    scope.launch { packsScrollState.scrollTo(0) }
                                    true
                                } else {
                                    false
                                }
                            }
                        }
                        .padding(vertical = sheetPad)
                        .testTag(listTag),
                    verticalArrangement = Arrangement.spacedBy(sheetGap),
                ) {
                    movablePacks(Modifier.fillMaxWidth())
                }
            }
        } else {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .verticalScroll(singleColumnScrollState)
                    .semantics {
                        scrollToIndex { index ->
                            if (index == 0) {
                                scope.launch { singleColumnScrollState.scrollTo(0) }
                                true
                            } else {
                                false
                            }
                        }
                    }
                    .padding(sheetPad)
                    .testTag(listTag),
                verticalArrangement = Arrangement.spacedBy(sheetGap),
            ) {
                movablePreview(Modifier.fillMaxWidth())
                movablePacks(Modifier.fillMaxWidth())
            }
        }
    }
}

private fun writeThemeTextToUri(context: Context, uri: Uri, text: String): Result<Unit> = SafDocumentWriter.writeText(
    context = context,
    uri = uri,
    content = text,
    openErrorMessage = context.getString(FeatureSettingsR.string.theme_studio_error_unable_open_dest),
)

private fun readThemeTextFromUri(context: Context, uri: Uri, maxBytes: Int): Result<String> = runCatching {
    val input = context.contentResolver.openInputStream(uri)
        ?: error(context.getString(FeatureSettingsR.string.theme_studio_error_unable_open_selected))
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
fun AppearanceStudioLauncherCard(
    currentPaletteKey: String,
    crtEffectsEnabled: Boolean,
    onOpenStudio: () -> Unit,
    modifier: Modifier = Modifier,
    crtPausedByPowerPolicy: Boolean = false,
    crtPausedByReducedMotion: Boolean = false,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activePalette = Palettes.byKey(currentPaletteKey)
    val activeLayout = LocalLinkpointLayout.current
    val activeLayoutName = activeLayout.localizedName()
    val activePaletteName = activePalette.localizedName()
    val activeGroup = activePalette.family()
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp)
    val isPipBoy = activeLayout.navChrome == NavChrome.PIP_BOY
    val highContrast = LocalHighContrastEnabled.current
    val reducedMotion = rememberReducedMotionEnabled()
    val crtStatus = resolveCrtStatus(
        crtEffectsEnabled = crtEffectsEnabled,
        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
        highContrast = highContrast,
        reducedMotion = reducedMotion,
        crtPausedByReducedMotion = crtPausedByReducedMotion,
    )
    val isEffectiveLight = if (activePalette.isDynamicPalette()) lp.isLight else activePalette.light
    val modeLabel = stringResource(
        if (isEffectiveLight) {
            FeatureSettingsR.string.settings_appearance_mode_light
        } else {
            FeatureSettingsR.string.settings_appearance_mode_dark
        },
    )
    val crtLabel = if (isPipBoy) {
        stringResource(
            when (crtStatus) {
                CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y ->
                    ViewerResourceBridge.stringResByName("settings_appearance_badge_crt_paused", "CRT PAUSED")

                CrtStatus.ON ->
                    ViewerResourceBridge.stringResByName("settings_appearance_badge_crt_on", "CRT ON")

                CrtStatus.OFF, CrtStatus.SUPPRESSED_VIEWPORT ->
                    ViewerResourceBridge.stringResByName("settings_appearance_badge_crt_off", "CRT OFF")
            },
        )
    } else {
        null
    }
    val subtitle = if (crtLabel != null) {
        "$activeLayoutName · $activePaletteName ($modeLabel) · $crtLabel"
    } else {
        "$activeLayoutName · $activePaletteName ($modeLabel)"
    }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_appearance_panel_title),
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
                    text = "$activeLayoutName · $activePaletteName",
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
                            accent = when (crtStatus) {
                                CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y -> lp.warn
                                CrtStatus.ON -> lp.ok
                                CrtStatus.OFF, CrtStatus.SUPPRESSED_VIEWPORT -> cs.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("settings_appearance_crt_badge"),
                        )
                    }
                }
            }
        }
        ThemedButton(
            onClick = onOpenStudio,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_open_appearance_studio"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(LinkpointIcons.System.ThemeStudio, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(FeatureSettingsR.string.social_info_open_theme_layout_studio))
        }
    }
}
