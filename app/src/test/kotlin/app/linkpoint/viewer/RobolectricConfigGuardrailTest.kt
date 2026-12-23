package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.File
import java.util.Properties

/**
 * Static guardrail enforcing standardized Robolectric `@Config` usage across `:app` unit tests.
 *
 * All Robolectric tests inherit `sdk=35`, `application=app.linkpoint.viewer.TestLinkpointApp`,
 * and `qualifiers=w411dp-h891dp` from `app/src/test/resources/robolectric.properties`.
 * Explicit `@Config` annotations are reserved for genuine overrides (canonical viewport/mode/locale
 * profiles, custom `application` subclasses, `shadows`, or non-default `fontScale`).
 */
class RobolectricConfigGuardrailTest {

    @Test
    fun robolectricPropertiesDefinesStandardDefaults() {
        val stream = javaClass.classLoader?.getResourceAsStream("robolectric.properties")
        assertNotNull("app/src/test/resources/robolectric.properties must be on test classpath", stream)
        val props = Properties().apply { stream!!.use { load(it) } }
        assertEquals("35", props.getProperty("sdk")?.trim())
        assertEquals(TestLinkpointApp::class.java.name, props.getProperty("application")?.trim())
        assertEquals(DEFAULT_PHONE_QUALIFIERS, props.getProperty("qualifiers")?.trim())
    }

    @Test
    fun allAppUnitTestsUseStandardizedRobolectricConfigs() {
        val classesRoot = resolveCompiledTestClassesRoot()
        val classLoader = javaClass.classLoader
            ?: error("Unable to resolve test ClassLoader")
        val selfClassName = javaClass.name

        val violations = mutableListOf<String>()
        val distinctConfigs = linkedSetOf<String>()
        var scannedClasses = 0

        classesRoot.walkTopDown()
            .filter { it.isFile && it.extension == "class" }
            .sortedBy { it.path }
            .forEach { classFile ->
                val relPath = classFile.relativeTo(classesRoot).invariantSeparatorsPath
                val className = relPath.removeSuffix(".class").replace('/', '.')
                if (className == selfClassName || className.startsWith("$selfClassName\$")) {
                    return@forEach
                }
                val clazz = runCatching {
                    Class.forName(className, false, classLoader)
                }.getOrNull() ?: return@forEach

                scannedClasses++
                clazz.getDeclaredAnnotation(Config::class.java)?.let { cfg ->
                    violations += validateConfig(owner = className, config = cfg)
                    distinctConfigs += canonicalSignature(cfg)
                }
                clazz.declaredMethods
                    .sortedBy { it.name }
                    .forEach { method ->
                        method.getDeclaredAnnotation(Config::class.java)?.let { cfg ->
                            violations += validateConfig(owner = "$className#${method.name}", config = cfg)
                            distinctConfigs += canonicalSignature(cfg)
                        }
                    }
            }

        assertTrue(
            "Expected to scan compiled :app unit test classes under $classesRoot, found $scannedClasses",
            scannedClasses >= 500,
        )
        assertTrue(
            "Robolectric @Config guardrail violations found (${violations.size}):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        assertTrue(
            "Expected at most $MAX_DISTINCT_CONFIG_COMBINATIONS distinct @Config combinations " +
                "across :app unit tests, found ${distinctConfigs.size}:\n" +
                distinctConfigs.sorted().joinToString("\n"),
            distinctConfigs.size <= MAX_DISTINCT_CONFIG_COMBINATIONS,
        )
    }

    @Test
    fun validatorRejectsRedundantDefaultsAndAdHocQualifiers() {
        val redundantSdk = RedundantSdkFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(
            validateConfig("RedundantSdkFixture", redundantSdk).any { it.contains("redundant sdk = [35]") },
        )

        val redundantApp = RedundantAppFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(
            validateConfig("RedundantAppFixture", redundantApp).any {
                it.contains("redundant application = TestLinkpointApp::class")
            },
        )

        val defaultQual = RedundantDefaultQualifierFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(
            validateConfig("RedundantDefaultQualifierFixture", defaultQual).any {
                it.contains("redundant default qualifiers")
            },
        )

        val adHocQual = AdHocQualifierFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(
            validateConfig("AdHocQualifierFixture", adHocQual).any {
                it.contains("unapproved ad-hoc qualifiers")
            },
        )

        val adHocDesktopQual = AdHocDesktopQualifierFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(
            validateConfig("AdHocDesktopQualifierFixture", adHocDesktopQual).any {
                it.contains("unapproved ad-hoc qualifiers")
            },
        )

        val emptyConfig = EmptyConfigFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(
            validateConfig("EmptyConfigFixture", emptyConfig).any {
                it.contains("empty @Config")
            },
        )
    }

    @Test
    fun validatorAllowsCanonicalOverrides() {
        val validQualifier = ValidCanonicalQualifierFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(validateConfig("ValidCanonicalQualifierFixture", validQualifier).isEmpty())

        val validDesktopQualifier =
            ValidDesktopCanonicalQualifierFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(validateConfig("ValidDesktopCanonicalQualifierFixture", validDesktopQualifier).isEmpty())

        val validFontScale = ValidFontScaleFixture::class.java.getDeclaredAnnotation(Config::class.java)!!
        assertTrue(validateConfig("ValidFontScaleFixture", validFontScale).isEmpty())
    }

    private fun resolveCompiledTestClassesRoot(): File {
        val location = javaClass.protectionDomain?.codeSource?.location
            ?: error("Unable to resolve compiled test classes root from protectionDomain")
        val root = File(location.toURI())
        assertTrue("Compiled test classes root does not exist: $root", root.isDirectory)
        return root
    }

    private fun validateConfig(owner: String, config: Config): List<String> {
        val errors = mutableListOf<String>()

        if (config.sdk.contains(DEFAULT_SDK)) {
            errors += "$owner: redundant sdk = [35] (already set in robolectric.properties)"
        }
        if (config.application.java == TestLinkpointApp::class.java) {
            errors += "$owner: redundant application = TestLinkpointApp::class (already set in robolectric.properties)"
        }
        if (config.qualifiers == DEFAULT_PHONE_QUALIFIERS) {
            errors += "$owner: redundant default qualifiers = \"$DEFAULT_PHONE_QUALIFIERS\" " +
                "(already set in robolectric.properties)"
        } else if (config.qualifiers.isNotEmpty() && config.qualifiers !in CANONICAL_QUALIFIERS) {
            errors += "$owner: unapproved ad-hoc qualifiers = \"${config.qualifiers}\". " +
                "Use one of $CANONICAL_QUALIFIERS, omit @Config for default phone ($DEFAULT_PHONE_QUALIFIERS), " +
                "or call RuntimeEnvironment.setQualifiers(...) inside a single edge-case test."
        }

        if (config == EMPTY_CONFIG_DEFAULTS) {
            errors += "$owner: empty @Config() annotation; remove it to inherit robolectric.properties defaults"
        }

        return errors
    }

    private fun canonicalSignature(config: Config): String {
        val parts = mutableListOf<String>()
        if (config.sdk.isNotEmpty()) parts += "sdk=${config.sdk.joinToString(",", "[", "]")}"
        if (config.minSdk != Config.DEFAULT_VALUE_INT) parts += "minSdk=${config.minSdk}"
        if (config.maxSdk != Config.DEFAULT_VALUE_INT) parts += "maxSdk=${config.maxSdk}"
        if (config.application.java != Config.DEFAULT_APPLICATION) {
            parts += "application=${config.application.java.name}"
        }
        if (config.qualifiers != Config.DEFAULT_QUALIFIERS) parts += "qualifiers=\"${config.qualifiers}\""
        if (config.shadows.isNotEmpty()) {
            parts += "shadows=${config.shadows.map { it.java.name }.sorted().joinToString(",", "[", "]")}"
        }
        if (config.fontScale != Config.DEFAULT_FONT_SCALE) parts += "fontScale=${config.fontScale}"
        if (config.instrumentedPackages.isNotEmpty()) {
            parts += "instrumentedPackages=${config.instrumentedPackages.sorted().joinToString(",", "[", "]")}"
        }
        if (config.manifest != Config.DEFAULT_MANIFEST_NAME) parts += "manifest=\"${config.manifest}\""
        return "@Config(${parts.joinToString(", ")})"
    }

    @Config(sdk = [35])
    private class RedundantSdkFixture

    @Config(application = TestLinkpointApp::class)
    private class RedundantAppFixture

    @Config(qualifiers = DEFAULT_PHONE_QUALIFIERS)
    private class RedundantDefaultQualifierFixture

    @Config(qualifiers = "w412dp-h915dp")
    private class AdHocQualifierFixture

    @Config(qualifiers = "w1920dp-h1080dp-land")
    private class AdHocDesktopQualifierFixture

    @Config
    private class EmptyConfigFixture

    @Config(qualifiers = "w1024dp-h768dp-land")
    private class ValidCanonicalQualifierFixture

    @Config(qualifiers = "w1440dp-h900dp-land")
    private class ValidDesktopCanonicalQualifierFixture

    @Config(fontScale = 2.0f)
    private class ValidFontScaleFixture

    companion object {
        const val DEFAULT_SDK = 35
        const val DEFAULT_PHONE_QUALIFIERS = "w411dp-h891dp"
        const val MAX_DISTINCT_CONFIG_COMBINATIONS = 25

        private val EMPTY_CONFIG_DEFAULTS: Config =
            EmptyConfigFixture::class.java.getDeclaredAnnotation(Config::class.java)!!

        /**
         * Documented canonical `@Config(qualifiers = ...)` profiles:
         * - Ultra-compact flip phone (Schok SC3218): `w320dp-h533dp`
         * - Compact phone: `w360dp-h800dp`
         * - Compact phone landscape: `w640dp-h360dp-land`
         * - Standard phone (visual snapshot goldens): `w412dp-h915dp-port`
         * - Tall phone: `w480dp-h1400dp`
         * - Foldable book posture: `w600dp-h900dp-port`
         * - Foldable tabletop posture: `w600dp-h800dp-port`
         * - Tablet portrait (WindowWidthSizeClass.Medium): `w720dp-h900dp-port`, `w768dp-h1024dp-port`, `w800dp-h1280dp-port`
         * - Tablet portrait (840dp split breakpoint): `w840dp-h1200dp-port`
         * - Expanded landscape (840dp split breakpoint): `w840dp-h768dp-land`, `w840dp-h900dp-land`
         * - Tablet landscape (WindowWidthSizeClass.Expanded): `w1024dp-h768dp-land`, `w1280dp-h800dp-land`
         * - Desktop landscape (1440x900 canonical floater workspace): `w1440dp-h900dp-land`
         * - Night mode overlay: `+night`
         * - Locale overlays: `+de`, `+es`, `+fr`, `+ja`
         */
        val CANONICAL_QUALIFIERS: Set<String> = setOf(
            "w320dp-h533dp",
            "w360dp-h800dp",
            "w640dp-h360dp-land",
            "w412dp-h915dp-port",
            "w480dp-h1400dp",
            "w600dp-h900dp-port",
            "w600dp-h800dp-port",
            "w720dp-h900dp-port",
            "w768dp-h1024dp-port",
            "w800dp-h1280dp-port",
            "w840dp-h1200dp-port",
            "w840dp-h768dp-land",
            "w840dp-h900dp-land",
            "w1024dp-h768dp-land",
            "w1280dp-h800dp-land",
            "w1440dp-h900dp-land",
            "+night",
            "+de",
            "+es",
            "+fr",
            "+ja",
        )
    }
}
