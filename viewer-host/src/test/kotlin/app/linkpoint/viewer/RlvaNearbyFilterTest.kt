package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.wear.WearCompanionDataMapCodec
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionPublisher
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.wear.WearableAvailabilityChecker
import app.linkpoint.viewer.wear.WearableDataGateway
import app.linkpoint.viewer.wear.executeRemoteWearOutfit
import app.linkpoint.viewer.wear.handleWearRunQuickRoutine
import app.linkpoint.viewer.wear.handleWearSavedOutfit
import com.google.android.gms.wearable.DataMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaNearbyFilterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = ArrayList<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun newHost(
        name: String,
        scopeDispatcher: CoroutineDispatcher? = null,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_nearby_filter_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val host = if (scopeDispatcher != null) {
            ViewerHost(app, Prefs(sp), scopeDispatcher = scopeDispatcher)
        } else {
            ViewerHost(app, Prefs(sp))
        }
        val _ = createdHosts.add(host)
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun emitRadarPresenceEvent(session: ViewerSession, event: RadarPresenceEvent) {
        val (owner, field) = ViewerSession::class.java.declaredFields
            .filter { it.name.endsWith("State") }
            .firstNotNullOf { delegateField ->
                delegateField.isAccessible = true
                val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                try {
                    delegate to delegate.javaClass.getDeclaredField("_radarPresenceEvents")
                } catch (_: NoSuchFieldException) {
                    null
                }
            }
        field.isAccessible = true
        val flow = field.get(owner) as MutableSharedFlow<RadarPresenceEvent>
        assertTrue(flow.tryEmit(event))
    }

    @Suppress("UNCHECKED_CAST")
    private fun routerRadarPredicate(
        router: ForegroundAlertRouter,
        fieldName: String,
    ): (RadarPresenceEvent) -> Boolean {
        val field = ForegroundAlertRouter::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(router) as (RadarPresenceEvent) -> Boolean
    }

    private fun applyRlvaCommand(host: ViewerHost, objectId: UUID, command: String) {
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(objectId, "RlvaCollar", command)
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    private fun sampleNearby(): List<NearbyAvatar> = listOf(
        NearbyAvatar(
            id = UUID(0L, 1001L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        ),
        NearbyAvatar(
            id = UUID(0L, 1002L),
            name = "Bob Resident",
            x = 140,
            y = 128,
            z = 25,
            distance = 12.0,
        ),
    )

    @Test
    fun hidesVisibleNearbyWhenShowNearbyRestrictedAndRestoresOnLiftWithoutMutatingRaw() = runTest {
        val rlva = RlvaEngine(enabled = true)
        val nearby = sampleNearby()
        val rawNearby = MutableStateFlow(nearby)
        val rlvaEnabled = MutableStateFlow(true)
        val rlvaRestrictions = MutableStateFlow(rlva.activeRestrictions())
        val filter = RlvaNearbyFilter(
            rawNearby = rawNearby,
            rlvaEnabled = rlvaEnabled,
            rlvaRestrictions = rlvaRestrictions,
            canShowNearbyProvider = { rlva.canShowNearby() },
        )

        assertTrue(filter.canShowNearby.value)
        assertEquals(nearby, filter.visibleNearby.value)
        assertTrue(filter.canShowNearby.first())
        assertEquals(nearby, filter.visibleNearby.first())

        val collarId = UUID.randomUUID()
        val _ = rlva.processCommand(collarId, "Collar", "@shownearby=n")
        rlvaRestrictions.value = rlva.activeRestrictions()

        assertFalse(filter.canShowNearby.value)
        assertTrue(filter.visibleNearby.value.isEmpty())
        assertFalse(filter.canShowNearby.first())
        assertTrue(filter.visibleNearby.first().isEmpty())
        // Raw nearby flow must remain untouched for protocol/render/name resolution.
        assertEquals(nearby, rawNearby.value)

        // Disabling RLVa bypasses active locks immediately.
        rlvaEnabled.value = false
        assertTrue(filter.canShowNearby.value)
        assertEquals(nearby, filter.visibleNearby.value)

        // Re-enabling RLVa re-applies @shownearby=n.
        rlvaEnabled.value = true
        assertFalse(filter.canShowNearby.value)
        assertTrue(filter.visibleNearby.value.isEmpty())

        // Lifting @shownearby=y restores live nearby avatars.
        val _ = rlva.processCommand(collarId, "Collar", "@shownearby=y")
        rlvaRestrictions.value = rlva.activeRestrictions()
        assertTrue(filter.canShowNearby.value)
        assertEquals(nearby, filter.visibleNearby.value)
        assertTrue(filter.canShowNearby.first())
        assertEquals(nearby, filter.visibleNearby.first())
    }

    @Test
    fun pureFilterRespectsRlvaEnabledAndShowNearbyRestriction() {
        val engine = RlvaEngine()
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        engine.enabled = true
        val _ = engine.processCommand(collarId, "Collar", "@shownearby=n")

        assertTrue(RlvaNearbyFilter.canShowNearby(rlvaEnabled = false, rlva = engine))
        assertEquals(nearby, RlvaNearbyFilter.filter(nearby, rlvaEnabled = false, rlva = engine))

        assertFalse(RlvaNearbyFilter.canShowNearby(rlvaEnabled = true, rlva = engine))
        assertTrue(RlvaNearbyFilter.filter(nearby, rlvaEnabled = true, rlva = engine).isEmpty())

        val _ = engine.processCommand(collarId, "Collar", "@shownearby=y")
        assertTrue(RlvaNearbyFilter.canShowNearby(rlvaEnabled = true, rlva = engine))
        assertEquals(nearby, RlvaNearbyFilter.filter(nearby, rlvaEnabled = true, rlva = engine))
    }

    @Test
    fun hostVisibleNearbyAndCanShowNearbyReactToRestrictionToggleWithoutMutatingRawSessionNearby() {
        val host = newHost("reactive_policy")
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        setSessionFlow(host.session, "_nearby", nearby)
        assertTrue(host.canShowNearby.value)
        assertEquals(nearby, host.visibleNearby.value)

        applyRlvaCommand(host, collarId, "@shownearby=n")

        assertFalse(host.canShowNearby.value)
        assertTrue(host.visibleNearby.value.isEmpty())
        assertEquals(nearby, host.session.nearby.value)

        applyRlvaCommand(host, collarId, "@shownearby=y")

        assertTrue(host.canShowNearby.value)
        assertEquals(nearby, host.visibleNearby.value)
        assertEquals(nearby, host.session.nearby.value)
    }

    @Test
    fun mcpNearbyAndSocialSummaryJsonRedactNearbyUnderShowNearbyAndRestoreOnLift() {
        val host = newHost("mcp_redaction")
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(host.session, "_nearby", nearby)

        val unrestrictedNearby = Json.parseToJsonElement(host.mcpBridge.buildNearbyAvatarsJson()).jsonObject
        assertEquals(2, unrestrictedNearby["count"]?.jsonPrimitive?.int)
        assertEquals(2, unrestrictedNearby["avatars"]?.jsonArray?.size)
        val unrestrictedSummary = Json.parseToJsonElement(host.mcpBridge.buildSocialSummaryJson()).jsonObject
        assertEquals(2, unrestrictedSummary["nearbyAvatarCount"]?.jsonPrimitive?.int)

        applyRlvaCommand(host, collarId, "@shownearby=n")

        val restrictedNearby = Json.parseToJsonElement(host.mcpBridge.buildNearbyAvatarsJson()).jsonObject
        assertEquals(0, restrictedNearby["count"]?.jsonPrimitive?.int)
        assertEquals(0, restrictedNearby["avatars"]?.jsonArray?.size)
        val restrictedSummary = Json.parseToJsonElement(host.mcpBridge.buildSocialSummaryJson()).jsonObject
        assertEquals(0, restrictedSummary["nearbyAvatarCount"]?.jsonPrimitive?.int)

        applyRlvaCommand(host, collarId, "@shownearby=y")

        val restoredNearby = Json.parseToJsonElement(host.mcpBridge.buildNearbyAvatarsJson()).jsonObject
        assertEquals(2, restoredNearby["count"]?.jsonPrimitive?.int)
        assertEquals(2, restoredNearby["avatars"]?.jsonArray?.size)
        val restoredSummary = Json.parseToJsonElement(host.mcpBridge.buildSocialSummaryJson()).jsonObject
        assertEquals(2, restoredSummary["nearbyAvatarCount"]?.jsonPrimitive?.int)
    }

    @Test
    fun wearCompanionPrivacyPolicyAndRadarMapperRedactNearbyUnderShowNearby() {
        val host = newHost("wear_redaction")
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        val restrictedPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = true,
            canShowLocation = true,
            canShowNearby = false,
        )
        assertTrue(restrictedPolicy.hideNearby)
        assertFalse(restrictedPolicy.hideNames)
        assertFalse(restrictedPolicy.hideLocation)

        val restrictedSnap = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            privacyPolicy = restrictedPolicy,
        )
        assertTrue(restrictedSnap.connected)
        assertEquals(0, restrictedSnap.totalCount)
        assertTrue(restrictedSnap.avatars.isEmpty())

        applyRlvaCommand(host, collarId, "@shownearby=n")
        assertTrue(host.currentWearCompanionPrivacyPolicy().hideNearby)

        applyRlvaCommand(host, collarId, "@shownearby=y")
        assertFalse(host.currentWearCompanionPrivacyPolicy().hideNearby)

        val restoredSnap = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            privacyPolicy = host.currentWearCompanionPrivacyPolicy(),
        )
        assertTrue(restoredSnap.connected)
        assertEquals(2, restoredSnap.totalCount)
        assertEquals(2, restoredSnap.avatars.size)
    }

    @Test
    fun wearOutfitAndInventoryRoutinesFailClosedUnderShowInvAndAllowNonInventoryRoutines() = runTest {
        val host = newHost("wear_showinv")
        val app = ApplicationProvider.getApplicationContext<Application>()
        val collarId = UUID.randomUUID()
        val outfitId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val wearRoutine = QuickRoutine(
            id = "custom_wear_routine",
            name = "Swap Jacket",
            summary = "Equip jacket from inventory",
            icon = QuickRoutineIcon.CHECKROOM,
            steps = listOf(
                QuickRoutineStep(
                    label = "Wear Jacket",
                    toolName = "wear_or_detach_inventory",
                    arguments = buildJsonObject {
                        put("action", "wear_item")
                        put("query", "Jacket")
                    },
                ),
            ),
            isBuiltIn = false,
        )
        val summaryRoutine = QuickRoutine(
            id = "custom_inv_summary_routine",
            name = "Check Inventory",
            summary = "Search inventory summary",
            icon = QuickRoutineIcon.CHECKROOM,
            steps = listOf(
                QuickRoutineStep(
                    label = "Inventory Summary",
                    toolName = "get_inventory_summary",
                    arguments = buildJsonObject { put("query", "Jacket") },
                ),
            ),
            isBuiltIn = false,
        )
        host.saveCustomRoutine(wearRoutine)
        host.saveCustomRoutine(summaryRoutine)

        // The host wear collector publishes from its own scope when the privacy
        // policy changes, so gateway callbacks arrive off the test thread.
        val dispatched = Collections.synchronizedList(mutableListOf<Pair<String, DataMap>>())
        val dispatchedVersion = MutableStateFlow(0)
        try {
            WearPresencePublisher.resetForTesting()
            WearCompanionPublisher.resetForTesting()
            WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
            WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
                dispatched += path to dataMap
                dispatchedVersion.update { it + 1 }
            }
            WearPresencePublisher.markWatchConnected()

            applyRlvaCommand(host, collarId, "@showinv=n")
            assertTrue(host.currentWearCompanionPrivacyPolicy().hideInventory)

            // 1. handleWearSavedOutfit must reject and republish empty outfits.
            val beforeHandler = synchronized(dispatched) { dispatched.size }
            var outfitCallbackCalled = false
            val outfitHandled = handleWearSavedOutfit(
                context = app,
                host = host,
                folderId = outfitId.toString(),
                replace = true,
                onTriggerWearOutfit = { _, _ -> outfitCallbackCalled = true },
            )
            assertFalse(outfitHandled)
            assertFalse(outfitCallbackCalled)
            val _ = dispatchedVersion.awaitState(
                timeoutMs = 3_000L,
                what = "handler republishes empty outfits",
            ) {
                synchronized(dispatched) {
                    dispatched.drop(beforeHandler)
                        .any { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
                }
            }
            // Applying @showinv=n makes the host wear collector proactively
            // republish redacted (empty) outfits when the privacy policy
            // changes, and the handler republishes again on rejection, so the
            // exact count is timing-dependent. Every publish must be the
            // empty, no-active-outfit snapshot: fail closed. A disconnected
            // EMPTY publish (e.g. a still-draining collector from a previous
            // host publishing into this static gateway) is also fail-closed,
            // so `connected` is asserted only on the handler's own publish
            // below, not on every publish in the window.
            val publishedFromHandler = synchronized(dispatched) {
                dispatched.filter { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
            assertTrue(publishedFromHandler.isNotEmpty())
            for ((_, dataMap) in publishedFromHandler) {
                val emptySnapFromHandler = WearCompanionDataMapCodec.outfitsFromDataMap(dataMap)
                assertNull(emptySnapFromHandler.activeOutfitId)
                assertNull(emptySnapFromHandler.activeOutfitTitle)
                assertTrue(emptySnapFromHandler.outfits.isEmpty())
            }
            val handlerPublish = synchronized(dispatched) {
                dispatched.drop(beforeHandler)
                    .last { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
            assertTrue(WearCompanionDataMapCodec.outfitsFromDataMap(handlerPublish.second).connected)

            // 2. executeRemoteWearOutfit (triggerRemoteWearOutfit path) must reject and republish empty outfits.
            val beforeRemote = synchronized(dispatched) { dispatched.size }
            var remoteWearCalled = false
            val remoteExecuted = executeRemoteWearOutfit(
                context = app,
                host = host,
                folderId = outfitId,
                replace = true,
                wearOutfit = { _, _ ->
                    remoteWearCalled = true
                    OutfitActionResult.Success()
                },
            )
            assertFalse(remoteExecuted)
            assertFalse(remoteWearCalled)
            val _ = dispatchedVersion.awaitState(
                timeoutMs = 3_000L,
                what = "remote wear outfit republishes empty outfits",
            ) {
                synchronized(dispatched) {
                    dispatched.drop(beforeRemote)
                        .any { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
                }
            }
            // As above, a late collector republish may join the handler's own
            // republish; every published snapshot must stay empty/redacted,
            // and `connected` is scoped to this handler's own (last new)
            // publish rather than every static-gateway publish in the window.
            val publishedFromRemote = synchronized(dispatched) {
                dispatched.filter { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
            assertTrue(publishedFromRemote.isNotEmpty())
            for ((_, dataMap) in publishedFromRemote) {
                val emptySnapFromRemote = WearCompanionDataMapCodec.outfitsFromDataMap(dataMap)
                assertNull(emptySnapFromRemote.activeOutfitId)
                assertNull(emptySnapFromRemote.activeOutfitTitle)
                assertTrue(emptySnapFromRemote.outfits.isEmpty())
            }
            val remotePublish = synchronized(dispatched) {
                dispatched.drop(beforeRemote)
                    .last { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
            assertTrue(WearCompanionDataMapCodec.outfitsFromDataMap(remotePublish.second).connected)

            // 3. handleWearRunQuickRoutine must block inventory-touching routines but allow non-inventory routines.
            val startedRoutineIds = mutableListOf<String>()
            assertFalse(
                handleWearRunQuickRoutine(
                    context = app,
                    host = host,
                    routineId = wearRoutine.id,
                    startRoutine = {
                        val _ = startedRoutineIds.add(it.id)
                        true
                    },
                ),
            )
            assertFalse(
                handleWearRunQuickRoutine(
                    context = app,
                    host = host,
                    routineId = summaryRoutine.id,
                    startRoutine = {
                        val _ = startedRoutineIds.add(it.id)
                        true
                    },
                ),
            )
            assertTrue(
                handleWearRunQuickRoutine(
                    context = app,
                    host = host,
                    routineId = BuiltInRoutines.PRIVACY_SHIELD.id,
                    startRoutine = {
                        val _ = startedRoutineIds.add(it.id)
                        true
                    },
                ),
            )
            assertEquals(listOf(BuiltInRoutines.PRIVACY_SHIELD.id), startedRoutineIds)

            // 4. MCP wearOrDetachInventory bridge rejects under @showinv=n.
            val mcpBlocked = host.mcpBridge.wearOrDetachInventory(
                buildJsonObject {
                    put("action", "wear_outfit")
                    put("folderUuid", outfitId.toString())
                },
            )
            assertTrue(mcpBlocked.isError)
            assertEquals("Inventory access is blocked by active RLVa @showinv restriction.", mcpBlocked.text)

            // 5. Disabling RLVa treats inventory access as allowed even with @showinv=n still recorded.
            host.setRlvaEnabled(false)
            assertFalse(host.currentWearCompanionPrivacyPolicy().hideInventory)
            assertTrue(
                handleWearSavedOutfit(
                    context = app,
                    host = host,
                    folderId = outfitId.toString(),
                    replace = true,
                    onTriggerWearOutfit = { _, _ -> outfitCallbackCalled = true },
                ),
            )
            assertTrue(outfitCallbackCalled)
            assertTrue(
                handleWearRunQuickRoutine(
                    context = app,
                    host = host,
                    routineId = wearRoutine.id,
                    startRoutine = {
                        val _ = startedRoutineIds.add(it.id)
                        true
                    },
                ),
            )
            assertTrue(wearRoutine.id in startedRoutineIds)

            // 6. Re-enabling RLVa and lifting @showinv=y restores access cleanly.
            applyRlvaCommand(host, collarId, "@showinv=y")
            assertFalse(host.currentWearCompanionPrivacyPolicy().hideInventory)
            assertTrue(
                executeRemoteWearOutfit(
                    context = app,
                    host = host,
                    folderId = outfitId,
                    replace = false,
                    wearOutfit = { _, _ ->
                        remoteWearCalled = true
                        OutfitActionResult.Success()
                    },
                ),
            )
            assertTrue(remoteWearCalled)
        } finally {
            WearCompanionPublisher.resetForTesting()
            WearPresencePublisher.resetForTesting()
        }
    }

    @Test
    fun radarPresenceAlertsAreSuppressedAcrossAllFiveChannelsUnderShowNearbyAndResumeOnLift() = runTest {
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        val host = newHost("radar_shownearby_alerts", scopeDispatcher = Dispatchers.Unconfined)
        val collarId = UUID.randomUUID()
        val aliceId = UUID(0L, 4242L)
        val shouldPlaySound = routerRadarPredicate(host.foregroundAlertRouter, "shouldPlayRadarPresenceSound")
        val shouldSpeak = routerRadarPredicate(host.foregroundAlertRouter, "shouldSpeakRadarPresence")

        // Enable all radar zones and delivery channels.
        host.setRadarAlertChatRange(true)
        host.setRadarAlertDrawDistance(true)
        host.setRadarAlertRegion(true)
        host.setRadarAlertYoungAvatarEnabled(true)
        host.setRadarAlertLocalChat(true)
        host.setRadarAlertToast(true)
        host.setRadarAlertSound(true)
        host.setNotifyRadarAlerts(true)
        host.onActivityStarted()

        // Activate @shownearby=n.
        applyRlvaCommand(host, collarId, "@shownearby=n")
        assertFalse(host.canShowNearby.value)

        // 1. All zones & transitions must be suppressed for sound, TTS, Local Chat, and toasts.
        var ts = 10_000L
        for (zone in RadarPresenceZone.entries) {
            for (transition in RadarPresenceTransition.entries) {
                val event = RadarPresenceEvent(
                    avatarId = aliceId,
                    displayName = "Alice Resident",
                    zone = zone,
                    transition = transition,
                    distanceMeters = 10.0,
                    timestampMs = ts++,
                    ageDays = 3,
                )
                assertFalse("Sound must be suppressed for $zone/$transition under @shownearby=n", shouldPlaySound(event))
                assertFalse("TTS must be suppressed for $zone/$transition under @shownearby=n", shouldSpeak(event))
                emitRadarPresenceEvent(host.session, event)
            }
        }

        // Also test background Android notification path while @shownearby=n is active.
        host.onActivityStopped()
        emitRadarPresenceEvent(
            host.session,
            RadarPresenceEvent(
                avatarId = aliceId,
                displayName = "Alice Resident",
                zone = RadarPresenceZone.CHAT_RANGE,
                transition = RadarPresenceTransition.ENTER,
                distanceMeters = 8.0,
                timestampMs = ts++,
            ),
        )

        // Verify zero alerts leaked while restricted.
        assertTrue(host.session.chat.value.isEmpty())
        assertTrue(host.notificationPresentation.activeAlertToasts.value.isEmpty())
        assertTrue(host.backgroundNotifications.seenWorldAlertKeys.isEmpty())

        // 2. Disabling RLVa via user safety override immediately restores all five alert channels.
        host.setRlvaEnabled(false)
        assertTrue(host.canShowNearby.value)
        host.onActivityStarted()

        val afterDisableEvent = RadarPresenceEvent(
            avatarId = aliceId,
            displayName = "Alice Resident",
            zone = RadarPresenceZone.CHAT_RANGE,
            transition = RadarPresenceTransition.ENTER,
            distanceMeters = 11.0,
            timestampMs = ts++,
        )
        assertTrue(shouldPlaySound(afterDisableEvent))
        assertTrue(shouldSpeak(afterDisableEvent))
        emitRadarPresenceEvent(host.session, afterDisableEvent)

        val _ = host.session.chat.awaitState(timeoutMs = 3_000L, what = "Local Chat radar alert after RLVa disabled") {
            it.isNotEmpty()
        }
        val _ = host.notificationPresentation.activeAlertToasts.awaitState(
            timeoutMs = 3_000L,
            what = "Foreground toast radar alert after RLVa disabled",
        ) { toasts ->
            toasts.any { toast -> toast.senderId == aliceId.toString() }
        }
        val chatCountBeforeLift = host.session.chat.value.size

        // 3. Re-enable RLVa and re-apply @shownearby=n, then lift @shownearby=y and verify background notification & all channels resume.
        applyRlvaCommand(host, collarId, "@shownearby=n")
        assertFalse(host.canShowNearby.value)
        assertFalse(shouldPlaySound(afterDisableEvent))
        assertFalse(shouldSpeak(afterDisableEvent))

        applyRlvaCommand(host, collarId, "@shownearby=y")
        assertTrue(host.canShowNearby.value)

        host.onActivityStopped()
        val afterLiftEvent = RadarPresenceEvent(
            avatarId = aliceId,
            displayName = "Alice Resident",
            zone = RadarPresenceZone.REGION,
            transition = RadarPresenceTransition.ENTER,
            distanceMeters = 30.0,
            timestampMs = ts++,
        )
        assertTrue(shouldPlaySound(afterLiftEvent))
        assertTrue(shouldSpeak(afterLiftEvent))
        emitRadarPresenceEvent(host.session, afterLiftEvent)

        val _ = host.session.chat.awaitState(timeoutMs = 3_000L, what = "Local Chat radar alert after @shownearby=y") {
            it.size > chatCountBeforeLift
        }
        val expectedBgKey = "radar:${afterLiftEvent.avatarId}:${afterLiftEvent.zone}:${afterLiftEvent.transition}:${afterLiftEvent.timestampMs}"
        withTimeout(3_000L) {
            while (expectedBgKey !in host.backgroundNotifications.seenWorldAlertKeys) {
                Thread.yield()
            }
        }
        assertTrue(
            "Expected background radar notification to be recorded after @shownearby=y",
            expectedBgKey in host.backgroundNotifications.seenWorldAlertKeys,
        )
    }
}
