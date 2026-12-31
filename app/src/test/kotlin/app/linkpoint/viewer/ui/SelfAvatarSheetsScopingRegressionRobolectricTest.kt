package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.OverridePayload
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSandboxController
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SelfAvatarSheetsScopingRegressionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val selfId = UUID.fromString("00000000-0000-4000-8000-000000000951")
    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000952")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000953")
    private val unrelatedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000954")

    private fun setAgentId(session: ViewerSession, id: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, id)
    }

    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun emitObjectProperties(session: ViewerSession, props: Map<UUID, ObjectPropertiesInfo>) {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
        flow.value = props
    }

    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun setTryOnSession(host: ViewerHost, state: TryOnSessionState?) {
        val controllerField = ViewerHost::class.java.getDeclaredField("tryOnSandboxController")
        controllerField.isAccessible = true
        val controller = controllerField.get(host) as TryOnSandboxController
        val sessionField = TryOnSandboxController::class.java.getDeclaredField("_session")
        sessionField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = sessionField.get(controller) as MutableStateFlow<TryOnSessionState?>
        flow.value = state
    }

    private fun structuralRevisionSubscriptionCount(scene: SceneStore): Int {
        val field = SceneStore::class.java.getDeclaredField("_structuralRevision")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(scene) as MutableStateFlow<Long>
        return flow.subscriptionCount.value
    }

    private fun seedConnectedSession(host: ViewerHost): Long {
        val session = host.session
        session.scene.clear()
        setAgentId(session, selfId)
        setConnectionState(session, ConnectionState.CONNECTED)
        emitObjectProperties(session, emptyMap())
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val unrelated = InventoryFolder(unrelatedFolderId, rootId, "Textures", 0, 1)
        setInventory(
            session,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to root,
                    cofId to cof,
                    unrelatedFolderId to unrelated,
                ),
                items = mapOf(cofId to emptyList()),
                loaded = setOf(rootId, cofId),
            ),
        )
        val selfLocalId = 700L
        session.scene.putObject(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        composeRule.waitForIdle()
        return selfLocalId
    }

    private fun emitUnrelatedRegionBurst(
        session: ViewerSession,
        baseLocalId: Long,
        count: Int = 8,
    ): LinkedHashMap<UUID, ObjectPropertiesInfo> {
        val props = LinkedHashMap<UUID, ObjectPropertiesInfo>(session.objectProperties.value)
        for (i in 1..count) {
            val id = UUID.randomUUID()
            val localId = baseLocalId + i
            session.scene.putObject(SimObject(localId = localId, fullId = id, position = Vec3(i.toFloat(), 2f, 22f)))
            session.scene.updateObjectLocal(localId) { it.copy(scale = Vec3(1f, 2f, 1f)) }
            props[id] = ObjectPropertiesInfo(objectId = id, name = "Unrelated Region Prim $i")
        }
        emitObjectProperties(session, props)
        return props
    }

    private class SheetCounts : OutfitsRecompositionObserver {
        var avatarHealth = 0
        var bomLayerManager = 0
        var bomWearablesCard = 0
        var tryOnBannerHost = 0
        var tryOnDiffRefreshed = 0
        var worldWornHud = 0

        override fun onAvatarHealthSheetComposed() {
            avatarHealth++
        }

        override fun onBomLayerManagerTabComposed() {
            bomLayerManager++
        }

        override fun onBomWearablesStatusCardComposed() {
            bomWearablesCard++
        }

        override fun onTryOnSandboxBannerHostComposed() {
            tryOnBannerHost++
        }

        override fun onTryOnDiffRefreshed() {
            tryOnDiffRefreshed++
        }

        override fun onWorldWornHudSheetComposed() {
            worldWornHud++
        }
    }

    @Test
    fun avatarHealthSheetIgnoresUnrelatedRegionAndInventoryChurnAndUpdatesOnLocalAttachmentChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfLocalId = seedConnectedSession(host)
        host.updateSelfAvatarComplexity(null)

        val baselineStructSubscribers = structuralRevisionSubscriptionCount(session.scene)
        val observer = SheetCounts()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalOutfitsRecompositionObserver provides observer,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AvatarHealthSheet(host = host, onClose = {}, onResetSkeleton = {})
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "AvatarHealthSheet must not subscribe to region-wide structuralRevision",
            baselineStructSubscribers,
            structuralRevisionSubscriptionCount(session.scene),
        )

        val initialCount = observer.avatarHealth
        val initialStructRev = session.scene.structuralRevision.value
        val initialSelfRev = session.scene.selfAttachmentRevision.value

        val propsAfterBurst = emitUnrelatedRegionBurst(session, baseLocalId = 30_000L)
        val unrelatedInv = session.inventory.value
        setInventory(
            session,
            unrelatedInv.copy(
                items = unrelatedInv.items + (
                    unrelatedFolderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = unrelatedFolderId,
                            name = "Unrelated Texture",
                            description = "",
                            assetType = 0,
                            invType = 0,
                            assetId = UUID.randomUUID(),
                        ),
                    )
                    ),
                loaded = unrelatedInv.loaded + unrelatedFolderId,
            ),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.structuralRevision.value > initialStructRev)
        assertEquals(initialSelfRev, session.scene.selfAttachmentRevision.value)
        assertEquals(
            "Unrelated region and inventory churn must trigger zero AvatarHealthSheet recompositions",
            initialCount,
            observer.avatarHealth,
        )

        // Attaching a local body attachment + publishing its objectProperties MUST update rendered state.
        val bodyFullId = UUID.randomUUID()
        val bodyLocalId = 701L
        emitObjectProperties(
            session,
            propsAfterBurst + (bodyFullId to ObjectPropertiesInfo(objectId = bodyFullId, name = "Cyber Visor")),
        )
        session.scene.putObject(
            SimObject(
                localId = bodyLocalId,
                fullId = bodyFullId,
                parentId = selfLocalId,
                attachmentPoint = 1, // Chest
                attachItemId = UUID.randomUUID(),
            ),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > initialSelfRev)
        assertTrue(observer.avatarHealth > initialCount)
        val _ = composeRule.onNodeWithText("Cyber Visor", substring = true).assertExists()

        // Detaching the local body attachment MUST also trigger recomposition.
        val countBeforeDetach = observer.avatarHealth
        assertTrue(session.scene.removeObjectLocal(bodyLocalId))
        composeRule.waitForIdle()
        assertTrue(observer.avatarHealth > countBeforeDetach)
    }

    @Test
    fun bomLayerManagerTabIgnoresUnrelatedRegionChurnAndUpdatesOnLocalAttachmentAndPbrOverrideChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfLocalId = seedConnectedSession(host)

        val baselineStructSubscribers = structuralRevisionSubscriptionCount(session.scene)
        val observer = SheetCounts()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalOutfitsRecompositionObserver provides observer,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomLayerManagerTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "BomLayerManagerTab must not subscribe to region-wide structuralRevision",
            baselineStructSubscribers,
            structuralRevisionSubscriptionCount(session.scene),
        )

        val initialCount = observer.bomLayerManager
        val initialStructRev = session.scene.structuralRevision.value
        val initialSelfRev = session.scene.selfAttachmentRevision.value

        val propsAfterBurst = emitUnrelatedRegionBurst(session, baseLocalId = 31_000L)
        composeRule.waitForIdle()

        assertTrue(session.scene.structuralRevision.value > initialStructRev)
        assertEquals(initialSelfRev, session.scene.selfAttachmentRevision.value)
        assertEquals(
            "Unrelated region churn must trigger zero BomLayerManagerTab recompositions",
            initialCount,
            observer.bomLayerManager,
        )

        // Attaching a local mesh body attachment MUST trigger recomposition.
        val bodyFullId = UUID.randomUUID()
        val bodyLocalId = 711L
        emitObjectProperties(
            session,
            propsAfterBurst + (bodyFullId to ObjectPropertiesInfo(objectId = bodyFullId, name = "BoM Mesh Body")),
        )
        session.scene.putObject(
            SimObject(
                localId = bodyLocalId,
                fullId = bodyFullId,
                parentId = selfLocalId,
                attachmentPoint = 1, // Chest
                attachItemId = UUID.randomUUID(),
            ),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > initialSelfRev)
        assertTrue(observer.bomLayerManager > initialCount)

        // Applying a local PBR override with a BoM baked texture MUST bump selfAttachmentRevision and recompose.
        val countBeforeOverride = observer.bomLayerManager
        val revBeforeOverride = session.scene.selfAttachmentRevision.value
        val bomUpperTex = UUID.fromString("38b86f85-2575-52a9-a531-23108d8da837")
        session.scene.applyOverride(
            OverridePayload(
                localId = bodyLocalId.toInt(),
                faces = listOf(0 to MaterialOverride(textures = listOf(bomUpperTex))),
            ),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > revBeforeOverride)
        assertTrue(observer.bomLayerManager > countBeforeOverride)
    }

    @Test
    fun bomWearablesStatusCardIgnoresUnrelatedRegionChurnAndUpdatesOnLocalAttachmentAndPbrOverrideChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfLocalId = seedConnectedSession(host)

        val baselineStructSubscribers = structuralRevisionSubscriptionCount(session.scene)
        val observer = SheetCounts()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalOutfitsRecompositionObserver provides observer,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomWearablesStatusCard(
                        host = host,
                        wornItems = emptyList(),
                        onRebake = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "BomWearablesStatusCard must not subscribe to region-wide structuralRevision",
            baselineStructSubscribers,
            structuralRevisionSubscriptionCount(session.scene),
        )

        val initialCount = observer.bomWearablesCard
        val initialStructRev = session.scene.structuralRevision.value
        val initialSelfRev = session.scene.selfAttachmentRevision.value

        val _ = emitUnrelatedRegionBurst(session, baseLocalId = 32_000L)
        composeRule.waitForIdle()

        assertTrue(session.scene.structuralRevision.value > initialStructRev)
        assertEquals(initialSelfRev, session.scene.selfAttachmentRevision.value)
        assertEquals(
            "Unrelated region churn must trigger zero BomWearablesStatusCard recompositions",
            initialCount,
            observer.bomWearablesCard,
        )

        // Attaching a local body attachment MUST trigger recomposition.
        val bodyLocalId = 721L
        session.scene.putObject(
            SimObject(
                localId = bodyLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 1,
                attachItemId = UUID.randomUUID(),
            ),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > initialSelfRev)
        assertTrue(observer.bomWearablesCard > initialCount)

        // Applying a local face PBR override MUST bump selfAttachmentRevision and recompose.
        val countBeforeOverride = observer.bomWearablesCard
        val revBeforeOverride = session.scene.selfAttachmentRevision.value
        val bomHeadTex = UUID.fromString("5a9f4a74-30f2-821c-b88d-70499d3e7183")
        session.scene.setLocalFaceOverride(
            localId = bodyLocalId,
            faceIndex = 0,
            override = MaterialOverride(textures = listOf(bomHeadTex)),
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > revBeforeOverride)
        assertTrue(observer.bomWearablesCard > countBeforeOverride)
    }

    @Test
    fun tryOnSandboxBannerHostIgnoresUnrelatedRegionChurnAndRefreshesDiffOnLocalAttachmentChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfLocalId = seedConnectedSession(host)

        val baseline = TryOnOutfitSnapshot(
            capturedAtMs = 1_000L,
            baseOutfitFolderId = null,
            cofTargetIds = emptySet(),
            wearableOrderDescriptions = emptyMap(),
            wearablesBySlot = emptyMap(),
            attachmentsByItemId = emptyMap(),
            totalArcScore = 10_000,
        )
        val initialDiff = TryOnOutfitDiff(
            attachmentDiffs = emptyList(),
            wearableDiffs = emptyList(),
            complexity = TryOnComplexitySummary(
                baselineArc = 10_000,
                currentArc = 10_000,
                deltaArc = 0,
                percentDelta = 0,
            ),
        )
        setTryOnSession(
            host,
            TryOnSessionState(
                activeDemoName = "Neon Jacket Demo",
                triedFolderIds = listOf(UUID.randomUUID()),
                baseline = baseline,
                diff = initialDiff,
            ),
        )

        try {
            val baselineStructSubscribers = structuralRevisionSubscriptionCount(session.scene)
            val observer = SheetCounts()
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides true,
                    LocalOutfitsRecompositionObserver provides observer,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        TryOnSandboxBannerHost(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(
                "TryOnSandboxBannerHost must not subscribe to region-wide structuralRevision",
                baselineStructSubscribers,
                structuralRevisionSubscriptionCount(session.scene),
            )

            val initialCount = observer.tryOnBannerHost
            val initialRefreshes = observer.tryOnDiffRefreshed
            val initialStructRev = session.scene.structuralRevision.value
            val initialSelfRev = session.scene.selfAttachmentRevision.value

            val _ = emitUnrelatedRegionBurst(session, baseLocalId = 33_000L)
            composeRule.waitForIdle()

            assertTrue(session.scene.structuralRevision.value > initialStructRev)
            assertEquals(initialSelfRev, session.scene.selfAttachmentRevision.value)
            assertEquals(
                "Unrelated region churn must trigger zero TryOnSandboxBannerHost recompositions",
                initialCount,
                observer.tryOnBannerHost,
            )
            assertEquals(
                "Unrelated region churn must trigger zero refreshTryOnDiff calls",
                initialRefreshes,
                observer.tryOnDiffRefreshed,
            )

            // Attaching a local attachment MUST recompose and trigger refreshTryOnDiff().
            session.scene.putObject(
                SimObject(
                    localId = 731L,
                    fullId = UUID.randomUUID(),
                    parentId = selfLocalId,
                    attachmentPoint = 1,
                    attachItemId = UUID.randomUUID(),
                ),
            )
            composeRule.waitForIdle()

            assertTrue(session.scene.selfAttachmentRevision.value > initialSelfRev)
            assertTrue(observer.tryOnBannerHost > initialCount)
            assertTrue(observer.tryOnDiffRefreshed > initialRefreshes)
        } finally {
            setTryOnSession(host, null)
        }
    }

    @Test
    fun worldWornHudSheetIgnoresUnrelatedRegionChurnAndUpdatesOnHudMediaChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfLocalId = seedConnectedSession(host)
        val renderer = FakeWorldRenderEngine()

        val hudLocalId = 741L
        val hudFullId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        session.scene.putObject(
            SimObject(
                localId = hudLocalId,
                fullId = hudFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = hudItemId,
            ),
        )
        val hudOption = HudOption(
            localId = hudLocalId,
            pointId = AttachmentPoint.HUD_TOP_RIGHT,
            label = "Media HUD",
            pointName = "HUD Top Right",
            attachItemId = hudItemId,
            fullId = hudFullId,
        )

        val baselineStructSubscribers = structuralRevisionSubscriptionCount(session.scene)
        val observer = SheetCounts()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalOutfitsRecompositionObserver provides observer,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    WorldWornHudSheet(
                        host = host,
                        renderer = renderer,
                        ctx = app,
                        connectionState = ConnectionState.CONNECTED,
                        surfaceViewHeightPx = 800,
                        wornHuds = listOf(hudOption),
                        visibleHudIds = listOf(hudLocalId),
                        detachedSessionHuds = emptyList(),
                        hudScalePercent = 100,
                        performHaptic = {},
                        onDetachedSessionHudsChanged = {},
                        onSyncHudState = {},
                        onHideAllHuds = {},
                        onOpenScaleAndPadding = {},
                        onOpenHudMediaTarget = {},
                        onStartEditingHud = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "WorldWornHudSheet must not subscribe to region-wide structuralRevision",
            baselineStructSubscribers,
            structuralRevisionSubscriptionCount(session.scene),
        )
        composeRule.onNodeWithTag("world_hud_media_$hudLocalId").assertDoesNotExist()

        val initialCount = observer.worldWornHud
        val initialStructRev = session.scene.structuralRevision.value
        val initialSelfRev = session.scene.selfAttachmentRevision.value

        val _ = emitUnrelatedRegionBurst(session, baseLocalId = 34_000L)
        composeRule.waitForIdle()

        assertTrue(session.scene.structuralRevision.value > initialStructRev)
        assertEquals(initialSelfRev, session.scene.selfAttachmentRevision.value)
        assertEquals(
            "Unrelated region churn must trigger zero WorldWornHudSheet recompositions",
            initialCount,
            observer.worldWornHud,
        )

        // Updating HUD shared media via applyObjectMedia MUST bump selfAttachmentRevision and render the media button.
        session.scene.applyObjectMedia(
            fullId = hudFullId,
            entries = listOf(
                MediaEntry(
                    homeUrl = "https://example.invalid/hud-media",
                    currentUrl = "https://example.invalid/hud-media",
                ),
            ),
            version = "x-mv:0000000001/$hudFullId",
        )
        composeRule.waitForIdle()

        assertTrue(session.scene.selfAttachmentRevision.value > initialSelfRev)
        assertTrue(observer.worldWornHud > initialCount)
        val _ = composeRule.onNodeWithTag("world_hud_media_$hudLocalId").assertExists()
    }
}
