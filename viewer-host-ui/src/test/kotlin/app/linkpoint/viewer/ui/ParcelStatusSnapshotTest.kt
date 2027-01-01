package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RegionRatingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ParcelStatusSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun sampleParcel(flags: Long, name: String = "Ahern Welcome Plaza"): ParcelInfo = ParcelInfo(
        localId = 1,
        name = name,
        description = "",
        areaSqm = 512,
        ownerId = null,
        maxPrims = 117,
        totalPrims = 10,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = flags,
    )

    @Test
    fun decodeRestrictionsCoversAllParcelFlagsBits() {
        val permissiveFlags =
            ParcelFlags.ALLOW_FLY or
                ParcelFlags.CREATE_OBJECTS or
                ParcelFlags.ALLOW_OTHER_SCRIPTS or
                ParcelFlags.ALLOW_VOICE_CHAT
        assertTrue(ParcelStatusSnapshot.decodeRestrictions(permissiveFlags).isEmpty())

        assertEquals(
            listOf(ParcelRestrictionFlag.NO_FLY),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags and ParcelFlags.ALLOW_FLY.inv()),
        )
        assertEquals(
            listOf(ParcelRestrictionFlag.NO_BUILD),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags and ParcelFlags.CREATE_OBJECTS.inv()),
        )
        assertEquals(
            listOf(ParcelRestrictionFlag.NO_SCRIPTS),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS.inv()),
        )
        assertEquals(
            listOf(ParcelRestrictionFlag.NO_VOICE),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags and ParcelFlags.ALLOW_VOICE_CHAT.inv()),
        )
        assertEquals(
            listOf(ParcelRestrictionFlag.NO_PUSH),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags or ParcelFlags.RESTRICT_PUSHOBJECT),
        )
        assertEquals(
            listOf(ParcelRestrictionFlag.DAMAGE),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags or ParcelFlags.ALLOW_DAMAGE),
        )
        assertEquals(
            listOf(ParcelRestrictionFlag.FOR_SALE),
            ParcelStatusSnapshot.decodeRestrictions(permissiveFlags or ParcelFlags.FOR_SALE),
        )

        val allRestrictedFlags =
            ParcelFlags.RESTRICT_PUSHOBJECT or ParcelFlags.ALLOW_DAMAGE or ParcelFlags.FOR_SALE
        assertEquals(
            listOf(
                ParcelRestrictionFlag.NO_FLY,
                ParcelRestrictionFlag.NO_BUILD,
                ParcelRestrictionFlag.NO_SCRIPTS,
                ParcelRestrictionFlag.NO_VOICE,
                ParcelRestrictionFlag.NO_PUSH,
                ParcelRestrictionFlag.DAMAGE,
                ParcelRestrictionFlag.FOR_SALE,
            ),
            ParcelStatusSnapshot.decodeRestrictions(allRestrictedFlags),
        )
    }

    @Test
    fun maturityMappingProducesCompactBadgeAndFullLabel() {
        val general = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Sandbox", access = 13, handle = 1L),
            parcel = null,
            agentPosition = null,
            hideLocation = false,
            isConnected = true,
        )
        assertEquals(RegionRatingKind.GENERAL, general.maturityKind)
        assertEquals("G", general.maturityBadge)
        assertEquals("General", general.maturityLabel)

        val moderate = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Ahern", access = 21, handle = 2L),
            parcel = null,
            agentPosition = null,
            hideLocation = false,
            isConnected = true,
        )
        assertEquals(RegionRatingKind.MODERATE, moderate.maturityKind)
        assertEquals("M", moderate.maturityBadge)
        assertEquals("Moderate", moderate.maturityLabel)

        val adult = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Zindra", access = 42, handle = 3L),
            parcel = null,
            agentPosition = null,
            hideLocation = false,
            isConnected = true,
        )
        assertEquals(RegionRatingKind.ADULT, adult.maturityKind)
        assertEquals("A", adult.maturityBadge)
        assertEquals("Adult", adult.maturityLabel)

        val unknown = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Water", access = 255, handle = 4L),
            parcel = null,
            agentPosition = null,
            hideLocation = false,
            isConnected = true,
        )
        assertNull(unknown.maturityBadge)
        assertNull(unknown.maturityLabel)
    }

    @Test
    fun visibleRestrictionsAndOverflowCountCapAtThreeIcons() {
        // 4 restrictions active: NO_FLY, NO_BUILD, NO_SCRIPTS, NO_VOICE (all four ALLOW/CREATE bits unset)
        val snapshot = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Ahern", access = 21, handle = 10L),
            parcel = sampleParcel(flags = 0L),
            agentPosition = Vec3(128.2f, 127.8f, 24.4f),
            hideLocation = false,
            isConnected = true,
        )

        assertEquals(
            listOf(
                ParcelRestrictionFlag.NO_FLY,
                ParcelRestrictionFlag.NO_BUILD,
                ParcelRestrictionFlag.NO_SCRIPTS,
            ),
            snapshot.visibleRestrictions(),
        )
        assertEquals(1, snapshot.overflowRestrictionCount())
        assertEquals(Triple(128, 128, 24), snapshot.coordinates)
        assertEquals("secondlife://Ahern/128/128/24", snapshot.buildSlurl())
    }

    @Test
    fun buildSlurlEncodesSpacesInRegionName() {
        val snapshot = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Welcome Island Public", access = 13, handle = 11L),
            parcel = null,
            agentPosition = Vec3(64f, 96f, 22f),
            hideLocation = false,
            isConnected = true,
        )
        assertEquals("secondlife://Welcome%20Island%20Public/64/96/22", snapshot.buildSlurl())
    }

    @Test
    fun hideLocationMasksIdentityCoordinatesMaturityAndSlurl() {
        val snapshot = ParcelStatusSnapshot.from(
            region = RegionInfo(name = "Ahern", access = 21, handle = 12L),
            parcel = sampleParcel(flags = 0L),
            agentPosition = Vec3(128f, 128f, 24f),
            hideLocation = true,
            isConnected = true,
        )

        assertTrue(snapshot.hideLocation)
        assertNull(snapshot.regionName)
        assertNull(snapshot.parcelName)
        assertNull(snapshot.coordinates)
        assertNull(snapshot.maturityBadge)
        assertNull(snapshot.maturityLabel)
        assertNull(snapshot.buildSlurl())
        assertTrue(snapshot.visibleRestrictions().isEmpty())
        assertEquals(0, snapshot.overflowRestrictionCount())
    }
}
