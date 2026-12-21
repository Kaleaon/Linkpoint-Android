#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_gh_build_caches.py."""

from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import prune_gh_build_caches as pgbc


class PruneGhBuildCachesTest(unittest.TestCase):
    def test_selects_superseded_canonical_and_legacy_entries_without_touching_other_caches(self) -> None:
        caches = [
            # Canonical core: keep newest (id=102), delete older (id=101)
            {
                "id": 101,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-core-aaaa1111-1",
                "created_at": "2026-12-20T01:00:00Z",
                "size_in_bytes": 100_000_000,
            },
            {
                "id": 102,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-core-bbbb2222-1",
                "created_at": "2026-12-21T01:00:00Z",
                "size_in_bytes": 110_000_000,
            },
            # Canonical app-build: keep newest (id=202), delete older (id=201)
            {
                "id": 201,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-app-build-aaaa1111-1",
                "created_at": "2026-12-20T01:00:00Z",
                "size_in_bytes": 300_000_000,
            },
            {
                "id": 202,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-app-build-bbbb2222-1",
                "created_at": "2026-12-21T01:00:00Z",
                "size_in_bytes": 320_000_000,
            },
            # Canonical wear-test: single entry, keep (id=301)
            {
                "id": 301,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-wear-test-bbbb2222-1",
                "created_at": "2026-12-21T01:00:00Z",
                "size_in_bytes": 150_000_000,
            },
            # Legacy non-canonical namespaces on main: delete all
            {
                "id": 401,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-app-test-bbbb2222-1",
                "created_at": "2026-12-21T01:00:00Z",
                "size_in_bytes": 250_000_000,
            },
            {
                "id": 402,
                "ref": "refs/heads/main",
                "key": "gradle-build-cache-v2-Linux-release-bbbb2222-1",
                "created_at": "2026-12-21T01:00:00Z",
                "size_in_bytes": 260_000_000,
            },
            # Unrelated caches on main: must NEVER be touched
            {
                "id": 501,
                "ref": "refs/heads/main",
                "key": "ccache-v1-Linux-app-build-ndk-28.2.13676358-deadbeef",
                "created_at": "2026-12-20T01:00:00Z",
                "size_in_bytes": 400_000_000,
            },
            {
                "id": 502,
                "ref": "refs/heads/main",
                "key": "gradle-transforms-v2-abc",
                "created_at": "2026-12-20T01:00:00Z",
                "size_in_bytes": 500_000_000,
            },
            # Different ref: must NOT be touched
            {
                "id": 601,
                "ref": "refs/pull/42/merge",
                "key": "gradle-build-cache-v2-Linux-core-cccc3333-1",
                "created_at": "2026-12-20T01:00:00Z",
                "size_in_bytes": 100_000_000,
            },
        ]

        kept, to_delete = pgbc.select_superseded_caches(
            caches,
            ref="refs/heads/main",
            prefix="gradle-build-cache-v2-",
            keep_namespaces=("core", "app-build", "wear-test"),
            keep_per_namespace=1,
        )

        self.assertEqual([c["id"] for c in kept], [202, 102, 301])
        self.assertEqual(sorted(c["id"] for c in to_delete), [101, 201, 401, 402])

    def test_classify_cache_key_handles_hyphenated_namespaces(self) -> None:
        keep = ("core", "app-build", "wear-test")
        self.assertEqual(
            pgbc.classify_cache_key(
                "gradle-build-cache-v2-Linux-app-build-123456-1",
                prefix="gradle-build-cache-v2-",
                keep_namespaces=keep,
            ),
            ("Linux", "app-build"),
        )
        self.assertEqual(
            pgbc.classify_cache_key(
                "gradle-build-cache-v2-Linux-wear-test-123456-2",
                prefix="gradle-build-cache-v2-",
                keep_namespaces=keep,
            ),
            ("Linux", "wear-test"),
        )
        self.assertIsNone(
            pgbc.classify_cache_key(
                "gradle-build-cache-v2-Linux-app-lint-debug-123456-1",
                prefix="gradle-build-cache-v2-",
                keep_namespaces=keep,
            )
        )


if __name__ == "__main__":
    unittest.main()
