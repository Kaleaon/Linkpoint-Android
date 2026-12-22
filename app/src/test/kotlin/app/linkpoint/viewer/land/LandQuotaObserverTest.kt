package app.linkpoint.viewer.land

import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.ParcelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LandQuotaObserverTest {

    private fun testParcel(
        localId: Int,
        name: String,
        totalPrims: Int,
        maxPrims: Int,
        otherCleanTime: Int = 0,
    ): ParcelInfo = ParcelInfo(
        localId = localId,
        name = name,
        description = "",
        areaSqm = 1024,
        ownerId = UUID.randomUUID(),
        musicUrl = "",
        mediaUrl = "",
        totalPrims = totalPrims,
        maxPrims = maxPrims,
        otherCleanTime = otherCleanTime,
    )

    @Test
    fun emitsPrimAlertAtNinetyPercentAndRespectsDismissalAndHysteresis() {
        val observer = LandQuotaObserver()
        val parcel = testParcel(
            localId = 7,
            name = "Sunset Studio",
            totalPrims = 900,
            maxPrims = 1000,
            otherCleanTime = 15,
        )

        val alert = observer.evaluate(
            parcel = parcel,
            regionName = "Coral Bay",
            groups = emptyList(),
            groupParcels = emptyMap(),
            groupMembers = emptyMap(),
        )
        assertTrue(alert is LandQuotaAlert.ParcelPrimQuota)
        val primAlert = alert as LandQuotaAlert.ParcelPrimQuota
        assertEquals(90, primAlert.usagePercent)
        assertEquals(15, primAlert.otherCleanTimeMinutes)

        // Dismissing throttles repeated alerts on the same parcel while still above threshold
        observer.dismiss(primAlert)
        assertNull(
            observer.evaluate(
                parcel = parcel.copy(totalPrims = 940),
                regionName = "Coral Bay",
                groups = emptyList(),
                groupParcels = emptyMap(),
                groupMembers = emptyMap(),
            ),
        )

        // Dropping below 85% hysteresis clears the dismissal so a future spike alerts again
        assertNull(
            observer.evaluate(
                parcel = parcel.copy(totalPrims = 800),
                regionName = "Coral Bay",
                groups = emptyList(),
                groupParcels = emptyMap(),
                groupMembers = emptyMap(),
            ),
        )
        val reAlert = observer.evaluate(
            parcel = parcel.copy(totalPrims = 950),
            regionName = "Coral Bay",
            groups = emptyList(),
            groupParcels = emptyMap(),
            groupMembers = emptyMap(),
        )
        assertTrue(reAlert is LandQuotaAlert.ParcelPrimQuota)
        assertEquals(95, (reAlert as LandQuotaAlert.ParcelPrimQuota).usagePercent)
    }

    @Test
    fun emitsGroupTierDeficitWhenAvailableLandIsNegative() {
        val observer = LandQuotaObserver()
        val groupId = UUID.randomUUID()
        val group = GroupInfo(id = groupId, name = "Harbor Estates", acceptNotices = true)
        val parcels = mapOf(
            groupId to GroupParcelsState(
                groupId = groupId,
                totalLandInUse = 4096,
                hasReceivedReply = true,
            ),
        )
        val members = mapOf(groupId to GroupMembersState(groupId = groupId, totalContribution = 2048, complete = true))

        val alert = observer.evaluate(
            parcel = testParcel(localId = 1, name = "Quiet Lot", totalPrims = 100, maxPrims = 1000),
            regionName = "Harbor",
            groups = listOf(group),
            groupParcels = parcels,
            groupMembers = members,
        )
        assertTrue(alert is LandQuotaAlert.GroupTierDeficit)
        val deficit = alert as LandQuotaAlert.GroupTierDeficit
        assertEquals(groupId, deficit.groupId)
        assertEquals("Harbor Estates", deficit.groupName)
        assertEquals(-2048, deficit.availableLandSqm)

        // Dismissing suppresses until tier recovers to >= 0
        observer.dismiss(deficit)
        assertNull(
            observer.evaluate(
                parcel = null,
                regionName = "Harbor",
                groups = listOf(group),
                groupParcels = parcels,
                groupMembers = members,
            ),
        )

        // Recovery clears dismissal
        val recoveredMembers = mapOf(groupId to GroupMembersState(groupId = groupId, totalContribution = 4096, complete = true))
        assertNull(
            observer.evaluate(
                parcel = null,
                regionName = "Harbor",
                groups = listOf(group),
                groupParcels = parcels,
                groupMembers = recoveredMembers,
            ),
        )

        // New deficit triggers alert again
        val reAlert = observer.evaluate(
            parcel = null,
            regionName = "Harbor",
            groups = listOf(group),
            groupParcels = parcels,
            groupMembers = members,
        )
        assertTrue(reAlert is LandQuotaAlert.GroupTierDeficit)
    }
}
