package app.linkpoint.viewer.data

import androidx.core.content.edit
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.UUID

/**
 * Stable grid-scoped identity for a parcel venue profile.
 *
 * Matches primarily by `(gridScope, parcelId)` when the simulator provides a non-zero
 * [ParcelInfo.parcelId] UUID, falling back to `(gridScope, regionHandle, parcelLocalId)` when
 * a UUID is unavailable.
 */
@Serializable
data class ParcelVenueKey(
    val gridScope: String,
    val parcelId: String? = null,
    val regionHandle: Long? = null,
    val parcelLocalId: Int? = null,
) {
    val normalizedParcelId: String?
        get() = normalizeUuid(parcelId)

    val hasFallbackIdentity: Boolean
        get() = regionHandle != null && regionHandle != 0L && parcelLocalId != null && parcelLocalId > 0

    val isValid: Boolean
        get() = gridScope.isNotBlank() && (normalizedParcelId != null || hasFallbackIdentity)

    /** Canonical identifier for equality, deduplication, and test tags. */
    val stableId: String?
        get() = when {
            gridScope.isBlank() -> null
            normalizedParcelId != null -> "${gridScope.trim()}:uuid:$normalizedParcelId"
            hasFallbackIdentity -> "${gridScope.trim()}:local:$regionHandle:$parcelLocalId"
            else -> null
        }

    fun sanitized(canonicalGridScope: String = gridScope.trim()): ParcelVenueKey = ParcelVenueKey(
        gridScope = canonicalGridScope,
        parcelId = normalizedParcelId,
        regionHandle = regionHandle?.takeIf { it != 0L },
        parcelLocalId = parcelLocalId?.takeIf { it > 0 },
    )

    fun matches(
        targetGridScope: String,
        targetParcelId: String?,
        targetRegionHandle: Long?,
        targetParcelLocalId: Int?,
    ): Boolean {
        if (!gridScope.equals(targetGridScope.trim(), ignoreCase = false)) return false
        val selfUuid = normalizedParcelId
        val otherUuid = normalizeUuid(targetParcelId)
        if (selfUuid != null && otherUuid != null) {
            return selfUuid == otherUuid
        }
        return hasFallbackIdentity &&
            targetRegionHandle != null &&
            targetRegionHandle != 0L &&
            targetParcelLocalId != null &&
            targetParcelLocalId > 0 &&
            regionHandle == targetRegionHandle &&
            parcelLocalId == targetParcelLocalId
    }

    fun matches(other: ParcelVenueKey): Boolean = matches(
        targetGridScope = other.gridScope,
        targetParcelId = other.parcelId,
        targetRegionHandle = other.regionHandle,
        targetParcelLocalId = other.parcelLocalId,
    )

    companion object {
        private val ZERO_UUID = UUID(0L, 0L)

        fun normalizeUuid(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull() ?: return null
            if (parsed == ZERO_UUID) return null
            return parsed.toString().lowercase(Locale.US)
        }

        fun normalizeUuid(uuid: UUID?): String? {
            if (uuid == null || uuid == ZERO_UUID) return null
            return uuid.toString().lowercase(Locale.US)
        }

        fun fromParcel(
            gridScope: String,
            regionHandle: Long?,
            parcel: ParcelInfo,
        ): ParcelVenueKey? {
            val cleanScope = gridScope.trim()
            if (cleanScope.isEmpty()) return null
            val key = ParcelVenueKey(
                gridScope = cleanScope,
                parcelId = normalizeUuid(parcel.parcelId),
                regionHandle = regionHandle?.takeIf { it != 0L },
                parcelLocalId = parcel.localId.takeIf { it > 0 },
            )
            return key.takeIf { it.isValid }
        }
    }
}

/**
 * Replaces non-finite float values with safe defaults and clamps every field of a
 * [GraphicsQualitySnapshot] to valid [RenderSettingBounds] for venue profile persistence.
 */
internal fun GraphicsQualitySnapshot.sanitizedForVenue(): GraphicsQualitySnapshot = copy(
    drawDistanceMeters = if (drawDistanceMeters.isFinite()) {
        drawDistanceMeters
    } else {
        RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS
    },
    lodFactor = if (lodFactor.isFinite()) {
        lodFactor
    } else {
        RenderSettingBounds.DEFAULT_LOD_FACTOR
    },
    shadowResolutionScale = if (shadowResolutionScale.isFinite()) {
        shadowResolutionScale
    } else {
        1.0f
    },
    avatarPhysicsDetail = if (avatarPhysicsDetail.isFinite()) {
        avatarPhysicsDetail
    } else {
        RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL
    },
    anisotropyLevel = if (anisotropyLevel.isFinite()) {
        anisotropyLevel
    } else {
        RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL
    },
    avatarLodFactor = if (avatarLodFactor.isFinite()) {
        avatarLodFactor
    } else {
        RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR
    },
    avatarDrawDistanceMeters = if (avatarDrawDistanceMeters.isFinite()) {
        avatarDrawDistanceMeters
    } else {
        RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS
    },
).clamped()

@Serializable
private data class ParcelVenueGraphicsSnapshotSurrogate(
    val drawDistanceMeters: Float = RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS,
    val maxDrawnObjects: Int = RenderSettingBounds.DEFAULT_DRAWN_OBJECTS,
    val lodFactor: Float = RenderSettingBounds.DEFAULT_LOD_FACTOR,
    val dynamicResolutionEnabled: Boolean = true,
    val shadowDetail: Int = 1,
    val shadowResolutionScale: Float = 1.0f,
    val glowOn: Boolean = true,
    val bounceLightLevel: Int = 0,
    val adaptiveExposure: Boolean = false,
    val dynamicSkyIbl: Boolean = true,
    val gpuSkinningEnabled: Boolean = true,
    val vramBudgetMb: Int = 256,
    val maxAvatarComplexity: Int = ParcelVenueSnapshot.DEFAULT_MAX_AVATAR_COMPLEXITY,
    val antiAliasingModeKey: String = AntiAliasingMode.DEFAULT.key,
    val ssaoQualityKey: String = SsaoQuality.DEFAULT.key,
    val ssrEnabled: Boolean = false,
    val maxTextureDimension: Int = RenderSettingBounds.DEFAULT_MAX_TEXTURE_DIMENSION,
    val keepWorldSceneInBackground: Boolean = true,
    val predictiveTexturePreloading: Boolean = true,
    val auroraGodRaysEnabled: Boolean = true,
    val auroraSkyEnabled: Boolean = true,
    val pbrMaterialsEnabled: Boolean = true,
    val avatarPhysicsDetail: Float = RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL,
    val maxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
    val basePresetLevel: Int = RenderSettingBounds.DEFAULT_BASE_PRESET_LEVEL,
    val anisotropyLevel: Float = RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL,
    val terrainTriplanarEnabled: Boolean = false,
    val volumetricCloudsEnabled: Boolean = false,
    val softShadowPcssEnabled: Boolean = false,
    val effectsBudgetTierKey: String = EffectsBudgetTier.DEFAULT.key,
    val avatarLodFactor: Float = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR,
    val avatarPbrMaterialsModeKey: String = AvatarPbrMaterialsMode.DEFAULT.key,
    val avatarDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS,
    val maxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
    val governorDegradationPriorityKey: String = GovernorDegradationPriority.DEFAULT.key,
) {
    fun toSnapshot(): GraphicsQualitySnapshot = GraphicsQualitySnapshot(
        drawDistanceMeters = drawDistanceMeters,
        maxDrawnObjects = maxDrawnObjects,
        lodFactor = lodFactor,
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        shadowDetail = shadowDetail,
        shadowResolutionScale = shadowResolutionScale,
        glowOn = glowOn,
        bounceLightLevel = bounceLightLevel,
        adaptiveExposure = adaptiveExposure,
        dynamicSkyIbl = dynamicSkyIbl,
        gpuSkinningEnabled = gpuSkinningEnabled,
        vramBudgetMb = vramBudgetMb,
        maxAvatarComplexity = maxAvatarComplexity,
        antiAliasingMode = AntiAliasingMode.byKey(antiAliasingModeKey),
        ssaoQuality = SsaoQuality.byKey(ssaoQualityKey),
        ssrEnabled = ssrEnabled,
        maxTextureDimension = maxTextureDimension,
        keepWorldSceneInBackground = keepWorldSceneInBackground,
        predictiveTexturePreloading = predictiveTexturePreloading,
        auroraGodRaysEnabled = auroraGodRaysEnabled,
        auroraSkyEnabled = auroraSkyEnabled,
        pbrMaterialsEnabled = pbrMaterialsEnabled,
        avatarPhysicsDetail = avatarPhysicsDetail,
        maxNonImpostorAvatars = maxNonImpostorAvatars,
        basePresetLevel = basePresetLevel,
        anisotropyLevel = anisotropyLevel,
        terrainTriplanarEnabled = terrainTriplanarEnabled,
        volumetricCloudsEnabled = volumetricCloudsEnabled,
        softShadowPcssEnabled = softShadowPcssEnabled,
        effectsBudgetTier = EffectsBudgetTier.byKey(effectsBudgetTierKey),
        avatarLodFactor = avatarLodFactor,
        avatarPbrMaterialsMode = AvatarPbrMaterialsMode.byKey(avatarPbrMaterialsModeKey),
        avatarDrawDistanceMeters = avatarDrawDistanceMeters,
        maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
        governorDegradationPriority = GovernorDegradationPriority.byKey(governorDegradationPriorityKey),
    ).sanitizedForVenue()

    companion object {
        fun fromSnapshot(snapshot: GraphicsQualitySnapshot): ParcelVenueGraphicsSnapshotSurrogate {
            val s = snapshot.sanitizedForVenue()
            return ParcelVenueGraphicsSnapshotSurrogate(
                drawDistanceMeters = s.drawDistanceMeters,
                maxDrawnObjects = s.maxDrawnObjects,
                lodFactor = s.lodFactor,
                dynamicResolutionEnabled = s.dynamicResolutionEnabled,
                shadowDetail = s.shadowDetail,
                shadowResolutionScale = s.shadowResolutionScale,
                glowOn = s.glowOn,
                bounceLightLevel = s.bounceLightLevel,
                adaptiveExposure = s.adaptiveExposure,
                dynamicSkyIbl = s.dynamicSkyIbl,
                gpuSkinningEnabled = s.gpuSkinningEnabled,
                vramBudgetMb = s.vramBudgetMb,
                maxAvatarComplexity = s.maxAvatarComplexity,
                antiAliasingModeKey = s.antiAliasingMode.key,
                ssaoQualityKey = s.ssaoQuality.key,
                ssrEnabled = s.ssrEnabled,
                maxTextureDimension = s.maxTextureDimension,
                keepWorldSceneInBackground = s.keepWorldSceneInBackground,
                predictiveTexturePreloading = s.predictiveTexturePreloading,
                auroraGodRaysEnabled = s.auroraGodRaysEnabled,
                auroraSkyEnabled = s.auroraSkyEnabled,
                pbrMaterialsEnabled = s.pbrMaterialsEnabled,
                avatarPhysicsDetail = s.avatarPhysicsDetail,
                maxNonImpostorAvatars = s.maxNonImpostorAvatars,
                basePresetLevel = s.basePresetLevel,
                anisotropyLevel = s.anisotropyLevel,
                terrainTriplanarEnabled = s.terrainTriplanarEnabled,
                volumetricCloudsEnabled = s.volumetricCloudsEnabled,
                softShadowPcssEnabled = s.softShadowPcssEnabled,
                effectsBudgetTierKey = s.effectsBudgetTier.key,
                avatarLodFactor = s.avatarLodFactor,
                avatarPbrMaterialsModeKey = s.avatarPbrMaterialsMode.key,
                avatarDrawDistanceMeters = s.avatarDrawDistanceMeters,
                maxAttachmentsPerAvatar = s.maxAttachmentsPerAvatar,
                governorDegradationPriorityKey = s.governorDegradationPriority.key,
            )
        }
    }
}

/**
 * Custom [KSerializer] for embedding [GraphicsQualitySnapshot] (defined in `:viewer-contracts`
 * without serialization IR) inside [ParcelVenueSnapshot].
 */
object ParcelVenueGraphicsSnapshotSerializer : KSerializer<GraphicsQualitySnapshot> {
    private val delegate = ParcelVenueGraphicsSnapshotSurrogate.serializer()

    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: GraphicsQualitySnapshot) {
        encoder.encodeSerializableValue(delegate, ParcelVenueGraphicsSnapshotSurrogate.fromSnapshot(value))
    }

    override fun deserialize(decoder: Decoder): GraphicsQualitySnapshot = decoder.decodeSerializableValue(delegate).toSnapshot()
}

/**
 * Typed snapshot of per-parcel visual, avatar rendering budget, governor priority, friends-only,
 * audio, voice, and minimap overrides.
 */
@Serializable
data class ParcelVenueSnapshot(
    val graphicsPresetKey: String? = null,
    val drawDistanceMeters: Float = DEFAULT_DRAW_DISTANCE_METERS,
    val maxAvatarComplexity: Int = DEFAULT_MAX_AVATAR_COMPLEXITY,
    val musicOn: Boolean = true,
    val musicVolume: Float = DEFAULT_MUSIC_VOLUME,
    val mediaOn: Boolean = true,
    val voiceMuted: Boolean = false,
    val miniMapVisible: Boolean = false,
    @Serializable(with = ParcelVenueGraphicsSnapshotSerializer::class)
    val graphicsSnapshot: GraphicsQualitySnapshot? = null,
    val governorDegradationPriorityKey: String? = null,
    val renderFriendsOnly: Boolean? = null,
) {
    fun sanitized(): ParcelVenueSnapshot = copy(
        graphicsPresetKey = graphicsPresetKey?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() },
        drawDistanceMeters = if (drawDistanceMeters.isFinite()) {
            drawDistanceMeters.coerceIn(MIN_DRAW_DISTANCE_METERS, MAX_DRAW_DISTANCE_METERS)
        } else {
            DEFAULT_DRAW_DISTANCE_METERS
        },
        maxAvatarComplexity = RenderSettingBounds.clampMaxAvatarComplexity(maxAvatarComplexity),
        musicVolume = if (musicVolume.isFinite()) {
            musicVolume.coerceIn(0f, 1f)
        } else {
            DEFAULT_MUSIC_VOLUME
        },
        graphicsSnapshot = graphicsSnapshot?.sanitizedForVenue(),
        governorDegradationPriorityKey = governorDegradationPriorityKey
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { GovernorDegradationPriority.byKey(it).key },
        renderFriendsOnly = renderFriendsOnly,
    )

    companion object {
        const val MIN_DRAW_DISTANCE_METERS: Float = 32f
        const val MAX_DRAW_DISTANCE_METERS: Float = 512f
        const val DEFAULT_DRAW_DISTANCE_METERS: Float = 128f
        const val DEFAULT_MAX_AVATAR_COMPLEXITY: Int = 80_000
        const val MAX_AVATAR_COMPLEXITY: Int = RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY
        const val DEFAULT_MUSIC_VOLUME: Float = 0.6f
    }
}

/**
 * Strategy for assigning integer division remainder L$ during a tip split so payout shares always
 * sum exactly to the selected tip pot.
 */
@Serializable
enum class TipSplitRemainderPolicy {
    /** Assigns remainder L$ to the recipient with the largest share (ties broken by list order). */
    PRIMARY_RECIPIENT,

    /** Assigns remainder L$ to the first recipient whose role is "Host" (falling back to primary). */
    HOST,

    /** Assigns remainder L$ to the first recipient in the preset. */
    FIRST_RECIPIENT,
}

/**
 * Single staff/venue recipient entry inside a reusable [TipSplitPreset].
 */
@Serializable
data class TipSplitRecipient(
    val name: String,
    val recipientId: String? = null,
    val role: String = "",
    val percentage: Int,
) {
    val normalizedRecipientId: String?
        get() = ParcelVenueKey.normalizeUuid(recipientId)

    val recipientUuid: UUID?
        get() = normalizedRecipientId?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    fun sanitized(): TipSplitRecipient = copy(
        name = name.trim().take(MAX_NAME_LENGTH),
        recipientId = normalizedRecipientId,
        role = role.trim().take(MAX_ROLE_LENGTH),
        percentage = percentage.coerceIn(0, 100),
    )

    companion object {
        const val MAX_NAME_LENGTH: Int = 96
        const val MAX_ROLE_LENGTH: Int = 48
    }
}

/**
 * Reusable venue tip-split preset persisted on a [ParcelVenueProfile] keyed by [ParcelVenueKey].
 */
@Serializable
data class TipSplitPreset(
    val name: String = DEFAULT_NAME,
    val recipients: List<TipSplitRecipient> = emptyList(),
    val remainderPolicy: TipSplitRemainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
) {
    val totalPercentage: Int
        get() = recipients.sumOf { it.percentage }

    val isValid: Boolean
        get() = recipients.isNotEmpty() &&
            recipients.all { it.name.isNotBlank() && it.percentage in 1..100 } &&
            totalPercentage == 100

    fun sanitized(): TipSplitPreset = copy(
        name = name.trim().take(MAX_PRESET_NAME_LENGTH).ifEmpty { DEFAULT_NAME },
        recipients = recipients.map { it.sanitized() }.filter { it.name.isNotEmpty() }.take(MAX_RECIPIENTS),
    )

    companion object {
        const val DEFAULT_NAME: String = "Club Night"
        const val MAX_PRESET_NAME_LENGTH: Int = 64
        const val MAX_RECIPIENTS: Int = 12
    }
}

/**
 * Persisted per-parcel venue profile stored locally per grid scope.
 */
@Serializable
data class ParcelVenueProfile(
    val key: ParcelVenueKey,
    val parcelName: String,
    val regionName: String = "",
    val snapshot: ParcelVenueSnapshot,
    val autoRevertOnExit: Boolean = true,
    val paused: Boolean = false,
    val updatedAtEpochMs: Long = 0L,
    val tipSplitPreset: TipSplitPreset? = null,
) {
    fun sanitized(canonicalGridScope: String = key.gridScope.trim()): ParcelVenueProfile = copy(
        key = key.sanitized(canonicalGridScope),
        parcelName = parcelName.trim().take(MAX_NAME_LENGTH),
        regionName = regionName.trim().take(MAX_NAME_LENGTH),
        snapshot = snapshot.sanitized(),
        updatedAtEpochMs = updatedAtEpochMs.coerceAtLeast(0L),
        tipSplitPreset = tipSplitPreset?.sanitized()?.takeIf { it.isValid },
    )

    fun matches(
        gridScope: String,
        parcelId: String?,
        regionHandle: Long?,
        parcelLocalId: Int?,
    ): Boolean = key.matches(
        targetGridScope = gridScope,
        targetParcelId = parcelId,
        targetRegionHandle = regionHandle,
        targetParcelLocalId = parcelLocalId,
    )

    companion object {
        const val MAX_NAME_LENGTH: Int = 128
    }
}

@Serializable
private data class ParcelVenueProfileEnvelope(
    val version: Int = CURRENT_VERSION,
    val profiles: List<ParcelVenueProfile> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION: Int = 2
    }
}

/**
 * Resilient JSON codec for grid-scoped [ParcelVenueProfile] collections.
 */
object ParcelVenueProfileCodec {
    const val MAX_PROFILES_PER_GRID: Int = 200

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    fun encode(profiles: List<ParcelVenueProfile>, gridScope: String): String {
        val cleanScope = gridScope.trim()
        val deduped = deduplicate(profiles, cleanScope).takeLast(MAX_PROFILES_PER_GRID)
        return json.encodeToString(
            ParcelVenueProfileEnvelope.serializer(),
            ParcelVenueProfileEnvelope(profiles = deduped),
        )
    }

    fun decode(raw: String?, gridScope: String): List<ParcelVenueProfile> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val envelope = runCatching {
            json.decodeFromString(ParcelVenueProfileEnvelope.serializer(), text)
        }.getOrNull() ?: return emptyList()
        return deduplicate(envelope.profiles, gridScope.trim()).takeLast(MAX_PROFILES_PER_GRID)
    }

    private fun deduplicate(
        profiles: List<ParcelVenueProfile>,
        canonicalGridScope: String,
    ): List<ParcelVenueProfile> {
        val result = ArrayList<ParcelVenueProfile>(profiles.size)
        for (rawProfile in profiles) {
            val clean = rawProfile.sanitized(canonicalGridScope)
            if (!clean.key.isValid) continue
            val existingIdx = result.indexOfFirst { it.key.matches(clean.key) }
            if (existingIdx >= 0) {
                result[existingIdx] = clean
            } else {
                result.add(clean)
            }
        }
        return result
    }
}

/**
 * Grid-scoped persistence store for [ParcelVenueProfile] entries backed by [Prefs].
 */
class ParcelVenueProfileStore(
    private val prefs: Prefs,
) {
    fun storageKeyFor(gridScope: String = prefs.activeGridCacheKey): String {
        val scope = prefs.resolveGridScope(gridScope)
        return "${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$scope"
    }

    fun loadAll(gridScope: String = prefs.activeGridCacheKey): List<ParcelVenueProfile> {
        val scope = prefs.resolveGridScope(gridScope)
        val key = "${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$scope"
        if (prefs.blobStore.isFileBacked) {
            val stored = prefs.blobStore.read(PrefsBlobNamespace.PARCEL_VENUE_PROFILES, scope)
            if (stored != null) {
                if (prefs.sp.contains(key)) {
                    prefs.editPrefs { remove(key) }
                }
                return ParcelVenueProfileCodec.decode(stored, scope)
            }
            if (prefs.sp.contains(key)) {
                val raw = prefs.sp.getString(key, "") ?: ""
                if (prefs.blobStore.write(PrefsBlobNamespace.PARCEL_VENUE_PROFILES, scope, raw)) {
                    prefs.editPrefs { remove(key) }
                }
                return ParcelVenueProfileCodec.decode(raw, scope)
            }
            return emptyList()
        }
        val raw = prefs.sp.getString(key, "")
        return ParcelVenueProfileCodec.decode(raw, scope)
    }

    fun findMatch(
        gridScope: String = prefs.activeGridCacheKey,
        parcelId: UUID? = null,
        regionHandle: Long? = null,
        parcelLocalId: Int? = null,
    ): ParcelVenueProfile? {
        val scope = prefs.resolveGridScope(gridScope)
        val uuidString = ParcelVenueKey.normalizeUuid(parcelId)
        val all = loadAll(scope)
        if (uuidString != null) {
            all.firstOrNull { it.key.normalizedParcelId == uuidString }?.let { return it }
        }
        return all.firstOrNull {
            it.matches(
                gridScope = scope,
                parcelId = uuidString,
                regionHandle = regionHandle,
                parcelLocalId = parcelLocalId,
            )
        }
    }

    fun findMatch(
        gridScope: String = prefs.activeGridCacheKey,
        regionHandle: Long?,
        parcel: ParcelInfo,
    ): ParcelVenueProfile? = findMatch(
        gridScope = gridScope,
        parcelId = parcel.parcelId,
        regionHandle = regionHandle,
        parcelLocalId = parcel.localId,
    )

    fun upsert(profile: ParcelVenueProfile): List<ParcelVenueProfile> {
        val scope = prefs.resolveGridScope(profile.key.gridScope)
        val clean = profile.sanitized(scope)
        if (!clean.key.isValid) return loadAll(scope)
        val current = loadAll(scope).toMutableList()
        val existingIdx = current.indexOfFirst { it.key.matches(clean.key) }
        if (existingIdx >= 0) {
            current[existingIdx] = clean
        } else {
            current.add(clean)
        }
        return persist(scope, current)
    }

    fun delete(
        key: ParcelVenueKey,
        gridScope: String = key.gridScope,
    ): List<ParcelVenueProfile> {
        val scope = prefs.resolveGridScope(gridScope)
        val current = loadAll(scope).filterNot { it.key.matches(key.sanitized(scope)) }
        return persist(scope, current)
    }

    fun setPaused(
        key: ParcelVenueKey,
        paused: Boolean,
        gridScope: String = key.gridScope,
    ): List<ParcelVenueProfile> {
        val scope = prefs.resolveGridScope(gridScope)
        val target = key.sanitized(scope)
        val current = loadAll(scope).map { existing ->
            if (existing.key.matches(target)) existing.copy(paused = paused) else existing
        }
        return persist(scope, current)
    }

    fun setAutoRevert(
        key: ParcelVenueKey,
        autoRevertOnExit: Boolean,
        gridScope: String = key.gridScope,
    ): List<ParcelVenueProfile> {
        val scope = prefs.resolveGridScope(gridScope)
        val target = key.sanitized(scope)
        val current = loadAll(scope).map { existing ->
            if (existing.key.matches(target)) existing.copy(autoRevertOnExit = autoRevertOnExit) else existing
        }
        return persist(scope, current)
    }

    /**
     * Saves or updates [preset] on the [ParcelVenueProfile] matching [key], preserving any
     * existing graphics/audio venue snapshot or creating a lightweight profile if none exists.
     */
    fun saveTipSplitPreset(
        key: ParcelVenueKey,
        parcelName: String,
        regionName: String = "",
        preset: TipSplitPreset?,
        updatedAtEpochMs: Long = System.currentTimeMillis(),
        gridScope: String = key.gridScope,
    ): List<ParcelVenueProfile> {
        val scope = prefs.resolveGridScope(gridScope)
        val cleanKey = key.sanitized(scope)
        if (!cleanKey.isValid) return loadAll(scope)
        val cleanPreset = preset?.sanitized()?.takeIf { it.isValid }
        val current = loadAll(scope).toMutableList()
        val existingIdx = current.indexOfFirst { it.key.matches(cleanKey) }
        if (existingIdx >= 0) {
            val existing = current[existingIdx]
            current[existingIdx] = existing.copy(
                parcelName = parcelName.trim().ifEmpty { existing.parcelName },
                regionName = regionName.trim().ifEmpty { existing.regionName },
                tipSplitPreset = cleanPreset,
                updatedAtEpochMs = updatedAtEpochMs.coerceAtLeast(existing.updatedAtEpochMs),
            ).sanitized(scope)
        } else if (cleanPreset != null) {
            current.add(
                ParcelVenueProfile(
                    key = cleanKey,
                    parcelName = parcelName.trim(),
                    regionName = regionName.trim(),
                    snapshot = ParcelVenueSnapshot(),
                    updatedAtEpochMs = updatedAtEpochMs,
                    tipSplitPreset = cleanPreset,
                ).sanitized(scope),
            )
        }
        return persist(scope, current)
    }

    private fun persist(
        canonicalScope: String,
        profiles: List<ParcelVenueProfile>,
    ): List<ParcelVenueProfile> {
        val bounded = profiles.takeLast(ParcelVenueProfileCodec.MAX_PROFILES_PER_GRID)
        val encoded = ParcelVenueProfileCodec.encode(bounded, canonicalScope)
        val key = "${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$canonicalScope"
        if (prefs.blobStore.isFileBacked) {
            if (prefs.blobStore.write(PrefsBlobNamespace.PARCEL_VENUE_PROFILES, canonicalScope, encoded) && prefs.sp.contains(key)) {
                prefs.editPrefs { remove(key) }
            }
            return bounded
        }
        prefs.sp.edit {
            putString(key, encoded)
        }
        return bounded
    }
}
