package app.linkpoint.core.sim

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Snapshot of a scene prim hosted by [LocalGridServer] or imported from an OAR/PFS archive. */
data class LocalScenePrim(
    val localId: Long,
    val name: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val fullId: UUID = UUID(0x1234, localId),
    val parentId: Long = 0L,
    val linkOrder: Int = 0,
    val rotation: Quat = Quat.IDENTITY,
    val params: PrimParams = PrimParams(),
    val textures: TextureEntry? = null,
    val materialIds: List<UUID> = emptyList(),
    val light: LightParams? = null,
    val lightImage: LightImageParams? = null,
    val flexible: FlexibleParams? = null,
    val physicsData: ObjectPhysicsData? = null,
    val sculpt: SculptInfo? = null,
    val reflectionProbe: ReflectionProbeParams? = null,
    val textureAnim: TextureAnimParams? = null,
    val particles: ParticleParams? = null,
    val isAnimesh: Boolean = false,
    val pcode: Int = PCode.PRIM,
    val clickAction: Int = ClickAction.TOUCH,
    val updateFlags: Long = 0L,
    val text: String? = null,
    val textColor: Int = SimObject.DEFAULT_TEXT_COLOR,
    val mediaEntries: List<MediaEntry?> = emptyList(),
    val inspectInfo: ObjectInspectInfo? = null,
    val taskInventory: List<TaskInventoryItem> = emptyList(),
    val faceMaterialOverrides: Map<Int, MaterialOverride> = emptyMap(),
    val faceLegacyMaterials: Map<Int, LegacyMaterial> = emptyMap(),
)

/** Summary returned by [LocalGridOarCodec.importOar]. */
data class OarImportResult(
    val prims: List<LocalScenePrim>,
    val assetEntryCount: Int,
    val regionName: String?,
)

/** Summary returned by [LocalGridOarCodec.exportOar]. */
data class OarExportResult(
    val primCount: Int,
    val bytesWritten: Long,
)

/** Limit category exceeded while importing an `.oar` archive. */
enum class OarLimitType {
    MAX_ENTRIES,
    MAX_ENTRY_BYTES,
    MAX_TOTAL_DECOMPRESSED_BYTES,
    MAX_PRIMS,
}

/**
 * Thrown by [LocalGridOarCodec.importOar] when an `.oar` archive exceeds a configured
 * [OarReadLimits] bound. Extends [IllegalArgumentException] for caller compatibility.
 */
class OarLimitExceededException(
    val limitType: OarLimitType,
    val limitValue: Long,
    message: String,
) : IllegalArgumentException(message)

/** Decompression safety bounds enforced when reading `.oar` archives. */
data class OarReadLimits(
    val maxEntries: Int = LocalGridOarCodec.MAX_TAR_ENTRIES,
    val maxEntryBytes: Long = LocalGridOarCodec.MAX_ENTRY_BYTES,
    val maxTotalDecompressedBytes: Long = LocalGridOarCodec.MAX_TOTAL_DECOMPRESSED_BYTES,
    val maxPrims: Int = LocalGridOarCodec.MAX_IMPORT_PRIMS,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxEntryBytes > 0L) { "maxEntryBytes must be positive" }
        require(maxTotalDecompressedBytes > 0L) { "maxTotalDecompressedBytes must be positive" }
        require(maxPrims > 0) { "maxPrims must be positive" }
    }
}

/**
 * Pure-JVM OpenSim Region Archive (`.oar`, gzip-compressed POSIX ustar tar) exporter and importer
 * for [LocalGridServer].
 */
object LocalGridOarCodec {
    private val NAME_REGEX = Regex("""<Name>([^<]*)</Name>""")
    private val GROUP_POS_REGEX = Regex(
        """<GroupPosition>\s*<X>([^<]+)</X>\s*<Y>([^<]+)</Y>\s*<Z>([^<]+)</Z>\s*</GroupPosition>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val SCALE_REGEX = Regex(
        """<Scale>\s*<X>([^<]+)</X>\s*<Y>([^<]+)</Y>\s*<Z>([^<]+)</Z>\s*</Scale>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    fun exportOar(
        regionName: String,
        prims: List<LocalScenePrim>,
        output: OutputStream,
    ): OarExportResult {
        val tar = TarWriter()
        val archiveXml = buildString {
            append("""<?xml version="1.0" encoding="utf-16"?>""")
            append("""<archive major_version="0" minor_version="8">""")
            append("""<creation_info><datetime>${System.currentTimeMillis() / 1000L}</datetime>""")
            append("""<id>${UUID.randomUUID()}</id></creation_info>""")
            append("""<assets_included>false</assets_included></archive>""")
        }
        tar.add("archive.xml", archiveXml.toByteArray(Charsets.UTF_8))

        val settingsXml = "<RegionSettings><RegionName>${escapeXml(regionName)}</RegionName></RegionSettings>"
        tar.add("settings/${sanitizeFileName(regionName)}.xml", settingsXml.toByteArray(Charsets.UTF_8))

        prims.forEachIndexed { idx, prim ->
            val uuid = UUID.nameUUIDFromBytes("local-prim-${prim.localId}-${prim.name}".toByteArray(Charsets.UTF_8))
            val objXml = buildString {
                append("<SceneObjectGroup><RootPart><SceneObjectPart>")
                append("<UUID><Guid>$uuid</Guid></UUID>")
                append("<Name>${escapeXml(prim.name)}</Name>")
                append("<GroupPosition><X>${prim.x}</X><Y>${prim.y}</Y><Z>${prim.z}</Z></GroupPosition>")
                append("<Scale><X>${prim.sx}</X><Y>${prim.sy}</Y><Z>${prim.sz}</Z></Scale>")
                append("</SceneObjectPart></RootPart><OtherParts /></SceneObjectGroup>")
            }
            val fileName = "objects/${sanitizeFileName(prim.name)}_${idx + 1}_$uuid.xml"
            tar.add(fileName, objXml.toByteArray(Charsets.UTF_8))
        }

        val tarBytes = tar.finish()
        val gzipBytes = ByteArrayOutputStream()
        GZIPOutputStream(gzipBytes).use { gz -> gz.write(tarBytes) }
        val payload = gzipBytes.toByteArray()
        output.write(payload)
        output.flush()
        return OarExportResult(primCount = prims.size, bytesWritten = payload.size.toLong())
    }

    fun importOar(
        input: InputStream,
        limits: OarReadLimits = OarReadLimits(),
    ): OarImportResult {
        val prims = ArrayList<LocalScenePrim>()
        var assetCount = 0
        var regionName: String? = null
        var nextLocalId = 100L
        var entryCount = 0
        val skipScratch = ByteArray(4096)

        BoundedInputStream(GZIPInputStream(input), limits.maxTotalDecompressedBytes).use { bounded ->
            val header = ByteArray(512)
            while (true) {
                val read = readFully(bounded, header)
                if (read < 512 || header.all { it.toInt() == 0 }) break

                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_ENTRIES,
                        limitValue = limits.maxEntries.toLong(),
                        message = "OAR archive exceeds maximum tar entry count (${limits.maxEntries})",
                    )
                }

                val entryName = extractString(header, 0, 100)
                val sizeOctal = extractString(header, 124, 12).trim()
                val size = parseTarSize(sizeOctal, entryName)
                val pad = (512L - (size % 512L)) % 512L
                val remainingBudget = limits.maxTotalDecompressedBytes - bounded.totalBytesRead
                if (size > remainingBudget || pad > remainingBudget - size) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = limits.maxTotalDecompressedBytes,
                        message = "OAR archive exceeds maximum decompressed size (${limits.maxTotalDecompressedBytes} bytes)",
                    )
                }

                val lower = entryName.lowercase(Locale.ROOT)
                val isAssetEntry = lower.startsWith("assets/") && !lower.endsWith("/")
                val isSettingsXml = lower.startsWith("settings/") && lower.endsWith(".xml")
                val isObjectXml = lower.startsWith("objects/") && lower.endsWith(".xml")

                if (isAssetEntry || (!isSettingsXml && !isObjectXml)) {
                    if (size > 0L) skipFully(bounded, size, skipScratch)
                    if (pad > 0L) skipFully(bounded, pad, skipScratch)
                    if (isAssetEntry) {
                        assetCount++
                    }
                    continue
                }

                if (isObjectXml && size > 0L && prims.size >= limits.maxPrims) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_PRIMS,
                        limitValue = limits.maxPrims.toLong(),
                        message = "OAR archive exceeds maximum prim count (${limits.maxPrims})",
                    )
                }

                if (size > limits.maxEntryBytes) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_ENTRY_BYTES,
                        limitValue = limits.maxEntryBytes,
                        message = "OAR archive entry '$entryName' exceeds maximum entry size (${limits.maxEntryBytes} bytes)",
                    )
                }

                val data = if (size > 0L) {
                    val buf = ByteArray(size.toInt())
                    val _ = readFully(bounded, buf)
                    buf
                } else {
                    ByteArray(0)
                }
                if (pad > 0L) skipFully(bounded, pad, skipScratch)

                when {
                    isSettingsXml && data.isNotEmpty() -> {
                        val xml = String(data, Charsets.UTF_8)
                        val match = Regex("""<RegionName>([^<]+)</RegionName>""").find(xml)
                        if (match != null) {
                            regionName = match.groupValues[1].trim()
                        }
                    }

                    isObjectXml && data.isNotEmpty() -> {
                        val xml = String(data, Charsets.UTF_8)
                        val name = NAME_REGEX.find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: entryName.substringAfterLast('/').substringBeforeLast('.')
                        val pos = GROUP_POS_REGEX.find(xml)
                        val scale = SCALE_REGEX.find(xml)
                        val x = pos?.groupValues?.get(1)?.toFloatOrNull()?.coerceIn(0f, 256f) ?: 128f
                        val y = pos?.groupValues?.get(2)?.toFloatOrNull()?.coerceIn(0f, 256f) ?: 128f
                        val z = pos?.groupValues?.get(3)?.toFloatOrNull()?.coerceIn(0f, 4096f) ?: LocalGridServer.TERRAIN_HEIGHT + 1f
                        val sx = scale?.groupValues?.get(1)?.toFloatOrNull()?.coerceIn(0.05f, 64f) ?: 1f
                        val sy = scale?.groupValues?.get(2)?.toFloatOrNull()?.coerceIn(0.05f, 64f) ?: 1f
                        val sz = scale?.groupValues?.get(3)?.toFloatOrNull()?.coerceIn(0.05f, 64f) ?: 1f
                        prims += LocalScenePrim(
                            localId = nextLocalId++,
                            name = name,
                            x = x,
                            y = y,
                            z = z,
                            sx = sx,
                            sy = sy,
                            sz = sz,
                        )
                    }
                }
            }
        }
        return OarImportResult(
            prims = prims,
            assetEntryCount = assetCount,
            regionName = regionName,
        )
    }

    const val MAX_ENTRY_BYTES = 16L * 1024L * 1024L
    const val MAX_TOTAL_DECOMPRESSED_BYTES = 64L * 1024L * 1024L
    const val MAX_TAR_ENTRIES = 10_000
    const val MAX_IMPORT_PRIMS = 4_096

    private fun parseTarSize(sizeOctal: String, entryName: String): Long {
        if (sizeOctal.isEmpty()) return 0L
        if (sizeOctal.startsWith('-')) {
            throw IllegalArgumentException("Negative tar entry size '$sizeOctal' for '$entryName'")
        }
        if (!sizeOctal.all { it in '0'..'7' }) {
            throw IllegalArgumentException("Invalid tar entry size '$sizeOctal' for '$entryName'")
        }
        return sizeOctal.toLongOrNull(8)
            ?: throw IllegalArgumentException("Tar entry size overflow '$sizeOctal' for '$entryName'")
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long,
    ) : InputStream() {
        var totalBytesRead: Long = 0L
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) {
                totalBytesRead += 1L
                if (totalBytesRead > maxBytes) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = maxBytes,
                        message = "OAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                    )
                }
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val remaining = maxBytes - totalBytesRead
            val maxToRead = if (remaining <= 0L) 1 else minOf(len.toLong(), remaining + 1L).toInt()
            val n = delegate.read(b, off, maxToRead)
            if (n > 0) {
                totalBytesRead += n.toLong()
                if (totalBytesRead > maxBytes) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = maxBytes,
                        message = "OAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                    )
                }
            }
            return n
        }

        override fun close() {
            delegate.close()
        }
    }

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun sanitizeFileName(value: String): String = value.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "object" }

    private fun extractString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = (offset + maxLen).coerceAtMost(buf.size)
        while (end < limit && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun readFully(input: InputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val n = input.read(dest, total, dest.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, count: Long, scratch: ByteArray) {
        var remaining = count
        while (remaining > 0L) {
            val n = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n < 0) break
            remaining -= n
        }
    }

    private class TarWriter {
        private val out = ByteArrayOutputStream()

        fun add(name: String, data: ByteArray) {
            val h = ByteArray(512)
            fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
            put(0, name.take(99))
            put(100, "0000644\u0000")
            put(108, "0000000\u0000")
            put(116, "0000000\u0000")
            put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
            put(136, String.format(Locale.ROOT, "%011o\u0000", System.currentTimeMillis() / 1000L))
            put(156, "0")
            put(257, "ustar\u000000")
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            put(148, String.format(Locale.ROOT, "%06o\u0000 ", h.sumOf { it.toInt() and 0xFF }))
            out.write(h)
            out.write(data)
            val rem = (512 - data.size % 512) % 512
            if (rem > 0) out.write(ByteArray(rem))
        }

        fun finish(): ByteArray {
            out.write(ByteArray(1024))
            return out.toByteArray()
        }
    }
}
