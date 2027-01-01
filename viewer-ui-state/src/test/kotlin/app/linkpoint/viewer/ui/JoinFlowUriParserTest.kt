package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.LoginUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class JoinFlowUriParserTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun parsesAllSupportedFloaterJoinActions() {
        assertEquals(
            JoinFlowAction.Close,
            JoinFlowUriParser.parse("secondlife:///app/floaterjoin/close"),
        )
        assertEquals(
            JoinFlowAction.TermsOfService,
            JoinFlowUriParser.parse("secondlife:///app/floaterjoin/tos"),
        )
        assertEquals(
            JoinFlowAction.TermsAndConditions,
            JoinFlowUriParser.parse("secondlife:///app/floaterjoin/tc"),
        )
        assertEquals(
            JoinFlowAction.PrivacyPolicy,
            JoinFlowUriParser.parse("secondlife:///app/floaterjoin/privacy"),
        )
        assertEquals(
            JoinFlowAction.Join(username = "Nova Resident", password = "s3cr3t+pass/1"),
            JoinFlowUriParser.parse(
                "secondlife:///app/floaterjoin/join/Nova%20Resident/s3cr3t+pass%2F1",
            ),
        )
    }

    @Test
    fun parsesCaseInsensitiveSchemeAndStripsQueryAndFragment() {
        assertEquals(
            JoinFlowAction.Join(username = "Alice", password = "pw"),
            JoinFlowUriParser.parse(
                "SECONDLIFE:///app/floaterjoin/join/Alice/pw?source=web#done",
            ),
        )
        assertEquals(
            JoinFlowAction.Close,
            JoinFlowUriParser.parse("SecondLife:///app/floaterjoin/close?ref=1#top"),
        )
    }

    @Test
    fun preservesPlusAndDecodesUtf8PercentEscapes() {
        val parsed = JoinFlowUriParser.parse(
            "secondlife:///app/floaterjoin/join/Ren%C3%A9+Resident/p%2B%20w+1",
        ) as JoinFlowAction.Join
        assertEquals("René+Resident", parsed.username)
        assertEquals("p+ w+1", parsed.password)
    }

    @Test
    fun rejectsMalformedPercentEscapesAndMissingSegments() {
        assertNull(JoinFlowUriParser.parse(null))
        assertNull(JoinFlowUriParser.parse(""))
        assertNull(JoinFlowUriParser.parse("https://join.secondlife.com/"))
        assertNull(JoinFlowUriParser.parse("secondlife://host/app/floaterjoin/close"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/other/close"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/unknown"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join/onlyuser"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join/onlyuser/"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join/%20%20/secret"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join/Nova%2/secret"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join/Nova/sec%ZZret"))
        assertNull(JoinFlowUriParser.parse("secondlife:///app/floaterjoin/join/Nova%/secret"))
    }

    @Test
    fun joinActionToStringRedactsPassword() {
        val join = JoinFlowAction.Join(
            username = "Nova Resident",
            password = "SuperSecretPassword123!",
        )
        val rendered = join.toString()
        assertTrue(rendered.contains("Nova Resident"))
        assertFalse(rendered.contains("SuperSecretPassword123!"))
        assertEquals("Join(username=Nova Resident, password=•••)", rendered)
    }

    @Test
    fun mapsLegalActionsToOfficialUrlsAndExtractsOrigin() {
        assertEquals(
            JoinFlowUriParser.TERMS_OF_SERVICE_URL,
            JoinFlowUriParser.legalUrlFor(JoinFlowAction.TermsOfService),
        )
        assertEquals(
            JoinFlowUriParser.TERMS_AND_CONDITIONS_URL,
            JoinFlowUriParser.legalUrlFor(JoinFlowAction.TermsAndConditions),
        )
        assertEquals(
            JoinFlowUriParser.PRIVACY_POLICY_URL,
            JoinFlowUriParser.legalUrlFor(JoinFlowAction.PrivacyPolicy),
        )
        assertNull(JoinFlowUriParser.legalUrlFor(JoinFlowAction.Close))
        assertNull(JoinFlowUriParser.legalUrlFor(JoinFlowAction.Join("user", "pass")))

        assertEquals(
            "join.secondlife.com",
            JoinFlowUriParser.displayOrigin("https://join.secondlife.com/"),
        )
        assertEquals(
            "127.0.0.1:9000",
            JoinFlowUriParser.displayOrigin("http://127.0.0.1:9000/register"),
        )
    }

    @Test
    fun loginRecoveryPreFailureVisibilityRulesRespectGridKindAndUrlSanitization() {
        // Online Second Life grids show both Create Account and inline Forgot Password before failure.
        assertTrue(LoginRecoveryUiLogic.shouldShowCreateAccount(Grid.AGNI))
        assertTrue(LoginRecoveryUiLogic.shouldShowInlineForgotPassword(Grid.AGNI))
        assertTrue(LoginRecoveryUiLogic.shouldShowCreateAccount(Grid.ADITI))
        assertTrue(LoginRecoveryUiLogic.shouldShowInlineForgotPassword(Grid.ADITI))

        // Online grids without registerUrl/passwordUrl hide them.
        assertFalse(LoginRecoveryUiLogic.shouldShowCreateAccount(Grid.OSGRID))
        assertFalse(LoginRecoveryUiLogic.shouldShowInlineForgotPassword(Grid.OSGRID))
        assertFalse(LoginRecoveryUiLogic.shouldShowCreateAccount(Grid.LOCAL))
        assertFalse(LoginRecoveryUiLogic.shouldShowInlineForgotPassword(Grid.LOCAL))

        // Offline Linkpoint worlds always hide Create Account and Forgot Password even if URLs were set.
        val offlineWorld = Grid(
            key = "offline-world-1",
            label = "My Offline Planet",
            loginUrl = "",
            registerUrl = "https://example.org/register",
            passwordUrl = "https://example.org/reset",
            kind = DestinationKind.LINKPOINT_WORLD,
        )
        assertFalse(LoginRecoveryUiLogic.shouldShowCreateAccount(offlineWorld))
        assertFalse(LoginRecoveryUiLogic.shouldShowInlineForgotPassword(offlineWorld))

        // Unsafe URLs remain hidden.
        val unsafeGrid = Grid(
            key = "custom-unsafe",
            label = "Unsafe Grid",
            loginUrl = "https://unsafe.example:8002/",
            registerUrl = "javascript:alert(1)",
            passwordUrl = "file:///etc/passwd",
        )
        assertFalse(LoginRecoveryUiLogic.shouldShowCreateAccount(unsafeGrid))
        assertFalse(LoginRecoveryUiLogic.shouldShowInlineForgotPassword(unsafeGrid))

        // Post-failure Reset Password remains gated by failure code as before.
        assertFalse(LoginRecoveryUiLogic.shouldShowResetPassword(LoginUi.Idle, Grid.AGNI))
        assertTrue(
            LoginRecoveryUiLogic.shouldShowResetPassword(
                LoginUi.Failed("Invalid credentials", code = "bad_credentials"),
                Grid.AGNI,
            ),
        )
    }
}
