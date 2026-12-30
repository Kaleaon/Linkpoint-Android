package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_PBR
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.EntityManager
import java.util.UUID

/**
 * Resolve and bind the four Second Life baked texture slots (`HEAD`, `UPPER`, `LOWER`, `EYES`)
 * on the classic system avatar body, honouring BoM classic-slot auto-hiding, `IMG_INVISIBLE`,
 * and classic alpha wearables (`tex.isFullyTransparent`).
 */
internal fun WorldRendererMaterialTextureDelegate.refreshAvatarTextures(d: Drawn, o: SimObject, inst: Int, distMeters: Float = 0f) {
    with(host) {
        val currentCoreLitGeneration = materials.coreLitMaterialGeneration
        val jelly = avatarRenderer.isJellyDolled(o.localId)
        if (jelly) {
            val _ = avatarRevealCoordinator.updateAvatar(
                avatarLocalId = o.localId,
                nowMs = SharedAvatarRevealCoordinator.monotonicTimeMs(),
                worldPosZ = session.scene.worldTransform(o)?.first?.z ?: o.position.z,
                avatarScaleZ = o.scale.z,
                hasPendingBodyTextures = false,
                hasPendingRiggedAttachments = false,
                isJellyDolled = true,
                mode = auroraSettings.avatarLoadingSilhouetteMode,
                batterySaverEnabled = effectiveBatterySaver,
                governorTier = currentBudget.tier,
            )
            if (staticInstancePool.hasMember(o.localId)) {
                destroyAvatarSilhouetteResources(o.localId)
                return
            }
            val jellyCoreLitChanged = litMaterialSupported &&
                d.appliedCoreLitGeneration.any { it != currentCoreLitGeneration }
            val _ = AvatarSilhouetteLifecycle.transitionToJellyDoll(
                appliedJellyDoll = d.appliedJellyDoll,
                hasLoadingSilhouetteMaterial = o.localId in loadingAvatarSilhouetteMaterials,
                pbrFp = d.pbrFp,
                forceRebind = jellyCoreLitChanged,
                bindAllJellyDollFaces = {
                    val rgba = AvatarComplexity.jellyDollColor(o.fullId ?: UUID(0, o.localId))
                    val jellyApp = FaceAppearance(FaceAppearance.NULL_ID, rgba, 1f, 1f, 0f)
                    val mi = if (litMaterialSupported) {
                        materials.faceLit(jellyApp, null, AVATAR_SKIN_PBR)
                    } else {
                        materials.face(jellyApp, null, blend = false, lighting, outputLinear = postProcessingSupported)
                    }
                    for (i in d.faces.indices) {
                        rm.setMaterialInstanceAt(inst, i, mi)
                        d.invalidateTexAnimUv(i)
                        touchIfUnbound(d.applied[i], null)
                        d.applied[i] = null
                        d.desiredBase[i] = null
                        d.desiredNormal[i] = null
                        d.desiredMr[i] = null
                        d.desiredOcclusion[i] = null
                        d.desiredEmissive[i] = null
                        d.desiredSpecular[i] = null
                        d.appliedHidden[i] = false
                        d.appliedPreview[i] = false
                        d.pbrFp[i] = -2
                        d.appliedShaderPath[i] = if (litMaterialSupported) "prim_lit_jelly" else "prim_jelly"
                        d.appliedPbrAlpha[i] = AVATAR_SKIN_PBR.alphaMode.name
                        d.appliedInvisibleTex[i] = false
                        d.appliedFaceAlpha[i] = 1f
                        d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                    }
                    d.pendingExtendedTextures = null
                    d.appliedJellyDoll = true
                },
                destroySilhouetteResources = {
                    destroyAvatarSilhouetteResources(o.localId)
                },
            )
            return
        }
        if (d.appliedJellyDoll) {
            d.appliedJellyDoll = false
            for (i in d.faces.indices) d.pbrFp[i] = Int.MIN_VALUE
        }
        val appState = session.scene.avatarAppearance(o.fullId)
        val prioritize = auroraSettings.progressiveAvatarStreaming
        val targetDim = J2kHeader.recommendedTargetDimension(
            distanceMeters = distMeters,
            boundingRadiusMeters = 1.0f,
            maxDimension = textureFetcherRef.maxDimension,
            discardBoost = currentBudget.distantDiscardBoost,
            isAvatarOrAttachment = true,
        )
        val prioTier = if (d.isSelfAvatar) {
            PriorityTextureLoadQueue.TIER_SELF_AVATAR
        } else {
            PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD
        }

        val faceCount = d.faces.size
        val resolvedIds = arrayOfNulls<UUID>(faceCount)
        val resolvedTextures = arrayOfNulls<GpuTexture>(faceCount)
        val resolvedHidden = BooleanArray(faceCount)
        val resolvedInvisible = BooleanArray(faceCount)
        var anyPendingBodyTex = false
        var anyMouselookHeadHidden = false

        val selfBomOverride: ((Int) -> UUID?)? = if (d.isSelfAvatar) session.localTextures::resolveBomOverride else null
        for (i in d.faces.indices) {
            val f = d.faces[i]
            val slot = AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrElse(f.faceIndex) { AvatarTextureSlots.UPPER_BAKED }
            val mouselookHeadHidden = renderDebugFilter.shouldHideClassicAvatarSlotInMouselook(
                isSelfAvatar = d.isSelfAvatar,
                bakedSlot = slot,
                isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
            )
            if (mouselookHeadHidden) anyMouselookHeadHidden = true
            val bomHidden = avatarRenderer.isClassicSlotHidden(o.localId, slot) ||
                (mouselookHeadHidden && d.headEntity == 0)
            val rawId = AvatarAppearanceResolver.bakedTextureFor(slot, appState, o.textures, selfBomOverride)
            val resolved = AvatarAppearanceResolver.resolveTexture(rawId, appState, o.textures, selfBomOverride)
            val effectiveId = resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = resolved.textureId,
                isJelly = false,
                isHiddenByBomOrMouselook = bomHidden,
                isInvisible = resolved.isInvisible,
                override = rlvaCameraTextureOverride,
            )
            val tex = effectiveId?.let { id ->
                val res = gpuTextures.get(
                    id = id,
                    highPriority = prioritize,
                    targetMaxDimension = targetDim,
                    colorSpace = TextureColorSpace.SRGB,
                    allowCompactRgb565 = true,
                )
                if (res == null || res.isPreviewMip) {
                    gpuTextures.enqueuePriority(
                        id = id,
                        priorityTier = prioTier,
                        distanceSq = distMeters * distMeters,
                        targetMaxDimension = targetDim,
                        highPriority = prioritize,
                        colorSpace = TextureColorSpace.SRGB,
                        allowCompactRgb565 = true,
                    )
                }
                res
            }
            val hidden = bomHidden || resolved.isInvisible || (tex?.isFullyTransparent == true)
            resolvedIds[i] = effectiveId
            resolvedTextures[i] = tex
            resolvedHidden[i] = hidden
            resolvedInvisible[i] = resolved.isInvisible
            if (!hidden && effectiveId != null && tex == null) {
                anyPendingBodyTex = true
                d.desiredBase[i] = effectiveId
            }
        }
        if (d.headEntity != 0) {
            syncDrawnMouselookLayers(d, o, d.mouselookSelfHidden, anyMouselookHeadHidden)
        }

        val worldPosZ = session.scene.worldTransform(o)?.first?.z ?: o.position.z
        val revealSnap = avatarRevealCoordinator.updateAvatar(
            avatarLocalId = o.localId,
            nowMs = SharedAvatarRevealCoordinator.monotonicTimeMs(),
            worldPosZ = worldPosZ,
            avatarScaleZ = o.scale.z,
            hasPendingBodyTextures = anyPendingBodyTex,
            hasPendingRiggedAttachments = o.localId in pendingRiggedAttachmentOwners,
            isJellyDolled = false,
            mode = auroraSettings.avatarLoadingSilhouetteMode,
            batterySaverEnabled = effectiveBatterySaver,
            governorTier = currentBudget.tier,
        )

        if (revealSnap.phase == AvatarLoadPhase.LOADING) {
            destroyAvatarSilhouetteOverlay(o.localId)
            val (silMi, usesCustomSilhouette) = obtainLoadingAvatarSilhouetteMaterial(o.localId, revealSnap)
            val shaderPathLabel = if (usesCustomSilhouette) {
                if (revealSnap.useLightweightFallback) "avatar_silhouette_lightweight" else "avatar_silhouette"
            } else {
                "prim_blend_silhouette_fallback"
            }
            for (i in d.faces.indices) {
                val hidden = resolvedHidden[i]
                if (hidden) {
                    if (!d.appliedHidden[i] || d.pbrFp[i] != -3) {
                        val hiddenMi = hiddenFaceMaterial(AVATAR_SKIN_PBR)
                        applyFaceMaterialInPlace(d, i, hiddenMi)
                        d.faceMaterials[i] = hiddenMi
                        d.appliedHidden[i] = true
                        d.pbrFp[i] = -3
                        d.appliedShaderPath[i] = "hidden"
                        d.appliedFaceAlpha[i] = 0f
                    }
                    continue
                }
                if (d.pbrFp[i] != -3 || d.appliedHidden[i] || d.appliedShaderPath[i] != shaderPathLabel) {
                    applyFaceMaterialInPlace(d, i, silMi)
                    d.faceMaterials[i] = silMi
                    touchIfUnbound(d.applied[i], null)
                    d.applied[i] = null
                    d.appliedHidden[i] = false
                    d.appliedPreview[i] = false
                    d.pbrFp[i] = -3
                    d.appliedShaderPath[i] = shaderPathLabel
                    d.appliedPbrAlpha[i] = AlphaMode.BLEND.name
                    d.appliedInvisibleTex[i] = false
                    d.appliedFaceAlpha[i] = 0.85f
                }
            }
            forceSync = true
            return
        }

        // Leaving LOADING: rebind every silhouette-bound face before destroying the loading
        // silhouette MaterialInstance so no live renderable primitive references a freed material.
        AvatarSilhouetteLifecycle.rebindFacesBeforeDestroyingLoadingSilhouette(
            faceCount = d.faces.size,
            pbrFp = d.pbrFp,
            hasLoadingSilhouetteMaterial = o.localId in loadingAvatarSilhouetteMaterials,
            rebindFace = { i ->
                val f = d.faces[i]
                val effectiveId = resolvedIds[i]
                val tex = resolvedTextures[i]
                val hidden = resolvedHidden[i]

                if (!hidden && effectiveId != null && tex == null) {
                    d.desiredBase[i] = effectiveId
                    val fallbackCoreLitChanged = litMaterialSupported &&
                        d.appliedCoreLitGeneration[i] != currentCoreLitGeneration
                    val wantFallbackSss = litMaterialSupported &&
                        isClassicAvatarSkinFace(f.faceIndex) &&
                        isAvatarSkinSubsurfaceAllowed(masked = false)
                    val expectedFallbackLabel = when {
                        wantFallbackSss -> "avatar_skin_sss_fallback"
                        litMaterialSupported -> "prim_lit_fallback"
                        else -> "prim_fallback"
                    }
                    val fallbackSssChanged = d.appliedShaderPath[i] != expectedFallbackLabel
                    if (d.appliedHidden[i] || d.pbrFp[i] == Int.MIN_VALUE || fallbackCoreLitChanged || fallbackSssChanged) {
                        val fallbackApp = avatarFallbackAppearance(f.faceIndex)
                        val fallbackMi = when {
                            wantFallbackSss -> materials.faceAvatarSkinSubsurface(fallbackApp, null, AVATAR_SKIN_PBR)
                            litMaterialSupported -> materials.faceLit(fallbackApp, null, AVATAR_SKIN_PBR)
                            else -> materials.face(fallbackApp, null, blend = false, lighting, outputLinear = postProcessingSupported)
                        }
                        applyFaceMaterialInPlace(d, i, fallbackMi)
                        d.faceMaterials[i] = fallbackMi
                        touchIfUnbound(d.applied[i], null)
                        d.applied[i] = null
                        d.appliedHidden[i] = false
                        d.appliedPreview[i] = false
                        d.pbrFp[i] = 0
                        d.appliedShaderPath[i] = expectedFallbackLabel
                        d.appliedPbrAlpha[i] = AVATAR_SKIN_PBR.alphaMode.name
                        d.appliedInvisibleTex[i] = false
                        d.appliedFaceAlpha[i] = 1f
                        d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                    }
                    return@rebindFacesBeforeDestroyingLoadingSilhouette
                }

                val appliedId = if (hidden) null else effectiveId
                val baseIsPreview = !hidden && (tex?.isPreviewMip == true)
                val avatarCoreLitChanged = !hidden &&
                    litMaterialSupported &&
                    d.appliedCoreLitGeneration[i] != currentCoreLitGeneration
                val isMaskedAvatarTex = tex != null && tex.hasAlpha
                val wantAvatarSss = !hidden &&
                    litMaterialSupported &&
                    isClassicAvatarSkinFace(f.faceIndex) &&
                    isAvatarSkinSubsurfaceAllowed(masked = isMaskedAvatarTex)
                val expectedAvatarSssLabel = if (isMaskedAvatarTex) {
                    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
                } else {
                    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS
                }
                val avatarSssChanged = !hidden &&
                    litMaterialSupported &&
                    (d.appliedShaderPath[i] == expectedAvatarSssLabel) != wantAvatarSss
                if (!avatarCoreLitChanged &&
                    !avatarSssChanged &&
                    d.applied[i] == appliedId && d.appliedHidden[i] == hidden &&
                    d.appliedPreview[i] == baseIsPreview && d.pbrFp[i] == 1
                ) {
                    d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                    d.desiredBase[i] = null
                    return@rebindFacesBeforeDestroyingLoadingSilhouette
                }

                val (mi, shaderLabel) = if (hidden) {
                    hiddenFaceMaterial(AVATAR_SKIN_PBR) to "hidden"
                } else {
                    instanceForWithLabel(o, f, tex, pbr = AVATAR_SKIN_PBR, hud = false)
                }
                applyFaceMaterialInPlace(d, i, mi)
                d.faceMaterials[i] = mi
                touchIfUnbound(d.applied[i], appliedId)
                d.applied[i] = appliedId
                d.desiredBase[i] = null
                d.appliedHidden[i] = hidden
                d.appliedPreview[i] = baseIsPreview
                d.pbrFp[i] = 1
                d.appliedShaderPath[i] = shaderLabel
                d.appliedPbrAlpha[i] = AVATAR_SKIN_PBR.alphaMode.name
                d.appliedInvisibleTex[i] = resolvedInvisible[i]
                d.appliedFaceAlpha[i] = if (hidden) 0f else 1f
                d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
            },
            destroyLoadingSilhouetteMaterial = {
                destroyLoadingAvatarSilhouetteMaterial(o.localId)
            },
        )

        if (revealSnap.phase == AvatarLoadPhase.REVEALING) {
            syncAvatarSilhouetteOverlay(o.localId, d, revealSnap)
            forceSync = true
        } else {
            destroyAvatarSilhouetteOverlay(o.localId)
        }
    }
}

internal fun WorldRendererMaterialTextureDelegate.syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId: Long, d: Drawn) {
    with(host) {
        val overlay = avatarSilhouetteOverlays[avatarLocalId] ?: return
        if (overlay.morphTargetBuffer !== d.morphTargetBuffer) {
            destroyAvatarSilhouetteOverlay(avatarLocalId)
            forceSync = true
            return
        }
        overlay.appliedVertexMorphRevision = AvatarSilhouetteLifecycle.syncOverlayMorphWeights(
            hasMorphBuffer = overlay.morphTargetBuffer != null,
            overlayMorphRevision = overlay.appliedVertexMorphRevision,
            drawnMorphRevision = d.appliedVertexMorphRevision,
            uploadWeights = {
                avatarRenderer.applyMorphWeightsToEntity(overlay.entity, d.appliedVertexMorphs, rm)
            },
        )
        overlay.appliedPoseRevision = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = overlay.isGpuSkinned,
            boneCount = overlay.boneCount,
            overlayPoseRevision = overlay.appliedPoseRevision,
            drawnPoseRevision = d.appliedPoseRevision,
            copyTransform = {
                val dstTi = tm.getInstance(overlay.entity)
                if (dstTi != 0) {
                    tm.setTransform(dstTi, d.tx)
                }
            },
            uploadBones = {
                val fallbackScaleZ = session.scene.get(avatarLocalId)?.scale?.z ?: AvatarRig.REST_HEIGHT
                avatarRenderer.uploadBonesToEntity(
                    entity = overlay.entity,
                    drawn = d,
                    isSystemAvatar = true,
                    objectLocalId = avatarLocalId,
                    fallbackScaleZ = fallbackScaleZ,
                    rm = rm,
                )
            },
        )
    }
}

internal fun WorldRendererMaterialTextureDelegate.destroyAvatarSilhouetteOverlay(avatarLocalId: Long) {
    with(host) {
        val overlay = avatarSilhouetteOverlays.remove(avatarLocalId) ?: return
        scene.remove(overlay.entity)
        engine.destroyEntity(overlay.entity)
        EntityManager.get().destroy(overlay.entity)
        if (overlay.ownsMaterialInstance && safeMaterialNativeObject(overlay.materialInstance) != 0L) {
            engine.destroyMaterialInstance(overlay.materialInstance)
        }
    }
}

internal fun WorldRendererMaterialTextureDelegate.destroyLoadingAvatarSilhouetteMaterial(avatarLocalId: Long) {
    with(host) {
        val entry = loadingAvatarSilhouetteMaterials.remove(avatarLocalId) ?: return
        if (entry.second && safeMaterialNativeObject(entry.first) != 0L) {
            engine.destroyMaterialInstance(entry.first)
        }
    }
}

internal fun WorldRendererMaterialTextureDelegate.destroyAvatarSilhouetteResourcesImpl(avatarLocalId: Long) {
    with(host) {
        destroyAvatarSilhouetteOverlay(avatarLocalId)
        destroyLoadingAvatarSilhouetteMaterial(avatarLocalId)
    }
}
