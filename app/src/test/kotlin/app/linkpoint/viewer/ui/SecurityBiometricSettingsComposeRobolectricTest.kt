package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.biometricPaymentConfirmEnabled
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SecurityBiometricSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun securityBiometricSettingsPanelExposesPanelAndTogglesAndPersistsSettings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setBiometricPaymentConfirmEnabled(false)
        app.host.setBiometricPaymentThresholdLinden(BiometricGatePolicy.DEFAULT_PAYMENT_THRESHOLD_LINDEN)
        app.host.setBiometricSavedAccountUnlockEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SecurityBiometricSettingsPanel(
                        host = app.host,
                        accentColor = Color(0xFF57F1DB),
                        buttonShape = RoundedCornerShape(12.dp),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_security_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_biometric_payment_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.biometricPaymentConfirmEnabled.value)
        val _ = composeRule.onNodeWithTag("settings_biometric_threshold_preset_0")
            .performScrollTo()
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_biometric_account_unlock_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.biometricSavedAccountUnlockEnabled.value)

        val reloaded = Prefs(app)
        assertTrue(reloaded.biometricPaymentConfirmEnabled)
        assertTrue(reloaded.biometricSavedAccountUnlockEnabled)
    }
}
