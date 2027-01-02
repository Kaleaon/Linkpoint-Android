package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.ResidentVaultError
import app.linkpoint.viewer.data.ResidentVaultPreview
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@StringRes
internal fun ResidentStoreGroup.titleResId(): Int = when (this) {
    ResidentStoreGroup.CHAT_SOCIAL -> FeatureSettingsR.string.settings_backup_store_chat_social_title
    ResidentStoreGroup.ECONOMY_MERCHANT -> FeatureSettingsR.string.settings_backup_store_economy_title
    ResidentStoreGroup.WARDROBE_INVENTORY -> FeatureSettingsR.string.settings_backup_store_wardrobe_title
    ResidentStoreGroup.WORLD_SCRIPTING -> FeatureSettingsR.string.settings_backup_store_world_title
}

@StringRes
internal fun ResidentStoreGroup.summaryResId(): Int = when (this) {
    ResidentStoreGroup.CHAT_SOCIAL -> FeatureSettingsR.string.settings_backup_store_chat_social_summary
    ResidentStoreGroup.ECONOMY_MERCHANT -> FeatureSettingsR.string.settings_backup_store_economy_summary
    ResidentStoreGroup.WARDROBE_INVENTORY -> FeatureSettingsR.string.settings_backup_store_wardrobe_summary
    ResidentStoreGroup.WORLD_SCRIPTING -> FeatureSettingsR.string.settings_backup_store_world_summary
}

internal fun formatVaultByteSize(
    bytes: Long,
    bytesTemplate: String = "%1\$s B",
    kilobytesTemplate: String = "%1\$s KB",
    megabytesTemplate: String = "%1\$s MB",
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = LocaleFormatters.formatByteSize(
    bytes = bytes,
    bytesTemplate = bytesTemplate,
    kilobytesTemplate = kilobytesTemplate,
    megabytesTemplate = megabytesTemplate,
    megabytesDecimals = 1,
    locale = locale,
)

internal fun formatVaultError(
    ctx: Context,
    error: ResidentVaultError,
): String = when (error) {
    ResidentVaultError.WRONG_PASSPHRASE_OR_TAMPERED ->
        ctx.getString(FeatureSettingsR.string.settings_backup_vault_error_wrong_passphrase)

    ResidentVaultError.UNSAFE_ARCHIVE_ENTRY ->
        ctx.getString(FeatureSettingsR.string.settings_backup_vault_error_unsafe_entry)

    ResidentVaultError.ARCHIVE_TOO_LARGE ->
        ctx.getString(FeatureSettingsR.string.settings_backup_vault_error_too_large)

    ResidentVaultError.MALFORMED_VAULT,
    ResidentVaultError.UNSUPPORTED_VERSION,
    ResidentVaultError.INVALID_SETTINGS_PAYLOAD,
    ResidentVaultError.IO_ERROR,
    -> ctx.getString(FeatureSettingsR.string.settings_backup_vault_error_malformed)
}

/**
 * Modal bottom sheet matching the approved Export Encrypted Vault layout:
 * - Resident Data Stores checkboxes with per-group sizes and Select All / Select None
 * - Collapsible Viewer Settings summary row expanding to all 6 [SettingsCategory] checkboxes
 * - Vault Encryption passphrase + confirm passphrase inputs with visibility toggle
 * - Cancel and Save Vault (`.lpvault`) / Save Backup JSON actions
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportResidentVaultSheet(
    snapshotCounts: Map<SettingsCategory, Int>,
    storeGroupBytes: Map<ResidentStoreGroup, Long>,
    selectedCategories: Set<SettingsCategory>,
    onSelectedCategoriesChange: (Set<SettingsCategory>) -> Unit,
    selectedStoreGroups: Set<ResidentStoreGroup>,
    onSelectedStoreGroupsChange: (Set<ResidentStoreGroup>) -> Unit,
    buttonShape: Shape,
    onDismiss: () -> Unit,
    onExportVault: (categories: Set<SettingsCategory>, storeGroups: Set<ResidentStoreGroup>, passphrase: CharArray) -> Unit,
    onExportPlaintextJson: (categories: Set<SettingsCategory>) -> Unit,
) {
    var settingsExpanded by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var passphraseVisible by remember { mutableStateOf(false) }

    val totalSelectedSettingsEntries = selectedCategories.sumOf { snapshotCounts[it] ?: 0 }
    val requiresVaultEncryption = selectedStoreGroups.isNotEmpty() || passphrase.isNotEmpty()
    val passphraseTooShort = requiresVaultEncryption && passphrase.length < ResidentVaultCodec.MIN_PASSPHRASE_LENGTH
    val passphraseMismatch = requiresVaultEncryption && confirmPassphrase.isNotEmpty() && passphrase != confirmPassphrase
    val hasSelection = selectedCategories.isNotEmpty() || selectedStoreGroups.isNotEmpty()
    val canConfirm = hasSelection && (
        !requiresVaultEncryption ||
            (passphrase.length >= ResidentVaultCodec.MIN_PASSPHRASE_LENGTH && passphrase == confirmPassphrase)
        )

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = {
            passphrase = ""
            confirmPassphrase = ""
            onDismiss()
        },
        title = stringResource(FeatureSettingsR.string.settings_backup_vault_export_title),
        sheetState = sheetState,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("settings_backup_export_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val cs = MaterialTheme.colorScheme
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        val confirmPassphraseFocusRequester = remember { FocusRequester() }
        val submitExport = {
            val cats = selectedCategories
            val groups = selectedStoreGroups
            if (requiresVaultEncryption) {
                val chars = passphrase.toCharArray()
                passphrase = ""
                confirmPassphrase = ""
                onExportVault(cats, groups, chars)
            } else {
                passphrase = ""
                confirmPassphrase = ""
                onExportPlaintextJson(cats)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_backup_vault_export_desc),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            // Section 1: Resident Data Stores
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_vault_stores_header),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                ThemedFlowActionRow(horizontalSpacing = LocalLinkpointDensity.current.compactSpacing) {
                    ThemedButton(
                        onClick = { onSelectedStoreGroupsChange(ResidentStoreGroup.entries.toSet()) },
                        shape = buttonShape,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("settings_backup_export_stores_select_all"),
                    ) {
                        Text(stringResource(FeatureSettingsR.string.settings_backup_select_all))
                    }
                    ThemedButton(
                        onClick = { onSelectedStoreGroupsChange(emptySet()) },
                        shape = buttonShape,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("settings_backup_export_stores_select_none"),
                    ) {
                        Text(stringResource(FeatureSettingsR.string.settings_backup_select_none))
                    }
                }
            }

            val bytesTemplate = stringResource(FeatureSettingsR.string.settings_backup_size_unit_bytes)
            val kilobytesTemplate = stringResource(FeatureSettingsR.string.settings_backup_size_unit_kb)
            val megabytesTemplate = stringResource(FeatureSettingsR.string.settings_backup_size_unit_mb)
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing)) {
                    ResidentStoreGroup.entries.forEachIndexed { index, group ->
                        if (index > 0) {
                            ThemedHorizontalDivider()
                        }
                        val sizeText = formatVaultByteSize(
                            bytes = storeGroupBytes[group] ?: 0L,
                            bytesTemplate = bytesTemplate,
                            kilobytesTemplate = kilobytesTemplate,
                            megabytesTemplate = megabytesTemplate,
                        )
                        val summaryText = "${stringResource(group.summaryResId())} · $sizeText"
                        ThemedCheckboxRow(
                            title = stringResource(group.titleResId()),
                            summary = summaryText,
                            checked = group in selectedStoreGroups,
                            onCheckedChange = { checked ->
                                onSelectedStoreGroupsChange(
                                    if (checked) selectedStoreGroups + group else selectedStoreGroups - group,
                                )
                            },
                            modifier = Modifier.testTag("settings_backup_export_store_${group.wireKey}"),
                        )
                    }
                }
            }

            // Section 2: Collapsible Viewer Settings summary row
            ThemedAccordionSection(
                title = pluralStringResource(
                    FeatureSettingsR.plurals.settings_backup_vault_settings_summary,
                    SettingsCategory.entries.size,
                    selectedCategories.size,
                    SettingsCategory.entries.size,
                    totalSelectedSettingsEntries,
                ),
                expanded = settingsExpanded,
                onToggle = { settingsExpanded = !settingsExpanded },
                modifier = Modifier.testTag("settings_backup_export_settings_toggle"),
            ) {
                ThemedAccordionBodyContainer { contentPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(contentPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                    ) {
                        AdaptiveActionButtonGroup(
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        ) { buttonModifier ->
                            ThemedButton(
                                onClick = { onSelectedCategoriesChange(SettingsCategory.entries.toSet()) },
                                shape = buttonShape,
                                modifier = buttonModifier.defaultMinSize(minHeight = 44.dp),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(FeatureSettingsR.string.settings_backup_select_all))
                            }
                            ThemedButton(
                                onClick = { onSelectedCategoriesChange(emptySet()) },
                                shape = buttonShape,
                                modifier = buttonModifier.defaultMinSize(minHeight = 44.dp),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(FeatureSettingsR.string.settings_backup_select_none))
                            }
                        }
                        for (category in SettingsCategory.entries) {
                            val count = snapshotCounts[category] ?: 0
                            val summaryText = "${stringResource(category.summaryRes)} · ${
                                viewerPluralStringResource("settings_backup_entry_count", "%1\$d saved entry", "%1\$d saved entries", count, count)
                            }"
                            ThemedCheckboxRow(
                                title = stringResource(category.titleRes),
                                summary = summaryText,
                                checked = category in selectedCategories,
                                onCheckedChange = { checked ->
                                    onSelectedCategoriesChange(
                                        if (checked) selectedCategories + category else selectedCategories - category,
                                    )
                                },
                                modifier = Modifier.testTag("settings_backup_export_cat_${category.wireKey}"),
                            )
                        }
                    }
                }
            }

            // Section 3: Vault Encryption
            val passphraseTooShortError = passphraseTooShort && passphrase.isNotEmpty()
            val passphraseHintText = stringResource(FeatureSettingsR.string.settings_backup_vault_passphrase_hint)
            val passphraseMismatchText = stringResource(FeatureSettingsR.string.settings_backup_vault_passphrase_mismatch)
            Text(
                text = stringResource(FeatureSettingsR.string.settings_backup_vault_encryption_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
            ThemedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text(stringResource(FeatureSettingsR.string.settings_backup_vault_passphrase_label)) },
                singleLine = true,
                isError = passphraseTooShortError,
                errorMessage = passphraseHintText.takeIf { passphraseTooShortError },
                visualTransformation = if (passphraseVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = {
                        val _ = confirmPassphraseFocusRequester.requestFocusSafely()
                    },
                ),
                trailingIcon = {
                    ThemedIconButton(
                        onClick = { passphraseVisible = !passphraseVisible },
                        modifier = Modifier.testTag("settings_backup_export_passphrase_visibility_button"),
                    ) {
                        Icon(
                            imageVector = if (passphraseVisible) LinkpointIcons.Action.VisibilityOff else LinkpointIcons.Action.VisibilityOn,
                            contentDescription = stringResource(
                                if (passphraseVisible) {
                                    FeatureSettingsR.string.shell_login_hide_password_cd
                                } else {
                                    FeatureSettingsR.string.shell_login_show_password_cd
                                },
                            ),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_backup_export_passphrase_input"),
            )
            ThemedTextField(
                value = confirmPassphrase,
                onValueChange = { confirmPassphrase = it },
                label = { Text(stringResource(FeatureSettingsR.string.settings_backup_vault_confirm_passphrase_label)) },
                singleLine = true,
                visualTransformation = if (passphraseVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (canConfirm) {
                            submitExport()
                        } else {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                        }
                    },
                ),
                isError = passphraseMismatch,
                errorMessage = passphraseMismatchText.takeIf { passphraseMismatch },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(confirmPassphraseFocusRequester)
                    .testTag("settings_backup_export_confirm_passphrase_input"),
            )
            if (!passphraseTooShortError && !passphraseMismatch) {
                Text(
                    text = passphraseHintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
            AdaptiveActionButtonGroup(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { buttonModifier ->
                ThemedButton(
                    onClick = {
                        passphrase = ""
                        confirmPassphrase = ""
                        onDismiss()
                    },
                    shape = buttonShape,
                    modifier = buttonModifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_backup_cancel))
                }
                ThemedButton(
                    onClick = submitExport,
                    enabled = canConfirm,
                    shape = buttonShape,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_backup_export_confirm_button"),
                ) {
                    Text(
                        stringResource(
                            if (requiresVaultEncryption) {
                                FeatureSettingsR.string.settings_backup_vault_save_button
                            } else {
                                FeatureSettingsR.string.settings_backup_export_confirm
                            },
                        ),
                    )
                }
            }
            Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        }
    }
}

/**
 * Passphrase prompt bottom sheet shown when opening an encrypted `.lpvault` archive.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockResidentVaultSheet(
    unlockError: String?,
    unlocking: Boolean,
    buttonShape: Shape,
    onDismiss: () -> Unit,
    onUnlock: (passphrase: CharArray) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var passphraseVisible by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = {
            passphrase = ""
            onDismiss()
        },
        title = stringResource(FeatureSettingsR.string.settings_backup_vault_unlock_title),
        sheetState = sheetState,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("settings_backup_vault_unlock_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val cs = MaterialTheme.colorScheme
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_backup_vault_unlock_desc),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text(stringResource(FeatureSettingsR.string.settings_backup_vault_passphrase_label)) },
                singleLine = true,
                enabled = !unlocking,
                isError = unlockError != null,
                visualTransformation = if (passphraseVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (!unlocking && passphrase.isNotEmpty()) {
                            onUnlock(passphrase.toCharArray())
                        } else {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                        }
                    },
                ),
                trailingIcon = {
                    ThemedIconButton(
                        onClick = { passphraseVisible = !passphraseVisible },
                        modifier = Modifier.testTag("settings_backup_restore_passphrase_visibility_button"),
                    ) {
                        Icon(
                            imageVector = if (passphraseVisible) LinkpointIcons.Action.VisibilityOff else LinkpointIcons.Action.VisibilityOn,
                            contentDescription = stringResource(
                                if (passphraseVisible) {
                                    FeatureSettingsR.string.shell_login_hide_password_cd
                                } else {
                                    FeatureSettingsR.string.shell_login_show_password_cd
                                },
                            ),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointFieldError(unlockError)
                    .testTag("settings_backup_restore_passphrase_input"),
            )
            if (unlockError != null) {
                ThemedInlineStatusText(
                    text = unlockError,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("settings_backup_restore_unlock_error"),
                )
            }
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = {
                        passphrase = ""
                        onDismiss()
                    },
                    shape = buttonShape,
                    modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_backup_cancel))
                }
                ThemedButton(
                    onClick = {
                        val chars = passphrase.toCharArray()
                        onUnlock(chars)
                    },
                    enabled = !unlocking && passphrase.isNotEmpty(),
                    shape = buttonShape,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_backup_restore_unlock_button"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_backup_vault_unlock_button))
                }
            }
            Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        }
    }
}

/**
 * Selective restore preview bottom sheet for an unlocked `.lpvault` archive.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreResidentVaultSheet(
    preview: ResidentVaultPreview,
    selectedCategories: Set<SettingsCategory>,
    onSelectedCategoriesChange: (Set<SettingsCategory>) -> Unit,
    selectedStoreGroups: Set<ResidentStoreGroup>,
    onSelectedStoreGroupsChange: (Set<ResidentStoreGroup>) -> Unit,
    restoring: Boolean,
    buttonShape: Shape,
    onDismiss: () -> Unit,
    onConfirmRestore: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureSettingsR.string.settings_backup_vault_restore_title),
        subtitle = stringResource(
            FeatureSettingsR.string.settings_backup_restore_sheet_meta,
            preview.appVersion.ifBlank { "—" },
            preview.exportedAtUtc.ifBlank { "—" },
            preview.settingsDocument?.schemaVersion ?: 1,
        ),
        sheetState = sheetState,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("settings_backup_restore_preview_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_backup_vault_restore_desc),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            if (preview.storeGroups.isNotEmpty()) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_vault_stores_header),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
                val bytesTemplate = stringResource(FeatureSettingsR.string.settings_backup_size_unit_bytes)
                val kilobytesTemplate = stringResource(FeatureSettingsR.string.settings_backup_size_unit_kb)
                val megabytesTemplate = stringResource(FeatureSettingsR.string.settings_backup_size_unit_mb)
                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing)) {
                        var first = true
                        for (group in ResidentStoreGroup.entries) {
                            val summary = preview.storeGroups[group] ?: continue
                            if (!first) {
                                ThemedHorizontalDivider()
                            }
                            first = false
                            val summaryText = "${stringResource(group.summaryResId())} · ${
                                pluralStringResource(
                                    FeatureSettingsR.plurals.settings_backup_vault_file_count_summary,
                                    summary.fileCount,
                                    summary.fileCount,
                                    formatVaultByteSize(
                                        bytes = summary.totalBytes,
                                        bytesTemplate = bytesTemplate,
                                        kilobytesTemplate = kilobytesTemplate,
                                        megabytesTemplate = megabytesTemplate,
                                    ),
                                )
                            }"
                            ThemedCheckboxRow(
                                title = stringResource(group.titleResId()),
                                summary = summaryText,
                                checked = group in selectedStoreGroups,
                                onCheckedChange = { checked ->
                                    onSelectedStoreGroupsChange(
                                        if (checked) selectedStoreGroups + group else selectedStoreGroups - group,
                                    )
                                },
                                modifier = Modifier.testTag("settings_backup_restore_store_${group.wireKey}"),
                            )
                        }
                    }
                }
            }

            val doc = preview.settingsDocument
            if (doc != null && doc.totalEntryCount > 0) {
                ThemedHorizontalDivider()
                for (category in SettingsCategory.entries) {
                    val count = doc.entryCountFor(category)
                    if (count <= 0) continue
                    val summaryText = "${stringResource(category.summaryRes)} · ${
                        viewerPluralStringResource("settings_backup_entry_count", "%1\$d saved entry", "%1\$d saved entries", count, count)
                    }"
                    ThemedCheckboxRow(
                        title = stringResource(category.titleRes),
                        summary = summaryText,
                        checked = category in selectedCategories,
                        onCheckedChange = { checked ->
                            onSelectedCategoriesChange(
                                if (checked) selectedCategories + category else selectedCategories - category,
                            )
                        },
                        modifier = Modifier.testTag("settings_backup_restore_cat_${category.wireKey}"),
                    )
                }
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = onDismiss,
                    enabled = !restoring,
                    shape = buttonShape,
                    modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_backup_cancel))
                }
                ThemedButton(
                    onClick = onConfirmRestore,
                    enabled = !restoring && (selectedCategories.isNotEmpty() || selectedStoreGroups.isNotEmpty()),
                    shape = buttonShape,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_backup_restore_confirm_button"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_backup_restore_confirm))
                }
            }
            Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        }
    }
}
