package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaRecentPeopleFilterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = ArrayList<ViewerHost>()

    private val kiraId = UUID.fromString("00000000-0000-0000-0000-000000000201")
    private val daxId = UUID.fromString("00000000-0000-0000-0000-000000000202")
    private val soraId = UUID.fromString("00000000-0000-0000-0000-000000000203")
    private val vexId = UUID.fromString("00000000-0000-0000-0000-000000000204")

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun newHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_recent_people_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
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

    private fun sampleRecentPeople(): List<RecentPerson> = listOf(
        RecentPerson(
            id = kiraId,
            name = "Kira Vance",
            source = RecentInteractionSource.LOCAL_CHAT,
            lastSeenAtMs = 4_000L,
            lastRegionName = "Secret Sanctuary",
            lastParcelName = "Hidden Garden",
            encounterCount = 3,
        ),
        RecentPerson(
            id = daxId,
            name = "Dax Thorne",
            source = RecentInteractionSource.NEARBY,
            lastSeenAtMs = 3_000L,
            lastRegionName = "Secret Sanctuary",
            lastParcelName = "Plaza",
        ),
        RecentPerson(
            id = soraId,
            name = "Sora Lin",
            source = RecentInteractionSource.LEFT_REGION,
            lastSeenAtMs = 2_000L,
            lastRegionName = "Secret Sanctuary",
            lastParcelName = "Dock",
        ),
        RecentPerson(
            id = vexId,
            name = "Vex Arden",
            source = RecentInteractionSource.IM,
            lastSeenAtMs = 1_000L,
            lastRegionName = "Whisper Isle",
            lastParcelName = "Tower",
        ),
    )

    @Test
    fun visibleRecentPeopleDropsNearbyAndLeftRegionUnderShowNearbyAndRestoresOnLift() {
        val host = newHost("shownearby")
        val collarId = UUID.randomUUID()
        val raw = sampleRecentPeople()

        host.session.hydrateRecentPeople(raw)
        assertEquals(raw, host.visibleRecentPeople.value)

        applyRlvaCommand(host, collarId, "@shownearby=n")

        val restricted = host.visibleRecentPeople.value
        assertEquals(listOf(kiraId, vexId), restricted.map { it.id })
        assertTrue(restricted.none { it.source == RecentInteractionSource.NEARBY || it.source == RecentInteractionSource.LEFT_REGION })
        // Raw session history remains untouched.
        assertEquals(raw, host.session.recentPeople.value)

        // Lifting @shownearby=y restores full history.
        applyRlvaCommand(host, collarId, "@shownearby=y")
        assertEquals(raw, host.visibleRecentPeople.value)
        assertEquals(raw, host.session.recentPeople.value)

        // Re-applying @shownearby=n and disabling RLVa restores full history immediately.
        applyRlvaCommand(host, collarId, "@shownearby=n")
        assertEquals(listOf(kiraId, vexId), host.visibleRecentPeople.value.map { it.id })
        host.setRlvaEnabled(false)
        assertEquals(raw, host.visibleRecentPeople.value)
    }

    @Test
    fun visibleRecentPeopleAnonymizesNamesUnderShowNamesWithoutMutatingRaw() {
        val host = newHost("shownames")
        val collarId = UUID.randomUUID()
        val raw = sampleRecentPeople()

        host.session.hydrateRecentPeople(raw)
        applyRlvaCommand(host, collarId, "@shownames=n")

        val restricted = host.visibleRecentPeople.value
        assertEquals(raw.size, restricted.size)
        assertTrue(restricted.all { it.name == RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME })
        // Locations remain visible when only @shownames=n is active.
        assertEquals("Secret Sanctuary", restricted.first().lastRegionName)
        assertEquals("Hidden Garden", restricted.first().lastParcelName)
        assertEquals(raw, host.session.recentPeople.value)

        applyRlvaCommand(host, collarId, "@shownames=y")
        assertEquals(raw, host.visibleRecentPeople.value)
    }

    @Test
    fun visibleRecentPeopleStripsRegionAndParcelUnderShowLocWithoutMutatingRaw() {
        val host = newHost("showloc")
        val collarId = UUID.randomUUID()
        val raw = sampleRecentPeople()

        host.session.hydrateRecentPeople(raw)
        applyRlvaCommand(host, collarId, "@showloc=n")

        val restricted = host.visibleRecentPeople.value
        assertEquals(raw.size, restricted.size)
        for (person in restricted) {
            assertNull(person.lastRegionName)
            assertNull(person.lastParcelName)
        }
        // Names remain intact when only @showloc=n is active.
        assertEquals("Kira Vance", restricted.first().name)
        assertEquals(raw, host.session.recentPeople.value)

        applyRlvaCommand(host, collarId, "@showloc=y")
        assertEquals(raw, host.visibleRecentPeople.value)
    }

    @Test
    fun visibleRecentPeopleAnonymizesNamesAndStripsLocationsUnderPrivacyShieldAndRestoresOnDisable() {
        val host = newHost("privacy_shield")
        val raw = sampleRecentPeople()

        host.session.hydrateRecentPeople(raw)
        host.setPrivacyShieldManualEnabled(true)

        val shielded = host.visibleRecentPeople.value
        assertEquals(raw.size, shielded.size)
        for (person in shielded) {
            assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, person.name)
            assertNull(person.lastRegionName)
            assertNull(person.lastParcelName)
        }
        assertEquals(raw, host.session.recentPeople.value)

        host.setPrivacyShieldManualEnabled(false)
        assertEquals(raw, host.visibleRecentPeople.value)
    }

    @Test
    fun redactRecentPeopleCombinesAllRestrictionsCleanly() {
        val raw = sampleRecentPeople()
        val policy = RlvaPrivacyPolicy(
            canShowLocation = false,
            canShowNames = false,
            canShowNearby = false,
        )

        val redacted = RlvaPrivacyRedactor.redactRecentPeople(
            people = raw,
            policy = policy,
            privacyShieldActive = false,
        )

        assertEquals(listOf(kiraId, vexId), redacted.map { it.id })
        for (person in redacted) {
            assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, person.name)
            assertNull(person.lastRegionName)
            assertNull(person.lastParcelName)
        }
    }
}
