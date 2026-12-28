package app.linkpoint.viewer.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ImeFocusRetentionHostsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val activeKeypadMode = KeypadModeState(
        hasNoTouchscreen = true,
        hasDpadNavigation = true,
        has12KeyKeyboard = true,
    )

    @Composable
    private fun KeypadImeTestHost(
        softKeyHost: SoftKeyHost,
        imeVisible: Boolean,
        content: @Composable () -> Unit,
    ) {
        CompositionLocalProvider(
            LocalKeypadMode provides activeKeypadMode,
            LocalSoftKeyRegistry provides softKeyHost,
            LocalImeVisibleOverride provides imeVisible,
        ) {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun TrackedFocusedTextField(
        value: String,
        onValueChange: (String) -> Unit,
        onMount: () -> Unit,
        onDispose: () -> Unit,
    ) {
        DisposableEffect(Unit) {
            onMount()
            onDispose { onDispose() }
        }
        ThemedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.testTag(INPUT_TAG),
        )
    }

    private fun verifyImeToggleCycle(
        setImeVisible: (Boolean) -> Unit,
        getMountCount: () -> Int,
        getDisposalCount: () -> Int,
    ) {
        composeRule.waitForIdle()
        val input = composeRule.onNodeWithTag(INPUT_TAG)
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        assertEquals("Expected child effect to mount once before IME opens", 1, getMountCount())
        assertEquals("Expected zero disposals before IME opens", 0, getDisposalCount())

        // IME opens: false -> true
        setImeVisible(true)
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        assertEquals("Expected child effect not to remount when IME opens", 1, getMountCount())
        assertEquals("Expected zero disposals when IME opens", 0, getDisposalCount())

        // IME closes: true -> false
        setImeVisible(false)
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        assertEquals("Expected child effect not to remount when IME closes", 1, getMountCount())
        assertEquals("Expected zero disposals when IME closes", 0, getDisposalCount())
    }

    @Test
    fun nonShellSoftKeyBarHostPreservesFocusAndEffectAcrossImeTransitions() {
        val softKeyHost = SoftKeyHost()
        var imeVisible by mutableStateOf(false)
        var text by mutableStateOf("hello")
        var mountCount = 0
        var disposalCount = 0

        composeRule.setContent {
            KeypadImeTestHost(softKeyHost = softKeyHost, imeVisible = imeVisible) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") {},
                    right = SoftKeyAction("Back") {},
                )
                NonShellSoftKeyBarHost(isInPip = false) {
                    TrackedFocusedTextField(
                        value = text,
                        onValueChange = { text = it },
                        onMount = { mountCount++ },
                        onDispose = { disposalCount++ },
                    )
                }
            }
        }

        verifyImeToggleCycle(
            setImeVisible = { imeVisible = it },
            getMountCount = { mountCount },
            getDisposalCount = { disposalCount },
        )
    }

    @Test
    fun accessibleModalOverlayHostPreservesFocusAndEffectAcrossImeTransitions() {
        val softKeyHost = SoftKeyHost()
        var imeVisible by mutableStateOf(false)
        var text by mutableStateOf("hello")
        var mountCount = 0
        var disposalCount = 0

        composeRule.setContent {
            KeypadImeTestHost(softKeyHost = softKeyHost, imeVisible = imeVisible) {
                AccessibleModalOverlayHost(
                    paneTitle = "Test Overlay",
                    onDismiss = {},
                    playTransitionSound = false,
                ) { _, _ ->
                    TrackedFocusedTextField(
                        value = text,
                        onValueChange = { text = it },
                        onMount = { mountCount++ },
                        onDispose = { disposalCount++ },
                    )
                }
            }
        }

        verifyImeToggleCycle(
            setImeVisible = { imeVisible = it },
            getMountCount = { mountCount },
            getDisposalCount = { disposalCount },
        )
    }

    @Test
    fun themedDialogPreservesFocusAndEffectAcrossImeTransitions() {
        val softKeyHost = SoftKeyHost()
        var imeVisible by mutableStateOf(false)
        var text by mutableStateOf("hello")
        var mountCount = 0
        var disposalCount = 0

        composeRule.setContent {
            KeypadImeTestHost(softKeyHost = softKeyHost, imeVisible = imeVisible) {
                ThemedDialog(
                    title = "Test Dialog",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    TrackedFocusedTextField(
                        value = text,
                        onValueChange = { text = it },
                        onMount = { mountCount++ },
                        onDispose = { disposalCount++ },
                    )
                }
            }
        }

        verifyImeToggleCycle(
            setImeVisible = { imeVisible = it },
            getMountCount = { mountCount },
            getDisposalCount = { disposalCount },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetPreservesFocusAndEffectAcrossImeTransitions() {
        val softKeyHost = SoftKeyHost()
        var imeVisible by mutableStateOf(false)
        var text by mutableStateOf("hello")
        var mountCount = 0
        var disposalCount = 0

        composeRule.setContent {
            KeypadImeTestHost(softKeyHost = softKeyHost, imeVisible = imeVisible) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Test Bottom Sheet",
                    playTransitionSound = false,
                ) {
                    TrackedFocusedTextField(
                        value = text,
                        onValueChange = { text = it },
                        onMount = { mountCount++ },
                        onDispose = { disposalCount++ },
                    )
                }
            }
        }

        verifyImeToggleCycle(
            setImeVisible = { imeVisible = it },
            getMountCount = { mountCount },
            getDisposalCount = { disposalCount },
        )
    }

    private companion object {
        const val INPUT_TAG = "ime_focus_retention_input"
    }
}
