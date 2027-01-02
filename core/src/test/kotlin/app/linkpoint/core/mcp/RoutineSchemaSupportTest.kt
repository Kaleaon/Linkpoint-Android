package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RoutineSchemaSupportTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `routineEligibleTools includes all 38 safe MCP tools and excludes the 4 restricted tools`() {
        val eligible = RoutineToolCatalog.routineEligibleTools()
        val eligibleNames = eligible.map { it.name }.toSet()

        assertEquals(38, eligible.size)
        for (excluded in listOf("manage_session", "rez_prim", "rename_object", "edit_object")) {
            assertFalse("Excluded tool $excluded must not be in routineEligibleTools()", excluded in eligibleNames)
        }
        assertTrue("voice_media_control" in eligibleNames)
        assertTrue("sit_or_stand" in eligibleNames)
        assertTrue("get_nearby_avatars" in eligibleNames)
        assertTrue(eligible.all { McpAppFunctionsSchema.isToolAllowedInRoutine(it.name) })
    }

    @Test
    fun `routineEligibleToolsByCategory groups by category and omits WORLD_BUILD`() {
        val grouped = RoutineToolCatalog.routineEligibleToolsByCategory()
        assertFalse(McpToolCategory.WORLD_BUILD in grouped.keys)
        val total = grouped.values.sumOf { it.size }
        assertEquals(38, total)
    }

    @Test
    fun `searchRoutineTools filters eligible tools by name and description without exposing excluded tools`() {
        val voiceMatches = RoutineToolCatalog.searchRoutineTools("voice")
        assertTrue(voiceMatches.any { it.name == "voice_media_control" })

        val rezMatches = RoutineToolCatalog.searchRoutineTools("rez_prim")
        assertTrue(rezMatches.isEmpty())

        val sessionMatches = RoutineToolCatalog.searchRoutineTools("manage_session")
        assertTrue(sessionMatches.isEmpty())
    }

    @Test
    fun `parametersFor extracts typed specs for schema-driven tools`() {
        val voiceTool = McpCatalog.TOOLS_BY_NAME["voice_media_control"]
        assertNotNull(voiceTool)
        val voiceParams = RoutineToolCatalog.parametersFor(voiceTool!!)
        val actionParam = voiceParams.firstOrNull { it.name == "action" }
        assertNotNull(actionParam)
        assertEquals(McpSchemaParamType.STRING, actionParam!!.type)
        assertTrue(actionParam.required)
        assertTrue(actionParam.enumOptions.isNotEmpty())

        val sitTool = McpCatalog.TOOLS_BY_NAME["sit_or_stand"]
        assertNotNull(sitTool)
        val sitParams = RoutineToolCatalog.parametersFor(sitTool!!)
        assertTrue(sitParams.any { it.name == "action" && it.required && it.enumOptions.containsAll(listOf("sit", "stand")) })

        val searchTool = McpCatalog.TOOLS_BY_NAME["search_scene_objects"]
        assertNotNull(searchTool)
        val searchParams = RoutineToolCatalog.parametersFor(searchTool!!)
        assertTrue(searchParams.any { it.name == "maxDistanceMeters" && it.type == McpSchemaParamType.NUMBER })
        assertTrue(searchParams.any { it.name == "limit" && it.type == McpSchemaParamType.INTEGER })
    }

    @Test
    fun `validator accepts valid arguments and rejects missing required fields, wrong types, and disallowed tools`() {
        val validSit = McpSchemaValidator.validateStepArguments(
            toolName = "sit_or_stand",
            arguments = buildJsonObject { put("action", "stand") },
        )
        assertTrue("Expected valid sit_or_stand args, got $validSit", validSit.isValid)

        val missingRequired = McpSchemaValidator.validateStepArguments(
            toolName = "sit_or_stand",
            arguments = buildJsonObject { },
        )
        assertFalse(missingRequired.isValid)
        assertTrue(
            "Expected missing required error",
            missingRequired.issues.any { it.code == RoutineStepValidationCode.MISSING_REQUIRED_FIELD && it.fieldName == "action" },
        )

        val badType = McpSchemaValidator.validateStepArguments(
            toolName = "search_scene_objects",
            arguments = buildJsonObject { put("maxDistanceMeters", "not-a-number") },
        )
        assertFalse(badType.isValid)
        assertTrue(
            "Expected invalid type error",
            badType.issues.any { it.code == RoutineStepValidationCode.INVALID_TYPE && it.fieldName == "maxDistanceMeters" },
        )

        val disallowed = McpSchemaValidator.validateStepArguments(
            toolName = "rez_prim",
            arguments = buildJsonObject { put("shape", "box") },
        )
        assertFalse(disallowed.isValid)
        assertTrue(disallowed.issues.any { it.code == RoutineStepValidationCode.DISALLOWED_TOOL })
    }
}
