package app.linkpoint.viewer

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM benchmark for [KeywordAlertMatcher] covering keyword pattern compilation,
 * boolean message matching, and span extraction across realistic chat transcripts.
 */
class KeywordAlertMatcherBenchmarkTest {

    @Test
    fun benchmarkCompileMatchesAndFindMatches() {
        val rawKeywords = listOf(
            "landmark",
            "sandbox",
            "mesh upload",
            "pbr material",
            "teleport",
            "bakes on mesh",
            "animesh",
            "grief alert",
            "event starting",
            "live music",
            "raffle",
            "build contest",
            "region restart",
            "voice check",
            "group notice",
            "inventory",
            "outfit",
            "parcel ban",
            "sim crossing",
            "auction",
            "marketplace",
            "phototools",
            "sky preset",
            "water reflection",
        ).joinToString(", ")

        val config = KeywordAlertConfig(
            enabled = true,
            rawKeywords = rawKeywords,
            includeAvatarName = true,
            wholeWordsOnly = true,
            watchLocalChat = true,
            watchPrivateIm = true,
            watchGroupChat = true,
        )
        val avatarName = "Alex Mercer Resident"
        val matcher = KeywordAlertMatcher.compile(config, avatarName)
        assertTrue(matcher.effectiveKeywords.size >= 24)

        val messages = Array(200) { idx ->
            when (idx % 8) {
                0 -> "Hey Alex Mercer, can you share the landmark for the sandbox build contest?"
                1 -> "Just checking the water reflection and sky preset before the event starting at noon."
                2 -> "Regular chatter with no alert terms at all, just hanging out near the plaza fountain."
                3 -> "Heads up: region restart scheduled in 10 minutes, please save your mesh upload."
                4 -> "Does anyone know why the texture took a moment to rez over by the pier?"
                5 -> "Live music and raffle tonight! Grab the group notice or teleport over soon."
                6 -> "Testing PBR material roughness on the new animesh companion rig."
                else -> "Walking across the bridge towards the harbor market stalls."
            }
        }
        val scopes = arrayOf(
            KeywordAlertScope.LOCAL_CHAT,
            KeywordAlertScope.PRIVATE_IM,
            KeywordAlertScope.GROUP_CHAT,
        )

        val warmupIterations = 12
        val sampleCount = 35
        var sink = 0L

        repeat(warmupIterations) {
            val compiled = KeywordAlertMatcher.compile(config, avatarName)
            sink += compiled.effectiveKeywords.size
            for (i in messages.indices) {
                val scope = scopes[i % scopes.size]
                if (matcher.matches(messages[i], scope)) sink++
                sink += matcher.findMatches(messages[i], scope).size
            }
        }

        val compileBatch = 20
        val compileSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until compileBatch) {
                val compiled = KeywordAlertMatcher.compile(config, avatarName)
                localSink += compiled.effectiveKeywords.size
            }
            compileSamples[s] = (System.nanoTime() - start) / compileBatch
            sink = sink xor localSink
        }

        val matchBatch = 4
        val matchesSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until matchBatch) {
                for (i in messages.indices) {
                    if (matcher.matches(messages[i], scopes[i % scopes.size])) {
                        localSink++
                    }
                }
            }
            matchesSamples[s] = (System.nanoTime() - start) / matchBatch
            sink = sink xor localSink
        }

        val findMatchesSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until matchBatch) {
                for (i in messages.indices) {
                    val spans = matcher.findMatches(messages[i], scopes[i % scopes.size])
                    localSink += spans.size
                }
            }
            findMatchesSamples[s] = (System.nanoTime() - start) / matchBatch
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = "KeywordAlertMatcherBenchmarkTest",
            metric = "compile_24_keywords_with_avatar_name",
            samplesNanos = compileSamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "KeywordAlertMatcherBenchmarkTest",
            metric = "matches_200_chat_messages",
            samplesNanos = matchesSamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "KeywordAlertMatcherBenchmarkTest",
            metric = "find_matches_200_chat_messages",
            samplesNanos = findMatchesSamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
    }
}
