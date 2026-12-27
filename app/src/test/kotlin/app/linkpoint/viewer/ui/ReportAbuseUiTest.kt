package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ReportAbuseUiTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun canSubmitRequiresCategoryAndNonBlankSummary() {
        assertFalse(ReportAbuseValidation.canSubmit(null, "Harassment", isSubmitting = false))
        assertFalse(ReportAbuseValidation.canSubmit(AbuseReportCategory.HARASSMENT_VERBAL_ABUSE, "", isSubmitting = false))
        assertFalse(ReportAbuseValidation.canSubmit(AbuseReportCategory.HARASSMENT_VERBAL_ABUSE, "   ", isSubmitting = false))
        assertFalse(ReportAbuseValidation.canSubmit(AbuseReportCategory.HARASSMENT_VERBAL_ABUSE, "Valid", isSubmitting = true))
        assertFalse(ReportAbuseValidation.canSubmit(AbuseReportCategory.HARASSMENT_VERBAL_ABUSE, "Valid", isSubmitting = false, submitted = true))
        assertTrue(ReportAbuseValidation.canSubmit(AbuseReportCategory.HARASSMENT_VERBAL_ABUSE, "Valid summary", isSubmitting = false))
    }

    @Test
    fun formatLocationUsesEmDashForUnknownValues() {
        assertEquals("— —", ReportAbuseValidation.formatLocation(null, null))
        assertEquals("Sandcastle (128, 64, 24)", ReportAbuseValidation.formatLocation("Sandcastle", Vec3(128.2f, 64.4f, 23.8f)))
    }

    @Test
    fun abuseReportTargetPreservesPrePopulatedMetadata() {
        val offender = UUID.randomUUID()
        val obj = UUID.randomUUID()
        val pos = Vec3(12f, 34f, 56f)
        val target = ViewerHost.AbuseReportTarget(
            abuserId = offender,
            abuserName = "Griefer Resident",
            objectId = obj,
            objectName = "Cage Prim",
            position = pos,
            regionName = "Sandbox",
        )
        assertEquals(offender, target.abuserId)
        assertEquals("Griefer Resident", target.abuserName)
        assertEquals(obj, target.objectId)
        assertEquals("Cage Prim", target.objectName)
        assertEquals(pos, target.position)
        assertEquals("Sandbox", target.regionName)
    }

    @Test
    fun allFourEntryPointsExposeReportAbuse() {
        val worldSheet = loadPackage("app", "app.linkpoint.viewer.ui")
        val profileDialog = loadPackage("app", "app.linkpoint.viewer.ui")
        val peopleScreens = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        val moreScreens = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(worldSheet.contains("world_action_report_abuse"))
        assertTrue(worldSheet.contains("host.openAbuseReport"))
        assertTrue(profileDialog.contains("profile_report_abuse_btn"))
        assertTrue(profileDialog.contains("host.openAbuseReport"))
        // FriendDetailSheet tags via testTagForPersonId("friend_report_abuse", id),
        // which renders the runtime tag friend_report_abuse_<id>.
        assertTrue(peopleScreens.contains("testTagForPersonId(\"friend_report_abuse\""))
        assertTrue(peopleScreens.contains("radar_action_report_abuse"))
        assertTrue(moreScreens.contains("REPORT_ABUSE"))
        assertTrue(moreScreens.contains("host.openAbuseReport"))
    }
}
