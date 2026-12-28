package app.linkpoint.viewer.ui

import android.content.SharedPreferences
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadRlvaTrustedOwners
import app.linkpoint.viewer.data.rlvaOwnerVerificationMode
import app.linkpoint.viewer.data.saveRlvaTrustedOwners
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies that UI screens, renderers, and drawers wire RLVa enforcement gates
 * (`@showinv`, `@showworldmap`, `@tplure`, `@fartouch`, `@shownames`, `@showloc`,
 * `@setenv`, `@camdistmin`/`@camdistmax`, `@setsphere`) while keeping emergency
 * release controls in [RlvaAuditSheet] unobstructed.
 */
class RlvaUiGatesTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun `screens and drawers enforce rlva gates without hiding emergency release controls`() {
        val infoScreens = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("InventoryScreen must check canOpenInventory()", infoScreens.contains("canOpenInventory()"))
        assertTrue("InventoryScreen must render RlvaLockedScreenPlaceholder", infoScreens.contains("RlvaLockedScreenPlaceholder"))
        assertTrue("InventoryScreen must expose inventory_rlva_locked tag", infoScreens.contains("inventory_rlva_locked"))
        for ((surface, tag) in listOf(
            "GesturesScreen" to "gestures_rlva_locked",
            "GestureEditorLoaderDialog" to "gesture_editor_loader_rlva_locked",
            "GestureEditorDialog" to "gesture_editor_rlva_locked",
            "WorldGesturesSheet" to "world_gestures_rlva_locked",
            "Shared RLVa inventory guard" to "rememberRlvaInventoryLocked(",
        )) {
            assertTrue("$surface must enforce RLVa inventory lock ($tag)", infoScreens.contains(tag))
        }

        val systemDialogHost = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("OfferSheetContent must check canAcceptTeleportLure", systemDialogHost.contains("canAcceptTeleportLure("))
        assertTrue("OfferSheetContent must check canAcceptTeleportRequest", systemDialogHost.contains("canAcceptTeleportRequest("))
        assertTrue("OfferSheetContent must respect canShowNames()", systemDialogHost.contains("canShowNames()"))

        val mapScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("MapScreen must check canOpenWorldMap()", mapScreen.contains("canOpenWorldMap()"))
        assertTrue("MapScreen must render RlvaLockedScreenPlaceholder", mapScreen.contains("RlvaLockedScreenPlaceholder"))
        assertTrue("MapScreen must check canShowLocation()", mapScreen.contains("canShowLocation()"))

        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("WorldScreen quick-touch must check queryRlvaTouchReach(", worldScreen.contains("queryRlvaTouchReach("))
        assertTrue("WorldScreen quick-touch must check queryRlvaSitReach(", "queryRlvaSitReach(" in worldScreen)
        assertTrue("WorldScreen must check canAlwaysRun()", worldScreen.contains("canAlwaysRun()"))
        assertTrue("WorldScreen must check canTempRun()", worldScreen.contains("canTempRun()"))
        assertTrue("WorldScreen must check canSitGround()", worldScreen.contains("canSitGround()"))
        assertTrue("WorldScreen must render rlva_vision_sphere_overlay", worldScreen.contains("rlva_vision_sphere_overlay"))
        assertTrue("WorldScreen must observe rlvaVisionSphere", worldScreen.contains("rlvaVisionSphere"))

        val actionSheet = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("WorldActionSheet must check queryRlvaTouchReach(", actionSheet.contains("queryRlvaTouchReach("))
        assertTrue("WorldActionSheet must check queryRlvaSitReach(", actionSheet.contains("queryRlvaSitReach("))
        assertTrue("WorldActionSheet must check canShowNames()", actionSheet.contains("canShowNames()"))

        val phototools = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" +
            loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("PhototoolsDrawer must check canSetEnvironment()", phototools.contains("canSetEnvironment()"))
        assertTrue("PhototoolsDrawer must expose phototools_rlva_env_locked tag", phototools.contains("phototools_rlva_env_locked"))

        val peopleScreens = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("PeopleScreens must check canShowNames()", peopleScreens.contains("canShowNames()"))
        assertTrue("PeopleScreens must check canShowLocation()", peopleScreens.contains("canShowLocation()"))

        val root = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("Root must check canShowLocation()", root.contains("canShowLocation()"))

        val socialRlva = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("RlvaAuditSheet must surface canAlwaysRun()", socialRlva.contains("canAlwaysRun()"))
        assertTrue("RlvaAuditSheet must surface canTempRun()", socialRlva.contains("canTempRun()"))
        assertTrue("RlvaAuditSheet must surface canSitGround()", socialRlva.contains("canSitGround()"))
        assertTrue("RlvaAuditSheet must surface maxSitDistanceMeters()", socialRlva.contains("maxSitDistanceMeters()"))
        assertTrue("RlvaAuditSheet must surface canUnlockCamera()", "canUnlockCamera()" in socialRlva)
        assertTrue("RlvaAuditSheet must display Camera locked summary", "social_rlva_flag_camera_locked" in socialRlva)
        assertTrue("RlvaAuditSheet must always retain emergency clear chip", socialRlva.contains("rlva_emergency_clear"))
        assertTrue("RlvaAuditSheet must always retain disable RLVa chip", socialRlva.contains("rlva_disable_button"))

        val filamentRenderer = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue("WorldRenderer must apply RLVa min/max distance limits", filamentRenderer.contains("applyDistanceLimits("))
        assertTrue("WorldRenderer must propagate RLVa canUnlockCamera()", "canUnlockCamera()" in filamentRenderer)

        val glesRenderer = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue("GlesWorldRenderer must apply RLVa min/max distance limits", glesRenderer.contains("applyDistanceLimits("))
        assertTrue("GlesWorldRenderer must propagate RLVa canUnlockCamera()", "canUnlockCamera()" in glesRenderer)
    }

    @Test
    fun `more screens exposes rlva owner verification mode and trusted owners controls`() {
        val moreScreens = loadPackage("app", "app.linkpoint.viewer.ui")
        for ((label, tag) in listOf(
            "OWNER_ONLY selector chip" to "settings_rlva_mode_owner_only",
            "TRUSTED_OWNERS selector chip" to "settings_rlva_mode_trusted_owners",
            "ALLOW_ALL selector chip" to "settings_rlva_mode_allow_all",
            "trusted owner UUID input" to "settings_rlva_trusted_owner_input",
            "trusted owner add button" to "settings_rlva_trusted_owner_add",
        )) {
            assertTrue("MoreScreens must expose $label", moreScreens.contains(tag))
        }
    }

    @Test
    fun `prefs defaults rlva owner verification to owner only and persists mode and trusted owners`() {
        val map = LinkedHashMap<String, Any?>()
        val prefs = Prefs(
            object : SharedPreferences {
                override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
                override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
                override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
                override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
                override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
                override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
                override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
                override fun contains(key: String?): Boolean = map.containsKey(key)
                override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
                override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
                override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
                    private val pending = LinkedHashMap<String, Any?>()
                    private val removals = LinkedHashSet<String>()
                    private var clearAll = false
                    override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
                    override fun putStringSet(key: String?, values: MutableSet<String>?) = this
                    override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
                    override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
                    override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
                    override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
                    override fun remove(key: String?) = apply { if (key != null) removals += key }
                    override fun clear() = apply { clearAll = true }
                    override fun commit(): Boolean {
                        apply()
                        return true
                    }
                    override fun apply() {
                        if (clearAll) map.clear()
                        for (k in removals) map.remove(k)
                        for ((k, v) in pending) {
                            if (v == null) map.remove(k) else map[k] = v
                        }
                    }
                }
            },
        )

        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, prefs.rlvaOwnerVerificationMode)
        assertTrue(prefs.loadRlvaTrustedOwners().isEmpty())

        prefs.rlvaOwnerVerificationMode = RlvaOwnerVerificationMode.TRUSTED_OWNERS
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, prefs.rlvaOwnerVerificationMode)

        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()
        prefs.saveRlvaTrustedOwners(setOf(ownerA, ownerB, RlvaEngine.NULL_UUID))
        assertEquals(setOf(ownerA, ownerB), prefs.loadRlvaTrustedOwners())

        prefs.rlvaOwnerVerificationMode = RlvaOwnerVerificationMode.ALLOW_ALL
        assertEquals(RlvaOwnerVerificationMode.ALLOW_ALL, prefs.rlvaOwnerVerificationMode)
    }

    @Test
    fun `vision sphere overlay alpha and camera distance restore cleanly when rlva is cleared`() {
        val rlva = RlvaEngine(enabled = true)
        val rig = CameraRig()
        val objId = UUID.randomUUID()

        rlva.processCommand(
            objId,
            "Blindfold",
            "@camdistmin:1.5=n,camdistmax:3.0=n,camunlock=n,setsphere=n,setsphere_distmin:0.5=force,setsphere_distmax:3.0=force,setsphere_valuemax:0.9=force",
        )
        rig.focusOn(Vec3(10f, 10f, 20f))
        assertEquals(CameraMode.FOCUS, rig.mode)
        rig.applyDistanceLimits(
            minMeters = rlva.minCameraDistanceMeters(),
            maxMeters = rlva.maxCameraDistanceMeters(),
            allowCameraUnlock = rlva.canUnlockCamera(),
        )
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertFalse(rlva.canUnlockCamera())
        assertEquals(3.0f, rig.distance, 1e-3f)
        assertTrue(rlva.visionSphereState().active)
        assertTrue(rlva.visionSphereState().computeOverlayAlpha(rig.distance) > 0.8f)

        rlva.clearAll()
        rig.applyDistanceLimits(
            minMeters = rlva.minCameraDistanceMeters(),
            maxMeters = rlva.maxCameraDistanceMeters(),
            allowCameraUnlock = rlva.canUnlockCamera(),
        )
        assertTrue(rlva.canUnlockCamera())
        assertFalse(rlva.visionSphereState().active)
        assertEquals(0f, rlva.visionSphereState().computeOverlayAlpha(rig.distance), 1e-3f)
        rig.zoom(5.0f)
        assertEquals(8.0f, rig.distance, 1e-3f)
        rig.focusOn(Vec3(10f, 10f, 20f))
        assertEquals(CameraMode.FOCUS, rig.mode)
    }

    private class ReachLoopbackSim(
        val agent: UUID = UUID(0x7700_0001L, 1L),
        val startPos: Vec3 = Vec3(128f, 128f, 25f),
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }
        private val seq = AtomicInteger(0)
        private val running = AtomicBoolean(true)
        private val thread = Thread({
            val buf = ByteArray(4096)
            while (running.get()) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: Exception) {
                    continue
                }
                val from = dp.socketAddress as InetSocketAddress
                val pkt = PacketCodec.decode(dp.data, dp.length)
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val body = WireWriter()
                            .uuid(agent)
                            .uuid(UUID(0, 0))
                            .u64(0L)
                            .u32(0)
                            .vec3(startPos.x, startPos.y, startPos.z)
                            .vec3(1f, 0f, 0f)
                            .toByteArray()
                        send(from, Outgoing(Msg.AgentMovementComplete, body, reliable = true))
                    }

                    Msg.LogoutRequest -> {
                        val body = WireWriter()
                            .uuid(agent)
                            .uuid(UUID(0, 0))
                            .u8(0)
                            .toByteArray()
                        send(from, Outgoing(Msg.LogoutReply, body, reliable = true))
                    }
                }
            }
        }, "rlva-reach-sim").apply {
            isDaemon = true
            start()
        }

        private fun send(to: InetSocketAddress, msg: Outgoing) {
            val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
            val bytes = PacketCodec.encode(seq.incrementAndGet(), flags, msg.id, msg.body)
            socket.send(DatagramPacket(bytes, bytes.size, to))
        }

        override fun close() {
            running.set(false)
            socket.close()
            thread.join(500)
        }
    }

    @Test
    fun `centralized rlva reach queries separate third person orbit from alt-cam and exempt self-attachments`() = runBlocking {
        ReachLoopbackSim().use { sim ->
            val noHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ) = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ) = HttpResponse(404, ByteArray(0))
            }
            val scope = liveIoTestScope()
            val session = ViewerSession(noHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 19,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "",
                        firstName = "Rlva",
                        lastName = "Tester",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(UUID(0x8800_0001L, 1L), "Collar", "@fartouch=n,sittp=n")

                val selfAvatar = SimObject(
                    localId = 50L,
                    fullId = sim.agent,
                    pcode = PCode.AVATAR,
                    position = sim.startPos,
                )
                val nearChairId = UUID(0x8800_0002L, 1L)
                val nearChair = SimObject(
                    localId = 51L,
                    fullId = nearChairId,
                    position = Vec3(sim.startPos.x + 1.0f, sim.startPos.y, sim.startPos.z),
                )
                val farChairId = UUID(0x8800_0003L, 1L)
                val farChair = SimObject(
                    localId = 52L,
                    fullId = farChairId,
                    position = Vec3(sim.startPos.x + 10.0f, sim.startPos.y, sim.startPos.z),
                )
                val wornAttachment = SimObject(
                    localId = 53L,
                    fullId = UUID(0x8800_0004L, 1L),
                    parentId = selfAvatar.localId,
                    attachmentPoint = 1, // Chest
                    position = Vec3.ZERO,
                )
                val hudAttachment = SimObject(
                    localId = 54L,
                    fullId = UUID(0x8800_0005L, 1L),
                    parentId = selfAvatar.localId,
                    attachmentPoint = 35, // HUD Center
                    position = Vec3.ZERO,
                )
                for (obj in listOf(selfAvatar, nearChair, farChair, wornAttachment, hudAttachment)) {
                    session.scene.putForTest(obj)
                }

                // Default 3rd-person orbit camera sits 7.5 m behind avatar, but nearChair is 1.0 m from avatar.
                assertEquals(7.5f, CameraRig.DEFAULT_DISTANCE, 1e-3f)
                assertTrue(session.queryRlvaTouchReach(nearChair.localId, nearChair.position).allowed)
                assertTrue(session.queryRlvaSitReach(nearChairId).allowed)

                // Alt-cammed distant object (10.0 m from avatar) is blocked for both touch and sit.
                val farTouch = session.queryRlvaTouchReach(farChair.localId, farChair.position)
                assertTrue(farTouch.blockedByRlva)
                assertEquals(1.5f, farTouch.maxDistanceMeters ?: -1f, 1e-3f)
                val farSit = session.queryRlvaSitReach(farChairId)
                assertTrue(farSit.blockedByDistance)
                assertEquals(1.5f, farSit.maxDistanceMeters ?: -1f, 1e-3f)

                // Self-attached worn objects and HUDs remain touchable under @fartouch=n.
                val wornTouch = session.queryRlvaTouchReach(wornAttachment.localId, Vec3(200f, 200f, 25f))
                assertTrue(wornTouch.allowed)
                assertTrue(wornTouch.exemptAsHudOrSelfAttachment)
                val hudTouch = session.queryRlvaTouchReach(hudAttachment.localId, Vec3(200f, 200f, 25f))
                assertTrue(hudTouch.allowed)
                assertTrue(hudTouch.exemptAsHudOrSelfAttachment)

                // Quantized quarter-meter position suppresses sub-decimeter jitter and reacts to 0.25 m movement.
                assertEquals(
                    quantizePositionQuarterMeter(Vec3(128.05f, 128.02f, 25.01f)),
                    quantizePositionQuarterMeter(Vec3(128.19f, 128.12f, 25.10f)),
                )
                assertFalse(
                    quantizePositionQuarterMeter(Vec3(128.05f, 128f, 25f)) ==
                        quantizePositionQuarterMeter(Vec3(128.35f, 128f, 25f)),
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `rlva rez and share gates enforce restrictions and honor per-resident share exceptions`() {
        val controller = UUID.fromString("aaaa0000-0000-4000-8000-000000000099")
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val exemptRecipient = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val blockedRecipient = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val rootId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val folderId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val itemId = UUID.fromString("66666666-6666-4666-8666-666666666666")

        val engine = RlvaEngine(enabled = true)
        val _ = engine.processCommand(controller, "Collar", "@rez=n,share=n,share:$exemptRecipient=add")

        // Rez is blocked, global share still has an exempt resident, and per-recipient share distinguishes exempt vs blocked
        assertFalse(engine.canRez())
        assertTrue(engine.canShareWithAnyResident())
        assertTrue(engine.canShare(exemptRecipient))
        assertFalse(engine.canShare(blockedRecipient))

        val item = app.linkpoint.core.model.InventoryItem(
            id = itemId,
            parentId = folderId,
            name = "Gift Box",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = app.linkpoint.core.model.InventoryItem.PERM_COPY or app.linkpoint.core.model.InventoryItem.PERM_TRANSFER,
        )
        val state = app.linkpoint.core.model.InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to app.linkpoint.core.model.InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to app.linkpoint.core.model.InventoryFolder(folderId, rootId, "Gifts", -1, 1),
            ),
            items = mapOf(folderId to listOf(item)),
            loaded = setOf(rootId, folderId),
        )

        // Inventory action sheet keeps Share enabled when an exception exists, while Rez stays disabled
        val capsWithException = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(item),
            rlvaAllowsRez = engine.canRez(),
            rlvaAllowsShare = engine.canShareWithAnyResident(),
        )
        assertFalse(capsWithException.canRez)
        assertTrue(capsWithException.canShare)

        // Share picker allows exempt recipient and blocks non-exempt recipient
        assertTrue(
            InventorySharePickerLogic.canOpenForRecipient(
                isConnected = true,
                selfId = selfId,
                recipientId = exemptRecipient,
                rlvaAllowsShare = engine.canShare(exemptRecipient),
            ),
        )
        assertFalse(
            InventorySharePickerLogic.canOpenForRecipient(
                isConnected = true,
                selfId = selfId,
                recipientId = blockedRecipient,
                rlvaAllowsShare = engine.canShare(blockedRecipient),
            ),
        )

        // Chat drag-and-drop honors per-recipient @share:<uuid>=add exception
        val payload = InventoryDragPayload(
            itemId = item.id,
            name = item.name,
            assetType = item.assetType,
        )
        val exemptDrop = CockpitDropRouter.resolveChatDropAction(
            payload = payload,
            inv = state,
            isConnected = true,
            activeImRecipient = exemptRecipient to "Exempt Friend",
            selfId = selfId,
            rlvaEnabled = true,
            rlvaAllowsShare = engine.canShare(exemptRecipient),
        )
        assertTrue("Expected exempt recipient drop to be allowed, got $exemptDrop", exemptDrop is ChatDropAction.ShareItemWithImRecipient)

        val blockedDrop = CockpitDropRouter.resolveChatDropAction(
            payload = payload,
            inv = state,
            isConnected = true,
            activeImRecipient = blockedRecipient to "Blocked Friend",
            selfId = selfId,
            rlvaEnabled = true,
            rlvaAllowsShare = engine.canShare(blockedRecipient),
        )
        assertTrue("Expected non-exempt recipient drop to be rejected, got $blockedDrop", blockedDrop is ChatDropAction.Rejected)
        assertEquals(CockpitDropRouter.RLVA_SHARE_RESTRICTED_REASON, (blockedDrop as ChatDropAction.Rejected).reason)

        // Group notice attachments broadcast to all members, so per-resident @share:<uuid>=add never unlocks them.
        assertFalse(engine.canShare())
        val groupNoticeErr = InventoryActionLogic.groupNoticeAttachmentValidationError(
            state = state,
            item = item,
            rlvaAllowsShare = engine.canShare(),
        )
        assertEquals("Sharing inventory is blocked by RLVa restrictions.", groupNoticeErr)
        val groupNoticeEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(
            state = state,
            item = item,
            rlvaAllowsShare = engine.canShare(),
        )
        assertFalse(groupNoticeEval.canAttach)
        assertEquals("Sharing inventory is blocked by RLVa restrictions.", groupNoticeEval.blockedReason)
    }

    @Test
    fun `showinv restriction blocks inventory independently of share exceptions and clears cleanly`() {
        val controller = UUID.fromString("bbbb0000-0000-4000-8000-000000000042")
        val exemptRecipient = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val engine = RlvaEngine(enabled = true)

        assertTrue(engine.canOpenInventory())
        assertTrue(engine.canShare(exemptRecipient))

        // @showinv=n with @share=n inactive still blocks inventory opening.
        val _ = engine.processCommand(controller, "Restraint", "@showinv=n")
        assertFalse(engine.canOpenInventory())
        assertTrue(engine.canShare(exemptRecipient))

        // Adding a per-resident @share:<uuid>=add exception does not bypass @showinv=n.
        val _ = engine.processCommand(controller, "Restraint", "@share=n,share:$exemptRecipient=add")
        assertFalse(engine.canOpenInventory())
        assertTrue(engine.canShare(exemptRecipient))

        // Emergency clear restores both inventory access and share access.
        engine.clearAll()
        assertTrue(engine.canOpenInventory())
        assertTrue(engine.canShare(exemptRecipient))

        // Re-applying @showinv=n and disabling RLVa restores inventory access.
        val _ = engine.processCommand(controller, "Restraint", "@showinv=n")
        assertFalse(engine.canOpenInventory())
        engine.enabled = false
        assertTrue(engine.canOpenInventory())
    }

    @Test
    fun `radial pie sit slice disables with locked state when seated or parented under unsit restriction`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val noHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(404, ByteArray(0))
        }
        val session = ViewerSession(noHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val selfId = UUID(0x9900_0001L, 1L)
            val chairId = UUID(0x9900_0002L, 2L)
            val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentField.isAccessible = true
            agentField.set(session, selfId)

            session.scene.putForTest(
                SimObject(
                    localId = 700L,
                    fullId = selfId,
                    pcode = PCode.AVATAR,
                    parentId = 701L,
                    position = Vec3(128f, 128f, 25f),
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = 702L,
                    fullId = chairId,
                    position = Vec3(129f, 128f, 25f),
                ),
            )

            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(UUID(0x9900_0003L, 3L), "Collar", "@unsit=n")

            val sitReach = session.queryRlvaSitReach(chairId, rlvaEnabled = true)
            assertFalse(sitReach.allowed)
            assertTrue(sitReach.blockedByUnsitRestriction)

            val lockedSlices = resolveRadialPieSlices(
                isAvatar = false,
                hasTargetId = true,
                isSelfAvatar = false,
                hasOwnerProfileId = true,
                canPerformWorldInventoryActions = true,
                isMuted = false,
                touchBlockedByRlva = false,
                sitBlockedByRlva = sitReach.blockedByRlva,
                sitRlvaBlockedState = "Stand blocked by RLVa",
            )
            val lockedSitSlice = lockedSlices.first { it.action == RadialPieAction.SIT }
            assertFalse(lockedSitSlice.enabled)
            assertEquals("Stand blocked by RLVa", lockedSitSlice.stateDescription)

            val unlockedReach = session.queryRlvaSitReach(chairId, rlvaEnabled = false)
            assertTrue(unlockedReach.allowed)
            val unlockedSlices = resolveRadialPieSlices(
                isAvatar = false,
                hasTargetId = true,
                isSelfAvatar = false,
                hasOwnerProfileId = true,
                canPerformWorldInventoryActions = true,
                isMuted = false,
                touchBlockedByRlva = false,
                sitBlockedByRlva = unlockedReach.blockedByRlva,
                sitRlvaBlockedState = "Stand blocked by RLVa",
            )
            val unlockedSitSlice = unlockedSlices.first { it.action == RadialPieAction.SIT }
            assertTrue(unlockedSitSlice.enabled)
            assertEquals(null, unlockedSitSlice.stateDescription)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `radial pie sit slice disables with unsit locked state when queryRlvaSitReach is blocked by unsit restriction`() {
        val reach = ViewerSession.RlvaSitReach(
            allowed = false,
            blockedByUnsitRestriction = true,
        )
        assertTrue(reach.blockedByRlva)

        val lockedSlices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = reach.blockedByRlva,
            sitRlvaBlockedState = "Stand blocked by RLVa",
        )
        val lockedSit = lockedSlices.first { it.action == RadialPieAction.SIT }
        assertFalse("RadialPieAction.SIT must be disabled when seated under @unsit=n", lockedSit.enabled)
        assertEquals("Stand blocked by RLVa", lockedSit.stateDescription)

        val unlockedSlices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        val unlockedSit = unlockedSlices.first { it.action == RadialPieAction.SIT }
        assertTrue("RadialPieAction.SIT must be enabled when not blocked", unlockedSit.enabled)
        assertEquals(null, unlockedSit.stateDescription)
    }

    @Test
    fun `offer and notification sender redaction masks resident offers preserves task offers and keeps blank fallback`() {
        val residentId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        val residentOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Alice Resident",
            text = "Gift Box",
            fromId = residentId,
            isTaskOffer = false,
        )
        val blankResidentOffer = residentOffer.copy(fromName = "   ")
        val taskOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Prize Vendor",
            text = "Voucher",
            fromId = objectId,
            isTaskOffer = true,
        )

        assertEquals("A resident", resolveOfferDisplaySender(residentOffer, hideNames = true, anonymousResidentLabel = "A resident"))
        assertEquals("Alice Resident", resolveOfferDisplaySender(residentOffer, hideNames = false, anonymousResidentLabel = "A resident"))
        assertEquals("—", resolveOfferDisplaySender(blankResidentOffer, hideNames = false, anonymousResidentLabel = "A resident"))
        assertEquals("Prize Vendor", resolveOfferDisplaySender(taskOffer, hideNames = true, anonymousResidentLabel = "A resident"))

        val baseRecord = NotificationRecord(
            id = "n1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Offer",
            subtitle = "Bob Resident",
            timestampMs = 1_000L,
            senderIsObject = false,
            offerSubtype = NotificationOfferSubtype.INVENTORY,
        )
        for (subtype in listOf(
            NotificationOfferSubtype.INVENTORY,
            NotificationOfferSubtype.LURE,
            NotificationOfferSubtype.TELEPORT_REQUEST,
            NotificationOfferSubtype.FRIEND,
        )) {
            val record = baseRecord.copy(offerSubtype = subtype)
            assertEquals("A resident", resolveNotificationCardSubtitle(record, hideNames = true, anonymousResidentLabel = "A resident"))
            assertEquals("Bob Resident", resolveNotificationCardSubtitle(record, hideNames = false, anonymousResidentLabel = "A resident"))
        }

        val taskRecord = baseRecord.copy(subtitle = "Giver Prim", senderIsObject = true)
        assertEquals("Giver Prim", resolveNotificationCardSubtitle(taskRecord, hideNames = true, anonymousResidentLabel = "A resident"))

        val groupRecord = baseRecord.copy(subtitle = "Builders Guild", offerSubtype = NotificationOfferSubtype.GROUP_INVITATION)
        assertEquals("Builders Guild", resolveNotificationCardSubtitle(groupRecord, hideNames = true, anonymousResidentLabel = "A resident"))

        val confRecord = baseRecord.copy(subtitle = "Event Sync", offerSubtype = NotificationOfferSubtype.CONFERENCE_INVITATION)
        assertEquals("Event Sync", resolveNotificationCardSubtitle(confRecord, hideNames = true, anonymousResidentLabel = "A resident"))

        val blankSubtitleRecord = baseRecord.copy(subtitle = "")
        assertEquals("", resolveNotificationCardSubtitle(blankSubtitleRecord, hideNames = true, anonymousResidentLabel = "A resident"))
    }

    @Test
    fun `teleport request offer ui gate respects tprequest restrictions exceptions and linden exemption`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val otherObjId = UUID.randomUUID()
        val residentId = UUID.randomUUID()
        val lindenId = UUID.randomUUID()

        val residentRequest = PendingOffer.TeleportRequest(
            id = UUID.randomUUID(),
            fromName = "Alice Resident",
            text = "TP me please",
            fromId = residentId,
        )
        val lindenRequest = PendingOffer.TeleportRequest(
            id = UUID.randomUUID(),
            fromName = "Support Linden",
            text = "Staff TP request",
            fromId = lindenId,
        )
        val lureOffer = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Alice Resident",
            text = "Join me",
            fromAgentId = residentId,
        )

        // Unrestricted initially.
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = residentRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))

        // Active @tprequest=n blocks regular resident requests, respects rlvaEnabled=false, exempts Linden staff, and ignores non-TeleportRequest offers.
        val _ = rlva.processCommand(collarId, "Collar", "@tprequest=n")
        assertTrue(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = residentRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = false, offer = residentRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = lindenRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = lureOffer, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))

        // Per-sender exception unblocks the resident request.
        val _ = rlva.processCommand(collarId, "Collar", "@tprequest:$residentId=add")
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = residentRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))

        // Under @tprequest_sec=n, cross-object exception does not unblock; same-object exception unblocks.
        rlva.clearAll()
        val _ = rlva.processCommand(collarId, "Collar", "@tprequest_sec=n")
        val _ = rlva.processCommand(otherObjId, "Other", "@tprequest:$residentId=add")
        assertTrue(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = residentRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = lindenRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))

        val _ = rlva.processCommand(collarId, "Collar", "@accepttprequest:$residentId=add")
        assertFalse(isTeleportRequestBlockedByRlva(rlvaEnabled = true, offer = residentRequest, canAcceptTeleportRequest = rlva::canAcceptTeleportRequest))
    }
}
