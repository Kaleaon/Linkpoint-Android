package app.linkpoint.viewer.ui

import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.security.BiometricCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

class LoginIdleFooterLogicTest {

    @Test
    fun resolveBiometricReadinessCoversEveryCapabilityAndToggleState() {
        assertEquals(
            LoginBiometricReadiness.READY,
            LoginIdleFooterLogic.resolveBiometricReadiness(enabled = true, capability = BiometricCapability.AVAILABLE),
        )
        assertEquals(
            LoginBiometricReadiness.DISABLED,
            LoginIdleFooterLogic.resolveBiometricReadiness(enabled = false, capability = BiometricCapability.AVAILABLE),
        )
        assertEquals(
            LoginBiometricReadiness.NOT_ENROLLED,
            LoginIdleFooterLogic.resolveBiometricReadiness(enabled = true, capability = BiometricCapability.NONE_ENROLLED),
        )
        assertEquals(
            LoginBiometricReadiness.NOT_ENROLLED,
            LoginIdleFooterLogic.resolveBiometricReadiness(enabled = false, capability = BiometricCapability.NONE_ENROLLED),
        )
        assertEquals(
            LoginBiometricReadiness.SECURITY_UPDATE_REQUIRED,
            LoginIdleFooterLogic.resolveBiometricReadiness(
                enabled = true,
                capability = BiometricCapability.SECURITY_UPDATE_REQUIRED,
            ),
        )
        assertEquals(
            LoginBiometricReadiness.UNAVAILABLE,
            LoginIdleFooterLogic.resolveBiometricReadiness(enabled = true, capability = BiometricCapability.NO_HARDWARE),
        )
        assertEquals(
            LoginBiometricReadiness.UNAVAILABLE,
            LoginIdleFooterLogic.resolveBiometricReadiness(enabled = false, capability = BiometricCapability.UNAVAILABLE),
        )
    }

    @Test
    fun resolveLatestSessionReturnsNullWhenHistoryIsEmptyOrOnlyPreLoginProfilesExist() {
        assertNull(
            LoginIdleFooterLogic.resolveLatestSession(
                savedAccounts = emptyList(),
                customGrids = emptyList(),
                recentRegionForGrid = { "Da Boom" },
                homeLabel = "Home",
                lastLocationLabel = "Last location",
            ),
        )

        val preLoginOnly = listOf(
            SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Alice Resident",
                startLocation = "last",
                lastLoginMs = 0L,
            ),
        )
        assertNull(
            LoginIdleFooterLogic.resolveLatestSession(
                savedAccounts = preLoginOnly,
                customGrids = emptyList(),
                recentRegionForGrid = { "Da Boom" },
                homeLabel = "Home",
                lastLocationLabel = "Last location",
            ),
        )
    }

    @Test
    fun formatIdleFooterLineShowsOnlyBiometricReadinessWhenNoPreviousSessionExists() {
        val line = LoginIdleFooterLogic.formatIdleFooterLine(
            session = null,
            biometricLabel = "Biometric unlock ready",
            lastSessionTemplate = "Last: %1\$s · %2\$s · %3\$s · %4\$s",
            zoneId = ZoneOffset.UTC,
            locale = Locale.forLanguageTag("en-US"),
        )
        assertEquals("Biometric unlock ready", line)
        assertFalse(line.contains("Last:"))
    }

    @Test
    fun resolveLatestSessionPicksMostRecentLoginAndResolvesRegionAcrossStartLocationKinds() {
        val older = SavedAccountProfile(
            gridKey = Grid.ADITI.key,
            gridLabel = Grid.ADITI.label,
            residentName = "Old Account",
            startLocation = "home",
            lastLoginMs = 1_700_000_000_000L,
        )
        val newerWithLast = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Ruth Resident",
            startLocation = "last",
            lastLoginMs = 1_700_000_500_000L,
        )
        val preLogin = SavedAccountProfile(
            gridKey = Grid.OSGRID.key,
            gridLabel = Grid.OSGRID.label,
            residentName = "New Alt",
            startLocation = "uri:Ahern&128&128&30",
            lastLoginMs = 0L,
        )

        val withRecent = LoginIdleFooterLogic.resolveLatestSession(
            savedAccounts = listOf(older, preLogin, newerWithLast),
            customGrids = emptyList(),
            recentRegionForGrid = { gridKey -> if (gridKey == Grid.AGNI.key) "Da Boom" else null },
            homeLabel = "Home",
            lastLocationLabel = "Last location",
        )
        assertNotNull(withRecent)
        assertEquals(Grid.AGNI.label, withRecent!!.gridLabel)
        assertEquals("Da Boom", withRecent.regionLabel)
        assertEquals(1_700_000_500_000L, withRecent.lastLoginMs)

        val withoutRecent = LoginIdleFooterLogic.resolveLatestSession(
            savedAccounts = listOf(newerWithLast),
            customGrids = emptyList(),
            recentRegionForGrid = { null },
            homeLabel = "Home",
            lastLocationLabel = "Last location",
        )
        assertEquals("Last location", withoutRecent?.regionLabel)

        val withSlurl = LoginIdleFooterLogic.resolveLatestSession(
            savedAccounts = listOf(newerWithLast.copy(startLocation = "uri:Ahern&128&128&30")),
            customGrids = emptyList(),
            recentRegionForGrid = { "Da Boom" },
            homeLabel = "Home",
            lastLocationLabel = "Last location",
        )
        assertEquals("Ahern", withSlurl?.regionLabel)

        val withHome = LoginIdleFooterLogic.resolveLatestSession(
            savedAccounts = listOf(newerWithLast.copy(startLocation = "home")),
            customGrids = emptyList(),
            recentRegionForGrid = { "Da Boom" },
            homeLabel = "Home",
            lastLocationLabel = "Last location",
        )
        assertEquals("Home", withHome?.regionLabel)
    }

    @Test
    fun formatIdleFooterLineFormatsGridRegionLocalTimeAndBiometricState() {
        val timestampMs = Instant.parse("2026-06-15T14:02:00Z").toEpochMilli()
        val session = LoginIdleSessionSummary(
            gridLabel = "Second Life (Agni)",
            regionLabel = "Da Boom",
            lastLoginMs = timestampMs,
        )
        val line = LoginIdleFooterLogic.formatIdleFooterLine(
            session = session,
            biometricLabel = "Biometric unlock ready",
            lastSessionTemplate = "Last: %1\$s · %2\$s · %3\$s · %4\$s",
            zoneId = ZoneOffset.UTC,
            locale = Locale.forLanguageTag("en-GB"),
        )
        assertEquals("Last: Second Life (Agni) · Da Boom · 14:02 · Biometric unlock ready", line)
    }

    @Test
    fun formatIdleFooterLineIsolatesBidiTokensInArabicLocale() {
        val timestampMs = Instant.parse("2026-06-15T14:02:00Z").toEpochMilli()
        val session = LoginIdleSessionSummary(
            gridLabel = "Second Life (Agni)",
            regionLabel = "Da Boom",
            lastLoginMs = timestampMs,
        )
        val line = LoginIdleFooterLogic.formatIdleFooterLine(
            session = session,
            biometricLabel = "الفتح البيومتري جاهز",
            lastSessionTemplate = "الأخير: %1\$s · %2\$s · %3\$s · %4\$s",
            zoneId = ZoneOffset.UTC,
            locale = Locale.forLanguageTag("ar"),
        )
        // FSI/PDI around grid & region, LRI/PDI around formatted time.
        assertTrue(line.contains("\u2068Second Life (Agni)\u2069"))
        assertTrue(line.contains("\u2068Da Boom\u2069"))
        assertTrue(line.contains("\u2066"))
        assertTrue(line.contains("الفتح البيومتري جاهز"))
    }
}
