package app.linkpoint.viewer.ui

import android.content.SharedPreferences
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class MfaTestSharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) removals += key else { removals -= key; staged[key] = value }
        }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) removals += key else { removals -= key; staged[key] = values.toSet() }
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { removals -= key; staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { staged.remove(key); removals += key }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true; staged.clear(); removals.clear() }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class LoginMfaFlowTest {

    @Test
    fun mfaFieldIsShownUpfrontOnSecondLifeGridsAndOnChallengeForAnyGrid() {
        assertTrue(LoginMfaUiLogic.shouldShowMfaField(LoginUi.Idle, Grid.AGNI.key, ""))
        assertTrue(LoginMfaUiLogic.shouldShowMfaField(LoginUi.Idle, Grid.ADITI.key, ""))
        assertFalse(LoginMfaUiLogic.shouldShowMfaField(LoginUi.Idle, Grid.OSGRID.key, ""))
        assertTrue(
            LoginMfaUiLogic.shouldShowMfaField(
                LoginUi.NeedsMfa("Enter your 6-digit code"),
                Grid.OSGRID.key,
                "",
            ),
        )
        assertTrue(LoginMfaUiLogic.shouldShowMfaField(LoginUi.Idle, Grid.OSGRID.key, "123456"))
    }

    @Test
    fun submitGatingAllowsInitialLoginWithoutMfaAndRequiresCodeDuringNeedsMfa() {
        // Initial login on Agni without MFA code is allowed (for non-2FA accounts or trusted devices).
        assertTrue(
            LoginMfaUiLogic.canSubmitLogin(
                ui = LoginUi.Idle,
                name = "Chris Resident",
                password = "secret",
                tosAccepted = true,
                customStartMode = false,
                hasSelectedDestination = false,
                mfaInput = "",
            ),
        )

        // Once the grid returns mfa_challenge, submitting an empty or whitespace/dash-only code is blocked.
        val needsMfa = LoginUi.NeedsMfa("Enter the code from your authenticator app.")
        assertFalse(
            LoginMfaUiLogic.canSubmitLogin(
                ui = needsMfa,
                name = "Chris Resident",
                password = "secret",
                tosAccepted = true,
                customStartMode = false,
                hasSelectedDestination = false,
                mfaInput = "",
            ),
        )
        assertFalse(
            LoginMfaUiLogic.canSubmitLogin(
                ui = needsMfa,
                name = "Chris Resident",
                password = "secret",
                tosAccepted = true,
                customStartMode = false,
                hasSelectedDestination = false,
                mfaInput = "  -  ",
            ),
        )

        // Entering a valid 6-digit code (with or without spacing/dashes) enables submission immediately.
        assertTrue(
            LoginMfaUiLogic.canSubmitLogin(
                ui = needsMfa,
                name = "Chris Resident",
                password = "secret",
                tosAccepted = true,
                customStartMode = false,
                hasSelectedDestination = false,
                mfaInput = "123 456",
            ),
        )

        // Empty password is blocked by default, but permitted when passwordOptional is true (hosted Grid.LOCAL).
        assertFalse(
            LoginMfaUiLogic.canSubmitLogin(
                ui = LoginUi.Idle,
                name = "Chris Resident",
                password = "",
                tosAccepted = true,
                customStartMode = false,
                hasSelectedDestination = false,
                mfaInput = "",
            ),
        )
        assertTrue(
            LoginMfaUiLogic.canSubmitLogin(
                ui = LoginUi.Idle,
                name = "Chris Resident",
                password = "",
                tosAccepted = true,
                customStartMode = false,
                hasSelectedDestination = false,
                mfaInput = "",
                passwordOptional = true,
            ),
        )
    }

    @Test
    fun filterMfaInputStripsUnsupportedCharactersAndCapsLength() {
        assertEquals("123 456", LoginMfaUiLogic.filterMfaInput("123 456"))
        assertEquals("123-456", LoginMfaUiLogic.filterMfaInput("123-456!@#"))
        assertEquals("123456", LoginMfaUiLogic.filterMfaInput("123\u00A0456"))
        assertEquals(32, LoginMfaUiLogic.filterMfaInput("9".repeat(50)).length)
    }

    @Test
    fun clearMfaHashRemovesOnlyTargetAccountEntry() {
        val sp = MfaTestSharedPreferences()
        val prefs = Prefs(sp)
        val targetKey = AccountKey.mfaStorageKey(Grid.AGNI.key, "Chris Resident")
        val otherKey = AccountKey.mfaStorageKey(Grid.AGNI.key, "Other Resident")
        sp.edit()
            .putString(targetKey, "encrypted-stale-hash")
            .putString(otherKey, "encrypted-other-hash")
            .apply()

        // Equivalent username spelling ("chris.resident") clears the same account's MFA hash.
        prefs.clearMfaHash(Grid.AGNI.key, "chris.resident")
        assertFalse(sp.contains(targetKey))
        assertTrue(sp.contains(otherKey))
    }

    @Test
    fun loginRecoveryActionsRespectGridUrlsAndFailureCode() {
        // Official SL grids expose register, password, and help URLs; LOCAL hides all recovery links.
        assertEquals(Grid.AGNI.registerUrl, LoginRecoveryUiLogic.registerUrl(Grid.AGNI))
        assertEquals(Grid.AGNI.passwordUrl, LoginRecoveryUiLogic.passwordUrl(Grid.AGNI))
        assertEquals(Grid.AGNI.helpUrl, LoginRecoveryUiLogic.helpUrl(Grid.AGNI))
        assertEquals(null, LoginRecoveryUiLogic.registerUrl(Grid.LOCAL))
        assertEquals(null, LoginRecoveryUiLogic.passwordUrl(Grid.LOCAL))
        assertEquals(null, LoginRecoveryUiLogic.helpUrl(Grid.LOCAL))

        // Idle and Working states never show error-alert recovery actions.
        assertFalse(LoginRecoveryUiLogic.shouldShowResetPassword(LoginUi.Idle, Grid.AGNI))
        assertFalse(LoginRecoveryUiLogic.shouldShowHelpInError(LoginUi.Idle, Grid.AGNI))
        assertFalse(LoginRecoveryUiLogic.shouldShowResetPassword(LoginUi.Working, Grid.AGNI))

        // Credential failures show both Reset password and Need help logging in? on Agni.
        val badCreds = LoginUi.Failed("The name or password is incorrect.", code = "bad_credentials")
        assertTrue(LoginRecoveryUiLogic.shouldShowResetPassword(badCreds, Grid.AGNI))
        assertTrue(LoginRecoveryUiLogic.shouldShowHelpInError(badCreds, Grid.AGNI))
        assertFalse(LoginRecoveryUiLogic.shouldShowResetPassword(badCreds, Grid.LOCAL))
        assertFalse(LoginRecoveryUiLogic.shouldShowHelpInError(badCreds, Grid.LOCAL))

        // Generic OpenSim login_failed also allows Reset password when the grid provides a passwordUrl.
        val genericFail = LoginUi.Failed("Login failed", code = "login_failed")
        assertTrue(LoginRecoveryUiLogic.shouldShowResetPassword(genericFail, Grid.AGNI))
        assertTrue(LoginRecoveryUiLogic.shouldShowHelpInError(genericFail, Grid.AGNI))

        // Non-credential failures hide Reset password while keeping Need help logging in? available.
        for (code in listOf("already_logged_in", "terms", "account_disabled", "update_required", "critical_message")) {
            val nonCredFailure = LoginUi.Failed("Refused", code = code)
            assertFalse("Expected Reset password hidden for $code", LoginRecoveryUiLogic.shouldShowResetPassword(nonCredFailure, Grid.AGNI))
            assertTrue("Expected Help shown for $code", LoginRecoveryUiLogic.shouldShowHelpInError(nonCredFailure, Grid.AGNI))
        }

        // Unsafe URL schemes on a custom grid are ignored by recovery helpers.
        val unsafeGrid = Grid(
            key = "custom-unsafe-12345678",
            label = "Unsafe",
            loginUrl = "https://unsafe.example:8002/",
            registerUrl = "javascript:alert(1)",
            passwordUrl = "file:///etc/passwd",
            helpUrl = "ftp://unsafe.example/help",
        )
        assertEquals(null, LoginRecoveryUiLogic.registerUrl(unsafeGrid))
        assertEquals(null, LoginRecoveryUiLogic.passwordUrl(unsafeGrid))
        assertEquals(null, LoginRecoveryUiLogic.helpUrl(unsafeGrid))
        assertFalse(LoginRecoveryUiLogic.shouldShowResetPassword(badCreds, unsafeGrid))
        assertFalse(LoginRecoveryUiLogic.shouldShowHelpInError(badCreds, unsafeGrid))
    }
}
