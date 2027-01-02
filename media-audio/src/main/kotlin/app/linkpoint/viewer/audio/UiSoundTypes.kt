package app.linkpoint.viewer.audio

enum class UiSoundCategory {
    CHAT,
    IM_AND_GROUPS,
    INVENTORY_AND_COMMERCE,
    WORLD_EVENTS,
    CAMERA_AND_UI,
}

enum class UiSoundEffect(val category: UiSoundCategory) {
    IM_RECEIVED(UiSoundCategory.IM_AND_GROUPS),
    VIP_FRIEND_IM(UiSoundCategory.IM_AND_GROUPS),
    GROUP_CHAT_MESSAGE(UiSoundCategory.IM_AND_GROUPS),
    CONFERENCE_CHAT_MESSAGE(UiSoundCategory.IM_AND_GROUPS),
    CHAT_MESSAGE(UiSoundCategory.CHAT),
    CHAT_TYPING(UiSoundCategory.CHAT),
    GROUP_NOTICE(UiSoundCategory.IM_AND_GROUPS),
    OFFER_RECEIVED(UiSoundCategory.INVENTORY_AND_COMMERCE),
    MONEY_INCREASE(UiSoundCategory.INVENTORY_AND_COMMERCE),
    MONEY_DECREASE(UiSoundCategory.INVENTORY_AND_COMMERCE),
    INVENTORY_UNPACKED(UiSoundCategory.INVENTORY_AND_COMMERCE),
    TELEPORT(UiSoundCategory.WORLD_EVENTS),
    SNAPSHOT_SHUTTER(UiSoundCategory.CAMERA_AND_UI),
    FRIEND_ONLINE(UiSoundCategory.WORLD_EVENTS),
    FRIEND_OFFLINE(UiSoundCategory.WORLD_EVENTS),
    RADAR_ALERT(UiSoundCategory.WORLD_EVENTS),
    RADAR_WATCHLIST_ALERT(UiSoundCategory.WORLD_EVENTS),
    ALERT(UiSoundCategory.WORLD_EVENTS),
    KEYWORD_ALERT(UiSoundCategory.WORLD_EVENTS),
    HEALTH_REDUCTION(UiSoundCategory.WORLD_EVENTS),
}
