package app.linkpoint.viewer.data

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import java.util.UUID

/** Camera presets, phototools/pose presets, Lovense bridge, LSL bridge, and MCP/automation facade. */
interface PrefsCameraAndIntegrations : PrefsGridScope {
    /** Serialized custom camera snap angle (`yawOffset|pitch|distance|decouples`), or empty if unset. */
    var customCameraSnapRaw: String

    /** Controls self avatar and attachment visibility when camera is in Mouselook mode. */
    var mouselookSelfVisibility: MouselookSelfVisibility

    /** Legacy boolean accessor kept for backward compatibility; prefer [mouselookSelfVisibility]. */
    var hideSelfInMouselook: Boolean

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    var showHudsInMouselook: Boolean

    /** Saved quick hover-height offset in meters (`-2.00..+2.00`) per avatar UUID, scoped per grid. */
    fun avatarHoverHeight(avatarId: UUID, gridScope: String = activeGridCacheKey): Float

    fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String = activeGridCacheKey)

    var savedPosePresetsJson: String
    var savedGroupPosePresetsJson: String
    var poseStandAutoStand: Boolean
    var poseStandSelectedStance: String

    var cinematicLookJson: String
    var savedLookPresetsJson: String
    var showHudInSnapshot: Boolean
    var showUiInSnapshot: Boolean

    fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings

    fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings)

    fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset>

    fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>)

    var unifiedVisualPresetsJson: String
    var phototoolsSkyStateJson: String

    fun loadUnifiedVisualPresets(): List<app.linkpoint.viewer.UnifiedVisualPreset>

    fun saveUnifiedVisualPresets(presets: List<app.linkpoint.viewer.UnifiedVisualPreset>)

    fun stripUnifiedPresetSkyAssetsForGridScopes(scopes: Set<String>): Boolean

    fun loadPhototoolsSkyState(): app.linkpoint.viewer.PhototoolsSkyState

    fun savePhototoolsSkyState(state: app.linkpoint.viewer.PhototoolsSkyState)

    // ---- Lovense Standard API local bridge ----
    var lovenseEnabled: Boolean
    var lovenseHost: String
    var lovenseHttpPort: Int
    var lovenseHttpsPort: Int
    var lovenseUseHttps: Boolean
    var lovenseIntensityCap: Int

    fun loadLovenseTrustedOwners(gridScope: String = activeGridCacheKey): Set<UUID>

    fun saveLovenseTrustedOwners(
        owners: Set<UUID>,
        gridScope: String = activeGridCacheKey,
    )

    fun loadLovenseConfig(gridScope: String = activeGridCacheKey): app.linkpoint.core.tools.LovenseConfig

    // ---- Firestorm/Linkpoint LSL Client Bridge ----

    /** Enable Firestorm/Linkpoint LSL Client Bridge auto-connect (default true). */
    var lslBridgeEnabled: Boolean

    /** Enable high-altitude Flight Assist boost above 200m up to 4096m (default false). */
    var lslBridgeFlightAssistEnabled: Boolean

    /** Enable anti-push MoveLock anchoring over the LSL bridge (default false). */
    var lslBridgeMoveLockEnabled: Boolean

    /** Temporarily release MoveLock while intentional directional movement occurs (default true). */
    var lslBridgeMoveLockAutoRelease: Boolean

    fun loadLslBridgeConfig(): app.linkpoint.core.tools.LslBridgeConfig

    // ---- Local MCP Server & Phase 1 Studio Preferences ----
    var mcpEnabled: Boolean
    var mcpAppFunctionsEnabled: Boolean
    var externalRoutineIntentEnabled: Boolean
    val externalRoutineTriggerToken: String

    fun rotateExternalRoutineTriggerToken(): String

    var outboundEventBridgeEnabled: Boolean
    val outboundBroadcastHmacSecret: String

    fun rotateOutboundBroadcastHmacSecret(): String

    fun loadOutboundBroadcastPackages(): List<app.linkpoint.core.mcp.OutboundPackageTarget>

    fun saveOutboundBroadcastPackages(packages: List<app.linkpoint.core.mcp.OutboundPackageTarget>)

    fun loadOutboundWebhookEndpoints(): List<app.linkpoint.core.mcp.OutboundWebhookEndpoint>

    fun saveOutboundWebhookEndpoints(endpoints: List<app.linkpoint.core.mcp.OutboundWebhookEndpoint>)

    fun getOutboundWebhookSecret(endpointId: String): String

    fun setOutboundWebhookSecret(endpointId: String, secret: String)

    fun clearOutboundWebhookSecret(endpointId: String)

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

    fun saveCustomRoutines(
        routines: List<app.linkpoint.core.mcp.QuickRoutine>,
        gridScope: String = activeGridCacheKey,
    )

    fun loadAutomationRules(gridScope: String = activeGridCacheKey): List<app.linkpoint.core.mcp.AutomationRule>?

    fun saveAutomationRules(
        rules: List<app.linkpoint.core.mcp.AutomationRule>,
        gridScope: String = activeGridCacheKey,
    )
}

internal class PrefsCameraAndIntegrationsDelegate(
    private val host: PrefsStorageHost,
) : PrefsCameraAndIntegrations {
    override var activeGridCacheKey: String
        get() = host.owner.activeGridCacheKey
        set(value) {
            host.owner.activeGridCacheKey = value
        }

    override var customCameraSnapRaw: String
        get() = host.sp.getString("custom_camera_snap", "").orEmpty()
        set(v) = host.editPrefs { putString("custom_camera_snap", v) }

    override var mouselookSelfVisibility: MouselookSelfVisibility
        get() {
            val raw = host.sp.getString("mouselook_self_visibility", null)
            if (raw != null) return MouselookSelfVisibility.fromKey(raw)
            if (host.sp.contains("hide_self_in_mouselook")) {
                return if (host.sp.getBoolean("hide_self_in_mouselook", true)) {
                    MouselookSelfVisibility.HIDE_ALL
                } else {
                    MouselookSelfVisibility.SHOW_ALL
                }
            }
            return MouselookSelfVisibility.HIDE_ALL
        }
        set(v) = host.editPrefs {
            putString("mouselook_self_visibility", v.storageKey)
            putBoolean("hide_self_in_mouselook", v != MouselookSelfVisibility.SHOW_ALL)
        }

    override var hideSelfInMouselook: Boolean
        get() = mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
        set(v) {
            mouselookSelfVisibility = if (v) MouselookSelfVisibility.HIDE_ALL else MouselookSelfVisibility.SHOW_ALL
        }

    override var showHudsInMouselook: Boolean
        get() = host.sp.getBoolean("show_huds_in_mouselook", false)
        set(v) = host.editPrefs { putBoolean("show_huds_in_mouselook", v) }

    override fun avatarHoverHeight(avatarId: UUID, gridScope: String): Float {
        val scope = host.owner.resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        if (host.sp.contains(canonicalKey)) {
            return host.sp.getFloat(canonicalKey, 0f).coerceIn(-2.0f, 2.0f)
        }
        val legacyKey = "avatar_hover_z_$avatarId"
        if (host.sp.contains(legacyKey)) {
            val migrated = host.sp.getFloat(legacyKey, 0f).coerceIn(-2.0f, 2.0f)
            host.editPrefs {
                putFloat(canonicalKey, migrated)
                remove(legacyKey)
            }
            return migrated
        }
        return 0f
    }

    override fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String) {
        val scope = host.owner.resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        val legacyKey = "avatar_hover_z_$avatarId"
        val clamped = if (zMeters.isFinite()) zMeters.coerceIn(-2.0f, 2.0f) else 0f
        host.editPrefs {
            putFloat(canonicalKey, clamped)
            if (host.sp.contains(legacyKey)) {
                remove(legacyKey)
            }
        }
    }

    override var savedPosePresetsJson: String
        get() = host.sp.getString("avatar_pose_presets_json", "[]") ?: "[]"
        set(v) = host.editPrefs { putString("avatar_pose_presets_json", v) }

    override var savedGroupPosePresetsJson: String
        get() = host.sp.getString("avatar_group_pose_presets_json", "[]") ?: "[]"
        set(v) = host.editPrefs { putString("avatar_group_pose_presets_json", v) }

    override var poseStandAutoStand: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_POSE_STAND_AUTO_STAND, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_POSE_STAND_AUTO_STAND, v) }

    override var poseStandSelectedStance: String
        get() = host.sp.getString(Prefs.KEY_POSE_STAND_SELECTED_STANCE, "t_pose") ?: "t_pose"
        set(v) = host.editPrefs { putString(Prefs.KEY_POSE_STAND_SELECTED_STANCE, v) }

    override var cinematicLookJson: String
        get() = host.sp.getString("phototools_cinematic_look_json", "") ?: ""
        set(v) = host.editPrefs { putString("phototools_cinematic_look_json", v) }

    override var savedLookPresetsJson: String
        get() = host.sp.getString("phototools_saved_look_presets_json", "[]") ?: "[]"
        set(v) = host.editPrefs { putString("phototools_saved_look_presets_json", v) }

    override var showHudInSnapshot: Boolean
        get() = host.sp.getBoolean("snapshot_show_hud", false)
        set(v) = host.editPrefs { putBoolean("snapshot_show_hud", v) }

    override var showUiInSnapshot: Boolean
        get() = host.sp.getBoolean("snapshot_show_ui", false)
        set(v) = host.editPrefs { putBoolean("snapshot_show_ui", v) }

    override fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings(cinematicLookJson)

    override fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings) {
        cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
    }

    override fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets(savedLookPresetsJson)

    override fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
        savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
    }

    override var unifiedVisualPresetsJson: String
        get() = host.sp.getString(Prefs.KEY_UNIFIED_VISUAL_PRESETS, "") ?: ""
        set(v) = host.editPrefs { putString(Prefs.KEY_UNIFIED_VISUAL_PRESETS, v) }

    override var phototoolsSkyStateJson: String
        get() = host.sp.getString(Prefs.KEY_PHOTOTOOLS_SKY_STATE, "") ?: ""
        set(v) = host.editPrefs { putString(Prefs.KEY_PHOTOTOOLS_SKY_STATE, v) }

    override fun loadUnifiedVisualPresets(): List<app.linkpoint.viewer.UnifiedVisualPreset> = app.linkpoint.viewer.UnifiedVisualPresetCodec.decode(unifiedVisualPresetsJson)

    override fun saveUnifiedVisualPresets(presets: List<app.linkpoint.viewer.UnifiedVisualPreset>) {
        unifiedVisualPresetsJson = app.linkpoint.viewer.UnifiedVisualPresetCodec.encode(presets)
    }

    override fun stripUnifiedPresetSkyAssetsForGridScopes(scopes: Set<String>): Boolean {
        if (scopes.isEmpty()) return false
        val currentPresets = loadUnifiedVisualPresets()
        if (currentPresets.isEmpty()) return false
        var changed = false
        val cleanedPresets = currentPresets.map { preset ->
            val sky = preset.sky
            if (sky != null && sky.activeAssetId != null && sky.activeAssetGridKey != null && sky.activeAssetGridKey in scopes) {
                changed = true
                preset.copy(
                    sky = sky.copy(
                        activePreset = "Region",
                        activeAssetId = null,
                        activeAssetGridKey = null,
                    ),
                )
            } else {
                preset
            }
        }
        if (changed) {
            saveUnifiedVisualPresets(cleanedPresets)
        }
        return changed
    }

    override fun loadPhototoolsSkyState(): app.linkpoint.viewer.PhototoolsSkyState {
        val decoded = app.linkpoint.viewer.PhototoolsSkyStateCodec.decode(phototoolsSkyStateJson)
        return if (decoded.activeAssetId != null) {
            decoded.copy(
                activePreset = "Region",
                activeAssetId = null,
            )
        } else {
            decoded
        }
    }

    override fun savePhototoolsSkyState(state: app.linkpoint.viewer.PhototoolsSkyState) {
        val persisted = if (state.activeAssetId != null) {
            state.copy(activeAssetId = null)
        } else {
            state
        }
        phototoolsSkyStateJson = app.linkpoint.viewer.PhototoolsSkyStateCodec.encode(persisted)
    }

    override var lovenseEnabled: Boolean
        get() = host.owner.readLovenseEnabled()
        set(v) = host.owner.writeLovenseEnabled(v)

    override var lovenseHost: String
        get() = host.owner.readLovenseHost()
        set(v) = host.owner.writeLovenseHost(v)

    override var lovenseHttpPort: Int
        get() = host.owner.readLovenseHttpPort()
        set(v) = host.owner.writeLovenseHttpPort(v)

    override var lovenseHttpsPort: Int
        get() = host.owner.readLovenseHttpsPort()
        set(v) = host.owner.writeLovenseHttpsPort(v)

    override var lovenseUseHttps: Boolean
        get() = host.owner.readLovenseUseHttps()
        set(v) = host.owner.writeLovenseUseHttps(v)

    override var lovenseIntensityCap: Int
        get() = host.owner.readLovenseIntensityCap()
        set(v) = host.owner.writeLovenseIntensityCap(v)

    override fun loadLovenseTrustedOwners(gridScope: String): Set<UUID> = host.owner.readLovenseTrustedOwners(gridScope)

    override fun saveLovenseTrustedOwners(
        owners: Set<UUID>,
        gridScope: String,
    ) = host.owner.writeLovenseTrustedOwners(owners, gridScope)

    override fun loadLovenseConfig(gridScope: String): app.linkpoint.core.tools.LovenseConfig = host.owner.readLovenseConfig(gridScope)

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
        get() = host.owner.readMcpEnabled()
        set(v) = host.owner.writeMcpEnabled(v)

    override var mcpAppFunctionsEnabled: Boolean
        get() = host.owner.readMcpAppFunctionsEnabled()
        set(v) = host.owner.writeMcpAppFunctionsEnabled(v)

    override var externalRoutineIntentEnabled: Boolean
        get() = host.owner.readExternalRoutineIntentEnabled()
        set(v) = host.owner.writeExternalRoutineIntentEnabled(v)

    override val externalRoutineTriggerToken: String
        get() = host.owner.readOrGenerateExternalRoutineTriggerToken()

    override fun rotateExternalRoutineTriggerToken(): String = host.owner.rotateExternalRoutineTriggerTokenInternal()

    override var outboundEventBridgeEnabled: Boolean
        get() = host.owner.readOutboundEventBridgeEnabled()
        set(v) = host.owner.writeOutboundEventBridgeEnabled(v)

    override val outboundBroadcastHmacSecret: String
        get() = host.owner.readOrGenerateOutboundBroadcastHmacSecret()

    override fun rotateOutboundBroadcastHmacSecret(): String = host.owner.rotateOutboundBroadcastHmacSecretInternal()

    override fun loadOutboundBroadcastPackages(): List<app.linkpoint.core.mcp.OutboundPackageTarget> = app.linkpoint.core.mcp.OutboundBridgeStorageCodec.decodePackages(
        host.owner.readOutboundBroadcastPackagesJson(),
    )

    override fun saveOutboundBroadcastPackages(packages: List<app.linkpoint.core.mcp.OutboundPackageTarget>) = host.owner.writeOutboundBroadcastPackagesJson(
        app.linkpoint.core.mcp.OutboundBridgeStorageCodec.encodePackages(packages),
    )

    override fun loadOutboundWebhookEndpoints(): List<app.linkpoint.core.mcp.OutboundWebhookEndpoint> = app.linkpoint.core.mcp.OutboundBridgeStorageCodec.decodeWebhooks(
        host.owner.readOutboundWebhookEndpointsJson(),
    )

    override fun saveOutboundWebhookEndpoints(endpoints: List<app.linkpoint.core.mcp.OutboundWebhookEndpoint>) = host.owner.writeOutboundWebhookEndpointsJson(
        app.linkpoint.core.mcp.OutboundBridgeStorageCodec.encodeWebhooks(endpoints),
    )

    override fun getOutboundWebhookSecret(endpointId: String): String = host.owner.readOutboundWebhookSecret(endpointId)

    override fun setOutboundWebhookSecret(endpointId: String, secret: String) = host.owner.writeOutboundWebhookSecret(endpointId, secret)

    override fun clearOutboundWebhookSecret(endpointId: String) = host.owner.removeOutboundWebhookSecret(endpointId)

    override var mcpLanEnabled: Boolean
        get() = host.owner.readMcpLanEnabled()
        set(v) = host.owner.writeMcpLanEnabled(v)

    override var mcpAccessScope: app.linkpoint.core.mcp.McpAccessScope
        get() = host.owner.readMcpAccessScope()
        set(v) = host.owner.writeMcpAccessScope(v)

    override var mcpPublicEndpointUrl: String
        get() = host.owner.readMcpPublicEndpointUrl()
        set(v) = host.owner.writeMcpPublicEndpointUrl(v)

    override var mcpRelayUrl: String
        get() = host.owner.readMcpRelayUrl()
        set(v) = host.owner.writeMcpRelayUrl(v)

    override var mcpPort: Int
        get() = host.owner.readMcpPort()
        set(v) = host.owner.writeMcpPort(v)

    override var mcpApprovalTimeoutMs: Long
        get() = host.owner.readMcpApprovalTimeoutMs()
        set(v) = host.owner.writeMcpApprovalTimeoutMs(v)

    override val mcpBearerToken: String
        get() = host.owner.readOrGenerateMcpBearerToken()

    override fun rotateMcpBearerToken(): String = host.owner.rotateMcpBearerTokenInternal()

    override val mcpRelayToken: String
        get() = host.owner.readOrGenerateMcpRelayToken()

    override fun rotateMcpRelayToken(): String = host.owner.rotateMcpRelayTokenInternal()

    override fun loadMcpToolPermissions(): Map<String, String> = host.owner.readMcpToolPermissions()

    override fun saveMcpToolPermissions(perms: Map<String, String>) = host.owner.writeMcpToolPermissions(perms)

    override fun loadCustomRoutines(gridScope: String): List<app.linkpoint.core.mcp.QuickRoutine> = app.linkpoint.core.mcp.AutomationStorageCodec.decodeCustomRoutines(host.owner.readAutomationCustomRoutinesJson(gridScope))

    override fun saveCustomRoutines(
        routines: List<app.linkpoint.core.mcp.QuickRoutine>,
        gridScope: String,
    ) = host.owner.writeAutomationCustomRoutinesJson(
        encoded = app.linkpoint.core.mcp.AutomationStorageCodec.encodeCustomRoutines(routines),
        gridScope = gridScope,
    )

    override fun loadAutomationRules(gridScope: String): List<app.linkpoint.core.mcp.AutomationRule>? {
        val scope = host.owner.resolveGridScope(gridScope)
        val decoded = app.linkpoint.core.mcp.AutomationStorageCodec.decodeRules(host.owner.readAutomationRulesJson(scope)) ?: return null
        return decoded.map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = scope) else rule
        }
    }

    override fun saveAutomationRules(
        rules: List<app.linkpoint.core.mcp.AutomationRule>,
        gridScope: String,
    ) {
        val scope = host.owner.resolveGridScope(gridScope)
        val scopedRules = rules.map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = scope) else rule
        }
        host.owner.writeAutomationRulesJson(
            encoded = app.linkpoint.core.mcp.AutomationStorageCodec.encodeRules(scopedRules),
            gridScope = scope,
        )
    }
}
