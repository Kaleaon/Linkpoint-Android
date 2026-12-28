#!/usr/bin/env python3
"""Unit tests for tools/ci/check_trace_catalog_parity.py and perfetto_trace_catalog.py."""

from __future__ import annotations

from pathlib import Path
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_trace_catalog_parity as checker  # noqa: E402
import perfetto_trace_catalog as catalog_mod  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]


class TraceCatalogParityTest(unittest.TestCase):
    def _make_minimal_repo(self, root: Path) -> None:
        (root / "tools/ci").mkdir(parents=True, exist_ok=True)
        shutil.copy2(
            REPO_ROOT / "tools/ci/perfetto_trace_catalog.json",
            root / "tools/ci/perfetto_trace_catalog.json",
        )
        kt_dst = root / checker.KOTLIN_CATALOG_REL
        kt_dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(REPO_ROOT / checker.KOTLIN_CATALOG_REL, kt_dst)
        (root / "core/src/main/kotlin").mkdir(parents=True, exist_ok=True)
        (root / "world/src/main/kotlin").mkdir(parents=True, exist_ok=True)

    def test_real_repository_passes_parity_check(self) -> None:
        errors = checker.check_trace_catalog_parity(REPO_ROOT)
        self.assertEqual(errors, [])

    def test_fails_when_synthetic_unregistered_section_added_to_world(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_minimal_repo(root)
            (root / "world/src/main/kotlin/SyntheticTrace.kt").write_text(
                'package app.linkpoint.viewer.world\n'
                'fun run() { CoreTrace.section("Linkpoint.SyntheticUnregistered") {} }\n',
                encoding="utf-8",
            )
            errors = checker.check_trace_catalog_parity(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("Linkpoint.SyntheticUnregistered", errors[0])

    def test_fails_when_synthetic_unregistered_section_added_to_core(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_minimal_repo(root)
            (root / "core/src/main/kotlin/SyntheticCoreTrace.kt").write_text(
                'package app.linkpoint.core\n'
                'fun run() { CoreTrace.section("Linkpoint.CoreUnregistered") {} }\n',
                encoding="utf-8",
            )
            errors = checker.check_trace_catalog_parity(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("Linkpoint.CoreUnregistered", errors[0])

    def test_fails_when_unregistered_capability_asset_cache_label_added(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_minimal_repo(root)
            (root / "core/src/main/kotlin/SyntheticFetcher.kt").write_text(
                'package app.linkpoint.core\n'
                'val cache = CapabilityAssetCache(label = "Gesture map")\n',
                encoding="utf-8",
            )
            errors = checker.check_trace_catalog_parity(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("Gesture map", errors[0])

    def test_allows_documented_wrapper_exclusion_and_registered_sections(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_minimal_repo(root)
            (root / "world/src/main/kotlin/KnownTraces.kt").write_text(
                'package app.linkpoint.viewer.world\n'
                'fun run() {\n'
                '    CoreTrace.section("Linkpoint.Swap") {}\n'
                '    CoreTrace.section("Linkpoint.HudRender") {}\n'
                '    CoreTrace.section("Linkpoint.ProjectedLabels") {}\n'
                '}\n',
                encoding="utf-8",
            )
            errors = checker.check_trace_catalog_parity(root)
            self.assertEqual(errors, [])

    def test_fails_when_kotlin_catalog_drifts_from_json(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_minimal_repo(root)
            kt_path = root / checker.KOTLIN_CATALOG_REL
            kt_path.write_text(
                kt_path.read_text(encoding="utf-8").replace(
                    '"Linkpoint.HudRender"', '"Linkpoint.HudRenderRenamed"'
                ),
                encoding="utf-8",
            )
            errors = checker.check_trace_catalog_parity(root)
            self.assertTrue(any("exactSections drift" in err for err in errors), errors)

    def test_fails_on_direct_trace_begin_section_in_unified_world_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_minimal_repo(root)
            target = root / checker.NO_DIRECT_TRACE_BEGIN_FILES[0]
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(
                'package app.linkpoint.viewer.world\n'
                'fun f() { Trace.beginSection("Linkpoint.ProjectedLabels") }\n',
                encoding="utf-8",
            )
            errors = checker.check_trace_catalog_parity(root)
            self.assertTrue(any("direct Trace.beginSection call" in err for err in errors), errors)

    def test_normalize_metric_token_strips_spaces_and_punctuation(self) -> None:
        self.assertEqual(catalog_mod.normalize_metric_token("Sculpt map"), "SculptMap")
        self.assertEqual(catalog_mod.normalize_metric_token("Material"), "Material")
        self.assertEqual(catalog_mod.normalize_metric_token("pbr-material_v2"), "PbrMaterialV2")
        for metric in catalog_mod.ALL_VIEWPORT_RENDERER_TRACE_METRICS:
            self.assertTrue(metric.isalnum(), f"Expected alphanumeric metric name, got {metric!r}")


if __name__ == "__main__":
    unittest.main()
