package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.AvatarComplexityEntry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.world.WorldStats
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

    @Test
    fun redactChatEntryEnforcesShowNamesAndShowLocIndependently() {
        val selfId = UUID(0L, 100L)
        val aliceId = UUID(0L, 200L)
        val objectId = UUID(0L, 300L)

        val localChat = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = aliceId,
            fromName = "Alice Resident",
            text = "Meet me at secondlife://Secret%20Sanctuary/128/128/30 in Secret Sanctuary!",
            timestampMs = 1_000L,
        )
        val selfChat = ChatEntry(
            id = 2L,
            kind = ChatKind.LOCAL,
            fromId = selfId,
            fromName = "You",
            text = "On my way",
            outgoing = true,
            timestampMs = 1_001L,
        )
        val objectChat = ChatEntry(
            id = 3L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "Collar",
            text = "Lock engaged",
            timestampMs = 1_002L,
        )
        val systemLure = ChatEntry(
            id = 4L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Alice Resident offered you a teleport: Secret Sanctuary (128, 128, 30)",
            timestampMs = 1_003L,
        )
        val systemRegion = ChatEntry(
            id = 5L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Teleporting to Secret Sanctuary (128, 128, 30)",
            timestampMs = 1_004L,
        )

        // Unrestricted passes everything through unchanged.
        val openLocal = RlvaPrivacyRedactor.redactChatEntry(
            entry = localChat,
            policy = RlvaPrivacyPolicy.UNRESTRICTED,
            selfId = selfId,
            regionName = "Secret Sanctuary",
        )
        assertEquals("Alice Resident", openLocal.from)
        assertEquals(localChat.text, openLocal.text)

        // @shownames=n redacts other resident senders and resident-derived system text, preserving self/object/System.
        val hideNames = RlvaPrivacyPolicy(canShowLocation = true, canShowNames = false)
        val localHideNames = RlvaPrivacyRedactor.redactChatEntry(localChat, hideNames, selfId = selfId)
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, localHideNames.from)
        assertEquals(localChat.text, localHideNames.text)

        val selfHideNames = RlvaPrivacyRedactor.redactChatEntry(selfChat, hideNames, selfId = selfId)
        assertEquals("You", selfHideNames.from)

        val objectHideNames = RlvaPrivacyRedactor.redactChatEntry(objectChat, hideNames, selfId = selfId)
        assertEquals("Collar", objectHideNames.from)

        val lureHideNames = RlvaPrivacyRedactor.redactChatEntry(systemLure, hideNames, selfId = selfId)
        assertEquals("System", lureHideNames.from)
        assertFalse(lureHideNames.text.contains("Alice Resident"))
        assertTrue(lureHideNames.text.startsWith(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME))

        // @showloc=n redacts SLURLs, region/parcel names, and location system notices while keeping sender names.
        val hideLoc = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = true)
        val localHideLoc = RlvaPrivacyRedactor.redactChatEntry(
            entry = localChat,
            policy = hideLoc,
            selfId = selfId,
            regionName = "Secret Sanctuary",
        )
        assertEquals("Alice Resident", localHideLoc.from)
        assertFalse(localHideLoc.text.contains("secondlife://"))
        assertFalse(localHideLoc.text.contains("Secret Sanctuary"))
        assertTrue(localHideLoc.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))

        val regionHideLoc = RlvaPrivacyRedactor.redactChatEntry(systemRegion, hideLoc, selfId = selfId)
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, regionHideLoc.text)

        // Combined @shownames=n + @showloc=n redacts both sender and location details.
        val hideBoth = RlvaPrivacyPolicy(canShowLocation = false, canShowNames = false)
        val lureHideBoth = RlvaPrivacyRedactor.redactChatEntry(
            entry = systemLure,
            policy = hideBoth,
            selfId = selfId,
            regionName = "Secret Sanctuary",
        )
        assertFalse(lureHideBoth.text.contains("Alice Resident"))
        assertFalse(lureHideBoth.text.contains("Secret Sanctuary"))
        assertTrue(lureHideBoth.text.contains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME))
        assertTrue(lureHideBoth.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
    }

    @Test
    fun resolveCoversShowNearbyAndHoverTextRestrictions() {
        val collarId = UUID.randomUUID()
        val engine = RlvaEngine(enabled = true)

        val open = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertTrue(open.canShowNearby)
        assertTrue(open.canShowHoverTextWorld)
        assertTrue(open.canShowHoverTextHud)
        assertFalse(open.hideNearby)
        assertFalse(open.hideHoverTextWorld)
        assertFalse(open.hideHoverTextHud)

        val _ = engine.processCommand(collarId, "Collar", "@shownearby=n")
        val nearbyHidden = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertFalse(nearbyHidden.canShowNearby)
        assertTrue(nearbyHidden.hideNearby)
        assertTrue(nearbyHidden.isRedacting)
        assertEquals(RlvaPrivacyPolicy.UNRESTRICTED, RlvaPrivacyRedactor.resolve(rlvaEnabled = false, rlva = engine))

        val _ = engine.processCommand(collarId, "Collar", "@shownearby=y,showhovertextworld=n")
        val worldHoverHidden = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertTrue(worldHoverHidden.canShowNearby)
        assertFalse(worldHoverHidden.canShowHoverTextWorld)
        assertTrue(worldHoverHidden.canShowHoverTextHud)
        assertTrue(worldHoverHidden.isRedacting)

        val _ = engine.processCommand(collarId, "Collar", "@showhovertextworld=y,showhovertexthud=n")
        val hudHoverHidden = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertTrue(hudHoverHidden.canShowHoverTextWorld)
        assertFalse(hudHoverHidden.canShowHoverTextHud)
        assertTrue(hudHoverHidden.isRedacting)

        val _ = engine.processCommand(collarId, "Collar", "@showhovertexthud=y,showhovertextall=n")
        val allHoverHidden = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertFalse(allHoverHidden.canShowHoverTextWorld)
        assertFalse(allHoverHidden.canShowHoverTextHud)
        assertTrue(allHoverHidden.isRedacting)
    }

    @Test
    fun redactDiagnosticsSnapshotOmitsOtherAvatarsAndAttachmentsUnderShowNearby() {
        val selfId = UUID(0L, 1L)
        val nearbyId = UUID(0L, 2L)
        val snapshot = SceneDiagnosticsSnapshot(
            regionName = "Public Plaza",
            cameraEye = Vec3(100f, 100f, 25f),
            cameraLookAt = Vec3(105f, 100f, 25f),
            cameraMode = "Filament",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 4,
            inSightTotalCount = 5,
            regionObjectCount = 5,
            avatarsCount = 2,
            attachmentsCount = 2,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = listOf(
                sampleObject(
                    localId = 1L,
                    fullId = selfId.toString(),
                    displayName = "You (Self Resident)",
                    rawSimName = "Self Resident",
                    category = SceneObjectCategory.SELF_AVATAR,
                    renderState = "DRAWN",
                ),
                sampleObject(
                    localId = 2L,
                    fullId = UUID(0L, 11L).toString(),
                    displayName = "Worn [Chest]: My Jacket",
                    rawSimName = "My Jacket",
                    category = SceneObjectCategory.SELF_ATTACHMENT,
                    renderState = "DRAWN",
                    attachmentPointName = "Chest",
                    ownerName = "Self Resident",
                ),
                sampleObject(
                    localId = 3L,
                    fullId = nearbyId.toString(),
                    displayName = "Avatar: Alice Resident",
                    rawSimName = "Alice Resident",
                    category = SceneObjectCategory.OTHER_AVATAR,
                    renderState = "DRAWN",
                    ownerName = "Alice Resident",
                ),
                sampleObject(
                    localId = 4L,
                    fullId = UUID(0L, 22L).toString(),
                    displayName = "Alice Resident · [Chest]: Alice Coat",
                    rawSimName = "Alice Coat",
                    category = SceneObjectCategory.OTHER_ATTACHMENT,
                    renderState = "DRAWN",
                    attachmentPointName = "Chest",
                    ownerName = "Alice Resident",
                ),
                sampleObject(
                    localId = 5L,
                    fullId = UUID(0L, 33L).toString(),
                    displayName = "Mesh: Fountain",
                    rawSimName = "Fountain",
                    category = SceneObjectCategory.WORLD_MESH,
                    renderState = "FRUSTUM_CULLED",
                ),
            ),
            missingNameRequests = listOf(3L to nearbyId, 5L to UUID(0L, 33L)),
            avatarComplexity = AvatarComplexitySummary(
                nearbyAvatarCount = 1,
                totalNearbyArc = 42_000L,
                selfArc = 12_000,
                jellyDollCount = 1,
                overLimitCount = 1,
                topHeaviestAvatars = listOf(
                    AvatarComplexityEntry(
                        avatarId = nearbyId,
                        score = 42_000,
                        attachmentCount = 8,
                        triangleEstimate = 35_000,
                        isJellyDoll = true,
                        isOverLimit = true,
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
            policy = RlvaPrivacyPolicy(canShowNearby = false),
        )

        assertEquals(listOf(1L, 2L, 5L), redacted.objects.map { it.localId })
        assertEquals(1, redacted.avatarsCount)
        assertEquals(1, redacted.attachmentsCount)
        assertEquals(3, redacted.inSightTotalCount)
        assertEquals(3, redacted.regionObjectCount)
        assertEquals(2, redacted.drawnCount)
        assertEquals(listOf(5L to UUID(0L, 33L)), redacted.missingNameRequests)

        val complexity = redacted.avatarComplexity!!
        assertEquals(0, complexity.nearbyAvatarCount)
        assertEquals(0L, complexity.totalNearbyArc)
        assertEquals(0, complexity.jellyDollCount)
        assertEquals(0, complexity.overLimitCount)
        assertEquals(12_000, complexity.selfArc)
        assertEquals(listOf(selfId), complexity.topHeaviestAvatars.map { it.avatarId })
    }

    @Test
    fun redactDiagnosticsSnapshotStripsRestrictedHoverTextAndSanitizesDisplayName() {
        val worldObjId = UUID(0L, 100L)
        val worldLockedId = UUID(0L, 101L)
        val hudObjId = UUID(0L, 200L)
        val snapshot = SceneDiagnosticsSnapshot(
            regionName = "Sandbox",
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 134f, 25f),
            cameraMode = "Filament",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 2,
            inSightTotalCount = 3,
            regionObjectCount = 3,
            avatarsCount = 0,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = listOf(
                sampleObject(
                    localId = 100L,
                    fullId = worldObjId.toString(),
                    displayName = "Secret World Hint",
                    rawSimName = null,
                    hoverText = "Secret World Hint",
                    category = SceneObjectCategory.WORLD_PRIM,
                    renderState = "DRAWN",
                ),
                sampleObject(
                    localId = 101L,
                    fullId = worldLockedId.toString(),
                    displayName = "Vault Door",
                    rawSimName = "Vault Door",
                    hoverText = "PIN: 9876",
                    category = SceneObjectCategory.WORLD_PRIM,
                    renderState = "DRAWN",
                ),
                sampleObject(
                    localId = 200L,
                    fullId = hudObjId.toString(),
                    displayName = "Worn [Top]: Secret HUD Status",
                    rawSimName = null,
                    hoverText = "Secret HUD Status",
                    category = SceneObjectCategory.SELF_ATTACHMENT,
                    renderState = "HUD_ATTACHMENT",
                    attachmentPointName = "Top",
                ),
            ),
        )

        // World hovertext blocked only -> world stripped, HUD preserved.
        val worldBlocked = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(
            snapshot = snapshot,
            policy = RlvaPrivacyPolicy(canShowHoverTextWorld = false, canShowHoverTextHud = true),
        )
        assertNull(worldBlocked.objects[0].hoverText)
        assertFalse(worldBlocked.objects[0].displayName.contains("Secret World Hint"))
        assertEquals("Prim #100", worldBlocked.objects[0].displayName)
        assertNull(worldBlocked.objects[1].hoverText)
        assertEquals("Vault Door", worldBlocked.objects[1].displayName)
        assertEquals("Secret HUD Status", worldBlocked.objects[2].hoverText)
        assertEquals("Worn [Top]: Secret HUD Status", worldBlocked.objects[2].displayName)

        // HUD hovertext blocked only -> HUD stripped, world preserved.
        val hudBlocked = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(
            snapshot = snapshot,
            policy = RlvaPrivacyPolicy(canShowHoverTextWorld = true, canShowHoverTextHud = false),
        )
        assertEquals("Secret World Hint", hudBlocked.objects[0].hoverText)
        assertEquals("PIN: 9876", hudBlocked.objects[1].hoverText)
        assertNull(hudBlocked.objects[2].hoverText)
        assertFalse(hudBlocked.objects[2].displayName.contains("Secret HUD Status"))
        assertEquals("Worn [Top] #200", hudBlocked.objects[2].displayName)

        // Per-object lock via RlvaEngine predicate -> only worldLockedId stripped.
        val engine = RlvaEngine(enabled = true)
        val _ = engine.processCommand(UUID.randomUUID(), "Lock", "@showhovertext:$worldLockedId=n")
        val perObject = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(
            snapshot = snapshot,
            policy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine),
            canShowHoverTextForObject = { id, isHud -> engine.canShowHoverTextForObject(id, isHud) },
        )
        assertEquals("Secret World Hint", perObject.objects[0].hoverText)
        assertNull(perObject.objects[1].hoverText)
        assertEquals("Vault Door", perObject.objects[1].displayName)
        assertEquals("Secret HUD Status", perObject.objects[2].hoverText)
    }

    @Test
    fun filterMissingNameRequestsSkipsOtherAvatarsWhenNamesOrNearbyHidden() {
        val selfId = UUID(0L, 1L)
        val otherId = UUID(0L, 2L)
        val primId = UUID(0L, 3L)
        val snapshot = SceneDiagnosticsSnapshot(
            regionName = "Sandbox",
            cameraEye = Vec3.ZERO,
            cameraLookAt = Vec3.ZERO,
            cameraMode = "Filament",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 0,
            inSightTotalCount = 3,
            regionObjectCount = 3,
            avatarsCount = 2,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = listOf(
                sampleObject(1L, selfId.toString(), "You", null, category = SceneObjectCategory.SELF_AVATAR),
                sampleObject(2L, otherId.toString(), "Avatar: #2", null, category = SceneObjectCategory.OTHER_AVATAR),
                sampleObject(3L, primId.toString(), "Prim #3", null, category = SceneObjectCategory.WORLD_PRIM),
            ),
            missingNameRequests = listOf(1L to selfId, 2L to otherId, 3L to primId),
        )

        assertEquals(
            listOf(1L to selfId, 2L to otherId, 3L to primId),
            RlvaPrivacyRedactor.filterMissingNameRequests(snapshot, RlvaPrivacyPolicy.UNRESTRICTED),
        )
        assertEquals(
            listOf(1L to selfId, 3L to primId),
            RlvaPrivacyRedactor.filterMissingNameRequests(snapshot, RlvaPrivacyPolicy(canShowNames = false)),
        )
        assertEquals(
            listOf(1L to selfId, 3L to primId),
            RlvaPrivacyRedactor.filterMissingNameRequests(snapshot, RlvaPrivacyPolicy(canShowNearby = false)),
        )
    }

    @Test
    fun perAvatarShownamesSecExceptionRevealsMatchingAvatarWhileRedactingOthers() {
        val collarId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val engine = RlvaEngine(enabled = true)
        val _ = engine.processCommand(collarId, "Collar", "@shownames_sec=n,shownames:$partnerId=add")

        val policy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = engine)
        assertFalse(policy.canShowNames)
        assertTrue(policy.hideNames)
        assertTrue(policy.canShowNameFor(partnerId))
        assertFalse(policy.hideNameFor(partnerId))
        assertFalse(policy.canShowNameFor(strangerId))
        assertTrue(policy.hideNameFor(strangerId))
        assertFalse(policy.canShowNameFor(null))

        assertEquals(
            "Partner Resident",
            RlvaPrivacyRedactor.redactResidentName("Partner Resident", policy, avatarId = partnerId),
        )
        assertEquals(
            RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME,
            RlvaPrivacyRedactor.redactResidentName("Stranger Resident", policy, avatarId = strangerId),
        )

        val partnerChat = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = partnerId,
            fromName = "Partner Resident",
            text = "Hello",
            outgoing = false,
            timestampMs = 1_000L,
        )
        val strangerChat = ChatEntry(
            id = 2L,
            kind = ChatKind.LOCAL,
            fromId = strangerId,
            fromName = "Stranger Resident",
            text = "Hi",
            outgoing = false,
            timestampMs = 1_100L,
        )
        assertEquals("Partner Resident", RlvaPrivacyRedactor.redactChatSender(partnerChat, policy, selfId))
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, RlvaPrivacyRedactor.redactChatSender(strangerChat, policy, selfId))

        val partnerNearby = NearbyAvatar(id = partnerId, name = "Partner Resident", x = 130, y = 130, z = 25, distance = 5.0)
        val strangerNearby = NearbyAvatar(id = strangerId, name = "Stranger Resident", x = 132, y = 132, z = 25, distance = 7.0)
        val redactedPartner = RlvaPrivacyRedactor.redactNearbyAvatar(partnerNearby, selfZ = 25f, policy = policy)
        val redactedStranger = RlvaPrivacyRedactor.redactNearbyAvatar(strangerNearby, selfZ = 25f, policy = policy)
        assertEquals(partnerId.toString(), redactedPartner.id)
        assertEquals("Partner Resident", redactedPartner.name)
        assertNull(redactedStranger.id)
        assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, redactedStranger.name)
    }

    @Test
    fun redactWorldStatsPassesThroughWhenShowNearbyAllowed() {
        val rawStats = WorldStats(
            objectsInRegion = 120,
            drawn = 45,
            culled = 12,
            avatars = 4,
            jellyDolls = 2,
            attachments = 16,
        )
        val expected = RedactedWorldStats(
            objectsInRegion = 120,
            drawn = 45,
            culled = 12,
            avatars = 4,
            jellyDolls = 2,
            attachments = 16,
        )
        val snapshot = SceneDiagnosticsSnapshot(
            regionName = "Sandbox",
            cameraEye = Vec3.ZERO,
            cameraLookAt = Vec3.ZERO,
            cameraMode = "Filament",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 1,
            inSightTotalCount = 1,
            regionObjectCount = 1,
            avatarsCount = 0,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        assertEquals(expected, RlvaPrivacyRedactor.redactWorldStats(rawStats, RlvaPrivacyPolicy.UNRESTRICTED))
        assertEquals(expected, RlvaPrivacyRedactor.redactWorldStats(rawStats, RlvaPrivacyPolicy.UNRESTRICTED, snapshot))
        assertEquals(
            expected,
            RlvaPrivacyRedactor.redactWorldStats(
                rawStats,
                RlvaPrivacyPolicy(canShowLocation = false, canShowNames = false, canShowNearby = true),
                snapshot,
            ),
        )
    }

    @Test
    fun redactWorldStatsDerivesCountsFromRedactedSnapshotUnderShowNearby() {
        val selfId = UUID(0L, 1L)
        val nearbyId = UUID(0L, 2L)
        val rawStats = WorldStats(
            objectsInRegion = 50,
            drawn = 30,
            culled = 9,
            avatars = 4,
            jellyDolls = 2,
            attachments = 11,
        )
        val liveSnapshot = SceneDiagnosticsSnapshot(
            regionName = "Public Plaza",
            cameraEye = Vec3(100f, 100f, 25f),
            cameraLookAt = Vec3(105f, 100f, 25f),
            cameraMode = "Filament",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 4,
            inSightTotalCount = 5,
            regionObjectCount = 5,
            avatarsCount = 2,
            attachmentsCount = 2,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = listOf(
                sampleObject(1L, selfId.toString(), "You", "Self Resident", category = SceneObjectCategory.SELF_AVATAR, renderState = "DRAWN"),
                sampleObject(2L, UUID(0L, 11L).toString(), "Jacket", "Jacket", category = SceneObjectCategory.SELF_ATTACHMENT, renderState = "DRAWN"),
                sampleObject(3L, nearbyId.toString(), "Alice", "Alice", category = SceneObjectCategory.OTHER_AVATAR, renderState = "DRAWN"),
                sampleObject(4L, UUID(0L, 22L).toString(), "Alice Hat", "Alice Hat", category = SceneObjectCategory.OTHER_ATTACHMENT, renderState = "DRAWN"),
                sampleObject(5L, UUID(0L, 33L).toString(), "Fountain", "Fountain", category = SceneObjectCategory.WORLD_MESH, renderState = "FRUSTUM_CULLED"),
            ),
        )
        val policy = RlvaPrivacyPolicy(canShowNearby = false)
        val redactedSnapshot = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(liveSnapshot, policy)
        val redactedStats = RlvaPrivacyRedactor.redactWorldStats(rawStats, policy, redactedSnapshot)

        assertEquals(
            RedactedWorldStats(
                objectsInRegion = 3,
                drawn = 2,
                culled = 0,
                avatars = 1,
                jellyDolls = 0,
                attachments = 1,
            ),
            redactedStats,
        )
    }

    @Test
    fun redactWorldStatsConservativelyRedactsFallbackWithoutSnapshotUnderShowNearby() {
        val policy = RlvaPrivacyPolicy(canShowNearby = false)
        val mixedStats = WorldStats(
            objectsInRegion = 120,
            drawn = 45,
            culled = 12,
            avatars = 4,
            jellyDolls = 2,
            attachments = 16,
        )
        assertEquals(
            RedactedWorldStats(
                objectsInRegion = 100,
                drawn = 25,
                culled = 0,
                avatars = 0,
                jellyDolls = 0,
                attachments = 0,
            ),
            RlvaPrivacyRedactor.redactWorldStats(mixedStats, policy),
        )

        val smallDrawnStats = WorldStats(
            objectsInRegion = 10,
            drawn = 5,
            culled = 3,
            avatars = 4,
            jellyDolls = 1,
            attachments = 12,
        )
        assertEquals(
            RedactedWorldStats(
                objectsInRegion = 0,
                drawn = 0,
                culled = 0,
                avatars = 0,
                jellyDolls = 0,
                attachments = 0,
            ),
            RlvaPrivacyRedactor.redactWorldStats(smallDrawnStats, policy),
        )
    }

    private fun sampleObject(
        localId: Long,
        fullId: String?,
        displayName: String,
        rawSimName: String?,
        hoverText: String? = null,
        category: SceneObjectCategory = SceneObjectCategory.WORLD_PRIM,
        renderState: String = "DRAWN",
        attachmentPointName: String? = null,
        ownerName: String? = null,
    ): SceneObjectDiagnostics = SceneObjectDiagnostics(
        localId = localId,
        fullId = fullId,
        displayName = displayName,
        rawSimName = rawSimName,
        hoverText = hoverText,
        category = category,
        renderState = renderState,
        ownerAvatarId = null,
        ownerName = ownerName,
        attachmentPointName = attachmentPointName,
        worldPos = Vec3(120f, 130f, 25f),
        worldRot = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        boundingRadius = 1f,
        distanceMeters = 5f,
        screenFillPercent = 10f,
        inFrustum = true,
        cameraInsideBounds = false,
        geometryKind = "Prim",
        assetId = null,
        lod = null,
        skinningMode = "Static",
        meshAnomalySummary = null,
        labels = emptyList(),
        suspectScore = 0,
        faces = emptyList(),
    )
}
