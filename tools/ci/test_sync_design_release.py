#!/usr/bin/env python3
"""Unit tests for tools/ci/sync_design_release.py."""

import hashlib
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sync_design_release  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
DISPATCH_WORKFLOW_PATH = REPO_ROOT / ".github" / "workflows" / "dispatch-design-upstream.yml"
EXPECTED_SKIN_CONTROL_PATHS = (
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinCheckboxControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinNativeControlPalettes.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinProgressControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinRadioControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSliderControl.kt",
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
)


def _load_workflow_yaml(path: Path) -> dict:
    proc = subprocess.run(
        [
            "ruby",
            "-ryaml",
            "-rjson",
            "-e",
            (
                'wf = YAML.safe_load(File.read(ARGV[0], encoding: "UTF-8"), '
                "permitted_classes: [Symbol], aliases: true); "
                "puts JSON.generate(wf)"
            ),
            str(path),
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    parsed = json.loads(proc.stdout)
    assert isinstance(parsed, dict)
    return parsed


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


class DispatchDesignUpstreamWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.workflow = _load_workflow_yaml(DISPATCH_WORKFLOW_PATH)
        cls.on_block = cls.workflow.get("on", cls.workflow.get("true"))
        assert isinstance(cls.on_block, dict)

    def _get_dispatch_step(self) -> dict:
        steps = self.workflow["jobs"]["dispatch-upstream"]["steps"]
        for step in steps:
            if isinstance(step, dict) and "dispatches" in str(step.get("run", "")):
                return step
        self.fail("Could not locate dispatch step in dispatch-design-upstream.yml")

    def test_permissions_and_triggers(self) -> None:
        self.assertEqual(self.workflow.get("permissions"), {"contents": "read"})
        self.assertIn("push", self.on_block)
        self.assertIn("main", self.on_block["push"]["branches"])

        wf_dispatch = self.on_block.get("workflow_dispatch")
        self.assertIsInstance(wf_dispatch, dict, "workflow_dispatch trigger must be configured")
        ref_input = (wf_dispatch.get("inputs") or {}).get("ref")
        self.assertIsInstance(ref_input, dict, "workflow_dispatch must define optional 'ref' input")
        self.assertFalse(ref_input.get("required", False))

    def test_watched_paths_resolve_to_tracked_files_and_include_skin_controls(self) -> None:
        watched_paths = self.on_block["push"]["paths"]
        self.assertIsInstance(watched_paths, list)
        self.assertTrue(watched_paths, "on.push.paths must not be empty")

        self.assertNotIn(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/components/SkinNativeControls.kt",
            watched_paths,
        )
        for expected_path in EXPECTED_SKIN_CONTROL_PATHS:
            self.assertIn(expected_path, watched_paths)

        for pattern in watched_paths:
            proc = subprocess.run(
                ["git", "ls-files", "--", pattern],
                cwd=REPO_ROOT,
                capture_output=True,
                text=True,
                check=True,
            )
            matched = [line for line in proc.stdout.splitlines() if line.strip()]
            self.assertTrue(
                matched,
                f"Watched path '{pattern}' in {DISPATCH_WORKFLOW_PATH.name} does not match any tracked file",
            )

    def test_dispatch_step_fails_nonzero_when_token_is_empty(self) -> None:
        step = self._get_dispatch_step()
        run_script = step["run"]
        step_env = step.get("env") or {}
        self.assertEqual(step_env.get("DISPATCH_TOKEN"), "${{ secrets.DESIGN_SYNC_DISPATCH_TOKEN }}")
        self.assertEqual(step_env.get("COMMIT_SHA"), "${{ github.sha }}")
        self.assertEqual(step_env.get("INPUT_REF"), "${{ inputs.ref }}")

        with tempfile.TemporaryDirectory() as tmp:
            summary_path = Path(tmp) / "step-summary.md"
            env = os.environ.copy()
            env.update(
                {
                    "DISPATCH_TOKEN": "",
                    "COMMIT_SHA": "a" * 40,
                    "INPUT_REF": "",
                    "GITHUB_STEP_SUMMARY": str(summary_path),
                }
            )
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc.returncode, 0, "Empty DESIGN_SYNC_DISPATCH_TOKEN must exit non-zero")
            combined_output = proc.stdout + proc.stderr
            self.assertIn("::error::", combined_output)
            self.assertIn("DESIGN_SYNC_DISPATCH_TOKEN", combined_output)
            self.assertTrue(summary_path.is_file(), "GITHUB_STEP_SUMMARY must be written on missing token")
            summary_text = summary_path.read_text(encoding="utf-8")
            self.assertIn("DESIGN_SYNC_DISPATCH_TOKEN", summary_text)
            self.assertIn("Kaleaon/linkpoint-design", summary_text)

    def test_dispatch_step_posts_android_contracts_updated_with_ref_and_source_repo(self) -> None:
        step = self._get_dispatch_step()
        run_script = step["run"]

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            capture_file = tmp_path / "curl-capture.json"
            stub_curl = tmp_path / "curl"
            stub_curl.write_text(
                "#!/usr/bin/env python3\n"
                "import json, os, sys\n"
                "args = sys.argv[1:]\n"
                "payload = None\n"
                "url = None\n"
                "i = 0\n"
                "while i < len(args):\n"
                "    if args[i] == '-d' and i + 1 < len(args):\n"
                "        payload = json.loads(args[i + 1])\n"
                "        i += 2\n"
                "    elif args[i].startswith('https://'):\n"
                "        url = args[i]\n"
                "        i += 1\n"
                "    else:\n"
                "        i += 1\n"
                "with open(os.environ['CAPTURE_FILE'], 'w', encoding='utf-8') as fh:\n"
                "    json.dump({'url': url, 'payload': payload}, fh)\n",
                encoding="utf-8",
            )
            stub_curl.chmod(stub_curl.stat().st_mode | stat.S_IXUSR)

            base_env = os.environ.copy()
            base_env["PATH"] = f"{tmp_path}:{base_env.get('PATH', '')}"
            base_env["CAPTURE_FILE"] = str(capture_file)
            base_env["DISPATCH_TOKEN"] = "ghp_test_token_value"
            base_env["COMMIT_SHA"] = "1" * 40

            # Default push / empty workflow_dispatch ref falls back to COMMIT_SHA
            env_default = dict(base_env, INPUT_REF="")
            proc = subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env_default,
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertEqual(proc.returncode, 0)
            captured = json.loads(capture_file.read_text(encoding="utf-8"))
            self.assertEqual(
                captured["url"],
                "https://api.github.com/repos/Kaleaon/linkpoint-design/dispatches",
            )
            self.assertEqual(captured["payload"]["event_type"], "android-contracts-updated")
            self.assertEqual(
                captured["payload"]["client_payload"],
                {
                    "source_repo": "Kaleaon/Linkpoint-Android",
                    "ref": "1" * 40,
                },
            )

            # Explicit workflow_dispatch ref overrides COMMIT_SHA
            env_override = dict(base_env, INPUT_REF="  2" + "2" * 39 + "  ")
            subprocess.run(
                ["bash", "-c", run_script],
                cwd=REPO_ROOT,
                env=env_override,
                capture_output=True,
                text=True,
                check=True,
            )
            captured_override = json.loads(capture_file.read_text(encoding="utf-8"))
            self.assertEqual(captured_override["payload"]["event_type"], "android-contracts-updated")
            self.assertEqual(
                captured_override["payload"]["client_payload"],
                {
                    "source_repo": "Kaleaon/Linkpoint-Android",
                    "ref": "2" * 40,
                },
            )


if __name__ == "__main__":
    unittest.main()
