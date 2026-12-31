package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostSceneCaptureRlvaRedactionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val sp = app.getSharedPreferences("scene_capture_rlva_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val host = ViewerHost(app, Prefs(sp))
        val _ = createdHosts.add(host)
        return host
    }

    private data class SeededScene(
        val selfId: UUID,
        val otherId: UUID,
        val worldPrimId: UUID,
        val hudPrimId: UUID,
    )

    @Suppress("UNCHECKED_CAST")
    private fun seedScene(host: ViewerHost): SeededScene {
        val selfId = UUID(0L, 1001L)
        val otherId = UUID(0L, 1002L)
        val selfAttId = UUID(0L, 1003L)
        val otherAttId = UUID(0L, 1004L)
        val worldPrimId = UUID(0L, 1005L)
        val hudPrimId = UUID(0L, 1006L)

        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking")
        selfIdField.isAccessible = true
        selfIdField.set(host.session, selfId)

        val regionField = host.session.javaClass.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Classified Vault Island",
            access = 21,
            handle = 1_099_511_628_032L,
            waterHeight = 20f,
        )

        val socialStateField = host.session.javaClass.getDeclaredField("socialState")
        socialStateField.isAccessible = true
        val socialState = socialStateField.get(host.session)!!
        val namesField = socialState.javaClass.getDeclaredField("names")
        namesField.isAccessible = true
        val namesMap = namesField.get(socialState)!!
        val setMethod = namesMap.javaClass.getMethod("set", Any::class.java, Any::class.java)
        val _ = setMethod.invoke(namesMap, selfId, "Self Resident")
        val _ = setMethod.invoke(namesMap, otherId, "Alice Secret")
        assertEquals("Alice Secret", host.session.knownName(otherId))

        host.session.scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(142.5f, 88.25f, 34.0f),
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 11L,
                fullId = selfAttId,
                parentId = 10L,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0f),
                attachmentPoint = 1, // Chest
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 12L,
                fullId = hudPrimId,
                parentId = 10L,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0f),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                text = "HUD Secret Readout 777",
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 20L,
                fullId = otherId,
                pcode = PCode.AVATAR,
                position = Vec3(146.5f, 90.25f, 34.0f),
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 21L,
                fullId = otherAttId,
                parentId = 20L,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0f),
                attachmentPoint = 1, // Chest
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 30L,
                fullId = worldPrimId,
                pcode = PCode.PRIM,
                position = Vec3(150.0f, 92.0f, 34.0f),
                text = "World Secret Door Code 4321",
                ownerId = otherId,
            ),
        )

        return SeededScene(
            selfId = selfId,
            otherId = otherId,
            worldPrimId = worldPrimId,
            hudPrimId = hudPrimId,
        )
    }

    @Test
    fun fallbackCaptureAndMcpToolEnforceShowLocShowNamesShowNearbyAndHoverText() = runTest {
        val host = newHost("fallback_all_locks")
        val seeded = seedScene(host)
        val collarId = UUID.randomUUID()
        val bridge = McpSessionBridgeImpl(host)

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(
            collarId,
            "Collar",
            "@showloc=n,shownames=n,shownearby=n,showhovertextall=n",
        )

        val bundle = host.captureFullSceneForBugReport(
            includeScene = true,
            includeSnapshot = false,
            resolveMissingNames = true,
        )

        assertTrue(bundle.sceneReportMarkdown.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        assertFalse(bundle.sceneReportMarkdown.contains("Classified Vault Island"))
        assertFalse(bundle.sceneReportMarkdown.contains("142.50"))
        assertFalse(bundle.sceneReportMarkdown.contains("Alice Secret"))
        assertFalse(bundle.sceneReportMarkdown.contains(seeded.otherId.toString()))
        assertFalse(bundle.sceneReportMarkdown.contains("World Secret Door Code 4321"))
        assertFalse(bundle.sceneReportMarkdown.contains("HUD Secret Readout 777"))

        val parsed = Json.parseToJsonElement(bundle.sceneReportJson).jsonObject
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, parsed["regionName"]?.jsonPrimitive?.content)
        val counts = parsed["counts"]!!.jsonObject
        assertEquals(1, counts["avatars"]?.jsonPrimitive?.int)
        assertEquals(1, counts["attachments"]?.jsonPrimitive?.int)
        assertEquals(4, counts["regionObjects"]?.jsonPrimitive?.int)
        assertEquals(4, bundle.sceneObjectCount)

        val objects = parsed["objects"]!!.jsonArray
        assertEquals(4, objects.size)
        val categories = objects.map { it.jsonObject["category"]!!.jsonPrimitive.content }
        assertFalse(categories.contains("OTHER_AVATAR"))
        assertFalse(categories.contains("OTHER_ATTACHMENT"))
        assertTrue(categories.contains("SELF_AVATAR"))
        assertTrue(categories.contains("SELF_ATTACHMENT"))

        // Live ViewerSession.scene objects must remain unmutated.
        val liveWorldPrim = host.session.scene.snapshot().firstOrNull { it.localId == 30L }
        assertNotNull(liveWorldPrim)
        assertEquals("World Secret Door Code 4321", liveWorldPrim!!.text)
        assertEquals(Vec3(150.0f, 92.0f, 34.0f), liveWorldPrim.position)

        // MCP capture_viewport_and_scene preserves schema and emits redacted Markdown and JSON.
        val mcpRes = bridge.executeTool(
            "capture_viewport_and_scene",
            buildJsonObject {
                put("includeScene", true)
                put("includeSnapshot", false)
            },
        )
        assertFalse(mcpRes.isError)
        val mcpJson = Json.parseToJsonElement(mcpRes.text).jsonObject
        assertTrue(mcpJson.containsKey("sceneMarkdown"))
        assertTrue(mcpJson.containsKey("sceneJson"))
        assertFalse(mcpRes.text.contains("Classified Vault Island"))
        assertFalse(mcpRes.text.contains("Alice Secret"))
        assertFalse(mcpRes.text.contains("World Secret Door Code 4321"))
        assertFalse(mcpRes.text.contains("HUD Secret Readout 777"))
    }

    @Test
    fun fallbackCaptureDistinguishesWorldAndHudHoverTextLocksAndRlvaDisabledBypass() = runTest {
        val host = newHost("fallback_hovertext_split")
        val _ = seedScene(host)
        val collarId = UUID.randomUUID()

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@showhovertextworld=n")

        val worldLocked = host.captureFullSceneForBugReport(
            includeScene = true,
            includeSnapshot = false,
            resolveMissingNames = false,
        )
        assertFalse(worldLocked.sceneReportMarkdown.contains("World Secret Door Code 4321"))
        assertFalse(worldLocked.sceneReportJson.contains("World Secret Door Code 4321"))
        assertTrue(worldLocked.sceneReportMarkdown.contains("HUD Secret Readout 777"))

        val _ = host.session.rlva.processCommand(collarId, "Collar", "@showhovertextworld=y,showhovertexthud=n")
        val hudLocked = host.captureFullSceneForBugReport(
            includeScene = true,
            includeSnapshot = false,
            resolveMissingNames = false,
        )
        assertTrue(hudLocked.sceneReportMarkdown.contains("World Secret Door Code 4321"))
        assertFalse(hudLocked.sceneReportMarkdown.contains("HUD Secret Readout 777"))
        assertFalse(hudLocked.sceneReportJson.contains("HUD Secret Readout 777"))

        // Disabling RLVa restores full unredacted capture output.
        host.setRlvaEnabled(false)
        val bypassed = host.captureFullSceneForBugReport(
            includeScene = true,
            includeSnapshot = false,
            resolveMissingNames = false,
        )
        assertTrue(bypassed.sceneReportMarkdown.contains("Classified Vault Island"))
        assertTrue(bypassed.sceneReportMarkdown.contains("Alice Secret"))
        assertTrue(bypassed.sceneReportMarkdown.contains("World Secret Door Code 4321"))
        assertTrue(bypassed.sceneReportMarkdown.contains("HUD Secret Readout 777"))
    }
}
