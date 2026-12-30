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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.KeypadModeState
import app.linkpoint.viewer.ui.LocalKeypadMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedDateTimePickerRow] hosts its
 * Material 3 `DatePicker` inside [ThemedDialog] with full layout-pack modal chrome (including
 * Brutalist 0dp corners, 0dp elevation, and 1dp contrast-verified border) and renders cleanly
 * without clipping on compact 360dp viewports.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedDateTimePickersRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun brutalistCompactViewport_displaysDatePickerDialogAndButtonsWithoutClipping() {
        var currentDateTime by mutableStateOf(LocalDateTime.of(2026, 11, 5, 19, 30))
        var callbackCount = 0
        var observedModalTokens: ModalChromeTokens? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                observedModalTokens = modalChromeTokens(
                    pack = LocalLinkpointLayout.current,
                    accentColor = MaterialTheme.colorScheme.primary,
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography,
                    extra = LocalLinkpoint.current,
                    resolvedLook = LocalLinkpointLook.current,
                )
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = {
                        currentDateTime = it
                        callbackCount++
                    },
                    dateLabel = "Start Date",
                    timeLabel = "Start Time",
                    dateTestTag = "brutalist_date_trigger",
                    timeTestTag = "brutalist_time_trigger",
                )
            }
        }

        val tokens = requireNotNull(observedModalTokens) {
            "Expected modalChromeTokens to resolve inside LinkpointTheme(BRUTALIST)"
        }
        assertEquals(
            "Brutalist date picker ThemedDialog must use sharp 0dp corners (RectangleShape)",
            RectangleShape,
            tokens.dialogShape,
        )
        assertEquals(
            "Brutalist date picker ThemedDialog must use ShadowPolicy.NONE",
            ShadowPolicy.NONE,
            tokens.panelStyle.shadowPolicy,
        )
        val elevation = chromeElevationFor(
            shadowPolicy = tokens.panelStyle.shadowPolicy,
            elevatedShadow = 12.dp,
            bevelShadow = 3.dp,
            isTransparentSurface = false,
        )
        assertEquals(0.dp, elevation.shadow)
        assertEquals(0.dp, elevation.tonal)
        assertNotNull("Brutalist date picker ThemedDialog must have a 1dp border", tokens.border)
        assertEquals(1.dp, tokens.border?.width)

        val _ = composeRule.onNodeWithTag("brutalist_date_trigger").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val dialogNode = composeRule.onNodeWithTag("brutalist_date_trigger_dialog")
        val confirmNode = composeRule.onNodeWithTag("brutalist_date_trigger_confirm")
        val cancelNode = composeRule.onNodeWithTag("brutalist_date_trigger_cancel")

        val _ = dialogNode.assertIsDisplayed()
        val _ = confirmNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = cancelNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val dialogBounds = dialogNode.getBoundsInRoot()
        val dialogUnclipped = dialogNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Dialog width (${dialogBounds.width}) must fit within 360dp compact viewport",
            dialogBounds.width > 0.dp && dialogBounds.width <= 360.dp,
        )
        assertTrue(
            "Dialog must not be horizontally clipped (bounds=${dialogBounds.width}, unclipped=${dialogUnclipped.width})",
            dialogBounds.width >= dialogUnclipped.width - 1.dp,
        )

        val confirmBounds = confirmNode.getBoundsInRoot()
        val confirmUnclipped = confirmNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Confirm button must not be horizontally clipped (bounds=${confirmBounds.width}, unclipped=${confirmUnclipped.width})",
            confirmBounds.width >= confirmUnclipped.width - 1.dp,
        )
        assertTrue(
            "Confirm button must not be vertically clipped (bounds=${confirmBounds.height}, unclipped=${confirmUnclipped.height})",
            confirmBounds.height >= confirmUnclipped.height - 1.dp,
        )
        assertTrue(
            "Confirm button right edge (${confirmBounds.right}) must stay inside dialog right edge (${dialogBounds.right})",
            confirmBounds.right <= dialogBounds.right + 1.dp,
        )

        val cancelBounds = cancelNode.getBoundsInRoot()
        val cancelUnclipped = cancelNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Cancel button must not be horizontally clipped (bounds=${cancelBounds.width}, unclipped=${cancelUnclipped.width})",
            cancelBounds.width >= cancelUnclipped.width - 1.dp,
        )
        assertTrue(
            "Cancel button must not be vertically clipped (bounds=${cancelBounds.height}, unclipped=${cancelUnclipped.height})",
            cancelBounds.height >= cancelUnclipped.height - 1.dp,
        )

        // Brutalist ThemedDialog renders uppercase "START DATE" once in its modal header;
        // DatePicker(title = null) must not render a duplicate Material 3 "Select date" title.
        val _ = composeRule.onNodeWithText("START DATE").assertIsDisplayed()
        assertEquals(
            "Expected no default Material 3 'Select date' title inside ThemedDialog",
            0,
            composeRule.onAllNodes(hasText("Select date", ignoreCase = true)).fetchSemanticsNodes().size,
        )

        // Verify both edges of the 7-column calendar grid (Nov 1 = Sunday, Nov 6 = Friday, Nov 7 = Saturday in Nov 2026)
        // stay displayed, unclipped, and non-crowded inside the 360dp dialog bounds.
        val firstColDay = composeRule.onNodeWithText("November 1, 2026", substring = true)
        val sixthColDay = composeRule.onNodeWithText("November 6, 2026", substring = true)
        val lastColDay = composeRule.onNodeWithText("November 7, 2026", substring = true)
        val _ = firstColDay.assertIsDisplayed()
        val _ = sixthColDay.assertIsDisplayed()
        val _ = lastColDay.assertIsDisplayed()
        val firstColBounds = firstColDay.getBoundsInRoot()
        val sixthColBounds = sixthColDay.getBoundsInRoot()
        val lastColBounds = lastColDay.getBoundsInRoot()
        val lastColUnclipped = lastColDay.getUnclippedBoundsInRoot()
        assertTrue(
            "Column 1 day left (${firstColBounds.left}) must stay inside dialog left (${dialogBounds.left})",
            firstColBounds.left >= dialogBounds.left - 1.dp,
        )
        assertTrue(
            "Column 7 day right (${lastColBounds.right}) must stay inside dialog right (${dialogBounds.right})",
            lastColBounds.right <= dialogBounds.right + 1.dp,
        )
        assertTrue(
            "Column 7 day must not be horizontally clipped (bounds=${lastColBounds.width}, unclipped=${lastColUnclipped.width})",
            lastColBounds.width >= lastColUnclipped.width - 1.dp,
        )
        assertTrue(
            "Adjacent Friday/Saturday columns must retain >= 40dp spacing on 360dp viewport (fri=${sixthColBounds.left}, sat=${lastColBounds.left})",
            lastColBounds.left - sixthColBounds.left >= 40.dp,
        )

        // Pick a new date (Nov 7, 2026) and confirm that UTC epoch-ms conversion preserves LocalTime (19:30).
        val _ = lastColDay.performClick()
        composeRule.waitForIdle()
        val _ = confirmNode.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("brutalist_date_trigger_dialog").assertDoesNotExist()
        assertEquals(1, callbackCount)
        assertEquals(LocalDateTime.of(2026, 11, 7, 19, 30), currentDateTime)
    }

    @Test
    fun datePickerDialogCancelDismissesWithoutModifyingDateTime() {
        val initial = LocalDateTime.of(2026, 11, 5, 14, 45)
        var currentDateTime by mutableStateOf(initial)
        var callbackCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = {
                        currentDateTime = it
                        callbackCount++
                    },
                    dateLabel = "Expiry Date",
                    timeLabel = "Expiry Time",
                    dateTestTag = "cancel_date_trigger",
                    timeTestTag = "cancel_time_trigger",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("cancel_date_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("cancel_date_trigger_dialog").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("cancel_date_trigger_cancel").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("cancel_date_trigger_dialog").assertDoesNotExist()
        assertEquals(0, callbackCount)
        assertEquals(initial, currentDateTime)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun dateAndTimePickerColors_resolveFromPackTokensAndSatisfyContrastFloorsInStandardAndHighContrastModes() {
        val packs = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.WIN95,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.SWISS,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.PIP_BOY,
        )
        var activePack by mutableStateOf(packs.first())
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

        for (pack in packs) {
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
                    "${pack.key} hc=$hc resolved DatePickerColors must override raw DatePickerDefaults.colors()",
                    dateColors != defaultDateColors,
                )
                assertTrue(
                    "${pack.key} hc=$hc resolved TimePickerColors must override raw TimePickerDefaults.colors()",
                    timeColors != defaultTimeColors,
                )

                val textFloor = ColorContrast.textFloor(hc)
                val chromeFloor = ColorContrast.chromeFloor(hc)
                val modalSurface = when {
                    look.chromeProfile == ChromeProfile.TERMINAL_CRT -> cs.background.copy(alpha = 1f)

                    !hc && (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.GLOSS) ->
                        cs.surfaceContainerHigh.copy(alpha = 1f)

                    else -> look.panelSurface.copy(alpha = 1f)
                }

                // DatePicker container must remain transparent so ThemedDialog surface shows through.
                assertEquals("${pack.key} hc=$hc DatePicker containerColor", Color.Transparent, dateColors.containerColor)
                assertEquals("${pack.key} hc=$hc TimePicker containerColor", Color.Transparent, timeColors.containerColor)

                // Verify DatePicker text/content contrast floors against modal surface and selected fills.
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

                // Verify TimePicker clock dial, selector, period selector, and time selector contrast floors.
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
                if (hc) {
                    assertEquals(
                        "${pack.key} High Contrast periodSelectorUnselectedContainerColor must be opaque",
                        1f,
                        timeColors.periodSelectorUnselectedContainerColor.alpha,
                        0.001f,
                    )
                    assertEquals(
                        "${pack.key} High Contrast timeSelectorSelectedContainerColor must use primaryButtonContainer",
                        look.primaryButtonContainer.copy(alpha = 1f),
                        timeColors.timeSelectorSelectedContainerColor,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun timePickerDialog_opensConfirmAndCancelPreservingDateOnCompactViewport() {
        val initial = LocalDateTime.of(2026, 11, 5, 19, 30)
        var currentDateTime by mutableStateOf(initial)
        var callbackCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = {
                        currentDateTime = it
                        callbackCount++
                    },
                    dateLabel = "Start Date",
                    timeLabel = "Start Time",
                    dateTestTag = "tp_date_trigger",
                    timeTestTag = "tp_time_trigger",
                )
            }
        }

        // Open time picker dialog and verify bounds + 48dp action buttons on 360dp viewport.
        val _ = composeRule.onNodeWithTag("tp_time_trigger").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val dialogNode = composeRule.onNodeWithTag("tp_time_trigger_dialog")
        val confirmNode = composeRule.onNodeWithTag("tp_time_trigger_confirm")
        val cancelNode = composeRule.onNodeWithTag("tp_time_trigger_cancel")

        val _ = dialogNode.assertIsDisplayed()
        val _ = confirmNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = cancelNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val dialogBounds = dialogNode.getBoundsInRoot()
        val dialogUnclipped = dialogNode.getUnclippedBoundsInRoot()
        assertTrue(
            "TimePicker dialog width (${dialogBounds.width}) must fit within 360dp viewport",
            dialogBounds.width > 0.dp && dialogBounds.width <= 360.dp,
        )
        assertTrue(
            "TimePicker dialog must not be horizontally clipped",
            dialogBounds.width >= dialogUnclipped.width - 1.dp,
        )

        // Cancel dismisses without modifying dateTime.
        val _ = cancelNode.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tp_time_trigger_dialog").assertDoesNotExist()
        assertEquals(0, callbackCount)
        assertEquals(initial, currentDateTime)

        // Re-open and confirm preserves LocalDate and invokes callback with selected LocalTime.
        val _ = composeRule.onNodeWithTag("tp_time_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tp_time_trigger_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tp_time_trigger_dialog").assertDoesNotExist()
        assertEquals(1, callbackCount)
        assertEquals(initial.toLocalDate(), currentDateTime.toLocalDate())
        assertEquals(initial.toLocalTime(), currentDateTime.toLocalTime())
    }

    @Test
    fun triggerCardContainerAndForegrounds_resolvePackCardSurfaceAndHighContrastAcrossPacks() {
        val packs = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.WIN95,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.SWISS,
            LayoutPacks.LIQUID_GLASS,
        )
        var activePack by mutableStateOf(packs.first())
        var highContrast by mutableStateOf(false)

        var observedLook: ResolvedLook? = null
        var observedScheme: ColorScheme? = null
        var observedResolvedContainer: Color? = null
        var observedTriggerColors: ThemedDateTimeTriggerColors? = null
        var observedContentColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val stateTokens = rememberThemedControlStateTokens()
                observedLook = look
                observedScheme = cs
                observedResolvedContainer = resolveThemedSurfaceContainerColor(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = null,
                )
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

        for (pack in packs) {
            for (hc in listOf(false, true)) {
                activePack = pack
                highContrast = hc
                composeRule.waitForIdle()

                val look = requireNotNull(observedLook)
                val cs = requireNotNull(observedScheme)
                val resolvedContainer = requireNotNull(observedResolvedContainer)
                val triggerColors = requireNotNull(observedTriggerColors)
                val contentColor = requireNotNull(observedContentColor)

                when (pack) {
                    LayoutPacks.BRUTALIST, LayoutPacks.WIN95 -> {
                        assertEquals(
                            "${pack.key} hc=$hc CARD container must resolve to surfaceContainer (not hardcoded surfaceContainerLow)",
                            cs.surfaceContainer.copy(alpha = 1f),
                            resolvedContainer,
                        )
                    }

                    LayoutPacks.M3_EXPRESSIVE -> {
                        assertEquals(
                            "M3_EXPRESSIVE hc=$hc CARD container must resolve to surfaceContainerHigh",
                            cs.surfaceContainerHigh.copy(alpha = 1f),
                            resolvedContainer,
                        )
                    }

                    LayoutPacks.SWISS -> {
                        val expectedSwiss = if (hc) cs.surface.copy(alpha = 1f) else Color.Transparent
                        assertEquals(
                            "SWISS hc=$hc CARD container must resolve to transparent (standard) or opaque surface (High Contrast)",
                            expectedSwiss,
                            resolvedContainer,
                        )
                    }

                    LayoutPacks.LIQUID_GLASS -> {
                        assertEquals(
                            "LIQUID_GLASS hc=$hc CARD container must resolve to look.cardSurface",
                            look.cardSurface,
                            resolvedContainer,
                        )
                    }
                }

                // Trigger card foregrounds must bind valueColor to LocalContentColor and satisfy contrast floors.
                assertEquals("${pack.key} hc=$hc valueColor must match LocalContentColor", contentColor, triggerColors.valueColor)
                val textFloor = ColorContrast.textFloor(hc)
                val chromeFloor = ColorContrast.chromeFloor(hc)
                for (bg in look.cardContrastBackdrops) {
                    assertTrue(
                        "${pack.key} hc=$hc trigger labelColor contrast < $textFloor",
                        ColorContrast.contrastRatio(triggerColors.labelColor, bg) >= textFloor - 0.05,
                    )
                    assertTrue(
                        "${pack.key} hc=$hc trigger iconTint contrast < $chromeFloor",
                        ColorContrast.contrastRatio(triggerColors.iconTint, bg) >= chromeFloor - 0.05,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun triggerCardHeight_scalesWithCompactDensityWhileEnforcing48dpTouchTarget() {
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        val initial = LocalDateTime.of(2026, 11, 5, 19, 30)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = initial,
                    onDateTimeChange = {},
                    dateTestTag = "density_date_trigger",
                    timeTestTag = "density_time_trigger",
                )
            }
        }

        fun measureTriggerHeight(pack: app.linkpoint.viewer.theme.LayoutPack): Dp {
            activePack = pack
            composeRule.waitForIdle()
            val dateNode = composeRule.onNodeWithTag("density_date_trigger").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("density_time_trigger").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            return dateNode.getBoundsInRoot().height
        }

        val brutalistHeight = measureTriggerHeight(LayoutPacks.BRUTALIST)
        val winampHeight = measureTriggerHeight(LayoutPacks.WINAMP)
        val defaultHeight = measureTriggerHeight(LayoutPacks.DEFAULT)
        val comfortablePack = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }
        val comfortableHeight = measureTriggerHeight(comfortablePack)

        assertTrue(
            "Compact BRUTALIST trigger height ($brutalistHeight) must be >= 48dp",
            brutalistHeight >= 48.dp,
        )
        assertTrue(
            "Compact WINAMP trigger height ($winampHeight) must be >= 48dp",
            winampHeight >= 48.dp,
        )
        assertTrue(
            "Compact BRUTALIST trigger ($brutalistHeight) must be shorter than STANDARD DEFAULT ($defaultHeight)",
            brutalistHeight < defaultHeight,
        )
        assertTrue(
            "Compact WINAMP trigger ($winampHeight) must be shorter than STANDARD DEFAULT ($defaultHeight)",
            winampHeight < defaultHeight,
        )
        assertTrue(
            "STANDARD DEFAULT trigger ($defaultHeight) must be shorter than COMFORTABLE ${comfortablePack.key} ($comfortableHeight)",
            defaultHeight < comfortableHeight,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastAndLiquidGlass_renderBothPickerDialogsWithoutClipping() {
        val initial = LocalDateTime.of(2026, 11, 5, 19, 30)
        var currentDateTime by mutableStateOf(initial)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LIQUID_GLASS,
                highContrastOverride = true,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = { currentDateTime = it },
                    dateTestTag = "hc_glass_date",
                    timeTestTag = "hc_glass_time",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hc_glass_date").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hc_glass_date_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hc_glass_date_cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("hc_glass_time").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hc_glass_time_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hc_glass_time_confirm").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hc_glass_time_dialog").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun keypad320dpViewport_stacksTriggersAndDefaultsToKeyboardDateAndTimeInputs() {
        var currentDateTime by mutableStateOf(LocalDateTime.of(2026, 11, 5, 19, 30))
        var callbackCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    ThemedDateTimePickerRow(
                        dateTime = currentDateTime,
                        onDateTimeChange = {
                            currentDateTime = it
                            callbackCount++
                        },
                        dateLabel = "Start Date",
                        timeLabel = "Start Time",
                        dateTestTag = "keypad_date_trigger",
                        timeTestTag = "keypad_time_trigger",
                    )
                }
            }
        }

        val dateTrigger = composeRule.onNodeWithTag("keypad_date_trigger")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val timeTrigger = composeRule.onNodeWithTag("keypad_time_trigger")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val dateBounds = dateTrigger.getBoundsInRoot()
        val dateUnclipped = dateTrigger.getUnclippedBoundsInRoot()
        val timeBounds = timeTrigger.getBoundsInRoot()
        val timeUnclipped = timeTrigger.getUnclippedBoundsInRoot()

        assertTrue(
            "Time trigger (${timeBounds.top}) must stack below date trigger (${dateBounds.bottom}) at 320dp",
            timeBounds.top >= dateBounds.bottom - 1.dp,
        )
        assertTrue(
            "Date trigger (${dateBounds.width}) must span full 320dp width",
            dateBounds.width >= 300.dp && dateBounds.width <= 320.dp,
        )
        assertTrue(
            "Time trigger (${timeBounds.width}) must span full 320dp width",
            timeBounds.width >= 300.dp && timeBounds.width <= 320.dp,
        )
        assertTrue(
            "Date trigger must not clip horizontally (bounds=${dateBounds.width}, unclipped=${dateUnclipped.width})",
            dateBounds.width >= dateUnclipped.width - 1.dp,
        )
        assertTrue(
            "Time trigger must not clip horizontally (bounds=${timeBounds.width}, unclipped=${timeUnclipped.width})",
            timeBounds.width >= timeUnclipped.width - 1.dp,
        )

        // Open date dialog: must default to DisplayMode.Input and commit typed date without clipping.
        val _ = dateTrigger.performClick()
        composeRule.waitForIdle()

        val dateDialog = composeRule.onNodeWithTag("keypad_date_trigger_dialog").assertIsDisplayed()
        val dateDialogBounds = dateDialog.getBoundsInRoot()
        val dateDialogUnclipped = dateDialog.getUnclippedBoundsInRoot()
        assertTrue(
            "Date dialog width (${dateDialogBounds.width}) must fit within 320dp viewport",
            dateDialogBounds.width > 0.dp && dateDialogBounds.width <= 320.dp,
        )
        assertTrue(
            "Date dialog must not clip horizontally (bounds=${dateDialogBounds.width}, unclipped=${dateDialogUnclipped.width})",
            dateDialogBounds.width >= dateDialogUnclipped.width - 1.dp,
        )

        val editableMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        val dateInputFields = composeRule.onAllNodes(editableMatcher)
        assertEquals(
            "DatePicker in DisplayMode.Input must render an editable date text field by default",
            1,
            dateInputFields.fetchSemanticsNodes().size,
        )
        dateInputFields[0].assertIsDisplayed().performTextReplacement("11072026")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("keypad_date_trigger_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("keypad_date_trigger_dialog").assertDoesNotExist()
        assertEquals(1, callbackCount)
        assertEquals(LocalDateTime.of(2026, 11, 7, 19, 30), currentDateTime)

        // Open time dialog: must default to TimeInput with unclipped bounds and >= 48dp mode toggle.
        val _ = composeRule.onNodeWithTag("keypad_time_trigger").performClick()
        composeRule.waitForIdle()

        val timeDialog = composeRule.onNodeWithTag("keypad_time_trigger_dialog").assertIsDisplayed()
        val timeDialogBounds = timeDialog.getBoundsInRoot()
        val timeDialogUnclipped = timeDialog.getUnclippedBoundsInRoot()
        assertTrue(
            "Time dialog width (${timeDialogBounds.width}) must fit within 320dp viewport",
            timeDialogBounds.width > 0.dp && timeDialogBounds.width <= 320.dp,
        )
        assertTrue(
            "Time dialog must not clip horizontally (bounds=${timeDialogBounds.width}, unclipped=${timeDialogUnclipped.width})",
            timeDialogBounds.width >= timeDialogUnclipped.width - 1.dp,
        )

        val _ = composeRule.onNodeWithTag("keypad_time_trigger_mode_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Switch to clock dial")

        val timeInputFields = composeRule.onAllNodes(editableMatcher)
        assertEquals(
            "TimeInput must render hour and minute editable fields by default at 320dp keypad mode",
            2,
            timeInputFields.fetchSemanticsNodes().size,
        )
        for (i in 0 until 2) {
            val fieldBounds = timeInputFields[i].getBoundsInRoot()
            val fieldUnclipped = timeInputFields[i].getUnclippedBoundsInRoot()
            assertTrue(
                "TimeInput field $i must have positive visible bounds (bounds=$fieldBounds, unclipped=$fieldUnclipped, dialog=$timeDialogBounds)",
                fieldBounds.width > 0.dp && fieldBounds.height > 0.dp,
            )
            if (fieldUnclipped.width.isSpecified) {
                assertTrue(
                    "TimeInput field $i must not clip horizontally (bounds=${fieldBounds.width}, unclipped=${fieldUnclipped.width})",
                    fieldBounds.width >= fieldUnclipped.width - 1.dp,
                )
            }
            assertTrue(
                "TimeInput field $i left (${fieldBounds.left}) must stay inside dialog left (${timeDialogBounds.left})",
                fieldBounds.left >= timeDialogBounds.left - 1.dp,
            )
            assertTrue(
                "TimeInput field $i right (${fieldBounds.right}) must stay inside dialog right (${timeDialogBounds.right})",
                fieldBounds.right <= timeDialogBounds.right + 1.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun timePickerModeToggle_switchesBetweenTimeInputAndDialPreservingHourAndMinute() {
        var currentDateTime by mutableStateOf(LocalDateTime.of(2026, 11, 5, 19, 30))
        var callbackCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(has12KeyKeyboard = true),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    ThemedDateTimePickerRow(
                        dateTime = currentDateTime,
                        onDateTimeChange = {
                            currentDateTime = it
                            callbackCount++
                        },
                        dateTestTag = "toggle_date_trigger",
                        timeTestTag = "toggle_time_trigger",
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("toggle_time_trigger").performClick()
        composeRule.waitForIdle()

        val editableMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        val toggleButton = composeRule.onNodeWithTag("toggle_time_trigger_mode_toggle")
        val _ = toggleButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Switch to clock dial")

        // Edit hour and minute in TimeInput (08:45 in 24-hour clock, or 08:45 PM = 20:45 in 12-hour PM clock).
        val inputFields = composeRule.onAllNodes(editableMatcher)
        assertEquals(2, inputFields.fetchSemanticsNodes().size)
        inputFields[0].performTextReplacement("08")
        inputFields[1].performTextReplacement("45")
        composeRule.waitForIdle()

        // Toggle to TimePicker clock dial and verify editable fields disappear.
        val _ = toggleButton.performClick()
        composeRule.waitForIdle()
        val _ = toggleButton.assertContentDescriptionEquals("Switch to keyboard input")
        assertEquals(
            "Switching to TimePicker dial must hide TimeInput editable fields",
            0,
            composeRule.onAllNodes(editableMatcher).fetchSemanticsNodes().size,
        )

        // Toggle back to TimeInput and confirm preserved hour/minute are committed.
        val _ = toggleButton.performClick()
        composeRule.waitForIdle()
        val _ = toggleButton.assertContentDescriptionEquals("Switch to clock dial")
        assertEquals(
            "Switching back to TimeInput must restore both editable fields",
            2,
            composeRule.onAllNodes(editableMatcher).fetchSemanticsNodes().size,
        )

        val _ = composeRule.onNodeWithTag("toggle_time_trigger_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("toggle_time_trigger_dialog").assertDoesNotExist()
        assertEquals(1, callbackCount)
        assertEquals(LocalDateTime.of(2026, 11, 5, 8, 45).toLocalDate(), currentDateTime.toLocalDate())
        assertTrue(
            "Committed hour (${currentDateTime.hour}) must reflect edited '08' (8 in 24h or 20 in 12h PM)",
            currentDateTime.hour == 8 || currentDateTime.hour == 20,
        )
        assertEquals(45, currentDateTime.minute)
    }

    @Test
    fun highFontScale2x_stacksTriggerCardsVerticallyWithoutClippingOrOverlap() {
        val initial = LocalDateTime.of(2026, 11, 5, 19, 30)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    ThemedDateTimePickerRow(
                        dateTime = initial,
                        onDateTimeChange = {},
                        dateLabel = "Start Date",
                        timeLabel = "Start Time",
                        dateTestTag = "scaled_date_trigger",
                        timeTestTag = "scaled_time_trigger",
                    )
                }
            }
        }

        val dateTrigger = composeRule.onNodeWithTag("scaled_date_trigger")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val timeTrigger = composeRule.onNodeWithTag("scaled_time_trigger")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val dateBounds = dateTrigger.getBoundsInRoot()
        val dateUnclipped = dateTrigger.getUnclippedBoundsInRoot()
        val timeBounds = timeTrigger.getBoundsInRoot()
        val timeUnclipped = timeTrigger.getUnclippedBoundsInRoot()

        assertTrue(
            "At 2.0x font scale, time trigger (${timeBounds.top}) must stack below date trigger (${dateBounds.bottom})",
            timeBounds.top >= dateBounds.bottom - 1.dp,
        )
        assertTrue(
            "At 2.0x font scale, stacked date trigger (${dateBounds.width}) must span full width",
            dateBounds.width >= 380.dp,
        )
        assertTrue(
            "At 2.0x font scale, stacked time trigger (${timeBounds.width}) must span full width",
            timeBounds.width >= 380.dp,
        )
        assertTrue(
            "At 2.0x font scale, date trigger must not clip horizontally",
            dateBounds.width >= dateUnclipped.width - 1.dp,
        )
        assertTrue(
            "At 2.0x font scale, time trigger must not clip horizontally",
            timeBounds.width >= timeUnclipped.width - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun standardViewport_keepsSideBySideTriggersAndDefaultsToDialWithInputToggle() {
        val initial = LocalDateTime.of(2026, 11, 5, 19, 30)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = initial,
                    onDateTimeChange = {},
                    dateTestTag = "std_date_trigger",
                    timeTestTag = "std_time_trigger",
                )
            }
        }

        val dateBounds = composeRule.onNodeWithTag("std_date_trigger").assertIsDisplayed().getBoundsInRoot()
        val timeBounds = composeRule.onNodeWithTag("std_time_trigger").assertIsDisplayed().getBoundsInRoot()
        assertTrue(
            "On standard 360dp viewport at 1.0x font scale, time trigger (${timeBounds.left}) must sit beside date trigger (${dateBounds.right})",
            timeBounds.left >= dateBounds.right - 1.dp,
        )

        // Time dialog opens in TimePicker dial mode by default with keyboard toggle available.
        val _ = composeRule.onNodeWithTag("std_time_trigger").performClick()
        composeRule.waitForIdle()

        val editableMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        val toggleButton = composeRule.onNodeWithTag("std_time_trigger_mode_toggle")
        val _ = toggleButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Switch to keyboard input")
        assertEquals(
            "Standard 360dp touch phone must open TimePicker dial (no TimeInput editable fields) by default",
            0,
            composeRule.onAllNodes(editableMatcher).fetchSemanticsNodes().size,
        )

        // Touch user can switch to keyboard input via the header mode toggle.
        val _ = toggleButton.performClick()
        composeRule.waitForIdle()
        val _ = toggleButton.assertContentDescriptionEquals("Switch to clock dial")
        assertEquals(
            "Tapping keyboard mode toggle must render TimeInput editable fields",
            2,
            composeRule.onAllNodes(editableMatcher).fetchSemanticsNodes().size,
        )
    }
}
