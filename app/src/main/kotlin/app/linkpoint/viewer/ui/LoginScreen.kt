package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.viewer.ui.logo.LinkpointLogo

private enum class StartupOverlay { NONE, SETTINGS, CONTROLS, DIAGNOSTICS }
private enum class CompactLoginPane { SIGN_IN, SPLASH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(host: ViewerHost) {
    val prefs = host.prefs
    val ui by host.loginUi.collectAsState()
    val paletteKey by host.palette.collectAsState()
    val layoutKey by host.layout.collectAsState()
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme

    var gridKey by rememberSaveable { mutableStateOf(prefs.gridKey) }
    val grid = remember(gridKey) { Grid.byKey(gridKey) }
    var name by rememberSaveable { mutableStateOf(prefs.rememberedName) }
    var password by remember { mutableStateOf("") }
    var rememberMe by rememberSaveable { mutableStateOf(prefs.remember) }
    var start by rememberSaveable { mutableStateOf(prefs.startLocation) }
    var customStartMode by rememberSaveable {
        mutableStateOf(prefs.startLocation.startsWith("uri:", ignoreCase = true))
    }
    var customStartInput by rememberSaveable {
        mutableStateOf(
            if (prefs.startLocation.startsWith("uri:", ignoreCase = true)) {
                SlurlParser.parse(prefs.startLocation)?.toCoordinatePath()
                    ?: prefs.startLocation.removePrefix("uri:").replace('&', '/')
            } else {
                ""
            },
        )
    }
    var selectedDest by remember {
        mutableStateOf(
            if (prefs.startLocation.startsWith("uri:", ignoreCase = true)) {
                SlurlParser.parse(prefs.startLocation)
            } else {
                null
            },
        )
    }
    val pendingLoginDest by host.pendingLoginDestination.collectAsState()
    var mfa by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var startMenu by remember { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var startupOverlay by rememberSaveable { mutableStateOf(StartupOverlay.NONE) }
    var compactPane by rememberSaveable { mutableStateOf(CompactLoginPane.SIGN_IN) }
    val working = ui is LoginUi.Working

    LaunchedEffect(pendingLoginDest) {
        val dest = pendingLoginDest ?: return@LaunchedEffect
        SlurlParser.matchKnownGridKey(dest.gridHost)?.let { gridKey = it }
        selectedDest = dest
        customStartMode = true
        customStartInput = dest.toCoordinatePath()
        start = dest.toStartLocationUri()
        compactPane = CompactLoginPane.SIGN_IN
        host.consumePendingLoginDestination()
    }

    BackHandler(enabled = startupOverlay != StartupOverlay.NONE) {
        startupOverlay = when (startupOverlay) {
            StartupOverlay.CONTROLS, StartupOverlay.DIAGNOSTICS -> StartupOverlay.SETTINGS
            StartupOverlay.SETTINGS -> StartupOverlay.NONE
            StartupOverlay.NONE -> StartupOverlay.NONE
        }
    }

    if (startupOverlay != StartupOverlay.NONE) {
        val overlayTitle = when (startupOverlay) {
            StartupOverlay.SETTINGS -> "Settings & Appearance"
            StartupOverlay.CONTROLS -> "Controls & Keybindings"
            StartupOverlay.DIAGNOSTICS -> "Diagnostics & Bug Reports"
            StartupOverlay.NONE -> ""
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.background)
                .systemBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        startupOverlay = if (startupOverlay == StartupOverlay.SETTINGS) StartupOverlay.NONE else StartupOverlay.SETTINGS
                    },
                    modifier = Modifier.testTag("startup_settings_back"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(overlayTitle, style = MaterialTheme.typography.titleMedium)
            }
            HorizontalDivider(color = cs.outlineVariant)
            when (startupOverlay) {
                StartupOverlay.SETTINGS -> SettingsScreen(
                    host = host,
                    onOpenControls = { startupOverlay = StartupOverlay.CONTROLS },
                    onOpenBugReports = { startupOverlay = StartupOverlay.DIAGNOSTICS },
                )
                StartupOverlay.CONTROLS -> ControlsSettingsScreen(host)
                StartupOverlay.DIAGNOSTICS -> DiagnosticsAndBugReportsContent(host)
                StartupOverlay.NONE -> Unit
            }
        }
        return
    }

    val loginFormCard: @Composable (Modifier) -> Unit = { containerMod ->
        val formContent: @Composable ColumnScope.() -> Unit = {
            val brandHeader = if (layout.uppercaseHeaders) "LINKPOINT" else "Linkpoint"
            when (layout.navChrome) {
                NavChrome.LCARS_SPLIT_FRAME -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(20.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            Modifier
                                .width(56.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 4.dp))
                                .background(cs.primary),
                        )
                        Box(Modifier.weight(1f).fillMaxHeight().background(cs.secondary))
                        Box(
                            Modifier
                                .width(30.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp))
                                .background(cs.tertiary),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                NavChrome.BOTTOM_EDITORIAL -> {
                    HorizontalDivider(thickness = 2.dp, color = cs.onBackground)
                    Spacer(Modifier.height(2.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant)
                    Spacer(Modifier.height(8.dp))
                }
                NavChrome.BOTTOM_TERMINAL -> {
                    Text(
                        text = "// GRID AUTHENTICATION TERMINAL",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                }
                else -> Unit
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                LinkpointLogo(modifier = Modifier.size(78.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = brandHeader,
                        style = MaterialTheme.typography.headlineMedium,
                        color = cs.primary,
                    )
                    Text(
                        text = ViewerIdentity.IDENTITY,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            ExposedDropdownMenuBox(expanded = menu, onExpandedChange = { menu = it }) {
                OutlinedTextField(
                    value = grid.label,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Grid") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(menu) },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                        .testTag("login_grid_selector"),
                )
                ExposedDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    for (g in (if (app.linkpoint.viewer.BuildConfig.DEBUG) Grid.ALL + Grid.MOCK else Grid.ALL)) {
                        DropdownMenuItem(
                            text = { Text(g.label) },
                            onClick = { gridKey = g.key; menu = false },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Avatar name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("login_name_input"),
                enabled = !working,
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                enabled = !working,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("login_password_input"),
            )
            if (ui is LoginUi.NeedsMfa) {
                Text((ui as LoginUi.NeedsMfa).message, color = cs.tertiary)
                OutlinedTextField(
                    value = mfa,
                    onValueChange = { mfa = it },
                    label = { Text("Authenticator code") },
                    singleLine = true,
                    enabled = !working,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("login_mfa_input"),
                )
            }
            val startLabel = when {
                customStartMode && selectedDest != null -> selectedDest!!.toDisplayLabel()
                customStartMode -> "Custom region or SLurl"
                selectedDest != null -> selectedDest!!.toDisplayLabel()
                start == "home" -> "Home"
                start.startsWith("uri:", ignoreCase = true) -> "Region: " + start.removePrefix("uri:").replace("&", " ")
                else -> "Last location"
            }
            ExposedDropdownMenuBox(expanded = startMenu, onExpandedChange = { startMenu = it }) {
                OutlinedTextField(
                    value = startLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Start at") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(startMenu) },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                        .testTag("login_start_selector"),
                )
                ExposedDropdownMenu(expanded = startMenu, onDismissRequest = { startMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Last location") },
                        onClick = {
                            customStartMode = false
                            selectedDest = null
                            start = "last"
                            startMenu = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Home") },
                        onClick = {
                            customStartMode = false
                            selectedDest = null
                            start = "home"
                            startMenu = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Custom region or SLurl…") },
                        onClick = {
                            customStartMode = true
                            val parsed = SlurlParser.parse(customStartInput)
                            selectedDest = parsed
                            if (parsed != null) {
                                start = parsed.toStartLocationUri()
                                SlurlParser.matchKnownGridKey(parsed.gridHost)?.let { gridKey = it }
                            }
                            startMenu = false
                        },
                    )
                }
            }
            if (customStartMode) {
                OutlinedTextField(
                    value = customStartInput,
                    onValueChange = { raw ->
                        customStartInput = raw
                        val parsed = SlurlParser.parse(raw)
                        selectedDest = parsed
                        if (parsed != null) {
                            start = parsed.toStartLocationUri()
                            SlurlParser.matchKnownGridKey(parsed.gridHost)?.let { gridKey = it }
                        }
                    },
                    label = { Text("Region, Region/x/y/z, or SLurl") },
                    placeholder = { Text("Ahern/128/128/30 or secondlife://…") },
                    singleLine = true,
                    enabled = !working,
                    isError = customStartInput.isNotBlank() && selectedDest == null,
                    supportingText = {
                        when {
                            customStartInput.isNotBlank() && selectedDest == null ->
                                Text("Enter a valid region name, Region/x/y/z, or SLurl")
                            selectedDest != null ->
                                Text("Destination: ${selectedDest!!.toDisplayLabel()}")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("login_custom_start_input"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(rememberMe, { rememberMe = it })
                Text("Remember my name on this device", style = MaterialTheme.typography.bodyMedium)
            }
            when (val u = ui) {
                is LoginUi.Failed -> Text(u.message, color = cs.error)
                else -> Unit
            }
            Button(
                onClick = { host.login(grid, name, password, rememberMe, start, mfa) },
                enabled = !working && name.isNotBlank() && password.isNotEmpty() && (!customStartMode || selectedDest != null),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("login_submit_button"),
            ) {
                if (working) {
                    CrystalLoader(modifier = Modifier.size(18.dp), variant = CrystalLoaderVariant.Inline)
                } else {
                    Text(if (layout.uppercaseHeaders) "LOG IN" else "Log in")
                }
            }
            Text(
                "Passwords are sent only to the grid's login service and are never stored.",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }

        when (layout.navChrome) {
            NavChrome.TOP_PIVOT -> {
                Column(
                    modifier = containerMod.padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = formContent,
                )
            }
            NavChrome.LEFT_RAIL -> {
                Row(modifier = containerMod.height(IntrinsicSize.Min)) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(cs.primary),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = formContent,
                    )
                }
            }
            else -> {
                Surface(
                    modifier = containerMod,
                    shape = MaterialTheme.shapes.medium,
                    color = cs.surface,
                    contentColor = cs.onSurface,
                    border = if (layout.borderWidth > 0.dp) BorderStroke(layout.borderWidth, cs.outlineVariant) else null,
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = formContent,
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .systemBarsPadding()
            .imePadding(),
    ) {
        val wideLayout = maxWidth >= 860.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Startup top bar: Appearance switcher + full Settings access right before login
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = if (wideLayout) 1100.dp else 540.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { showAppearance = true },
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_appearance_button"),
                ) {
                    Icon(Icons.Filled.Palette, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${LayoutPacks.byKey(layoutKey).name} · ${Palettes.byKey(paletteKey).name}",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalButton(
                    onClick = { startupOverlay = StartupOverlay.SETTINGS },
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("login_settings_button"),
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Settings", style = MaterialTheme.typography.labelMedium)
                }
            }

            Spacer(Modifier.height(12.dp))

            if (wideLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 1100.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    loginFormCard(Modifier.weight(0.95f))
                    GridSplashPanel(
                        host = host,
                        grid = grid,
                        selectedDestination = selectedDest,
                        onSelectDestination = { dest ->
                            selectedDest = dest
                            customStartMode = true
                            customStartInput = dest.toCoordinatePath()
                            start = dest.toStartLocationUri()
                        },
                        onClearDestination = {
                            selectedDest = null
                            customStartMode = false
                            customStartInput = ""
                            start = "last"
                        },
                        modifier = Modifier.weight(1.05f),
                    )
                }
            } else {
                // Compact phones: clean switch between Sign In and live Grid Splash / Destinations
                Row(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedHudChip(
                        label = "Sign In",
                        icon = Icons.Filled.Login,
                        active = compactPane == CompactLoginPane.SIGN_IN,
                        onClick = { compactPane = CompactLoginPane.SIGN_IN },
                        modifier = Modifier.weight(1f).testTag("login_pane_signin"),
                    )
                    ThemedHudChip(
                        label = "Splash & Destinations",
                        icon = Icons.Filled.Explore,
                        active = compactPane == CompactLoginPane.SPLASH,
                        accent = cs.secondary,
                        onClick = { compactPane = CompactLoginPane.SPLASH },
                        modifier = Modifier.weight(1f).testTag("login_pane_splash"),
                    )
                }
                Spacer(Modifier.height(10.dp))

                if (compactPane == CompactLoginPane.SIGN_IN) {
                    loginFormCard(Modifier.fillMaxWidth().widthIn(max = 520.dp))
                } else {
                    GridSplashPanel(
                        host = host,
                        grid = grid,
                        selectedDestination = selectedDest,
                        onSelectDestination = { dest ->
                            selectedDest = dest
                            customStartMode = true
                            customStartInput = dest.toCoordinatePath()
                            start = dest.toStartLocationUri()
                            compactPane = CompactLoginPane.SIGN_IN
                        },
                        onClearDestination = {
                            selectedDest = null
                            customStartMode = false
                            customStartInput = ""
                            start = "last"
                        },
                        modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
                    )
                }
            }
        }
    }

    if (showAppearance) {
        AppearanceBottomSheet(host = host, onDismiss = { showAppearance = false })
    }
}
