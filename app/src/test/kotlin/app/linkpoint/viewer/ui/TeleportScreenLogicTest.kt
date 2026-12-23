package app.linkpoint.viewer.ui

import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ui.components.BlockKeypadAxis
import app.linkpoint.viewer.ui.components.BlockKeypadLogic
import app.linkpoint.viewer.ui.crystal.TeleportBannerTransitionDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TeleportScreenLogicTest {

    @Test
    fun blockKeypadDigitInputAndBoundsValidation() {
        assertEquals("1", BlockKeypadLogic.appendDigit("", 1))
        assertEquals("12", BlockKeypadLogic.appendDigit("1", 2))
        assertEquals("128", BlockKeypadLogic.appendDigit("12", 8))
        assertEquals("5", BlockKeypadLogic.appendDigit("0", 5))
        assertEquals("12", BlockKeypadLogic.backspace("128"))
        assertEquals("", BlockKeypadLogic.backspace(""))
        assertEquals("", BlockKeypadLogic.clear())
        assertEquals("192", BlockKeypadLogic.applyPreset(192))

        assertEquals(0, BlockKeypadLogic.parseAndValidate("0"))
        assertEquals(256, BlockKeypadLogic.parseAndValidate("256"))
        assertEquals(512, BlockKeypadLogic.parseAndValidate("512"))
        assertNull(BlockKeypadLogic.parseAndValidate("513"))
        assertNull(BlockKeypadLogic.parseAndValidate("-1"))
        assertNull(BlockKeypadLogic.parseAndValidate(""))

        assertFalse(BlockKeypadLogic.isOutOfBounds(""))
        assertFalse(BlockKeypadLogic.isOutOfBounds("0"))
        assertFalse(BlockKeypadLogic.isOutOfBounds("512"))
        assertTrue(BlockKeypadLogic.isOutOfBounds("513"))
        assertTrue(BlockKeypadLogic.isOutOfBounds("999"))
    }

    @Test
    fun blockKeypadAppliesCoordinatesToSlurlSegments() {
        assertEquals(
            "secondlife://Bay City/128",
            BlockKeypadLogic.applyCoordinateToSlurl("secondlife://Bay City", 128),
        )
        assertEquals(
            "secondlife://Bay City/128/192",
            BlockKeypadLogic.applyCoordinateToSlurl("secondlife://Bay City/128", 192),
        )
        assertEquals(
            "secondlife://Bay City/128/192/26",
            BlockKeypadLogic.applyCoordinateToSlurl("secondlife://Bay City/128/192", 26),
        )
        assertEquals(
            "secondlife://Bay City/64/192/26",
            BlockKeypadLogic.applyCoordinateToSlurl(
                currentSlurl = "secondlife://Bay City/128/192/26",
                coordValue = 64,
                axis = BlockKeypadAxis.X,
            ),
        )
        assertEquals(
            "secondlife://Da Boom/64/180/42",
            BlockKeypadLogic.applyCoordinatesToSlurl(
                currentSlurl = "",
                x = 64,
                y = 180,
                z = 42,
                defaultRegion = "Da Boom",
            ),
        )
        assertEquals(
            Triple(64, 180, 42),
            BlockKeypadLogic.extractCoordinatesFromSlurl("secondlife://Sansara Ridge/64/180/42"),
        )
    }

    @Test
    fun landmarkMetadataMapsFreshBlockAndOmitsStaleOrMissingBlock() {
        val now = 1_000_000L
        val freshFetchedAt = now - 5_000L
        val staleFetchedAt = now - MapTiles.REGION_HEALTH_FRESHNESS_MS - 1L
        val onlineBlock = MapBlockInfo(
            x = 1000,
            y = 1000,
            name = "Ahern",
            access = 21,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 24,
            mapImageId = UUID.randomUUID(),
        )
        val offlineBlock = onlineBlock.copy(access = 254, agents = 0)
        val waterBlock = onlineBlock.copy(name = "", access = 255, agents = 0)

        val freshMeta = resolveTeleportLandmarkMetadata(onlineBlock, freshFetchedAt, now)
        assertEquals(MapTiles.RegionHealth.ONLINE, freshMeta.health)
        assertEquals(RegionRatingKind.MODERATE, freshMeta.rating)
        assertEquals(24, freshMeta.avatarCount)
        assertEquals(app.linkpoint.viewer.CrowdReadinessLevel.BUSY, freshMeta.crowdLevel)

        val offlineMeta = resolveTeleportLandmarkMetadata(offlineBlock, freshFetchedAt, now)
        assertEquals(MapTiles.RegionHealth.OFFLINE, offlineMeta.health)
        assertNull(offlineMeta.rating)
        assertNull(offlineMeta.avatarCount)

        val staleMeta = resolveTeleportLandmarkMetadata(onlineBlock, staleFetchedAt, now)
        assertEquals(MapTiles.RegionHealth.UNKNOWN, staleMeta.health)
        assertNull(staleMeta.rating)
        assertNull(staleMeta.avatarCount)

        val missingMeta = resolveTeleportLandmarkMetadata(null, freshFetchedAt, now)
        assertEquals(MapTiles.RegionHealth.UNKNOWN, missingMeta.health)
        assertNull(missingMeta.rating)
        assertNull(missingMeta.avatarCount)

        val waterMeta = resolveTeleportLandmarkMetadata(waterBlock, freshFetchedAt, now)
        assertEquals(MapTiles.RegionHealth.UNKNOWN, waterMeta.health)
        assertNull(waterMeta.rating)
        assertNull(waterMeta.avatarCount)
    }

    @Test
    fun rootSubViewKeyMapsTeleportAndSuppressesDuplicateErrorBannerOnlyOnFailedState() {
        assertEquals(
            ScreenSubViewRegistry.SCREEN_TELEPORT,
            resolveSubViewKey(NavDestination.MORE, "TELEPORT", null, null),
        )
        assertTrue(ScreenSubViewRegistry.hasLiveShellConsumer(ScreenSubViewRegistry.SCREEN_TELEPORT))

        val failedState = TeleportSessionState(
            destination = "Bay City <128, 128, 26>",
            regionName = "Bay City",
            phase = TeleportPhase.FAILED,
            error = "Timed out",
            presentationMode = TeleportPresentationMode.BANNER_REMOTE,
        )
        val inProgressState = TeleportSessionState(
            destination = "Bay City <128, 128, 26>",
            regionName = "Bay City",
            phase = TeleportPhase.CONTACTING,
            presentationMode = TeleportPresentationMode.BANNER_REMOTE,
        )

        assertTrue(TeleportBannerTransitionDefaults.shouldShowBanner(failedState, suppressErrorBanner = false))
        assertFalse(TeleportBannerTransitionDefaults.shouldShowBanner(failedState, suppressErrorBanner = true))
        assertTrue(TeleportBannerTransitionDefaults.shouldShowBanner(inProgressState, suppressErrorBanner = true))
    }
}
