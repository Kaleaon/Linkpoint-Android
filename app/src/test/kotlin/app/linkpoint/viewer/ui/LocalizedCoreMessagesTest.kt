package app.linkpoint.viewer.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.RecoveryErrorCode
import app.linkpoint.viewer.TestLinkpointApp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class LocalizedCoreMessagesTest {

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun allLoginFailureReasonsFormatWithoutMissingPlaceholders() {
        val cases = listOf(
            LoginFailureReason.MfaChallenge(null),
            LoginFailureReason.MfaChallenge("Enter TOTP"),
            LoginFailureReason.BadCredentials,
            LoginFailureReason.AlreadyLoggedIn,
            LoginFailureReason.TermsOfServiceRequired,
            LoginFailureReason.TermsOfServiceNotAccepted("Second Life"),
            LoginFailureReason.UpdateRequired,
            LoginFailureReason.CriticalMessage(null),
            LoginFailureReason.CriticalMessage("Maintenance window"),
            LoginFailureReason.AccountDisabled,
            LoginFailureReason.MfaFailed(null),
            LoginFailureReason.MfaFailed("Code expired"),
            LoginFailureReason.XmlRpcFault("500 internal"),
            LoginFailureReason.TooManyRedirects,
            LoginFailureReason.GridRefused(null),
            LoginFailureReason.GridRefused("Grid busy"),
            LoginFailureReason.MissingAvatarName,
            LoginFailureReason.InvalidAvatarNameCharacters,
            LoginFailureReason.InvalidStartLocation,
            LoginFailureReason.MissingPassword,
            LoginFailureReason.InvalidInput,
            LoginFailureReason.RedirectInvalidInitialUrl,
            LoginFailureReason.RedirectInvalidTarget,
            LoginFailureReason.RedirectHttpsDowngrade,
            LoginFailureReason.RedirectCrossDomain("evil.example"),
            LoginFailureReason.RedirectDisallowedTarget("127.0.0.1"),
            LoginFailureReason.ResponseTooLarge(2 * 1024 * 1024),
            LoginFailureReason.HttpStatus(503),
            LoginFailureReason.Timeout(60),
            LoginFailureReason.ConnectionError("DNS failed"),
            LoginFailureReason.LocalGridFailed("Port busy"),
        )

        for (reason in cases) {
            val rendered = reason.formatLocalized(context)
            assertTrue("Expected non-blank text for $reason", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%1$"))
        }

        assertTrue(LoginFailureReason.HttpStatus(503).formatLocalized(context).contains("503"))
        assertTrue(LoginFailureReason.Timeout(60).formatLocalized(context).contains("60"))
        assertTrue(LoginFailureReason.RedirectCrossDomain("evil.example").formatLocalized(context).contains("evil.example"))
        assertTrue(LoginFailureReason.CriticalMessage("Maintenance window").formatLocalized(context).contains("Maintenance window"))
    }

    @Test
    fun recoveryErrorCodesFormatExpectedValues() {
        val exhausted = RecoveryErrorCode.RetriesExhausted(3).formatLocalized(context)
        assertTrue(exhausted.contains("3"))

        val custom = RecoveryErrorCode.Custom("CAPS_FETCH", 5).formatLocalized(context)
        assertTrue(custom.contains("CAPS_FETCH"))
        assertTrue(custom.contains("5"))
    }

    @Test
    fun allDisconnectReasonsFormatWithAndWithoutRegion() {
        val reasons = listOf(
            DisconnectReason.SimulatorUnresponsive,
            DisconnectReason.EventQueueExpired,
            DisconnectReason.CapabilitiesExpired,
            DisconnectReason.CapabilitiesUnreachable(null),
            DisconnectReason.CapabilitiesUnreachable("HTTP 502"),
            DisconnectReason.EventQueueUnresponsive,
            DisconnectReason.KickedByGrid("You were disconnected by the simulator"),
            DisconnectReason.KickedByGrid("Region restarting in 1 minute"),
            DisconnectReason.Other("Custom network drop"),
            DisconnectReason.Other(""),
        )

        for (reason in reasons) {
            val plain = reason.formatLocalized(context)
            val withRegion = reason.formatLocalized(context, regionName = "Ahern")
            assertTrue("Expected non-blank plain message for $reason", plain.isNotBlank())
            assertTrue("Expected region name in message for $reason -> $withRegion", withRegion.contains("Ahern"))
        }
    }

    @Test
    fun allSessionNoticeReasonsFormatCleanly() {
        val reasons = listOf(
            SessionNoticeReason.RlvaEnvironmentRestricted,
            SessionNoticeReason.RlvaPublicChatRestricted,
            SessionNoticeReason.RlvaTeleportLocationRestricted,
            SessionNoticeReason.RlvaTeleportHomeRestricted,
            SessionNoticeReason.RlvaTeleportSeatedRestricted,
            SessionNoticeReason.RlvaTeleportLureRestricted,
            SessionNoticeReason.RlvaFlyingRestricted,
            SessionNoticeReason.RlvaTouchDistanceExceeded(1.5f),
            SessionNoticeReason.TeleportTimedOut,
            SessionNoticeReason.TeleportFailed(null),
            SessionNoticeReason.TeleportFailed("Destination full"),
            SessionNoticeReason.CircuitRequestUnanswered,
            SessionNoticeReason.EventQueueGone,
            SessionNoticeReason.CapabilitiesUnreachable(null),
            SessionNoticeReason.CapabilitiesUnreachable("Timeout"),
            SessionNoticeReason.RegionCrossingFailed(null),
            SessionNoticeReason.RegionCrossingFailed("Neighbor offline"),
            SessionNoticeReason.StandUpBeforeFlying,
            SessionNoticeReason.ResidentNotInRegion,
            SessionNoticeReason.ResidentNotNearbyToFollow,
            SessionNoticeReason.ParcelDetailsUnavailableForTeleport,
            SessionNoticeReason.DestinationCoordinatesUnavailable("Sandbox"),
            SessionNoticeReason.GroupEjectFailed,
            SessionNoticeReason.GroupJoinFailed,
            SessionNoticeReason.GroupLeaveFailed,
            SessionNoticeReason.Generic("Simulator message"),
        )

        for (reason in reasons) {
            val rendered = reason.formatLocalized(context)
            assertTrue("Expected non-blank text for $reason", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $reason -> $rendered", rendered.contains("%1$"))
        }

        assertTrue(SessionNoticeReason.DestinationCoordinatesUnavailable("Sandbox").formatLocalized(context).contains("Sandbox"))
        assertTrue(SessionNoticeReason.TeleportFailed("Destination full").formatLocalized(context).contains("Destination full"))
    }

    @Test
    fun uploadValidationIssuesQuoteFailuresAndAssetKindsFormatCleanly() {
        val issues = listOf(
            UploadValidationIssue.SoundUnsupportedSampleRate(48000),
            UploadValidationIssue.SoundZeroDuration,
            UploadValidationIssue.SoundTooLong(42.5f),
            UploadValidationIssue.SoundInvalidOgg(null),
            UploadValidationIssue.SoundInvalidOgg("corrupt page"),
            UploadValidationIssue.SoundNonPcmWav(3),
            UploadValidationIssue.SoundUnrecognizedHeader,
            UploadValidationIssue.AnimationBvhEncodeFailed(null),
            UploadValidationIssue.AnimationBvhEncodeFailed("missing MOTION"),
            UploadValidationIssue.AnimationInvalidBinaryHeader,
            UploadValidationIssue.AnimationTooSmall,
            UploadValidationIssue.Custom("Transcoder error"),
        )
        for (issue in issues) {
            val rendered = issue.formatLocalized(context)
            assertTrue("Expected non-blank text for $issue", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $issue -> $rendered", rendered.contains("%1$"))
        }

        val quoteReasons = listOf(
            UploadQuoteFailureReason.QuoteFetchFailed(null),
            UploadQuoteFailureReason.QuoteFetchFailed("HTTP 500"),
            UploadQuoteFailureReason.QuoteExpired(null),
            UploadQuoteFailureReason.QuoteExpired("410 Gone"),
            UploadQuoteFailureReason.UploadFailed(null),
            UploadQuoteFailureReason.UploadFailed("Timeout"),
        )
        for (qr in quoteReasons) {
            val rendered = qr.formatLocalized(context)
            assertTrue("Expected non-blank text for $qr", rendered.isNotBlank())
            assertFalse("Unformatted placeholder in $qr -> $rendered", rendered.contains("%1$"))
        }

        for (kind in UploadAssetKind.entries) {
            assertTrue(kind.shortLabelLocalized(context).isNotBlank())
            assertTrue(kind.titleLocalized(context).isNotBlank())
            assertTrue(kind.hintLocalized(context).isNotBlank())
            assertTrue(kind.defaultFolderLabelLocalized(context).isNotBlank())
        }
    }

    @Test
    fun autoReconnectStatesFormatLocalizedStatus() {
        assertNull(AutoReconnectState.Idle.formatStatusLocalized(context))
        assertNull(AutoReconnectState.Exhausted(5).formatStatusLocalized(context))
        assertTrue(AutoReconnectState.WaitingForNetwork(attempt = 1, maxAttempts = 5).formatStatusLocalized(context)!!.isNotBlank())
        val scheduled = AutoReconnectState.Scheduled(attempt = 2, maxAttempts = 5, delayMs = 4000L)
            .formatStatusLocalized(context)!!
        assertTrue(scheduled.contains("2"))
        assertTrue(scheduled.contains("5"))
        val attempting = AutoReconnectState.Attempting(attempt = 3, maxAttempts = 5)
            .formatStatusLocalized(context)!!
        assertTrue(attempting.contains("3"))
        assertTrue(attempting.contains("5"))
    }
}
