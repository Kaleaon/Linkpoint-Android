#!/usr/bin/env python3
"""Unit tests for tools/ci/sync_design_release.py."""

import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sync_design_release  # noqa: E402


class SyncDesignReleaseTest(unittest.TestCase):
    def _write_mock_bundle(self, bundle_dir: Path, tag: str = "v1.0.0", commit: str = "a" * 40):
        bundles = {}
        for name in (
            "canonical-tokens.json",
            "icon-registry.v1.json",
            "skin-contracts.v1.json",
            "navigation-taxonomy.v1.json",
            "screen-catalog.json",
        ):
            payload = json.dumps({"schemaVersion": 1, "sourceCommit": commit, "name": name}) + "\n"
            path = bundle_dir / name
            path.write_text(payload, encoding="utf-8")
            bundles[name] = {
                "file": name,
                "schemaVersion": 1,
                "sha256": hashlib.sha256(payload.encode("utf-8")).hexdigest(),
                "bytes": len(payload.encode("utf-8")),
            }
        manifest = {
            "schemaVersion": 1,
            "releaseTag": tag,
            "sourceRepository": "Kaleaon/linkpoint-design",
            "sourceCommit": commit,
            "bundles": bundles,
        }
        (bundle_dir / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        return manifest

    def test_verify_and_apply_copies_all_bundles_and_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()
            self._write_mock_bundle(bundle_dir, tag="v1.2.0", commit="b" * 40)

            manifest = sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)
            self.assertEqual(manifest["releaseTag"], "v1.2.0")
            self.assertTrue((repo_dir / "app/src/main/design-tokens/canonical-tokens.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/icon-registry.v1.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/skin-contracts.v1.json").is_file())
            self.assertTrue((repo_dir / "app/src/main/design-tokens/release-manifest.json").is_file())
            self.assertTrue(
                (repo_dir / "app/src/test/resources/navigation/navigation-taxonomy.v1.json").is_file()
            )
            self.assertTrue((repo_dir / "app/src/test/resources/screen-catalog.json").is_file())

    def test_verify_and_apply_rejects_checksum_mismatch(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundle_dir = root / "bundle"
            repo_dir = root / "repo"
            bundle_dir.mkdir()
            repo_dir.mkdir()
            self._write_mock_bundle(bundle_dir)
            (bundle_dir / "canonical-tokens.json").write_text('{"tampered": true}\n', encoding="utf-8")

            with self.assertRaises(ValueError):
                sync_design_release.verify_and_apply(bundle_dir, repo_root=repo_dir)

    def test_evaluate_drift_detects_stale_release_and_in_sync(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest_path = root / "release-manifest.json"
            tokens_path = root / "canonical-tokens.json"
            manifest_path.write_text(
                json.dumps({"releaseTag": "v1.0.0", "sourceCommit": "a" * 40}),
                encoding="utf-8",
            )
            stale = sync_design_release.evaluate_drift(
                manifest_path, tokens_path, latest_tag="v1.1.0", latest_head="b" * 40
            )
            self.assertEqual(stale["status"], "stale_release")
            self.assertTrue(stale["release_drifted"])

            in_sync = sync_design_release.evaluate_drift(
                manifest_path, tokens_path, latest_tag="v1.0.0", latest_head="a" * 40
            )
            self.assertEqual(in_sync["status"], "in_sync")
            self.assertFalse(in_sync["release_drifted"])

    def test_echo_loop_guard_blocks_bots_and_trailers(self):
        self.assertTrue(sync_design_release.is_echo_loop_commit("github-actions[bot]", "msg")[0])
        self.assertTrue(
            sync_design_release.is_echo_loop_commit(
                "Human", "chore(design): sync\n\nDesign-Sync-Origin: linkpoint-design\n"
            )[0]
        )
        self.assertFalse(
            sync_design_release.is_echo_loop_commit("Mobile Engineer", "feat(theme): adjust contrast")[0]
        )


if __name__ == "__main__":
    unittest.main()
