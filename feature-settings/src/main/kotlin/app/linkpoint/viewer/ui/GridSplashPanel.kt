package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridLiveErrorKind
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.GridLiveStatusKind
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.data.PreferredBrowserBehavior
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.WorldTextInputFocusViewBinding
import app.linkpoint.viewer.ui.components.applyThemedWebViewSurface
import app.linkpoint.viewer.ui.components.attachWorldTextInputFocusLease
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.resolveTabletModalBounds
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayInputStream
import java.net.URI
import app.linkpoint.feature.settings.R as FeatureSettingsR

enum class GridSplashTab(val label: String, @param:StringRes val labelRes: Int) {
    SPLASH("Splash", labelRes = FeatureSettingsR.string.enum_grid_splash_tab_splash),
    DESTINATIONS("Destinations", labelRes = ViewerResourceBridge.stringResByName("enum_grid_splash_tab_destinations", "Destinations")),
    INFO("Grid Info", labelRes = FeatureSettingsR.string.enum_grid_splash_tab_info),
}

/** Returns true when a WebView navigation target must be blocked (anything other than a valid public `https://` URL). */
fun shouldBlockSplashNavigation(target: String): Boolean = LoginClient.sanitizeOptionalHttpsUrl(target).isEmpty()

/**
 * Validates a WebView request URL on a background I/O thread (inside `shouldInterceptRequest`),
 * rejecting non-HTTPS URLs, non-public literals, DNS resolution failures, and any host resolving
 * to a non-public IP address under [endpointPolicy].
 */
fun shouldBlockSplashSubresource(
    url: String?,
    endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
): Boolean {
    val sanitized = url?.let { LoginClient.sanitizeOptionalHttpsUrl(it) }.orEmpty()
    if (sanitized.isEmpty()) return true
    val host = runCatching { URI(sanitized).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return true
    return try {
        val _ = endpointPolicy.resolveAndValidate(host, allowTrustedGridPrivateProxy = true)
        false
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }
}

/**
 * Returns an empty HTTP 403 [WebResourceResponse] when [url] is blocked by the public-only SSRF
 * policy, or `null` to allow WebView to load the request normally.
 */
fun interceptSplashWebViewRequest(
    url: String?,
    endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
): WebResourceResponse? {
    if (!shouldBlockSplashSubresource(url, endpointPolicy)) return null
    return WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )
}

/** Shared live-grid status loader state for both login splash and in-session Help & Grid Status. */
data class GridLiveInfoState(
    val info: GridLiveInfo?,
    val error: String?,
    val loading: Boolean,
    val refreshNonce: Int,
    val onRefresh: () -> Unit,
)

@Composable
fun rememberGridLiveInfoState(
    host: ViewerHost,
    grid: Grid,
): GridLiveInfoState {
    val context = LocalContext.current
    var liveInfo by remember(grid.key) { mutableStateOf<GridLiveInfo?>(null) }
    var infoError by remember(grid.key) { mutableStateOf<String?>(null) }
    var loadingInfo by remember(grid.key) { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(grid.key, refreshNonce) {
        if (grid.kind == DestinationKind.LINKPOINT_WORLD) {
            liveInfo = null
            infoError = null
            loadingInfo = false
            return@LaunchedEffect
        }
        loadingInfo = true
        infoError = null
        try {
            liveInfo = host.fetchGridLiveInfo(grid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            liveInfo = null
            infoError = e.toUserFacingError(
                context = context,
                fallbackResId = FeatureSettingsR.string.shell_grid_splash_live_status_load_failed,
                logTag = "GridSplashPanel",
            )
        } finally {
            loadingInfo = false
        }
    }

    return GridLiveInfoState(
        info = liveInfo,
        error = infoError,
        loading = loadingInfo,
        refreshNonce = refreshNonce,
        onRefresh = { refreshNonce++ },
    )
}

/** Localized viewer-authored status text; server descriptions pass through verbatim. */
@Composable
fun localizedGridStatusDescription(info: GridLiveInfo?): String? = when (info?.statusKind) {
    null -> null
    GridLiveStatusKind.SERVER -> info.statusDescription.ifBlank { null }
    GridLiveStatusKind.CUSTOM_LOCAL -> stringResource(FeatureSettingsR.string.shell_grid_splash_status_custom_local)
    GridLiveStatusKind.OPENSIM_REACHABLE -> stringResource(FeatureSettingsR.string.shell_grid_splash_status_opensim_reachable)
    GridLiveStatusKind.STATUS_RECEIVED -> stringResource(FeatureSettingsR.string.shell_grid_splash_status_received)
}

/** Localized viewer-authored error text; raw exception/server detail passes through verbatim. */
@Composable
fun localizedGridError(info: GridLiveInfo?): String? = when (val kind = info?.errorKind) {
    null -> info?.error
    is GridLiveErrorKind.InfoHttp -> stringResource(FeatureSettingsR.string.shell_grid_splash_error_info_http, kind.statusCode)
    is GridLiveErrorKind.StatusHttp -> stringResource(FeatureSettingsR.string.shell_grid_splash_error_status_http, kind.statusCode)
    GridLiveErrorKind.InfoUnreachable -> stringResource(FeatureSettingsR.string.shell_grid_splash_error_info_unreachable)
    GridLiveErrorKind.StatusUnreachable -> stringResource(FeatureSettingsR.string.shell_grid_splash_error_status_unreachable)
}

/**
 * Theme-matched startup Grid Splash, Destinations Guide & live Grid Info panel.
 * Tapping any `secondlife://`, `maps.secondlife.com/secondlife/`, or `hop://` SLurl inside
 * the Splash or Destinations guide calls [onSelectDestination] so Login's "Start at" location
 * automatically locks onto that region and coordinates.
 */
@Composable
fun GridSplashPanel(
    host: ViewerHost,
    grid: Grid,
    selectedDestination: SlurlDestination?,
    onSelectDestination: (SlurlDestination) -> Unit,
    onClearDestination: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by rememberSaveable { mutableStateOf(GridSplashTab.SPLASH) }
    var openWebDialogTab by rememberSaveable { mutableStateOf<GridSplashTab?>(null) }
    val liveState = rememberGridLiveInfoState(host = host, grid = grid)
    val liveInfo = liveState.info
    val infoError = liveState.error
    val loadingInfo = liveState.loading
    val refreshNonce = liveState.refreshNonce
    val cs = MaterialTheme.colorScheme

    val splashTargetUrl = remember(grid, liveInfo) {
        selectHttpsSplashUrl(liveInfo?.welcomeUrl, grid.splashUrl, grid.destinationsUrl)
    }
    val destinationsTargetUrl = remember(grid) {
        selectHttpsSplashUrl(grid.destinationsUrl, grid.splashUrl)
    }

    ThemedToolPanel(
        title = grid.label,
        subtitle = localizedGridStatusDescription(liveInfo) ?: stringResource(
            if (infoError != null) FeatureSettingsR.string.shell_grid_splash_live_status_unavailable else FeatureSettingsR.string.shell_grid_splash_subtitle,
        ),
        modifier = modifier.testTag("grid_splash_panel"),
        headerActions = {
            ThemedIconButton(
                onClick = liveState.onRefresh,
                modifier = Modifier.testTag("grid_splash_refresh").minimumInteractiveComponentSize(),
            ) {
                Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(FeatureSettingsR.string.shell_grid_splash_refresh_info_cd), modifier = Modifier.size(18.dp))
            }
        },
    ) {
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = GridSplashTab.SPLASH,
                    label = stringResource(GridSplashTab.SPLASH.labelRes),
                    icon = LinkpointIcons.World.PublicGlobe,
                    testTag = "grid_splash_tab_splash",
                ),
                ThemedSegmentedOption(
                    value = GridSplashTab.DESTINATIONS,
                    label = stringResource(GridSplashTab.DESTINATIONS.labelRes),
                    icon = LinkpointIcons.World.Compass,
                    testTag = "grid_splash_tab_destinations",
                ),
                ThemedSegmentedOption(
                    value = GridSplashTab.INFO,
                    label = stringResource(GridSplashTab.INFO.labelRes),
                    icon = LinkpointIcons.Status.Info,
                    testTag = "grid_splash_tab_info",
                ),
            ),
            selectedValue = activeTab,
            onSelect = { activeTab = it },
            compact = true,
        )

        if (selectedDestination != null) {
            ThemedInlineStatusBanner(
                title = stringResource(FeatureSettingsR.string.shell_grid_splash_start_destination_selected),
                titleStyle = MaterialTheme.typography.labelSmall,
                message = selectedDestination.toDisplayLabel(),
                messageMaxLines = 1,
                tone = StatusBadgeTone.PRIMARY,
                icon = null,
                liveRegionMode = LiveRegionMode.Polite,
                trailingAction = {
                    ThemedButton(
                        onClick = onClearDestination,
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(FeatureSettingsR.string.shell_bug_report_clear))
                    }
                },
            )
        }

        when (activeTab) {
            GridSplashTab.SPLASH -> {
                if (splashTargetUrl.isBlank()) {
                    Text(
                        stringResource(FeatureSettingsR.string.shell_grid_splash_this_grid_does_not_publish),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        suppressTopRule = selectedDestination == null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grid_splash_card"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.cardPadding,
                                ),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Text(
                                stringResource(FeatureSettingsR.string.shell_grid_splash_tap_any_destination_or_slurl),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                            Text(
                                text = splashTargetUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            ThemedButton(
                                onClick = { openWebDialogTab = GridSplashTab.SPLASH },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("grid_splash_open_button"),
                            ) {
                                Icon(LinkpointIcons.Action.OpenExternal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                Text(stringResource(FeatureSettingsR.string.shell_grid_splash_open_splash_page))
                            }
                        }
                    }
                }
            }

            GridSplashTab.DESTINATIONS -> {
                if (destinationsTargetUrl.isBlank()) {
                    Text(
                        stringResource(FeatureSettingsR.string.shell_grid_splash_no_destinations_guide_url_is, grid.label),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        suppressTopRule = selectedDestination == null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grid_destinations_card"),
                    ) {
                        val frostedCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.cardPadding,
                                ),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Text(
                                stringResource(FeatureSettingsR.string.shell_grid_splash_tap_visit_this_location_or),
                                style = MaterialTheme.typography.bodySmall,
                                color = frostedCs.onSurfaceVariant,
                            )
                            Text(
                                text = destinationsTargetUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = frostedCs.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            ThemedButton(
                                onClick = { openWebDialogTab = GridSplashTab.DESTINATIONS },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("grid_destinations_open_button"),
                            ) {
                                Icon(LinkpointIcons.Action.OpenExternal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                Text(stringResource(FeatureSettingsR.string.shell_grid_splash_open_destinations_guide))
                            }
                        }
                    }
                }
            }

            GridSplashTab.INFO -> {
                GridInfoDetails(
                    grid = grid,
                    info = liveInfo,
                    error = infoError,
                    loading = loadingInfo,
                    onRefresh = liveState.onRefresh,
                )
            }
        }
    }

    openWebDialogTab?.let { dialogTab ->
        val targetUrl = if (dialogTab == GridSplashTab.SPLASH) splashTargetUrl else destinationsTargetUrl
        val dialogTitle = if (dialogTab == GridSplashTab.SPLASH) "${grid.label} · Splash" else "${grid.label} · Destinations"
        val webTag = if (dialogTab == GridSplashTab.SPLASH) "grid_splash_webview" else "grid_destinations_webview"
        val reloadPrefix = if (dialogTab == GridSplashTab.SPLASH) "splash" else "dest"
        val webViewDescription = if (dialogTab == GridSplashTab.SPLASH) {
            stringResource(FeatureSettingsR.string.shell_grid_splash_webview_cd, grid.label)
        } else {
            viewerStringResource("shell_grid_destinations_webview_cd", "%1\$s destinations guide", grid.label)
        }
        val webController = rememberSlurlWebViewController()
        val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
        val density = LocalDensity.current
        val containerSize = LocalWindowInfo.current.containerSize
        val windowWidthDp = with(density) { containerSize.width.toDp() }
        val windowHeightDp = with(density) { containerSize.height.toDp() }
        val tabletMaxHeightDp = if (windowHeightDp > 0.dp) {
            (windowHeightDp * 0.85f).coerceAtMost(760.dp)
        } else {
            760.dp
        }
        AccessibleModalOverlayHost(
            paneTitle = dialogTitle,
            onDismiss = { openWebDialogTab = null },
            onBackOverride = {
                if (webController.canGoBack) {
                    webController.goBack()
                    true
                } else {
                    false
                }
            },
            overlayTestTag = "grid_splash_web_dialog_overlay",
            scrimTestTag = "grid_splash_web_dialog_scrim",
        ) { headerFocusRequester, dismissOverlay ->
            val activePane = LocalHingeSafeModalPaneMetrics.current
            val bounds = resolveTabletModalBounds(
                windowWidthDp = windowWidthDp,
                windowHeightDp = windowHeightDp,
                safePaneWidthDp = if (activePane?.isConstrained == true) activePane.paneWidthDp else Dp.Unspecified,
                safePaneHeightDp = if (activePane?.isConstrained == true) activePane.paneHeightDp else Dp.Unspecified,
                tabletMaxWidthDp = 720.dp,
                desktopMaxWidthDp = 840.dp,
                tabletMaxHeightDp = tabletMaxHeightDp,
                phoneMaxHeightDp = Dp.Unspecified,
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeAreaChromePadding()
                    .imePadding()
                    .padding(if (bounds.isBoundedTabletModal) LocalLinkpointDensity.current.controlHorizontalPadding else LocalLinkpointDensity.current.cardPadding),
                contentAlignment = Alignment.Center,
            ) {
                ThemedToolPanel(
                    title = dialogTitle,
                    subtitle = stringResource(FeatureSettingsR.string.shell_grid_splash_web_dialog_subtitle),
                    onClose = dismissOverlay,
                    headerFocusRequester = headerFocusRequester,
                    fillHeight = true,
                    applyReadingMeasure = false,
                    headerActions = {
                        ThemedIconButton(
                            onClick = { webController.goBack() },
                            enabled = webController.canGoBack,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("grid_splash_webview_back"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.Back,
                                contentDescription = viewerStringResource("shell_slurl_webview_back_cd", "Go back to previous page"),
                            )
                        }
                    },
                    modifier = Modifier
                        .then(if (bounds.maxWidth != Dp.Unspecified) Modifier.widthIn(max = bounds.maxWidth) else Modifier)
                        .then(if (bounds.maxHeight != Dp.Unspecified) Modifier.heightIn(max = bounds.maxHeight) else Modifier)
                        .fillMaxSize()
                        .semantics { isTraversalGroup = true }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                                }
                            }
                        }
                        .testTag("grid_splash_web_dialog"),
                ) {
                    val preferredBrowserBehavior by host.preferredBrowserBehavior.collectAsStateWithLifecycle()
                    SlurlWebView(
                        url = targetUrl,
                        reloadKey = "${grid.key}:$reloadPrefix:$refreshNonce",
                        gridCacheKey = GridCacheKey.fromGrid(grid),
                        webViewStorage = host.webViewStorage,
                        audioFocusCoordinator = host.audioFocusCoordinator,
                        controller = webController,
                        contentDescription = webViewDescription,
                        appLanguageTag = appLanguageTag,
                        onSlurlSelected = { dest ->
                            onSelectDestination(dest)
                            dismissOverlay()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag(webTag),
                        preferredBrowserBehavior = preferredBrowserBehavior,
                        activeGridHost = ExternalWebLinkDispatcher.extractGridHost(grid),
                    )
                }
            }
        }
    }
}

@Composable
fun GridInfoDetails(
    grid: Grid,
    info: GridLiveInfo?,
    error: String?,
    loading: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    showSectionTitle: Boolean = true,
    showEndpoints: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        if (loading) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(FeatureSettingsR.string.shell_grid_splash_querying_live_grid_status),
                contentPadding = PaddingValues(),
                modifier = Modifier.testTag("grid_info_loading_state"),
            )
        }
        if (showSectionTitle) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.shell_help_live_grid_status_title))
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(Modifier.padding(LocalLinkpointDensity.current.listSpacing), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                Text(
                    text = info?.gridName ?: grid.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.primary,
                )
                val localizedStatus = localizedGridStatusDescription(info)
                val statusText = when {
                    localizedStatus != null -> localizedStatus
                    loading -> stringResource(FeatureSettingsR.string.shell_grid_splash_checking)
                    error != null -> stringResource(FeatureSettingsR.string.shell_grid_splash_unavailable)
                    else -> "—"
                }
                val statusColor = when {
                    info?.statusIndicator == "none" -> contentCs.primary
                    info?.statusIndicator in setOf("minor", "major", "critical") -> contentCs.error
                    error != null && !loading -> contentCs.error
                    else -> contentCs.onSurfaceVariant
                }
                Text(viewerStringResource("shell_grid_splash_status", "Status: %1\$s", statusText), style = MaterialTheme.typography.bodySmall, color = statusColor)
                val splashError = localizedGridError(info)
                if (!splashError.isNullOrBlank()) {
                    Text(
                        viewerStringResource("shell_grid_splash_note", "Note: %1\$s", splashError),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
        }

        if (error != null && !loading) {
            ThemedInlineStatusBanner(
                message = error,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.Warning,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("grid_info_error"),
                bottomAction = {
                    ThemedButton(
                        onClick = onRefresh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_info_retry"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("action_retry", "Retry"))
                    }
                },
            )
        }

        if (!info?.activeIncidents.isNullOrEmpty()) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.shell_help_active_incidents_title))
            for (incident in info.activeIncidents) {
                ThemedInlineStatusBanner(
                    message = incident,
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.Warning,
                    liveRegionMode = LiveRegionMode.Polite,
                )
            }
        }

        if (showEndpoints) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.shell_grid_splash_endpoints))
            val endpointLinks = resolveGridSplashEndpointLinks(grid = grid, info = info)
            val splashUrl = endpointLinks.splashUrl
            val destinationsUrl = endpointLinks.destinationsUrl
            val helpUrl = endpointLinks.helpUrl
            val registerUrl = endpointLinks.registerUrl
            val passwordUrl = endpointLinks.passwordUrl

            InfoKeyValue(stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_login_uri), grid.loginUrl)
            if (splashUrl.isNotEmpty()) {
                InfoLinkRow(stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_splash_url), splashUrl, modifier = Modifier.testTag("grid_info_splash_link"))
            } else {
                InfoKeyValue(stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_splash_url), "—")
            }
            if (destinationsUrl.isNotEmpty()) {
                InfoLinkRow(stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_destinations), destinationsUrl, modifier = Modifier.testTag("grid_info_destinations_link"))
            } else {
                InfoKeyValue(stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_destinations), "—")
            }
            if (helpUrl.isNotEmpty()) {
                InfoLinkRow(
                    label = stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_help),
                    url = helpUrl,
                    modifier = Modifier.testTag("grid_info_help_link"),
                )
            }
            if (registerUrl.isNotEmpty()) {
                InfoLinkRow(
                    label = stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_sign_up),
                    url = registerUrl,
                    modifier = Modifier.testTag("grid_info_register_link"),
                )
            }
            if (passwordUrl.isNotEmpty()) {
                InfoLinkRow(
                    label = stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_reset_password),
                    url = passwordUrl,
                    modifier = Modifier.testTag("grid_info_password_link"),
                )
            }
        }

        ThemedButton(
            onClick = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grid_info_refresh_btn"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(FeatureSettingsR.string.shell_grid_splash_refresh_live_grid_info))
        }
    }
}

data class GridSplashEndpointLinks(
    val splashUrl: String,
    val destinationsUrl: String,
    val helpUrl: String,
    val registerUrl: String,
    val passwordUrl: String,
)

fun resolveGridSplashEndpointLinks(
    grid: Grid,
    info: GridLiveInfo? = null,
): GridSplashEndpointLinks {
    val allowCleartext = grid.allowCleartextCaps
    return GridSplashEndpointLinks(
        splashUrl = LoginClient.sanitizeOptionalHttpUrl(info?.welcomeUrl.orEmpty())
            .ifBlank { LoginClient.sanitizeOptionalHttpUrl(grid.splashUrl) },
        destinationsUrl = LoginClient.sanitizeOptionalHttpUrl(grid.destinationsUrl),
        helpUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(info?.helpUrl.orEmpty(), allowCleartext = allowCleartext)
            .ifBlank { LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.helpUrl, allowCleartext = allowCleartext) },
        registerUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(info?.registerUrl.orEmpty(), allowCleartext = allowCleartext)
            .ifBlank { LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.registerUrl, allowCleartext = allowCleartext) },
        passwordUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(info?.passwordUrl.orEmpty(), allowCleartext = allowCleartext)
            .ifBlank { LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.passwordUrl, allowCleartext = allowCleartext) },
    )
}

@Composable
private fun InfoKeyValue(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun InfoLinkRow(
    label: String,
    url: String,
    modifier: Modifier = Modifier,
    showExternalIcon: Boolean = false,
) {
    val safeUrl = LoginClient.sanitizeOptionalHttpUrl(url)
    if (safeUrl.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    val rowInteractionSource = remember { MutableInteractionSource() }
    val rowShape = LocalLinkpointLook.current.tileShape
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(rowShape)
            .themedInteractiveState(
                interactionSource = rowInteractionSource,
                shape = rowShape,
            )
            .audioClickable(
                interactionSource = rowInteractionSource,
                indication = LocalIndication.current,
                role = Role.Button,
            ) {
                val _ = runCatching { uriHandler.openUri(safeUrl) }
            }
            .padding(vertical = LocalLinkpointDensity.current.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = safeUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showExternalIcon) {
            Icon(
                imageVector = LinkpointIcons.Action.OpenExternal,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun SlurlWebViewErrorFallback(
    errorMessage: String,
    url: String,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenInBrowser: (() -> Unit)? = null,
    preferredBrowserBehavior: PreferredBrowserBehavior = PreferredBrowserBehavior.DEFAULT,
    activeGridHost: String? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var browserLaunchError by remember(url, errorMessage) { mutableStateOf<String?>(null) }
    var linkCopied by remember(url, errorMessage) { mutableStateOf(false) }

    ThemedSurface(
        modifier = modifier,
        role = ThemedSurfaceRole.PANEL,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll()
                .padding(LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .linkpointAssertiveAlert()
                    .testTag("slurl_webview_error_alert"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
            ) {
                ThemedButton(
                    onClick = onReload,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("slurl_webview_error_reload"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_grid_splash_reload))
                }
                ThemedButton(
                    onClick = {
                        if (onOpenInBrowser != null) {
                            onOpenInBrowser()
                        } else {
                            browserLaunchError = null
                            linkCopied = false
                            val _ = ExternalWebLinkDispatcher.openUrl(
                                context = context,
                                rawUrl = url,
                                behavior = preferredBrowserBehavior,
                                activeGridHost = activeGridHost,
                            ).onFailure { err ->
                                if (err is CancellationException) throw err
                                browserLaunchError = when (err) {
                                    is ActivityNotFoundException ->
                                        context.getString(ViewerResourceBridge.stringResByName("world_shared_media_error_no_browser", "No browser app is available to open this link."))

                                    else -> err.toUserFacingError(
                                        context = context,
                                        fallbackResId = ViewerResourceBridge.stringResByName("shell_grid_splash_open_link_failed", "Could not open link in an external browser."),
                                        logTag = "GridSplashPanel",
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("slurl_webview_error_open_browser"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_grid_splash_open_in_browser))
                }
            }
            browserLaunchError?.let { errMsg ->
                Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                ThemedInlineStatusBanner(
                    message = errMsg,
                    tone = StatusBadgeTone.ERROR,
                    icon = null,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("slurl_webview_browser_error"),
                    bottomAction = {
                        ThemedButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText(context.getString(FeatureSettingsR.string.shell_grid_splash_link_clipboard_label), url))
                                linkCopied = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("slurl_webview_copy_link"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(if (linkCopied) ViewerResourceBridge.stringResByName("shell_action_link_copied", "Link Copied") else ViewerResourceBridge.stringResByName("shell_action_copy_link", "Copy Link")))
                        }
                    },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SlurlWebView(
    url: String,
    reloadKey: String,
    onSlurlSelected: (SlurlDestination) -> Unit,
    modifier: Modifier = Modifier,
    gridCacheKey: String = GridCacheKey.DEFAULT,
    webViewStorage: GridWebViewStorageManager? = null,
    audioFocusCoordinator: AppAudioFocusCoordinator? = null,
    controller: SlurlWebViewController = rememberSlurlWebViewController(),
    contentDescription: String? = null,
    appLanguageTag: String = "",
    preferredBrowserBehavior: PreferredBrowserBehavior = PreferredBrowserBehavior.DEFAULT,
    activeGridHost: String? = null,
) {
    val context = LocalContext.current
    val worldInput = LocalWorldInputController.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = !LocalLinkpoint.current.isLight
    val latestCallback by rememberUpdatedState(onSlurlSelected)
    val resolvedContentDescription = contentDescription?.takeIf { it.isNotBlank() }
        ?: stringResource(FeatureSettingsR.string.shell_slurl_webview_default_cd)
    var lastLoaded by remember(gridCacheKey) { mutableStateOf("") }
    var retryCount by remember(reloadKey, url, gridCacheKey, appLanguageTag) { mutableIntStateOf(0) }
    var crashOrErrorMessage by remember(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) { mutableStateOf<String?>(null) }
    var webViewRef by remember(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) { mutableStateOf<WebView?>(null) }
    var focusLeaseBinding by remember(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) {
        mutableStateOf<WorldTextInputFocusViewBinding?>(null)
    }
    var boundWorldInput by remember(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) {
        mutableStateOf<TextInputFocusController?>(null)
    }
    var isAudioPlaybackActive by remember(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) { mutableStateOf(true) }

    val effectiveMuted = FeatureSettingsHostBridge.host.bindWebViewOverlayAudio(
        webView = webViewRef,
        isPlaybackActive = isAudioPlaybackActive && crashOrErrorMessage == null,
        isUserMuted = false,
        audioFocusCoordinator = audioFocusCoordinator,
        onPausedByLifecycleOrFocus = {
            isAudioPlaybackActive = false
        },
    )
    val latestEffectiveMuted by rememberUpdatedState(effectiveMuted)

    fun resumePausedWebViewIfNeeded(wv: WebView) {
        if (!isAudioPlaybackActive) {
            val _ = runCatching { wv.onResume() }
            isAudioPlaybackActive = true
        }
    }

    BackHandlerWithSoftKey(enabled = controller.canGoBack) {
        controller.goBack()
    }

    DisposableEffect(controller, reloadKey, url, retryCount, gridCacheKey, appLanguageTag) {
        controller.onGoBack = {
            webViewRef?.let { wv ->
                if (wv.canGoBack()) {
                    resumePausedWebViewIfNeeded(wv)
                    wv.goBack()
                    controller.canGoBack = wv.canGoBack()
                } else {
                    controller.canGoBack = false
                }
            }
        }
        controller.onReload = {
            val wv = webViewRef
            if (crashOrErrorMessage != null || wv == null) {
                lastLoaded = ""
                retryCount++
            } else {
                resumePausedWebViewIfNeeded(wv)
                wv.reload()
            }
        }
        onDispose {
            controller.onGoBack = null
            controller.onReload = null
        }
    }

    DisposableEffect(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) {
        onDispose {
            focusLeaseBinding?.release()
            focusLeaseBinding = null
            boundWorldInput = null
            webViewRef?.let { wv ->
                val _ = runCatching {
                    wv.stopLoading()
                    wv.onPause()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
                webViewStorage?.detachWebView(wv, gridCacheKey)
            }
            webViewRef = null
            controller.reset()
        }
    }

    if (crashOrErrorMessage != null) {
        SlurlWebViewErrorFallback(
            errorMessage = crashOrErrorMessage
                ?: stringResource(FeatureSettingsR.string.shell_slurl_webview_preview_unavailable),
            url = url,
            onReload = {
                lastLoaded = ""
                retryCount++
            },
            modifier = modifier,
            preferredBrowserBehavior = preferredBrowserBehavior,
            activeGridHost = activeGridHost,
        )
        return
    }

    val loadingLabel = if (controller.loadProgress in 1..99) {
        stringResource(FeatureSettingsR.string.shell_slurl_webview_loading_progress, controller.loadProgress)
    } else {
        stringResource(FeatureSettingsR.string.shell_slurl_webview_loading)
    }

    Column(modifier = modifier) {
        if (controller.isLoading) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = loadingLabel,
                boundedAnimation = true,
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("slurl_webview_loading_banner"),
            )
        }
        key(reloadKey, url, retryCount, gridCacheKey, appLanguageTag) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .semantics { this.contentDescription = resolvedContentDescription }
                    .testTag("slurl_webview_android_view"),
                factory = { ctx ->
                    WebViewLocaleGuard.createWebView(ctx).apply {
                        webViewRef = this
                        this.contentDescription = resolvedContentDescription
                        applyThemedWebViewSurface(this, surfaceColor, isDark)
                        val _ = webViewStorage?.attachWebView(this, gridCacheKey)
                        focusLeaseBinding?.release()
                        boundWorldInput = worldInput
                        focusLeaseBinding = worldInput?.let { attachWorldTextInputFocusLease(it) }
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.setGeolocationEnabled(false)
                        settings.mediaPlaybackRequiresUserGesture = true
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                controller.onProgressChanged(
                                    newProgress = newProgress,
                                    canGoBack = view?.canGoBack() == true,
                                )
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                controller.onPageStarted(canGoBack = view?.canGoBack() == true)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.let { wv -> FeatureSettingsHostBridge.host.applySharedMediaWebViewMute(wv, latestEffectiveMuted) }
                                controller.onPageFinished(canGoBack = view?.canGoBack() == true)
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val navigation = request ?: return false
                                val target = navigation.url.toString()
                                val parsed = SlurlParser.parseUrl(target)
                                if (parsed != null) {
                                    // Consume every SLURL, but never let an iframe, scripted
                                    // redirect, or background navigation launch native prompts.
                                    if (navigation.isForMainFrame && navigation.hasGesture()) {
                                        latestCallback(parsed)
                                    }
                                    return true
                                }
                                if (shouldBlockSplashNavigation(target)) {
                                    return true
                                }
                                view?.let { wv -> resumePausedWebViewIfNeeded(wv) }
                                return false
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? = interceptSplashWebViewRequest(request?.url?.toString())

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame == true) {
                                    controller.onError()
                                    val desc = error?.description?.toString().orEmpty()
                                    crashOrErrorMessage = desc.ifBlank {
                                        context.getString(FeatureSettingsR.string.shell_slurl_webview_preview_load_failed)
                                    }
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?,
                            ) {
                                if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 200) >= 400) {
                                    controller.onError()
                                    crashOrErrorMessage = context.getString(
                                        FeatureSettingsR.string.shell_slurl_webview_http_error,
                                        errorResponse?.statusCode ?: 0,
                                    )
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?,
                            ): Boolean {
                                if (view == null || webViewRef === view) {
                                    focusLeaseBinding?.release()
                                    focusLeaseBinding = null
                                    boundWorldInput = null
                                }
                                if (view != null) {
                                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                                    val _ = runCatching { view.destroy() }
                                    webViewStorage?.detachWebView(view, gridCacheKey)
                                }
                                if (webViewRef === view) webViewRef = null
                                controller.onError()
                                crashOrErrorMessage =
                                    context.getString(FeatureSettingsR.string.shell_slurl_webview_renderer_closed)
                                return true
                            }
                        }
                    }
                },
                update = { webView ->
                    webView.contentDescription = resolvedContentDescription
                    applyThemedWebViewSurface(webView, surfaceColor, isDark)
                    if (boundWorldInput !== worldInput) {
                        focusLeaseBinding?.release()
                        boundWorldInput = worldInput
                        focusLeaseBinding = worldInput?.let { webView.attachWorldTextInputFocusLease(it) }
                    }
                    val loadKey = "$reloadKey|$url|$retryCount|$gridCacheKey|$appLanguageTag"
                    if (lastLoaded != loadKey && !shouldBlockSplashNavigation(url)) {
                        lastLoaded = loadKey
                        val headers = WebViewLocaleGuard.acceptLanguageHeaders(
                            context = webView.context,
                            explicitLanguageTag = appLanguageTag.takeIf { it.isNotBlank() },
                        )
                        webView.loadUrl(url, headers)
                    }
                },
                onRelease = {
                    focusLeaseBinding?.release()
                    focusLeaseBinding = null
                    boundWorldInput = null
                },
            )
        }
    }
}
