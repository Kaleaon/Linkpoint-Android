package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.model.ParcelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class SharedEepAdminSectionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun estateAdminTabIncludesEnvironmentTab() {
        assertTrue(EstateAdminTab.entries.contains(EstateAdminTab.ENVIRONMENT))
        assertEquals("estate_admin_tab_environment", EstateAdminTab.ENVIRONMENT.testTag)
    }

    @Test
    fun resolveActiveEnvironmentKindDistinguishesParcelRegionAndDefault() {
        val customPayload = EnvironmentSerializer.extEnvironmentPayload(
            dayCycle = EnvironmentSerializer.singleFrameDayCycle(Env.DEFAULT_SKY, Env.DEFAULT_WATER),
            dayLength = 14400.0,
        )
        val customEnv = requireNotNull(RegionEnvironment.fromLlsd(customPayload))
        val parcelWithOverride = ParcelInfo(
            localId = 7,
            name = "Harbor Parcel",
            description = "",
            areaSqm = 512,
            ownerId = null,
            maxPrims = 117,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelEnvironmentVersion = 2,
        )
        val parcelInherited = parcelWithOverride.copy(parcelEnvironmentVersion = -1)

        assertEquals(
            ActiveEnvironmentKind.PARCEL_OVERRIDE,
            resolveActiveEnvironmentKind(EepAdminScope.PARCEL, parcelWithOverride, customEnv),
        )
        assertEquals(
            ActiveEnvironmentKind.REGION_CUSTOM,
            resolveActiveEnvironmentKind(EepAdminScope.PARCEL, parcelInherited, customEnv),
        )
        assertEquals(
            ActiveEnvironmentKind.REGION_CUSTOM,
            resolveActiveEnvironmentKind(EepAdminScope.REGION, parcelWithOverride, customEnv),
        )
        assertEquals(
            ActiveEnvironmentKind.DEFAULT,
            resolveActiveEnvironmentKind(EepAdminScope.REGION, parcelInherited, RegionEnvironment.FALLBACK),
        )
        assertEquals(
            ActiveEnvironmentKind.DEFAULT,
            resolveActiveEnvironmentKind(EepAdminScope.PARCEL, parcelInherited, RegionEnvironment.FALLBACK),
        )
    }

    @Test
    fun formatEepDayLengthHoursFormatsWholeAndFractionalHours() {
        assertEquals("4h", formatEepDayLengthHours(14400.0, Locale.US))
        assertEquals("2.5h", formatEepDayLengthHours(9000.0, Locale.US))
        assertEquals("0h", formatEepDayLengthHours(-100.0, Locale.US))
    }
}
