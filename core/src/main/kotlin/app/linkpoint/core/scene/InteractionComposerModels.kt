package app.linkpoint.core.scene

/** Event trigger supported by the Build Studio visual Interaction Composer. */
enum class InteractionTriggerType(val id: String) {
    TOUCH("touch"),
    PROXIMITY_SENSOR("proximity_sensor"),
    COLLISION("collision"),
    CHAT_LISTEN("chat_listen"),
    TIMER("timer"),
    ON_REZ("on_rez"),
    ;

    /** True when the LSL event provides an avatar key for Everyone/Owner/Group access checks. */
    val supportsActorAccessFilter: Boolean
        get() = this != TIMER && this != ON_REZ

    companion object {
        fun fromId(id: String): InteractionTriggerType? = entries.firstOrNull { it.id == id }
    }
}

/** Who is allowed to trigger an avatar-initiated interaction. */
enum class InteractionAccess(val id: String) {
    EVERYONE("everyone"),
    OWNER_ONLY("owner_only"),
    GROUP_ONLY("group_only"),
    ;

    companion object {
        fun fromId(id: String): InteractionAccess? = entries.firstOrNull { it.id == id }
    }
}

/** Trigger configuration for an [InteractionRuleSpec]. */
data class InteractionTrigger(
    val type: InteractionTriggerType = InteractionTriggerType.TOUCH,
    val sensorRangeMeters: Float = 10f,
    val sensorIntervalSeconds: Float = 5f,
    val listenChannel: Int = 1,
    val listenPhrase: String = "activate",
    val timerIntervalSeconds: Float = 5f,
)

/** Curated RGB color presets for point lights and hover text. */
enum class InteractionColor(
    val id: String,
    val r: Float,
    val g: Float,
    val b: Float,
    val argb: Long,
) {
    WARM_AMBER("warm_amber", 1.0f, 0.70f, 0.20f, 0xFFFFB233L),
    COOL_WHITE("cool_white", 1.0f, 1.0f, 1.0f, 0xFFFFFFFFL),
    SOFT_CYAN("soft_cyan", 0.28f, 0.84f, 1.0f, 0xFF47D6FFL),
    SUNSET_CORAL("sunset_coral", 1.0f, 0.45f, 0.35f, 0xFFFF7359L),
    EMERALD("emerald", 0.25f, 0.90f, 0.55f, 0xFF40E68CL),
    LAVENDER("lavender", 0.75f, 0.55f, 1.0f, 0xFFBF8CFFL),
    ;

    companion object {
        fun fromId(id: String): InteractionColor? = entries.firstOrNull { it.id == id }
    }
}

/** Door movement mode for [InteractionAction.DoorMotion]. */
enum class DoorMotionMode(val id: String) {
    SWING("swing"),
    SLIDE("slide"),
    ;

    companion object {
        fun fromId(id: String): DoorMotionMode? = entries.firstOrNull { it.id == id }
    }
}

/** Local prim axis for door rotation or slide translation. */
enum class InteractionAxis(val id: String) {
    X("x"),
    Y("y"),
    Z("z"),
    ;

    companion object {
        fun fromId(id: String): InteractionAxis? = entries.firstOrNull { it.id == id }
    }
}

/** Delivery verb for [InteractionAction.ChatMessage]. */
enum class ChatDeliveryMode(val id: String) {
    SAY("say"),
    WHISPER("whisper"),
    ;

    companion object {
        fun fromId(id: String): ChatDeliveryMode? = entries.firstOrNull { it.id == id }
    }
}

/** Action category used for the "+ Add Action" picker. */
enum class InteractionActionKind(val id: String) {
    TOGGLE_POINT_LIGHT("toggle_point_light"),
    TOGGLE_GLOW("toggle_glow"),
    DOOR_MOTION("door_motion"),
    CHAT_MESSAGE("chat_message"),
    SET_HOVER_TEXT("set_hover_text"),
    GIVE_INVENTORY_ITEM("give_inventory_item"),
    PLAY_SOUND("play_sound"),
    TRIGGER_PARTICLE_PRESET("trigger_particle_preset"),
    ;

    fun defaultAction(id: String): InteractionAction = when (this) {
        TOGGLE_POINT_LIGHT -> InteractionAction.TogglePointLight(id = id)
        TOGGLE_GLOW -> InteractionAction.ToggleGlow(id = id)
        DOOR_MOTION -> InteractionAction.DoorMotion(id = id)
        CHAT_MESSAGE -> InteractionAction.ChatMessage(id = id)
        SET_HOVER_TEXT -> InteractionAction.SetHoverText(id = id)
        GIVE_INVENTORY_ITEM -> InteractionAction.GiveInventoryItem(id = id)
        PLAY_SOUND -> InteractionAction.PlaySound(id = id)
        TRIGGER_PARTICLE_PRESET -> InteractionAction.TriggerParticlePreset(id = id)
    }
}

/** Chainable action card inside an [InteractionRuleSpec]. */
sealed interface InteractionAction {
    val id: String
    val enabled: Boolean
    val kind: InteractionActionKind

    fun withEnabled(enabled: Boolean): InteractionAction

    data class TogglePointLight(
        override val id: String,
        override val enabled: Boolean = true,
        val radiusMeters: Float = 6.0f,
        val intensity: Float = 1.0f,
        val falloff: Float = 0.75f,
        val color: InteractionColor = InteractionColor.WARM_AMBER,
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.TOGGLE_POINT_LIGHT
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class ToggleGlow(
        override val id: String,
        override val enabled: Boolean = true,
        val intensity: Float = 0.35f,
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.TOGGLE_GLOW
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class DoorMotion(
        override val id: String,
        override val enabled: Boolean = true,
        val mode: DoorMotionMode = DoorMotionMode.SWING,
        val swingAngleDegrees: Float = 90f,
        val slideDistanceMeters: Float = 1.5f,
        val axis: InteractionAxis = InteractionAxis.Z,
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.DOOR_MOTION
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class ChatMessage(
        override val id: String,
        override val enabled: Boolean = true,
        val delivery: ChatDeliveryMode = ChatDeliveryMode.SAY,
        val channel: Int = 0,
        val message: String = "Hello!",
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.CHAT_MESSAGE
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class SetHoverText(
        override val id: String,
        override val enabled: Boolean = true,
        val text: String = "Touch to interact",
        val color: InteractionColor = InteractionColor.COOL_WHITE,
        val opacity: Float = 1.0f,
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.SET_HOVER_TEXT
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class GiveInventoryItem(
        override val id: String,
        override val enabled: Boolean = true,
        val itemName: String = "",
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.GIVE_INVENTORY_ITEM
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class PlaySound(
        override val id: String,
        override val enabled: Boolean = true,
        val soundName: String = "Soft Chime",
        val volume: Float = 0.80f,
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.PLAY_SOUND
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }

    data class TriggerParticlePreset(
        override val id: String,
        override val enabled: Boolean = true,
        val preset: ParticlePreset = ParticlePreset.SPARKLES,
        val toggleOnTrigger: Boolean = true,
    ) : InteractionAction {
        override val kind: InteractionActionKind = InteractionActionKind.TRIGGER_PARTICLE_PRESET
        override fun withEnabled(enabled: Boolean): InteractionAction = copy(enabled = enabled)
    }
}

/** Complete visual interaction rule authored in Build Studio's Interaction Composer. */
data class InteractionRuleSpec(
    val scriptName: String = "Linkpoint Interaction",
    val trigger: InteractionTrigger = InteractionTrigger(),
    val access: InteractionAccess = InteractionAccess.EVERYONE,
    val actions: List<InteractionAction> = emptyList(),
)

/** Curated starter blueprints for one-tap mobile interaction authoring. */
enum class InteractionBlueprint(val id: String) {
    LIGHT_SWITCH("light_switch"),
    TOUCH_DOOR("touch_door"),
    HOVER_TEXT("hover_text"),
    ITEM_GIVER("item_giver"),
    PROXIMITY_GREETER("proximity_greeter"),
    ;

    fun toRuleSpec(): InteractionRuleSpec = when (this) {
        LIGHT_SWITCH -> InteractionRuleSpec(
            scriptName = "Light Switch",
            trigger = InteractionTrigger(type = InteractionTriggerType.TOUCH),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.TogglePointLight(
                    id = "bp_light_1",
                    enabled = true,
                    radiusMeters = 6.0f,
                    intensity = 1.0f,
                    falloff = 0.75f,
                    color = InteractionColor.WARM_AMBER,
                ),
                InteractionAction.ToggleGlow(
                    id = "bp_glow_2",
                    enabled = true,
                    intensity = 0.35f,
                ),
                InteractionAction.PlaySound(
                    id = "bp_sound_3",
                    enabled = true,
                    soundName = "Soft Chime",
                    volume = 0.80f,
                ),
            ),
        )

        TOUCH_DOOR -> InteractionRuleSpec(
            scriptName = "Touch Door",
            trigger = InteractionTrigger(type = InteractionTriggerType.TOUCH),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.DoorMotion(
                    id = "bp_door_1",
                    enabled = true,
                    mode = DoorMotionMode.SWING,
                    swingAngleDegrees = 90f,
                    slideDistanceMeters = 1.5f,
                    axis = InteractionAxis.Z,
                ),
            ),
        )

        HOVER_TEXT -> InteractionRuleSpec(
            scriptName = "Hover Text",
            trigger = InteractionTrigger(type = InteractionTriggerType.ON_REZ),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.SetHoverText(
                    id = "bp_hover_1",
                    enabled = true,
                    text = "Welcome to my build!",
                    color = InteractionColor.COOL_WHITE,
                    opacity = 1.0f,
                ),
            ),
        )

        ITEM_GIVER -> InteractionRuleSpec(
            scriptName = "Item Giver",
            trigger = InteractionTrigger(type = InteractionTriggerType.TOUCH),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.GiveInventoryItem(
                    id = "bp_give_1",
                    enabled = true,
                    itemName = "",
                ),
                InteractionAction.ChatMessage(
                    id = "bp_chat_2",
                    enabled = true,
                    delivery = ChatDeliveryMode.WHISPER,
                    channel = 0,
                    message = "Enjoy your item!",
                ),
            ),
        )

        PROXIMITY_GREETER -> InteractionRuleSpec(
            scriptName = "Proximity Greeter",
            trigger = InteractionTrigger(
                type = InteractionTriggerType.PROXIMITY_SENSOR,
                sensorRangeMeters = 10f,
                sensorIntervalSeconds = 5f,
            ),
            access = InteractionAccess.EVERYONE,
            actions = listOf(
                InteractionAction.ChatMessage(
                    id = "bp_greet_1",
                    enabled = true,
                    delivery = ChatDeliveryMode.SAY,
                    channel = 0,
                    message = "Welcome!",
                ),
            ),
        )
    }
}

/** Result of inspecting an LSL script for unmodified Interaction Composer metadata. */
sealed interface InteractionParseResult {
    /** Script matches its composer metadata header and body digest with no manual edits. */
    data class Valid(val spec: InteractionRuleSpec) : InteractionParseResult

    /** Script carries a composer header, but its metadata or LSL body was manually altered. */
    data object ManuallyModified : InteractionParseResult

    /** Script was not created by the Interaction Composer. */
    data object NotComposerScript : InteractionParseResult
}
