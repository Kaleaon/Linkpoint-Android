package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaNearbyFilterTest {

    private val createdHosts = ArrayList<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun newHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_nearby_filter_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val host = ViewerHost(app, Prefs(sp))
        val _ = createdHosts.add(host)
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applyRlvaCommand(host: ViewerHost, objectId: UUID, command: String) {
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(objectId, "RlvaCollar", command)
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    private fun sampleNearby(): List<NearbyAvatar> = listOf(
        NearbyAvatar(
            id = UUID(0L, 1001L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        ),
        NearbyAvatar(
            id = UUID(0L, 1002L),
            name = "Bob Resident",
            x = 140,
            y = 128,
            z = 25,
            distance = 12.0,
        ),
    )

    @Test
    fun pureFilterRespectsRlvaEnabledAndShowNearbyRestriction() {
        val engine = RlvaEngine()
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        engine.enabled = true
        val _ = engine.processCommand(collarId, "Collar", "@shownearby=n")

        assertTrue(RlvaNearbyFilter.canShowNearby(rlvaEnabled = false, rlva = engine))
        assertEquals(nearby, RlvaNearbyFilter.filter(nearby, rlvaEnabled = false, rlva = engine))

        assertFalse(RlvaNearbyFilter.canShowNearby(rlvaEnabled = true, rlva = engine))
        assertTrue(RlvaNearbyFilter.filter(nearby, rlvaEnabled = true, rlva = engine).isEmpty())

        val _ = engine.processCommand(collarId, "Collar", "@shownearby=y")
        assertTrue(RlvaNearbyFilter.canShowNearby(rlvaEnabled = true, rlva = engine))
        assertEquals(nearby, RlvaNearbyFilter.filter(nearby, rlvaEnabled = true, rlva = engine))
    }

    @Test
    fun hostVisibleNearbyAndCanShowNearbyReactToRestrictionToggleWithoutMutatingRawSessionNearby() {
        val host = newHost("reactive_policy")
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        setSessionFlow(host.session, "_nearby", nearby)
        assertTrue(host.canShowNearby.value)
        assertEquals(nearby, host.visibleNearby.value)

        applyRlvaCommand(host, collarId, "@shownearby=n")

        assertFalse(host.canShowNearby.value)
        assertTrue(host.visibleNearby.value.isEmpty())
        assertEquals(nearby, host.session.nearby.value)

        applyRlvaCommand(host, collarId, "@shownearby=y")

        assertTrue(host.canShowNearby.value)
        assertEquals(nearby, host.visibleNearby.value)
        assertEquals(nearby, host.session.nearby.value)
    }

    @Test
    fun mcpNearbyAndSocialSummaryJsonRedactNearbyUnderShowNearbyAndRestoreOnLift() {
        val host = newHost("mcp_redaction")
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(host.session, "_nearby", nearby)

        val unrestrictedNearby = Json.parseToJsonElement(host.mcpBridge.buildNearbyAvatarsJson()).jsonObject
        assertEquals(2, unrestrictedNearby["count"]?.jsonPrimitive?.int)
        assertEquals(2, unrestrictedNearby["avatars"]?.jsonArray?.size)
        val unrestrictedSummary = Json.parseToJsonElement(host.mcpBridge.buildSocialSummaryJson()).jsonObject
        assertEquals(2, unrestrictedSummary["nearbyAvatarCount"]?.jsonPrimitive?.int)

        applyRlvaCommand(host, collarId, "@shownearby=n")

        val restrictedNearby = Json.parseToJsonElement(host.mcpBridge.buildNearbyAvatarsJson()).jsonObject
        assertEquals(0, restrictedNearby["count"]?.jsonPrimitive?.int)
        assertEquals(0, restrictedNearby["avatars"]?.jsonArray?.size)
        val restrictedSummary = Json.parseToJsonElement(host.mcpBridge.buildSocialSummaryJson()).jsonObject
        assertEquals(0, restrictedSummary["nearbyAvatarCount"]?.jsonPrimitive?.int)

        applyRlvaCommand(host, collarId, "@shownearby=y")

        val restoredNearby = Json.parseToJsonElement(host.mcpBridge.buildNearbyAvatarsJson()).jsonObject
        assertEquals(2, restoredNearby["count"]?.jsonPrimitive?.int)
        assertEquals(2, restoredNearby["avatars"]?.jsonArray?.size)
        val restoredSummary = Json.parseToJsonElement(host.mcpBridge.buildSocialSummaryJson()).jsonObject
        assertEquals(2, restoredSummary["nearbyAvatarCount"]?.jsonPrimitive?.int)
    }

    @Test
    fun wearCompanionPrivacyPolicyAndRadarMapperRedactNearbyUnderShowNearby() {
        val host = newHost("wear_redaction")
        val collarId = UUID.randomUUID()
        val nearby = sampleNearby()

        val restrictedPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = true,
            canShowLocation = true,
            canShowNearby = false,
        )
        assertTrue(restrictedPolicy.hideNearby)

        val restrictedSnap = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            privacyPolicy = restrictedPolicy,
        )
        assertTrue(restrictedSnap.connected)
        assertEquals(0, restrictedSnap.totalCount)
        assertTrue(restrictedSnap.avatars.isEmpty())

        applyRlvaCommand(host, collarId, "@shownearby=n")
        assertTrue(host.currentWearCompanionPrivacyPolicy().hideNearby)

        applyRlvaCommand(host, collarId, "@shownearby=y")
        assertFalse(host.currentWearCompanionPrivacyPolicy().hideNearby)

        val restoredSnap = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            privacyPolicy = host.currentWearCompanionPrivacyPolicy(),
        )
        assertEquals(2, restoredSnap.totalCount)
        assertEquals(2, restoredSnap.avatars.size)
    }
}
