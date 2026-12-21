#!/usr/bin/env python3
"""Prune unused or oversized entries in a local Gradle build-cache-1 directory.

Intended to run in canonical CI writer jobs immediately before actions/cache/save
so saved build-cache archives stay bounded below the GitHub Actions cache quota.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import os
from pathlib import Path
import re
import sys
import time

CACHE_ENTRY_RE = re.compile(r"^[0-9a-f]{32}$")
TRANSIENT_SUFFIXES = (".lock", ".tmp")


@dataclass(frozen=True)
class PruneResult:
    initial_count: int
    initial_bytes: int
    removed_transient: int
    removed_by_age: int
    removed_by_size: int
    final_count: int
    final_bytes: int


def prune_local_build_cache(
    cache_dir: Path,
    *,
    max_age_days: float = 3.0,
    max_size_mb: float = 400.0,
    now: float | None = None,
) -> PruneResult:
    if not cache_dir.is_dir():
        return PruneResult(0, 0, 0, 0, 0, 0, 0)

    current_time = time.time() if now is None else now
    cutoff_mtime = current_time - max(0.0, max_age_days) * 86400.0
    max_bytes = int(max(0.0, max_size_mb) * 1024 * 1024)

    removed_transient = 0
    entries: list[tuple[float, str, Path, int]] = []

    with os.scandir(cache_dir) as it:
        for dirent in it:
            if not dirent.is_file(follow_symlinks=False):
                continue
            name = dirent.name
            path = Path(dirent.path)
            if name.endswith(TRANSIENT_SUFFIXES):
                try:
                    path.unlink()
                    removed_transient += 1
                except FileNotFoundError:
                    pass
                continue
            if not CACHE_ENTRY_RE.match(name):
                continue
            try:
                st = dirent.stat(follow_symlinks=False)
            except FileNotFoundError:
                continue
            entries.append((st.st_mtime, name, path, st.st_size))

    initial_count = len(entries)
    initial_bytes = sum(item[3] for item in entries)

    kept: list[tuple[float, str, Path, int]] = []
    removed_by_age = 0
    for item in entries:
        mtime, _name, path, _size = item
        if mtime < cutoff_mtime:
            try:
                path.unlink()
                removed_by_age += 1
            except FileNotFoundError:
                pass
        else:
            kept.append(item)

    # Sort oldest-first (deterministic tie-break by filename) for size-cap LRU eviction.
    kept.sort(key=lambda item: (item[0], item[1]))
    total_bytes = sum(item[3] for item in kept)
    removed_by_size = 0
    survivors: list[tuple[float, str, Path, int]] = []

    for item in kept:
        if total_bytes > max_bytes:
            try:
                item[2].unlink()
                removed_by_size += 1
                total_bytes -= item[3]
            except FileNotFoundError:
                total_bytes -= item[3]
        else:
            survivors.append(item)

    final_count = len(survivors)
    final_bytes = sum(item[3] for item in survivors)
    return PruneResult(
        initial_count=initial_count,
        initial_bytes=initial_bytes,
        removed_transient=removed_transient,
        removed_by_age=removed_by_age,
        removed_by_size=removed_by_size,
        final_count=final_count,
        final_bytes=final_bytes,
    )


def _format_mib(num_bytes: int) -> str:
    return f"{num_bytes / (1024 * 1024):.1f} MiB"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Prune unused and oversized entries from ~/.gradle/caches/build-cache-1.",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=Path.home() / ".gradle" / "caches" / "build-cache-1",
        help="Path to the Gradle local build cache directory.",
    )
    parser.add_argument(
        "--max-age-days",
        type=float,
        default=3.0,
        help="Delete cache entries with mtime older than this many days (default: 3).",
    )
    parser.add_argument(
        "--max-size-mb",
        type=float,
        default=400.0,
        help="Maximum total MiB of build-cache entries to retain (default: 400).",
    )
    args = parser.parse_args(argv)

    cache_dir = args.cache_dir.expanduser()
    if not cache_dir.is_dir():
        print(f"[prune_local_build_cache] {cache_dir} does not exist; nothing to prune.")
        return 0

    result = prune_local_build_cache(
        cache_dir,
        max_age_days=args.max_age_days,
        max_size_mb=args.max_size_mb,
    )
    print(
        f"[prune_local_build_cache] {cache_dir}: "
        f"{result.initial_count} entries ({_format_mib(result.initial_bytes)}) -> "
        f"{result.final_count} entries ({_format_mib(result.final_bytes)}) "
        f"[removed age={result.removed_by_age}, size={result.removed_by_size}, "
        f"transient={result.removed_transient}]"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
