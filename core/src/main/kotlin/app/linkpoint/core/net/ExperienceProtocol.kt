package app.linkpoint.core.net

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.AgentExperienceAction
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.scene.AvatarTextureSlots
import java.net.URLEncoder
import java.util.UUID

/** Parsed simulator `ExperienceMessage` notice delivered via `EventQueueGet`. */
data class ExperienceNotice(
    val message: String,
    val experienceId: UUID? = null,
    val experienceName: String = "",
    val objectId: UUID? = null,
    val objectName: String = "",
    val modal: Boolean = false,
)

/** Parsed `AgentExperiences` capability response containing allowed and blocked Experience UUIDs. */
data class AgentExperiencesLists(
    val allowed: List<UUID> = emptyList(),
    val blocked: List<UUID> = emptyList(),
)

/**
 * Parsed `RegionExperiences` capability response containing estate Key (`trusted`), Allowed,
 * and Blocked Experience UUID lists.
 */
data class RegionExperiencesLists(
    val key: List<UUID> = emptyList(),
    val allowed: List<UUID> = emptyList(),
    val blocked: List<UUID> = emptyList(),
)

/** Parsed `GetMetadata` capability response for a task script's Experience binding. */
data class TaskScriptMetadata(
    val experienceId: UUID? = null,
)

/**
 * Pure LLSD parsers and encoders for Second Life Experience `EventQueueGet` events
 * (`ExperienceMessage`) and HTTP capabilities (`GetExperiences`, `AgentExperiences`,
 * `GetExperienceInfo`, `ExperiencePreferences`, `RegionExperiences`, `FindExperienceByName`,
 * `GetCreatorExperiences`, `GroupExperiences`, `GetMetadata`).
 */
object ExperienceProtocol {

    private val NIL_UUID: UUID = UUID(0L, 0L)

    /**
     * Parses an `EventQueueGet` `ExperienceMessage` event body.
     * Returns `null` when no non-blank message text is present.
     */
    fun parseExperienceMessage(body: Map<String, Any?>): ExperienceNotice? {
        val data = unwrapEventMap(body)
        val message = firstNonBlankString(
            data["Message"],
            data["message"],
            body["Message"],
            body["message"],
            data["text"],
            data["Text"],
        )
        if (message.isBlank()) return null

        val experienceId = parseUuid(
            data["experience_id"]
                ?: data["ExperienceID"]
                ?: body["experience_id"]
                ?: body["ExperienceID"],
        )
        val experienceName = firstNonBlankString(
            data["experience_name"],
            data["ExperienceName"],
            body["experience_name"],
            body["ExperienceName"],
        )
        val objectId = parseUuid(
            data["object_id"]
                ?: data["ObjectID"]
                ?: body["object_id"]
                ?: body["ObjectID"],
        )
        val objectName = firstNonBlankString(
            data["object_name"],
            data["ObjectName"],
            body["object_name"],
            body["ObjectName"],
        )
        val modalRaw = data["Modal"] ?: data["modal"] ?: body["Modal"] ?: body["modal"]
        val modal = when (modalRaw) {
            is Boolean -> modalRaw
            is Number -> modalRaw.toInt() != 0
            else -> false
        }

        return ExperienceNotice(
            message = message,
            experienceId = experienceId,
            experienceName = experienceName,
            objectId = objectId,
            objectName = objectName,
            modal = modal,
        )
    }

    /**
     * Parses an `AgentExperiences` LLSD response into deduplicated allowed and blocked Experience
     * UUID lists. Supports canonical `"experiences"` / `"blocked"` keys as well as `"allowed"` /
     * `"blocked_experiences"` aliases, filtering out nil or malformed UUIDs.
     */
    fun parseAgentExperiences(raw: Any?): AgentExperiencesLists? {
        val rootMap = raw.asLlsdMap() ?: return null
        val allowed = parseUuidList(rootMap["experiences"], rootMap["allowed"])
        val blocked = parseUuidList(rootMap["blocked"], rootMap["blocked_experiences"])
        return AgentExperiencesLists(
            allowed = allowed,
            blocked = blocked,
        )
    }

    /**
     * Parses a `GetExperienceInfo` LLSD response into a list of [ExperienceSummary] records.
     * Supports both the canonical `{"experience_keys": [ { ... }, ... ]}` envelope and a flat map.
     * When [requestedExperienceIds] is non-null, entries whose parsed UUID does not match one of
     * the requested IDs are rejected.
     */
    fun parseExperienceSummaries(
        raw: Any?,
        requestedExperienceIds: Collection<UUID>? = null,
    ): List<ExperienceSummary> {
        val rootMap = raw.asLlsdMap() ?: return emptyList()
        val allowedSet = requestedExperienceIds?.toSet()
        val singleRequestedId = requestedExperienceIds?.singleOrNull()
        val keysList = rootMap["experience_keys"].asLlsdList()
        val entries: List<Map<String, Any?>> = if (keysList != null) {
            keysList.mapNotNull { it.asLlsdMap() }
        } else {
            listOf(rootMap)
        }
        val seen = HashSet<UUID>()
        val results = ArrayList<ExperienceSummary>(entries.size)
        for (entry in entries) {
            val summary = parseExperienceSummaryEntry(
                entry = entry,
                allowedSet = allowedSet,
                fallbackExperienceId = if (keysList == null) singleRequestedId else null,
            ) ?: continue
            if (seen.add(summary.experienceId)) {
                results += summary
            }
        }
        return results
    }

    /**
     * Parses a `GetExperienceInfo` LLSD response into an [ExperienceSummary].
     * Supports both the canonical `{"experience_keys": [ { ... } ]}` envelope and a flat map.
     */
    fun parseExperienceSummary(
        raw: Any?,
        requestedExperienceId: UUID,
    ): ExperienceSummary? = parseExperienceSummaries(raw, listOf(requestedExperienceId)).firstOrNull()

    private fun parseExperienceSummaryEntry(
        entry: Map<String, Any?>,
        allowedSet: Set<UUID>?,
        fallbackExperienceId: UUID?,
    ): ExperienceSummary? {
        val parsedEntryId = parseUuid(
            entry["public_id"]
                ?: entry["experience_id"]
                ?: entry["ExperienceID"]
                ?: entry["id"],
        )
        if (parsedEntryId != null && allowedSet != null && parsedEntryId !in allowedSet) {
            return null
        }
        val experienceId = parsedEntryId ?: fallbackExperienceId ?: return null

        val name = firstNonBlankString(
            entry["name"],
            entry["Name"],
            entry["experience_name"],
            entry["ExperienceName"],
        )
        val description = firstNonBlankString(
            entry["description"],
            entry["Description"],
        )
        val ownerId = parseUuid(
            entry["agent_id"]
                ?: entry["owner_id"]
                ?: entry["OwnerID"],
        )
        val ownerName = firstNonBlankString(
            entry["owner_name"],
            entry["OwnerName"],
        )
        val groupId = parseUuid(entry["group_id"] ?: entry["GroupID"])
        // A BoM sentinel names no logo texture: mask like null. Blank/invisible stay real.
        val logoId = parseUuid(entry["logo"] ?: entry["logo_id"])?.takeUnless { AvatarTextureSlots.isBomSentinel(it) }
        val maturity = (entry["maturity"] as? Number)?.toInt() ?: 0
        val properties = (entry["properties"] as? Number)?.toInt() ?: 0
        val slurl = firstNonBlankString(entry["slurl"], entry["Slurl"])

        if (name.isBlank() && description.isBlank() && ownerId == null && ownerName.isBlank()) {
            return null
        }

        return ExperienceSummary(
            experienceId = experienceId,
            name = name,
            description = description,
            ownerId = ownerId,
            ownerName = ownerName,
            groupId = groupId,
            logoId = logoId,
            maturity = maturity,
            properties = properties,
            slurl = slurl,
        )
    }

    /**
     * Builds the `GetExperienceInfo` HTTP GET URL at `/id/?page_size=1&public_id=<uuid>`.
     */
    fun buildGetExperienceInfoUrl(capUrl: String, experienceId: UUID): String = buildGetExperienceInfoBatchUrl(capUrl, listOf(experienceId))

    /**
     * Builds a batched `GetExperienceInfo` HTTP GET URL matching the official Second Life viewer:
     * `<capUrl>/id/?page_size=<N>&public_id=<uuid1>&public_id=<uuid2>...` for all unique non-nil
     * UUIDs in [experienceIds], preserving [capUrl]'s scheme and host verbatim.
     */
    fun buildGetExperienceInfoBatchUrl(capUrl: String, experienceIds: Collection<UUID>): String {
        val uniqueIds = LinkedHashSet<UUID>()
        for (id in experienceIds) {
            if (id != NIL_UUID) uniqueIds += id
        }
        if (uniqueIds.isEmpty()) return capUrl
        val queryIndex = capUrl.indexOf('?')
        val rawBase = if (queryIndex >= 0) capUrl.substring(0, queryIndex) else capUrl
        val existingQuery = if (queryIndex >= 0) capUrl.substring(queryIndex + 1) else ""
        val trimmedBase = rawBase.trimEnd('/')
        val idBase = if (trimmedBase.endsWith("/id")) "$trimmedBase/" else "$trimmedBase/id/"
        val idParams = uniqueIds.joinToString("&") { id ->
            "public_id=${URLEncoder.encode(id.toString(), Charsets.UTF_8.name())}"
        }
        val pageParam = "page_size=${uniqueIds.size}"
        val fullQuery = if (existingQuery.isNotEmpty()) {
            "$existingQuery&$pageParam&$idParams"
        } else {
            "$pageParam&$idParams"
        }
        return "$idBase?$fullQuery"
    }

    /**
     * Encodes the LLSD XML payload for `ExperiencePreferences` HTTP `PUT` requests:
     * - [AgentExperienceAction.ALLOW] -> `{"<uuid>": {"permission": "Allow"}}`
     * - [AgentExperienceAction.BLOCK] -> `{"<uuid>": {"permission": "Block"}}`
     * - [AgentExperienceAction.FORGET] -> `null` (use HTTP `DELETE` via [buildExperiencePreferencesDeleteUrl])
     */
    fun encodeExperiencePreferencesPutPayload(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): ByteArray? {
        val permission = when (action) {
            AgentExperienceAction.ALLOW -> "Allow"
            AgentExperienceAction.BLOCK -> "Block"
            AgentExperienceAction.FORGET -> return null
        }
        return Llsd.toXml(mapOf(experienceId.toString() to mapOf("permission" to permission)))
            .toByteArray(Charsets.UTF_8)
    }

    /**
     * Builds the `ExperiencePreferences` HTTP `DELETE` URL for forgetting [experienceId]:
     * `<capUrl>?experience=<uuid>` (or `&experience=<uuid>` if [capUrl] already has a query),
     * preserving [capUrl]'s scheme and host verbatim.
     */
    fun buildExperiencePreferencesDeleteUrl(capUrl: String, experienceId: UUID): String {
        val separator = if ('?' in capUrl) '&' else '?'
        return "${capUrl}${separator}experience=${URLEncoder.encode(experienceId.toString(), Charsets.UTF_8.name())}"
    }

    /**
     * Parses a `RegionExperiences` LLSD response into deduplicated Key (`trusted`), Allowed,
     * and Blocked Experience UUID lists, filtering out nil or malformed UUIDs.
     */
    fun parseRegionExperiences(raw: Any?): RegionExperiencesLists? {
        val rootMap = raw.asLlsdMap() ?: return null
        val key = parseUuidList(rootMap["trusted"], rootMap["key"], rootMap["key_experiences"])
        val allowed = parseUuidList(rootMap["allowed"], rootMap["experiences"])
        val blocked = parseUuidList(rootMap["blocked"], rootMap["blocked_experiences"])
        return RegionExperiencesLists(
            key = key,
            allowed = allowed,
            blocked = blocked,
        )
    }

    /**
     * Encodes the LLSD XML payload for `RegionExperiences` HTTP POST updates:
     * `{"trusted": [...], "allowed": [...], "blocked": [...]}`.
     */
    fun encodeRegionExperiencesPayload(
        key: Collection<UUID>,
        allowed: Collection<UUID>,
        blocked: Collection<UUID>,
    ): ByteArray {
        val payload = linkedMapOf<String, Any>(
            "trusted" to sanitizeUuidList(key),
            "allowed" to sanitizeUuidList(allowed),
            "blocked" to sanitizeUuidList(blocked),
        )
        return Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
    }

    /**
     * Builds the `FindExperienceByName` HTTP GET URL with `page`, `page_size`, and URL-encoded
     * `query` query parameters.
     */
    fun buildFindExperienceByNameUrl(
        capUrl: String,
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): String {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        val encodedQuery = URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
        val separator = if ('?' in capUrl) '&' else '?'
        return "${capUrl}${separator}page=$safePage&page_size=$safePageSize&query=$encodedQuery"
    }

    /**
     * Parses a `FindExperienceByName` LLSD response (`{"experience_keys": [...]}`) into a list
     * of [ExperienceSummary] records.
     */
    fun parseFindExperienceByName(raw: Any?): List<ExperienceSummary> = parseExperienceSummaries(raw, requestedExperienceIds = null)

    /**
     * Parses a `GetCreatorExperiences` LLSD response (`{"experience_ids": [...]}`) into a
     * deduplicated list of non-nil authorized creator Experience UUIDs. Returns `null` when
     * [raw] is not a valid LLSD map.
     */
    fun parseCreatorExperiences(raw: Any?): List<UUID>? {
        val rootMap = raw.asLlsdMap() ?: return null
        return parseUuidList(rootMap["experience_ids"], rootMap["experiences"])
    }

    /**
     * Builds the `GroupExperiences` HTTP GET URL matching the official Second Life viewer
     * (`LLExperienceCache::getGroupExperiences`): `<capUrl>?<groupId>` (or `&<groupId>` when
     * [capUrl] already contains a query string), preserving [capUrl]'s scheme and host verbatim.
     */
    fun buildGroupExperiencesUrl(capUrl: String, groupId: UUID): String {
        val encodedGroupId = URLEncoder.encode(groupId.toString(), Charsets.UTF_8.name())
        return when {
            capUrl.endsWith('?') || capUrl.endsWith('&') -> "$capUrl$encodedGroupId"
            '?' in capUrl -> "$capUrl&$encodedGroupId"
            else -> "$capUrl?$encodedGroupId"
        }
    }

    /**
     * Parses a `GroupExperiences` LLSD response (`{"experience_ids": [...]}`) into a
     * deduplicated list of non-nil group-owned Experience UUIDs, filtering out nil and
     * malformed entries. Returns `null` when [raw] is not a valid LLSD map.
     */
    fun parseGroupExperiences(raw: Any?): List<UUID>? {
        val rootMap = raw.asLlsdMap() ?: return null
        return parseUuidList(rootMap["experience_ids"], rootMap["experiences"])
    }

    /**
     * Encodes the LLSD XML payload for `GetMetadata` HTTP POST requests querying task script
     * metadata fields: `{"object-id": objectId, "item-id": itemId, "fields": ["experience"]}`.
     */
    fun encodeGetMetadataPayload(
        objectId: UUID,
        itemId: UUID,
        fields: List<String> = listOf("experience"),
    ): ByteArray {
        val payload = linkedMapOf<String, Any>(
            "object-id" to objectId,
            "item-id" to itemId,
            "fields" to fields,
        )
        return Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
    }

    /**
     * Parses a `GetMetadata` LLSD response (`{"experience": <uuid>}`) into [TaskScriptMetadata].
     * Returns `null` when [raw] is not a valid LLSD map; returns `TaskScriptMetadata(null)` when
     * the script has no bound Experience or carries a nil UUID.
     */
    fun parseTaskScriptMetadata(raw: Any?): TaskScriptMetadata? {
        val rootMap = raw.asLlsdMap() ?: return null
        val experienceId = parseUuid(rootMap["experience"])
        return TaskScriptMetadata(experienceId = experienceId)
    }

    private fun sanitizeUuidList(uuids: Collection<UUID>): List<UUID> {
        val unique = LinkedHashSet<UUID>()
        for (id in uuids) {
            if (id != NIL_UUID) unique += id
        }
        return unique.toList()
    }

    private fun parseUuidList(vararg rawLists: Any?): List<UUID> {
        val unique = LinkedHashSet<UUID>()
        for (rawList in rawLists) {
            val items = rawList.asLlsdList() ?: continue
            for (item in items) {
                parseUuid(item)?.let { unique += it }
            }
        }
        return unique.toList()
    }

    private fun unwrapEventMap(body: Map<String, Any?>): Map<String, Any?> {
        val nested = (body["Data"] as? List<*>)?.firstOrNull().asLlsdMap()
            ?: body["Data"].asLlsdMap()
            ?: (body["AlertData"] as? List<*>)?.firstOrNull().asLlsdMap()
            ?: body["AlertData"].asLlsdMap()
            ?: (body["ExperienceData"] as? List<*>)?.firstOrNull().asLlsdMap()
            ?: body["ExperienceData"].asLlsdMap()
        return nested ?: body
    }

    private fun parseUuid(raw: Any?): UUID? = when (raw) {
        is UUID -> raw.takeUnless { it == NIL_UUID }

        is String -> raw.trim().takeIf { it.isNotEmpty() }?.let { str ->
            runCatching { UUID.fromString(str) }.getOrNull()?.takeUnless { it == NIL_UUID }
        }

        else -> null
    }

    private fun firstNonBlankString(vararg values: Any?): String {
        for (v in values) {
            val s = (v as? String)?.trim()
            if (!s.isNullOrEmpty()) return s
        }
        return ""
    }
}
