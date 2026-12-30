package app.linkpoint.core.lsl

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LslFolderSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun preprocessingUsesOneFolderIdentityEvenIfLiveConfigurationChangesBetweenIncludes() = runBlocking {
        val oldFolder = "content://synthetic.saf/tree/original"
        val newFolder = "content://synthetic.saf/tree/replacement"
        var live = LslPreprocessorConfig(enabled = true, localIncludeFolderUri = oldFolder)
        val calls = mutableListOf<Pair<String, String>>()
        val scope = liveIoTestScope()
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = error("Synthetic includes must not fetch network assets")

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = error("Synthetic includes must not perform network writes")
        }
        val viewer = createTestViewerSession(http, scope)
        try {
            viewer.lslPreprocessorConfigProvider = { live }
            viewer.lslLocalIncludeReader = { folder, name ->
                val _ = calls.add(folder to name)
                if (name == "first.lsl") live = live.copy(localIncludeFolderUri = newFolder)
                when (name) {
                    "first.lsl" -> "integer first = 1;"
                    "second.lsl" -> "integer second = 2;"
                    else -> null
                }
            }
            val result = viewer.preprocessLslScript(
                source = """
                    #include "first.lsl"
                    #include "second.lsl"
                    default { state_entry() {} }
                """.trimIndent(),
                scriptName = "synthetic.lsl",
            )
            assertFalse(result.diagnostics.toString(), result.hasErrors)
            assertEquals(listOf(oldFolder to "first.lsl", oldFolder to "second.lsl"), calls)
            assertEquals(newFolder, live.localIncludeFolderUri)
            assertTrue(result.preprocessedCode.contains("integer first = 1;"))
            assertTrue(result.preprocessedCode.contains("integer second = 2;"))
        } finally {
            scope.cancel()
        }
    }
}
