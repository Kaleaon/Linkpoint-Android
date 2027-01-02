package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AutomationRecipeCodecTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun sampleRoutine(): QuickRoutine = QuickRoutine(
        id = "club_arrival_custom",
        name = "Neon Club Arrival",
        summary = "Wear outfit, switch AO, mute voice, and adjust graphics",
        icon = QuickRoutineIcon.MUSIC_NOTE,
        steps = listOf(
            AutomationStepBuilders.outfitStep("Midnight Neon"),
            AutomationStepBuilders.aoSetStep("Dance Floor"),
            QuickRoutineStep(
                label = "Trigger HUD Macro",
                toolName = "trigger_hud_macro",
                arguments = buildJsonObject {
                    put("macroId", "hud_dance_01")
                    put("macroName", "Dance Macro")
                },
            ),
            requireNotNull(
                AutomationStepBuilders.genericToolStep(
                    label = "Mute Voice",
                    toolName = "voice_media_control",
                    arguments = buildJsonObject { put("action", "toggle_mute") },
                ),
            ),
        ),
        isBuiltIn = false,
    )

    @Test
    fun `json recipe envelope round-trips cleanly and flags local references`() {
        val routine = sampleRoutine()
        val encoded = AutomationStorageCodec.encodeRecipeJson(routine)
        assertNotNull(encoded)

        val decoded = AutomationStorageCodec.decodeRecipe(encoded!!)
        assertTrue("Expected Success, got $decoded", decoded is RoutineRecipeDecodeResult.Success)
        val success = decoded as RoutineRecipeDecodeResult.Success

        assertEquals("Neon Club Arrival", success.routine.name)
        assertEquals(QuickRoutineIcon.MUSIC_NOTE, success.routine.icon)
        assertEquals(4, success.routine.steps.size)
        assertFalse(success.routine.isBuiltIn)
        assertTrue(success.strippedSteps.isEmpty())

        // Outfit, AO set, and HUD macro fields are flagged as local references.
        assertEquals(4, success.localReferences.size)
        assertEquals(
            setOf("wear_or_detach_inventory", "select_ao_set", "trigger_hud_macro"),
            success.localReferences.map { it.toolName }.toSet(),
        )
    }

    @Test
    fun `deep link recipe round-trips via AutomationStorageCodec and PairingPayloadCodec`() {
        val routine = sampleRoutine()
        val link = AutomationStorageCodec.encodeRecipeDeepLink(routine)
        assertNotNull(link)
        assertTrue(link!!.startsWith("linkpoint://routine-recipe?v=1&d="))

        val decoded = AutomationStorageCodec.decodeRecipe(link)
        assertTrue("Expected Success, got $decoded", decoded is RoutineRecipeDecodeResult.Success)
        val success = decoded as RoutineRecipeDecodeResult.Success
        assertEquals(routine.name, success.routine.name)
        assertEquals(4, success.routine.steps.size)

        val pairing = PairingPayloadCodec.parse(link)
        assertTrue("Expected PairingPayload.RoutineRecipe, got $pairing", pairing is PairingPayload.RoutineRecipe)
        val recipePayload = pairing as PairingPayload.RoutineRecipe
        assertEquals("Neon Club Arrival", recipePayload.routineName)
        assertFalse(recipePayload.containsSecrets)
    }

    @Test
    fun `decode strips disallowed tools with warnings and preserves allowed steps`() {
        val craftedJson = """
            {
              "schemaVersion": 1,
              "type": "${AutomationStorageCodec.RECIPE_ENVELOPE_TYPE}",
              "recipe": {
                "id": "shared_tainted",
                "name": "Mixed Recipe",
                "summary": "Contains restricted tools",
                "icon": "AUTO_AWESOME",
                "steps": [
                  {"label": "Stand Up", "toolName": "sit_or_stand", "arguments": {"action": "stand"}},
                  {"label": "Rez Cube", "toolName": "rez_prim", "arguments": {"shape": "box"}},
                  {"label": "Logout", "toolName": "manage_session", "arguments": {"action": "logout"}}
                ]
              }
            }
        """.trimIndent()

        val result = AutomationStorageCodec.decodeRecipe(craftedJson)
        assertTrue("Expected Success with stripped steps, got $result", result is RoutineRecipeDecodeResult.Success)
        val success = result as RoutineRecipeDecodeResult.Success

        assertEquals(1, success.routine.steps.size)
        assertEquals("sit_or_stand", success.routine.steps[0].toolName)
        assertEquals(2, success.strippedSteps.size)
        assertEquals(listOf("rez_prim", "manage_session"), success.strippedSteps.map { it.toolName })
    }

    @Test
    fun `decode fails closed without throwing on unknown version, malformed JSON, oversized payload, or all-disallowed steps`() {
        val unknownVersion = AutomationStorageCodec.decodeRecipe(
            """{"schemaVersion":99,"type":"${AutomationStorageCodec.RECIPE_ENVELOPE_TYPE}","recipe":{"name":"Future","steps":[]}}""",
        )
        assertTrue(unknownVersion is RoutineRecipeDecodeResult.Failure)
        assertEquals(
            RoutineRecipeFailureReason.UNSUPPORTED_SCHEMA_VERSION,
            (unknownVersion as RoutineRecipeDecodeResult.Failure).reason,
        )

        val malformed = AutomationStorageCodec.decodeRecipe("{not valid json")
        assertTrue(malformed is RoutineRecipeDecodeResult.Failure)
        assertEquals(
            RoutineRecipeFailureReason.MALFORMED_JSON,
            (malformed as RoutineRecipeDecodeResult.Failure).reason,
        )

        val oversized = AutomationStorageCodec.decodeRecipe("a".repeat(AutomationStorageCodec.MAX_RECIPE_PAYLOAD_BYTES + 10))
        assertTrue(oversized is RoutineRecipeDecodeResult.Failure)
        assertEquals(
            RoutineRecipeFailureReason.PAYLOAD_TOO_LARGE,
            (oversized as RoutineRecipeDecodeResult.Failure).reason,
        )

        val allDisallowed = AutomationStorageCodec.decodeRecipe(
            """
            {
              "schemaVersion": 1,
              "type": "${AutomationStorageCodec.RECIPE_ENVELOPE_TYPE}",
              "recipe": {
                "name": "Bad Only",
                "steps": [
                  {"label": "Rez", "toolName": "rez_prim", "arguments": {"shape": "box"}}
                ]
              }
            }
            """.trimIndent(),
        )
        assertTrue(allDisallowed is RoutineRecipeDecodeResult.Failure)
        assertEquals(
            RoutineRecipeFailureReason.NO_SAFE_STEPS,
            (allDisallowed as RoutineRecipeDecodeResult.Failure).reason,
        )

        // Malformed deep link also fails closed in PairingPayloadCodec.
        assertNull(PairingPayloadCodec.parse("linkpoint://routine-recipe?v=99&d=abc"))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine-recipe?v=1&d=not-base64!!!"))
    }
}
