package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.scene.AttachmentLocalTransform
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID

/** Persisted local fit preset for a worn attachment, keyed by inventory item UUID or object name. */
@Serializable
data class AttachmentFitPreset(
    val id: String = UUID.randomUUID().toString(),
    val attachmentKey: String,
    val name: String,
    val attachmentPoint: Int = 0,
    val positionX: Float,
    val positionY: Float,
    val positionZ: Float,
    val rotationX: Float,
    val rotationY: Float,
    val rotationZ: Float,
    val rotationW: Float,
    val scaleX: Float,
    val scaleY: Float,
    val scaleZ: Float,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    fun toLocalTransform(): AttachmentLocalTransform = AttachmentLocalTransform(
        position = Vec3(positionX, positionY, positionZ),
        rotation = Quat(rotationX, rotationY, rotationZ, rotationW).normalized(),
        scale = Vec3(scaleX, scaleY, scaleZ),
    )

    companion object {
        fun fromTransform(
            id: String = UUID.randomUUID().toString(),
            attachmentKey: String,
            name: String,
            attachmentPoint: Int,
            transform: AttachmentLocalTransform,
            nowMs: Long = System.currentTimeMillis(),
        ): AttachmentFitPreset {
            val rot = transform.rotation.normalized()
            return AttachmentFitPreset(
                id = id,
                attachmentKey = attachmentKey,
                name = name.trim(),
                attachmentPoint = attachmentPoint,
                positionX = transform.position.x,
                positionY = transform.position.y,
                positionZ = transform.position.z,
                rotationX = rot.x,
                rotationY = rot.y,
                rotationZ = rot.z,
                rotationW = rot.w,
                scaleX = transform.scale.x,
                scaleY = transform.scale.y,
                scaleZ = transform.scale.z,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
            )
        }
    }
}

@Serializable
private data class AttachmentFitPresetEnvelope(
    val schemaVersion: Int = 1,
    val presets: List<AttachmentFitPreset> = emptyList(),
)

/**
 * File-backed local persistence store for [AttachmentFitPreset] entries.
 *
 * Presets are keyed by attachment inventory item UUID (`item:<uuid>`) when available, falling back
 * to normalized object name (`name:<lower-trimmed-name>`). Writes use an atomic temp-file swap so
 * saved presets survive app restarts cleanly.
 */
class AttachmentFitPresetStore(
    private val storageFile: File,
) {
    constructor(context: Context) : this(File(context.filesDir, DEFAULT_FILE_NAME))

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    /** Returns all saved presets for [attachmentKey], ordered most recently updated first. */
    fun presetsFor(attachmentKey: String): List<AttachmentFitPreset> = synchronized(lock) {
        val normalizedKey = attachmentKey.trim()
        if (normalizedKey.isEmpty()) return emptyList()
        readEnvelopeLocked().presets
            .filter { it.attachmentKey == normalizedKey }
            .sortedByDescending { it.updatedAtMs }
    }

    /** Returns all saved presets across all attachments. */
    fun allPresets(): List<AttachmentFitPreset> = synchronized(lock) {
        readEnvelopeLocked().presets.sortedByDescending { it.updatedAtMs }
    }

    /** Saves a new preset (or overwrites an existing preset with the same [name] for [attachmentKey]). */
    fun savePreset(
        attachmentKey: String,
        name: String,
        attachmentPoint: Int,
        transform: AttachmentLocalTransform,
        nowMs: Long = System.currentTimeMillis(),
    ): AttachmentFitPreset = synchronized(lock) {
        val cleanKey = attachmentKey.trim()
        val cleanName = name.trim().ifEmpty { DEFAULT_PRESET_NAME }
        val current = readEnvelopeLocked().presets.toMutableList()
        val existingIdx = current.indexOfFirst {
            it.attachmentKey == cleanKey && it.name.equals(cleanName, ignoreCase = true)
        }
        val saved = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            val updated = AttachmentFitPreset.fromTransform(
                id = prev.id,
                attachmentKey = cleanKey,
                name = cleanName,
                attachmentPoint = attachmentPoint,
                transform = transform,
                nowMs = nowMs,
            ).copy(createdAtMs = prev.createdAtMs)
            current[existingIdx] = updated
            updated
        } else {
            val created = AttachmentFitPreset.fromTransform(
                attachmentKey = cleanKey,
                name = cleanName,
                attachmentPoint = attachmentPoint,
                transform = transform,
                nowMs = nowMs,
            )
            val _ = current.add(created)
            created
        }
        writeEnvelopeLocked(AttachmentFitPresetEnvelope(presets = current))
        saved
    }

    /** Renames preset [presetId] to [newName]. Returns the updated preset or null if not found. */
    fun renamePreset(
        presetId: String,
        newName: String,
        nowMs: Long = System.currentTimeMillis(),
    ): AttachmentFitPreset? = synchronized(lock) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return null
        val current = readEnvelopeLocked().presets.toMutableList()
        val idx = current.indexOfFirst { it.id == presetId }
        if (idx < 0) return null
        val updated = current[idx].copy(name = cleanName, updatedAtMs = nowMs)
        current[idx] = updated
        writeEnvelopeLocked(AttachmentFitPresetEnvelope(presets = current))
        updated
    }

    /** Deletes preset [presetId]. Returns true if a preset was removed. */
    fun deletePreset(presetId: String): Boolean = synchronized(lock) {
        val current = readEnvelopeLocked().presets.toMutableList()
        val removed = current.removeAll { it.id == presetId }
        if (removed) {
            writeEnvelopeLocked(AttachmentFitPresetEnvelope(presets = current))
        }
        removed
    }

    private fun readEnvelopeLocked(): AttachmentFitPresetEnvelope {
        if (!storageFile.isFile) return AttachmentFitPresetEnvelope()
        return runCatching {
            val raw = storageFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) {
                AttachmentFitPresetEnvelope()
            } else {
                json.decodeFromString<AttachmentFitPresetEnvelope>(raw)
            }
        }.getOrElse { AttachmentFitPresetEnvelope() }
    }

    private fun writeEnvelopeLocked(envelope: AttachmentFitPresetEnvelope) {
        val parent = storageFile.parentFile
        if (parent != null && !parent.exists()) {
            val _ = parent.mkdirs()
        }
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(json.encodeToString(AttachmentFitPresetEnvelope.serializer(), envelope), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            tmp.copyTo(storageFile, overwrite = true)
            val _ = tmp.delete()
        }
    }

    companion object {
        const val DEFAULT_FILE_NAME: String = "attachment_fit_presets.json"
        const val DEFAULT_PRESET_NAME: String = "Saved Fit"

        /**
         * Builds the canonical persistence key for an attachment: prefers [attachItemId] UUID,
         * falling back to normalized [objectName].
         */
        fun attachmentKeyFor(attachItemId: UUID?, objectName: String): String = if (attachItemId != null) {
            "item:${attachItemId.toString().lowercase(Locale.ROOT)}"
        } else {
            "name:${objectName.trim().lowercase(Locale.ROOT)}"
        }
    }
}
