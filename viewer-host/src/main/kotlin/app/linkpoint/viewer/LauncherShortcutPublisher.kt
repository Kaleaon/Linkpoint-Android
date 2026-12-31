package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import java.util.Locale
import java.util.UUID

/** Custom intent actions and non-sensitive extras used by static and dynamic launcher shortcuts. */
object LauncherShortcutActions {
    const val ACTION_TELEPORT_HOME = "app.linkpoint.viewer.action.SHORTCUT_TELEPORT_HOME"
    const val ACTION_UPLOAD_TEXTURE = "app.linkpoint.viewer.action.SHORTCUT_UPLOAD_TEXTURE"
    const val ACTION_SWITCH_ACCOUNT = "app.linkpoint.viewer.action.SHORTCUT_SWITCH_ACCOUNT"
    const val ACTION_TELEPORT_LANDMARK = "app.linkpoint.viewer.action.SHORTCUT_TELEPORT_LANDMARK"
    const val ACTION_EQUIP_OUTFIT = "app.linkpoint.viewer.action.SHORTCUT_EQUIP_OUTFIT"
    const val ACTION_OPEN_FRIEND_IM = "app.linkpoint.viewer.action.SHORTCUT_OPEN_FRIEND_IM"
    const val ACTION_OPEN_FRIEND_PROFILE = "app.linkpoint.viewer.action.SHORTCUT_OPEN_FRIEND_PROFILE"
    const val ACTION_RUN_ROUTINE = "app.linkpoint.viewer.action.SHORTCUT_RUN_ROUTINE"
    const val ACTION_TOGGLE_VOICE_MUTE = "app.linkpoint.viewer.action.SHORTCUT_TOGGLE_VOICE_MUTE"
    const val ACTION_OPEN_ONLINE_FRIENDS = "app.linkpoint.viewer.action.SHORTCUT_OPEN_ONLINE_FRIENDS"
    const val ACTION_OPEN_APP_FEATURE = "app.linkpoint.viewer.action.SHORTCUT_OPEN_APP_FEATURE"
    const val ACTION_GET_THING = "app.linkpoint.viewer.action.SHORTCUT_GET_THING"

    /** Non-sensitive account lookup extras (never store passwords or MFA tokens here). */
    const val EXTRA_GRID_KEY = "app.linkpoint.extra.SHORTCUT_GRID_KEY"
    const val EXTRA_RESIDENT_NAME = "app.linkpoint.extra.SHORTCUT_RESIDENT_NAME"

    const val EXTRA_LANDMARK_ASSET_ID = "app.linkpoint.extra.SHORTCUT_LANDMARK_ASSET_ID"
    const val EXTRA_LANDMARK_NAME = "app.linkpoint.extra.SHORTCUT_LANDMARK_NAME"
    const val EXTRA_LANDMARK_REGION_NAME = "app.linkpoint.extra.SHORTCUT_LANDMARK_REGION_NAME"
    const val EXTRA_LANDMARK_X = "app.linkpoint.extra.SHORTCUT_LANDMARK_X"
    const val EXTRA_LANDMARK_Y = "app.linkpoint.extra.SHORTCUT_LANDMARK_Y"
    const val EXTRA_LANDMARK_Z = "app.linkpoint.extra.SHORTCUT_LANDMARK_Z"

    const val EXTRA_OUTFIT_FOLDER_ID = "app.linkpoint.extra.SHORTCUT_OUTFIT_FOLDER_ID"
    const val EXTRA_OUTFIT_NAME = "app.linkpoint.extra.SHORTCUT_OUTFIT_NAME"

    const val EXTRA_FRIEND_AGENT_ID = "app.linkpoint.extra.SHORTCUT_FRIEND_AGENT_ID"
    const val EXTRA_FRIEND_NAME = "app.linkpoint.extra.SHORTCUT_FRIEND_NAME"

    const val EXTRA_ROUTINE_ID = "app.linkpoint.extra.SHORTCUT_ROUTINE_ID"
    const val EXTRA_ROUTINE_NAME = "app.linkpoint.extra.SHORTCUT_ROUTINE_NAME"
    const val EXTRA_FEATURE = "app.linkpoint.extra.SHORTCUT_FEATURE"
    const val EXTRA_THING_NAME = "app.linkpoint.extra.SHORTCUT_THING_NAME"
    const val EXTRA_TRIGGER_SOURCE = "app.linkpoint.extra.SHORTCUT_TRIGGER_SOURCE"
    const val TRIGGER_SOURCE_VOICE_ASSISTANT = "voice_assistant"

    const val CAPABILITY_OPEN_APP_FEATURE = "actions.intent.OPEN_APP_FEATURE"
    const val CAPABILITY_GET_THING = "actions.intent.GET_THING"
    const val PARAM_FEATURE = "feature"
    const val PARAM_THING_NAME = "thing.name"

    const val ID_STATIC_TELEPORT_HOME = "static_teleport_home"
    const val ID_STATIC_UPLOAD_TEXTURE = "static_upload_texture"
    const val ID_DYNAMIC_SAVED_ACCOUNT = "dynamic_saved_account"
    const val ID_DYNAMIC_FAVORITE_LANDMARK = "dynamic_favorite_landmark"
    const val ID_PINNED_ROUTINE_PREFIX = "pinned_routine_"
    const val ID_ASSISTANT_PREFIX = "assistant_"
    const val ID_ASSISTANT_MUTE_VOICE = "assistant_mute_voice"
    const val ID_ASSISTANT_ONLINE_FRIENDS = "assistant_online_friends"
    const val ID_ASSISTANT_ROUTINE_PREFIX = "assistant_routine_"
    const val ID_ASSISTANT_LANDMARK_PREFIX = "assistant_landmark_"
}

/** Parsed action from a tapped Android launcher shortcut, App Actions BII, or AppSearch result intent. */
sealed class LauncherShortcutAction {
    data object TeleportHome : LauncherShortcutAction()

    data object UploadTexture : LauncherShortcutAction()

    data object ToggleVoiceMute : LauncherShortcutAction()

    data object OpenOnlineFriends : LauncherShortcutAction()

    data class SwitchAccount(
        val gridKey: String,
        val residentName: String,
    ) : LauncherShortcutAction()

    data class TeleportLandmark(
        val assetId: UUID,
        val landmarkName: String,
    ) : LauncherShortcutAction()

    data class TeleportLocation(
        val regionName: String,
        val x: Int,
        val y: Int,
        val z: Int,
        val landmarkName: String,
    ) : LauncherShortcutAction()

    data class EquipOutfit(
        val folderId: UUID,
        val outfitName: String,
    ) : LauncherShortcutAction()

    data class OpenFriendIm(
        val agentId: UUID,
        val friendName: String,
    ) : LauncherShortcutAction()

    data class OpenFriendProfile(
        val agentId: UUID,
        val friendName: String,
    ) : LauncherShortcutAction()

    data class RunRoutine(
        val routineId: String,
        val routineName: String,
        val viaVoiceAssistant: Boolean = false,
    ) : LauncherShortcutAction()

    data class GetThing(
        val query: String,
    ) : LauncherShortcutAction()
}

/** App Actions capability binding attached to a dynamic or pinned shortcut. */
data class ShortcutCapabilityBinding(
    val capability: String,
    val parameter: String,
    val values: List<String>,
)

/** Snapshot of the last Assistant voice shortcut synchronization pass. */
data class VoiceShortcutsSyncSummary(
    val staticCount: Int = LauncherShortcutPlanner.CORE_VOICE_COMMAND_COUNT,
    val dynamicCount: Int = 0,
    val syncedRoutineIds: List<String> = emptyList(),
    val syncedLandmarkNames: List<String> = emptyList(),
    val lastSyncedAtMs: Long? = null,
)

/** Pure JVM-testable descriptor for a dynamic launcher shortcut before Android framework wrapping. */
data class DynamicShortcutSpec(
    val id: String,
    val shortLabel: String,
    val longLabel: String,
    val action: String,
    val rank: Int,
    val extras: Map<String, String>,
    val iconKind: ShortcutIconKind,
    val capabilityBindings: List<ShortcutCapabilityBinding> = emptyList(),
)

enum class ShortcutIconKind {
    ACCOUNT,
    LANDMARK,
    ROUTINE,
    VOICE_MUTE,
    ONLINE_FRIENDS,
}

/**
 * Pure JVM-testable planner for Linkpoint's launcher shortcuts.
 *
 * Publishes at most [MAX_TOTAL_SHORTCUTS] total shortcuts ([STATIC_SHORTCUT_COUNT] static in
 * `res/xml/shortcuts.xml` + up to [MAX_DYNAMIC_SHORTCUTS] dynamic):
 * 1. Most recently used saved account (passing only `gridKey` and `residentName`, never credentials).
 * 2. Top favorite landmark (passing `assetId` and `landmarkName`).
 */
object LauncherShortcutPlanner {
    const val MAX_TOTAL_SHORTCUTS: Int = 4
    const val STATIC_SHORTCUT_COUNT: Int = 2
    const val CORE_VOICE_COMMAND_COUNT: Int = 4
    const val MAX_DYNAMIC_SHORTCUTS: Int = MAX_TOTAL_SHORTCUTS - STATIC_SHORTCUT_COUNT
    const val RANK_DYNAMIC_SAVED_ACCOUNT: Int = 0
    const val RANK_DYNAMIC_FAVORITE_LANDMARK: Int = 1
    const val RANK_ASSISTANT_BASE: Int = 10
    const val MAX_ASSISTANT_ROUTINES: Int = 6
    const val MAX_ASSISTANT_LANDMARKS: Int = 5
    private const val MAX_SHORT_LABEL_CHARS = 24
    private const val MAX_LONG_LABEL_CHARS = 48
    private const val MAX_THING_QUERY_CHARS = 128

    /** Nil UUID is no identity: it must never name a landmark, outfit or resident. */
    private fun UUID.isNilIdentity(): Boolean = mostSignificantBits == 0L && leastSignificantBits == 0L

    private fun parseIdentityUuid(raw: String?): UUID? = raw?.trim()?.takeIf { it.isNotEmpty() }?.let { clean ->
        runCatching { UUID.fromString(clean) }.getOrNull()
    }?.takeUnless { it.isNilIdentity() }

    fun planDynamicShortcuts(
        savedAccounts: List<SavedAccountProfile>,
        favoriteLandmarks: List<InventoryItem>,
        maxTotalShortcuts: Int = MAX_TOTAL_SHORTCUTS,
        formatSwitchAccountLongLabel: (resident: String, gridLabel: String) -> String =
            { resident, gridLabel -> "Switch to $resident ($gridLabel)" },
        formatTeleportLandmarkLongLabel: (landmarkName: String) -> String =
            { landmarkName -> "Teleport to $landmarkName" },
    ): List<DynamicShortcutSpec> {
        val effectiveTotalCap = maxTotalShortcuts.coerceIn(0, MAX_TOTAL_SHORTCUTS)
        val dynamicBudget = (effectiveTotalCap - STATIC_SHORTCUT_COUNT).coerceAtLeast(0)
        if (dynamicBudget == 0) return emptyList()

        val planned = ArrayList<DynamicShortcutSpec>(dynamicBudget)

        val recentAccount =
            savedAccounts
                .asSequence()
                .filter { it.gridKey.isNotBlank() && it.residentName.isNotBlank() }
                .maxByOrNull { it.lastLoginMs }
        if (recentAccount != null && planned.size < dynamicBudget) {
            val resident = recentAccount.residentName.trim()
            val gridLabel = recentAccount.gridLabel.trim().ifBlank { recentAccount.gridKey.trim() }
            planned +=
                DynamicShortcutSpec(
                    id = LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
                    shortLabel = truncateLabel(resident, MAX_SHORT_LABEL_CHARS),
                    longLabel = truncateLabel(formatSwitchAccountLongLabel(resident, gridLabel), MAX_LONG_LABEL_CHARS),
                    action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT,
                    rank = RANK_DYNAMIC_SAVED_ACCOUNT,
                    extras =
                    mapOf(
                        LauncherShortcutActions.EXTRA_GRID_KEY to recentAccount.gridKey.trim(),
                        LauncherShortcutActions.EXTRA_RESIDENT_NAME to resident,
                    ),
                    iconKind = ShortcutIconKind.ACCOUNT,
                )
        }

        val topLandmark =
            favoriteLandmarks.firstOrNull { item ->
                item.name.isNotBlank() && item.assetId?.isNilIdentity() == false
            }
        if (topLandmark != null && planned.size < dynamicBudget) {
            val landmarkName = topLandmark.name.trim()
            val assetId = topLandmark.assetId!!
            planned +=
                DynamicShortcutSpec(
                    id = LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
                    shortLabel = truncateLabel(landmarkName, MAX_SHORT_LABEL_CHARS),
                    longLabel = truncateLabel(formatTeleportLandmarkLongLabel(landmarkName), MAX_LONG_LABEL_CHARS),
                    action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                    rank = RANK_DYNAMIC_FAVORITE_LANDMARK,
                    extras =
                    mapOf(
                        LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID to assetId.toString(),
                        LauncherShortcutActions.EXTRA_LANDMARK_NAME to landmarkName,
                    ),
                    iconKind = ShortcutIconKind.LANDMARK,
                    capabilityBindings = listOf(
                        ShortcutCapabilityBinding(
                            capability = LauncherShortcutActions.CAPABILITY_GET_THING,
                            parameter = LauncherShortcutActions.PARAM_THING_NAME,
                            values = listOf(landmarkName),
                        ),
                    ),
                )
        }

        return planned.take(dynamicBudget)
    }

    /**
     * Plans Assistant-only dynamic shortcuts pushed via `ShortcutManagerCompat.pushDynamicShortcut`
     * beyond the 4-slot Android launcher menu cap. Uses rank values >= [RANK_ASSISTANT_BASE] so
     * launcher slots 0..1 (`dynamic_saved_account`, `dynamic_favorite_landmark`) keep priority.
     *
     * Never includes passwords, MFA tokens, or raw session credentials, and excludes routines
     * containing tools disallowed by [QuickRoutineRunner.isToolAllowedInRoutine].
     */
    fun planAssistantShortcuts(
        favoriteLandmarks: List<InventoryItem>,
        routines: List<QuickRoutine>,
        muteVoiceShortLabel: String = "Mute Voice",
        muteVoiceLongLabel: String = "Mute or unmute voice",
        onlineFriendsShortLabel: String = "Online Friends",
        onlineFriendsLongLabel: String = "Open online friends",
        resolveRoutineDisplayName: (QuickRoutine) -> String = { it.name },
        formatRunRoutineLongLabel: (routineName: String) -> String = { name -> "Run routine: $name" },
        formatTeleportLandmarkLongLabel: (landmarkName: String) -> String = { name -> "Teleport to $name" },
    ): List<DynamicShortcutSpec> {
        val planned = ArrayList<DynamicShortcutSpec>()
        var nextRank = RANK_ASSISTANT_BASE

        planned += DynamicShortcutSpec(
            id = LauncherShortcutActions.ID_ASSISTANT_MUTE_VOICE,
            shortLabel = truncateLabel(muteVoiceShortLabel, MAX_SHORT_LABEL_CHARS),
            longLabel = truncateLabel(muteVoiceLongLabel, MAX_LONG_LABEL_CHARS),
            action = LauncherShortcutActions.ACTION_TOGGLE_VOICE_MUTE,
            rank = nextRank++,
            extras = emptyMap(),
            iconKind = ShortcutIconKind.VOICE_MUTE,
            capabilityBindings = listOf(
                ShortcutCapabilityBinding(
                    capability = LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE,
                    parameter = LauncherShortcutActions.PARAM_FEATURE,
                    values = listOf("Mute Voice", "Toggle Voice Mute", "Unmute Voice", muteVoiceShortLabel)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct(),
                ),
            ),
        )

        planned += DynamicShortcutSpec(
            id = LauncherShortcutActions.ID_ASSISTANT_ONLINE_FRIENDS,
            shortLabel = truncateLabel(onlineFriendsShortLabel, MAX_SHORT_LABEL_CHARS),
            longLabel = truncateLabel(onlineFriendsLongLabel, MAX_LONG_LABEL_CHARS),
            action = LauncherShortcutActions.ACTION_OPEN_ONLINE_FRIENDS,
            rank = nextRank++,
            extras = emptyMap(),
            iconKind = ShortcutIconKind.ONLINE_FRIENDS,
            capabilityBindings = listOf(
                ShortcutCapabilityBinding(
                    capability = LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE,
                    parameter = LauncherShortcutActions.PARAM_FEATURE,
                    values = listOf("Online Friends", "Friends", onlineFriendsShortLabel)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct(),
                ),
            ),
        )

        val eligibleRoutines = routines
            .asSequence()
            .filter { routine ->
                val cleanId = routine.id.trim()
                PairingPayloadCodec.isValidRoutineId(cleanId) &&
                    routine.steps.all { step -> QuickRoutineRunner.isToolAllowedInRoutine(step.toolName) }
            }
            .distinctBy { it.id.trim().lowercase(Locale.ROOT) }
            .take(MAX_ASSISTANT_ROUTINES)

        for (routine in eligibleRoutines) {
            val cleanId = routine.id.trim()
            val displayName = resolveRoutineDisplayName(routine).trim().ifBlank { routine.name.trim() }.ifBlank { cleanId }
            planned += DynamicShortcutSpec(
                id = assistantRoutineShortcutId(cleanId),
                shortLabel = truncateLabel(displayName, MAX_SHORT_LABEL_CHARS),
                longLabel = truncateLabel(formatRunRoutineLongLabel(displayName), MAX_LONG_LABEL_CHARS),
                action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
                rank = nextRank++,
                extras = mapOf(
                    LauncherShortcutActions.EXTRA_ROUTINE_ID to cleanId,
                    LauncherShortcutActions.EXTRA_ROUTINE_NAME to displayName,
                    LauncherShortcutActions.EXTRA_TRIGGER_SOURCE to LauncherShortcutActions.TRIGGER_SOURCE_VOICE_ASSISTANT,
                ),
                iconKind = ShortcutIconKind.ROUTINE,
                capabilityBindings = listOf(
                    ShortcutCapabilityBinding(
                        capability = LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE,
                        parameter = LauncherShortcutActions.PARAM_FEATURE,
                        values = listOf(displayName, "Run $displayName")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct(),
                    ),
                ),
            )
        }

        val validLandmarks = favoriteLandmarks
            .asSequence()
            .filter { item -> item.name.isNotBlank() && item.assetId?.isNilIdentity() == false }
            .distinctBy { it.assetId!! }
            .take(MAX_ASSISTANT_LANDMARKS)
            .toList()

        // Skip index 0 only if it is already covered by ID_DYNAMIC_FAVORITE_LANDMARK, or include
        // landmarks from index 1 onward in Assistant-only slots so Assistant indexes all top landmarks.
        for (item in validLandmarks.drop(1)) {
            val landmarkName = item.name.trim()
            val assetId = item.assetId!!
            planned += DynamicShortcutSpec(
                id = assistantLandmarkShortcutId(assetId),
                shortLabel = truncateLabel(landmarkName, MAX_SHORT_LABEL_CHARS),
                longLabel = truncateLabel(formatTeleportLandmarkLongLabel(landmarkName), MAX_LONG_LABEL_CHARS),
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                rank = nextRank++,
                extras = mapOf(
                    LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID to assetId.toString(),
                    LauncherShortcutActions.EXTRA_LANDMARK_NAME to landmarkName,
                ),
                iconKind = ShortcutIconKind.LANDMARK,
                capabilityBindings = listOf(
                    ShortcutCapabilityBinding(
                        capability = LauncherShortcutActions.CAPABILITY_GET_THING,
                        parameter = LauncherShortcutActions.PARAM_THING_NAME,
                        values = listOf(landmarkName),
                    ),
                ),
            )
        }

        return planned
    }

    fun assistantRoutineShortcutId(routineId: String): String = "${LauncherShortcutActions.ID_ASSISTANT_ROUTINE_PREFIX}${routineId.trim()}"

    fun assistantLandmarkShortcutId(assetId: UUID): String = "${LauncherShortcutActions.ID_ASSISTANT_LANDMARK_PREFIX}$assetId"

    /** Pure JVM-testable parser for launcher shortcut, App Actions BII, and AppSearch deep-link intents. */
    fun parseShortcutAction(
        action: String?,
        gridKey: String? = null,
        residentName: String? = null,
        landmarkAssetId: String? = null,
        landmarkName: String? = null,
        landmarkRegionName: String? = null,
        landmarkX: Int? = null,
        landmarkY: Int? = null,
        landmarkZ: Int? = null,
        outfitFolderId: String? = null,
        outfitName: String? = null,
        friendAgentId: String? = null,
        friendName: String? = null,
        routineId: String? = null,
        routineName: String? = null,
        feature: String? = null,
        thingName: String? = null,
        triggerSource: String? = null,
        landmarkFallback: String = "Favorite Landmark",
        outfitFallback: String = "Outfit",
        residentFallback: String = "Resident",
    ): LauncherShortcutAction? = when (action) {
        LauncherShortcutActions.ACTION_TELEPORT_HOME -> LauncherShortcutAction.TeleportHome

        LauncherShortcutActions.ACTION_UPLOAD_TEXTURE -> LauncherShortcutAction.UploadTexture

        LauncherShortcutActions.ACTION_TOGGLE_VOICE_MUTE -> LauncherShortcutAction.ToggleVoiceMute

        LauncherShortcutActions.ACTION_OPEN_ONLINE_FRIENDS -> LauncherShortcutAction.OpenOnlineFriends

        LauncherShortcutActions.ACTION_OPEN_APP_FEATURE -> parseOpenAppFeature(feature)

        LauncherShortcutActions.ACTION_GET_THING -> parseGetThing(thingName)

        LauncherShortcutActions.ACTION_SWITCH_ACCOUNT -> {
            val cleanGrid = gridKey?.trim().orEmpty()
            val cleanResident = residentName?.trim().orEmpty()
            if (cleanGrid.isNotEmpty() && cleanResident.isNotEmpty()) {
                LauncherShortcutAction.SwitchAccount(
                    gridKey = cleanGrid,
                    residentName = cleanResident,
                )
            } else {
                null
            }
        }

        LauncherShortcutActions.ACTION_TELEPORT_LANDMARK -> {
            val parsedUuid = parseIdentityUuid(landmarkAssetId)
            if (parsedUuid != null) {
                LauncherShortcutAction.TeleportLandmark(
                    assetId = parsedUuid,
                    landmarkName = landmarkName?.trim().orEmpty().ifBlank { landmarkFallback },
                )
            } else {
                val cleanRegion = landmarkRegionName?.trim().orEmpty()
                if (cleanRegion.isNotEmpty()) {
                    LauncherShortcutAction.TeleportLocation(
                        regionName = cleanRegion,
                        x = (landmarkX ?: 128).coerceIn(0, 255),
                        y = (landmarkY ?: 128).coerceIn(0, 255),
                        z = (landmarkZ ?: 25).coerceIn(0, 4096),
                        landmarkName = landmarkName?.trim().orEmpty().ifBlank { cleanRegion },
                    )
                } else {
                    null
                }
            }
        }

        LauncherShortcutActions.ACTION_EQUIP_OUTFIT -> {
            val parsedFolderId = parseIdentityUuid(outfitFolderId)
            if (parsedFolderId != null) {
                LauncherShortcutAction.EquipOutfit(
                    folderId = parsedFolderId,
                    outfitName = outfitName?.trim().orEmpty().ifBlank { outfitFallback },
                )
            } else {
                null
            }
        }

        LauncherShortcutActions.ACTION_OPEN_FRIEND_IM -> {
            val parsedAgentId = parseIdentityUuid(friendAgentId)
            if (parsedAgentId != null) {
                LauncherShortcutAction.OpenFriendIm(
                    agentId = parsedAgentId,
                    friendName = friendName?.trim().orEmpty().ifBlank { residentFallback },
                )
            } else {
                null
            }
        }

        LauncherShortcutActions.ACTION_OPEN_FRIEND_PROFILE -> {
            val parsedAgentId = parseIdentityUuid(friendAgentId)
            if (parsedAgentId != null) {
                LauncherShortcutAction.OpenFriendProfile(
                    agentId = parsedAgentId,
                    friendName = friendName?.trim().orEmpty().ifBlank { residentFallback },
                )
            } else {
                null
            }
        }

        LauncherShortcutActions.ACTION_RUN_ROUTINE -> {
            val cleanRoutineId = routineId?.trim().orEmpty()
            if (PairingPayloadCodec.isValidRoutineId(cleanRoutineId)) {
                LauncherShortcutAction.RunRoutine(
                    routineId = cleanRoutineId,
                    routineName = routineName?.trim().orEmpty().ifBlank { cleanRoutineId },
                    viaVoiceAssistant = triggerSource?.trim() == LauncherShortcutActions.TRIGGER_SOURCE_VOICE_ASSISTANT,
                )
            } else {
                null
            }
        }

        else -> null
    }

    private fun parseOpenAppFeature(rawFeature: String?): LauncherShortcutAction? {
        val normalized = rawFeature?.trim()?.lowercase(Locale.ROOT)?.replace(Regex("\\s+"), " ").orEmpty()
        if (normalized.isEmpty() || normalized.any { it.isISOControl() }) return null
        return when (normalized) {
            "teleport home", "go home", "home" -> LauncherShortcutAction.TeleportHome

            "mute voice", "unmute voice", "toggle voice mute", "mute mic", "mute microphone", "mute" ->
                LauncherShortcutAction.ToggleVoiceMute

            "online friends", "open online friends", "friends", "who is online" ->
                LauncherShortcutAction.OpenOnlineFriends

            "upload texture", "upload" -> LauncherShortcutAction.UploadTexture

            else -> null
        }
    }

    private fun parseGetThing(rawThingName: String?): LauncherShortcutAction? {
        val clean = rawThingName?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        if (clean.isEmpty() || clean.length > MAX_THING_QUERY_CHARS || clean.any { it.isISOControl() }) {
            return null
        }
        return LauncherShortcutAction.GetThing(clean)
    }

    fun parseFromIntent(intent: Intent?, context: Context? = null): LauncherShortcutAction? {
        if (intent == null) return null
        val hasX = intent.hasExtra(LauncherShortcutActions.EXTRA_LANDMARK_X)
        val hasY = intent.hasExtra(LauncherShortcutActions.EXTRA_LANDMARK_Y)
        val hasZ = intent.hasExtra(LauncherShortcutActions.EXTRA_LANDMARK_Z)
        return parseShortcutAction(
            action = intent.action,
            gridKey = intent.getStringExtra(LauncherShortcutActions.EXTRA_GRID_KEY),
            residentName = intent.getStringExtra(LauncherShortcutActions.EXTRA_RESIDENT_NAME),
            landmarkAssetId = intent.getStringExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID),
            landmarkName = intent.getStringExtra(LauncherShortcutActions.EXTRA_LANDMARK_NAME),
            landmarkRegionName = intent.getStringExtra(LauncherShortcutActions.EXTRA_LANDMARK_REGION_NAME),
            landmarkX = if (hasX) intent.getIntExtra(LauncherShortcutActions.EXTRA_LANDMARK_X, 128) else null,
            landmarkY = if (hasY) intent.getIntExtra(LauncherShortcutActions.EXTRA_LANDMARK_Y, 128) else null,
            landmarkZ = if (hasZ) intent.getIntExtra(LauncherShortcutActions.EXTRA_LANDMARK_Z, 25) else null,
            outfitFolderId = intent.getStringExtra(LauncherShortcutActions.EXTRA_OUTFIT_FOLDER_ID),
            outfitName = intent.getStringExtra(LauncherShortcutActions.EXTRA_OUTFIT_NAME),
            friendAgentId = intent.getStringExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID),
            friendName = intent.getStringExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME),
            routineId = intent.getStringExtra(LauncherShortcutActions.EXTRA_ROUTINE_ID),
            routineName = intent.getStringExtra(LauncherShortcutActions.EXTRA_ROUTINE_NAME),
            feature = intent.getStringExtra(LauncherShortcutActions.EXTRA_FEATURE),
            thingName = intent.getStringExtra(LauncherShortcutActions.EXTRA_THING_NAME),
            triggerSource = intent.getStringExtra(LauncherShortcutActions.EXTRA_TRIGGER_SOURCE),
            landmarkFallback = resolveHostFallback(context, ViewerHostStringKey.SHORTCUT_FALLBACK_FAVORITE_LANDMARK),
            outfitFallback = resolveHostFallback(context, ViewerHostStringKey.OFFLINE_HUB_INVENTORY_TYPE_OUTFIT),
            residentFallback = resolveHostFallback(context, ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT),
        )
    }

    private fun resolveHostFallback(
        context: Context?,
        key: ViewerHostStringKey,
    ): String = context?.let { ViewerHostBridge.getString(it, key) } ?: key.fallbackText

    fun clearFromIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            LauncherShortcutActions.ACTION_TELEPORT_HOME,
            LauncherShortcutActions.ACTION_UPLOAD_TEXTURE,
            LauncherShortcutActions.ACTION_TOGGLE_VOICE_MUTE,
            LauncherShortcutActions.ACTION_OPEN_ONLINE_FRIENDS,
            LauncherShortcutActions.ACTION_OPEN_APP_FEATURE,
            LauncherShortcutActions.ACTION_GET_THING,
            LauncherShortcutActions.ACTION_SWITCH_ACCOUNT,
            LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
            LauncherShortcutActions.ACTION_EQUIP_OUTFIT,
            LauncherShortcutActions.ACTION_OPEN_FRIEND_IM,
            LauncherShortcutActions.ACTION_OPEN_FRIEND_PROFILE,
            LauncherShortcutActions.ACTION_RUN_ROUTINE,
            -> {
                intent.action = null
                intent.removeExtra(LauncherShortcutActions.EXTRA_GRID_KEY)
                intent.removeExtra(LauncherShortcutActions.EXTRA_RESIDENT_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID)
                intent.removeExtra(LauncherShortcutActions.EXTRA_LANDMARK_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_LANDMARK_REGION_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_LANDMARK_X)
                intent.removeExtra(LauncherShortcutActions.EXTRA_LANDMARK_Y)
                intent.removeExtra(LauncherShortcutActions.EXTRA_LANDMARK_Z)
                intent.removeExtra(LauncherShortcutActions.EXTRA_OUTFIT_FOLDER_ID)
                intent.removeExtra(LauncherShortcutActions.EXTRA_OUTFIT_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID)
                intent.removeExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_ROUTINE_ID)
                intent.removeExtra(LauncherShortcutActions.EXTRA_ROUTINE_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_FEATURE)
                intent.removeExtra(LauncherShortcutActions.EXTRA_THING_NAME)
                intent.removeExtra(LauncherShortcutActions.EXTRA_TRIGGER_SOURCE)
            }
        }
    }

    fun pinnedRoutineShortcutId(routineId: String): String = "${LauncherShortcutActions.ID_PINNED_ROUTINE_PREFIX}${routineId.trim()}"

    fun planPinnedRoutineShortcut(
        routine: QuickRoutine,
        formatLongLabel: (routineName: String) -> String = { name -> "Run routine: $name" },
        displayNameOverride: String? = null,
    ): DynamicShortcutSpec? {
        val cleanId = routine.id.trim()
        if (!PairingPayloadCodec.isValidRoutineId(cleanId)) return null
        val displayName = displayNameOverride?.trim().orEmpty().ifBlank { routine.name.trim() }.ifBlank { cleanId }
        return DynamicShortcutSpec(
            id = pinnedRoutineShortcutId(cleanId),
            shortLabel = truncateLabel(displayName, MAX_SHORT_LABEL_CHARS),
            longLabel = truncateLabel(formatLongLabel(displayName), MAX_LONG_LABEL_CHARS),
            action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
            rank = 0,
            extras = mapOf(
                LauncherShortcutActions.EXTRA_ROUTINE_ID to cleanId,
                LauncherShortcutActions.EXTRA_ROUTINE_NAME to displayName,
            ),
            iconKind = ShortcutIconKind.ROUTINE,
            capabilityBindings = listOf(
                ShortcutCapabilityBinding(
                    capability = LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE,
                    parameter = LauncherShortcutActions.PARAM_FEATURE,
                    values = listOf(displayName, "Run $displayName").distinct(),
                ),
            ),
        )
    }

    /**
     * Rebuilds localized labels for an existing managed dynamic shortcut
     * ([LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT],
     * [LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK]) or pinned routine shortcut
     * ([LauncherShortcutActions.ID_PINNED_ROUTINE_PREFIX]) from its stored intent extras.
     *
     * Returns `null` for unmanaged shortcuts (such as conversation shortcuts) or malformed extras.
     */
    fun planRefreshedLocalizedShortcut(
        shortcutId: String,
        action: String?,
        extras: Map<String, String>,
        rank: Int = 0,
        savedAccounts: List<SavedAccountProfile> = emptyList(),
        formatSwitchAccountLongLabel: (resident: String, gridLabel: String) -> String =
            { resident, gridLabel -> "Switch to $resident ($gridLabel)" },
        formatTeleportLandmarkLongLabel: (landmarkName: String) -> String =
            { landmarkName -> "Teleport to $landmarkName" },
        resolveRoutineDisplayName: (routineId: String, fallbackName: String) -> String =
            { _, fallbackName -> fallbackName },
        formatRunRoutineLongLabel: (routineName: String) -> String =
            { routineName -> "Run routine: $routineName" },
    ): DynamicShortcutSpec? = when {
        shortcutId == LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT -> {
            if (action != LauncherShortcutActions.ACTION_SWITCH_ACCOUNT) {
                null
            } else {
                val gridKey = extras[LauncherShortcutActions.EXTRA_GRID_KEY]?.trim().orEmpty()
                val resident = extras[LauncherShortcutActions.EXTRA_RESIDENT_NAME]?.trim().orEmpty()
                if (gridKey.isEmpty() || resident.isEmpty()) {
                    null
                } else {
                    val targetIdentity = SavedAccountProfile(gridKey, gridKey, resident).normalizedIdentity()
                    val matchedGridLabel = savedAccounts
                        .firstOrNull { it.normalizedIdentity() == targetIdentity }
                        ?.gridLabel
                        ?.trim()
                        .orEmpty()
                    val gridLabel = matchedGridLabel.ifBlank { gridKey }
                    DynamicShortcutSpec(
                        id = LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
                        shortLabel = truncateLabel(resident, MAX_SHORT_LABEL_CHARS),
                        longLabel = truncateLabel(formatSwitchAccountLongLabel(resident, gridLabel), MAX_LONG_LABEL_CHARS),
                        action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT,
                        rank = rank,
                        extras = mapOf(
                            LauncherShortcutActions.EXTRA_GRID_KEY to gridKey,
                            LauncherShortcutActions.EXTRA_RESIDENT_NAME to resident,
                        ),
                        iconKind = ShortcutIconKind.ACCOUNT,
                    )
                }
            }
        }

        shortcutId == LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK -> {
            if (action != LauncherShortcutActions.ACTION_TELEPORT_LANDMARK) {
                null
            } else {
                val assetId = parseIdentityUuid(extras[LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID])
                val landmarkName = extras[LauncherShortcutActions.EXTRA_LANDMARK_NAME]?.trim().orEmpty()
                if (assetId == null || landmarkName.isEmpty()) {
                    null
                } else {
                    DynamicShortcutSpec(
                        id = LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
                        shortLabel = truncateLabel(landmarkName, MAX_SHORT_LABEL_CHARS),
                        longLabel = truncateLabel(formatTeleportLandmarkLongLabel(landmarkName), MAX_LONG_LABEL_CHARS),
                        action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                        rank = rank,
                        extras = mapOf(
                            LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID to assetId.toString(),
                            LauncherShortcutActions.EXTRA_LANDMARK_NAME to landmarkName,
                        ),
                        iconKind = ShortcutIconKind.LANDMARK,
                    )
                }
            }
        }

        shortcutId.startsWith(LauncherShortcutActions.ID_PINNED_ROUTINE_PREFIX) -> {
            if (action != LauncherShortcutActions.ACTION_RUN_ROUTINE) {
                null
            } else {
                val routineId = extras[LauncherShortcutActions.EXTRA_ROUTINE_ID]
                    ?.trim()
                    .orEmpty()
                    .ifBlank { shortcutId.removePrefix(LauncherShortcutActions.ID_PINNED_ROUTINE_PREFIX).trim() }
                if (!PairingPayloadCodec.isValidRoutineId(routineId) || pinnedRoutineShortcutId(routineId) != shortcutId) {
                    null
                } else {
                    val fallbackName = extras[LauncherShortcutActions.EXTRA_ROUTINE_NAME]
                        ?.trim()
                        .orEmpty()
                        .ifBlank { routineId }
                    val displayName = resolveRoutineDisplayName(routineId, fallbackName)
                        .trim()
                        .ifBlank { fallbackName }
                    DynamicShortcutSpec(
                        id = shortcutId,
                        shortLabel = truncateLabel(displayName, MAX_SHORT_LABEL_CHARS),
                        longLabel = truncateLabel(formatRunRoutineLongLabel(displayName), MAX_LONG_LABEL_CHARS),
                        action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
                        rank = rank,
                        extras = mapOf(
                            LauncherShortcutActions.EXTRA_ROUTINE_ID to routineId,
                            LauncherShortcutActions.EXTRA_ROUTINE_NAME to displayName,
                        ),
                        iconKind = ShortcutIconKind.ROUTINE,
                    )
                }
            }
        }

        else -> null
    }

    fun buildRunRoutineIntent(
        context: Context,
        routineId: String,
        routineName: String,
    ): Intent = ViewerHostBridge.launcherShortcutActivityIntent(context).apply {
        action = LauncherShortcutActions.ACTION_RUN_ROUTINE
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LauncherShortcutActions.EXTRA_ROUTINE_ID, routineId.trim())
        putExtra(LauncherShortcutActions.EXTRA_ROUTINE_NAME, routineName.trim())
    }

    fun buildEquipOutfitIntent(
        context: Context,
        folderId: UUID,
        outfitName: String,
    ): Intent = ViewerHostBridge.launcherShortcutActivityIntent(context).apply {
        action = LauncherShortcutActions.ACTION_EQUIP_OUTFIT
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LauncherShortcutActions.EXTRA_OUTFIT_FOLDER_ID, folderId.toString())
        putExtra(LauncherShortcutActions.EXTRA_OUTFIT_NAME, outfitName.trim())
    }

    fun buildOpenFriendImIntent(
        context: Context,
        agentId: UUID,
        friendName: String,
    ): Intent = ViewerHostBridge.launcherShortcutActivityIntent(context).apply {
        action = LauncherShortcutActions.ACTION_OPEN_FRIEND_IM
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID, agentId.toString())
        putExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME, friendName.trim())
    }

    fun buildOpenFriendProfileIntent(
        context: Context,
        agentId: UUID,
        friendName: String,
    ): Intent = ViewerHostBridge.launcherShortcutActivityIntent(context).apply {
        action = LauncherShortcutActions.ACTION_OPEN_FRIEND_PROFILE
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID, agentId.toString())
        putExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME, friendName.trim())
    }

    fun buildTeleportLocationIntent(
        context: Context,
        regionName: String,
        x: Int,
        y: Int,
        z: Int,
        landmarkName: String,
    ): Intent = ViewerHostBridge.launcherShortcutActivityIntent(context).apply {
        action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LauncherShortcutActions.EXTRA_LANDMARK_REGION_NAME, regionName.trim())
        putExtra(LauncherShortcutActions.EXTRA_LANDMARK_X, x)
        putExtra(LauncherShortcutActions.EXTRA_LANDMARK_Y, y)
        putExtra(LauncherShortcutActions.EXTRA_LANDMARK_Z, z)
        putExtra(LauncherShortcutActions.EXTRA_LANDMARK_NAME, landmarkName.trim())
    }

    private fun truncateLabel(raw: String, maxChars: Int): String {
        val clean = raw.trim()
        return if (clean.length <= maxChars) clean else clean.take(maxChars - 1).trimEnd() + "…"
    }
}

/**
 * Publishes up to two dynamic Android launcher shortcuts via [ShortcutManagerCompat] whenever
 * `ViewerHost.savedAccounts` or `host.session.favoriteLandmarks` change.
 */
object LauncherShortcutPublisher {
    val MANAGED_DYNAMIC_SHORTCUT_IDS: Set<String> = setOf(
        LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
        LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
    )

    fun <T> applyManagedDynamicShortcutUpdate(
        desiredIds: Set<String>,
        shortcuts: List<T>,
        removeDynamicShortcuts: (List<String>) -> Unit,
        pushDynamicShortcut: (T) -> Unit,
    ) {
        val idsToRemove = MANAGED_DYNAMIC_SHORTCUT_IDS.filter { it !in desiredIds }
        if (idsToRemove.isNotEmpty()) {
            removeDynamicShortcuts(idsToRemove)
        }
        for (shortcut in shortcuts) {
            pushDynamicShortcut(shortcut)
        }
    }

    fun publish(
        context: Context,
        savedAccounts: List<SavedAccountProfile>,
        favoriteLandmarks: List<InventoryItem>,
    ) {
        val launcherCap = runCatching {
            ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
        }.getOrDefault(LauncherShortcutPlanner.MAX_TOTAL_SHORTCUTS)
        val effectiveCap = if (launcherCap > 0) launcherCap else LauncherShortcutPlanner.MAX_TOTAL_SHORTCUTS
        val localized = LocalizedContextProvider.wrap(context)
        val specs = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = savedAccounts,
            favoriteLandmarks = favoriteLandmarks,
            maxTotalShortcuts = effectiveCap,
            formatSwitchAccountLongLabel = { resident, gridLabel ->
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_SWITCH_ACCOUNT_LONG), resident, gridLabel)
            },
            formatTeleportLandmarkLongLabel = { landmarkName ->
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_TELEPORT_LANDMARK_LONG), landmarkName)
            },
        )
        val shortcuts = specs.map { spec -> buildShortcutInfo(context, spec) }
        applyManagedDynamicShortcutUpdate(
            desiredIds = specs.mapTo(LinkedHashSet()) { it.id },
            shortcuts = shortcuts,
            removeDynamicShortcuts = { ids -> ShortcutManagerCompat.removeDynamicShortcuts(context, ids) },
            pushDynamicShortcut = { item ->
                val _ = ShortcutManagerCompat.pushDynamicShortcut(context, item)
            },
        )
    }

    internal fun withManagedIcon(
        context: Context,
        shortcut: ShortcutInfoCompat,
    ): ShortcutInfoCompat {
        val iconRes = when (shortcut.id) {
            LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT ->
                ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_ACCOUNT)

            LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK ->
                ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_LANDMARK)

            else -> return shortcut
        }
        val intent = shortcut.intents.lastOrNull() ?: return shortcut
        val builder = ShortcutInfoCompat.Builder(context, shortcut.id)
            .setShortLabel(shortcut.shortLabel)
            .setRank(shortcut.rank)
            .setIcon(IconCompat.createWithResource(context, iconRes))
            .setIntent(intent)
        shortcut.longLabel?.let { builder.setLongLabel(it) }
        return builder.build()
    }

    /**
     * Re-localizes existing managed dynamic shortcuts and/or pinned routine shortcuts from
     * [ShortcutManagerCompat] without requiring `ViewerHost` to be initialized.
     */
    fun refreshLocalizedLabels(
        context: Context,
        includeDynamic: Boolean = true,
        includePinned: Boolean = true,
    ) {
        var matchFlags = 0
        if (includeDynamic) matchFlags = matchFlags or ShortcutManagerCompat.FLAG_MATCH_DYNAMIC
        if (includePinned) matchFlags = matchFlags or ShortcutManagerCompat.FLAG_MATCH_PINNED
        if (matchFlags == 0) return

        val existing = runCatching {
            ShortcutManagerCompat.getShortcuts(context, matchFlags)
        }.getOrNull().orEmpty()
        if (existing.isEmpty()) return

        val candidates = existing
            .distinctBy { it.id }
            .filter { shortcut ->
                val isManagedDynamic = shortcut.id in MANAGED_DYNAMIC_SHORTCUT_IDS
                val isPinnedRoutine = shortcut.id.startsWith(LauncherShortcutActions.ID_PINNED_ROUTINE_PREFIX)
                (includeDynamic && isManagedDynamic) || (includePinned && isPinnedRoutine)
            }
        if (candidates.isEmpty()) return

        val appContext = context.applicationContext ?: context
        val savedAccounts = if (candidates.any { it.id == LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT }) {
            runCatching { Prefs(appContext).loadSavedAccounts() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val localized = LocalizedContextProvider.wrap(context)
        val updated = candidates.mapNotNull { shortcut ->
            val intent = shortcut.intents.lastOrNull() ?: return@mapNotNull null
            val extras = extractManagedShortcutExtras(intent)
            val spec = LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
                shortcutId = shortcut.id,
                action = intent.action,
                extras = extras,
                rank = shortcut.rank,
                savedAccounts = savedAccounts,
                formatSwitchAccountLongLabel = { resident, gridLabel ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_SWITCH_ACCOUNT_LONG),
                        resident,
                        gridLabel,
                    )
                },
                formatTeleportLandmarkLongLabel = { landmarkName ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_TELEPORT_LANDMARK_LONG),
                        landmarkName,
                    )
                },
                resolveRoutineDisplayName = { routineId, fallbackName ->
                    LocalizedQuickRoutines.localizedName(localized, routineId, fallbackName)
                },
                formatRunRoutineLongLabel = { routineName ->
                    localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_RUN_ROUTINE_LONG),
                        routineName,
                    )
                },
            ) ?: return@mapNotNull null
            buildShortcutInfo(context, spec)
        }
        if (updated.isEmpty()) return

        val _ = runCatching {
            val _ = ShortcutManagerCompat.updateShortcuts(context, updated)
        }
    }

    /**
     * Pushes Assistant-only capability-bound dynamic shortcuts (Mute Voice, Online Friends,
     * eligible Quick Routines, and additional favorite landmarks) via
     * [ShortcutManagerCompat.pushDynamicShortcut] while preserving launcher slots 0..1.
     *
     * When [syncEnabled] is `false`, removes previously pushed `assistant_*` shortcuts instead.
     */
    fun publishAssistantShortcuts(
        context: Context,
        favoriteLandmarks: List<InventoryItem>,
        routines: List<QuickRoutine>,
        syncEnabled: Boolean,
        clockMs: () -> Long = { System.currentTimeMillis() },
    ): VoiceShortcutsSyncSummary {
        val existingAssistantIds = runCatching {
            ShortcutManagerCompat.getDynamicShortcuts(context)
                .map { it.id }
                .filter { it.startsWith(LauncherShortcutActions.ID_ASSISTANT_PREFIX) }
        }.getOrDefault(emptyList())

        if (!syncEnabled) {
            if (existingAssistantIds.isNotEmpty()) {
                val _ = runCatching {
                    ShortcutManagerCompat.removeDynamicShortcuts(context, existingAssistantIds)
                    ShortcutManagerCompat.removeLongLivedShortcuts(context, existingAssistantIds)
                }
            }
            return VoiceShortcutsSyncSummary(
                staticCount = LauncherShortcutPlanner.CORE_VOICE_COMMAND_COUNT,
                dynamicCount = 0,
                syncedRoutineIds = emptyList(),
                syncedLandmarkNames = emptyList(),
                lastSyncedAtMs = clockMs(),
            )
        }

        val localized = LocalizedContextProvider.wrap(context)
        val specs = LauncherShortcutPlanner.planAssistantShortcuts(
            favoriteLandmarks = favoriteLandmarks,
            routines = routines,
            muteVoiceShortLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_MUTE_VOICE_SHORT)),
            muteVoiceLongLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_MUTE_VOICE_LONG)),
            onlineFriendsShortLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_ONLINE_FRIENDS_SHORT)),
            onlineFriendsLongLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_ONLINE_FRIENDS_LONG)),
            resolveRoutineDisplayName = { routine -> LocalizedQuickRoutines.localizedName(localized, routine) },
            formatRunRoutineLongLabel = { routineName ->
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_RUN_ROUTINE_LONG), routineName)
            },
            formatTeleportLandmarkLongLabel = { landmarkName ->
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_TELEPORT_LANDMARK_LONG), landmarkName)
            },
        )
        val desiredIds = specs.mapTo(LinkedHashSet()) { it.id }
        val staleIds = existingAssistantIds.filter { it !in desiredIds }
        if (staleIds.isNotEmpty()) {
            val _ = runCatching {
                ShortcutManagerCompat.removeDynamicShortcuts(context, staleIds)
                ShortcutManagerCompat.removeLongLivedShortcuts(context, staleIds)
            }
        }
        for (spec in specs) {
            val shortcutInfo = buildShortcutInfo(context, spec)
            val _ = runCatching {
                val _ = ShortcutManagerCompat.pushDynamicShortcut(context, shortcutInfo)
            }
        }

        val syncedRoutineIds = specs
            .filter { it.id.startsWith(LauncherShortcutActions.ID_ASSISTANT_ROUTINE_PREFIX) }
            .mapNotNull { it.extras[LauncherShortcutActions.EXTRA_ROUTINE_ID] }
        val syncedLandmarkNames = favoriteLandmarks
            .asSequence()
            .filter { item -> item.name.isNotBlank() && item.assetId != null && (item.assetId!!.mostSignificantBits != 0L || item.assetId!!.leastSignificantBits != 0L) }
            .distinctBy { it.assetId!! }
            .take(LauncherShortcutPlanner.MAX_ASSISTANT_LANDMARKS)
            .map { it.name.trim() }
            .toList()

        return VoiceShortcutsSyncSummary(
            staticCount = LauncherShortcutPlanner.CORE_VOICE_COMMAND_COUNT,
            dynamicCount = syncedRoutineIds.size + syncedLandmarkNames.size,
            syncedRoutineIds = syncedRoutineIds,
            syncedLandmarkNames = syncedLandmarkNames,
            lastSyncedAtMs = clockMs(),
        )
    }

    internal fun buildShortcutInfo(
        context: Context,
        spec: DynamicShortcutSpec,
    ): ShortcutInfoCompat {
        val launchIntent = ViewerHostBridge.launcherShortcutActivityIntent(context).apply {
            action = spec.action
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            for ((key, value) in spec.extras) {
                putExtra(key, value)
            }
        }
        val iconRes = when (spec.iconKind) {
            ShortcutIconKind.ACCOUNT -> ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_ACCOUNT)
            ShortcutIconKind.LANDMARK -> ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_LANDMARK)
            ShortcutIconKind.ROUTINE -> ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_ROUTINE)
            ShortcutIconKind.VOICE_MUTE -> ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_MIC_OFF)
            ShortcutIconKind.ONLINE_FRIENDS -> ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_FRIENDS)
        }
        val builder = ShortcutInfoCompat.Builder(context, spec.id)
            .setShortLabel(spec.shortLabel)
            .setLongLabel(spec.longLabel)
            .setRank(spec.rank)
            .setIcon(IconCompat.createWithResource(context, iconRes))
            .setIntent(launchIntent)
        applyCapabilityBindings(builder, spec.capabilityBindings)
        return builder.build()
    }

    // App Actions capability bindings remain required on Android 10-15 via core-google-shortcuts
    // alongside LinkpointAppFunctionService on Android 16+.
    @Suppress("DEPRECATION")
    private fun applyCapabilityBindings(
        builder: ShortcutInfoCompat.Builder,
        bindings: List<ShortcutCapabilityBinding>,
    ) {
        for (binding in bindings) {
            val _ = builder.addCapabilityBinding(
                binding.capability,
                binding.parameter,
                binding.values,
            )
        }
    }

    private fun extractManagedShortcutExtras(intent: Intent): Map<String, String> = buildMap {
        val keys = listOf(
            LauncherShortcutActions.EXTRA_GRID_KEY,
            LauncherShortcutActions.EXTRA_RESIDENT_NAME,
            LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID,
            LauncherShortcutActions.EXTRA_LANDMARK_NAME,
            LauncherShortcutActions.EXTRA_ROUTINE_ID,
            LauncherShortcutActions.EXTRA_ROUTINE_NAME,
        )
        for (key in keys) {
            intent.getStringExtra(key)?.let { value -> put(key, value) }
        }
    }

    fun isPinShortcutSupported(context: Context): Boolean = runCatching {
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)
    }.getOrDefault(false)

    fun requestPinRoutineShortcut(
        context: Context,
        routine: QuickRoutine,
    ): Boolean {
        if (!isPinShortcutSupported(context)) return false
        val localized = LocalizedContextProvider.wrap(context)
        val localizedRoutineName = LocalizedQuickRoutines.localizedName(localized, routine)
        val spec = LauncherShortcutPlanner.planPinnedRoutineShortcut(
            routine = routine,
            displayNameOverride = localizedRoutineName,
            formatLongLabel = { routineName ->
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHORTCUT_RUN_ROUTINE_LONG), routineName)
            },
        ) ?: return false
        val launchIntent = LauncherShortcutPlanner.buildRunRoutineIntent(
            context = context,
            routineId = routine.id,
            routineName = localizedRoutineName,
        )
        val builder = ShortcutInfoCompat.Builder(context, spec.id)
            .setShortLabel(spec.shortLabel)
            .setLongLabel(spec.longLabel)
            .setIcon(IconCompat.createWithResource(context, ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_SHORTCUT_ROUTINE)))
            .setIntent(launchIntent)
        applyCapabilityBindings(builder, spec.capabilityBindings)
        val shortcutInfo = builder.build()
        val appContext = context.applicationContext ?: context
        if (runCatching { Prefs(appContext).voiceShortcutsSyncEnabled }.getOrDefault(false) &&
            routine.steps.all { step -> QuickRoutineRunner.isToolAllowedInRoutine(step.toolName) }
        ) {
            val assistantSpec = spec.copy(
                id = LauncherShortcutPlanner.assistantRoutineShortcutId(routine.id),
                rank = LauncherShortcutPlanner.RANK_ASSISTANT_BASE,
                extras = spec.extras + (
                    LauncherShortcutActions.EXTRA_TRIGGER_SOURCE to
                        LauncherShortcutActions.TRIGGER_SOURCE_VOICE_ASSISTANT
                    ),
            )
            val _ = runCatching {
                val _ = ShortcutManagerCompat.pushDynamicShortcut(context, buildShortcutInfo(context, assistantSpec))
            }
        }
        return runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
        }.getOrDefault(false)
    }

    fun reportUsed(
        context: Context,
        action: LauncherShortcutAction,
    ) {
        val shortcutId = when (action) {
            LauncherShortcutAction.TeleportHome -> LauncherShortcutActions.ID_STATIC_TELEPORT_HOME

            LauncherShortcutAction.UploadTexture -> LauncherShortcutActions.ID_STATIC_UPLOAD_TEXTURE

            LauncherShortcutAction.ToggleVoiceMute -> LauncherShortcutActions.ID_ASSISTANT_MUTE_VOICE

            LauncherShortcutAction.OpenOnlineFriends -> LauncherShortcutActions.ID_ASSISTANT_ONLINE_FRIENDS

            is LauncherShortcutAction.SwitchAccount -> LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT

            is LauncherShortcutAction.TeleportLandmark -> LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK

            is LauncherShortcutAction.RunRoutine -> if (action.viaVoiceAssistant) {
                LauncherShortcutPlanner.assistantRoutineShortcutId(action.routineId)
            } else {
                LauncherShortcutPlanner.pinnedRoutineShortcutId(action.routineId)
            }

            is LauncherShortcutAction.GetThing,
            is LauncherShortcutAction.TeleportLocation,
            is LauncherShortcutAction.EquipOutfit,
            is LauncherShortcutAction.OpenFriendIm,
            is LauncherShortcutAction.OpenFriendProfile,
            -> return
        }
        val _ = runCatching {
            ShortcutManagerCompat.reportShortcutUsed(context, shortcutId)
        }
    }
}
