#!/usr/bin/env python3
"""Unit tests for tools/ci/prune_actions_caches.py."""

from __future__ import annotations

import json
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from prune_actions_caches import (
    MAIN_REF,
    main,
    select_caches_to_delete,
)


def _cache(
    cache_id: int,
    key: str,
    *,
    ref: str = MAIN_REF,
    created_at: str = "2026-12-22T02:00:00Z",
    last_accessed_at: str | None = None,
    size_in_bytes: int = 10 * 1024 * 1024,
) -> dict:
    return {
        "id": cache_id,
        "key": key,
        "ref": ref,
        "created_at": created_at,
        "last_accessed_at": last_accessed_at or created_at,
        "size_in_bytes": size_in_bytes,
    }


FAKE_GH_SCRIPT = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

state_path = Path(os.environ["FAKE_GH_STATE"])
state = json.loads(state_path.read_text(encoding="utf-8"))
args = sys.argv[1:]
state.setdefault("calls", []).append(args)

if args[:3] == ["api", "--paginate", "--slurp"]:
    state_path.write_text(json.dumps(state), encoding="utf-8")
    print(json.dumps(state["pages"]))
    sys.exit(0)

if args[:3] == ["api", "-X", "DELETE"]:
    endpoint = args[3]
    cache_id = int(endpoint.rsplit("/", 1)[-1])
    if cache_id in set(state.get("fail_delete_ids", [])):
        state_path.write_text(json.dumps(state), encoding="utf-8")
        sys.stderr.write(f"404 not found: {cache_id}\\n")
        sys.exit(1)
    state.setdefault("deleted_ids", []).append(cache_id)
    state_path.write_text(json.dumps(state), encoding="utf-8")
    sys.exit(0)

state_path.write_text(json.dumps(state), encoding="utf-8")
sys.stderr.write(f"unexpected gh args: {args}\\n")
sys.exit(1)
"""


class PruneActionsCachesTest(unittest.TestCase):
    def test_prunes_superseded_and_legacy_gradle_build_caches_on_main(self) -> None:
        caches = [
            _cache(1, "gradle-build-cache-v2-Linux-core-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(2, "gradle-build-cache-v2-Linux-core-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(9, "gradle-build-cache-v2-Linux-app-debug-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(10, "gradle-build-cache-v2-Linux-app-debug-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(3, "gradle-build-cache-v2-Linux-app-build-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(4, "gradle-build-cache-v2-Linux-app-build-new-1", created_at="2026-12-22T01:00:00Z"),
            _cache(5, "gradle-build-cache-v2-Linux-wear-test-old-1", created_at="2026-12-21T01:00:00Z"),
            _cache(6, "gradle-build-cache-v2-Linux-wear-test-new-1", created_at="2026-12-22T01:00:00Z"),
            # Legacy scope must be deleted completely.
            _cache(7, "gradle-build-cache-v2-Linux-app-test-legacy-1", created_at="2026-12-22T02:00:00Z"),
            # PR-scoped build cache is not touched by main build-cache pruning.
            _cache(
                8,
                "gradle-build-cache-v2-Linux-app-build-pr-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-20T01:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {1, 3, 5, 7, 9})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[1], "superseded-gradle-build-cache:core")
        self.assertEqual(reasons[9], "superseded-gradle-build-cache:app-debug")
        self.assertEqual(reasons[3], "superseded-gradle-build-cache:app-build")
        self.assertEqual(reasons[5], "superseded-gradle-build-cache:wear-test")
        self.assertEqual(reasons[7], "legacy-gradle-build-cache-scope")

    def test_prunes_legacy_zombie_and_superseded_gradle_home_and_subcaches(self) -> None:
        caches = [
            # Canonical app-build gradle-home-v2: keep newest (12), delete older (11).
            _cache(11, "gradle-home-v2|Linux-X64|app-build-aaaa1111", created_at="2026-12-21T12:00:00Z"),
            _cache(12, "gradle-home-v2|Linux-X64|app-build-bbbb2222", created_at="2026-12-22T02:00:00Z"),
            # Legacy pre-PR #2513 zombies and retired non-canonical writers.
            _cache(13, "gradle-home-v2|Linux-X64|app-test-and-lint-cccc3333", created_at="2026-12-22T01:55:00Z"),
            _cache(14, "gradle-home-v2|Linux-X64|app-lint-debug-dddd4444", created_at="2026-12-22T01:55:00Z"),
            _cache(15, "gradle-home-v2|Linux-X64|app-macrobenchmark-eeee5555", created_at="2026-12-22T01:55:00Z"),
            _cache(16, "gradle-home-v2|Linux-X64|core-and-mockgrid-ffff6666", created_at="2026-12-22T01:55:00Z"),
            _cache(17, "gradle-home-v2|Linux-X64|wear-test-and-lint-00007777", created_at="2026-12-22T01:55:00Z"),
            _cache(18, "gradle-home-v2|Linux-X64|opensim-live-gate-11118888", created_at="2026-12-22T01:55:00Z"),
            # setup-gradle sub-caches older than 60m save window (01:00:00Z) -> delete.
            _cache(21, "gradle-dependencies-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(22, "gradle-transforms-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(23, "gradle-kotlin-dsl-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(24, "gradle-groovy-dsl-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            _cache(25, "gradle-instrumented-jars-v2-old", created_at="2026-12-21T10:00:00Z", last_accessed_at="2026-12-21T10:30:00Z"),
            # setup-gradle sub-caches created or accessed within save window -> keep.
            _cache(26, "gradle-dependencies-v2-reused", created_at="2026-12-20T10:00:00Z", last_accessed_at="2026-12-22T01:45:00Z"),
            _cache(27, "gradle-transforms-v2-fresh", created_at="2026-12-22T01:59:00Z", last_accessed_at="2026-12-22T01:59:00Z"),
        ]

        candidates = select_caches_to_delete(caches, save_window_minutes=60)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {11, 13, 14, 15, 16, 17, 18, 21, 22, 23, 24, 25})
        self.assertNotIn(12, deleted_ids)
        self.assertNotIn(26, deleted_ids)
        self.assertNotIn(27, deleted_ids)

    def test_preserves_subcaches_when_no_canonical_gradle_home_anchor_exists(self) -> None:
        caches = [
            _cache(1, "gradle-home-v2|Linux-X64|app-test-and-lint-zombie", created_at="2026-12-21T10:00:00Z"),
            _cache(2, "gradle-dependencies-v2-only-copy", created_at="2026-12-21T10:00:00Z"),
        ]
        candidates = select_caches_to_delete(caches)
        self.assertEqual([c.cache_id for c in candidates], [1])

    def test_prunes_pr_opensim_dist_duplicates_only_when_main_baseline_exists(self) -> None:
        key = "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb"
        pr_only_caches = [
            _cache(101, key, ref="refs/pull/10/merge", created_at="2026-12-22T01:00:00Z"),
            _cache(102, key, ref="refs/pull/11/merge", created_at="2026-12-22T02:00:00Z"),
        ]
        self.assertEqual(select_caches_to_delete(pr_only_caches), [])

        with_main_baseline = [
            *pr_only_caches,
            _cache(100, key, ref=MAIN_REF, created_at="2026-12-22T00:00:00Z"),
        ]
        candidates = select_caches_to_delete(with_main_baseline)
        self.assertEqual({c.cache_id for c in candidates}, {101, 102})
        self.assertTrue(all(c.reason == "pr-duplicate-opensim-dist" for c in candidates))

    def test_prunes_superseded_app_build_config_caches_and_preserves_sdk_ccache_big_oar(self) -> None:
        caches = [
            _cache(1, "gradle-config-cache-v2-Linux-app-build-legacyhash", created_at="2026-12-20T00:00:00Z"),
            _cache(2, "gradle-config-cache-v3-Linux-app-build-hash1-sha1-1", created_at="2026-12-21T00:00:00Z"),
            _cache(3, "gradle-config-cache-v3-Linux-app-build-hash1-sha2-1", created_at="2026-12-22T00:00:00Z"),
            # Protected caches that must never be deleted.
            _cache(4, "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3", created_at="2026-12-01T00:00:00Z"),
            _cache(5, "ccache-v1-Linux-app-build-ndk-28.2.13676358-abcd", created_at="2026-12-01T00:00:00Z"),
            _cache(6, "opensim-big-oar-furniture-vault-497ff7cb-v2-with-ids-1-1", created_at="2026-12-01T00:00:00Z"),
            _cache(7, "gradle-config-cache-v2-Linux-app-lint-debug-hash1", created_at="2026-12-01T00:00:00Z"),
        ]
        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {1, 2})

    def test_prunes_superseded_v2_config_caches_across_all_scopes_on_main(self) -> None:
        caches = [
            # wear-test-and-lint-release: keep newest (103), prune older (101, 102).
            _cache(101, "gradle-config-cache-v2-Linux-wear-test-and-lint-release-hash1", created_at="2026-12-20T00:00:00Z"),
            _cache(102, "gradle-config-cache-v2-Linux-wear-test-and-lint-release-hash2", created_at="2026-12-21T00:00:00Z"),
            _cache(103, "gradle-config-cache-v2-Linux-wear-test-and-lint-release-hash3", created_at="2026-12-22T00:00:00Z"),
            # wear-test-and-lint-debug: separate scope, single entry -> keep (104).
            _cache(104, "gradle-config-cache-v2-Linux-wear-test-and-lint-debug-hash1", created_at="2026-12-19T00:00:00Z"),
            # import-build-compile: keep newest (106), prune older (105).
            _cache(105, "gradle-config-cache-v2-Linux-import-build-compile-oldhash", created_at="2026-12-20T00:00:00Z"),
            _cache(106, "gradle-config-cache-v2-Linux-import-build-compile-newhash", created_at="2026-12-22T00:00:00Z"),
            # app-macrobenchmark-full: keep newest (108), prune older (107).
            _cache(107, "gradle-config-cache-v2-Linux-app-macrobenchmark-full-oldhash", created_at="2026-12-21T01:00:00Z"),
            _cache(108, "gradle-config-cache-v2-Linux-app-macrobenchmark-full-newhash", created_at="2026-12-22T01:00:00Z"),
            # core-and-mockgrid composite scope: keep newest (110), prune older (109).
            _cache(
                109,
                "gradle-config-cache-v2-Linux-core-and-mockgrid-full-spotless-true-core-true-mockgrid-true-oar-true-oldhash",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                110,
                "gradle-config-cache-v2-Linux-core-and-mockgrid-full-spotless-true-core-true-mockgrid-true-oar-true-newhash",
                created_at="2026-12-22T00:00:00Z",
            ),
            # Legacy app-build v2 must still always be deleted even as a single entry (111).
            _cache(111, "gradle-config-cache-v2-Linux-app-build-onlylegacy", created_at="2026-12-22T02:00:00Z"),
            # PR-scoped v2 config cache on a PR merge ref must not be touched (112, 113).
            _cache(
                112,
                "gradle-config-cache-v2-Linux-wear-test-and-lint-debug-oldprhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                113,
                "gradle-config-cache-v2-Linux-wear-test-and-lint-debug-newprhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-21T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {101, 102, 105, 107, 109, 111})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[101], "superseded-gradle-config-cache-v2:wear-test-and-lint-release")
        self.assertEqual(reasons[102], "superseded-gradle-config-cache-v2:wear-test-and-lint-release")
        self.assertEqual(reasons[105], "superseded-gradle-config-cache-v2:import-build-compile")
        self.assertEqual(reasons[107], "superseded-gradle-config-cache-v2:app-macrobenchmark-full")
        self.assertEqual(
            reasons[109],
            "superseded-gradle-config-cache-v2:core-and-mockgrid-full-spotless-true-core-true-mockgrid-true-oar-true",
        )
        self.assertEqual(reasons[111], "legacy-app-build-config-cache-v2")

    def test_prunes_superseded_v3_config_caches_across_all_scopes_on_main_and_pr_refs(self) -> None:
        caches = [
            # main app-test-and-lint: keep newest (202), prune older (201).
            _cache(201, "gradle-config-cache-v3-Linux-app-test-and-lint-hash1-sha1-1", created_at="2026-12-21T00:00:00Z"),
            _cache(202, "gradle-config-cache-v3-Linux-app-test-and-lint-hash2-sha2-1", created_at="2026-12-22T00:00:00Z"),
            # main wear-test-and-lint: keep newest (204), prune older (203).
            _cache(203, "gradle-config-cache-v3-Linux-wear-test-and-lint-hash1-sha1-1", created_at="2026-12-21T00:00:00Z"),
            _cache(204, "gradle-config-cache-v3-Linux-wear-test-and-lint-hash1-sha2-2", created_at="2026-12-22T00:00:00Z"),
            # main core-and-mockgrid composite scope: keep newest (206), prune older (205).
            _cache(
                205,
                "gradle-config-cache-v3-Linux-core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false-hash1-sha1-1",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                206,
                "gradle-config-cache-v3-Linux-core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false-hash1-sha2-1",
                created_at="2026-12-22T00:00:00Z",
            ),
            # PR #42 app-lint-debug: keep newest (208), prune older (207).
            _cache(
                207,
                "gradle-config-cache-v3-Linux-app-lint-debug-hash1-sha1-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                208,
                "gradle-config-cache-v3-Linux-app-lint-debug-hash1-sha2-1",
                ref="refs/pull/42/merge",
                created_at="2026-12-22T00:00:00Z",
            ),
            # PR #99 app-lint-debug: separate PR ref, single entry -> keep (209).
            _cache(
                209,
                "gradle-config-cache-v3-Linux-app-lint-debug-hash1-sha3-1",
                ref="refs/pull/99/merge",
                created_at="2026-12-20T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        deleted_ids = {c.cache_id for c in candidates}
        self.assertEqual(deleted_ids, {201, 203, 205, 207})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[201], "superseded-gradle-config-cache-v3:app-test-and-lint")
        self.assertEqual(reasons[203], "superseded-gradle-config-cache-v3:wear-test-and-lint")
        self.assertEqual(
            reasons[205],
            "superseded-gradle-config-cache-v3:core-and-mockgrid-spotless-true-core-true-mockgrid-true-oar-false",
        )
        self.assertEqual(reasons[207], "superseded-pr-gradle-config-cache-v3:app-lint-debug")

    def test_prunes_superseded_v2_instrumentation_and_baseline_scopes_independently(self) -> None:
        caches = [
            # app-instrumentation: keep newest (202), prune older (201).
            _cache(201, "gradle-config-cache-v2-Linux-app-instrumentation-oldhash", created_at="2026-12-20T00:00:00Z"),
            _cache(202, "gradle-config-cache-v2-Linux-app-instrumentation-newhash", created_at="2026-12-22T00:00:00Z"),
            # pss-soak: keep newest (204), prune older (203).
            _cache(203, "gradle-config-cache-v2-Linux-pss-soak-oldhash", created_at="2026-12-20T01:00:00Z"),
            _cache(204, "gradle-config-cache-v2-Linux-pss-soak-newhash", created_at="2026-12-22T01:00:00Z"),
            # thermal-stability: keep newest (206), prune older (205).
            _cache(205, "gradle-config-cache-v2-Linux-thermal-stability-oldhash", created_at="2026-12-20T02:00:00Z"),
            _cache(206, "gradle-config-cache-v2-Linux-thermal-stability-newhash", created_at="2026-12-22T02:00:00Z"),
        ]

        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {201, 203, 205})
        reasons = {c.cache_id: c.reason for c in candidates}
        self.assertEqual(reasons[201], "superseded-gradle-config-cache-v2:app-instrumentation")
        self.assertEqual(reasons[203], "superseded-gradle-config-cache-v2:pss-soak")
        self.assertEqual(reasons[205], "superseded-gradle-config-cache-v2:thermal-stability")

    def test_preserves_pr_app_lint_debug_config_caches_and_prunes_older_main_duplicates(self) -> None:
        caches = [
            # Active PR-scoped app-lint-debug configuration caches must remain untouched.
            _cache(
                201,
                "gradle-config-cache-v2-Linux-app-lint-debug-pr42oldhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-20T00:00:00Z",
            ),
            _cache(
                202,
                "gradle-config-cache-v2-Linux-app-lint-debug-pr42newhash",
                ref="refs/pull/42/merge",
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                203,
                "gradle-config-cache-v2-Linux-app-lint-debug-pr99hash",
                ref="refs/pull/99/merge",
                created_at="2026-12-22T00:00:00Z",
            ),
            # Duplicate app-lint-debug entries on main: keep newest (205), prune older (204).
            _cache(
                204,
                "gradle-config-cache-v2-Linux-app-lint-debug-mainoldhash",
                ref=MAIN_REF,
                created_at="2026-12-21T00:00:00Z",
            ),
            _cache(
                205,
                "gradle-config-cache-v2-Linux-app-lint-debug-mainnewhash",
                ref=MAIN_REF,
                created_at="2026-12-22T00:00:00Z",
            ),
        ]

        candidates = select_caches_to_delete(caches)
        self.assertEqual({c.cache_id for c in candidates}, {204})
        self.assertEqual(candidates[0].reason, "superseded-gradle-config-cache-v2:app-lint-debug")

    def test_cli_deletes_candidates_and_tolerates_already_deleted_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmpdir = Path(tmp)
            bin_dir = tmpdir / "bin"
            bin_dir.mkdir()
            gh_bin = bin_dir / "gh"
            gh_bin.write_text(FAKE_GH_SCRIPT, encoding="utf-8")
            gh_bin.chmod(gh_bin.stat().st_mode | stat.S_IXUSR)

            state_file = tmpdir / "state.json"
            state = {
                "pages": [
                    {
                        "actions_caches": [
                            _cache(1, "gradle-home-v2|Linux-X64|app-build-new", created_at="2026-12-22T02:00:00Z"),
                            _cache(2, "gradle-home-v2|Linux-X64|app-test-and-lint-zombie", created_at="2026-12-21T02:00:00Z"),
                            _cache(3, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", ref=MAIN_REF),
                            _cache(4, "opensim-dist-0.9.3.0-r04ca1d9-e224f9bb", ref="refs/pull/99/merge"),
                        ]
                    }
                ],
                "fail_delete_ids": [4],
            }
            state_file.write_text(json.dumps(state), encoding="utf-8")

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env["FAKE_GH_STATE"] = str(state_file)

            # Dry-run should not invoke DELETE.
            dry_proc = subprocess.run(
                [sys.executable, str(Path(__file__).resolve().parent / "prune_actions_caches.py"), "--repo", "Kaleaon/Linkpoint-Android", "--dry-run"],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(dry_proc.returncode, 0, msg=dry_proc.stderr)
            self.assertIn("[dry-run] Would delete cache 2", dry_proc.stdout)
            after_dry = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(after_dry.get("deleted_ids", []), [])

            # Live run deletes 2 and gracefully skips 404 on 4.
            live_proc = subprocess.run(
                [sys.executable, str(Path(__file__).resolve().parent / "prune_actions_caches.py"), "--repo", "Kaleaon/Linkpoint-Android"],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(live_proc.returncode, 0, msg=live_proc.stderr)
            self.assertIn("Deleted cache 2", live_proc.stdout)
            self.assertIn("Skipping cache 4", live_proc.stdout)
            after_live = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(after_live.get("deleted_ids"), [2])


if __name__ == "__main__":
    unittest.main()
