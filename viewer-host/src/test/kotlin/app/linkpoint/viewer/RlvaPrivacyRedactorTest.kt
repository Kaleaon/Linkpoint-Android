package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.AvatarComplexityEntry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaPrivacyRedactorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveCoversAllCombinationsOfRlvaEnabledShowLocAndShowNames() {
        val collarId = UUID.randomUUID()
        val engine = RlvaEngine(enabled = true)

        // 1. Unrestricted with rlvaEnabled=true
        val openPolicy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertTrue(openPolicy.canShowLocation)
        assertTrue(openPolicy.canShowNames)
        assertFalse(openPolicy.hideLocation)
        assertFalse(openPolicy.hideNames)
        assertFalse(openPolicy.isRedacting)

        // 2. @showloc=n only
        val _ = engine.processCommand(collarId, "Collar", "@showloc=n")
        val locOnly = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertFalse(locOnly.canShowLocation)
        assertTrue(locOnly.canShowNames)
        assertTrue(locOnly.hideLocation)
        assertFalse(locOnly.hideNames)
        assertTrue(locOnly.isRedacting)

        // Disabling rlvaEnabled bypasses @showloc=n
        val locDisabled = RlvaPrivacyRedactor.resolve(rlvaEnabled = false, rlva = engine)
        assertEquals(RlvaPrivacyPolicy.UNRESTRICTED, locDisabled)

        // 3. @showloc=n + @shownames=n
        val _ = engine.processCommand(collarId, "Collar", "@shownames=n")
        val both = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertFalse(both.canShowLocation)
        assertFalse(both.canShowNames)
        assertTrue(both.hideLocation)
        assertTrue(both.hideNames)
        assertTrue(both.isRedacting)

        // Disabling rlvaEnabled bypasses both restrictions
        val bothDisabled = RlvaPrivacyRedactor.resolve(rlvaEnabled = false, rlva = engine)
        assertEquals(RlvaPrivacyPolicy.UNRESTRICTED, bothDisabled)

        // 4. @shownames=n only
        val _ = engine.processCommand(collarId, "Collar", "@showloc=y")
        val namesOnly = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertTrue(namesOnly.canShowLocation)
        assertFalse(namesOnly.canShowNames)
        assertFalse(namesOnly.hideLocation)
        assertTrue(namesOnly.hideNames)
        assertTrue(namesOnly.isRedacting)

        // 5. Lifting @shownames=y restores unrestricted policy
        val _ = engine.processCommand(collarId, "Collar", "@shownames=y")
        val restored = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertEquals(RlvaPrivacyPolicy.UNRESTRICTED, restored)
    }

    @Test
    fun locationHelpersRedactRegionHandleParcelPositionAndDistance() {
        val unrestricted = RlvaPrivacyPolicy.UNRESTRICTED
        val hideLoc = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = true)
        val pos = Vec3(142.5f, 88.25f, 34.0f)

        assertEquals("Secret Sandbox", RlvaPrivacyRedactor.redactRegionName("Secret Sandbox", unrestricted))
        assertEquals(RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER, RlvaPrivacyRedactor.redactRegionName(null, unrestricted))
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, RlvaPrivacyRedactor.redactRegionName("Secret Sandbox", hideLoc))
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, RlvaPrivacyRedactor.redactRegionName(null, hideLoc))

        assertEquals(1_099_511_628_032L, RlvaPrivacyRedactor.redactRegionHandle(1_099_511_628_032L, unrestricted))
        assertEquals(0L, RlvaPrivacyRedactor.redactRegionHandle(1_099_511_628_032L, hideLoc))

        assertEquals("Hidden Sanctuary", RlvaPrivacyRedactor.redactParcelName("Hidden Sanctuary", unrestricted))
        assertEquals(RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER, RlvaPrivacyRedactor.redactParcelName("  ", unrestricted))
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, RlvaPrivacyRedactor.redactParcelName("Hidden Sanctuary", hideLoc))

        assertEquals("Private coordinates inside", RlvaPrivacyRedactor.redactParcelDescription("Private coordinates inside", unrestricted))
        assertEquals("", RlvaPrivacyRedactor.redactParcelDescription("Private coordinates inside", hideLoc))

        assertEquals(pos, RlvaPrivacyRedactor.redactPosition(pos, unrestricted))
        assertNull(RlvaPrivacyRedactor.redactPosition(pos, hideLoc))

        assertEquals(14.5, RlvaPrivacyRedactor.redactDistance(14.5, unrestricted))
        assertNull(RlvaPrivacyRedactor.redactDistance(14.5, hideLoc))

        assertEquals(
            "Entered region Secret Sandbox",
            RlvaPrivacyRedactor.redactBreadcrumbMessage("region", "Entered region Secret Sandbox", unrestricted),
        )
        assertEquals(
            RlvaPrivacyRedactor.REDACTED_LOCATION,
            RlvaPrivacyRedactor.redactBreadcrumbMessage("region", "Entered region Secret Sandbox", hideLoc),
        )
        assertEquals(
            RlvaPrivacyRedactor.REDACTED_LOCATION,
            RlvaPrivacyRedactor.redactBreadcrumbMessage("teleport", "Teleport notice: Arrived at Secret Sandbox", hideLoc),
        )
        assertEquals(
            "Connectivity restored",
            RlvaPrivacyRedactor.redactBreadcrumbMessage("network", "Connectivity restored", hideLoc),
        )
    }

    @Test
    fun redactNearbyAvatarEnforcesShowNamesAndShowLocIndependently() {
        val avatarId = UUID(0L, 4242L)
        val avatar = NearbyAvatar(
            id = avatarId,
            name = "Alice Resident",
            x = 135,
            y = 140,
            z = 29,
            distance = 11.2,
        )

        val open = RlvaPrivacyRedactor.redactNearbyAvatar(avatar, selfZ = 25f, policy = RlvaPrivacyPolicy.UNRESTRICTED)
        assertEquals(avatarId.toString(), open.id)
        assertEquals("Alice Resident", open.name)
        assertEquals(11.2, open.distanceMeters)
        assertEquals(135.0, open.x)
        assertEquals(140.0, open.y)
        assertEquals(29.0, open.z)
        assertEquals(4.0, open.altitudeDelta)

        val hideNames = RlvaPrivacyRedactor.redactNearbyAvatar(
            avatar = avatar,
            selfZ = 25f,
            policy = RlvaPrivacyPolicy(canShowLocation = true, canShowNames = false),
        )
        assertNull(hideNames.id)
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, hideNames.name)
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME, hideNames.name)
        assertEquals(11.2, hideNames.distanceMeters)
        assertEquals(135.0, hideNames.x)

        val hideLoc = RlvaPrivacyRedactor.redactNearbyAvatar(
            avatar = avatar,
            selfZ = 25f,
            policy = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = true),
        )
        assertEquals(avatarId.toString(), hideLoc.id)
        assertEquals("Alice Resident", hideLoc.name)
        assertNull(hideLoc.distanceMeters)
        assertNull(hideLoc.x)
        assertNull(hideLoc.y)
        assertNull(hideLoc.z)
        assertNull(hideLoc.altitudeDelta)

        val hideBoth = RlvaPrivacyRedactor.redactNearbyAvatar(
            avatar = avatar,
            selfZ = 25f,
            policy = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = false),
        )
        assertNull(hideBoth.id)
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, hideBoth.name)
        assertNull(hideBoth.distanceMeters)
        assertNull(hideBoth.x)
        assertNull(hideBoth.y)
        assertNull(hideBoth.z)
        assertNull(hideBoth.altitudeDelta)
    }

    @Test
    fun redactTeleportHistoryHidesRegionCoordinatesAndDisablesQueryOracle() {
        val entries = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = 1_000L,
                x = 128f,
                y = 129f,
                z = 30f,
                timestampMs = 1_700_000_000_000L,
            ),
            TeleportHistoryEntry(
                regionName = "Secret Sanctuary",
                regionHandle = 2_000L,
                x = 64f,
                y = 92f,
                z = 55f,
                timestampMs = 1_700_000_100_000L,
            ),
        )

        val openFiltered = RlvaPrivacyRedactor.redactTeleportHistory(
            entries = entries,
            query = "Secret",
            policy = RlvaPrivacyPolicy.UNRESTRICTED,
        )
        assertEquals(1, openFiltered.size)
        assertEquals("Secret Sanctuary", openFiltered.single().regionName)
        assertEquals(64, openFiltered.single().x)
        assertEquals(92, openFiltered.single().y)
        assertEquals(55, openFiltered.single().z)

        val hideLoc = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = true)
        val redactedWithMatchingQuery = RlvaPrivacyRedactor.redactTeleportHistory(
            entries = entries,
            query = "Secret",
            policy = hideLoc,
        )
        val redactedWithMissQuery = RlvaPrivacyRedactor.redactTeleportHistory(
            entries = entries,
            query = "NoSuchRegion",
            policy = hideLoc,
        )
        // Query matching is disabled under @showloc=n so count cannot act as an oracle.
        assertEquals(2, redactedWithMatchingQuery.size)
        assertEquals(redactedWithMatchingQuery, redactedWithMissQuery)
        redactedWithMatchingQuery.forEachIndexed { idx, entry ->
            assertEquals(idx, entry.index)
            assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, entry.regionName)
            assertNull(entry.x)
            assertNull(entry.y)
            assertNull(entry.z)
        }
    }

    @Test
    fun redactDiagnosticsSnapshotHidesLocationAndNearbyAvatarIdentity() {
        val selfId = UUID(0L, 1L)
        val nearbyId = UUID(0L, 2L)
        val snapshot = SceneDiagnosticsSnapshot(
            regionName = "Classified Island",
            cameraEye = Vec3(111f, 222f, 44f),
            cameraLookAt = Vec3(120f, 225f, 43f),
            cameraMode = "Filament",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 10,
            inSightTotalCount = 12,
            regionObjectCount = 50,
            avatarsCount = 2,
            attachmentsCount = 4,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = listOf(
                SceneObjectDiagnostics(
                    localId = 10L,
                    fullId = nearbyId.toString(),
                    displayName = "Alice Resident",
                    rawSimName = "Alice Resident",
                    hoverText = null,
                    category = SceneObjectCategory.OTHER_AVATAR,
                    renderState = "DRAWN",
                    ownerAvatarId = 10L,
                    ownerName = "Alice Resident",
                    attachmentPointName = null,
                    worldPos = Vec3(115f, 220f, 44f),
                    worldRot = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                    boundingRadius = 1f,
                    distanceMeters = 4.5f,
                    screenFillPercent = 12f,
                    inFrustum = true,
                    cameraInsideBounds = false,
                    geometryKind = "AVATAR",
                    assetId = null,
                    lod = null,
                    skinningMode = "GPU",
                    meshAnomalySummary = null,
                    labels = emptyList(),
                    suspectScore = 0,
                    faces = emptyList(),
                ),
            ),
            avatarComplexity = AvatarComplexitySummary(
                nearbyAvatarCount = 1,
                totalNearbyArc = 42_000L,
                selfArc = 12_000,
                topHeaviestAvatars = listOf(
                    AvatarComplexityEntry(
                        avatarId = nearbyId,
                        score = 42_000,
                        attachmentCount = 8,
                        triangleEstimate = 35_000,
                        isJellyDoll = false,
                        isOverLimit = false,
                        isSelf = false,
                    ),
                    AvatarComplexityEntry(
                        avatarId = selfId,
                        score = 12_000,
                        attachmentCount = 3,
                        triangleEstimate = 9_000,
                        isJellyDoll = false,
                        isOverLimit = false,
                        isSelf = true,
                    ),
                ),
            ),
        )

        val redacted = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(
            snapshot = snapshot,
            policy = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = false),
        )

        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, redacted.regionName)
        assertEquals(Vec3.ZERO, redacted.cameraEye)
        assertEquals(Vec3.ZERO, redacted.cameraLookAt)
        val redactedObj = redacted.objects.single()
        assertEquals(Vec3.ZERO, redactedObj.worldPos)
        assertEquals(0f, redactedObj.distanceMeters)
        assertNull(redactedObj.fullId)
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, redactedObj.displayName)
        assertNull(redactedObj.rawSimName)
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, redactedObj.ownerName)

        val complexity = redacted.avatarComplexity!!
        assertEquals(1, complexity.nearbyAvatarCount)
        assertEquals(listOf(selfId), complexity.topHeaviestAvatars.map { it.avatarId })
    }
}
