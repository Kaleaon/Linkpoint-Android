package app.linkpoint.core.net

/** Standard Second Life / OpenSimulator `ImprovedInstantMessage` dialog codes (`EInstantMessage` in `llinstantmessage.h`). */
object ImDialog {
    const val MESSAGE_FROM_AGENT = 0
    const val MESSAGE_BOX = 1
    const val GROUP_INVITATION = 3
    const val INVENTORY_OFFERED = 4
    const val INVENTORY_ACCEPTED = 5
    const val INVENTORY_DECLINED = 6
    const val GROUP_VOTE = 7
    const val TASK_INVENTORY_OFFERED = 9
    const val TASK_INVENTORY_ACCEPTED = 10
    const val TASK_INVENTORY_DECLINED = 11
    const val SESSION_CONFERENCE_START = 14
    const val SESSION_GROUP_START = 15
    const val SESSION_INVITE = 16
    const val SESSION_SEND = 17
    const val SESSION_LEAVE = 18
    const val MESSAGE_FROM_OBJECT = 19
    const val BUSY_AUTO_RESPONSE = 20
    const val LURE_USER = 22
    const val ACCEPT_LURE = 23
    const val DENY_LURE = 24
    const val TELEPORT_REQUEST = 26
    const val GOTO_URL = 28
    const val FROM_TASK_AS_ALERT = 31
    const val GROUP_NOTICE = 32
    const val GROUP_NOTICE_INVENTORY_ACCEPTED = 33
    const val GROUP_NOTICE_INVENTORY_DECLINED = 34
    const val GROUP_INVITATION_ACCEPT = 35
    const val GROUP_INVITATION_DECLINE = 36
    const val GROUP_NOTICE_REQUESTED = 37
    const val FRIENDSHIP_OFFERED = 38
    const val FRIENDSHIP_ACCEPTED = 39
    const val FRIENDSHIP_DECLINED = 40
    const val TYPING_START = 41
    const val TYPING_STOP = 42
}

/** `ChatFromViewer` / `ChatFromSimulator` chat type byte values. */
object ChatType {
    const val WHISPER = 0
    const val NORMAL = 1
    const val SHOUT = 2
    const val START_TYPING = 4
    const val STOP_TYPING = 5
    const val DEBUG_MSG = 6
    const val OWNER = 8
}

/** Second Life `ViewerEffect` (`Medium 17`) effect type codes (`LLHUDEffect::EViewerEffectType`). */
object ViewerEffectType {
    const val LOOK_AT = 8
    const val POINT_AT = 9
}

/** Second Life `EffectLookAt` target type codes (`ELookAtType`). */
object LookAtTargetType {
    const val NONE = 0
    const val IDLE = 1
    const val AUTO_LISTEN = 2
    const val FREELOOK = 3
    const val RESPOND = 4
    const val HOVER = 5
    const val CONVERSATION = 6
    const val SELECT = 7
    const val FOCUS = 8
    const val MOUSELOOK = 9
    const val CLEAR = 10
}

/** Second Life `EffectPointAt` target type codes (`EPointAtType` in `llhudeffectpointat.h`). */
object PointAtTargetType {
    const val NONE = 0
    const val SELECT = 1
    const val GRAB = 2
    const val CLEAR = 3
}
