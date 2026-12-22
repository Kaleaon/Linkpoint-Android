package app.linkpoint.core.model

/** Bitmask flags for outgoing `EstateOwnerMessage("estateaccessdelta", ...)` commands (`llregionflags.h`). */
object EstateAccessDeltaFlags {
    const val APPLY_TO_ALL_ESTATES: Int = 1
    const val APPLY_TO_MANAGED_ESTATES: Int = 2
    const val ALLOWED_AGENT_ADD: Int = 4
    const val ALLOWED_AGENT_REMOVE: Int = 8
    const val ALLOWED_GROUP_ADD: Int = 16
    const val ALLOWED_GROUP_REMOVE: Int = 32
    const val BANNED_AGENT_ADD: Int = 64
    const val BANNED_AGENT_REMOVE: Int = 128
    const val MANAGER_ADD: Int = 256
    const val MANAGER_REMOVE: Int = 512
    const val NO_REPLY: Int = 1024
}

/**
 * Bitmask flags for outgoing `SimWideDeletes` (Low 129) and
 * `EstateOwnerMessage("estateobjectreturn", ...)` commands (`llregionflags.h`).
 */
object SimWideDeletesFlags {
    const val OTHERS_LAND_ONLY: Int = 1 shl 0
    const val ALWAYS_RETURN_OBJECTS: Int = 1 shl 1
    const val SCRIPTED_ONLY: Int = 1 shl 2
}

/** Bitmask flags carried in incoming `EstateOwnerMessage("setaccess", ...)` replies. */
object EstateAccessListFlags {
    const val ALLOWED_AGENTS: Int = 1
    const val ALLOWED_GROUPS: Int = 2
    const val BANNED_AGENTS: Int = 4
    const val MANAGERS: Int = 8
}
