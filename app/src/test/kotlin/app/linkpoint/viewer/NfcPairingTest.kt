package app.linkpoint.viewer

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h900dp", application = TestLinkpointApp::class)
class NfcPairingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun manifestDeclaresNfcPermissionOptionalFeatureAndNdefDiscoveredFilter() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).first(File::exists)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)

        var hasNfcPermission = false
        val permissions = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permissions.length) {
            val name = permissions.item(i).attributes?.getNamedItem("android:name")?.nodeValue
            if (name == "android.permission.NFC") {
                hasNfcPermission = true
            }
        }
        assertTrue("AndroidManifest.xml must declare android.permission.NFC", hasNfcPermission)

        var hasOptionalNfcFeature = false
        val features = doc.getElementsByTagName("uses-feature")
        for (i in 0 until features.length) {
            val attrs = features.item(i).attributes ?: continue
            val name = attrs.getNamedItem("android:name")?.nodeValue
            val required = attrs.getNamedItem("android:required")?.nodeValue
            if (name == "android.hardware.nfc" && required == "false") {
                hasOptionalNfcFeature = true
            }
        }
        assertTrue(
            "AndroidManifest.xml must declare android.hardware.nfc with android:required=\"false\"",
            hasOptionalNfcFeature,
        )

        var hasLinkpointPairNdefFilter = false
        var hasLinkpointRoutineNdefFilter = false
        val filters = doc.getElementsByTagName("intent-filter")
        for (i in 0 until filters.length) {
            val filter = filters.item(i)
            var hasNdefAction = false
            var hasDefaultCategory = false
            var hasLinkpointPairData = false
            var hasLinkpointRoutineData = false
            val children = filter.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                val attrs = node.attributes ?: continue
                when (node.nodeName) {
                    "action" -> if (attrs.getNamedItem("android:name")?.nodeValue == NfcAdapter.ACTION_NDEF_DISCOVERED) {
                        hasNdefAction = true
                    }

                    "category" -> if (attrs.getNamedItem("android:name")?.nodeValue == Intent.CATEGORY_DEFAULT) {
                        hasDefaultCategory = true
                    }

                    "data" -> {
                        val scheme = attrs.getNamedItem("android:scheme")?.nodeValue
                        val host = attrs.getNamedItem("android:host")?.nodeValue
                        val pathPrefix = attrs.getNamedItem("android:pathPrefix")?.nodeValue
                        if (scheme == "linkpoint" && host == "pair" && pathPrefix == "/") {
                            hasLinkpointPairData = true
                        }
                        if (scheme == "linkpoint" && host == "routine" && pathPrefix == "/") {
                            hasLinkpointRoutineData = true
                        }
                    }
                }
            }
            if (hasNdefAction && hasDefaultCategory && hasLinkpointPairData) {
                hasLinkpointPairNdefFilter = true
            }
            if (hasNdefAction && hasDefaultCategory && hasLinkpointRoutineData) {
                hasLinkpointRoutineNdefFilter = true
            }
        }
        assertTrue(
            "MainActivity must declare ACTION_NDEF_DISCOVERED intent filter for linkpoint://pair/",
            hasLinkpointPairNdefFilter,
        )
        assertTrue(
            "MainActivity must declare ACTION_NDEF_DISCOVERED intent filter for linkpoint://routine/",
            hasLinkpointRoutineNdefFilter,
        )
    }

    @Test
    fun ndefMessageRoundTripsLocalRegionAndSlurlPairingPayloads() {
        val localRegionUri = PairingPayloadCodec.encodeLocalRegion(
            loginUrl = "http://192.168.1.42:9000/login",
            inviteCode = "48291037",
            label = "Event Grid",
        )!!
        val slurlUri = PairingPayloadCodec.encodeSlurl("Ahern", 128, 64, 25)!!

        val localRegionMsg = NfcPairingHelper.createUriNdefMessage(localRegionUri)
        assertNotNull(localRegionMsg)
        val localRegionIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(localRegionMsg!!))
        }
        assertEquals(localRegionUri, NfcPairingHelper.extractUriFromNdefIntent(localRegionIntent))

        val slurlMsg = NfcPairingHelper.createUriNdefMessage(slurlUri)
        assertNotNull(slurlMsg)
        val slurlIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(slurlMsg!!))
        }
        assertEquals(slurlUri, NfcPairingHelper.extractUriFromNdefIntent(slurlIntent))

        // Routine trigger URI round-trips cleanly through NDEF message and intent extraction.
        val routineUri = PairingPayloadCodec.encodeRoutineTrigger("photo_studio")!!
        val routineMsg = NfcPairingHelper.createUriNdefMessage(routineUri)
        assertNotNull(routineMsg)
        val routineIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(routineMsg!!))
        }
        assertEquals(routineUri, NfcPairingHelper.extractUriFromNdefIntent(routineIntent))

        // Invalid routine URI (query/traversal) and invalid payload must not produce an NDEF message.
        assertNull(NfcPairingHelper.createUriNdefMessage("linkpoint://routine/photo_studio?token=1"))
        assertNull(NfcPairingHelper.createUriNdefMessage("linkpoint://routine/../bad"))
        assertNull(NfcPairingHelper.createUriNdefMessage("javascript:alert(1)"))
    }

    @Test
    fun mainActivityRoutesActionNdefDiscoveredLocalRegionAndSlurlThroughViewerUriRouter() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val localRegionUri = PairingPayloadCodec.encodeLocalRegion(
            loginUrl = "http://192.168.1.42:9000/login",
            inviteCode = "48291037",
            label = "Meetup Grid",
        )!!
        val ndefMessage = NdefMessage(arrayOf(NdefRecord.createUri(localRegionUri)))
        val ndefIntent = Intent(app, MainActivity::class.java).apply {
            action = NfcAdapter.ACTION_NDEF_DISCOVERED
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(ndefMessage))
        }

        ActivityScenario.launch<MainActivity>(ndefIntent).use {
            assertEquals(
                PairingPayload.LocalRegion(
                    loginUrl = "http://192.168.1.42:9000/login",
                    inviteCode = "48291037",
                    label = "Meetup Grid",
                ),
                app.host.pendingLocalRegionPairing.value,
            )
            app.host.dismissLocalRegionPairing()
        }

        val slurlNdef = NdefMessage(arrayOf(NdefRecord.createUri("secondlife://Ahern/128/64/25")))
        val slurlIntent = Intent(app, MainActivity::class.java).apply {
            action = NfcAdapter.ACTION_NDEF_DISCOVERED
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(slurlNdef))
        }
        ActivityScenario.launch<MainActivity>(slurlIntent).use {
            assertEquals("uri:Ahern&128&64&25", Prefs(app).startLocation)
        }
    }

    @Test
    fun qrPairingSheetHidesNfcButtonWhenNfcHardwareIsAbsent() {
        val payload = PairingPayloadCodec.encodeLocalRegion("http://192.168.1.42:9000/login", "48291037")!!

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                QrPairingSheet(
                    title = "Share Local Region",
                    qrPayload = payload,
                    summaryRows = listOf(QrSummaryRow("Login URL", "http://192.168.1.42:9000/login")),
                    isSensitive = true,
                    copyActionLabel = "Copy Invite",
                    onCopyClick = {},
                    onDismiss = {},
                    nfcAvailabilityChecker = NfcAvailabilityChecker { false },
                )
            }
        }

        composeRule.onNodeWithTag("qr_sheet_write_nfc_button").assertDoesNotExist()
    }

    @Test
    fun qrPairingSheetShowsNfcButtonAndWaitingCardWhenNfcHardwareIsAvailable() {
        NfcAdapter.getDefaultAdapter(composeRule.activity)?.let { adapter ->
            org.robolectric.Shadows.shadowOf(adapter).setEnabled(true)
        }
        val payload = PairingPayloadCodec.encodeSlurl("Ahern", 128, 128, 25)!!

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                QrPairingSheet(
                    title = "Share Destination",
                    qrPayload = payload,
                    summaryRows = listOf(QrSummaryRow("SLurl", payload)),
                    isSensitive = false,
                    copyActionLabel = "Copy SLurl",
                    onCopyClick = {},
                    onDismiss = {},
                    nfcAvailabilityChecker = NfcAvailabilityChecker { true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("qr_sheet_write_nfc_button").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("qr_sheet_write_nfc_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("qr_nfc_waiting_card").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("qr_nfc_waiting_cancel").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("qr_sheet_write_nfc_button").performScrollTo().assertIsDisplayed()
    }
}
