package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.BiometricUnlockAnnouncement
import app.linkpoint.viewer.security.BiometricUnlockBannerRole
import app.linkpoint.viewer.security.BiometricUnlockFeedback
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedCircularProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointAutofill
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun ColumnScope.LoginGridSelectorField(
    grid: Grid,
    presetGrids: List<Grid>,
    customGrids: List<Grid>,
    working: Boolean,
    gridHealthByKey: Map<String, GridHealthProbeResult> = emptyMap(),
    gridHealthRefreshing: Boolean = false,
    onSelectGrid: (String) -> Unit,
    onEditCustomGrid: (String) -> Unit,
    onDeleteCustomGrid: (String) -> Unit,
    onRequestAddCustomGrid: () -> Unit,
    onRefreshGridHealth: () -> Unit = {},
    showAddCustomGridAction: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .testTag("login_grid_selector"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = viewerStringResource("shell_login_grid", "Grid"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.width(densityTokens.listSpacing))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Text(
                    text = grid.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ThemedIconButton(
                    onClick = onRefreshGridHealth,
                    enabled = !working && !gridHealthRefreshing,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("login_grid_health_refresh"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(FeatureSettingsR.string.shell_login_refresh_grid_health_cd),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        val selectedGridKey = (presetGrids + customGrids)
            .firstOrNull { it.key.equals(grid.key, ignoreCase = true) }
            ?.key
            ?: grid.key
        val gridOptions = buildList {
            for (g in presetGrids) {
                val health = gridHealthByKey[g.key]
                val healthLabel = gridHealthStatusLabel(health?.status)
                val latencyMs = health?.latencyMs
                val latencyText = if (latencyMs != null) {
                    stringResource(FeatureSettingsR.string.shell_help_grid_health_latency_ms, latencyMs)
                } else {
                    null
                }
                add(
                    ThemedSegmentedOption(
                        value = g.key,
                        label = g.label,
                        stateDescription = if (latencyText != null) "$healthLabel, $latencyText" else healthLabel,
                        enabled = !working,
                        testTag = "login_preset_grid_${g.key}",
                        leadingContent = {
                            LoginGridHealthDot(
                                result = health,
                                modifier = Modifier.testTag("login_grid_health_dot_${g.key}"),
                            )
                        },
                        trailingLabel = latencyText,
                        trailingLabelTestTag = if (latencyText != null) "login_grid_health_latency_${g.key}" else null,
                    ),
                )
            }
            for (g in customGrids) {
                val health = gridHealthByKey[g.key]
                val healthLabel = gridHealthStatusLabel(health?.status)
                val latencyMs = health?.latencyMs
                val latencyText = if (latencyMs != null) {
                    stringResource(FeatureSettingsR.string.shell_help_grid_health_latency_ms, latencyMs)
                } else {
                    null
                }
                val editGridCd = stringResource(FeatureSettingsR.string.shell_login_edit_grid_cd, g.label)
                val deleteGridCd = stringResource(FeatureSettingsR.string.shell_login_delete_grid_cd, g.label)
                add(
                    ThemedSegmentedOption(
                        value = g.key,
                        label = g.label,
                        stateDescription = if (latencyText != null) "$healthLabel, $latencyText" else healthLabel,
                        enabled = !working,
                        testTag = "login_custom_grid_${g.key}",
                        leadingContent = {
                            LoginGridHealthDot(
                                result = health,
                                modifier = Modifier.testTag("login_grid_health_dot_${g.key}"),
                            )
                        },
                        trailingLabel = latencyText,
                        trailingLabelTestTag = if (latencyText != null) "login_grid_health_latency_${g.key}" else null,
                        siblingAction = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ThemedIconButton(
                                    onClick = { onEditCustomGrid(g.key) },
                                    enabled = !working,
                                    modifier = Modifier.size(48.dp).testTag("login_edit_grid_${g.key}"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.Edit,
                                        contentDescription = editGridCd,
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onDeleteCustomGrid(g.key) },
                                    enabled = !working,
                                    modifier = Modifier.size(48.dp).testTag("login_delete_grid_${g.key}"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.Trash,
                                        contentDescription = deleteGridCd,
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                    ),
                )
            }
        }
        ThemedSegmentedSelector(
            options = gridOptions,
            selectedValue = selectedGridKey,
            onSelect = onSelectGrid,
            scrollable = true,
            compact = true,
        )
        if (showAddCustomGridAction) {
            LoginAddCustomGridAction(
                enabled = !working,
                onClick = onRequestAddCustomGrid,
            )
        }
    }
}

@Composable
fun LoginUseSavedCredentialButton(
    working: Boolean,
    credentialManagerLoading: Boolean,
    onRequestCredentialManager: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedButton(
        onClick = { onRequestCredentialManager(false) },
        enabled = !working && !credentialManagerLoading,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("login_use_saved_credential_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.System.AuthKey,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
        Text(stringResource(FeatureSettingsR.string.shell_login_use_saved_login))
    }
}

@Composable
fun ColumnScope.LoginCredentialsFieldsSection(
    gridKey: String,
    name: String,
    onNameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    passwordVisible: Boolean,
    onTogglePasswordVisible: () -> Unit,
    passwordOptional: Boolean,
    working: Boolean,
    credentialManagerLoading: Boolean,
    hasSavedPasswordForAccount: Boolean,
    unlockedAccountKey: String?,
    biometricAccountUnlockEnabled: Boolean,
    biometricUnlockError: String?,
    biometricUnlockFeedback: BiometricUnlockFeedback?,
    biometricUnlockToken: Long,
    biometricUnlockAnnounce: Boolean,
    passwordFocusRequester: FocusRequester,
    needsMfa: LoginUi.NeedsMfa?,
    showMfaField: Boolean,
    mfa: String,
    onMfaChange: (String) -> Unit,
    canSubmit: Boolean,
    onSubmitLogin: () -> Unit,
    onRequestCredentialManager: (Boolean) -> Unit,
    onRequestBiometricUnlock: (String, String) -> Unit,
    nameFocusRequester: FocusRequester = remember { FocusRequester() },
    mfaFocusRequester: FocusRequester = remember { FocusRequester() },
    onFieldFocusChanged: ((LoginCredentialFocusField, Boolean) -> Unit)? = null,
    showUseSavedCredentialButton: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val postureKind = LocalWindowPosture.current.kind
    var localActiveFocusedField by remember { mutableStateOf<LoginCredentialFocusField?>(null) }
    var lastSettledPostureKind by remember { mutableStateOf(postureKind) }
    val isPostureTransitioning = remember { mutableStateOf(false) }
    if (onFieldFocusChanged == null && lastSettledPostureKind != postureKind) {
        isPostureTransitioning.value = true
    }
    LaunchedEffect(postureKind, onFieldFocusChanged) {
        if (onFieldFocusChanged == null && lastSettledPostureKind != postureKind) {
            when (localActiveFocusedField) {
                LoginCredentialFocusField.NAME -> {
                    val _ = nameFocusRequester.requestFocusSafely()
                }

                LoginCredentialFocusField.PASSWORD -> requestPasswordFocusSafely(passwordFocusRequester)

                LoginCredentialFocusField.MFA -> {
                    val _ = mfaFocusRequester.requestFocusSafely()
                }

                LoginCredentialFocusField.CUSTOM_START, null -> Unit
            }
            lastSettledPostureKind = postureKind
            isPostureTransitioning.value = false
        }
    }
    val notifyFieldFocusChanged: (LoginCredentialFocusField, Boolean) -> Unit = { field, isFocused ->
        if (onFieldFocusChanged != null) {
            onFieldFocusChanged(field, isFocused)
        } else if (isFocused) {
            localActiveFocusedField = field
        } else if (localActiveFocusedField == field && !isPostureTransitioning.value) {
            localActiveFocusedField = null
        }
    }
    ThemedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(stringResource(FeatureSettingsR.string.shell_login_avatar_name)) },
        singleLine = true,
        keyboardOptions = LoginCredentialInputDefaults.usernameKeyboardOptions,
        keyboardActions = KeyboardActions(
            onNext = {
                val _ = passwordFocusRequester.requestFocusSafely()
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(nameFocusRequester)
            .onFocusChanged { focusState ->
                notifyFieldFocusChanged(LoginCredentialFocusField.NAME, focusState.isFocused)
            }
            .linkpointAutofill(ContentType.Username)
            .testTag("login_name_input"),
        enabled = !working,
    )
    ThemedTextField(
        value = password,
        onValueChange = onPasswordChange,
        label = {
            Text(
                stringResource(
                    if (passwordOptional) FeatureSettingsR.string.shell_login_password_optional else ViewerResourceBridge.stringResByName("shell_login_password", "Password"),
                ),
            )
        },
        singleLine = true,
        enabled = !working,
        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = LoginCredentialInputDefaults.passwordKeyboardOptions(showMfaField),
        keyboardActions = KeyboardActions(
            onNext = {
                if (showMfaField) {
                    val _ = mfaFocusRequester.requestFocusSafely()
                } else {
                    focusManager.moveFocus(FocusDirection.Next)
                }
            },
            onDone = {
                if (canSubmit) onSubmitLogin()
            },
        ),
        trailingIcon = {
            ThemedIconButton(
                onClick = onTogglePasswordVisible,
                modifier = Modifier.testTag("login_password_visibility_button"),
            ) {
                Icon(
                    imageVector = if (passwordVisible) LinkpointIcons.Action.VisibilityOff else LinkpointIcons.Action.VisibilityOn,
                    contentDescription = stringResource(
                        if (passwordVisible) {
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
            .focusRequester(passwordFocusRequester)
            .onFocusChanged { focusState ->
                notifyFieldFocusChanged(LoginCredentialFocusField.PASSWORD, focusState.isFocused)
            }
            .linkpointAutofill(ContentType.Password)
            .testTag("login_password_input"),
    )
    if (showUseSavedCredentialButton) {
        LoginUseSavedCredentialButton(
            working = working,
            credentialManagerLoading = credentialManagerLoading,
            onRequestCredentialManager = onRequestCredentialManager,
        )
    }
    val savedPasswordLocked =
        hasSavedPasswordForAccount &&
            password.isEmpty() &&
            unlockedAccountKey != "$gridKey|$name" &&
            BiometricGatePolicy.evaluateSavedAccountGate(
                enabled = biometricAccountUnlockEnabled,
                hasSavedCredential = true,
                capability = BiometricGate.capability(context),
            ).blocksCredentialRelease
    if (savedPasswordLocked) {
        ThemedButton(
            onClick = { onRequestBiometricUnlock(gridKey, name) },
            enabled = !working,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("login_unlock_saved_password_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Fingerprint,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(FeatureSettingsR.string.shell_login_unlock_saved_password))
        }
    }
    biometricUnlockError?.let { errText ->
        val feedback = biometricUnlockFeedback
        // Keyed by the announce-once token: a new identical failure is a
        // new node and re-announces; a restored banner (announce=false)
        // renders without a live region so rotation stays silent.
        key(biometricUnlockToken) {
            Text(
                text = errText,
                color = if (feedback?.bannerRole == BiometricUnlockBannerRole.STATUS) {
                    cs.onSurfaceVariant
                } else {
                    cs.error
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .then(
                        when {
                            !biometricUnlockAnnounce -> Modifier

                            feedback?.announcement == BiometricUnlockAnnouncement.ASSERTIVE ->
                                Modifier.linkpointAssertiveAlert()

                            else -> Modifier.linkpointPoliteStatus()
                        },
                    )
                    .testTag("login_biometric_unlock_error"),
            )
        }
    }
    if (needsMfa != null) {
        Text(
            text = needsMfa.typedReason?.formatLocalized() ?: needsMfa.message,
            color = if (needsMfa.rejectedCode) cs.error else cs.tertiary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .linkpointPoliteStatus()
                .testTag("login_mfa_status"),
        )
    }
    if (showMfaField) {
        val mfaError = if (needsMfa?.rejectedCode == true && LoginClient.sanitizeMfaToken(mfa).isEmpty()) {
            stringResource(FeatureSettingsR.string.shell_login_mfa_wait_next_code)
        } else {
            null
        }
        ThemedTextField(
            value = mfa,
            onValueChange = onMfaChange,
            label = {
                Text(
                    stringResource(
                        if (needsMfa != null) {
                            FeatureSettingsR.string.shell_login_mfa_required_label
                        } else {
                            FeatureSettingsR.string.shell_login_mfa_optional_label
                        },
                    ),
                )
            },
            placeholder = { Text(stringResource(FeatureSettingsR.string.shell_login_6_digit_code_from_authenticator)) },
            supportingText = {
                Text(
                    mfaError ?: stringResource(FeatureSettingsR.string.shell_login_mfa_leave_blank_hint),
                )
            },
            singleLine = true,
            enabled = !working,
            isError = mfaError != null,
            keyboardOptions = LoginCredentialInputDefaults.mfaKeyboardOptions,
            keyboardActions = KeyboardActions(
                onDone = {
                    if (canSubmit) onSubmitLogin()
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(mfaFocusRequester)
                .onFocusChanged { focusState ->
                    notifyFieldFocusChanged(LoginCredentialFocusField.MFA, focusState.isFocused)
                }
                .linkpointAutofill(ContentType.SmsOtpCode)
                .linkpointFieldError(mfaError)
                .testTag("login_mfa_input"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColumnScope.LoginStartLocationSection(
    host: ViewerHost,
    start: String,
    customStartMode: Boolean,
    customStartInput: String,
    selectedDest: SlurlDestination?,
    selectedFavoriteName: String?,
    favoriteOptions: List<LoginStartOption>,
    recentOptions: List<LoginStartOption>,
    startMenu: Boolean,
    working: Boolean,
    onStartMenuChange: (Boolean) -> Unit,
    onSelectPresetStart: (String) -> Unit,
    onSelectFavorite: (LoginStartOption) -> Unit,
    onSelectRecent: (LoginStartOption) -> Unit,
    onSelectCustomMode: () -> Unit,
    onCustomStartInputChange: (String) -> Unit,
    onApplyScannedSlurl: (SlurlDestination?, String) -> Unit,
    onConfirmScannedLocalRegion: (PairingPayload.LocalRegion) -> Unit,
    customStartFocusRequester: FocusRequester = remember { FocusRequester() },
    canSubmit: Boolean = false,
    onSubmitLogin: () -> Unit = {},
    onCustomStartFocusChanged: (Boolean) -> Unit = {},
    externalQrScanNotice: String? = null,
    onQrScanNoticeChange: ((String?) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val startLabel = LoginStartSelectorLogic.resolveStartLabel(
        start = start,
        customStartMode = customStartMode,
        selectedDest = selectedDest,
        selectedFavoriteName = selectedFavoriteName,
        favorites = favoriteOptions,
        recents = recentOptions,
    )
    val startSelectionKind = LoginStartSelectorLogic.resolveSelectionKind(
        start = start,
        customStartMode = customStartMode,
        selectedFavoriteName = selectedFavoriteName,
        favorites = favoriteOptions,
        recents = recentOptions,
    )
    val normalizedCurrentStartUri = LoginStartSelectorLogic.normalizedUriOrNull(start)
    val startLeadingIcon = when (startSelectionKind) {
        StartSelectionKind.LAST -> LinkpointIcons.Nav.History
        StartSelectionKind.HOME -> LinkpointIcons.Nav.Home
        StartSelectionKind.FAVORITE -> LinkpointIcons.Action.Favorite
        StartSelectionKind.RECENT -> LinkpointIcons.Status.PresenceAway
        StartSelectionKind.CUSTOM -> LinkpointIcons.World.Compass
    }
    val startLeadingTint = when (startSelectionKind) {
        StartSelectionKind.FAVORITE, StartSelectionKind.CUSTOM -> cs.primary
        else -> cs.onSurfaceVariant
    }
    ThemedExposedDropdownMenuBox(expanded = startMenu, onExpandedChange = onStartMenuChange) {
        ThemedTextField(
            value = startLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(FeatureSettingsR.string.shell_login_start_at)) },
            leadingIcon = {
                Icon(
                    imageVector = startLeadingIcon,
                    contentDescription = null,
                    tint = startLeadingTint,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(startMenu) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
                .testTag("login_start_selector"),
        )
        ThemedExposedDropdownMenu(expanded = startMenu, onDismissRequest = { onStartMenuChange(false) }) {
            val contentCs = MaterialTheme.colorScheme
            val isLastSelected = startSelectionKind == StartSelectionKind.LAST
            ThemedDropdownMenuItem(
                selected = isLastSelected,
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Nav.History,
                        contentDescription = null,
                        tint = if (isLastSelected) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                },
                text = {
                    Text(
                        text = viewerStringResource("shell_login_last_location", "Last location"),
                        color = if (isLastSelected) contentCs.primary else contentCs.onSurface,
                    )
                },
                trailingIcon = if (isLastSelected) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    null
                },
                onClick = { onSelectPresetStart("last") },
                modifier = Modifier
                    .background(if (isLastSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f) else Color.Transparent)
                    .testTag("login_start_option_last"),
            )
            val isHomeSelected = startSelectionKind == StartSelectionKind.HOME
            ThemedDropdownMenuItem(
                selected = isHomeSelected,
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Home,
                        contentDescription = null,
                        tint = if (isHomeSelected) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                },
                text = {
                    Text(
                        text = viewerStringResource("shell_login_home", "Home"),
                        color = if (isHomeSelected) contentCs.primary else contentCs.onSurface,
                    )
                },
                trailingIcon = if (isHomeSelected) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    null
                },
                onClick = { onSelectPresetStart("home") },
                modifier = Modifier
                    .background(if (isHomeSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f) else Color.Transparent)
                    .testTag("login_start_option_home"),
            )
            if (favoriteOptions.isNotEmpty()) {
                ThemedHorizontalDivider()
                val favoritesHeader = stringResource(FeatureSettingsR.string.shell_login_start_favorites)
                Text(
                    text = if (layout.uppercaseHeaders) favoritesHeader.uppercase(Locale.getDefault()) else favoritesHeader,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                        .testTag("login_start_section_favorites"),
                )
                favoriteOptions.forEachIndexed { index, fav ->
                    val isSelected = !customStartMode &&
                        normalizedCurrentStartUri != null &&
                        fav.startUri.equals(normalizedCurrentStartUri, ignoreCase = true) &&
                        (selectedFavoriteName == null || selectedFavoriteName == fav.title)
                    ThemedDropdownMenuItem(
                        selected = isSelected,
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.Favorite,
                                contentDescription = null,
                                tint = if (isSelected) contentCs.primary else contentCs.tertiary,
                            )
                        },
                        text = {
                            Column {
                                Text(
                                    text = fav.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isSelected) contentCs.primary else contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = fav.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) contentCs.onSurface else contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = { onSelectFavorite(fav) },
                        modifier = Modifier
                            .background(if (isSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f) else Color.Transparent)
                            .testTag("login_start_favorite_$index"),
                    )
                }
            }
            if (recentOptions.isNotEmpty()) {
                ThemedHorizontalDivider()
                val recentHeader = stringResource(FeatureSettingsR.string.shell_login_start_recent_locations)
                Text(
                    text = if (layout.uppercaseHeaders) recentHeader.uppercase(Locale.getDefault()) else recentHeader,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                        .testTag("login_start_section_recent"),
                )
                recentOptions.forEachIndexed { index, recent ->
                    val isSelected = !customStartMode &&
                        selectedFavoriteName == null &&
                        normalizedCurrentStartUri != null &&
                        recent.startUri.equals(normalizedCurrentStartUri, ignoreCase = true)
                    ThemedDropdownMenuItem(
                        selected = isSelected,
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Status.PresenceAway,
                                contentDescription = null,
                                tint = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
                            )
                        },
                        text = {
                            Column {
                                Text(
                                    text = recent.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isSelected) contentCs.primary else contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = recent.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) contentCs.onSurface else contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                        onClick = { onSelectRecent(recent) },
                        modifier = Modifier
                            .background(if (isSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f) else Color.Transparent)
                            .testTag("login_start_recent_$index"),
                    )
                }
            }
            ThemedHorizontalDivider()
            ThemedDropdownMenuItem(
                selected = customStartMode,
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.World.Compass,
                        contentDescription = null,
                        tint = contentCs.primary,
                    )
                },
                text = {
                    Text(
                        text = viewerStringResource("shell_login_custom_region_or_slurl", "Custom region or SLurl…"),
                        color = contentCs.primary,
                    )
                },
                onClick = onSelectCustomMode,
                modifier = Modifier.testTag("login_start_option_custom"),
            )
        }
    }
    val qrContext = LocalContext.current
    var pendingScannedLocalRegion by remember { mutableStateOf<PairingPayload.LocalRegion?>(null) }
    var localQrScanNotice by remember { mutableStateOf<String?>(null) }
    val qrScanNotice = if (onQrScanNoticeChange != null) externalQrScanNotice else localQrScanNotice
    val updateQrScanNotice: (String?) -> Unit = { value ->
        if (onQrScanNoticeChange != null) {
            onQrScanNoticeChange(value)
        } else {
            localQrScanNotice = value
        }
    }

    val launchLoginQrScanner = FeatureSettingsHostBridge.host.rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            updateQrScanNotice(null)
            when (payload) {
                is PairingPayload.Slurl -> {
                    val dest = payload.destination ?: SlurlParser.parseUrl(payload.rawUrl)
                    onApplyScannedSlurl(dest, payload.rawUrl)
                    if (dest != null) {
                        updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_destination_set, dest.toDisplayLabel()))
                    }
                }

                is PairingPayload.LocalRegion -> {
                    pendingScannedLocalRegion = payload
                }

                is PairingPayload.McpClient -> {
                    updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_mcp_hint))
                }

                is PairingPayload.RoutineTrigger,
                is PairingPayload.RoutineRecipe,
                -> {
                    updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_routine_hint))
                }

                is PairingPayload.HopTour -> {
                    val result = host.hopItineraryController.importTourWithResult(payload.tour)
                    val noticeRes = if (result.stagedForNextLogin) {
                        FeatureSettingsR.string.hop_itinerary_queued_for_login_status
                    } else {
                        FeatureSettingsR.string.hop_itinerary_imported_status
                    }
                    updateQrScanNotice(
                        qrContext.getString(
                            noticeRes,
                            result.itinerary.name,
                            result.itinerary.stops.size,
                        ),
                    )
                }

                is PairingPayload.ResidentPass -> {
                    host.pendingDisconnectedPassPayload.value = payload
                    updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_pass_signin_hint))
                }

                is PairingPayload.GroupInvite -> {
                    host.pendingDisconnectedPassPayload.value = payload
                    updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_group_signin_hint))
                }

                is PairingPayload.PaymentRequest -> {
                    host.pendingDisconnectedPassPayload.value = payload
                    updateQrScanNotice(
                        qrContext.getString(
                            FeatureSettingsR.string.shell_login_qr_pay_signin_hint,
                            payload.amountLinden,
                        ),
                    )
                }
            }
        },
        onScanError = { message ->
            updateQrScanNotice(message)
        },
    )

    val pendingDisconnectedPass by host.pendingDisconnectedPassPayload.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDisconnectedPass) {
        when (val pending = pendingDisconnectedPass) {
            is PairingPayload.ResidentPass -> {
                updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_pass_signin_hint))
            }

            is PairingPayload.GroupInvite -> {
                updateQrScanNotice(qrContext.getString(FeatureSettingsR.string.shell_login_qr_group_signin_hint))
            }

            is PairingPayload.PaymentRequest -> {
                updateQrScanNotice(
                    qrContext.getString(
                        FeatureSettingsR.string.shell_login_qr_pay_signin_hint,
                        pending.amountLinden,
                    ),
                )
            }

            else -> Unit
        }
    }

    val pendingHostLocalRegion by host.pendingLocalRegionPairing.collectAsStateWithLifecycle()
    val activeLocalRegionConfirm = pendingScannedLocalRegion ?: pendingHostLocalRegion
    if (activeLocalRegionConfirm != null) {
        val scanned = activeLocalRegionConfirm
        val fromHost = pendingScannedLocalRegion == null
        FeatureSettingsHostBridge.host.ScannedLocalRegionConfirmDialog(
            payload = scanned,
            onConfirm = {
                onConfirmScannedLocalRegion(scanned)
                pendingScannedLocalRegion = null
                if (fromHost) {
                    host.dismissLocalRegionPairing()
                }
            },
            onDismiss = {
                pendingScannedLocalRegion = null
                if (fromHost) {
                    host.dismissLocalRegionPairing()
                }
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedButton(
            onClick = launchLoginQrScanner,
            enabled = !working,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("login_scan_qr_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.QrScan,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("qr_action_scan", "Scan QR"))
        }
        qrScanNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier
                    .weight(1f)
                    .linkpointPoliteStatus(notice)
                    .testTag("login_qr_scan_notice"),
            )
        }
    }
    if (customStartMode) {
        val customStartError = if (customStartInput.isNotBlank() && selectedDest == null) {
            stringResource(FeatureSettingsR.string.shell_login_enter_a_valid_region_name)
        } else {
            null
        }
        ThemedTextField(
            value = customStartInput,
            onValueChange = onCustomStartInputChange,
            label = { Text(stringResource(FeatureSettingsR.string.shell_login_region_region_x_y_z)) },
            placeholder = { Text(stringResource(FeatureSettingsR.string.shell_login_ahern_128_128_30_or)) },
            singleLine = true,
            enabled = !working,
            isError = customStartError != null,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (canSubmit) onSubmitLogin()
                },
            ),
            supportingText = {
                when {
                    customStartError != null ->
                        Text(customStartError)

                    selectedDest != null ->
                        Text(viewerStringResource("shell_login_destination", "Destination: %1\$s", selectedDest.toDisplayLabel()))
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(customStartFocusRequester)
                .onFocusChanged { focusState ->
                    onCustomStartFocusChanged(focusState.isFocused)
                }
                .linkpointFieldError(customStartError)
                .testTag("login_custom_start_input"),
        )
    }
}

@Composable
fun ColumnScope.LoginRememberOptionsSection(
    working: Boolean,
    rememberMe: Boolean,
    onRememberMeChange: (Boolean) -> Unit,
    savePassword: Boolean,
    onSavePasswordChange: (Boolean) -> Unit,
    hasSavedPasswordForAccount: Boolean,
    onClearSavedPassword: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
        ThemedCheckboxRow(
            title = stringResource(FeatureSettingsR.string.shell_login_remember_name),
            checked = rememberMe,
            onCheckedChange = onRememberMeChange,
            enabled = !working,
            modifier = Modifier.testTag("login_remember_name_checkbox"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedCheckboxRow(
                title = stringResource(FeatureSettingsR.string.shell_login_save_password_encrypted),
                checked = savePassword,
                onCheckedChange = onSavePasswordChange,
                enabled = !working,
                modifier = Modifier
                    .weight(1f)
                    .testTag("login_save_password_checkbox"),
            )
            if (hasSavedPasswordForAccount) {
                ThemedButton(
                    onClick = onClearSavedPassword,
                    enabled = !working,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_clear_saved_password_button"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_login_clear_saved))
                }
            }
        }
    }
}

@Composable
fun ColumnScope.LoginTermsAndLocalStatusSection(
    grid: Grid,
    working: Boolean,
    requiresTos: Boolean,
    tosAccepted: Boolean,
    onTosAcceptedChange: (Boolean) -> Unit,
    localGridStatus: LocalGridStatus,
) {
    val cs = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    if (requiresTos) {
        // Terms of Service presentation + explicit acceptance (TPV compliance).
        // Login stays blocked until the user accepts THIS grid's terms; acceptance
        // is persisted per grid and is the only source of the agree_to_tos assertion.
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
            if (grid.termsUrl.isNotBlank()) {
                ThemedButton(
                    onClick = { val _ = runCatching { uriHandler.openUri(grid.termsUrl) } },
                    enabled = !working,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_tos_link"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_login_read_the_terms_of_service, grid.label))
                }
            } else {
                Text(
                    stringResource(FeatureSettingsR.string.shell_login_before_logging_in_read_the, grid.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            ThemedCheckboxRow(
                title = stringResource(FeatureSettingsR.string.shell_login_agree_tos_checkbox),
                checked = tosAccepted,
                onCheckedChange = onTosAcceptedChange,
                enabled = !working,
                modifier = Modifier.testTag("login_tos_checkbox"),
            )
        }
    } else {
        val (localStatusText, localStatusIsError) = when (val st = localGridStatus) {
            LocalGridStatus.Stopped ->
                stringResource(FeatureSettingsR.string.shell_login_local_sim_stopped) to false

            LocalGridStatus.Starting ->
                stringResource(FeatureSettingsR.string.shell_login_local_sim_starting) to false

            is LocalGridStatus.Hosting ->
                stringResource(
                    if (st.shareable) {
                        FeatureSettingsR.string.shell_login_local_sim_running_lan
                    } else {
                        FeatureSettingsR.string.shell_login_local_sim_running_local
                    },
                ) to false

            is LocalGridStatus.Failed ->
                stringResource(FeatureSettingsR.string.shell_login_local_sim_failed, st.message) to true
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .linkpointPoliteStatus(localStatusText, mergeDescendants = true)
                .testTag("login_local_grid_status"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            when {
                localGridStatus is LocalGridStatus.Starting ->
                    ThemedCircularProgressIndicator(modifier = Modifier.size(16.dp), contentDescription = null)

                localStatusIsError ->
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = cs.error,
                        modifier = Modifier.size(16.dp),
                    )

                else ->
                    Icon(
                        imageVector = LinkpointIcons.Status.Info,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
            }
            Text(
                text = localStatusText,
                style = MaterialTheme.typography.labelMedium,
                color = if (localStatusIsError) cs.error else cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ColumnScope.LoginRememberAndTosSection(
    grid: Grid,
    working: Boolean,
    rememberMe: Boolean,
    onRememberMeChange: (Boolean) -> Unit,
    savePassword: Boolean,
    onSavePasswordChange: (Boolean) -> Unit,
    hasSavedPasswordForAccount: Boolean,
    onClearSavedPassword: () -> Unit,
    requiresTos: Boolean,
    tosAccepted: Boolean,
    onTosAcceptedChange: (Boolean) -> Unit,
    localGridStatus: LocalGridStatus,
) {
    LoginRememberOptionsSection(
        working = working,
        rememberMe = rememberMe,
        onRememberMeChange = onRememberMeChange,
        savePassword = savePassword,
        onSavePasswordChange = onSavePasswordChange,
        hasSavedPasswordForAccount = hasSavedPasswordForAccount,
        onClearSavedPassword = onClearSavedPassword,
    )
    LoginTermsAndLocalStatusSection(
        grid = grid,
        working = working,
        requiresTos = requiresTos,
        tosAccepted = tosAccepted,
        onTosAcceptedChange = onTosAcceptedChange,
        localGridStatus = localGridStatus,
    )
}

@Composable
fun ColumnScope.LoginSaveProfileSection(
    working: Boolean,
    saveProfileFeedbackMessage: String?,
    saveProfileFeedbackIsError: Boolean,
    saveProfileFeedbackToken: Long,
    onSaveProfile: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    ThemedButton(
        onClick = onSaveProfile,
        enabled = !working,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("login_save_profile_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.World.Bookmark,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
        val rawSaveProfileLabel = stringResource(FeatureSettingsR.string.shell_login_save_profile)
        Text(if (layout.uppercaseHeaders) rawSaveProfileLabel.uppercase() else rawSaveProfileLabel)
    }
    saveProfileFeedbackMessage?.let { feedbackMessage ->
        key(saveProfileFeedbackToken) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
                    .linkpointPoliteStatus(feedbackMessage, mergeDescendants = true)
                    .testTag("login_save_profile_feedback"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = if (saveProfileFeedbackIsError) {
                        LinkpointIcons.Status.BadgeAlert
                    } else {
                        LinkpointIcons.Status.Confirm
                    },
                    contentDescription = null,
                    tint = if (saveProfileFeedbackIsError) cs.error else cs.primary,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
                Text(
                    text = feedbackMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (saveProfileFeedbackIsError) cs.error else cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ColumnScope.LoginSecondaryOptionsDisclosure(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    needsAttention: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val isRevealed = expanded || needsAttention

    LaunchedEffect(needsAttention) {
        if (needsAttention && !expanded) {
            onExpandedChange(true)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedButton(
            onClick = { onExpandedChange(!isRevealed) },
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .linkpointExpandableSemantics(
                    expanded = isRevealed,
                    role = Role.Button,
                )
                .testTag("login_secondary_options_toggle"),
        ) {
            Icon(
                imageVector = if (isRevealed) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.compactSpacing))
            Text(
                stringResource(
                    if (isRevealed) {
                        FeatureSettingsR.string.shell_login_hide_options
                    } else {
                        FeatureSettingsR.string.shell_login_more_options
                    },
                ),
            )
        }
        if (isRevealed) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_secondary_options_content"),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                content = content,
            )
        }
    }
}

@Composable
fun ColumnScope.LoginSubmitAndFooterSection(
    host: ViewerHost,
    grid: Grid,
    ui: LoginUi,
    needsMfa: LoginUi.NeedsMfa?,
    working: Boolean,
    canSubmit: Boolean,
    submitBlocker: LoginSubmitBlocker?,
    hasOfflineData: Boolean,
    savePassword: Boolean,
    savedAccounts: List<SavedAccountProfile>,
    allCustomGrids: List<Grid>,
    hostRecentTeleports: List<TeleportHistoryEntry>,
    biometricAccountUnlockEnabled: Boolean,
    saveProfileFeedbackMessage: String?,
    saveProfileFeedbackIsError: Boolean,
    saveProfileFeedbackToken: Long,
    onSaveProfile: () -> Unit,
    onSubmitLogin: () -> Unit,
    onOpenOfflineHub: () -> Unit,
    onRequestCreateAccount: () -> Unit = {},
    createAccountFocusRequester: FocusRequester = remember { FocusRequester() },
    showSaveProfile: Boolean = true,
    secondaryOptionsSlot: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    LoginHandoffBanner(host = host)
    val registerUrl = remember(grid) { LoginRecoveryUiLogic.registerUrl(grid) }
    val passwordUrl = remember(grid) { LoginRecoveryUiLogic.passwordUrl(grid) }
    val helpUrl = remember(grid) { LoginRecoveryUiLogic.helpUrl(grid) }
    when (val u = ui) {
        is LoginUi.Failed -> {
            LoginFailedErrorCard(
                failed = u,
                grid = grid,
                host = host,
                passwordUrl = passwordUrl,
                helpUrl = helpUrl,
                working = working,
                canSubmit = canSubmit,
                onRetry = onSubmitLogin,
                onOpenUri = { url -> val _ = runCatching { uriHandler.openUri(url) } },
            )
        }

        else -> Unit
    }
    if (working) {
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = {},
                enabled = false,
                modifier = itemModifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("login_submit_button"),
            ) {
                val connectingLabel = viewerStringResource("shell_login_connecting", "Connecting…")
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 18.dp,
                    label = if (layout.uppercaseHeaders) connectingLabel.uppercase() else connectingLabel,
                    contentPadding = PaddingValues(),
                    labelColor = LocalContentColor.current,
                )
            }
            ThemedButton(
                onClick = { host.cancelLogin() },
                modifier = itemModifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("login_cancel_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                val cancelLabel = viewerStringResource("action_cancel", "Cancel")
                Text(if (layout.uppercaseHeaders) cancelLabel.uppercase() else cancelLabel)
            }
        }
    } else {
        ThemedButton(
            onClick = onSubmitLogin,
            enabled = canSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("login_submit_button"),
        ) {
            val rawSubmitLabel = stringResource(
                if (needsMfa != null) FeatureSettingsR.string.shell_login_verify_and_log_in else FeatureSettingsR.string.shell_login_log_in,
            )
            Text(if (layout.uppercaseHeaders) rawSubmitLabel.uppercase() else rawSubmitLabel)
        }
        submitBlocker?.let { blocker ->
            val formatArg = blocker.formatArg
            val blockerText = if (formatArg != null) {
                stringResource(blocker.messageRes, formatArg)
            } else {
                stringResource(blocker.messageRes)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
                    .linkpointPoliteStatus(blockerText, mergeDescendants = true)
                    .testTag("login_submit_blocker_reason"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Info,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
                Text(
                    text = blockerText,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
    if (secondaryOptionsSlot != null) {
        secondaryOptionsSlot()
    } else if (showSaveProfile) {
        LoginSaveProfileSection(
            working = working,
            saveProfileFeedbackMessage = saveProfileFeedbackMessage,
            saveProfileFeedbackIsError = saveProfileFeedbackIsError,
            saveProfileFeedbackToken = saveProfileFeedbackToken,
            onSaveProfile = onSaveProfile,
        )
    }
    if (hasOfflineData) {
        ThemedButton(
            onClick = onOpenOfflineHub,
            enabled = !working,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("login_browse_offline_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.CloudOffline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(FeatureSettingsR.string.shell_login_browse_offline))
        }
    }
    val showCreateAccount = remember(grid) { LoginRecoveryUiLogic.shouldShowCreateAccount(grid) }
    val showInlineForgotPassword = remember(grid) { LoginRecoveryUiLogic.shouldShowInlineForgotPassword(grid) }
    if (showCreateAccount || showInlineForgotPassword) {
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            if (showCreateAccount && registerUrl != null) {
                ThemedButton(
                    onClick = onRequestCreateAccount,
                    enabled = !working,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .focusRequester(createAccountFocusRequester)
                        .testTag("login_create_account_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(
                        text = stringResource(FeatureSettingsR.string.shell_login_create_account),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showInlineForgotPassword && passwordUrl != null) {
                ThemedButton(
                    onClick = { val _ = runCatching { uriHandler.openUri(passwordUrl) } },
                    enabled = !working,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_forgot_password_button"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = stringResource(FeatureSettingsR.string.shell_login_forgot_password),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (helpUrl != null) {
        ThemedButton(
            onClick = { val _ = runCatching { uriHandler.openUri(helpUrl) } },
            enabled = !working,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("login_help_button"),
            variant = ThemedButtonVariant.TEXT,
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.shell_login_need_help_logging_in),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (ui !is LoginUi.Failed) {
        val biometricCapability = BiometricGate.capability(context)
        val biometricReadiness = LoginIdleFooterLogic.resolveBiometricReadiness(
            enabled = biometricAccountUnlockEnabled,
            capability = biometricCapability,
        )
        val biometricLabel = stringResource(biometricReadiness.labelRes)
        val homeLabel = viewerStringResource("shell_login_home", "Home")
        val lastLocationLabel = viewerStringResource("shell_login_last_location", "Last location")
        val lastSessionTemplate = stringResource(FeatureSettingsR.string.shell_login_idle_status_last_session)
        val latestSession = remember(savedAccounts, allCustomGrids, hostRecentTeleports, homeLabel, lastLocationLabel) {
            LoginIdleFooterLogic.resolveLatestSession(
                savedAccounts = savedAccounts,
                customGrids = allCustomGrids,
                recentRegionForGrid = { targetGridKey ->
                    host.prefs.loadRecentTeleportLocations(targetGridKey).firstOrNull()?.regionName
                },
                homeLabel = homeLabel,
                lastLocationLabel = lastLocationLabel,
            )
        }
        val idleFooterText = LoginIdleFooterLogic.formatIdleFooterLine(
            session = latestSession,
            biometricLabel = biometricLabel,
            lastSessionTemplate = lastSessionTemplate,
        )
        ThemedHorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .testTag("login_idle_status_footer"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.AuthKey,
                contentDescription = null,
                tint = if (biometricReadiness == LoginBiometricReadiness.READY) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = idleFooterText,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Text(
        stringResource(
            if (savePassword) {
                FeatureSettingsR.string.shell_login_password_saved_disclosure
            } else {
                FeatureSettingsR.string.shell_login_password_not_saved_disclosure
            },
        ),
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
    )
    Text(
        stringResource(FeatureSettingsR.string.shell_login_linkpoint_is_an_open_source),
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.testTag("login_linden_disclosure"),
    )
}
