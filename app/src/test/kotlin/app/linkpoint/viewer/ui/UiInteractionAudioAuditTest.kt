package app.linkpoint.viewer.ui

import app.linkpoint.core.UiInteractionAudioScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Zero-raw static audit guardrail ensuring every interactive control in
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` routes through `Modifier.audioClickable`,
 * `Modifier.audioCombinedClickable`, `Modifier.audioSelectable`, `Modifier.audioToggleable`,
 * or shared `Themed*` audio primitives rather than raw `.clickable`, `.combinedClickable`,
 * `.selectable`, or `.toggleable`.
 */
class UiInteractionAudioAuditTest {

    @Test
    fun zeroRawClickableSelectableOrToggleableInUiScreens() {
        val viewerRoot = UiInteractionAudioScanner.resolveViewerRoot()
        val violations = UiInteractionAudioScanner.scanDirectory(viewerRoot)

        assertTrue(
            "Raw .clickable/.combinedClickable/.selectable/.toggleable modifiers or raw Material 3 controls found in " +
                "app/src/main/kotlin/app/linkpoint/viewer/ outside allowlisted audio primitives " +
                "(${UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES}):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsRawModifiersInUiScreensAndAcceptsAudioModifiersAndAllowlistedPrimitives() {
        val screenWithViolations =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun SampleScreen() {
                val a = Modifier.clickable(role = Role.Button) { }
                val b = Modifier.combinedClickable(role = Role.Button, onClick = { }, onLongClick = { })
                val c = Modifier.selectable(selected = false, role = Role.Tab) { }
                val d = Modifier.toggleable(value = true, role = Role.Switch) { }
                val e = Modifier.audioClickable(role = Role.Button) { }
                val f = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Select",
                    onClick = { },
                    onLongClick = { },
                )
                val g = Modifier.audioSelectable(selected = false, role = Role.Tab) { }
                val h = Modifier.audioToggleable(value = true, role = Role.Switch) { }
                // Modifier.clickable { }
                // Modifier.combinedClickable(onClick = {})
                val literal = ".toggleable(value = false)"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleScreen.kt", screenWithViolations)
        assertEquals(
            listOf("clickable", "combinedClickable", "selectable", "toggleable"),
            violations.map { it.modifierName },
        )

        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Allowlisted primitive $allowedFile must be exempt",
                UiInteractionAudioScanner.scanSource(allowedFile, screenWithViolations).isEmpty(),
            )
        }
    }

    @Test
    fun scannerRejectsRawSwitchAndClickableSurfaceWhileAllowingNonClickableSurfaceAndPrimitives() {
        val screenWithMaterialControls =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.Surface
            import androidx.compose.material3.Switch
            import androidx.compose.ui.Modifier
            fun SampleControlsScreen() {
                Switch(
                    checked = true,
                    onCheckedChange = {},
                )
                Surface(
                    onClick = {},
                    modifier = Modifier,
                ) {
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.audioClickable(onClick = {}),
                ) {
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                ) {
                }
                ThemedSwitch(
                    checked = true,
                    onCheckedChange = {},
                )
                // Switch(checked = false, onCheckedChange = {})
                // Surface(onClick = {}) {}
                val literal = "Switch(checked = true) Surface(onClick = {})"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleControlsScreen.kt", screenWithMaterialControls)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.RAW_SWITCH_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_SURFACE_VIOLATION,
            ),
            violations.map { it.modifierName },
        )

        val nonClickableSurfaceOnly =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.Surface
            import androidx.compose.ui.Modifier
            fun DecorativeSurfaceScreen() {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.audioSelectable(selected = true, onClick = {}),
                ) {
                }
            }
            """.trimIndent()
        assertTrue(
            "Non-clickable Surface with audioSelectable modifier must not be flagged",
            UiInteractionAudioScanner.scanSource("DecorativeSurfaceScreen.kt", nonClickableSurfaceOnly).isEmpty(),
        )

        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Allowlisted primitive $allowedFile must be exempt from Switch/Surface checks",
                UiInteractionAudioScanner.scanSource(allowedFile, screenWithMaterialControls).isEmpty(),
            )
        }
    }

    @Test
    fun scannerRejectsAllExpandedRawControlsOverlaysAndDirectSkinSlider() {
        val screenWithAllRawControls =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun SampleExpandedScreen() {
                Button(onClick = {}) {}
                IconButton(onClick = {}) {}
                FilledTonalButton(onClick = {}) {}
                OutlinedButton(onClick = {}) {}
                TextButton(onClick = {}) {}
                FloatingActionButton(onClick = {}) {}
                Checkbox(checked = true, onCheckedChange = {})
                RadioButton(selected = true, onClick = {})
                FilterChip(selected = true, onClick = {}, label = {})
                AssistChip(onClick = {}, label = {})
                Slider(value = 0.5f, onValueChange = {})
                DropdownMenu(expanded = true, onDismissRequest = {}) {}
                DropdownMenuItem(text = {}, onClick = {})
                AlertDialog(onDismissRequest = {}, confirmButton = {})
                ModalBottomSheet(onDismissRequest = {}) {}
                NavigationBarItem(selected = true, onClick = {}, icon = {})
                NavigationRailItem(selected = true, onClick = {}, icon = {})
                Card(onClick = {}, modifier = Modifier) {}
                Popup(onDismissRequest = {}) {}
                Dialog(onDismissRequest = {}) {}
                SkinSlider(value = 0.5f, onValueChange = {})
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleExpandedScreen.kt", screenWithAllRawControls)
        assertEquals(
            listOf(
                "Button",
                "IconButton",
                "FilledTonalButton",
                "OutlinedButton",
                "TextButton",
                "FloatingActionButton",
                "Checkbox",
                "RadioButton",
                "FilterChip",
                "AssistChip",
                "Slider",
                "DropdownMenu",
                "DropdownMenuItem",
                "AlertDialog",
                "ModalBottomSheet",
                "NavigationBarItem",
                "NavigationRailItem",
                UiInteractionAudioScanner.CLICKABLE_CARD_VIOLATION,
                UiInteractionAudioScanner.RAW_POPUP_VIOLATION,
                UiInteractionAudioScanner.RAW_DIALOG_VIOLATION,
                UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION,
            ),
            violations.map { it.modifierName },
        )
        assertTrue(
            "Every violation message must point to a Themed* replacement",
            violations.all { it.toString().contains("Themed") },
        )

        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Allowlisted primitive $allowedFile must be exempt from expanded control checks",
                UiInteractionAudioScanner.scanSource(allowedFile, screenWithAllRawControls).isEmpty(),
            )
        }
    }

    @Test
    fun scannerAllowsNonClickableCardSharedThemedWrappersAndMaskedCommentsOrStrings() {
        val cleanScreen =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun CleanScreen() {
                Card(shape = MaterialTheme.shapes.medium) {}
                Card(
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.audioClickable(onClick = {}),
                ) {}
                ThemedButton(onClick = {}) {}
                ThemedIconButton(onClick = {}) {}
                ThemedFloatingActionButton(onClick = {}) {}
                ThemedCheckbox(checked = true, onCheckedChange = {})
                ThemedRadioButton(selected = true, onClick = {})
                ThemedFilterChip(selected = true, onClick = {}, label = {})
                ThemedAssistChip(onClick = {}, label = {})
                ThemedSlider(value = 0.5f, onValueChange = {})
                ThemedLabeledSlider(label = "Volume", value = 0.5f, onValueChange = {})
                ThemedDropdownMenu(expanded = true, onDismissRequest = {}) {}
                ThemedDropdownMenuItem(text = {}, onClick = {})
                ThemedDialog(onDismissRequest = {}) {}
                ThemedBottomSheet(onDismissRequest = {}) {}
                ThemedPopup(onDismissRequest = {}) {}
                ThemedNavigationBarItem(selected = true, onClick = {}, icon = {})
                ThemedNavigationRailItem(selected = true, onClick = {}, icon = {})
                // Button(onClick = {}) {} Popup(onDismissRequest = {}) {} SkinSlider(value = 0f, onValueChange = {})
                /*
                 * Dialog(onDismissRequest = {}) {}
                 * Card(onClick = {}) {}
                 * NavigationBarItem(selected = true, onClick = {}, icon = {})
                 */
                val singleLine = "IconButton(onClick = {}) Slider(value = 0f, onValueChange = {})"
                val tripleQuoted = ""${'"'}
                    ModalBottomSheet(onDismissRequest = {}) {}
                    NavigationRailItem(selected = false, onClick = {}, icon = {})
                ""${'"'}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("CleanScreen.kt", cleanScreen)
        assertTrue(
            "Clean screen with non-clickable Card, Themed* controls, and masked comments/strings must have zero violations: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun allowlistContainsOnlyDedicatedPrimitiveAndOverlayHostFiles() {
        assertEquals(
            setOf(
                "components/LinkpointUiAudio.kt",
                "components/AccessibleControls.kt",
                "components/ThemedControls.kt",
                "components/ThemedDialog.kt",
                "components/ThemedBottomSheet.kt",
                "components/AccessibleModalOverlayHost.kt",
                "components/SkinNativeControls.kt",
            ),
            UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES,
        )

        val bypassSample = "fun Screen() { Popup(onDismissRequest = {}) {}; SkinSlider(value = 0f, onValueChange = {}) }"
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_POPUP_VIOLATION, UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION),
            UiInteractionAudioScanner.scanSource("components/DesktopWindowAccessibilityControls.kt", bypassSample)
                .map { it.modifierName },
        )
        assertEquals(
            listOf(UiInteractionAudioScanner.RAW_POPUP_VIOLATION, UiInteractionAudioScanner.DIRECT_SKIN_SLIDER_VIOLATION),
            UiInteractionAudioScanner.scanSource("components/ParcelAudioBar.kt", bypassSample)
                .map { it.modifierName },
        )
        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Allowlisted primitive ui/$allowedFile must be exempt when scanning viewer root",
                UiInteractionAudioScanner.scanSource("ui/$allowedFile", bypassSample).isEmpty(),
            )
        }
    }

    @Test
    fun scannerMasksCharacterLiteralsContainingQuotesWithoutInvertingSubsequentCode() {
        // Modeled after LslScriptEditorDialog.kt:L3586-L3667 where an odd count of '"' char
        // literals previously opened a bogus double-quoted string span and hid raw controls.
        val fixtureWithCharLiterals =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun LexerAndDialogSample(ch: Char, c: Char) {
                val isDoubleQuote = ch == '"'
                val isEscapedDoubleQuote = ch == '\"'
                val isSingleQuote = ch == '\''
                val isBackslash = ch == '\\'
                val matchesTriple = ch == '"' || c == '"' || ch == '\'' || ch == '`'
                Button(onClick = {}) {}
                val modifier = Modifier.clickable(onClick = {})
                val hiddenInString = "TextButton(onClick = {}) {}"
                OutlinedButton(onClick = {}) {}
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource(
            "ui/LslScriptEditorDialogFixture.kt",
            fixtureWithCharLiterals,
        )
        assertEquals(
            listOf("Button", "clickable", "OutlinedButton"),
            violations.map { it.modifierName },
        )
    }

    @Test
    fun scannerFlagsAllFifteenNewlyTrackedMaterial3ControlsWithThemedGuidance() {
        val screenWithFifteenControls =
            """
            package app.linkpoint.viewer.ui
            fun SampleFifteenNewControls() {
                ExposedDropdownMenuBox(expanded = true, onExpandedChange = {}) {}
                ExposedDropdownMenu(expanded = true, onDismissRequest = {}) {}
                Tab(selected = true, onClick = {}) {}
                IconToggleButton(checked = true, onCheckedChange = {}) {}
                FilledIconButton(onClick = {}) {}
                FilledTonalIconButton(onClick = {}) {}
                OutlinedIconButton(onClick = {}) {}
                ElevatedButton(onClick = {}) {}
                InputChip(selected = true, onClick = {}, label = {})
                SuggestionChip(onClick = {}, label = {})
                TriStateCheckbox(state = ToggleableState.On, onClick = {})
                RangeSlider(value = 0f..1f, onValueChange = {})
                SegmentedButton(selected = true, onClick = {}, shape = RectangleShape) {}
                BasicAlertDialog(onDismissRequest = {}) {}
                NavigationDrawerItem(label = {}, selected = true, onClick = {})
            }
            """.trimIndent()

        val expectedControls = listOf(
            "ExposedDropdownMenuBox",
            "ExposedDropdownMenu",
            "Tab",
            "IconToggleButton",
            "FilledIconButton",
            "FilledTonalIconButton",
            "OutlinedIconButton",
            "ElevatedButton",
            "InputChip",
            "SuggestionChip",
            "TriStateCheckbox",
            "RangeSlider",
            "SegmentedButton",
            "BasicAlertDialog",
            "NavigationDrawerItem",
        )
        val violations = UiInteractionAudioScanner.scanSource(
            "ui/SampleFifteenNewControls.kt",
            screenWithFifteenControls,
        )
        assertEquals(expectedControls, violations.map { it.modifierName })
        assertTrue(
            "Every newly added control violation must include Themed* guidance: $violations",
            violations.all { it.toString().contains("Themed") },
        )
    }

    @Test
    fun scannerCoversViewerUpdatePackageAndFlagsRawControlsInUpdateGate() {
        val viewerRoot = UiInteractionAudioScanner.resolveViewerRoot()
        val updateGateFile = viewerRoot.resolve("update/UpdateGate.kt")
        assertTrue(
            "Expected resolveViewerRoot() to include update/UpdateGate.kt",
            updateGateFile.isFile,
        )
        assertTrue(
            "Production update/UpdateGate.kt must have zero audio scanner violations",
            UiInteractionAudioScanner.scanDirectory(viewerRoot.resolve("update")).isEmpty(),
        )

        val regressedUpdateGate =
            """
            package app.linkpoint.viewer.update
            fun UpdateGateRegression() {
                Button(onClick = {}) {}
                TextButton(onClick = {}) {}
                OutlinedButton(onClick = {}) {}
            }
            """.trimIndent()
        val violations = UiInteractionAudioScanner.scanSource("update/UpdateGate.kt", regressedUpdateGate)
        assertEquals(
            listOf("Button", "TextButton", "OutlinedButton"),
            violations.map { it.modifierName },
        )
    }
}
