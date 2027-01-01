package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.ProbedGridInfo
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w600dp-h800dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsAdvancedRlvaFocusRetentionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { name ->
                val id = app.resources.getIdentifier(name, "plurals", app.packageName)
                if (id != 0) id else UiComponentsR.plurals.chat_jump_to_bottom_new_messages
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun rlvaTrustedOwnerInputRetainsFocusAndTextAcrossWidthAndFontScaleReflow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_focus_retention_prefs", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        host.setRlvaEnabled(true)
        host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)

        val containerWidth = mutableStateOf(520.dp)
        val fontScale = mutableFloatStateOf(1f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
                    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
                    val state = rememberSettingsScreenState(lovenseConfig)
                    val buttonShape = SettingsThemeStyle.buttonShape(LocalLinkpointLayout.current)
                    Box(modifier = Modifier.width(containerWidth.value)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            SettingsAdvancedRlvaPanel(
                                host = host,
                                state = state,
                                rlvaEnabled = rlvaEnabled,
                                rlvaRestrictions = rlvaRestrictions,
                                advancedSubtitle = "Active",
                                accentColor = MaterialTheme.colorScheme.primary,
                                buttonShape = buttonShape,
                                collapsible = false,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "test_rlva_header",
                            )
                        }
                    }
                }
            }
        }

        val input = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
        val addButton = composeRule.onNodeWithTag("settings_rlva_trusted_owner_add")
        composeRule.waitForIdle()
        val _ = input.performScrollTo()
        val _ = input.requestFocus().assertIsFocused()
        input.performTextInput("55555555")
        composeRule.waitForIdle()

        // Narrow below COMPACT_ACTION_ROW_STACK_MIN_WIDTH so input and Add button stack vertically.
        composeRule.runOnIdle { containerWidth.value = 300.dp }
        composeRule.waitForIdle()
        val _ = addButton.performScrollTo()
        assertTrue(addButton.getUnclippedBoundsInRoot().top > input.getUnclippedBoundsInRoot().top)
        val _ = input.assertIsFocused()
        input.performTextInput("-1111")
        val _ = input.assertTextContains("55555555-1111")

        // Expand back to wide row, then stack again via 1.6x font scale.
        composeRule.runOnIdle { containerWidth.value = 520.dp }
        composeRule.waitForIdle()
        composeRule.runOnIdle { fontScale.floatValue = 1.6f }
        composeRule.waitForIdle()
        val _ = addButton.performScrollTo()
        assertTrue(addButton.getUnclippedBoundsInRoot().top > input.getUnclippedBoundsInRoot().top)
        val _ = input.assertIsFocused()
        input.performTextInput("-4111")
        val _ = input.assertTextContains("55555555-1111-4111")
    }

    @Test
    fun addCustomGridDialogUriInputRetainsFocusAndTextAcrossInlineFetchReflow() {
        val containerWidth = mutableStateOf(560.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.width(containerWidth.value)) {
                    AddCustomGridDialog(
                        onDismiss = {},
                        onAddGrid = { _, _ -> },
                        onProbeGridInfo = { rawUri, _, _, _ ->
                            ProbedGridInfo(
                                loginUrl = rawUri,
                                gridName = "Test Grid",
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val uriInput = composeRule.onNodeWithTag("custom_grid_uri_input")
        val _ = uriInput.performScrollTo()
        val _ = uriInput.requestFocus().assertIsFocused()
        uriInput.performTextInput("https://grid.example.org")
        composeRule.waitForIdle()

        // Narrow below expanded inline row threshold so URI field and Fetch button stack vertically.
        composeRule.runOnIdle { containerWidth.value = 280.dp }
        composeRule.waitForIdle()
        val _ = uriInput.assertIsFocused()
        uriInput.performTextInput(":8002")
        val _ = uriInput.assertTextContains("https://grid.example.org:8002")

        // Expand back to wide inline Row and verify focus and text remain intact.
        composeRule.runOnIdle { containerWidth.value = 560.dp }
        composeRule.waitForIdle()
        val _ = uriInput.assertIsFocused()
        uriInput.performTextInput("/login")
        val _ = uriInput.assertTextContains("https://grid.example.org:8002/login")
    }
}
