package app.linkpoint.viewer.world

import app.linkpoint.core.util.XmlSupport
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object SnapshotMetadataPackager {

    internal const val EXIF_SOFTWARE_NAME = "Linkpoint"
    private val exifDateTimeFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)

    /**
     * Format a canonical web SLURL (`https://maps.secondlife.com/secondlife/<Region>/<x>/<y>/<z>`)
     * using RFC 3986 percent-encoding for the region path segment. Returns null if [regionName] is blank.
     */
    fun buildSlurl(
        regionName: String?,
        x: Int? = null,
        y: Int? = null,
        z: Int? = null,
    ): String? = SnapshotSlurlFormatter.buildSlurl(
        regionName = regionName,
        x = x,
        y = y,
        z = z,
    )

    /**
     * Build an optional share caption (`Intent.EXTRA_TEXT`) containing the parcel/region, SLURL,
     * and any enabled outfit credits style card. Returns null when [metadata] is null or neither
     * location sharing nor outfit credits produce shareable content.
     */
    fun buildShareCaption(metadata: SnapshotMetadata?): String? {
        if (metadata == null) return null
        val locationPart = if (metadata.includeLocation) {
            val slurl = metadata.effectiveSlurl()
            if (slurl != null) {
                val region = metadata.effectiveRegionName()
                val parcel = metadata.effectiveParcelName()
                val locationHeader = when {
                    parcel != null && region != null && !parcel.equals(region, ignoreCase = true) -> "$parcel — $region"
                    region != null -> region
                    parcel != null -> parcel
                    else -> null
                }
                if (locationHeader != null) "$locationHeader\n$slurl" else slurl
            } else {
                null
            }
        } else {
            null
        }
        val styleCardPart = metadata.effectiveStyleCard()
        return when {
            locationPart != null && styleCardPart != null -> "$locationPart\n\n$styleCardPart"
            locationPart != null -> locationPart
            styleCardPart != null -> styleCardPart
            else -> null
        }
    }

    /**
     * Build an XMP XML packet carrying Second Life region, parcel, SLURL, optional photographer
     * attribution, and optional Google Photo Sphere (`GPano`) tags for 360° panoramas.
     */
    fun buildSnapshotXmp(
        metadata: SnapshotMetadata?,
        gpanoWidth: Int? = null,
        gpanoHeight: Int? = null,
        headingDegrees: Float = 0f,
    ): String {
        val descriptionBlock = buildSnapshotXmpDescriptionBlock(
            metadata = metadata,
            gpanoWidth = gpanoWidth,
            gpanoHeight = gpanoHeight,
            headingDegrees = headingDegrees,
        )
        return buildString {
            appendLine("""<x:xmpmeta xmlns:x="adobe:ns:meta/">""")
            appendLine("""  <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""")
            append(descriptionBlock)
            appendLine("  </rdf:RDF>")
            append("</x:xmpmeta>")
        }
    }

    private fun buildSnapshotXmpDescriptionBlock(
        metadata: SnapshotMetadata?,
        gpanoWidth: Int? = null,
        gpanoHeight: Int? = null,
        headingDegrees: Float = 0f,
        motionPhotoVideoLength: Int? = null,
        motionPhotoPresentationTimestampUs: Long = -1L,
        includeContainerDirectory: Boolean = true,
    ): String {
        val region = metadata?.effectiveRegionName()
        val parcel = metadata?.effectiveParcelName()
        val slurl = metadata?.effectiveSlurl()
        val coords = metadata?.effectiveCoordinatesLabel()
        val photographer = metadata?.effectivePhotographerName()
        val outfitCredits = metadata?.effectiveOutfitCredits().orEmpty()
        val desc = buildMetadataSummary(metadata)
        val hasGpano = gpanoWidth != null && gpanoHeight != null && gpanoWidth > 0 && gpanoHeight > 0
        val hasMotionPhoto = motionPhotoVideoLength != null && motionPhotoVideoLength > 0

        return buildString {
            append("""    <rdf:Description rdf:about="" """)
            append("""xmlns:dc="http://purl.org/dc/elements/1.1/" """)
            append("""xmlns:xmp="http://ns.adobe.com/xap/1.0/" """)
            append("""xmlns:sl="http://secondlife.com/ns/snapshot/1.0/"""")
            if (hasGpano) {
                append(""" xmlns:GPano="http://ns.google.com/photos/1.0/panorama/"""")
            }
            if (hasMotionPhoto) {
                append(""" xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"""")
                if (includeContainerDirectory) {
                    append(""" xmlns:Container="http://ns.google.com/photos/1.0/container/"""")
                    append(""" xmlns:Item="http://ns.google.com/photos/1.0/container/item/"""")
                }
                append(""" GCamera:MotionPhoto="1"""")
                append(""" GCamera:MotionPhotoVersion="1"""")
                append(""" GCamera:MotionPhotoPresentationTimestampUs="$motionPhotoPresentationTimestampUs"""")
            }
            appendLine(">")
            appendLine("""      <xmp:CreatorTool>$EXIF_SOFTWARE_NAME</xmp:CreatorTool>""")
            if (desc != null) {
                appendLine("""      <dc:description><rdf:Alt><rdf:li xml:lang="x-default">${XmlSupport.escapeXml(desc, escapeQuotes = true)}</rdf:li></rdf:Alt></dc:description>""")
            }
            if (photographer != null) {
                appendLine("""      <dc:creator><rdf:Seq><rdf:li>${XmlSupport.escapeXml(photographer, escapeQuotes = true)}</rdf:li></rdf:Seq></dc:creator>""")
            }
            if (region != null) {
                appendLine("""      <sl:Region>${XmlSupport.escapeXml(region, escapeQuotes = true)}</sl:Region>""")
            }
            if (parcel != null) {
                appendLine("""      <sl:Parcel>${XmlSupport.escapeXml(parcel, escapeQuotes = true)}</sl:Parcel>""")
            }
            if (slurl != null) {
                appendLine("""      <sl:Slurl>${XmlSupport.escapeXml(slurl, escapeQuotes = true)}</sl:Slurl>""")
            }
            if (coords != null) {
                appendLine("""      <sl:Coordinates>${XmlSupport.escapeXml(coords, escapeQuotes = true)}</sl:Coordinates>""")
            }
            if (outfitCredits.isNotEmpty()) {
                appendLine("      <sl:OutfitCredits>")
                appendLine("        <rdf:Seq>")
                for (credit in outfitCredits) {
                    appendLine("""          <rdf:li rdf:parseType="Resource">""")
                    val slot = credit.normalizedSlot()
                    if (slot.isNotEmpty()) {
                        appendLine("""            <sl:Slot>${XmlSupport.escapeXml(slot, escapeQuotes = true)}</sl:Slot>""")
                    }
                    appendLine("""            <sl:ItemName>${XmlSupport.escapeXml(credit.normalizedItemName(), escapeQuotes = true)}</sl:ItemName>""")
                    credit.normalizedCreatorName()?.let { creatorName ->
                        appendLine("""            <sl:CreatorName>${XmlSupport.escapeXml(creatorName, escapeQuotes = true)}</sl:CreatorName>""")
                    }
                    credit.normalizedCreatorId()?.let { creatorId ->
                        appendLine("""            <sl:CreatorId>${XmlSupport.escapeXml(creatorId, escapeQuotes = true)}</sl:CreatorId>""")
                    }
                    appendLine("          </rdf:li>")
                }
                appendLine("        </rdf:Seq>")
                appendLine("      </sl:OutfitCredits>")
            }
            if (hasGpano) {
                appendLine("""      <GPano:ProjectionType>equirectangular</GPano:ProjectionType>""")
                appendLine("""      <GPano:UsePanoramaViewer>True</GPano:UsePanoramaViewer>""")
                appendLine("""      <GPano:FullPanoWidthPixels>$gpanoWidth</GPano:FullPanoWidthPixels>""")
                appendLine("""      <GPano:FullPanoHeightPixels>$gpanoHeight</GPano:FullPanoHeightPixels>""")
                appendLine("""      <GPano:CroppedAreaImageWidthPixels>$gpanoWidth</GPano:CroppedAreaImageWidthPixels>""")
                appendLine("""      <GPano:CroppedAreaImageHeightPixels>$gpanoHeight</GPano:CroppedAreaImageHeightPixels>""")
                appendLine("""      <GPano:CroppedAreaLeftPixels>0</GPano:CroppedAreaLeftPixels>""")
                appendLine("""      <GPano:CroppedAreaTopPixels>0</GPano:CroppedAreaTopPixels>""")
                appendLine("""      <GPano:PoseHeadingDegrees>${String.format(Locale.US, "%.1f", headingDegrees)}</GPano:PoseHeadingDegrees>""")
            }
            if (hasMotionPhoto && includeContainerDirectory) {
                appendLine("      <Container:Directory>")
                appendLine("        <rdf:Seq>")
                appendLine("""          <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary"/></rdf:li>""")
                appendLine(buildMotionPhotoDirectoryItemXml(motionPhotoVideoLength))
                appendLine("        </rdf:Seq>")
                appendLine("      </Container:Directory>")
            }
            appendLine("    </rdf:Description>")
        }
    }

    private fun buildMotionPhotoDirectoryItemXml(mp4Length: Int): String = """          <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$mp4Length" Item:Padding="0"/></rdf:li>"""

    private fun buildMetadataSummary(metadata: SnapshotMetadata?): String? {
        if (metadata == null) return null
        val parts = mutableListOf<String>()
        metadata.effectiveDescription()?.let { parts += it }
        val parcel = metadata.effectiveParcelName()
        val region = metadata.effectiveRegionName()
        when {
            parcel != null && region != null && !parcel.equals(region, ignoreCase = true) -> parts += "$parcel — $region"
            region != null -> parts += region
            parcel != null -> parts += parcel
        }
        metadata.effectiveSlurl()?.let { parts += it }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" | ")
    }

    private fun buildExifUserCommentText(metadata: SnapshotMetadata): String? {
        val parts = mutableListOf<String>()
        metadata.effectiveRegionName()?.let { parts += "Region: $it" }
        metadata.effectiveParcelName()?.let { parts += "Parcel: $it" }
        metadata.effectiveSlurl()?.let { parts += "SLURL: $it" }
        metadata.effectivePhotographerName()?.let { parts += "Photographer: $it" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    /**
     * Build a standards-compliant EXIF 2.32 APP1 segment (`0xFFE1` + `"Exif\0\0"` + little-endian TIFF)
     * carrying `ImageDescription`, `Software`, `DateTime`, optional `Artist`, and ExifIFD `UserComment`.
     */
    internal fun buildExifApp1Segment(metadata: SnapshotMetadata): ByteArray {
        val dateTimeStr = metadata.capturedAt.atZone(ZoneId.systemDefault()).format(exifDateTimeFmt)
        val imageDescription = buildMetadataSummary(metadata)
        val artist = metadata.effectivePhotographerName()
        val userComment = buildExifUserCommentText(metadata)

        // Collect IFD0 entries in strict ascending TIFF tag order.
        data class IfdEntry(val tag: Int, val type: Int, val count: Int, val data: ByteArray)

        val ifd0Entries = mutableListOf<IfdEntry>()
        if (imageDescription != null) {
            val bytes = (imageDescription + "\u0000").toByteArray(Charsets.UTF_8)
            ifd0Entries += IfdEntry(tag = 0x010E, type = 2, count = bytes.size, data = bytes)
        }
        run {
            val bytes = (EXIF_SOFTWARE_NAME + "\u0000").toByteArray(Charsets.US_ASCII)
            ifd0Entries += IfdEntry(tag = 0x0131, type = 2, count = bytes.size, data = bytes)
        }
        run {
            val bytes = (dateTimeStr + "\u0000").toByteArray(Charsets.US_ASCII)
            ifd0Entries += IfdEntry(tag = 0x0132, type = 2, count = bytes.size, data = bytes)
        }
        if (artist != null) {
            val bytes = (artist + "\u0000").toByteArray(Charsets.UTF_8)
            ifd0Entries += IfdEntry(tag = 0x013B, type = 2, count = bytes.size, data = bytes)
        }

        val hasExifSubIfd = userComment != null
        val ifd0Count = ifd0Entries.size + if (hasExifSubIfd) 1 else 0
        // TIFF header (8) + count (2) + entries (12 * n) + nextIFD (4)
        val ifd0DataStart = 8 + 2 + (ifd0Count * 12) + 4
        var cursor = ifd0DataStart
        val ifd0Offsets = IntArray(ifd0Entries.size)
        for (i in ifd0Entries.indices) {
            val size = ifd0Entries[i].data.size
            if (size > 4) {
                ifd0Offsets[i] = cursor
                cursor += size
                if (cursor % 2 != 0) cursor++
            }
        }
        val exifIfdOffset = cursor

        val tiff = ByteArrayOutputStream()
        fun writeU16Le(v: Int) {
            tiff.write(v and 0xFF)
            tiff.write((v ushr 8) and 0xFF)
        }
        fun writeU32Le(v: Int) {
            tiff.write(v and 0xFF)
            tiff.write((v ushr 8) and 0xFF)
            tiff.write((v ushr 16) and 0xFF)
            tiff.write((v ushr 24) and 0xFF)
        }

        // Little-endian TIFF header ("II", 42, IFD0 offset = 8)
        tiff.write('I'.code)
        tiff.write('I'.code)
        writeU16Le(42)
        writeU32Le(8)

        // IFD0
        writeU16Le(ifd0Count)
        for (i in ifd0Entries.indices) {
            val entry = ifd0Entries[i]
            writeU16Le(entry.tag)
            writeU16Le(entry.type)
            writeU32Le(entry.count)
            if (entry.data.size <= 4) {
                tiff.write(entry.data)
                repeat(4 - entry.data.size) { tiff.write(0) }
            } else {
                writeU32Le(ifd0Offsets[i])
            }
        }
        if (hasExifSubIfd) {
            writeU16Le(0x8769) // ExifIFDPointer
            writeU16Le(4) // LONG
            writeU32Le(1)
            writeU32Le(exifIfdOffset)
        }
        writeU32Le(0) // Next IFD = none

        // IFD0 out-of-line data
        for (entry in ifd0Entries) {
            if (entry.data.size > 4) {
                tiff.write(entry.data)
                if (entry.data.size % 2 != 0) tiff.write(0)
            }
        }

        // Exif Sub-IFD (UserComment)
        if (userComment != null) {
            val prefix = byteArrayOf('A'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(), 'I'.code.toByte(), 'I'.code.toByte(), 0, 0, 0)
            val commentBytes = prefix + userComment.toByteArray(Charsets.UTF_8)
            val commentDataOffset = exifIfdOffset + 2 + 12 + 4
            writeU16Le(1) // 1 entry
            writeU16Le(0x9286) // UserComment
            writeU16Le(7) // UNDEFINED
            writeU32Le(commentBytes.size)
            writeU32Le(commentDataOffset)
            writeU32Le(0) // Next IFD
            tiff.write(commentBytes)
        }

        val tiffBytes = tiff.toByteArray()
        val exifHeader = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
        val segLen = 2 + exifHeader.size + tiffBytes.size
        if (segLen > 0xFFFF) return ByteArray(0)

        val segment = ByteArray(2 + segLen)
        segment[0] = 0xFF.toByte()
        segment[1] = 0xE1.toByte()
        segment[2] = ((segLen ushr 8) and 0xFF).toByte()
        segment[3] = (segLen and 0xFF).toByte()
        exifHeader.copyInto(segment, 4)
        tiffBytes.copyInto(segment, 4 + exifHeader.size)
        return segment
    }

    /**
     * Inject EXIF APP1 and XMP APP1 metadata segments into a JPEG byte array.
     * Preserves any leading JFIF APP0 segment (`0xFFE0`), merges Linkpoint XMP into any existing
     * `GContainer` / `hdrgm` XMP packet, and recalculates CIPA DC-007 `MPF` secondary-image byte
     * offsets so Ultra HDR gainmap images remain intact. Returns [jpegBytes] unchanged if it is
     * not a valid JPEG or no metadata/GPano tags are requested.
     */
    fun injectJpegMetadata(
        jpegBytes: ByteArray,
        metadata: SnapshotMetadata?,
        gpanoWidth: Int? = null,
        gpanoHeight: Int? = null,
        headingDegrees: Float = 0f,
    ): ByteArray {
        if (jpegBytes.size < 2 || jpegBytes[0] != 0xFF.toByte() || jpegBytes[1] != 0xD8.toByte()) {
            return jpegBytes
        }
        val hasGpano = gpanoWidth != null && gpanoHeight != null && gpanoWidth > 0 && gpanoHeight > 0
        val hasAttribution = metadata != null && metadata.hasAnyAttribution()
        if (!hasGpano && !hasAttribution) {
            return jpegBytes
        }

        val exifSeg = if (hasAttribution) buildExifApp1Segment(metadata) else ByteArray(0)
        val xmpXml = buildSnapshotXmp(metadata, gpanoWidth, gpanoHeight, headingDegrees)
        val xmpDescriptionBlock = buildSnapshotXmpDescriptionBlock(metadata, gpanoWidth, gpanoHeight, headingDegrees)
        return JpegMpfAndXmpMerger.inject(
            jpegBytes = jpegBytes,
            exifSegment = exifSeg,
            fullXmpXml = xmpXml,
            xmpDescriptionBlock = xmpDescriptionBlock,
        )
    }

    /**
     * Package a JPEG (standard SDR or Ultra HDR gainmap JPEG) and a trailing MP4 micro-video into
     * a Google Motion Photo 1.0 container.
     *
     * Writes `GCamera:MotionPhoto="1"`, `GCamera:MotionPhotoVersion="1"`,
     * `GCamera:MotionPhotoPresentationTimestampUs`, and a `Container:Directory` `MotionPhoto`
     * item (`Item:Mime="video/mp4"`, `Item:Length="${mp4Bytes.size}"`, `Item:Padding="0"`),
     * coexisting cleanly with any existing Ultra HDR `GainMap` `Container:Directory` and CIPA
     * DC-007 MPF offsets, then appends [mp4Bytes] immediately after the JPEG EOI (`0xFF 0xD9`)
     * marker. Respects [SnapshotMetadata.includeLocation] and [SnapshotMetadata.includePhotographer].
     */
    fun packageMotionPhotoJpeg(
        jpegBytes: ByteArray,
        mp4Bytes: ByteArray,
        presentationTimestampUs: Long = -1L,
        metadata: SnapshotMetadata? = null,
    ): ByteArray {
        if (mp4Bytes.isEmpty()) return jpegBytes
        if (jpegBytes.size < 4 ||
            jpegBytes[0] != 0xFF.toByte() ||
            jpegBytes[1] != 0xD8.toByte() ||
            jpegBytes[jpegBytes.size - 2] != 0xFF.toByte() ||
            jpegBytes[jpegBytes.size - 1] != 0xD9.toByte()
        ) {
            return jpegBytes
        }

        val hasAttribution = metadata != null && metadata.hasAnyAttribution()
        val exifSeg = if (hasAttribution) buildExifApp1Segment(metadata) else ByteArray(0)
        val safePtsUs = if (presentationTimestampUs >= 0L) presentationTimestampUs else -1L
        val fullDescriptionBlock = buildSnapshotXmpDescriptionBlock(
            metadata = metadata,
            motionPhotoVideoLength = mp4Bytes.size,
            motionPhotoPresentationTimestampUs = safePtsUs,
            includeContainerDirectory = true,
        )
        val descriptionBlockWithoutDirectory = buildSnapshotXmpDescriptionBlock(
            metadata = metadata,
            motionPhotoVideoLength = mp4Bytes.size,
            motionPhotoPresentationTimestampUs = safePtsUs,
            includeContainerDirectory = false,
        )
        val fullXmpXml = buildString {
            appendLine("""<x:xmpmeta xmlns:x="adobe:ns:meta/">""")
            appendLine("""  <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""")
            append(fullDescriptionBlock)
            appendLine("  </rdf:RDF>")
            append("</x:xmpmeta>")
        }
        val taggedJpeg = JpegMpfAndXmpMerger.inject(
            jpegBytes = jpegBytes,
            exifSegment = exifSeg,
            fullXmpXml = fullXmpXml,
            xmpDescriptionBlock = fullDescriptionBlock,
            containerDirectoryItemXml = buildMotionPhotoDirectoryItemXml(mp4Bytes.size),
            xmpDescriptionBlockWithoutDirectory = descriptionBlockWithoutDirectory,
        )
        val combined = ByteArray(taggedJpeg.size + mp4Bytes.size)
        taggedJpeg.copyInto(combined, destinationOffset = 0)
        mp4Bytes.copyInto(combined, destinationOffset = taggedJpeg.size)
        return combined
    }
}
