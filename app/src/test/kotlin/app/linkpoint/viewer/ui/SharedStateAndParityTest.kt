package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class SharedStateAndParityTest {
    @Test
    fun `StatePrimitivesDefaults clamps progress and maps live region semantics`() {
        assertNull(StatePrimitivesDefaults.clampProgress(null))
        assertEquals(0f, StatePrimitivesDefaults.clampProgress(-0.5f))
        assertEquals(0.42f, StatePrimitivesDefaults.clampProgress(0.42f))
        assertEquals(1f, StatePrimitivesDefaults.clampProgress(1.75f))

        assertEquals(LiveRegionMode.Assertive, StatePrimitivesDefaults.liveRegionMode(StateBlockKind.ERROR))
        assertEquals(LiveRegionMode.Polite, StatePrimitivesDefaults.liveRegionMode(StateBlockKind.EMPTY))
        assertEquals(LiveRegionMode.Polite, StatePrimitivesDefaults.liveRegionMode(StateBlockKind.LOADING))
        assertEquals(LiveRegionMode.Polite, StatePrimitivesDefaults.liveRegionMode(StateBlockKind.OFFLINE))
        assertEquals(LiveRegionMode.Polite, StatePrimitivesDefaults.liveRegionMode(StateBlockKind.STALE))
    }

    @Test
    fun `StatePrimitivesDefaults scrolls only under finite positive height`() {
        assertTrue(StatePrimitivesDefaults.shouldScroll(scrollable = true, maxHeight = 320.dp))
        assertFalse(StatePrimitivesDefaults.shouldScroll(scrollable = false, maxHeight = 320.dp))
        assertFalse(StatePrimitivesDefaults.shouldScroll(scrollable = true, maxHeight = Dp.Infinity))
        assertFalse(StatePrimitivesDefaults.shouldScroll(scrollable = true, maxHeight = Dp(Float.NaN)))
        assertFalse(StatePrimitivesDefaults.shouldScroll(scrollable = true, maxHeight = 0.dp))
        assertFalse(StatePrimitivesDefaults.shouldScroll(scrollable = true, maxHeight = (-1).dp))
    }

    @Test
    fun `StatePrimitivesDefaults resolves CARD vs INLINE frame and tighter inline padding`() {
        assertTrue(StatePrimitivesDefaults.usesCardFrame(StateBlockSurface.CARD))
        assertFalse(StatePrimitivesDefaults.usesCardFrame(StateBlockSurface.INLINE))

        val listSpacing = 8.dp
        assertTrue(
            StatePrimitivesDefaults.outerHorizontalPadding(StateBlockSurface.INLINE, compactInline = false, listSpacing = listSpacing) <
                StatePrimitivesDefaults.outerHorizontalPadding(StateBlockSurface.CARD, compactInline = false, listSpacing = listSpacing),
        )
        assertTrue(
            StatePrimitivesDefaults.outerVerticalPadding(StateBlockSurface.INLINE, compactInline = false, listSpacing = listSpacing) <
                StatePrimitivesDefaults.outerVerticalPadding(StateBlockSurface.CARD, compactInline = false, listSpacing = listSpacing),
        )
        assertTrue(
            StatePrimitivesDefaults.outerHorizontalPadding(StateBlockSurface.INLINE, compactInline = true, listSpacing = listSpacing) <
                StatePrimitivesDefaults.outerHorizontalPadding(StateBlockSurface.CARD, compactInline = true, listSpacing = listSpacing),
        )
        assertTrue(
            StatePrimitivesDefaults.outerVerticalPadding(StateBlockSurface.INLINE, compactInline = true, listSpacing = listSpacing) <=
                StatePrimitivesDefaults.outerVerticalPadding(StateBlockSurface.CARD, compactInline = true, listSpacing = listSpacing),
        )
    }

    @Test
    fun `TransactionsLogic filters subviews, computes totals, and formats receipts`() {
        val notices = listOf(
            PaymentNotice(
                id = 1L,
                direction = PaymentDirection.OUTGOING,
                targetId = UUID.randomUUID(),
                targetName = "Alice Resident",
                isResident = true,
                amount = 150,
                status = PaymentStatus.CONFIRMED,
                timestampMs = 1_700_000_000_000L,
                description = "Mesh outfit",
                balanceAfter = 850,
            ),
            PaymentNotice(
                id = 2L,
                direction = PaymentDirection.INCOMING,
                targetId = UUID.randomUUID(),
                targetName = "Bob Builder",
                isResident = true,
                amount = 400,
                status = PaymentStatus.RECEIVED,
                timestampMs = 1_700_000_100_000L,
                description = "Tip jar",
                balanceAfter = 1250,
            ),
            PaymentNotice(
                id = 3L,
                direction = PaymentDirection.OUTGOING,
                targetId = UUID.randomUUID(),
                targetName = "Failed Vendor",
                isResident = false,
                amount = 999,
                status = PaymentStatus.FAILED,
                timestampMs = 1_700_000_200_000L,
                simulatorMessage = "Insufficient funds",
            ),
        )

        val totals = TransactionsLogic.computeTotals(notices)
        assertEquals(400, totals.inflow)
        assertEquals(150, totals.outflow)

        assertEquals(3, TransactionsLogic.filterNotices(notices, "all", "").size)
        assertEquals(2, TransactionsLogic.filterNotices(notices, "payments", "").size)
        assertEquals(1, TransactionsLogic.filterNotices(notices, "receipts", "").size)
        assertEquals(listOf(2L), TransactionsLogic.filterNotices(notices, "all", "tip jar").map { it.id })

        val receipt = TransactionsLogic.formatReceiptText(notices.first())
        assertTrue("Transaction ID: 1" in receipt)
        assertTrue("Alice Resident" in receipt)
        assertTrue("-L$ 150" in receipt)
        assertTrue("Balance After: L$ 850" in receipt)
    }

    @Test
    fun `canonical CSUB registry and resolveSubViewKey support Transactions, Cache, Notices, and Profile`() {
        val txSubs = ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_TRANSACTIONS].orEmpty().map { it.id }
        assertEquals(listOf("all", "payments", "receipts"), txSubs)

        assertEquals(ScreenSubViewRegistry.SCREEN_CACHE, resolveSubViewKey(NavDestination.MORE, "CACHE", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_NOTICES, resolveSubViewKey(NavDestination.MORE, "NOTICES", null))
        assertEquals(ScreenSubViewRegistry.SCREEN_PROFILE, resolveSubViewKey(NavDestination.MORE, "PROFILE", null))
    }

    // Match whole identifiers, including imports renamed with "as", not suffixes of
    // the themed wrappers. Newlines between a callee and its argument list are legal Kotlin.
    private fun rawProgressCalls(relativePath: String, source: String): List<String> {
        val code = source.lineSequence().map { line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) "" else line
        }.joinToString("\n")
        val aliasRegex = Regex("""(?m)^[ \t]*import[ \t]+androidx\.compose\.material3?\.LinearProgressIndicator[ \t]+as[ \t]+(`[^`\r\n]+`|[A-Za-z_][A-Za-z0-9_]*)""")
        val callees = (listOf("LinearProgressIndicator", "`LinearProgressIndicator`") + aliasRegex.findAll(code).map { it.groupValues[1] }).distinct()
        val callRegex = Regex("""(?<![\p{L}\p{N}_`])(?:${callees.joinToString("|") { Regex.escape(it) }})\s*\(""")
        val calls = callRegex.findAll(code).toList()

        // Exactly the two public themed overloads may delegate to Material; the
        // rectangular and rounded branches each render one indicator. Do not exempt
        // the rest of the (large) ThemedControls source file or any other path.
        val wrappers = if (relativePath == "components/ThemedControls.kt") {
            Regex("""(?ms)^fun[ \t]+ThemedLinearProgressIndicator[ \t]*\(.*?^}""")
                .findAll(code).toList()
        } else {
            emptyList()
        }
        val delegated = wrappers.take(2).flatMap { wrapper ->
            calls.filter { it.range.first in wrapper.range }.take(2)
        }.map { it.range.first }.toSet()

        return calls.filterNot { it.range.first in delegated }.map { hit ->
            val lineNumber = code.take(hit.range.first).count { it == '\n' } + 1
            "$relativePath:$lineNumber: ${hit.value.trim()}"
        }
    }

    @Test
    fun `raw progress scanner rejects direct qualified aliased and split line calls`() {
        val source = """
            import androidx.compose.material3.LinearProgressIndicator as RawProgress
            ThemedLinearProgressIndicator()
            SkinRetroLinearProgressIndicator()
            LinearProgressIndicator()
            androidx.compose.material.LinearProgressIndicator()
            RawProgress
                ()
            `LinearProgressIndicator`()
        """.trimIndent()
        assertEquals(4, rawProgressCalls("Screen.kt", source).size)
    }

    @Test
    fun `raw progress scanner permits only established themed delegates`() {
        val source = """
            fun ThemedLinearProgressIndicator(progress: Float) {
                LinearProgressIndicator()
                LinearProgressIndicator()
            }
            fun ThemedLinearProgressIndicator() {
                LinearProgressIndicator()
                LinearProgressIndicator()
            }
            fun OtherControl() {
                LinearProgressIndicator()
            }
        """.trimIndent()
        assertEquals(1, rawProgressCalls("components/ThemedControls.kt", source).size)
        assertEquals(5, rawProgressCalls("Screen.kt", source).size)
        assertEquals(5, rawProgressCalls("other/ThemedControls.kt", source).size)
    }

    @Test
    fun `UI sources contain zero bare Empty helpers and zero raw LinearProgressIndicator calls`() {
        val uiDir = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        ).first { it.isDirectory }

        val bareEmptyHits = mutableListOf<String>()
        val rawLinearProgressHits = mutableListOf<String>()
        val emptyRegex = Regex("""(?<![A-Za-z0-9_.])Empty\s*\(""")

        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val source = file.readText()
                rawLinearProgressHits += rawProgressCalls(file.relativeTo(uiDir).invariantSeparatorsPath, source)
                source.lineSequence().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                    if (emptyRegex.containsMatchIn(line) && !trimmed.startsWith("data class Empty(")) {
                        bareEmptyHits += "${file.name}:${idx + 1}: $trimmed"
                    }
                }
            }

        assertTrue(
            "Found bare Empty() call(s) that should use LinkpointStateBlock:\n${bareEmptyHits.joinToString("\n")}",
            bareEmptyHits.isEmpty(),
        )
        assertTrue(
            "Found raw LinearProgressIndicator() call(s) that should use Skeleton* or ThemedLinearTrack:\n${rawLinearProgressHits.joinToString("\n")}",
            rawLinearProgressHits.isEmpty(),
        )
    }
}
