#!/usr/bin/env python3
"""Prune stale or oversized entries in Gradle's local transforms caches.

Gradle stores artifact transform outputs as hexadecimal hash-named directories
under ``~/.gradle/caches/<version>/transforms`` and legacy
``~/.gradle/caches/transforms-*`` alongside metadata and lock files such as
``gc.properties`` and ``*.lock``. This helper scans only those transform cache
roots (never ``~/.gradle/caches/modules-2``), removes transform entry
directories unused beyond ``--max-age-days``, and evicts the oldest-accessed
remaining directories until total size fits within ``--max-size-mb``.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import os
from pathlib import Path
import re
import shutil
import sys
import time

HEX_ENTRY_RE = re.compile(r"^[0-9a-f]{32,}$")
BYTES_PER_MIB = 1024 * 1024
SECONDS_PER_DAY = 86400


@dataclass(frozen=True)
class PruneResult:
    scanned_roots: int
    removed_by_age: int
    removed_by_size: int
    bytes_freed: int
    remaining_entries: int
    remaining_bytes: int
    dry_run: bool = False


def discover_transform_roots(caches_dir: Path) -> list[Path]:
    """Return transform cache roots under ``~/.gradle/caches``.

    Only ``<caches_dir>/*/transforms`` (excluding ``modules-2``) and
    ``<caches_dir>/transforms-*`` are returned. Symlinks are never followed.
    """
    if not caches_dir.is_dir() or caches_dir.is_symlink():
        return []

    roots: list[Path] = []
    try:
        children = sorted(caches_dir.iterdir(), key=lambda p: p.name)
    except OSError:
        return []

    for child in children:
        try:
            if child.is_symlink() or not child.is_dir():
                continue
        except OSError:
            continue

        if child.name == "modules-2":
            continue

        if child.name.startswith("transforms-"):
            roots.append(child)
            continue

        nested_transforms = child / "transforms"
        try:
            if nested_transforms.is_dir() and not nested_transforms.is_symlink():
                roots.append(nested_transforms)
        except OSError:
            continue

    return roots


def _measure_entry_dir(entry_dir: Path) -> tuple[float, int] | None:
    """Return ``(last_used_timestamp, total_regular_file_bytes)`` for ``entry_dir``.

    Directory ``st_atime`` is intentionally ignored because traversing a
    directory with ``os.walk`` updates its access time on ``relatime``
    filesystems (breaking both live pruning and ``--dry-run`` idempotency).
    Regular files are only ``lstat``-ed, so their ``max(st_mtime, st_atime)``
    accurately reflects recent reads and writes.
    """
    try:
        root_stat = os.lstat(entry_dir)
    except OSError:
        return None

    last_used = root_stat.st_mtime
    total_bytes = 0

    for dirpath, dirnames, filenames in os.walk(entry_dir, followlinks=False):
        current = Path(dirpath)
        try:
            dir_stat = os.lstat(current)
            last_used = max(last_used, dir_stat.st_mtime)
        except OSError:
            pass

        # Avoid descending into symlinked subdirectories.
        dirnames[:] = [
            name for name in dirnames if not (current / name).is_symlink()
        ]

        for filename in filenames:
            file_path = current / filename
            try:
                st = os.lstat(file_path)
            except OSError:
                continue
            if not file_path.is_symlink():
                last_used = max(last_used, st.st_mtime, st.st_atime)
                total_bytes += st.st_size

    return last_used, total_bytes


def prune_transforms_cache(
    caches_dir: Path,
    *,
    max_age_days: float,
    max_size_mb: float,
    dry_run: bool = False,
    now: float | None = None,
) -> PruneResult:
    roots = discover_transform_roots(caches_dir)
    if not roots:
        return PruneResult(
            scanned_roots=0,
            removed_by_age=0,
            removed_by_size=0,
            bytes_freed=0,
            remaining_entries=0,
            remaining_bytes=0,
            dry_run=dry_run,
        )

    current_time = time.time() if now is None else now
    cutoff = current_time - (max_age_days * SECONDS_PER_DAY)
    max_bytes = max(0, int(max_size_mb * BYTES_PER_MIB))

    removed_by_age = 0
    removed_by_size = 0
    bytes_freed = 0
    survivors: list[tuple[float, int, Path]] = []

    for root in roots:
        try:
            entries = sorted(root.iterdir(), key=lambda p: p.name)
        except OSError:
            continue

        for entry in entries:
            if not HEX_ENTRY_RE.match(entry.name):
                continue
            try:
                if entry.is_symlink() or not entry.is_dir():
                    continue
            except OSError:
                continue

            measured = _measure_entry_dir(entry)
            if measured is None:
                continue
            last_used, size_bytes = measured

            if last_used < cutoff:
                if not dry_run:
                    try:
                        shutil.rmtree(entry)
                    except OSError:
                        continue
                removed_by_age += 1
                bytes_freed += size_bytes
            else:
                survivors.append((last_used, size_bytes, entry))

    # Evict oldest-accessed entries first until total size fits within max_bytes.
    survivors.sort(key=lambda item: (item[0], str(item[2])))
    remaining_bytes = sum(size for _, size, _ in survivors)

    kept_count = len(survivors)
    for _, size_bytes, entry in survivors:
        if remaining_bytes <= max_bytes:
            break
        if not dry_run:
            try:
                shutil.rmtree(entry)
            except OSError:
                continue
        removed_by_size += 1
        bytes_freed += size_bytes
        remaining_bytes -= size_bytes
        kept_count -= 1

    return PruneResult(
        scanned_roots=len(roots),
        removed_by_age=removed_by_age,
        removed_by_size=removed_by_size,
        bytes_freed=bytes_freed,
        remaining_entries=kept_count,
        remaining_bytes=remaining_bytes,
        dry_run=dry_run,
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Prune stale or oversized transform directories in "
            "~/.gradle/caches/*/transforms and ~/.gradle/caches/transforms-*."
        ),
    )
    parser.add_argument(
        "--caches-dir",
        type=Path,
        default=Path.home() / ".gradle" / "caches",
        help="Path to Gradle caches directory (default: ~/.gradle/caches).",
    )
    parser.add_argument(
        "--max-age-days",
        type=float,
        default=3.0,
        help="Remove transform entries unused for more than this many days (default: 3).",
    )
    parser.add_argument(
        "--max-size-mb",
        type=float,
        default=640.0,
        help="Maximum total MiB of transform entries to retain (default: 640).",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Report entries that would be pruned without deleting them.",
    )
    args = parser.parse_args(argv)

    caches_dir = args.caches_dir.expanduser()
    result = prune_transforms_cache(
        caches_dir,
        max_age_days=args.max_age_days,
        max_size_mb=args.max_size_mb,
        dry_run=args.dry_run,
    )
    mode = " dry_run=true" if result.dry_run else ""
    print(
        f"[prune_gradle_transforms_cache] dir={caches_dir} "
        f"roots={result.scanned_roots}{mode} "
        f"removed_age={result.removed_by_age} removed_size={result.removed_by_size} "
        f"freed={result.bytes_freed / BYTES_PER_MIB:.1f} MiB "
        f"remaining={result.remaining_entries} entries "
        f"({result.remaining_bytes / BYTES_PER_MIB:.1f} MiB)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
