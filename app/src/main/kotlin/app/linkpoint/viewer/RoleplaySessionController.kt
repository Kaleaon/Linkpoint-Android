package app.linkpoint.viewer

import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.data.RoleplayPersonaStoreState
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.LocalChatRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Session-scoped controller owning all roleplay persona UI state flows and
 * [RoleplayPersonaSwitchCoordinator] behind a single [resetSessionState] boundary.
 *
 * Ensures strict grid and account isolation across disconnects, grid switches,
 * reconnects without an active persona, and active saved-account removals.
 */
internal class RoleplaySessionController(
    scope: CoroutineScope,
    isConnected: () -> Boolean,
    wearOutfitFolder: suspend (folderId: UUID, replace: Boolean) -> OutfitActionResult,
    selectAoSet: (setId: String) -> Boolean,
    sendTitlerCommand: (channel: Int, command: String) -> Unit,
    formatOutfitOutcome: (OutfitActionResult) -> FormattedOutfitActionOutcome,
    private val formatSwitchOutcomeSummary: (PersonaSwitchOutcome) -> String,
    private val onSwitchOutcomePublished: (PersonaSwitchOutcome, String) -> Unit,
    private val loadPersonas: (avatarId: UUID, gridScope: String) -> RoleplayPersonaStoreState,
    private val savePersonas: (avatarId: UUID, state: RoleplayPersonaStoreState, gridScope: String) -> Unit,
    private val resolveAvatarId: () -> UUID?,
    private val resolveGridScope: () -> String,
    private val syncChatOutboundOptions: () -> Unit,
) {
    private val _roleplayPersonas = MutableStateFlow<List<RoleplayPersona>>(emptyList())
    val roleplayPersonas: StateFlow<List<RoleplayPersona>> = _roleplayPersonas.asStateFlow()

    private val _activeRoleplayPersonaId = MutableStateFlow<String?>(null)
    val activeRoleplayPersonaId: StateFlow<String?> = _activeRoleplayPersonaId.asStateFlow()

    private val _roleplayOocMode = MutableStateFlow(false)
    val roleplayOocMode: StateFlow<Boolean> = _roleplayOocMode.asStateFlow()

    private val _roleplayOocStyle = MutableStateFlow(OocBracketStyle.DOUBLE_PAREN)
    val roleplayOocStyle: StateFlow<OocBracketStyle> = _roleplayOocStyle.asStateFlow()

    private val _localChatRange = MutableStateFlow(LocalChatRange.SAY)
    val localChatRange: StateFlow<LocalChatRange> = _localChatRange.asStateFlow()

    private val _roleplaySwitchStatus = MutableStateFlow<String?>(null)
    val roleplaySwitchStatus: StateFlow<String?> = _roleplaySwitchStatus.asStateFlow()

    internal val switchCoordinator: RoleplayPersonaSwitchCoordinator = RoleplayPersonaSwitchCoordinator(
        scope = scope,
        isConnected = isConnected,
        wearOutfitFolder = wearOutfitFolder,
        selectAoSet = selectAoSet,
        sendTitlerCommand = sendTitlerCommand,
        applyChatDefaults = { range, oocStyle ->
            _localChatRange.value = range
            setOocStyle(oocStyle)
        },
        formatOutfitOutcome = formatOutfitOutcome,
        onSwitchOutcome = { outcome ->
            val summary = formatSwitchOutcomeSummary(outcome)
            _roleplaySwitchStatus.value = summary
            onSwitchOutcomePublished(outcome, summary)
        },
    )

    fun setOocMode(enabled: Boolean) {
        if (_roleplayOocMode.value == enabled) return
        _roleplayOocMode.value = enabled
        syncChatOutboundOptions()
    }

    fun setOocStyle(style: OocBracketStyle) {
        if (_roleplayOocStyle.value == style) return
        _roleplayOocStyle.value = style
        syncChatOutboundOptions()
    }

    fun setLocalChatRange(range: LocalChatRange) {
        _localChatRange.value = range
    }

    fun loadPersonasForAvatar(avatarId: UUID) {
        switchCoordinator.cancelPending()
        val loaded = loadPersonas(avatarId, resolveGridScope())
        _roleplayPersonas.value = loaded.personas
        _activeRoleplayPersonaId.value = loaded.activePersonaId
        _roleplayOocMode.value = false
        _roleplaySwitchStatus.value = null
        val active = loaded.personas.firstOrNull { it.id == loaded.activePersonaId }
        if (active != null) {
            _localChatRange.value = active.defaultChatRange.toLocalChatRange()
            _roleplayOocStyle.value = active.oocBracketStyle
        } else {
            _localChatRange.value = LocalChatRange.SAY
            _roleplayOocStyle.value = OocBracketStyle.DOUBLE_PAREN
        }
        syncChatOutboundOptions()
    }

    private fun persistPersonas(
        personas: List<RoleplayPersona>,
        activeId: String?,
    ) {
        _roleplayPersonas.value = personas
        _activeRoleplayPersonaId.value = activeId
        val avatarId = resolveAvatarId() ?: return
        savePersonas(
            avatarId,
            RoleplayPersonaStoreState(
                activePersonaId = activeId,
                personas = personas,
            ),
            resolveGridScope(),
        )
    }

    fun savePersona(persona: RoleplayPersona) {
        val existing = _roleplayPersonas.value
        val updated = if (existing.any { it.id == persona.id }) {
            existing.map { if (it.id == persona.id) persona else it }
        } else {
            existing + persona
        }
        persistPersonas(updated, _activeRoleplayPersonaId.value)
    }

    fun deletePersona(personaId: String) {
        val remaining = _roleplayPersonas.value.filterNot { it.id == personaId }
        val nextActive = if (_activeRoleplayPersonaId.value == personaId) null else _activeRoleplayPersonaId.value
        persistPersonas(remaining, nextActive)
    }

    fun activatePersona(persona: RoleplayPersona): Job {
        persistPersonas(_roleplayPersonas.value, persona.id)
        return switchCoordinator.launchSwitch(persona)
    }

    /**
     * Cancels any in-flight persona switch, resets all six roleplay state flows to safe defaults,
     * and synchronizes outgoing chat options with the session.
     */
    fun resetSessionState() {
        switchCoordinator.cancelPending()
        _activeRoleplayPersonaId.value = null
        _roleplayOocMode.value = false
        _roleplayOocStyle.value = OocBracketStyle.DOUBLE_PAREN
        _localChatRange.value = LocalChatRange.SAY
        _roleplaySwitchStatus.value = null
        syncChatOutboundOptions()
        // Publish the cleared list after its associated defaults and outbound chat
        // options are reset, so observers never see an empty list with the old active persona.
        _roleplayPersonas.value = emptyList()
    }
}
