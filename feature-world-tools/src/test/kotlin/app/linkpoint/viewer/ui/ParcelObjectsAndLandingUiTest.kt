package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Contract tests for the dedicated Parcel Objects tab, auto-return timer, selective owner return,
 * Landing Point & Teleport Routing card, and scoped `ParcelUpdateFlags` saves in [ParcelAdminScreen].
 */
class ParcelObjectsAndLandingUiTest {
    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun parcelAdminScreenWiresObjectsTabAutoReturnAndSelectiveOwnerReturn() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" +
            loadPackage("feature-world-tools", "app.linkpoint.viewer.ui")
        val rootSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("Must define ParcelAdminTab.OBJECTS", src.contains("OBJECTS(\"Objects\", labelRes = FeatureWorldToolsR.string.enum_parcel_admin_tab_objects)"))
        assertTrue("Must wire objects sub-view to ParcelAdminTab.OBJECTS", src.contains("\"objects\" -> ParcelAdminTab.OBJECTS"))
        assertTrue(
            "Must expose objects entry in CSUB[SCREEN_PARCEL] with parcel_tab_ test tag",
            app.linkpoint.viewer.ScreenSubViewRegistry.CSUB[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_PARCEL]
                ?.any { it.id == "objects" } == true &&
                rootSrc.contains("ScreenSubViewRegistry.SCREEN_PARCEL -> \"parcel_tab_\${entry.id}\""),
        )
        assertTrue("Must request parcel object owners on Objects tab", src.contains("requestParcelObjectOwners()"))
        assertTrue("Must collect parcelObjectOwners", src.contains("parcelObjectOwners.collectAsStateWithLifecycle()"))
        assertTrue("Must define modular ParcelObjectsSection", src.contains("fun ParcelObjectsSection("))
        assertTrue("Must provide auto-return input and apply button", src.contains("parcel_auto_return_input") && src.contains("parcel_auto_return_apply"))
        assertTrue("Must call setParcelAutoReturn", src.contains("host.session.setParcelAutoReturn("))
        assertTrue("Must use ThemedCheckboxRow for per-owner selection", src.contains("ThemedCheckboxRow("))
        assertTrue("Must gate Return Selected behind ConfirmDestructiveDialog", src.contains("parcel_return_selected") && src.contains("parcel_confirm_return_selected"))
        assertTrue("Must call returnParcelObjects with RT_LIST (16L)", src.contains("returnParcelObjects(16L, selectedIdsToReturn)"))
        assertFalse("Must not use raw Material Checkbox", Regex("""(?<![A-Za-z0-9_])Checkbox\s*\(""").containsMatchIn(src))
    }

    @Test
    fun parcelAdminScreenWiresShowControlsInlineHighlightBannerAndPreReturnHighlight() {
        val appUiSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val toolsUiSrc = loadPackage("feature-world-tools", "app.linkpoint.viewer.ui")
        assertTrue("Must render inline highlight banner with Clear action", toolsUiSrc.contains("parcel_objects_highlight_banner") && toolsUiSrc.contains("parcel_objects_highlight_clear"))
        assertTrue(
            "Must expose Show Owner, Show Group, Show Others, and Highlight Selected controls",
            toolsUiSrc.contains("parcel_show_owner") &&
                toolsUiSrc.contains("parcel_show_group") &&
                toolsUiSrc.contains("parcel_show_others") &&
                toolsUiSrc.contains("parcel_highlight_selected"),
        )
        assertTrue("Must wire onShowOwner to ParcelReturnType.OWNER", appUiSrc.contains("onShowOwner =") && appUiSrc.contains("ParcelReturnType.OWNER"))
        assertTrue("Must highlight selected owners on toggle and before Return Selected", appUiSrc.contains("highlightSelectedOwners(nextSelected)") && appUiSrc.contains("highlightSelectedOwners(selectedOwnerIds)"))
        assertTrue("Must highlight Others and Group before opening return confirmation dialogs", appUiSrc.contains("onRequestReturnOthers =") && appUiSrc.contains("onRequestReturnGroup ="))
    }

    @Test
    fun parcelAdminScreenWiresLandingPointCardAndScopedParcelUpdateFlags() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("Must render Landing Point card in Options tab", src.contains("parcel_landing_card"))
        assertTrue(
            "Must provide Blocked, Landing Point, and Anywhere routing chips",
            src.contains("parcel_landing_blocked") &&
                src.contains("parcel_landing_point") &&
                src.contains("parcel_landing_anywhere"),
        )
        assertTrue("Must provide Set to Here, Clear, and Apply Landing buttons", src.contains("parcel_landing_set_here") && src.contains("parcel_landing_clear") && src.contains("parcel_landing_apply"))
        assertTrue("General tab must save with ParcelUpdateFlags.GENERAL", src.contains("ParcelUpdateFlags.GENERAL"))
        assertTrue("Options flags must save with ParcelUpdateFlags.OPTIONS_FLAGS", src.contains("ParcelUpdateFlags.OPTIONS_FLAGS"))
        assertTrue("Landing card must save with ParcelUpdateFlags.LANDING", src.contains("ParcelUpdateFlags.LANDING"))
    }

    @Test
    fun validateParcelPassInputEnforcesPositivePriceAndHoursWhenEnabled() {
        val valid =
            validateParcelPassInput(
                sellPasses = true,
                priceText = " 50 ",
                hoursText = " 2.5 ",
            )
        assertTrue(valid.isValid)
        assertEquals(50, valid.passPrice)
        assertEquals(2.5f, valid.passHours, 0.0001f)
        assertNull(valid.priceErrorRes)
        assertNull(valid.hoursErrorRes)

        val zeroValues =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "0",
                hoursText = "0",
            )
        assertFalse(zeroValues.isValid)
        assertEquals(FeatureWorldToolsR.string.settings_parcel_admin_pass_price_invalid, zeroValues.priceErrorRes)
        assertEquals(FeatureWorldToolsR.string.settings_parcel_admin_pass_hours_invalid, zeroValues.hoursErrorRes)

        val invalidText =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "-10",
                hoursText = "NaN",
            )
        assertFalse(invalidText.isValid)
        assertEquals(FeatureWorldToolsR.string.settings_parcel_admin_pass_price_invalid, invalidText.priceErrorRes)
        assertEquals(FeatureWorldToolsR.string.settings_parcel_admin_pass_hours_invalid, invalidText.hoursErrorRes)

        val infiniteHours =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "25",
                hoursText = "Infinity",
            )
        assertFalse(infiniteHours.isValid)
        assertNull(infiniteHours.priceErrorRes)
        assertEquals(FeatureWorldToolsR.string.settings_parcel_admin_pass_hours_invalid, infiniteHours.hoursErrorRes)

        val germanCommaHours =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "25",
                hoursText = "1,5",
                locale = java.util.Locale.GERMANY,
            )
        assertTrue(germanCommaHours.isValid)
        assertEquals(25, germanCommaHours.passPrice)
        assertEquals(1.5f, germanCommaHours.passHours, 0.0001f)
        assertNull(germanCommaHours.hoursErrorRes)

        val usDotHours =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "25",
                hoursText = "1.5",
                locale = java.util.Locale.US,
            )
        assertTrue(usDotHours.isValid)
        assertEquals(1.5f, usDotHours.passHours, 0.0001f)
        assertNull(usDotHours.hoursErrorRes)
    }

    @Test
    fun validateParcelPassInputAllowsSavingImmediatelyWhenDisabled() {
        val blankDisabled =
            validateParcelPassInput(
                sellPasses = false,
                priceText = "",
                hoursText = "",
                fallbackPrice = 40,
                fallbackHours = 3f,
            )
        assertTrue(blankDisabled.isValid)
        assertEquals(40, blankDisabled.passPrice)
        assertEquals(3f, blankDisabled.passHours, 0.0001f)
        assertNull(blankDisabled.priceErrorRes)
        assertNull(blankDisabled.hoursErrorRes)

        val zeroDisabled =
            validateParcelPassInput(
                sellPasses = false,
                priceText = "0",
                hoursText = "0",
                fallbackPrice = 40,
                fallbackHours = 3f,
            )
        assertTrue(zeroDisabled.isValid)
        assertEquals(0, zeroDisabled.passPrice)
        assertEquals(0f, zeroDisabled.passHours, 0.0001f)
    }

    @Test
    fun formatParcelPassHoursInputFormatsWholeDecimalAndNonPositiveValues() {
        assertEquals("0", formatParcelPassHoursInput(0f))
        assertEquals("0", formatParcelPassHoursInput(-1f))
        assertEquals("0", formatParcelPassHoursInput(Float.NaN))
        assertEquals("1", formatParcelPassHoursInput(1f))
        assertEquals("24", formatParcelPassHoursInput(24.0f))
        assertEquals("1.5", formatParcelPassHoursInput(1.5f))
    }
}
