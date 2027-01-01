package app.linkpoint.viewer.ui

import app.linkpoint.core.chat.DiceRollSpec

/** Idle timeout after the last keystroke before sending `STOP_TYPING` / `ImDialog.TYPING_STOP`. */
const val TYPING_IDLE_TIMEOUT_MS = 5_000L

/** Parsed local chat payload supporting optional `/channel message` prefix (e.g. `/1 dance`). */
data class ParsedLocalChatCommand(
    val message: String,
    val chatType: Int,
    val channel: Int,
)

/** Client-side AO command modes accepted by `cao <on|off|toggle>`. */
enum class AoCommandMode {
    ON,
    OFF,
    TOGGLE,
}

/**
 * Structured Lumiya/Firestorm/Second Life local chat command action parsed from either the 3D
 * `WorldChatBar` or the full `ChatScreen` local chat composer.
 */
sealed class SlashCommandAction {
    data class TeleportLocalCoords(val x: Float, val y: Float, val z: Float?) : SlashCommandAction()
    data class TeleportToAltitude(val z: Float) : SlashCommandAction()
    data object TeleportToFloor : SlashCommandAction()
    data object TeleportToCamera : SlashCommandAction()
    data class TeleportToResident(val query: String) : SlashCommandAction()
    data class TeleportDestination(
        val regionName: String,
        val x: Float = 128f,
        val y: Float = 128f,
        val z: Float = 25f,
    ) : SlashCommandAction()
    data object TeleportHome : SlashCommandAction()
    data object SetHomeHere : SlashCommandAction()
    data class CreateLandmarkHere(val name: String?) : SlashCommandAction()
    data class FollowResident(val query: String) : SlashCommandAction()
    data object StopAutoPilot : SlashCommandAction()
    data class LookAtResident(val query: String) : SlashCommandAction()
    data object LookAtLastChatter : SlashCommandAction()
    data class SetDrawDistance(val meters: Float) : SlashCommandAction()
    data class SetClientAo(val mode: AoCommandMode) : SlashCommandAction()
    data object ClearChat : SlashCommandAction()
    data class EvaluateMath(
        val expression: String,
        val result: Double,
        val formattedResult: String,
    ) : SlashCommandAction()
    data class RollDice(
        val spec: DiceRollSpec,
        val isPrivate: Boolean = false,
    ) : SlashCommandAction()
    data class RezPlatform(val widthMeters: Float?) : SlashCommandAction()
    data class SendChat(val message: String, val chatType: Int, val channel: Int) : SlashCommandAction()
}
