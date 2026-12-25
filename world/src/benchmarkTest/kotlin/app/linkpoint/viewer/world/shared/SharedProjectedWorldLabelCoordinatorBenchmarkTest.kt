package app.linkpoint.viewer.world.shared

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic JVM benchmark for [SharedProjectedWorldLabelCoordinator.update] covering both
 * steady-camera diffing (`WorldLabelProjector.labelsChanged == false`) and moving-camera
 * reprojection (`WorldLabelProjector.labelsChanged == true`) across avatar nameplates, hover text,
 * chat bubbles, voice captions, spatial pins, script error badges, and look-at crosshairs.
 */
class SharedProjectedWorldLabelCoordinatorBenchmarkTest {

    @Test
    fun benchmarkSteadyCameraDiffAndMovingCameraReprojection() {
        val scene = SceneStore()
        val selfAvatarId = UUID(0xB000L, 1L)
        val selfLocalId = 1L
        val knownNames = HashMap<UUID, String>(32)
        val avatarFullIds = ArrayList<UUID>(16)

        // Seed self avatar behind camera plus 16 visible avatars in front of the camera.
        scene.putForTest(
            SimObject(
                localId = selfLocalId,
                fullId = selfAvatarId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 114f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        knownNames[selfAvatarId] = "Self Resident"

        val avatarCount = 16
        for (i in 0 until avatarCount) {
            val localId = 100L + i
            val fullId = UUID(0xB100L, localId)
            val _ = avatarFullIds.add(fullId)
            knownNames[fullId] = "Resident ${i + 1} Linden"
            val col = (i % 4) - 1.5f
            val row = (i / 4) + 1f
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.AVATAR,
                    position = Vec3(128f + col * 2.8f, 120f + row * 3.5f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 1.8f),
                ),
            )
        }

        // Seed 24 visible hover-text prims and 10 script-error prims.
        val hoverPrimCount = 24
        val scriptDebugGroups = ArrayList<ScriptDebugObjectGroup>(10)
        val nowMs = 1_000_000L
        for (i in 0 until hoverPrimCount) {
            val localId = 500L + i
            val fullId = UUID(0xB200L, localId)
            val col = (i % 6) - 2.5f
            val row = (i / 6) + 1f
            val pos = Vec3(128f + col * 2.2f, 119f + row * 4.0f, 25.4f + (i % 3) * 0.4f)
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.8f, 0.8f, 0.8f),
                    text = "Vendor Stand #${i + 1}\nPrice: L$${(i + 1) * 25}",
                    textColor = 0xFFE6FFF9.toInt(),
                ),
            )
            if (i < 10) {
                val entry = ScriptDebugEntry(
                    id = 10_000L + i,
                    objectId = fullId,
                    objectName = "Scripted Vendor #${i + 1}",
                    ownerId = selfAvatarId,
                    position = pos,
                    message = "Stack-Heap Collision",
                    timestampMs = nowMs - 1_000L,
                )
                val _ = scriptDebugGroups.add(
                    ScriptDebugObjectGroup(
                        objectId = fullId,
                        objectName = entry.objectName,
                        ownerId = selfAvatarId,
                        position = pos,
                        entries = listOf(entry),
                        unreadCount = 1 + (i % 3),
                        lastTimestampMs = entry.timestampMs,
                    ),
                )
            }
        }

        // Overhead chat bubbles for 8 visible avatars.
        val overheadChatUtterances = LinkedHashMap<UUID, List<OverheadChatUtterance>>(8)
        for (i in 0 until 8) {
            val speakerId = avatarFullIds[i]
            overheadChatUtterances[speakerId] = listOf(
                OverheadChatUtterance(
                    id = 20_000L + i,
                    speakerId = speakerId,
                    speakerName = knownNames[speakerId] ?: "Resident",
                    ownerId = null,
                    isObject = false,
                    text = "Hello from avatar #${i + 1} in the plaza!",
                    chatType = ChatType.NORMAL,
                    timestampMs = nowMs - 500L,
                ),
            )
        }

        // Live voice caption bubbles for 4 visible avatars.
        val voiceCaptionInputs = LinkedHashMap<UUID, ProjectedVoiceCaptionInput>(4)
        for (i in 0 until 4) {
            val speakerId = avatarFullIds[i]
            voiceCaptionInputs[speakerId] = ProjectedVoiceCaptionInput(
                speakerId = speakerId,
                text = "Testing spatial voice caption stream #${i + 1}",
                timestampMs = nowMs - 200L,
                isFinal = false,
                intensity = 0.85f,
            )
        }

        // 10 spatial pins distributed across the view frustum.
        val spatialPins = List(10) { i ->
            SpatialPin(
                id = UUID(0xB300L, i.toLong() + 1L),
                gridScope = "agni",
                regionName = "BenchmarkSim",
                x = 128f + ((i % 5) - 2f) * 3.0f,
                y = 123f + (i / 5) * 6.0f,
                z = 26.2f,
                title = "Photo Spot #${i + 1}",
                category = SpatialPinCategory.PHOTO_SPOT,
                color = SpatialPinColor.CYAN,
            )
        }

        // 12 look-at targets pointing into the scene.
        val lookAtTargets = List(12) { i ->
            val sourceId = avatarFullIds[i]
            LookAtTargetState(
                sourceId = sourceId,
                targetId = UUID(0L, 0L),
                targetOffsetX = 128.0 + ((i % 4) - 1.5) * 2.5,
                targetOffsetY = 124.0 + (i / 4) * 3.5,
                targetOffsetZ = 25.8,
                lookAtType = LookAtTargetType.FREELOOK,
                colorArgb = 0xFF57F1DB.toInt(),
                updatedAtMs = nowMs - 300L,
            )
        }

        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = true
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
            showChatBubbleLabels = true
            allowChatBubbleLabels = true
            showVoiceCaptionBubbles = true
            allowVoiceCaptionBubbles = true
            this.voiceCaptionInputs = voiceCaptionInputs
            showSpatialPinLabels = true
            this.spatialPins = spatialPins
            showLookAtCrosshairs = true
            showLookAtNames = true
            showLookAtLines = true
        }

        val steadyPose = CameraPose(
            eye = Vec3(128f, 114f, 27.2f),
            center = Vec3(128f, 128f, 25.5f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )

        // Precompute smooth moving-camera poses so camera movement exceeds POSITION_CHANGE_THRESHOLD_PX
        // on every frame without allocating CameraPose inside timed loops.
        val movingPoseCount = 64
        val movingPoses = Array(movingPoseCount) { i ->
            val angle = (i.toDouble() * 2.0 * Math.PI / movingPoseCount).toFloat()
            CameraPose(
                eye = Vec3(128f + sin(angle) * 4.5f, 114f + cos(angle) * 1.5f, 27.2f + sin(angle * 2f) * 0.4f),
                center = Vec3(128f + cos(angle) * 1.5f, 128f, 25.5f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            )
        }

        val knownNameProvider: (UUID) -> String? = { id -> knownNames[id] }
        val stepNanos = WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS + 7_000_000L // 40ms > 33ms
        var nowNanos = 1_000_000_000L
        val warmupIterations = 120
        val sampleCount = 35
        val batchSize = 8
        var sink = 0L

        fun runUpdate(pose: CameraPose) {
            nowNanos += stepNanos
            coordinator.update(
                scene = scene,
                selfAvatarId = selfAvatarId,
                knownNameProvider = knownNameProvider,
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfLocalId,
                viewportWidth = 1080,
                viewportHeight = 1920,
                nowNanos = nowNanos,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
                scriptDebugGroups = scriptDebugGroups,
                lookAtTargets = lookAtTargets,
                overheadChatUtterances = overheadChatUtterances,
                nowMs = nowMs,
            )
        }

        // Warmup steady-camera path and verify all label categories are projected.
        repeat(warmupIterations) {
            runUpdate(steadyPose)
            sink += coordinator.projectedWorldLabels.value.size.toLong()
        }

        val steadyLabelsRef = coordinator.projectedWorldLabels.value
        val projectedKinds = steadyLabelsRef.map { it.kind }.toSet()
        assertTrue("Expected projected world labels", steadyLabelsRef.isNotEmpty())
        assertTrue("Expected AVATAR_NAMEPLATE labels", ProjectedWorldLabelKind.AVATAR_NAMEPLATE in projectedKinds)
        assertTrue("Expected HOVER_TEXT labels", ProjectedWorldLabelKind.HOVER_TEXT in projectedKinds)
        assertTrue("Expected CHAT_BUBBLE labels", ProjectedWorldLabelKind.CHAT_BUBBLE in projectedKinds)
        assertTrue("Expected VOICE_CAPTION_BUBBLE labels", ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE in projectedKinds)
        assertTrue("Expected SPATIAL_PIN labels", ProjectedWorldLabelKind.SPATIAL_PIN in projectedKinds)
        assertTrue("Expected projected script error badges", coordinator.projectedScriptErrorBadges.value.isNotEmpty())
        assertTrue("Expected projected look-at crosshairs", coordinator.projectedLookAtCrosshairs.value.isNotEmpty())

        // Verify steady camera keeps StateFlow reference unchanged (labelsChanged == false).
        runUpdate(steadyPose)
        assertSame(
            "Expected steady camera update to keep projectedWorldLabels reference unchanged",
            steadyLabelsRef,
            coordinator.projectedWorldLabels.value,
        )

        val steadySamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                runUpdate(steadyPose)
                localSink += coordinator.projectedWorldLabels.value.size.toLong() +
                    coordinator.projectedScriptErrorBadges.value.size.toLong() +
                    coordinator.projectedLookAtCrosshairs.value.size.toLong()
            }
            steadySamples[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        // Warmup moving-camera path.
        var movingPoseIdx = 0
        repeat(warmupIterations) {
            runUpdate(movingPoses[movingPoseIdx % movingPoseCount])
            movingPoseIdx++
            sink += coordinator.projectedWorldLabels.value.firstOrNull()?.screenX?.toBits()?.toLong() ?: 0L
        }

        var movedChanges = 0
        val movingSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                val prevRef = coordinator.projectedWorldLabels.value
                runUpdate(movingPoses[movingPoseIdx % movingPoseCount])
                movingPoseIdx++
                val nextRef = coordinator.projectedWorldLabels.value
                if (nextRef !== prevRef) {
                    movedChanges++
                }
                localSink += nextRef.size.toLong() +
                    (nextRef.firstOrNull()?.screenX?.toBits()?.toLong() ?: 0L) +
                    coordinator.projectedScriptErrorBadges.value.size.toLong() +
                    coordinator.projectedLookAtCrosshairs.value.size.toLong()
            }
            movingSamples[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        assertTrue("Expected moving-camera updates to republish projected labels", movedChanges > 0)

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = "SharedProjectedWorldLabelCoordinatorBenchmarkTest",
            metric = "update_steady_camera_diff",
            samplesNanos = steadySamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "SharedProjectedWorldLabelCoordinatorBenchmarkTest",
            metric = "update_moving_camera_reproject",
            samplesNanos = movingSamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
    }
}
