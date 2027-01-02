#!/usr/bin/env python3
"""Helper CLI for syncing versioned linkpoint-design releases into Linkpoint-Android.

Subcommands:
  apply           Verify manifest.json + SHA-256 checksums and apply bundles into repo.
  check-drift     Compare pinned release-manifest.json against latest release tag & main HEAD.
  check-echo-loop Exit 0 if commit should dispatch upstream, or print skip=true if bot/sync commit.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
DESIGN_TOKENS_DIR = REPO_ROOT / "app" / "src" / "main" / "design-tokens"
DEFAULT_MANIFEST_PATH = DESIGN_TOKENS_DIR / "release-manifest.json"
DEFAULT_CANONICAL_TOKENS_PATH = DESIGN_TOKENS_DIR / "canonical-tokens.json"

BUNDLE_DESTINATIONS: dict[str, Path] = {
    "canonical-tokens.json": DESIGN_TOKENS_DIR / "canonical-tokens.json",
    "icon-registry.v1.json": DESIGN_TOKENS_DIR / "icon-registry.v1.json",
    "skin-contracts.v1.json": DESIGN_TOKENS_DIR / "skin-contracts.v1.json",
    "skin-contracts.v2.json": DESIGN_TOKENS_DIR / "skin-contracts.v2.json",
    "navigation-taxonomy.v1.json": (
        REPO_ROOT / "app" / "src" / "test" / "resources" / "navigation" / "navigation-taxonomy.v1.json"
    ),
    "declutter-contracts.v1.json": (
        REPO_ROOT / "app" / "src" / "test" / "resources" / "navigation" / "declutter-contracts.v1.json"
    ),
    "screen-catalog.json": REPO_ROOT / "app" / "src" / "test" / "resources" / "screen-catalog.json",
    "android-overlay-allowlist.json": (
        REPO_ROOT / "app" / "src" / "test" / "resources" / "android-overlay-allowlist.json"
    ),
}

BOT_AUTHORS = {
    "github-actions[bot]",
    "github-actions",
    "dependabot[bot]",
}

SYNC_TRAILERS = (
    "Design-Sync-Origin: linkpoint-design",
    "Design-Sync-Direction: downstream",
    "Skip-Design-Upstream-Sync: true",
)

_COMMIT_SHA_RE = re.compile(r"^[0-9a-fA-F]{7,40}$")
_RELEASE_TAG_RE = re.compile(r"^[A-Za-z0-9._/@+][A-Za-z0-9._/@+-]*$")


def validate_latest_head(latest_head: str) -> str:
    normalized = (latest_head or "").strip()
    if not normalized:
        raise ValueError("--latest-head must be a non-empty Git commit SHA.")
    if not _COMMIT_SHA_RE.fullmatch(normalized):
        raise ValueError(
            f"--latest-head must be a 7-40 character hexadecimal Git commit SHA (got {latest_head!r})."
        )
    return normalized


def validate_latest_tag(latest_tag: str) -> str:
    normalized = (latest_tag or "").strip()
    if not normalized:
        return ""
    if (
        normalized.startswith(("{", "[", "-", "/"))
        or ".." in normalized
        or not _RELEASE_TAG_RE.fullmatch(normalized)
    ):
        raise ValueError(
            f"--latest-tag must be empty or a valid Git release tag (got {latest_tag!r})."
        )
    return normalized


def sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def find_dropped_declutter_keys(existing_doc: dict, incoming_doc: dict) -> list[str]:
    """Return sorted top-level keys present in existing_doc but missing from incoming_doc."""
    return sorted(set(existing_doc.keys()) - set(incoming_doc.keys()))


def verify_and_apply(
    bundle_dir: Path,
    repo_root: Path = REPO_ROOT,
    allow_dropped_declutter_keys: bool = False,
) -> dict:
    manifest_path = bundle_dir / "manifest.json"
    if not manifest_path.is_file():
        raise FileNotFoundError(f"Missing manifest.json in {bundle_dir}")

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    bundles = manifest.get("bundles")
    if not isinstance(bundles, dict):
        raise ValueError("manifest.json is missing a 'bundles' object")

    destinations = {
        "canonical-tokens.json": repo_root / "app" / "src" / "main" / "design-tokens" / "canonical-tokens.json",
        "icon-registry.v1.json": repo_root / "app" / "src" / "main" / "design-tokens" / "icon-registry.v1.json",
        "skin-contracts.v1.json": repo_root / "app" / "src" / "main" / "design-tokens" / "skin-contracts.v1.json",
        "skin-contracts.v2.json": repo_root / "app" / "src" / "main" / "design-tokens" / "skin-contracts.v2.json",
        "navigation-taxonomy.v1.json": (
            repo_root / "app" / "src" / "test" / "resources" / "navigation" / "navigation-taxonomy.v1.json"
        ),
        "declutter-contracts.v1.json": (
            repo_root / "app" / "src" / "test" / "resources" / "navigation" / "declutter-contracts.v1.json"
        ),
        "screen-catalog.json": repo_root / "app" / "src" / "test" / "resources" / "screen-catalog.json",
        "android-overlay-allowlist.json": (
            repo_root / "app" / "src" / "test" / "resources" / "android-overlay-allowlist.json"
        ),
    }

    verified_pairs: list[tuple[Path, Path]] = []
    for filename, dest in destinations.items():
        if filename not in bundles:
            raise ValueError(f"manifest.json is missing required bundle '{filename}'")
        src = bundle_dir / filename
        if not src.is_file():
            raise FileNotFoundError(f"Missing bundle file '{filename}' in {bundle_dir}")

        expected_sha = bundles[filename].get("sha256")
        actual_sha = sha256_file(src)
        if expected_sha != actual_sha:
            raise ValueError(
                f"SHA-256 mismatch for {filename}: expected {expected_sha}, got {actual_sha}"
            )
        # Ensure valid JSON before copying
        incoming_parsed = json.loads(src.read_text(encoding="utf-8"))

        if filename == "declutter-contracts.v1.json":
            if not isinstance(incoming_parsed, dict):
                raise ValueError("Incoming declutter-contracts.v1.json root must be a JSON object")
            if dest.is_file():
                existing_parsed = json.loads(dest.read_text(encoding="utf-8"))
                if not isinstance(existing_parsed, dict):
                    raise ValueError(
                        f"Existing declutter-contracts.v1.json at {dest} root must be a JSON object"
                    )
                dropped_keys = find_dropped_declutter_keys(existing_parsed, incoming_parsed)
                if dropped_keys and not allow_dropped_declutter_keys:
                    raise ValueError(
                        "Refusing to apply declutter-contracts.v1.json because it drops existing "
                        f"top-level key(s): {', '.join(dropped_keys)}. "
                        "Land the missing contract keys in Kaleaon/linkpoint-design first, or pass "
                        "--allow-dropped-declutter-keys to explicitly allow removing keys."
                    )

        verified_pairs.append((src, dest))

    for src, dest in verified_pairs:
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dest)

    pinned_manifest = repo_root / "app" / "src" / "main" / "design-tokens" / "release-manifest.json"
    pinned_manifest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(manifest_path, pinned_manifest)

    return manifest


def evaluate_drift(
    manifest_path: Path,
    canonical_tokens_path: Path,
    latest_tag: str,
    latest_head: str,
) -> dict:
    normalized_tag = validate_latest_tag(latest_tag)
    normalized_head = validate_latest_head(latest_head)

    pinned_tag = None
    pinned_commit = None

    if manifest_path.is_file():
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        pinned_tag = manifest.get("releaseTag")
        pinned_commit = manifest.get("sourceCommit")
    elif canonical_tokens_path.is_file():
        tokens = json.loads(canonical_tokens_path.read_text(encoding="utf-8"))
        pinned_commit = tokens.get("sourceCommit")

    release_drifted = bool(normalized_tag) and pinned_tag != normalized_tag
    head_drifted = pinned_commit != normalized_head

    if not normalized_tag:
        status = "no_release_published"
    elif not pinned_tag:
        status = "unpinned"
    elif release_drifted:
        status = "stale_release"
    elif head_drifted:
        status = "behind_main_head"
    else:
        status = "in_sync"

    return {
        "status": status,
        "pinned_tag": pinned_tag or "none",
        "latest_tag": normalized_tag or "none",
        "pinned_commit": pinned_commit or "unknown",
        "latest_head": normalized_head,
        "release_drifted": release_drifted,
        "head_drifted": head_drifted,
    }


def render_drift_markdown(report: dict) -> str:
    status = report["status"]
    if status == "in_sync":
        icon = "PASS"
    elif report["release_drifted"]:
        icon = "DRIFT"
    else:
        icon = "INFO"

    lines = [
        f"### Linkpoint-Android Design Contract Parity ({icon}: `{status}`)",
        "",
        "| Metric | Pinned (Android) | Latest (`linkpoint-design`) |",
        "| --- | --- | --- |",
        f"| Release tag | `{report['pinned_tag']}` | `{report['latest_tag']}` |",
        f"| Source commit | `{report['pinned_commit'][:12]}` | `{report['latest_head'][:12]}` |",
        "",
    ]
    if status == "no_release_published":
        lines.append(
            "Info: No `linkpoint-design` release is published yet "
            f"(latest `main` commit `{report['latest_head'][:12]}` is unreleased). "
            "Publish a `v*.*.*` release from `Kaleaon/linkpoint-design` before syncing Android."
        )
    elif status == "behind_main_head":
        lines.append(
            f"Info: Android matches the latest published `linkpoint-design` release (`{report['pinned_tag']}`). "
            f"Newer commits on `linkpoint-design` `main` (`{report['latest_head'][:12]}`) are unreleased "
            "and reported for informational awareness only."
        )
    elif report["release_drifted"]:
        lines.append(
            f"Action: Android is behind published `linkpoint-design` release `{report['latest_tag']}` "
            f"(pinned: `{report['pinned_tag']}`). Wait for or trigger the `Sync Design Tokens` workflow "
            "to open/update the rolling sync PR."
        )
    return "\n".join(lines) + "\n"


def is_echo_loop_commit(author: str, message: str) -> tuple[bool, str]:
    normalized_author = (author or "").strip()
    if normalized_author in BOT_AUTHORS:
        return True, f"bot author '{normalized_author}'"
    lower_msg = (message or "").lower()
    for trailer in SYNC_TRAILERS:
        if trailer.lower() in lower_msg:
            return True, f"sync trailer '{trailer}'"
    return False, ""


def write_github_outputs(values: dict[str, str]) -> None:
    out_path = os.environ.get("GITHUB_OUTPUT")
    if not out_path:
        return
    with open(out_path, "a", encoding="utf-8") as fh:
        for k, v in values.items():
            fh.write(f"{k}={v}\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Android linkpoint-design release sync helper")
    sub = parser.add_subparsers(dest="cmd", required=True)

    apply_p = sub.add_parser("apply", help="Verify and apply a downloaded release bundle directory")
    apply_p.add_argument("--bundle-dir", type=Path, required=True)
    apply_p.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    apply_p.add_argument(
        "--allow-dropped-declutter-keys",
        action="store_true",
        help="Allow syncing declutter-contracts.v1.json even if existing top-level keys are removed.",
    )

    drift_p = sub.add_parser("check-drift", help="Compare pinned release metadata against latest release/HEAD")
    drift_p.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST_PATH)
    drift_p.add_argument("--canonical-tokens", type=Path, default=DEFAULT_CANONICAL_TOKENS_PATH)
    drift_p.add_argument("--latest-tag", default="")
    drift_p.add_argument("--latest-head", default="")
    drift_p.add_argument("--summary-file", type=Path, default=None)
    drift_p.add_argument("--fail-on-drift", action="store_true")

    echo_p = sub.add_parser("check-echo-loop", help="Check whether a commit is a bot/downstream sync commit")
    echo_p.add_argument("--commit", default="HEAD")
    echo_p.add_argument("--author", default=None)
    echo_p.add_argument("--message", default=None)

    args = parser.parse_args(argv)

    if args.cmd == "apply":
        try:
            manifest = verify_and_apply(
                args.bundle_dir,
                repo_root=args.repo_root,
                allow_dropped_declutter_keys=args.allow_dropped_declutter_keys,
            )
        except (FileNotFoundError, ValueError) as exc:
            print(f"[sync-design-release] ERROR: {exc}", file=sys.stderr)
            return 1
        print(
            f"[sync-design-release] Applied {manifest['releaseTag']} "
            f"({manifest['sourceCommit'][:12]}) with {len(manifest['bundles'])} verified bundles."
        )
        write_github_outputs(
            {
                "release_tag": manifest["releaseTag"],
                "source_commit": manifest["sourceCommit"],
            }
        )
        return 0

    if args.cmd == "check-drift":
        try:
            report = evaluate_drift(
                args.manifest,
                args.canonical_tokens,
                latest_tag=args.latest_tag.strip(),
                latest_head=args.latest_head.strip(),
            )
        except ValueError as exc:
            print(f"[sync-design-release] ERROR: {exc}", file=sys.stderr)
            return 2
        md = render_drift_markdown(report)
        print(md)
        if args.summary_file:
            args.summary_file.parent.mkdir(parents=True, exist_ok=True)
            with args.summary_file.open("a", encoding="utf-8") as fh:
                fh.write(md)
        write_github_outputs(
            {
                "status": report["status"],
                "release_drifted": str(report["release_drifted"]).lower(),
                "head_drifted": str(report["head_drifted"]).lower(),
            }
        )
        if args.fail_on_drift and report["release_drifted"]:
            return 1
        return 0

    if args.cmd == "check-echo-loop":
        author = args.author
        message = args.message
        if author is None:
            author = subprocess.check_output(
                ["git", "log", "-1", "--format=%an", args.commit], text=True
            ).strip()
        if message is None:
            message = subprocess.check_output(
                ["git", "log", "-1", "--format=%B", args.commit], text=True
            )
        skip, reason = is_echo_loop_commit(author, message)
        write_github_outputs({"skip": str(skip).lower(), "reason": reason})
        if skip:
            print(f"[sync-design-release] Skipping upstream dispatch: {reason}")
        else:
            print(f"[sync-design-release] Eligible for upstream dispatch (author={author}).")
        return 0

    return 2


if __name__ == "__main__":
    sys.exit(main())
