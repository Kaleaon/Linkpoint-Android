package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.util.UUID

/**
 * Id-derived test tag for a person/participant row, or null for the nil UUID.
 */
fun personIdTestTag(prefix: String, id: UUID): String? = uuidIdTestTag(prefix, id)

/** Applies [personIdTestTag] as a test tag, or no tag for a nil-UUID person. */
fun Modifier.testTagForPersonId(prefix: String, id: UUID): Modifier = personIdTestTag(prefix, id)?.let { testTag(it) } ?: this

/**
 * Composite id-derived test tag (`<prefix>_<id>_<suffix>`), or null for the
 * nil UUID: a nil-id person omits the whole tag, suffix included.
 */
fun personIdTestTag(prefix: String, id: UUID, suffix: String): String? = personIdTestTag(prefix, id)?.let { "${it}_$suffix" }

/** Applies the composite [personIdTestTag] as a test tag, or no tag for a nil-UUID person. */
fun Modifier.testTagForPersonId(prefix: String, id: UUID, suffix: String): Modifier = personIdTestTag(prefix, id, suffix)?.let { testTag(it) } ?: this

/**
 * Id-derived test tag for a saved contact, whose id is stored as a string,
 * or null when that string carries no person identity.
 */
fun contactIdTestTag(prefix: String, id: String): String? {
    if (id.isBlank()) return null
    val parsed = runCatching { UUID.fromString(id.trim()) }.getOrNull()
    if (parsed != null && parsed.mostSignificantBits == 0L && parsed.leastSignificantBits == 0L) return null
    return "${prefix}_$id"
}

/** Applies [contactIdTestTag] as a test tag, or no tag for a nil/blank contact id. */
fun Modifier.testTagForContactId(prefix: String, id: String): Modifier = contactIdTestTag(prefix, id)?.let { testTag(it) } ?: this

/**
 * Composite contact tag (`<prefix>_<id>_<suffix>`), or null for a nil/blank
 * contact id: the whole tag is omitted, suffix included.
 */
fun contactIdTestTag(prefix: String, id: String, suffix: String): String? = contactIdTestTag(prefix, id)?.let { "${it}_$suffix" }

/** Applies the composite [contactIdTestTag] as a test tag, or no tag for a nil/blank contact id. */
fun Modifier.testTagForContactId(prefix: String, id: String, suffix: String): Modifier = contactIdTestTag(prefix, id, suffix)?.let { testTag(it) } ?: this

/**
 * The agent identity a saved contact id carries, or null when it carries none.
 */
fun contactIdentityUuid(id: String): UUID? {
    if (id.isBlank()) return null
    val parsed = runCatching { UUID.fromString(id.trim()) }.getOrNull() ?: return null
    if (parsed.mostSignificantBits == 0L && parsed.leastSignificantBits == 0L) return null
    return parsed
}

fun uuidIdTestTag(prefix: String, id: UUID): String? = if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
    null
} else {
    "${prefix}_$id"
}
