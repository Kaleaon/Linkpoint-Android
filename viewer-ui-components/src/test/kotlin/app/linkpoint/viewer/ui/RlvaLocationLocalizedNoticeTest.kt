package app.linkpoint.viewer.ui

import app.linkpoint.core.RlvaLocationRestrictedException
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SessionNoticeReason
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

class RlvaLocationLocalizedNoticeTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun rlvaLocationRestrictedNoticeMapsToLocalizedStringResource() {
        val spec = SessionNoticeReason.RlvaLocationRestricted.toSpec()
        assertEquals(
            LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_location_restricted),
            spec,
        )
    }

    @Test
    fun rlvaLocationRestrictedExceptionMapsToLocalizedUserFacingError() {
        val direct = RlvaLocationRestrictedException().toUserFacingErrorUiText()
        assertEquals(
            UiText.StringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
            direct,
        )

        val wrapped = RuntimeException("wrapper", RlvaLocationRestrictedException()).toUserFacingErrorUiText()
        assertEquals(
            UiText.StringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
            wrapped,
        )
    }
}
