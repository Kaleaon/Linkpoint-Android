package app.linkpoint.viewer.ui

import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Test
import app.linkpoint.viewer.uistate.R as UiStateR

class ProfileTabTest {
    @Test
    fun profileTabsKeepTheirExistingDisplayOrder() {
        assertEquals(
            listOf(ProfileTab.ABOUT, ProfileTab.GROUPS, ProfileTab.PICKS, ProfileTab.CLASSIFIEDS, ProfileTab.NOTES),
            ProfileTab.entries.toList(),
        )
    }

    @Test
    fun eachTabRetainsItsLocalizedLabelResource() {
        assertEquals(
            listOf(
                UiStateR.string.social_profile_tab_about,
                UiStateR.string.social_profile_tab_groups,
                R.string.social_profile_tab_picks,
                UiStateR.string.social_profile_tab_classifieds,
                UiStateR.string.social_profile_tab_notes,
            ),
            ProfileTab.entries.map { it.labelRes },
        )
    }
}
