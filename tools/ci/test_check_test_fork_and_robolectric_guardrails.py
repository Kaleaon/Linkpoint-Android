#!/usr/bin/env python3
"""Unit tests for tools/ci/check_test_fork_and_robolectric_guardrails.py."""

from __future__ import annotations

import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from check_test_fork_and_robolectric_guardrails import (
    ANDROID_COMPOSE_LIBRARY_PLUGIN_REL,
    ANDROID_LIBRARY_PLUGIN_REL,
    ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN_REL,
    TEST_CONFIG_HELPERS_REL,
    check_repository,
    main,
)

REPO_ROOT = Path(__file__).resolve().parents[2]

MINIMAL_TEST_CONFIG_HELPERS = """\
package app.linkpoint.buildlogic

import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.testing.Test

const val DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY = 300L
const val DEFAULT_JVM_UNIT_TEST_FORK_EVERY = 150L
const val DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE = "1024m"
const val DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE = "512m"

fun resolveConfiguredTestForkEvery(
    providers: ProviderFactory,
    moduleProp: String,
    defaultForkEvery: Long,
    globalProp: String = "linkpoint.testForkEvery",
): Long = defaultForkEvery

fun configureTestWorkerIsolation(
    test: Test,
    forkEvery: Long,
    maxMetaspaceSize: String = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
) {
    test.forkEvery = forkEvery
    test.jvmArgs(
        "-XX:MaxMetaspaceSize=$maxMetaspaceSize",
        "-XX:+UseG1GC",
        "-XX:SoftRefLRUPolicyMSPerMB=50",
    )
}
"""

MINIMAL_ANDROID_LIBRARY_PLUGIN = """\
package app.linkpoint.buildlogic

class AndroidLibraryConventionPlugin {
    fun configure() {
        val configuredTestForkEvery = resolveConfiguredTestForkEvery(
            providers = target.providers,
            moduleProp = "linkpoint.${camelModuleName}TestForkEvery",
            defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
        )
        configureTestWorkerIsolation(
            test = test,
            forkEvery = configuredTestForkEvery,
            maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE,
        )
    }
}
"""

MINIMAL_ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN = """\
package app.linkpoint.buildlogic

class AndroidLibraryRobolectricConventionPlugin {
    fun configure() {
        target.pluginManager.apply("linkpoint.android-library")
        target.pluginManager.apply("linkpoint.robolectric-test-limiter")
        val configuredTestForkEvery = resolveConfiguredTestForkEvery(
            providers = target.providers,
            moduleProp = "linkpoint.${camelModuleName}TestForkEvery",
            defaultForkEvery = DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY,
        )
        configureTestWorkerIsolation(
            test = test,
            forkEvery = configuredTestForkEvery,
            maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
        )
    }
}
"""

MINIMAL_ANDROID_COMPOSE_LIBRARY_PLUGIN = """\
package app.linkpoint.buildlogic

class AndroidComposeLibraryConventionPlugin {
    fun configure() {
        target.pluginManager.apply("linkpoint.android-library")
        target.pluginManager.apply("linkpoint.kotlin-compile-limiter")
        target.pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
    }
}
"""


def _write(root: Path, rel: str, content: str) -> Path:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


def _create_valid_repo(root: Path) -> None:
    _write(root, TEST_CONFIG_HELPERS_REL, MINIMAL_TEST_CONFIG_HELPERS)
    _write(root, ANDROID_LIBRARY_PLUGIN_REL, MINIMAL_ANDROID_LIBRARY_PLUGIN)
    _write(
        root,
        ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN_REL,
        MINIMAL_ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN,
    )
    _write(
        root,
        ANDROID_COMPOSE_LIBRARY_PLUGIN_REL,
        MINIMAL_ANDROID_COMPOSE_LIBRARY_PLUGIN,
    )
    _write(
        root,
        "core/build.gradle.kts",
        """\
plugins { alias(libs.plugins.kotlin.jvm) }
val forkEvery = resolveConfiguredTestForkEvery(providers, "linkpoint.coreTestForkEvery", DEFAULT_JVM_UNIT_TEST_FORK_EVERY)
tasks.withType<Test>().configureEach {
    configureTestWorkerIsolation(this, forkEvery = forkEvery, maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE)
}
""",
    )
    _write(
        root,
        "core/src/test/kotlin/CoreTest.kt",
        "class CoreTest\n",
    )
    _write(
        root,
        "app/build.gradle.kts",
        """\
plugins { alias(libs.plugins.android.application) }
val forkEvery = resolveConfiguredTestForkEvery(providers, "linkpoint.appTestForkEvery", DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY)
android {
    testOptions {
        unitTests.all { test ->
            configureTestWorkerIsolation(test, forkEvery = forkEvery, maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE)
        }
    }
}
""",
    )
    _write(
        root,
        "app/src/test/resources/robolectric.properties",
        "sdk=35\napplication=app.linkpoint.viewer.TestLinkpointApp\nqualifiers=w411dp-h891dp\n",
    )
    _write(
        root,
        "app/src/test/kotlin/app/linkpoint/viewer/TestLinkpointApp.kt",
        "package app.linkpoint.viewer\nclass TestLinkpointApp\n",
    )
    _write(
        root,
        "app/src/test/kotlin/AppSampleTest.kt",
        '@Config(qualifiers = "w1024dp-h768dp-land")\nclass AppSampleTest\n',
    )
    _write(
        root,
        "wear/build.gradle.kts",
        """\
plugins { alias(libs.plugins.android.application) }
val forkEvery = resolveConfiguredTestForkEvery(providers, "linkpoint.wearTestForkEvery", DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY)
android {
    testOptions {
        unitTests.all { test ->
            configureTestWorkerIsolation(test, forkEvery = forkEvery, maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE)
        }
    }
}
""",
    )
    _write(
        root,
        "wear/src/test/resources/robolectric.properties",
        "sdk=35\napplication=app.linkpoint.wear.TestWearApp\nqualifiers=w227dp-h227dp-round\n",
    )
    _write(
        root,
        "wear/src/test/kotlin/app/linkpoint/wear/TestWearApp.kt",
        "package app.linkpoint.wear\nclass TestWearApp\n",
    )
    _write(
        root,
        "wear/src/test/kotlin/WearSampleTest.kt",
        '@Config(qualifiers = "w210dp-h210dp-notround")\nclass WearSampleTest\n',
    )
    _write(
        root,
        "viewer-data/build.gradle.kts",
        'plugins {\n    id("linkpoint.android-library")\n    id("linkpoint.android-library-robolectric")\n}\n',
    )
    _write(
        root,
        "viewer-data/src/test/resources/robolectric.properties",
        "sdk=35\napplication=app.linkpoint.viewer.data.TestViewerDataApp\nqualifiers=w411dp-h891dp\n",
    )
    _write(
        root,
        "viewer-data/src/test/kotlin/app/linkpoint/viewer/data/TestViewerDataApp.kt",
        "package app.linkpoint.viewer.data\nclass TestViewerDataApp\n",
    )
    _write(
        root,
        "viewer-data/src/test/kotlin/ViewerDataSampleTest.kt",
        "class ViewerDataSampleTest\n",
    )
    _write(
        root,
        "viewer-contracts/build.gradle.kts",
        'plugins {\n    id("linkpoint.android-library")\n}\ndependencies {\n    testImplementation(libs.junit)\n}\n',
    )
    _write(
        root,
        "viewer-contracts/src/test/kotlin/ViewerContractsSampleTest.kt",
        "class ViewerContractsSampleTest\n",
    )


class TestCheckTestForkAndRobolectricGuardrails(unittest.TestCase):
    def test_passes_on_real_repository(self) -> None:
        stdout = io.StringIO()
        stderr = io.StringIO()
        with patch("sys.stdout", stdout), patch("sys.stderr", stderr):
            rc = main(["--repo-root", str(REPO_ROOT)])
        self.assertEqual(
            rc,
            0,
            msg=f"Expected exit code 0 on real repo.\nstdout:\n{stdout.getvalue()}\nstderr:\n{stderr.getvalue()}",
        )
        self.assertIn("[check_test_fork_and_robolectric_guardrails] OK:", stdout.getvalue())

    def test_passes_on_minimal_valid_repo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            errors, stats = check_repository(root)
            self.assertEqual(errors, [])
            self.assertEqual(stats["modules_checked"], 5)
            self.assertEqual(stats["android_modules_checked"], 3)
            self.assertEqual(stats["pure_jvm_android_modules_checked"], 1)

    def test_fails_when_module_omits_fork_every_isolation_helper(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "core/build.gradle.kts",
                """\
plugins { alias(libs.plugins.kotlin.jvm) }
tasks.withType<Test>().configureEach {
    jvmArgs("-XX:MaxMetaspaceSize=512m", "-XX:+UseG1GC")
}
""",
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any("core/build.gradle.kts" in e and "configureTestWorkerIsolation" in e for e in errors),
                msg=f"Expected forkEvery/isolation error for core, got: {errors}",
            )
            self.assertTrue(
                any("core/build.gradle.kts" in e and "resolveConfiguredTestForkEvery" in e for e in errors),
                msg=f"Expected resolveConfiguredTestForkEvery error for core, got: {errors}",
            )

    def test_fails_when_android_module_downgrades_metaspace_to_512m(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "wear/build.gradle.kts",
                """\
plugins { alias(libs.plugins.android.application) }
val forkEvery = resolveConfiguredTestForkEvery(providers, "linkpoint.wearTestForkEvery", DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY)
android {
    testOptions {
        unitTests.all { test ->
            configureTestWorkerIsolation(test, forkEvery = forkEvery, maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE)
        }
    }
}
""",
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any("wear/build.gradle.kts" in e and "1024m" in e for e in errors),
                msg=f"Expected 1024m metaspace error for wear, got: {errors}",
            )

    def test_fails_when_android_module_omits_robolectric_properties(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            (root / "wear/src/test/resources/robolectric.properties").unlink()
            errors, _ = check_repository(root)
            self.assertTrue(
                any("wear/src/test/resources/robolectric.properties" in e and "missing" in e for e in errors),
                msg=f"Expected missing robolectric.properties error, got: {errors}",
            )

    def test_fails_when_robolectric_properties_drifts_sdk_or_qualifiers(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "wear/src/test/resources/robolectric.properties",
                "sdk=34\nqualifiers=w411dp-h891dp\n",
            )
            errors, _ = check_repository(root)
            self.assertTrue(any("expected sdk=35" in e for e in errors), msg=errors)
            self.assertTrue(
                any("expected qualifiers=w227dp-h227dp-round" in e for e in errors),
                msg=errors,
            )

    def test_fails_when_android_library_omits_application_property(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "viewer-data/src/test/resources/robolectric.properties",
                "sdk=35\nqualifiers=w411dp-h891dp\n",
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any(
                    "viewer-data/src/test/resources/robolectric.properties" in e
                    and "application=" in e
                    for e in errors
                ),
                msg=f"Expected missing application= error for viewer-data, got: {errors}",
            )

    def test_fails_when_android_library_application_source_file_is_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            (root / "viewer-data/src/test/kotlin/app/linkpoint/viewer/data/TestViewerDataApp.kt").unlink()
            errors, _ = check_repository(root)
            self.assertTrue(
                any(
                    "viewer-data/src/test/resources/robolectric.properties" in e
                    and "TestViewerDataApp.kt" in e
                    for e in errors
                ),
                msg=f"Expected missing TestViewerDataApp.kt error for viewer-data, got: {errors}",
            )

    def test_fails_when_module_adds_unapproved_config_qualifier(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "wear/src/test/kotlin/BadWearTest.kt",
                '@Config(qualifiers = "w300dp-h300dp-round")\nclass BadWearTest\n',
            )
            _write(
                root,
                "viewer-data/src/test/kotlin/BadLibTest.kt",
                '@Config(qualifiers = "w999dp-h999dp")\nclass BadLibTest\n',
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any("BadWearTest.kt:1" in e and "unapproved ad-hoc qualifiers" in e for e in errors),
                msg=errors,
            )
            self.assertTrue(
                any("BadLibTest.kt:1" in e and "unapproved ad-hoc qualifiers" in e for e in errors),
                msg=errors,
            )

    def test_fails_on_redundant_defaults_and_empty_config(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "wear/src/test/kotlin/RedundantWearTest.kt",
                """\
@Config(sdk = [35])
class RedundantWearTest {
    @Config(qualifiers = "w227dp-h227dp-round")
    fun redundantQual() {}

    @Config
    fun emptyAnn() {}
}
""",
            )
            errors, _ = check_repository(root)
            self.assertTrue(any("redundant sdk = [35]" in e for e in errors), msg=errors)
            self.assertTrue(
                any('redundant default qualifiers = "w227dp-h227dp-round"' in e for e in errors),
                msg=errors,
            )
            self.assertTrue(any("empty @Config()" in e for e in errors), msg=errors)

    def test_ignores_config_mentions_in_comments_and_strings(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "viewer-data/src/test/kotlin/CommentAndStringTest.kt",
                """\
// @Config(sdk = [35], qualifiers = "w999dp-h999dp")
/* @Config(qualifiers = "w888dp-h888dp") */
class CommentAndStringTest {
    val msg = "@Config(qualifiers = \\"w777dp-h777dp\\")"
}
""",
            )
            errors, _ = check_repository(root)
            self.assertEqual(errors, [])

    def test_allows_any_number_of_distinct_config_combinations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            lines = []
            for idx in range(1, 12):
                lines.append(f"@Config(fontScale = {idx}.0f)\nclass FontScaleTest{idx}\n")
            _write(
                root,
                "viewer-data/src/test/kotlin/ManyConfigsTest.kt",
                "\n".join(lines),
            )
            errors, _ = check_repository(root)
            self.assertEqual(errors, [])

    def test_fails_when_test_config_helpers_omits_fork_every_or_gc_flags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                TEST_CONFIG_HELPERS_REL,
                "package app.linkpoint.buildlogic\nfun configureTestWorkerIsolation() {}\n",
            )
            errors, _ = check_repository(root)
            self.assertTrue(any("test.forkEvery assignment" in e for e in errors), msg=errors)
            self.assertTrue(any("G1GC JVM arg" in e for e in errors), msg=errors)
            self.assertTrue(any("linkpoint.testForkEvery" in e for e in errors), msg=errors)

    def test_fails_when_pure_jvm_android_library_uses_run_with_without_robolectric_plugin(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "viewer-contracts/src/test/kotlin/AccidentalRobolectricTest.kt",
                "@RunWith(RobolectricTestRunner::class)\nclass AccidentalRobolectricTest\n",
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any(
                    "AccidentalRobolectricTest.kt" in e
                    and "@RunWith" in e
                    and "linkpoint.android-library-robolectric" in e
                    for e in errors
                ),
                msg=f"Expected @RunWith violation for pure-JVM library, got: {errors}",
            )

    def test_fails_when_pure_jvm_android_library_declares_libs_robolectric(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "viewer-contracts/build.gradle.kts",
                'plugins {\n    id("linkpoint.android-library")\n}\ndependencies {\n    testImplementation(libs.robolectric)\n}\n',
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any(
                    "viewer-contracts/build.gradle.kts" in e
                    and "libs.robolectric" in e
                    and "linkpoint.android-library-robolectric" in e
                    for e in errors
                ),
                msg=f"Expected libs.robolectric violation for pure-JVM library, got: {errors}",
            )

    def test_ignores_run_with_in_comments_and_strings_of_pure_jvm_android_library(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "viewer-contracts/src/test/kotlin/CommentOnlyTest.kt",
                '// @RunWith(RobolectricTestRunner::class)\nclass CommentOnlyTest { val s = "@RunWith(Foo::class)" }\n',
            )
            errors, _ = check_repository(root)
            self.assertEqual(errors, [])

    def test_fails_when_robolectric_plugin_downgrades_metaspace_to_512m(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN_REL,
                MINIMAL_ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN.replace(
                    "DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE",
                    "DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE",
                ),
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any(
                    ANDROID_LIBRARY_ROBOLECTRIC_PLUGIN_REL in e and "1024m" in e
                    for e in errors
                ),
                msg=f"Expected 1024m metaspace error for Robolectric plugin, got: {errors}",
            )

    def test_pure_jvm_and_opt_in_robolectric_compose_libraries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "feature-settings/build.gradle.kts",
                'plugins {\n    id("linkpoint.android-compose-library")\n}\ndependencies {\n    testImplementation(libs.junit)\n}\n',
            )
            _write(
                root,
                "feature-settings/src/test/kotlin/FeatureSettingsSampleTest.kt",
                "class FeatureSettingsSampleTest\n",
            )
            _write(
                root,
                "viewer-ui-components/build.gradle.kts",
                'plugins {\n    id("linkpoint.android-compose-library")\n    id("linkpoint.android-library-robolectric")\n}\n',
            )
            _write(
                root,
                "viewer-ui-components/src/test/resources/robolectric.properties",
                "sdk=35\napplication=app.linkpoint.viewer.uicomponents.TestUiApp\nqualifiers=w411dp-h891dp\n",
            )
            _write(
                root,
                "viewer-ui-components/src/test/kotlin/app/linkpoint/viewer/uicomponents/TestUiApp.kt",
                "package app.linkpoint.viewer.uicomponents\nclass TestUiApp\n",
            )
            _write(
                root,
                "viewer-ui-components/src/test/kotlin/UiSampleTest.kt",
                "class UiSampleTest\n",
            )
            errors, stats = check_repository(root)
            self.assertEqual(errors, [])
            self.assertEqual(stats["android_modules_checked"], 4)
            self.assertEqual(stats["pure_jvm_android_modules_checked"], 2)

    def test_fails_when_compose_library_plugin_applies_robolectric_unconditionally(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _create_valid_repo(root)
            _write(
                root,
                "feature-settings/build.gradle.kts",
                'plugins {\n    id("linkpoint.android-compose-library")\n}\n',
            )
            _write(
                root,
                "feature-settings/src/test/kotlin/FeatureSettingsSampleTest.kt",
                "class FeatureSettingsSampleTest\n",
            )
            _write(
                root,
                ANDROID_COMPOSE_LIBRARY_PLUGIN_REL,
                MINIMAL_ANDROID_COMPOSE_LIBRARY_PLUGIN.replace(
                    'target.pluginManager.apply("linkpoint.android-library")',
                    'target.pluginManager.apply("linkpoint.android-library")\n        target.pluginManager.apply("linkpoint.android-library-robolectric")',
                ),
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any(
                    ANDROID_COMPOSE_LIBRARY_PLUGIN_REL in e
                    and "linkpoint.android-library-robolectric" in e
                    for e in errors
                ),
                msg=f"Expected unconditional Robolectric error for Compose plugin, got: {errors}",
            )


if __name__ == "__main__":
    unittest.main()
