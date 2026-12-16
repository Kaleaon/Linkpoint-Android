package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract tests for the dedicated Parcel Objects tab, auto-return timer, selective owner return,
 * Landing Point & Teleport Routing card, and scoped `ParcelUpdateFlags` saves in [ParcelAdminScreen].
 */
class ParcelObjectsAndLandingUiTest {
    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file =
            candidates.firstOrNull { it.exists() }
                ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun parcelAdminScreenWiresObjectsTabAutoReturnAndSelectiveOwnerReturn() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ParcelAdminScreen.kt")
        val rootSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")
        assertTrue("Must define ParcelAdminTab.OBJECTS", src.contains("OBJECTS(\"Objects\")"))
        assertTrue("Must wire objects sub-view to ParcelAdminTab.OBJECTS", src.contains("\"objects\" -> ParcelAdminTab.OBJECTS"))
        assertTrue(
            "Must expose objects entry in CSUB[SCREEN_PARCEL] with parcel_tab_ test tag",
            app.linkpoint.viewer.ScreenSubViewRegistry.CSUB[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_PARCEL]
                ?.any { it.id == "objects" } == true &&
                rootSrc.contains("ScreenSubViewRegistry.SCREEN_PARCEL -> \"parcel_tab_\${entry.id}\""),
        )
        assertTrue("Must request parcel object owners on Objects tab", src.contains("requestParcelObjectOwners()"))
        assertTrue("Must collect parcelObjectOwners", src.contains("parcelObjectOwners.collectAsState()"))
        assertTrue("Must define modular ParcelObjectsSection", src.contains("private fun ParcelObjectsSection("))
        assertTrue("Must provide auto-return input and apply button", src.contains("parcel_auto_return_input") && src.contains("parcel_auto_return_apply"))
        assertTrue("Must call setParcelAutoReturn", src.contains("host.session.setParcelAutoReturn("))
        assertTrue("Must use ThemedCheckboxRow for per-owner selection", src.contains("ThemedCheckboxRow("))
        assertTrue("Must gate Return Selected behind ConfirmDestructiveDialog", src.contains("parcel_return_selected") && src.contains("parcel_confirm_return_selected"))
        assertTrue("Must call returnParcelObjects with RT_LIST (16L)", src.contains("returnParcelObjects(16L, selectedIdsToReturn)"))
        assertFalse("Must not use raw Material Checkbox", Regex("""(?<![A-Za-z0-9_])Checkbox\s*\(""").containsMatchIn(src))
    }

    @Test
    fun parcelAdminScreenWiresLandingPointCardAndScopedParcelUpdateFlags() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ParcelAdminScreen.kt")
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
    fun validateParcelPassInputRequiresPositivePriceAndDurationWhenSellingPasses() {
        val valid =
            validateParcelPassInput(
                sellPasses = true,
                passPriceText = "50",
                passHoursText = "1.5",
            )
        assertTrue(valid.isValid)
        assertEquals(50, valid.passPrice)
        assertEquals(1.5f, valid.passHours ?: -1f, 0.0001f)
        assertNull(valid.priceError)
        assertNull(valid.hoursError)

        val zeroInvalid =
            validateParcelPassInput(
                sellPasses = true,
                passPriceText = "0",
                passHoursText = "0",
            )
        assertFalse(zeroInvalid.isValid)
        assertNull(zeroInvalid.passPrice)
        assertNull(zeroInvalid.passHours)
        assertNotNull(zeroInvalid.priceError)
        assertNotNull(zeroInvalid.hoursError)

        val malformed =
            validateParcelPassInput(
                sellPasses = true,
                passPriceText = "12.5",
                passHoursText = "NaN",
            )
        assertFalse(malformed.isValid)
        assertNotNull(malformed.priceError)
        assertNotNull(malformed.hoursError)

        val negative =
            validateParcelPassInput(
                sellPasses = true,
                passPriceText = "-10",
                passHoursText = "-2",
            )
        assertFalse(negative.isValid)
        assertNotNull(negative.priceError)
        assertNotNull(negative.hoursError)
    }

    @Test
    fun validateParcelPassInputAllowsDisablingPassesWithSafeFallbacks() {
        val disabled =
            validateParcelPassInput(
                sellPasses = false,
                passPriceText = "",
                passHoursText = "bad",
                fallbackPrice = 25,
                fallbackHours = 2f,
            )
        assertTrue(disabled.isValid)
        assertEquals(25, disabled.passPrice)
        assertEquals(2f, disabled.passHours ?: -1f, 0.0001f)
        assertNull(disabled.priceError)
        assertNull(disabled.hoursError)
    }
}
