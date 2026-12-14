package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class SellLandAndAbandonUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val buyerId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    private fun sampleParcel(
        owner: UUID? = ownerId,
        flags: Long = 0L,
        salePrice: Int = 0,
        authBuyerId: UUID? = null,
    ) = ParcelInfo(
        localId = 12,
        name = "Sunset Cove",
        description = "Waterfront lot",
        areaSqm = 1024,
        ownerId = owner,
        maxPrims = 351,
        totalPrims = 142,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = flags,
        salePrice = salePrice,
        authBuyerId = authBuyerId,
    )

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        state: ConnectionState,
        selfId: UUID,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = state

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = if (state == ConnectionState.CONNECTED) {
            Circuit(
                scope = testScope,
                remote = InetSocketAddress("127.0.0.1", 9000),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
        } else {
            null
        }
        circuitField.set(session, activeCircuit)
    }

    @Test
    fun estateToolsDisablesSellAndAbandonWhenDisconnectedOrUnauthorized() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.DISCONNECTED, ownerId)

        composeRule.setContent {
            EstateToolsSection(
                host = app.host,
                parcel = sampleParcel(owner = ownerId),
                onStatus = {},
            )
        }

        val _ = composeRule.onNodeWithTag("parcel_sell_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_abandon_btn").assertIsNotEnabled()
    }

    @Test
    fun estateToolsDisablesSellAndAbandonWhenConnectedButUnauthorized() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId)

        composeRule.setContent {
            EstateToolsSection(
                host = app.host,
                parcel = sampleParcel(owner = otherId),
                onStatus = {},
            )
        }

        val _ = composeRule.onNodeWithTag("parcel_sell_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_abandon_btn").assertIsNotEnabled()
    }

    @Test
    fun estateToolsOpensSellLandModalAndShowsFreePublicWarningAndUuidFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId)

        composeRule.setContent {
            EstateToolsSection(
                host = app.host,
                parcel = sampleParcel(owner = ownerId),
                onStatus = {},
            )
        }

        val sellBtn = composeRule.onNodeWithTag("parcel_sell_btn")
        val _ = sellBtn.assertIsEnabled()
        val _ = sellBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sell_land_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("sell_land_price_input").performTextInput("0")
        composeRule.waitForIdle()

        // L$ 0 to Anyone displays inline warning
        val _ = composeRule.onNodeWithTag("sell_land_free_public_warning").assertIsDisplayed()

        // Switching to Specific Resident hides the public free warning and shows resident search + UUID toggle
        val _ = composeRule.onNodeWithTag("sell_land_scope_specific").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sell_land_free_public_warning").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sell_land_resident_search").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sell_land_uuid_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sell_land_uuid_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun estateToolsShowsCancelSaleWhenParcelIsAlreadyForSale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId)

        composeRule.setContent {
            EstateToolsSection(
                host = app.host,
                parcel = sampleParcel(
                    owner = ownerId,
                    flags = ParcelFlags.FOR_SALE,
                    salePrice = 2500,
                ),
                onStatus = {},
            )
        }

        val _ = composeRule.onNodeWithTag("parcel_sell_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sell_land_cancel_sale_btn").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun estateToolsOpensConfirmDestructiveDialogForAbandonLand() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId)

        composeRule.setContent {
            EstateToolsSection(
                host = app.host,
                parcel = sampleParcel(owner = ownerId),
                onStatus = {},
            )
        }

        val abandonBtn = composeRule.onNodeWithTag("parcel_abandon_btn")
        val _ = abandonBtn.assertIsEnabled()
        val _ = abandonBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_abandon_confirm_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_abandon_dismiss_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_abandon_confirm_btn").assertDoesNotExist()
    }

    @Test
    fun sellLandModalDefaultsResolveBuyerAndParsePriceCorrectly() {
        assertEquals(2500, SellLandModalDefaults.parseSalePrice("2,500"))
        assertNull(SellLandModalDefaults.parseSalePrice("-1"))

        val suggestion = ResidentSuggestion(agentId = buyerId, name = "Maya Linden", source = "Friend")
        assertEquals(
            buyerId,
            SellLandModalDefaults.resolveBuyerId(
                selectedResident = suggestion,
                uuidText = "",
                searchQuery = "",
                existingBuyerId = null,
            ),
        )
        assertEquals(
            otherId,
            SellLandModalDefaults.resolveBuyerId(
                selectedResident = suggestion,
                uuidText = otherId.toString(),
                searchQuery = "",
                existingBuyerId = null,
            ),
        )
        assertNull(
            SellLandModalDefaults.resolveBuyerId(
                selectedResident = suggestion,
                uuidText = "not-a-uuid",
                searchQuery = "",
                existingBuyerId = null,
            ),
        )
    }

    @Test
    fun sellLandModalRespectsThemeGuardrailsAndAllNineLocaleCatalogsMatchKeys() {
        val sellLandSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/SellLandModal.kt").readText()
        assertTrue("SellLandModal must use ThemedToolPanel", sellLandSrc.contains("ThemedToolPanel"))
        assertFalse("SellLandModal must not hardcode Color(...) literals", Regex("""\bColor\s*\(""").containsMatchIn(sellLandSrc))
        assertFalse(
            "SellLandModal must not use raw Material 3 interactive button controls",
            Regex("""(?<![A-Za-z0-9_])(Button|OutlinedButton|TextButton|FilledTonalButton)\s*\(""").containsMatchIn(sellLandSrc),
        )
        assertTrue("SellLandModal must rethrow CancellationException", sellLandSrc.contains("CancellationException"))

        val requiredKeys = setOf(
            "settings_estate_tools_sell_land",
            "settings_estate_tools_edit_sale",
            "settings_estate_tools_abandon_land",
            "settings_sell_land_title",
            "settings_sell_land_edit_title",
            "settings_sell_land_summary_not_for_sale",
            "settings_sell_land_summary_for_sale",
            "settings_sell_land_price_label",
            "settings_sell_land_price_invalid",
            "settings_sell_land_authorized_buyer",
            "settings_sell_land_sell_to_anyone",
            "settings_sell_land_specific_resident",
            "settings_sell_land_search_residents",
            "settings_sell_land_no_residents_found",
            "settings_sell_land_selected_buyer",
            "settings_sell_land_buyer_required",
            "settings_sell_land_uuid_invalid",
            "settings_sell_land_free_public_warning",
            "settings_sell_land_set_for_sale",
            "settings_sell_land_update_sale",
            "settings_sell_land_cancel_sale",
            "settings_sell_land_saving",
            "settings_sell_land_confirmed",
            "settings_sell_land_canceled_confirmed",
            "settings_abandon_land_title",
            "settings_abandon_land_message",
            "settings_abandon_land_confirm",
            "settings_abandon_land_sent",
        )
        val locales = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        for (locale in locales) {
            val file = resolveAppFile("src/main/res/$locale/strings_settings.xml")
            assertTrue("Missing $locale/strings_settings.xml", file.exists())
            val doc = factory.newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            val present = HashSet<String>()
            for (i in 0 until nodes.length) {
                val name = nodes.item(i).attributes?.getNamedItem("name")?.nodeValue
                if (name != null) present += name
            }
            val missing = requiredKeys - present
            assertTrue("Locale $locale is missing keys: $missing", missing.isEmpty())
        }
    }
}
