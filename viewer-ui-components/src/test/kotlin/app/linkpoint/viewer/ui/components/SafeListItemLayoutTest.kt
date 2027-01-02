package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LayoutIdParentData
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression tests for GitHub issue #46 (fatal `IllegalArgumentException` inside Material3
 * `ListItemMeasurePolicy` when `leadingContent` + `trailingContent` + horizontal padding exceed
 * available width, passing a negative width into `TextStringSimpleNode.minIntrinsicHeight`).
 */
class SafeListItemLayoutTest {

    private class RecordingPlaceable(
        width: Int,
        height: Int,
    ) : Placeable() {
        var placedAt: IntOffset? = null
            private set

        init {
            measuredSize = androidx.compose.ui.unit.IntSize(width, height)
        }

        override fun get(alignmentLine: AlignmentLine): Int = AlignmentLine.Unspecified

        override fun placeAt(
            position: IntOffset,
            zIndex: Float,
            layerBlock: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)?,
        ) {
            placedAt = position
        }
    }

    private class FakeMeasurable(
        private val id: String,
        private val desiredWidth: Int,
        private val desiredHeight: Int,
    ) : Measurable {
        var receivedConstraints: Constraints? = null
            private set
        var lastPlaceable: RecordingPlaceable? = null
            private set

        override val parentData: Any = object : LayoutIdParentData {
            override val layoutId: Any = id
        }

        override fun measure(constraints: Constraints): Placeable {
            // Re-validate constraints through Compose's real Constraints constructor just like
            // ParagraphLayoutCache.intrinsicHeight -> Constraints(...) does at runtime.
            val validated = Constraints(
                minWidth = constraints.minWidth,
                maxWidth = constraints.maxWidth,
                minHeight = constraints.minHeight,
                maxHeight = constraints.maxHeight,
            )
            receivedConstraints = validated
            val w = desiredWidth.coerceIn(validated.minWidth, validated.maxWidth)
            val h = desiredHeight.coerceIn(validated.minHeight, validated.maxHeight)
            return RecordingPlaceable(w, h).also { lastPlaceable = it }
        }

        override fun minIntrinsicWidth(height: Int): Int = desiredWidth
        override fun maxIntrinsicWidth(height: Int): Int = desiredWidth
        override fun minIntrinsicHeight(width: Int): Int {
            // Mimic ParagraphLayoutCache.intrinsicHeight(width) which throws if width < 0.
            Constraints(minWidth = 0, maxWidth = width)
            return desiredHeight
        }

        override fun maxIntrinsicHeight(width: Int): Int {
            Constraints(minWidth = 0, maxWidth = width)
            return desiredHeight
        }
    }

    private class FakeMeasureScope(
        override val density: Float = 1f,
        override val fontScale: Float = 1f,
        override val layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) : MeasureScope {
        override fun layout(
            width: Int,
            height: Int,
            alignmentLines: Map<AlignmentLine, Int>,
            rulers: (androidx.compose.ui.layout.RulerScope.() -> Unit)?,
            placementBlock: Placeable.PlacementScope.() -> Unit,
        ): MeasureResult = object : MeasureResult {
            override val width: Int = width
            override val height: Int = height
            override val alignmentLines: Map<AlignmentLine, Int> = alignmentLines
            override val rulers: (androidx.compose.ui.layout.RulerScope.() -> Unit)? = rulers
            override fun placeChildren() {
                val scope = object : Placeable.PlacementScope() {
                    override val parentWidth: Int = width
                    override val parentLayoutDirection: LayoutDirection = layoutDirection
                }
                scope.placementBlock()
            }
        }
    }

    private fun resolveAppFile(relativePath: String): File = listOf(
        File(relativePath),
        File("app/$relativePath"),
        File("viewer-host/$relativePath"),
        File("../viewer-host/$relativePath"),
        File("viewer-ui-components/$relativePath"),
        File("../viewer-ui-components/$relativePath"),
    ).firstOrNull { it.exists() } ?: File("app/$relativePath")

    @Test
    fun measureDoesNotCrashWhenLeadingAndTrailingExceedPhoneWidth() {
        // Reproduces Issue #46: 360dp phone width with 12dp leading dot and 449dp trailing row
        // (6 IconButtons + TextButton) at 1x and 2.5x font scales.
        val policy = SafeListItemMeasurePolicy(
            horizontalPadding = 16.dp,
            verticalPadding = 10.dp,
            itemSpacing = 12.dp,
            minHeight = 56.dp,
        )

        for (fontScale in listOf(1.0f, 1.5f, 2.0f, 2.5f)) {
            val scope = FakeMeasureScope(density = 1f, fontScale = fontScale)
            val leading = FakeMeasurable(SAFE_LIST_SLOT_LEADING, desiredWidth = 12, desiredHeight = 12)
            val content = FakeMeasurable(SAFE_LIST_SLOT_CONTENT, desiredWidth = 220, desiredHeight = (40 * fontScale).toInt())
            val trailing = FakeMeasurable(SAFE_LIST_SLOT_TRAILING, desiredWidth = (368 * fontScale).toInt(), desiredHeight = 48)

            val result = with(policy) {
                scope.measure(
                    measurables = listOf(leading, content, trailing),
                    constraints = Constraints(minWidth = 360, maxWidth = 360),
                )
            }
            result.placeChildren()

            assertEquals(360, result.width)
            assertTrue("Height must be >= minHeight", result.height >= 56)
            val contentConstraints = content.receivedConstraints!!
            assertTrue("Content minWidth must be >= 0", contentConstraints.minWidth >= 0)
            assertTrue(
                "Content maxWidth must be >= minWidth (was ${contentConstraints.maxWidth})",
                contentConstraints.maxWidth >= contentConstraints.minWidth,
            )
            // available = 360 - 32 = 328; leadingOccupied = 12 + 12 = 24 -> stacked content gets 304
            assertEquals("Content maxWidth should preserve headline width by stacking wide trailing", 304, contentConstraints.maxWidth)
            val contentBottom = content.lastPlaceable!!.placedAt!!.y + content.lastPlaceable!!.height
            val trailingTop = trailing.lastPlaceable!!.placedAt!!.y
            assertTrue(
                "Stacked trailing ($trailingTop) must be placed below content ($contentBottom)",
                trailingTop >= contentBottom,
            )
        }
    }

    @Test
    fun measureStacksWideTrailingOnNarrowPhoneWithoutStarvingHeadline() {
        val policy = SafeListItemMeasurePolicy(
            horizontalPadding = 16.dp,
            verticalPadding = 10.dp,
            itemSpacing = 12.dp,
            minHeight = 56.dp,
            minContentWidth = 120.dp,
        )
        val scope = FakeMeasureScope(density = 1f, fontScale = 2.0f)
        val content = FakeMeasurable(SAFE_LIST_SLOT_CONTENT, desiredWidth = 220, desiredHeight = 44)
        val trailing = FakeMeasurable(SAFE_LIST_SLOT_TRAILING, desiredWidth = 190, desiredHeight = 48)

        // 320dp phone: available = 288, single-row content would be 288 - (190 + 12) = 86 < 120 -> stack
        val result = with(policy) {
            scope.measure(
                measurables = listOf(content, trailing),
                constraints = Constraints(minWidth = 320, maxWidth = 320),
            )
        }
        result.placeChildren()

        assertEquals(320, result.width)
        assertEquals(288, content.receivedConstraints!!.maxWidth)
        assertEquals(16, content.lastPlaceable!!.placedAt!!.x)
        assertEquals(10, content.lastPlaceable!!.placedAt!!.y)
        // Stacked below top row: y = vPad(10) + topRowHeight(44) + spacing(12) = 66
        assertEquals(66, trailing.lastPlaceable!!.placedAt!!.y)
        // Right-aligned: x = 320 - 16 - 190 = 114
        assertEquals(114, trailing.lastPlaceable!!.placedAt!!.x)
        // Total height: vPad*2(20) + 44 + 12 + 48 = 124
        assertEquals(124, result.height)
    }

    @Test
    fun measureHandlesExtremeNarrowWidthsAndTightConstraintsWithoutCrashing() {
        val policy = SafeListItemMeasurePolicy()
        val narrowWidths = listOf(0, 8, 16, 32, 48, 120, 200, 240, 320, 411)

        for (density in listOf(1.0f, 2.625f, 3.0f)) {
            val scope = FakeMeasureScope(density = density, fontScale = 2.0f)
            for (maxW in narrowWidths) {
                val leading = FakeMeasurable(SAFE_LIST_SLOT_LEADING, desiredWidth = (24 * density).toInt(), desiredHeight = (24 * density).toInt())
                val content = FakeMeasurable(SAFE_LIST_SLOT_CONTENT, desiredWidth = (180 * density).toInt(), desiredHeight = (44 * density).toInt())
                val trailing = FakeMeasurable(SAFE_LIST_SLOT_TRAILING, desiredWidth = (200 * density).toInt(), desiredHeight = (48 * density).toInt())

                val result = with(policy) {
                    scope.measure(
                        measurables = listOf(leading, content, trailing),
                        constraints = Constraints(minWidth = 0, maxWidth = maxW),
                    )
                }
                result.placeChildren()

                assertEquals(maxW, result.width)
                assertTrue(result.height >= 0)
                for (m in listOf(leading, content, trailing)) {
                    val c = m.receivedConstraints!!
                    assertTrue(c.minWidth >= 0 && c.maxWidth >= c.minWidth)
                    assertTrue(c.minHeight >= 0 && c.maxHeight >= c.minHeight)
                    val pos = m.lastPlaceable!!.placedAt!!
                    assertTrue("Placed x must be >= 0 (was ${pos.x})", pos.x >= 0)
                    assertTrue("Placed y must be >= 0 (was ${pos.y})", pos.y >= 0)
                }
            }
        }
    }

    @Test
    fun measureHandlesUnboundedWidthAndTightHeight() {
        val policy = SafeListItemMeasurePolicy(
            horizontalPadding = 16.dp,
            verticalPadding = 10.dp,
            itemSpacing = 12.dp,
            minHeight = 56.dp,
        )
        val scope = FakeMeasureScope(density = 1f)

        val leading = FakeMeasurable(SAFE_LIST_SLOT_LEADING, desiredWidth = 24, desiredHeight = 24)
        val content = FakeMeasurable(SAFE_LIST_SLOT_CONTENT, desiredWidth = 140, desiredHeight = 36)
        val trailing = FakeMeasurable(SAFE_LIST_SLOT_TRAILING, desiredWidth = 80, desiredHeight = 48)

        val unbounded = with(policy) {
            scope.measure(
                measurables = listOf(leading, content, trailing),
                constraints = Constraints(minWidth = 0, maxWidth = Constraints.Infinity),
            )
        }
        unbounded.placeChildren()
        // 16 + 24 + 12 + 140 + 12 + 80 + 16 = 300
        assertEquals(300, unbounded.width)
        assertEquals(68, unbounded.height) // max(56, 48 + 20)

        val tightHeight = with(policy) {
            scope.measure(
                measurables = listOf(leading, content, trailing),
                constraints = Constraints(minWidth = 360, maxWidth = 360, minHeight = 40, maxHeight = 40),
            )
        }
        tightHeight.placeChildren()
        assertEquals(360, tightHeight.width)
        assertEquals(40, tightHeight.height)
    }

    @Test
    fun measureAllocatesExpectedContentBudgetAtNormalPhoneWidth() {
        val policy = SafeListItemMeasurePolicy(
            horizontalPadding = 16.dp,
            verticalPadding = 10.dp,
            itemSpacing = 12.dp,
            minHeight = 56.dp,
        )
        val scope = FakeMeasureScope(density = 1f)
        val leading = FakeMeasurable(SAFE_LIST_SLOT_LEADING, desiredWidth = 24, desiredHeight = 24)
        val content = FakeMeasurable(SAFE_LIST_SLOT_CONTENT, desiredWidth = 500, desiredHeight = 32)
        val trailing = FakeMeasurable(SAFE_LIST_SLOT_TRAILING, desiredWidth = 80, desiredHeight = 40)

        val result = with(policy) {
            scope.measure(
                measurables = listOf(leading, content, trailing),
                constraints = Constraints(minWidth = 400, maxWidth = 400),
            )
        }
        result.placeChildren()

        // available = 400 - 32 = 368; leadingOccupied = 24 + 12 = 36; trailingOccupied = 80 + 12 = 92
        // contentMaxWidth = 368 - 36 - 92 = 240
        assertEquals(240, content.receivedConstraints!!.maxWidth)
        assertEquals(16, leading.lastPlaceable!!.placedAt!!.x)
        assertEquals(52, content.lastPlaceable!!.placedAt!!.x)
        assertEquals(400 - 16 - 80, trailing.lastPlaceable!!.placedAt!!.x)
    }

    @Test
    fun vulnerableScreensUseSafeListItemAndPreserveTestTags() {
        val peopleSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertFalse("PeopleScreens.kt must not use fragile Material3 ListItem(", Regex("""(?<![A-Za-z0-9_])ListItem\s*\(""").containsMatchIn(peopleSrc))
        assertTrue("PeopleScreens.kt must use SafeListItem", peopleSrc.contains("SafeListItem("))
        for (tag in listOf(
            "testTagForPersonId(\"friend_row\"",
            "friend_detail_sheet",
            "testTagForPersonId(\"friend_offer_tp\"",
            "testTagForPersonId(\"friend_request_tp\"",
            "testTagForPersonId(\"friend_remove\"",
            "testTagForPersonId(\"friend_block\"",
            "testTagForPersonId(\"radar_row\"",
            "radar_selected_action_bar",
            "radar_action_teleport",
            "radar_action_block",
        )) {
            assertTrue("PeopleScreens.kt must preserve testTag $tag", peopleSrc.contains(tag))
        }

        val chatSrc = KotlinPackageSourceLookup.readPackageSource("feature-social", "app.linkpoint.viewer.ui")
        assertFalse("ChatScreen.kt must not use fragile Material3 ListItem(", Regex("""(?<![A-Za-z0-9_])ListItem\s*\(""").containsMatchIn(chatSrc))
        assertTrue("ChatScreen.kt must use SafeListItem", chatSrc.contains("SafeListItem("))
        assertTrue(
            "Group conversations must preserve the UUID-scoped group_chat_item_ tag via the nil-safe helper",
            chatSrc.contains(".testTagForGroupId(\"group_chat_item\", g.id)"),
        )

        val moreSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui") +
            "\n" +
            KotlinPackageSourceLookup.readPackageSource("feature-social", "app.linkpoint.viewer.ui")
        assertFalse("MoreScreens.kt must not use fragile Material3 ListItem(", Regex("""(?<![A-Za-z0-9_])ListItem\s*\(""").containsMatchIn(moreSrc))
        assertTrue("MoreScreens.kt must use SafeListItem", moreSrc.contains("SafeListItem("))
        assertTrue("MoreScreens.kt must preserve contact_open_profile_ tag", moreSrc.contains(".testTagForContactId(\"contact_open_profile\", c.id)"))
        assertTrue("MoreScreens.kt must preserve blocked_unblock_ tag", moreSrc.contains("blocked_unblock_"))

        val infoSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertFalse("InfoScreens.kt must not use fragile Material3 ListItem(", Regex("""(?<![A-Za-z0-9_])ListItem\s*\(""").containsMatchIn(infoSrc))
        assertTrue("InfoScreens.kt must use SafeListItem", infoSrc.contains("SafeListItem("))

        val areaSearchSrc = KotlinPackageSourceLookup.readPackageSource("feature-world-tools", "app.linkpoint.viewer.ui")
        for (tag in listOf("area_search_row_", "area_search_touch_", "area_search_stand_", "area_search_sit_", "area_search_inspect_")) {
            assertTrue("AreaSearchPanel.kt must preserve testTag $tag", areaSearchSrc.contains(tag))
        }
    }

    @Test
    fun noRawMaterial3ListItemAnywhereInUi() {
        // Issues #46/#55: Material3 ListItemMeasurePolicy can throw
        // IllegalArgumentException (maxWidth >= minWidth) whenever leading +
        // trailing + padding exceed the available width. Every row uses
        // SafeListItem instead; keep it that way across all non-wear viewer UI roots.
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveViewerUiDirs(repoRoot)
        val ktFiles = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)
        assertTrue("Expected Kotlin UI source files across $uiDirs", ktFiles.isNotEmpty())
        val rawListItemRegex = Regex("""(?<![A-Za-z0-9_])ListItem\s*\(""")
        val violations = mutableListOf<String>()
        for ((relPath, file) in ktFiles) {
            val content = file.readText()
            for (match in rawListItemRegex.findAll(content)) {
                val lineNum = content.substring(0, match.range.first).count { it == '\n' } + 1
                violations += "$relPath:$lineNum"
            }
            if (content.contains("import androidx.compose.material3.ListItem")) {
                violations += "$relPath:import"
            }
        }
        assertTrue(
            "Raw Material3 ListItem found (use SafeListItem): $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun safeListItemDisablesDefaultCardBorders() {
        val safeListItemFile = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/components/SafeListItem.kt")
        assertTrue("Expected SafeListItem.kt at $safeListItemFile", safeListItemFile.exists())
        val src = safeListItemFile.readText()
        val themedSurfaceCallCount = Regex("""\bThemedSurface\s*\(""").findAll(src).count()
        val disabledBorderCount = Regex("""\buseDefaultBorder\s*=\s*false\b""").findAll(src).count()
        val brutalistOptOutCount = Regex("""\ballowBorderlessInBrutalist\s*=\s*true\b""").findAll(src).count()
        assertTrue("SafeListItem must delegate to at least one ThemedSurface", themedSurfaceCallCount >= 2)
        assertEquals(
            "Every ThemedSurface call in SafeListItem must pass useDefaultBorder = false so list rows never draw default card borders",
            themedSurfaceCallCount,
            disabledBorderCount,
        )
        assertEquals(
            "Every ThemedSurface call in SafeListItem must pass allowBorderlessInBrutalist = true so Brutalist mode does not force card borders on list rows",
            themedSurfaceCallCount,
            brutalistOptOutCount,
        )

        assertTrue("LayoutPacks.ALL must include BRUTALIST", LayoutPacks.BRUTALIST in LayoutPacks.ALL)
        val palette = Palettes.ALL.first { !it.light }
        for (pack in LayoutPacks.ALL) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, scheme, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                for (role in listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE)) {
                    for (containerColor in listOf(Color.Transparent, scheme.primaryContainer.copy(alpha = 0.25f))) {
                        val (style, surfacePolicy) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = scheme,
                            glassEnabled = false,
                            role = role,
                            containerColor = containerColor,
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = true,
                        )
                        assertNull(
                            "SafeListItem backing surface (pack=${pack.key}, role=$role, highContrast=$highContrast, container=$containerColor) must not draw a default border",
                            style.border,
                        )
                        assertNull(
                            "SafeListItem backdrop policy (pack=${pack.key}, role=$role, highContrast=$highContrast, container=$containerColor) must not draw a default border",
                            surfacePolicy.surfaceBorder,
                        )
                    }
                }
            }
        }
    }
}
