"""Unit tests for tools/ci/check_kotlin_split_hygiene.py."""

from __future__ import annotations

from contextlib import redirect_stderr, redirect_stdout
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_kotlin_split_hygiene import (  # noqa: E402
    discover_changed_kotlin_files,
    main,
    resolve_spacer_allowlist_key,
    run_split_hygiene,
)
from ui_semantic_token_invariants import (  # noqa: E402
    DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
    UI_RATCHETED_TOKEN_ALLOWLISTS_REL_PATH,
)


def _write_allowlists(repo_root: Path, spacer_allowlist: dict[str, int]) -> Path:
    path = repo_root / UI_RATCHETED_TOKEN_ALLOWLISTS_REL_PATH
    path.parent.mkdir(parents=True, exist_ok=True)
    doc = {
        "schema_version": 1,
        "legacy_literal_padding_allowlist": {},
        "legacy_literal_content_padding_allowlist": {},
        "legacy_literal_spacer_allowlist": spacer_allowlist,
        "draw_round_rect_non_chamfer_allowlist": {},
        "legacy_ad_hoc_max_width_breakpoint_allowlist": {},
        "legacy_fixed_height_container_allowlist": {},
        "legacy_ungated_multi_button_row_allowlist": {},
        "inline_spacing_override_allowlist": {},
    }
    path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
    return path


class CheckKotlinSplitHygieneTest(unittest.TestCase):
    def test_resolve_spacer_allowlist_key_handles_ui_roots_and_widget(self) -> None:
        self.assertEqual(
            resolve_spacer_allowlist_key(
                "app/src/main/kotlin/app/linkpoint/viewer/ui/PoserDrawer.kt",
                DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
            ),
            "PoserDrawer.kt",
        )
        self.assertEqual(
            resolve_spacer_allowlist_key(
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsTabs.kt",
                DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
            ),
            "GraphicsSettingsTabs.kt",
        )
        self.assertEqual(
            resolve_spacer_allowlist_key(
                "app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt",
                DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
            ),
            "widgets/PresenceGlanceWidget.kt",
        )
        self.assertIsNone(
            resolve_spacer_allowlist_key(
                "app/src/test/kotlin/app/linkpoint/viewer/ui/PoserTest.kt",
                DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
            )
        )

    def test_split_fixture_prunes_unused_imports_ratchets_allowlist_and_flags_moved_spacer(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            allowlists_path = _write_allowlists(
                root,
                {
                    "PoserDrawer.kt": 2,
                    "UnrelatedDrawer.kt": 3,
                },
            )
            ui_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            ui_dir.mkdir(parents=True, exist_ok=True)

            source_drawer = ui_dir / "PoserDrawer.kt"
            source_drawer.write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.foundation.layout.Spacer\n"
                "import androidx.compose.foundation.layout.width\n"
                "import androidx.compose.material3.ButtonDefaults\n"
                "import androidx.compose.ui.Modifier\n"
                "import androidx.compose.ui.unit.dp\n"
                "fun PoserDrawer() {\n"
                "    Spacer(Modifier.width(4.dp))\n"
                "}\n",
                encoding="utf-8",
            )
            extracted_section = ui_dir / "PoserGroupPresetsSection.kt"
            extracted_section.write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.foundation.layout.Spacer\n"
                "import androidx.compose.foundation.layout.width\n"
                "import androidx.compose.ui.Modifier\n"
                "import androidx.compose.ui.unit.dp\n"
                "fun PoserGroupPresetsSection() {\n"
                "    Spacer(Modifier.width(4.dp))\n"
                "}\n",
                encoding="utf-8",
            )
            unrelated_drawer = ui_dir / "UnrelatedDrawer.kt"
            unrelated_original = (
                "package app.linkpoint.viewer.ui\n"
                "import java.io.File\n"
                "fun UnrelatedDrawer() {}\n"
            )
            unrelated_drawer.write_text(unrelated_original, encoding="utf-8")

            scoped = [
                Path("app/src/main/kotlin/app/linkpoint/viewer/ui/PoserDrawer.kt"),
                Path("app/src/main/kotlin/app/linkpoint/viewer/ui/PoserGroupPresetsSection.kt"),
            ]

            # 1. Check mode detects unused import, over-sized allowlist budget, and moved literal spacer.
            check_result = run_split_hygiene(root, scoped, fix=False)
            self.assertEqual(check_result.files_scanned, 2)
            self.assertEqual(check_result.imports_removed, 0)
            self.assertTrue(
                any("unused import 'androidx.compose.material3.ButtonDefaults'" in v for v in check_result.violations),
                check_result.violations,
            )
            self.assertTrue(
                any("over-sized legacy_literal_spacer_allowlist budget (actual 1 < budget 2" in v for v in check_result.violations),
                check_result.violations,
            )
            self.assertTrue(
                any("PoserGroupPresetsSection.kt:7: literal >= 4.dp Spacer(...)" in v for v in check_result.violations),
                check_result.violations,
            )

            # 2. --fix prunes unused import and ratchets PoserDrawer.kt (2 -> 1),
            #    leaves UnrelatedDrawer.kt untouched, and still flags the moved literal spacer
            #    without adding PoserGroupPresetsSection.kt to the allowlist.
            stdout = io.StringIO()
            stderr = io.StringIO()
            with redirect_stdout(stdout), redirect_stderr(stderr):
                fix_code = main(
                    [
                        "--repo-root",
                        str(root),
                        "--fix",
                        "app/src/main/kotlin/app/linkpoint/viewer/ui/PoserDrawer.kt",
                        "app/src/main/kotlin/app/linkpoint/viewer/ui/PoserGroupPresetsSection.kt",
                    ]
                )
            self.assertEqual(fix_code, 1)
            self.assertNotIn("ButtonDefaults", source_drawer.read_text(encoding="utf-8"))
            self.assertEqual(unrelated_drawer.read_text(encoding="utf-8"), unrelated_original)
            updated_allowlists = json.loads(allowlists_path.read_text(encoding="utf-8"))
            self.assertEqual(
                updated_allowlists["legacy_literal_spacer_allowlist"],
                {
                    "PoserDrawer.kt": 1,
                    "UnrelatedDrawer.kt": 3,
                },
            )
            self.assertIn("PoserGroupPresetsSection.kt:7: literal >= 4.dp Spacer(...)", stderr.getvalue())

            # 3. After converting the moved spacer to LocalLinkpointDensity.current.compactSpacing,
            #    re-running check mode exits 0.
            extracted_section.write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.foundation.layout.Spacer\n"
                "import androidx.compose.foundation.layout.width\n"
                "import androidx.compose.ui.Modifier\n"
                "import app.linkpoint.viewer.theme.LocalLinkpointDensity\n"
                "fun PoserGroupPresetsSection() {\n"
                "    val inlineSpacing = LocalLinkpointDensity.current.compactSpacing\n"
                "    Spacer(Modifier.width(inlineSpacing))\n"
                "}\n",
                encoding="utf-8",
            )
            stdout_ok = io.StringIO()
            with redirect_stdout(stdout_ok):
                ok_code = main(
                    [
                        "--repo-root",
                        str(root),
                        "app/src/main/kotlin/app/linkpoint/viewer/ui/PoserDrawer.kt",
                        "app/src/main/kotlin/app/linkpoint/viewer/ui/PoserGroupPresetsSection.kt",
                    ]
                )
            self.assertEqual(ok_code, 0)
            self.assertIn("OK: 2 Kotlin file(s) clean.", stdout_ok.getvalue())

    def test_fix_removes_zero_hit_stale_allowlist_entry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            allowlists_path = _write_allowlists(root, {"CleanDrawer.kt": 1, "OtherDrawer.kt": 2})
            drawer = root / "app/src/main/kotlin/app/linkpoint/viewer/ui/CleanDrawer.kt"
            drawer.parent.mkdir(parents=True, exist_ok=True)
            drawer.write_text(
                "package app.linkpoint.viewer.ui\nfun CleanDrawer() {}\n",
                encoding="utf-8",
            )

            result = run_split_hygiene(
                root,
                [Path("app/src/main/kotlin/app/linkpoint/viewer/ui/CleanDrawer.kt")],
                fix=True,
            )
            self.assertEqual(result.violations, ())
            self.assertEqual(len(result.allowlist_ratchets), 1)
            updated = json.loads(allowlists_path.read_text(encoding="utf-8"))
            self.assertEqual(updated["legacy_literal_spacer_allowlist"], {"OtherDrawer.kt": 2})

    def test_git_discovery_scopes_to_staged_or_working_tree_kotlin_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            subprocess.run(["git", "init"], cwd=repo, check=True, capture_output=True)
            subprocess.run(["git", "config", "user.name", "Test"], cwd=repo, check=True)
            subprocess.run(["git", "config", "user.email", "test@example.com"], cwd=repo, check=True)
            subprocess.run(["git", "config", "commit.gpgsign", "false"], cwd=repo, check=True)

            staged_kt = repo / "app/src/main/kotlin/app/linkpoint/viewer/ui/Staged.kt"
            unstaged_kt = repo / "app/src/main/kotlin/app/linkpoint/viewer/ui/Unstaged.kt"
            staged_kt.parent.mkdir(parents=True, exist_ok=True)
            staged_kt.write_text("package app.linkpoint.viewer.ui\nfun s() {}\n", encoding="utf-8")
            unstaged_kt.write_text("package app.linkpoint.viewer.ui\nfun u() {}\n", encoding="utf-8")
            subprocess.run(["git", "add", "."], cwd=repo, check=True)
            subprocess.run(["git", "commit", "-m", "init"], cwd=repo, check=True, capture_output=True)

            staged_kt.write_text("package app.linkpoint.viewer.ui\nfun s2() {}\n", encoding="utf-8")
            subprocess.run(["git", "add", str(staged_kt)], cwd=repo, check=True)
            unstaged_kt.write_text("package app.linkpoint.viewer.ui\nfun u2() {}\n", encoding="utf-8")

            staged_only = discover_changed_kotlin_files(repo, staged=True)
            self.assertEqual(staged_only, [staged_kt.resolve()])

            working_tree = discover_changed_kotlin_files(repo, staged=False)
            self.assertEqual(working_tree, sorted([staged_kt.resolve(), unstaged_kt.resolve()]))


if __name__ == "__main__":
    unittest.main()
