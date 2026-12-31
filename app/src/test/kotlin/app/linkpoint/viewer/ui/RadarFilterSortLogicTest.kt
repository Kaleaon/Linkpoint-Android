package app.linkpoint.viewer.ui

import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RadarFilterSortLogicTest {

    private val idA = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val idB = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val idC = UUID.fromString("00000000-0000-0000-0000-000000000003")
    private val idD = UUID.fromString("00000000-0000-0000-0000-000000000004")

    private val sampleAvatars = listOf(
        NearbyAvatar(idA, "Zara Voss", x = 135, y = 128, z = 25, distance = 7.0),
        NearbyAvatar(idB, "Alex Mercer", x = 155, y = 128, z = 29, distance = 27.0),
        NearbyAvatar(idC, "maya vance", x = 148, y = 128, z = 45, distance = 20.0),
        NearbyAvatar(idD, null, x = 128, y = 140, z = 21, distance = 12.0),
    )

    @Test
    fun avatarSearchFiltersCaseInsensitivelyAndTrimsQuery() {
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "  MAYA ",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.DISTANCE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        assertEquals(listOf(idC), result.map { it.id })
    }

    @Test
    fun avatarFilterChatRangeUsesSayRangeMetersAndDistanceFallback() {
        val fallbackAvatar = NearbyAvatar(idD, "NoDist", x = 148, y = 128, z = 25, distance = null)
        val outOfRangeFallback = NearbyAvatar(idB, "FarNoDist", x = 149, y = 128, z = 25, distance = null)
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = listOf(sampleAvatars[0], sampleAvatars[2], fallbackAvatar, outOfRangeFallback),
            query = "",
            filter = RadarAvatarFilter.CHAT_RANGE,
            sort = RadarAvatarSort.DISTANCE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        assertEquals(listOf(idA, idC, idD), result.map { it.id })
    }

    @Test
    fun avatarFilterFriendsMatchesFriendIdSetOnly() {
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.FRIENDS,
            sort = RadarAvatarSort.DISTANCE,
            friendIds = setOf(idB, idC),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        assertEquals(listOf(idC, idB), result.map { it.id })
    }

    @Test
    fun avatarFilterSameAltitudeIncludesWithin4MetersInclusive() {
        val justOutside = NearbyAvatar(
            UUID.fromString("00000000-0000-0000-0000-000000000005"),
            "High Skybox",
            x = 129,
            y = 128,
            z = 30,
            distance = 5.0,
        )
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars + justOutside,
            query = "",
            filter = RadarAvatarFilter.SAME_ALTITUDE,
            sort = RadarAvatarSort.DISTANCE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        // z=25 (0m), z=21 (-4m), z=29 (+4m) pass; z=45 (+20m) and z=30 (+5m) excluded.
        assertEquals(listOf(idA, idD, idB), result.map { it.id })
    }

    @Test
    fun avatarSortByNameOrdersCaseInsensitivelyWithBlankNamesLast() {
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.NAME,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        assertEquals(listOf(idB, idC, idA, idD), result.map { it.id })
    }

    @Test
    fun avatarSortByAltitudeOrdersByAbsoluteDeltaThenSignedDeltaThenDistance() {
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.ALTITUDE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        // Deltas: idA = 0m, idD = -4m, idB = +4m, idC = +20m
        assertEquals(listOf(idA, idD, idB, idC), result.map { it.id })
    }

    @Test
    fun avatarSortFriendsFirstGroupsFriendsThenSortsByDistance() {
        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.FRIENDS_FIRST,
            friendIds = setOf(idB, idC),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        // Friends: idC (20m), idB (27m); Non-friends: idA (7m), idD (12m)
        assertEquals(listOf(idC, idB, idA, idD), result.map { it.id })
    }

    @Test
    fun hideNamesIgnoresSearchQueryFallsBackFromNameSortAndAvoidsNameTieBreaker() {
        val tiedA = NearbyAvatar(idA, "Zed", x = 138, y = 128, z = 25, distance = 10.0)
        val tiedB = NearbyAvatar(idB, "Alpha", x = 138, y = 128, z = 25, distance = 10.0)

        assertEquals("", RadarFilterSortLogic.effectiveAvatarSearchQuery("Alpha", hideNames = true))
        assertEquals(
            RadarAvatarSort.DISTANCE,
            RadarFilterSortLogic.effectiveAvatarSort(RadarAvatarSort.NAME, hideNames = true, hideLocation = false),
        )

        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = listOf(tiedB, tiedA),
            query = "Alpha",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.NAME,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = true,
            hideLocation = false,
        )
        // Both avatars remain (query ignored) and tie-break uses UUID (idA < idB), not hidden name.
        assertEquals(listOf(idA, idB), result.map { it.id })
    }

    @Test
    fun hideLocationFallsBackFromSameAltitudeAndAltitudeSortForAvatarsAndObjects() {
        assertEquals(
            RadarAvatarFilter.ALL,
            RadarFilterSortLogic.effectiveAvatarFilter(RadarAvatarFilter.SAME_ALTITUDE, hideLocation = true),
        )
        assertEquals(
            RadarAvatarSort.DISTANCE,
            RadarFilterSortLogic.effectiveAvatarSort(RadarAvatarSort.ALTITUDE, hideNames = false, hideLocation = true),
        )
        assertEquals(
            RadarObjectSort.DISTANCE,
            RadarFilterSortLogic.effectiveObjectSort(RadarObjectSort.ALTITUDE, hideLocation = true),
        )

        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.SAME_ALTITUDE,
            sort = RadarAvatarSort.ALTITUDE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = true,
        )
        // Falls back to ALL + DISTANCE sort: idA (7m), idD (12m), idC (20m), idB (27m)
        assertEquals(listOf(idA, idD, idC, idB), result.map { it.id })
    }

    @Test
    fun buildObjectAreaSearchQueryMapsFiltersAndSortCorrectly() {
        val chatQuery = RadarFilterSortLogic.buildObjectAreaSearchQuery(
            query = "  lamp ",
            filter = RadarObjectFilter.CHAT_RANGE,
            sort = RadarObjectSort.DISTANCE,
            hideLocation = false,
        )
        assertEquals("lamp", chatQuery.text)
        assertTrue(chatQuery.includeObjects)
        assertFalse(chatQuery.includeAvatars)
        assertEquals(RadarAccessibility.SAY_RANGE_METERS, chatQuery.maxDistanceMeters, 0.001f)
        assertTrue(chatQuery.sortByDistance)

        val scriptedQuery = RadarFilterSortLogic.buildObjectAreaSearchQuery(
            query = "",
            filter = RadarObjectFilter.SCRIPTED,
            sort = RadarObjectSort.NAME,
            hideLocation = false,
        )
        assertTrue(scriptedQuery.onlyScripted)
        assertFalse(scriptedQuery.onlyLights)
        assertFalse(scriptedQuery.onlyAttachments)
        assertFalse(scriptedQuery.sortByDistance)

        val lightsQuery = RadarFilterSortLogic.buildObjectAreaSearchQuery(
            query = "",
            filter = RadarObjectFilter.LIGHTS,
            sort = RadarObjectSort.ALTITUDE,
            hideLocation = false,
        )
        assertTrue(lightsQuery.onlyLights)
        assertTrue(lightsQuery.sortByDistance)

        val attachmentsQuery = RadarFilterSortLogic.buildObjectAreaSearchQuery(
            query = "",
            filter = RadarObjectFilter.ATTACHMENTS,
            sort = RadarObjectSort.DISTANCE,
            hideLocation = false,
        )
        assertTrue(attachmentsQuery.onlyAttachments)
    }

    @Test
    fun sortObjectsForRadarHandlesDistanceNameAltitudeAndHideLocationFallback() {
        val objA = AreaSearchItem(
            localId = 1L,
            fullId = UUID(0L, 1L),
            name = "Zebra Lamp",
            hoverText = null,
            ownerName = null,
            isAvatar = false,
            isAttachment = false,
            isScripted = false,
            isLight = true,
            worldPos = Vec3(130f, 128f, 40f),
            distanceMeters = 15f,
        )
        val objB = objA.copy(
            localId = 2L,
            fullId = UUID(0L, 2L),
            name = "Alpha Chair",
            worldPos = Vec3(145f, 128f, 25f),
            distanceMeters = 30f,
        )
        val objC = objA.copy(
            localId = 3L,
            fullId = UUID(0L, 3L),
            name = "Middle Crate",
            worldPos = Vec3(132f, 128f, 22f),
            distanceMeters = 8f,
        )

        val byDist = RadarFilterSortLogic.sortObjectsForRadar(listOf(objA, objB, objC), RadarObjectSort.DISTANCE, 25f, false)
        assertEquals(listOf(3L, 1L, 2L), byDist.map { it.localId })

        val byName = RadarFilterSortLogic.sortObjectsForRadar(listOf(objA, objB, objC), RadarObjectSort.NAME, 25f, false)
        assertEquals(listOf(2L, 3L, 1L), byName.map { it.localId })

        val byAlt = RadarFilterSortLogic.sortObjectsForRadar(listOf(objA, objB, objC), RadarObjectSort.ALTITUDE, 25f, false)
        // Deltas: objB = 0m, objC = -3m, objA = +15m
        assertEquals(listOf(2L, 3L, 1L), byAlt.map { it.localId })

        val byAltHidden = RadarFilterSortLogic.sortObjectsForRadar(listOf(objA, objB, objC), RadarObjectSort.ALTITUDE, 25f, true)
        assertEquals(listOf(3L, 1L, 2L), byAltHidden.map { it.localId })
    }

    @Test
    fun avatarFilterHeavyMatchesAboveCeilingOrCrasherSpikeAndSortComplexityOrdersDescendingWithUnknownLast() {
        val reports = mapOf(
            idA to AvatarComplexityReport(idA, 1L, score = 35_000, attachmentCount = 2, triangleEstimate = 10_000, isJellyDoll = false),
            idB to AvatarComplexityReport(idB, 2L, score = 140_000, attachmentCount = 8, triangleEstimate = 50_000, isJellyDoll = true),
            idC to AvatarComplexityReport(
                idC,
                3L,
                score = 60_000,
                attachmentCount = 4,
                triangleEstimate = 20_000,
                isJellyDoll = false,
                isCrasherSpike = true,
            ),
            // idD intentionally has no complexity report (unknown).
        )

        val heavyOnly = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.HEAVY,
            sort = RadarAvatarSort.COMPLEXITY,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
            complexityReports = reports,
            maxAvatarComplexity = 100_000,
        )
        assertEquals("HEAVY should include idB (>100k) and idC (crasherSpike) sorted descending", listOf(idB, idC), heavyOnly.map { it.id })

        val sortedAll = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = sampleAvatars,
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.COMPLEXITY,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = true,
            hideLocation = false,
            complexityReports = reports,
            maxAvatarComplexity = 100_000,
        )
        // Descending score: idB (140k), idC (60k), idA (35k), idD (unknown last).
        assertEquals(listOf(idB, idC, idA, idD), sortedAll.map { it.id })

        // Tie-break when scores match: closer avatar first, then UUID.
        val tiedReports = mapOf(
            idA to AvatarComplexityReport(idA, 1L, score = 90_000, attachmentCount = 3, triangleEstimate = 30_000, isJellyDoll = false),
            idB to AvatarComplexityReport(idB, 2L, score = 90_000, attachmentCount = 3, triangleEstimate = 30_000, isJellyDoll = false),
        )
        val tied = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = listOf(sampleAvatars[1], sampleAvatars[0]),
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.COMPLEXITY,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = true,
            hideLocation = false,
            complexityReports = tiedReports,
            maxAvatarComplexity = 100_000,
        )
        // idA is 7m away, idB is 27m away -> idA first.
        assertEquals(listOf(idA, idB), tied.map { it.id })
    }

    @Test
    fun avatarSortByAgeOrdersYoungestFirstWithUnknownLastAndRespectsHideNames() {
        val avatars = listOf(
            NearbyAvatar(idA, "Veteran", x = 135, y = 128, z = 25, distance = 7.0, accountAgeDays = 800),
            NearbyAvatar(idB, "UnknownAge", x = 130, y = 128, z = 25, distance = 2.0, accountAgeDays = null),
            NearbyAvatar(idC, "Rookie", x = 148, y = 128, z = 25, distance = 20.0, accountAgeDays = 3),
            NearbyAvatar(idD, "MonthOld", x = 140, y = 128, z = 25, distance = 12.0, accountAgeDays = 45),
        )

        val sorted = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = avatars,
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.AGE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        assertEquals(listOf(idC, idD, idA, idB), sorted.map { it.id })

        // Under RLVa hideNames, AGE falls back to DISTANCE
        assertEquals(
            RadarAvatarSort.DISTANCE,
            RadarFilterSortLogic.effectiveAvatarSort(RadarAvatarSort.AGE, hideNames = true, hideLocation = false),
        )
    }

    @Test
    fun avatarSortByTimeInRegionOrdersMostRecentArrivalFirstWithUnknownLast() {
        val avatars = listOf(
            NearbyAvatar(idA, "Early", x = 135, y = 128, z = 25, distance = 7.0, firstSeenMs = 10_000L),
            NearbyAvatar(idB, "UnknownSeen", x = 130, y = 128, z = 25, distance = 2.0, firstSeenMs = null),
            NearbyAvatar(idC, "Newest", x = 148, y = 128, z = 25, distance = 20.0, firstSeenMs = 90_000L),
            NearbyAvatar(idD, "Mid", x = 140, y = 128, z = 25, distance = 12.0, firstSeenMs = 50_000L),
        )

        val sorted = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = avatars,
            query = "",
            filter = RadarAvatarFilter.ALL,
            sort = RadarAvatarSort.TIME_IN_REGION,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
        )
        assertEquals(listOf(idC, idD, idA, idB), sorted.map { it.id })
    }

    @Test
    fun formatAccountAgeShortYoungBadgeAndTimeInRegionShortCoverRangesAndUnknowns() {
        assertEquals("—", RadarFilterSortLogic.formatAccountAgeShort(null))
        assertEquals("—", RadarFilterSortLogic.formatAccountAgeShort(-1))
        assertEquals("0d", RadarFilterSortLogic.formatAccountAgeShort(0))
        assertEquals("3d", RadarFilterSortLogic.formatAccountAgeShort(3))
        assertEquals("45d", RadarFilterSortLogic.formatAccountAgeShort(45))
        assertEquals("1.0y", RadarFilterSortLogic.formatAccountAgeShort(365))
        assertEquals("4.2y", RadarFilterSortLogic.formatAccountAgeShort(1533))

        assertEquals("3d old", RadarFilterSortLogic.formatYoungAvatarBadge(3))
        assertTrue(RadarFilterSortLogic.isYoungAvatar(ageDays = 3, ageAlertEnabled = true, thresholdDays = 7))
        assertFalse(RadarFilterSortLogic.isYoungAvatar(ageDays = 8, ageAlertEnabled = true, thresholdDays = 7))
        assertFalse(RadarFilterSortLogic.isYoungAvatar(ageDays = 3, ageAlertEnabled = false, thresholdDays = 7))
        assertFalse(RadarFilterSortLogic.isYoungAvatar(ageDays = null, ageAlertEnabled = true, thresholdDays = 7))

        val nowMs = 10_000_000L
        assertEquals("—", RadarFilterSortLogic.formatTimeInRegionShort(null, nowMs))
        assertEquals("<1m", RadarFilterSortLogic.formatTimeInRegionShort(nowMs - 30_000L, nowMs))
        assertEquals("12m", RadarFilterSortLogic.formatTimeInRegionShort(nowMs - 12 * 60_000L, nowMs))
        assertEquals("2h 5m", RadarFilterSortLogic.formatTimeInRegionShort(nowMs - (2 * 60 + 5) * 60_000L, nowMs))
        assertEquals("1h", RadarFilterSortLogic.formatTimeInRegionShort(nowMs - 60 * 60_000L, nowMs))
    }
}
