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
}
