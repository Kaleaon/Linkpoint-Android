package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.PendingShortcutAction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.BiometricUnlockAttemptGuard
import app.linkpoint.viewer.security.BiometricUnlockFeedbackPolicy
import app.linkpoint.viewer.security.BiometricUnlockOutcome
import app.linkpoint.viewer.security.BiometricUnlockResetEvent
import app.linkpoint.viewer.security.LoginCredentialPolicy
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch

enum class StartupOverlay { NONE, SOUND, SETTINGS, CONTROLS, DEVELOPER_SETTINGS, DEBUG_SETTINGS, DIAGNOSTICS, MCP_AGENT, OFFLINE_HUB, OFFLINE_BUILD_STUDIO }
enum class CompactLoginPane { SIGN_IN, SPLASH }
enum class LoginCredentialFocusField { NAME, PASSWORD, MFA, CUSTOM_START }

val LOGIN_WIDE_MAX_WIDTH = 1100.dp
val LOGIN_COMPACT_MAX_WIDTH = 520.dp

@Composable
fun LoginScreen(host: ViewerHost) {
    val prefs = host.prefs
    val ui by host.loginUi.collectAsStateWithLifecycle()
    val localGridStatus by LocalGridRuntime.status.collectAsStateWithLifecycle()
    val disconnectNotice by host.lastDisconnectNotice.collectAsStateWithLifecycle()
    val hasRetainedDisconnectChat by host.hasRetainedDisconnectChat.collectAsStateWithLifecycle()
    var showDisconnectChatSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(disconnectNotice, hasRetainedDisconnectChat) {
        if (disconnectNotice == null || !hasRetainedDisconnectChat) {
            showDisconnectChatSheet = false
        }
    }
    val autoReconnectState by host.autoReconnectState.collectAsStateWithLifecycle()
    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val layoutKey by host.layout.collectAsStateWithLifecycle()
    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
    val pendingCrash by host.bugReporter.pendingCrashPrompt.collectAsStateWithLifecycle()
    val savedReports by host.bugReporter.reports.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val gridHealthByKey by host.gridHealthSnapshots.collectAsStateWithLifecycle()
    val gridHealthRefreshing by host.gridHealthRefreshing.collectAsStateWithLifecycle()
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val cachedFavoritesRevision by host.cachedFavoritesRevision.collectAsStateWithLifecycle()
    val outfitThumbnailRevision by host.outfitThumbnailRevision.collectAsStateWithLifecycle()
    val hostRecentTeleports by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val biometricAccountUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val presetGrids = remember { Grid.ONLINE_PRESETS }
    val onlineCustomGrids = remember(customGrids) { customGrids.filter { it.kind == DestinationKind.LINDEN_GRID } }
    val offlineCustomWorlds = remember(customGrids) { customGrids.filter { it.kind == DestinationKind.LINKPOINT_WORLD } }
    LaunchedEffect(presetGrids, onlineCustomGrids) {
        val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
    }
    val gridSelection = rememberLoginGridSelectionState(prefs, customGrids)
    var gridKey by rememberSaveable { mutableStateOf(prefs.gridKey) }
    val grid = remember(gridKey, customGrids) { Grid.byKey(gridKey, customGrids) }
    LaunchedEffect(grid.key, grid.kind) { gridSelection.recordCurrentGrid(grid) }
    val passwordOptional = LoginMfaUiLogic.isPasswordOptional(grid.key)
    var name by rememberSaveable { mutableStateOf(prefs.rememberedName) }
    var rememberMe by rememberSaveable { mutableStateOf(prefs.remember) }
    var savePassword by rememberSaveable { mutableStateOf(prefs.savePasswordEnabled) }
    val initialAccountKey = "$gridKey|$name"
    val initialDraft = remember { host.currentLoginFormDraft(initialAccountKey) }
    var unlockedAccountKey by remember { mutableStateOf(initialDraft?.unlockedAccountKey) }
    var biometricUnlockError by rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var biometricUnlockMessageName by rememberSaveable { mutableStateOf<String?>(null) }
    var biometricUnlockToken by rememberSaveable { mutableLongStateOf(0L) }
    val biometricUnlockRestoredToken = remember { biometricUnlockToken }
    val biometricUnlockFeedback = BiometricUnlockFeedbackPolicy.feedbackForMessageName(biometricUnlockMessageName)
    var saveProfileFeedbackMessage by rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var saveProfileFeedbackIsError by rememberSaveable { mutableStateOf(false) }
    var saveProfileFeedbackToken by rememberSaveable { mutableLongStateOf(0L) }
    val passwordFocusRequester = remember { FocusRequester() }
    val mfaFocusRequester = remember { FocusRequester() }
    val customStartFocusRequester = remember { FocusRequester() }
    val createAccountFocusRequester = remember { FocusRequester() }
    var hasSavedPasswordForAccount by remember { mutableStateOf(prefs.hasSavedPassword(gridKey, name)) }
    var password by remember {
        if (initialDraft != null) {
            mutableStateOf(initialDraft.password)
        } else {
            val gateDecision = BiometricGatePolicy.evaluateSavedAccountGate(
                enabled = biometricAccountUnlockEnabled,
                hasSavedCredential = hasSavedPasswordForAccount,
                capability = BiometricGate.capability(context),
            )
            mutableStateOf(
                if (gateDecision.blocksCredentialRelease) "" else prefs.savedPassword(gridKey, name),
            )
        }
    }
    var passwordVisible by remember { mutableStateOf(initialDraft?.passwordVisible ?: false) }
    var passwordEditedManually by remember { mutableStateOf(initialDraft?.passwordEditedManually ?: false) }
    val credentialScope = rememberCoroutineScope()
    var credentialManagerLoading by remember { mutableStateOf(false) }
    var credentialManagerFilledAccountKey by remember { mutableStateOf<String?>(null) }
    var start by rememberSaveable { mutableStateOf(prefs.startLocation) }
    val favoriteOptions = remember(gridKey, name, cachedFavoritesRevision, savedAccounts) {
        LoginStartSelectorLogic.buildFavoriteOptions(prefs.loadCachedFavoriteLandmarks(gridKey, name))
    }
    val recentOptions = remember(gridKey, hostRecentTeleports) {
        LoginStartSelectorLogic.buildRecentOptions(prefs.loadRecentTeleportLocations(gridKey))
    }
    var selectedFavoriteName by rememberSaveable {
        mutableStateOf(LoginStartSelectorLogic.matchFavorite(prefs.startLocation, favoriteOptions)?.title)
    }
    var customStartMode by rememberSaveable {
        mutableStateOf(
            prefs.startLocation.startsWith("uri:", ignoreCase = true) &&
                LoginStartSelectorLogic.matchFavorite(prefs.startLocation, favoriteOptions) == null &&
                LoginStartSelectorLogic.matchRecent(prefs.startLocation, recentOptions) == null,
        )
    }
    var customStartInput by rememberSaveable {
        mutableStateOf(
            if (customStartMode && prefs.startLocation.startsWith("uri:", ignoreCase = true)) {
                SlurlParser.parse(prefs.startLocation)?.toCoordinatePath()
                    ?: prefs.startLocation.removePrefix("uri:").replace('&', '/')
            } else {
                ""
            },
        )
    }
    var selectedDest by remember {
        mutableStateOf(
            resolveRestoredDestination(
                customStartMode = customStartMode,
                customStartInput = customStartInput,
                start = start,
            ),
        )
    }
    val pendingLoginDest by host.pendingLoginDestination.collectAsStateWithLifecycle()
    val pendingHandoff by host.pendingHandoffSession.collectAsStateWithLifecycle()
    val pendingInboundUpload by host.pendingInboundUpload.collectAsStateWithLifecycle()
    val pendingInboundTextShare by host.pendingInboundTextShare.collectAsStateWithLifecycle()
    val pendingShortcutAction by host.pendingShortcutAction.collectAsStateWithLifecycle()
    var mfa by rememberSaveable { mutableStateOf("") }
    var lastAccountKey by rememberSaveable { mutableStateOf("$gridKey|$name") }
    // TPV compliance: the grid's Terms of Service must be presented and explicitly
    // accepted before login may assert agree_to_tos. Acceptance is per grid and persisted.
    var tosAccepted by rememberSaveable { mutableStateOf(prefs.tosAccepted(gridKey)) }
    var showAddGridDialog by rememberSaveable { mutableStateOf(false) }
    var editingCustomGrid by remember { mutableStateOf<Grid?>(null) }
    var pendingRemoveAccount by remember { mutableStateOf<Pair<SavedAccountProfile, String>?>(null) }
    var pendingDeleteGrid by remember { mutableStateOf<Grid?>(null) }
    var scannedCustomGridUri by rememberSaveable { mutableStateOf("") }
    var scannedCustomGridLabel by rememberSaveable { mutableStateOf("") }
    var scannedCustomGridTlsFingerprint by rememberSaveable { mutableStateOf<String?>(null) }
    var startMenu by remember { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
    var showJoinAccountSheet by rememberSaveable { mutableStateOf(false) }
    var startupOverlay by rememberSaveable { mutableStateOf(StartupOverlay.NONE) }
    var openedDiagnosticsDirectly by rememberSaveable { mutableStateOf(false) }
    var openedFromDeveloperSettings by rememberSaveable { mutableStateOf(false) }
    LoginStartupOverlayNavigationEffect(host, startupOverlay) { target ->
        if (target == StartupOverlay.DIAGNOSTICS) openedDiagnosticsDirectly = true
        if (target == StartupOverlay.MCP_AGENT) openedFromDeveloperSettings = false
        startupOverlay = target
    }
    var compactPane by rememberSaveable { mutableStateOf(CompactLoginPane.SIGN_IN) }
    val working = ui is LoginUi.Working || autoReconnectState.isActive
    LaunchedEffect(working) {
        if (working) {
            pendingRemoveAccount = null
            pendingDeleteGrid = null
            editingCustomGrid = null
            showJoinAccountSheet = false
        }
    }
    val requestSavedCredentialManagerLogin: (Boolean) -> Unit = { isAutoPrompt ->
        launchCredentialManagerLogin(
            host = host,
            context = context,
            scope = credentialScope,
            working = working,
            credentialManagerLoading = credentialManagerLoading,
            grid = grid,
            gridKey = gridKey,
            customGrids = customGrids,
            customStartMode = customStartMode,
            start = start,
            isAutoPrompt = isAutoPrompt,
            onLoadingChange = { credentialManagerLoading = it },
            onSuccess = { resolved, resolvedPassword, resetStart ->
                if (resetStart) {
                    start = "last"
                    selectedDest = null
                    selectedFavoriteName = null
                }
                credentialManagerFilledAccountKey = "${resolved.gridKey}|${resolved.residentName}"
                gridKey = resolved.gridKey
                host.selectActiveGrid(resolved.gridKey)
                name = resolved.residentName
                password = resolvedPassword
                passwordEditedManually = false
                biometricUnlockError = null
                host.clearLoginPrompt()
            },
        )
    }
    val resetBiometricFeedback: (BiometricUnlockResetEvent) -> Unit = { event ->
        biometricUnlockMessageName = BiometricUnlockFeedbackPolicy.reduce(biometricUnlockFeedback, event)?.message?.name
        biometricUnlockError = null
    }
    val applyBiometricUnlockFeedback: (BiometricUnlockOutcome, Int?) -> Unit = { outcome, errorCode ->
        val feedback = BiometricUnlockFeedbackPolicy.feedbackFor(outcome)
        biometricUnlockMessageName = feedback?.message?.name
        if (feedback != null) biometricUnlockToken = BiometricUnlockFeedbackPolicy.nextAnnouncementToken(biometricUnlockToken)
        biometricUnlockError = formatBiometricUnlockErrorUiText(outcome, errorCode)
        if (feedback?.shouldClearSavedPasswordAvailability == true) hasSavedPasswordForAccount = false
        if (feedback?.shouldFocusPasswordField == true) requestPasswordFocusSafely(passwordFocusRequester)
    }
    val unlockGuard = remember { BiometricUnlockAttemptGuard() }
    val currentAccountKey by rememberUpdatedState("$gridKey|$name")
    val requestSavedAccountUnlock: (String, String) -> Unit = { targetGridKey, targetName ->
        val attempt = unlockGuard.begin("$targetGridKey|$targetName")
        if (attempt != null) {
            resetBiometricFeedback(BiometricUnlockResetEvent.UNLOCK_STARTED)
            launchSavedAccountUnlock(
                prefs = prefs,
                context = context,
                biometricAccountUnlockEnabled = biometricAccountUnlockEnabled,
                targetGridKey = targetGridKey,
                targetName = targetName,
                onOutcome = { outcome, errorCode ->
                    if (unlockGuard.complete(attempt, currentAccountKey)) {
                        applyBiometricUnlockFeedback(outcome, errorCode)
                    }
                },
                onUnlocked = { targetKey, stored ->
                    if (unlockGuard.complete(attempt, currentAccountKey)) {
                        unlockedAccountKey = targetKey
                        password = stored
                        passwordEditedManually = false
                        biometricUnlockMessageName = null
                        biometricUnlockError = null
                    }
                },
            )
        }
    }
    LaunchedEffect(gridKey, name, biometricAccountUnlockEnabled) {
        val update = computeAccountSyncUpdate(
            host, prefs, context, gridKey, name, lastAccountKey,
            biometricAccountUnlockEnabled, unlockedAccountKey, credentialManagerFilledAccountKey,
            password, passwordEditedManually, mfa, customStartMode, start,
            selectedFavoriteName, selectedDest, favoriteOptions, recentOptions,
        )
        lastAccountKey = update.accountKey
        unlockedAccountKey = update.unlockedAccountKey
        credentialManagerFilledAccountKey = update.credentialManagerFilledAccountKey
        hasSavedPasswordForAccount = update.hasSavedPasswordForAccount
        password = update.password
        passwordEditedManually = update.passwordEditedManually
        mfa = update.mfa
        start = update.start
        selectedFavoriteName = update.selectedFavoriteName
        selectedDest = update.selectedDest
        if (update.clearBiometricError) resetBiometricFeedback(BiometricUnlockResetEvent.ACCOUNT_OR_GRID_CHANGED)
    }
    LoginAutoPromptAndDeepLinkEffects(
        host = host,
        prefs = prefs,
        gridKey = gridKey,
        gridKind = grid.kind,
        savedAccountsEmpty = savedAccounts.isEmpty(),
        passwordBlank = password.isBlank(),
        working = working,
        pendingLoginDest = pendingLoginDest,
        pendingHandoffGridKey = pendingHandoff?.gridKey,
        pendingShortcutAction = pendingShortcutAction,
        customGrids = customGrids,
        onRequestSavedCredentialLogin = { requestSavedCredentialManagerLogin(true) },
        onApplyPendingHandoffGridKey = { handoffGridKey ->
            gridKey = handoffGridKey
            host.selectActiveGrid(handoffGridKey)
        },
        onApplyPendingLoginDest = { resolvedGridKey, dest ->
            if (resolvedGridKey != null) gridKey = resolvedGridKey
            selectedDest = dest
            selectedFavoriteName = null
            customStartMode = true
            customStartInput = dest.toCoordinatePath()
            start = dest.toStartLocationUri()
            compactPane = CompactLoginPane.SIGN_IN
        },
        onApplyTeleportHomeShortcut = {
            customStartMode = false
            start = "home"
            compactPane = CompactLoginPane.SIGN_IN
        },
        onTosAcceptedLoaded = { tosAccepted = it },
        name = name, password = password, passwordVisible = passwordVisible,
        passwordEditedManually = passwordEditedManually, unlockedAccountKey = unlockedAccountKey,
    )
    LaunchedEffect(ui) { if ((ui as? LoginUi.NeedsMfa)?.rejectedCode == true) mfa = "" }
    val offlineCompanionGridKey = if (grid.kind == DestinationKind.LINDEN_GRID) gridKey else gridSelection.lastOnlineGridKey
    val hasOfflineData = rememberHasOfflineCompanionData(
        host, prefs, savedAccounts, offlineCompanionGridKey, name, customGrids,
        cachedFavoritesRevision, hostRecentTeleports, outfitThumbnailRevision,
    )
    val navigateStartupOverlayBack = rememberStartupOverlayBackNavigation(
        startupOverlay,
        openedDiagnosticsDirectly,
        openedFromDeveloperSettings,
        { openedDiagnosticsDirectly = false },
        { openedFromDeveloperSettings = false },
        { startupOverlay = it },
    )
    val loginOptionsSoftKeyLabel = viewerStringResource("shell_soft_key_options", "Options")
    val loginSelectSoftKeyLabel = viewerStringResource("shell_soft_key_select", "Select")
    RegisterSoftKeys(
        left = SoftKeyAction(
            label = loginOptionsSoftKeyLabel,
            onInvoke = { showAppearance = true },
        ),
        center = SoftKeyAction(
            label = loginSelectSoftKeyLabel,
            legendOnly = true,
        ),
        right = null,
    )
    if (startupOverlay != StartupOverlay.NONE) {
        FeatureSettingsHostBridge.host.LoginStartupOverlay(
            host = host,
            startupOverlay = startupOverlay,
            gridKey = gridKey,
            name = name,
            onBack = navigateStartupOverlayBack,
            onNavigateOverlay = { startupOverlay = it },
            onOpenDiagnosticsFromDev = {
                openedDiagnosticsDirectly = false
                openedFromDeveloperSettings = true
                startupOverlay = StartupOverlay.DIAGNOSTICS
            },
            onOpenMcpFromDev = {
                openedFromDeveloperSettings = true
                startupOverlay = StartupOverlay.MCP_AGENT
            },
            onConnectAndTeleport = { account, item ->
                val outcome = computeOfflineHubConnectOutcome(
                    prefs, context, customGrids, gridKey, name, password,
                    biometricAccountUnlockEnabled, unlockedAccountKey, working, ui, account, item,
                )
                if (outcome.switchingAccount) {
                    host.clearRetainedChat()
                    showDisconnectChatSheet = false
                }
                gridKey = account.gridKey
                host.selectActiveGrid(account.gridKey)
                name = account.residentName
                compactPane = CompactLoginPane.SIGN_IN
                selectedDest = item.destination
                start = item.startLocationUri
                selectedFavoriteName = outcome.selectedFavoriteName
                customStartMode = outcome.customStartMode
                customStartInput = outcome.customStartInput
                startupOverlay = StartupOverlay.NONE
                if (outcome.clearPasswordForBiometric) {
                    password = ""
                    passwordEditedManually = false
                    biometricUnlockError = null
                } else if (outcome.resolvedPassword.isNotEmpty()) {
                    password = outcome.resolvedPassword
                    passwordEditedManually = false
                }
                if (outcome.canAutoLogin) {
                    autoLoginFromOfflineHub(host, account.residentName, item.startLocationUri, outcome, rememberMe, savePassword)
                }
            },
        )
        return
    }
    val applySlurlDestination: (SlurlDestination?, Boolean) -> Unit = { dest, onlyIfGridDiffers ->
        selectedDest = dest
        dest?.let { parsed ->
            start = parsed.toStartLocationUri()
            SlurlParser.resolveGridKey(parsed.gridHost, customGrids)
                ?.takeIf { !onlyIfGridDiffers || it != gridKey }
                ?.let { resolvedKey ->
                    gridKey = resolvedKey
                    host.selectActiveGrid(resolvedKey)
                }
        }
    }
    val selectGridKey: (String) -> Unit = { selectedKey ->
        if (gridKey != selectedKey && !customStartMode && start.startsWith("uri:", ignoreCase = true)) {
            start = "last"
            selectedDest = null
            selectedFavoriteName = null
        }
        saveProfileFeedbackMessage = null
        gridKey = selectedKey
        host.selectActiveGrid(selectedKey)
    }
    val formViewState = LoginFormViewState(
        grid = grid, gridKey = gridKey, presetGrids = presetGrids, customGrids = onlineCustomGrids,
        allCustomGrids = customGrids, offlineCustomWorlds = offlineCustomWorlds,
        savedAccounts = savedAccounts, name = name, password = password, passwordVisible = passwordVisible,
        passwordOptional = passwordOptional, passwordEditedManually = passwordEditedManually,
        rememberMe = rememberMe, savePassword = savePassword, mfa = mfa, tosAccepted = tosAccepted,
        working = working, ui = ui, localGridStatus = localGridStatus,
        pendingInboundUpload = pendingInboundUpload, pendingInboundTextShare = pendingInboundTextShare,
        pendingShortcutAction = pendingShortcutAction, autoReconnectState = autoReconnectState,
        disconnectNotice = disconnectNotice, hasRetainedDisconnectChat = hasRetainedDisconnectChat,
        showDisconnectChatSheet = showDisconnectChatSheet, start = start,
        customStartMode = customStartMode, customStartInput = customStartInput, selectedDest = selectedDest,
        selectedFavoriteName = selectedFavoriteName, favoriteOptions = favoriteOptions,
        recentOptions = recentOptions, hostRecentTeleports = hostRecentTeleports, startMenu = startMenu,
        credentialManagerLoading = credentialManagerLoading,
        hasSavedPasswordForAccount = hasSavedPasswordForAccount, unlockedAccountKey = unlockedAccountKey,
        biometricAccountUnlockEnabled = biometricAccountUnlockEnabled,
        biometricUnlockError = biometricUnlockError?.asString(),
        biometricUnlockFeedback = biometricUnlockFeedback,
        biometricUnlockToken = biometricUnlockToken,
        biometricUnlockAnnounce = BiometricUnlockFeedbackPolicy.shouldAnnounce(biometricUnlockToken, biometricUnlockRestoredToken),
        saveProfileFeedbackMessage = saveProfileFeedbackMessage?.asString(),
        saveProfileFeedbackIsError = saveProfileFeedbackIsError,
        saveProfileFeedbackToken = saveProfileFeedbackToken,
        passwordFocusRequester = passwordFocusRequester,
        mfaFocusRequester = mfaFocusRequester,
        customStartFocusRequester = customStartFocusRequester,
        createAccountFocusRequester = createAccountFocusRequester,
        hasOfflineData = hasOfflineData,
        gridHealthByKey = gridHealthByKey,
        gridHealthRefreshing = gridHealthRefreshing,
    )
    val formCallbacks = LoginFormCallbacks(
        onShowDisconnectChatSheetChange = { showDisconnectChatSheet = it },
        onSelectLoginMode = { modeId ->
            val targetKey = gridSelection.resolveTargetForMode(modeId, grid, customGrids)
            if (targetKey != gridKey) selectGridKey(targetKey)
        },
        onSelectAccount = { account, selected ->
            if (!working) {
                if (!selected) {
                    host.clearRetainedChat()
                    showDisconnectChatSheet = false
                }
                saveProfileFeedbackMessage = null
                gridKey = account.gridKey
                host.selectActiveGrid(account.gridKey)
                name = account.residentName
                credentialManagerFilledAccountKey = null
                passwordEditedManually = false
                resetBiometricFeedback(BiometricUnlockResetEvent.ACCOUNT_OR_GRID_CHANGED)
                start = account.startLocation
                val sel = computeSavedAccountSelectionOutcome(prefs, context, biometricAccountUnlockEnabled, unlockedAccountKey, account)
                selectedDest = sel.selectedDest
                selectedFavoriteName = sel.selectedFavoriteName
                customStartMode = sel.customStartMode
                customStartInput = sel.customStartInput
                if (sel.requireBiometricPrompt) password = ""
            }
        },
        onSelectCustomProfile = {
            if (!working) {
                saveProfileFeedbackMessage = null
                name = ""
                password = ""
                passwordVisible = false
                passwordEditedManually = false
                mfa = ""
                unlockedAccountKey = null
                credentialManagerFilledAccountKey = null
                resetBiometricFeedback(BiometricUnlockResetEvent.ACCOUNT_OR_GRID_CHANGED)
            }
        },
        onRequestRemoveAccount = { account, accGridLabel -> pendingRemoveAccount = account to accGridLabel },
        onSelectGrid = selectGridKey,
        onEditCustomGrid = { editKey ->
            if (!working) {
                editingCustomGrid = customGrids.firstOrNull { it.key.equals(editKey, ignoreCase = true) }
            }
        },
        onDeleteCustomGrid = { deletedKey ->
            if (!working) {
                pendingDeleteGrid = customGrids.firstOrNull { it.key.equals(deletedKey, ignoreCase = true) }
            }
        },
        onRequestAddCustomGrid = { showAddGridDialog = true },
        onNameChange = {
            name = it
            saveProfileFeedbackMessage = null
        },
        onPasswordChange = {
            password = it
            passwordEditedManually = true
            credentialManagerFilledAccountKey = null
            resetBiometricFeedback(BiometricUnlockResetEvent.MANUAL_PASSWORD_EDIT)
        },
        onBeforeSubmitLogin = {
            resetBiometricFeedback(BiometricUnlockResetEvent.LOGIN_OR_RECONNECT_SUBMITTED)
        },
        onTogglePasswordVisible = { passwordVisible = !passwordVisible },
        onMfaChange = { raw -> mfa = LoginMfaUiLogic.filterMfaInput(raw) },
        onRequestCredentialManager = requestSavedCredentialManagerLogin,
        onRequestBiometricUnlock = requestSavedAccountUnlock,
        onStartMenuChange = { startMenu = it },
        onSelectPresetStart = { preset ->
            customStartMode = false
            selectedDest = null
            selectedFavoriteName = null
            start = preset
            startMenu = false
        },
        onSelectFavorite = { fav ->
            customStartMode = false
            selectedDest = fav.destination
            selectedFavoriteName = fav.title
            start = fav.startUri
            startMenu = false
        },
        onSelectRecent = { recent ->
            customStartMode = false
            selectedDest = recent.destination
            selectedFavoriteName = null
            start = recent.startUri
            startMenu = false
        },
        onSelectCustomMode = {
            customStartMode = true
            selectedFavoriteName = null
            applySlurlDestination(SlurlParser.parse(customStartInput), false)
            startMenu = false
        },
        onCustomStartInputChange = { raw ->
            customStartInput = raw
            applySlurlDestination(SlurlParser.parse(raw), true)
        },
        onApplyScannedSlurl = { dest, rawUrl ->
            customStartMode = true
            selectedFavoriteName = null
            customStartInput = dest?.toCoordinatePath() ?: rawUrl
            applySlurlDestination(dest, false)
        },
        onConfirmScannedLocalRegion = { scanned ->
            scannedCustomGridUri = scanned.loginUrl
            scannedCustomGridLabel = scanned.label ?: context.getString(ViewerResourceBridge.stringResByName("shell_local_region_default_name", "Local Region"))
            scannedCustomGridTlsFingerprint = scanned.tlsFingerprintSha256
            password = scanned.inviteCode
            passwordEditedManually = true
            showAddGridDialog = true
        },
        onRememberMeChange = { checked ->
            rememberMe = checked
            if (!checked) savePassword = false
        },
        onSavePasswordChange = { checked ->
            savePassword = checked
            if (checked) rememberMe = true
        },
        onClearSavedPassword = {
            host.clearSavedPasswordFor(grid.key, name)
            host.clearLoginFormDraft()
            hasSavedPasswordForAccount = false
            unlockedAccountKey = null
            credentialManagerFilledAccountKey = null
            biometricUnlockError = null
            password = ""
            passwordEditedManually = false
        },
        onTosAcceptedChange = { checked ->
            tosAccepted = checked
            prefs.setTosAccepted(grid.key, checked)
        },
        onSaveProfile = {
            if (!working) {
                val saved = host.saveAccountProfile(
                    grid = grid,
                    residentName = name,
                    startLocation = start,
                )
                if (saved != null) {
                    name = saved.residentName
                    saveProfileFeedbackMessage = UiText.StringResource(
                        ViewerResourceBridge.stringResByName("shell_login_save_profile_saved", "Saved profile for %1\$s on %2\$s."),
                        saved.residentName,
                        grid.label,
                    )
                    saveProfileFeedbackIsError = false
                    saveProfileFeedbackToken += 1L
                } else {
                    saveProfileFeedbackMessage = UiText.StringResource(
                        ViewerResourceBridge.stringResByName("shell_login_save_profile_name_required", "Enter a resident name before saving a profile."),
                    )
                    saveProfileFeedbackIsError = true
                    saveProfileFeedbackToken += 1L
                }
            }
        },
        onOpenOfflineHub = { startupOverlay = StartupOverlay.OFFLINE_HUB },
        onOpenOfflineBuildStudio = { startupOverlay = StartupOverlay.OFFLINE_BUILD_STUDIO },
        onRefreshGridHealth = {
            credentialScope.launch {
                val _ = host.probeAllSavedOnlineGrids(forceRefresh = true)
            }
        },
        onRequestCreateAccount = {
            if (!working && LoginRecoveryUiLogic.shouldShowCreateAccount(grid)) {
                showJoinAccountSheet = true
            }
        },
    )
    val loginFormCard: @Composable (Modifier) -> Unit = { containerMod ->
        Column(containerMod) {
            LoginFormCard(host = host, state = formViewState, callbacks = formCallbacks, modifier = Modifier.fillMaxWidth())
            FeatureSettingsHostBridge.host.LoginUpdateStatusRow(host = host)
        }
    }
    LoginResponsiveLayout(
        host = host, grid = grid, selectedDest = selectedDest, paletteKey = paletteKey,
        layoutKey = layoutKey, appLanguageTag = appLanguageTag, compactPane = compactPane,
        savedReports = savedReports, loginFormCard = loginFormCard,
        onOpenLanguagePicker = { showLanguagePicker = true },
        onOpenAppearance = { showAppearance = true },
        onOpenSettings = { startupOverlay = StartupOverlay.SETTINGS },
        onCompactPaneChange = { compactPane = it },
        onSelectSplashDestination = { dest, switchToSignIn ->
            selectedDest = dest
            customStartMode = true
            customStartInput = dest.toCoordinatePath()
            start = dest.toStartLocationUri()
            if (switchToSignIn) compactPane = CompactLoginPane.SIGN_IN
        },
        onClearSplashDestination = {
            selectedDest = null
            customStartMode = false
            customStartInput = ""
            start = "last"
        },
        onOpenCrashDiagnostics = {
            openedDiagnosticsDirectly = true
            startupOverlay = StartupOverlay.DIAGNOSTICS
        },
    )
    LoginModalDialogs(
        host = host, pendingCrash = pendingCrash, working = working, startupOverlay = startupOverlay,
        showAppearance = showAppearance, onDismissAppearance = { showAppearance = false },
        showLanguagePicker = showLanguagePicker, onDismissLanguagePicker = { showLanguagePicker = false },
        showAddGridDialog = showAddGridDialog, scannedCustomGridUri = scannedCustomGridUri,
        scannedCustomGridLabel = scannedCustomGridLabel,
        scannedCustomGridTlsFingerprint = scannedCustomGridTlsFingerprint,
        onApplyScannedInviteCode = { code ->
            password = code
            passwordEditedManually = true
        },
        onDismissAddGrid = {
            showAddGridDialog = false
            scannedCustomGridUri = ""
            scannedCustomGridLabel = ""
            scannedCustomGridTlsFingerprint = null
        },
        onAddGrid = { rawUri, nickname ->
            val added = host.addCustomGrid(rawUri, nickname)
            gridKey = added.key
            selectedDest = null
            if (start.startsWith("uri:")) start = "last"
            showAddGridDialog = false
            scannedCustomGridUri = ""
            scannedCustomGridLabel = ""
            scannedCustomGridTlsFingerprint = null
        },
        onAddGridWithTransport = { rawUri, nickname, allowCleartextCaps, allowInsecureTls ->
            val added = host.addCustomGrid(
                rawUri,
                nickname,
                allowCleartextCaps = allowCleartextCaps,
                allowInsecureTls = allowInsecureTls,
            )
            gridKey = added.key
            selectedDest = null
            if (start.startsWith("uri:")) start = "last"
            showAddGridDialog = false
            scannedCustomGridUri = ""
            scannedCustomGridLabel = ""
            scannedCustomGridTlsFingerprint = null
        },
        onAddGridWithTlsPin = { rawUri, nickname, allowCleartextCaps, allowInsecureTls, tlsFingerprintSha256 ->
            val added = host.addCustomGrid(
                rawUri,
                nickname,
                allowCleartextCaps = allowCleartextCaps,
                allowInsecureTls = allowInsecureTls,
                tlsFingerprintSha256 = tlsFingerprintSha256,
            )
            gridKey = added.key
            selectedDest = null
            if (start.startsWith("uri:")) start = "last"
            showAddGridDialog = false
            scannedCustomGridUri = ""
            scannedCustomGridLabel = ""
            scannedCustomGridTlsFingerprint = null
        },
        editingCustomGrid = editingCustomGrid,
        onDismissEditGrid = { editingCustomGrid = null },
        onUpdateCustomGrid = { existingKey, rawUri, nickname, allowCleartextCaps, allowInsecureTls ->
            val _ = host.updateCustomGrid(
                existingKey = existingKey,
                rawUri = rawUri,
                customLabel = nickname,
                allowCleartextCaps = allowCleartextCaps,
                allowInsecureTls = allowInsecureTls,
            )
            editingCustomGrid = null
        },
        onRefreshCustomGrid = { existingKey, rawUri, nickname, allowCleartextCaps, allowInsecureTls ->
            val refreshed = host.refreshCustomGrid(
                existingKey = existingKey,
                rawUri = rawUri,
                customLabel = nickname,
                allowCleartextCaps = allowCleartextCaps,
                allowInsecureTls = allowInsecureTls,
            )
            editingCustomGrid = refreshed
            refreshed
        },
        pendingRemoveAccount = pendingRemoveAccount,
        onConfirmRemoveAccount = { profile ->
            pendingRemoveAccount = null
            val updated = performSavedAccountRemoval(
                host = host,
                prefs = prefs,
                profile = profile,
                state = LoginSavedAccountFormState(
                    gridKey, name, password, passwordVisible, passwordEditedManually, mfa, start,
                    customStartMode, customStartInput, selectedFavoriteName, selectedDest,
                    unlockedAccountKey, hasSavedPasswordForAccount, biometricUnlockError?.asString(context),
                ),
            )
            name = updated.name
            password = updated.password
            passwordVisible = updated.passwordVisible
            passwordEditedManually = updated.passwordEditedManually
            mfa = updated.mfa
            start = updated.start
            customStartMode = updated.customStartMode
            customStartInput = updated.customStartInput
            selectedFavoriteName = updated.selectedFavoriteName
            selectedDest = updated.selectedDest
            unlockedAccountKey = updated.unlockedAccountKey
            hasSavedPasswordForAccount = updated.hasSavedPasswordForAccount
            if (updated.biometricUnlockError == null) {
                biometricUnlockError = null
            }
        },
        onDismissRemoveAccount = { pendingRemoveAccount = null },
        pendingDeleteGrid = pendingDeleteGrid, customGrids = customGrids, savedAccounts = savedAccounts,
        onConfirmDeleteCustomGrid = { deletedKey ->
            val (deletedWasOfflineWorld, fallbackKey) = resolveCustomGridDeletionFallback(customGrids, deletedKey)
            pendingDeleteGrid = null
            when (val result = performCustomGridDeletion(host, gridKey, deletedKey)) {
                is CustomGridDeletionResult.Deleted -> {
                    gridSelection.resetDeletedGridReferences(deletedKey)
                    if (result.deletedActiveGrid) {
                        gridKey = fallbackKey
                        if (deletedWasOfflineWorld) host.selectActiveGrid(fallbackKey)
                        selectedDest = null
                        selectedFavoriteName = null
                        if (start.startsWith("uri:", ignoreCase = true)) start = "last"
                    }
                }

                is CustomGridDeletionResult.Rejected -> {
                    saveProfileFeedbackMessage = result.message
                    saveProfileFeedbackIsError = true
                    saveProfileFeedbackToken += 1L
                }
            }
        },
        onDismissDeleteCustomGrid = { pendingDeleteGrid = null },
        showJoinAccountSheet = showJoinAccountSheet,
        joinAccountGrid = grid,
        joinAccountRegisterUrl = remember(grid) { LoginRecoveryUiLogic.registerUrl(grid) },
        onDismissJoinAccountSheet = {
            showJoinAccountSheet = false
            val _ = createAccountFocusRequester.requestFocusSafely()
        },
        onJoinAccountComplete = { joinedUsername, joinedPassword ->
            name = joinedUsername
            password = joinedPassword
            passwordEditedManually = true
            credentialManagerFilledAccountKey = null
            unlockedAccountKey = null
            saveProfileFeedbackMessage = null
            resetBiometricFeedback(BiometricUnlockResetEvent.MANUAL_PASSWORD_EDIT)
            host.clearLoginPrompt()
            showJoinAccountSheet = false
        },
    )
}

private sealed interface CustomGridDeletionResult {
    data class Deleted(val deletedActiveGrid: Boolean) : CustomGridDeletionResult

    data class Rejected(val message: UiText) : CustomGridDeletionResult
}

private fun performCustomGridDeletion(
    host: ViewerHost,
    activeGridKey: String,
    deletedKey: String,
): CustomGridDeletionResult = try {
    host.deleteCustomGrid(deletedKey)
    CustomGridDeletionResult.Deleted(
        deletedActiveGrid = activeGridKey.equals(deletedKey, ignoreCase = true),
    )
} catch (e: IllegalStateException) {
    CustomGridDeletionResult.Rejected(
        message = e.toUserFacingErrorUiText(
            fallbackResId = ViewerResourceBridge.stringResByName(
                "shell_login_delete_active_custom_grid_error",
            ),
        ),
    )
}

@Composable
private fun LoginStartupOverlayNavigationEffect(
    host: ViewerHost,
    startupOverlay: StartupOverlay,
    onNavigateToOverlay: (StartupOverlay) -> Unit,
) {
    LaunchedEffect(startupOverlay) {
        host.reportStartupOverlay(startupOverlay.name)
    }
    val mcpOverlayReq by host.pendingStartupOverlayNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(mcpOverlayReq) {
        val req = mcpOverlayReq ?: return@LaunchedEffect
        StartupOverlay.entries.firstOrNull { it.name.equals(req.second, ignoreCase = true) }?.let(onNavigateToOverlay)
        host.consumeStartupOverlayNavigation(req.first)
    }
}

@Composable
private fun LoginAutoPromptAndDeepLinkEffects(
    host: ViewerHost,
    prefs: Prefs,
    gridKey: String,
    gridKind: DestinationKind,
    savedAccountsEmpty: Boolean,
    passwordBlank: Boolean,
    working: Boolean,
    pendingLoginDest: SlurlDestination?,
    pendingHandoffGridKey: String?,
    pendingShortcutAction: PendingShortcutAction?,
    customGrids: List<Grid>,
    onRequestSavedCredentialLogin: () -> Unit,
    onApplyPendingHandoffGridKey: (String) -> Unit,
    onApplyPendingLoginDest: (resolvedGridKey: String?, dest: SlurlDestination) -> Unit,
    onApplyTeleportHomeShortcut: () -> Unit,
    onTosAcceptedLoaded: (Boolean) -> Unit,
    name: String,
    password: String,
    passwordVisible: Boolean,
    passwordEditedManually: Boolean,
    unlockedAccountKey: String?,
) {
    LaunchedEffect(savedAccountsEmpty, gridKind) {
        if (LoginCredentialPolicy.shouldAutoPromptOnLaunch(
                savedAccountsEmpty = savedAccountsEmpty,
                passwordBlank = passwordBlank,
                isWorking = working,
                isLindenGrid = gridKind == DestinationKind.LINDEN_GRID,
                alreadyAttemptedThisSession = host.credentialAutoPromptAttemptedThisSession,
                dismissedThisSession = host.credentialPromptDismissedThisSession,
            )
        ) {
            host.markCredentialAutoPromptAttempted()
            onRequestSavedCredentialLogin()
        }
    }

    LaunchedEffect(pendingLoginDest, customGrids) {
        val dest = pendingLoginDest ?: return@LaunchedEffect
        val resolvedGridKey = SlurlParser.resolveGridKey(dest.gridHost, customGrids)
        onApplyPendingLoginDest(resolvedGridKey, dest)
        host.consumePendingLoginDestination()
    }

    LaunchedEffect(pendingHandoffGridKey, customGrids) {
        val handoffGridKey = pendingHandoffGridKey?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val known = Grid.ALL.any { it.key == handoffGridKey } || customGrids.any { it.key == handoffGridKey }
        if (known && gridKey != handoffGridKey) {
            onApplyPendingHandoffGridKey(handoffGridKey)
        }
    }

    LaunchedEffect(pendingShortcutAction) {
        if (pendingShortcutAction is PendingShortcutAction.TeleportHome) {
            onApplyTeleportHomeShortcut()
        }
    }

    LaunchedEffect(gridKey) {
        onTosAcceptedLoaded(prefs.tosAccepted(gridKey))
    }

    LaunchedEffect(gridKey, name, password, passwordVisible, passwordEditedManually, unlockedAccountKey) {
        host.updateLoginFormDraft(
            accountKey = "$gridKey|$name",
            password = password,
            passwordVisible = passwordVisible,
            passwordEditedManually = passwordEditedManually,
            unlockedAccountKey = unlockedAccountKey,
        )
    }
}

@Composable
fun LoginFormCardContainer(
    modifier: Modifier = Modifier,
    headerContent: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    LoginCardShell(
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        modifier = modifier,
        headerContent = headerContent,
        formContent = content,
    )
}
