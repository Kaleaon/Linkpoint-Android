package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.PersistentSidePaneMode
import app.linkpoint.viewer.ui.SplitCockpitMode
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.isDetailSplitDestination
import app.linkpoint.viewer.ui.resolveNonWorldSplitMode
import app.linkpoint.viewer.ui.shouldCyclePersistentPaneOnKeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Static guardrail and pure-logic contract tests for responsive layout primitives:
 * 1. Rejects any Compose modifier chain in `viewer/ui/` that places `fillMaxSize(...)` or
 *    `fillMaxWidth(...)` directly before `widthIn(max = ...)`, which turns the width cap into a
 *    no-op on wide screens.
 * 2. Verifies [effectiveResponsiveMaxWidth], [resolveAdaptiveSheetSpec], [resolveNonWorldSplitMode],
 *    [PersistentSidePaneMode], [NavDestination.isDetailSplitDestination], and
 *    [shouldCyclePersistentPaneOnKeyEvent].
 */
class ResponsiveModifierOrderContractTest {

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    private fun findInvertedFillMaxBeforeWidthIn(content: String): List<Pair<Int, String>> {
        val fillStartRegex = Regex("""\b(?:fillMaxSize|fillMaxWidth)\s*\(""")
        val maxArgRegex = Regex("""\bmax\s*=""")
        val results = mutableListOf<Pair<Int, String>>()

        fun skipBalancedParens(openIdx: Int): Int {
            var depth = 0
            var i = openIdx
            var inString = false
            while (i < content.length) {
                val c = content[i]
                if (inString) {
                    if (c == '\\' && i + 1 < content.length) {
                        i += 2
                        continue
                    }
                    if (c == '"') inString = false
                } else {
                    when (c) {
                        '"' -> inString = true

                        '(' -> depth++

                        ')' -> {
                            depth--
                            if (depth == 0) return i + 1
                        }
                    }
                }
                i++
            }
            return -1
        }

        fillStartRegex.findAll(content).forEach { match ->
            val openParenIdx = match.range.last
            var pos = skipBalancedParens(openParenIdx)
            while (pos in 0 until content.length) {
                while (pos < content.length && content[pos].isWhitespace()) pos++
                if (pos >= content.length || content[pos] != '.') break
                pos++
                while (pos < content.length && content[pos].isWhitespace()) pos++
                val nameStart = pos
                while (pos < content.length && (content[pos].isLetterOrDigit() || content[pos] == '_')) pos++
                val callName = content.substring(nameStart, pos)
                if (callName.isEmpty()) break
                while (pos < content.length && content[pos].isWhitespace()) pos++
                if (pos >= content.length || content[pos] != '(') break
                val callEnd = skipBalancedParens(pos)
                if (callEnd < 0) break
                if (callName == "widthIn") {
                    val args = content.substring(pos + 1, callEnd - 1)
                    if (maxArgRegex.containsMatchIn(args)) {
                        val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                        val snippet = content.substring(match.range.first, callEnd).replace(Regex("""\s+"""), " ")
                        results += line to snippet
                        break
                    }
                }
                pos = callEnd
            }
        }
        return results
    }

    @Test
    fun noInvertedFillMaxBeforeWidthInRemainsInUiSources() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        uiDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .sortedBy { it.path }
            .forEach { file ->
                val content = Files.readString(file.toPath())
                findInvertedFillMaxBeforeWidthIn(content).forEach { (line, snippet) ->
                    val relPath = uiDir.toPath().relativize(file.toPath()).toString().replace('\\', '/')
                    violations += "$relPath:$line: $snippet"
                }
            }

        assertTrue(
            "Found inverted fillMaxSize()/fillMaxWidth() before widthIn(max = ...) in viewer/ui/ " +
                "(place widthIn(max = ...) before fillMaxWidth()/fillMaxSize() or use ResponsiveScreenContainer):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun invertedModifierDetectorCatchesIntermediateModifiersAndAllowsValidOrder() {
        val directInverted = """
            Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
        """.trimIndent()
        assertEquals(1, findInvertedFillMaxBeforeWidthIn(directInverted).size)

        val intermediateInverted = """
            Modifier
                .fillMaxWidth()
                .safeTopBarPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = 460.dp)
                .testTag("alert_toast_host")
        """.trimIndent()
        assertEquals(1, findInvertedFillMaxBeforeWidthIn(intermediateInverted).size)

        val fillMaxSizeIntermediateInverted = """
            Modifier
                .fillMaxSize()
                .padding(8.dp)
                .widthIn(min = 120.dp, max = 520.dp)
        """.trimIndent()
        assertEquals(1, findInvertedFillMaxBeforeWidthIn(fillMaxSizeIntermediateInverted).size)

        val validOrder = """
            Modifier
                .safeTopBarPadding()
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        """.trimIndent()
        assertTrue(findInvertedFillMaxBeforeWidthIn(validOrder).isEmpty())
    }

    @Test
    fun effectiveResponsiveMaxWidthHonorsSmallerOfCapAndLookMeasure() {
        assertEquals(520.dp, effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = 520.dp))
        assertEquals(480.dp, effectiveResponsiveMaxWidth(maxWidth = 480.dp, lookMeasure = 520.dp))
        assertEquals(520.dp, effectiveResponsiveMaxWidth(maxWidth = Dp.Unspecified, lookMeasure = 520.dp))
        assertEquals(760.dp, effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = null))
        assertEquals(Dp.Unspecified, effectiveResponsiveMaxWidth(maxWidth = Dp.Unspecified, lookMeasure = null))
    }

    @Test
    fun adaptiveSheetBreakpointsMatchReaderAndStudioSpecs() {
        // Phone (< 600.dp)
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CONTENT_READER).presentation,
        )
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO).presentation,
        )

        // Tablet (600..1023.dp)
        val tabletReader = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.CONTENT_READER)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletReader.presentation)
        assertEquals(480.dp, tabletReader.maxWidth)
        assertFalse(tabletReader.twoColumn)

        val tabletStudio = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletStudio.presentation)
        assertEquals(720.dp, tabletStudio.maxWidth)
        assertTrue(tabletStudio.twoColumn)

        // Desktop (>= 1024.dp)
        val desktopReader = resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CONTENT_READER)
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, desktopReader.presentation)
        assertEquals(560.dp, desktopReader.maxWidth)

        val desktopStudio = resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, desktopStudio.presentation)
        assertEquals(860.dp, desktopStudio.maxWidth)
        assertTrue(desktopStudio.twoColumn)

        // Default archetype preserves bottom sheet at all sizes
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(1280.dp, AdaptiveSheetArchetype.DEFAULT).presentation,
        )
    }

    @Test
    fun adaptiveSheetShapeForMatchesEveryLayoutPackAndPresentation() {
        val density = Density(1f)
        val probeSize = Size(400f, 600f)
        val dialogShape = RoundedCornerShape(18.dp)

        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            assertEquals(
                "${pack.key} BOTTOM_SHEET must reuse sheetTopShapeFor(pack)",
                sheetTopShapeFor(pack),
                adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.BOTTOM_SHEET, dialogShape),
            )
            assertEquals(
                "${pack.key} CENTERED_MODAL must reuse dialogShape",
                dialogShape,
                adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.CENTERED_MODAL, dialogShape),
            )

            val sideShape = adaptiveSheetShapeFor(
                pack,
                AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                dialogShape,
            )
            val isSharp = pack.look.card == CardStyle.FLAT ||
                ((pack.look.card == CardStyle.BOX || pack.look.card == CardStyle.CRT) && pack.cornerSmall == 0.dp) ||
                (pack.look.card == CardStyle.BEVEL && LookResolver.isSharpBevel(pack))

            if (isSharp) {
                assertEquals(
                    "${pack.key} sharp TRAILING_SIDE_SHEET must use RectangleShape",
                    RectangleShape,
                    sideShape,
                )
            } else {
                if (pack.look.card == CardStyle.CHAMFER) {
                    assertTrue("${pack.key} TRAILING_SIDE_SHEET must use CutCornerShape", sideShape is CutCornerShape)
                } else {
                    assertTrue("${pack.key} TRAILING_SIDE_SHEET must use RoundedCornerShape", sideShape is RoundedCornerShape)
                }
                val cornerShape = sideShape as CornerBasedShape
                assertEquals(
                    "${pack.key} TRAILING_SIDE_SHEET topEnd must be 0.dp",
                    0f,
                    cornerShape.topEnd.toPx(probeSize, density),
                    0.01f,
                )
                assertEquals(
                    "${pack.key} TRAILING_SIDE_SHEET bottomEnd must be 0.dp",
                    0f,
                    cornerShape.bottomEnd.toPx(probeSize, density),
                    0.01f,
                )
                assertTrue(
                    "${pack.key} TRAILING_SIDE_SHEET topStart must be >= 0.dp",
                    cornerShape.topStart.toPx(probeSize, density) >= 0f,
                )
                assertTrue(
                    "${pack.key} TRAILING_SIDE_SHEET bottomStart must be >= 0.dp",
                    cornerShape.bottomStart.toPx(probeSize, density) >= 0f,
                )
                if (pack.look.card == CardStyle.CAP || pack.look.card == CardStyle.CHAMFER) {
                    assertTrue(
                        "${pack.key} TRAILING_SIDE_SHEET leading corners must be > 0.dp",
                        cornerShape.topStart.toPx(probeSize, density) > 0f &&
                            cornerShape.bottomStart.toPx(probeSize, density) > 0f,
                    )
                }
            }
        }
    }

    @Test
    fun nonWorldSplitModeAndDetailDestinationsAndCtrlKGuards() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(350, 0, 370, 800),
            isSeparating = true,
        )
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(412f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(720f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(840f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.BOOK, resolveNonWorldSplitMode(720f, bookPosture))

        // Detail destinations
        val expectedDetail = setOf(
            NavDestination.CHAT,
            NavDestination.INVENTORY,
            NavDestination.RADAR,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )
        for (dest in NavDestination.entries) {
            assertEquals(dest in expectedDetail, dest.isDetailSplitDestination())
        }

        // Mode cycling
        assertEquals(PersistentSidePaneMode.RADAR, PersistentSidePaneMode.BOTH.next())
        assertEquals(PersistentSidePaneMode.MAP, PersistentSidePaneMode.RADAR.next())
        assertEquals(PersistentSidePaneMode.BOTH, PersistentSidePaneMode.MAP.next())

        // Ctrl+K guards
        assertTrue(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = true,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = false,
                hasOpenModal = true,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
    }
}
