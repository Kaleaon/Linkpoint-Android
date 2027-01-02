package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.DiceRollSpec
import app.linkpoint.core.chat.DiceRoller
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.toLocalChatRange
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UnsavedDraftDiscardDialog
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberGuardedThemedBottomSheetState
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberUnsavedDraftDismissGuard
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

private val QUICK_DICE_PRESETS = listOf(
    "d20" to DiceRollSpec(count = 1, sides = 20),
    "2d6" to DiceRollSpec(count = 2, sides = 6),
    "d100" to DiceRollSpec(count = 1, sides = 100),
)

/**
 * Collapsible inline roleplay action strip pinned above [WorldChatBar] and local [Composer].
 *
 * Provides one-handed access to the segmented `IC | OOC` mode toggle, the active persona pill
 * (opening [PersonaStudioSheet]), quick dice presets (`d20`, `2d6`, `d100`), and an expandable
 * custom dice tray with private whisper mode.
 */
@Composable
fun RoleplayChatStrip(
    host: ViewerHost,
    onOpenPersonaStudio: () -> Unit,
    onRollDice: (spec: DiceRollSpec, isPrivate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val performHaptic = rememberHapticPerformer()

    val oocMode by host.roleplayOocMode.collectAsStateWithLifecycle()
    val personas by host.roleplayPersonas.collectAsStateWithLifecycle()
    val activePersonaId by host.activeRoleplayPersonaId.collectAsStateWithLifecycle()
    val activePersona = remember(personas, activePersonaId) {
        personas.firstOrNull { it.id == activePersonaId }
    }

    var diceTrayExpanded by rememberSaveable { mutableStateOf(false) }
    var customDiceInput by rememberSaveable { mutableStateOf("1d20+4") }
    var privateRoll by rememberSaveable { mutableStateOf(false) }
    var diceError by remember { mutableStateOf<String?>(null) }

    val icLabel = stringResource(ViewerResourceBridge.stringResByName("roleplay_mode_ic"))
    val oocLabel = stringResource(ViewerResourceBridge.stringResByName("roleplay_mode_ooc"))
    val personaPillLabel = activePersona?.displayName ?: stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_studio_title"))
    val personaPillCd = stringResource(FeatureSocialR.string.roleplay_persona_pill_cd, personaPillLabel)
    val diceTrayCd = stringResource(FeatureSocialR.string.roleplay_dice_tray_toggle_cd)
    val invalidDiceMsg = stringResource(ViewerResourceBridge.stringResByName("world_chat_error_usage_roll"))

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("roleplay_chat_strip"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.listSpacing, vertical = look.densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                // Segmented IC | OOC pill toggle
                val modeOptions = remember(icLabel, oocLabel) {
                    listOf(
                        ThemedSegmentedOption(
                            value = false,
                            label = icLabel,
                            testTag = "roleplay_mode_ic",
                        ),
                        ThemedSegmentedOption(
                            value = true,
                            label = oocLabel,
                            testTag = "roleplay_mode_ooc",
                        ),
                    )
                }
                ThemedSegmentedSelector(
                    options = modeOptions,
                    selectedValue = oocMode,
                    onSelect = host::setRoleplayOocMode,
                    modifier = Modifier.linkpointBringIntoViewOnFocus(),
                    role = Role.RadioButton,
                    fillMaxWidth = false,
                    scrollable = false,
                    compact = true,
                    minTouchTargetHeight = 48.dp,
                    containerTestTag = "roleplay_ic_ooc_toggle",
                    hapticEffect = HapticEffect.CHIP_TAP,
                )

                // Active Persona Pill (opens Persona Studio bottom sheet)
                ThemedSurface(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onOpenPersonaStudio()
                    },
                    role = ThemedSurfaceRole.BADGE,
                    selected = activePersona != null,
                    shape = look.chipShape,
                    containerColor = contentCs.surfaceContainerHigh,
                    borderColor = if (activePersona != null) contentCs.primary else null,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.chipShape)
                        .linkpointBringIntoViewOnFocus()
                        .semantics {
                            role = Role.Button
                            contentDescription = personaPillCd
                        }
                        .testTag("roleplay_persona_pill"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.cardPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(look.statusDotShape)
                                .background(if (activePersona != null) contentCs.primary else contentCs.onSurfaceVariant),
                        )
                        Text(
                            text = personaPillLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Quick Dice preset chips (d20, 2d6, d100)
                val diceColors = contentCs.opaqueContainerColors(ContainerTone.SECONDARY)
                for ((label, spec) in QUICK_DICE_PRESETS) {
                    val rollCd = stringResource(FeatureSocialR.string.roleplay_dice_quick_cd, label)
                    ThemedSurface(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onRollDice(spec, privateRoll)
                        },
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.chipShape,
                        containerColor = diceColors.container,
                        contentColor = diceColors.content,
                        border = look.borderStroke(contentCs.secondary),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.chipShape)
                            .linkpointBringIntoViewOnFocus()
                            .semantics {
                                role = Role.Button
                                contentDescription = rollCd
                            }
                            .testTag("roleplay_dice_$label"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = diceColors.content,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Custom Dice Tray toggle
                ThemedIconButton(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        diceTrayExpanded = !diceTrayExpanded
                    },
                    checked = diceTrayExpanded,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("roleplay_dice_tray_toggle"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Sliders,
                        contentDescription = diceTrayCd,
                        tint = if (diceTrayExpanded) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        val motion = rememberEffectiveLinkpointMotion()
        AnimatedVisibility(
            visible = diceTrayExpanded,
            enter = motion.expandEnterTransition(),
            exit = motion.shrinkExitTransition(),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = LocalLinkpointLook.current.cardShape,
                containerColor = cs.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("roleplay_dice_tray"),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                val isUltraCompact = rememberIsUltraCompactWidth()
                val customDiceInputField = rememberMovableSlot(transitionKey = isUltraCompact) { fieldModifier ->
                    ThemedTextField(
                        value = customDiceInput,
                        onValueChange = {
                            customDiceInput = it
                            diceError = null
                        },
                        label = { Text(stringResource(FeatureSocialR.string.roleplay_dice_expression_label)) },
                        placeholder = { Text(stringResource(FeatureSocialR.string.roleplay_dice_expression_hint)) },
                        singleLine = true,
                        isError = diceError != null,
                        modifier = fieldModifier
                            .worldTextInputFocus(host.worldInput)
                            .linkpointFieldError(diceError)
                            .testTag("roleplay_dice_custom_input"),
                    )
                }
                val customDiceRollButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                    ThemedButton(
                        onClick = {
                            val parsed = DiceRoller.parse(customDiceInput)
                            if (parsed == null) {
                                diceError = invalidDiceMsg
                                performHaptic(HapticEffect.REJECT)
                            } else {
                                diceError = null
                                performHaptic(HapticEffect.CONFIRM)
                                onRollDice(parsed, privateRoll)
                            }
                        },
                        modifier = buttonModifier.testTag("roleplay_dice_custom_roll"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.roleplay_dice_roll_action))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    if (isUltraCompact) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        ) {
                            customDiceInputField(Modifier.fillMaxWidth())
                            customDiceRollButton(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        ) {
                            customDiceInputField(Modifier.weight(1f))
                            customDiceRollButton(Modifier)
                        }
                    }
                    diceError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = frostedCs.error,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                    ThemedSwitchRow(
                        title = stringResource(FeatureSocialR.string.roleplay_dice_private_title),
                        summary = stringResource(FeatureSocialR.string.roleplay_dice_private_summary),
                        checked = privateRoll,
                        onCheckedChange = { privateRoll = it },
                        modifier = Modifier.testTag("roleplay_dice_private_switch"),
                    )
                }
            }
        }
    }
}

/** Persona card columns for the resolved sheet spec: two at studio widths, else one. */
fun personaStudioColumnCount(twoColumn: Boolean): Int = if (twoColumn) 2 else 1

/**
 * Resolves the effective maximum width for [PersonaEditorForm] inside [PersonaStudioSheet].
 *
 * In two-column studio mode, caps the form to 75% of the resolved sheet [maxWidth] (when finite),
 * and further caps against the active layout pack's reading [lookMeasure] (such as Press's
 * `520.dp`) whenever finite. When [maxWidth] is [Dp.Unspecified] (e.g. phones), falls back to
 * [lookMeasure] if finite or [Dp.Unspecified] so compact screens remain full-width.
 */
fun personaStudioFormMaxWidth(
    maxWidth: Dp,
    twoColumn: Boolean,
    lookMeasure: Dp?,
): Dp {
    val studioCap = if (twoColumn && maxWidth != Dp.Unspecified && maxWidth.value.isFinite()) {
        maxWidth * 0.75f
    } else {
        Dp.Unspecified
    }
    val finiteLookMeasure = lookMeasure?.takeIf { it != Dp.Unspecified && it.value.isFinite() }
    return when {
        studioCap != Dp.Unspecified && finiteLookMeasure != null -> minOf(studioCap, finiteLookMeasure)
        studioCap != Dp.Unspecified -> studioCap
        finiteLookMeasure != null -> finiteLookMeasure
        else -> Dp.Unspecified
    }
}

/**
 * Caps the [PersonaEditorForm] width BEFORE [fillMaxWidth] so Compose honors the reading measure
 * and studio width cap inside a centered container.
 */
fun Modifier.personaStudioFormWidth(
    maxWidth: Dp,
    twoColumn: Boolean,
    lookMeasure: Dp?,
): Modifier {
    val effectiveFormMaxWidth = personaStudioFormMaxWidth(
        maxWidth = maxWidth,
        twoColumn = twoColumn,
        lookMeasure = lookMeasure,
    )
    return if (effectiveFormMaxWidth != Dp.Unspecified) {
        widthIn(max = effectiveFormMaxWidth).fillMaxWidth()
    } else {
        fillMaxWidth()
    }
}

@Composable
private fun PersonaStudioCard(
    persona: RoleplayPersona,
    isActive: Boolean,
    borderWidth: androidx.compose.ui.unit.Dp,
    onActivate: (RoleplayPersona) -> Unit,
    onEdit: (RoleplayPersona) -> Unit,
    onDelete: (RoleplayPersona) -> Unit,
    modifier: Modifier = Modifier,
) {
    PersonaCard(
        persona = persona,
        isActive = isActive,
        onActivate = { onActivate(persona) },
        onEdit = { onEdit(persona) },
        onDelete = { onDelete(persona) },
        borderWidth = borderWidth,
        modifier = modifier,
    )
}

/**
 * Bottom sheet for browsing, activating, creating, editing, and deleting saved [RoleplayPersona]
 * character bundles, plus one-tap access to IC-only scene transcript export.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonaStudioSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenIcLogExport: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()

    val personas by host.roleplayPersonas.collectAsStateWithLifecycle()
    val activePersonaId by host.activeRoleplayPersonaId.collectAsStateWithLifecycle()
    val switchStatus by host.roleplaySwitchStatus.collectAsStateWithLifecycle()
    val personaScope = host.roleplayPersonaAccountScope.collectAsStateWithLifecycle().value
    val aoProfile by host.aoProfile.collectAsStateWithLifecycle()
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = rememberRlvaInventoryLocked(host)

    val outfitFolders = remember(rlvaInventoryLocked, inventory) {
        if (rlvaInventoryLocked) {
            emptyList()
        } else {
            val myOutfitsId = host.session.myOutfitsFolderId()
            inventory.collectPersonalOutfitsTree(myOutfitsId)
                .wearableOutfitFolders
                .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
        }
    }

    var editingPersona by remember(personaScope) { mutableStateOf<RoleplayPersona?>(null) }
    var isCreatingNew by remember(personaScope) { mutableStateOf(false) }
    var editorHasUnsavedChanges by remember(personaScope) { mutableStateOf(false) }
    var pendingDeletePersona by remember(personaScope) { mutableStateOf<RoleplayPersona?>(null) }

    val hasUnsavedEditorDraft = (isCreatingNew || editingPersona != null) && editorHasUnsavedChanges
    val dismissGuard = rememberUnsavedDraftDismissGuard(
        hasUnsavedChanges = hasUnsavedEditorDraft,
        onConfirmDiscard = onDismiss,
        key = personaScope,
    )
    val sheetState = rememberGuardedThemedBottomSheetState(
        canDismiss = dismissGuard.canDismiss,
        onDismissBlocked = dismissGuard::onDismissBlocked,
        skipPartiallyExpanded = true,
    )

    val activatePersona: (RoleplayPersona) -> Unit = { persona ->
        performHaptic(HapticEffect.CONFIRM)
        host.activateRoleplayPersona(persona, personaScope)
    }
    val editPersona: (RoleplayPersona) -> Unit = { persona ->
        performHaptic(HapticEffect.CHIP_TAP)
        editingPersona = persona
    }
    val deletePersona: (RoleplayPersona) -> Unit = { persona ->
        pendingDeletePersona = persona
    }

    ThemedBottomSheet(
        onDismissRequest = dismissGuard::requestDismiss,
        canDismiss = dismissGuard.canDismiss,
        onDismissBlocked = dismissGuard::onDismissBlocked,
        title = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_studio_title")),
        sheetState = sheetState,
        leadingHeaderContent = {
            Icon(
                imageVector = LinkpointIcons.System.EffectsSparkle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        headerActions = {
            ThemedIconButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onOpenIcLogExport()
                },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("persona_studio_export_ic_log"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Download,
                    contentDescription = stringResource(FeatureSocialR.string.roleplay_export_ic_log_cd),
                )
            }
            if (!isCreatingNew && editingPersona == null) {
                ThemedButton(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        isCreatingNew = true
                    },
                    modifier = Modifier.testTag("persona_studio_new_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureSocialR.string.roleplay_persona_new_action))
                }
            }
        },
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        modifier = Modifier.testTag("persona_studio_sheet"),
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        ViewportBoundedSheetBody(
            modifier = Modifier.padding(bottom = density.sectionSpacing),
            maxHeight = 600.dp,
            horizontalPadding = density.sectionSpacing,
            verticalSpacing = look.densityTokens.listSpacing,
            header = {
                switchStatus?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("persona_studio_status"),
                    )
                }
            },
            body = { listModifier ->
                val editorTarget = editingPersona
                if (isCreatingNew || editorTarget != null) {
                    Box(
                        modifier = listModifier,
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        PersonaEditorForm(
                            host = host,
                            initial = editorTarget,
                            outfitFolders = outfitFolders.map { it.id to it.name },
                            inventoryLockedByRlva = rlvaInventoryLocked,
                            aoSets = aoProfile.sets.map { it.id to it.name },
                            onDirtyChange = { editorHasUnsavedChanges = it },
                            onCancel = {
                                editorHasUnsavedChanges = false
                                isCreatingNew = false
                                editingPersona = null
                            },
                            onSave = { saved ->
                                host.saveRoleplayPersona(saved, personaScope)
                                editorHasUnsavedChanges = false
                                isCreatingNew = false
                                editingPersona = null
                                performHaptic(HapticEffect.CONFIRM)
                            },
                            modifier = Modifier
                                .personaStudioFormWidth(
                                    maxWidth = adaptiveSpec.maxWidth,
                                    twoColumn = adaptiveSpec.twoColumn,
                                    lookMeasure = look.measure,
                                )
                                .testTag("persona_editor_form"),
                        )
                    }
                } else if (personas.isEmpty()) {
                    Box(
                        modifier = listModifier.padding(
                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureSocialR.string.roleplay_persona_empty_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(FeatureSocialR.string.roleplay_persona_empty_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    val columnCount = personaStudioColumnCount(adaptiveSpec.twoColumn)
                    ResponsiveLazyColumn(
                        modifier = listModifier
                            .then(if (LocalCompactChromeUnifiedScroll.current) Modifier.adaptiveViewportMaxHeight(fallbackMaxHeight = 600.dp) else Modifier)
                            .testTag("persona_studio_list"),
                        maxWidth = if (adaptiveSpec.twoColumn) {
                            Dp.Unspecified
                        } else {
                            DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH
                        },
                        respectLookMeasure = !adaptiveSpec.twoColumn,
                        contentPadding = PaddingValues(),
                        verticalArrangement = Arrangement.spacedBy(
                            if (columnCount == 1) look.cardStackSpacing else look.densityTokens.listSpacing,
                        ),
                    ) {
                        if (columnCount == 1) {
                            items(items = personas, key = { it.id }) { persona ->
                                PersonaStudioCard(
                                    persona = persona,
                                    isActive = persona.id == activePersonaId,
                                    borderWidth = layout.borderWidth,
                                    onActivate = activatePersona,
                                    onEdit = editPersona,
                                    onDelete = deletePersona,
                                )
                            }
                        } else {
                            items(
                                items = personas.chunked(columnCount),
                                key = { it.first().id },
                            ) { rowPersonas ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("persona_studio_row_${rowPersonas.first().id}"),
                                    horizontalArrangement = Arrangement.spacedBy(
                                        look.densityTokens.listSpacing,
                                    ),
                                ) {
                                    rowPersonas.forEach { persona ->
                                        PersonaStudioCard(
                                            persona = persona,
                                            isActive = persona.id == activePersonaId,
                                            borderWidth = layout.borderWidth,
                                            onActivate = activatePersona,
                                            onEdit = editPersona,
                                            onDelete = deletePersona,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (rowPersonas.size < columnCount) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    pendingDeletePersona?.let { target ->
        val isActiveTarget = target.id == activePersonaId
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSocialR.string.roleplay_persona_confirm_delete_title),
            message = if (isActiveTarget) {
                stringResource(FeatureSocialR.string.roleplay_persona_confirm_delete_active_message, target.displayName)
            } else {
                stringResource(FeatureSocialR.string.roleplay_persona_confirm_delete_message, target.displayName)
            },
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_delete_action")),
            onConfirm = {
                performHaptic(HapticEffect.TOGGLE_OFF)
                host.deleteRoleplayPersona(target.id, personaScope)
                pendingDeletePersona = null
            },
            onDismiss = { pendingDeletePersona = null },
            confirmTestTag = "persona_delete_confirm",
            dismissTestTag = "persona_delete_dismiss",
        )
    }
    UnsavedDraftDiscardDialog(state = dismissGuard)
}

@Composable
private fun PersonaCard(
    persona: RoleplayPersona,
    isActive: Boolean,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    borderWidth: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val rangeLabel = stringResource(persona.defaultChatRange.toLocalChatRange().shortLabelRes)

    ThemedCard(
        border = if (isActive) {
            look.borderStroke(cs.primary, width = look.emphasisBorderWidth(borderWidth.coerceAtLeast(1.5.dp)))
        } else {
            null
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("persona_card_${persona.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                Text(
                    text = persona.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isActive) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = contentCs.primaryContainer,
                        contentColor = contentCs.onPrimaryContainer,
                        modifier = Modifier.testTag("persona_active_badge_${persona.id}"),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.roleplay_persona_active_badge),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.cardPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        )
                    }
                } else {
                    ThemedButton(
                        onClick = onActivate,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier.testTag("persona_switch_${persona.id}"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.roleplay_persona_switch_action))
                    }
                }
            }

            val metadataItems = buildList {
                persona.outfitFolderId?.let {
                    val outfitName = persona.outfitFolderName ?: it.toString().take(8)
                    add(stringResource(FeatureSocialR.string.roleplay_persona_chip_outfit, outfitName) to false)
                }
                persona.aoSetId?.let {
                    val aoName = persona.aoSetName ?: it
                    add(stringResource(FeatureSocialR.string.roleplay_persona_chip_ao, aoName) to false)
                }
                val titlerSummary = if (persona.titlerChannel != null && !persona.titlerCommand.isNullOrBlank()) {
                    stringResource(FeatureSocialR.string.roleplay_persona_chip_titler_range, persona.titlerChannel!!, rangeLabel)
                } else {
                    rangeLabel
                }
                add(titlerSummary to isActive)
                add(persona.oocBracketStyle.displayLabel to false)
            }
            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                metadataItems.forEachIndexed { index, (label, highlighted) ->
                    if (!look.chipsEnabled && index > 0) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.outlineVariant,
                            modifier = Modifier.clearAndSetSemantics {
                                testTag = "persona_metadata_separator_${persona.id}_${index - 1}"
                            },
                        )
                    }
                    PersonaMetadataChip(text = label, highlighted = highlighted)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedIconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("persona_edit_${persona.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(FeatureSocialR.string.roleplay_persona_edit_cd, persona.displayName),
                        modifier = Modifier.size(18.dp),
                    )
                }
                ThemedIconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("persona_delete_${persona.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(FeatureSocialR.string.roleplay_persona_delete_cd, persona.displayName),
                        tint = contentCs.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun PersonaMetadataChip(
    text: String,
    highlighted: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    if (!look.chipsEnabled) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
            color = if (highlighted) {
                ColorContrast.ensureMinContrast(cs.primary, cs.surface, look.textFloor)
            } else {
                cs.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    val highlightedColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = if (highlighted) highlightedColors.container else cs.surfaceContainerLowest,
        contentColor = if (highlighted) highlightedColors.content else cs.onSurfaceVariant,
        borderColor = if (highlighted) cs.primary else null,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
        )
    }
}

@Composable
private fun PersonaEditorForm(
    host: ViewerHost,
    initial: RoleplayPersona?,
    outfitFolders: List<Pair<UUID, String>>,
    aoSets: List<Pair<String, String>>,
    onDirtyChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSave: (RoleplayPersona) -> Unit,
    modifier: Modifier = Modifier,
    inventoryLockedByRlva: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current

    val initialPersonaId = initial?.id
    val initialDisplayName = initial?.displayName.orEmpty()
    val initialOutfitId = initial?.outfitFolderId
    val initialOutfitName = initial?.outfitFolderName
    val initialAoId = initial?.aoSetId
    val initialAoName = initial?.aoSetName
    val initialTitlerChannel = initial?.titlerChannel?.toString().orEmpty()
    val initialTitlerCommand = initial?.titlerCommand.orEmpty()
    val initialChatRange = initial?.defaultChatRange ?: PersonaChatRange.SAY
    val initialOocStyle = initial?.oocBracketStyle ?: OocBracketStyle.DOUBLE_PAREN
    var displayName by remember(initialPersonaId) { mutableStateOf(initialDisplayName) }
    var selectedOutfitId by remember(initialPersonaId) { mutableStateOf(initialOutfitId) }
    var selectedOutfitName by remember(initialPersonaId) { mutableStateOf(initialOutfitName) }
    var selectedAoId by remember(initialPersonaId) { mutableStateOf(initialAoId) }
    var selectedAoName by remember(initialPersonaId) { mutableStateOf(initialAoName) }
    var titlerChannelText by remember(initialPersonaId) { mutableStateOf(initialTitlerChannel) }
    var titlerCommand by remember(initialPersonaId) { mutableStateOf(initialTitlerCommand) }
    var chatRange by remember(initialPersonaId) { mutableStateOf(initialChatRange) }
    var oocStyle by remember(initialPersonaId) { mutableStateOf(initialOocStyle) }
    var nameError by remember(initialPersonaId) { mutableStateOf<String?>(null) }
    var titlerChannelError by remember(initialPersonaId) { mutableStateOf<String?>(null) }
    var validationError by remember(initialPersonaId) { mutableStateOf<String?>(null) }
    var showOutfitPicker by remember { mutableStateOf(false) }
    var showAoPicker by remember { mutableStateOf(false) }
    val isUltraCompact = rememberIsUltraCompactWidth()
    val hasUnsavedChanges =
        displayName != initialDisplayName ||
            selectedOutfitId != initialOutfitId ||
            selectedOutfitName != initialOutfitName ||
            selectedAoId != initialAoId ||
            selectedAoName != initialAoName ||
            titlerChannelText != initialTitlerChannel ||
            titlerCommand != initialTitlerCommand ||
            chatRange != initialChatRange ||
            oocStyle != initialOocStyle
    val cancelGuard = rememberUnsavedDraftDismissGuard(
        hasUnsavedChanges = hasUnsavedChanges,
        onConfirmDiscard = onCancel,
        key = initialPersonaId,
    )
    LaunchedEffect(hasUnsavedChanges) {
        onDirtyChange(hasUnsavedChanges)
    }
    DisposableEffect(Unit) {
        onDispose { onDirtyChange(false) }
    }

    val selectedOutfitLabel = remember(selectedOutfitId, selectedOutfitName, outfitFolders) {
        selectedOutfitId?.let { id ->
            outfitFolders.firstOrNull { it.first == id }?.second
                ?: selectedOutfitName
                ?: id.toString().take(8)
        }
    }
    val selectedAoLabel = remember(selectedAoId, selectedAoName, aoSets) {
        selectedAoId?.let { id ->
            aoSets.firstOrNull { it.first == id }?.second
                ?: selectedAoName
                ?: id
        }
    }

    val nameRequiredMsg = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_error_name_required"))
    val channelNonZeroMsg = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_error_titler_channel"))

    Column(
        modifier = modifier
            .fillMaxWidth()
            .compactChromeAdaptiveVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        ThemedTextField(
            value = displayName,
            onValueChange = {
                displayName = it
                nameError = null
                validationError = null
            },
            label = { Text(stringResource(FeatureSocialR.string.roleplay_persona_name_label)) },
            placeholder = { Text(stringResource(FeatureSocialR.string.roleplay_persona_name_hint)) },
            singleLine = true,
            isError = nameError != null,
            errorMessage = nameError,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("persona_editor_name"),
        )

        RlvaInventoryGate(
            host = host,
            title = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_outfit_section")),
            lockedTestTag = "persona_editor_outfit_rlva_locked",
            inlineBanner = true,
        ) {
            if (outfitFolders.isNotEmpty() || selectedOutfitId != null) {
                val outfitSectionLabel = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_outfit_section"))
                PersonaPickerSelectorRow(
                    sectionLabel = outfitSectionLabel,
                    selectedLabel = selectedOutfitLabel,
                    onOpenPicker = { showOutfitPicker = true },
                    onClearSelection = {
                        selectedOutfitId = null
                        selectedOutfitName = null
                    },
                    selectorTestTag = "persona_editor_outfit_selector",
                    clearTestTag = "persona_editor_outfit_clear",
                )
            }
        }

        if (aoSets.isNotEmpty() || selectedAoId != null) {
            val aoSectionLabel = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_ao_section"))
            PersonaPickerSelectorRow(
                sectionLabel = aoSectionLabel,
                selectedLabel = selectedAoLabel,
                onOpenPicker = { showAoPicker = true },
                onClearSelection = {
                    selectedAoId = null
                    selectedAoName = null
                },
                selectorTestTag = "persona_editor_ao_selector",
                clearTestTag = "persona_editor_ao_clear",
            )
        }

        val titlerChannelField = rememberMovableSlot(transitionKey = isUltraCompact) { fieldModifier ->
            ThemedTextField(
                value = titlerChannelText,
                onValueChange = {
                    titlerChannelText = it
                    titlerChannelError = null
                    validationError = null
                },
                label = { Text(stringResource(FeatureSocialR.string.roleplay_persona_titler_channel_label)) },
                placeholder = { Text("9") },
                singleLine = true,
                isError = titlerChannelError != null,
                errorMessage = titlerChannelError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = fieldModifier
                    .worldTextInputFocus(host.worldInput)
                    .testTag("persona_editor_titler_channel"),
            )
        }
        val titlerCommandField = rememberMovableSlot(transitionKey = isUltraCompact) { fieldModifier ->
            ThemedTextField(
                value = titlerCommand,
                onValueChange = {
                    titlerCommand = it
                    titlerChannelError = null
                    validationError = null
                },
                label = { Text(stringResource(FeatureSocialR.string.roleplay_persona_titler_command_label)) },
                placeholder = { Text(stringResource(FeatureSocialR.string.roleplay_persona_titler_command_hint)) },
                singleLine = true,
                modifier = fieldModifier
                    .worldTextInputFocus(host.worldInput)
                    .testTag("persona_editor_titler_command"),
            )
        }
        if (isUltraCompact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                titlerChannelField(Modifier.fillMaxWidth())
                titlerCommandField(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                titlerChannelField(Modifier.weight(0.35f))
                titlerCommandField(Modifier.weight(0.65f))
            }
        }

        Text(
            text = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_range_section")),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointHeading(),
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            modifier = Modifier
                .selectableGroup()
                .testTag("persona_editor_range_group"),
        ) {
            for (option in PersonaChatRange.entries) {
                ThemedChip(
                    label = stringResource(option.toLocalChatRange().shortLabelRes),
                    selected = chatRange == option,
                    role = Role.RadioButton,
                    onClick = { chatRange = option },
                )
            }
        }

        Text(
            text = stringResource(ViewerResourceBridge.stringResByName("roleplay_persona_ooc_style_section")),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointHeading(),
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            modifier = Modifier
                .selectableGroup()
                .testTag("persona_editor_ooc_style_group"),
        ) {
            for (style in OocBracketStyle.entries) {
                ThemedChip(
                    label = style.displayLabel,
                    selected = oocStyle == style,
                    role = Role.RadioButton,
                    onClick = { oocStyle = style },
                )
            }
        }

        validationError?.let { err ->
            if (err == nameError || err == titlerChannelError) {
                // Field-level errorMessage is already rendered inline; expose an assertive
                // live-region announcement synchronized to save attempts without duplicating text.
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .linkpointAssertiveAlert(announcement = err)
                        .testTag("persona_editor_validation_error"),
                )
            } else {
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("persona_editor_validation_error"),
                )
            }
        }

        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing, Alignment.End),
        ) {
            ThemedButton(
                onClick = cancelGuard::requestDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.testTag("persona_editor_cancel"),
            ) {
                Text(stringResource(FeatureSocialR.string.roleplay_persona_cancel_action))
            }
            ThemedButton(
                onClick = {
                    val cleanName = displayName.trim()
                    if (cleanName.isEmpty()) {
                        nameError = nameRequiredMsg
                        titlerChannelError = null
                        validationError = nameRequiredMsg
                        return@ThemedButton
                    }
                    val trimmedChan = titlerChannelText.trim()
                    val trimmedCmd = titlerCommand.trim()
                    val parsedChannel = if (trimmedChan.isNotEmpty() || trimmedCmd.isNotEmpty()) {
                        val parsed = trimmedChan.toIntOrNull()
                        if (parsed == null || parsed == 0) {
                            nameError = null
                            titlerChannelError = channelNonZeroMsg
                            validationError = channelNonZeroMsg
                            return@ThemedButton
                        }
                        parsed
                    } else {
                        null
                    }
                    nameError = null
                    titlerChannelError = null
                    validationError = null
                    onSave(
                        RoleplayPersona(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            displayName = cleanName,
                            outfitFolderId = selectedOutfitId,
                            outfitFolderName = selectedOutfitName,
                            aoSetId = selectedAoId,
                            aoSetName = selectedAoName,
                            titlerChannel = if (trimmedCmd.isNotEmpty()) parsedChannel else null,
                            titlerCommand = trimmedCmd.takeIf { it.isNotEmpty() },
                            defaultChatRange = chatRange,
                            oocBracketStyle = oocStyle,
                        ),
                    )
                },
                modifier = Modifier.testTag("persona_editor_save"),
            ) {
                Text(stringResource(FeatureSocialR.string.roleplay_persona_save_action))
            }
        }
    }

    UnsavedDraftDiscardDialog(state = cancelGuard)

    if (showOutfitPicker) {
        if (inventoryLockedByRlva) {
            RlvaInventoryLockedModalDialog(
                host = host,
                title = stringResource(FeatureSocialR.string.roleplay_persona_outfit_picker_title),
                testTag = "persona_outfit_picker_rlva_locked",
                onDismiss = { showOutfitPicker = false },
            )
        } else {
            PersonaOptionPickerDialog(
                title = stringResource(FeatureSocialR.string.roleplay_persona_outfit_picker_title),
                options = outfitFolders,
                selectedId = selectedOutfitId,
                worldInput = host.worldInput,
                onSelect = { id, name ->
                    selectedOutfitId = id
                    selectedOutfitName = name
                    showOutfitPicker = false
                },
                onDismiss = { showOutfitPicker = false },
                dialogTestTag = "persona_outfit_picker_dialog",
                searchTestTag = "persona_outfit_picker_search",
                listTestTag = "persona_outfit_picker_list",
                noneOptionTestTag = "persona_outfit_picker_none",
                optionTestTagPrefix = "persona_outfit_picker_option_",
                emptySearchTestTag = "persona_outfit_picker_empty",
            )
        }
    }

    if (showAoPicker) {
        PersonaOptionPickerDialog(
            title = stringResource(FeatureSocialR.string.roleplay_persona_ao_picker_title),
            options = aoSets,
            selectedId = selectedAoId,
            worldInput = host.worldInput,
            onSelect = { id, name ->
                selectedAoId = id
                selectedAoName = name
                showAoPicker = false
            },
            onDismiss = { showAoPicker = false },
            dialogTestTag = "persona_ao_picker_dialog",
            searchTestTag = "persona_ao_picker_search",
            listTestTag = "persona_ao_picker_list",
            noneOptionTestTag = "persona_ao_picker_none",
            optionTestTagPrefix = "persona_ao_picker_option_",
            emptySearchTestTag = "persona_ao_picker_empty",
        )
    }
}

@Composable
private fun PersonaPickerSelectorRow(
    sectionLabel: String,
    selectedLabel: String?,
    onOpenPicker: () -> Unit,
    onClearSelection: () -> Unit,
    selectorTestTag: String,
    clearTestTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        Text(
            text = sectionLabel,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointHeading(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            ThemedClickableSurface(
                onClick = onOpenPicker,
                shape = look.tileShape,
                color = cs.surfaceContainerLow,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(selectorTestTag),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = density.listSpacing,
                            vertical = density.rowVerticalPadding,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = selectedLabel ?: stringResource(FeatureSocialR.string.roleplay_persona_none_option),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selectedLabel != null) contentCs.onSurface else contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (selectedLabel != null) {
                ThemedIconButton(
                    onClick = onClearSelection,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(clearTestTag),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureSocialR.string.roleplay_persona_clear_selection_cd, sectionLabel),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun <T : Any> PersonaOptionPickerDialog(
    title: String,
    options: List<Pair<T, String>>,
    selectedId: T?,
    worldInput: WorldInputController,
    onSelect: (T?, String?) -> Unit,
    onDismiss: () -> Unit,
    dialogTestTag: String,
    searchTestTag: String,
    listTestTag: String,
    noneOptionTestTag: String,
    optionTestTagPrefix: String,
    emptySearchTestTag: String,
) {
    val look = LocalLinkpointLook.current
    var searchQuery by remember { mutableStateOf("") }
    val normalizedQuery = searchQuery.trim()
    val filteredOptions = remember(options, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            options
        } else {
            options.filter { (_, name) -> name.contains(normalizedQuery, ignoreCase = true) }
        }
    }

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 96.dp,
        modifier = Modifier.testTag(dialogTestTag),
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(FeatureSocialR.string.roleplay_persona_cancel_action))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                accessibilityLabel = stringResource(FeatureSocialR.string.roleplay_persona_picker_search_hint),
                placeholder = { Text(stringResource(FeatureSocialR.string.roleplay_persona_picker_search_hint)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureSocialR.string.roleplay_persona_clear_selection_cd, title),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(worldInput)
                    .testTag(searchTestTag),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveDialogListHeight(
                        columnScope = this,
                        unifiedScrollMaxHeight = 360.dp,
                    )
                    .selectableGroup()
                    .testTag(listTestTag),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                if (normalizedQuery.isEmpty()) {
                    item(key = "none_option") {
                        PersonaPickerOptionRow(
                            label = stringResource(FeatureSocialR.string.roleplay_persona_none_option),
                            isSelected = selectedId == null,
                            onClick = { onSelect(null, null) },
                            testTag = noneOptionTestTag,
                        )
                    }
                }
                if (filteredOptions.isEmpty() && normalizedQuery.isNotEmpty()) {
                    item(key = "empty_search") {
                        Text(
                            text = stringResource(FeatureSocialR.string.roleplay_persona_picker_empty_search),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = look.densityTokens.listSpacing)
                                .testTag(emptySearchTestTag),
                        )
                    }
                } else {
                    items(items = filteredOptions, key = { it.first.toString() }) { (id, name) ->
                        PersonaPickerOptionRow(
                            label = name,
                            isSelected = selectedId == id,
                            onClick = { onSelect(id, name) },
                            testTag = "$optionTestTagPrefix$id",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonaPickerOptionRow(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedClickableSurface(
        onClick = onClick,
        selected = isSelected,
        shape = look.tileShape,
        color = if (isSelected) cs.primaryContainer else cs.surfaceContainerLow,
        borderColor = if (isSelected) cs.primary else null,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .semantics { selected = isSelected }
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = density.listSpacing,
                    vertical = density.rowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) contentCs.onPrimaryContainer else contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isSelected) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    tint = contentCs.onPrimaryContainer,
                    modifier = Modifier
                        .size(18.dp)
                        .testTag("${testTag}_selected"),
                )
            }
        }
    }
}
