#!/usr/bin/env python3
"""Prune stale or oversized entries in Gradle's local build-cache-1 directory.

Gradle's local directory build cache stores task outputs as 32-character
lowercase hexadecimal files alongside metadata files such as ``gc.properties``
and ``build-cache-1.lock``. This helper removes only 32-hex-char cache entries
that are older than ``--max-age-days`` and then evicts the oldest remaining
entries if the total size exceeds ``--max-size-mb``.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys
import time

HEX_ENTRY_RE = re.compile(r"^[0-9a-f]{32}$")
BYTES_PER_MIB = 1024 * 1024
SECONDS_PER_DAY = 86400


@dataclass(frozen=True)
class PruneResult:
    removed_by_age: int
    removed_by_size: int
    bytes_freed: int
    remaining_entries: int
    remaining_bytes: int


def prune_build_cache(
    cache_dir: Path,
    *,
    max_age_days: float,
    max_size_mb: float,
    now: float | None = None,
) -> PruneResult:
    if not cache_dir.is_dir():
        return PruneResult(0, 0, 0, 0, 0)

    current_time = time.time() if now is None else now
    cutoff = current_time - (max_age_days * SECONDS_PER_DAY)
    max_bytes = int(max_size_mb * BYTES_PER_MIB)

    removed_by_age = 0
    removed_by_size = 0
    bytes_freed = 0
    survivors: list[tuple[float, int, Path]] = []

    for entry in cache_dir.iterdir():
        if not HEX_ENTRY_RE.match(entry.name):
            continue
        try:
            if not entry.is_file() or entry.is_symlink():
                continue
            st = entry.stat()
        except OSError:
            continue

        last_used = max(st.st_mtime, st.st_atime)
        if last_used < cutoff:
            try:
                entry.unlink()
                removed_by_age += 1
                bytes_freed += st.st_size
            except OSError:
                continue
        else:
            survivors.append((last_used, st.st_size, entry))

    # Evict oldest entries first until total size fits within max_bytes.
    survivors.sort(key=lambda item: (item[0], item[2].name))
    remaining_bytes = sum(size for _, size, _ in survivors)

    kept_count = len(survivors)
    for _, size, entry in survivors:
        if remaining_bytes <= max_bytes:
            break
        try:
            entry.unlink()
            removed_by_size += 1
            bytes_freed += size
            remaining_bytes -= size
            kept_count -= 1
        except OSError:
            continue

    return PruneResult(
        removed_by_age=removed_by_age,
        removed_by_size=removed_by_size,
        bytes_freed=bytes_freed,
        remaining_entries=kept_count,
        remaining_bytes=remaining_bytes,
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Prune stale or oversized entries in ~/.gradle/caches/build-cache-1.",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=Path.home() / ".gradle" / "caches" / "build-cache-1",
        help="Path to Gradle local build-cache-1 directory.",
    )
    parser.add_argument(
        "--max-age-days",
        type=float,
        default=3.0,
        help="Remove cache entries unused for more than this many days (default: 3).",
    )
    parser.add_argument(
        "--max-size-mb",
        type=float,
        default=384.0,
        help="Maximum total MiB of cache entries to retain (default: 384).",
    )
    args = parser.parse_args(argv)

    result = prune_build_cache(
        args.cache_dir.expanduser(),
        max_age_days=args.max_age_days,
        max_size_mb=args.max_size_mb,
    )
    print(
        f"[prune_gradle_build_cache] dir={args.cache_dir.expanduser()} "
        f"removed_age={result.removed_by_age} removed_size={result.removed_by_size} "
        f"freed={result.bytes_freed / BYTES_PER_MIB:.1f} MiB "
        f"remaining={result.remaining_entries} entries "
        f"({result.remaining_bytes / BYTES_PER_MIB:.1f} MiB)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
