package app.linkpoint.core

/**
 * Viewer identity (TPV_COMPLIANCE.md section 1). The login channel must be our own registered
 * name and the version must reflect the actual build. [VERSION] here is only the FALLBACK used
 * when a caller does not supply a build version: the shipping shells pass their real stamped
 * build version (Android: `BuildConfig.VERSION_NAME`, set by CI to `2.0.0.<run>`) through
 * `LoginRequest.viewerVersion`, and that is what login actually sends. Everything that sends
 * or displays the identity reads it from here or from that request field.
 */
object ViewerIdentity {
    const val CHANNEL = "Linkpoint Viewer"
    const val BASE_VERSION = "2.0.0"
    const val BUILD_RUN = 27
    const val VERSION = "2.0.0.27"
    const val VERSION_CODE = 1027
    const val IDENTITY = "$CHANNEL $VERSION"
}
