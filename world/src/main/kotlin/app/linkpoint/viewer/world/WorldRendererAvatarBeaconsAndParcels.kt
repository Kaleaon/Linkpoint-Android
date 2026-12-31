package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.parcel.ParcelOverlayGeometry
import app.linkpoint.core.scene.*
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import java.util.UUID
import kotlin.math.sin

private fun WorldRendererAvatarEffectsDelegate.ensureBeaconFace(): GpuFace? {
    with(host) {
        beaconFace?.let { return it }
        val cyl = PrimVolume.build(PrimParams(profileCurve = 0x00, pathCurve = 16)).faces.firstOrNull() ?: return null
        return Geometry.upload(engine, cyl).also { beaconFace = it }
    }
}

private fun WorldRendererAvatarEffectsDelegate.categoryBeaconMaterial(category: BeaconCategory): MaterialInstance {
    with(host) {
        categoryBeaconMaterials[category]?.let { return it }
        val customMi = materials.createBeaconInstance(category.r, category.g, category.b, category.a)
        val mi = customMi ?: materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(category.r, category.g, category.b, 0.48f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.85f,
                fullbright = true,
            ),
            null,
            blend = true,
            light = lighting,
        )
        categoryBeaconMaterials[category] = mi
        categoryBeaconCustomFilamat[category] = customMi != null
        return mi
    }
}

/** Keep the 3D Area Search sky-column beacon and pooled category beacons synced. */
internal fun WorldRendererAvatarEffectsDelegate.syncBeacon(now: Long) {
    with(host) {
        val b = activeBeacon
        if (b == null) {
            if (beaconAddedToScene && beaconEntity != 0) {
                scene.remove(beaconEntity)
                beaconAddedToScene = false
            }
        } else {
            if (beaconEntity == 0) {
                val face = ensureBeaconFace()
                if (face != null) {
                    val customMi = materials.createBeaconInstance(0.15f, 0.92f, 1.0f, 0.78f)
                    val mi = customMi ?: materials.face(
                        FaceAppearance(
                            textureId = UUID(0L, 0L),
                            color = floatArrayOf(0.15f, 0.92f, 1.0f, 0.42f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0.85f,
                            fullbright = true,
                        ),
                        null,
                        blend = true,
                        light = lighting,
                    )
                    beaconUsesCustomFilamat = customMi != null
                    val ent = EntityManager.get().create()
                    tm.create(ent)
                    RenderableManager.Builder(1)
                        .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
                        .material(0, mi)
                        .boundingBox(Box(0f, 0f, 0f, 1f, 1f, 40f))
                        .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                        .culling(false)
                        .castShadows(false)
                        .receiveShadows(false)
                        .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                        .build(engine, ent)
                    beaconEntity = ent
                    beaconMaterial = mi
                }
            }
            if (beaconEntity != 0) {
                if (!beaconAddedToScene) {
                    scene.addEntity(beaconEntity)
                    beaconAddedToScene = true
                }
                if (beaconUsesCustomFilamat) {
                    beaconMaterial?.setParameter("timeSeconds", elapsedSeconds)
                }
                val pulse = 0.22f + 0.06f * sin(elapsedSeconds * 3.5f)
                Geometry.transform(
                    b.position.x, b.position.y, b.position.z + 24f,
                    0f, 0f, 0f, 1f,
                    pulse, pulse, 48f,
                    out = scratchTx,
                )
                tm.setTransform(tm.getInstance(beaconEntity), scratchTx)
            }
        }

        syncCategoryBeacons(renderDebugFilter, now)
        syncObjectUpdateBlips(renderDebugFilter, now)
        physicsOverlayRenderer.sync(
            engine = engine,
            scene = scene,
            tm = tm,
            materials = materials,
            lighting = lighting,
            filter = renderDebugFilter,
            cameraPos = Vec3(camPos[0], camPos[1], camPos[2]),
            maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
            nowNanos = now,
        )
        parcelHighlightOverlayRenderer.sync(
            engine = engine,
            scene = scene,
            tm = tm,
            materials = materials,
            lighting = lighting,
            highlightedLocalIds = parcelHighlightedLocalIds,
            cameraPos = Vec3(camPos[0], camPos[1], camPos[2]),
            deviceTier = deviceTier,
            nowNanos = now,
        )
        val metaCamPos = Vec3(camPos[0], camPos[1], camPos[2])
        val metaCamForward = (lastCameraPose.center - lastCameraPose.eye)
            .normalized(1e-6f, Vec3(1f, 0f, 0f))
        renderMetadataOverlayRenderer.sync(
            engine = engine,
            scene = scene,
            materials = materials,
            filter = renderDebugFilter,
            cameraPos = metaCamPos,
            cameraForward = metaCamForward,
            maxDrawDistanceMeters = effectiveDrawDistanceMeters(),
            nowNanos = now,
            avatarPoseProvider = { avatarRenderer.poseFor(it) },
            meshFacesProvider = { obj ->
                obj.sculpt?.takeIf { it.kind == app.linkpoint.core.scene.SculptKind.MESH }
                    ?.let { meshes.peek(it.assetId)?.faces }
            },
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
            budgetTier = currentBudget.tier,
        )
        syncParcelOverlay()
    }
}

internal fun WorldRendererAvatarEffectsDelegate.resetParcelOverlaySyncState() {
    with(host) {
        lastParcelOverlayVersion = -1
        lastParcelTerrainVersion = -1
        lastParcelShowPropertyLines = false
        lastParcelShowLandOwners = false
        lastParcelBanLineMode = BanLineMode.HIDE
        lastParcelAvatarCellX = -1
        lastParcelAvatarCellY = -1
    }
}

internal fun WorldRendererAvatarEffectsDelegate.clearParcelOverlayRenderables(resetSyncState: Boolean = false) {
    with(host) {
        for (ent in parcelOverlayEntities) {
            scene.remove(ent)
            engine.destroyEntity(ent)
            EntityManager.get().destroy(ent)
        }
        parcelOverlayEntities.clear()
        for (face in parcelOverlayFaces) {
            face.destroy(engine)
        }
        parcelOverlayFaces.clear()
        parcelOverlayGeometryBytes = 0L
        if (resetSyncState) {
            resetParcelOverlaySyncState()
        }
    }
}

/**
 * Keep 3D terrain-draped parcel property lines, land ownership tints, and 40m ban-line fences
 * synced with [ViewerSession.parcelOverlay] and [ViewerSession.heightmap], rebuilding only
 * when version, toggles, or quantized avatar cell (for ban lines) change.
 */
private fun WorldRendererAvatarEffectsDelegate.syncParcelOverlay() {
    with(host) {
        val filter = renderDebugFilter
        val effectivePropertyLines = showPropertyLines || filter.showPropertyLines
        val effectiveLandOwners = showLandOwners || filter.showLandOwners
        val effectiveBanMode = if (banLineMode != BanLineMode.HIDE) banLineMode else filter.banLineMode

        if (!effectivePropertyLines && !effectiveLandOwners && effectiveBanMode == BanLineMode.HIDE) {
            if (parcelOverlayEntities.isNotEmpty() || lastParcelOverlayVersion != -1) {
                clearParcelOverlayRenderables(resetSyncState = true)
            }
            return
        }

        val avatarPos = session.agentPosition.value
        val trackAvatarCell = effectiveBanMode != BanLineMode.HIDE &&
            avatarPos != null &&
            session.parcelOverlayState.hasAnyRestrictedCells
        val cellX = if (trackAvatarCell) {
            ParcelOverlayGeometry.quantizeAvatarCoord(avatarPos.x, effectiveBanMode)
        } else {
            -1
        }
        val cellY = if (trackAvatarCell) {
            ParcelOverlayGeometry.quantizeAvatarCoord(avatarPos.y, effectiveBanMode)
        } else {
            -1
        }

        val overlayVersion = session.parcelOverlayState.version
        val terrainVersion = session.heightmap.version
        if (
            overlayVersion == lastParcelOverlayVersion &&
            terrainVersion == lastParcelTerrainVersion &&
            effectivePropertyLines == lastParcelShowPropertyLines &&
            effectiveLandOwners == lastParcelShowLandOwners &&
            effectiveBanMode == lastParcelBanLineMode &&
            cellX == lastParcelAvatarCellX &&
            cellY == lastParcelAvatarCellY
        ) {
            return
        }

        clearParcelOverlayRenderables()
        lastParcelOverlayVersion = overlayVersion
        lastParcelTerrainVersion = terrainVersion
        lastParcelShowPropertyLines = effectivePropertyLines
        lastParcelShowLandOwners = effectiveLandOwners
        lastParcelBanLineMode = effectiveBanMode
        lastParcelAvatarCellX = cellX
        lastParcelAvatarCellY = cellY

        val meshSet = ParcelOverlayGeometry.build(
            snapshot = session.parcelOverlayState.snapshot(),
            heightmap = session.heightmap,
            showPropertyLines = effectivePropertyLines,
            showLandOwners = effectiveLandOwners,
            banLineMode = effectiveBanMode,
            avatarPos = avatarPos,
        )
        if (meshSet.isEmpty) return

        for (layer in meshSet.allLayers()) {
            val gpuFace = Geometry.upload(engine, layer.face)
            val mi = materials.face(
                FaceAppearance(
                    textureId = UUID(0L, 0L),
                    color = layer.color,
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0.25f,
                    fullbright = true,
                ),
                null,
                blend = true,
                light = lighting,
                doubleSided = true,
            )
            val ent = EntityManager.get().create()
            tm.create(ent)
            RenderableManager.Builder(1)
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, gpuFace.indexOffset, gpuFace.indexCount)
                .material(0, mi)
                .boundingBox(gpuFace.bounds)
                .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                .build(engine, ent)
            scene.addEntity(ent)
            parcelOverlayEntities.add(ent)
            parcelOverlayFaces.add(gpuFace)
            parcelOverlayGeometryBytes += gpuFace.estimatedGpuBytes()
        }
    }
}

internal fun WorldRendererAvatarEffectsDelegate.destroyCategoryBeaconResources() {
    with(host) {
        for (i in categoryBeaconEntities.indices) {
            val ent = categoryBeaconEntities[i]
            if (categoryBeaconInScene[i]) scene.remove(ent)
            engine.destroyEntity(ent)
            EntityManager.get().destroy(ent)
        }
        categoryBeaconEntities.clear()
        categoryBeaconInScene.clear()
        categoryBeaconAssignedCategory.clear()
        for ((cat, mi) in categoryBeaconMaterials) {
            if (categoryBeaconCustomFilamat[cat] == true) {
                engine.destroyMaterialInstance(mi)
            }
        }
        categoryBeaconMaterials.clear()
        categoryBeaconCustomFilamat.clear()
        categoryBeaconCollector.clear()
    }
}

private fun WorldRendererAvatarEffectsDelegate.trimCategoryBeaconEntities(maxEntities: Int) {
    with(host) {
        val targetSize = maxEntities.coerceAtLeast(0)
        while (categoryBeaconEntities.size > targetSize) {
            val lastIdx = categoryBeaconEntities.lastIndex
            val ent = categoryBeaconEntities.removeAt(lastIdx)
            val inScene = categoryBeaconInScene.removeAt(lastIdx)
            categoryBeaconAssignedCategory.removeAt(lastIdx)
            if (inScene) scene.remove(ent)
            engine.destroyEntity(ent)
            EntityManager.get().destroy(ent)
        }
    }
}

private fun WorldRendererAvatarEffectsDelegate.syncCategoryBeacons(filter: RenderDebugFilter, now: Long) {
    with(host) {
        if (!filter.hasActiveCategoryBeacons) {
            if (categoryBeaconEntities.isNotEmpty() || categoryBeaconMaterials.isNotEmpty()) {
                destroyCategoryBeaconResources()
            } else {
                categoryBeaconCollector.clear()
            }
            return
        }
        val effectsBudget = resolveEffectsBudget()
        val maxBeacons = effectsBudget.maxCategoryBeacons
        trimCategoryBeaconEntities(maxBeacons)
        val effectiveRangeMeters = minOf(filter.beaconRangeMeters, effectiveDrawDistanceMeters()).coerceAtLeast(0f)
        val baseWidth = filter.beaconWidthMeters.coerceIn(
            RenderDebugFilter.MIN_BEACON_WIDTH_METERS,
            RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
        )
        val lookAt = lastCameraPose.center
        val beacons = categoryBeaconCollector.collect(
            scene = session.scene,
            cameraPosX = camPos[0],
            cameraPosY = camPos[1],
            cameraPosZ = camPos[2],
            cameraLookAtX = lookAt.x,
            cameraLookAtY = lookAt.y,
            cameraLookAtZ = lookAt.z,
            enabledCategoryMask = filter.enabledBeaconCategoryMask,
            maxRangeMeters = effectiveRangeMeters,
            maxBeacons = maxBeacons,
            refreshIntervalNs = effectsBudget.categoryBeaconRefreshIntervalNs,
            nowNanos = now,
            frustumCuller = frustumCuller,
            columnHeightMeters = BeaconClassifier.DEFAULT_COLUMN_HEIGHT_METERS,
            columnHalfWidthMeters = baseWidth,
        )
        if (beacons.isEmpty()) {
            for (i in categoryBeaconEntities.indices) {
                if (categoryBeaconInScene[i]) {
                    scene.remove(categoryBeaconEntities[i])
                    categoryBeaconInScene[i] = false
                }
            }
            return
        }
        val face = ensureBeaconFace() ?: return
        val pulseScale = baseWidth * (1f + 0.12f * sin(elapsedSeconds * 3.5f))
        for ((cat, mi) in categoryBeaconMaterials) {
            if (categoryBeaconCustomFilamat[cat] == true) {
                mi.setParameter("timeSeconds", elapsedSeconds)
            }
        }
        for (i in beacons.indices) {
            val cb = beacons[i]
            val mi = categoryBeaconMaterial(cb.category)
            if (i >= categoryBeaconEntities.size) {
                val ent = EntityManager.get().create()
                tm.create(ent)
                RenderableManager.Builder(1)
                    .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
                    .material(0, mi)
                    .boundingBox(face.bounds)
                    .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(true)
                    .castShadows(false)
                    .receiveShadows(false)
                    .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                    .build(engine, ent)
                categoryBeaconEntities.add(ent)
                categoryBeaconInScene.add(false)
                categoryBeaconAssignedCategory.add(cb.category)
            }
            val ent = categoryBeaconEntities[i]
            if (categoryBeaconAssignedCategory[i] != cb.category) {
                val ri = rm.getInstance(ent)
                if (ri != 0) rm.setMaterialInstanceAt(ri, 0, mi)
                categoryBeaconAssignedCategory[i] = cb.category
            }
            if (!categoryBeaconInScene[i]) {
                scene.addEntity(ent)
                categoryBeaconInScene[i] = true
            }
            Geometry.transform(
                cb.position.x,
                cb.position.y,
                cb.position.z + BeaconClassifier.DEFAULT_COLUMN_HEIGHT_METERS * 0.5f,
                0f,
                0f,
                0f,
                1f,
                pulseScale,
                pulseScale,
                BeaconClassifier.DEFAULT_COLUMN_HEIGHT_METERS,
                out = scratchTx,
            )
            tm.setTransform(tm.getInstance(ent), scratchTx)
        }
        for (i in beacons.size until categoryBeaconEntities.size) {
            if (categoryBeaconInScene[i]) {
                scene.remove(categoryBeaconEntities[i])
                categoryBeaconInScene[i] = false
            }
        }
    }
}

internal fun WorldRendererAvatarEffectsDelegate.destroyObjectUpdateBlipResources() {
    host.destroyObjectUpdateBlipResourcesImpl()
}
