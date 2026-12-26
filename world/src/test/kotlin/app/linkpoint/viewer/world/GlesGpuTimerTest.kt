package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.viewer.world.gles.GlesGpuTimerBackend
import app.linkpoint.viewer.world.gles.GlesGpuTimerPolicy
import app.linkpoint.viewer.world.gles.GlesGpuTimerRing
import app.linkpoint.viewer.world.gles.reportGlesFramePacingAndAdpf
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral unit tests for [GlesGpuTimerPolicy] extension probing and [GlesGpuTimerRing]
 * bounded 4-slot non-blocking `GL_EXT_disjoint_timer_query` handling.
 */
class GlesGpuTimerTest {
    private class FakeGlesGpuTimerBackend(
        var entryPointsAvailable: Boolean = true,
        var disjointFlag: Boolean = false,
    ) : GlesGpuTimerBackend {
        var nextId: Int = 1
        var activeQueryId: Int = 0
        var endCalls: Int = 0
        var checkDisjointCalls: Int = 0
        var setDisjointOnPollQueryId: Int = 0
        val completedResults = HashMap<Int, Long>()
        val deletedIds = ArrayList<Int>()
        var onPollQuery: ((Int) -> Unit)? = null

        override fun resolveEntryPoints(): Boolean = entryPointsAvailable

        override fun genQuery(): Int = nextId++

        override fun deleteQuery(queryId: Int) {
            deletedIds.add(queryId)
        }

        override fun beginTimeElapsedQuery(queryId: Int): Boolean {
            activeQueryId = queryId
            return true
        }

        override fun endTimeElapsedQuery() {
            endCalls++
            activeQueryId = 0
        }

        override fun pollQueryResultNanos(queryId: Int): Long {
            if (setDisjointOnPollQueryId == queryId) {
                disjointFlag = true
                setDisjointOnPollQueryId = 0
            }
            onPollQuery?.invoke(queryId)
            return completedResults[queryId] ?: -1L
        }

        override fun checkAndClearDisjoint(): Boolean {
            checkDisjointCalls++
            val wasDisjoint = disjointFlag
            disjointFlag = false
            return wasDisjoint
        }
    }

    @Test
    fun `GlesGpuTimerPolicy probes GL_EXT_disjoint_timer_query as an exact extension token`() {
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery(null))
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery(""))
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery("GL_EXT_disjoint_timer_query_extra"))
        assertFalse(GlesGpuTimerPolicy.supportsDisjointTimerQuery("GL_OES_EGL_image GL_EXT_sRGB"))
        assertTrue(GlesGpuTimerPolicy.supportsDisjointTimerQuery("GL_EXT_disjoint_timer_query"))
        assertTrue(
            GlesGpuTimerPolicy.supportsDisjointTimerQuery(
                "GL_OES_element_index_uint GL_EXT_disjoint_timer_query GL_EXT_texture_filter_anisotropic",
            ),
        )
    }

    @Test
    fun `GlesGpuTimerRing falls back to unmeasured duration when unsupported or entry points fail`() {
        val unavailableBackend = FakeGlesGpuTimerBackend(entryPointsAvailable = false)
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = unavailableBackend)

        assertFalse(ring.configure(extensionSupported = false))
        assertFalse(ring.enabled)
        assertFalse(ring.beginFrameQuery())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )

        // Extension advertised by driver, but eglGetProcAddress failed to resolve entry points.
        assertFalse(ring.configure(extensionSupported = true))
        assertFalse(ring.enabled)
        assertFalse(ring.beginFrameQuery())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )
    }

    @Test
    fun `GlesGpuTimerRing polls non-blockingly bounds 4 slots and recycles completed query IDs`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1: begin/end query ID 1; not available yet -> returns UNMEASURED without blocking.
        assertTrue(ring.beginFrameQuery())
        assertTrue(ring.isQueryOpen)
        ring.endFrameQuery()
        assertFalse(ring.isQueryOpen)
        assertEquals(1, ring.activePendingCount)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )

        // Frame 1 completes with 6.2ms GPU execution time -> returns 6.2ms and recycles ID 1.
        backend.completedResults[1] = 6_200_000L
        assertEquals(6_200_000L, ring.pollCompleted())
        assertEquals(0, ring.activePendingCount)
        assertTrue("Completed query ID should be recycled, not deleted", backend.deletedIds.isEmpty())

        // Submit 5 uncompleted frames -> 5th frame evicts and deletes the oldest pending query (ID 1).
        backend.completedResults.clear()
        repeat(4) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        assertEquals(4, ring.activePendingCount)
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertEquals(4, ring.activePendingCount)
        assertEquals(listOf(1), backend.deletedIds)
    }

    @Test
    fun `GlesGpuTimerRing discards pending samples on GL_GPU_DISJOINT_EXT and releases cleanly on lifecycle events`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Record a valid 5ms sample first.
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        backend.completedResults[1] = 5_000_000L
        assertEquals(5_000_000L, ring.pollCompleted())

        // Queue two new frames and raise GL_GPU_DISJOINT_EXT -> pending queries are discarded and deleted.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery()) // reuses ID 1
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery()) // allocates ID 2
        ring.endFrameQuery()
        assertEquals(2, ring.activePendingCount)

        backend.disjointFlag = true
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )
        assertEquals(0, ring.activePendingCount)
        assertEquals(listOf(1, 2), backend.deletedIds)

        // Lifecycle release with contextValid = false (EGL_CONTEXT_LOST) does NOT call glDeleteQueriesEXT.
        backend.deletedIds.clear()
        assertTrue(ring.beginFrameQuery()) // allocates ID 3
        ring.releaseQueries(contextValid = false)
        assertFalse(ring.isQueryOpen)
        assertEquals(0, ring.activePendingCount)
        assertTrue("Context-loss reset must not issue GL deletes", backend.deletedIds.isEmpty())

        // Lifecycle release with contextValid = true (pause/detach/destroy) ends active query and deletes all IDs.
        assertTrue(ring.beginFrameQuery()) // allocates ID 4
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery()) // allocates ID 5 (still open)
        val endCallsBefore = backend.endCalls
        ring.releaseQueries(contextValid = true)
        assertFalse(ring.isQueryOpen)
        assertEquals(0, ring.activePendingCount)
        assertEquals(endCallsBefore + 1, backend.endCalls)
        assertEquals(setOf(4, 5), backend.deletedIds.toSet())
    }

    @Test
    fun `GlesGpuTimerRing invalidates batch when GL_GPU_DISJOINT_EXT fires during query polling`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Establish a valid prior measurement first.
        assertTrue(ring.beginFrameQuery()) // ID 1
        ring.endFrameQuery()
        backend.completedResults[1] = 4_500_000L
        assertEquals(4_500_000L, ring.pollCompleted(nowNanos = 100_000_000L))
        assertEquals(4_500_000L, ring.consumeFreshGpuExecutionNanos())

        // Queue two queries: ID 1 completes, ID 2 is still pending, and disjoint flips DURING poll of ID 1.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery()) // reuses ID 1
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery()) // allocates ID 2
        ring.endFrameQuery()
        backend.completedResults[1] = 9_000_000L
        backend.onPollQuery = { queryId ->
            if (queryId == 1) {
                backend.disjointFlag = true
            }
        }

        val drained = ArrayList<Long>()
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(nowNanos = 116_000_000L) { elapsedNanos -> drained.add(elapsedNanos) },
        )
        assertTrue("Post-poll disjoint must not emit any samples to consumer", drained.isEmpty())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshTelemetryGpuDurationNanos(),
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
        assertEquals(0, ring.activePendingCount)
        assertTrue("Remaining pending query ID 2 must be deleted on post-poll disjoint", 2 in backend.deletedIds)
    }

    @Test
    fun `GlesGpuTimerRing emits fresh completions once for telemetry and evicts stale cached durations`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(
            maxSlots = 4,
            backend = backend,
            maxSampleAgeNanos = 100_000_000L,
            maxStalePolls = 2,
        )
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1 completes with 7.2ms.
        assertTrue(ring.beginFrameQuery()) // ID 1
        ring.endFrameQuery()
        backend.completedResults[1] = 7_200_000L
        assertEquals(7_200_000L, ring.pollCompleted(nowNanos = 100_000_000L))
        assertEquals(7_200_000L, ring.consumeFreshGpuExecutionNanos())
        // Consuming a second time in the same frame returns UNMEASURED.
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )

        // Frame 2: query ID 1 is submitted again but not yet completed.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        // Poll 1 without completion: cached duration available for ADPF/pacing, but fresh telemetry is UNMEASURED.
        assertEquals(7_200_000L, ring.pollCompleted(nowNanos = 116_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )
        // Poll 2 without completion: still within maxStalePolls (2) and maxSampleAgeNanos (100ms).
        assertEquals(7_200_000L, ring.pollCompleted(nowNanos = 132_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )
        // Poll 3 without completion: exceeds maxStalePolls -> cached duration evicted to UNMEASURED.
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(nowNanos = 148_000_000L),
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )
    }

    @Test
    fun `GlesGpuTimerRing eviction in beginFrameQuery clears cached state`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 2, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1 completes with 7.5ms.
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        backend.completedResults[1] = 7_500_000L
        assertEquals(7_500_000L, ring.pollCompleted())
        assertEquals(7_500_000L, ring.lastMeasuredGpuNanos)
        assertEquals(7_500_000L, ring.consumeFreshGpuExecutionNanos())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )

        // Fill all slots with uncompleted queries and trigger eviction in beginFrameQuery() -> cached state is cleared.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertEquals(2, ring.activePendingCount)
        assertTrue(ring.beginFrameQuery())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
        ring.endFrameQuery()
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(),
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )
    }

    @Test
    fun `GlesGpuTimerRing does not duplicate stale samples in telemetry and expires cached pacing duration`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(
            maxSlots = 4,
            backend = backend,
            maxSampleAgeFrames = 2,
            maxSampleAgeNanos = 100_000_000L,
        )
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1 completes with 6.5ms.
        assertTrue(ring.beginFrameQuery()) // ID 1
        ring.endFrameQuery()
        backend.completedResults[1] = 6_500_000L
        assertEquals(6_500_000L, ring.pollCompleted(nowNanos = 10_000_000L))
        assertEquals(6_500_000L, ring.latestGpuExecutionNanos())
        assertEquals(6_500_000L, ring.consumeFreshTelemetryGpuDurationNanos())
        // Second consume on same frame must return UNMEASURED.
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshTelemetryGpuDurationNanos(),
        )

        // Frame 2 & Frame 3: query ID 1 is queued again but not ready yet.
        // Cached pacing value stays available within staleness bound, while telemetry gets UNMEASURED.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery()) // ID 1
        ring.endFrameQuery()
        assertEquals(6_500_000L, ring.pollCompleted(nowNanos = 26_000_000L))
        assertEquals(6_500_000L, ring.latestGpuExecutionNanos())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshTelemetryGpuDurationNanos(),
        )
        assertEquals(6_500_000L, ring.pollCompleted(nowNanos = 42_000_000L))
        assertEquals(6_500_000L, ring.latestGpuExecutionNanos())
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshTelemetryGpuDurationNanos(),
        )

        // Frame 4: exceeds maxSampleAgeFrames (2) -> cached pacing value expires to UNMEASURED.
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted(nowNanos = 58_000_000L),
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.latestGpuExecutionNanos(),
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshTelemetryGpuDurationNanos(),
        )
    }

    @Test
    fun `GlesGpuTimerRing drainCompleted preserves multi-frame bursts in FIFO order and handles disjoint`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Submit 3 frames before polling.
        repeat(3) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        assertEquals(3, ring.activePendingCount)

        // All 3 complete before the next poll -> drainCompleted preserves every sample in FIFO order.
        backend.completedResults[1] = 4_000_000L
        backend.completedResults[2] = 7_000_000L
        backend.completedResults[3] = 11_000_000L
        val out = LongArray(4)
        val count = ring.drainCompleted(out)
        assertEquals(3, count)
        assertEquals(4_000_000L, out[0])
        assertEquals(7_000_000L, out[1])
        assertEquals(11_000_000L, out[2])
        assertEquals(11_000_000L, ring.lastMeasuredGpuNanos)
        assertEquals(0, ring.activePendingCount)
        assertTrue("Drained queries should be recycled, not deleted", backend.deletedIds.isEmpty())

        // Second drain with nothing pending returns 0.
        assertEquals(0, ring.drainCompleted(out))

        // Disjoint clears pending queries and returns 0.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery())
        ring.endFrameQuery()
        backend.disjointFlag = true
        assertEquals(0, ring.drainCompleted(out))
        assertEquals(0, ring.activePendingCount)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
    }

    @Test
    fun `GlesGpuTimerRing pollCompleted drains every completed positive sample in FIFO order without dropping earlier queries`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Submit 4 queries (IDs 1..4): first 3 complete before poll, 4th stays in flight.
        repeat(4) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        backend.completedResults[1] = 4_000_000L
        backend.completedResults[2] = 6_000_000L
        backend.completedResults[3] = 8_000_000L

        val drained = ArrayList<Long>()
        val newestNs = ring.pollCompleted { elapsedNanos -> drained.add(elapsedNanos) }

        assertEquals(8_000_000L, newestNs)
        assertEquals(listOf(4_000_000L, 6_000_000L, 8_000_000L), drained)
        assertEquals(1, ring.activePendingCount)
        assertTrue("Completed query IDs should be recycled, not deleted", backend.deletedIds.isEmpty())

        // Zero-duration completed query is drained/recycled without invoking the sample consumer.
        drained.clear()
        backend.completedResults[4] = 0L
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.pollCompleted { elapsedNanos -> drained.add(elapsedNanos) },
        )
        assertTrue(drained.isEmpty())
        assertEquals(0, ring.activePendingCount)
    }

    @Test
    fun `GlesGpuTimerRing pollCompleted discards pending queries on GL_GPU_DISJOINT_EXT without invoking sample consumer`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        repeat(2) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        backend.completedResults[1] = 3_000_000L
        backend.completedResults[2] = 5_000_000L
        backend.disjointFlag = true

        val drained = ArrayList<Long>()
        val newestNs = ring.pollCompleted { elapsedNanos -> drained.add(elapsedNanos) }

        assertEquals(SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS, newestNs)
        assertTrue("Disjoint poll must not emit any samples", drained.isEmpty())
        assertEquals(0, ring.activePendingCount)
        assertEquals(listOf(1, 2), backend.deletedIds)
    }

    @Test
    fun `GLES timer drain plus reportGlesFramePacingAndAdpf records every sample once with GLES source tag`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        repeat(3) {
            assertTrue(ring.beginFrameQuery())
            ring.endFrameQuery()
        }
        backend.completedResults[1] = 4_000_000L
        backend.completedResults[2] = 6_000_000L
        backend.completedResults[3] = 8_000_000L

        val frameTelemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )
        val measuredGpuExecutionNanos = ring.pollCompleted { elapsedNanos ->
            frameTelemetry.recordGpuDurationSample(elapsedNanos)
        }
        assertEquals(8_000_000L, measuredGpuExecutionNanos)

        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val displayTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = displayTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_60,
            batterySaverEnabled = false,
            forceSync = true,
        )
        var reportedAdpfGpuNs = -1L
        val adpfController = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, _ ->
                object : PerformanceHintSessionAdapter {
                    override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit

                    override fun reportActualWorkDuration(
                        totalDurationNanos: Long,
                        cpuDurationNanos: Long,
                        gpuDurationNanos: Long,
                        workPeriodStartTimestampNanos: Long,
                    ) {
                        reportedAdpfGpuNs = gpuDurationNanos
                    }

                    override fun updateTargetWorkDuration(targetDurationNanos: Long) = Unit

                    override fun close() = Unit
                }
            },
            tidProvider = { 4321 },
        )

        val frameResult = reportGlesFramePacingAndAdpf(
            framePacing = coordinator,
            frameTelemetry = frameTelemetry,
            performanceHintController = adpfController,
            frameTimeNanos = 1_000_000_000L,
            workStartNanos = 995_000_000L,
            workNanos = 5_000_000L,
            swapWaitNanos = 1_000_000L,
            measuredGpuExecutionNanos = measuredGpuExecutionNanos,
            batterySaverEnabled = false,
            telemetry = displayTelemetry,
            capturingCubemap = false,
            decision = coordinator.currentVSyncDecision,
            appliedSwapInterval = 1,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            drawCalls = 40,
            triangleCount = 12_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            gpuTelemetryAlreadyRecorded = true,
        )

        assertEquals(8_000_000L, frameResult.measuredGpuDurationNanos)
        assertEquals(8_000_000L, reportedAdpfGpuNs)

        val snap = frameTelemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, snap.sampleCount)
        assertEquals(3, snap.gpuDurationSampleCount)
        assertEquals(6.0f, snap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(6.0f, snap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(8.0f, snap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            snap.gpuDurationSource,
        )
    }

    @Test
    fun `GlesGpuTimerRing drainCompleted deletes staged and pending queries when GL_GPU_DISJOINT_EXT fires during pollQueryResultNanos`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Record a valid prior sample first.
        assertTrue(ring.beginFrameQuery()) // ID 1
        ring.endFrameQuery()
        backend.completedResults[1] = 4_500_000L
        val out = LongArray(4) { -99L }
        assertEquals(1, ring.drainCompleted(out, nowNanos = 100_000_000L))
        assertEquals(4_500_000L, out[0])
        assertEquals(4_500_000L, ring.lastMeasuredGpuNanos)

        // Queue two queries: ID 1 completes and raises disjoint during pollQueryResultNanos; ID 2 stays pending.
        backend.completedResults.clear()
        assertTrue(ring.beginFrameQuery()) // reuses ID 1
        ring.endFrameQuery()
        assertTrue(ring.beginFrameQuery()) // allocates ID 2
        ring.endFrameQuery()
        backend.completedResults[1] = 9_000_000L
        backend.onPollQuery = { queryId ->
            if (queryId == 1) {
                backend.disjointFlag = true
            }
        }

        out.fill(-99L)
        assertEquals(0, ring.drainCompleted(out, nowNanos = 116_000_000L))
        assertTrue("outDurationsNanos must remain untouched on post-poll disjoint", out.all { it == -99L })
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.consumeFreshGpuExecutionNanos(),
        )
        assertEquals(0, ring.activePendingCount)
        assertEquals(
            "Both staged query ID 1 and remaining pending query ID 2 must be deleted on post-poll disjoint",
            listOf(1, 2),
            backend.deletedIds,
        )
    }

    @Test
    fun `GlesGpuTimerRing beginFrameQuery clears stale idle GL_GPU_DISJOINT_EXT latch when no queries are pending`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Simulate a sticky disjoint event raised during an idle/pause period while pendingCount == 0.
        backend.disjointFlag = true
        assertEquals(0, ring.activePendingCount)

        assertTrue(ring.beginFrameQuery()) // ID 1
        assertFalse("beginFrameQuery must clear stale disjoint latch when pendingCount == 0", backend.disjointFlag)
        ring.endFrameQuery()

        backend.completedResults[1] = 6_500_000L
        val out = LongArray(4)
        assertEquals(1, ring.drainCompleted(out, nowNanos = 200_000_000L))
        assertEquals(6_500_000L, out[0])
        assertEquals(6_500_000L, ring.lastMeasuredGpuNanos)
        assertTrue("Valid resumed query ID should be recycled, not deleted", backend.deletedIds.isEmpty())
    }

    @Test
    fun `GlesGpuTimerRing releaseQueries clears sticky GL_GPU_DISJOINT_EXT latch only when contextValid and enabled`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)

        // Disabled ring must not call checkAndClearDisjoint even when contextValid = true.
        backend.disjointFlag = true
        val callsBeforeDisabledRelease = backend.checkDisjointCalls
        ring.releaseQueries(contextValid = true)
        assertEquals(callsBeforeDisabledRelease, backend.checkDisjointCalls)
        assertTrue(backend.disjointFlag)

        assertTrue(ring.configure(extensionSupported = true))

        // Context-loss release (contextValid = false) must NOT touch GL or clear disjoint.
        assertTrue(ring.beginFrameQuery()) // ID 1
        backend.disjointFlag = true
        val callsBeforeContextLost = backend.checkDisjointCalls
        ring.releaseQueries(contextValid = false)
        assertEquals(callsBeforeContextLost, backend.checkDisjointCalls)
        assertTrue("releaseQueries(contextValid = false) must not call checkAndClearDisjoint", backend.disjointFlag)

        // Valid-context release (pause/detach) clears the sticky disjoint latch so resume starts clean.
        assertTrue(ring.beginFrameQuery()) // ID 2 (also clears prior idle latch)
        ring.endFrameQuery()
        backend.disjointFlag = true
        val callsBeforeValidRelease = backend.checkDisjointCalls
        ring.releaseQueries(contextValid = true)
        assertEquals(callsBeforeValidRelease + 1, backend.checkDisjointCalls)
        assertFalse("releaseQueries(contextValid = true) must clear sticky disjoint latch", backend.disjointFlag)
    }

    @Test
    fun `GlesGpuTimerRing beginFrameQuery preserves in-flight GL_GPU_DISJOINT_EXT flag when pendingCount is positive`() {
        val backend = FakeGlesGpuTimerBackend()
        val ring = GlesGpuTimerRing(maxSlots = 4, backend = backend)
        assertTrue(ring.configure(extensionSupported = true))

        // Frame 1 is in flight (pendingCount == 1).
        assertTrue(ring.beginFrameQuery()) // ID 1
        ring.endFrameQuery()
        assertEquals(1, ring.activePendingCount)

        // Disjoint occurs while frame 1 is in flight.
        backend.disjointFlag = true

        // Starting frame 2 while pendingCount > 0 must preserve the in-flight disjoint flag.
        assertTrue(ring.beginFrameQuery()) // ID 2
        assertTrue(
            "beginFrameQuery must not clear disjoint flag while pending queries are in flight",
            backend.disjointFlag,
        )
        ring.endFrameQuery()
        assertEquals(2, ring.activePendingCount)

        // Subsequent drain must observe the preserved disjoint flag, discard both queries, and return 0.
        backend.completedResults[1] = 4_000_000L
        backend.completedResults[2] = 5_000_000L
        val out = LongArray(4) { -1L }
        assertEquals(0, ring.drainCompleted(out, nowNanos = 300_000_000L))
        assertTrue(out.all { it == -1L })
        assertEquals(0, ring.activePendingCount)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            ring.lastMeasuredGpuNanos,
        )
        assertEquals(listOf(1, 2), backend.deletedIds)
    }
}
