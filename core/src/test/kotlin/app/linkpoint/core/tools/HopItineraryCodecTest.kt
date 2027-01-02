package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HopItineraryCodecTest {

    @Test
    fun qrEncodeDecodeRoundTripsOrderedStopsWithTitlesAndGridScope() {
        val itinerary = HopItinerary(
            id = "tour-1",
            name = "Weekend Music Crawl",
            stops = listOf(
                HopItineraryStop(
                    id = "s1",
                    title = "Main Stage",
                    regionName = "Ahern",
                    x = 128,
                    y = 64,
                    z = 25,
                    slurl = "secondlife://Ahern/128/64/25",
                ),
                HopItineraryStop(
                    id = "s2",
                    title = "Jazz Lounge & Cafe",
                    regionName = "Blue Moon",
                    x = 200,
                    y = 150,
                    z = 40,
                    slurl = "hop://grid.osgrid.org:8002/Blue%20Moon/200/150/40",
                    gridScope = "grid.osgrid.org:8002",
                ),
            ),
        )

        val qrPayload = HopTourShareCodec.encodeQrPayload(itinerary)
        assertNotNull(qrPayload)
        assertTrue(qrPayload!!.startsWith("linkpoint://tour?"))

        val decoded = HopTourShareCodec.decode(qrPayload)
        assertNotNull(decoded)
        assertEquals("Weekend Music Crawl", decoded!!.name)
        assertEquals(2, decoded.stops.size)

        assertEquals("Main Stage", decoded.stops[0].title)
        assertEquals("Ahern", decoded.stops[0].regionName)
        assertEquals(128, decoded.stops[0].x)
        assertEquals(64, decoded.stops[0].y)
        assertEquals(25, decoded.stops[0].z)
        assertEquals("secondlife://Ahern/128/64/25", decoded.stops[0].slurl)
        assertEquals("", decoded.stops[0].gridScope)

        assertEquals("Jazz Lounge & Cafe", decoded.stops[1].title)
        assertEquals("Blue Moon", decoded.stops[1].regionName)
        assertEquals(200, decoded.stops[1].x)
        assertEquals(150, decoded.stops[1].y)
        assertEquals(40, decoded.stops[1].z)
        assertEquals("grid.osgrid.org:8002", decoded.stops[1].gridScope)
        assertEquals("hop://grid.osgrid.org:8002/Blue%20Moon/200/150/40", decoded.stops[1].slurl)

        val pairing = PairingPayloadCodec.parse(qrPayload)
        assertTrue(pairing is PairingPayload.HopTour)
        assertEquals("Weekend Music Crawl", (pairing as PairingPayload.HopTour).tour.name)
    }

    @Test
    fun plainTextEncodeDecodeRoundTripsOrderedStops() {
        val itinerary = HopItinerary(
            id = "tour-2",
            name = "Hunt Checklist",
            stops = listOf(
                HopItineraryStop(
                    title = "Booth Alpha",
                    regionName = "Sandia",
                    x = 10,
                    y = 20,
                    z = 30,
                    slurl = "secondlife://Sandia/10/20/30",
                ),
                HopItineraryStop(
                    title = "Booth Beta",
                    regionName = "Morris",
                    x = 128,
                    y = 128,
                    z = 22,
                    slurl = "secondlife://Morris/128/128/22",
                ),
            ),
        )

        val text = HopTourShareCodec.encodePlainText(itinerary)
        val decoded = HopTourShareCodec.decode(text)
        assertNotNull(decoded)
        assertEquals("Hunt Checklist", decoded!!.name)
        assertEquals(2, decoded.stops.size)
        assertEquals("Booth Alpha", decoded.stops[0].title)
        assertEquals("Sandia", decoded.stops[0].regionName)
        assertEquals("secondlife://Sandia/10/20/30", decoded.stops[0].slurl)
        assertEquals("Booth Beta", decoded.stops[1].title)
        assertEquals("Morris", decoded.stops[1].regionName)
        assertEquals("secondlife://Morris/128/128/22", decoded.stops[1].slurl)
    }

    @Test
    fun decodeRejectsBlankAndGarbageInput() {
        assertNull(HopTourShareCodec.decode(""))
        assertNull(HopTourShareCodec.decode("hello world without any slurls"))
        assertNull(HopTourShareCodec.decodeQrUri("linkpoint://tour?name=Empty"))
    }

    @Test
    fun nextActionableStopPrefersPendingThenDeferred() {
        val s1 = HopItineraryStop(id = "1", title = "Stop 1", regionName = "R1", status = HopStopStatus.VISITED)
        val s2 = HopItineraryStop(id = "2", title = "Stop 2", regionName = "R2", status = HopStopStatus.DEFERRED)
        val s3 = HopItineraryStop(id = "3", title = "Stop 3", regionName = "R3", status = HopStopStatus.PENDING)

        val withPending = HopItinerary(name = "Crawl", stops = listOf(s1, s2, s3))
        assertEquals("3", withPending.nextActionableStop()?.id)

        val onlyDeferred = HopItinerary(name = "Crawl", stops = listOf(s1, s2))
        assertEquals("2", onlyDeferred.nextActionableStop()?.id)

        val allVisited = HopItinerary(name = "Crawl", stops = listOf(s1))
        assertNull(allVisited.nextActionableStop())
    }

    @Test
    fun qrAndPlainTextRoundTripHuntFieldsAndEventDeadline() {
        val eventDeadline = 1_790_000_000_000L
        val stopDeadline = 1_789_950_000_000L
        val itinerary = HopItinerary(
            id = "hunt-1",
            name = "Midnight Pumpkin Hunt",
            eventEndsAtMs = eventDeadline,
            stops = listOf(
                HopItineraryStop(
                    id = "h1",
                    title = "Booth #12 — Velvet Fox",
                    regionName = "Moonlit Market",
                    x = 128,
                    y = 90,
                    z = 26,
                    slurl = "secondlife://Moonlit%20Market/128/90/26",
                    clueText = "Hidden behind the lantern near the stairs",
                    primSearchKeyword = "Pumpkin #12",
                    maxPriceLinden = 1,
                    prizeClaimed = false,
                    eventEndsAtMs = stopDeadline,
                ),
                HopItineraryStop(
                    id = "h2",
                    title = "Booth #13 — Plain Stop",
                    regionName = "Ahern",
                    x = 64,
                    y = 64,
                    z = 25,
                    slurl = "secondlife://Ahern/64/64/25",
                ),
            ),
        )
        assertTrue(itinerary.isHunt)
        assertEquals(0, itinerary.claimedPrizeCount)

        val qr = HopTourShareCodec.encodeQrPayload(itinerary)
        assertNotNull(qr)
        val decodedQr = HopTourShareCodec.decode(qr!!)
        assertNotNull(decodedQr)
        assertEquals("Midnight Pumpkin Hunt", decodedQr!!.name)
        assertEquals(eventDeadline, decodedQr.eventEndsAtMs)
        assertEquals(2, decodedQr.stops.size)
        assertEquals("Hidden behind the lantern near the stairs", decodedQr.stops[0].clueText)
        assertEquals("Pumpkin #12", decodedQr.stops[0].primSearchKeyword)
        assertEquals(1, decodedQr.stops[0].maxPriceLinden)
        assertEquals(stopDeadline, decodedQr.stops[0].eventEndsAtMs)
        assertNull(decodedQr.stops[1].clueText)
        assertNull(decodedQr.stops[1].primSearchKeyword)
        assertNull(decodedQr.stops[1].maxPriceLinden)

        val plain = HopTourShareCodec.encodePlainText(itinerary)
        val decodedPlain = HopTourShareCodec.decode(plain)
        assertNotNull(decodedPlain)
        assertEquals("Midnight Pumpkin Hunt", decodedPlain!!.name)
        assertEquals(eventDeadline, decodedPlain.eventEndsAtMs)
        assertEquals("Hidden behind the lantern near the stairs", decodedPlain.stops[0].clueText)
        assertEquals("Pumpkin #12", decodedPlain.stops[0].primSearchKeyword)
        assertEquals(1, decodedPlain.stops[0].maxPriceLinden)
        assertEquals(stopDeadline, decodedPlain.stops[0].eventEndsAtMs)
        assertNull(decodedPlain.stops[1].clueText)
    }

    @Test
    fun qrAndPlainTextDecodeBackwardCompatibleWhenHuntFieldsOmitted() {
        val legacyQr = "linkpoint://tour?v=1&name=Legacy+Tour&s=Ahern~128~64~25~Main+Stage~"
        val decodedQr = HopTourShareCodec.decode(legacyQr)
        assertNotNull(decodedQr)
        assertEquals("Legacy Tour", decodedQr!!.name)
        assertNull(decodedQr.eventEndsAtMs)
        assertEquals(1, decodedQr.stops.size)
        assertEquals("Main Stage", decodedQr.stops[0].title)
        assertNull(decodedQr.stops[0].clueText)
        assertNull(decodedQr.stops[0].primSearchKeyword)
        assertNull(decodedQr.stops[0].maxPriceLinden)
        assertNull(decodedQr.stops[0].eventEndsAtMs)

        val legacyPlain = """
            # Legacy Text Tour
            1. Booth Alpha | secondlife://Sandia/10/20/30
        """.trimIndent()
        val decodedPlain = HopTourShareCodec.decode(legacyPlain)
        assertNotNull(decodedPlain)
        assertEquals("Legacy Text Tour", decodedPlain!!.name)
        assertNull(decodedPlain.eventEndsAtMs)
        assertEquals("Booth Alpha", decodedPlain.stops[0].title)
        assertNull(decodedPlain.stops[0].clueText)
    }
}
