#!/usr/bin/env python3
"""Unit tests for tools/ci/check_contract_provenance.py."""

from __future__ import annotations

import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import urllib.error

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

import check_contract_provenance as provenance  # noqa: E402


class _FakeResponse:
    def __init__(self, payload: dict[str, object]) -> None:
        self._bytes = json.dumps(payload).encode("utf-8")

    def read(self) -> bytes:
        return self._bytes

    def __enter__(self) -> _FakeResponse:
        return self

    def __exit__(self, *_args: object) -> None:
        return None


def _run_git(cwd: Path, *args: str) -> str:
    proc = subprocess.run(
        ["git", "-C", str(cwd), *args],
        capture_output=True,
        text=True,
        check=True,
    )
    return proc.stdout.strip()


def _write_synthetic_contracts(repo_root: Path, source_commit: str) -> None:
    bundles: dict[str, dict[str, object]] = {}
    for rel_path, require_source_hash, hash_mode in provenance.CONTRACT_SPECS:
        target = repo_root / rel_path
        target.parent.mkdir(parents=True, exist_ok=True)
        payload: dict[str, object] = {
            "schemaVersion": 1,
            "name": target.name,
            "sourceCommit": source_commit,
        }
        digest = provenance.compute_content_hash(payload, hash_mode=hash_mode)
        payload["contentHash"] = digest
        if require_source_hash:
            payload["sourceContentHash"] = digest
        serialized = json.dumps(payload, indent=2) + "\n"
        target.write_text(serialized, encoding="utf-8")
        bundles[target.name] = {
            "file": target.name,
            "schemaVersion": 1,
            "contentHash": digest,
            "sha256": hashlib.sha256(serialized.encode("utf-8")).hexdigest(),
            "bytes": len(serialized.encode("utf-8")),
        }
    manifest_path = repo_root / provenance.RELEASE_MANIFEST_REL_PATH
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    manifest = {
        "schemaVersion": 1,
        "releaseTag": "v1.0.0",
        "sourceRepository": provenance.DEFAULT_UPSTREAM_REPO,
        "sourceCommit": source_commit,
        "bundles": bundles,
    }
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


class CheckContractProvenanceTest(unittest.TestCase):
    def test_live_repo_contracts_pass_offline_verification(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        errors, commits = provenance.verify_contracts(repo_root=repo_root)
        self.assertEqual(errors, [])
        self.assertEqual(len(provenance.CONTRACT_SPECS), 13)
        self.assertEqual(len(commits), len(provenance.CONTRACT_SPECS))
        self.assertEqual(len(set(commits.values())), 1)

    def test_rejects_missing_release_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_synthetic_contracts(root, "a" * 40)
            (root / provenance.RELEASE_MANIFEST_REL_PATH).unlink()

            errors, _ = provenance.verify_contracts(repo_root=root)
            self.assertTrue(
                any("missing required release-manifest.json" in e for e in errors),
                errors,
            )

    def test_rejects_split_source_commits_and_manifest_mismatch(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            sha_a = "a" * 40
            sha_b = "b" * 40
            _write_synthetic_contracts(root, sha_a)

            ff_path = root / "tools/ci/contracts/form-factor-tokens.v1.json"
            doc = json.loads(ff_path.read_text(encoding="utf-8"))
            doc["sourceCommit"] = sha_b
            serialized = json.dumps(doc, indent=2) + "\n"
            ff_path.write_text(serialized, encoding="utf-8")

            # Also update manifest sha256 so only sourceCommit split/mismatch triggers.
            manifest_path = root / provenance.RELEASE_MANIFEST_REL_PATH
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            manifest["bundles"]["form-factor-tokens.v1.json"]["sha256"] = hashlib.sha256(
                serialized.encode("utf-8")
            ).hexdigest()
            manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

            errors, _ = provenance.verify_contracts(repo_root=root)
            self.assertTrue(any("split sourceCommit values" in e for e in errors), errors)
            self.assertTrue(
                any("form-factor-tokens.v1.json: sourceCommit" in e and "does not match" in e for e in errors),
                errors,
            )

    def test_detects_tampered_content_hash_and_invalid_source_commit(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            sha = "a" * 40
            _write_synthetic_contracts(root, sha)

            tokens_path = root / "app/src/main/design-tokens/canonical-tokens.json"
            doc = json.loads(tokens_path.read_text(encoding="utf-8"))
            doc["name"] = "tampered-tokens"
            tokens_path.write_text(json.dumps(doc), encoding="utf-8")

            v2_path = root / "app/src/main/design-tokens/skin-contracts.v2.json"
            v2_doc = json.loads(v2_path.read_text(encoding="utf-8"))
            v2_doc["name"] = "tampered-v2"
            v2_path.write_text(json.dumps(v2_doc), encoding="utf-8")

            declutter_path = root / "app/src/test/resources/navigation/declutter-contracts.v1.json"
            declutter_doc = json.loads(declutter_path.read_text(encoding="utf-8"))
            declutter_doc["name"] = "tampered-declutter"
            declutter_path.write_text(json.dumps(declutter_doc), encoding="utf-8")

            catalog_path = root / "app/src/test/resources/screen-catalog.json"
            catalog_doc = json.loads(catalog_path.read_text(encoding="utf-8"))
            catalog_doc["name"] = "tampered"
            catalog_path.write_text(json.dumps(catalog_doc), encoding="utf-8")

            allowlist_path = root / "app/src/test/resources/android-overlay-allowlist.json"
            allowlist_doc = json.loads(allowlist_path.read_text(encoding="utf-8"))
            allowlist_doc["name"] = "tampered-allowlist"
            allowlist_path.write_text(json.dumps(allowlist_doc), encoding="utf-8")

            icons_path = root / "app/src/main/design-tokens/icon-registry.v1.json"
            icon_doc = json.loads(icons_path.read_text(encoding="utf-8"))
            icon_doc["sourceCommit"] = "not-a-sha"
            icons_path.write_text(json.dumps(icon_doc), encoding="utf-8")

            errors, _ = provenance.verify_contracts(repo_root=root)
            self.assertTrue(any("canonical-tokens.json: contentHash mismatch" in e for e in errors), errors)
            self.assertTrue(any("skin-contracts.v2.json: contentHash mismatch" in e for e in errors), errors)
            self.assertTrue(any("declutter-contracts.v1.json: contentHash mismatch" in e for e in errors), errors)
            self.assertTrue(any("screen-catalog.json: contentHash mismatch" in e for e in errors), errors)
            self.assertTrue(any("android-overlay-allowlist.json: contentHash mismatch" in e for e in errors), errors)
            self.assertTrue(any("icon-registry.v1.json: sourceCommit must be a 40-character" in e for e in errors), errors)

    def test_local_design_repo_accepts_main_ancestor_and_rejects_unmerged_branch_commit(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            design_repo = tmp_path / "linkpoint-design"
            design_repo.mkdir()
            _run_git(design_repo, "init", "-b", "main")
            _run_git(design_repo, "config", "user.email", "test@linkpoint.app")
            _run_git(design_repo, "config", "user.name", "Linkpoint Test")

            (design_repo / "README.md").write_text("main commit\n", encoding="utf-8")
            _run_git(design_repo, "add", "README.md")
            _run_git(design_repo, "commit", "-m", "initial main commit")
            main_sha = _run_git(design_repo, "rev-parse", "HEAD")

            _run_git(design_repo, "checkout", "-b", "feature/unmerged")
            (design_repo / "README.md").write_text("feature commit\n", encoding="utf-8")
            _run_git(design_repo, "add", "README.md")
            _run_git(design_repo, "commit", "-m", "unmerged feature commit")
            feature_sha = _run_git(design_repo, "rev-parse", "HEAD")
            _run_git(design_repo, "checkout", "main")

            android_root = tmp_path / "Linkpoint-Android"
            _write_synthetic_contracts(android_root, main_sha)
            errors_main, _ = provenance.verify_contracts(
                repo_root=android_root,
                design_repo=design_repo,
                target_ref="main",
            )
            self.assertEqual(errors_main, [])

            _write_synthetic_contracts(android_root, feature_sha)
            errors_feature, _ = provenance.verify_contracts(
                repo_root=android_root,
                design_repo=design_repo,
                target_ref="main",
            )
            self.assertEqual(len(errors_feature), len(provenance.CONTRACT_SPECS) + 1)
            self.assertTrue(all("not an ancestor of main" in e for e in errors_feature), errors_feature)

    def test_remote_github_compare_api_accepts_ahead_and_rejects_diverged_or_404(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            sha = "b" * 40
            _write_synthetic_contracts(root, sha)

            errors_ok, _ = provenance.verify_contracts(
                repo_root=root,
                verify_remote=True,
                remote_opener=lambda _req: _FakeResponse({"status": "ahead"}),
            )
            self.assertEqual(errors_ok, [])

            errors_diverged, _ = provenance.verify_contracts(
                repo_root=root,
                verify_remote=True,
                remote_opener=lambda _req: _FakeResponse({"status": "diverged"}),
            )
            self.assertEqual(len(errors_diverged), len(provenance.CONTRACT_SPECS) + 1)
            self.assertTrue(all("status='diverged'" in e for e in errors_diverged), errors_diverged)

            def _raise_404(req: object) -> None:
                raise urllib.error.HTTPError(
                    url=getattr(req, "full_url", ""),
                    code=404,
                    msg="Not Found",
                    hdrs=None,  # type: ignore[arg-type]
                    fp=io.BytesIO(b"{}"),
                )

            errors_404, _ = provenance.verify_contracts(
                repo_root=root,
                verify_remote=True,
                remote_opener=_raise_404,
            )
            self.assertEqual(len(errors_404), len(provenance.CONTRACT_SPECS) + 1)
            self.assertTrue(all("HTTP 404" in e for e in errors_404), errors_404)


if __name__ == "__main__":
    unittest.main()
