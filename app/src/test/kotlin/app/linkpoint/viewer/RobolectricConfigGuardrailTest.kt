package app.linkpoint.viewer

import app.linkpoint.core.RobolectricViewportScanner
import app.linkpoint.core.UiSourceRootManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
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
        // Distinct @Config combinations (${distinctConfigs.size}) are informational only; no count ceiling.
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

    @Test
    fun allAppRobolectricTestsFitWithinEffectiveWindowQualifiers() {
        val errors = RobolectricViewportScanner.verifyAppRobolectricViewports(
            canonicalQualifiers = CANONICAL_QUALIFIERS,
        )
        assertTrue(
            "Robolectric viewport-vs-qualifier guardrail violations found (${errors.size}):\n" +
                errors.joinToString("\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun viewportScannerRejectsOversizedModifierSizeAgainstDefaultAndClassQualifiers() {
        val defaultBounds = RobolectricViewportScanner.parseQualifierBounds(DEFAULT_PHONE_QUALIFIERS)!!
        val unannotatedSample =
            """
            package app.linkpoint.viewer.ui
            class SampleDesktopRobolectricTest {
                @Test
                fun clampedDesktopBar() {
                    Box(modifier = Modifier.size(width = 1280.dp, height = 800.dp)) {}
                }
            }
            """.trimIndent()

        val defaultViolations = RobolectricViewportScanner.scanSource(
            filePath = "SampleDesktopRobolectricTest.kt",
            source = unannotatedSample,
            defaultBounds = defaultBounds,
            canonicalQualifiers = CANONICAL_QUALIFIERS,
        )
        assertEquals(1, defaultViolations.size)
        assertEquals("clampedDesktopBar", defaultViolations.single().methodName)
        assertEquals("w1280dp-h800dp-land", defaultViolations.single().recommendedQualifier)
        assertTrue(defaultViolations.single().toString().contains("w1280dp-h800dp-land"))

        val classClampedSample =
            """
            package app.linkpoint.viewer.ui
            @Config(qualifiers = "w1024dp-h768dp-land")
            class SampleWideDesktopRobolectricTest {
                @Test
                fun clamped1440DesktopShell() {
                    Box(Modifier.size(1440.dp, 900.dp)) {}
                }
            }
            """.trimIndent()

        val classViolations = RobolectricViewportScanner.scanSource(
            filePath = "SampleWideDesktopRobolectricTest.kt",
            source = classClampedSample,
            defaultBounds = defaultBounds,
            canonicalQualifiers = CANONICAL_QUALIFIERS,
        )
        assertEquals(1, classViolations.size)
        assertEquals("clamped1440DesktopShell", classViolations.single().methodName)
        assertEquals("w1440dp-h900dp-land", classViolations.single().recommendedQualifier)
    }

    @Test
    fun viewportScannerAllowsQualifiedOverlayAndRuntimeSetQualifiersTests() {
        val defaultBounds = RobolectricViewportScanner.parseQualifierBounds(DEFAULT_PHONE_QUALIFIERS)!!
        val validSample =
            """
            package app.linkpoint.viewer.ui
            @Config(qualifiers = "w1024dp-h768dp-land")
            class SampleValidDesktopRobolectricTest {
                @Test
                fun fitsClassQualifier() {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {}
                }

                @Test
                @Config(qualifiers = "+de")
                fun overlayPreservesClassQualifier() {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {}
                }

                @Test
                @Config(qualifiers = "w1440dp-h900dp-land")
                fun methodLevelQualifierUnclamps1440() {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {}
                }

                @Test
                fun runtimeSetQualifiersUnclamps1440() {
                    RuntimeEnvironment.setQualifiers("w1440dp-h900dp-land")
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {}
                }
            }
            """.trimIndent()

        val violations = RobolectricViewportScanner.scanSource(
            filePath = "SampleValidDesktopRobolectricTest.kt",
            source = validSample,
            defaultBounds = defaultBounds,
            canonicalQualifiers = CANONICAL_QUALIFIERS,
        )
        assertTrue("Expected no violations, got: $violations", violations.isEmpty())
    }

    @Test
    fun viewportScannerDetectsMultiLineModifierSizeCallsWithStartLineAndMethod() {
        val defaultBounds = RobolectricViewportScanner.parseQualifierBounds(DEFAULT_PHONE_QUALIFIERS)!!
        val multiLineSample =
            """
            package app.linkpoint.viewer.ui
            class SampleMultiLineTest {
                @Test
                fun positionalMultiLineClamped() {
                    Box(
                        modifier = Modifier.size(
                            1280.dp,
                            800.dp,
                        ),
                    ) {}
                }

                @Test
                fun namedWidthHeightMultiLineClamped() {
                    Box(
                        modifier = Modifier.size(
                            width = 840.dp,
                            height = 640.dp,
                        ),
                    ) {}
                }

                @Test
                fun namedHeightWidthMultiLineClamped() {
                    Box(
                        modifier = Modifier.size(
                            height = 900.dp,
                            width = 1440.dp,
                        ),
                    ) {}
                }

                @Test
                fun commentedMultiLineIgnored() {
                    /*
                    Box(
                        modifier = Modifier.size(
                            width = 1440.dp,
                            height = 900.dp,
                        ),
                    ) {}
                    */
                }
            }
            """.trimIndent()

        val violations = RobolectricViewportScanner.scanSource(
            filePath = "app/src/test/kotlin/app/linkpoint/viewer/ui/SampleMultiLineTest.kt",
            source = multiLineSample,
            defaultBounds = defaultBounds,
            canonicalQualifiers = CANONICAL_QUALIFIERS,
        )
        assertEquals("Expected 3 multi-line violations, got: $violations", 3, violations.size)

        assertEquals("positionalMultiLineClamped", violations[0].methodName)
        assertEquals(6, violations[0].lineNumber)
        assertEquals(1280, violations[0].requestedWidthDp)
        assertEquals(800, violations[0].requestedHeightDp)
        assertEquals("w1280dp-h800dp-land", violations[0].recommendedQualifier)

        assertEquals("namedWidthHeightMultiLineClamped", violations[1].methodName)
        assertEquals(16, violations[1].lineNumber)
        assertEquals(840, violations[1].requestedWidthDp)
        assertEquals(640, violations[1].requestedHeightDp)
        assertEquals("w840dp-h768dp-land", violations[1].recommendedQualifier)

        assertEquals("namedHeightWidthMultiLineClamped", violations[2].methodName)
        assertEquals(26, violations[2].lineNumber)
        assertEquals(1440, violations[2].requestedWidthDp)
        assertEquals(900, violations[2].requestedHeightDp)
        assertEquals("w1440dp-h900dp-land", violations[2].recommendedQualifier)
    }

    @Test
    fun viewportScannerSelectsByRobolectricRunnerAndResolvesPerModuleDefaultBounds() {
        val tempRepo = Files.createTempDirectory("robolectric-viewport-scanner-test").toFile()
        fun ensureParent(file: File) {
            val parent = requireNotNull(file.parentFile)
            check(parent.mkdirs() || parent.isDirectory)
        }
        try {
            val manifestFile = File(tempRepo, UiSourceRootManifest.MANIFEST_REL_PATH)
            ensureParent(manifestFile)
            manifestFile.writeText(
                """
                {
                  "schema_version": 1,
                  "ui_kotlin_source_roots": [
                    "app/src/main/kotlin/app/linkpoint/viewer/ui",
                    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-no-props/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )

            // :app with explicit robolectric.properties (w411dp-h891dp)
            val appProps = File(tempRepo, "app/src/test/resources/robolectric.properties")
            ensureParent(appProps)
            appProps.writeText("qualifiers=w411dp-h891dp\n")

            // :viewer-ui-components with explicit robolectric.properties (w411dp-h891dp)
            val componentsProps = File(tempRepo, "viewer-ui-components/src/test/resources/robolectric.properties")
            ensureParent(componentsProps)
            componentsProps.writeText("qualifiers=w411dp-h891dp\n")

            // :feature-no-props intentionally has NO robolectric.properties -> 320dp x 470dp fallback
            assertEquals(
                RobolectricViewportScanner.ViewportBounds(411, 891),
                RobolectricViewportScanner.readModuleDefaultBounds(File(tempRepo, "app")),
            )
            assertEquals(
                RobolectricViewportScanner.ROBOLECTRIC_FALLBACK_BOUNDS,
                RobolectricViewportScanner.readModuleDefaultBounds(File(tempRepo, "feature-no-props")),
            )

            // Non-RobolectricTest.kt suffix files that declare @RunWith(RobolectricTestRunner::class) must be scanned.
            val snapshotTest = File(
                tempRepo,
                "app/src/test/kotlin/app/linkpoint/viewer/ui/DesktopVisualSnapshotTest.kt",
            )
            ensureParent(snapshotTest)
            snapshotTest.writeText(
                """
                package app.linkpoint.viewer.ui
                @RunWith(RobolectricTestRunner::class)
                class DesktopVisualSnapshotTest {
                    @Test
                    fun clampedSnapshot() {
                        Box(Modifier.size(1280.dp, 800.dp)) {}
                    }
                }
                """.trimIndent(),
            )

            // Plain JUnit test without @RunWith(RobolectricTestRunner::class) must be skipped.
            val plainUnitSource =
                """
                package app.linkpoint.viewer.ui
                // @RunWith(RobolectricTestRunner::class)
                class PlainUnitTest {
                    @Test
                    fun notRobolectric() {
                        Box(Modifier.size(1280.dp, 800.dp)) {}
                    }
                }
                """.trimIndent()
            val plainUnitTest = File(
                tempRepo,
                "app/src/test/kotlin/app/linkpoint/viewer/ui/PlainUnitTest.kt",
            )
            plainUnitTest.writeText(plainUnitSource)
            assertFalse(RobolectricViewportScanner.isRobolectricTestSource(plainUnitSource))

            // Same package-relative path in two different modules must produce distinct repo-relative keys.
            val componentsTest = File(
                tempRepo,
                "viewer-ui-components/src/test/kotlin/app/linkpoint/viewer/ui/SharedNameHostTest.kt",
            )
            ensureParent(componentsTest)
            componentsTest.writeText(
                """
                package app.linkpoint.viewer.ui
                @RunWith(RobolectricTestRunner::class)
                class SharedNameHostTest {
                    @Test
                    fun fits411x891() {
                        Box(Modifier.size(360.dp, 500.dp)) {}
                    }
                }
                """.trimIndent(),
            )

            val noPropsTest = File(
                tempRepo,
                "feature-no-props/src/test/kotlin/app/linkpoint/viewer/ui/SharedNameHostTest.kt",
            )
            ensureParent(noPropsTest)
            noPropsTest.writeText(
                """
                package app.linkpoint.viewer.ui
                @RunWith(RobolectricTestRunner::class)
                class SharedNameHostTest {
                    @Test
                    fun exceedsFallback320x470() {
                        Box(Modifier.size(360.dp, 500.dp)) {}
                    }
                }
                """.trimIndent(),
            )

            val errors = RobolectricViewportScanner.verifyAppRobolectricViewports(
                canonicalQualifiers = CANONICAL_QUALIFIERS,
                repoRoot = tempRepo,
                legacyBaseline = emptyMap(),
            )
            assertEquals("Expected 2 violations across temp modules, got: $errors", 2, errors.size)
            assertTrue(
                "Expected repo-relative path for *VisualSnapshotTest.kt, got: $errors",
                errors.any {
                    it.startsWith("app/src/test/kotlin/app/linkpoint/viewer/ui/DesktopVisualSnapshotTest.kt:")
                },
            )
            assertTrue(
                "Expected repo-relative path and 320dp x 470dp fallback for module without properties, got: $errors",
                errors.any {
                    it.startsWith("feature-no-props/src/test/kotlin/app/linkpoint/viewer/ui/SharedNameHostTest.kt:") &&
                        it.contains("320dp x 470dp")
                },
            )
        } finally {
            val _ = tempRepo.deleteRecursively()
        }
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
