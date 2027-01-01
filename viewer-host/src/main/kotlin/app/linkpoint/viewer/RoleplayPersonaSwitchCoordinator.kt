package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.LocalChatRange
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.UUID

/** Maps persisted [PersonaChatRange] to UI [LocalChatRange]. */
fun PersonaChatRange.toLocalChatRange(): LocalChatRange = when (this) {
    PersonaChatRange.SAY -> LocalChatRange.SAY
    PersonaChatRange.SHOUT -> LocalChatRange.SHOUT
    PersonaChatRange.WHISPER -> LocalChatRange.WHISPER
}

/** Maps UI [LocalChatRange] to persisted [PersonaChatRange]. */
fun LocalChatRange.toPersonaChatRange(): PersonaChatRange = when (this) {
    LocalChatRange.SAY -> PersonaChatRange.SAY
    LocalChatRange.SHOUT -> PersonaChatRange.SHOUT
    LocalChatRange.WHISPER -> PersonaChatRange.WHISPER
}

/** Account/grid/session identity of the loaded Persona Studio state. */
data class RoleplayPersonaSessionScope(val avatarId: UUID, val gridScope: String, val revision: Long)

/** Typed failure reasons emitted during a [RoleplayPersona] switch for localized formatting. */
sealed interface PersonaSwitchFailure {
    data class AoSetNotFound(val label: String) : PersonaSwitchFailure
    data object TitlerZeroChannel : PersonaSwitchFailure
    data object TitlerNotConnected : PersonaSwitchFailure
    data class TitlerCommandFailed(val detail: String? = null) : PersonaSwitchFailure
    data object OutfitNotConnected : PersonaSwitchFailure
    data object OutfitInventoryLocked : PersonaSwitchFailure
    data class OutfitEquipFailed(val detail: String? = null) : PersonaSwitchFailure

    fun toUiText(): UiText = when (this) {
        is AoSetNotFound -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_ERROR_AO_NOT_FOUND),
            label,
        )

        TitlerZeroChannel -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_ERROR_TITLER_ZERO_CHANNEL),
        )

        TitlerNotConnected -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_ERROR_TITLER_NOT_CONNECTED),
        )

        is TitlerCommandFailed -> detail?.takeIf { it.isNotBlank() }?.let(UiText::DynamicString)
            ?: UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_ERROR_TITLER_FAILED),
            )

        OutfitNotConnected -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_ERROR_OUTFIT_NOT_CONNECTED),
        )

        OutfitInventoryLocked -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE),
        )

        is OutfitEquipFailed -> detail?.takeIf { it.isNotBlank() }?.let(UiText::DynamicString)
            ?: UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_ERROR_OUTFIT_FAILED),
            )
    }
}

/** Structured outcome of switching into a [RoleplayPersona], including any partial failures. */
data class PersonaSwitchOutcome(
    val persona: RoleplayPersona,
    val appliedChatDefaults: Boolean,
    val aoSelected: Boolean,
    val titlerSent: Boolean,
    val outfitEquipped: Boolean,
    val failures: List<PersonaSwitchFailure>,
) {
    val hasPartialFailures: Boolean
        get() = failures.isNotEmpty()
}

/**
 * Cancellable coordinator that activates a saved [RoleplayPersona] in one tap, modeled on
 * [ShortcutOutfitEquipCoordinator].
 *
 * Responsibilities:
 * - Applies default [LocalChatRange] and [OocBracketStyle] immediately.
 * - Activates the configured client AO set via [selectAoSet].
 * - Sends the configured titler command on its non-zero channel via [sendTitlerCommand]
 *   (strictly bypassing channel-0 OOC wrapping and MU* pose transforms).
 * - Equips the configured outfit folder via [wearOutfitFolder], canceling any superseded in-flight
 *   persona switch cleanly on rapid re-taps or disconnect ([cancelPending]).
 * - Reports complete or partial outcomes cleanly via [onSwitchOutcome].
 */
class RoleplayPersonaSwitchCoordinator(
    private val scope: CoroutineScope,
    private val isConnected: () -> Boolean,
    private val wearOutfitFolder: suspend (folderId: UUID, replace: Boolean) -> OutfitActionResult,
    private val selectAoSet: (setId: String) -> Boolean,
    private val sendTitlerCommand: (channel: Int, command: String) -> Unit,
    private val applyChatDefaults: (range: LocalChatRange, oocStyle: OocBracketStyle) -> Unit,
    private val formatOutfitOutcome: (OutfitActionResult) -> FormattedOutfitActionOutcome,
    private val onSwitchOutcome: (PersonaSwitchOutcome) -> Unit,
    private val canOpenInventory: () -> Boolean = { true },
) {
    private val jobLock = Any()
    private var activeJob: Job? = null

    /** Returns `true` while a persona switch job is currently in flight. */
    val isActive: Boolean
        get() = synchronized(jobLock) { activeJob?.isActive == true }

    /**
     * Launches a persona switch for [persona], canceling any previously pending switch job.
     */
    fun launchSwitch(persona: RoleplayPersona, isStillCurrent: () -> Boolean = { true }): Job {
        val nextJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val failures = ArrayList<PersonaSwitchFailure>()
                var aoSelected = false
                var titlerSent = false
                var outfitEquipped = false

                if (!isStillCurrent()) return@launch
                applyChatDefaults(persona.defaultChatRange.toLocalChatRange(), persona.oocBracketStyle)

                val targetAoSetId = persona.aoSetId?.trim()?.takeIf { it.isNotEmpty() }
                if (targetAoSetId != null) {
                    if (!isStillCurrent()) return@launch
                    val selected = selectAoSet(targetAoSetId)
                    if (selected) {
                        aoSelected = true
                    } else {
                        val label = persona.aoSetName ?: targetAoSetId
                        val _ = failures.add(PersonaSwitchFailure.AoSetNotFound(label))
                    }
                }

                val titlerChannel = persona.titlerChannel
                val titlerCommand = persona.titlerCommand?.trim()?.takeIf { it.isNotEmpty() }
                if (titlerChannel != null && titlerCommand != null) {
                    if (titlerChannel == 0) {
                        val _ = failures.add(PersonaSwitchFailure.TitlerZeroChannel)
                    } else if (!isConnected()) {
                        val _ = failures.add(PersonaSwitchFailure.TitlerNotConnected)
                    } else {
                        runCatching {
                            if (!isStillCurrent()) return@launch
                            sendTitlerCommand(titlerChannel, titlerCommand)
                            titlerSent = true
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val _ = runCatching {
                                Log.w("RoleplayPersonaSwitch", "Titler command failed (${err::class.java.simpleName}): ${err.message}", err)
                            }
                            val _ = failures.add(
                                PersonaSwitchFailure.TitlerCommandFailed(detail = null),
                            )
                        }
                    }
                }

                val outfitFolderId = persona.outfitFolderId
                if (outfitFolderId != null) {
                    coroutineContext.ensureActive()
                    if (!isConnected()) {
                        val _ = failures.add(PersonaSwitchFailure.OutfitNotConnected)
                    } else if (!canOpenInventory()) {
                        val _ = failures.add(PersonaSwitchFailure.OutfitInventoryLocked)
                    } else {
                        if (!isStillCurrent()) return@launch
                        val result = wearOutfitFolder(outfitFolderId, true)
                        coroutineContext.ensureActive()
                        if (result.isSuccess) {
                            outfitEquipped = true
                        } else {
                            val formatted = formatOutfitOutcome(result)
                            val _ = failures.add(
                                PersonaSwitchFailure.OutfitEquipFailed(
                                    detail = formatted.message.takeIf { it.isNotBlank() },
                                ),
                            )
                        }
                    }
                }

                coroutineContext.ensureActive()
                if (!isStillCurrent()) return@launch
                onSwitchOutcome(
                    PersonaSwitchOutcome(
                        persona = persona,
                        appliedChatDefaults = true,
                        aoSelected = aoSelected,
                        titlerSent = titlerSent,
                        outfitEquipped = outfitEquipped,
                        failures = failures,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            }
        }

        val previousJob = synchronized(jobLock) {
            val prev = activeJob
            activeJob = nextJob
            prev
        }
        previousJob?.cancel()
        val _ = nextJob.invokeOnCompletion {
            synchronized(jobLock) {
                if (activeJob === nextJob) {
                    activeJob = null
                }
            }
        }
        val _ = nextJob.start()
        return nextJob
    }

    /** Cancels and clears any pending persona switch job (e.g. on disconnect). */
    fun cancelPending() {
        val toCancel = synchronized(jobLock) {
            val existing = activeJob
            activeJob = null
            existing
        }
        toCancel?.cancel()
    }
}
