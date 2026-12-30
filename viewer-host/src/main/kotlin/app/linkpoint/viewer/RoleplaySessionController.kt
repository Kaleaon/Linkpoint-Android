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
class RoleplaySessionController(
    scope: CoroutineScope,
    private val isConnected: () -> Boolean,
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
    canOpenInventory: () -> Boolean = { true },
) {
    private var scopeRevision = 0L
    private val _accountScope = MutableStateFlow<RoleplayPersonaSessionScope?>(null)
    val accountScope: StateFlow<RoleplayPersonaSessionScope?> = _accountScope.asStateFlow()

    fun isCurrentScope(expected: RoleplayPersonaSessionScope?): Boolean = expected != null && expected == _accountScope.value && isConnected() &&
        resolveAvatarId() == expected.avatarId && resolveGridScope() == expected.gridScope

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

    val switchCoordinator: RoleplayPersonaSwitchCoordinator = RoleplayPersonaSwitchCoordinator(
        scope = scope,
        isConnected = isConnected,
        wearOutfitFolder = { folderId, replace ->
            val owner = _accountScope.value
            if (!isCurrentScope(owner)) OutfitActionResult.NotConnected else wearOutfitFolder(folderId, replace)
        },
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
        canOpenInventory = canOpenInventory,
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
        if (!isConnected() || resolveAvatarId() != avatarId) return
        clearSessionState(syncOutbound = false)
        val owner = RoleplayPersonaSessionScope(avatarId, resolveGridScope(), ++scopeRevision)
        val loaded = loadPersonas(owner.avatarId, owner.gridScope)
        if (!isConnected() || resolveAvatarId() != owner.avatarId || resolveGridScope() != owner.gridScope) {
            syncChatOutboundOptions()
            return
        }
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
        _accountScope.value = owner
        syncChatOutboundOptions()
    }

    private fun persistPersonas(
        personas: List<RoleplayPersona>,
        activeId: String?,
        expected: RoleplayPersonaSessionScope?,
    ): Boolean {
        if (!isCurrentScope(expected)) return false
        savePersonas(
            expected!!.avatarId,
            RoleplayPersonaStoreState(
                activePersonaId = activeId,
                personas = personas,
            ),
            expected.gridScope,
        )
        if (!isCurrentScope(expected)) return false
        _roleplayPersonas.value = personas
        _activeRoleplayPersonaId.value = activeId
        return true
    }

    fun savePersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope? = _accountScope.value) {
        if (!isCurrentScope(expected)) return
        val existing = _roleplayPersonas.value
        val updated = if (existing.any { it.id == persona.id }) {
            existing.map { if (it.id == persona.id) persona else it }
        } else {
            existing + persona
        }
        val _ = persistPersonas(updated, _activeRoleplayPersonaId.value, expected)
    }

    fun deletePersona(personaId: String, expected: RoleplayPersonaSessionScope? = _accountScope.value) {
        if (!isCurrentScope(expected)) return
        val remaining = _roleplayPersonas.value.filterNot { it.id == personaId }
        val nextActive = if (_activeRoleplayPersonaId.value == personaId) null else _activeRoleplayPersonaId.value
        val _ = persistPersonas(remaining, nextActive, expected)
    }

    fun activatePersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope? = _accountScope.value): Job? {
        if (!isCurrentScope(expected) || persona !in _roleplayPersonas.value) return null
        if (!persistPersonas(_roleplayPersonas.value, persona.id, expected)) return null
        return switchCoordinator.launchSwitch(persona) { isCurrentScope(expected) }
    }

    /**
     * Cancels any in-flight persona switch, resets all six roleplay state flows to safe defaults,
     * and synchronizes outgoing chat options with the session.
     */
    fun resetSessionState() {
        clearSessionState(syncOutbound = true)
    }

    private fun clearSessionState(syncOutbound: Boolean) {
        _accountScope.value = null
        switchCoordinator.cancelPending()
        _activeRoleplayPersonaId.value = null
        _roleplayOocMode.value = false
        _roleplayOocStyle.value = OocBracketStyle.DOUBLE_PAREN
        _localChatRange.value = LocalChatRange.SAY
        _roleplaySwitchStatus.value = null
        if (syncOutbound) {
            syncChatOutboundOptions()
        }
        // Publish the cleared list after its associated defaults and outbound chat
        // options are reset, so observers never see an empty list with the old active persona.
        _roleplayPersonas.value = emptyList()
    }
}
