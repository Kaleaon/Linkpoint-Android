package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.R

internal enum class ProfileTab(@param:StringRes val labelRes: Int) {
    ABOUT(R.string.social_profile_tab_about),
    GROUPS(R.string.social_profile_tab_groups),
    PICKS(R.string.social_profile_tab_picks),
    CLASSIFIEDS(R.string.social_profile_tab_classifieds),
    NOTES(R.string.social_profile_tab_notes),
}
