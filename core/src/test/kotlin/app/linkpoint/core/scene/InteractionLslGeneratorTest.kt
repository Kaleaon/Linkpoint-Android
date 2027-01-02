package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptOfflineLinter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class InteractionLslGeneratorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allStarterBlueprintsGenerateLintCleanLslAndRoundTrip() {
        for (blueprint in InteractionBlueprint.entries) {
            val spec = blueprint.toRuleSpec()
            val lsl = InteractionLslGenerator.generate(spec)

            assertLintClean(lsl, label = "blueprint ${blueprint.id}")

            val parsed = InteractionLslGenerator.parse(lsl)
            assertTrue("Expected Valid parse for ${blueprint.id}, got $parsed", parsed is InteractionParseResult.Valid)
            assertEquals(InteractionLslGenerator.clamp(spec), (parsed as InteractionParseResult.Valid).spec)
        }
    }

    @Test
    fun allTriggersAndAccessModesGenerateLintCleanLsl() {
        val sampleActions = listOf(
            InteractionAction.TogglePointLight(id = "a1"),
            InteractionAction.ToggleGlow(id = "a2"),
            InteractionAction.DoorMotion(id = "a3", mode = DoorMotionMode.SWING, swingAngleDegrees = 110f, axis = InteractionAxis.Z),
            InteractionAction.DoorMotion(id = "a4", mode = DoorMotionMode.SLIDE, slideDistanceMeters = 2.0f, axis = InteractionAxis.X),
            InteractionAction.ChatMessage(id = "a5", delivery = ChatDeliveryMode.SAY, channel = 0, message = "Hi!"),
            InteractionAction.ChatMessage(id = "a6", delivery = ChatDeliveryMode.WHISPER, channel = 0, message = "Psst!"),
            InteractionAction.SetHoverText(id = "a7", text = "Line 1\nLine 2", color = InteractionColor.SOFT_CYAN, opacity = 0.9f),
            InteractionAction.GiveInventoryItem(id = "a8", itemName = "Gift Box"),
            InteractionAction.PlaySound(id = "a9", soundName = "Soft Chime", volume = 0.75f),
            InteractionAction.TriggerParticlePreset(id = "a10", preset = ParticlePreset.FIRE, toggleOnTrigger = true),
        )

        for (triggerType in InteractionTriggerType.entries) {
            for (access in InteractionAccess.entries) {
                val spec = InteractionRuleSpec(
                    scriptName = "Combo ${triggerType.id} ${access.id}",
                    trigger = InteractionTrigger(
                        type = triggerType,
                        sensorRangeMeters = 12f,
                        sensorIntervalSeconds = 4f,
                        listenChannel = 42,
                        listenPhrase = "open sesame",
                        timerIntervalSeconds = 10f,
                    ),
                    access = access,
                    actions = sampleActions,
                )
                val lsl = InteractionLslGenerator.generate(spec)
                assertLintClean(lsl, label = "${triggerType.id}/${access.id}")

                if (triggerType.supportsActorAccessFilter) {
                    when (access) {
                        InteractionAccess.EVERYONE -> {
                            assertFalse(lsl.contains("llGetOwner())"))
                            assertFalse(lsl.contains("llSameGroup"))
                        }

                        InteractionAccess.OWNER_ONLY -> {
                            assertTrue(lsl.contains("if (actor != llGetOwner())"))
                        }

                        InteractionAccess.GROUP_ONLY -> {
                            assertTrue(lsl.contains("if (!llSameGroup(actor))"))
                        }
                    }
                }

                val roundTripped = InteractionLslGenerator.parseOrNull(lsl)
                assertEquals(InteractionLslGenerator.clamp(spec), roundTripped)
            }
        }
    }

    @Test
    fun clampsOutOfRangeAndNonFiniteNumbers() {
        val spec = InteractionRuleSpec(
            scriptName = "   ",
            trigger = InteractionTrigger(
                type = InteractionTriggerType.PROXIMITY_SENSOR,
                sensorRangeMeters = 500f,
                sensorIntervalSeconds = Float.NaN,
                timerIntervalSeconds = -10f,
            ),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.TogglePointLight(
                    id = "l1",
                    radiusMeters = 999f,
                    intensity = Float.POSITIVE_INFINITY,
                    falloff = -5f,
                ),
                InteractionAction.ToggleGlow(id = "g1", intensity = 5.0f),
                InteractionAction.DoorMotion(
                    id = "d1",
                    mode = DoorMotionMode.SWING,
                    swingAngleDegrees = 720f,
                    slideDistanceMeters = -50f,
                ),
                InteractionAction.SetHoverText(id = "h1", opacity = -1f),
                InteractionAction.PlaySound(id = "s1", volume = 3f),
            ),
        )
        val clamped = InteractionLslGenerator.clamp(spec)
        assertEquals("Linkpoint Interaction", clamped.scriptName)
        assertEquals(InteractionLslGenerator.MAX_SENSOR_RANGE_M, clamped.trigger.sensorRangeMeters, 0.0001f)
        assertEquals(5.0f, clamped.trigger.sensorIntervalSeconds, 0.0001f)
        assertEquals(InteractionLslGenerator.MIN_TIMER_INTERVAL_S, clamped.trigger.timerIntervalSeconds, 0.0001f)

        val light = clamped.actions[0] as InteractionAction.TogglePointLight
        assertEquals(InteractionLslGenerator.MAX_LIGHT_RADIUS_M, light.radiusMeters, 0.0001f)
        assertEquals(1.0f, light.intensity, 0.0001f)
        assertEquals(InteractionLslGenerator.MIN_LIGHT_FALLOFF, light.falloff, 0.0001f)

        val glow = clamped.actions[1] as InteractionAction.ToggleGlow
        assertEquals(1.0f, glow.intensity, 0.0001f)

        val door = clamped.actions[2] as InteractionAction.DoorMotion
        assertEquals(InteractionLslGenerator.MAX_SWING_ANGLE_DEG, door.swingAngleDegrees, 0.0001f)
        assertEquals(InteractionLslGenerator.MIN_SLIDE_DISTANCE_M, door.slideDistanceMeters, 0.0001f)

        val hover = clamped.actions[3] as InteractionAction.SetHoverText
        assertEquals(0.0f, hover.opacity, 0.0001f)

        val sound = clamped.actions[4] as InteractionAction.PlaySound
        assertEquals(1.0f, sound.volume, 0.0001f)

        val lsl = InteractionLslGenerator.generate(spec)
        assertLintClean(lsl, label = "clamped spec")
    }

    @Test
    fun escapesUserStringsAgainstLslInjection() {
        val injection = "Hello \"world\"; llDie(); // \\ \n\t next line"
        val spec = InteractionRuleSpec(
            scriptName = "Escape Test",
            trigger = InteractionTrigger(
                type = InteractionTriggerType.CHAT_LISTEN,
                listenChannel = 9,
                listenPhrase = injection,
            ),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.ChatMessage(id = "c1", message = injection),
                InteractionAction.SetHoverText(id = "h1", text = injection),
                InteractionAction.GiveInventoryItem(id = "g1", itemName = "Box \"A\"\\B"),
                InteractionAction.PlaySound(id = "s1", soundName = "Chime \"1\"\\2"),
            ),
        )
        val lsl = InteractionLslGenerator.generate(spec)
        assertLintClean(lsl, label = "escaped injection")
        assertTrue(lsl.contains("\\\"world\\\"; llDie(); // \\\\ \\n\\t next line"))
        assertEquals(spec, InteractionLslGenerator.parseOrNull(lsl))
    }

    @Test
    fun formatsDeterministicallyUnderCommaDecimalLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val lslDe = InteractionLslGenerator.generate(InteractionBlueprint.LIGHT_SWITCH.toRuleSpec())
            Locale.setDefault(Locale.US)
            val lslUs = InteractionLslGenerator.generate(InteractionBlueprint.LIGHT_SWITCH.toRuleSpec())
            assertEquals(lslUs, lslDe)
            assertFalse("Must never emit comma decimal literals", lslDe.contains("6,0"))
            assertTrue(lslDe.contains("6.0"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun detectsManualBodyEditsAndBrokenMetadata() {
        val original = InteractionLslGenerator.generate(InteractionBlueprint.TOUCH_DOOR.toRuleSpec())
        assertTrue(InteractionLslGenerator.parse(original) is InteractionParseResult.Valid)

        // Manual edit to LSL body without touching metadata header
        val editedBody = original.replace("90.0", "110.0")
        assertEquals(InteractionParseResult.ManuallyModified, InteractionLslGenerator.parse(editedBody))
        assertNull(InteractionLslGenerator.parseOrNull(editedBody))

        // Corrupted header metadata
        val brokenHeader = original.replace("@linkpoint-interaction v1 ", "@linkpoint-interaction v1 !!!broken!!! ")
        assertEquals(InteractionParseResult.ManuallyModified, InteractionLslGenerator.parse(brokenHeader))
        assertNull(InteractionLslGenerator.parseOrNull(brokenHeader))

        // Plain hand-written LSL script
        val handWritten = """
            default
            {
                state_entry()
                {
                    llSay(0, "Hello, Avatar!");
                }
            }
        """.trimIndent()
        assertEquals(InteractionParseResult.NotComposerScript, InteractionLslGenerator.parse(handWritten))
        assertNull(InteractionLslGenerator.parseOrNull(handWritten))
    }

    @Test
    fun emptyOrDisabledActionsStillGenerateLintCleanLsl() {
        val spec = InteractionRuleSpec(
            scriptName = "No-Op",
            trigger = InteractionTrigger(type = InteractionTriggerType.TOUCH),
            access = InteractionAccess.OWNER_ONLY,
            actions = listOf(
                InteractionAction.ToggleGlow(id = "g1", enabled = false, intensity = 0.5f),
            ),
        )
        val lsl = InteractionLslGenerator.generate(spec)
        assertLintClean(lsl, label = "disabled actions")
        assertTrue(lsl.contains("// No active actions enabled"))
        assertEquals(spec, InteractionLslGenerator.parseOrNull(lsl))
    }

    private fun assertLintClean(
        lsl: String,
        label: String,
    ) {
        val diagnostics = ScriptOfflineLinter.lint(lsl, ScriptLanguage.LSL)
        val errors = diagnostics.filter { it.severity == ScriptLintSeverity.ERROR }
        assertTrue(
            "Expected zero LSL lint errors for $label, but got:\n${errors.joinToString("\n") { it.formattedLine }}\nScript:\n$lsl",
            errors.isEmpty(),
        )
    }
}
