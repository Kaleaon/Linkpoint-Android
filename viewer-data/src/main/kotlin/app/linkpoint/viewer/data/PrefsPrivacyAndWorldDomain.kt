package app.linkpoint.viewer.data

import app.linkpoint.core.parcel.BanLineMode
import java.util.UUID

interface PrefsPrivacyAndWorldDomain : PrefsGridScope {
    /** Show projected in-world `llSetText` object hover text labels over the 3D viewport. */
    var showHoverText: Boolean

    /** Show projected nearby avatar nameplates over the 3D viewport (still gated by RLVa `shownames`). */
    var showAvatarNameplates: Boolean

    /** Show fading in-world overhead chat bubbles above speaking avatars (separate from Android OS IM notification bubbles). */
    var showChatBubbles: Boolean

    /** Opacity (`0.40f..1.00f`) of translucent in-world overhead chat bubbles. */
    var chatBubbleOpacity: Float

    /** Display duration in seconds (`5`, `12`, or `20`) before an in-world overhead chat bubble fades out. */
    var chatBubbleFadeSeconds: Int

    /** Also show in-world overhead chat bubbles above speaking scripted objects when overhead chat bubbles are enabled. */
    var showObjectChatBubbles: Boolean

    /** Render 3D and minimap parcel property boundary lines (`ParcelOverlay` west/south flags). */
    var showPropertyLines: Boolean

    /** Tint 3D terrain and minimap parcels by land ownership category. */
    var showLandOwners: Boolean

    /** Visibility mode for 40m 3D parcel ban-line fences (`hide`, `collision`, `proximity`). */
    var banLineMode: BanLineMode

    /** Persisted manual toggle for the unified Privacy Shield (recording auto-activation is never persisted). */
    var privacyShieldManualEnabled: Boolean

    /** Persisted toggle for Pocket 3D-Off mode (unmounts 3D viewport and pauses scene downloads). */
    var pocketModeEnabled: Boolean

    /** Broadcast a neutral forward `(2.5, 0.0, 0.0)` LookAt target instead of live camera focus. */
    var hideLookAtFromOthers: Boolean

    /** Suppress all outgoing `ViewerEffect` `EffectLookAt` packets. */
    var dontSendAnyLookAt: Boolean

    /** Project nearby avatar LookAt targets as color-coded 2D crosshairs over the 3D viewport. */
    var showLookAtCrosshairs: Boolean

    /** Show resident names under projected LookAt crosshairs (gated by Privacy Shield and RLVa). */
    var showLookAtNames: Boolean

    /** Hide the resident's own LookAt crosshair reticle. */
    var hideOwnLookAtCrosshair: Boolean

    /** Draw faint dashed sightlines from source avatars to their projected LookAt crosshairs. */
    var showLookAtLines: Boolean

    /** Suppress outgoing `ViewerEffect` `EffectPointAt` selection target hints (`PrivatePointAtTarget`). */
    var privatePointAtTarget: Boolean

    /** Render projected selection beams when editing or grabbing objects (`ShowSelectionBeam`). */
    var showSelectionBeam: Boolean

    /** Privacy toggle controlling Android AppSearch indexing of landmarks, friends, and outfits. */
    var systemSearchIndexingEnabled: Boolean

    /** Whether dynamic landmarks and eligible Quick Routines are synced to Google Assistant. */
    var voiceShortcutsSyncEnabled: Boolean

    /** Whether voice-triggered Quick Routines open a confirmation dialog before running. */
    var voiceShortcutsConfirmRoutines: Boolean

    /**
     * Privacy toggle controlling whether allowlisted non-secret viewer settings are staged for
     * Android Auto Backup and Device-to-Device Transfer. Manual SAF export/restore is unaffected.
     */
    var autoBackupSettingsEnabled: Boolean

    /** World Map overlay: show people dots (nearby avatars & remote AGENT_LOCATIONS, default on). */
    var worldMapShowPeople: Boolean

    /** World Map overlay: show Infohubs and Telehubs (default on). */
    var worldMapShowInfohubs: Boolean

    /** World Map overlay: show Land for Sale parcels (default on). */
    var worldMapShowLandForSale: Boolean

    /** World Map overlay: show General (PG) Events (default on). */
    var worldMapShowGeneralEvents: Boolean

    /** World Map overlay: show Moderate Events (default on). */
    var worldMapShowModerateEvents: Boolean

    /** World Map overlay: show Adult Events (default off until resident opts in). */
    var worldMapShowAdultEvents: Boolean

    /** World Map overlay: show Photo Memories pins from the local snapshot journal (default on). */
    var worldMapShowPhotoMemories: Boolean

    var miniMapVisible: Boolean
    var miniMapAutoCenter: Boolean
    var miniMapShowChatRings: Boolean
    var miniMapShowWhisperRing: Boolean
    var miniMapShowChatRing: Boolean
    var miniMapShowShoutRing: Boolean
    var miniMapShowObjects: Boolean
    var miniMapShowPropertyLines: Boolean
    var miniMapShowParcelsForSale: Boolean

    var lovenseEnabled: Boolean
    var lovenseHost: String
    var lovenseHttpPort: Int
    var lovenseHttpsPort: Int
    var lovenseUseHttps: Boolean
    var lovenseIntensityCap: Int
    fun loadLovenseTrustedOwners(gridScope: String = activeGridCacheKey): Set<UUID>
    fun saveLovenseTrustedOwners(owners: Set<UUID>, gridScope: String = activeGridCacheKey)
    fun loadLovenseConfig(gridScope: String = activeGridCacheKey): app.linkpoint.core.tools.LovenseConfig

    /** Enable Firestorm/Linkpoint LSL Client Bridge auto-connect (default true). */
    var lslBridgeEnabled: Boolean

    /** Enable high-altitude Flight Assist boost above 200m up to 4096m (default false). */
    var lslBridgeFlightAssistEnabled: Boolean

    /** Enable anti-push MoveLock anchoring over the LSL bridge (default false). */
    var lslBridgeMoveLockEnabled: Boolean

    /** Temporarily release MoveLock while intentional directional movement occurs (default true). */
    var lslBridgeMoveLockAutoRelease: Boolean

    fun loadLslBridgeConfig(): app.linkpoint.core.tools.LslBridgeConfig

    var mcpEnabled: Boolean
    var mcpAppFunctionsEnabled: Boolean
    var externalRoutineIntentEnabled: Boolean
    val externalRoutineTriggerToken: String
    fun rotateExternalRoutineTriggerToken(): String
    var mcpLanEnabled: Boolean
    var mcpAccessScope: app.linkpoint.core.mcp.McpAccessScope
    var mcpPublicEndpointUrl: String
    var mcpRelayUrl: String
    var mcpPort: Int
    var mcpApprovalTimeoutMs: Long
    val mcpBearerToken: String
    fun rotateMcpBearerToken(): String

    /**
     * Dedicated registration/session token sent in the outbound `wss://` relay WebSocket handshake.
     * Kept strictly separate from [mcpBearerToken] so the relay server never receives the local MCP
     * client authorization secret.
     */
    val mcpRelayToken: String

    fun rotateMcpRelayToken(): String
    fun loadMcpToolPermissions(): Map<String, String>
    fun saveMcpToolPermissions(perms: Map<String, String>)
    fun loadCustomRoutines(gridScope: String = activeGridCacheKey): List<app.linkpoint.core.mcp.QuickRoutine>
    fun saveCustomRoutines(routines: List<app.linkpoint.core.mcp.QuickRoutine>, gridScope: String = activeGridCacheKey)
    fun loadAutomationRules(gridScope: String = activeGridCacheKey): List<app.linkpoint.core.mcp.AutomationRule>?
    fun saveAutomationRules(rules: List<app.linkpoint.core.mcp.AutomationRule>, gridScope: String = activeGridCacheKey)
}

internal class PrefsPrivacyAndWorldDelegate(
    private val host: PrefsStorageHost,
) : PrefsPrivacyAndWorldDomain {
    override val activeGridCacheKey: String
        get() = host.prefs.activeGridCacheKey

    override var showHoverText: Boolean
        get() = host.sp.getBoolean("show_hover_text", true)
        set(v) = host.editPrefs { putBoolean("show_hover_text", v) }

    override var showAvatarNameplates: Boolean
        get() = host.prefs.avatarNameplateMode.isEnabled
        set(v) = host.prefs.setLegacyShowAvatarNameplates(v)

    override var showChatBubbles: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SHOW_CHAT_BUBBLES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SHOW_CHAT_BUBBLES, v) }

    override var chatBubbleOpacity: Float
        get() = host.sp.getFloat(Prefs.KEY_CHAT_BUBBLE_OPACITY, Prefs.DEFAULT_CHAT_BUBBLE_OPACITY)
            .coerceIn(Prefs.MIN_CHAT_BUBBLE_OPACITY, Prefs.MAX_CHAT_BUBBLE_OPACITY)
        set(v) = host.editPrefs {
            putFloat(Prefs.KEY_CHAT_BUBBLE_OPACITY, v.coerceIn(Prefs.MIN_CHAT_BUBBLE_OPACITY, Prefs.MAX_CHAT_BUBBLE_OPACITY))
        }

    override var chatBubbleFadeSeconds: Int
        get() = Prefs.sanitizeChatBubbleFadeSeconds(
            host.sp.getInt(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, Prefs.DEFAULT_CHAT_BUBBLE_FADE_SECONDS),
        )
        set(v) = host.editPrefs {
            putInt(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, Prefs.sanitizeChatBubbleFadeSeconds(v))
        }

    override var showObjectChatBubbles: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, v) }

    override var showPropertyLines: Boolean
        get() = host.sp.getBoolean("show_property_lines", false)
        set(v) = host.editPrefs { putBoolean("show_property_lines", v) }

    override var showLandOwners: Boolean
        get() = host.sp.getBoolean("show_land_owners", false)
        set(v) = host.editPrefs { putBoolean("show_land_owners", v) }

    override var banLineMode: BanLineMode
        get() = BanLineMode.byKey(host.sp.getString("ban_line_mode", BanLineMode.HIDE.key))
        set(v) = host.editPrefs { putString("ban_line_mode", v.key) }

    override var privacyShieldManualEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, v) }

    override var pocketModeEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_POCKET_MODE_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_POCKET_MODE_ENABLED, v) }

    override var hideLookAtFromOthers: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, v) }

    override var dontSendAnyLookAt: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_DONT_SEND_ANY, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_DONT_SEND_ANY, v) }

    override var showLookAtCrosshairs: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, v) }

    override var showLookAtNames: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_NAMES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_NAMES, v) }

    override var hideOwnLookAtCrosshair: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_HIDE_OWN, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_HIDE_OWN, v) }

    override var showLookAtLines: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_LINES, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_LINES, v) }

    override var privatePointAtTarget: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_POINTAT_PRIVATE_TARGET, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_POINTAT_PRIVATE_TARGET, v) }

    override var showSelectionBeam: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SHOW_SELECTION_BEAM, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SHOW_SELECTION_BEAM, v) }

    override var systemSearchIndexingEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED, host.deviceTierDefaults.systemSearchIndexingEnabled)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED, v) }

    override var voiceShortcutsSyncEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED, v) }

    override var voiceShortcutsConfirmRoutines: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES, v) }

    override var autoBackupSettingsEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, v) }

    override var worldMapShowPeople: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, v) }

    override var worldMapShowInfohubs: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, v) }

    override var worldMapShowLandForSale: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, v) }

    override var worldMapShowGeneralEvents: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, v) }

    override var worldMapShowModerateEvents: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, v) }

    override var worldMapShowAdultEvents: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, v) }

    override var worldMapShowPhotoMemories: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, v) }

    override var miniMapVisible: Boolean
        get() = host.sp.getBoolean("minimap_visible", false)
        set(v) = host.editPrefs { putBoolean("minimap_visible", v) }

    override var miniMapAutoCenter: Boolean
        get() = host.sp.getBoolean("minimap_auto_center", true)
        set(v) = host.editPrefs { putBoolean("minimap_auto_center", v) }

    override var miniMapShowChatRings: Boolean
        get() = host.sp.getBoolean("minimap_show_chat_rings", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_chat_rings", v) }

    override var miniMapShowWhisperRing: Boolean
        get() = host.sp.getBoolean("minimap_show_whisper_ring", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_whisper_ring", v) }

    override var miniMapShowChatRing: Boolean
        get() = host.sp.getBoolean("minimap_show_chat_ring", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_chat_ring", v) }

    override var miniMapShowShoutRing: Boolean
        get() = host.sp.getBoolean("minimap_show_shout_ring", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_shout_ring", v) }

    override var miniMapShowObjects: Boolean
        get() = host.sp.getBoolean("minimap_show_objects", false)
        set(v) = host.editPrefs { putBoolean("minimap_show_objects", v) }

    override var miniMapShowPropertyLines: Boolean
        get() = host.sp.getBoolean("minimap_show_property_lines", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_property_lines", v) }

    override var miniMapShowParcelsForSale: Boolean
        get() = host.sp.getBoolean("minimap_show_parcels_for_sale", false)
        set(v) = host.editPrefs { putBoolean("minimap_show_parcels_for_sale", v) }

    override var lovenseEnabled: Boolean
        get() = host.prefs.readLovenseEnabled()
        set(v) = host.prefs.writeLovenseEnabled(v)

    override var lovenseHost: String
        get() = host.prefs.readLovenseHost()
        set(v) = host.prefs.writeLovenseHost(v)

    override var lovenseHttpPort: Int
        get() = host.prefs.readLovenseHttpPort()
        set(v) = host.prefs.writeLovenseHttpPort(v)

    override var lovenseHttpsPort: Int
        get() = host.prefs.readLovenseHttpsPort()
        set(v) = host.prefs.writeLovenseHttpsPort(v)

    override var lovenseUseHttps: Boolean
        get() = host.prefs.readLovenseUseHttps()
        set(v) = host.prefs.writeLovenseUseHttps(v)

    override var lovenseIntensityCap: Int
        get() = host.prefs.readLovenseIntensityCap()
        set(v) = host.prefs.writeLovenseIntensityCap(v)

    override fun loadLovenseTrustedOwners(gridScope: String): Set<UUID> = host.prefs.readLovenseTrustedOwners(gridScope)

    override fun saveLovenseTrustedOwners(owners: Set<UUID>, gridScope: String) = host.prefs.writeLovenseTrustedOwners(owners, gridScope)

    override fun loadLovenseConfig(gridScope: String): app.linkpoint.core.tools.LovenseConfig = host.prefs.readLovenseConfig(gridScope)

    override var lslBridgeEnabled: Boolean
        get() = host.sp.getBoolean("lsl_bridge_enabled", true)
        set(v) = host.editPrefs { putBoolean("lsl_bridge_enabled", v) }

    override var lslBridgeFlightAssistEnabled: Boolean
        get() = host.sp.getBoolean("lsl_bridge_flight_assist_enabled", false)
        set(v) = host.editPrefs { putBoolean("lsl_bridge_flight_assist_enabled", v) }

    override var lslBridgeMoveLockEnabled: Boolean
        get() = host.sp.getBoolean("lsl_bridge_movelock_enabled", false)
        set(v) = host.editPrefs { putBoolean("lsl_bridge_movelock_enabled", v) }

    override var lslBridgeMoveLockAutoRelease: Boolean
        get() = host.sp.getBoolean("lsl_bridge_movelock_auto_release", true)
        set(v) = host.editPrefs { putBoolean("lsl_bridge_movelock_auto_release", v) }

    override fun loadLslBridgeConfig(): app.linkpoint.core.tools.LslBridgeConfig = app.linkpoint.core.tools.LslBridgeConfig(
        enabled = lslBridgeEnabled,
        flightAssistEnabled = lslBridgeFlightAssistEnabled,
        moveLockEnabled = lslBridgeMoveLockEnabled,
        moveLockAutoRelease = lslBridgeMoveLockAutoRelease,
    ).normalized()

    override var mcpEnabled: Boolean
        get() = host.prefs.readMcpEnabled()
        set(v) = host.prefs.writeMcpEnabled(v)

    override var mcpAppFunctionsEnabled: Boolean
        get() = host.prefs.readMcpAppFunctionsEnabled()
        set(v) = host.prefs.writeMcpAppFunctionsEnabled(v)

    override var externalRoutineIntentEnabled: Boolean
        get() = host.prefs.readExternalRoutineIntentEnabled()
        set(v) = host.prefs.writeExternalRoutineIntentEnabled(v)

    override val externalRoutineTriggerToken: String
        get() = host.prefs.readOrGenerateExternalRoutineTriggerToken()

    override fun rotateExternalRoutineTriggerToken(): String = host.prefs.rotateExternalRoutineTriggerTokenInternal()

    override var mcpLanEnabled: Boolean
        get() = host.prefs.readMcpLanEnabled()
        set(v) = host.prefs.writeMcpLanEnabled(v)

    override var mcpAccessScope: app.linkpoint.core.mcp.McpAccessScope
        get() = host.prefs.readMcpAccessScope()
        set(v) = host.prefs.writeMcpAccessScope(v)

    override var mcpPublicEndpointUrl: String
        get() = host.prefs.readMcpPublicEndpointUrl()
        set(v) = host.prefs.writeMcpPublicEndpointUrl(v)

    override var mcpRelayUrl: String
        get() = host.prefs.readMcpRelayUrl()
        set(v) = host.prefs.writeMcpRelayUrl(v)

    override var mcpPort: Int
        get() = host.prefs.readMcpPort()
        set(v) = host.prefs.writeMcpPort(v)

    override var mcpApprovalTimeoutMs: Long
        get() = host.prefs.readMcpApprovalTimeoutMs()
        set(v) = host.prefs.writeMcpApprovalTimeoutMs(v)

    override val mcpBearerToken: String
        get() = host.prefs.readOrGenerateMcpBearerToken()

    override fun rotateMcpBearerToken(): String = host.prefs.rotateMcpBearerTokenInternal()

    override val mcpRelayToken: String
        get() = host.prefs.readOrGenerateMcpRelayToken()

    override fun rotateMcpRelayToken(): String = host.prefs.rotateMcpRelayTokenInternal()

    override fun loadMcpToolPermissions(): Map<String, String> = host.prefs.readMcpToolPermissions()

    override fun saveMcpToolPermissions(perms: Map<String, String>) = host.prefs.writeMcpToolPermissions(perms)

    override fun loadCustomRoutines(gridScope: String): List<app.linkpoint.core.mcp.QuickRoutine> = app.linkpoint.core.mcp.AutomationStorageCodec.decodeCustomRoutines(host.prefs.readAutomationCustomRoutinesJson(gridScope))

    override fun saveCustomRoutines(
        routines: List<app.linkpoint.core.mcp.QuickRoutine>,
        gridScope: String,
    ) = host.prefs.writeAutomationCustomRoutinesJson(
        encoded = app.linkpoint.core.mcp.AutomationStorageCodec.encodeCustomRoutines(routines),
        gridScope = gridScope,
    )

    override fun loadAutomationRules(gridScope: String): List<app.linkpoint.core.mcp.AutomationRule>? {
        val scope = host.prefs.resolveGridScope(gridScope)
        val decoded = app.linkpoint.core.mcp.AutomationStorageCodec.decodeRules(host.prefs.readAutomationRulesJson(scope)) ?: return null
        return decoded.map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = scope) else rule
        }
    }

    override fun saveAutomationRules(
        rules: List<app.linkpoint.core.mcp.AutomationRule>,
        gridScope: String,
    ) {
        val scope = host.prefs.resolveGridScope(gridScope)
        val scopedRules = rules.map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = scope) else rule
        }
        host.prefs.writeAutomationRulesJson(
            encoded = app.linkpoint.core.mcp.AutomationStorageCodec.encodeRules(scopedRules),
            gridScope = scope,
        )
    }
}
