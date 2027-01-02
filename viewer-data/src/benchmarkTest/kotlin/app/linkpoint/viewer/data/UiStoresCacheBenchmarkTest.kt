package app.linkpoint.viewer.data

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

/**
 * Deterministic JVM microbenchmark for [GestureSoundboardStore], [GroupNoticeComposerStore], and
 * [ScriptDialogShortcutsStore] covering warm cached reads vs. cold disk reads and multi-account
 * composer draft writes without full-directory scans.
 */
class UiStoresCacheBenchmarkTest {

    @Test
    fun benchmarkWarmVsColdReadsAndMultiAccountDraftWrites() {
        val tempDir = Files.createTempDirectory("ui-stores-cache-bench").toFile()
        try {
            val sampleCount = 35
            val warmBatchSize = 250
            val warmupIterations = 25
            var sink = 0L

            // 1. GestureSoundboardStore warm vs cold load.
            val soundboardDir = tempDir.resolve("soundboard")
            val soundboardStore = GestureSoundboardStore(soundboardDir)
            val soundboardAccount = "agni_${"a".repeat(64)}"
            repeat(32) { idx ->
                val gid = UUID(0x1000L, idx.toLong() + 1L)
                val _ = soundboardStore.setFavorite(soundboardAccount, gid, true)
                val _ = soundboardStore.recordUsage(soundboardAccount, gid, 1_000L + idx)
            }
            val _ = soundboardStore.upsertPack(
                accountScope = soundboardAccount,
                name = "Club Set",
                packId = "pack_club",
                gestureIds = (1L..12L).map { UUID(0x1000L, it) },
            )
            repeat(warmupIterations) {
                repeat(warmBatchSize) {
                    sink += soundboardStore.load(soundboardAccount).favoriteIds.size
                }
                sink += GestureSoundboardStore(soundboardDir).load(soundboardAccount).favoriteIds.size
            }
            val soundboardWarmSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var local = 0L
                repeat(warmBatchSize) {
                    local += soundboardStore.load(soundboardAccount).favoriteIds.size
                }
                soundboardWarmSamples[s] = (System.nanoTime() - start) / warmBatchSize
                sink = sink xor local
            }
            val soundboardColdSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val fresh = GestureSoundboardStore(soundboardDir)
                val start = System.nanoTime()
                val loaded = fresh.load(soundboardAccount)
                soundboardColdSamples[s] = System.nanoTime() - start
                sink = sink xor loaded.favoriteIds.size.toLong()
            }

            // 2. GroupNoticeComposerStore warm vs cold reads + multi-account draft write throughput.
            val composerDir = tempDir.resolve("group_notice_composer")
            val composerStore = GroupNoticeComposerStore(composerDir)
            val groupId = UUID(0x2000L, 1L)
            val composerAccounts = (0 until 8).map { idx -> "agni_${idx.toString().repeat(64)}" }
            for (scope in composerAccounts) {
                val _ = composerStore.saveDraft(scope, groupId, "Subject $scope", "Draft body text for $scope", null, null)
                val _ = composerStore.saveTemplate(scope, groupId, "Weekly", "Weekly Notice", "Body", null, null, templateId = "tpl-1")
            }
            val primaryAccount = composerAccounts.first()
            repeat(warmupIterations) {
                repeat(warmBatchSize) {
                    sink += (composerStore.loadDraft(primaryAccount, groupId)?.subject?.length ?: 0) +
                        composerStore.loadTemplates(primaryAccount, groupId).size +
                        composerStore.loadScheduledNotices(primaryAccount, groupId).size
                }
                sink += GroupNoticeComposerStore(composerDir).loadDraft(primaryAccount, groupId)?.subject?.length ?: 0
                val _ = composerStore.saveDraft(primaryAccount, groupId, "Warmup", "Warmup body", null, null)
            }
            val composerWarmSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var local = 0L
                repeat(warmBatchSize) {
                    local += (composerStore.loadDraft(primaryAccount, groupId)?.subject?.length ?: 0) +
                        composerStore.loadTemplates(primaryAccount, groupId).size +
                        composerStore.loadScheduledNotices(primaryAccount, groupId).size
                }
                composerWarmSamples[s] = (System.nanoTime() - start) / warmBatchSize
                sink = sink xor local
            }
            val composerColdSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val fresh = GroupNoticeComposerStore(composerDir)
                val start = System.nanoTime()
                val draft = fresh.loadDraft(primaryAccount, groupId)
                composerColdSamples[s] = System.nanoTime() - start
                sink = sink xor (draft?.subject?.length ?: 0).toLong()
            }
            val composerWriteSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                val saved = composerStore.saveDraft(
                    accountScope = primaryAccount,
                    groupId = groupId,
                    subject = "Draft revision $s",
                    body = "Updated body payload for sample $s",
                    attachmentItemId = null,
                    attachmentName = null,
                )
                composerWriteSamples[s] = System.nanoTime() - start
                sink = sink xor (saved?.updatedAtMs ?: 0L)
            }

            // 3. ScriptDialogShortcutsStore warm vs cold load.
            val shortcutsDir = tempDir.resolve("script_dialog_shortcuts")
            val shortcutsStore = ScriptDialogShortcutsStore(shortcutsDir)
            val shortcutsAccount = "agni__resident_bench"
            val objectId = UUID(0x3000L, 1L)
            val ownerId = UUID(0x3000L, 2L)
            repeat(8) { idx ->
                val _ = shortcutsStore.togglePinnedButton(shortcutsAccount, objectId, "HUD Controller", ownerId, "Btn $idx", nowMs = 1_000L + idx)
            }
            val _ = shortcutsStore.saveMacro(
                shortcutsAccount,
                ScriptDialogMacro(
                    id = UUID(0x3000L, 99L),
                    name = "Reset HUD",
                    objectId = objectId,
                    objectName = "HUD Controller",
                    ownerId = ownerId,
                    steps = listOf(
                        ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Options"),
                        ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Reset"),
                    ),
                    updatedAtEpochMs = 2_000L,
                ),
            )
            repeat(warmupIterations) {
                repeat(warmBatchSize) {
                    sink += shortcutsStore.loadForDialog(shortcutsAccount, objectId, "HUD Controller", ownerId).pinnedButtons.size
                }
                sink += ScriptDialogShortcutsStore(shortcutsDir).loadForDialog(shortcutsAccount, objectId, "HUD Controller", ownerId).pinnedButtons.size
            }
            val shortcutsWarmSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var local = 0L
                repeat(warmBatchSize) {
                    local += shortcutsStore.loadForDialog(shortcutsAccount, objectId, "HUD Controller", ownerId).pinnedButtons.size
                }
                shortcutsWarmSamples[s] = (System.nanoTime() - start) / warmBatchSize
                sink = sink xor local
            }
            val shortcutsColdSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val fresh = ScriptDialogShortcutsStore(shortcutsDir)
                val start = System.nanoTime()
                val loaded = fresh.loadForDialog(shortcutsAccount, objectId, "HUD Controller", ownerId)
                shortcutsColdSamples[s] = System.nanoTime() - start
                sink = sink xor loaded.pinnedButtons.size.toLong()
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)

            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "gesture_soundboard_load_warm",
                samplesNanos = soundboardWarmSamples,
                unit = "us",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "gesture_soundboard_load_cold",
                samplesNanos = soundboardColdSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "group_notice_composer_load_warm",
                samplesNanos = composerWarmSamples,
                unit = "us",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "group_notice_composer_load_cold",
                samplesNanos = composerColdSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "group_notice_composer_draft_write_8_accounts",
                samplesNanos = composerWriteSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "script_dialog_shortcuts_load_warm",
                samplesNanos = shortcutsWarmSamples,
                unit = "us",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "UiStoresCacheBenchmarkTest",
                metric = "script_dialog_shortcuts_load_cold",
                samplesNanos = shortcutsColdSamples,
                unit = "ms",
            )
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
