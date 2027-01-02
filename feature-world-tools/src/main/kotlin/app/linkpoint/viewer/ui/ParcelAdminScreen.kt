package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateDefaults
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

// Uses ResidentPicker.kt helpers (resolveResidentDisplayName falls back to "Loading resident...").

enum class ParcelAdminTab(
    val label: String,
    @param:StringRes val labelRes: Int,
) {
    GENERAL("General", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_general),
    MEDIA("Media", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_media),
    PERMISSIONS("Options", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_permissions),
    OBJECTS("Objects", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_objects),
    ACCESS("Access & Return", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_access),
    TERRAFORM("Terraform", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_terraform),
    ESTATE("Land & Estate", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_estate),
    EXPERIENCES("Experiences", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_experiences),
    ENVIRONMENT("Environment", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_environment),
}

fun parcelDetailTabLabelRes(tabKey: String): Int = when (tabKey) {
    "media" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_media
    "permissions" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_permissions
    "objects" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_objects
    "access" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_access
    "terraform" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_terraform
    "estate" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_estate
    "experiences" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_experiences
    "environment" -> FeatureWorldToolsR.string.enum_parcel_admin_tab_environment
    else -> FeatureWorldToolsR.string.enum_parcel_admin_tab_general
}

enum class ParcelLandToolMode {
    PARCEL_BOUNDS,
    TERRAFORM_BRUSH,
}

enum class ParcelGridDragMode {
    SELECT,
    PAN,
}

enum class ParcelBoundaryAction {
    SUBDIVIDE,
    JOIN,
}

enum class ParcelSaveAction {
    GENERAL,
    MEDIA,
    LANDING,
    FLAGS,
    AUTO_RETURN,
    PASS,
    ACCESS_GROUP,
    ACCESS_GATES,
}

enum class ParcelTexturePickerTarget {
    MEDIA_TEXTURE,
    PLACE_SNAPSHOT,
}

val PARCEL_MEDIA_MIME_PRESETS = listOf(
    "",
    "video/mp4",
    "video/webm",
    "text/html",
    "image/png",
    "image/jpeg",
    "audio/mpeg",
    "audio/ogg",
)

data class ParcelAccessValidation(
    val agentId: UUID? = null,
    val searchError: UiText? = null,
    val uuidError: UiText? = null,
)

fun validateParcelAccessInput(
    selectedResident: ResidentSuggestion?,
    showUuidFallback: Boolean,
    uuidText: String,
): ParcelAccessValidation {
    val resolvedId = selectedResident?.agentId ?: parseFallbackUuid(uuidText)
    if (resolvedId != null) {
        return ParcelAccessValidation(agentId = resolvedId)
    }
    return if (showUuidFallback && uuidText.isNotBlank()) {
        ParcelAccessValidation(
            uuidError = UiText.StringResource(FeatureWorldToolsR.string.settings_parcel_admin_error_invalid_uuid),
        )
    } else {
        ParcelAccessValidation(
            searchError = UiText.StringResource(FeatureWorldToolsR.string.settings_parcel_admin_error_select_resident),
        )
    }
}

data class ParcelPassValidation(
    val passPrice: Int = 0,
    val passHours: Float = 0f,
    val priceErrorRes: Int? = null,
    val hoursErrorRes: Int? = null,
) {
    val isValid: Boolean
        get() = priceErrorRes == null && hoursErrorRes == null
}

fun validateParcelPassInput(
    sellPasses: Boolean,
    priceText: String,
    hoursText: String,
    fallbackPrice: Int = 0,
    fallbackHours: Float = 0f,
    locale: Locale = LocaleFormatters.defaultLocale(),
): ParcelPassValidation {
    val parsedPrice = priceText.trim().toIntOrNull()
    val parsedHours = LocaleFormatters.parseDecimalFloat(hoursText, locale)
    if (!sellPasses) {
        val safePrice = parsedPrice?.takeIf { it >= 0 } ?: fallbackPrice.coerceAtLeast(0)
        val safeHours =
            parsedHours?.takeIf { it >= 0f }
                ?: fallbackHours.takeIf { it.isFinite() && it >= 0f }
                ?: 0f
        return ParcelPassValidation(
            passPrice = safePrice,
            passHours = safeHours,
        )
    }
    val validPrice = parsedPrice?.takeIf { it > 0 }
    val validHours = parsedHours?.takeIf { it > 0f }
    return ParcelPassValidation(
        passPrice = validPrice ?: 0,
        passHours = validHours ?: 0f,
        priceErrorRes = if (validPrice == null) FeatureWorldToolsR.string.settings_parcel_admin_pass_price_invalid else null,
        hoursErrorRes = if (validHours == null) FeatureWorldToolsR.string.settings_parcel_admin_pass_hours_invalid else null,
    )
}

data class ParcelAdminHeaderDisplay(
    val title: String,
    val regionLabel: String,
)

fun resolveParcelAdminHeader(
    parcelName: String?,
    regionName: String?,
    fallbackParcelTitle: String,
    landAndParcelTitle: String,
    hideLocation: Boolean,
    hiddenLocationLabel: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
): ParcelAdminHeaderDisplay {
    val title = when {
        parcelName == null -> landAndParcelTitle
        hideLocation -> hiddenLocationLabel
        else -> parcelName.ifBlank { fallbackParcelTitle }
    }
    val regionLabel = when {
        regionName.isNullOrBlank() -> "—"
        hideLocation -> hiddenLocationLabel
        else -> regionName
    }
    return ParcelAdminHeaderDisplay(
        title = title,
        regionLabel = regionLabel,
    )
}

fun resolveParcelAccessResidentLabel(
    rawLabel: String,
    agentId: UUID?,
    selfId: UUID?,
    hideNames: Boolean,
    anonymousLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): String = NearbyChatNamePolicy.displaySender(
    name = rawLabel,
    senderId = agentId,
    selfId = selfId,
    isObject = false,
    canShowNames = !hideNames,
    localizedFallback = anonymousLabel,
)

@Composable
fun ParcelAdminScreen(host: ViewerHost) {
    LocalRecompositionObserver.current?.invoke("ParcelAdminScreen")
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val hasLandResourcesCap = !capabilities["LandResources"].isNullOrBlank()
    val hasParcelPropertiesUpdateCap = !capabilities["ParcelPropertiesUpdate"].isNullOrBlank()
    val activeParcel by host.session.parcel.collectAsStateWithLifecycle()
    val inspectedAboutLandParcel by host.aboutLandTargetParcel.collectAsStateWithLifecycle()
    val parcel = inspectedAboutLandParcel ?: activeParcel
    DisposableEffect(host) {
        onDispose {
            host.setAboutLandTargetParcel(null)
        }
    }
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val region by host.session.region.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val estateCovenant by host.session.estateCovenant.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val allowedList by host.session.parcelAllowedList.collectAsStateWithLifecycle()
    val bannedList by host.session.parcelBannedList.collectAsStateWithLifecycle()
    val parcelExperiences by host.session.parcelExperiences.collectAsStateWithLifecycle()
    val objectOwners by host.session.parcelObjectOwners.collectAsStateWithLifecycle()
    val audioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_PARCEL] ?: "general"
    val activeTab = when (activeSubView) {
        "media" -> ParcelAdminTab.MEDIA
        "permissions" -> ParcelAdminTab.PERMISSIONS
        "objects" -> ParcelAdminTab.OBJECTS
        "access" -> ParcelAdminTab.ACCESS
        "terraform" -> ParcelAdminTab.TERRAFORM
        "estate" -> ParcelAdminTab.ESTATE
        "experiences" -> ParcelAdminTab.EXPERIENCES
        "environment" -> ParcelAdminTab.ENVIRONMENT
        else -> ParcelAdminTab.GENERAL
    }
    val p = parcel
    val rlvaLandEditBlockReason =
        remember(rlvaEnabled, rlvaRestrictions) {
            host.session.rlvaLandEditBlockReason(rlvaEnabled = rlvaEnabled)
        }
    val canManageParcel =
        remember(p, groups, estateCovenant, host.session.selfId) {
            p != null && host.session.canManageParcel(p)
        }
    val canManage = canManageParcel && rlvaLandEditBlockReason == null

    val draftSaver = remember(host) { parcelEditDraftSaver { host.aboutLandTargetParcel.value ?: host.session.parcel.value } }
    val draftState = rememberSaveable(stateSaver = draftSaver) { mutableStateOf(p?.let(ParcelEditDraft::fromParcel)) }
    val residentQueryState = rememberSaveable { mutableStateOf("") }
    val addUuidTextState = rememberSaveable { mutableStateOf("") }
    val state = remember(host, ctx, scope, draftState, residentQueryState, addUuidTextState) {
        ParcelAdminScreenState(
            host = host,
            ctx = ctx,
            scope = scope,
            draftState = draftState,
            residentQueryState = residentQueryState,
            addUuidTextState = addUuidTextState,
        )
    }
    state.p = p
    state.canManage = canManage
    state.rlvaLandEditBlockReason = rlvaLandEditBlockReason
    with(state) {
        LaunchedEffect(p) { if (p != null) draft = draft?.reconcile(p) ?: ParcelEditDraft.fromParcel(p) }
        val activeDraft = draft ?: p?.let(ParcelEditDraft::fromParcel)
        ParcelDirtyBackGuard(activeDraft?.hasDirtyFields == true, saving) {
            draft = activeDraft?.reloadServerValues() ?: p?.let(ParcelEditDraft::fromParcel)
        }
        val activeDraftLocalId = activeDraft?.localId
        val parcelLocalId = p?.localId
        LaunchedEffect(activeDraftLocalId) {
            autoReturnError = null
            passPriceErrorRes = null
            passHoursErrorRes = null
        }
        LaunchedEffect(parcelLocalId) {
            selectedOwnerIds = emptySet()
        }
        val landResourcesController = rememberParcelLandResourcesUiController(
            session = host.session,
            parcelKey = parcelLocalId,
            isConnected = isConnected,
            hasLandResourcesCap = hasLandResourcesCap,
        )

        LaunchedEffect(activeTab, parcelLocalId) {
            if (p != null && p.localId >= 0) {
                when (activeTab) {
                    ParcelAdminTab.GENERAL -> {
                        if (isConnected) {
                            val _ = runCatching { host.session.requestParcelDwell() }
                        }
                    }

                    ParcelAdminTab.ACCESS -> {
                        val _ = runCatching { host.session.requestParcelAccessLists() }
                    }

                    ParcelAdminTab.OBJECTS -> {
                        val _ = runCatching { host.session.requestParcelObjectOwners() }
                    }

                    ParcelAdminTab.EXPERIENCES -> {
                        if (isConnected && parcelExperiences.capabilitiesAvailable) {
                            val _ = runCatching { host.session.requestParcelExperienceLists() }
                        }
                    }

                    else -> Unit
                }
            }
        }

        LaunchedEffect(objectOwners) {
            val validIds = objectOwners.map { it.ownerId }.toSet()
            if (selectedOwnerIds.any { it !in validIds }) {
                selectedOwnerIds = selectedOwnerIds.intersect(validIds)
            }
        }

        val splitSelection = LocalNonWorldSplitSelection.current
        val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive
        LaunchedEffect(splitSelection, isSplitDetailPaneActive, activeSubView, selectedOwnerIds) {
            if (isSplitDetailPaneActive == true) {
                splitSelection.selectParcelContext(
                    tabKey = activeSubView,
                    objectOwnerId = selectedOwnerIds.firstOrNull(),
                )
            }
        }

        val parcelOwnerId = p?.ownerId
        LaunchedEffect(parcelOwnerId, allowedList, bannedList) {
            val ids =
                buildList {
                    p?.ownerId?.takeIf { it != Messages.NULL_UUID }?.let(::add)
                    allowedList.forEach { if (it.name.isBlank()) add(it.agentId) }
                    bannedList.forEach { if (it.name.isBlank()) add(it.agentId) }
                }
            if (ids.isNotEmpty()) {
                host.session.requestAvatarNames(ids)
            }
        }

        LaunchedEffect(activeTab, residentQuery, isConnected) {
            if (activeTab == ParcelAdminTab.ACCESS && isConnected) {
                val trimmed = residentQuery.trim()
                if (trimmed.length >= 2) {
                    delay(250)
                    // Local friend/nearby suggestions still render while disconnected;
                    // the directory search requires a live circuit and must not crash
                    // the screen if the connection drops during the debounce.
                    val _ = runCatching { host.session.searchPeople(trimmed) }
                }
            }
        }

        val maturityKind = MapTiles.ratingKind(region?.access).takeIf { it != RegionRatingKind.UNKNOWN }
        val maturityLabel = maturityKind?.let { localizedRegionRatingLabel(it) }

        val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
        val screenPadding = LocalLinkpointLook.current.densityTokens.screenPadding
        val isParcelTerraformBoundsActive =
            p != null &&
                activeDraft != null &&
                activeTab == ParcelAdminTab.TERRAFORM &&
                landToolMode == ParcelLandToolMode.PARCEL_BOUNDS
        DisposableEffect(host, isParcelTerraformBoundsActive) {
            host.subViews.setParcelTerraformBoundsActive(isParcelTerraformBoundsActive)
            onDispose {
                host.subViews.setParcelTerraformBoundsActive(false)
            }
        }
        val contentWidthPolicy = if (isParcelTerraformBoundsActive) {
            PanelContentWidthPolicy.FULL_WORKSPACE
        } else {
            PanelContentWidthPolicy.READING
        }
        val embeddedInFloater = LocalEmbeddedInFloater.current
        val privacyPolicy = LocalDisplayPrivacyPolicy.current
        val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
        val headerDisplay = resolveParcelAdminHeader(
            parcelName = p?.name,
            regionName = region?.name,
            fallbackParcelTitle = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_title_fallback),
            landAndParcelTitle = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_land_and_parcel),
            hideLocation = privacyPolicy.hideLocation,
            hiddenLocationLabel = hiddenLocationLabel,
        )
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            widthPolicy = contentWidthPolicy,
            contentPadding = when {
                embeddedInFloater -> PaddingValues(0.dp)
                hasShellOverlayBottom -> PaddingValues(start = screenPadding, top = screenPadding, end = screenPadding)
                else -> null
            },
        ) {
            ThemedToolPanel(
                title = headerDisplay.title,
                subtitle =
                stringResource(
                    FeatureWorldToolsR.string.settings_parcel_admin_subtitle,
                    headerDisplay.regionLabel,
                    p?.areaSqm ?: 0,
                    p?.totalPrims?.toString() ?: "—",
                    p?.maxPrims?.toString() ?: "—",
                ),
                headerActions = maturityLabel?.let { label ->
                    {
                        ParcelMaturityBadge(
                            label = label,
                            access = region?.access,
                        )
                    }
                },
                embeddedInFloater = embeddedInFloater,
                fillHeight = true,
                widthPolicy = contentWidthPolicy,
                modifier = Modifier.fillMaxSize().testTag("parcel_admin_screen"),
            ) {
                if (p == null || activeDraft == null) {
                    ParcelAdminLoadingState(
                        host = host,
                        isConnected = isConnected,
                        actionFeedback = actionFeedback,
                        retryAction = retryAction,
                        hasShellOverlayBottom = hasShellOverlayBottom,
                        screenPadding = screenPadding,
                        onUpdateFeedback = { feedback, retry ->
                            actionFeedback = feedback
                            retryAction = retry
                        },
                    )
                    return@ThemedToolPanel
                }

                ParcelAdminStatusBanners(
                    activeDraft = activeDraft,
                    rlvaLandEditBlockReason = rlvaLandEditBlockReason,
                    canManageParcel = canManageParcel,
                    activeTab = activeTab,
                    hideLocation = privacyPolicy.hideLocation,
                    hiddenLocationLabel = hiddenLocationLabel,
                )

                LinkpointInlineStatusBanner(
                    feedback = actionFeedback,
                    onDismiss = if (actionFeedback !is AsyncActionFeedback.Running) {
                        {
                            actionFeedback = AsyncActionFeedback.Idle
                            retryAction = null
                        }
                    } else {
                        null
                    },
                    onRetry = retryAction,
                    testTag = "parcel_admin_status_banner",
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this, fill = true)
                        .then(if (hasShellOverlayBottom) Modifier.padding(bottom = screenPadding) else Modifier)
                        .shellOverlayBottomPadding(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val trimmedDescription = p.description.trim()
                    if (trimmedDescription.isNotEmpty()) {
                        Text(
                            text = trimmedDescription,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("parcel_hero_description"),
                        )
                    }

                    ParcelHeroActionsBar(
                        host = host,
                        parcelUserLocation = p.userLocation,
                        isConnected = isConnected,
                        onFeedback = { feedback ->
                            retryAction = null
                            actionFeedback = feedback
                        },
                    )

                    when (activeTab) {
                        ParcelAdminTab.GENERAL -> {
                            GeneralTabContent(
                                p = p,
                                activeDraft = activeDraft,
                                canManage = canManage,
                                isConnected = isConnected,
                                knownNames = knownNames,
                                groups = groups,
                                landResourcesController = landResourcesController,
                            )
                        }

                        ParcelAdminTab.MEDIA -> {
                            MediaTabContent(
                                p = p,
                                activeDraft = activeDraft,
                                canManage = canManage,
                                hasParcelPropertiesUpdateCap = hasParcelPropertiesUpdateCap,
                                isConnected = isConnected,
                                audioState = audioState,
                                audioSettings = audioSettings,
                            )
                        }

                        ParcelAdminTab.PERMISSIONS -> {
                            PermissionsTabContent(
                                p = p,
                                activeDraft = activeDraft,
                                canManage = canManage,
                                hasParcelPropertiesUpdateCap = hasParcelPropertiesUpdateCap,
                                isConnected = isConnected,
                            )
                        }

                        ParcelAdminTab.OBJECTS -> {
                            ObjectsTabContent(
                                p = p,
                                activeDraft = activeDraft,
                                canManage = canManage,
                                isConnected = isConnected,
                                objectOwners = objectOwners,
                                knownNames = knownNames,
                                landResourcesController = landResourcesController,
                            )
                        }

                        ParcelAdminTab.ACCESS -> {
                            AccessTabContent(
                                p = p,
                                activeDraft = activeDraft,
                                canManage = canManage,
                                isConnected = isConnected,
                                allowedList = allowedList,
                                bannedList = bannedList,
                                knownNames = knownNames,
                                friends = friends,
                                gridSearch = gridSearch,
                            )
                        }

                        ParcelAdminTab.TERRAFORM -> {
                            TerraformTabContent(
                                p = p,
                                region = region,
                                canManage = canManage,
                                isConnected = isConnected,
                            )
                        }

                        ParcelAdminTab.ESTATE -> {
                            EstateToolsSection(
                                host = host,
                                parcel = p,
                                onFeedback = { fb ->
                                    retryAction = null
                                    actionFeedback = fb
                                },
                            )
                        }

                        ParcelAdminTab.EXPERIENCES -> {
                            ParcelExperiencesTabContent(
                                parcelExperiences = parcelExperiences,
                                canManage = canManage,
                                isConnected = isConnected,
                            )
                        }

                        ParcelAdminTab.ENVIRONMENT -> {
                            SharedEepAdminSection(
                                host = host,
                                scope = EepAdminScope.PARCEL,
                                isConnected = isConnected,
                                canManage = canManage,
                                parcel = p,
                                region = region,
                                onStatus = { msg ->
                                    retryAction = null
                                    actionFeedback = AsyncActionFeedback.Success(msg)
                                },
                            )
                        }
                    }
                }
            }
        }

        ParcelAdminOverlayDialogs(p = p, bannedList = bannedList)
    }
}

@Composable
private fun ParcelAdminScreenState.ParcelAdminStatusBanners(
    activeDraft: ParcelEditDraft,
    rlvaLandEditBlockReason: app.linkpoint.core.model.SessionNoticeReason?,
    canManageParcel: Boolean,
    activeTab: ParcelAdminTab,
    hideLocation: Boolean,
    hiddenLocationLabel: String,
) {
    if (rlvaLandEditBlockReason != null) {
        ThemedInlineStatusBanner(
            message = rlvaLandEditBlockReason.formatLocalized(ctx),
            tone = StatusBadgeTone.WARNING,
            icon = null,
            liveRegionMode = null,
            modifier = Modifier.testTag("parcel_rlva_lock_banner"),
        )
    } else if (!canManageParcel && activeTab != ParcelAdminTab.GENERAL && activeTab != ParcelAdminTab.MEDIA) {
        ThemedInlineStatusBanner(
            message = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_readonly_notice),
            tone = StatusBadgeTone.NEUTRAL,
            icon = null,
            liveRegionMode = null,
            modifier = Modifier.testTag("parcel_readonly_banner"),
        )
    }

    val pendingSwitch = activeDraft.pendingParcelSwitch
    if (pendingSwitch != null) {
        ThemedInlineStatusBanner(
            message = stringResource(
                FeatureWorldToolsR.string.settings_parcel_admin_parcel_switched_notice,
                if (hideLocation) {
                    hiddenLocationLabel
                } else {
                    pendingSwitch.name.ifBlank {
                        stringResource(FeatureWorldToolsR.string.settings_parcel_admin_parcel_number, pendingSwitch.localId)
                    }
                },
            ),
            tone = StatusBadgeTone.WARNING,
            bottomAction = {
                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                    ThemedButton(
                        onClick = {
                            draft = activeDraft.discardAndLoadPendingParcel()
                            autoReturnError = null
                            passPriceErrorRes = null
                            passHoursErrorRes = null
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(
                                minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                                minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            )
                            .testTag("parcel_draft_discard_switch"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_discard_and_load_new))
                    }
                    ThemedButton(
                        onClick = { draft = activeDraft.keepEditingAfterParcelSwitch() },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(
                                minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                                minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            )
                            .testTag("parcel_draft_keep_editing"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_keep_editing))
                    }
                }
            },
            modifier = Modifier.testTag("parcel_draft_switch_banner"),
        )
    } else if (activeDraft.serverChangedWhileDirty) {
        ThemedInlineStatusBanner(
            message = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_conflict_notice),
            tone = StatusBadgeTone.WARNING,
            bottomAction = {
                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                    ThemedButton(
                        onClick = { draft = activeDraft.keepLocalEdits() },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(
                                minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                                minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            )
                            .testTag("parcel_draft_keep_local"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_keep_local_edits))
                    }
                    ThemedButton(
                        onClick = {
                            draft = activeDraft.reloadServerValues()
                            autoReturnError = null
                            passPriceErrorRes = null
                            passHoursErrorRes = null
                        },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(
                                minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                                minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            )
                            .testTag("parcel_draft_reload_server"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_reload_server_values))
                    }
                }
            },
            modifier = Modifier.testTag("parcel_draft_conflict_banner"),
        )
    }
}

@Composable
private fun ParcelAdminScreenState.ParcelAdminOverlayDialogs(
    p: ParcelInfo?,
    bannedList: List<ParcelAccessEntry>,
) {
    ConfirmationDialogs(p = p, bannedList = bannedList)

    activeTexturePickerTarget?.let { target ->
        ParcelAdminTexturePickerDialog(
            host = host,
            target = target,
            canManage = canManage,
            currentDraft = draft ?: p?.let(ParcelEditDraft::fromParcel),
            onApplyDraft = { draft = it },
            onDismiss = { activeTexturePickerTarget = null },
        )
    }
}

@Composable
private fun ParcelHeroActionsBar(
    host: ViewerHost,
    parcelUserLocation: Vec3,
    isConnected: Boolean,
    onFeedback: (AsyncActionFeedback) -> Unit,
) {
    val ctx = LocalContext.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val locationRestrictedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    val parcelHeroActions: @Composable () -> Unit = {
        ThemedButton(
            onClick = {
                val target = parcelUserLocation.takeIf { it.x != 0f || it.y != 0f || it.z != 0f }
                    ?: host.session.agentPosition.value
                    ?: Vec3(128f, 128f, 30f)
                val sent = host.session.teleportLocal(target.x, target.y, target.z)
                onFeedback(
                    if (sent) {
                        AsyncActionFeedback.Success(ctx.getString(FeatureWorldToolsR.string.parcel_action_teleport_started))
                    } else {
                        AsyncActionFeedback.Error(ctx.getString(FeatureWorldToolsR.string.parcel_action_teleport_unavailable))
                    },
                )
            },
            enabled = isConnected,
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                    minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                )
                .testTag("parcel_action_teleport_here"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.parcel_action_teleport_here))
        }
        ThemedButton(
            onClick = {
                val createdId = runCatching { host.session.createLandmarkHere() }.getOrNull()
                onFeedback(
                    when {
                        createdId != null -> AsyncActionFeedback.Success(ctx.getString(FeatureWorldToolsR.string.parcel_action_landmark_saved))

                        host.rlvaEnabled.value && !host.session.rlva.canShowLocation() ->
                            AsyncActionFeedback.Error(ctx.getString(UiComponentsR.string.core_notice_rlva_location_restricted))

                        else -> AsyncActionFeedback.Error(ctx.getString(FeatureWorldToolsR.string.parcel_action_landmark_failed))
                    },
                )
            },
            enabled = isConnected && !locationRestrictedByRlva,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                    minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                )
                .testTag("parcel_action_create_landmark"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.parcel_action_landmark))
        }
        ThemedButton(
            onClick = {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "estate")
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                    minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                )
                .testTag("parcel_action_about_region"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.parcel_action_about_region))
        }
    }
    if (currentEffectiveFontScale() >= 1.5f) {
        Column(
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("parcel_hero_actions_row"),
        ) {
            parcelHeroActions()
        }
    } else {
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
            modifier = Modifier.testTag("parcel_hero_actions_row"),
        ) {
            parcelHeroActions()
        }
    }
    if (locationRestrictedByRlva) {
        Text(
            text = stringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("parcel_hero_rlva_location_restricted_note"),
        )
    }
}

@Composable
private fun ParcelAdminTexturePickerDialog(
    host: ViewerHost,
    target: ParcelTexturePickerTarget,
    canManage: Boolean,
    currentDraft: ParcelEditDraft?,
    onApplyDraft: (ParcelEditDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    InventoryTexturePickerDialog(
        host = host,
        slot = ProfilePortraitSlot.SECOND_LIFE,
        titleOverride = stringResource(
            if (target == ParcelTexturePickerTarget.MEDIA_TEXTURE) {
                FeatureWorldToolsR.string.settings_parcel_admin_media_texture_picker_title
            } else {
                FeatureWorldToolsR.string.settings_parcel_admin_search_snapshot_picker_title
            },
        ),
        onSelectTexture = { selectedUuid ->
            if (canManage && currentDraft != null) {
                onApplyDraft(
                    if (target == ParcelTexturePickerTarget.MEDIA_TEXTURE) {
                        currentDraft.withMediaTextureId(selectedUuid)
                    } else {
                        currentDraft.withSnapshotId(selectedUuid)
                    },
                )
            }
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun ColumnScope.ParcelAdminLoadingState(
    host: ViewerHost,
    isConnected: Boolean,
    actionFeedback: AsyncActionFeedback,
    retryAction: (() -> Unit)?,
    hasShellOverlayBottom: Boolean,
    screenPadding: Dp,
    onUpdateFeedback: (AsyncActionFeedback, (() -> Unit)?) -> Unit,
) {
    val ctx = LocalContext.current
    if (!isConnected) {
        SimulatorReconnectingBanner(testTag = "parcel_admin_reconnecting_banner")
    }
    LinkpointInlineStatusBanner(
        feedback = actionFeedback,
        onDismiss = if (actionFeedback !is AsyncActionFeedback.Running) {
            { onUpdateFeedback(AsyncActionFeedback.Idle, null) }
        } else {
            null
        },
        onRetry = retryAction,
        testTag = "parcel_admin_status_banner",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .compactChromeAdaptiveVerticalScroll(columnScope = this, fill = true)
            .then(if (hasShellOverlayBottom) Modifier.padding(bottom = screenPadding) else Modifier)
            .shellOverlayBottomPadding()
            .testTag("parcel_admin_loading_state"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        SkeletonDetail(
            contentDescription = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_waiting_for_parcel_data_from),
            modifier = Modifier.fillMaxWidth(),
        )
        ThemedButton(
            onClick = {
                val bounds = parcelRetryBoundsForPosition(host.session.agentPosition.value)
                val sent = host.session.requestParcelProperties(
                    west = bounds.west,
                    south = bounds.south,
                    east = bounds.east,
                    north = bounds.north,
                    snapSelection = false,
                    intent = ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH,
                )
                if (!sent) {
                    onUpdateFeedback(
                        AsyncActionFeedback.Error(
                            ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable),
                        ),
                        null,
                    )
                } else {
                    onUpdateFeedback(AsyncActionFeedback.Idle, null)
                }
            },
            enabled = isConnected,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                    minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                )
                .testTag("parcel_admin_retry_btn"),
        ) {
            Text(stringResource(UiComponentsR.string.action_retry))
        }
    }
}

@Composable
fun ParcelMaturityBadge(
    label: String,
    access: Int?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val (containerColor, contentColor) = when (access) {
        13 -> cs.primaryContainer to cs.onPrimaryContainer
        21 -> cs.secondaryContainer to cs.onSecondaryContainer
        42 -> cs.errorContainer to cs.onErrorContainer
        else -> cs.surfaceContainerHigh to cs.onSurfaceVariant
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = containerColor,
        contentColor = contentColor,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .testTag("parcel_maturity_badge"),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
        )
    }
}

@Composable
fun ParcelPrimBreakdownTile(
    label: String,
    count: Int?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = count?.toString() ?: "—",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

const val PARCEL_NORTH_BADGE_TRANSLUCENT_ALPHA: Float = 0.82f

/**
 * Resolved visual tokens for the Parcel Admin map North indicator badge.
 */
@Immutable
data class ParcelNorthBadgeStyle(
    val containerColor: Color,
    val shape: Shape,
    val useDefaultBorder: Boolean,
)

/**
 * Resolves the Parcel Admin North badge fill, shape, and border policy:
 * opaque `1.0f` fill via [ColorScheme.hudOverlaySurface], sharp [ResolvedLook.chipShape], and
 * default 1dp Brutalist border when [ResolvedLook.hudOverlaySurfaceAlpha] is opaque (`>= 1.0f`),
 * while preserving the existing translucent badge styling for non-Brutalist packs.
 */
fun resolveParcelNorthBadgeStyle(
    colorScheme: ColorScheme,
    look: ResolvedLook,
): ParcelNorthBadgeStyle {
    val isOpaqueOverlay = look.hudOverlaySurfaceAlpha >= 1f
    val containerColor = if (isOpaqueOverlay) {
        colorScheme.hudOverlaySurface(look, baseColor = colorScheme.inverseSurface)
    } else {
        colorScheme.inverseSurface.copy(alpha = PARCEL_NORTH_BADGE_TRANSLUCENT_ALPHA)
    }
    return ParcelNorthBadgeStyle(
        containerColor = containerColor,
        shape = look.chipShape,
        useDefaultBorder = isOpaqueOverlay,
    )
}
