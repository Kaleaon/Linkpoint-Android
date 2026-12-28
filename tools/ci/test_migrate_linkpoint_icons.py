"""Unit tests for tools/ci/migrate_linkpoint_icons.py."""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from check_kotlin_source_invariants import raw_material_icons_allowlist_shard_name
from migrate_linkpoint_icons import (
    LINKPOINT_ICONS_REL_PATH,
    RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH,
    UI_KOTLIN_REL_PATH,
    find_allowlist_slack,
    main,
    migrate_kotlin_source,
    parse_linkpoint_icons_catalog,
    render_ratcheted_allowlist_shards,
    scan_ui_icon_counts,
)

SAMPLE_ICONS_KT = """package app.linkpoint.viewer.theme

object LinkpointIcons {
    object Action {
        val Add: ImageVector
            get() = Icons.Filled.Add
        val BuildTools: ImageVector
            get() = Icons.Filled.Build
    }
    object Nav {
        val Back: ImageVector
            get() = Icons.AutoMirrored.Filled.ArrowBack
    }
    object System {
        val Logout: ImageVector
            get() = Icons.AutoMirrored.Filled.Logout
    }
    object World {
        val BuildTools: ImageVector
            get() = Icons.Filled.Build
    }
}
"""


class MigrateLinkpointIconsTest(unittest.TestCase):
    def test_parse_linkpoint_icons_catalog_separates_unambiguous_and_ambiguous(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "LinkpointIcons.kt"
            p.write_text(SAMPLE_ICONS_KT, encoding="utf-8")
            catalog = parse_linkpoint_icons_catalog(p)
            self.assertEqual(
                catalog.unambiguous,
                {
                    "Add": "LinkpointIcons.Action.Add",
                    "ArrowBack": "LinkpointIcons.Nav.Back",
                    "Logout": "LinkpointIcons.System.Logout",
                },
            )
            self.assertEqual(
                catalog.ambiguous,
                {
                    "Build": (
                        "LinkpointIcons.Action.BuildTools",
                        "LinkpointIcons.World.BuildTools",
                    ),
                },
            )

    def test_migrate_kotlin_source_replaces_mapped_synonyms_and_cleans_imports(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "LinkpointIcons.kt"
            p.write_text(SAMPLE_ICONS_KT, encoding="utf-8")
            catalog = parse_linkpoint_icons_catalog(p)

        source = (
            "package app.linkpoint.viewer.ui\n"
            "\n"
            "import androidx.compose.material.icons.Icons\n"
            "import androidx.compose.material.icons.automirrored.filled.ArrowBack\n"
            "import androidx.compose.material.icons.automirrored.filled.ExitToApp\n"
            "import androidx.compose.material.icons.filled.Add\n"
            "import androidx.compose.material.icons.filled.Build\n"
            "import androidx.compose.material.icons.filled.UnmappedIcon\n"
            "import androidx.compose.runtime.Composable\n"
            "\n"
            "// Icons.Filled.Add in comment should not change\n"
            'val literal = "Icons.Filled.Add"\n'
            "fun Demo() {\n"
            "    val a = Icons.Filled.Add\n"
            "    val b = Icons.AutoMirrored.Filled.ArrowBack\n"
            "    val c = Icons.AutoMirrored.Filled.ExitToApp\n"
            "    val d = Icons.Filled.Build\n"
            "    val e = Icons.Filled.UnmappedIcon\n"
            "}\n"
        )
        updated, replaced, skipped = migrate_kotlin_source(
            source,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Demo.kt",
            catalog,
            disambiguation={
                "app/src/main/kotlin/app/linkpoint/viewer/ui/Demo.kt:17:Build": "LinkpointIcons.World.BuildTools"
            },
        )
        self.assertEqual(replaced, 4)
        self.assertEqual(skipped, [])
        self.assertIn("import app.linkpoint.viewer.theme.LinkpointIcons", updated)
        # UnmappedIcon still uses Icons, so Icons root + UnmappedIcon imports remain.
        self.assertIn("import androidx.compose.material.icons.Icons", updated)
        self.assertIn("import androidx.compose.material.icons.filled.UnmappedIcon", updated)
        # Migrated icon imports are removed.
        self.assertNotIn("material.icons.filled.Add", updated)
        self.assertNotIn("material.icons.filled.Build", updated)
        self.assertNotIn("automirrored.filled.ArrowBack", updated)
        self.assertNotIn("automirrored.filled.ExitToApp", updated)
        # Comment and string literal preserved.
        self.assertIn("// Icons.Filled.Add in comment should not change", updated)
        self.assertIn('val literal = "Icons.Filled.Add"', updated)
        # Replacements applied.
        self.assertIn("val a = LinkpointIcons.Action.Add", updated)
        self.assertIn("val b = LinkpointIcons.Nav.Back", updated)
        self.assertIn("val c = LinkpointIcons.System.Logout", updated)
        self.assertIn("val d = LinkpointIcons.World.BuildTools", updated)
        self.assertIn("val e = Icons.Filled.UnmappedIcon", updated)

    def test_migrate_removes_icons_root_import_when_zero_raw_icons_remain(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "LinkpointIcons.kt"
            p.write_text(SAMPLE_ICONS_KT, encoding="utf-8")
            catalog = parse_linkpoint_icons_catalog(p)

        source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material.icons.Icons\n"
            "import androidx.compose.material.icons.filled.Add\n"
            "val x = Icons.Filled.Add\n"
        )
        updated, replaced, _ = migrate_kotlin_source(
            source, "app/src/main/kotlin/app/linkpoint/viewer/ui/OnlyMapped.kt", catalog
        )
        self.assertEqual(replaced, 1)
        self.assertNotIn("androidx.compose.material.icons.Icons", updated)
        self.assertNotIn("androidx.compose.material.icons.filled.Add", updated)
        self.assertIn("import app.linkpoint.viewer.theme.LinkpointIcons", updated)

    def test_ratchet_and_slack_check_end_to_end(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            icons_path = root / LINKPOINT_ICONS_REL_PATH
            icons_path.parent.mkdir(parents=True)
            icons_path.write_text(SAMPLE_ICONS_KT, encoding="utf-8")

            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "CleanAfterMigration.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.material.icons.Icons\n"
                "import androidx.compose.material.icons.filled.Add\n"
                "val a = Icons.Filled.Add\n",
                encoding="utf-8",
            )
            (ui_dir / "Mixed.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.material.icons.Icons\n"
                "import androidx.compose.material.icons.filled.Add\n"
                "import androidx.compose.material.icons.filled.CustomUnmapped\n"
                "val a = Icons.Filled.Add\n"
                "val b = Icons.Filled.CustomUnmapped\n",
                encoding="utf-8",
            )

            allowlist_dir = root / RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH
            allowlist_dir.mkdir(parents=True)
            clean_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/CleanAfterMigration.kt"
            mixed_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/Mixed.kt"
            clean_shard = allowlist_dir / raw_material_icons_allowlist_shard_name(clean_rel)
            mixed_shard = allowlist_dir / raw_material_icons_allowlist_shard_name(mixed_rel)
            clean_shard.write_text(f"{clean_rel} 1\n", encoding="utf-8")
            mixed_shard.write_text(f"{mixed_rel} 5\n", encoding="utf-8")

            # Before ratcheting, Mixed.kt has slack (5 vs 2).
            observed_before, _ = scan_ui_icon_counts(root)
            self.assertEqual(len(find_allowlist_slack(observed_before, {
                clean_rel: 1,
                mixed_rel: 5,
            })), 1)

            rc = main(["--repo-root", str(root), "--migrate", "--ratchet-allowlist", "--check-slack"])
            self.assertEqual(rc, 0)

            self.assertFalse(clean_shard.exists())
            self.assertEqual(mixed_shard.read_text(encoding="utf-8"), f"{mixed_rel} 1\n")

            # Verify render_ratcheted_allowlist_shards omits zero-count entries.
            self.assertEqual(
                render_ratcheted_allowlist_shards({mixed_rel: 2, clean_rel: 0}),
                {raw_material_icons_allowlist_shard_name(mixed_rel): f"{mixed_rel} 2\n"},
            )

    def test_migrate_automirrored_wave3_icons_and_fail_check_slack_on_excess_budget(self) -> None:
        icons_kt = (
            "package app.linkpoint.viewer.theme\n\n"
            "object LinkpointIcons {\n"
            "    object Action {\n"
            "        val Redo: ImageVector\n"
            "            get() = Icons.AutoMirrored.Filled.Redo\n"
            "        val Sort: ImageVector\n"
            "            get() = Icons.AutoMirrored.Filled.Sort\n"
            "    }\n"
            "}\n"
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            icons_path = root / LINKPOINT_ICONS_REL_PATH
            icons_path.parent.mkdir(parents=True)
            icons_path.write_text(icons_kt, encoding="utf-8")

            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            screen_rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/SortScreen.kt"
            (ui_dir / "SortScreen.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.material.icons.Icons\n"
                "import androidx.compose.material.icons.automirrored.filled.Redo\n"
                "import androidx.compose.material.icons.automirrored.filled.Sort\n"
                "import androidx.compose.material.icons.filled.SwapHoriz\n"
                "val a = Icons.AutoMirrored.Filled.Redo\n"
                "val b = Icons.AutoMirrored.Filled.Sort\n"
                "val c = Icons.Filled.SwapHoriz\n",
                encoding="utf-8",
            )

            allowlist_dir = root / RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH
            allowlist_dir.mkdir(parents=True)
            shard = allowlist_dir / raw_material_icons_allowlist_shard_name(screen_rel)
            shard.write_text(f"{screen_rel} 4\n", encoding="utf-8")

            # Excess budget (4 vs 3 observed) must fail --check-slack before ratcheting.
            self.assertEqual(main(["--repo-root", str(root), "--check-slack"]), 1)

            rc = main(["--repo-root", str(root), "--migrate", "--ratchet-allowlist", "--check-slack"])
            self.assertEqual(rc, 0)
            migrated = (ui_dir / "SortScreen.kt").read_text(encoding="utf-8")
            self.assertIn("LinkpointIcons.Action.Redo", migrated)
            self.assertIn("LinkpointIcons.Action.Sort", migrated)
            self.assertIn("Icons.Filled.SwapHoriz", migrated)
            self.assertNotIn("automirrored.filled.Redo", migrated)
            self.assertNotIn("automirrored.filled.Sort", migrated)
            self.assertEqual(shard.read_text(encoding="utf-8"), f"{screen_rel} 1\n")


if __name__ == "__main__":
    unittest.main()
