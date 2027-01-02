#!/usr/bin/env python3
"""Verify provenance and hash integrity of all thirteen mirrored design contracts.

Checks every mirrored contract in Linkpoint-Android:
  - app/src/main/design-tokens/canonical-tokens.json
  - app/src/main/design-tokens/icon-registry.v1.json
  - app/src/main/design-tokens/skin-contracts.v1.json
  - app/src/main/design-tokens/skin-contracts.v2.json
  - app/src/test/resources/screen-catalog.json
  - app/src/test/resources/android-overlay-allowlist.json
  - app/src/test/resources/navigation/navigation-taxonomy.v1.json
  - app/src/test/resources/navigation/declutter-contracts.v1.json
  - tools/ci/contracts/form-factor-tokens.v1.json
  - tools/ci/contracts/guardrail-contracts.v1.json
  - wear/src/test/resources/contracts/wear-companion-tokens.v1.json
  - wear/src/test/resources/contracts/wearable-component-states.v1.json
  - wear/src/test/resources/contracts/wearable-ergonomics.v1.json

And verifies the pinned release manifest:
  - app/src/main/design-tokens/release-manifest.json

Offline (default):
  1. Every contract exists and parses as a JSON object.
  2. `sourceCommit` is a valid 40-character lowercase hex Git SHA.
  3. `contentHash` (and `sourceContentHash` when present) matches the canonical
     SHA-256 of the payload excluding provenance keys (`sourceCommit`,
     `contentHash`, `sourceContentHash`).
  4. `app/src/main/design-tokens/release-manifest.json` exists, parses as a JSON
     object, declares a valid `sourceCommit` matching every contract, and lists
     all 13 contracts with matching SHA-256 file digests.
  5. All 13 contracts and `release-manifest.json` share one `sourceCommit`.

Online / Cross-repo (`--design-repo <dir>` or `--verify-remote`, or env vars
`LINKPOINT_DESIGN_REPO_DIR` / `LINKPOINT_VERIFY_UPSTREAM_CONTRACT_PROVENANCE=1`):
  6. Every mirrored contract's `sourceCommit` resolves as an ancestor of
     `Kaleaon/linkpoint-design` `main` (via `git merge-base --is-ancestor`
     against a local checkout or GitHub's `/compare/<sha>...main` API).
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from typing import Any, Callable, Sequence
import urllib.error
import urllib.request

GIT_SHA_RE = re.compile(r"^[0-9a-f]{40}$")
CONTENT_HASH_RE = re.compile(r"^sha256:[0-9a-f]{64}$")
PROVENANCE_KEYS = frozenset({"sourceCommit", "contentHash", "sourceContentHash"})
DEFAULT_UPSTREAM_REPO = "Kaleaon/linkpoint-design"
DEFAULT_UPSTREAM_BRANCH = "main"
RELEASE_MANIFEST_REL_PATH = "app/src/main/design-tokens/release-manifest.json"

# (repo_rel_path, require_source_content_hash, hash_mode)
# hash_mode:
#   - "indented": 2-space indented JSON in insertion order (export-android-tokens.mjs)
#   - "compact_sorted": compact sorted-key JSON (SkinContractsVerifier.computeContentHash)
CONTRACT_SPECS: tuple[tuple[str, bool, str], ...] = (
    ("app/src/main/design-tokens/canonical-tokens.json", False, "indented"),
    ("app/src/main/design-tokens/icon-registry.v1.json", True, "compact_sorted"),
    ("app/src/main/design-tokens/skin-contracts.v1.json", True, "compact_sorted"),
    ("app/src/main/design-tokens/skin-contracts.v2.json", True, "compact_sorted"),
    ("app/src/test/resources/screen-catalog.json", True, "compact_sorted"),
    ("app/src/test/resources/android-overlay-allowlist.json", True, "compact_sorted"),
    ("app/src/test/resources/navigation/navigation-taxonomy.v1.json", True, "compact_sorted"),
    ("app/src/test/resources/navigation/declutter-contracts.v1.json", True, "compact_sorted"),
    ("tools/ci/contracts/form-factor-tokens.v1.json", True, "compact_sorted"),
    ("tools/ci/contracts/guardrail-contracts.v1.json", True, "compact_sorted"),
    ("wear/src/test/resources/contracts/wear-companion-tokens.v1.json", True, "compact_sorted"),
    ("wear/src/test/resources/contracts/wearable-component-states.v1.json", True, "compact_sorted"),
    ("wear/src/test/resources/contracts/wearable-ergonomics.v1.json", True, "compact_sorted"),
)


def canonicalize_for_hash(value: Any) -> Any:
    """Recursively sort object keys while preserving list order."""
    if isinstance(value, dict):
        return {k: canonicalize_for_hash(value[k]) for k in sorted(value.keys())}
    if isinstance(value, list):
        return [canonicalize_for_hash(item) for item in value]
    return value


def format_json_deterministic(
    value: Any,
    indent_level: int = 0,
    key_prefix_len: int = 0,
) -> str:
    """Format JSON matching linkpoint-design's formatJsonDeterministic (Prettier-style)."""
    indent = "  " * indent_level
    child_indent = "  " * (indent_level + 1)

    if value is None or not isinstance(value, (dict, list)):
        if isinstance(value, float) and value.is_integer():
            value = int(value)
        return json.dumps(value, ensure_ascii=False)

    if isinstance(value, list):
        if not value:
            return "[]"
        all_primitive = all(item is None or not isinstance(item, (dict, list)) for item in value)
        if all_primitive:
            single_line = "[" + ", ".join(
                json.dumps(
                    int(item) if isinstance(item, float) and item.is_integer() else item,
                    ensure_ascii=False,
                )
                for item in value
            ) + "]"
            if len(indent) + key_prefix_len + len(single_line) <= 80:
                return single_line
        items = [
            f"{child_indent}{format_json_deterministic(item, indent_level + 1)}"
            for item in value
        ]
        return "[\n" + ",\n".join(items) + f"\n{indent}]"

    if not value:
        return "{}"

    lines = []
    for key, val in value.items():
        key_part = f"{json.dumps(key, ensure_ascii=False)}: "
        rendered = format_json_deterministic(val, indent_level + 1, len(key_part))
        lines.append(f"{child_indent}{key_part}{rendered}")
    return "{\n" + ",\n".join(lines) + f"\n{indent}}}"


def compute_content_hash(document: dict[str, Any], hash_mode: str = "compact_sorted") -> str:
    """Compute canonical SHA-256 matching Android's contract verifiers."""
    payload = {k: v for k, v in document.items() if k not in PROVENANCE_KEYS}
    if hash_mode == "indented":
        canonical_json = format_json_deterministic(payload, 0, 0)
    else:
        canonical_json = json.dumps(
            canonicalize_for_hash(payload),
            separators=(",", ":"),
            ensure_ascii=False,
        )
    digest = hashlib.sha256(canonical_json.encode("utf-8")).hexdigest()
    return f"sha256:{digest}"


def _resolve_local_target_ref(design_repo: Path, requested_ref: str | None) -> str:
    if requested_ref:
        return requested_ref
    for candidate in ("origin/main", "main", "HEAD"):
        proc = subprocess.run(
            ["git", "-C", str(design_repo), "rev-parse", "--verify", "--quiet", candidate],
            capture_output=True,
            text=True,
            check=False,
        )
        if proc.returncode == 0:
            return candidate
    return DEFAULT_UPSTREAM_BRANCH


def verify_commit_in_local_repo(
    design_repo: Path,
    commit_sha: str,
    target_ref: str,
) -> tuple[bool, str]:
    """Return (ok, detail) checking whether commit_sha is an ancestor of target_ref."""
    exists_proc = subprocess.run(
        ["git", "-C", str(design_repo), "cat-file", "-e", f"{commit_sha}^{{commit}}"],
        capture_output=True,
        text=True,
        check=False,
    )
    if exists_proc.returncode != 0:
        return (
            False,
            f"commit {commit_sha} does not exist in local linkpoint-design checkout {design_repo}",
        )

    ancestor_proc = subprocess.run(
        ["git", "-C", str(design_repo), "merge-base", "--is-ancestor", commit_sha, target_ref],
        capture_output=True,
        text=True,
        check=False,
    )
    if ancestor_proc.returncode != 0:
        return (
            False,
            f"commit {commit_sha} is not an ancestor of {target_ref} in {design_repo}",
        )
    return (True, f"ancestor of {target_ref}")


def verify_commit_via_github_api(
    commit_sha: str,
    upstream_repo: str = DEFAULT_UPSTREAM_REPO,
    upstream_branch: str = DEFAULT_UPSTREAM_BRANCH,
    token: str | None = None,
    opener: Callable[[urllib.request.Request], Any] | None = None,
) -> tuple[bool, str]:
    """Verify commit_sha is an ancestor of upstream_repo@upstream_branch via GitHub Compare API."""
    url = f"https://api.github.com/repos/{upstream_repo}/compare/{commit_sha}...{upstream_branch}"
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "Linkpoint-Android-Contract-Provenance-Check",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    open_fn = opener or (lambda request: urllib.request.urlopen(request, timeout=15))
    try:
        with open_fn(req) as resp:
            body = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        return (
            False,
            f"GitHub API returned HTTP {exc.code} comparing {commit_sha}...{upstream_branch} on {upstream_repo}",
        )
    except Exception as exc:  # noqa: BLE001
        return (
            False,
            f"GitHub API request failed comparing {commit_sha}...{upstream_branch} on {upstream_repo}: {exc}",
        )

    status = body.get("status")
    if status in ("ahead", "identical"):
        return (True, f"GitHub compare status={status} against {upstream_repo}@{upstream_branch}")
    return (
        False,
        f"commit {commit_sha} does not resolve to {upstream_repo}@{upstream_branch} (GitHub compare status={status!r})",
    )


def verify_contracts(
    repo_root: Path,
    design_repo: Path | None = None,
    target_ref: str | None = None,
    verify_remote: bool = False,
    upstream_repo: str = DEFAULT_UPSTREAM_REPO,
    upstream_branch: str = DEFAULT_UPSTREAM_BRANCH,
    github_token: str | None = None,
    remote_opener: Callable[[urllib.request.Request], Any] | None = None,
) -> tuple[list[str], dict[str, str]]:
    """Validate all thirteen mirrored contracts and release-manifest.json. Returns (errors, rel_path -> sourceCommit)."""
    errors: list[str] = []
    commits_by_contract: dict[str, str] = {}
    file_sha256_by_name: dict[str, str] = {}
    content_hash_by_name: dict[str, str] = {}

    for rel_path, require_source_content_hash, hash_mode in CONTRACT_SPECS:
        contract_path = repo_root / rel_path
        if not contract_path.is_file():
            errors.append(f"{rel_path}: missing required mirrored design contract file")
            continue

        try:
            raw_bytes = contract_path.read_bytes()
            raw_text = raw_bytes.decode("utf-8")
            parsed = json.loads(raw_text)
        except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
            errors.append(f"{rel_path}: failed to parse JSON: {exc}")
            continue

        if not isinstance(parsed, dict):
            errors.append(f"{rel_path}: root JSON value must be an object")
            continue

        file_sha256_by_name[contract_path.name] = hashlib.sha256(raw_bytes).hexdigest()

        source_commit = parsed.get("sourceCommit")
        if not isinstance(source_commit, str) or not GIT_SHA_RE.match(source_commit):
            errors.append(
                f"{rel_path}: sourceCommit must be a 40-character lowercase hex Git SHA (found {source_commit!r})"
            )
        else:
            commits_by_contract[rel_path] = source_commit

        computed_hash = None if hash_mode == "format_only" else compute_content_hash(parsed, hash_mode=hash_mode)
        declared_hash = parsed.get("contentHash")
        if not isinstance(declared_hash, str) or not CONTENT_HASH_RE.match(declared_hash):
            errors.append(
                f"{rel_path}: contentHash must match 'sha256:<64 hex chars>' (found {declared_hash!r})"
            )
        elif computed_hash is not None and declared_hash != computed_hash:
            errors.append(
                f"{rel_path}: contentHash mismatch (declared {declared_hash}, computed {computed_hash}). "
                "Update linkpoint-design first and re-sync."
            )
        else:
            content_hash_by_name[contract_path.name] = declared_hash

        declared_source_hash = parsed.get("sourceContentHash")
        if require_source_content_hash or declared_source_hash is not None:
            if not isinstance(declared_source_hash, str) or not CONTENT_HASH_RE.match(declared_source_hash):
                errors.append(
                    f"{rel_path}: sourceContentHash must match 'sha256:<64 hex chars>' (found {declared_source_hash!r})"
                )
            elif computed_hash is not None and declared_source_hash != computed_hash:
                errors.append(
                    f"{rel_path}: sourceContentHash mismatch (declared {declared_source_hash}, computed {computed_hash}). "
                    "Update linkpoint-design first and re-sync."
                )

    manifest_source_commit: str | None = None
    manifest_path = repo_root / RELEASE_MANIFEST_REL_PATH
    if not manifest_path.is_file():
        errors.append(f"{RELEASE_MANIFEST_REL_PATH}: missing required release-manifest.json")
    else:
        try:
            manifest_parsed = json.loads(manifest_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            errors.append(f"{RELEASE_MANIFEST_REL_PATH}: failed to parse JSON: {exc}")
            manifest_parsed = None

        if manifest_parsed is not None:
            if not isinstance(manifest_parsed, dict):
                errors.append(f"{RELEASE_MANIFEST_REL_PATH}: root JSON value must be an object")
            else:
                raw_manifest_commit = manifest_parsed.get("sourceCommit")
                if not isinstance(raw_manifest_commit, str) or not GIT_SHA_RE.match(raw_manifest_commit):
                    errors.append(
                        f"{RELEASE_MANIFEST_REL_PATH}: sourceCommit must be a 40-character lowercase hex Git SHA "
                        f"(found {raw_manifest_commit!r})"
                    )
                else:
                    manifest_source_commit = raw_manifest_commit

                bundles = manifest_parsed.get("bundles")
                if not isinstance(bundles, dict):
                    errors.append(f"{RELEASE_MANIFEST_REL_PATH}: missing required 'bundles' object")
                else:
                    for rel_path, _, _ in CONTRACT_SPECS:
                        bundle_name = Path(rel_path).name
                        bundle_entry = bundles.get(bundle_name)
                        if not isinstance(bundle_entry, dict):
                            errors.append(
                                f"{RELEASE_MANIFEST_REL_PATH}: missing required bundle entry '{bundle_name}'"
                            )
                            continue
                        expected_sha = bundle_entry.get("sha256")
                        actual_sha = file_sha256_by_name.get(bundle_name)
                        if actual_sha is not None and expected_sha != actual_sha:
                            errors.append(
                                f"{RELEASE_MANIFEST_REL_PATH}: sha256 mismatch for '{bundle_name}' "
                                f"(manifest {expected_sha!r}, actual {actual_sha!r})"
                            )
                        expected_content_hash = bundle_entry.get("contentHash")
                        actual_content_hash = content_hash_by_name.get(bundle_name)
                        if (
                            expected_content_hash is not None
                            and actual_content_hash is not None
                            and expected_content_hash != actual_content_hash
                        ):
                            errors.append(
                                f"{RELEASE_MANIFEST_REL_PATH}: contentHash mismatch for '{bundle_name}' "
                                f"(manifest {expected_content_hash!r}, contract {actual_content_hash!r})"
                            )

    unique_commits = sorted(set(commits_by_contract.values()))
    if len(unique_commits) > 1:
        by_sha = ", ".join(
            f"{sha[:12]} ({sum(1 for s in commits_by_contract.values() if s == sha)} files)"
            for sha in unique_commits
        )
        errors.append(
            "Mirrored design contracts have split sourceCommit values; all 13 contracts must share one "
            f"sourceCommit from a unified linkpoint-design release ({by_sha})."
        )
    if manifest_source_commit is not None:
        for rel_path, sha in commits_by_contract.items():
            if sha != manifest_source_commit:
                errors.append(
                    f"{rel_path}: sourceCommit {sha} does not match {RELEASE_MANIFEST_REL_PATH} "
                    f"sourceCommit {manifest_source_commit}"
                )

    all_commits_to_verify = sorted(
        set(unique_commits) | ({manifest_source_commit} if manifest_source_commit is not None else set())
    )
    if design_repo is not None:
        resolved_ref = _resolve_local_target_ref(design_repo, target_ref)
        commit_status: dict[str, tuple[bool, str]] = {}
        for sha in all_commits_to_verify:
            commit_status[sha] = verify_commit_in_local_repo(design_repo, sha, resolved_ref)
        for rel_path, sha in commits_by_contract.items():
            ok, detail = commit_status[sha]
            if not ok:
                errors.append(f"{rel_path}: upstream provenance failure: {detail}")
        if manifest_source_commit is not None:
            ok, detail = commit_status[manifest_source_commit]
            if not ok:
                errors.append(f"{RELEASE_MANIFEST_REL_PATH}: upstream provenance failure: {detail}")
    elif verify_remote:
        commit_status = {}
        for sha in all_commits_to_verify:
            commit_status[sha] = verify_commit_via_github_api(
                commit_sha=sha,
                upstream_repo=upstream_repo,
                upstream_branch=upstream_branch,
                token=github_token,
                opener=remote_opener,
            )
        for rel_path, sha in commits_by_contract.items():
            ok, detail = commit_status[sha]
            if not ok:
                errors.append(f"{rel_path}: upstream provenance failure: {detail}")
        if manifest_source_commit is not None:
            ok, detail = commit_status[manifest_source_commit]
            if not ok:
                errors.append(f"{RELEASE_MANIFEST_REL_PATH}: upstream provenance failure: {detail}")

    return errors, commits_by_contract


def parse_args(argv: Sequence[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Verify provenance and hash integrity of mirrored linkpoint-design contracts."
    )
    parser.add_argument(
        "--repo-root",
        default=".",
        help="Path to the Linkpoint-Android repository root (default: current directory).",
    )
    parser.add_argument(
        "--design-repo",
        default=os.environ.get("LINKPOINT_DESIGN_REPO_DIR", "").strip() or None,
        help="Optional local path to a linkpoint-design git checkout for main ancestry verification.",
    )
    parser.add_argument(
        "--target-ref",
        default=None,
        help="Git ref in --design-repo that sourceCommit must be an ancestor of (default: origin/main or main).",
    )
    parser.add_argument(
        "--verify-remote",
        action="store_true",
        default=os.environ.get("LINKPOINT_VERIFY_UPSTREAM_CONTRACT_PROVENANCE", "").strip() == "1",
        help="Verify every sourceCommit is an ancestor of Kaleaon/linkpoint-design main via GitHub API.",
    )
    parser.add_argument(
        "--upstream-repo",
        default=DEFAULT_UPSTREAM_REPO,
        help=f"GitHub owner/repo for --verify-remote (default: {DEFAULT_UPSTREAM_REPO}).",
    )
    parser.add_argument(
        "--upstream-branch",
        default=DEFAULT_UPSTREAM_BRANCH,
        help=f"Upstream branch for --verify-remote (default: {DEFAULT_UPSTREAM_BRANCH}).",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    repo_root = Path(args.repo_root).resolve()
    design_repo = Path(args.design_repo).resolve() if args.design_repo else None
    token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN") or None

    errors, commits_by_contract = verify_contracts(
        repo_root=repo_root,
        design_repo=design_repo,
        target_ref=args.target_ref,
        verify_remote=args.verify_remote,
        upstream_repo=args.upstream_repo,
        upstream_branch=args.upstream_branch,
        github_token=token,
    )
    if errors:
        for err in errors:
            sys.stderr.write(f"check_contract_provenance error: {err}\n")
        return 1

    mode = (
        f"local git ({design_repo})"
        if design_repo is not None
        else (f"remote ({args.upstream_repo}@{args.upstream_branch})" if args.verify_remote else "offline hash + SHA")
    )
    unique_shas = sorted(set(commits_by_contract.values()))
    print(
        f"[check_contract_provenance] OK: {len(CONTRACT_SPECS)} mirrored design contracts verified "
        f"({mode}; sourceCommits={', '.join(sha[:12] for sha in unique_shas)})."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
