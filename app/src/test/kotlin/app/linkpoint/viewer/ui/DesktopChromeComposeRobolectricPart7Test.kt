package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.DesktopShadowSpec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricPart7Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun desktopMenuButtonsRow_chevronClicksAndVerticalWheelScroll_workInLtrAndRtlWithoutLeaking() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var leakedScrolls = 0
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scrollStartCd = context.getString(R.string.shell_desktop_strip_scroll_start)
        val scrollEndCd = context.getString(R.string.shell_desktop_strip_scroll_end)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    Box(
                        Modifier
                            .size(width = 520.dp, height = 160.dp)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll && event.changes.any { !it.isConsumed }) {
                                            leakedScrolls++
                                        }
                                    }
                                }
                            },
                    ) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Overflowing chevron button must not inflate the menu row to the 160.dp container height.
        val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Menu row height (${menuRowBounds.height}) must remain compact and bounded below container height",
            menuRowBounds.height < 120.dp,
        )

        // End chevron exposes Role.Button semantics + localized contentDescription and scrolls forward on click.
        val endChevron = composeRule.onNodeWithTag("desktop_menu_overflow_end").assertIsDisplayed()
        assertEquals(
            Role.Button,
            endChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
        )
        val _ = endChevron.assertContentDescriptionEquals(scrollEndCd)
        val initialScroll = horizontalScrollValue("desktop_menu_buttons_row")
        assertEquals("Menu strip should start at scroll offset 0", 0f, initialScroll, 0.5f)

        val _ = endChevron.performClick()
        composeRule.waitForIdle()
        val afterEndClick = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue(
            "Clicking end chevron must scroll menu strip forward (got $afterEndClick)",
            afterEndClick > 0f,
        )

        val startChevron = composeRule.onNodeWithTag("desktop_menu_overflow_start").assertIsDisplayed()
        assertEquals(
            Role.Button,
            startChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
        )
        val _ = startChevron.assertContentDescriptionEquals(scrollStartCd)

        val _ = startChevron.performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Clicking start chevron must scroll menu strip back to 0",
            0f,
            horizontalScrollValue("desktop_menu_buttons_row"),
            0.5f,
        )
        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()

        // Vertical mouse wheel scrolls horizontally and consumes the event with zero leakage.
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        val afterWheelForward = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue(
            "Positive vertical wheel delta must scroll menu strip forward (got $afterWheelForward)",
            afterWheelForward > 0f,
        )
        assertEquals("Handled vertical wheel scroll must not leak to viewport", 0, leakedScrolls)

        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = -4f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Negative vertical wheel delta must scroll menu strip back to 0",
            0f,
            horizontalScrollValue("desktop_menu_buttons_row"),
            0.5f,
        )
        assertEquals("Handled reverse vertical wheel scroll must not leak to viewport", 0, leakedScrolls)

        // RTL: vertical wheel forward still increases logical scroll offset without inverting, and start chevron scrolls back.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        val afterRtlWheel = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue(
            "In RTL, positive vertical wheel delta must advance scroll offset forward (got $afterRtlWheel)",
            afterRtlWheel > 0f,
        )
        assertEquals("RTL vertical wheel scroll must not leak to viewport", 0, leakedScrolls)

        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "In RTL, clicking start chevron must decrease scroll offset (before=$afterRtlWheel, after=${horizontalScrollValue("desktop_menu_buttons_row")})",
            horizontalScrollValue("desktop_menu_buttons_row") < afterRtlWheel,
        )
    }

    @Test
    fun desktopTaskbarOverflowStrips_chevronClicksAndVerticalWheelScroll_workForFloaterPillsAndDockButtons() {
        val openFloaters = defaultDesktopFloaters().mapIndexed { index, floater ->
            floater.copy(isOpen = true, isFocused = index == 0)
        }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var leakedScrolls = 0
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scrollStartCd = context.getString(R.string.shell_desktop_strip_scroll_start)
        val scrollEndCd = context.getString(R.string.shell_desktop_strip_scroll_end)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        Modifier
                            .size(width = 720.dp, height = 160.dp)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll && event.changes.any { !it.isConsumed }) {
                                            leakedScrolls++
                                        }
                                    }
                                }
                            },
                    ) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = openFloaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val strips = listOf(
            Triple(
                "desktop_taskbar_floater_pills",
                "desktop_taskbar_floater_pills_overflow_start",
                "desktop_taskbar_floater_pills_overflow_end",
            ),
            Triple(
                "desktop_taskbar_dock_buttons",
                "desktop_taskbar_dock_overflow_start",
                "desktop_taskbar_dock_overflow_end",
            ),
        )

        for ((stripTag, startTag, endTag) in strips) {
            val stripBounds = composeRule.onNodeWithTag(stripTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "$stripTag height (${stripBounds.height}) must stay bounded to taskbar height",
                stripBounds.height < 100.dp,
            )

            // Chevron click forward + backward + Role.Button semantics + localized labels.
            val endChevron = composeRule.onNodeWithTag(endTag).assertIsDisplayed()
            assertEquals(
                Role.Button,
                endChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )
            val _ = endChevron.assertContentDescriptionEquals(scrollEndCd)
            val _ = endChevron.performClick()
            composeRule.waitForIdle()
            val afterEndClick = horizontalScrollValue(stripTag)
            assertTrue("$stripTag end chevron click must scroll forward (got $afterEndClick)", afterEndClick > 0f)

            val startChevron = composeRule.onNodeWithTag(startTag).assertIsDisplayed()
            assertEquals(
                Role.Button,
                startChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )
            val _ = startChevron.assertContentDescriptionEquals(scrollStartCd)
            val _ = startChevron.performClick()
            composeRule.waitForIdle()
            assertEquals("$stripTag start chevron click must return to 0", 0f, horizontalScrollValue(stripTag), 0.5f)

            // Vertical mouse wheel forward + backward with zero leakage.
            val _ = composeRule.onNodeWithTag(stripTag).performMouseInput {
                moveTo(center)
                scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
            }
            composeRule.waitForIdle()
            val afterWheel = horizontalScrollValue(stripTag)
            assertTrue("$stripTag vertical wheel must scroll forward (got $afterWheel)", afterWheel > 0f)
            assertEquals("$stripTag wheel scroll must not leak to viewport", 0, leakedScrolls)

            val _ = composeRule.onNodeWithTag(stripTag).performMouseInput {
                moveTo(center)
                scroll(delta = -4f, scrollWheel = ScrollWheel.Vertical)
            }
            composeRule.waitForIdle()
            assertEquals("$stripTag reverse vertical wheel must return to 0", 0f, horizontalScrollValue(stripTag), 0.5f)
            assertEquals("$stripTag reverse wheel scroll must not leak to viewport", 0, leakedScrolls)
        }

        // RTL: dock strip wheel scroll and end chevron click still advance forward without inverting or leaking.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val afterRtlClick = horizontalScrollValue("desktop_taskbar_dock_buttons")
        assertTrue("RTL dock end chevron click must advance forward (got $afterRtlClick)", afterRtlClick > 0f)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        assertTrue(
            "RTL dock vertical wheel must not invert scroll direction",
            horizontalScrollValue("desktop_taskbar_dock_buttons") >= afterRtlClick,
        )
        assertEquals("RTL taskbar wheel scroll must not leak to viewport", 0, leakedScrolls)
    }

    @Test
    fun desktopOverflowStrips_nonOverflowingStrip_doesNotSwallowVerticalWheelScroll() {
        var leakedScrolls = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(
                    Modifier
                        .size(width = 1024.dp, height = 160.dp)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    if (event.type == PointerEventType.Scroll && event.changes.any { !it.isConsumed }) {
                                        leakedScrolls++
                                    }
                                }
                            }
                        },
                ) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_overflow_end").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Non-overflowing menu strip must not swallow unrelated vertical wheel events (leakedScrolls=$leakedScrolls)",
            leakedScrolls > 0,
        )
    }

    @Test
    fun desktopMenuButtonsRow_retroOsOverflowChevrons_render48dpBevelSkipFadeAndScrollInLtrAndRtl() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null

        composeRule.setContent {
            inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95"),
                    layout = LayoutPacks.RETRO_OS,
                ) {
                    Box(Modifier.size(width = 520.dp, height = 160.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Win95 menu row height (${menuRowBounds.height}) must remain bounded below container height",
            menuRowBounds.height < 120.dp,
        )

        assertRetroOsStripSkipsFadeMaskAndFlatDividers("desktop_menu_buttons_row")
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = false)

        // Press polarity: raised at rest -> sunken while pressed -> raised on cancel.
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = true)

        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = false)

        // LTR click scrolling forward and back.
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performClick()
        composeRule.waitForIdle()
        val afterEndClick = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue("Win95 menu end chevron click must scroll forward (got $afterEndClick)", afterEndClick > 0f)

        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_start", expectedSunken = false)
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Win95 menu start chevron click must scroll back to 0",
            0f,
            horizontalScrollValue("desktop_menu_buttons_row"),
            0.5f,
        )
        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()

        // RTL click scrolling and skipped fade mask.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        assertRetroOsStripSkipsFadeMaskAndFlatDividers("desktop_menu_buttons_row")
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = false)

        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performClick()
        composeRule.waitForIdle()
        val afterRtlEndClick = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue("Win95 RTL menu end chevron click must scroll forward (got $afterRtlEndClick)", afterRtlEndClick > 0f)

        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_start", expectedSunken = false)
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Win95 RTL menu start chevron click must decrease scroll offset",
            horizontalScrollValue("desktop_menu_buttons_row") < afterRtlEndClick,
        )

        // Keyboard focusability: menu overflow chevron accepts focus under InputMode.Keyboard.
        composeRule.runOnUiThread {
            val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end")
            .performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").assertIsFocused()
    }

    @Test
    fun desktopTaskbarOverflowStrips_retroOsOverflowChevrons_render48dpBevelSkipFadeAndScrollInLtrAndRtl() {
        val openFloaters = defaultDesktopFloaters().mapIndexed { index, floater ->
            floater.copy(isOpen = true, isFocused = index == 0)
        }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null

        composeRule.setContent {
            inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95"),
                    layout = LayoutPacks.RETRO_OS,
                ) {
                    Box(Modifier.size(width = 720.dp, height = 160.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = openFloaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val strips = listOf(
            Triple(
                "desktop_taskbar_floater_pills",
                "desktop_taskbar_floater_pills_overflow_start",
                "desktop_taskbar_floater_pills_overflow_end",
            ),
            Triple(
                "desktop_taskbar_dock_buttons",
                "desktop_taskbar_dock_overflow_start",
                "desktop_taskbar_dock_overflow_end",
            ),
        )

        for ((stripTag, startTag, endTag) in strips) {
            val stripBounds = composeRule.onNodeWithTag(stripTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "Win95 $stripTag height (${stripBounds.height}) must stay bounded to taskbar height",
                stripBounds.height < 100.dp,
            )

            assertRetroOsStripSkipsFadeMaskAndFlatDividers(stripTag)
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = false)

            val _ = composeRule.onNodeWithTag(endTag).performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = true)

            val _ = composeRule.onNodeWithTag(endTag).performTouchInput { cancel() }
            composeRule.waitForIdle()
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = false)

            val _ = composeRule.onNodeWithTag(endTag).performClick()
            composeRule.waitForIdle()
            val afterEndClick = horizontalScrollValue(stripTag)
            assertTrue("Win95 $stripTag end chevron click must scroll forward (got $afterEndClick)", afterEndClick > 0f)

            assertRetroOsOverflowChevronChrome(startTag, expectedSunken = false)
            val _ = composeRule.onNodeWithTag(startTag).performClick()
            composeRule.waitForIdle()
            assertEquals("Win95 $stripTag start chevron click must return to 0", 0f, horizontalScrollValue(stripTag), 0.5f)
        }

        // RTL: dock and floater strips keep 48dp beveled chevrons, skip fade masks, and scroll on click.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for ((stripTag, startTag, endTag) in strips) {
            assertRetroOsStripSkipsFadeMaskAndFlatDividers(stripTag)
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = false)

            val _ = composeRule.onNodeWithTag(endTag).performClick()
            composeRule.waitForIdle()
            val afterRtlEndClick = horizontalScrollValue(stripTag)
            assertTrue("Win95 RTL $stripTag end chevron click must scroll forward (got $afterRtlEndClick)", afterRtlEndClick > 0f)

            assertRetroOsOverflowChevronChrome(startTag, expectedSunken = false)
            val _ = composeRule.onNodeWithTag(startTag).performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Win95 RTL $stripTag start chevron click must decrease scroll offset",
                horizontalScrollValue(stripTag) < afterRtlEndClick,
            )
        }

        // Keyboard focusability: taskbar floater pill and dock overflow chevrons accept focus.
        composeRule.runOnUiThread {
            val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        }
        composeRule.waitForIdle()
        for ((_, _, endTag) in strips) {
            val _ = composeRule.onNodeWithTag(endTag)
                .performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(endTag).assertIsFocused()
        }
    }

    @Test
    fun desktopTaskbar_rendersUnreadBadgesOnOpenAndMinimizedCommunicationPills() {
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true, unreadCount = 5)
                "friends" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false, unreadCount = 120)
                "groups" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false, unreadCount = 0)
                "notices" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false, unreadCount = -3)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false, unreadCount = 0)
            }
        }
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titleById = floaters.associate { it.id to appContext.getString(it.titleRes) }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chatPill = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val chatConfig = chatPill.fetchSemanticsNode().config
        assertEquals(Role.Button, chatConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(true, chatConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Active window, 5 unread", chatConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("chat")), chatConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        val friendsPill = composeRule.onNodeWithTag("desktop_floater_pill_friends_minimized")
        val friendsConfig = friendsPill.fetchSemanticsNode().config
        assertEquals(Role.Button, friendsConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(false, friendsConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Minimized, 120 unread", friendsConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("friends")), friendsConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        val groupsPill = composeRule.onNodeWithTag("desktop_floater_pill_groups_unfocused")
        val groupsConfig = groupsPill.fetchSemanticsNode().config
        assertEquals(Role.Button, groupsConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(false, groupsConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Open", groupsConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("groups")), groupsConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        val noticesPill = composeRule.onNodeWithTag("desktop_floater_pill_notices_unfocused")
        val noticesConfig = noticesPill.fetchSemanticsNode().config
        assertEquals(Role.Button, noticesConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(false, noticesConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Open", noticesConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("notices")), noticesConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        // Badges must not form stray non-clickable TalkBack focus stops in the merged tree.
        composeRule.onNodeWithTag("desktop_floater_pill_badge_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_pill_badge_friends").assertDoesNotExist()

        // Visual badges and formatted count text remain rendered in the unmerged tree.
        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_badge_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(
                hasText("5") and hasAnyAncestor(hasTestTag("desktop_floater_pill_badge_chat")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
        val _ = friendsPill.performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_badge_friends", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(
                hasText("99+") and hasAnyAncestor(hasTestTag("desktop_floater_pill_badge_friends")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
        composeRule
            .onNodeWithTag("desktop_floater_pill_badge_groups", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule
            .onNodeWithTag("desktop_floater_pill_badge_notices", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun desktopTaskbar_rendersUnreadBadgeOnStargateLockBarPill() {
        val stargatePalette = Palettes.byKey("stargate_sg1")
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true, unreadCount = 4)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false, unreadCount = 0)
            }
        }
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val chatTitle = appContext.getString(floaters.first { it.id == "chat" }.titleRes)

        composeRule.setContent {
            LinkpointTheme(
                palette = stargatePalette,
                layout = LayoutPacks.STARGATE,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chatPill = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val chatConfig = chatPill.fetchSemanticsNode().config
        assertEquals(Role.Button, chatConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(true, chatConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Active window, 4 unread", chatConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(chatTitle), chatConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        composeRule.onNodeWithTag("desktop_floater_pill_badge_chat").assertDoesNotExist()

        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_stargate_lock_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_badge_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(
                hasText("4") and hasAnyAncestor(hasTestTag("desktop_floater_pill_badge_chat")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    fun desktopChrome_disablesOfflineDockButtonsAndWorldMenuActions() {
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        val dispatchedActions = mutableListOf<DesktopMenuAction>()
        val offlineDockButtons = defaultDesktopDockButtons(isConnected = false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                dockButtons = offlineDockButtons,
                                isConnected = false,
                                clockText = "14:25",
                                onDockButtonClick = { clickedDockButtons += it },
                                onMenuAction = { dispatchedActions += it },
                            ),
                        ),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (disabledId in listOf("home", "fly", "sit")) {
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_$disabledId").assertIsNotEnabled()
        }
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_input").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertIsNotEnabled()
        for (enabledId in listOf("snap", "mini", "inv", "ao", "sun")) {
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_$enabledId").assertIsEnabled()
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()

        for (disabledItemId in listOf("world_teleport_home", "world_fly", "world_sit")) {
            val _ = composeRule.onNodeWithTag("desktop_menu_item_$disabledItemId").assertIsNotEnabled()
        }
        for (enabledItemId in listOf("world_map", "world_minimap", "world_places", "world_environment", "world_parcel")) {
            val _ = composeRule.onNodeWithTag("desktop_menu_item_$enabledItemId").assertIsEnabled()
        }

        assertTrue(clickedDockButtons.isEmpty())
        assertTrue(dispatchedActions.isEmpty())
    }

    @Test
    fun desktopInlineChatInput_guardsEnterRepeatsModifiersAndKeyUpWhilePreservingEscape() {
        val sounds = mutableListOf<UiInteractionSound>()
        val parentBubbledEvents = mutableListOf<Pair<Int, Int>>()
        var submissions = 0
        var viewportFocusReturns = 0

        fun rawKeyEvent(
            action: Int,
            keyCode: Int,
            repeatCount: Int = 0,
            metaState: Int = 0,
        ): KeyEvent = KeyEvent(
            android.view.KeyEvent(0L, 0L, action, keyCode, repeatCount, metaState),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        modifier = Modifier.onKeyEvent { event ->
                            parentBubbledEvents += event.nativeKeyEvent.action to event.nativeKeyEvent.keyCode
                            false
                        },
                    ) {
                        DesktopInlineChatInput(
                            value = "Hello nearby",
                            onValueChange = {},
                            onSubmit = { submissions++ },
                            minWidth = 180.dp,
                            maxWidth = 320.dp,
                            height = 48.dp,
                            onReturnFocusToViewport = { viewportFocusReturns++ },
                            submitSound = UiInteractionSound.BUTTON_TAP,
                        )
                    }
                }
            }
        }

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        sounds.clear()

        // Initial unmodified Enter submits once with submitSound.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        // Held Enter repeats are consumed without re-submitting or replaying sound.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 1),
            ),
        )
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 2),
            ),
        )
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        // Matching KeyUp is consumed without submitting or bubbling to parent.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(1, submissions)
        assertTrue(parentBubbledEvents.isEmpty())

        // Initial unmodified NumPadEnter submits once; repeat and KeyUp are consumed cleanly.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    repeatCount = 0,
                ),
            ),
        )
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    repeatCount = 1,
                ),
            ),
        )
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    repeatCount = 0,
                ),
            ),
        )
        assertEquals(2, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP), sounds)
        assertTrue(parentBubbledEvents.isEmpty())

        // Modified Enter combinations (Shift, Ctrl, Alt) must pass through onPreviewKeyEvent
        // without replaying submitSound (unlike unmodified initial Enter KeyDown).
        for (metaState in listOf(
            android.view.KeyEvent.META_SHIFT_ON,
            android.view.KeyEvent.META_CTRL_ON,
            android.view.KeyEvent.META_ALT_ON,
        )) {
            val _ = input.performKeyPress(
                rawKeyEvent(
                    action = android.view.KeyEvent.ACTION_DOWN,
                    keyCode = android.view.KeyEvent.KEYCODE_ENTER,
                    repeatCount = 0,
                    metaState = metaState,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            "Modified Enter must not trigger DesktopInlineChatInput's preview submitSound",
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP),
            sounds,
        )
        assertTrue(
            "At least one modified Enter must bubble to parent key handler when not handled by BasicTextField",
            parentBubbledEvents.isNotEmpty(),
        )

        // Escape still clears focus and returns focus to the viewport.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ESCAPE, repeatCount = 0),
            ),
        )
        composeRule.waitForIdle()
        val _ = input.assertIsNotFocused()
        assertEquals(1, viewportFocusReturns)
    }

    @Test
    fun desktopInlineChatInput_disabledOfflineBlocksTypingSubmitAndAudioWhileShowingOfflinePlaceholder() {
        val sounds = mutableListOf<UiInteractionSound>()
        var submissions = 0
        var valueChanges = 0
        var viewportFocusReturns = 0
        var inputFocused = false
        var enabled by mutableStateOf(false)
        var draft by mutableStateOf("")
        val expectedOfflinePlaceholder = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.quick_reply_error_offline)

        fun rawKeyEvent(
            action: Int,
            keyCode: Int,
        ): KeyEvent = KeyEvent(android.view.KeyEvent(0L, 0L, action, keyCode, 0, 0))

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    DesktopInlineChatInput(
                        value = draft,
                        onValueChange = {
                            valueChanges++
                            draft = it
                        },
                        onSubmit = { submissions++ },
                        minWidth = 180.dp,
                        maxWidth = 320.dp,
                        height = 48.dp,
                        enabled = enabled,
                        onFocusChanged = { inputFocused = it },
                        onReturnFocusToViewport = { viewportFocusReturns++ },
                        submitSound = UiInteractionSound.BUTTON_TAP,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        val _ = input.assertIsNotEnabled()
        val _ = sayButton.assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(expectedOfflinePlaceholder, useUnmergedTree = true).assertIsDisplayed()

        // Clicking disabled SAY button must not submit or play submitSound.
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Disabled SAY button must not play submitSound", sounds.isEmpty())

        // Pressing Enter on disabled input must not submit or play submitSound.
        val _ = input.performKeyPress(
            rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER),
        )
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Enter on disabled input must not play submitSound", sounds.isEmpty())
        assertEquals(0, valueChanges)

        // Enable, type a draft while focused, then disconnect: draft is preserved and Escape still returns focus.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        val _ = input.assertIsEnabled()
        val _ = sayButton.assertIsEnabled()
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        input.performTextInput("Unsent draft")
        composeRule.waitForIdle()
        assertEquals("Unsent draft", draft)

        composeRule.runOnUiThread { enabled = false }
        composeRule.waitForIdle()
        val _ = input.assertIsNotEnabled()
        assertFalse("Disabling Quick Chat input must release focus", inputFocused)
        val _ = sayButton.assertIsNotEnabled()
        assertEquals("Unsent draft", draft)
        assertEquals(
            "Disabling a focused Quick Chat input must return focus to the viewport",
            1,
            viewportFocusReturns,
        )
        val _ = sayButton.performClick()
        val _ = input.performKeyPress(
            rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER),
        )
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Offline submit attempts must not play submitSound", sounds.isEmpty())

        // Reconnect: preserved draft can now be submitted normally with submitSound.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        assertEquals("Unsent draft", draft)
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)
    }

    @Test
    fun artDecoDesktopBars_renderGildedRuleDividersOnlyForRuleRailPack() {
        var currentPack by mutableStateOf(LayoutPacks.RULE_RAIL)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = currentPack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Art Deco Desktop Body")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_bar_art_deco_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_art_deco_divider").assertIsDisplayed()

        val nonArtDecoPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
        )
        for (pack in nonArtDecoPacks) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_art_deco_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_art_deco_divider").assertDoesNotExist()
        }
    }

    @Test
    fun cyberpunkDesktopBars_renderTelemetryRuleDividersOnlyForCyberpunkPack() {
        var currentPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var currentTelemetry by mutableStateOf<ShellTelemetrySummary?>(
            ShellTelemetrySummary(
                fps = 48,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("cyber_ice"),
                layout = currentPack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ).copy(telemetry = currentTelemetry),
                    ) {
                        Text("Cyberpunk Desktop Body")
                    }
                }
            }
        }

        // Connected FPS telemetry mode
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_cyberpunk_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cyberpunk_divider").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_menu_bar_art_deco_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_art_deco_divider").assertDoesNotExist()

        // Offline destination-index fallback mode
        composeRule.runOnUiThread { currentTelemetry = null }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_cyberpunk_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cyberpunk_divider").assertIsDisplayed()

        // Sibling packs must not render Cyberpunk desktop bar dividers
        val nonCyberpunkPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.PRESS,
            LayoutPacks.TERMINAL,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
        )
        for (pack in nonCyberpunkPacks) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_cyberpunk_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cyberpunk_divider").assertDoesNotExist()
        }
    }

    @Test
    fun stargateDesktopBars_suppressBarBorderWhileRenderingStargateDividers() {
        val stargatePalettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
        )
        var currentPalette by mutableStateOf(stargatePalettes.first())

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette,
                layout = LayoutPacks.STARGATE,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = LayoutPacks.STARGATE.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Stargate Desktop Body")
                    }
                }
            }
        }

        for (palette in stargatePalettes) {
            composeRule.runOnUiThread { currentPalette = palette }
            composeRule.waitForIdle()

            val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val _ = composeRule.onNodeWithTag("desktop_menu_bar_stargate_divider").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_stargate_divider").assertIsDisplayed()

            val menuBarModifiers = menuBarNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }
            val taskbarModifiers = taskbarNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }
            assertFalse(
                "DesktopMenuBar must suppress 4-sided BorderModifierNodeElement under Stargate (${palette.key}): $menuBarModifiers",
                menuBarModifiers.any { it.contains("BorderModifierNodeElement") },
            )
            assertFalse(
                "DesktopTaskbar must suppress 4-sided BorderModifierNodeElement under Stargate (${palette.key}): $taskbarModifiers",
                taskbarModifiers.any { it.contains("BorderModifierNodeElement") },
            )
        }
    }

    @Test
    fun fullBleedFrostedDesktopBars_suppressFourSidedRimAndRenderViewportHairlines() {
        var currentPack by mutableStateOf(LayoutPacks.POLISHED)
        var currentPaletteKey by mutableStateOf("material_design_dark")
        var glassEnabled by mutableStateOf(true)
        var forceHighContrastLocal by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = glassEnabled,
            ) {
                CompositionLocalProvider(
                    LocalHighContrastEnabled provides (LocalHighContrastEnabled.current || forceHighContrastLocal),
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = currentPack.navChrome,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        ) {
                            Text("Full-Bleed Frosted Desktop Body")
                        }
                    }
                }
            }
        }

        val fullBleedFrostedPacks = listOf(
            LayoutPacks.POLISHED to "material_design_dark",
            LayoutPacks.PSP_XMB to "xmb_wave",
        )
        for ((pack, paletteKey) in fullBleedFrostedPacks) {
            composeRule.runOnUiThread {
                currentPack = pack
                currentPaletteKey = paletteKey
                glassEnabled = true
                forceHighContrastLocal = false
            }
            composeRule.waitForIdle()

            val menuGlass = composeRule.onNodeWithTag("desktop_menu_bar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            assertFalse(
                "${pack.key} full-bleed menu bar must suppress 4-sided frosted rim",
                menuGlass.drawRim,
            )
            assertEquals(0.dp, menuGlass.cornerRadius)

            val taskbarGlass = composeRule.onNodeWithTag("desktop_taskbar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            assertFalse(
                "${pack.key} full-bleed taskbar must suppress 4-sided frosted rim",
                taskbarGlass.drawRim,
            )
            assertEquals(0.dp, taskbarGlass.cornerRadius)

            val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
            val menuDividerNode = composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider")
            val _ = menuDividerNode.assertIsDisplayed()
            val menuDividerBounds = menuDividerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.key} menu bar hairline divider must sit at the bottom viewport-facing edge " +
                    "(dividerBottom=${menuDividerBounds.bottom}, menuBottom=${menuBounds.bottom})",
                kotlin.math.abs((menuBounds.bottom - menuDividerBounds.bottom).value) <= 1f,
            )

            val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
            val taskbarDividerNode = composeRule.onNodeWithTag("desktop_taskbar_frosted_divider")
            val _ = taskbarDividerNode.assertIsDisplayed()
            val taskbarDividerBounds = taskbarDividerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.key} taskbar hairline divider must sit at the top viewport-facing edge " +
                    "(dividerTop=${taskbarDividerBounds.top}, taskbarTop=${taskbarBounds.top})",
                kotlin.math.abs((taskbarDividerBounds.top - taskbarBounds.top).value) <= 1f,
            )

            // High-contrast mode with glass enabled must keep drawRim = false while retaining viewport hairlines.
            composeRule.runOnUiThread { forceHighContrastLocal = true }
            composeRule.waitForIdle()
            val hcMenuGlass = composeRule.onNodeWithTag("desktop_menu_bar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            val hcTaskbarGlass = composeRule.onNodeWithTag("desktop_taskbar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            assertFalse("${pack.key} high-contrast menu bar must keep drawRim = false", hcMenuGlass.drawRim)
            assertFalse("${pack.key} high-contrast taskbar must keep drawRim = false", hcTaskbarGlass.drawRim)
            val _ = composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_frosted_divider").assertIsDisplayed()

            // When glass effects are disabled, both bars skip themedLiquidGlass and the frosted hairline dividers.
            composeRule.runOnUiThread {
                forceHighContrastLocal = false
                glassEnabled = false
            }
            composeRule.waitForIdle()
            val fallbackMenuGlass = composeRule.onNodeWithTag("desktop_menu_bar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
            val fallbackTaskbarGlass = composeRule.onNodeWithTag("desktop_taskbar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
            assertTrue(
                "${pack.key} menu bar must skip themedLiquidGlass when glassEnabled = false",
                fallbackMenuGlass.isEmpty(),
            )
            assertTrue(
                "${pack.key} taskbar must skip themedLiquidGlass when glassEnabled = false",
                fallbackTaskbarGlass.isEmpty(),
            )
            composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_frosted_divider").assertDoesNotExist()
        }
    }

    @Test
    fun frostedCapsuleDesktopBars_retainFourSidedRimAndOmitFullBleedHairlines() {
        var currentPack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var currentPaletteKey by mutableStateOf("liquid_glass")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = true,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Capsule Frosted Desktop Body")
                    }
                }
            }
        }

        val capsuleFrostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS to "liquid_glass",
            LayoutPacks.ORBITAL to "orbital_dark",
        )
        for ((pack, paletteKey) in capsuleFrostedPacks) {
            composeRule.runOnUiThread {
                currentPack = pack
                currentPaletteKey = paletteKey
            }
            composeRule.waitForIdle()

            val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").fetchSemanticsNode()
            val menuGlass = menuBarNode
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").fetchSemanticsNode()
            val taskbarGlass = taskbarNode
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            if (pack.navChrome == NavChrome.ORBITAL_HUD) {
                assertFalse(
                    "${pack.key} floating capsule menu bar must suppress generic frosted rim when Orbital accent border is drawn",
                    menuGlass.drawRim,
                )
                assertFalse(
                    "${pack.key} floating capsule taskbar must suppress generic frosted rim when Orbital accent border is drawn",
                    taskbarGlass.drawRim,
                )
                assertTrue(
                    "${pack.key} floating capsule menu bar must render its explicit Orbital BorderModifierNodeElement",
                    menuBarNode.observedBorders().isNotEmpty(),
                )
                assertTrue(
                    "${pack.key} floating capsule taskbar must render its explicit Orbital BorderModifierNodeElement",
                    taskbarNode.observedBorders().isNotEmpty(),
                )
            } else {
                assertTrue(
                    "${pack.key} floating capsule menu bar must retain 4-sided frosted rim",
                    menuGlass.drawRim,
                )
                assertTrue(
                    "${pack.key} floating capsule taskbar must retain 4-sided frosted rim",
                    taskbarGlass.drawRim,
                )
            }

            composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_frosted_divider").assertDoesNotExist()
        }
    }

    @Test
    fun swissGridDesktopBars_suppressFourSidedBorderAndRenderSingleEdgeHairlines() {
        var currentPack by mutableStateOf(LayoutPacks.SWISS)
        var highContrast by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = currentPack,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Swiss Grid Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val swissLook = requireNotNull(capturedLook)
        assertTrue("Swiss Grid look must enable flatOverlayChrome", swissLook.flatOverlayChrome)
        val telemetryChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = swissLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(swissLook),
            isChamfer = swissLook.look.card == CardStyle.CHAMFER,
            flatOverlayChrome = swissLook.flatOverlayChrome,
            chamferMode = swissLook.chamferMode,
        )
        assertEquals(DesktopShadowSpec.NONE, telemetryChrome.dropdownShadow)
        assertEquals(0.dp, telemetryChrome.dropdownShadowElevation)

        val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = menuBarNode.assertHeightIsAtLeast(DESKTOP_MIN_TARGET_SIZE)
        val _ = taskbarNode.assertHeightIsAtLeast(DESKTOP_MIN_TARGET_SIZE)
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()

        val menuBarModifiers = menuBarNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        val taskbarModifiers = taskbarNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        assertFalse(
            "DesktopMenuBar must suppress 4-sided BorderModifierNodeElement under Swiss Grid: $menuBarModifiers",
            menuBarModifiers.any { it.contains("BorderModifierNodeElement") },
        )
        assertFalse(
            "DesktopTaskbar must suppress 4-sided BorderModifierNodeElement under Swiss Grid: $taskbarModifiers",
            taskbarModifiers.any { it.contains("BorderModifierNodeElement") },
        )

        val menuBounds = menuBarNode.getUnclippedBoundsInRoot()
        val menuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss Grid menu bar hairline must sit at the bottom viewport-facing edge " +
                "(dividerBottom=${menuDividerBounds.bottom}, menuBottom=${menuBounds.bottom})",
            kotlin.math.abs((menuBounds.bottom - menuDividerBounds.bottom).value) <= 1f,
        )
        assertEquals(1f, menuDividerBounds.height.value, 0.25f)

        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        val taskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss Grid taskbar hairline must sit at the top viewport-facing edge " +
                "(dividerTop=${taskbarDividerBounds.top}, taskbarTop=${taskbarBounds.top})",
            kotlin.math.abs((taskbarDividerBounds.top - taskbarBounds.top).value) <= 1f,
        )
        assertEquals(1f, taskbarDividerBounds.height.value, 0.25f)

        // Dropdown separator uses default contrast-checked 1.dp divider in standard mode
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val stdSepBounds = composeRule.onNodeWithTag("desktop_menu_separator_file_sep_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(1f, stdSepBounds.height.value, 0.25f)

        // High Contrast scales both viewport hairlines and dropdown separators to 2.dp
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        assertEquals(
            2f,
            composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .height
                .value,
            0.25f,
        )
        assertEquals(
            2f,
            composeRule.onNodeWithTag("desktop_taskbar_swiss_divider")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .height
                .value,
            0.25f,
        )
        assertEquals(
            2f,
            composeRule.onNodeWithTag("desktop_menu_separator_file_sep_1")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .height
                .value,
            0.25f,
        )

        // Sibling layout packs must not render Swiss Grid viewport hairlines
        val siblingPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.BRUTALIST,
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.TERMINAL,
            LayoutPacks.MAC_AQUA,
        )
        for (pack in siblingPacks) {
            composeRule.runOnUiThread {
                highContrast = false
                currentPack = pack
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_swiss_divider").assertDoesNotExist()
        }
    }
}
