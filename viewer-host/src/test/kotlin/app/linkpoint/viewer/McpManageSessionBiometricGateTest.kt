package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.biometric.BiometricPrompt
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.data.savePassword
import app.linkpoint.viewer.data.setTosAccepted
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.security.BiometricGatePolicy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class McpManageSessionBiometricGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = ArrayList<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun newHostWithSavedAccount(
        name: String,
        biometricEnabled: Boolean,
        password: String = "SuperSecretSavedPassword!",
    ): Pair<ViewerHost, SavedAccountProfile> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("mcp_bio_gate_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "mcp_bio_gate_${name}_key") { key }
        val prefs = Prefs(sp, secrets = secrets)
        prefs.biometricSavedAccountUnlockEnabled = biometricEnabled
        prefs.setTosAccepted("agni", true)
        val profile = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
            startLocation = "last",
            lastLoginMs = 1_700_000_000_000L,
        )
        prefs.upsertSavedAccount(profile)
        if (password.isNotEmpty()) {
            prefs.savePassword(profile.gridKey, profile.residentName, password)
        }
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        return host to profile
    }

    @Test
    fun manageSessionLoginSavedFailsClosedWhenBiometricUnlockEnabled() = runTest {
        val secret = "SuperSecretSavedPassword!"
        val (host, profile) = newHostWithSavedAccount("login_saved_blocked", biometricEnabled = true, password = secret)
        val bridge = McpSessionBridgeImpl(host)

        val result = bridge.manageSession(
            buildJsonObject {
                put("action", "login_saved")
                put("gridKey", profile.gridKey)
                put("residentName", profile.residentName)
            },
        )

        assertTrue("login_saved must fail closed when biometric unlock is enabled", result.isError)
        assertFalse("Error message must never leak saved password", result.text.contains(secret))
        assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
        assertEquals(LoginUi.Idle, host.loginUi.value)
    }

    @Test
    fun manageSessionSwitchAltFailsClosedWhenBiometricUnlockEnabled() = runTest {
        val secret = "SuperSecretSavedPassword!"
        val (host, profile) = newHostWithSavedAccount("switch_alt_blocked", biometricEnabled = true, password = secret)
        val bridge = McpSessionBridgeImpl(host)

        val result = bridge.manageSession(
            buildJsonObject {
                put("action", "switch_alt")
                put("gridKey", profile.gridKey)
                put("residentName", profile.residentName)
            },
        )

        assertTrue("switch_alt must fail closed when biometric unlock is enabled", result.isError)
        assertFalse("Error message must never leak saved password", result.text.contains(secret))
        assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
        assertEquals(LoginUi.Idle, host.loginUi.value)
    }

    @Test
    fun manageSessionLogoutRemainsAllowedWhenBiometricUnlockEnabled() = runTest {
        val (host, _) = newHostWithSavedAccount("logout_allowed", biometricEnabled = true)
        val bridge = McpSessionBridgeImpl(host)

        val result = bridge.manageSession(
            buildJsonObject {
                put("action", "logout")
            },
        )

        assertFalse("Non-credential logout action must remain permitted", result.isError)
    }

    @Test
    fun switchToSavedAccountDoesNotAutoLoginWithoutBiometricVerificationWhenEnabled() {
        val (host, profile) = newHostWithSavedAccount("switch_unverified", biometricEnabled = true)

        host.switchToSavedAccount(profile)

        assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
        assertEquals(LoginUi.Idle, host.loginUi.value)
    }

    @Test
    fun launcherShortcutSwitchAccountQueuesForegroundBiometricGateWhenEnabled() {
        val (host, profile) = newHostWithSavedAccount("shortcut_queued", biometricEnabled = true)

        host.handleLauncherShortcut(
            LauncherShortcutAction.SwitchAccount(
                gridKey = profile.gridKey,
                residentName = profile.residentName,
            ),
        )

        assertEquals(
            "SwitchAccount shortcut must queue pendingBiometricAccountSwitch instead of logging in directly",
            profile,
            host.pendingBiometricAccountSwitch.value,
        )
        assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
        assertEquals(LoginUi.Idle, host.loginUi.value)

        host.consumePendingBiometricAccountSwitch(profile)
        assertNull(host.pendingBiometricAccountSwitch.value)
    }

    @Test
    fun dispatchSavedAccountSwitchEnforcesFailClosedBiometricGate() {
        var authorizedCalls = 0
        var lastVerified: Boolean? = null
        var promptCalls = 0
        var blockedReasons = ArrayList<BiometricAuthResult?>()

        // 1. Gate disabled -> allows directly without prompting
        BiometricGatePolicy.dispatchSavedAccountSwitch(
            enabled = false,
            hasSavedCredential = true,
            capability = BiometricCapability.AVAILABLE,
            prompt = { promptCalls++ },
            onAuthorized = { verified ->
                authorizedCalls++
                lastVerified = verified
            },
            onBlocked = { blockedReasons += it },
        )
        assertEquals(1, authorizedCalls)
        assertEquals(false, lastVerified)
        assertEquals(0, promptCalls)
        assertTrue(blockedReasons.isEmpty())

        // 2. Gate enabled + unavailable hardware -> fails closed (FallbackUnavailable)
        BiometricGatePolicy.dispatchSavedAccountSwitch(
            enabled = true,
            hasSavedCredential = true,
            capability = BiometricCapability.NONE_ENROLLED,
            prompt = { promptCalls++ },
            onAuthorized = { authorizedCalls++ },
            onBlocked = { blockedReasons += it },
        )
        assertEquals(1, authorizedCalls)
        assertEquals(0, promptCalls)
        assertEquals(1, blockedReasons.size)
        assertTrue(blockedReasons.last() is BiometricAuthResult.NotAvailable)

        // 3. Gate enabled + available + user cancels -> aborts
        BiometricGatePolicy.dispatchSavedAccountSwitch(
            enabled = true,
            hasSavedCredential = true,
            capability = BiometricCapability.AVAILABLE,
            prompt = { deliver ->
                promptCalls++
                deliver(BiometricAuthResult.Cancelled)
            },
            onAuthorized = { authorizedCalls++ },
            onBlocked = { blockedReasons += it },
        )
        assertEquals(1, authorizedCalls)
        assertEquals(1, promptCalls)
        assertEquals(BiometricAuthResult.Cancelled, blockedReasons.last())

        // 4. Gate enabled + available + auth fails -> aborts
        BiometricGatePolicy.dispatchSavedAccountSwitch(
            enabled = true,
            hasSavedCredential = true,
            capability = BiometricCapability.AVAILABLE,
            prompt = { deliver ->
                promptCalls++
                deliver(BiometricAuthResult.Failed(BiometricPrompt.ERROR_LOCKOUT, "Locked out"))
            },
            onAuthorized = { authorizedCalls++ },
            onBlocked = { blockedReasons += it },
        )
        assertEquals(1, authorizedCalls)
        assertEquals(2, promptCalls)
        assertTrue(blockedReasons.last() is BiometricAuthResult.Failed)

        // 5. Gate enabled + available + auth NotAvailable -> aborts
        BiometricGatePolicy.dispatchSavedAccountSwitch(
            enabled = true,
            hasSavedCredential = true,
            capability = BiometricCapability.AVAILABLE,
            prompt = { deliver ->
                promptCalls++
                deliver(BiometricAuthResult.NotAvailable(BiometricCapability.UNAVAILABLE))
            },
            onAuthorized = { authorizedCalls++ },
            onBlocked = { blockedReasons += it },
        )
        assertEquals(1, authorizedCalls)
        assertEquals(3, promptCalls)
        assertTrue(blockedReasons.last() is BiometricAuthResult.NotAvailable)

        // 6. Gate enabled + available + auth succeeds -> authorizes with biometricVerified = true
        BiometricGatePolicy.dispatchSavedAccountSwitch(
            enabled = true,
            hasSavedCredential = true,
            capability = BiometricCapability.AVAILABLE,
            prompt = { deliver ->
                promptCalls++
                deliver(BiometricAuthResult.Succeeded)
            },
            onAuthorized = { verified ->
                authorizedCalls++
                lastVerified = verified
            },
            onBlocked = { blockedReasons += it },
        )
        assertEquals(2, authorizedCalls)
        assertEquals(true, lastVerified)
        assertEquals(4, promptCalls)
    }
}
