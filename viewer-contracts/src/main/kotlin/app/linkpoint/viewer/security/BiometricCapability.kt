package app.linkpoint.viewer.security

/** Device capability for biometric or lock-screen device credential confirmation. */
enum class BiometricCapability {
    /** Strong biometric or device credential is enrolled and ready to prompt. */
    AVAILABLE,

    /** Hardware/framework supports authentication, but no biometric or screen lock is enrolled. */
    NONE_ENROLLED,

    /** Device has no biometric/credential hardware or hardware is currently unavailable. */
    NO_HARDWARE,

    /** System security update is required before biometric authentication can be used. */
    SECURITY_UPDATE_REQUIRED,

    /** Authentication status cannot be determined or host Activity is unavailable. */
    UNAVAILABLE,
    ;

    val isAvailable: Boolean
        get() = this == AVAILABLE
}
