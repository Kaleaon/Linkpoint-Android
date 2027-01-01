package app.linkpoint.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Composable opt-in convention plugin (`linkpoint.android-library-robolectric`) for Android
 * library modules whose unit tests require Robolectric.
 *
 * Composes on top of [AndroidLibraryConventionPlugin] (`linkpoint.android-library`), applies
 * `linkpoint.robolectric-test-limiter`, enables Android resource packaging for unit tests,
 * restores the `1536m` default worker heap and `1024m` Metaspace cap with `300` `forkEvery`,
 * and wires offline Robolectric dependency staging via [RobolectricOfflineArgProvider].
 */
class AndroidLibraryRobolectricConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("linkpoint.android-library")
        target.pluginManager.apply("linkpoint.robolectric-test-limiter")

        val isImportBuild = isImportBuild(target)
        val hasModuleTestSources =
            !isImportBuild &&
                target.layout.projectDirectory
                    .dir("src/test")
                    .asFile
                    .isDirectory

        val camelModuleName = AndroidLibraryConventionPlugin.toCamelCase(target.name)

        val sharedRobolectricDependencies =
            if (hasModuleTestSources) {
                createSharedRobolectricDependenciesConfiguration(target)
            } else {
                null
            }

        val configuredTestForkEvery =
            resolveConfiguredTestForkEvery(
                providers = target.providers,
                moduleProp = "linkpoint.${camelModuleName}TestForkEvery",
                defaultForkEvery = DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY,
            )
        val testMaxHeapSize =
            target.providers
                .gradleProperty("linkpoint.${camelModuleName}TestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: target.providers
                    .gradleProperty("linkpoint.appTestMaxHeapSize")
                    .orNull
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: "1536m"

        val configuredMaxParallelForks =
            resolveConfiguredMaxTestForks(
                providers = target.providers,
                moduleProp = "linkpoint.${camelModuleName}TestMaxParallelForks",
                globalProp = "linkpoint.maxTestForks",
            )
        val configuredJvmTestForkEvery =
            resolveConfiguredTestForkEvery(
                providers = target.providers,
                moduleProp = "linkpoint.${camelModuleName}JvmTestForkEvery",
                defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
            )
        val unitTestTimeoutMinutes =
            resolveConfiguredUnitTestTimeoutMinutes(
                providers = target.providers,
                defaultMinutes = 10L,
            )
        val unitTestMethodTimeoutSeconds =
            resolveConfiguredUnitTestMethodTimeoutSeconds(
                providers = target.providers,
                defaultSeconds = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
            )
        val jvmTestMaxHeapSize =
            target.providers
                .gradleProperty("linkpoint.${camelModuleName}JvmTestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_PURE_JVM_UNIT_TEST_MAX_HEAP_SIZE

        val pureJvmUnitTest =
            registerPureJvmUnitTestTask(
                project = target,
                enabled = hasModuleTestSources,
                maxHeapSize = jvmTestMaxHeapSize,
                configuredMaxParallelForks = configuredMaxParallelForks,
                defaultMaxForksCap = 2,
                forkEvery = configuredJvmTestForkEvery,
                timeoutMinutes = unitTestTimeoutMinutes,
                methodTimeoutSeconds = unitTestMethodTimeoutSeconds,
            )

        target.extensions.configure(LibraryExtension::class.java) { android ->
            android.testOptions {
                unitTests.isIncludeAndroidResources = true
                unitTests.all { test ->
                    test.maxHeapSize = testMaxHeapSize
                    configureTestWorkerIsolation(
                        test = test,
                        forkEvery = configuredTestForkEvery,
                        maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
                    )
                    sharedRobolectricDependencies?.let { robolectricDeps ->
                        val _ =
                            test.jvmArgumentProviders.add(
                                RobolectricOfflineArgProvider(robolectricDeps),
                            )
                    }
                    if (test.name == "testDebugUnitTest") {
                        val _ = test.exclude(RobolectricTestClassPartitionSpec(includeRobolectric = true))
                        val _ = test.inputs.property("linkpoint.unitTestPartition", "robolectric")
                        attachUnitTestPartitionSafeguard(test)
                        val _ = test.dependsOn(pureJvmUnitTest)
                    }
                }
            }
        }
    }
}
