package app.linkpoint.viewer.ui

import androidx.compose.runtime.saveable.Saver
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelLandingType
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.floor

/**
 * Editable parcel fields tracked individually by [ParcelEditDraft] so live simulator
 * `ParcelProperties` updates never silently overwrite active user edits.
 */
enum class ParcelDraftField {
    NAME,
    DESCRIPTION,
    MUSIC_URL,
    MEDIA_URL,
    OBSCURE_MUSIC,
    OBSCURE_MEDIA,
    FLAGS,
    LANDING_TYPE,
    LANDING_LOCATION,
    LANDING_LOOK_AT,
    AUTO_RETURN,
    PASS_PRICE,
    PASS_HOURS,
}

/**
 * Pure-Kotlin dirty-tracked draft state holder for [ParcelAdminScreen].
 *
 * Tracks per-field dirty state against the latest server [baseline] for [localId], preserves
 * dirty fields across incoming `ParcelProperties` packets, automatically syncs clean fields,
 * flags [serverChangedWhileDirty] when the simulator modifies a field the user edited, and holds
 * [pendingParcelSwitch] when the avatar crosses onto another parcel while unsaved edits exist.
 */
data class ParcelEditDraft(
    val baseline: ParcelInfo,
    val localId: Int = baseline.localId,
    val name: String = baseline.name,
    val description: String = baseline.description,
    val musicUrl: String = baseline.musicUrl,
    val mediaUrl: String = baseline.mediaUrl,
    val obscureMusic: Boolean = baseline.obscureMusic,
    val obscureMedia: Boolean = baseline.obscureMedia,
    val flags: Long = baseline.parcelFlags,
    val landingType: ParcelLandingType = ParcelLandingType.fromCode(baseline.landingType),
    val landingLocation: Vec3 = baseline.userLocation,
    val landingLookAt: Vec3 = baseline.userLookAt,
    val autoReturnText: String = baseline.otherCleanTime.toString(),
    val passPriceText: String = baseline.passPrice.coerceAtLeast(0).toString(),
    val passHoursText: String = formatParcelPassHoursInput(baseline.passHours),
    val dirtyFields: Set<ParcelDraftField> = emptySet(),
    val serverChangedWhileDirty: Boolean = false,
    val pendingParcelSwitch: ParcelInfo? = null,
    val dismissedSwitchLocalId: Int? = null,
) {
    val hasDirtyFields: Boolean
        get() = dirtyFields.isNotEmpty()

    fun isDirty(field: ParcelDraftField): Boolean = field in dirtyFields

    fun withName(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.NAME,
        matchesBaseline = value == baseline.name,
    ) { copy(name = value) }

    fun withDescription(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.DESCRIPTION,
        matchesBaseline = value == baseline.description,
    ) { copy(description = value) }

    fun withMusicUrl(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.MUSIC_URL,
        matchesBaseline = value == baseline.musicUrl,
    ) { copy(musicUrl = value) }

    fun withMediaUrl(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.MEDIA_URL,
        matchesBaseline = value == baseline.mediaUrl,
    ) { copy(mediaUrl = value) }

    fun withObscureMusic(value: Boolean): ParcelEditDraft = updateField(
        field = ParcelDraftField.OBSCURE_MUSIC,
        matchesBaseline = value == baseline.obscureMusic,
    ) { copy(obscureMusic = value) }

    fun withObscureMedia(value: Boolean): ParcelEditDraft = updateField(
        field = ParcelDraftField.OBSCURE_MEDIA,
        matchesBaseline = value == baseline.obscureMedia,
    ) { copy(obscureMedia = value) }

    fun withFlags(value: Long): ParcelEditDraft = updateField(
        field = ParcelDraftField.FLAGS,
        matchesBaseline = value == baseline.parcelFlags,
    ) { copy(flags = value) }

    fun withLandingType(value: ParcelLandingType): ParcelEditDraft = updateField(
        field = ParcelDraftField.LANDING_TYPE,
        matchesBaseline = value == ParcelLandingType.fromCode(baseline.landingType),
    ) { copy(landingType = value) }

    fun withLandingLocation(value: Vec3): ParcelEditDraft = updateField(
        field = ParcelDraftField.LANDING_LOCATION,
        matchesBaseline = value == baseline.userLocation,
    ) { copy(landingLocation = value) }

    fun withLandingLookAt(value: Vec3): ParcelEditDraft = updateField(
        field = ParcelDraftField.LANDING_LOOK_AT,
        matchesBaseline = value == baseline.userLookAt,
    ) { copy(landingLookAt = value) }

    fun withAutoReturnText(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.AUTO_RETURN,
        matchesBaseline = value == baseline.otherCleanTime.toString(),
    ) { copy(autoReturnText = value) }

    fun withPassPriceText(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.PASS_PRICE,
        matchesBaseline = value == baseline.passPrice.coerceAtLeast(0).toString(),
    ) { copy(passPriceText = value) }

    fun withPassHoursText(value: String): ParcelEditDraft = updateField(
        field = ParcelDraftField.PASS_HOURS,
        matchesBaseline = value == formatParcelPassHoursInput(baseline.passHours),
    ) { copy(passHoursText = value) }

    /**
     * Reconciles a live simulator [incoming] `ParcelProperties` snapshot against this draft.
     *
     * - Different `localId` with no dirty edits: switches cleanly to [incoming].
     * - Different `localId` with dirty edits: preserves the draft and records [pendingParcelSwitch]
     *   (unless the user already dismissed switching to that exact `localId`).
     * - Same `localId`: syncs all clean fields to [incoming], preserves all dirty fields, and sets
     *   [serverChangedWhileDirty] if the simulator changed any dirty field to a value that differs
     *   from the user's draft.
     */
    fun reconcile(incoming: ParcelInfo): ParcelEditDraft {
        if (incoming.localId != localId) {
            if (!hasDirtyFields) {
                return fromParcel(incoming)
            }
            val nextPending = if (incoming.localId == dismissedSwitchLocalId) {
                null
            } else {
                incoming
            }
            return copy(pendingParcelSwitch = nextPending)
        }

        if (incoming == baseline && pendingParcelSwitch == null && dismissedSwitchLocalId == null) {
            return this
        }

        val conflicted = dirtyFields.any { field ->
            serverFieldChanged(baseline, incoming, field) && !draftMatchesServer(incoming, field)
        }

        return copy(
            baseline = incoming,
            name = if (ParcelDraftField.NAME in dirtyFields) name else incoming.name,
            description = if (ParcelDraftField.DESCRIPTION in dirtyFields) description else incoming.description,
            musicUrl = if (ParcelDraftField.MUSIC_URL in dirtyFields) musicUrl else incoming.musicUrl,
            mediaUrl = if (ParcelDraftField.MEDIA_URL in dirtyFields) mediaUrl else incoming.mediaUrl,
            obscureMusic = if (ParcelDraftField.OBSCURE_MUSIC in dirtyFields) obscureMusic else incoming.obscureMusic,
            obscureMedia = if (ParcelDraftField.OBSCURE_MEDIA in dirtyFields) obscureMedia else incoming.obscureMedia,
            flags = if (ParcelDraftField.FLAGS in dirtyFields) flags else incoming.parcelFlags,
            landingType = if (ParcelDraftField.LANDING_TYPE in dirtyFields) {
                landingType
            } else {
                ParcelLandingType.fromCode(incoming.landingType)
            },
            landingLocation = if (ParcelDraftField.LANDING_LOCATION in dirtyFields) {
                landingLocation
            } else {
                incoming.userLocation
            },
            landingLookAt = if (ParcelDraftField.LANDING_LOOK_AT in dirtyFields) {
                landingLookAt
            } else {
                incoming.userLookAt
            },
            autoReturnText = if (ParcelDraftField.AUTO_RETURN in dirtyFields) {
                autoReturnText
            } else {
                incoming.otherCleanTime.toString()
            },
            passPriceText = if (ParcelDraftField.PASS_PRICE in dirtyFields) {
                passPriceText
            } else {
                incoming.passPrice.coerceAtLeast(0).toString()
            },
            passHoursText = if (ParcelDraftField.PASS_HOURS in dirtyFields) {
                passHoursText
            } else {
                formatParcelPassHoursInput(incoming.passHours)
            },
            serverChangedWhileDirty = serverChangedWhileDirty || conflicted,
            pendingParcelSwitch = null,
            dismissedSwitchLocalId = null,
        )
    }

    /** Acknowledges the server-update conflict banner while preserving all local edits. */
    fun keepLocalEdits(): ParcelEditDraft = copy(serverChangedWhileDirty = false)

    /** Discards all local edits and reloads every field from the latest server [baseline]. */
    fun reloadServerValues(): ParcelEditDraft = fromParcel(baseline)

    /** Discards local edits and switches to [pendingParcelSwitch] when present. */
    fun discardAndLoadPendingParcel(): ParcelEditDraft = pendingParcelSwitch?.let(::fromParcel) ?: this

    /** Keeps the current draft active and dismisses the parcel-switch banner for this parcel ID. */
    fun keepEditingAfterParcelSwitch(): ParcelEditDraft = copy(
        pendingParcelSwitch = null,
        dismissedSwitchLocalId = pendingParcelSwitch?.localId ?: dismissedSwitchLocalId,
    )

    /**
     * Clears only the dirty flags belonging to the confirmed [ParcelUpdateFlags] bitmask and syncs
     * those cleared fields to [confirmedParcel] (or [baseline] when omitted).
     */
    fun clearDirtyForUpdateFlags(
        updateFlags: Long,
        confirmedParcel: ParcelInfo? = null,
    ): ParcelEditDraft = clearDirtyFields(
        fieldsToClear = fieldsForUpdateFlags(updateFlags),
        confirmedParcel = confirmedParcel,
    )

    /**
     * Clears only [ParcelDraftField.AUTO_RETURN] after a confirmed `ParcelSetOtherCleanTime` update
     * and syncs [autoReturnText] to [confirmedParcel] (or [baseline] when omitted).
     */
    fun clearDirtyForAutoReturn(
        confirmedParcel: ParcelInfo? = null,
    ): ParcelEditDraft = clearDirtyFields(
        fieldsToClear = setOf(ParcelDraftField.AUTO_RETURN),
        confirmedParcel = confirmedParcel,
    )

    private fun clearDirtyFields(
        fieldsToClear: Set<ParcelDraftField>,
        confirmedParcel: ParcelInfo?,
    ): ParcelEditDraft {
        val remainingDirty = dirtyFields - fieldsToClear
        val cleared = copy(
            name = if (ParcelDraftField.NAME in fieldsToClear) baseline.name else name,
            description = if (ParcelDraftField.DESCRIPTION in fieldsToClear) baseline.description else description,
            musicUrl = if (ParcelDraftField.MUSIC_URL in fieldsToClear) baseline.musicUrl else musicUrl,
            mediaUrl = if (ParcelDraftField.MEDIA_URL in fieldsToClear) baseline.mediaUrl else mediaUrl,
            obscureMusic = if (ParcelDraftField.OBSCURE_MUSIC in fieldsToClear) baseline.obscureMusic else obscureMusic,
            obscureMedia = if (ParcelDraftField.OBSCURE_MEDIA in fieldsToClear) baseline.obscureMedia else obscureMedia,
            flags = if (ParcelDraftField.FLAGS in fieldsToClear) baseline.parcelFlags else flags,
            landingType = if (ParcelDraftField.LANDING_TYPE in fieldsToClear) {
                ParcelLandingType.fromCode(baseline.landingType)
            } else {
                landingType
            },
            landingLocation = if (ParcelDraftField.LANDING_LOCATION in fieldsToClear) {
                baseline.userLocation
            } else {
                landingLocation
            },
            landingLookAt = if (ParcelDraftField.LANDING_LOOK_AT in fieldsToClear) {
                baseline.userLookAt
            } else {
                landingLookAt
            },
            autoReturnText = if (ParcelDraftField.AUTO_RETURN in fieldsToClear) {
                baseline.otherCleanTime.toString()
            } else {
                autoReturnText
            },
            passPriceText = if (ParcelDraftField.PASS_PRICE in fieldsToClear) {
                baseline.passPrice.coerceAtLeast(0).toString()
            } else {
                passPriceText
            },
            passHoursText = if (ParcelDraftField.PASS_HOURS in fieldsToClear) {
                formatParcelPassHoursInput(baseline.passHours)
            } else {
                passHoursText
            },
            dirtyFields = remainingDirty,
            serverChangedWhileDirty = if (remainingDirty.isEmpty()) false else serverChangedWhileDirty,
            pendingParcelSwitch = if (remainingDirty.isEmpty()) null else pendingParcelSwitch,
            dismissedSwitchLocalId = if (remainingDirty.isEmpty()) null else dismissedSwitchLocalId,
        )
        return if (confirmedParcel != null && confirmedParcel.localId == localId && confirmedParcel != baseline) {
            cleared.reconcile(confirmedParcel)
        } else {
            cleared
        }
    }

    private inline fun updateField(
        field: ParcelDraftField,
        matchesBaseline: Boolean,
        mutate: ParcelEditDraft.() -> ParcelEditDraft,
    ): ParcelEditDraft {
        val nextDirty = if (matchesBaseline) dirtyFields - field else dirtyFields + field
        val mutated = mutate()
        return if (nextDirty.isEmpty()) {
            mutated.copy(
                dirtyFields = emptySet(),
                serverChangedWhileDirty = false,
                pendingParcelSwitch = null,
                dismissedSwitchLocalId = null,
            )
        } else {
            mutated.copy(dirtyFields = nextDirty)
        }
    }

    private fun draftMatchesServer(
        server: ParcelInfo,
        field: ParcelDraftField,
    ): Boolean = when (field) {
        ParcelDraftField.NAME -> name == server.name
        ParcelDraftField.DESCRIPTION -> description == server.description
        ParcelDraftField.MUSIC_URL -> musicUrl == server.musicUrl
        ParcelDraftField.MEDIA_URL -> mediaUrl == server.mediaUrl
        ParcelDraftField.OBSCURE_MUSIC -> obscureMusic == server.obscureMusic
        ParcelDraftField.OBSCURE_MEDIA -> obscureMedia == server.obscureMedia
        ParcelDraftField.FLAGS -> flags == server.parcelFlags
        ParcelDraftField.LANDING_TYPE -> landingType == ParcelLandingType.fromCode(server.landingType)
        ParcelDraftField.LANDING_LOCATION -> landingLocation == server.userLocation
        ParcelDraftField.LANDING_LOOK_AT -> landingLookAt == server.userLookAt
        ParcelDraftField.AUTO_RETURN -> autoReturnText == server.otherCleanTime.toString()
        ParcelDraftField.PASS_PRICE -> passPriceText == server.passPrice.coerceAtLeast(0).toString()
        ParcelDraftField.PASS_HOURS -> passHoursText == formatParcelPassHoursInput(server.passHours)
    }

    companion object {
        fun fromParcel(parcel: ParcelInfo): ParcelEditDraft = ParcelEditDraft(baseline = parcel)

        fun fieldsForUpdateFlags(updateFlags: Long): Set<ParcelDraftField> = buildSet {
            if ((updateFlags and ParcelUpdateFlags.NAME) != 0L) add(ParcelDraftField.NAME)
            if ((updateFlags and ParcelUpdateFlags.DESC) != 0L) add(ParcelDraftField.DESCRIPTION)
            if ((updateFlags and ParcelUpdateFlags.MUSIC_URL) != 0L) {
                add(ParcelDraftField.MUSIC_URL)
                add(ParcelDraftField.OBSCURE_MUSIC)
            }
            if ((updateFlags and ParcelUpdateFlags.MEDIA_URL) != 0L) {
                add(ParcelDraftField.MEDIA_URL)
                add(ParcelDraftField.OBSCURE_MEDIA)
            }
            if ((updateFlags and ParcelUpdateFlags.PARCEL_FLAGS) != 0L) add(ParcelDraftField.FLAGS)
            if ((updateFlags and ParcelUpdateFlags.LANDING_TYPE) != 0L) add(ParcelDraftField.LANDING_TYPE)
            if ((updateFlags and ParcelUpdateFlags.USER_LOCATION) != 0L) add(ParcelDraftField.LANDING_LOCATION)
            if ((updateFlags and ParcelUpdateFlags.USER_LOOK_AT) != 0L) add(ParcelDraftField.LANDING_LOOK_AT)
            if ((updateFlags and ParcelUpdateFlags.PASS_PRICE) != 0L) add(ParcelDraftField.PASS_PRICE)
            if ((updateFlags and ParcelUpdateFlags.PASS_HOURS) != 0L) add(ParcelDraftField.PASS_HOURS)
        }

        private fun serverFieldChanged(
            previous: ParcelInfo,
            incoming: ParcelInfo,
            field: ParcelDraftField,
        ): Boolean = when (field) {
            ParcelDraftField.NAME -> previous.name != incoming.name

            ParcelDraftField.DESCRIPTION -> previous.description != incoming.description

            ParcelDraftField.MUSIC_URL -> previous.musicUrl != incoming.musicUrl

            ParcelDraftField.MEDIA_URL -> previous.mediaUrl != incoming.mediaUrl

            ParcelDraftField.OBSCURE_MUSIC -> previous.obscureMusic != incoming.obscureMusic

            ParcelDraftField.OBSCURE_MEDIA -> previous.obscureMedia != incoming.obscureMedia

            ParcelDraftField.FLAGS -> previous.parcelFlags != incoming.parcelFlags

            ParcelDraftField.LANDING_TYPE -> previous.landingType != incoming.landingType

            ParcelDraftField.LANDING_LOCATION -> previous.userLocation != incoming.userLocation

            ParcelDraftField.LANDING_LOOK_AT -> previous.userLookAt != incoming.userLookAt

            ParcelDraftField.AUTO_RETURN -> previous.otherCleanTime != incoming.otherCleanTime

            ParcelDraftField.PASS_PRICE -> previous.passPrice != incoming.passPrice

            ParcelDraftField.PASS_HOURS ->
                formatParcelPassHoursInput(previous.passHours) != formatParcelPassHoursInput(incoming.passHours)
        }
    }
}

/**
 * Computes a valid 4m-snapped [ParcelSelectionBounds] cell around [position] for retrying
 * `ViewerSession.requestParcelProperties`, falling back to the region center `(124..128)` when
 * [position] is unavailable or non-finite.
 */
internal fun parcelRetryBoundsForPosition(position: Vec3?): ParcelSelectionBounds {
    val step = ParcelSelectionBounds.GRID_STEP_METERS
    val maxOrigin = ParcelSelectionBounds.REGION_SIZE_METERS - step
    if (position == null || !position.x.isFinite() || !position.y.isFinite()) {
        return ParcelSelectionBounds(
            west = 124f,
            south = 124f,
            east = 128f,
            north = 128f,
        )
    }
    val west = (floor(position.x.coerceIn(0f, maxOrigin) / step) * step).coerceIn(0f, maxOrigin)
    val south = (floor(position.y.coerceIn(0f, maxOrigin) / step) * step).coerceIn(0f, maxOrigin)
    return ParcelSelectionBounds(
        west = west,
        south = south,
        east = west + step,
        north = south + step,
    )
}

private const val PARCEL_DRAFT_SAVER_VERSION = 1
private const val PARCEL_DRAFT_SAVER_FIELD_COUNT = 22

/**
 * Compact [Saver] for [ParcelEditDraft] storing only primitive values and enum names (never the
 * full [ParcelInfo] graph) so all 13 dirty-tracked fields, [ParcelEditDraft.dirtyFields], and
 * [ParcelEditDraft.localId] survive configuration changes and process death.
 *
 * On restore, [currentParcelProvider] supplies the live server [ParcelInfo] baseline when its
 * `localId` matches (reconciling clean fields while preserving dirty edits); otherwise a minimal
 * placeholder baseline is created until the next `ParcelProperties` update calls
 * [ParcelEditDraft.reconcile].
 */
fun parcelEditDraftSaver(
    currentParcelProvider: () -> ParcelInfo?,
): Saver<ParcelEditDraft?, List<Any>> = Saver(
    save = { draft ->
        if (draft == null) {
            emptyList()
        } else {
            listOf(
                PARCEL_DRAFT_SAVER_VERSION,
                draft.localId,
                draft.name,
                draft.description,
                draft.musicUrl,
                draft.mediaUrl,
                draft.obscureMusic,
                draft.obscureMedia,
                draft.flags,
                draft.landingType.name,
                draft.landingLocation.x,
                draft.landingLocation.y,
                draft.landingLocation.z,
                draft.landingLookAt.x,
                draft.landingLookAt.y,
                draft.landingLookAt.z,
                draft.autoReturnText,
                draft.passPriceText,
                draft.passHoursText,
                draft.dirtyFields.joinToString(",") { it.name },
                draft.serverChangedWhileDirty,
                draft.dismissedSwitchLocalId?.toString().orEmpty(),
            )
        }
    },
    restore = restore@{ saved ->
        if (saved.size < PARCEL_DRAFT_SAVER_FIELD_COUNT) return@restore null
        val version = saved[0] as? Int ?: return@restore null
        if (version != PARCEL_DRAFT_SAVER_VERSION) return@restore null
        val localId = saved[1] as? Int ?: return@restore null
        val name = saved[2] as? String ?: return@restore null
        val description = saved[3] as? String ?: return@restore null
        val musicUrl = saved[4] as? String ?: return@restore null
        val mediaUrl = saved[5] as? String ?: return@restore null
        val obscureMusic = saved[6] as? Boolean ?: return@restore null
        val obscureMedia = saved[7] as? Boolean ?: return@restore null
        val flags = (saved[8] as? Number)?.toLong() ?: return@restore null
        val landingTypeName = saved[9] as? String ?: return@restore null
        val landingType = ParcelLandingType.entries.firstOrNull { it.name == landingTypeName }
            ?: ParcelLandingType.DIRECT
        val locX = (saved[10] as? Number)?.toFloat() ?: return@restore null
        val locY = (saved[11] as? Number)?.toFloat() ?: return@restore null
        val locZ = (saved[12] as? Number)?.toFloat() ?: return@restore null
        val lookX = (saved[13] as? Number)?.toFloat() ?: return@restore null
        val lookY = (saved[14] as? Number)?.toFloat() ?: return@restore null
        val lookZ = (saved[15] as? Number)?.toFloat() ?: return@restore null
        val autoReturnText = saved[16] as? String ?: return@restore null
        val passPriceText = saved[17] as? String ?: return@restore null
        val passHoursText = saved[18] as? String ?: return@restore null
        val dirtyNamesRaw = saved[19] as? String ?: return@restore null
        val serverChangedWhileDirty = saved[20] as? Boolean ?: false
        val dismissedSwitchLocalId = (saved[21] as? String)?.takeIf { it.isNotEmpty() }?.toIntOrNull()

        val dirtyFields = if (dirtyNamesRaw.isEmpty()) {
            emptySet()
        } else {
            dirtyNamesRaw.split(",").mapNotNull { token ->
                ParcelDraftField.entries.firstOrNull { it.name == token }
            }.toSet()
        }
        val landingLocation = Vec3(locX, locY, locZ)
        val landingLookAt = Vec3(lookX, lookY, lookZ)
        val liveParcel = currentParcelProvider()?.takeIf { it.localId == localId }
        val baseline = liveParcel ?: ParcelInfo(
            localId = localId,
            name = name,
            description = description,
            areaSqm = 0,
            ownerId = UUID(0L, 0L),
            maxPrims = 0,
            totalPrims = 0,
            musicUrl = musicUrl,
            mediaUrl = mediaUrl,
            obscureMusic = obscureMusic,
            obscureMedia = obscureMedia,
            parcelFlags = flags,
            landingType = landingType.code,
            userLocation = landingLocation,
            userLookAt = landingLookAt,
            otherCleanTime = autoReturnText.toIntOrNull() ?: 0,
            passPrice = passPriceText.toIntOrNull() ?: 0,
            passHours = passHoursText.toFloatOrNull() ?: 0f,
        )
        ParcelEditDraft(
            baseline = baseline,
            localId = localId,
            name = if (liveParcel != null && ParcelDraftField.NAME !in dirtyFields) liveParcel.name else name,
            description = if (liveParcel != null && ParcelDraftField.DESCRIPTION !in dirtyFields) {
                liveParcel.description
            } else {
                description
            },
            musicUrl = if (liveParcel != null && ParcelDraftField.MUSIC_URL !in dirtyFields) {
                liveParcel.musicUrl
            } else {
                musicUrl
            },
            mediaUrl = if (liveParcel != null && ParcelDraftField.MEDIA_URL !in dirtyFields) {
                liveParcel.mediaUrl
            } else {
                mediaUrl
            },
            obscureMusic = if (liveParcel != null && ParcelDraftField.OBSCURE_MUSIC !in dirtyFields) {
                liveParcel.obscureMusic
            } else {
                obscureMusic
            },
            obscureMedia = if (liveParcel != null && ParcelDraftField.OBSCURE_MEDIA !in dirtyFields) {
                liveParcel.obscureMedia
            } else {
                obscureMedia
            },
            flags = if (liveParcel != null && ParcelDraftField.FLAGS !in dirtyFields) {
                liveParcel.parcelFlags
            } else {
                flags
            },
            landingType = if (liveParcel != null && ParcelDraftField.LANDING_TYPE !in dirtyFields) {
                ParcelLandingType.fromCode(liveParcel.landingType)
            } else {
                landingType
            },
            landingLocation = if (liveParcel != null && ParcelDraftField.LANDING_LOCATION !in dirtyFields) {
                liveParcel.userLocation
            } else {
                landingLocation
            },
            landingLookAt = if (liveParcel != null && ParcelDraftField.LANDING_LOOK_AT !in dirtyFields) {
                liveParcel.userLookAt
            } else {
                landingLookAt
            },
            autoReturnText = if (liveParcel != null && ParcelDraftField.AUTO_RETURN !in dirtyFields) {
                liveParcel.otherCleanTime.toString()
            } else {
                autoReturnText
            },
            passPriceText = if (liveParcel != null && ParcelDraftField.PASS_PRICE !in dirtyFields) {
                liveParcel.passPrice.coerceAtLeast(0).toString()
            } else {
                passPriceText
            },
            passHoursText = if (liveParcel != null && ParcelDraftField.PASS_HOURS !in dirtyFields) {
                formatParcelPassHoursInput(liveParcel.passHours)
            } else {
                passHoursText
            },
            dirtyFields = dirtyFields,
            serverChangedWhileDirty = serverChangedWhileDirty,
            pendingParcelSwitch = null,
            dismissedSwitchLocalId = dismissedSwitchLocalId,
        )
    },
)
