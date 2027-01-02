#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_gradle_transforms_cache.py."""

from __future__ import annotations

import contextlib
import io
import os
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prune_gradle_transforms_cache import (
    BYTES_PER_MIB,
    SECONDS_PER_DAY,
    discover_transform_roots,
    main,
    prune_transforms_cache,
)


class PruneGradleTransformsCacheTest(unittest.TestCase):
    def _write_transform_entry(
        self,
        transforms_root: Path,
        name: str,
        size_bytes: int,
        timestamp: float,
    ) -> Path:
        entry_dir = transforms_root / name
        nested_dir = entry_dir / "transformed"
        nested_dir.mkdir(parents=True, exist_ok=True)
        payload = nested_dir / "classes.jar"
        payload.write_bytes(b"\x00" * size_bytes)
        os.utime(payload, (timestamp, timestamp))
        os.utime(nested_dir, (timestamp, timestamp))
        os.utime(entry_dir, (timestamp, timestamp))
        return entry_dir

    def _write_file(self, path: Path, size_bytes: int, timestamp: float) -> Path:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"\x00" * size_bytes)
        os.utime(path, (timestamp, timestamp))
        return path

    def test_missing_directory_returns_zero_counts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "does-not-exist"
            result = prune_transforms_cache(
                missing, max_age_days=3, max_size_mb=640, now=1_700_000_000.0
            )
            self.assertEqual(result.scanned_roots, 0)
            self.assertEqual(result.removed_by_age, 0)
            self.assertEqual(result.removed_by_size, 0)
            self.assertEqual(result.bytes_freed, 0)
            self.assertEqual(result.remaining_entries, 0)
            self.assertEqual(result.remaining_bytes, 0)

    def test_removes_expired_entries_preserves_metadata_and_ignores_modules_2(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            caches_dir = Path(tmp)
            versioned_root = caches_dir / "9.0.0" / "transforms"
            legacy_root = caches_dir / "transforms-4"
            modules_2_pom = self._write_file(
                caches_dir / "modules-2" / "files-2.1" / "org.example" / "plugin.pom",
                2048,
                now - 30 * SECONDS_PER_DAY,
            )
            # Even if a stray transforms dir existed under modules-2, it must never be touched.
            modules_2_stray = self._write_transform_entry(
                caches_dir / "modules-2" / "transforms",
                "f" * 32,
                1024,
                now - 30 * SECONDS_PER_DAY,
            )

            old_versioned = self._write_transform_entry(
                versioned_root, "a" * 32, 1024, now - 4 * SECONDS_PER_DAY
            )
            fresh_versioned = self._write_transform_entry(
                versioned_root, "b" * 32, 2048, now - 1 * SECONDS_PER_DAY
            )
            old_legacy = self._write_transform_entry(
                legacy_root, "c" * 32, 4096, now - 5 * SECONDS_PER_DAY
            )
            fresh_legacy = self._write_transform_entry(
                legacy_root, "d" * 32, 512, now - 1 * SECONDS_PER_DAY
            )

            # Metadata and lock files must be preserved even when very old.
            gc_props = self._write_file(
                versioned_root / "gc.properties", 64, now - 30 * SECONDS_PER_DAY
            )
            versioned_lock = self._write_file(
                versioned_root / "transforms.lock", 16, now - 30 * SECONDS_PER_DAY
            )
            legacy_lock = self._write_file(
                legacy_root / "transforms-4.lock", 16, now - 30 * SECONDS_PER_DAY
            )
            non_hash_dir = versioned_root / "metadata-journal"
            non_hash_dir.mkdir(parents=True, exist_ok=True)
            non_hash_file = self._write_file(
                non_hash_dir / "state.bin", 32, now - 30 * SECONDS_PER_DAY
            )

            self.assertEqual(
                discover_transform_roots(caches_dir),
                [versioned_root, legacy_root],
            )

            result = prune_transforms_cache(
                caches_dir, max_age_days=3, max_size_mb=640, now=now
            )

            self.assertFalse(old_versioned.exists())
            self.assertFalse(old_legacy.exists())
            self.assertTrue(fresh_versioned.exists())
            self.assertTrue(fresh_legacy.exists())
            self.assertTrue(gc_props.exists())
            self.assertTrue(versioned_lock.exists())
            self.assertTrue(legacy_lock.exists())
            self.assertTrue(non_hash_file.exists())
            self.assertTrue(modules_2_pom.exists())
            self.assertTrue(modules_2_stray.exists())

            self.assertEqual(result.scanned_roots, 2)
            self.assertEqual(result.removed_by_age, 2)
            self.assertEqual(result.removed_by_size, 0)
            self.assertEqual(result.bytes_freed, 1024 + 4096)
            self.assertEqual(result.remaining_entries, 2)
            self.assertEqual(result.remaining_bytes, 2048 + 512)

    def test_evicts_oldest_entries_across_roots_when_over_size_cap(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            caches_dir = Path(tmp)
            versioned_root = caches_dir / "9.0.0" / "transforms"
            legacy_root = caches_dir / "transforms-3"

            oldest = self._write_transform_entry(
                legacy_root, "1" * 32, BYTES_PER_MIB, now - 400
            )
            second_oldest = self._write_transform_entry(
                versioned_root, "2" * 32, BYTES_PER_MIB, now - 300
            )
            middle = self._write_transform_entry(
                versioned_root, "3" * 32, BYTES_PER_MIB, now - 200
            )
            newest = self._write_transform_entry(
                legacy_root, "4" * 32, BYTES_PER_MIB, now - 100
            )

            result = prune_transforms_cache(
                caches_dir, max_age_days=3, max_size_mb=2, now=now
            )

            self.assertFalse(oldest.exists())
            self.assertFalse(second_oldest.exists())
            self.assertTrue(middle.exists())
            self.assertTrue(newest.exists())
            self.assertEqual(result.removed_by_age, 0)
            self.assertEqual(result.removed_by_size, 2)
            self.assertEqual(result.bytes_freed, 2 * BYTES_PER_MIB)
            self.assertEqual(result.remaining_entries, 2)
            self.assertEqual(result.remaining_bytes, 2 * BYTES_PER_MIB)

    def test_recent_nested_file_access_protects_entry_from_age_eviction(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            caches_dir = Path(tmp)
            versioned_root = caches_dir / "9.0.0" / "transforms"
            entry = self._write_transform_entry(
                versioned_root, "e" * 32, 1024, now - 10 * SECONDS_PER_DAY
            )
            # Simulate recent read of a nested file while parent dir mtime stays old.
            nested_file = entry / "transformed" / "classes.jar"
            os.utime(nested_file, (now - 60, now - 10 * SECONDS_PER_DAY))

            result = prune_transforms_cache(
                caches_dir, max_age_days=3, max_size_mb=640, now=now
            )

            self.assertTrue(entry.exists())
            self.assertEqual(result.removed_by_age, 0)
            self.assertEqual(result.remaining_entries, 1)

    def test_dry_run_reports_planned_evictions_without_deleting_entries(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            caches_dir = Path(tmp)
            versioned_root = caches_dir / "9.0.0" / "transforms"

            expired = self._write_transform_entry(
                versioned_root, "a" * 32, BYTES_PER_MIB, now - 5 * SECONDS_PER_DAY
            )
            over_cap = self._write_transform_entry(
                versioned_root, "b" * 32, BYTES_PER_MIB, now - 200
            )
            kept = self._write_transform_entry(
                versioned_root, "c" * 32, BYTES_PER_MIB, now - 100
            )

            result = prune_transforms_cache(
                caches_dir, max_age_days=3, max_size_mb=1, dry_run=True, now=now
            )

            self.assertTrue(result.dry_run)
            self.assertTrue(expired.exists())
            self.assertTrue(over_cap.exists())
            self.assertTrue(kept.exists())
            self.assertEqual(result.removed_by_age, 1)
            self.assertEqual(result.removed_by_size, 1)
            self.assertEqual(result.bytes_freed, 2 * BYTES_PER_MIB)
            self.assertEqual(result.remaining_entries, 1)
            self.assertEqual(result.remaining_bytes, BYTES_PER_MIB)

    def test_cli_entrypoint_supports_dry_run_and_normal_execution(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            caches_dir = Path(tmp)
            versioned_root = caches_dir / "9.0.0" / "transforms"
            old_ts = 1_000_000.0
            expired = self._write_transform_entry(
                versioned_root, "a" * 32, BYTES_PER_MIB, old_ts
            )

            dry_out = io.StringIO()
            with contextlib.redirect_stdout(dry_out):
                rc_dry = main(
                    [
                        "--caches-dir",
                        str(caches_dir),
                        "--max-age-days",
                        "3",
                        "--max-size-mb",
                        "640",
                        "--dry-run",
                    ]
                )
            self.assertEqual(rc_dry, 0)
            self.assertIn("dry_run=true", dry_out.getvalue())
            self.assertIn("removed_age=1", dry_out.getvalue())
            self.assertTrue(expired.exists())

            live_out = io.StringIO()
            with contextlib.redirect_stdout(live_out):
                rc_live = main(
                    [
                        "--caches-dir",
                        str(caches_dir),
                        "--max-age-days",
                        "3",
                        "--max-size-mb",
                        "640",
                    ]
                )
            self.assertEqual(rc_live, 0)
            self.assertNotIn("dry_run=true", live_out.getvalue())
            self.assertIn("removed_age=1", live_out.getvalue())
            self.assertFalse(expired.exists())


if __name__ == "__main__":
    unittest.main()
