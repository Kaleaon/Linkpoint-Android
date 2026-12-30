package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.BulkScriptRecompileItemResult
import app.linkpoint.core.model.BulkScriptRecompileItemState
import app.linkpoint.core.model.BulkScriptRecompileSkipReason
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class LslScriptEditorExperienceRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        app: TestLinkpointApp,
        capabilities: Map<String, String>,
        http: Http? = null,
    ) {
        val session = app.host.session
        val stateField = session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val capsField = session.javaClass.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = capabilities

        val worldStateField = session.javaClass.getDeclaredField("worldState")
        worldStateField.isAccessible = true
        val worldState = worldStateField.get(session)
        val settledField = worldState.javaClass.getDeclaredField("_capabilitiesSettled")
        settledField.isAccessible = true
        (settledField.get(worldState) as MutableStateFlow<Boolean>).value = true

        if (http != null) {
            val httpField = session.javaClass.getDeclaredField("http")
            httpField.isAccessible = true
            httpField.set(session, http)
        }
    }

    private fun sampleTaskScript(
        taskId: UUID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001"),
        itemId: UUID = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002"),
        name: String = "teleporter_gate.lsl",
    ): TaskInventoryItem = TaskInventoryItem(
        itemId = itemId,
        parentId = taskId,
        assetId = null,
        name = name,
        description = "",
        assetType = 10,
        invType = 10,
        ownerId = UUID.fromString("cccccccc-0000-4000-8000-000000000003"),
        ownerMask = 0x7FFFFFFFL,
    )

    @Test
    fun boundTaskScriptDisplaysChipExpandsStripSelectsExperienceOpensProfileAndMarksDirty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val taskId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
        val itemId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002")
        val xpPortal = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val xpArena = UUID.fromString("22222222-2222-4222-8222-222222222222")

        val creatorCap = "https://sim.example.test/cap/creator-experiences"
        val metadataCap = "https://sim.example.test/cap/get-metadata"
        val infoCap = "https://sim.example.test/cap/experience-info"
        val updateTaskCap = "https://sim.example.test/cap/update-script-task"
        val uploaderUrl = "https://sim.example.test/upload/script"
        val savedPayloads = CopyOnWriteArrayList<Map<String, Any?>>()

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == creatorCap -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("experience_ids" to listOf(xpPortal, xpArena))).toByteArray(),
                )

                url.startsWith(infoCap) -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "experience_keys" to listOf(
                                mapOf(
                                    "public_id" to xpPortal,
                                    "name" to "Portal Grid",
                                    "description" to "Fast teleport gates across the estate.",
                                    "owner_name" to "Kaleaon",
                                    "maturity" to 13,
                                ),
                                mapOf(
                                    "public_id" to xpArena,
                                    "name" to "Arena Hub",
                                    "description" to "Arena combat controller.",
                                    "owner_name" to "Kaleaon",
                                    "maturity" to 21,
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                metadataCap -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("experience" to xpPortal)).toByteArray(),
                )

                updateTaskCap -> {
                    savedPayloads += Llsd.parseXml(body).asLlsdMap().orEmpty()
                    HttpResponse(200, Llsd.toXml(mapOf("uploader" to uploaderUrl)).toByteArray())
                }

                uploaderUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "compiled" to true,
                            "new_asset" to UUID.randomUUID(),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        configureSession(
            app = app,
            capabilities = mapOf(
                "GetCreatorExperiences" to creatorCap,
                "GetMetadata" to metadataCap,
                "GetExperienceInfo" to infoCap,
                "UpdateScriptTask" to updateTaskCap,
            ),
            http = fakeHttp,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = taskId,
                    scriptItem = sampleTaskScript(taskId = taskId, itemId = itemId),
                    onDismiss = {},
                    canModify = true,
                    isNewScript = true,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_experience_chip").assertTextContains("XP: Portal Grid", substring = true)
                true
            }.getOrDefault(false)
        }

        // Expand inline strip by tapping header chip.
        val _ = composeRule.onNodeWithTag("lsl_experience_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_experience_binding_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_experience_use_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_experience_selector").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_experience_profile_button").assertIsDisplayed().assertIsEnabled()

        // Tapping Profile opens the existing ExperienceDetailSheetContent.
        val _ = composeRule.onNodeWithTag("lsl_experience_profile_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("experience_detail_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("experience_detail_name").assertTextContains("Portal Grid", substring = true)
        val _ = composeRule.onNodeWithTag("experience_detail_close").performClick()
        composeRule.waitForIdle()

        // Selecting a different authorized Experience marks the script dirty and updates chip.
        val _ = composeRule.onNodeWithTag("lsl_experience_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_experience_option_$xpArena").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_experience_chip").assertTextContains("XP: Arena Hub", substring = true)
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()

        // Saving sends the newly selected Experience UUID in UpdateScriptTask.
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsEnabled().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { savedPayloads.isNotEmpty() }
        assertEquals(xpArena, savedPayloads[0]["experience"])
    }

    @Test
    fun unauthorizedBoundExperienceAutoExpandsWarningAndBlocksSaveUntilUnchecked() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val taskId = UUID.fromString("aaaaaaaa-1111-4000-8000-000000000001")
        val itemId = UUID.fromString("bbbbbbbb-1111-4000-8000-000000000002")
        val otherXp = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val creatorCap = "https://sim.example.test/cap/creator-experiences"
        val metadataCap = "https://sim.example.test/cap/get-metadata"
        val infoCap = "https://sim.example.test/cap/experience-info"

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == creatorCap -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("experience_ids" to emptyList<UUID>())).toByteArray(),
                )

                url.startsWith(infoCap) -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "experience_keys" to listOf(
                                mapOf("public_id" to otherXp, "name" to "Foreign Grid XP"),
                            ),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                metadataCap -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("experience" to otherXp)).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        configureSession(
            app = app,
            capabilities = mapOf(
                "GetCreatorExperiences" to creatorCap,
                "GetMetadata" to metadataCap,
                "GetExperienceInfo" to infoCap,
            ),
            http = fakeHttp,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = taskId,
                    scriptItem = sampleTaskScript(taskId = taskId, itemId = itemId),
                    onDismiss = {},
                    canModify = true,
                    isNewScript = true,
                )
            }
        }

        // Strip auto-expands with unauthorized warning and Save & Compile is blocked.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("lsl_experience_unauthorized_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("lsl_experience_unauthorized_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsNotEnabled()

        // Unchecking Use Experience clears the block and marks the script dirty.
        val _ = composeRule.onNodeWithTag("lsl_experience_use_switch").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
    }

    @Test
    fun metadataErrorBlocksBlindOverwriteAndRetryRecovers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val taskId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000001")
        val itemId = UUID.fromString("bbbbbbbb-2222-4000-8000-000000000002")
        val creatorCap = "https://sim.example.test/cap/creator-experiences"
        val metadataCap = "https://sim.example.test/cap/get-metadata"
        val attempts = AtomicInteger(0)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                creatorCap -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("experience_ids" to emptyList<UUID>())).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                metadataCap -> if (attempts.incrementAndGet() == 1) {
                    HttpResponse(503, ByteArray(0))
                } else {
                    HttpResponse(200, Llsd.toXml(mapOf("experience" to Messages.NULL_UUID)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        configureSession(
            app = app,
            capabilities = mapOf(
                "GetCreatorExperiences" to creatorCap,
                "GetMetadata" to metadataCap,
            ),
            http = fakeHttp,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = taskId,
                    scriptItem = sampleTaskScript(taskId = taskId, itemId = itemId),
                    onDismiss = {},
                    canModify = true,
                    isNewScript = true,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("lsl_experience_error_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("lsl_experience_retry_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("lsl_experience_error_banner").fetchSemanticsNodes().isEmpty()
        }
        val _ = composeRule.onNodeWithTag("lsl_save_compile_button").assertIsEnabled()
    }

    @Test
    fun gridWithoutExperienceCapabilitiesHidesExperienceControlsCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val taskId = UUID.fromString("aaaaaaaa-3333-4000-8000-000000000001")
        val itemId = UUID.fromString("bbbbbbbb-3333-4000-8000-000000000002")

        configureSession(
            app = app,
            capabilities = mapOf("UpdateScriptTask" to "https://opensim.example/cap/update-script-task"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = taskId,
                    scriptItem = sampleTaskScript(taskId = taskId, itemId = itemId),
                    onDismiss = {},
                    canModify = true,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Experience chip must be hidden on grids without Experience capabilities",
            composeRule.onAllNodesWithTag("lsl_experience_chip").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Experience strip must be hidden on grids without Experience capabilities",
            composeRule.onAllNodesWithTag("lsl_experience_binding_strip").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun bulkScriptRecompileSheetDisplaysUnauthorizedExperienceSkipReason() {
        val itemId = UUID.randomUUID()
        val row = BulkScriptRecompileItemResult(
            itemId = itemId,
            itemName = "OtherXpScript.lsl",
            state = BulkScriptRecompileItemState.SKIPPED,
            target = ScriptTarget.MONO,
            skipReason = BulkScriptRecompileSkipReason.EXPERIENCE_UNAUTHORIZED,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioRecompileLogRow(row = row)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contents_scripts_recompile_row_$itemId")
            .assertIsDisplayed()
            .assertTextContains("Unauthorized Experience", substring = true)
    }

    @Test
    fun experienceStateLogicTracksDirtyUnauthorizedAndBlockingCorrectly() {
        val xp1 = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val xp2 = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val base = LslScriptExperienceState(
            capabilitiesAvailable = true,
            metadataLoaded = true,
            creatorExperiences = listOf(ExperienceSummary(experienceId = xp1, name = "Portal Grid")),
            initialExperienceId = xp1,
            useExperience = true,
            selectedExperienceId = xp1,
        )
        assertFalse(base.isDirty)
        assertFalse(base.isUnauthorized)
        assertFalse(base.blocksSave)
        assertEquals(xp1, base.effectiveExperienceId)

        val unbound = base.copy(useExperience = false)
        assertTrue(unbound.isDirty)
        assertNull(unbound.effectiveExperienceId)
        assertFalse(unbound.blocksSave)

        val unauthorized = base.copy(selectedExperienceId = xp2)
        assertTrue(unauthorized.isUnauthorized)
        assertTrue(unauthorized.blocksSave)
    }
}
