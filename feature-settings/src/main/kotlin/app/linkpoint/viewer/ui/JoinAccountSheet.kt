package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.WorldTextInputFocusViewBinding
import app.linkpoint.viewer.ui.components.applyThemedWebViewSurface
import app.linkpoint.viewer.ui.components.attachWorldTextInputFocusLease
import app.linkpoint.viewer.ui.components.resolveTabletModalBounds
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

private const val CUSTOM_TABS_EXTRA_SESSION = "android.support.customtabs.extra.SESSION"

/**
 * Launches [url] in a Custom Tab when supported by the user's default browser, falling back
 * to a standard `ACTION_VIEW` intent or Compose's [uriHandler].
 */
internal fun launchJoinExternalUrl(
    context: Context,
    url: String,
    fallbackOpenUri: (String) -> Unit,
) {
    val launched = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            putExtras(Bundle().apply { putBinder(CUSTOM_TABS_EXTRA_SESSION, null) })
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.isSuccess
    if (!launched) {
        val _ = runCatching { fallbackOpenUri(url) }
    }
}

/**
 * Modal in-app account creation sheet mirroring the Official Second Life Viewer `LLFloaterJoin`
 * and `linkpoint-design`'s `JoinAccountSheet`.
 *
 * Intercepts `secondlife:///app/floaterjoin/` URIs inside the embedded WebView:
 * - `join/<user>/<pass>`: hands credentials back to [LoginScreen] in memory without persisting
 * - `close`: dismisses the sheet and returns focus to Create Account
 * - `tos` / `tc` / `privacy`: opens official legal documents externally
 */
@Composable
fun JoinAccountSheet(
    host: ViewerHost,
    grid: Grid,
    registerUrl: String,
    onDismiss: () -> Unit,
    onJoinComplete: (username: String, password: String) -> Unit,
    onOpenExternalUrl: ((String) -> Unit)? = null,
    webContentOverride: (@Composable (onJoinFlowUri: (String) -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
    val webController = rememberSlurlWebViewController()
    val origin = remember(registerUrl) { JoinFlowUriParser.displayOrigin(registerUrl) }
    val titleText = stringResource(FeatureSettingsR.string.shell_join_sheet_title, grid.label)
    val subtitleText = stringResource(FeatureSettingsR.string.shell_join_sheet_subtitle, origin)
    var statusNoticeRes by remember(grid.key, registerUrl) { mutableStateOf<Int?>(null) }

    val openExternal: (String) -> Unit = { targetUrl ->
        if (onOpenExternalUrl != null) {
            onOpenExternalUrl(targetUrl)
        } else {
            launchJoinExternalUrl(
                context = context,
                url = targetUrl,
                fallbackOpenUri = { uriHandler.openUri(it) },
            )
        }
    }

    val handleJoinFlowAction: (JoinFlowAction) -> Unit = { action ->
        when (action) {
            is JoinFlowAction.Join -> {
                statusNoticeRes = null
                onJoinComplete(action.username, action.password)
            }

            JoinFlowAction.Close -> onDismiss()

            JoinFlowAction.TermsOfService -> {
                JoinFlowUriParser.legalUrlFor(action)?.let(openExternal)
                statusNoticeRes = FeatureSettingsR.string.shell_join_sheet_opened_tos
            }

            JoinFlowAction.TermsAndConditions -> {
                JoinFlowUriParser.legalUrlFor(action)?.let(openExternal)
                statusNoticeRes = FeatureSettingsR.string.shell_join_sheet_opened_tc
            }

            JoinFlowAction.PrivacyPolicy -> {
                JoinFlowUriParser.legalUrlFor(action)?.let(openExternal)
                statusNoticeRes = FeatureSettingsR.string.shell_join_sheet_opened_privacy
            }
        }
    }

    val handleJoinFlowUri: (String) -> Unit = { rawUri ->
        JoinFlowUriParser.parse(rawUri)?.let(handleJoinFlowAction)
    }

    val windowLayoutClass = LocalWindowLayoutClass.current
    val windowWidthDp = windowLayoutClass.widthDp.dp
    val windowHeightDp = windowLayoutClass.heightDp.dp
    val tabletMaxHeightDp = if (windowHeightDp > 0.dp) {
        (windowHeightDp * 0.88f).coerceAtMost(760.dp)
    } else {
        760.dp
    }

    AccessibleModalOverlayHost(
        paneTitle = titleText,
        onDismiss = onDismiss,
        onBackOverride = {
            if (webController.canGoBack) {
                webController.goBack()
                true
            } else {
                false
            }
        },
        overlayTestTag = "join_account_sheet_overlay",
        scrimTestTag = "join_account_sheet_scrim",
    ) { headerFocusRequester, dismissOverlay ->
        val activePane = LocalHingeSafeModalPaneMetrics.current
        val bounds = resolveTabletModalBounds(
            windowWidthDp = windowWidthDp,
            windowHeightDp = windowHeightDp,
            safePaneWidthDp = if (activePane?.isConstrained == true) activePane.paneWidthDp else Dp.Unspecified,
            safePaneHeightDp = if (activePane?.isConstrained == true) activePane.paneHeightDp else Dp.Unspecified,
            tabletMaxWidthDp = 560.dp,
            desktopMaxWidthDp = 640.dp,
            tabletMaxHeightDp = tabletMaxHeightDp,
            phoneMaxHeightDp = Dp.Unspecified,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeAreaChromePadding()
                .imePadding()
                .padding(
                    if (bounds.isBoundedTabletModal) {
                        LocalLinkpointDensity.current.controlHorizontalPadding
                    } else {
                        LocalLinkpointDensity.current.cardPadding
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            JoinAccountSheetCard(
                grid = grid,
                registerUrl = registerUrl,
                titleText = titleText,
                subtitleText = subtitleText,
                statusNoticeRes = statusNoticeRes,
                appLanguageTag = appLanguageTag,
                webController = webController,
                webViewStorage = host.webViewStorage,
                headerFocusRequester = headerFocusRequester,
                boundsMaxWidth = bounds.maxWidth,
                boundsMaxHeight = bounds.maxHeight,
                onClose = dismissOverlay,
                onOpenInBrowser = { openExternal(registerUrl) },
                onJoinFlowAction = handleJoinFlowAction,
                onJoinFlowUri = handleJoinFlowUri,
                webContentOverride = webContentOverride,
            )
        }
    }
}

@Composable
private fun JoinAccountSheetCard(
    grid: Grid,
    registerUrl: String,
    titleText: String,
    subtitleText: String,
    statusNoticeRes: Int?,
    appLanguageTag: String,
    webController: SlurlWebViewController,
    webViewStorage: GridWebViewStorageManager?,
    headerFocusRequester: FocusRequester,
    boundsMaxWidth: Dp,
    boundsMaxHeight: Dp,
    onClose: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onJoinFlowAction: (JoinFlowAction) -> Unit,
    onJoinFlowUri: (String) -> Unit,
    webContentOverride: (@Composable (onJoinFlowUri: (String) -> Unit) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = look.cardShape,
        modifier = Modifier
            .then(if (boundsMaxWidth != Dp.Unspecified) Modifier.widthIn(max = boundsMaxWidth) else Modifier)
            .then(if (boundsMaxHeight != Dp.Unspecified) Modifier.heightIn(max = boundsMaxHeight) else Modifier)
            .fillMaxSize()
            .semantics { isTraversalGroup = true }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                    }
                }
            }
            .testTag("join_account_sheet"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(cs.primary),
            )
            JoinAccountSheetHeader(
                titleText = titleText,
                subtitleText = subtitleText,
                canGoBack = webController.canGoBack,
                headerFocusRequester = headerFocusRequester,
                onGoBack = { webController.goBack() },
                onClose = onClose,
            )
            ThemedHorizontalDivider()
            val useCompactScroll = currentEffectiveFontScale() >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(if (useCompactScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                JoinAccountNonPersistenceNotice()
                statusNoticeRes?.let { noticeRes ->
                    ThemedInlineStatusBanner(
                        message = stringResource(noticeRes),
                        tone = StatusBadgeTone.PRIMARY,
                        icon = LinkpointIcons.Status.Info,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag("join_account_sheet_status_notice"),
                    )
                }
                Box(
                    modifier = if (useCompactScroll) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    },
                ) {
                    if (webContentOverride != null) {
                        webContentOverride(onJoinFlowUri)
                    } else {
                        JoinAccountWebView(
                            url = registerUrl,
                            gridCacheKey = GridCacheKey.fromGrid(grid),
                            webViewStorage = webViewStorage,
                            controller = webController,
                            contentDescription = stringResource(
                                FeatureSettingsR.string.shell_join_sheet_webview_cd,
                                grid.label,
                            ),
                            appLanguageTag = appLanguageTag,
                            onJoinFlowAction = onJoinFlowAction,
                            onOpenInBrowser = onOpenInBrowser,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("join_account_sheet_webview"),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ThemedButton(
                        onClick = onOpenInBrowser,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("join_account_sheet_open_browser_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureSettingsR.string.shell_grid_splash_open_in_browser),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(densityTokens.compactSpacing))
                        Icon(
                            imageVector = LinkpointIcons.Action.OpenExternal,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            ThemedHorizontalDivider()
            JoinAccountLegalFooter(onJoinFlowUri = onJoinFlowUri)
        }
    }
}

@Composable
private fun JoinAccountSheetHeader(
    titleText: String,
    subtitleText: String,
    canGoBack: Boolean,
    headerFocusRequester: FocusRequester,
    onGoBack: () -> Unit,
    onClose: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.AddFriend,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .focusRequester(headerFocusRequester),
            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .semantics { heading() }
                    .testTag("join_account_sheet_title"),
            )
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("join_account_sheet_origin"),
            )
        }
        if (canGoBack) {
            ThemedIconButton(
                onClick = onGoBack,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("join_account_sheet_back_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.Back,
                    contentDescription = viewerStringResource(
                        "shell_slurl_webview_back_cd",
                        "Go back to previous page",
                    ),
                )
            }
        }
        ThemedIconButton(
            onClick = onClose,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("join_account_sheet_close_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(FeatureSettingsR.string.shell_join_sheet_close_cd),
            )
        }
    }
}

@Composable
private fun JoinAccountNonPersistenceNotice() {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("join_account_sheet_notice"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(densityTokens.listSpacing),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.Info,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp),
            )
            Text(
                text = stringResource(FeatureSettingsR.string.shell_join_sheet_notice),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun JoinAccountLegalFooter(
    onJoinFlowUri: (String) -> Unit,
) {
    val densityTokens = LocalLinkpointDensity.current
    val tosCd = stringResource(FeatureSettingsR.string.shell_join_sheet_legal_tos_cd)
    val tcCd = stringResource(FeatureSettingsR.string.shell_join_sheet_legal_tc_cd)
    val privacyCd = stringResource(FeatureSettingsR.string.shell_join_sheet_legal_privacy_cd)
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.listSpacing),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
    ) {
        JoinLegalFooterButton(
            label = stringResource(FeatureSettingsR.string.shell_join_sheet_legal_tos),
            contentDescriptionText = tosCd,
            testTag = "join_account_sheet_tos_button",
            onClick = { onJoinFlowUri("secondlife:///app/floaterjoin/tos") },
        )
        JoinLegalFooterButton(
            label = stringResource(FeatureSettingsR.string.shell_join_sheet_legal_tc),
            contentDescriptionText = tcCd,
            testTag = "join_account_sheet_tc_button",
            onClick = { onJoinFlowUri("secondlife:///app/floaterjoin/tc") },
        )
        JoinLegalFooterButton(
            label = stringResource(FeatureSettingsR.string.shell_join_sheet_legal_privacy),
            contentDescriptionText = privacyCd,
            testTag = "join_account_sheet_privacy_button",
            onClick = { onJoinFlowUri("secondlife:///app/floaterjoin/privacy") },
        )
    }
}

@Composable
private fun JoinLegalFooterButton(
    label: String,
    contentDescriptionText: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointDensity.current
    ThemedButton(
        onClick = onClick,
        variant = ThemedButtonVariant.OUTLINED,
        contentPadding = PaddingValues(
            horizontal = densityTokens.cardPadding,
            vertical = densityTokens.listSpacing,
        ),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { contentDescription = contentDescriptionText }
            .testTag(testTag),
    ) {
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(densityTokens.compactSpacing))
        Icon(
            imageVector = LinkpointIcons.Action.OpenExternal,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun JoinAccountWebView(
    url: String,
    gridCacheKey: String,
    webViewStorage: GridWebViewStorageManager?,
    controller: SlurlWebViewController,
    contentDescription: String,
    appLanguageTag: String,
    onJoinFlowAction: (JoinFlowAction) -> Unit,
    onOpenInBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val worldInput = LocalWorldInputController.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = !LocalLinkpoint.current.isLight
    val latestOnJoinFlowAction by rememberUpdatedState(onJoinFlowAction)
    var lastLoaded by remember(gridCacheKey) { mutableStateOf("") }
    var retryCount by remember(url, gridCacheKey, appLanguageTag) { mutableIntStateOf(0) }
    var crashOrErrorMessage by remember(url, retryCount, gridCacheKey, appLanguageTag) { mutableStateOf<String?>(null) }
    var webViewRef by remember(url, retryCount, gridCacheKey, appLanguageTag) { mutableStateOf<WebView?>(null) }
    var focusLeaseBinding by remember(url, retryCount, gridCacheKey, appLanguageTag) {
        mutableStateOf<WorldTextInputFocusViewBinding?>(null)
    }

    DisposableEffect(controller, url, retryCount, gridCacheKey, appLanguageTag) {
        controller.onGoBack = {
            webViewRef?.let { wv ->
                if (wv.canGoBack()) {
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
                wv.reload()
            }
        }
        onDispose {
            controller.onGoBack = null
            controller.onReload = null
        }
    }

    DisposableEffect(url, retryCount, gridCacheKey, appLanguageTag) {
        onDispose {
            focusLeaseBinding?.release()
            focusLeaseBinding = null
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
            onOpenInBrowser = onOpenInBrowser,
            modifier = modifier,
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
                    horizontal = LocalLinkpointDensity.current.listSpacing,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("join_account_sheet_loading_banner"),
            )
        }
        key(url, retryCount, gridCacheKey, appLanguageTag) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .semantics { this.contentDescription = contentDescription }
                    .testTag("join_account_sheet_android_view"),
                factory = { ctx ->
                    WebViewLocaleGuard.createWebView(ctx).apply {
                        webViewRef = this
                        this.contentDescription = contentDescription
                        applyThemedWebViewSurface(this, surfaceColor, isDark)
                        val _ = webViewStorage?.attachWebView(this, gridCacheKey)
                        focusLeaseBinding?.release()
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
                                controller.onPageFinished(canGoBack = view?.canGoBack() == true)
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val navigation = request ?: return false
                                val target = navigation.url.toString()
                                val joinAction = JoinFlowUriParser.parse(target)
                                if (joinAction != null) {
                                    if (navigation.isForMainFrame) {
                                        latestOnJoinFlowAction(joinAction)
                                    }
                                    return true
                                }
                                if (shouldBlockSplashNavigation(target)) {
                                    return true
                                }
                                return false
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? = interceptSplashWebViewRequest(
                                url = request?.url?.toString(),
                                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                            )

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
                    webView.contentDescription = contentDescription
                    applyThemedWebViewSurface(webView, surfaceColor, isDark)
                    val loadKey = "$url|$retryCount|$gridCacheKey|$appLanguageTag"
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
                },
            )
        }
    }
}
