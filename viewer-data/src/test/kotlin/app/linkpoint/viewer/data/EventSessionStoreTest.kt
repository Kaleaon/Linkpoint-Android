package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import java.util.UUID

class EventSessionStoreTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val djId = UUID.fromString("11111111-1111-1111-1111-111111111111").toString()
    private val hostId = UUID.fromString("22222222-2222-2222-2222-222222222222").toString()
    private val venueId = UUID.fromString("33333333-3333-3333-3333-333333333333").toString()

    @Test
    fun `persists and isolates event sessions per account and grid`() {
        val rootDir = tempFolder.newFolder("event_sessions")
        val store = EventSessionStore(rootDir)
        val accountA = "secondlife_${"a".repeat(64)}"
        val accountB = "osgrid_${"b".repeat(64)}"

        val sessionA = EventSession(
            id = "session-a",
            venueKey = ParcelVenueKey(gridScope = "secondlife", regionHandle = 1000L, parcelLocalId = 7),
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            startedAtMs = 1_700_000_000_000L,
            attendees = listOf(
                EventAttendeeRecord(
                    avatarId = djId,
                    displayName = "DJ Nova",
                    firstSeenMs = 1_700_000_001_000L,
                    lastSeenMs = 1_700_000_601_000L,
                    cumulativeDwellMs = 600_000L,
                    currentlyOnParcel = true,
                    isStaff = true,
                ),
            ),
        )
        val sessionB = EventSession(
            id = "session-b",
            venueKey = ParcelVenueKey(gridScope = "osgrid", regionHandle = 2000L, parcelLocalId = 2),
            parcelName = "OpenSim Plaza",
            regionName = "Sandbox",
            startedAtMs = 1_700_001_000_000L,
        )

        val _ = store.saveSession(accountA, sessionA)
        val _ = store.saveSession(accountB, sessionB)

        val reloaded = EventSessionStore(rootDir)
        val loadedA = reloaded.loadAll(accountA)
        val loadedB = reloaded.loadAll(accountB)

        assertEquals(1, loadedA.size)
        assertEquals("session-a", loadedA.single().id)
        assertEquals("Midnight Lounge", loadedA.single().parcelName)
        assertTrue(loadedA.single().attendees.single().isStaff)

        assertEquals(1, loadedB.size)
        assertEquals("session-b", loadedB.single().id)
        assertEquals("OpenSim Plaza", loadedB.single().parcelName)

        reloaded.clear(accountA)
        assertTrue(reloaded.loadAll(accountA).isEmpty())
        assertEquals(1, reloaded.loadAll(accountB).size)

        reloaded.clearGrid("osgrid")
        assertTrue(reloaded.loadAll(accountB).isEmpty())
    }

    @Test
    fun `tip split calculator enforces deterministic integer shares and remainder policies`() {
        val recipients = listOf(
            TipSplitRecipient(name = "DJ Nova", recipientId = djId, role = "DJ", percentage = 60),
            TipSplitRecipient(name = "Maya Host", recipientId = hostId, role = "Host", percentage = 30),
            TipSplitRecipient(name = "Midnight Lounge", recipientId = venueId, role = "Venue", percentage = 10),
        )

        // 101 L$: floors are 60, 30, 10 (sum 100), remainder = 1 L$
        val primaryShares = EventTipSplitCalculator.computeShares(
            totalPotLinden = 101,
            recipients = recipients,
            remainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
        )
        assertEquals(101, primaryShares.sumOf { it.amountLinden })
        assertEquals(61, primaryShares[0].amountLinden)
        assertTrue(primaryShares[0].receivedRemainder)
        assertEquals(30, primaryShares[1].amountLinden)
        assertEquals(10, primaryShares[2].amountLinden)

        // HOST remainder policy assigns remainder to role == "Host"
        val hostShares = EventTipSplitCalculator.computeShares(
            totalPotLinden = 101,
            recipients = recipients,
            remainderPolicy = TipSplitRemainderPolicy.HOST,
        )
        assertEquals(101, hostShares.sumOf { it.amountLinden })
        assertEquals(60, hostShares[0].amountLinden)
        assertEquals(31, hostShares[1].amountLinden)
        assertTrue(hostShares[1].receivedRemainder)
        assertEquals(10, hostShares[2].amountLinden)

        // FIRST_RECIPIENT remainder policy assigns remainder to index 0 even when index 1 has larger share
        val firstRecipients = listOf(
            TipSplitRecipient(name = "Venue", recipientId = venueId, role = "Venue", percentage = 33),
            TipSplitRecipient(name = "DJ Nova", recipientId = djId, role = "DJ", percentage = 34),
            TipSplitRecipient(name = "Maya Host", recipientId = hostId, role = "Host", percentage = 33),
        )
        val firstShares = EventTipSplitCalculator.computeShares(
            totalPotLinden = 101,
            recipients = firstRecipients,
            remainderPolicy = TipSplitRemainderPolicy.FIRST_RECIPIENT,
        )
        assertEquals(101, firstShares.sumOf { it.amountLinden })
        assertEquals(34, firstShares[0].amountLinden)
        assertTrue(firstShares[0].receivedRemainder)
        assertEquals(34, firstShares[1].amountLinden)
        assertEquals(33, firstShares[2].amountLinden)

        // Zero tip pot yields 0 L$ for every recipient
        val zeroShares = EventTipSplitCalculator.computeShares(0, recipients)
        assertEquals(listOf(0, 0, 0), zeroShares.map { it.amountLinden })

        // Invalid preset (sum != 100) returns empty list
        val invalidRecipients = listOf(
            TipSplitRecipient(name = "DJ Nova", recipientId = djId, role = "DJ", percentage = 50),
            TipSplitRecipient(name = "Maya Host", recipientId = hostId, role = "Host", percentage = 40),
        )
        assertFalse(TipSplitPreset(name = "Bad", recipients = invalidRecipients).isValid)
        assertTrue(EventTipSplitCalculator.computeShares(1_000, invalidRecipients).isEmpty())
    }

    @Test
    fun `parcel venue profile codec persists and reloads tip split presets by ParcelVenueKey`() {
        val key = ParcelVenueKey(gridScope = "secondlife", regionHandle = 123456L, parcelLocalId = 12)
        val preset = TipSplitPreset(
            name = "Club Night 60/30/10",
            recipients = listOf(
                TipSplitRecipient(name = "DJ Nova", recipientId = djId, role = "DJ", percentage = 60),
                TipSplitRecipient(name = "Maya Host", recipientId = hostId, role = "Host", percentage = 30),
                TipSplitRecipient(name = "Midnight Lounge", recipientId = venueId, role = "Venue", percentage = 10),
            ),
            remainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
        )
        val profile = ParcelVenueProfile(
            key = key,
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            snapshot = ParcelVenueSnapshot(),
            tipSplitPreset = preset,
            updatedAtEpochMs = 1_700_000_000_000L,
        )

        val encoded = ParcelVenueProfileCodec.encode(listOf(profile), gridScope = "secondlife")
        val decoded = ParcelVenueProfileCodec.decode(encoded, gridScope = "secondlife")
        assertEquals(1, decoded.size)
        assertNotNull(decoded.single().tipSplitPreset)
        assertEquals(preset, decoded.single().tipSplitPreset)
    }

    @Test
    fun `recap exporter formats plain text and RFC-4180 CSV with formula neutralization`() {
        val session = EventSession(
            id = "recap-1",
            venueKey = ParcelVenueKey(gridScope = "secondlife", regionHandle = 1000L, parcelLocalId = 5),
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            startedAtMs = 1_700_000_000_000L,
            endedAtMs = 1_700_003_600_000L,
            isActive = false,
            attendees = listOf(
                EventAttendeeRecord(
                    avatarId = djId,
                    displayName = "=CMD(\"calc\")",
                    firstSeenMs = 1_700_000_000_000L,
                    lastSeenMs = 1_700_001_200_000L,
                    cumulativeDwellMs = 1_200_000L,
                    currentlyOnParcel = false,
                ),
            ),
            winners = listOf(
                EventWinnerRecord(
                    id = "win-1",
                    avatarId = hostId,
                    displayName = "Lucky \"Guest\", Jr.",
                    drawnAtMs = 1_700_002_000_000L,
                    dwellMsAtDraw = 900_000L,
                ),
            ),
            detectedTipPotLinden = 4_000,
            detectedTipCount = 18,
            manualTipAdjustmentLinden = 250,
            payouts = listOf(
                EventPayoutItem(
                    id = "pay-1",
                    recipientName = "DJ Nova",
                    recipientId = djId,
                    role = "DJ",
                    percentage = 60,
                    amountLinden = 2_550,
                    status = EventPayoutStatus.CONFIRMED,
                    ledgerRecordKey = "ledger-tx-1",
                    confirmedAtMs = 1_700_003_000_000L,
                ),
            ),
        )

        val plain = EventRecapExporter.formatPlainText(session, zoneId = ZoneOffset.UTC)
        assertTrue(plain.contains("Event Recap — Midnight Lounge"))
        assertTrue(plain.contains("Tips Collected: L$ 4250"))
        assertTrue(plain.contains("DJ Nova"))
        assertTrue(plain.contains("2550"))

        val csv = EventRecapExporter.formatCsv(session, zoneId = ZoneOffset.UTC)
        assertTrue(csv.startsWith(EventRecapExporter.CSV_HEADER))
        // Leading '=' formula injection must be neutralized with leading single quote
        assertTrue(csv.contains("'=CMD(\"\"calc\"\")"))
        // Embedded quotes and comma must be RFC-4180 escaped
        assertTrue(csv.contains("\"Lucky \"\"Guest\"\", Jr.\""))
        assertTrue(csv.contains("PAYOUT,"))
        assertTrue(csv.contains("DJ Nova,DJ,60,2550,CONFIRMED,ledger-tx-1"))
    }
}
