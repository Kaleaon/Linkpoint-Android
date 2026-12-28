package app.linkpoint.core.tools

import app.linkpoint.core.chat.LocalChatCommandParser
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.SessionNoticeReason
import java.util.UUID

/** Outcome of evaluating an outbound local/channel chat message against active RLVa rules. */
sealed interface RlvaOutgoingChatDecision {
    data class Send(
        val text: String,
        val chatType: Int,
        val channel: Int,
    ) : RlvaOutgoingChatDecision

    data class Redirect(
        val text: String,
        val chatType: Int,
        val channels: Set<Int>,
    ) : RlvaOutgoingChatDecision

    data class Block(
        val reason: String,
        val typedReason: SessionNoticeReason = SessionNoticeReason.RlvaPublicChatRestricted,
    ) : RlvaOutgoingChatDecision
}

/** Outcome of evaluating an incoming `ChatFromSimulator` message against active RLVa rules. */
enum class RlvaIncomingChatDecision {
    ALLOW,
    DROP,
}

/**
 * Pure RLVa chat filter evaluating outbound speech (range downgrade/blocking, `/me` emotes,
 * positive-channel redirection, and `@sendchannel` gating) and inbound avatar speech
 * (`@recvchat`, `@recvemote`, and per-sender UUID exceptions).
 */
object RlvaChatFilter {
    private const val SOURCE_TYPE_SYSTEM = 0
    private const val SOURCE_TYPE_OBJECT = 2

    fun isEmote(text: String): Boolean {
        val trimmed = text.trimStart()
        if (trimmed.length < 4) return false
        if (!trimmed.startsWith("/me", ignoreCase = true)) return false
        val next = trimmed[3]
        return next.isWhitespace() || next == '\''
    }

    fun evaluateOutgoing(
        rlva: RlvaEngine,
        text: String,
        chatType: Int,
        channel: Int,
    ): RlvaOutgoingChatDecision {
        if (!rlva.enabled) {
            return RlvaOutgoingChatDecision.Send(text = text, chatType = chatType, channel = channel)
        }
        if (channel != 0) {
            return if (rlva.canSendChannel(channel)) {
                RlvaOutgoingChatDecision.Send(text = text, chatType = chatType, channel = channel)
            } else {
                val reason = "Channel $channel chat is restricted by RLVa"
                RlvaOutgoingChatDecision.Block(
                    reason = reason,
                    typedReason = SessionNoticeReason.Generic(reason),
                )
            }
        }

        val emote = isEmote(text)
        if (emote) {
            val redirectChannels = rlva.redirectEmoteChannels()
            if (redirectChannels.isNotEmpty()) {
                return RlvaOutgoingChatDecision.Redirect(
                    text = text,
                    chatType = chatType,
                    channels = redirectChannels,
                )
            }
            if (!rlva.canEmote()) {
                return RlvaOutgoingChatDecision.Block(
                    reason = "Emotes are restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaPublicChatRestricted,
                )
            }
        } else {
            val redirectChannels = rlva.redirectChatChannels()
            if (redirectChannels.isNotEmpty()) {
                return RlvaOutgoingChatDecision.Redirect(
                    text = text,
                    chatType = chatType,
                    channels = redirectChannels,
                )
            }
            if (!rlva.canSendChat(0)) {
                return RlvaOutgoingChatDecision.Block(
                    reason = "Public chat is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaPublicChatRestricted,
                )
            }
        }

        val effectiveType = resolveAllowedChatType(rlva, chatType)
            ?: return RlvaOutgoingChatDecision.Block(
                reason = "Public chat is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaPublicChatRestricted,
            )
        return RlvaOutgoingChatDecision.Send(
            text = text,
            chatType = effectiveType,
            channel = 0,
        )
    }

    fun evaluateIncoming(
        rlva: RlvaEngine,
        sourceType: Int,
        senderId: UUID?,
        message: String,
        fromName: String? = null,
    ): RlvaIncomingChatDecision {
        if (!rlva.enabled) return RlvaIncomingChatDecision.ALLOW
        // Never block simulator system alerts (sourceType == 0) or object messages (sourceType == 2).
        if (sourceType == SOURCE_TYPE_SYSTEM || sourceType == SOURCE_TYPE_OBJECT) {
            return RlvaIncomingChatDecision.ALLOW
        }
        // Never block Linden Lab staff per Second Life TPV policy.
        if (!fromName.isNullOrBlank() && MuteListCodec.isLinden(fromName)) {
            return RlvaIncomingChatDecision.ALLOW
        }
        val allowed = if (isEmote(message)) {
            rlva.canReceiveEmote(senderId)
        } else {
            rlva.canReceiveChat(senderId)
        }
        return if (allowed) RlvaIncomingChatDecision.ALLOW else RlvaIncomingChatDecision.DROP
    }

    inline fun dispatchOutgoing(
        rlva: RlvaEngine,
        text: String,
        chatType: Int,
        channel: Int,
        onSend: (text: String, chatType: Int, channel: Int) -> Unit,
        onBlock: (reason: String, typedReason: SessionNoticeReason) -> Unit,
    ) {
        when (val decision = evaluateOutgoing(rlva, text, chatType, channel)) {
            is RlvaOutgoingChatDecision.Send -> onSend(decision.text, decision.chatType, decision.channel)

            is RlvaOutgoingChatDecision.Redirect -> {
                for (targetChannel in decision.channels) {
                    onSend(decision.text, decision.chatType, targetChannel)
                }
            }

            is RlvaOutgoingChatDecision.Block -> onBlock(decision.reason, decision.typedReason)
        }
    }

    private fun resolveAllowedChatType(rlva: RlvaEngine, requestedType: Int): Int? = when (requestedType) {
        LocalChatCommandParser.CHAT_TYPE_SHOUT -> when {
            rlva.canShout() -> LocalChatCommandParser.CHAT_TYPE_SHOUT
            rlva.canNormalChat() -> LocalChatCommandParser.CHAT_TYPE_SAY
            rlva.canWhisper() -> LocalChatCommandParser.CHAT_TYPE_WHISPER
            else -> null
        }

        LocalChatCommandParser.CHAT_TYPE_SAY -> when {
            rlva.canNormalChat() -> LocalChatCommandParser.CHAT_TYPE_SAY
            rlva.canWhisper() -> LocalChatCommandParser.CHAT_TYPE_WHISPER
            else -> null
        }

        LocalChatCommandParser.CHAT_TYPE_WHISPER -> if (rlva.canWhisper()) {
            LocalChatCommandParser.CHAT_TYPE_WHISPER
        } else {
            null
        }

        else -> requestedType
    }
}
