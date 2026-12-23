#!/usr/bin/env python3
"""Unit tests for tools/ci/run_helper_tests.py."""

from __future__ import annotations

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_helper_tests


class RunHelperTestsTest(unittest.TestCase):
    def _write_module(self, path: Path, content: str) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    def _run_cli(self, repo_root: Path, *extra_args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [
                sys.executable,
                str(Path(__file__).resolve().parent / "run_helper_tests.py"),
                "--repo-root",
                str(repo_root),
                *extra_args,
            ],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            check=False,
        )

    def test_discover_orders_largest_modules_first(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(root / "tools/ci/test_small.py", "import unittest\n")
        self._write_module(root / "tools/ci/test_large.py", "import unittest\n" + ("# padding\n" * 50))
        self._write_module(root / "tools/opensim/test_medium.py", "import unittest\n" + ("# padding\n" * 10))

        modules = run_helper_tests.discover_test_modules(root, ("tools/ci", "tools/opensim"))
        self.assertEqual(
            [mod.rel_path for mod in modules],
            [
                "tools/ci/test_large.py",
                "tools/opensim/test_medium.py",
                "tools/ci/test_small.py",
            ],
        )

    def test_resolve_worker_budgets_avoids_oversubscription(self) -> None:
        outer, inner = run_helper_tests.resolve_worker_budgets(
            cpu_count=8,
            module_count=10,
            env={},
        )
        self.assertEqual(outer, 8)
        self.assertEqual(inner, 1)

        outer, inner = run_helper_tests.resolve_worker_budgets(
            requested_workers=2,
            cpu_count=8,
            module_count=10,
            env={},
        )
        self.assertEqual(outer, 2)
        self.assertEqual(inner, 4)

        outer, inner = run_helper_tests.resolve_worker_budgets(
            cpu_count=4,
            module_count=10,
            env={
                run_helper_tests.WORKERS_ENV_VAR: "2",
                run_helper_tests.INNER_WORKERS_ENV_VAR: "3",
            },
        )
        self.assertEqual(outer, 2)
        self.assertEqual(inner, 3)

    def test_runs_multiple_suites_and_propagates_inner_workers_env(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_alpha.py",
            (
                "import os, unittest\n"
                "from pathlib import Path\n"
                "class AlphaTest(unittest.TestCase):\n"
                "    def test_one(self):\n"
                "        Path('alpha.env').write_text(os.environ.get('LINKPOINT_HELPER_TEST_INNER_WORKERS', ''), encoding='utf-8')\n"
                "        self.assertTrue(True)\n"
                "    def test_two(self):\n"
                "        self.assertEqual(1 + 1, 2)\n"
            ),
        )
        self._write_module(
            root / "tools/opensim/test_beta.py",
            (
                "import unittest\n"
                "class BetaTest(unittest.TestCase):\n"
                "    def test_beta(self):\n"
                "        self.assertTrue(True)\n"
            ),
        )

        result = self._run_cli(root, "--workers", "2", "--inner-workers", "3")
        self.assertEqual(
            result.returncode,
            0,
            msg=f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        self.assertIn("Ran 3 tests across 2 modules", result.stdout)
        self.assertIn("2 passed, 0 failed", result.stdout)
        self.assertEqual((root / "alpha.env").read_text(encoding="utf-8"), "3")

    def test_returns_nonzero_when_any_test_fails(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_pass.py",
            "import unittest\nclass P(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )
        self._write_module(
            root / "tools/opensim/test_fail.py",
            "import unittest\nclass F(unittest.TestCase):\n    def test_bad(self): self.fail('boom-marker')\n",
        )

        result = self._run_cli(root, "--workers", "2")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("FAIL", result.stderr)
        self.assertIn("boom-marker", result.stderr)
        self.assertIn("1 passed, 1 failed", result.stderr)

    def test_returns_nonzero_when_worker_crashes(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_crash.py",
            "import os\nos._exit(7)\n",
        )
        self._write_module(
            root / "tools/opensim/test_ok.py",
            "import unittest\nclass Ok(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )

        result = self._run_cli(root, "--workers", "2")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("FAIL exit=7", result.stderr)

    def test_returns_nonzero_when_worker_times_out(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_slow.py",
            (
                "import time, unittest\n"
                "class Slow(unittest.TestCase):\n"
                "    def test_sleep(self):\n"
                "        time.sleep(5)\n"
            ),
        )
        self._write_module(
            root / "tools/opensim/test_ok.py",
            "import unittest\nclass Ok(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )

        result = self._run_cli(root, "--workers", "2", "--timeout", "0.5")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("TIMEOUT", result.stderr)

    def test_forwards_raw_workflow_commands_on_passing_module(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_leak.py",
            (
                "import sys, unittest\n"
                "class Leak(unittest.TestCase):\n"
                "    def test_emit(self):\n"
                "        print('::warning::leaked stdout command')\n"
                "        print('::error::leaked stderr command', file=sys.stderr)\n"
                "        self.assertTrue(True)\n"
            ),
        )
        self._write_module(
            root / "tools/opensim/test_ok.py",
            "import unittest\nclass Ok(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )

        result = self._run_cli(root, "--workers", "2")
        self.assertEqual(result.returncode, 0)
        self.assertIn("::warning::leaked stdout command", result.stdout)
        self.assertIn("::error::leaked stderr command", result.stderr)

    def test_missing_suite_directory_exits_nonzero(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        result = self._run_cli(root, "--suite", "tools/does_not_exist")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Test suite directory does not exist", result.stderr)

    def test_self_parallel_module_detected_and_given_dedicated_inner_budget(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_standard.py",
            "import unittest\nclass S(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )
        self._write_module(
            root / "tools/ci/test_self_par.py",
            (
                "import os, unittest\n"
                "from pathlib import Path\n"
                "class SP(unittest.TestCase):\n"
                "    def test_env(self):\n"
                "        Path('sp.env').write_text(os.environ.get('LINKPOINT_HELPER_TEST_INNER_WORKERS', ''), encoding='utf-8')\n"
                "        self.assertTrue(True)\n"
            ),
        )
        modules = run_helper_tests.discover_test_modules(root, ("tools/ci",))
        by_name = {mod.file_path.name: mod for mod in modules}
        self.assertFalse(by_name["test_standard.py"].self_parallel)
        self.assertTrue(by_name["test_self_par.py"].self_parallel)

        results = run_helper_tests.run_all_modules(
            modules,
            repo_root=root,
            workers=2,
            inner_workers=1,
            self_parallel_inner_workers=4,
        )
        self.assertTrue(all(r.passed for r in results))
        self.assertEqual((root / "sp.env").read_text(encoding="utf-8"), "4")


if __name__ == "__main__":
    unittest.main()
