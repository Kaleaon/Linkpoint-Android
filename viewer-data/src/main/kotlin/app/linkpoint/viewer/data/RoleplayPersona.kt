package app.linkpoint.viewer.data

import app.linkpoint.core.chat.OocBracketStyle
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** Persisted default local chat range for a saved [RoleplayPersona]. */
enum class PersonaChatRange {
    SAY,
    SHOUT,
    WHISPER,
}

/**
 * Saved roleplay character persona bundling an optional outfit folder, client AO set, non-zero
 * titler channel/command, default local chat range, and preferred OOC bracket style.
 */
data class RoleplayPersona(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val outfitFolderId: UUID? = null,
    val outfitFolderName: String? = null,
    val aoSetId: String? = null,
    val aoSetName: String? = null,
    val titlerChannel: Int? = null,
    val titlerCommand: String? = null,
    val defaultChatRange: PersonaChatRange = PersonaChatRange.SAY,
    val oocBracketStyle: OocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
)

/** Per-avatar, per-grid persisted persona collection plus active selection. */
data class RoleplayPersonaStoreState(
    val activePersonaId: String? = null,
    val personas: List<RoleplayPersona> = emptyList(),
)

/**
 * Versioned `kotlinx.serialization.json` codec for durable [RoleplayPersona] persistence in
 * `SharedPreferences`, scoped per avatar UUID and grid. Bounded to [MAX_PERSONAS] entries;
 * corrupt payloads or invalid entries fail open.
 */
object RoleplayPersonaCodec {
    const val SCHEMA_VERSION = 1
    const val MAX_PERSONAS = 32
    const val MAX_ID_LEN = 128
    const val MAX_NAME_LEN = 64
    const val MAX_TITLER_COMMAND_LEN = 256
    private val ZERO_UUID = UUID(0L, 0L)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    @Serializable
    private data class PersonaDto(
        val id: String,
        val displayName: String,
        val outfitFolderId: String? = null,
        val outfitFolderName: String? = null,
        val aoSetId: String? = null,
        val aoSetName: String? = null,
        val titlerChannel: Int? = null,
        val titlerCommand: String? = null,
        val defaultChatRange: String = PersonaChatRange.SAY.name,
        val oocBracketStyle: String = OocBracketStyle.DOUBLE_PAREN.name,
    )

    @Serializable
    private data class PersonaEnvelopeDto(
        val v: Int = SCHEMA_VERSION,
        val activePersonaId: String? = null,
        val personas: List<PersonaDto> = emptyList(),
    )

    private fun parseOptionalUuid(raw: String?): UUID? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching { UUID.fromString(trimmed) }
            .getOrNull()
            ?.takeUnless { it == ZERO_UUID }
    }

    private fun parseRange(raw: String?): PersonaChatRange = when (raw?.trim()?.uppercase()) {
        PersonaChatRange.SHOUT.name -> PersonaChatRange.SHOUT
        PersonaChatRange.WHISPER.name -> PersonaChatRange.WHISPER
        else -> PersonaChatRange.SAY
    }

    private fun parseOocStyle(raw: String?): OocBracketStyle = when (raw?.trim()?.uppercase()) {
        OocBracketStyle.DOUBLE_BRACKET.name -> OocBracketStyle.DOUBLE_BRACKET
        else -> OocBracketStyle.DOUBLE_PAREN
    }

    private fun sanitize(persona: RoleplayPersona): RoleplayPersona? {
        val cleanId = persona.id.trim().take(MAX_ID_LEN)
        val cleanName = persona.displayName.trim().take(MAX_NAME_LEN)
        if (cleanId.isEmpty() || cleanName.isEmpty()) return null
        val cleanOutfitId = persona.outfitFolderId?.takeUnless { it == ZERO_UUID }
        val cleanOutfitName = if (cleanOutfitId != null) {
            persona.outfitFolderName?.trim()?.take(MAX_NAME_LEN)?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val cleanAoId = persona.aoSetId?.trim()?.take(MAX_ID_LEN)?.takeIf { it.isNotEmpty() }
        val cleanAoName = if (cleanAoId != null) {
            persona.aoSetName?.trim()?.take(MAX_NAME_LEN)?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        // Titler commands must only target non-zero channels; channel 0 is rejected.
        val cleanTitlerChannel = persona.titlerChannel?.takeIf { it != 0 }
        val cleanTitlerCommand = if (cleanTitlerChannel != null) {
            persona.titlerCommand?.trim()?.take(MAX_TITLER_COMMAND_LEN)?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        return RoleplayPersona(
            id = cleanId,
            displayName = cleanName,
            outfitFolderId = cleanOutfitId,
            outfitFolderName = cleanOutfitName,
            aoSetId = cleanAoId,
            aoSetName = cleanAoName,
            titlerChannel = if (cleanTitlerCommand != null) cleanTitlerChannel else null,
            titlerCommand = cleanTitlerCommand,
            defaultChatRange = persona.defaultChatRange,
            oocBracketStyle = persona.oocBracketStyle,
        )
    }

    fun encode(state: RoleplayPersonaStoreState): String {
        val deduplicated = LinkedHashMap<String, RoleplayPersona>()
        for (persona in state.personas) {
            val clean = sanitize(persona) ?: continue
            val _ = deduplicated.put(clean.id, clean)
            while (deduplicated.size > MAX_PERSONAS) {
                val eldest = deduplicated.keys.first()
                val _ = deduplicated.remove(eldest)
            }
        }
        val validActiveId = state.activePersonaId?.trim()?.takeIf { it in deduplicated }
        val dtoList = deduplicated.values.map { p ->
            PersonaDto(
                id = p.id,
                displayName = p.displayName,
                outfitFolderId = p.outfitFolderId?.toString(),
                outfitFolderName = p.outfitFolderName,
                aoSetId = p.aoSetId,
                aoSetName = p.aoSetName,
                titlerChannel = p.titlerChannel,
                titlerCommand = p.titlerCommand,
                defaultChatRange = p.defaultChatRange.name,
                oocBracketStyle = p.oocBracketStyle.name,
            )
        }
        return json.encodeToString(
            PersonaEnvelopeDto(
                v = SCHEMA_VERSION,
                activePersonaId = validActiveId,
                personas = dtoList,
            ),
        )
    }

    fun decode(raw: String?): RoleplayPersonaStoreState {
        if (raw.isNullOrBlank()) return RoleplayPersonaStoreState()
        return runCatching {
            val envelope = json.decodeFromString<PersonaEnvelopeDto>(raw)
            if (envelope.v != SCHEMA_VERSION) return RoleplayPersonaStoreState()
            val deduplicated = LinkedHashMap<String, RoleplayPersona>()
            for (dto in envelope.personas) {
                val candidate = RoleplayPersona(
                    id = dto.id,
                    displayName = dto.displayName,
                    outfitFolderId = parseOptionalUuid(dto.outfitFolderId),
                    outfitFolderName = dto.outfitFolderName,
                    aoSetId = dto.aoSetId,
                    aoSetName = dto.aoSetName,
                    titlerChannel = dto.titlerChannel,
                    titlerCommand = dto.titlerCommand,
                    defaultChatRange = parseRange(dto.defaultChatRange),
                    oocBracketStyle = parseOocStyle(dto.oocBracketStyle),
                )
                val clean = sanitize(candidate) ?: continue
                val _ = deduplicated.put(clean.id, clean)
                while (deduplicated.size > MAX_PERSONAS) {
                    val eldest = deduplicated.keys.first()
                    val _ = deduplicated.remove(eldest)
                }
            }
            val validActiveId = envelope.activePersonaId?.trim()?.takeIf { it in deduplicated }
            RoleplayPersonaStoreState(
                activePersonaId = validActiveId,
                personas = deduplicated.values.toList(),
            )
        }.getOrDefault(RoleplayPersonaStoreState())
    }
}
