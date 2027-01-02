package app.linkpoint.viewer

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.AutomationStorageCodec
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.core.tools.ViewerUriAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerUriRouterTest {
    private val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val parcelId = UUID.fromString("99999999-8888-7777-6666-555555555555")
    private val objectId = UUID.fromString("22222222-3333-4444-5555-666666666666")
    private val itemId = UUID.fromString("33333333-4444-5555-6666-777777777777")
    private val experienceId = UUID.fromString("44444444-5555-6666-7777-888888888888")
    private val classifiedId = UUID.fromString("55555555-6666-7777-8888-999999999999")

    private class FakeRouteTarget(
        override var isConnected: Boolean = true,
        override var customGrids: List<Grid> = emptyList(),
    ) : ViewerUriRouteTarget {
        var disconnectedTeleport: Pair<SlurlDestination, String?>? = null
        var confirmTeleport: SlurlDestination? = null
        var openedWorldMap: SlurlDestination? = null
        var openedProfile: UUID? = null
        var openedIm: UUID? = null
        var confirmAgentAction: Triple<UUID, ViewerAgentVerb, String?>? = null
        var openedGroupProfile: UUID? = null
        var openedGroupChat: UUID? = null
        var openedParcelInfo: UUID? = null
        var openedObjectIm: PendingObjectImInfo? = null
        var selectedInventoryItem: UUID? = null
        var openedExperienceProfile: UUID? = null
        var openedClassified: UUID? = null
        var openedEvent: Long? = null
        var unsupportedCommand: String? = null
        var confirmChatCommand: Pair<Int, String>? = null
        var webCaution: Triple<String, String, String?>? = null
        var localRegionPairing: PairingPayload.LocalRegion? = null
        var routineTrigger: Pair<PairingPayload.RoutineTrigger, TriggerSource>? = null
        var routineRecipe: PairingPayload.RoutineRecipe? = null
        var residentPass: PairingPayload.ResidentPass? = null
        var groupInvite: PairingPayload.GroupInvite? = null
        var paymentRequest: PairingPayload.PaymentRequest? = null
        var disconnectedPassOrPayment: PairingPayload? = null
        var importedSpatialPins: Pair<ViewerUriAction.SpatialPinPack, String?>? = null
        val breadcrumbs = mutableListOf<Pair<String, String>>()

        override fun onDisconnectedTeleport(
            destination: SlurlDestination,
            resolvedGridKey: String?,
        ) {
            disconnectedTeleport = destination to resolvedGridKey
        }

        override fun onConfirmTeleport(destination: SlurlDestination) {
            confirmTeleport = destination
        }

        override fun onOpenWorldMap(destination: SlurlDestination) {
            openedWorldMap = destination
        }

        override fun onOpenProfile(agentId: UUID) {
            openedProfile = agentId
        }

        override fun onOpenIm(agentId: UUID) {
            openedIm = agentId
        }

        override fun onConfirmAgentAction(
            agentId: UUID,
            verb: ViewerAgentVerb,
            sourceLabel: String?,
        ) {
            confirmAgentAction = Triple(agentId, verb, sourceLabel)
        }

        override fun onOpenGroupProfile(groupId: UUID) {
            openedGroupProfile = groupId
        }

        override fun onOpenGroupChat(groupId: UUID) {
            openedGroupChat = groupId
        }

        override fun onOpenParcelInfo(parcelId: UUID) {
            openedParcelInfo = parcelId
        }

        override fun onOpenObjectIm(
            action: ViewerUriAction.ObjectIm,
            sourceLabel: String?,
        ) {
            openedObjectIm =
                PendingObjectImInfo(
                    objectId = action.objectId,
                    name = action.name,
                    ownerId = action.ownerId,
                    slurl = action.slurl,
                    rawSlurl = action.rawSlurl,
                    groupOwned = action.groupOwned,
                    sourceLabel = sourceLabel,
                )
        }

        override fun onSelectInventoryItem(itemId: UUID) {
            selectedInventoryItem = itemId
        }

        override fun onOpenExperienceProfile(experienceId: UUID) {
            openedExperienceProfile = experienceId
        }

        override fun onOpenClassified(classifiedId: UUID) {
            openedClassified = classifiedId
        }

        override fun onOpenEvent(eventId: Long) {
            openedEvent = eventId
        }

        override fun onUnsupportedAppCommand(command: String) {
            unsupportedCommand = command
        }

        override fun onConfirmChatCommand(
            channel: Int,
            message: String,
        ) {
            confirmChatCommand = channel to message
        }

        override fun onOpenWebUrlCaution(
            url: String,
            host: String,
            sourceLabel: String?,
        ) {
            webCaution = Triple(url, host, sourceLabel)
        }

        override fun onLocalRegionPairing(payload: PairingPayload.LocalRegion) {
            localRegionPairing = payload
        }

        override fun onRunRoutineTrigger(
            payload: PairingPayload.RoutineTrigger,
            triggerSource: TriggerSource,
        ) {
            routineTrigger = payload to triggerSource
        }

        override fun onImportRoutineRecipe(payload: PairingPayload.RoutineRecipe) {
            routineRecipe = payload
        }

        override fun onOpenResidentPass(payload: PairingPayload.ResidentPass) {
            residentPass = payload
        }

        override fun onOpenGroupInvite(payload: PairingPayload.GroupInvite) {
            groupInvite = payload
        }

        override fun onOpenPaymentRequest(payload: PairingPayload.PaymentRequest) {
            paymentRequest = payload
        }

        override fun onDisconnectedPassOrPayment(payload: PairingPayload) {
            disconnectedPassOrPayment = payload
        }

        override fun onImportSpatialPins(
            action: ViewerUriAction.SpatialPinPack,
            sourceLabel: String?,
        ) {
            importedSpatialPins = action to sourceLabel
        }

        override fun onRecordBreadcrumb(
            category: String,
            message: String,
        ) {
            breadcrumbs += category to message
        }
    }

    @Test
    fun connectedRouterDispatchesAllViewerUriActions() {
        val target = FakeRouteTarget(isConnected = true)
        val router = ViewerUriRouter(target)

        assertTrue(router.route("secondlife://Ahern/128/128/25"))
        assertEquals(SlurlDestination("Ahern", 128, 128, 25), target.confirmTeleport)
        assertNull(target.openedWorldMap)

        target.confirmTeleport = null
        assertTrue(router.route("secondlife:///app/worldmap/Sandbox/40/50/25"))
        assertEquals(SlurlDestination("Sandbox", 40, 50, 25), target.openedWorldMap)
        assertNull(target.confirmTeleport)

        assertTrue(router.route("secondlife:///app/agent/$agentId/about"))
        assertEquals(agentId, target.openedProfile)

        assertTrue(router.route("secondlife:///app/agent/$agentId/im"))
        assertEquals(agentId, target.openedIm)

        assertTrue(router.route("secondlife:///app/group/$groupId/about"))
        assertEquals(groupId, target.openedGroupProfile)

        assertTrue(router.route("secondlife:///app/group/$groupId/chat"))
        assertEquals(groupId, target.openedGroupChat)

        assertTrue(router.route("secondlife:///app/parcel/$parcelId/about"))
        assertEquals(parcelId, target.openedParcelInfo)

        assertTrue(router.route("secondlife:///app/chat/7/ping%20sim"))
        assertEquals(7 to "ping sim", target.confirmChatCommand)

        assertTrue(router.route("https://events.secondlife.com/live", sourceLabel = "SL Events Bot"))
        assertEquals(
            Triple("https://events.secondlife.com/live", "events.secondlife.com", "SL Events Bot"),
            target.webCaution,
        )
    }

    @Test
    fun connectedRouterDispatchesExpandedAgentObjectInventoryExperienceRegionPlaceClassifiedEventAndUnsupportedActions() {
        val target = FakeRouteTarget(isConnected = true)
        val router = ViewerUriRouter(target)

        // Sensitive agent action verbs route through confirmation callback with sourceLabel
        val confirmationVerbs =
            listOf(
                "pay" to ViewerAgentVerb.PAY,
                "offerteleport" to ViewerAgentVerb.OFFER_TELEPORT,
                "requestfriend" to ViewerAgentVerb.REQUEST_FRIEND,
                "removefriend" to ViewerAgentVerb.REMOVE_FRIEND,
                "mute" to ViewerAgentVerb.MUTE,
                "unmute" to ViewerAgentVerb.UNMUTE,
            )
        for ((token, verb) in confirmationVerbs) {
            target.confirmAgentAction = null
            assertTrue(
                "Expected verb $token to route",
                router.route("secondlife:///app/agent/$agentId/$token", sourceLabel = "Local Chat"),
            )
            assertEquals(Triple(agentId, verb, "Local Chat"), target.confirmAgentAction)
        }

        // Inline name tokens and mention open profile
        val profileVerbs = listOf("mention", "completename", "legacyname", "displayname", "username")
        for (token in profileVerbs) {
            target.openedProfile = null
            assertTrue("Expected token $token to route", router.route("secondlife:///app/agent/$agentId/$token"))
            assertEquals(agentId, target.openedProfile)
        }

        // objectim opens object info sheet
        assertTrue(
            router.route(
                "secondlife:///app/objectim/$objectId?name=Aurora%20Vendor&owner=$agentId&slurl=Welcome%20Hub/100/200/35&groupowned=true",
                sourceLabel = "Object IM",
            ),
        )
        assertEquals(
            PendingObjectImInfo(
                objectId = objectId,
                name = "Aurora Vendor",
                ownerId = agentId,
                slurl = SlurlDestination("Welcome Hub", 100, 200, 35),
                rawSlurl = "Welcome Hub/100/200/35",
                groupOwned = true,
                sourceLabel = "Object IM",
            ),
            target.openedObjectIm,
        )

        // inventory/select
        assertTrue(router.route("secondlife:///app/inventory/$itemId/select"))
        assertEquals(itemId, target.selectedInventoryItem)

        // experience/profile
        assertTrue(router.route("secondlife:///app/experience/$experienceId/profile"))
        assertEquals(experienceId, target.openedExperienceProfile)

        // region/<name>
        target.openedWorldMap = null
        assertTrue(router.route("secondlife:///app/region/Welcome%20Hub"))
        assertEquals(SlurlDestination("Welcome Hub", 128, 128, 30), target.openedWorldMap)

        // place/<uuid>/about
        target.openedParcelInfo = null
        assertTrue(router.route("secondlife:///app/place/$parcelId/about"))
        assertEquals(parcelId, target.openedParcelInfo)

        // classified/<uuid>/about
        assertTrue(router.route("secondlife:///app/classified/$classifiedId/about"))
        assertEquals(classifiedId, target.openedClassified)

        // event/<id>/about
        assertTrue(router.route("secondlife:///app/event/98765/about"))
        assertEquals(98765L, target.openedEvent)

        // Unsupported /app/<command> falls back to notice callback
        assertTrue(router.route("secondlife:///app/futurefeature/123"))
        assertEquals("futurefeature", target.unsupportedCommand)

        // Explicitly excluded /group/<uuid>/join must NOT route
        target.openedGroupProfile = null
        target.openedGroupChat = null
        target.unsupportedCommand = null
        assertFalse(router.route("secondlife:///app/group/$groupId/join"))
        assertNull(target.openedGroupProfile)
        assertNull(target.openedGroupChat)
        assertNull(target.unsupportedCommand)
    }

    @Test
    fun disconnectedRouterBlocksExpandedSessionOnlyActionsAndAllowsRegionAndUnsupportedNotice() {
        val target = FakeRouteTarget(isConnected = false)
        val router = ViewerUriRouter(target)

        // Region SLURLs route to disconnected teleport prompt
        assertTrue(router.route("secondlife:///app/region/Welcome%20Hub"))
        assertEquals(SlurlDestination("Welcome Hub", 128, 128, 30) to null, target.disconnectedTeleport)

        // Session-only expanded actions are rejected when disconnected
        val sessionOnlyUris =
            listOf(
                "secondlife:///app/agent/$agentId/pay",
                "secondlife:///app/agent/$agentId/offerteleport",
                "secondlife:///app/agent/$agentId/requestfriend",
                "secondlife:///app/agent/$agentId/removefriend",
                "secondlife:///app/agent/$agentId/mute",
                "secondlife:///app/agent/$agentId/unmute",
                "secondlife:///app/agent/$agentId/completename",
                "secondlife:///app/objectim/$objectId?name=Vendor",
                "secondlife:///app/inventory/$itemId/select",
                "secondlife:///app/experience/$experienceId/profile",
                "secondlife:///app/place/$parcelId/about",
                "secondlife:///app/classified/$classifiedId/about",
                "secondlife:///app/event/98765/about",
            )
        for (uri in sessionOnlyUris) {
            assertFalse("Expected $uri to be rejected when disconnected", router.route(uri))
        }
        assertNull(target.confirmAgentAction)
        assertNull(target.openedProfile)
        assertNull(target.openedObjectIm)
        assertNull(target.selectedInventoryItem)
        assertNull(target.openedExperienceProfile)
        assertNull(target.openedParcelInfo)
        assertNull(target.openedClassified)
        assertNull(target.openedEvent)

        // Unsupported app command still notifies cleanly
        assertTrue(router.route("secondlife:///app/unknowncmd/foo"))
        assertEquals("unknowncmd", target.unsupportedCommand)
    }

    @Test
    fun disconnectedRouterMatchesSavedCustomGridAndRejectsSessionOnlyActions() {
        val customGrid =
            Grid(
                key = "custom_atlas",
                label = "Atlas OpenSim",
                loginUrl = "http://login.atlasgrid.example:8002/",
            )
        val target = FakeRouteTarget(isConnected = false, customGrids = listOf(customGrid))
        val router = ViewerUriRouter(target)

        assertTrue(router.route("hop://grid.atlasgrid.example:8002/Welcome/128/128/25"))
        assertEquals(
            SlurlDestination("Welcome", 128, 128, 25, gridHost = "grid.atlasgrid.example:8002") to "custom_atlas",
            target.disconnectedTeleport,
        )
        assertNull(target.confirmTeleport)
        assertNull(target.openedWorldMap)

        target.disconnectedTeleport = null
        assertTrue(router.route("secondlife:///app/worldmap/Sandbox/40/50/25"))
        assertEquals(
            SlurlDestination("Sandbox", 40, 50, 25) to null,
            target.disconnectedTeleport,
        )
        assertNull(target.confirmTeleport)
        assertNull(target.openedWorldMap)

        // Session-only app actions return false when disconnected
        assertFalse(router.route("secondlife:///app/agent/$agentId/about"))
        assertFalse(router.route("secondlife:///app/group/$groupId/about"))
        assertFalse(router.route("secondlife:///app/parcel/$parcelId/about"))
        assertFalse(router.route("secondlife:///app/chat/0/hello"))
        assertNull(target.openedProfile)
        assertNull(target.openedGroupProfile)
        assertNull(target.openedParcelInfo)
        assertNull(target.confirmChatCommand)
    }

    @Test
    fun rejectsMalformedUrisWithoutSideEffects() {
        val target = FakeRouteTarget(isConnected = true)
        val router = ViewerUriRouter(target)

        assertFalse(router.route(""))
        assertFalse(router.route("javascript:alert(1)"))
        assertFalse(router.route("secondlife:///app/agent/not-a-uuid/about"))
        assertFalse(router.route("secondlife:///app/group/$groupId/unknown"))
        assertFalse(router.route("secondlife:///app/chat/abc/hi"))
        assertTrue(target.breadcrumbs.isEmpty())
    }

    @Test
    fun routesLocalRegionPairingUriAndRejectsNonLanOrMcpPairingUris() {
        val target = FakeRouteTarget(isConnected = false)
        val router = ViewerUriRouter(target)

        val localRegionUri = PairingPayloadCodec.encodeLocalRegion(
            loginUrl = "http://192.168.1.42:9000/login",
            inviteCode = "48291037",
            label = "Studio LAN",
        )!!
        assertTrue(router.route(localRegionUri))
        assertEquals(
            PairingPayload.LocalRegion(
                loginUrl = "http://192.168.1.42:9000/login",
                inviteCode = "48291037",
                label = "Studio LAN",
            ),
            target.localRegionPairing,
        )

        // Loopback local-region URI must be rejected by PairingPayloadCodec
        assertFalse(router.route("linkpoint://pair/local-region?loginUrl=http%3A%2F%2F127.0.0.1%3A9000%2Flogin&inviteCode=48291037"))

        // MCP pairing URIs are for external clients, not viewer join
        val mcpUri = PairingPayloadCodec.encodeMcp("https://192.168.1.42:8443/mcp")!!
        assertFalse(router.route(mcpUri))
    }

    @Test
    fun routesValidRoutineTriggerUriAndRejectsMalformedRoutineUris() {
        val target = FakeRouteTarget(isConnected = true)
        val router = ViewerUriRouter(target)

        val validUri = PairingPayloadCodec.encodeRoutineTrigger("club_night_01")!!
        assertTrue(router.route(validUri))
        assertEquals(PairingPayload.RoutineTrigger("club_night_01") to TriggerSource.Uri, target.routineTrigger)

        assertTrue(router.route(validUri, triggerSource = TriggerSource.Qr(title = "Club Poster")))
        assertEquals(
            PairingPayload.RoutineTrigger("club_night_01") to TriggerSource.Qr(title = "Club Poster"),
            target.routineTrigger,
        )

        assertTrue(router.route(validUri, sourceLabel = "Partner Notice"))
        assertEquals(
            PairingPayload.RoutineTrigger("club_night_01") to TriggerSource.Custom("Partner Notice"),
            target.routineTrigger,
        )

        target.routineTrigger = null
        assertFalse(router.route("linkpoint://routine/club_night_01?extra=1"))
        assertFalse(router.route("linkpoint://routine/../escape"))
        assertFalse(router.route("linkpoint://routine/"))
        assertNull(target.routineTrigger)
    }

    @Test
    fun routesValidRoutineRecipeDeepLinkAndRejectsMalformedRecipeUris() {
        val target = FakeRouteTarget(isConnected = true)
        val router = ViewerUriRouter(target)

        val deepLink = AutomationStorageCodec.encodeRecipeDeepLink(BuiltInRoutines.BATTERY_SAVER)!!
        assertTrue(router.route(deepLink, triggerSource = TriggerSource.Qr(title = "Shared Recipe")))
        assertEquals(BuiltInRoutines.BATTERY_SAVER.name, target.routineRecipe?.routineName)

        target.routineRecipe = null
        assertFalse(router.route("linkpoint://routine-recipe?v=99&d=abc"))
        assertFalse(router.route("linkpoint://routine-recipe?v=1&d=not-valid-base64!!!"))
        assertNull(target.routineRecipe)
    }

    @Test
    fun routesResidentPassGroupInviteAndPaymentRequestWhenConnectedAndDisconnected() {
        val passUri = PairingPayloadCodec.encodeResidentPass(agentId, "Luna Resident")!!
        val groupUri = PairingPayloadCodec.encodeGroupInvite(groupId, "Builders Collective")!!
        val payUri = PairingPayloadCodec.encodePaymentRequest(agentId, 250, "Luna Resident", "Coffee tip")!!

        val connectedTarget = FakeRouteTarget(isConnected = true)
        val connectedRouter = ViewerUriRouter(connectedTarget)

        assertTrue(connectedRouter.route(passUri))
        assertEquals(PairingPayload.ResidentPass(agentId, "Luna Resident"), connectedTarget.residentPass)
        assertNull(connectedTarget.disconnectedPassOrPayment)

        assertTrue(connectedRouter.route(groupUri))
        assertEquals(PairingPayload.GroupInvite(groupId, "Builders Collective"), connectedTarget.groupInvite)
        assertNull(connectedTarget.disconnectedPassOrPayment)

        assertTrue(connectedRouter.route(payUri))
        assertEquals(
            PairingPayload.PaymentRequest(agentId, "Luna Resident", 250, "Coffee tip"),
            connectedTarget.paymentRequest,
        )
        assertNull(connectedTarget.disconnectedPassOrPayment)

        // Malformed pass/payment URIs must be rejected cleanly without side effects.
        assertFalse(connectedRouter.route("linkpoint://pass/resident/not-a-uuid"))
        assertFalse(connectedRouter.route("linkpoint://pay/resident/$agentId?amount=0"))
        assertFalse(connectedRouter.route("linkpoint://pay/resident/$agentId?amount=50&token=secret"))

        // Disconnected sessions must queue/prompt via onDisconnectedPassOrPayment rather than dropping silently.
        val disconnectedTarget = FakeRouteTarget(isConnected = false)
        val disconnectedRouter = ViewerUriRouter(disconnectedTarget)

        assertTrue(disconnectedRouter.route(passUri))
        assertEquals(PairingPayload.ResidentPass(agentId, "Luna Resident"), disconnectedTarget.disconnectedPassOrPayment)
        assertNull(disconnectedTarget.residentPass)

        assertTrue(disconnectedRouter.route(groupUri))
        assertEquals(PairingPayload.GroupInvite(groupId, "Builders Collective"), disconnectedTarget.disconnectedPassOrPayment)
        assertNull(disconnectedTarget.groupInvite)

        assertTrue(disconnectedRouter.route(payUri))
        assertEquals(
            PairingPayload.PaymentRequest(agentId, "Luna Resident", 250, "Coffee tip"),
            disconnectedTarget.disconnectedPassOrPayment,
        )
        assertNull(disconnectedTarget.paymentRequest)
    }

    @Test
    fun linkifiedMessageTextIsWiredIntoChatMiniFeedAndGroupNotices() {
        val root = KotlinPackageSourceLookup.findRepoRoot()
        val linkified =
            root.resolve(
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/LinkifiedMessageText.kt",
            ).readText()
        assertTrue(linkified.contains("LinkAnnotation.Clickable("))
        assertTrue(linkified.contains("remember(messageId, rawText) {"))

        listOf(
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ChatTranscriptList.kt",
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ConferenceConversation.kt",
        ).forEach { path ->
            assertTrue(
                "Expected $path to wire LinkifiedMessageText",
                root.resolve(path).readText().contains("LinkifiedMessageText("),
            )
        }

        val worldChatBar = KotlinPackageSourceLookup.readPackageSource("feature-social", "app.linkpoint.viewer.ui")
        assertTrue(worldChatBar.contains("LinkifiedMessageText("))

        val groupNoticeCard = KotlinPackageSourceLookup.readPackageSource("feature-social", "app.linkpoint.viewer.ui")
        assertTrue(groupNoticeCard.contains("LinkifiedMessageText("))
    }

    @Test
    fun viewerHostUriRouterTreatsConnectingAndReconnectingAsDisconnectedAndQueuesPasses() {
        assertFalse(isViewerUriRouterConnected(ConnectionState.DISCONNECTED))
        assertFalse(isViewerUriRouterConnected(ConnectionState.CONNECTING))
        assertFalse(isViewerUriRouterConnected(ConnectionState.RECONNECTING))
        assertFalse(isViewerUriRouterConnected(ConnectionState.LOGGING_OUT))
        assertTrue(isViewerUriRouterConnected(ConnectionState.CONNECTED))

        val passUri = PairingPayloadCodec.encodeResidentPass(agentId, "Luna Resident")!!
        val groupUri = PairingPayloadCodec.encodeGroupInvite(groupId, "Builders Collective")!!
        val payUri = PairingPayloadCodec.encodePaymentRequest(agentId, 120, "Spoofed Name", "Tip")!!

        for (state in listOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) {
            val target = FakeRouteTarget(isConnected = isViewerUriRouterConnected(state))
            val router = ViewerUriRouter(target)

            assertTrue(router.route(groupUri))
            assertEquals(PairingPayload.GroupInvite(groupId, "Builders Collective"), target.disconnectedPassOrPayment)
            assertNull(target.groupInvite)

            target.disconnectedPassOrPayment = null
            assertTrue(router.route(passUri))
            assertEquals(PairingPayload.ResidentPass(agentId, "Luna Resident"), target.disconnectedPassOrPayment)
            assertNull(target.residentPass)

            target.disconnectedPassOrPayment = null
            assertTrue(router.route(payUri))
            assertEquals(
                PairingPayload.PaymentRequest(agentId, "Spoofed Name", 120, "Tip"),
                target.disconnectedPassOrPayment,
            )
            assertNull(target.paymentRequest)
        }
    }

    @Test
    fun spatialPinAndPinPackSlurlsRouteBothConnectedAndOfflineWithSourceLabel() {
        val singlePin = app.linkpoint.core.scene.SpatialPin(
            gridScope = "agni",
            regionName = "Nautilus City",
            x = 142f,
            y = 112f,
            z = 26f,
            title = "Sunset Photo Spot",
            note = "Golden hour lens",
            category = app.linkpoint.core.scene.SpatialPinCategory.PHOTO_SPOT,
            color = app.linkpoint.core.scene.SpatialPinColor.CYAN,
        )
        val singleSlurl = app.linkpoint.core.tools.SlurlParser.buildSpatialPinSlurl(singlePin)

        for (connected in listOf(true, false)) {
            val target = FakeRouteTarget(isConnected = connected)
            val router = ViewerUriRouter(target)
            assertTrue(router.route(singleSlurl, sourceLabel = "Nearby Chat"))
            val routed = target.importedSpatialPins
            assertTrue(routed != null)
            assertEquals("Nearby Chat", routed!!.second)
            assertEquals(1, routed.first.pins.size)
            assertEquals("Sunset Photo Spot", routed.first.pins.single().title)
        }
    }

    @Test
    fun spatialPinImportCannotBeRetargetedToAnotherAccountGridOrAuthority() {
        val grid = Grid(key = "private", label = "Private", loginUrl = "https://example.org:8002/login")
        val pin = app.linkpoint.core.scene.SharedSpatialPinEntry(
            regionName = "Sandbox",
            x = 128f,
            y = 128f,
            z = 25f,
            title = "Note",
            gridHost = "example.org:8002",
        )
        val request = PendingSpatialPinImport(
            pins = listOf(pin),
            accountScope = "alice",
            gridScope = "private",
        )
        assertTrue(request.canImportInto("alice", "private", grid))
        assertFalse(request.canImportInto("bob", "private", grid))
        assertFalse(request.canImportInto(null, "private", grid))
        assertFalse(request.canImportInto("alice", "another", grid))
        assertFalse(
            request.copy(pins = listOf(pin.copy(gridHost = "example.org:9000"))).canImportInto("alice", "private", grid),
        )
        assertFalse(
            request.copy(pins = listOf(pin.copy(gridHost = "other.example.org"))).canImportInto("alice", "private", grid),
        )
        assertTrue(request.copy(pins = listOf(pin.copy(gridHost = null))).canImportInto("alice", "private", grid))
        assertFalse(request == PendingSpatialPinImport(listOf(pin), accountScope = "alice", gridScope = "private"))
    }
}
