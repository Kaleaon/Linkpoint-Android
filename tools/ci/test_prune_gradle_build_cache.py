#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_gradle_build_cache.py."""

from __future__ import annotations

import os
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prune_gradle_build_cache import BYTES_PER_MIB, SECONDS_PER_DAY, main, prune_build_cache


class PruneGradleBuildCacheTest(unittest.TestCase):
    def _write_entry(
        self,
        cache_dir: Path,
        name: str,
        size_bytes: int,
        timestamp: float,
    ) -> Path:
        path = cache_dir / name
        path.write_bytes(b"\x00" * size_bytes)
        os.utime(path, (timestamp, timestamp))
        return path

    def test_missing_directory_returns_zero_counts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "does-not-exist"
            result = prune_build_cache(missing, max_age_days=3, max_size_mb=10, now=1_000_000.0)
            self.assertEqual(result.removed_by_age, 0)
            self.assertEqual(result.removed_by_size, 0)
            self.assertEqual(result.remaining_entries, 0)
            self.assertEqual(result.remaining_bytes, 0)

    def test_removes_expired_hex_entries_and_preserves_metadata_files(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = Path(tmp)
            old_entry = self._write_entry(cache_dir, "a" * 32, 1024, now - 4 * SECONDS_PER_DAY)
            fresh_entry = self._write_entry(cache_dir, "b" * 32, 2048, now - 1 * SECONDS_PER_DAY)
            gc_props = self._write_entry(cache_dir, "gc.properties", 64, now - 30 * SECONDS_PER_DAY)
            lock_file = self._write_entry(cache_dir, "build-cache-1.lock", 16, now - 30 * SECONDS_PER_DAY)

            result = prune_build_cache(cache_dir, max_age_days=3, max_size_mb=10, now=now)

            self.assertFalse(old_entry.exists())
            self.assertTrue(fresh_entry.exists())
            self.assertTrue(gc_props.exists())
            self.assertTrue(lock_file.exists())
            self.assertEqual(result.removed_by_age, 1)
            self.assertEqual(result.removed_by_size, 0)
            self.assertEqual(result.bytes_freed, 1024)
            self.assertEqual(result.remaining_entries, 1)
            self.assertEqual(result.remaining_bytes, 2048)

    def test_evicts_oldest_entries_when_over_size_cap(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = Path(tmp)
            oldest = self._write_entry(cache_dir, "1" * 32, BYTES_PER_MIB, now - 300)
            middle = self._write_entry(cache_dir, "2" * 32, BYTES_PER_MIB, now - 200)
            newest = self._write_entry(cache_dir, "3" * 32, BYTES_PER_MIB, now - 100)

            result = prune_build_cache(cache_dir, max_age_days=3, max_size_mb=2, now=now)

            self.assertFalse(oldest.exists())
            self.assertTrue(middle.exists())
            self.assertTrue(newest.exists())
            self.assertEqual(result.removed_by_age, 0)
            self.assertEqual(result.removed_by_size, 1)
            self.assertEqual(result.bytes_freed, BYTES_PER_MIB)
            self.assertEqual(result.remaining_entries, 2)
            self.assertEqual(result.remaining_bytes, 2 * BYTES_PER_MIB)

    def test_cli_entrypoint_succeeds(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            rc = main(["--cache-dir", tmp, "--max-age-days", "3", "--max-size-mb", "64"])
            self.assertEqual(rc, 0)


if __name__ == "__main__":
    unittest.main()
