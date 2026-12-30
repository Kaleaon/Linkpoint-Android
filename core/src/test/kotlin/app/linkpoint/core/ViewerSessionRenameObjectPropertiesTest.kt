package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ViewerSessionRenameObjectPropertiesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun renameObjectSeedsBaselineObjectPropertiesWhenAbsentAndPreservesUnrelatedFieldsOnMerge() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(
                        Grid("mock", "Mock", grid.loginUrl),
                        "Test Resident",
                        "pw",
                        deviceId = "rename-object-props-test",
                    ),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val pillarId = requireNotNull(pillar.fullId)

                // Ensure no ObjectPropertiesInfo exists yet for this newly rezzed prim.
                session.worldState.objectPropertiesBacking.clear()
                assertNull(session.objectProperties.value[pillarId])

                // Renaming inserts a baseline ObjectPropertiesInfo with applied name and description.
                session.renameObject(pillar.localId, "Studio Pillar", " Carved granite ")
                val seeded = session.objectProperties.value[pillarId]
                assertNotNull("renameObject must seed baseline ObjectPropertiesInfo when absent", seeded)
                assertEquals(pillarId, seeded!!.objectId)
                assertEquals("Studio Pillar", seeded.name)
                assertEquals("Carved granite", seeded.description)

                // Later simulator ObjectProperties populates authoritative fields without losing them.
                val ownerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
                val creatorId = UUID.fromString("44444444-4444-4444-8444-444444444444")
                session.handleObjectProperties(
                    Incoming.ObjectProperties(
                        items = listOf(
                            ObjectPropertiesInfo(
                                objectId = pillarId,
                                ownerId = ownerId,
                                creatorId = creatorId,
                                baseMask = 0x7FFFFFFFL,
                                ownerMask = 0x7FFFFFFFL,
                                saleType = 2,
                                salePrice = 50,
                                touchName = "Inspect",
                                sitName = "Sit Here",
                                creationDate = 1_700_000_000L,
                                name = "Studio Pillar",
                                description = "Carved granite",
                            ),
                        ),
                    ),
                )
                val merged = requireNotNull(session.objectProperties.value[pillarId])
                assertEquals(ownerId, merged.ownerId)
                assertEquals(creatorId, merged.creatorId)
                assertEquals(0x7FFFFFFFL, merged.ownerMask)
                assertEquals(2, merged.saleType)
                assertEquals(50, merged.salePrice)
                assertEquals("Inspect", merged.touchName)
                assertEquals("Sit Here", merged.sitName)
                assertEquals(1_700_000_000L, merged.creationDate)

                // Subsequent rename updates name/description while preserving unrelated fields.
                session.renameObject(pillar.localId, "Renamed Pillar", "Polished granite")
                val updated = requireNotNull(session.objectProperties.value[pillarId])
                assertEquals("Renamed Pillar", updated.name)
                assertEquals("Polished granite", updated.description)
                assertEquals(ownerId, updated.ownerId)
                assertEquals(creatorId, updated.creatorId)
                assertEquals(0x7FFFFFFFL, updated.ownerMask)
                assertEquals(50, updated.salePrice)
                assertEquals("Inspect", updated.touchName)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
