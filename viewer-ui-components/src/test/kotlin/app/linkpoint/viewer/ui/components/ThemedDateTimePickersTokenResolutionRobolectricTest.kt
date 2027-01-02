package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/**
 * Exhaustive Robolectric Compose tests verifying Material 3 `DatePickerDefaults.colors` and
 * `TimePickerDefaults.colors` token wiring, High Contrast accessibility floors, frosted backdrops,
 * `DateTimePickerTriggerCard` default CARD surface resolution, and compact density scaling across
 * all 21 canonical layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedDateTimePickersTokenResolutionRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun all21LayoutPacks_resolveDateAndTimePickerColorsWithContrastFloorsInStandardAndHighContrast() {
        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var highContrast by mutableStateOf(false)
        var inFrostedHost by mutableStateOf(false)

        var observedLook: ResolvedLook? = null
        var observedScheme: ColorScheme? = null
        var observedDateColors: DatePickerColors? = null
        var observedTimeColors: TimePickerColors? = null
        var observedDefaultDateColors: DatePickerColors? = null
        var observedDefaultTimeColors: TimePickerColors? = null
        var observedExpectedFieldColors: TextFieldColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalFrostedBackdropHost provides inFrostedHost) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
                    val useFrosted = !effectiveHighContrast &&
                        (LocalFrostedBackdropHost.current || look.surfaceTreatment == SurfaceTreatment.FROSTED)
                    observedLook = look
                    observedScheme = cs
                    observedDateColors = resolveThemedDatePickerColors()
                    observedTimeColors = resolveThemedTimePickerColors()
                    observedDefaultDateColors = DatePickerDefaults.colors()
                    observedDefaultTimeColors = TimePickerDefaults.colors()
                    observedExpectedFieldColors = resolveThemedTextFieldColors(
                        look = look,
                        colorScheme = cs,
                        useFrostedGlass = false,
                        forceOpaqueContainer = effectiveHighContrast,
                        useNestedFrostedInset = useFrosted,
                    )
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            for (hc in listOf(false, true)) {
                activePack = pack
                highContrast = hc
                inFrostedHost = !hc && pack == LayoutPacks.LIQUID_GLASS
                composeRule.waitForIdle()

                val look = requireNotNull(observedLook)
                val cs = requireNotNull(observedScheme)
                val dateColors = requireNotNull(observedDateColors)
                val timeColors = requireNotNull(observedTimeColors)
                val defaultDateColors = requireNotNull(observedDefaultDateColors)
                val defaultTimeColors = requireNotNull(observedDefaultTimeColors)
                val expectedFieldColors = requireNotNull(observedExpectedFieldColors)

                assertTrue(
                    "${pack.key} hc=$hc DatePickerColors must override raw DatePickerDefaults.colors()",
                    dateColors != defaultDateColors,
                )
                assertTrue(
                    "${pack.key} hc=$hc TimePickerColors must override raw TimePickerDefaults.colors()",
                    timeColors != defaultTimeColors,
                )

                val textFloor = ColorContrast.textFloor(hc)
                val chromeFloor = ColorContrast.chromeFloor(hc)
                val modalSurface = when {
                    look.chromeProfile == ChromeProfile.TERMINAL_CRT -> cs.background.copy(alpha = 1f)

                    !hc && (
                        inFrostedHost ||
                            look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                            look.surfaceTreatment == SurfaceTreatment.GLOSS
                        ) -> cs.surfaceContainerHigh.copy(alpha = 1f)

                    else -> look.panelSurface.copy(alpha = 1f)
                }

                assertEquals("${pack.key} hc=$hc DatePicker containerColor", Color.Transparent, dateColors.containerColor)
                assertEquals("${pack.key} hc=$hc TimePicker containerColor", Color.Transparent, timeColors.containerColor)

                val dateModalTextSlots = listOf(
                    "titleContentColor" to dateColors.titleContentColor,
                    "headlineContentColor" to dateColors.headlineContentColor,
                    "weekdayContentColor" to dateColors.weekdayContentColor,
                    "subheadContentColor" to dateColors.subheadContentColor,
                    "navigationContentColor" to dateColors.navigationContentColor,
                    "yearContentColor" to dateColors.yearContentColor,
                    "currentYearContentColor" to dateColors.currentYearContentColor,
                    "dayContentColor" to dateColors.dayContentColor,
                    "todayContentColor" to dateColors.todayContentColor,
                )
                for ((slotName, fg) in dateModalTextSlots) {
                    val ratio = ColorContrast.contrastRatio(fg, modalSurface)
                    assertTrue(
                        "${pack.key} hc=$hc DatePicker.$slotName contrast $ratio < $textFloor",
                        ratio >= textFloor - 0.05,
                    )
                }
                assertTrue(
                    "${pack.key} hc=$hc selectedDay contrast",
                    ColorContrast.contrastRatio(dateColors.selectedDayContentColor, dateColors.selectedDayContainerColor) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc selectedYear contrast",
                    ColorContrast.contrastRatio(dateColors.selectedYearContentColor, dateColors.selectedYearContainerColor) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc dayInSelectionRange contrast",
                    ColorContrast.contrastRatio(dateColors.dayInSelectionRangeContentColor, dateColors.dayInSelectionRangeContainerColor) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc todayDateBorderColor contrast",
                    ColorContrast.contrastRatio(dateColors.todayDateBorderColor, modalSurface) >= chromeFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc dividerColor contrast",
                    ColorContrast.contrastRatio(dateColors.dividerColor, modalSurface) >= chromeFloor - 0.05,
                )
                assertEquals(
                    "${pack.key} hc=$hc dateTextFieldColors must match resolveThemedTextFieldColors",
                    expectedFieldColors,
                    dateColors.dateTextFieldColors,
                )

                assertEquals("${pack.key} hc=$hc clockDialColor must be opaque", 1f, timeColors.clockDialColor.alpha, 0.001f)
                assertEquals("${pack.key} hc=$hc selectorColor must be opaque", 1f, timeColors.selectorColor.alpha, 0.001f)
                assertTrue(
                    "${pack.key} hc=$hc clockDialSelected contrast",
                    ColorContrast.contrastRatio(timeColors.clockDialSelectedContentColor, timeColors.selectorColor) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc clockDialUnselected contrast",
                    ColorContrast.contrastRatio(timeColors.clockDialUnselectedContentColor, timeColors.clockDialColor) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc periodSelectorBorderColor contrast",
                    ColorContrast.contrastRatio(timeColors.periodSelectorBorderColor, modalSurface) >= chromeFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc periodSelectorSelected contrast",
                    ColorContrast.contrastRatio(
                        timeColors.periodSelectorSelectedContentColor,
                        timeColors.periodSelectorSelectedContainerColor,
                    ) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc periodSelectorUnselected contrast",
                    ColorContrast.contrastRatio(timeColors.periodSelectorUnselectedContentColor, modalSurface) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc timeSelectorSelected contrast",
                    ColorContrast.contrastRatio(
                        timeColors.timeSelectorSelectedContentColor,
                        timeColors.timeSelectorSelectedContainerColor,
                    ) >= textFloor - 0.05,
                )
                assertTrue(
                    "${pack.key} hc=$hc timeSelectorUnselected contrast",
                    ColorContrast.contrastRatio(
                        timeColors.timeSelectorUnselectedContentColor,
                        timeColors.timeSelectorUnselectedContainerColor,
                    ) >= textFloor - 0.05,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDensityAndDialogs_renderUnclippedWith48dpTargets() {
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        var currentDateTime by mutableStateOf(LocalDateTime.of(2026, 11, 5, 19, 30))
        var callbackCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = {
                        currentDateTime = it
                        callbackCount++
                    },
                    dateTestTag = "lib_date_trigger",
                    timeTestTag = "lib_time_trigger",
                )
            }
        }

        fun measureHeight(pack: LayoutPack): Dp {
            activePack = pack
            composeRule.waitForIdle()
            return composeRule.onNodeWithTag("lib_date_trigger")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getBoundsInRoot()
                .height
        }

        val brutalistHeight = measureHeight(LayoutPacks.BRUTALIST)
        val winampHeight = measureHeight(LayoutPacks.WINAMP)
        val defaultHeight = measureHeight(LayoutPacks.DEFAULT)
        val comfortablePack = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }
        val comfortableHeight = measureHeight(comfortablePack)

        assertTrue("BRUTALIST compact height ($brutalistHeight) must be >= 48dp", brutalistHeight >= 48.dp)
        assertTrue("WINAMP compact height ($winampHeight) must be >= 48dp", winampHeight >= 48.dp)
        assertTrue("BRUTALIST ($brutalistHeight) must be shorter than STANDARD DEFAULT ($defaultHeight)", brutalistHeight < defaultHeight)
        assertTrue("WINAMP ($winampHeight) must be shorter than STANDARD DEFAULT ($defaultHeight)", winampHeight < defaultHeight)
        assertTrue(
            "STANDARD DEFAULT ($defaultHeight) must be shorter than COMFORTABLE ${comfortablePack.key} ($comfortableHeight)",
            defaultHeight < comfortableHeight,
        )

        // Open TimePicker dialog on 360dp viewport, verify bounds, cancel, then confirm.
        activePack = LayoutPacks.BRUTALIST
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lib_time_trigger").performClick()
        composeRule.waitForIdle()

        val dialogNode = composeRule.onNodeWithTag("lib_time_trigger_dialog").assertIsDisplayed()
        val dialogBounds = dialogNode.getBoundsInRoot()
        val dialogUnclipped = dialogNode.getUnclippedBoundsInRoot()
        assertTrue("TimePicker dialog must fit within 360dp", dialogBounds.width > 0.dp && dialogBounds.width <= 360.dp)
        assertTrue("TimePicker dialog must not be horizontally clipped", dialogBounds.width >= dialogUnclipped.width - 1.dp)

        val _ = composeRule.onNodeWithTag("lib_time_trigger_cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(0, callbackCount)

        val _ = composeRule.onNodeWithTag("lib_time_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lib_time_trigger_confirm").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(1, callbackCount)
        assertEquals(LocalDateTime.of(2026, 11, 5, 19, 30), currentDateTime)
    }

    @Test
    fun triggerCardForegrounds_bindLocalContentColorAndContrastFloorsAcrossAll21Packs() {
        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null
        var observedContentColor: Color? = null
        var observedTriggerColors: ThemedDateTimeTriggerColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val stateTokens = rememberThemedControlStateTokens()
                observedLook = look
                ThemedSurface(
                    onClick = {},
                    role = ThemedSurfaceRole.CARD,
                    shape = look.inputShape,
                ) {
                    val contentColor = LocalContentColor.current
                    observedContentColor = contentColor
                    observedTriggerColors = resolveThemedDateTimeTriggerColors(
                        contentColor = contentColor,
                        look = look,
                        stateTokens = stateTokens,
                        highContrast = LocalHighContrastEnabled.current,
                    )
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            for (hc in listOf(false, true)) {
                activePack = pack
                highContrast = hc
                composeRule.waitForIdle()

                val look = requireNotNull(observedLook)
                val contentColor = requireNotNull(observedContentColor)
                val triggerColors = requireNotNull(observedTriggerColors)
                assertEquals("${pack.key} hc=$hc valueColor must match LocalContentColor", contentColor, triggerColors.valueColor)
                val textFloor = ColorContrast.textFloor(hc)
                val chromeFloor = ColorContrast.chromeFloor(hc)
                for (bg in look.cardContrastBackdrops) {
                    assertTrue(
                        "${pack.key} hc=$hc labelColor contrast < $textFloor",
                        ColorContrast.contrastRatio(triggerColors.labelColor, bg) >= textFloor - 0.05,
                    )
                    assertTrue(
                        "${pack.key} hc=$hc iconTint contrast < $chromeFloor",
                        ColorContrast.contrastRatio(triggerColors.iconTint, bg) >= chromeFloor - 0.05,
                    )
                }
            }
        }
    }
}
