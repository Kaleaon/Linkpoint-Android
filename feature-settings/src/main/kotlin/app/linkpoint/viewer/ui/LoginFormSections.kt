package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.*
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
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointAutofill
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant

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
                        contentDescription = viewerStringResource(
                            "shell_login_refresh_grid_health_cd",
                            "Refresh grid health",
                        ),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = densityTokens.listSpacing,
            verticalSpacing = densityTokens.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            for (g in presetGrids) {
                val health = gridHealthByKey[g.key]
                val healthLabel = gridHealthStatusLabel(health?.status)
                val latencyMs = health?.latencyMs
                ThemedChip(
                    label = g.label,
                    selected = g.key.equals(grid.key, ignoreCase = true),
                    role = Role.Tab,
                    enabled = !working,
                    onClick = { onSelectGrid(g.key) },
                    stateDescription = if (latencyMs != null) {
                        val latencyText = viewerStringResource(
                            "shell_help_grid_health_latency_ms",
                            "%1\$d ms",
                            latencyMs,
                        )
                        "$healthLabel, $latencyText"
                    } else {
                        healthLabel
                    },
                    leadingContent = {
                        LoginGridHealthDot(
                            result = health,
                            modifier = Modifier.testTag("login_grid_health_dot_${g.key}"),
                        )
                    },
                    trailingContent = if (latencyMs != null) {
                        {
                            Text(
                                text = viewerStringResource(
                                    "shell_help_grid_health_latency_ms",
                                    "%1\$d ms",
                                    latencyMs,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("login_grid_health_latency_${g.key}"),
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("login_preset_grid_${g.key}"),
                )
            }
            for (g in customGrids) {
                val health = gridHealthByKey[g.key]
                val healthLabel = gridHealthStatusLabel(health?.status)
                val latencyMs = health?.latencyMs
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedChip(
                        label = g.label,
                        selected = g.key.equals(grid.key, ignoreCase = true),
                        role = Role.Tab,
                        enabled = !working,
                        onClick = { onSelectGrid(g.key) },
                        stateDescription = if (latencyMs != null) {
                            val latencyText = viewerStringResource(
                                "shell_help_grid_health_latency_ms",
                                "%1\$d ms",
                                latencyMs,
                            )
                            "$healthLabel, $latencyText"
                        } else {
                            healthLabel
                        },
                        leadingContent = {
                            LoginGridHealthDot(
                                result = health,
                                modifier = Modifier.testTag("login_grid_health_dot_${g.key}"),
                            )
                        },
                        trailingContent = if (latencyMs != null) {
                            {
                                Text(
                                    text = viewerStringResource(
                                        "shell_help_grid_health_latency_ms",
                                        "%1\$d ms",
                                        latencyMs,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.testTag("login_grid_health_latency_${g.key}"),
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("login_custom_grid_${g.key}"),
                    )
                    ThemedIconButton(
                        onClick = { onEditCustomGrid(g.key) },
                        enabled = !working,
                        modifier = Modifier.size(48.dp).testTag("login_edit_grid_${g.key}"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Edit,
                            contentDescription = viewerStringResource("shell_login_edit_grid_cd", "Edit %1\$s", g.label),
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
                            contentDescription = viewerStringResource("shell_login_delete_grid_cd", "Delete %1\$s", g.label),
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            LoginAddCustomGridAction(
                enabled = !working,
                onClick = onRequestAddCustomGrid,
            )
        }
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
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val postureKind = LocalWindowPosture.current.kind
    val nameFocusRequester = remember { FocusRequester() }
    var activeFocusedField by remember { mutableStateOf<LoginCredentialFocusField?>(null) }
    var lastSettledPostureKind by remember { mutableStateOf(postureKind) }
    val isPostureTransitioning = remember { mutableStateOf(false) }
    if (lastSettledPostureKind != postureKind) {
        isPostureTransitioning.value = true
    }
    LaunchedEffect(postureKind) {
        if (lastSettledPostureKind != postureKind) {
            when (activeFocusedField) {
                LoginCredentialFocusField.NAME -> {
                    val _ = runCatching { nameFocusRequester.requestFocus() }
                }

                LoginCredentialFocusField.PASSWORD -> requestPasswordFocusSafely(passwordFocusRequester)

                null -> Unit
            }
            lastSettledPostureKind = postureKind
            isPostureTransitioning.value = false
        }
    }
    ThemedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(viewerStringResource("shell_login_avatar_name", "Avatar name")) },
        singleLine = true,
        keyboardOptions = LoginCredentialInputDefaults.usernameKeyboardOptions,
        keyboardActions = KeyboardActions(
            onNext = { focusManager.moveFocus(FocusDirection.Next) },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(nameFocusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    activeFocusedField = LoginCredentialFocusField.NAME
                } else if (activeFocusedField == LoginCredentialFocusField.NAME && !isPostureTransitioning.value) {
                    activeFocusedField = null
                }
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
                    if (passwordOptional) ViewerResourceBridge.stringResByName("shell_login_password_optional", "Password (optional)") else ViewerResourceBridge.stringResByName("shell_login_password", "Password"),
                ),
            )
        },
        singleLine = true,
        enabled = !working,
        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = LoginCredentialInputDefaults.passwordKeyboardOptions(showMfaField),
        keyboardActions = KeyboardActions(
            onNext = { focusManager.moveFocus(FocusDirection.Next) },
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
                            ViewerResourceBridge.stringResByName("shell_login_hide_password_cd", "Hide password")
                        } else {
                            ViewerResourceBridge.stringResByName("shell_login_show_password_cd", "Show password")
                        },
                    ),
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(passwordFocusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    activeFocusedField = LoginCredentialFocusField.PASSWORD
                } else if (activeFocusedField == LoginCredentialFocusField.PASSWORD && !isPostureTransitioning.value) {
                    activeFocusedField = null
                }
            }
            .linkpointAutofill(ContentType.Password)
            .testTag("login_password_input"),
    )
    ThemedButton(
        onClick = { onRequestCredentialManager(false) },
        enabled = !working && !credentialManagerLoading,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("login_use_saved_credential_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.System.AuthKey,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
        Text(viewerStringResource("shell_login_use_saved_login", "Use saved login"))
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
            Text(viewerStringResource("shell_login_unlock_saved_password", "Unlock Saved Password"))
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
            viewerStringResource("shell_login_mfa_wait_next_code", "Wait for the next 6-digit code in your authenticator app and try again.")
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
                            ViewerResourceBridge.stringResByName("shell_login_mfa_required_label", "Authenticator code (required)")
                        } else {
                            ViewerResourceBridge.stringResByName("shell_login_mfa_optional_label", "Authenticator code (optional)")
                        },
                    ),
                )
            },
            placeholder = { Text(viewerStringResource("shell_login_6_digit_code_from_authenticator", "6-digit code from authenticator app")) },
            supportingText = {
                Text(
                    mfaError ?: viewerStringResource("shell_login_mfa_leave_blank_hint", "Leave blank if 2FA is not enabled on this account."),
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
) {
    val cs = MaterialTheme.colorScheme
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
            label = { Text(viewerStringResource("shell_login_start_at", "Start at")) },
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
                Text(
                    text = viewerStringResource("shell_login_start_favorites", "Favorites").uppercase(),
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
                Text(
                    text = viewerStringResource("shell_login_start_recent_locations", "Recent locations").uppercase(),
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
    var qrScanNotice by remember { mutableStateOf<String?>(null) }

    val launchLoginQrScanner = FeatureSettingsHostBridge.host.rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            qrScanNotice = null
            when (payload) {
                is PairingPayload.Slurl -> {
                    val dest = payload.destination ?: SlurlParser.parseUrl(payload.rawUrl)
                    onApplyScannedSlurl(dest, payload.rawUrl)
                    if (dest != null) {
                        qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_destination_set", "Destination set: %1\$s"), dest.toDisplayLabel())
                    }
                }

                is PairingPayload.LocalRegion -> {
                    pendingScannedLocalRegion = payload
                }

                is PairingPayload.McpClient -> {
                    qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_mcp_hint", "MCP QR codes are scanned by your external AI client."))
                }

                is PairingPayload.RoutineTrigger -> {
                    qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_routine_hint", "Sign in first to run routine trigger tags."))
                }

                is PairingPayload.HopTour -> {
                    val result = host.hopItineraryController.importTourWithResult(payload.tour)
                    val noticeRes = if (result.stagedForNextLogin) {
                        ViewerResourceBridge.stringResByName("hop_itinerary_queued_for_login_status", "Tour %1\$s queued for next login (stops: %2\$d)")
                    } else {
                        ViewerResourceBridge.stringResByName("hop_itinerary_imported_status", "Imported tour %1\$s (stops: %2\$d)")
                    }
                    qrScanNotice = qrContext.getString(
                        noticeRes,
                        result.itinerary.name,
                        result.itinerary.stops.size,
                    )
                }

                is PairingPayload.ResidentPass -> {
                    host.pendingDisconnectedPassPayload.value = payload
                    qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_pass_signin_hint", "Sign in to open the scanned resident pass."))
                }

                is PairingPayload.GroupInvite -> {
                    host.pendingDisconnectedPassPayload.value = payload
                    qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_group_signin_hint", "Sign in to open the scanned group invite."))
                }

                is PairingPayload.PaymentRequest -> {
                    host.pendingDisconnectedPassPayload.value = payload
                    qrScanNotice = qrContext.getString(
                        ViewerResourceBridge.stringResByName("shell_login_qr_pay_signin_hint", "Sign in to review the scanned L\$ %1\$d payment request."),
                        payload.amountLinden,
                    )
                }
            }
        },
        onScanError = { message ->
            qrScanNotice = message
        },
    )

    val pendingDisconnectedPass by host.pendingDisconnectedPassPayload.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDisconnectedPass) {
        when (val pending = pendingDisconnectedPass) {
            is PairingPayload.ResidentPass -> {
                qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_pass_signin_hint", "Sign in to open the scanned resident pass."))
            }

            is PairingPayload.GroupInvite -> {
                qrScanNotice = qrContext.getString(ViewerResourceBridge.stringResByName("shell_login_qr_group_signin_hint", "Sign in to open the scanned group invite."))
            }

            is PairingPayload.PaymentRequest -> {
                qrScanNotice = qrContext.getString(
                    ViewerResourceBridge.stringResByName("shell_login_qr_pay_signin_hint", "Sign in to review the scanned L\$ %1\$d payment request."),
                    pending.amountLinden,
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
            viewerStringResource("shell_login_enter_a_valid_region_name", "Enter a valid region name, Region/x/y/z, or SLurl")
        } else {
            null
        }
        ThemedTextField(
            value = customStartInput,
            onValueChange = onCustomStartInputChange,
            label = { Text(viewerStringResource("shell_login_region_region_x_y_z", "Region, Region/x/y/z, or SLurl")) },
            placeholder = { Text(viewerStringResource("shell_login_ahern_128_128_30_or", "Ahern/128/128/30 or secondlife://…")) },
            singleLine = true,
            enabled = !working,
            isError = customStartError != null,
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
                .linkpointFieldError(customStartError)
                .testTag("login_custom_start_input"),
        )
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
    val cs = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
        ThemedCheckboxRow(
            title = viewerStringResource("shell_login_remember_name", "Remember my name on this device"),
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
                title = viewerStringResource("shell_login_save_password_encrypted", "Save password (encrypted)"),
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
                    Text(viewerStringResource("shell_login_clear_saved", "Clear saved"))
                }
            }
        }
    }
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
                    Text(viewerStringResource("shell_login_read_the_terms_of_service", "Read the %1\$s Terms of Service", grid.label))
                }
            } else {
                Text(
                    viewerStringResource("shell_login_before_logging_in_read_the", "Before logging in, read the Terms of Service published by %1\$s on its website.", grid.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            ThemedCheckboxRow(
                title = viewerStringResource("shell_login_agree_tos_checkbox", "I agree to the Terms of Service of the grid I'm logging into"),
                checked = tosAccepted,
                onCheckedChange = onTosAcceptedChange,
                enabled = !working,
                modifier = Modifier.testTag("login_tos_checkbox"),
            )
        }
    } else {
        val (localStatusText, localStatusIsError) = when (val st = localGridStatus) {
            LocalGridStatus.Stopped ->
                viewerStringResource("shell_login_local_sim_stopped", "Local simulator: Stopped — starts automatically when you tap Log in.") to false

            LocalGridStatus.Starting ->
                viewerStringResource("shell_login_local_sim_starting", "Local simulator: Starting…") to false

            is LocalGridStatus.Hosting ->
                stringResource(
                    if (st.shareable) {
                        ViewerResourceBridge.stringResByName("shell_login_local_sim_running_lan", "Local simulator: Running (Wi-Fi/LAN)")
                    } else {
                        ViewerResourceBridge.stringResByName("shell_login_local_sim_running_local", "Local simulator: Running (this device only)")
                    },
                ) to false

            is LocalGridStatus.Failed ->
                viewerStringResource("shell_login_local_sim_failed", "Local simulator failed: %1\$s", st.message) to true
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
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)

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
    onOpenOfflineBuildStudio: () -> Unit,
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
        val rawSaveProfileLabel = viewerStringResource("shell_login_save_profile", "Save Profile")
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
                    contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inline loading indicator inside button content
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
                if (needsMfa != null) ViewerResourceBridge.stringResByName("shell_login_verify_and_log_in", "Verify & Log in") else ViewerResourceBridge.stringResByName("shell_login_log_in", "Log in"),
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
            Text(viewerStringResource("shell_login_browse_offline", "Browse Offline"))
        }
    }
    ThemedButton(
        onClick = onOpenOfflineBuildStudio,
        enabled = !working,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("login_offline_build_studio_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.World.BuildTools,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
        Text(viewerStringResource("shell_login_offline_build_studio", "Offline Build Studio"))
    }
    if (registerUrl != null || helpUrl != null) {
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            if (registerUrl != null) {
                ThemedButton(
                    onClick = { val _ = runCatching { uriHandler.openUri(registerUrl) } },
                    enabled = !working,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_create_account_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(
                        text = viewerStringResource("shell_login_create_account", "Create account"),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (helpUrl != null) {
                ThemedButton(
                    onClick = { val _ = runCatching { uriHandler.openUri(helpUrl) } },
                    enabled = !working,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_help_button"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = viewerStringResource("shell_login_need_help_logging_in", "Need help logging in?"),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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
        val lastSessionTemplate = viewerStringResource("shell_login_idle_status_last_session", "Last: %1\$s · %2\$s · %3\$s · %4\$s")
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
                ViewerResourceBridge.stringResByName("shell_login_password_saved_disclosure", "Saved passwords and MFA hashes are encrypted at rest in Android Keystore and sent only to your selected grid.")
            } else {
                ViewerResourceBridge.stringResByName("shell_login_password_not_saved_disclosure", "Passwords are sent only to the grid's login service and are not saved on this device.")
            },
        ),
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
    )
    Text(
        viewerStringResource("shell_login_linkpoint_is_an_open_source", "Linkpoint is an open-source third-party viewer. It is not made by, affiliated with, or endorsed by Linden Lab. Second Life is a trademark of Linden Lab."),
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.testTag("login_linden_disclosure"),
    )
}
