#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_local_build_cache.py."""

from __future__ import annotations

import os
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import prune_local_build_cache as plbc


def _hex_name(index: int) -> str:
    return f"{index:032x}"


class PruneLocalBuildCacheTest(unittest.TestCase):
    def test_missing_directory_returns_zero_counts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "does-not-exist"
            result = plbc.prune_local_build_cache(missing)
            self.assertEqual(result.initial_count, 0)
            self.assertEqual(result.final_count, 0)
            self.assertEqual(plbc.main(["--cache-dir", str(missing)]), 0)

    def test_prunes_old_entries_and_transient_files_while_preserving_metadata(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = Path(tmp)
            gc_props = cache_dir / "gc.properties"
            gc_props.write_text("gc=1\n", encoding="utf-8")

            lock_file = cache_dir / "build-cache-1.lock"
            lock_file.write_bytes(b"lock")
            tmp_file = cache_dir / "partial.tmp"
            tmp_file.write_bytes(b"tmp")

            old_entry = cache_dir / _hex_name(1)
            old_entry.write_bytes(b"a" * 1024)
            os.utime(old_entry, (now - 4 * 86400, now - 4 * 86400))

            fresh_entry = cache_dir / _hex_name(2)
            fresh_entry.write_bytes(b"b" * 1024)
            os.utime(fresh_entry, (now - 3600, now - 3600))

            result = plbc.prune_local_build_cache(
                cache_dir,
                max_age_days=3.0,
                max_size_mb=10.0,
                now=now,
            )

            self.assertEqual(result.initial_count, 2)
            self.assertEqual(result.removed_transient, 2)
            self.assertEqual(result.removed_by_age, 1)
            self.assertEqual(result.removed_by_size, 0)
            self.assertEqual(result.final_count, 1)
            self.assertTrue(gc_props.is_file())
            self.assertFalse(lock_file.exists())
            self.assertFalse(tmp_file.exists())
            self.assertFalse(old_entry.exists())
            self.assertTrue(fresh_entry.is_file())

    def test_enforces_max_size_mb_evicting_oldest_first(self) -> None:
        now = 1_700_000_000.0
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = Path(tmp)
            chunk = b"x" * (512 * 1024)  # 0.5 MiB each

            oldest = cache_dir / _hex_name(10)
            oldest.write_bytes(chunk)
            os.utime(oldest, (now - 300, now - 300))

            middle = cache_dir / _hex_name(11)
            middle.write_bytes(chunk)
            os.utime(middle, (now - 200, now - 200))

            newest = cache_dir / _hex_name(12)
            newest.write_bytes(chunk)
            os.utime(newest, (now - 100, now - 100))

            result = plbc.prune_local_build_cache(
                cache_dir,
                max_age_days=7.0,
                max_size_mb=1.0,
                now=now,
            )

            self.assertEqual(result.initial_count, 3)
            self.assertEqual(result.removed_by_age, 0)
            self.assertEqual(result.removed_by_size, 1)
            self.assertEqual(result.final_count, 2)
            self.assertEqual(result.final_bytes, 1024 * 1024)
            self.assertFalse(oldest.exists())
            self.assertTrue(middle.is_file())
            self.assertTrue(newest.is_file())


if __name__ == "__main__":
    unittest.main()
