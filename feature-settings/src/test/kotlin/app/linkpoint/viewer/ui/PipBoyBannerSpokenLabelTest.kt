package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PipBoyBannerSpokenLabelTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun stripsOuterBracketsAndSlashSeparatorAcrossLocales() {
        assertEquals("LINKPOINT OS — SIGN IN", pipBoyBannerSpokenLabel("[ LINKPOINT OS // SIGN IN ]"))
        assertEquals("LINKPOINT OS — CONNEXION", pipBoyBannerSpokenLabel("[ LINKPOINT OS // CONNEXION ]"))
        assertEquals("LINKPOINT OS — ENTRAR", pipBoyBannerSpokenLabel("[ LINKPOINT OS // ENTRAR ]"))
        assertEquals("LINKPOINT OS — تسجيل الدخول", pipBoyBannerSpokenLabel("[ LINKPOINT OS // تسجيل الدخول ]"))
    }

    @Test
    fun handlesCompactBracketsMissingSeparatorAndPlainText() {
        assertEquals("LINKPOINT OS — SIGN IN", pipBoyBannerSpokenLabel("[LINKPOINT OS//SIGN IN]"))
        assertEquals("LINKPOINT OS", pipBoyBannerSpokenLabel("[LINKPOINT OS]"))
        assertEquals("LINKPOINT OS", pipBoyBannerSpokenLabel("LINKPOINT OS"))
        assertEquals("LINKPOINT OS — SIGN IN", pipBoyBannerSpokenLabel("  [  LINKPOINT OS   //   SIGN IN  ]  "))
    }

    @Test
    fun fallsBackToTrimmedInputWhenOnlyDecorativePunctuation() {
        assertEquals("[ // ]", pipBoyBannerSpokenLabel("  [ // ]  "))
        assertEquals("[]", pipBoyBannerSpokenLabel("[]"))
    }
}
