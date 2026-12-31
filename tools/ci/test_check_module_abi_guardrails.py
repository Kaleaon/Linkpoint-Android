#!/usr/bin/env python3
"""Unit tests for tools/ci/check_module_abi_guardrails.py."""

from __future__ import annotations

import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

CI_DIR = Path(__file__).resolve().parent
REPO_ROOT = CI_DIR.parents[1]
if str(CI_DIR) not in sys.path:
    sys.path.insert(0, str(CI_DIR))

from check_module_abi_guardrails import (  # noqa: E402
    FORBIDDEN_APP_MAIN_DEPS,
    FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS,
    FORBIDDEN_WORLD_API_DEPS,
    check_module_abi_guardrails,
    main,
)


def _write_file(root: Path, rel_path: str, content: str) -> Path:
    path = root / rel_path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


class CheckModuleAbiGuardrailsTest(unittest.TestCase):
    def test_allows_narrowed_world_implementation_and_app_test_dependencies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "world/build.gradle.kts",
                "\n".join(
                    [
                        "dependencies {",
                        "    // api(libs.filament.android)",
                        "    /* api(libs.filamat.android) */",
                        "    implementation(libs.filament.android)",
                        "    implementation(libs.filamat.android)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "app/build.gradle.kts",
                "\n".join(
                    [
                        "dependencies {",
                        "    // implementation(libs.androidx.core.telecom)",
                        "    implementation(libs.media3.exoplayer)",
                        "    testImplementation(libs.filament.android)",
                        "    testImplementation(libs.filamat.android)",
                        "    androidTestImplementation(libs.filament.android)",
                        "    androidTestImplementation(libs.androidx.work.runtime) {",
                        "        isTransitive = false",
                        "    }",
                        "}",
                    ]
                )
                + "\n",
            )
            self.assertEqual(check_module_abi_guardrails(root), [])

    def test_rejects_world_filament_and_filamat_api_exports(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "world/build.gradle.kts",
                "\n".join(
                    [
                        "dependencies {",
                        "    api(libs.filament.android)",
                        "    api(libs.filamat.android)",
                        "}",
                    ]
                )
                + "\n",
            )
            violations = check_module_abi_guardrails(root)
            self.assertEqual(len(violations), len(FORBIDDEN_WORLD_API_DEPS))
            joined = "\n".join(violations)
            for dep in FORBIDDEN_WORLD_API_DEPS:
                self.assertIn(f"api({dep})", joined)

    def test_rejects_reintroduced_pruned_app_main_dependencies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            lines = ["dependencies {"]
            for dep in FORBIDDEN_APP_MAIN_DEPS:
                lines.append(f"    implementation({dep})")
            lines.append("}")
            _write_file(root, "app/build.gradle.kts", "\n".join(lines) + "\n")

            violations = check_module_abi_guardrails(root)
            self.assertEqual(len(violations), len(FORBIDDEN_APP_MAIN_DEPS))
            joined = "\n".join(violations)
            for dep in FORBIDDEN_APP_MAIN_DEPS:
                self.assertIn(f"implementation({dep})", joined)

    def test_rejects_viewer_ui_components_engine_and_host_dependencies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "viewer-ui-components/build.gradle.kts",
                "\n".join(
                    [
                        "dependencies {",
                        '    // implementation(project(":world"))',
                        '    api(project(":viewer-contracts"))',
                        '    implementation(project(":world"))',
                        '    implementation(project(":media-audio"))',
                        '    implementation(project(":viewer-host"))',
                        "}",
                    ]
                )
                + "\n",
            )
            violations = check_module_abi_guardrails(root)
            self.assertEqual(len(violations), len(FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS))
            joined = "\n".join(violations)
            for proj in FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS:
                self.assertIn(f'implementation(project("{proj}"))', joined)

    def test_allows_decoupled_viewer_ui_components_dependencies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "viewer-ui-components/build.gradle.kts",
                "\n".join(
                    [
                        "dependencies {",
                        '    api(project(":viewer-contracts"))',
                        '    api(project(":viewer-theme"))',
                        '    api(project(":viewer-ui-state"))',
                        '    implementation(project(":core"))',
                        '    implementation(project(":viewer-data"))',
                        "}",
                    ]
                )
                + "\n",
            )
            self.assertEqual(check_module_abi_guardrails(root), [])

    def test_allows_compliant_compose_and_feature_modules(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "viewer-ui-components/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        "    alias(libs.plugins.android.library)",
                        "    // alias(libs.plugins.kotlin.compose)",
                        "    /* alias(libs.plugins.kotlin.serialization) */",
                        "}",
                        "dependencies {",
                        '    api(project(":viewer-contracts"))',
                        '    api(project(":viewer-theme"))',
                        '    api(project(":viewer-ui-state"))',
                        "    api(platform(libs.compose.bom))",
                        "    api(libs.compose.ui)",
                        "    api(libs.compose.material3)",
                        "    // api(libs.compose.icons.extended)",
                        "    implementation(libs.androidx.window)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-build-studio/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        "    alias(libs.plugins.android.library)",
                        "}",
                        "dependencies {",
                        '    // api(project(":viewer-ui-components"))',
                        '    implementation(project(":viewer-contracts"))',
                        '    implementation(project(":viewer-theme"))',
                        '    implementation(project(":viewer-ui-state"))',
                        '    implementation(project(":viewer-ui-components"))',
                        '    implementation(project(":viewer-host-ui"))',
                        "    implementation(libs.compose.material3)",
                        "    testImplementation(libs.androidx.window)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-settings/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        "    alias(libs.plugins.android.library)",
                        "}",
                        "dependencies {",
                        '    implementation(project(":viewer-contracts"))',
                        '    implementation(project(":viewer-ui-components"))',
                        '    implementation(project(":viewer-host-ui"))',
                        "    implementation(libs.compose.material3)",
                        "    androidTestImplementation(libs.compose.icons.extended)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-serialized/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        "    alias(libs.plugins.android.library)",
                        "    alias(libs.plugins.kotlin.serialization)",
                        "}",
                        "dependencies {",
                        '    implementation(project(":viewer-ui-components"))',
                        "    implementation(libs.kotlinx.serialization.json)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-serialized/src/main/kotlin/Example.kt",
                "import kotlinx.serialization.Serializable\n@Serializable data class Example(val id: String)\n",
            )
            self.assertEqual(check_module_abi_guardrails(root), [])

    def test_rejects_redundant_compose_and_unused_serialization_in_compose_modules(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "viewer-ui-components/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        "    alias(libs.plugins.android.library)",
                        "    alias(libs.plugins.kotlin.compose)",
                        "    alias(libs.plugins.kotlin.serialization)",
                        "}",
                        "dependencies {",
                        "    api(libs.compose.icons.extended)",
                        "    implementation(libs.kotlinx.serialization.json)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "viewer-ui-components/src/main/kotlin/OnlyComment.kt",
                "// @Serializable and kotlinx.serialization in a comment must not count as usage\nval note = \"kotlinx.serialization\"\nclass OnlyComment\n",
            )
            violations = check_module_abi_guardrails(root)
            self.assertEqual(len(violations), 4, msg="\n".join(violations))
            joined = "\n".join(violations)
            self.assertIn("alias(libs.plugins.kotlin.compose)", joined)
            self.assertIn("alias(libs.plugins.kotlin.serialization)", joined)
            self.assertIn("implementation(libs.kotlinx.serialization.json)", joined)
            self.assertIn("api(libs.compose.icons.extended)", joined)

    def test_rejects_feature_viewer_api_leaks_and_pruned_dependencies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "feature-build-studio/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        '    id("org.jetbrains.kotlin.plugin.compose")',
                        '    id("org.jetbrains.kotlin.plugin.serialization")',
                        "}",
                        "dependencies {",
                        '    api(project(":viewer-contracts"))',
                        '    api(project(":viewer-theme"))',
                        '    api(project(":viewer-ui-state"))',
                        '    api(project(":viewer-ui-components"))',
                        "    implementation(libs.compose.icons.extended)",
                        "    implementation(libs.androidx.window)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-settings/build.gradle.kts",
                "\n".join(
                    [
                        "plugins {",
                        '    id("linkpoint.android-compose-library")',
                        "}",
                        "dependencies {",
                        '    api(project(path = ":viewer-ui-components"))',
                        "    implementation(libs.compose.icons.extended)",
                        "    implementation(libs.androidx.biometric)",
                        "    implementation(libs.androidx.fragment)",
                        "    implementation(libs.androidx.window)",
                        "}",
                    ]
                )
                + "\n",
            )
            violations = check_module_abi_guardrails(root)
            self.assertEqual(len(violations), 13, msg="\n".join(violations))
            joined = "\n".join(violations)
            self.assertIn('id("org.jetbrains.kotlin.plugin.compose")', joined)
            self.assertIn('id("org.jetbrains.kotlin.plugin.serialization")', joined)
            self.assertIn('api(project(":viewer-contracts"))', joined)
            self.assertIn('api(project(":viewer-theme"))', joined)
            self.assertIn('api(project(":viewer-ui-state"))', joined)
            self.assertIn('api(project(":viewer-ui-components"))', joined)
            self.assertIn("implementation(libs.compose.icons.extended)", joined)
            self.assertIn("implementation(libs.androidx.window)", joined)
            self.assertIn("implementation(libs.androidx.biometric)", joined)
            self.assertIn("implementation(libs.androidx.fragment)", joined)

    def test_cli_main_and_live_repository_pass(self) -> None:
        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()
        with mock.patch("sys.stdout", stdout_buf), mock.patch("sys.stderr", stderr_buf):
            code = main(["--repo-root", str(REPO_ROOT)])
        self.assertEqual(code, 0, msg=stderr_buf.getvalue())
        self.assertIn("[check_module_abi_guardrails] OK:", stdout_buf.getvalue())


if __name__ == "__main__":
    unittest.main()
