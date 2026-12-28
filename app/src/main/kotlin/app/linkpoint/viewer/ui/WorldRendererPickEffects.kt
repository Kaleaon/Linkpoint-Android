package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.core.net.toUri
import app.linkpoint.core.duplicateObjectsOnRay
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildSelectionEvaluation
import app.linkpoint.core.scene.BuildSelectionFilterEvaluator
import app.linkpoint.core.scene.BuildSelectionRejectReason
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.shared.GizmoMode
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
internal fun WorldScreenState.WorldRendererPickEffects() {
    LaunchedEffect(renderer) {
        fun evaluateBuildPick(hit: PickHit): Pair<app.linkpoint.core.scene.SimObject, BuildSelectionEvaluation> {
            val target = BuildSelectionFilterEvaluator.resolveTargetObject(
                obj = hit.obj,
                scene = host.session.scene,
                editLinkedMode = buildEditLinkedMode,
            )
            val targetFullId = target.fullId ?: hit.fullId
            val inspectInfo = host.session.objectPropertiesFor(target.localId, targetFullId)
            if (inspectInfo == null) {
                host.session.requestObjectProperties(target.localId, targetFullId)
            }
            val targetPos = host.session.scene.worldTransform(target)?.first ?: target.position
            val originPos = host.session.agentPosition.value ?: renderer.currentEyePosition()
            val isGroupMember = inspectInfo?.groupId?.let { gid ->
                host.session.groups.value.any { it.id == gid }
            } == true
            val evaluation = BuildSelectionFilterEvaluator.evaluate(
                obj = target,
                settings = host.buildGridSettings.value,
                selfAgentId = host.session.selfId,
                inspectInfo = inspectInfo,
                originPosition = originPos,
                objectPosition = targetPos,
                isGroupMember = isGroupMember,
            )
            return target to evaluation
        }

        fun rejectFilteredBuildPick(hit: PickHit, evaluation: BuildSelectionEvaluation) {
            LinkpointHaptics.perform(
                view = surfaceViewRef ?: hostWindowView,
                effect = HapticEffect.REJECT,
                enabled = host.hapticFeedbackEnabled.value,
            )
            val maxDistLabel = LocaleFormatters.formatTrimmedDecimal(
                value = BuildGridSettings.sanitizeMaxSelectDistance(
                    host.buildGridSettings.value.maxSelectDistanceMeters,
                ).toDouble(),
                maxDecimals = 0,
            )
            val notice = when (evaluation.rejectReason) {
                BuildSelectionRejectReason.NOT_OWNED ->
                    ctx.getString(R.string.world_build_studio_filter_rejected_not_owned)

                BuildSelectionRejectReason.NOT_MOVABLE ->
                    ctx.getString(R.string.world_build_studio_filter_rejected_not_movable)

                BuildSelectionRejectReason.OUT_OF_RANGE ->
                    ctx.getString(R.string.world_build_studio_filter_rejected_out_of_range, maxDistLabel)

                null ->
                    ctx.getString(R.string.world_build_studio_filter_rejected_generic)
            }
            quickTouchBanner = hit to notice
        }

        renderer.onBuildPickFilteredOut = { hit ->
            if (activeTool == ActiveWorldTool.BUILD_STUDIO && !hit.isAvatar) {
                val (_, evaluation) = evaluateBuildPick(hit)
                rejectFilteredBuildPick(hit, evaluation)
            }
        }
        renderer.onMarqueeRectChanged = { rect ->
            buildMarqueeRect = rect
        }
        renderer.onMarqueeSelectionResult = { ids ->
            if (activeTool == ActiveWorldTool.BUILD_STUDIO) {
                val merged = if (buildMultiSelectMode) {
                    (buildMultiSelectedIds + ids).distinct().take(255)
                } else {
                    ids.distinct().take(255)
                }
                if (merged.isNotEmpty()) {
                    LinkpointHaptics.perform(
                        view = surfaceViewRef ?: hostWindowView,
                        effect = HapticEffect.VIEWPORT_PICK,
                        enabled = host.hapticFeedbackEnabled.value,
                    )
                    buildMultiSelectedIds = merged
                    val primaryObj = host.session.scene.get(merged.first())
                    if (primaryObj != null) {
                        selectBuildStudioObject(
                            nextObj = primaryObj,
                            faceIndex = -1,
                            tab = buildStudioTarget?.second ?: BuildStudioTab.CREATE,
                        )
                        buildMultiSelectedIds = merged
                    }
                    quickTouchBanner = null
                }
            }
        }
        renderer.onWorldSecondaryPick = { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            if (!hit.isAvatar) {
                host.session.requestObjectProperties(hit.obj.localId, targetId)
            } else if (targetId != null) {
                host.session.requestAgentName(targetId)
            }
            LinkpointHaptics.perform(
                view = surfaceViewRef ?: hostWindowView,
                effect = HapticEffect.VIEWPORT_PICK,
                enabled = host.hapticFeedbackEnabled.value,
            )
            openPick(hit, preferRadial = true)
        }
        renderer.onWorldPick = pick@{ hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            val samplingFace = activeTool == ActiveWorldTool.BUILD_STUDIO && buildFaceDropperActive
            if (!samplingFace) {
                if (!hit.isAvatar) {
                    host.session.requestObjectProperties(hit.obj.localId, targetId)
                } else if (targetId != null) {
                    host.session.requestAgentName(targetId)
                }
            }
            if (!hit.isAvatar && host.quickTouchEnabled.value && !samplingFace) {
                val liveObj = targetId?.let { host.session.scene.findByFullId(it) } ?: hit.obj
                val mediaEnabled = host.audioSettings.value.mediaOn
                val mediaImpl = targetId?.let { host.session.mediaImplFor(it, hit.faceIndex) }
                val (isOwner, isGroupMember) = host.session.mediaActorRelationFor(liveObj, targetId)
                val firstClickMedia = SharedMediaLogic.shouldOpenSharedMediaOnFirstClick(
                    obj = liveObj,
                    pickedFaceIndex = hit.faceIndex,
                    mediaImpl = mediaImpl,
                    settingAllows = mediaEnabled,
                    isOwner = isOwner,
                    isGroupMember = isGroupMember,
                )
                val focusMedia = if (firstClickMedia == null) {
                    SharedMediaLogic.shouldFocusSharedMediaOnFirstClick(
                        obj = liveObj,
                        pickedFaceIndex = hit.faceIndex,
                        mediaImpl = mediaImpl,
                        settingAllows = mediaEnabled,
                        isOwner = isOwner,
                        isGroupMember = isGroupMember,
                    )
                } else {
                    null
                }
                if (firstClickMedia != null) {
                    LinkpointHaptics.perform(
                        view = surfaceViewRef ?: hostWindowView,
                        effect = HapticEffect.VIEWPORT_PICK,
                        enabled = host.hapticFeedbackEnabled.value,
                    )
                    quickTouchBanner = null
                    selectedPick = null
                    quickBuyTarget = null
                    activeTool = ActiveWorldTool.NONE
                    sharedMediaTarget = SharedMediaTarget(hit = hit, faceIndex = firstClickMedia.faceIndex)
                } else if (focusMedia != null && targetId != null) {
                    host.session.focusObjectMedia(targetId, focusMedia.faceIndex)
                    LinkpointHaptics.perform(
                        view = surfaceViewRef ?: hostWindowView,
                        effect = HapticEffect.VIEWPORT_PICK,
                        enabled = host.hapticFeedbackEnabled.value,
                    )
                    quickTouchBanner = hit to "Media focused — tap again to open"
                } else {
                    host.session.clearObjectMediaFocus()
                    val props = host.session.objectPropertiesFor(hit.obj.localId, targetId)
                    val label = props?.name?.takeIf { it.isNotBlank() }
                        ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                        ?: ctx.getString(R.string.world_unnamed_object)
                    val disconnectedMsg = ctx.getString(R.string.shell_reconnecting_action_unavailable)
                    var disconnectedBanner: String? = null
                    val outcome = dispatchQuickTouch(
                        hit = hit,
                        liveObj = liveObj,
                        scene = host.session.scene,
                        label = label,
                        rlvaEnabled = host.rlvaEnabled.value,
                        evaluateTouchReach = {
                            host.session.queryRlvaTouchReach(
                                localId = hit.obj.localId,
                                position = hit.worldPoint,
                                rlvaEnabled = host.rlvaEnabled.value,
                            )
                        },
                        evaluateSitReach = { sitTargetId ->
                            host.session.queryRlvaSitReach(
                                targetId = sitTargetId,
                                rlvaEnabled = host.rlvaEnabled.value,
                            )
                        },
                        canSit = host.session.rlva.canSit(),
                        isSeated = host.session.isSeated.value,
                        canUnsit = host.session.rlva.canUnsit(),
                        onSit = { sitTargetId, sitOffset ->
                            var sat = false
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { disconnectedBanner = it },
                            ) {
                                sat = host.session.sitOn(sitTargetId, sitOffset)
                            }
                            sat
                        },
                        onTouch = {
                            var touched = false
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { disconnectedBanner = it },
                            ) {
                                touched = host.session.touchObject(
                                    hit.obj.localId,
                                    hit.faceIndex,
                                    hit.worldPoint,
                                    hit.uv,
                                    hit.st,
                                    hit.normal,
                                    hit.binormal,
                                )
                            }
                            touched
                        },
                        disconnectedBannerProvider = { disconnectedBanner },
                        onPay = { payTargetId ->
                            selectedPick = null
                            sharedMediaTarget = null
                            quickBuyTarget = null
                            val ownerId = props?.ownerId?.takeIf { it != UUID(0L, 0L) } ?: liveObj.ownerId
                            host.openPaymentModal(
                                PaymentTarget.InWorldObject(
                                    id = payTargetId,
                                    name = label,
                                    localId = liveObj.localId,
                                    ownerId = ownerId,
                                ),
                            )
                        },
                        onBuy = { _ ->
                            selectedPick = null
                            sharedMediaTarget = null
                            activeTool = ActiveWorldTool.NONE
                            val resolvedHit = resolveLinksetRootHit(host.session.scene, hit, liveObj)
                            if (resolvedHit.obj.localId != hit.obj.localId) {
                                val _ = runConnectedSessionAction(host.session) {
                                    host.session.requestObjectProperties(
                                        resolvedHit.obj.localId,
                                        resolvedHit.fullId ?: resolvedHit.obj.fullId,
                                    )
                                }
                            }
                            quickBuyTarget = resolvedHit
                        },
                        onOpenContents = {
                            sharedMediaTarget = null
                            quickBuyTarget = null
                            buildEditLinkedMode = false
                            val resolvedObj = host.session.scene.linksetRoot(hit.obj) ?: hit.obj
                            val resolvedHit = if (resolvedObj.localId == hit.obj.localId) {
                                hit
                            } else {
                                hit.copy(obj = resolvedObj, fullId = resolvedObj.fullId, faceIndex = -1)
                            }
                            buildStudioTarget = resolvedHit to BuildStudioTab.CONTENTS
                            buildMultiSelectedIds = listOf(resolvedObj.localId)
                            if (resolvedObj.localId != hit.obj.localId) {
                                val _ = runConnectedSessionAction(host.session) {
                                    host.session.inspectObject(resolvedObj.localId)
                                }
                            }
                            openTool(ActiveWorldTool.BUILD_STUDIO)
                        },
                        onPlayMedia = {
                            val parcelMediaUrl = host.session.parcelMedia.value?.url?.takeIf { it.isNotBlank() }
                            if (parcelMediaUrl != null) {
                                val wasPlaying = host.parcelAudio.state.value.isMediaPlaying
                                host.parcelAudio.toggleMediaPlayback()
                                if (wasPlaying) ctx.getString(R.string.world_screen_parcel_media_stopped) else ctx.getString(R.string.world_screen_parcel_media_playing)
                            } else {
                                ctx.getString(R.string.world_screen_parcel_media_none_available)
                            }
                        },
                        onOpenMedia = {
                            val resolvedMedia = SharedMediaLogic.resolveMediaFace(liveObj, hit.faceIndex)
                            if (resolvedMedia != null) {
                                selectedPick = null
                                quickBuyTarget = null
                                activeTool = ActiveWorldTool.NONE
                                sharedMediaTarget = SharedMediaTarget(hit = hit, faceIndex = resolvedMedia.faceIndex)
                                null
                            } else {
                                val safeUrl = validatedExternalParcelMediaUrl(
                                    host.session.parcelMedia.value?.url.orEmpty(),
                                )
                                if (safeUrl != null) {
                                    val opened = runCatching {
                                        ctx.startActivity(
                                            Intent(Intent.ACTION_VIEW, safeUrl.toUri())
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.isSuccess
                                    if (opened) ctx.getString(R.string.world_screen_parcel_media_opening) else ctx.getString(R.string.world_screen_parcel_media_unable_open)
                                } else {
                                    ctx.getString(R.string.world_screen_parcel_media_no_media_on, label)
                                }
                            }
                        },
                        onZoom = {
                            renderer.cameraRig.focusOn(
                                CameraFocusTarget(
                                    fallbackPosition = hit.worldPoint,
                                    localId = liveObj.localId,
                                    fullId = liveObj.fullId,
                                    displayName = label.takeIf { it.isNotBlank() },
                                ),
                            )
                        },
                    )
                    if (outcome.performHaptic) {
                        LinkpointHaptics.perform(
                            view = surfaceViewRef ?: hostWindowView,
                            effect = HapticEffect.VIEWPORT_QUICK_TOUCH,
                            enabled = host.hapticFeedbackEnabled.value,
                        )
                    }
                    quickTouchBanner = outcome.bannerMessage?.let { hit to it.asString(ctx) }
                }
            } else if (samplingFace) {
                val tray = host.liveBuildStudioSwatches()
                val liveObj = BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(host.session.scene, hit.obj)
                    ?.takeIf {
                        !hit.isAvatar && host.session.state.value == ConnectionState.CONNECTED &&
                            tray === buildFaceDropperSwatchSession
                    }
                if (liveObj == null) {
                    buildFaceDropperActive = false
                    buildFaceDropperSwatchSession = null
                    buildFaceDropperPreviousDetent?.let { prev ->
                        dockedDetent = prev
                        if (prev != DockedViewportDetent.PEEK) lastNonPeekDetent = prev
                    }
                    buildFaceDropperPreviousDetent = null
                    val nextSeq = (buildFaceDropperStatus?.first ?: 0) + 1
                    buildFaceDropperStatus = nextSeq to BuildStudioStatus(
                        message = ctx.getString(R.string.world_build_studio_status_object_uuid_unavailable),
                        isError = true,
                    )
                    quickTouchBanner = null
                    return@pick
                }
                val sampleFaceIdx = hit.faceIndex.coerceAtLeast(0)
                val objName = liveObj.fullId?.let { host.session.objectProperties.value[it]?.name }?.takeIf { it.isNotBlank() }
                val swatchLabel = if (objName != null) {
                    ctx.getString(R.string.world_build_studio_swatch_object_face_label, objName, sampleFaceIdx)
                } else {
                    ctx.getString(R.string.world_build_studio_swatch_default_face_label, sampleFaceIdx)
                }
                val sampled = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
                    obj = liveObj,
                    faceIndex = sampleFaceIdx,
                    scene = host.session.scene,
                    label = swatchLabel,
                    sourceObjectName = objName,
                    baseMaterialLookup = { id -> host.materials.peek(id) },
                    legacyMaterialLookup = { id -> host.legacyMaterials.peek(id) },
                )
                val addResult = tray.add(sampled)
                buildFaceDropperActive = false
                buildFaceDropperSwatchSession = null
                buildFaceDropperPreviousDetent?.let { prev ->
                    dockedDetent = prev
                    if (prev != DockedViewportDetent.PEEK) {
                        lastNonPeekDetent = prev
                    }
                }
                buildFaceDropperPreviousDetent = null
                LinkpointHaptics.perform(
                    view = surfaceViewRef ?: hostWindowView,
                    effect = HapticEffect.VIEWPORT_PICK,
                    enabled = host.hapticFeedbackEnabled.value,
                )
                val nextSeq = (buildFaceDropperStatus?.first ?: 0) + 1
                buildFaceDropperStatus = when (addResult) {
                    is SwatchAddResult.Added -> nextSeq to BuildStudioStatus(
                        message = ctx.getString(
                            R.string.world_build_studio_swatch_sampled_status,
                            addResult.added.label,
                        ),
                        isError = false,
                    )

                    is SwatchAddResult.TrayFullAllPinned -> nextSeq to BuildStudioStatus(
                        message = ctx.getString(R.string.world_build_studio_swatch_tray_full_pinned),
                        isError = true,
                    )
                }
                quickTouchBanner = null
            } else if (activeTool == ActiveWorldTool.BUILD_STUDIO && gizmoMode == GizmoMode.MEASURE) {
                pinMeasurePoint(hit.worldPoint)
                LinkpointHaptics.perform(
                    view = surfaceViewRef ?: hostWindowView,
                    effect = HapticEffect.VIEWPORT_PICK,
                    enabled = host.hapticFeedbackEnabled.value,
                )
                quickTouchBanner = null
            } else {
                val targetId = hit.fullId ?: hit.obj.fullId
                if (!hit.isAvatar) {
                    host.session.requestObjectProperties(hit.obj.localId, targetId)
                } else if (targetId != null) {
                    host.session.requestAgentName(targetId)
                }
                if (!hit.isAvatar && host.quickTouchEnabled.value) {
                    val liveObj = targetId?.let { host.session.scene.findByFullId(it) } ?: hit.obj
                    val mediaEnabled = host.audioSettings.value.mediaOn
                    val mediaImpl = targetId?.let { host.session.mediaImplFor(it, hit.faceIndex) }
                    val (isOwner, isGroupMember) = host.session.mediaActorRelationFor(liveObj, targetId)
                    val firstClickMedia = SharedMediaLogic.shouldOpenSharedMediaOnFirstClick(
                        obj = liveObj,
                        pickedFaceIndex = hit.faceIndex,
                        mediaImpl = mediaImpl,
                        settingAllows = mediaEnabled,
                        isOwner = isOwner,
                        isGroupMember = isGroupMember,
                    )
                    val focusMedia = if (firstClickMedia == null) {
                        SharedMediaLogic.shouldFocusSharedMediaOnFirstClick(
                            obj = liveObj,
                            pickedFaceIndex = hit.faceIndex,
                            mediaImpl = mediaImpl,
                            settingAllows = mediaEnabled,
                            isOwner = isOwner,
                            isGroupMember = isGroupMember,
                        )
                    } else {
                        null
                    }
                    if (firstClickMedia != null) {
                        LinkpointHaptics.perform(
                            view = surfaceViewRef ?: hostWindowView,
                            effect = HapticEffect.VIEWPORT_PICK,
                            enabled = host.hapticFeedbackEnabled.value,
                        )
                        quickTouchBanner = null
                        selectedPick = null
                        quickBuyTarget = null
                        activeTool = ActiveWorldTool.NONE
                        sharedMediaTarget = SharedMediaTarget(hit = hit, faceIndex = firstClickMedia.faceIndex)
                    } else if (focusMedia != null && targetId != null) {
                        host.session.focusObjectMedia(targetId, focusMedia.faceIndex)
                        LinkpointHaptics.perform(
                            view = surfaceViewRef ?: hostWindowView,
                            effect = HapticEffect.VIEWPORT_PICK,
                            enabled = host.hapticFeedbackEnabled.value,
                        )
                        quickTouchBanner = hit to "Media focused — tap again to open"
                    } else {
                        host.session.clearObjectMediaFocus()
                        val props = host.session.objectPropertiesFor(hit.obj.localId, targetId)
                        val label = props?.name?.takeIf { it.isNotBlank() }
                            ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                            ?: ctx.getString(R.string.world_unnamed_object)
                        val disconnectedMsg = ctx.getString(R.string.shell_reconnecting_action_unavailable)
                        var disconnectedBanner: String? = null
                        val outcome = dispatchQuickTouch(
                            hit = hit,
                            liveObj = liveObj,
                            scene = host.session.scene,
                            label = label,
                            rlvaEnabled = host.rlvaEnabled.value,
                            evaluateTouchReach = {
                                host.session.queryRlvaTouchReach(
                                    localId = hit.obj.localId,
                                    position = hit.worldPoint,
                                    rlvaEnabled = host.rlvaEnabled.value,
                                )
                            },
                            evaluateSitReach = { sitTargetId ->
                                host.session.queryRlvaSitReach(
                                    targetId = sitTargetId,
                                    rlvaEnabled = host.rlvaEnabled.value,
                                )
                            },
                            canSit = host.session.rlva.canSit(),
                            isSeated = host.session.isSeated.value,
                            canUnsit = host.session.rlva.canUnsit(),
                            onSit = { sitTargetId, sitOffset ->
                                var sat = false
                                val _ = runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { disconnectedBanner = it },
                                ) {
                                    sat = host.session.sitOn(sitTargetId, sitOffset)
                                }
                                sat
                            },
                            onTouch = {
                                var touched = false
                                val _ = runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { disconnectedBanner = it },
                                ) {
                                    touched = host.session.touchObject(
                                        hit.obj.localId,
                                        hit.faceIndex,
                                        hit.worldPoint,
                                        hit.uv,
                                        hit.st,
                                        hit.normal,
                                        hit.binormal,
                                    )
                                }
                                touched
                            },
                            disconnectedBannerProvider = { disconnectedBanner },
                            onPay = { payTargetId ->
                                selectedPick = null
                                sharedMediaTarget = null
                                quickBuyTarget = null
                                val ownerId = props?.ownerId?.takeIf { it != UUID(0L, 0L) } ?: liveObj.ownerId
                                host.openPaymentModal(
                                    PaymentTarget.InWorldObject(
                                        id = payTargetId,
                                        name = label,
                                        localId = liveObj.localId,
                                        ownerId = ownerId,
                                    ),
                                )
                            },
                            onBuy = { _ ->
                                selectedPick = null
                                sharedMediaTarget = null
                                activeTool = ActiveWorldTool.NONE
                                val resolvedHit = resolveLinksetRootHit(host.session.scene, hit, liveObj)
                                if (resolvedHit.obj.localId != hit.obj.localId) {
                                    val _ = runConnectedSessionAction(host.session) {
                                        host.session.requestObjectProperties(
                                            resolvedHit.obj.localId,
                                            resolvedHit.fullId ?: resolvedHit.obj.fullId,
                                        )
                                    }
                                }
                                quickBuyTarget = resolvedHit
                            },
                            onOpenContents = {
                                sharedMediaTarget = null
                                quickBuyTarget = null
                                buildEditLinkedMode = false
                                val resolvedObj = host.session.scene.linksetRoot(hit.obj) ?: hit.obj
                                val resolvedHit = if (resolvedObj.localId == hit.obj.localId) {
                                    hit
                                } else {
                                    hit.copy(obj = resolvedObj, fullId = resolvedObj.fullId, faceIndex = -1)
                                }
                                buildStudioTarget = resolvedHit to BuildStudioTab.CONTENTS
                                buildMultiSelectedIds = listOf(resolvedObj.localId)
                                if (resolvedObj.localId != hit.obj.localId) {
                                    val _ = runConnectedSessionAction(host.session) {
                                        host.session.inspectObject(resolvedObj.localId)
                                    }
                                }
                                openTool(ActiveWorldTool.BUILD_STUDIO)
                            },
                            onPlayMedia = {
                                val parcelMediaUrl = host.session.parcelMedia.value?.url?.takeIf { it.isNotBlank() }
                                if (parcelMediaUrl != null) {
                                    val wasPlaying = host.parcelAudio.state.value.isMediaPlaying
                                    host.parcelAudio.toggleMediaPlayback()
                                    if (wasPlaying) ctx.getString(R.string.world_screen_parcel_media_stopped) else ctx.getString(R.string.world_screen_parcel_media_playing)
                                } else {
                                    ctx.getString(R.string.world_screen_parcel_media_none_available)
                                }
                            },
                            onOpenMedia = {
                                val resolvedMedia = SharedMediaLogic.resolveMediaFace(liveObj, hit.faceIndex)
                                if (resolvedMedia != null) {
                                    selectedPick = null
                                    quickBuyTarget = null
                                    activeTool = ActiveWorldTool.NONE
                                    sharedMediaTarget = SharedMediaTarget(hit = hit, faceIndex = resolvedMedia.faceIndex)
                                    null
                                } else {
                                    val safeUrl = validatedExternalParcelMediaUrl(
                                        host.session.parcelMedia.value?.url.orEmpty(),
                                    )
                                    if (safeUrl != null) {
                                        val opened = runCatching {
                                            ctx.startActivity(
                                                Intent(Intent.ACTION_VIEW, safeUrl.toUri())
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }.isSuccess
                                        if (opened) ctx.getString(R.string.world_screen_parcel_media_opening) else ctx.getString(R.string.world_screen_parcel_media_unable_open)
                                    } else {
                                        ctx.getString(R.string.world_screen_parcel_media_no_media_on, label)
                                    }
                                }
                            },
                            onZoom = {
                                renderer.cameraRig.focusOn(
                                    CameraFocusTarget(
                                        fallbackPosition = hit.worldPoint,
                                        localId = liveObj.localId,
                                        fullId = liveObj.fullId,
                                        displayName = label.takeIf { it.isNotBlank() },
                                    ),
                                )
                            },
                        )
                        if (outcome.performHaptic) {
                            LinkpointHaptics.perform(
                                view = surfaceViewRef ?: hostWindowView,
                                effect = HapticEffect.VIEWPORT_QUICK_TOUCH,
                                enabled = host.hapticFeedbackEnabled.value,
                            )
                        }
                        quickTouchBanner = outcome.bannerMessage?.let { hit to it.asString(ctx) }
                    }
                } else if (activeTool == ActiveWorldTool.BUILD_STUDIO && !hit.isAvatar) {
                    host.session.clearObjectMediaFocus()
                    if (buildCopySelectionMode) {
                        val copyIds = buildMultiSelectedIds.ifEmpty {
                            buildStudioTarget?.first?.obj?.localId?.let(::listOf).orEmpty()
                        }
                        if (copyIds.isNotEmpty() && host.session.state.value == ConnectionState.CONNECTED) {
                            val copied = host.session.duplicateObjectsOnRay(
                                localIds = copyIds,
                                rayStart = renderer.currentEyePosition(),
                                rayEnd = hit.worldPoint,
                                rayTargetId = hit.fullId ?: hit.obj.fullId ?: UUID(0, 0),
                                bypassRaycast = false,
                                rayEndIsIntersection = true,
                                copyCenters = buildCopySelectionCenterCopy,
                                copyRotates = buildCopySelectionRotateCopy,
                            )
                            LinkpointHaptics.perform(
                                view = surfaceViewRef ?: hostWindowView,
                                effect = if (copied) HapticEffect.VIEWPORT_PICK else HapticEffect.REJECT,
                                enabled = host.hapticFeedbackEnabled.value,
                            )
                            if (copied && !buildCopySelectionKeepTool) {
                                buildCopySelectionMode = false
                            }
                            quickTouchBanner = null
                        }
                    } else {
                        val (resolvedObj, filterEval) = evaluateBuildPick(hit)
                        if (!filterEval.allowed) {
                            rejectFilteredBuildPick(hit, filterEval)
                        } else {
                            LinkpointHaptics.perform(
                                view = surfaceViewRef ?: hostWindowView,
                                effect = HapticEffect.VIEWPORT_PICK,
                                enabled = host.hapticFeedbackEnabled.value,
                            )
                            if (buildMultiSelectMode) {
                                val tappedId = resolvedObj.localId
                                buildMultiSelectedIds = if (tappedId in buildMultiSelectedIds) {
                                    val remaining = buildMultiSelectedIds.filterNot { it == tappedId }
                                    if (remaining.isEmpty()) listOf(tappedId) else remaining
                                } else {
                                    buildMultiSelectedIds + tappedId
                                }
                                buildStudioTarget = hit to (buildStudioTarget?.second ?: BuildStudioTab.CREATE)
                            } else {
                                val liveObj = host.session.scene.get(hit.obj.localId) ?: hit.obj
                                val resolvedFace = if (resolvedObj.localId == liveObj.localId) hit.faceIndex else -1
                                selectBuildStudioObject(
                                    nextObj = resolvedObj,
                                    faceIndex = resolvedFace,
                                    tab = buildStudioTarget?.second ?: BuildStudioTab.OBJECT,
                                )
                            }
                            quickTouchBanner = null
                        }
                    }
                } else {
                    host.session.clearObjectMediaFocus()
                    LinkpointHaptics.perform(
                        view = surfaceViewRef ?: hostWindowView,
                        effect = HapticEffect.VIEWPORT_PICK,
                        enabled = host.hapticFeedbackEnabled.value,
                    )
                    quickTouchBanner = null
                    openPick(hit)
                }
            }
        }
        renderer.onWorldTerrainTap = { terrainPoint ->
            if (activeTool == ActiveWorldTool.BUILD_STUDIO && buildCopySelectionMode) {
                val copyIds = buildMultiSelectedIds.ifEmpty {
                    buildStudioTarget?.first?.obj?.localId?.let(::listOf).orEmpty()
                }
                if (copyIds.isNotEmpty() && host.session.state.value == ConnectionState.CONNECTED) {
                    val copied = host.session.duplicateObjectsOnRay(
                        localIds = copyIds,
                        rayStart = renderer.currentEyePosition(),
                        rayEnd = terrainPoint,
                        rayTargetId = UUID(0, 0),
                        bypassRaycast = true,
                        rayEndIsIntersection = true,
                        copyCenters = buildCopySelectionCenterCopy,
                        copyRotates = buildCopySelectionRotateCopy,
                    )
                    LinkpointHaptics.perform(
                        view = surfaceViewRef ?: hostWindowView,
                        effect = if (copied) HapticEffect.VIEWPORT_PICK else HapticEffect.REJECT,
                        enabled = host.hapticFeedbackEnabled.value,
                    )
                    if (copied && !buildCopySelectionKeepTool) {
                        buildCopySelectionMode = false
                    }
                    quickTouchBanner = null
                }
            } else if (activeTool == ActiveWorldTool.BUILD_STUDIO && gizmoMode == GizmoMode.MEASURE) {
                pinMeasurePoint(terrainPoint)
                LinkpointHaptics.perform(
                    view = surfaceViewRef ?: hostWindowView,
                    effect = HapticEffect.VIEWPORT_PICK,
                    enabled = host.hapticFeedbackEnabled.value,
                )
                quickTouchBanner = null
            }
        }
        renderer.onStylusContextMenu = { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            if (!hit.isAvatar) {
                host.session.requestObjectProperties(hit.obj.localId, targetId)
            } else if (targetId != null) {
                host.session.requestAgentName(targetId)
            }
            LinkpointHaptics.perform(
                view = surfaceViewRef ?: hostWindowView,
                effect = HapticEffect.VIEWPORT_PICK,
                enabled = host.hapticFeedbackEnabled.value,
            )
            quickTouchBanner = null
            openPick(hit)
        }
        renderer.onWorldDoubleTap = { targetPos ->
            val action = host.doubleTapLandAction.value
            if (action != DoubleTapLandAction.NONE && host.session.state.value == ConnectionState.CONNECTED) {
                when (action) {
                    DoubleTapLandAction.LOCAL_TELEPORT -> {
                        val teleported = host.session.teleportLocal(targetPos.x, targetPos.y, targetPos.z)
                        if (teleported) {
                            LinkpointHaptics.perform(
                                view = surfaceViewRef ?: hostWindowView,
                                effect = HapticEffect.VIEWPORT_PICK,
                                enabled = host.hapticFeedbackEnabled.value,
                            )
                        }
                    }

                    DoubleTapLandAction.AUTO_PILOT_WALK -> {
                        val started = host.startWalkToWaypoint(
                            x = targetPos.x,
                            y = targetPos.y,
                            z = targetPos.z,
                        )
                        if (started) {
                            LinkpointHaptics.perform(
                                view = surfaceViewRef ?: hostWindowView,
                                effect = HapticEffect.VIEWPORT_PICK,
                                enabled = host.hapticFeedbackEnabled.value,
                            )
                        }
                    }

                    DoubleTapLandAction.NONE -> Unit
                }
            }
        }
        renderer.onHudMediaPick = { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            host.session.requestObjectProperties(hit.obj.localId, targetId)
            quickTouchBanner = null
            selectedPick = null
            quickBuyTarget = null
            hudMenuOpen = false
            hudEditLayoutMode = false
            activeTool = ActiveWorldTool.NONE
            sharedMediaTarget = SharedMediaTarget(
                hit = hit,
                faceIndex = hit.faceIndex,
                isHud = true,
            )
        }
        renderer.onHudClickAction = { hit, clickAction ->
            val targetId = hit.fullId ?: hit.obj.fullId
            val liveObj = host.session.scene.get(hit.obj.localId)
                ?: targetId?.let { host.session.scene.findByFullId(it) }
                ?: hit.obj
            host.session.requestObjectProperties(liveObj.localId, targetId)
            val props = host.session.objectPropertiesFor(liveObj.localId, targetId)
            val label = props?.name?.takeIf { it.isNotBlank() }
                ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: ctx.getString(R.string.world_unnamed_object)
            when (clickAction) {
                ClickAction.PAY -> {
                    if (targetId == null) {
                        quickTouchBanner = hit to "Unable to pay $label"
                    } else {
                        quickTouchBanner = null
                        selectedPick = null
                        sharedMediaTarget = null
                        quickBuyTarget = null
                        hudMenuOpen = false
                        hudEditLayoutMode = false
                        val ownerId = props?.ownerId?.takeIf { it != UUID(0L, 0L) } ?: liveObj.ownerId
                        host.openPaymentModal(
                            PaymentTarget.InWorldObject(
                                id = targetId,
                                name = label,
                                localId = liveObj.localId,
                                ownerId = ownerId,
                            ),
                        )
                    }
                }

                ClickAction.BUY -> {
                    val resolvedHit = resolveLinksetRootHit(host.session.scene, hit, liveObj)
                    val resolvedTargetId = resolvedHit.fullId ?: resolvedHit.obj.fullId
                    if (resolvedTargetId == null) {
                        quickTouchBanner = resolvedHit to ctx.getString(R.string.world_screen_banner_unable_to_buy, label)
                    } else {
                        if (resolvedHit.obj.localId != liveObj.localId) {
                            host.session.requestObjectProperties(resolvedHit.obj.localId, resolvedTargetId)
                        }
                        quickTouchBanner = null
                        selectedPick = null
                        sharedMediaTarget = null
                        hudMenuOpen = false
                        hudEditLayoutMode = false
                        activeTool = ActiveWorldTool.NONE
                        quickBuyTarget = resolvedHit
                    }
                }

                ClickAction.OPEN -> {
                    quickTouchBanner = null
                    sharedMediaTarget = null
                    quickBuyTarget = null
                    hudMenuOpen = false
                    hudEditLayoutMode = false
                    buildEditLinkedMode = false
                    val resolvedObj = host.session.scene.linksetRoot(liveObj) ?: liveObj
                    val resolvedHit = if (resolvedObj.localId == liveObj.localId) {
                        hit
                    } else {
                        hit.copy(obj = resolvedObj, fullId = resolvedObj.fullId, faceIndex = -1)
                    }
                    buildStudioTarget = resolvedHit to BuildStudioTab.CONTENTS
                    buildMultiSelectedIds = listOf(resolvedObj.localId)
                    if (resolvedObj.localId != liveObj.localId) {
                        val _ = runConnectedSessionAction(host.session) {
                            host.session.inspectObject(resolvedObj.localId)
                        }
                    }
                    openTool(ActiveWorldTool.BUILD_STUDIO)
                }

                ClickAction.PLAY -> {
                    val parcelMediaUrl = host.session.parcelMedia.value?.url?.takeIf { it.isNotBlank() }
                    val message = if (parcelMediaUrl != null) {
                        val wasPlaying = host.parcelAudio.state.value.isMediaPlaying
                        host.parcelAudio.toggleMediaPlayback()
                        if (wasPlaying) ctx.getString(R.string.world_screen_parcel_media_stopped) else ctx.getString(R.string.world_screen_parcel_media_playing)
                    } else {
                        ctx.getString(R.string.world_screen_parcel_media_none_available)
                    }
                    quickTouchBanner = hit to message
                }

                ClickAction.OPEN_MEDIA -> {
                    val resolvedMedia = SharedMediaLogic.resolveMediaFace(liveObj, hit.faceIndex)
                    if (resolvedMedia != null) {
                        quickTouchBanner = null
                        selectedPick = null
                        quickBuyTarget = null
                        hudMenuOpen = false
                        hudEditLayoutMode = false
                        activeTool = ActiveWorldTool.NONE
                        sharedMediaTarget = SharedMediaTarget(
                            hit = hit,
                            faceIndex = resolvedMedia.faceIndex,
                            isHud = true,
                        )
                    } else {
                        val safeUrl = validatedExternalParcelMediaUrl(
                            host.session.parcelMedia.value?.url.orEmpty(),
                        )
                        val message = if (safeUrl != null) {
                            val opened = runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, safeUrl.toUri())
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.isSuccess
                            if (opened) ctx.getString(R.string.world_screen_parcel_media_opening) else ctx.getString(R.string.world_screen_parcel_media_unable_open)
                        } else {
                            ctx.getString(R.string.world_screen_parcel_media_no_media_on, label)
                        }
                        quickTouchBanner = hit to message
                    }
                }

                else -> Unit
            }
        }
        renderer.onDiagnosticPick = { hits ->
            LinkpointHaptics.perform(
                view = surfaceViewRef ?: hostWindowView,
                effect = HapticEffect.VIEWPORT_PICK,
                enabled = host.hapticFeedbackEnabled.value,
            )
            diagnosticPickMode = false
            quickTouchBanner = null
            scope.launch {
                surfaceViewRef?.let { SnapshotCapture.captureBugReportSnapshot(it)?.let(host::updateCachedViewportSnapshot) }
            }
            for (hit in hits.take(6)) {
                val uuid = hit.obj.fullId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (uuid != null && (
                        hit.obj.category == app.linkpoint.core.diagnostics.SceneObjectCategory.SELF_AVATAR ||
                            hit.obj.category == app.linkpoint.core.diagnostics.SceneObjectCategory.OTHER_AVATAR
                        )
                ) {
                    host.session.requestAgentName(uuid)
                } else {
                    host.session.requestObjectProperties(hit.obj.localId, uuid)
                }
            }
            onOpenMoreDestination("DIAGNOSTICS")
        }
    }
}
