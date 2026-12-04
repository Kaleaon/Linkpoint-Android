package app.linkpoint.viewer.audio

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prevents regressions of the ANR AB-BA deadlock between [AndroidSoundBackend] (`lock`) and
 * `SoundScene` (`lock`) across main/worker threads.
 */
class AndroidSoundBackendLockOrderTest {

    private fun resolveFile(appRel: String, rootRel: String): File =
        listOf(File(appRel), File(rootRel)).first { it.exists() }

    @Test
    fun `AndroidSoundBackend never invokes onFinished while holding its internal lock`() {
        val backendSrc = resolveFile(
            "src/main/kotlin/app/linkpoint/viewer/audio/AndroidSoundBackend.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/audio/AndroidSoundBackend.kt",
        ).readText()

        // Ensure every onFinished(...) call sits after synchronized(lock) closes rather than inside finishNow/Runnable/listeners.
        assertFalse(
            "AndroidSoundBackend must not call finishNow() synchronously inside lock",
            backendSrc.contains("private fun finishNow("),
        )
        assertTrue(
            "AndroidSoundBackend should batch finished channels under lock and notify outside",
            backendSrc.contains("finishNowLocked("),
        )

        val lines = backendSrc.lines()
        var lockDepth = 0
        var parenBalance = 0
        for ((idx, rawLine) in lines.withIndex()) {
            val code = rawLine.substringBefore("//")
            if (code.contains("synchronized(lock)")) {
                lockDepth++
                parenBalance = 0
            }
            if (lockDepth > 0) {
                for (ch in code) {
                    when (ch) {
                        '{' -> parenBalance++
                        '}' -> {
                            parenBalance--
                            if (parenBalance <= 0) {
                                lockDepth = 0
                                parenBalance = 0
                            }
                        }
                    }
                }
                assertFalse(
                    "Line ${idx + 1} invokes onFinished while holding synchronized(lock): $rawLine",
                    code.contains("onFinished("),
                )
            }
        }
    }

    @Test
    fun `SoundScene never invokes SoundBackend while holding SoundScene lock`() {
        val sceneSrc = resolveFile(
            "../core/src/main/kotlin/app/linkpoint/core/audio/SoundScene.kt",
            "core/src/main/kotlin/app/linkpoint/core/audio/SoundScene.kt",
        ).readText()

        assertTrue(
            "SoundScene should dispatch backend operations outside synchronized(lock)",
            sceneSrc.contains("dispatchBackendOps("),
        )

        val lines = sceneSrc.lines()
        var inSceneLock = false
        var braceBalance = 0
        for ((idx, rawLine) in lines.withIndex()) {
            val code = rawLine.substringBefore("//")
            if (code.contains("synchronized(lock)")) {
                inSceneLock = true
                braceBalance = 0
            }
            if (inSceneLock) {
                for (ch in code) {
                    when (ch) {
                        '{' -> braceBalance++
                        '}' -> {
                            braceBalance--
                            if (braceBalance <= 0) {
                                inSceneLock = false
                                braceBalance = 0
                            }
                        }
                    }
                }
                assertFalse(
                    "Line ${idx + 1} calls SoundBackend while holding SoundScene.lock: $rawLine",
                    code.contains("backend.stop(") || code.contains("backend.play(") || code.contains("backend.setVolume("),
                )
            }
        }
    }
}
