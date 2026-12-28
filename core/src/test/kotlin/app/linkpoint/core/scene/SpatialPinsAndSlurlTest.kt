package app.linkpoint.core.scene

import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerUriAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SpatialPinsAndSlurlTest {
    @Test
    fun spatialPinSanitizedClampsCoordsAndBoundsText() {
        val raw = SpatialPin(
            id = UUID.fromString("11111111-1111-1111-1111-111111111111"),
            gridScope = "  agni\nnewline  ",
            regionName = "  Sand\tBox\nRegion  ",
            x = -50f,
            y = 512f,
            z = 9999f,
            title = "   ",
            note = "Line 1\r\nLine 2\n" + "x".repeat(600),
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
        ).sanitized()

        assertEquals(SpatialPinLimits.MIN_XY, raw.x, 0.001f)
        assertEquals(SpatialPinLimits.MAX_XY, raw.y, 0.001f)
        assertEquals(SpatialPinLimits.MAX_Z, raw.z, 0.001f)
        assertEquals(SpatialPinCategory.PHOTO_SPOT.defaultLabel, raw.title)
        assertTrue(raw.note.length <= SpatialPinLimits.MAX_NOTE_LENGTH)
        assertTrue(raw.note.contains("Line 1\nLine 2"))
        assertTrue(!raw.regionName.contains('\n'))
        assertTrue(!raw.gridScope.contains('\n'))
    }

    @Test
    fun spatialPinSanitizedReplacesNonFiniteCoordsWithDefaults() {
        val raw = SpatialPin(
            gridScope = "agni",
            regionName = "Ahern",
            x = Float.NaN,
            y = Float.POSITIVE_INFINITY,
            z = Float.NEGATIVE_INFINITY,
            title = "Pier",
        ).sanitized()

        assertEquals(128f, raw.x, 0.001f)
        assertEquals(128f, raw.y, 0.001f)
        assertEquals(25f, raw.z, 0.001f)
    }

    @Test
    fun miniMapHitTestPinFindsNearestPinWithinRadius() {
        val pinA = MiniMapSpatialPin(
            id = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            title = "Sunset Arch",
            x = 100f,
            y = 120f,
            z = 25f,
            category = SpatialPinCategory.PHOTO_SPOT,
            colorArgb = SpatialPinColor.CYAN.argb,
        )
        val pinB = MiniMapSpatialPin(
            id = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
            title = "Dock",
            x = 200f,
            y = 200f,
            z = 22f,
            category = SpatialPinCategory.LANDMARK,
            colorArgb = SpatialPinColor.VIOLET.argb,
        )

        val zoom = MiniMapZoom.entries.last()
        val (pinAU, pinAV) = MiniMapNavigation.projectToNormalized(
            worldX = pinA.x,
            worldY = pinA.y,
            centerX = 128f,
            centerY = 128f,
            zoom = zoom,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        val hit = MiniMapNavigation.hitTestPin(
            pins = listOf(pinA, pinB),
            tapX = pinAU * 256f + 2f,
            tapY = pinAV * 256f + 2f,
            canvasWidth = 256f,
            canvasHeight = 256f,
            centerX = 128f,
            centerY = 128f,
            zoom = zoom,
            rotateWithCamera = false,
            cameraYawRad = 0f,
            hitRadiusPx = 16f,
        )
        assertEquals(pinA.id, hit?.id)

        val miss = MiniMapNavigation.hitTestPin(
            pins = listOf(pinA, pinB),
            tapX = 128f,
            tapY = 128f,
            canvasWidth = 256f,
            canvasHeight = 256f,
            centerX = 128f,
            centerY = 128f,
            zoom = zoom,
            rotateWithCamera = false,
            cameraYawRad = 0f,
            hitRadiusPx = 12f,
        )
        assertNull(miss)
    }

    @Test
    fun singlePinSlurlRoundTripsWithNoteCategoryAndColor() {
        val pin = SpatialPin(
            gridScope = "agni",
            regionName = "Nautilus City",
            x = 142f,
            y = 112f,
            z = 26f,
            title = "Sunset Photo Spot",
            note = "Golden hour lens at 35mm\nFace west",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.AMBER,
        )

        val slurl = SlurlParser.buildSpatialPinSlurl(pin)
        assertTrue(slurl.startsWith("secondlife:///app/pin/"))

        val parsed = SlurlParser.parseAction(slurl)
        assertTrue(parsed is ViewerUriAction.SpatialPinPack)
        val pack = parsed as ViewerUriAction.SpatialPinPack
        assertEquals(1, pack.pins.size)
        val entry = pack.pins.single()
        assertEquals("Nautilus City", entry.regionName)
        assertEquals(142f, entry.x, 0.01f)
        assertEquals(112f, entry.y, 0.01f)
        assertEquals(26f, entry.z, 0.01f)
        assertEquals("Sunset Photo Spot", entry.title)
        assertEquals("Golden hour lens at 35mm\nFace west", entry.note)
        assertEquals(SpatialPinCategory.PHOTO_SPOT, entry.category)
        assertEquals(SpatialPinColor.AMBER, entry.color)
    }

    @Test
    fun pinPackSlurlRoundTripsMultiplePins() {
        val pins = listOf(
            SpatialPin(
                gridScope = "agni",
                regionName = "Nautilus City",
                x = 142f,
                y = 112f,
                z = 26f,
                title = "Sunset Spot",
                note = "Warm sky",
                category = SpatialPinCategory.PHOTO_SPOT,
                color = SpatialPinColor.CYAN,
            ),
            SpatialPin(
                gridScope = "agni",
                regionName = "Nautilus City",
                x = 95f,
                y = 210f,
                z = 48f,
                title = "Roof Anchor",
                note = "Align prim to 90deg",
                category = SpatialPinCategory.BUILD_NOTE,
                color = SpatialPinColor.VIOLET,
            ),
        )

        val slurl = SlurlParser.buildSpatialPinPackSlurl(
            regionName = "Nautilus City",
            pins = pins,
            packTitle = "Nautilus Tour",
        )
        assertNotNull(slurl)
        assertTrue(slurl!!.startsWith("secondlife:///app/pinpack/"))

        val parsed = SlurlParser.parseAction(slurl)
        assertTrue(parsed is ViewerUriAction.SpatialPinPack)
        val pack = parsed as ViewerUriAction.SpatialPinPack
        assertEquals("Nautilus Tour", pack.packTitle)
        assertEquals(2, pack.pins.size)
        assertEquals("Sunset Spot", pack.pins[0].title)
        assertEquals("Roof Anchor", pack.pins[1].title)
        assertEquals(SpatialPinCategory.BUILD_NOTE, pack.pins[1].category)
        assertEquals(SpatialPinColor.VIOLET, pack.pins[1].color)
    }

    @Test
    fun malformedPinSlurlAndOversizedPackAreRejected() {
        assertNull(SlurlParser.parseAction("secondlife:///app/pin/Ahern/notanumber/128/25"))
        assertNull(SlurlParser.parseAction("secondlife:///app/pin/"))
        val hugePayload = "a".repeat(9000)
        assertNull(SlurlParser.parseAction("secondlife:///app/pinpack/Ahern?data=$hugePayload"))
    }

    @Test
    fun standardTeleportSlurlRemainsUnaffected() {
        val parsed = SlurlParser.parseAction("secondlife://Ahern/128/128/25")
        assertTrue(parsed is ViewerUriAction.Teleport)
        val tp = parsed as ViewerUriAction.Teleport
        assertEquals("Ahern", tp.destination.region)
        assertEquals(128, tp.destination.x)
        assertEquals(128, tp.destination.y)
        assertEquals(25, tp.destination.z)
    }

    @Test
    fun pinTextSanitizersNeverSplitSurrogatePairs() {
        // Emoji (surrogate pair) straddling the truncation boundary must be
        // dropped whole, never left as a lone high surrogate.
        val title = "a".repeat(SpatialPinLimits.MAX_TITLE_LENGTH - 1) + "\uD83D\uDE00tail"
        val cleanTitle = SpatialPinLimits.sanitizeSingleLine(title, SpatialPinLimits.MAX_TITLE_LENGTH)
        assertEquals(SpatialPinLimits.MAX_TITLE_LENGTH - 1, cleanTitle.length)
        assertTrue(cleanTitle.none { it.isHighSurrogate() || it.isLowSurrogate() })

        val note = "b".repeat(SpatialPinLimits.MAX_NOTE_LENGTH - 1) + "\uD83D\uDE00tail"
        val cleanNote = SpatialPinLimits.sanitizeMultiline(note, SpatialPinLimits.MAX_NOTE_LENGTH)
        assertEquals(SpatialPinLimits.MAX_NOTE_LENGTH - 1, cleanNote.length)
        assertTrue(cleanNote.none { it.isHighSurrogate() || it.isLowSurrogate() })

        // A pair that fits exactly is preserved, and unpaired surrogates are dropped.
        val exact = "c".repeat(SpatialPinLimits.MAX_TITLE_LENGTH - 2) + "\uD83D\uDE00"
        assertEquals(exact, SpatialPinLimits.sanitizeSingleLine(exact, SpatialPinLimits.MAX_TITLE_LENGTH))
        assertEquals("ab", SpatialPinLimits.sanitizeSingleLine("a\uD83Db", SpatialPinLimits.MAX_TITLE_LENGTH))
        assertEquals("ab", SpatialPinLimits.sanitizeMultiline("a\uDE00b", SpatialPinLimits.MAX_NOTE_LENGTH))
    }

    @Test
    fun pinCoordinateLabelsAndDestinationTolerateNonFiniteCoords() {
        val pin = SpatialPin(
            gridScope = "agni",
            regionName = "Ahern",
            x = Float.NaN,
            y = Float.POSITIVE_INFINITY,
            z = Float.NEGATIVE_INFINITY,
            title = "Pier",
        )
        assertEquals("Ahern \u00B7 128, 128, 25", pin.coordinatesLabel())
        val destination = pin.toSlurlDestination()
        assertEquals(128, destination.x)
        assertEquals(128, destination.y)
        assertEquals(25, destination.z)

        val shared = SharedSpatialPinEntry(
            regionName = "Ahern",
            x = Float.NaN,
            y = 300f,
            z = 9999f,
            title = "Pier",
        )
        assertEquals("Ahern \u00B7 128, 255, 4096", shared.coordinatesLabel())
    }
}
