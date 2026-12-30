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

    def test_allows_decoupled_viewer_ui_components_build_script(self) -> None:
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
                        '    // implementation(project(":world"))',
                        '    /* implementation(project(":media-audio")) */',
                        '    // testImplementation(project(":viewer-host"))',
                        "}",
                    ]
                )
                + "\n",
            )
            self.assertEqual(check_module_abi_guardrails(root), [])

    def test_rejects_forbidden_viewer_ui_components_project_dependencies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "viewer-ui-components/build.gradle.kts",
                "\n".join(
                    [
                        "dependencies {",
                        '    implementation(project(":world"))',
                        '    api(project(path = ":media-audio"))',
                        '    testImplementation(testFixtures(project(":viewer-host")))',
                        "}",
                    ]
                )
                + "\n",
            )
            violations = check_module_abi_guardrails(root)
            self.assertEqual(len(violations), len(FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS))
            joined = "\n".join(violations)
            for project_path in FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS:
                self.assertIn(f'project("{project_path}")', joined)

    def test_cli_main_and_live_repository_pass(self) -> None:
        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()
        with mock.patch("sys.stdout", stdout_buf), mock.patch("sys.stderr", stderr_buf):
            code = main(["--repo-root", str(REPO_ROOT)])
        self.assertEqual(code, 0, msg=stderr_buf.getvalue())
        self.assertIn("[check_module_abi_guardrails] OK:", stdout_buf.getvalue())


if __name__ == "__main__":
    unittest.main()
