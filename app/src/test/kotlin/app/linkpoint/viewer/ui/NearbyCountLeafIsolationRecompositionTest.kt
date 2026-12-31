package app.linkpoint.viewer.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.SubViewEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class NearbyCountLeafIsolationRecompositionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private object EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun insertBottomUp(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun remove(
            index: Int,
            count: Int,
        ) = Unit

        override fun move(
            from: Int,
            to: Int,
            count: Int,
        ) = Unit

        override fun onClear() = Unit
    }

    private object ImmediateFrameClock : MonotonicFrameClock {
        private var frameTimeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frameTimeNanos += 16_000_000L
            return onFrame(frameTimeNanos)
        }
    }

    private fun startedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.STARTED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private fun TestScope.flushCompose() {
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    private fun avatar(
        id: UUID,
        name: String,
        x: Int = 130,
        y: Int = 128,
        distance: Double = 5.0,
    ): NearbyAvatar = NearbyAvatar(
        id = id,
        name = name,
        x = x,
        y = y,
        z = 25,
        distance = distance,
    )

    @Composable
    private fun SiblingProbe(onComposed: () -> Unit) {
        onComposed()
    }

    @Test
    fun peopleHubTabBar_doesNotRecomposeRootOrTabsOnDistanceOnlyUpdates_andUpdatesOnCountChange() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000202")
        val charlieId = UUID.fromString("00000000-0000-0000-0000-000000000203")
        val nilId = UUID(0L, 0L)

        val nearbyFlow = MutableStateFlow(
            listOf(
                avatar(aliceId, "Alice", distance = 5.0),
                avatar(bobId, "Bob", distance = 12.0),
            ),
        )
        val entries = PeopleHubTab.entries.mapIndexed { idx, tab ->
            SubViewEntry(
                id = tab.name.lowercase(),
                label = tab.name,
                shortLabel = tab.name,
                code = (idx + 1).toString().padStart(2, '0'),
            )
        }

        var rootCompositions = 0
        var activeTabCompositions = 0
        var tabBarCompositions = 0
        var lastRenderedNearbyCount = -1

        try {
            val lifecycleOwner = startedLifecycleOwner()
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    rootCompositions++
                    PeopleHubTabBar(
                        entries = entries,
                        selectedTab = PeopleHubTab.FRIENDS,
                        onSelectTab = {},
                        friendsCount = 4,
                        nearbyFlow = nearbyFlow,
                        groupsCount = 2,
                        recentPeopleCount = 1,
                        contactsCount = 3,
                        pendingFriendOfferCount = 0,
                        unreadNotices = 0,
                        onComposed = { tabBarCompositions++ },
                        content = { nearbyCount ->
                            lastRenderedNearbyCount = nearbyCount
                        },
                    )
                    SiblingProbe(onComposed = { activeTabCompositions++ })
                }
            }
            flushCompose()

            assertEquals(1, rootCompositions)
            assertEquals(1, activeTabCompositions)
            assertEquals(1, tabBarCompositions)
            assertEquals(2, lastRenderedNearbyCount)

            // Emit distance-only updates (and a nil-UUID entry) while identity count stays 2.
            repeat(10) { step ->
                nearbyFlow.value = listOf(
                    avatar(aliceId, "Alice", distance = 5.0 + step * 0.5),
                    avatar(bobId, "Bob", distance = 12.0 + step * 0.25),
                    avatar(nilId, "", distance = 1.0),
                )
                flushCompose()
            }

            assertEquals("Root must not recompose on distance-only nearby updates", 1, rootCompositions)
            assertEquals("Active People tab must not recompose on distance-only nearby updates", 1, activeTabCompositions)
            assertEquals("PeopleHubTabBar must not recompose when identity count is unchanged", 1, tabBarCompositions)
            assertEquals(2, lastRenderedNearbyCount)

            // Avatar enters region: only PeopleHubTabBar recomposes; root and active tab stay untouched.
            nearbyFlow.value = listOf(
                avatar(aliceId, "Alice", distance = 6.0),
                avatar(bobId, "Bob", distance = 11.0),
                avatar(charlieId, "Charlie", distance = 18.0),
            )
            flushCompose()

            assertEquals("Root must not recompose when nearby count changes", 1, rootCompositions)
            assertEquals("Active People tab must not recompose when nearby count changes", 1, activeTabCompositions)
            assertEquals("PeopleHubTabBar must recompose once when nearby count changes", 2, tabBarCompositions)
            assertEquals(3, lastRenderedNearbyCount)

            // All avatars leave region.
            nearbyFlow.value = emptyList()
            flushCompose()

            assertEquals(1, rootCompositions)
            assertEquals(1, activeTabCompositions)
            assertEquals(3, tabBarCompositions)
            assertEquals(0, lastRenderedNearbyCount)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun nonWorldDetailSummaryLine_doesNotSubscribeOnNonNearbyDestinations() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val nearbyFlow = MutableStateFlow(
            listOf(avatar(UUID.fromString("00000000-0000-0000-0000-000000000301"), "Alice")),
        )
        val canShowNearbyFlow = MutableStateFlow(true)
        val nonNearbyDestinations = listOf(
            NavDestination.INVENTORY,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )
        var currentDestination by mutableStateOf(nonNearbyDestinations.first())
        var summaryCompositions = 0
        var lastSummary = ""

        try {
            val lifecycleOwner = startedLifecycleOwner()
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    NonWorldDetailSummaryLine(
                        destination = currentDestination,
                        staticSummary = "Static:${currentDestination.name}",
                        nearbyFlow = nearbyFlow,
                        canShowNearbyFlow = canShowNearbyFlow,
                        onComposed = { summaryCompositions++ },
                        nearbySummaryFormatter = { count -> "$count nearby" },
                        nearbyHiddenLabel = { "Nearby hidden" },
                        content = { text -> lastSummary = text },
                    )
                }
            }
            flushCompose()

            for ((index, destination) in nonNearbyDestinations.withIndex()) {
                currentDestination = destination
                flushCompose()

                assertEquals(
                    "Destination $destination must not subscribe to nearbyFlow",
                    0,
                    nearbyFlow.subscriptionCount.value,
                )
                assertEquals(
                    "Destination $destination must not subscribe to canShowNearbyFlow",
                    0,
                    canShowNearbyFlow.subscriptionCount.value,
                )
                assertEquals("Static:${destination.name}", lastSummary)

                val compositionsBefore = summaryCompositions
                nearbyFlow.value = listOf(
                    avatar(UUID(0L, 400L + index), "Mover $index", distance = 3.0 + index),
                    avatar(UUID(0L, 500L + index), "Second $index", distance = 8.0 + index),
                )
                flushCompose()

                assertEquals(
                    "Destination $destination must not recompose when nearbyFlow emits",
                    compositionsBefore,
                    summaryCompositions,
                )
            }
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun nonWorldDetailSummaryLine_projectsCountViaDerivedStateOnChatAndRadar() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000601")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000602")
        val nearbyFlow = MutableStateFlow(listOf(avatar(aliceId, "Alice", distance = 4.0)))
        val canShowNearbyFlow = MutableStateFlow(true)
        var currentDestination by mutableStateOf(NavDestination.CHAT)

        var paneRootCompositions = 0
        var childInspectorCompositions = 0
        var summaryCompositions = 0
        var lastSummary = ""

        try {
            val lifecycleOwner = startedLifecycleOwner()
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    paneRootCompositions++
                    NonWorldDetailSummaryLine(
                        destination = currentDestination,
                        staticSummary = "Unused",
                        nearbyFlow = nearbyFlow,
                        canShowNearbyFlow = canShowNearbyFlow,
                        onComposed = { summaryCompositions++ },
                        nearbySummaryFormatter = { count -> "$count nearby" },
                        nearbyHiddenLabel = { "Nearby hidden" },
                        content = { text -> lastSummary = text },
                    )
                    SiblingProbe(onComposed = { childInspectorCompositions++ })
                }
            }
            flushCompose()

            assertEquals(1, paneRootCompositions)
            assertEquals(1, childInspectorCompositions)
            assertEquals(1, summaryCompositions)
            assertEquals("1 nearby", lastSummary)
            assertEquals(1, nearbyFlow.subscriptionCount.value)

            // Distance-only updates on CHAT trigger zero recompositions anywhere.
            repeat(8) { step ->
                nearbyFlow.value = listOf(avatar(aliceId, "Alice", distance = 4.0 + step))
                flushCompose()
            }
            assertEquals(1, paneRootCompositions)
            assertEquals(1, childInspectorCompositions)
            assertEquals(1, summaryCompositions)
            assertEquals("1 nearby", lastSummary)

            // Count change updates only the leaf summary line.
            nearbyFlow.value = listOf(
                avatar(aliceId, "Alice", distance = 5.0),
                avatar(bobId, "Bob", distance = 15.0),
            )
            flushCompose()
            assertEquals(1, paneRootCompositions)
            assertEquals(1, childInspectorCompositions)
            assertEquals(2, summaryCompositions)
            assertEquals("2 nearby", lastSummary)

            // RLVa hiding nearby unsubscribes from nearbyFlow and shows hidden label.
            canShowNearbyFlow.value = false
            flushCompose()
            assertEquals(0, nearbyFlow.subscriptionCount.value)
            assertEquals("Nearby hidden", lastSummary)

            // Re-enabling and switching to RADAR preserves derived count isolation.
            canShowNearbyFlow.value = true
            currentDestination = NavDestination.RADAR
            flushCompose()
            val compositionsOnRadar = summaryCompositions
            val rootOnRadar = paneRootCompositions
            assertEquals(1, nearbyFlow.subscriptionCount.value)
            assertEquals("2 nearby", lastSummary)

            repeat(5) { step ->
                nearbyFlow.value = listOf(
                    avatar(aliceId, "Alice", distance = 7.0 + step),
                    avatar(bobId, "Bob", distance = 16.0 + step),
                )
                flushCompose()
            }
            assertEquals(rootOnRadar, paneRootCompositions)
            assertEquals(compositionsOnRadar, summaryCompositions)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun persistentRadarMapCensusLabel_isolatesMapScreenFromDistanceOnlyUpdates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000701")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000702")
        val nearbyFlow = MutableStateFlow(
            listOf(
                avatar(aliceId, "Alice", x = 132, y = 128, distance = 4.0),
                avatar(bobId, "Bob", x = 180, y = 128, distance = 52.0),
            ),
        )
        val canShowNearbyFlow = MutableStateFlow(true)
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))

        var paneRootCompositions = 0
        var mapScreenProbeCompositions = 0
        var censusLabelCompositions = 0
        var lastTotalCount = -1
        var lastInChatCount = -1

        try {
            val lifecycleOwner = startedLifecycleOwner()
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    paneRootCompositions++
                    PersistentRadarMapCensusLabel(
                        nearbyFlow = nearbyFlow,
                        canShowNearbyFlow = canShowNearbyFlow,
                        agentPositionFlow = agentPosFlow,
                        onComposed = { censusLabelCompositions++ },
                        content = { _, total, inChat ->
                            lastTotalCount = total
                            lastInChatCount = inChat
                        },
                    )
                    SiblingProbe(onComposed = { mapScreenProbeCompositions++ })
                }
            }
            flushCompose()

            assertEquals(1, paneRootCompositions)
            assertEquals(1, mapScreenProbeCompositions)
            assertEquals(1, censusLabelCompositions)
            assertEquals(2, lastTotalCount)
            assertEquals(1, lastInChatCount)

            // Move avatars within the same chat-range buckets (Alice stays <= 20m, Bob stays > 20m).
            repeat(10) { step ->
                nearbyFlow.value = listOf(
                    avatar(aliceId, "Alice", x = 130 + (step % 5), y = 128, distance = 2.0 + (step % 5)),
                    avatar(bobId, "Bob", x = 175 + step, y = 128, distance = 47.0 + step),
                )
                flushCompose()
            }

            assertEquals("PersistentRadarMapPane root must not recompose", 1, paneRootCompositions)
            assertEquals("MapScreen sibling must not recompose on movement", 1, mapScreenProbeCompositions)
            assertEquals("Census label must not recompose when counts are unchanged", 1, censusLabelCompositions)

            // Bob walks into chat range (<= 20m): only the census label recomposes.
            nearbyFlow.value = listOf(
                avatar(aliceId, "Alice", x = 132, y = 128, distance = 4.0),
                avatar(bobId, "Bob", x = 135, y = 128, distance = 7.0),
            )
            flushCompose()

            assertEquals(1, paneRootCompositions)
            assertEquals(1, mapScreenProbeCompositions)
            assertEquals(2, censusLabelCompositions)
            assertEquals(2, lastTotalCount)
            assertEquals(2, lastInChatCount)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }
}
