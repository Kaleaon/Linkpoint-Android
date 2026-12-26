package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.provider.ProviderFactory
import java.io.File

/**
 * Typed signing credentials resolved for an Android debug or release signing configuration.
 */
data class SigningCredentials(
    val storeFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
) {
    /** Never expose credential material through Gradle diagnostics or nested data classes. */
    override fun toString(): String = "SigningCredentials(<redacted>)"
}

/**
 * Resolved debug and release signing credentials for an Android module.
 */
data class ResolvedAndroidSigningConfig(
    val debug: SigningCredentials?,
    val release: SigningCredentials?,
) {
    val hasDebugSigning: Boolean
        get() = debug != null

    val hasReleaseSigning: Boolean
        get() = release != null
}

/**
 * Typed Gradle extension registered by [AndroidSigningPlugin] as `linkpointSigning`, replacing
 * untyped `project.extra` signing keys.
 */
open class LinkpointAndroidSigningExtension(
    private val resolved: ResolvedAndroidSigningConfig,
) {
    val debug: SigningCredentials?
        get() = resolved.debug

    val release: SigningCredentials?
        get() = resolved.release

    val hasDebugSigning: Boolean
        get() = resolved.hasDebugSigning

    val hasReleaseSigning: Boolean
        get() = resolved.hasReleaseSigning
}

/**
 * Compiled convention plugin (`linkpoint.android-signing`) replacing `gradle/signing.gradle.kts`
 * for `:app`, `:wear`, and `:macrobenchmark`.
 *
 * Resolves external debug and release keystores against `project.isolated.rootProject.projectDirectory`
 * and exposes the typed `linkpointSigning` extension without touching `rootProject` or `project.extra`.
 */
class AndroidSigningPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val rootDir = target.isolated.rootProject.projectDirectory.asFile
        val resolved = resolveAndroidSigningConfig(rootDir = rootDir, providers = target.providers)
        val _ =
            target.extensions.create(
                "linkpointSigning",
                LinkpointAndroidSigningExtension::class.java,
                resolved,
            )
    }
}

internal fun resolveKeystoreFile(
    rootDir: File,
    rawPath: String,
): File {
    val candidate = File(rawPath)
    return if (candidate.isAbsolute) candidate else File(rootDir, rawPath)
}

/**
 * Resolves optional external debug signing and release signing configuration using
 * configuration-cache-safe [ProviderFactory] lookups.
 *
 * - Debug signing reads Gradle properties first, then environment variables
 *   (`DEBUG_KEYSTORE_PATH`, `DEBUG_KEYSTORE_PASSWORD`, `DEBUG_KEY_ALIAS`, `DEBUG_KEY_PASSWORD`).
 *   Partial configuration, keystores inside [rootDir], or missing files fail fast.
 * - Release signing reads environment variables (`RELEASE_KEYSTORE_PATH`,
 *   `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`). When
 *   `-PrequireReleaseSigning=true` is set, missing variables or a missing keystore file fail closed.
 */
fun resolveAndroidSigningConfig(
    rootDir: File,
    providers: ProviderFactory,
): ResolvedAndroidSigningConfig {
    fun optionalDebugSigningInput(name: String): String? = providers.gradleProperty(name).orNull?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }

    val debugKeystorePath = optionalDebugSigningInput("DEBUG_KEYSTORE_PATH")
    val debugKeystorePassword = optionalDebugSigningInput("DEBUG_KEYSTORE_PASSWORD")
    val debugKeyAlias = optionalDebugSigningInput("DEBUG_KEY_ALIAS")
    val debugKeyPassword = optionalDebugSigningInput("DEBUG_KEY_PASSWORD")

    val providedDebugSigningVars =
        listOfNotNull(
            debugKeystorePath?.let { "DEBUG_KEYSTORE_PATH" },
            debugKeystorePassword?.let { "DEBUG_KEYSTORE_PASSWORD" },
            debugKeyAlias?.let { "DEBUG_KEY_ALIAS" },
            debugKeyPassword?.let { "DEBUG_KEY_PASSWORD" },
        )
    val missingDebugSigningVars =
        buildList {
            if (debugKeystorePath == null) add("DEBUG_KEYSTORE_PATH")
            if (debugKeystorePassword == null) add("DEBUG_KEYSTORE_PASSWORD")
            if (debugKeyAlias == null) add("DEBUG_KEY_ALIAS")
            if (debugKeyPassword == null) add("DEBUG_KEY_PASSWORD")
        }

    val debugSigning: SigningCredentials? =
        if (providedDebugSigningVars.isEmpty()) {
            null
        } else if (missingDebugSigningVars.isNotEmpty()) {
            throw GradleException(
                "Partial external debug signing configuration (${providedDebugSigningVars.joinToString(", ")} set), " +
                    "but missing: ${missingDebugSigningVars.joinToString(", ")}. " +
                    "Provide all four DEBUG_KEYSTORE_* values or unset all of them to use ~/.android/debug.keystore.",
            )
        } else {
            val resolvedFile = resolveKeystoreFile(rootDir, debugKeystorePath!!)
            val repoRootCanonical = rootDir.canonicalFile.toPath()
            val keystoreCanonical = resolvedFile.canonicalFile.toPath()
            if (keystoreCanonical.startsWith(repoRootCanonical)) {
                throw GradleException(
                    "External debug keystore (DEBUG_KEYSTORE_PATH) must reside outside the repository tree " +
                        "to prevent accidental commits: ${resolvedFile.path}",
                )
            }
            if (!resolvedFile.isFile) {
                throw GradleException(
                    "External debug signing is configured, but DEBUG_KEYSTORE_PATH does not point to an existing file: " +
                        resolvedFile.path,
                )
            }
            SigningCredentials(
                storeFile = resolvedFile,
                storePassword = debugKeystorePassword!!,
                keyAlias = debugKeyAlias!!,
                keyPassword = debugKeyPassword!!,
            )
        }

    val releaseKeystorePath =
        providers.environmentVariable("RELEASE_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
    val releaseStorePassword =
        providers.environmentVariable("RELEASE_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val releaseKeyAlias =
        providers.environmentVariable("RELEASE_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
    val releaseKeyPassword =
        providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val requireReleaseSigning =
        providers.gradleProperty("requireReleaseSigning").orNull.equals("true", ignoreCase = true)

    val missingReleaseSigningVars =
        buildList {
            if (releaseKeystorePath == null) add("RELEASE_KEYSTORE_PATH")
            if (releaseStorePassword == null) add("RELEASE_STORE_PASSWORD")
            if (releaseKeyAlias == null) add("RELEASE_KEY_ALIAS")
            if (releaseKeyPassword == null) add("RELEASE_KEY_PASSWORD")
        }
    val hasReleaseSigning = missingReleaseSigningVars.isEmpty()
    val releaseKeystoreFile: File? =
        if (hasReleaseSigning) {
            resolveKeystoreFile(rootDir, releaseKeystorePath!!)
        } else {
            null
        }

    if (requireReleaseSigning) {
        if (!hasReleaseSigning) {
            throw GradleException(
                "Release signing is required (-PrequireReleaseSigning=true), " +
                    "but missing environment variable(s): ${missingReleaseSigningVars.joinToString(", ")}",
            )
        }
        if (!releaseKeystoreFile!!.isFile) {
            throw GradleException(
                "Release signing is required (-PrequireReleaseSigning=true), " +
                    "but RELEASE_KEYSTORE_PATH does not point to an existing file.",
            )
        }
    }

    val releaseSigning: SigningCredentials? =
        if (hasReleaseSigning) {
            SigningCredentials(
                storeFile = releaseKeystoreFile!!,
                storePassword = releaseStorePassword!!,
                keyAlias = releaseKeyAlias!!,
                keyPassword = releaseKeyPassword!!,
            )
        } else {
            null
        }

    return ResolvedAndroidSigningConfig(
        debug = debugSigning,
        release = releaseSigning,
    )
}
