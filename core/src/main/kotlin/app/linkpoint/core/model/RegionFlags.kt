package app.linkpoint.core.model

/** Standard Second Life region and estate flag bitmasks (`llregionflags.h`). */
object RegionFlags {
    const val ALLOW_DAMAGE: Long = 1L shl 0
    const val ALLOW_LANDMARK: Long = 1L shl 1
    const val ALLOW_SET_HOME: Long = 1L shl 2
    const val RESET_HOME_ON_TELEPORT: Long = 1L shl 3
    const val SUN_FIXED: Long = 1L shl 4
    const val ALLOW_ACCESS_OVERRIDE: Long = 1L shl 5
    const val BLOCK_TERRAFORM: Long = 1L shl 6
    const val BLOCK_LAND_RESELL: Long = 1L shl 7
    const val SANDBOX: Long = 1L shl 8
    const val ALLOW_ENVIRONMENT_OVERRIDE: Long = 1L shl 9
    const val DISABLE_COLLISIONS: Long = 1L shl 12
    const val DISABLE_SCRIPTS: Long = 1L shl 13
    const val DISABLE_PHYSICS: Long = 1L shl 14
    const val EXTERNALLY_VISIBLE: Long = 1L shl 15
    const val MAINLAND_VISIBLE: Long = 1L shl 16
    const val PUBLIC_ALLOWED: Long = 1L shl 17
    const val BLOCK_DWELL: Long = 1L shl 18
    const val NO_FLY: Long = 1L shl 19
    const val ALLOW_DIRECT_TELEPORT: Long = 1L shl 20
    const val ESTATE_SKIP_SCRIPTS: Long = 1L shl 21
    const val RESTRICT_PUSHOBJECT: Long = 1L shl 22
    const val DENY_ANONYMOUS: Long = 1L shl 23
    const val ALLOW_PARCEL_CHANGES: Long = 1L shl 26
    const val BLOCK_FLYOVER: Long = 1L shl 27
    const val ALLOW_VOICE: Long = 1L shl 28
    const val BLOCK_PARCEL_SEARCH: Long = 1L shl 29
    const val DENY_AGEUNVERIFIED: Long = 1L shl 30
    const val DENY_BOTS: Long = 1L shl 31
}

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
