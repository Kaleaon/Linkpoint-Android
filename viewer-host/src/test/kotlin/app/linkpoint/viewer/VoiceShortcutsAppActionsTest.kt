package app.linkpoint.viewer

import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.data.SavedAccountProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class VoiceShortcutsAppActionsTest {

    @Test
    fun parseShortcutActionSupportsVoiceMuteAndOnlineFriends() {
        assertEquals(
            LauncherShortcutAction.ToggleVoiceMute,
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_TOGGLE_VOICE_MUTE,
            ),
        )
        assertEquals(
            LauncherShortcutAction.OpenOnlineFriends,
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_ONLINE_FRIENDS,
            ),
        )
    }

    @Test
    fun parseShortcutActionMapsOpenAppFeaturePhrases() {
        assertEquals(
            LauncherShortcutAction.TeleportHome,
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
                feature = "Teleport Home",
            ),
        )
        assertEquals(
            LauncherShortcutAction.ToggleVoiceMute,
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
                feature = "mute voice",
            ),
        )
        assertEquals(
            LauncherShortcutAction.OpenOnlineFriends,
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
                feature = "Online Friends",
            ),
        )
        assertEquals(
            LauncherShortcutAction.UploadTexture,
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
                feature = "upload texture",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
                feature = "   ",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
                feature = "unknown feature",
            ),
        )
    }

    @Test
    fun parseShortcutActionMapsGetThingAndRejectsBlankQueries() {
        assertEquals(
            LauncherShortcutAction.GetThing("Sky Plaza"),
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_GET_THING,
                thingName = "  Sky Plaza  ",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_GET_THING,
                thingName = null,
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_GET_THING,
                thingName = "   ",
            ),
        )
    }

    @Test
    fun parseShortcutActionPreservesVoiceAssistantTriggerFlagOnRunRoutine() {
        val voiceRoutine = LauncherShortcutPlanner.parseShortcutAction(
            action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
            routineId = "morning_check_in",
            routineName = "Morning Check-In",
            triggerSource = LauncherShortcutActions.TRIGGER_SOURCE_VOICE_ASSISTANT,
        )
        assertEquals(
            LauncherShortcutAction.RunRoutine(
                routineId = "morning_check_in",
                routineName = "Morning Check-In",
                viaVoiceAssistant = true,
            ),
            voiceRoutine,
        )

        val pinnedRoutine = LauncherShortcutPlanner.parseShortcutAction(
            action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
            routineId = "morning_check_in",
            routineName = "Morning Check-In",
        )
        assertEquals(
            LauncherShortcutAction.RunRoutine(
                routineId = "morning_check_in",
                routineName = "Morning Check-In",
                viaVoiceAssistant = false,
            ),
            pinnedRoutine,
        )
    }

    @Test
    fun planAssistantShortcutsAttachesCapabilityBindingsFiltersDisallowedRoutinesAndProtectsLauncherCap() {
        val safeRoutine = QuickRoutine(
            id = "safe_home_routine",
            name = "Go Home Quietly",
            summary = "Teleports home safely",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(
                QuickRoutineStep(label = "Set Camera Preset", toolName = "set_camera_preset"),
            ),
        )
        val disallowedRoutine = QuickRoutine(
            id = "unsafe_script_routine",
            name = "Unsafe Routine",
            summary = "Uses disallowed tool",
            icon = QuickRoutineIcon.TUNE,
            steps = listOf(
                QuickRoutineStep(label = "Run Script", toolName = "execute_arbitrary_lsl_script"),
            ),
        )
        val landmarks = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Home Sandbox",
                assetType = 3,
                invType = 3,
                description = "",
                assetId = UUID.randomUUID(),
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Sky Plaza",
                assetType = 3,
                invType = 3,
                description = "",
                assetId = UUID.randomUUID(),
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Neon Club",
                assetType = 3,
                invType = 3,
                description = "",
                assetId = UUID.randomUUID(),
            ),
        )

        val primaryDynamic = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = listOf(
                SavedAccountProfile(
                    gridKey = "sl_main",
                    gridLabel = "Second Life",
                    residentName = "Nova Resident",
                ),
            ),
            favoriteLandmarks = landmarks,
            formatSwitchAccountLongLabel = { name, grid -> "Switch to $name ($grid)" },
            formatTeleportLandmarkLongLabel = { name -> "Teleport to $name" },
        )
        assertEquals(LauncherShortcutPlanner.MAX_DYNAMIC_SHORTCUTS, primaryDynamic.size)
        val primaryLandmark = primaryDynamic.first { it.id == LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK }
        assertTrue(
            primaryLandmark.capabilityBindings.any {
                it.capability == LauncherShortcutActions.CAPABILITY_GET_THING &&
                    it.parameter == LauncherShortcutActions.PARAM_THING_NAME &&
                    "Home Sandbox" in it.values
            },
        )

        val assistantSpecs = LauncherShortcutPlanner.planAssistantShortcuts(
            favoriteLandmarks = landmarks,
            routines = listOf(safeRoutine, disallowedRoutine),
            muteVoiceShortLabel = "Mute Voice",
            muteVoiceLongLabel = "Mute Voice",
            onlineFriendsShortLabel = "Online Friends",
            onlineFriendsLongLabel = "Online Friends",
            resolveRoutineDisplayName = { it.name },
            formatRunRoutineLongLabel = { "Run routine: $it" },
            formatTeleportLandmarkLongLabel = { "Teleport to $it" },
        )

        assertTrue(assistantSpecs.all { it.rank >= LauncherShortcutPlanner.RANK_ASSISTANT_BASE })

        val muteSpec = assistantSpecs.firstOrNull { it.id == LauncherShortcutActions.ID_ASSISTANT_MUTE_VOICE }
        assertNotNull(muteSpec)
        assertTrue(
            muteSpec!!.capabilityBindings.any {
                it.capability == LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE &&
                    it.parameter == LauncherShortcutActions.PARAM_FEATURE
            },
        )

        val friendsSpec = assistantSpecs.firstOrNull { it.id == LauncherShortcutActions.ID_ASSISTANT_ONLINE_FRIENDS }
        assertNotNull(friendsSpec)
        assertTrue(
            friendsSpec!!.capabilityBindings.any {
                it.capability == LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE &&
                    it.parameter == LauncherShortcutActions.PARAM_FEATURE
            },
        )

        val routineSpecs = assistantSpecs.filter { it.iconKind == ShortcutIconKind.ROUTINE }
        assertEquals(1, routineSpecs.size)
        assertEquals("safe_home_routine", routineSpecs.first().extras[LauncherShortcutActions.EXTRA_ROUTINE_ID])
        assertEquals(
            LauncherShortcutActions.TRIGGER_SOURCE_VOICE_ASSISTANT,
            routineSpecs.first().extras[LauncherShortcutActions.EXTRA_TRIGGER_SOURCE],
        )
        assertTrue(
            routineSpecs.first().capabilityBindings.any {
                it.capability == LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE &&
                    "Go Home Quietly" in it.values
            },
        )

        val extraLandmarkSpecs = assistantSpecs.filter { it.iconKind == ShortcutIconKind.LANDMARK }
        assertEquals(2, extraLandmarkSpecs.size)
        assertTrue(
            extraLandmarkSpecs.all { spec ->
                spec.capabilityBindings.any { it.capability == LauncherShortcutActions.CAPABILITY_GET_THING }
            },
        )

        val allSpecs = primaryDynamic + assistantSpecs
        val forbiddenTokens = listOf("password", "mfa", "session_token")
        for (spec in allSpecs) {
            val serialized = (spec.extras.keys + spec.extras.values + spec.capabilityBindings.flatMap { it.values })
                .joinToString(" ")
                .lowercase()
            for (forbidden in forbiddenTokens) {
                assertFalse("Shortcut ${spec.id} must not expose '$forbidden'", forbidden in serialized)
            }
        }
    }

    @Test
    fun planPinnedRoutineShortcutIncludesOpenAppFeatureCapabilityBinding() {
        val routine = QuickRoutine(
            id = "morning_check_in",
            name = "Morning Check-In",
            summary = "Daily routine",
            icon = QuickRoutineIcon.PLACE,
            steps = listOf(QuickRoutineStep(label = "Teleport Home", toolName = "teleport_home")),
        )
        val spec = LauncherShortcutPlanner.planPinnedRoutineShortcut(
            routine = routine,
            formatLongLabel = { "Run routine: $it" },
        )
        assertNotNull(spec)
        assertTrue(
            spec!!.capabilityBindings.any {
                it.capability == LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE &&
                    it.parameter == LauncherShortcutActions.PARAM_FEATURE &&
                    "Morning Check-In" in it.values
            },
        )
    }
}
