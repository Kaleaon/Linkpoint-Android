package app.linkpoint.viewer.audio

import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import java.util.UUID

/** Validation outcome for a user-supplied Second Life UI sound UUID string. */
sealed interface UiSoundUuidValidationResult {
    data object Empty : UiSoundUuidValidationResult
    data class Valid(val uuid: UUID) : UiSoundUuidValidationResult
    data object InvalidFormat : UiSoundUuidValidationResult
    data object SentinelUuid : UiSoundUuidValidationResult
}

/**
 * Pure-Kotlin UUID validator shared by `AudioSettings`, `LocalUiSounds`, and inventory/sound UI
 * pickers so malformed or sentinel texture/null UUIDs are rejected before touching `SoundFetcher`.
 */
object UiSoundUuidValidator {
    private val CANONICAL_UUID_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )

    /** Mirrors `SoundFetcher`'s sentinel check: null, blank, invisible, default-avatar, and BoM IDs. */
    fun isSentinelUuid(id: UUID): Boolean = (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) ||
        id == FaceAppearance.BLANK_ID ||
        AvatarTextureSlots.isInvisibleTexture(id) ||
        id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(id)

    fun isValidSoundUuid(id: UUID): Boolean = !isSentinelUuid(id)

    fun validateInput(raw: String): UiSoundUuidValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return UiSoundUuidValidationResult.Empty
        if (!CANONICAL_UUID_REGEX.matches(trimmed)) return UiSoundUuidValidationResult.InvalidFormat
        val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull()
            ?: return UiSoundUuidValidationResult.InvalidFormat
        return if (isSentinelUuid(parsed)) {
            UiSoundUuidValidationResult.SentinelUuid
        } else {
            UiSoundUuidValidationResult.Valid(parsed)
        }
    }

    fun parseValidUuidOrNull(raw: String?): UUID? {
        if (raw.isNullOrBlank()) return null
        return when (val result = validateInput(raw)) {
            is UiSoundUuidValidationResult.Valid -> result.uuid
            else -> null
        }
    }
}
