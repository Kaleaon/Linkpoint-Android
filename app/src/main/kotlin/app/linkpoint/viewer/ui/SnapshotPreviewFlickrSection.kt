package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.FlickrConsumerCredentials
import app.linkpoint.core.net.FlickrLocationMetadata
import app.linkpoint.core.net.FlickrOAuthToken
import app.linkpoint.core.net.FlickrRequestToken
import app.linkpoint.core.net.FlickrSafetyLevel
import app.linkpoint.core.net.FlickrSnapshotClient
import app.linkpoint.core.net.FlickrUnauthorizedException
import app.linkpoint.core.net.FlickrUploadRequest
import app.linkpoint.core.net.FlickrUploadResult
import app.linkpoint.core.net.Http
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.FlickrOAuthCallbackBus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.FlickrAccountStore
import app.linkpoint.viewer.data.SavedFlickrAccount
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotOutfitCreditsFormatter
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Test-overridable bridge for Flickr OAuth and upload operations in [SnapshotPreviewFlickrSection]. */
internal interface SnapshotFlickrBridge {
    fun buildConsumerCredentials(): FlickrConsumerCredentials = FlickrConsumerCredentials(
        consumerKey = BuildConfig.FLICKR_CONSUMER_KEY,
        consumerSecret = BuildConfig.FLICKR_CONSUMER_SECRET,
    )

    suspend fun requestToken(
        consumer: FlickrConsumerCredentials,
        callbackUri: String = FlickrSnapshotClient.DEFAULT_CALLBACK_URI,
    ): FlickrRequestToken

    suspend fun exchangeAccessToken(
        consumer: FlickrConsumerCredentials,
        requestToken: String,
        requestTokenSecret: String,
        verifier: String,
    ): FlickrOAuthToken

    suspend fun uploadPhoto(
        consumer: FlickrConsumerCredentials,
        token: FlickrOAuthToken,
        photoBytes: ByteArray,
        request: FlickrUploadRequest,
    ): FlickrUploadResult

    fun launchBrowser(authorizeUrl: String): Boolean
}

internal val LocalSnapshotFlickrBridge = staticCompositionLocalOf<SnapshotFlickrBridge?> { null }

private fun defaultFlickrBridge(
    context: android.content.Context,
    http: Http,
): SnapshotFlickrBridge = object : SnapshotFlickrBridge {
    override suspend fun requestToken(
        consumer: FlickrConsumerCredentials,
        callbackUri: String,
    ): FlickrRequestToken = FlickrSnapshotClient.requestToken(
        http = http,
        consumer = consumer,
        callbackUri = callbackUri,
        endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    )

    override suspend fun exchangeAccessToken(
        consumer: FlickrConsumerCredentials,
        requestToken: String,
        requestTokenSecret: String,
        verifier: String,
    ): FlickrOAuthToken = FlickrSnapshotClient.exchangeAccessToken(
        http = http,
        consumer = consumer,
        requestToken = requestToken,
        requestTokenSecret = requestTokenSecret,
        verifier = verifier,
        endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    )

    override suspend fun uploadPhoto(
        consumer: FlickrConsumerCredentials,
        token: FlickrOAuthToken,
        photoBytes: ByteArray,
        request: FlickrUploadRequest,
    ): FlickrUploadResult = FlickrSnapshotClient.uploadPhoto(
        http = http,
        consumer = consumer,
        token = token,
        photoBytes = photoBytes,
        request = request,
        endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    )

    override fun launchBrowser(authorizeUrl: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, authorizeUrl.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

internal fun buildFlickrLocationMetadata(metadata: SnapshotMetadata): FlickrLocationMetadata? {
    val slurl = metadata.effectiveSlurl()
    val region = metadata.effectiveRegionName()
    val parcel = metadata.effectiveParcelName()
    val x = metadata.effectiveX()
    val y = metadata.effectiveY()
    val z = metadata.effectiveZ()
    if (slurl == null && region == null && parcel == null && x == null && y == null && z == null) {
        return null
    }
    return FlickrLocationMetadata(
        regionName = region,
        parcelName = parcel,
        x = x,
        y = y,
        z = z,
        slurl = slurl,
    )
}

@Composable
internal fun SnapshotPreviewFlickrSection(
    host: ViewerHost,
    rawBitmap: Bitmap?,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
    deviceTier: DeviceTier,
    snapshotMetadata: SnapshotMetadata,
    includeLocation: Boolean,
    onIncludeLocationChange: (Boolean) -> Unit,
    locationRestrictedByRlva: Boolean = false,
    posting: Boolean,
    onPostingChange: (Boolean) -> Unit,
    onActiveJobChange: (Job?) -> Unit,
    enabled: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    includeOutfitCredits: Boolean = snapshotMetadata.includeOutfitCredits,
    onIncludeOutfitCreditsChange: (Boolean) -> Unit = {},
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    val bridgeOverride = LocalSnapshotFlickrBridge.current
    val bridge = remember(bridgeOverride, ctx, host) { bridgeOverride ?: defaultFlickrBridge(ctx, host.publicHttp) }

    var linkedAccount by remember(host.prefs) {
        mutableStateOf<SavedFlickrAccount?>(FlickrAccountStore.loadAccount(host.prefs))
    }
    var safetyLevel by remember(host.prefs) {
        mutableStateOf(FlickrAccountStore.loadDefaultSafetyLevel(host.prefs))
    }
    LaunchedEffect(host.prefs) {
        val savedIncludeLocation = FlickrAccountStore.loadDefaultIncludeLocation(host.prefs)
        if (savedIncludeLocation != includeLocation) {
            onIncludeLocationChange(savedIncludeLocation)
        }
    }

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var includeCreatorTags by remember { mutableStateOf(false) }

    val availableStyleCard = remember(snapshotMetadata.outfitCredits) {
        SnapshotOutfitCreditsFormatter.formatStyleCard(snapshotMetadata.outfitCredits)
    }
    val availableCreatorTags = remember(snapshotMetadata.outfitCredits) {
        SnapshotOutfitCreditsFormatter.formatCreatorTags(snapshotMetadata.outfitCredits)
    }

    var pendingRequestToken by remember(host.prefs) {
        mutableStateOf<FlickrRequestToken?>(FlickrAccountStore.loadPendingRequestToken(host.prefs))
    }
    var manualVerifier by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf(false) }
    var uploadedPhotoUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val observer = FlickrOAuthCallbackBus.registerObserver()
        onDispose { observer.close() }
    }

    val accountUpdateRevision by FlickrOAuthCallbackBus.accountUpdateRevision.collectAsStateWithLifecycle()
    LaunchedEffect(host.prefs, accountUpdateRevision) {
        if (accountUpdateRevision > 0) {
            linkedAccount = FlickrAccountStore.loadAccount(host.prefs)
            pendingRequestToken = FlickrAccountStore.loadPendingRequestToken(host.prefs)
        }
    }

    val buildCreds = remember(bridge) { bridge.buildConsumerCredentials() }
    val savedCustomCreds = remember(host.prefs) { FlickrAccountStore.loadCustomConsumerCredentials(host.prefs) }
    var customConsumerKey by remember(savedCustomCreds) { mutableStateOf(savedCustomCreds?.consumerKey.orEmpty()) }
    var customConsumerSecret by remember(savedCustomCreds) { mutableStateOf(savedCustomCreds?.consumerSecret.orEmpty()) }
    val hasBuiltInCreds = buildCreds.isConfigured
    var showApiCredentialsFields by remember(hasBuiltInCreds, savedCustomCreds) {
        mutableStateOf(!hasBuiltInCreds && savedCustomCreds == null)
    }

    fun resolveConsumerCredentials(): FlickrConsumerCredentials {
        if (customConsumerKey.isNotBlank() && customConsumerSecret.isNotBlank()) {
            return FlickrConsumerCredentials(
                consumerKey = customConsumerKey.trim(),
                consumerSecret = customConsumerSecret.trim(),
            )
        }
        return FlickrAccountStore.resolveConsumerCredentials(
            prefs = host.prefs,
            buildConsumerKey = buildCreds.consumerKey,
            buildConsumerSecret = buildCreds.consumerSecret,
        )
    }

    fun completeAuthorization(verifierCode: String) {
        val pending = pendingRequestToken ?: return
        val cleanVerifier = verifierCode.trim()
        if (cleanVerifier.isEmpty()) {
            val msg = ctx.getString(R.string.snapshot_preview_flickr_verifier_required)
            performHaptic(HapticEffect.REJECT)
            onInlineStatus(msg, true)
            return
        }
        val consumer = resolveConsumerCredentials()
        if (!consumer.isConfigured) {
            val msg = ctx.getString(R.string.snapshot_preview_flickr_credentials_missing)
            performHaptic(HapticEffect.REJECT)
            onInlineStatus(msg, true)
            return
        }
        connecting = true
        onInlineStatus(null, false)
        val job = scope.launch {
            try {
                val accessToken = bridge.exchangeAccessToken(
                    consumer = consumer,
                    requestToken = pending.token,
                    requestTokenSecret = pending.tokenSecret,
                    verifier = cleanVerifier,
                )
                val saved = FlickrAccountStore.saveAccount(host.prefs, accessToken)
                linkedAccount = saved
                pendingRequestToken = null
                manualVerifier = ""
                val msg = ctx.getString(R.string.snapshot_preview_flickr_connected_banner, saved.displayHandle())
                performHaptic(HapticEffect.CONFIRM)
                onInlineStatus(msg, false)
                onStatusMessage(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.toUserFacingError(
                    context = ctx,
                    fallbackResId = FeatureSocialR.string.phototools_error_unknown,
                    logTag = "SnapshotPreviewFlickr",
                )
                val msg = ctx.getString(R.string.snapshot_preview_flickr_auth_failed, reason)
                performHaptic(HapticEffect.REJECT)
                onInlineStatus(msg, true)
                onStatusMessage(msg)
            } finally {
                connecting = false
            }
        }
        onActiveJobChange(job)
    }

    val pendingCallback by FlickrOAuthCallbackBus.pendingCallback.collectAsStateWithLifecycle()
    LaunchedEffect(pendingCallback, pendingRequestToken, connecting) {
        val callback = pendingCallback ?: return@LaunchedEffect
        if (connecting) return@LaunchedEffect
        val pending = pendingRequestToken ?: FlickrAccountStore.loadPendingRequestToken(host.prefs)?.also {
            pendingRequestToken = it
        }
        if (pending != null && callback.oauthToken == pending.token) {
            if (FlickrOAuthCallbackBus.consume(callback)) {
                completeAuthorization(callback.oauthVerifier)
            }
        } else if (FlickrOAuthCallbackBus.consume(callback)) {
            val msg = ctx.getString(R.string.snapshot_preview_flickr_token_expired)
            performHaptic(HapticEffect.REJECT)
            onInlineStatus(msg, true)
            onStatusMessage(msg)
        }
    }

    val busy = posting || connecting
    val controlsEnabled = enabled && !busy

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_flickr_section"),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        // 1. Account Status / OAuth Connection Card
        val account = linkedAccount
        if (account != null) {
            SnapshotPreviewFlickrConnectedAccountCard(
                displayHandle = account.displayHandle(),
                enabled = controlsEnabled,
                onDisconnect = {
                    FlickrAccountStore.disconnect(host.prefs)
                    linkedAccount = null
                    pendingRequestToken = null
                    manualVerifier = ""
                    uploadedPhotoUrl = null
                    val msg = ctx.getString(R.string.snapshot_preview_flickr_disconnected_banner)
                    onInlineStatus(msg, false)
                    onStatusMessage(msg)
                },
            )
        } else {
            SnapshotPreviewFlickrUnlinkedCard(
                host = host,
                bridge = bridge,
                controlsEnabled = controlsEnabled,
                connecting = connecting,
                spacing = spacing,
                showApiCredentialsFields = showApiCredentialsFields,
                onShowApiCredentialsFieldsChange = { showApiCredentialsFields = it },
                customConsumerKey = customConsumerKey,
                onCustomConsumerKeyChange = { customConsumerKey = it },
                customConsumerSecret = customConsumerSecret,
                onCustomConsumerSecretChange = { customConsumerSecret = it },
                pendingRequestToken = pendingRequestToken,
                onPendingRequestTokenChange = { pendingRequestToken = it },
                manualVerifier = manualVerifier,
                onManualVerifierChange = { manualVerifier = it },
                onConnectingChange = { connecting = it },
                resolveConsumerCredentials = ::resolveConsumerCredentials,
                onCompleteAuthorization = ::completeAuthorization,
                onActiveJobChange = onActiveJobChange,
                onInlineStatus = onInlineStatus,
                onStatusMessage = onStatusMessage,
            )
        }

        SnapshotPreviewFlickrMetadataFields(
            host = host,
            controlsEnabled = controlsEnabled,
            spacing = spacing,
            title = title,
            onTitleChange = { title = it },
            description = description,
            onDescriptionChange = { description = it },
            tags = tags,
            onTagsChange = { tags = it },
            safetyLevel = safetyLevel,
            onSafetyLevelChange = { safetyLevel = it },
            includeLocation = includeLocation,
            onIncludeLocationChange = onIncludeLocationChange,
            locationRestrictedByRlva = locationRestrictedByRlva,
            includeOutfitCredits = includeOutfitCredits,
            onIncludeOutfitCreditsChange = onIncludeOutfitCreditsChange,
            includeCreatorTags = includeCreatorTags,
            onIncludeCreatorTagsChange = { includeCreatorTags = it },
            availableStyleCard = availableStyleCard,
            availableCreatorTags = availableCreatorTags,
            onInlineStatus = onInlineStatus,
            onStatusMessage = onStatusMessage,
        )

        // 7. Divider + Destination / Fee Row
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.snapshot_preview_destination,
                    stringResource(R.string.snapshot_preview_dest_flickr),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.snapshot_preview_fee_free),
                style = MaterialTheme.typography.labelLarge,
                color = cs.secondary,
                modifier = Modifier.testTag("snapshot_preview_fee"),
            )
        }

        if (posting) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_flickr_posting),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

        val photoUrl = uploadedPhotoUrl
        if (!photoUrl.isNullOrBlank()) {
            ThemedButton(
                onClick = {
                    val clipLabel = ctx.getString(R.string.snapshot_preview_flickr_link_clip_label)
                    val clipboard = ctx.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText(clipLabel, photoUrl))
                    val copiedMsg = ctx.getString(R.string.snapshot_preview_flickr_link_copied)
                    performHaptic(HapticEffect.CONFIRM)
                    onInlineStatus(copiedMsg, false)
                    onStatusMessage(copiedMsg)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("snapshot_preview_flickr_copy_link"),
                variant = ThemedButtonVariant.TONAL,
                enabled = controlsEnabled,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(stringResource(R.string.snapshot_preview_flickr_copy_link_action))
            }
        }

        // 8. Full-Width Primary Button: Post to Flickr
        ThemedButton(
            onClick = {
                val bmp = rawBitmap ?: return@ThemedButton
                val currentAccount = linkedAccount ?: return@ThemedButton
                if (bmp.isRecycled || busy) return@ThemedButton
                val consumer = resolveConsumerCredentials()
                if (!consumer.isConfigured) {
                    val msg = ctx.getString(R.string.snapshot_preview_flickr_credentials_missing)
                    performHaptic(HapticEffect.REJECT)
                    onInlineStatus(msg, true)
                    return@ThemedButton
                }
                onPostingChange(true)
                uploadedPhotoUrl = null
                onInlineStatus(null, false)
                val effectiveMeta = snapshotMetadata.copy(
                    includeLocation = includeLocation,
                    includeOutfitCredits = includeOutfitCredits,
                )
                val locationPayload = if (includeLocation) buildFlickrLocationMetadata(effectiveMeta) else null
                val finalDescription = if (includeOutfitCredits && availableStyleCard != null) {
                    SnapshotOutfitCreditsFormatter.appendStyleCardToDescription(
                        existingDescription = description.trim(),
                        styleCard = availableStyleCard,
                        maxLength = FlickrSnapshotClient.MAX_DESCRIPTION_LENGTH,
                    )
                } else {
                    description.trim()
                }
                val finalTags = if (includeOutfitCredits && includeCreatorTags && availableCreatorTags.isNotEmpty()) {
                    SnapshotOutfitCreditsFormatter.appendTags(
                        existingTags = tags.trim(),
                        newTags = availableCreatorTags,
                        maxLength = FlickrSnapshotClient.MAX_TAGS_LENGTH,
                    )
                } else {
                    tags.trim()
                }
                val uploadRequest = FlickrUploadRequest(
                    title = title.trim(),
                    description = finalDescription,
                    tags = finalTags,
                    safetyLevel = safetyLevel,
                    includeLocation = includeLocation,
                    location = locationPayload,
                    mimeType = "image/jpeg",
                    fileName = "snapshot.jpg",
                )
                val job = scope.launch {
                    try {
                        val jpegBytes = SnapshotCapture.encodeBitmapForSocialUpload(
                            bitmap = bmp,
                            resolution = effectiveResolution,
                            framingMode = framingMode,
                            compressFormat = Bitmap.CompressFormat.JPEG,
                            quality = 92,
                            includePostcardBadge = showPostcardBadge && !is360Panorama,
                            metadata = effectiveMeta,
                            is360Panorama = is360Panorama,
                            deviceTier = deviceTier,
                            customSize = effectiveCustomSize,
                            maxDimension = 2048,
                        )
                        val result = bridge.uploadPhoto(
                            consumer = consumer,
                            token = currentAccount.toOAuthToken(),
                            photoBytes = jpegBytes,
                            request = uploadRequest,
                        )
                        uploadedPhotoUrl = result.photoUrl
                        val msg = ctx.getString(R.string.snapshot_preview_flickr_posted_banner)
                        performHaptic(HapticEffect.CONFIRM)
                        onInlineStatus(msg, false)
                        onStatusMessage(msg)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: FlickrUnauthorizedException) {
                        FlickrAccountStore.disconnect(host.prefs)
                        linkedAccount = null
                        uploadedPhotoUrl = null
                        val msg = ctx.getString(R.string.snapshot_preview_flickr_token_expired)
                        performHaptic(HapticEffect.REJECT)
                        onInlineStatus(msg, true)
                        onStatusMessage(msg)
                    } catch (e: Exception) {
                        val reason = e.toUserFacingError(
                            context = ctx,
                            fallbackResId = FeatureSocialR.string.phototools_error_unknown,
                            logTag = "SnapshotPreviewFlickr",
                        )
                        val msg = ctx.getString(R.string.snapshot_preview_flickr_failed, reason)
                        performHaptic(HapticEffect.REJECT)
                        onInlineStatus(msg, true)
                        onStatusMessage(msg)
                    } finally {
                        onPostingChange(false)
                    }
                }
                onActiveJobChange(job)
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_post_flickr"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = controlsEnabled && linkedAccount != null && rawBitmap != null && !rawBitmap.isRecycled,
        ) {
            Text(
                text = stringResource(
                    if (posting) R.string.snapshot_preview_flickr_posting else R.string.snapshot_preview_flickr_post_action,
                ),
            )
        }
    }
}

@Composable
private fun SnapshotPreviewFlickrUnlinkedCard(
    host: ViewerHost,
    bridge: SnapshotFlickrBridge,
    controlsEnabled: Boolean,
    connecting: Boolean,
    spacing: Dp,
    showApiCredentialsFields: Boolean,
    onShowApiCredentialsFieldsChange: (Boolean) -> Unit,
    customConsumerKey: String,
    onCustomConsumerKeyChange: (String) -> Unit,
    customConsumerSecret: String,
    onCustomConsumerSecretChange: (String) -> Unit,
    pendingRequestToken: FlickrRequestToken?,
    onPendingRequestTokenChange: (FlickrRequestToken?) -> Unit,
    manualVerifier: String,
    onManualVerifierChange: (String) -> Unit,
    onConnectingChange: (Boolean) -> Unit,
    resolveConsumerCredentials: () -> FlickrConsumerCredentials,
    onCompleteAuthorization: (String) -> Unit,
    onActiveJobChange: (Job?) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalLinkpointDensity.current
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        enabled = controlsEnabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_flickr_unlinked_card"),
    ) {
        val frostedCs = MaterialTheme.colorScheme
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        val apiSecretFocusRequester = remember { FocusRequester() }
        fun triggerConnect() {
            if (customConsumerKey.isNotBlank() && customConsumerSecret.isNotBlank()) {
                FlickrAccountStore.saveCustomConsumerCredentials(
                    host.prefs,
                    FlickrConsumerCredentials(
                        consumerKey = customConsumerKey.trim(),
                        consumerSecret = customConsumerSecret.trim(),
                    ),
                )
            }
            val consumer = resolveConsumerCredentials()
            if (!consumer.isConfigured) {
                onShowApiCredentialsFieldsChange(true)
                val msg = ctx.getString(R.string.snapshot_preview_flickr_credentials_missing)
                performHaptic(HapticEffect.REJECT)
                onInlineStatus(msg, true)
                return
            }
            onConnectingChange(true)
            onInlineStatus(null, false)
            val job = scope.launch {
                try {
                    val reqToken = bridge.requestToken(
                        consumer = consumer,
                        callbackUri = FlickrSnapshotClient.DEFAULT_CALLBACK_URI,
                    )
                    FlickrAccountStore.savePendingRequestToken(host.prefs, reqToken)
                    onPendingRequestTokenChange(reqToken)
                    val launched = bridge.launchBrowser(reqToken.authorizeUrl)
                    val msg = if (launched) {
                        ctx.getString(R.string.snapshot_preview_flickr_browser_opened)
                    } else {
                        ctx.getString(R.string.snapshot_preview_flickr_browser_fallback)
                    }
                    onInlineStatus(msg, !launched)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = e.toUserFacingError(
                        context = ctx,
                        fallbackResId = FeatureSocialR.string.phototools_error_unknown,
                        logTag = "SnapshotPreviewFlickr",
                    )
                    val msg = ctx.getString(R.string.snapshot_preview_flickr_auth_failed, reason)
                    performHaptic(HapticEffect.REJECT)
                    onInlineStatus(msg, true)
                    onStatusMessage(msg)
                } finally {
                    onConnectingChange(false)
                }
            }
            onActiveJobChange(job)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Text(
                text = stringResource(R.string.snapshot_preview_flickr_connect_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = frostedCs.onSurfaceVariant,
            )

            if (showApiCredentialsFields) {
                ThemedTextField(
                    value = customConsumerKey,
                    onValueChange = onCustomConsumerKeyChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("snapshot_preview_flickr_api_key"),
                    enabled = controlsEnabled,
                    label = { Text(stringResource(R.string.snapshot_preview_flickr_api_key_label)) },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { val _ = apiSecretFocusRequester.requestFocusSafely() },
                    ),
                    singleLine = true,
                )
                ThemedTextField(
                    value = customConsumerSecret,
                    onValueChange = onCustomConsumerSecretChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(apiSecretFocusRequester)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("snapshot_preview_flickr_api_secret"),
                    enabled = controlsEnabled,
                    label = { Text(stringResource(R.string.snapshot_preview_flickr_api_secret_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (controlsEnabled && customConsumerKey.isNotBlank() && customConsumerSecret.isNotBlank()) {
                                triggerConnect()
                            }
                        },
                    ),
                    singleLine = true,
                )
            }

            val connectActionLabel = stringResource(
                if (connecting) {
                    R.string.snapshot_preview_flickr_connecting
                } else {
                    R.string.snapshot_preview_flickr_connect_action
                },
            )
            val connectAction = AdaptiveCardButtonAction(
                label = connectActionLabel,
                onClick = { triggerConnect() },
                enabled = controlsEnabled,
                variant = ThemedButtonVariant.TONAL,
                testTag = "snapshot_preview_flickr_connect",
            )
            val connectActions = buildList {
                add(connectAction)
                if (!showApiCredentialsFields) {
                    add(
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.snapshot_preview_flickr_api_keys_action),
                            onClick = { onShowApiCredentialsFieldsChange(true) },
                            enabled = controlsEnabled,
                            variant = ThemedButtonVariant.TEXT,
                            testTag = "snapshot_preview_flickr_configure_keys",
                        ),
                    )
                }
            }
            AdaptiveCardActionBar(
                actions = connectActions,
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = spacing,
                verticalSpacing = spacing,
            )

            // Optional manual 9-digit verifier fallback when browser callback does not fire
            if (pendingRequestToken != null) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Text(
                    text = stringResource(R.string.snapshot_preview_flickr_verifier_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = frostedCs.onSurfaceVariant,
                )
                ThemedTextField(
                    value = manualVerifier,
                    onValueChange = { onManualVerifierChange(it.take(32)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("snapshot_preview_flickr_verifier_input"),
                    enabled = controlsEnabled,
                    label = { Text(stringResource(R.string.snapshot_preview_flickr_verifier_label)) },
                    placeholder = { Text(stringResource(R.string.snapshot_preview_flickr_verifier_placeholder)) },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (controlsEnabled && manualVerifier.isNotBlank()) {
                                onCompleteAuthorization(manualVerifier)
                            }
                        },
                    ),
                    singleLine = true,
                )
                AdaptiveCardActionBar(
                    actions = listOf(
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.snapshot_preview_flickr_verify_action),
                            onClick = { onCompleteAuthorization(manualVerifier) },
                            enabled = controlsEnabled && manualVerifier.isNotBlank(),
                            variant = ThemedButtonVariant.PRIMARY,
                            testTag = "snapshot_preview_flickr_verify_button",
                        ),
                        AdaptiveCardButtonAction(
                            label = stringResource(UiComponentsR.string.action_cancel),
                            onClick = {
                                FlickrAccountStore.clearPendingRequestToken(host.prefs)
                                onPendingRequestTokenChange(null)
                                onManualVerifierChange("")
                                onInlineStatus(null, false)
                            },
                            enabled = controlsEnabled,
                            variant = ThemedButtonVariant.TEXT,
                            testTag = "snapshot_preview_flickr_cancel_auth",
                        ),
                    ),
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = spacing,
                    verticalSpacing = spacing,
                )
            }
        }
    }
}

@Composable
private fun SnapshotPreviewFlickrMetadataFields(
    host: ViewerHost,
    controlsEnabled: Boolean,
    spacing: Dp,
    title: String,
    onTitleChange: (String) -> Unit,
    description: String,
    onDescriptionChange: (String) -> Unit,
    tags: String,
    onTagsChange: (String) -> Unit,
    safetyLevel: FlickrSafetyLevel,
    onSafetyLevelChange: (FlickrSafetyLevel) -> Unit,
    includeLocation: Boolean,
    onIncludeLocationChange: (Boolean) -> Unit,
    locationRestrictedByRlva: Boolean,
    includeOutfitCredits: Boolean,
    onIncludeOutfitCreditsChange: (Boolean) -> Unit,
    includeCreatorTags: Boolean,
    onIncludeCreatorTagsChange: (Boolean) -> Unit,
    availableStyleCard: String?,
    availableCreatorTags: List<String>,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()

    // 2. Title Field
    val metadataFocusManager = LocalFocusManager.current
    val metadataKeyboardController = LocalSoftwareKeyboardController.current
    val descriptionFocusRequester = remember { FocusRequester() }
    ThemedTextField(
        value = title,
        onValueChange = { onTitleChange(it.take(FlickrSnapshotClient.MAX_TITLE_LENGTH)) },
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_flickr_title"),
        enabled = controlsEnabled,
        label = { Text(stringResource(R.string.snapshot_preview_flickr_title_label)) },
        placeholder = { Text(stringResource(R.string.snapshot_preview_flickr_title_placeholder)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(
            onNext = { val _ = descriptionFocusRequester.requestFocusSafely() },
        ),
        singleLine = true,
    )

    // 3. Description Field
    ThemedTextField(
        value = description,
        onValueChange = { onDescriptionChange(it.take(FlickrSnapshotClient.MAX_DESCRIPTION_LENGTH)) },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(descriptionFocusRequester)
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_flickr_description"),
        enabled = controlsEnabled,
        label = { Text(stringResource(R.string.snapshot_preview_description_label)) },
        placeholder = { Text(stringResource(R.string.snapshot_preview_flickr_description_placeholder)) },
        minLines = 2,
        maxLines = 4,
    )

    // 4. Tags Field
    ThemedTextField(
        value = tags,
        onValueChange = { onTagsChange(it.take(FlickrSnapshotClient.MAX_TAGS_LENGTH)) },
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_flickr_tags"),
        enabled = controlsEnabled,
        label = { Text(stringResource(R.string.snapshot_preview_flickr_tags_label)) },
        placeholder = { Text(stringResource(R.string.snapshot_preview_flickr_tags_placeholder)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                metadataKeyboardController?.hide()
                metadataFocusManager.clearFocus()
            },
        ),
        singleLine = true,
    )

    // 5. Safety Rating Segmented Control (Safe / Moderate / Restricted)
    val safeLabel = stringResource(R.string.snapshot_preview_flickr_safety_safe)
    val moderateLabel = stringResource(R.string.snapshot_preview_flickr_safety_moderate)
    val restrictedLabel = stringResource(R.string.snapshot_preview_flickr_safety_restricted)
    val safetyOptions = remember(safeLabel, moderateLabel, restrictedLabel) {
        listOf(
            ThemedSegmentedOption(
                value = FlickrSafetyLevel.SAFE,
                label = safeLabel,
                testTag = "snapshot_preview_flickr_safety_safe",
            ),
            ThemedSegmentedOption(
                value = FlickrSafetyLevel.MODERATE,
                label = moderateLabel,
                testTag = "snapshot_preview_flickr_safety_moderate",
            ),
            ThemedSegmentedOption(
                value = FlickrSafetyLevel.RESTRICTED,
                label = restrictedLabel,
                testTag = "snapshot_preview_flickr_safety_restricted",
            ),
        )
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        Text(
            text = stringResource(R.string.snapshot_preview_flickr_safety_label),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        ThemedSegmentedSelector(
            options = safetyOptions,
            selectedValue = safetyLevel,
            onSelect = { selected ->
                if (controlsEnabled) {
                    onSafetyLevelChange(selected)
                    FlickrAccountStore.saveDefaultSafetyLevel(host.prefs, selected)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("snapshot_preview_flickr_safety_selector"),
            role = Role.RadioButton,
            fillMaxWidth = true,
            scrollable = false,
            minTouchTargetHeight = 48.dp,
        )
    }

    // 6. Include location & SLURL Switch Row
    FlickrIncludeLocationSwitchRow(
        host = host,
        includeLocation = includeLocation,
        locationRestrictedByRlva = locationRestrictedByRlva,
        controlsEnabled = controlsEnabled,
        onIncludeLocationChange = onIncludeLocationChange,
    )

    // 6b. Outfit Credits & Creator Tags
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_outfit_credits_label),
        checked = includeOutfitCredits,
        onCheckedChange = onIncludeOutfitCreditsChange,
        modifier = Modifier.testTag("snapshot_preview_flickr_include_outfit_credits"),
        summary = stringResource(R.string.snapshot_preview_flickr_include_outfit_credits_summary),
        enabled = controlsEnabled,
    )

    if (availableStyleCard != null) {
        val creditActions = buildList {
            add(
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.snapshot_preview_flickr_insert_style_card_action),
                    onClick = {
                        onDescriptionChange(
                            SnapshotOutfitCreditsFormatter.appendStyleCardToDescription(
                                existingDescription = description,
                                styleCard = availableStyleCard,
                                maxLength = FlickrSnapshotClient.MAX_DESCRIPTION_LENGTH,
                            ),
                        )
                        val msg = ctx.getString(R.string.snapshot_preview_flickr_style_card_inserted)
                        performHaptic(HapticEffect.CONFIRM)
                        onInlineStatus(msg, false)
                        onStatusMessage(msg)
                    },
                    enabled = controlsEnabled,
                    variant = ThemedButtonVariant.TONAL,
                    testTag = "snapshot_preview_flickr_insert_style_card",
                ),
            )
            if (availableCreatorTags.isNotEmpty()) {
                add(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.snapshot_preview_flickr_add_creator_tags_action),
                        onClick = {
                            onTagsChange(
                                SnapshotOutfitCreditsFormatter.appendTags(
                                    existingTags = tags,
                                    newTags = availableCreatorTags,
                                    maxLength = FlickrSnapshotClient.MAX_TAGS_LENGTH,
                                ),
                            )
                            val msg = ctx.getString(R.string.snapshot_preview_flickr_creator_tags_added)
                            performHaptic(HapticEffect.CONFIRM)
                            onInlineStatus(msg, false)
                            onStatusMessage(msg)
                        },
                        enabled = controlsEnabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "snapshot_preview_flickr_add_creator_tags",
                    ),
                )
            }
        }
        AdaptiveCardActionBar(
            actions = creditActions,
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = spacing,
            verticalSpacing = spacing,
        )
    }

    if (includeOutfitCredits && availableCreatorTags.isNotEmpty()) {
        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_flickr_include_creator_tags_label),
            checked = includeCreatorTags,
            onCheckedChange = onIncludeCreatorTagsChange,
            modifier = Modifier.testTag("snapshot_preview_flickr_include_creator_tags"),
            summary = stringResource(R.string.snapshot_preview_flickr_include_creator_tags_summary),
            enabled = controlsEnabled,
        )
    }
}

@Composable
private fun FlickrIncludeLocationSwitchRow(
    host: ViewerHost,
    includeLocation: Boolean,
    locationRestrictedByRlva: Boolean,
    controlsEnabled: Boolean,
    onIncludeLocationChange: (Boolean) -> Unit,
) {
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_location_label),
        checked = includeLocation && !locationRestrictedByRlva,
        onCheckedChange = { checked ->
            onIncludeLocationChange(checked)
            FlickrAccountStore.saveDefaultIncludeLocation(host.prefs, checked)
        },
        modifier = Modifier.testTag("snapshot_preview_flickr_include_location"),
        summary = stringResource(
            if (locationRestrictedByRlva) {
                UiComponentsR.string.core_notice_rlva_location_restricted
            } else {
                R.string.snapshot_preview_flickr_include_location_summary
            },
        ),
        enabled = controlsEnabled && !locationRestrictedByRlva,
    )
}

@Composable
private fun SnapshotPreviewFlickrConnectedAccountCard(
    displayHandle: String,
    enabled: Boolean,
    onDisconnect: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_flickr_account_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.menuItemVerticalPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(look.hudStatusIndicatorShape)
                        .background(contentCs.primary),
                )
                Text(
                    text = stringResource(R.string.snapshot_preview_flickr_connected_as, displayHandle),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("snapshot_preview_flickr_connected_handle"),
                )
            }
            ThemedButton(
                onClick = onDisconnect,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("snapshot_preview_flickr_disconnect"),
                variant = ThemedButtonVariant.TEXT,
                enabled = enabled,
            ) {
                Text(stringResource(R.string.snapshot_preview_flickr_disconnect_action))
            }
        }
    }
}

@Composable
internal fun SnapshotPreviewStatusBanner(
    inlineStatus: String?,
    isError: Boolean,
) {
    if (inlineStatus.isNullOrBlank()) return
    // Mirror c1191 (Apple s2130 parity, Flickr duplicate renderer):
    // snapshot/Flickr status -> ThemedInline NEUTRAL polite for
    // success (explicitly not positive/primary), ERROR assertive
    // for failures. Incumbent bodySmall + snapshot_preview_status
    // tag kept, no bottom action.
    ThemedInlineStatusBanner(
        message = inlineStatus,
        tone = if (isError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
        textStyle = MaterialTheme.typography.bodySmall,
        liveRegionMode = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_status"),
    )
}
