#!/usr/bin/env python3
"""Unit tests for tools/ci/check_named_viewer_resources.py."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
SCRIPT_PATH = SCRIPT_DIR / "check_named_viewer_resources.py"
REPO_ROOT = SCRIPT_DIR.parents[1]

sys.path.insert(0, str(SCRIPT_DIR))
import check_named_viewer_resources as guard  # noqa: E402


def _write_minimal_repo(
    root: Path,
    *,
    feature_kotlin: str,
    xml_body: str,
    chunk_body: str,
    plural_body: str = "",
    main_calls_chunk: bool = True,
) -> None:
    """Create a minimal synthetic multi-module repository under `root`."""
    host_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/host"
    host_dir.mkdir(parents=True, exist_ok=True)
    chunk_call = (
        "        val c0 = resolveStringResChunk0(name)\n        if (c0 != 0) return c0\n"
        if main_calls_chunk
        else ""
    )
    (host_dir / "AppViewerUiNamedResources.kt").write_text(
        "package app.linkpoint.viewer.host\n\n"
        "import app.linkpoint.viewer.R\n\n"
        "internal object AppViewerUiNamedResources {\n"
        "    fun resolveStringRes(name: String): Int {\n"
        f"{chunk_call}"
        "        return 0\n"
        "    }\n\n"
        "    fun resolvePluralRes(name: String): Int = when (name) {\n"
        f"{plural_body}"
        "        else -> 0\n"
        "    }\n"
        "}\n",
        encoding="utf-8",
    )
    (host_dir / "AppViewerUiNamedResourcesChunksA.kt").write_text(
        "package app.linkpoint.viewer.host\n\n"
        "import app.linkpoint.feature.demo.R as FeatureDemoR\n\n"
        "internal fun resolveStringResChunk0(name: String): Int = when (name) {\n"
        f"{chunk_body}"
        "    else -> 0\n"
        "}\n",
        encoding="utf-8",
    )

    feature_kt = root / "feature-demo/src/main/kotlin/app/linkpoint/demo/DemoScreen.kt"
    feature_kt.parent.mkdir(parents=True, exist_ok=True)
    feature_kt.write_text(feature_kotlin, encoding="utf-8")

    values_xml = root / "feature-demo/src/main/res/values/strings.xml"
    values_xml.parent.mkdir(parents=True, exist_ok=True)
    values_xml.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<resources>\n"
        f"{xml_body}"
        "</resources>\n",
        encoding="utf-8",
    )


class CheckNamedViewerResourcesTest(unittest.TestCase):
    def test_valid_named_resource_mappings_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_repo(
                root,
                feature_kotlin=(
                    "package app.linkpoint.demo\n"
                    "fun Demo(context: Any) {\n"
                    '    viewerStringResource("demo_title", "Demo")\n'
                    '    ViewerResourceBridge.stringResByName(name = "demo_subtitle")\n'
                    '    ViewerResourceBridge.getStringByName(context, "demo_action", "Go")\n'
                    '    val chip = Chip(labelResName = "demo_chip")\n'
                    '    viewerPluralStringResource("demo_items", "%1$d item", "%1$d items", 2, 2)\n'
                    '    ViewerResourceBridge.getQuantityStringByName(context, name = "demo_prims", quantity = 1)\n'
                    "}\n"
                ),
                xml_body=(
                    '    <string name="demo_title">Demo</string>\n'
                    '    <string name="demo_subtitle">Sub</string>\n'
                    '    <string name="demo_action">Go</string>\n'
                    '    <string name="demo_chip">Chip</string>\n'
                    '    <plurals name="demo_items"><item quantity="one">%1$d item</item><item quantity="other">%1$d items</item></plurals>\n'
                    '    <plurals name="demo_prims"><item quantity="one">%1$d prim</item><item quantity="other">%1$d prims</item></plurals>\n'
                ),
                chunk_body=(
                    '    "demo_title" -> FeatureDemoR.string.demo_title\n'
                    '    "demo_subtitle" -> FeatureDemoR.string.demo_subtitle\n'
                    '    "demo_action" -> FeatureDemoR.string.demo_action\n'
                    '    "demo_chip" -> FeatureDemoR.string.demo_chip\n'
                ),
                plural_body=(
                    '        "demo_items" -> FeatureDemoR.plurals.demo_items\n'
                    '        "demo_prims" -> FeatureDemoR.plurals.demo_prims\n'
                ),
            )
            violations, str_count, plural_count = guard.check_named_viewer_resources(root)
            self.assertEqual([], violations)
            self.assertEqual(4, str_count)
            self.assertEqual(2, plural_count)

    def test_detects_missing_bridge_registration(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_repo(
                root,
                feature_kotlin=(
                    "fun Demo() {\n"
                    '    viewerStringResource("unregistered_string", "Fallback")\n'
                    '    viewerPluralStringResource("unregistered_plural", "1", "2", 2)\n'
                    "}\n"
                ),
                xml_body=(
                    '    <string name="unregistered_string">Fallback</string>\n'
                    '    <plurals name="unregistered_plural"><item quantity="one">1</item><item quantity="other">2</item></plurals>\n'
                ),
                chunk_body="",
                plural_body="",
            )
            violations, _, _ = guard.check_named_viewer_resources(root)
            kinds = {(v.kind, v.key) for v in violations}
            self.assertIn(("missing_bridge_string", "unregistered_string"), kinds)
            self.assertIn(("missing_bridge_plural", "unregistered_plural"), kinds)

    def test_detects_missing_base_xml_definition(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_repo(
                root,
                feature_kotlin=(
                    "fun Demo() {\n"
                    '    viewerStringResource("missing_xml_string", "Fallback")\n'
                    '    viewerPluralStringResource("missing_xml_plural", "1", "2", 2)\n'
                    "}\n"
                ),
                xml_body="",
                chunk_body='    "missing_xml_string" -> FeatureDemoR.string.missing_xml_string\n',
                plural_body='        "missing_xml_plural" -> FeatureDemoR.plurals.missing_xml_plural\n',
            )
            violations, _, _ = guard.check_named_viewer_resources(root)
            kinds = {(v.kind, v.key) for v in violations}
            self.assertIn(("missing_xml_string", "missing_xml_string"), kinds)
            self.assertIn(("missing_xml_plural", "missing_xml_plural"), kinds)

    def test_detects_unwired_chunk_helper(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_repo(
                root,
                feature_kotlin='fun Demo() { viewerStringResource("orphan_key", "Orphan") }\n',
                xml_body='    <string name="orphan_key">Orphan</string>\n',
                chunk_body='    "orphan_key" -> FeatureDemoR.string.orphan_key\n',
                main_calls_chunk=False,
            )
            violations, _, _ = guard.check_named_viewer_resources(root)
            kinds = {(v.kind, v.key) for v in violations}
            self.assertIn(("unwired_resource_chunk", "resolveStringResChunk0"), kinds)
            self.assertIn(("missing_bridge_string", "orphan_key"), kinds)

    def test_ignores_commented_out_calls(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_repo(
                root,
                feature_kotlin=(
                    "fun Demo() {\n"
                    '    // viewerStringResource("commented_line_key", "Ignored")\n'
                    '    /* viewerPluralStringResource("commented_block_key", "1", "2", 1) */\n'
                    '    viewerStringResource("real_key", "Real")\n'
                    "}\n"
                ),
                xml_body='    <string name="real_key">Real</string>\n',
                chunk_body='    "real_key" -> FeatureDemoR.string.real_key\n',
            )
            violations, str_count, plural_count = guard.check_named_viewer_resources(root)
            self.assertEqual([], violations)
            self.assertEqual(1, str_count)
            self.assertEqual(0, plural_count)

    def test_cli_passes_on_real_repository(self) -> None:
        proc = subprocess.run(
            [sys.executable, str(SCRIPT_PATH), "--repo-root", str(REPO_ROOT)],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(0, proc.returncode, msg=f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        self.assertIn("[check_named_viewer_resources] OK:", proc.stdout)


if __name__ == "__main__":
    unittest.main()
