#!/usr/bin/env python3
"""Delete superseded GitHub Actions gradle-build-cache-v2 entries on a ref.

Keeps only the newest N cache entries per (os, namespace) for designated canonical
namespaces and deletes older commit archives as well as legacy non-canonical
gradle-build-cache-v2-* entries. Never touches ccache-v1-*, gradle-transforms-v2-*,
gradle-dependencies-v2-*, gradle-config-cache-v2-*, or Android SDK caches.
"""

from __future__ import annotations

import argparse
from collections import defaultdict
import json
import subprocess
import sys
from typing import Any
from urllib.parse import quote


def classify_cache_key(
    key: str,
    *,
    prefix: str,
    keep_namespaces: tuple[str, ...],
) -> tuple[str, str] | None:
    """Return (os_name, namespace) if key matches a canonical namespace, else None.

    Caller must ensure key.startswith(prefix) before calling.
    """
    remainder = key[len(prefix) :]
    if "-" not in remainder:
        return None
    os_name, rest = remainder.split("-", 1)
    if not os_name or not rest:
        return None
    for namespace in sorted(keep_namespaces, key=len, reverse=True):
        if rest.startswith(f"{namespace}-"):
            return (os_name, namespace)
    return None


def select_superseded_caches(
    caches: list[dict[str, Any]],
    *,
    ref: str,
    prefix: str,
    keep_namespaces: tuple[str, ...],
    keep_per_namespace: int = 1,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Return (kept, to_delete) from the repository cache listing."""
    if keep_per_namespace < 0:
        raise ValueError("keep_per_namespace must be >= 0")

    by_bucket: dict[tuple[str, str], list[dict[str, Any]]] = defaultdict(list)
    to_delete: list[dict[str, Any]] = []

    for cache in caches:
        cache_ref = str(cache.get("ref") or "")
        cache_key = str(cache.get("key") or "")
        if cache_ref != ref or not cache_key.startswith(prefix):
            continue
        bucket = classify_cache_key(
            cache_key,
            prefix=prefix,
            keep_namespaces=keep_namespaces,
        )
        if bucket is None:
            to_delete.append(cache)
        else:
            by_bucket[bucket].append(cache)

    kept: list[dict[str, Any]] = []
    for bucket in sorted(by_bucket):
        entries = sorted(
            by_bucket[bucket],
            key=lambda c: (str(c.get("created_at") or ""), int(c.get("id") or 0)),
            reverse=True,
        )
        kept.extend(entries[:keep_per_namespace])
        to_delete.extend(entries[keep_per_namespace:])

    to_delete.sort(key=lambda c: (str(c.get("created_at") or ""), int(c.get("id") or 0)))
    return kept, to_delete


def list_repo_caches(repo: str, *, ref: str, prefix: str) -> list[dict[str, Any]]:
    endpoint = (
        f"repos/{repo}/actions/caches"
        f"?ref={quote(ref, safe='')}&key={quote(prefix, safe='')}&per_page=100"
    )
    proc = subprocess.run(
        ["gh", "api", "--paginate", "--slurp", endpoint],
        capture_output=True,
        text=True,
        check=True,
    )
    pages = json.loads(proc.stdout)
    caches: list[dict[str, Any]] = []
    for page in pages:
        if isinstance(page, dict) and isinstance(page.get("actions_caches"), list):
            caches.extend(page["actions_caches"])
    return caches


def delete_repo_cache(repo: str, cache_id: int) -> bool:
    proc = subprocess.run(
        ["gh", "api", "--method", "DELETE", f"repos/{repo}/actions/caches/{cache_id}"],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode == 0:
        return True
    err_lower = f"{proc.stdout}\n{proc.stderr}".lower()
    if "404" in err_lower or "not found" in err_lower:
        return False
    print(
        f"::warning::Failed to delete cache {cache_id}: {proc.stderr.strip() or proc.stdout.strip()}",
        file=sys.stderr,
    )
    return False


def _format_mib(num_bytes: int) -> str:
    return f"{num_bytes / (1024 * 1024):.1f} MiB"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Delete superseded GitHub Actions gradle-build-cache-v2 entries.",
    )
    parser.add_argument("--repo", required=True, help="Repository in owner/name format.")
    parser.add_argument("--ref", default="refs/heads/main", help="Git ref to prune.")
    parser.add_argument(
        "--prefix",
        default="gradle-build-cache-v2-",
        help="Cache key prefix to scope cleanup (default: gradle-build-cache-v2-).",
    )
    parser.add_argument(
        "--keep-namespace",
        action="append",
        dest="keep_namespaces",
        default=[],
        help="Canonical namespace to retain (repeatable).",
    )
    parser.add_argument(
        "--keep-per-namespace",
        type=int,
        default=1,
        help="Number of newest entries to keep per (os, namespace) (default: 1).",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Print what would be deleted without calling DELETE.",
    )
    args = parser.parse_args(argv)

    keep_namespaces = tuple(args.keep_namespaces or ("core", "app-build", "wear-test"))
    caches = list_repo_caches(args.repo, ref=args.ref, prefix=args.prefix)
    kept, to_delete = select_superseded_caches(
        caches,
        ref=args.ref,
        prefix=args.prefix,
        keep_namespaces=keep_namespaces,
        keep_per_namespace=args.keep_per_namespace,
    )

    kept_bytes = sum(int(c.get("size_in_bytes") or 0) for c in kept)
    delete_bytes = sum(int(c.get("size_in_bytes") or 0) for c in to_delete)
    print(
        f"[prune_gh_build_caches] ref={args.ref} prefix={args.prefix} "
        f"kept={len(kept)} ({_format_mib(kept_bytes)}) "
        f"superseded={len(to_delete)} ({_format_mib(delete_bytes)})"
    )
    for entry in kept:
        print(
            f"  KEEP   id={entry.get('id')} key={entry.get('key')} "
            f"size={_format_mib(int(entry.get('size_in_bytes') or 0))}"
        )

    deleted_count = 0
    for entry in to_delete:
        cache_id = int(entry["id"])
        size_str = _format_mib(int(entry.get("size_in_bytes") or 0))
        if args.dry_run:
            print(f"  DRYRUN id={cache_id} key={entry.get('key')} size={size_str}")
            continue
        if delete_repo_cache(args.repo, cache_id):
            deleted_count += 1
            print(f"  DELETE id={cache_id} key={entry.get('key')} size={size_str}")
        else:
            print(f"  SKIP   id={cache_id} key={entry.get('key')} (already gone or failed)")

    if not args.dry_run:
        print(f"[prune_gh_build_caches] deleted {deleted_count}/{len(to_delete)} superseded cache(s).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
