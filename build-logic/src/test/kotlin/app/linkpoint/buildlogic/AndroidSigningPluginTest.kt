package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

class AndroidSigningPluginTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakeProviders(
        gradleProperties: Map<String, String> = emptyMap(),
        envVars: Map<String, String> = emptyMap(),
    ): ProviderFactory {
        val delegate = ProjectBuilder.builder().build().providers
        return Proxy.newProxyInstance(
            ProviderFactory::class.java.classLoader,
            arrayOf(ProviderFactory::class.java),
        ) { _, method, args ->
            when (method.name) {
                "gradleProperty" -> {
                    val name = args!![0] as String
                    val value = gradleProperties[name]
                    if (value != null) delegate.provider { value } else emptyStringProvider(delegate)
                }

                "environmentVariable" -> {
                    val name = args!![0] as String
                    val value = envVars[name]
                    if (value != null) delegate.provider { value } else emptyStringProvider(delegate)
                }

                else -> method.invoke(delegate, *(args ?: emptyArray()))
            }
        } as ProviderFactory
    }

    private fun emptyStringProvider(providers: ProviderFactory): Provider<String> = providers.provider { "" }.filter { false }

    @Test
    fun signingCredentialsAndContainingConfigNeverStringifySecrets() {
        val debug = SigningCredentials(
            File("debug-path-sentinel"),
            "debug-store-sentinel",
            "debug-alias-sentinel",
            "debug-key-sentinel",
        )
        val release = SigningCredentials(
            File("release-path-sentinel"),
            "release-store-sentinel",
            "release-alias-sentinel",
            "release-key-sentinel",
        )
        val config = ResolvedAndroidSigningConfig(debug = debug, release = release)
        val extension = LinkpointAndroidSigningExtension(config)
        val rendered = listOf(debug, release, config, extension.debug, extension.release).joinToString()
        val sentinels = listOf(
            "debug-path-sentinel",
            "debug-store-sentinel",
            "debug-alias-sentinel",
            "debug-key-sentinel",
            "release-path-sentinel",
            "release-store-sentinel",
            "release-alias-sentinel",
            "release-key-sentinel",
        )
        for (sentinel in sentinels) {
            assertFalse("Signing diagnostic exposed a credential field", rendered.contains(sentinel))
        }
        assertEquals("SigningCredentials(<redacted>)", debug.toString())
        assertEquals("SigningCredentials(<redacted>)", release.toString())
        // AGP still receives the original values through explicit property access.
        assertEquals("debug-store-sentinel", extension.debug?.storePassword)
        assertEquals("release-key-sentinel", extension.release?.keyPassword)
    }

    @Test
    fun defaultUnconfiguredSigningReturnsNullDebugAndRelease() {
        val repoRoot = tempFolder.newFolder("repo")
        val resolved = resolveAndroidSigningConfig(repoRoot, fakeProviders())

        assertFalse(resolved.hasDebugSigning)
        assertFalse(resolved.hasReleaseSigning)
        assertNull(resolved.debug)
        assertNull(resolved.release)
    }

    @Test
    fun partialDebugSigningConfigFailsFastListingProvidedAndMissingVars() {
        val repoRoot = tempFolder.newFolder("repo")
        val providers =
            fakeProviders(
                gradleProperties =
                mapOf(
                    "DEBUG_KEYSTORE_PATH" to "/tmp/nonexistent.keystore",
                    "DEBUG_KEY_ALIAS" to "debug",
                ),
            )

        try {
            val _ = resolveAndroidSigningConfig(repoRoot, providers)
            fail("Expected GradleException for partial debug signing config")
        } catch (e: GradleException) {
            assertTrue(e.message.orEmpty().contains("Partial external debug signing configuration"))
            assertTrue(e.message.orEmpty().contains("DEBUG_KEYSTORE_PATH"))
            assertTrue(e.message.orEmpty().contains("DEBUG_KEY_ALIAS"))
            assertTrue(e.message.orEmpty().contains("DEBUG_KEYSTORE_PASSWORD"))
            assertTrue(e.message.orEmpty().contains("DEBUG_KEY_PASSWORD"))
        }
    }

    @Test
    fun inRepoDebugKeystoreIsRejectedForDirectAndNestedPaths() {
        val repoRoot = tempFolder.newFolder("repo")
        val inRepoKeystore = File(repoRoot, "app/debug.keystore").apply {
            parentFile.mkdirs()
            writeText("dummy")
        }
        val providers =
            fakeProviders(
                gradleProperties =
                mapOf(
                    "DEBUG_KEYSTORE_PATH" to "app/debug.keystore",
                    "DEBUG_KEYSTORE_PASSWORD" to "storepass",
                    "DEBUG_KEY_ALIAS" to "alias",
                    "DEBUG_KEY_PASSWORD" to "keypass",
                ),
            )

        try {
            val _ = resolveAndroidSigningConfig(repoRoot, providers)
            fail("Expected GradleException for in-repo debug keystore")
        } catch (e: GradleException) {
            assertTrue(e.message.orEmpty().contains("must reside outside the repository tree"))
            assertTrue(e.message.orEmpty().contains(inRepoKeystore.name))
        }
    }

    @Test
    fun inRepoDebugKeystoreViaParentTraversalIsRejected() {
        val repoRoot = tempFolder.newFolder("repo")
        val inRepoKeystore = File(repoRoot, "debug.keystore").apply { writeText("dummy") }
        val traversalPath = "../${repoRoot.name}/${inRepoKeystore.name}"
        val providers =
            fakeProviders(
                envVars =
                mapOf(
                    "DEBUG_KEYSTORE_PATH" to traversalPath,
                    "DEBUG_KEYSTORE_PASSWORD" to "storepass",
                    "DEBUG_KEY_ALIAS" to "alias",
                    "DEBUG_KEY_PASSWORD" to "keypass",
                ),
            )

        try {
            val _ = resolveAndroidSigningConfig(repoRoot, providers)
            fail("Expected GradleException for traversal into repo tree")
        } catch (e: GradleException) {
            assertTrue(e.message.orEmpty().contains("must reside outside the repository tree"))
        }
    }

    @Test
    fun missingExternalDebugKeystoreFileFailsFast() {
        val repoRoot = tempFolder.newFolder("repo")
        val externalDir = tempFolder.newFolder("external")
        val missingKeystore = File(externalDir, "missing.keystore")
        val providers =
            fakeProviders(
                gradleProperties =
                mapOf(
                    "DEBUG_KEYSTORE_PATH" to missingKeystore.absolutePath,
                    "DEBUG_KEYSTORE_PASSWORD" to "storepass",
                    "DEBUG_KEY_ALIAS" to "alias",
                    "DEBUG_KEY_PASSWORD" to "keypass",
                ),
            )

        try {
            val _ = resolveAndroidSigningConfig(repoRoot, providers)
            fail("Expected GradleException for missing debug keystore file")
        } catch (e: GradleException) {
            assertTrue(e.message.orEmpty().contains("does not point to an existing file"))
        }
    }

    @Test
    fun validExternalDebugKeystoreResolvesWithGradlePropertyPrecedenceOverEnv() {
        val repoRoot = tempFolder.newFolder("repo")
        val externalDir = tempFolder.newFolder("external")
        val externalKeystore = File(externalDir, "debug.keystore").apply { writeText("dummy") }
        val providers =
            fakeProviders(
                gradleProperties =
                mapOf(
                    "DEBUG_KEYSTORE_PATH" to externalKeystore.absolutePath,
                    "DEBUG_KEY_ALIAS" to "prop-alias",
                ),
                envVars =
                mapOf(
                    "DEBUG_KEYSTORE_PASSWORD" to "env-storepass",
                    "DEBUG_KEY_ALIAS" to "env-alias",
                    "DEBUG_KEY_PASSWORD" to "env-keypass",
                ),
            )

        val resolved = resolveAndroidSigningConfig(repoRoot, providers)

        assertTrue(resolved.hasDebugSigning)
        assertFalse(resolved.hasReleaseSigning)
        assertEquals(externalKeystore, resolved.debug?.storeFile)
        assertEquals("env-storepass", resolved.debug?.storePassword)
        assertEquals("prop-alias", resolved.debug?.keyAlias)
        assertEquals("env-keypass", resolved.debug?.keyPassword)
    }

    @Test
    fun requireReleaseSigningFailsClosedWhenEnvVarsMissing() {
        val repoRoot = tempFolder.newFolder("repo")
        val providers =
            fakeProviders(
                gradleProperties = mapOf("requireReleaseSigning" to "true"),
                envVars = mapOf("RELEASE_KEYSTORE_PATH" to "/tmp/release.jks"),
            )

        try {
            val _ = resolveAndroidSigningConfig(repoRoot, providers)
            fail("Expected GradleException when requireReleaseSigning=true and env vars are missing")
        } catch (e: GradleException) {
            assertTrue(e.message.orEmpty().contains("Release signing is required"))
            assertTrue(e.message.orEmpty().contains("RELEASE_STORE_PASSWORD"))
            assertTrue(e.message.orEmpty().contains("RELEASE_KEY_ALIAS"))
            assertTrue(e.message.orEmpty().contains("RELEASE_KEY_PASSWORD"))
        }
    }

    @Test
    fun requireReleaseSigningFailsClosedWhenKeystoreFileMissing() {
        val repoRoot = tempFolder.newFolder("repo")
        val externalDir = tempFolder.newFolder("external")
        val missingReleaseKeystore = File(externalDir, "missing-release.jks")
        val providers =
            fakeProviders(
                gradleProperties = mapOf("requireReleaseSigning" to "true"),
                envVars =
                mapOf(
                    "RELEASE_KEYSTORE_PATH" to missingReleaseKeystore.absolutePath,
                    "RELEASE_STORE_PASSWORD" to "rel-storepass",
                    "RELEASE_KEY_ALIAS" to "rel-alias",
                    "RELEASE_KEY_PASSWORD" to "rel-keypass",
                ),
            )

        try {
            val _ = resolveAndroidSigningConfig(repoRoot, providers)
            fail("Expected GradleException when requireReleaseSigning=true and keystore file is missing")
        } catch (e: GradleException) {
            assertTrue(e.message.orEmpty().contains("RELEASE_KEYSTORE_PATH does not point to an existing file"))
        }
    }

    @Test
    fun validReleaseSigningResolvesWithRequireReleaseSigningTrue() {
        val repoRoot = tempFolder.newFolder("repo")
        val externalDir = tempFolder.newFolder("external")
        val releaseKeystore = File(externalDir, "release.jks").apply { writeText("dummy") }
        val providers =
            fakeProviders(
                gradleProperties = mapOf("requireReleaseSigning" to "true"),
                envVars =
                mapOf(
                    "RELEASE_KEYSTORE_PATH" to releaseKeystore.absolutePath,
                    "RELEASE_STORE_PASSWORD" to "rel-storepass",
                    "RELEASE_KEY_ALIAS" to "rel-alias",
                    "RELEASE_KEY_PASSWORD" to "rel-keypass",
                ),
            )

        val resolved = resolveAndroidSigningConfig(repoRoot, providers)

        assertFalse(resolved.hasDebugSigning)
        assertTrue(resolved.hasReleaseSigning)
        assertEquals(releaseKeystore, resolved.release?.storeFile)
        assertEquals("rel-storepass", resolved.release?.storePassword)
        assertEquals("rel-alias", resolved.release?.keyAlias)
        assertEquals("rel-keypass", resolved.release?.keyPassword)
    }

    @Test
    fun applyingPluginRegistersTypedExtensionWithoutMutatingExtraProperties() {
        val project = ProjectBuilder.builder().withProjectDir(tempFolder.newFolder("proj")).build()
        project.pluginManager.apply("linkpoint.android-signing")

        val ext = project.extensions.findByType(LinkpointAndroidSigningExtension::class.java)
        assertNotNull("Expected linkpointSigning extension to be registered", ext)
        assertFalse(ext!!.hasDebugSigning)
        assertFalse(ext.hasReleaseSigning)
        assertFalse(project.extensions.extraProperties.has("linkpointHasDebugSigning"))
        assertFalse(project.extensions.extraProperties.has("linkpointHasReleaseSigning"))
    }
}
