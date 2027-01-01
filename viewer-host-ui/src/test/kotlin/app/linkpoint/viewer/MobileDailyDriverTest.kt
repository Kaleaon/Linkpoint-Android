package app.linkpoint.viewer

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.RecentTeleportCodec
import app.linkpoint.viewer.data.SavedAccountCodec
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryPrimaryTapDecision
import app.linkpoint.viewer.ui.VirtualJoystickMath
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory

class MobileDailyDriverTest {

    @Test
    fun `VirtualJoystickMath handles deadzone, forward-run detent, turn mode, and strafe mode`() {
        // Inside deadzone: active touch, zero movement
        val (idle, _) = VirtualJoystickMath.resolve(
            dxPx = 5f,
            dyPx = -5f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertTrue(idle.active)
        assertEquals(0, idle.forwardDir)
        assertEquals(0, idle.strafeDir)
        assertEquals(0f, idle.turnRate)
        assertFalse(idle.runDetent)

        // Straight up past outer run threshold -> forward + run detent
        val (sprint, _) = VirtualJoystickMath.resolve(
            dxPx = 0f,
            dyPx = -95f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertEquals(1, sprint.forwardDir)
        assertTrue(sprint.runDetent)

        // Right drag in TURN mode -> negative turn rate (clockwise), no strafe
        val (turnRight, _) = VirtualJoystickMath.resolve(
            dxPx = 80f,
            dyPx = 0f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertEquals(0, turnRight.strafeDir)
        assertTrue(turnRight.turnRate < -0.5f)

        // Left drag in STRAFE mode -> positive strafe (+1), zero turn
        val (strafeLeft, _) = VirtualJoystickMath.resolve(
            dxPx = -80f,
            dyPx = 0f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.STRAFE,
        )
        assertEquals(1, strafeLeft.strafeDir)
        assertEquals(0f, strafeLeft.turnRate)
    }

    @Test
    fun `VirtualJoystickMath resolves small 45-degree diagonals past radial deadzone in TURN and STRAFE modes`() {
        // 45° diagonal with |dx| = |dy| = 15px on 100px radius -> mag = 0.2121 in [0.18, 0.255)
        val diagComponent = 15f

        val (turnForwardRight, normFR) = VirtualJoystickMath.resolve(
            dxPx = diagComponent,
            dyPx = -diagComponent,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertTrue(turnForwardRight.active)
        assertEquals(1, turnForwardRight.forwardDir)
        assertEquals(0, turnForwardRight.strafeDir)
        assertTrue("Expected negative CW turnRate on forward-right diagonal, got ${turnForwardRight.turnRate}", turnForwardRight.turnRate < -0.01f)
        assertEquals(0.15f, normFR.first, 1e-4f)
        assertEquals(0.15f, normFR.second, 1e-4f)

        val (turnBackwardLeft, _) = VirtualJoystickMath.resolve(
            dxPx = -diagComponent,
            dyPx = diagComponent,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertTrue(turnBackwardLeft.active)
        assertEquals(-1, turnBackwardLeft.forwardDir)
        assertEquals(0, turnBackwardLeft.strafeDir)
        assertTrue("Expected positive CCW turnRate on backward-left diagonal, got ${turnBackwardLeft.turnRate}", turnBackwardLeft.turnRate > 0.01f)

        val (strafeForwardLeft, _) = VirtualJoystickMath.resolve(
            dxPx = -diagComponent,
            dyPx = -diagComponent,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.STRAFE,
        )
        assertTrue(strafeForwardLeft.active)
        assertEquals(1, strafeForwardLeft.forwardDir)
        assertEquals(1, strafeForwardLeft.strafeDir)
        assertEquals(0f, strafeForwardLeft.turnRate, 1e-5f)

        val (strafeBackwardRight, _) = VirtualJoystickMath.resolve(
            dxPx = diagComponent,
            dyPx = diagComponent,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.STRAFE,
        )
        assertTrue(strafeBackwardRight.active)
        assertEquals(-1, strafeBackwardRight.forwardDir)
        assertEquals(-1, strafeBackwardRight.strafeDir)
        assertEquals(0f, strafeBackwardRight.turnRate, 1e-5f)
    }

    @Test
    fun `VirtualJoystickMath keeps near-cardinal drags clean and guards deadzone zero at origin`() {
        // Near-vertical drag within 22.5° of straight up (dirX ~= 0.196 < 0.3827) -> pure forward, no turn or strafe
        val (nearUpTurn, _) = VirtualJoystickMath.resolve(
            dxPx = 10f,
            dyPx = -50f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertEquals(1, nearUpTurn.forwardDir)
        assertEquals(0, nearUpTurn.strafeDir)
        assertEquals(0f, nearUpTurn.turnRate, 1e-5f)

        val (nearUpStrafe, _) = VirtualJoystickMath.resolve(
            dxPx = -10f,
            dyPx = -50f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.STRAFE,
        )
        assertEquals(1, nearUpStrafe.forwardDir)
        assertEquals(0, nearUpStrafe.strafeDir)
        assertEquals(0f, nearUpStrafe.turnRate, 1e-5f)

        // Near-horizontal drag within 22.5° of right (dirY ~= 0.196 < 0.3827) -> pure turn/strafe, no forward
        val (nearRightTurn, _) = VirtualJoystickMath.resolve(
            dxPx = 50f,
            dyPx = -10f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
        )
        assertEquals(0, nearRightTurn.forwardDir)
        assertTrue(nearRightTurn.turnRate < -0.3f)

        // Custom deadzone = 0f at origin (0, 0) must return neutral active state without NaN
        val (originZeroDeadzone, originNorm) = VirtualJoystickMath.resolve(
            dxPx = 0f,
            dyPx = 0f,
            maxRadiusPx = 100f,
            horizontalMode = JoystickHorizontalMode.TURN,
            deadzone = 0f,
        )
        assertTrue(originZeroDeadzone.active)
        assertEquals(0, originZeroDeadzone.forwardDir)
        assertEquals(0, originZeroDeadzone.strafeDir)
        assertEquals(0f, originZeroDeadzone.turnRate, 1e-5f)
        assertFalse(originZeroDeadzone.turnRate.isNaN())
        assertFalse(originZeroDeadzone.runDetent)
        assertEquals(0f, originNorm.first, 1e-5f)
        assertEquals(0f, originNorm.second, 1e-5f)
    }

    @Test
    fun `ChatLogStore persists, filters, lists channels, exports plain text, and clears`() {
        val tempDir: File = createTempDirectory("linkpoint_chat_logs_test").toFile()
        try {
            val store = ChatLogStore(tempDir)
            val account = "agni_Jane.Doe"
            store.append(
                account,
                ChatLogRecord(
                    timestampMs = 1_700_000_000_000L,
                    channelKey = ChatLogStore.CHANNEL_LOCAL,
                    channelLabel = "Local Chat",
                    senderName = "Alice",
                    message = "Meet at the sandbox!\tNow",
                    outgoing = false,
                ),
            )
            store.append(
                account,
                ChatLogRecord(
                    timestampMs = 1_700_000_060_000L,
                    channelKey = "im_123",
                    channelLabel = "IM · Bob",
                    senderName = "Jane Doe",
                    message = "On my way\nwith the new AO",
                    outgoing = true,
                ),
            )

            val loaded = store.loadAll(account)
            assertEquals(2, loaded.size)
            assertEquals("Meet at the sandbox!\tNow", loaded[0].message)
            assertEquals("On my way\nwith the new AO", loaded[1].message)

            val channels = ChatLogStore.channels(loaded)
            assertEquals(3, channels.size)
            assertEquals(ChatLogStore.CHANNEL_ALL, channels[0].first)

            val onlyIm = ChatLogStore.filter(loaded, query = "ao", channelKey = "im_123")
            assertEquals(1, onlyIm.size)
            assertEquals("IM · Bob", onlyIm[0].channelLabel)

            val export = ChatLogStore.formatPlainTextExport(loaded, accountLabel = "Jane Doe")
            assertTrue(export.contains("# Linkpoint Chat Log — Jane Doe"))
            assertTrue(export.contains("Alice: Meet at the sandbox!"))
            assertTrue(export.contains("You: On my way"))

            store.clear(account)
            assertTrue(store.loadAll(account).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `ChatLogStore prunes oversized legacy transcript and appends to active segment without rewriting`() {
        val tempDir: File = createTempDirectory("linkpoint_chat_logs_trim_long_test").toFile()
        try {
            val store = ChatLogStore(tempDir)
            val account = "agni_Long.Lines"
            val accountDir = File(tempDir, ChatLogStore.sanitizeKey(account))
            accountDir.mkdirs()
            val logFile = File(accountDir, "transcript.log")

            // Build >4.3 MiB of ~650-byte UTF-8 lines in a legacy transcript.log
            val utf8Padding = "こんにちは世界🌍—".repeat(28) // multi-byte UTF-8 (~616 bytes)
            val initialCount = 7_200
            logFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (i in 0 until initialCount) {
                    val rec = ChatLogRecord(
                        timestampMs = 1_700_000_000_000L + i,
                        channelKey = ChatLogStore.CHANNEL_LOCAL,
                        channelLabel = "Local Chat",
                        senderName = "Resident $i",
                        message = "msg-$i $utf8Padding",
                        outgoing = i % 2 == 0,
                    )
                    writer.write(ChatLogStore.encodeRecord(rec))
                    writer.write('\n'.code)
                }
            }
            assertTrue(
                "Pre-prune legacy file should exceed DEFAULT_MAX_LOG_BYTES",
                logFile.length() > ChatLogStore.DEFAULT_MAX_LOG_BYTES,
            )

            // Trigger segment creation and pruning via append
            val triggerRecord = ChatLogRecord(
                timestampMs = 1_700_000_000_000L + initialCount,
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                channelLabel = "Local Chat",
                senderName = "Resident Trigger",
                message = "trigger-msg $utf8Padding",
                outgoing = true,
            )
            store.append(account, triggerRecord)

            assertFalse("Oversized legacy transcript.log should be pruned", logFile.exists())
            assertFalse("Temp file must not be created", File(accountDir, "transcript.log.tmp").exists())
            val activeSegment = store.logFilesForAccount(account).single()
            assertTrue(
                "Total bytes on disk must be <= DEFAULT_MAX_LOG_BYTES",
                store.totalBytesOnDisk(account) <= ChatLogStore.DEFAULT_MAX_LOG_BYTES,
            )

            val loaded = store.loadAll(account)
            val rawLineCount = activeSegment.useLines(Charsets.UTF_8) { it.count() }
            assertEquals("Every retained line must decode cleanly as valid UTF-8 TSV", rawLineCount, loaded.size)
            assertEquals(triggerRecord, loaded.last())

            // Subsequent appends should append directly to the active segment without rewriting it
            val fileKeyBefore = java.nio.file.Files.readAttributes(
                activeSegment.toPath(),
                java.nio.file.attribute.BasicFileAttributes::class.java,
            ).fileKey()
            var prevSize = activeSegment.length()
            for (i in 1..50) {
                store.append(
                    account,
                    ChatLogRecord(
                        timestampMs = 1_700_000_100_000L + i,
                        channelKey = ChatLogStore.CHANNEL_LOCAL,
                        channelLabel = "Local Chat",
                        senderName = "Resident Followup",
                        message = "followup-$i $utf8Padding",
                        outgoing = false,
                    ),
                )
                val curSize = activeSegment.length()
                assertTrue("Active segment should grow without rewriting while < segment cap", curSize > prevSize)
                assertTrue(
                    "Total bytes should remain below DEFAULT_MAX_LOG_BYTES",
                    store.totalBytesOnDisk(account) < ChatLogStore.DEFAULT_MAX_LOG_BYTES,
                )
                prevSize = curSize
            }
            val fileKeyAfter = java.nio.file.Files.readAttributes(
                activeSegment.toPath(),
                java.nio.file.attribute.BasicFileAttributes::class.java,
            ).fileKey()
            assertEquals("Inode/fileKey must remain unchanged when no rewrite occurs", fileKeyBefore, fileKeyAfter)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `ChatLogStore bounds on-disk size when legacy transcript exceeds 4 MiB`() {
        val tempDir: File = createTempDirectory("linkpoint_chat_logs_trim_short_test").toFile()
        try {
            val store = ChatLogStore(tempDir)
            val account = "agni_Short.Lines"
            val accountDir = File(tempDir, ChatLogStore.sanitizeKey(account))
            accountDir.mkdirs()
            val logFile = File(accountDir, "transcript.log")

            // Write ~3.8 MiB of older large lines followed by 8,200 short lines (~500 KiB total)
            val olderPad = "X".repeat(2_000)
            logFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (i in 0 until 2_000) {
                    val rec = ChatLogRecord(
                        timestampMs = 1_700_000_000_000L + i,
                        channelKey = ChatLogStore.CHANNEL_LOCAL,
                        channelLabel = "Local Chat",
                        senderName = "Old",
                        message = "old-$i $olderPad",
                        outgoing = false,
                    )
                    writer.write(ChatLogStore.encodeRecord(rec))
                    writer.write('\n'.code)
                }
                for (i in 0 until 8_200) {
                    val rec = ChatLogRecord(
                        timestampMs = 1_700_001_000_000L + i,
                        channelKey = ChatLogStore.CHANNEL_LOCAL,
                        channelLabel = "Local Chat",
                        senderName = "Short",
                        message = "short-$i",
                        outgoing = i % 2 == 0,
                    )
                    writer.write(ChatLogStore.encodeRecord(rec))
                    writer.write('\n'.code)
                }
            }
            assertTrue(logFile.length() > ChatLogStore.DEFAULT_MAX_LOG_BYTES)

            val newest = ChatLogRecord(
                timestampMs = 1_700_001_008_200L,
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                channelLabel = "Local Chat",
                senderName = "Short",
                message = "short-final",
                outgoing = true,
            )
            store.append(account, newest)

            assertTrue(store.totalBytesOnDisk(account) <= ChatLogStore.DEFAULT_MAX_LOG_BYTES)
            val loaded = store.loadAll(account)
            assertEquals(1, loaded.size)
            assertEquals("short-final", loaded.last().message)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `ChatLogStore preserves a single newest line that exceeds segment size`() {
        val tempDir: File = createTempDirectory("linkpoint_chat_logs_trim_oversized_single_test").toFile()
        try {
            val store = ChatLogStore(tempDir)
            val account = "agni_Huge.Line"
            val accountDir = File(tempDir, ChatLogStore.sanitizeKey(account))
            accountDir.mkdirs()
            val logFile = File(accountDir, "transcript.log")

            // Write ~1.2 MiB of older lines so adding a ~3.2 MiB line pushes past 4 MiB
            val olderPad = "Y".repeat(1_000)
            logFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (i in 0 until 1_250) {
                    val rec = ChatLogRecord(
                        timestampMs = 1_700_000_000_000L + i,
                        channelKey = ChatLogStore.CHANNEL_LOCAL,
                        channelLabel = "Local Chat",
                        senderName = "Old",
                        message = "old-$i $olderPad",
                        outgoing = false,
                    )
                    writer.write(ChatLogStore.encodeRecord(rec))
                    writer.write('\n'.code)
                }
            }

            // Append a single newest line larger than 3 MiB
            val hugeMessage = "START-" + "あいうえお".repeat(220_000) + "-END" // ~3.3 MB UTF-8
            val hugeRecord = ChatLogRecord(
                timestampMs = 1_700_002_000_000L,
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                channelLabel = "Local Chat",
                senderName = "HugeSender",
                message = hugeMessage,
                outgoing = true,
            )
            store.append(account, hugeRecord)

            val loaded = store.loadAll(account)
            assertEquals(1, loaded.size)
            assertEquals(hugeRecord, loaded[0])
            assertFalse(File(accountDir, "transcript.log.tmp").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `SavedAccountCodec round-trips, deduplicates, and sorts by most recent login`() {
        val older = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Main Resident",
            startLocation = "last",
            lastLoginMs = 1_000L,
        )
        val newer = SavedAccountProfile(
            gridKey = "osgrid",
            gridLabel = "OSGrid | Main",
            residentName = "Builder Alt",
            startLocation = "home",
            lastLoginMs = 5_000L,
        )
        val dupOlder = older.copy(residentName = "main resident", lastLoginMs = 999L)

        val raw = SavedAccountCodec.encode(listOf(older, newer, dupOlder))
        val decoded = SavedAccountCodec.decode(raw)
        assertEquals(2, decoded.size)
        assertEquals("Builder Alt", decoded[0].residentName)
        assertEquals("OSGrid | Main", decoded[0].gridLabel)
        assertEquals("Main Resident", decoded[1].residentName)
    }

    @Test
    fun `InventoryActionLogic routes textures to preview and recognizes animations`() {
        val texItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Fabric Swatch",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW,
            InventoryActionLogic.primaryTapDecision(texItem),
        )
        assertEquals("Texture", InventoryActionLogic.assetTypeLabelEnglish(InventoryActionLogic.ASSET_TEXTURE))
        assertEquals("Animation", InventoryActionLogic.assetTypeLabelEnglish(InventoryActionLogic.ASSET_ANIMATION))
    }

    @Test
    fun `RecentTeleportCodec round-trips, escapes, deduplicates, and sorts newest first`() {
        val older = TeleportHistoryEntry("Ahern | Hub", 101L, 128f, 128f, 30f, 1_000L)
        val nearby = TeleportHistoryEntry("Ahern | Hub", 101L, 128.4f, 128.2f, 30f, 2_000L)
        val newest = TeleportHistoryEntry("Sandbox \\ Plaza", 202L, 64f, 192f, 24f, 5_000L)

        val encoded = RecentTeleportCodec.encode(listOf(older, nearby, newest))
        val decoded = RecentTeleportCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("Sandbox \\ Plaza", decoded[0].regionName)
        assertEquals(202L, decoded[0].regionHandle)
        assertEquals("Ahern | Hub", decoded[1].regionName)
        assertEquals(2_000L, decoded[1].timestampMs)
    }
}
