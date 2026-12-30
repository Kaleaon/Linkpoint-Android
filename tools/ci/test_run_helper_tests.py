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

    def test_verbose_child_reports_test_names_before_timeout(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_slow.py",
            (
                "import time, unittest\n"
                "class Slow(unittest.TestCase):\n"
                "    def test_waiting_guardrail(self):\n"
                "        time.sleep(5)\n"
            ),
        )
        self._write_module(
            root / "tools/opensim/test_ok.py",
            "import unittest\nclass Ok(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )

        result = self._run_cli(root, "--workers", "2", "--timeout", "1", "--verbose")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("TIMEOUT", result.stderr)
        self.assertIn("test_waiting_guardrail", result.stderr)
        self.assertIn("test_ok", result.stderr)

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
        self._write_module(root / "tools/ci/parallel_unittest.py", "# stub\n")
        self._write_module(
            root / "tools/ci/test_standard.py",
            "import unittest\nclass S(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )
        self._write_module(
            root / "tools/ci/test_self_par.py",
            (
                "import os, unittest\n"
                "from pathlib import Path\n"
                "import parallel_unittest\n"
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

    def test_ast_self_parallel_detection_ignores_comments_and_strings(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_plain.py",
            "import unittest\nclass P(unittest.TestCase):\n    def test_ok(self): self.assertTrue(True)\n",
        )
        self._write_module(
            root / "tools/ci/test_strings_only.py",
            (
                "import os, unittest\n"
                "# parallel_unittest\n"
                "# LINKPOINT_HELPER_TEST_INNER_WORKERS\n"
                "MARKER = 'parallel_unittest load_parallel_tests ParallelTestSuite'\n"
                "class StringsOnly(unittest.TestCase):\n"
                "    def test_ok(self):\n"
                "        _ = os.environ.get('LINKPOINT_HELPER_TEST_INNER_WORKERS', '')\n"
                "        self.assertTrue(True)\n"
            ),
        )
        self._write_module(
            root / "tools/ci/test_import_par.py",
            (
                "import unittest\n"
                "import parallel_unittest\n"
                "class ImportPar(unittest.TestCase):\n"
                "    def test_ok(self): self.assertTrue(True)\n"
            ),
        )
        self._write_module(
            root / "tools/ci/test_from_import_par.py",
            (
                "import unittest\n"
                "from parallel_unittest import load_parallel_tests\n"
                "class FromImportPar(unittest.TestCase):\n"
                "    def test_ok(self): self.assertTrue(True)\n"
            ),
        )
        self._write_module(
            root / "tools/ci/test_call_par.py",
            (
                "import unittest\n"
                "class CallPar(unittest.TestCase):\n"
                "    def test_ok(self): self.assertTrue(True)\n"
                "def load_tests(loader, tests, pattern):\n"
                "    return load_parallel_tests(loader, CallPar)\n"
            ),
        )
        modules = run_helper_tests.discover_test_modules(root, ("tools/ci",))
        by_name = {mod.file_path.name: mod for mod in modules}
        self.assertFalse(by_name["test_plain.py"].self_parallel)
        self.assertFalse(by_name["test_strings_only.py"].self_parallel)
        self.assertTrue(by_name["test_import_par.py"].self_parallel)
        self.assertTrue(by_name["test_from_import_par.py"].self_parallel)
        self.assertTrue(by_name["test_call_par.py"].self_parallel)

        repo_root = Path(__file__).resolve().parents[2]
        repo_modules = run_helper_tests.discover_test_modules(
            repo_root,
            run_helper_tests.DEFAULT_SUITES,
        )
        repo_by_rel = {mod.rel_path: mod for mod in repo_modules}
        self.assertFalse(
            repo_by_rel["tools/ci/test_run_helper_tests.py"].self_parallel,
            "Fixture strings in test_run_helper_tests.py must not trigger self_parallel=True",
        )
        self.assertTrue(repo_by_rel["tools/ci/test_check_repo_guardrails.py"].self_parallel)
        self.assertTrue(repo_by_rel["tools/ci/test_apply_main_ruleset.py"].self_parallel)

    def test_self_parallel_runs_concurrently_with_standard_modules(self) -> None:
        import threading
        import time
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        std_mod = run_helper_tests.DiscoveredModule(
            suite_dir=root / "tools/ci",
            file_path=root / "tools/ci/test_standard.py",
            rel_path="tools/ci/test_standard.py",
            size_bytes=200,
            self_parallel=False,
        )
        par_mod = run_helper_tests.DiscoveredModule(
            suite_dir=root / "tools/ci",
            file_path=root / "tools/ci/test_self_par.py",
            rel_path="tools/ci/test_self_par.py",
            size_bytes=150,
            self_parallel=True,
        )

        both_started = threading.Barrier(2, timeout=5.0)
        observed_overlap = False
        lock = threading.Lock()
        active_names: set[str] = set()
        recorded_inner: dict[str, int] = {}

        def fake_run_module(mod, *, repo_root, inner_workers, timeout_seconds, python_executable, verbose=False):
            nonlocal observed_overlap
            with lock:
                active_names.add(mod.rel_path)
                recorded_inner[mod.rel_path] = inner_workers
                if len(active_names) == 2:
                    observed_overlap = True
            both_started.wait()
            time.sleep(0.02)
            with lock:
                active_names.discard(mod.rel_path)
            return run_helper_tests.ModuleResult(
                module=mod,
                returncode=0,
                duration_seconds=0.02,
                tests_run=1,
                stdout="",
                stderr="Ran 1 test in 0.02s\n\nOK\n",
            )

        with mock.patch.object(run_helper_tests, "run_module", side_effect=fake_run_module):
            results = run_helper_tests.run_all_modules(
                [std_mod, par_mod],
                repo_root=root,
                workers=4,
                inner_workers=1,
                self_parallel_inner_workers=2,
            )

        self.assertTrue(all(r.passed for r in results))
        self.assertTrue(observed_overlap, "Expected self_parallel and standard modules to overlap concurrently")
        self.assertEqual(recorded_inner["tools/ci/test_standard.py"], 1)
        self.assertEqual(recorded_inner["tools/ci/test_self_par.py"], 2)

    def test_slot_budget_caps_concurrent_slots_across_mixed_modules(self) -> None:
        import threading
        import time
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        modules = [
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / f"tools/ci/test_par_{idx}.py",
                rel_path=f"tools/ci/test_par_{idx}.py",
                size_bytes=500 - idx,
                self_parallel=True,
            )
            for idx in range(2)
        ] + [
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / f"tools/ci/test_std_{idx}.py",
                rel_path=f"tools/ci/test_std_{idx}.py",
                size_bytes=200 - idx,
                self_parallel=False,
            )
            for idx in range(4)
        ]

        workers = 4
        self_parallel_inner = 2
        lock = threading.Lock()
        active_slots = 0
        peak_slots = 0

        def fake_run_module(mod, *, repo_root, inner_workers, timeout_seconds, python_executable, verbose=False):
            nonlocal active_slots, peak_slots
            cost = min(workers, self_parallel_inner) if mod.self_parallel else 1
            with lock:
                active_slots += cost
                peak_slots = max(peak_slots, active_slots)
            time.sleep(0.05)
            with lock:
                active_slots -= cost
            return run_helper_tests.ModuleResult(
                module=mod,
                returncode=0,
                duration_seconds=0.05,
                tests_run=1,
                stdout="",
                stderr="Ran 1 test in 0.05s\n\nOK\n",
            )

        with mock.patch.object(run_helper_tests, "run_module", side_effect=fake_run_module):
            results = run_helper_tests.run_all_modules(
                modules,
                repo_root=root,
                workers=workers,
                inner_workers=1,
                self_parallel_inner_workers=self_parallel_inner,
            )

        self.assertEqual(len(results), len(modules))
        self.assertTrue(all(r.passed for r in results))
        self.assertLessEqual(peak_slots, workers)
        self.assertEqual(peak_slots, workers)

    def test_prefer_full_pool_starts_largest_parallel_module_first_and_runs_all_once(self) -> None:
        from collections import Counter
        import threading
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        specs = (
            ("test_audit.py", 400, False),
            ("test_large_z.py", 300, True),
            ("test_large_a.py", 300, True),
            ("test_small.py", 100, False),
        )
        modules = [
            run_helper_tests.DiscoveredModule(root, root / name, name, size, parallel)
            for name, size, parallel in specs
        ]
        lock = threading.Lock()
        starts: list[tuple[str, int, float]] = []

        def fake_run_module(mod, *, repo_root, inner_workers, timeout_seconds, python_executable, verbose=False):
            with lock:
                starts.append((mod.rel_path, inner_workers, timeout_seconds))
            return run_helper_tests.ModuleResult(
                module=mod,
                returncode=0,
                duration_seconds=0.01,
                tests_run=1,
                stdout="",
                stderr="Ran 1 test in 0.01s\n\nOK\n",
            )

        with mock.patch.object(run_helper_tests, "run_module", side_effect=fake_run_module):
            results = run_helper_tests.run_all_modules(
                modules,
                repo_root=root,
                workers=4,
                inner_workers=1,
                self_parallel_inner_workers=3,
                prefer_full_pool_for_largest_self_parallel=True,
                timeout_seconds=600.0,
            )

        self.assertEqual(starts[0], ("test_large_a.py", 4, 600.0))
        self.assertEqual(Counter(name for name, _, _ in starts), Counter(m.rel_path for m in modules))
        self.assertEqual(
            {name: budget for name, budget, _ in starts},
            {
                "test_audit.py": 1,
                "test_large_z.py": 3,
                "test_large_a.py": 4,
                "test_small.py": 1,
            },
        )
        self.assertTrue(all(timeout == 600.0 for _, _, timeout in starts))
        self.assertEqual(len(results), len(modules))
        self.assertTrue(all(result.passed for result in results))

    def test_cli_largest_parallel_budget_and_explicit_override_execute_exact_test_ids(self) -> None:
        import os
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(root / "tools/ci/parallel_unittest.py", "# stub\n")
        specs = (
            ("large", 30, True),
            ("other", 10, True),
            ("plain1", 5, False),
            ("plain2", 5, False),
        )
        for name, padding, parallel in specs:
            self._write_module(
                root / f"tools/ci/test_{name}.py",
                "import os, unittest\n"
                "from pathlib import Path\n"
                + ("import parallel_unittest\n" if parallel else "")
                + "# padding\n" * padding
                + "class Fixture(unittest.TestCase):\n"
                "    def test_one(self):\n"
                f"        with Path('{name}.log').open('a', encoding='utf-8') as log:\n"
                "            _ = log.write(self.id() + ':' + os.environ['LINKPOINT_HELPER_TEST_INNER' + '_WORKERS'] + '\\n')\n"
                "    def test_two(self):\n"
                f"        with Path('{name}.log').open('a', encoding='utf-8') as log:\n"
                "            _ = log.write(self.id() + ':' + os.environ['LINKPOINT_HELPER_TEST_INNER' + '_WORKERS'] + '\\n')\n",
            )

        for override in ("default", "argument", "environment"):
            with self.subTest(override=override), mock.patch.dict(os.environ):
                os.environ.pop(run_helper_tests.INNER_WORKERS_ENV_VAR, None)
                args = ("--suite", "tools/ci", "--workers", "4")
                if override == "argument":
                    args += ("--inner-workers", "2")
                elif override == "environment":
                    os.environ[run_helper_tests.INNER_WORKERS_ENV_VAR] = "2"
                for name, _, _ in specs:
                    (root / f"{name}.log").unlink(missing_ok=True)
                result = self._run_cli(root, *args)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("Ran 8 tests across 4 modules", result.stdout)
                standard_budget = max(1, (os.cpu_count() or 4) // 4)
                for name, _, parallel in specs:
                    log = root / f"{name}.log"
                    if override != "default":
                        budget = 2
                    elif name == "large":
                        budget = 4
                    elif parallel:
                        budget = 3
                    else:
                        budget = standard_budget
                    self.assertEqual(
                        sorted(log.read_text(encoding="utf-8").splitlines()),
                        [
                            f"test_{name}.Fixture.test_one:{budget}",
                            f"test_{name}.Fixture.test_two:{budget}",
                        ],
                    )

    def test_full_pool_module_timeout_propagates_and_remaining_module_runs(self) -> None:
        import os
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(root / "tools/ci/parallel_unittest.py", "# stub\n")
        self._write_module(
            root / "tools/ci/test_slow.py",
            "import time, unittest\n"
            "import parallel_unittest\n"
            "class Slow(unittest.TestCase):\n"
            "    def test_sleep(self):\n"
            "        time.sleep(5)\n",
        )
        self._write_module(
            root / "tools/ci/test_ok.py",
            "import unittest\n"
            "class Ok(unittest.TestCase):\n"
            "    def test_ok(self): self.assertTrue(True)\n",
        )
        with mock.patch.dict(os.environ):
            os.environ.pop(run_helper_tests.INNER_WORKERS_ENV_VAR, None)
            result = self._run_cli(root, "--suite", "tools/ci", "--workers", "2", "--timeout", "2", "--verbose")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("[TIMEOUT] tools/ci/test_slow.py", result.stderr)
        self.assertIn("[PASS] tools/ci/test_ok.py (1 tests", result.stdout)
        self.assertIn("1 passed, 1 failed", result.stderr)

    def test_forwards_workflow_commands_with_mixed_self_parallel_and_standard_modules(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(root / "tools/ci/parallel_unittest.py", "# stub\n")
        self._write_module(
            root / "tools/ci/test_par_leak.py",
            (
                "import os, sys, unittest\n"
                "import parallel_unittest\n"
                "class ParLeak(unittest.TestCase):\n"
                "    def test_emit(self):\n"
                "        print('::notice::self-parallel stdout command')\n"
                "        print('::error::self-parallel stderr command', file=sys.stderr)\n"
                "        self.assertTrue(True)\n"
            ),
        )
        self._write_module(
            root / "tools/opensim/test_std_leak.py",
            (
                "import unittest\n"
                "class StdLeak(unittest.TestCase):\n"
                "    def test_emit(self):\n"
                "        print('::warning::standard stdout command')\n"
                "        self.assertTrue(True)\n"
            ),
        )

        result = self._run_cli(root, "--workers", "4")
        self.assertEqual(result.returncode, 0)
        self.assertIn("::notice::self-parallel stdout command", result.stdout)
        self.assertIn("::warning::standard stdout command", result.stdout)
        self.assertIn("::error::self-parallel stderr command", result.stderr)

    def test_verbose_forwards_v_to_unittest_and_prints_pass_timings(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_verbose_case.py",
            (
                "import unittest\n"
                "class VerboseSampleTest(unittest.TestCase):\n"
                "    def test_first_case(self):\n"
                "        self.assertTrue(True)\n"
                "    def test_second_case(self):\n"
                "        self.assertEqual(2 + 2, 4)\n"
            ),
        )

        verbose_result = self._run_cli(root, "--suite", "tools/ci", "--workers", "1", "--verbose")
        self.assertEqual(
            verbose_result.returncode,
            0,
            msg=f"stdout:\n{verbose_result.stdout}\nstderr:\n{verbose_result.stderr}",
        )
        self.assertIn("[PASS] tools/ci/test_verbose_case.py (2 tests,", verbose_result.stdout)
        self.assertIn("test_first_case", verbose_result.stderr)
        self.assertIn("test_second_case", verbose_result.stderr)
        self.assertIn("... ok", verbose_result.stderr)

        quiet_result = self._run_cli(root, "--suite", "tools/ci", "--workers", "1")
        self.assertEqual(
            quiet_result.returncode,
            0,
            msg=f"stdout:\n{quiet_result.stdout}\nstderr:\n{quiet_result.stderr}",
        )
        self.assertNotIn("[PASS]", quiet_result.stdout)
        self.assertNotIn("test_first_case", quiet_result.stderr)
        self.assertNotIn("test_second_case", quiet_result.stderr)

    def test_run_module_appends_verbose_flag_once(self) -> None:
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        module = run_helper_tests.DiscoveredModule(
            suite_dir=root / "tools/ci",
            file_path=root / "tools/ci/test_sample.py",
            rel_path="tools/ci/test_sample.py",
            size_bytes=100,
        )
        completed = subprocess.CompletedProcess(
            args=[],
            returncode=0,
            stdout="",
            stderr="Ran 1 test in 0.01s\n\nOK\n",
        )

        with mock.patch.object(
            run_helper_tests.subprocess, "run", return_value=completed
        ) as mock_run:
            result = run_helper_tests.run_module(
                module,
                repo_root=root,
                inner_workers=2,
                verbose=True,
            )
            self.assertTrue(result.passed)
            verbose_cmd = mock_run.call_args.args[0]
            self.assertEqual(verbose_cmd.count("-v"), 1)

            mock_run.reset_mock()
            quiet_result = run_helper_tests.run_module(
                module,
                repo_root=root,
                inner_workers=2,
                verbose=False,
            )
            self.assertTrue(quiet_result.passed)
            quiet_cmd = mock_run.call_args.args[0]
            self.assertNotIn("-v", quiet_cmd)

    def test_sharded_runs_partition_all_tests_disjointly_and_completely(self) -> None:
        import re
        import shutil

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        (root / "tools/ci").mkdir(parents=True, exist_ok=True)
        shutil.copy2(
            Path(__file__).resolve().parent / "parallel_unittest.py",
            root / "tools/ci/parallel_unittest.py",
        )

        # 1) Large self-parallel single-class module (simulates test_check_repo_guardrails.py)
        par_methods = "\n".join(
            f"    def test_guard_{i:02d}(self):\n"
            f"        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
            f"            f.write(self.id() + '\\n')\n"
            f"        self.assertTrue(self._setup_ran)\n"
            for i in range(11)
        )
        self._write_module(
            root / "tools/ci/test_big_parallel.py",
            (
                "from pathlib import Path\n"
                "import unittest\n"
                "import parallel_unittest\n"
                "class BigParallelTest(unittest.TestCase):\n"
                "    _setup_ran = False\n"
                "    @classmethod\n"
                "    def setUpClass(cls):\n"
                "        cls._setup_ran = True\n"
                f"{par_methods}\n"
                "def load_tests(loader, tests, pattern):\n"
                "    del tests, pattern\n"
                "    return parallel_unittest.load_parallel_tests(loader, BigParallelTest)\n"
            ),
        )

        # 2) Large multi-class non-parallel module (simulates test_audit_open_prs.py)
        multi_classes = []
        for cls_idx in range(4):
            methods = "\n".join(
                f"    def test_case_{m:02d}(self):\n"
                f"        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
                f"            f.write(self.id() + '\\n')\n"
                f"        self.assertTrue(True)\n"
                for m in range(13)
            )
            multi_classes.append(f"class MultiClass{cls_idx}(unittest.TestCase):\n{methods}\n")
        self._write_module(
            root / "tools/ci/test_big_multiclass.py",
            "from pathlib import Path\nimport unittest\n" + "\n".join(multi_classes),
        )

        # 3) Several small whole modules across both suites
        for idx in range(5):
            suite = "tools/ci" if idx % 2 == 0 else "tools/opensim"
            self._write_module(
                root / f"{suite}/test_small_{idx}.py",
                (
                    "from pathlib import Path\n"
                    "import unittest\n"
                    f"class Small{idx}(unittest.TestCase):\n"
                    "    def test_a(self):\n"
                    "        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
                    "            f.write(self.id() + '\\n')\n"
                    "    def test_b(self):\n"
                    "        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
                    "            f.write(self.id() + '\\n')\n"
                ),
            )

        log_path = root / "executed.log"
        unsharded = self._run_cli(root, "--workers", "2")
        self.assertEqual(unsharded.returncode, 0, msg=unsharded.stderr)
        unsharded_ids = sorted(log_path.read_text(encoding="utf-8").splitlines())
        expected_total = 11 + (4 * 13) + (5 * 2)
        self.assertEqual(len(unsharded_ids), expected_total)
        self.assertEqual(len(set(unsharded_ids)), expected_total)
        self.assertIn(f"Ran {expected_total} tests across 7 modules", unsharded.stdout)

        summary_re = re.compile(r"Ran (\d+) tests across (\d+) modules \(shard (\d+)/(\d+)\)")
        for shard_count in (3, 4):
            with self.subTest(shard_count=shard_count):
                sharded_ids: list[str] = []
                sharded_reported_total = 0
                for shard_index in range(shard_count):
                    log_path.unlink(missing_ok=True)
                    res = self._run_cli(
                        root,
                        "--workers",
                        "2",
                        "--shard-index",
                        str(shard_index),
                        "--shard-count",
                        str(shard_count),
                        "--verbose",
                    )
                    self.assertEqual(
                        res.returncode,
                        0,
                        msg=f"shard {shard_index}/{shard_count} failed:\nstdout:\n{res.stdout}\nstderr:\n{res.stderr}",
                    )
                    match = summary_re.search(res.stdout)
                    self.assertIsNotNone(match, msg=res.stdout)
                    assert match is not None
                    self.assertEqual(int(match.group(3)), shard_index + 1)
                    self.assertEqual(int(match.group(4)), shard_count)
                    shard_ids = log_path.read_text(encoding="utf-8").splitlines()
                    self.assertEqual(int(match.group(1)), len(shard_ids))
                    self.assertGreater(len(shard_ids), 0, f"shard {shard_index}/{shard_count} was empty")
                    sharded_reported_total += int(match.group(1))
                    sharded_ids.extend(shard_ids)

                self.assertEqual(sharded_reported_total, expected_total)
                self.assertEqual(len(sharded_ids), expected_total)
                self.assertEqual(len(set(sharded_ids)), expected_total)
                self.assertEqual(sorted(sharded_ids), unsharded_ids)

    def test_shard_validation_and_empty_shard_handling(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self._write_module(
            root / "tools/ci/test_only.py",
            "import unittest\nclass Only(unittest.TestCase):\n    def test_one(self): self.assertTrue(True)\n",
        )

        for bad_args in (
            ("--shard-count", "0"),
            ("--shard-count", "-1"),
            ("--shard-index", "-1", "--shard-count", "2"),
            ("--shard-index", "2", "--shard-count", "2"),
            ("--shard-index", "1"),
        ):
            with self.subTest(bad_args=bad_args):
                res = self._run_cli(root, "--suite", "tools/ci", *bad_args)
                self.assertEqual(res.returncode, 2, msg=res.stderr)

        # Shard 2 of 3 when there is only 1 small module should cleanly run 0 tests and exit 0.
        empty_shard = self._run_cli(
            root,
            "--suite",
            "tools/ci",
            "--shard-index",
            "2",
            "--shard-count",
            "3",
        )
        self.assertEqual(empty_shard.returncode, 0, msg=empty_shard.stderr)
        self.assertIn("Ran 0 tests across 0 modules (shard 3/3)", empty_shard.stdout)

    def test_sliced_module_failure_fails_its_shard(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        methods = "\n".join(
            f"    def test_m_{i:02d}(self):\n"
            + ("        self.fail('sliced-boom')\n" if i == 7 else "        self.assertTrue(True)\n")
            for i in range(52)
        )
        self._write_module(
            root / "tools/ci/test_sliced_fail.py",
            f"import unittest\nclass SlicedFail(unittest.TestCase):\n{methods}\n",
        )

        exit_codes: list[int] = []
        stderrs: list[str] = []
        for idx in range(4):
            res = self._run_cli(
                root,
                "--suite",
                "tools/ci",
                "--workers",
                "1",
                "--shard-index",
                str(idx),
                "--shard-count",
                "4",
            )
            exit_codes.append(res.returncode)
            stderrs.append(res.stderr)

        self.assertEqual(exit_codes.count(0), 3)
        self.assertEqual(exit_codes.count(1), 1)
        self.assertTrue(any("sliced-boom" in err for err in stderrs))

    def test_assign_cases_to_slices_uses_deterministic_lpt_and_fallback_weights(self) -> None:
        class SyntheticCase(unittest.TestCase):
            def runTest(self) -> None:
                pass

        for idx in range(18):
            setattr(SyntheticCase, f"test_case_{idx:02d}", lambda self: None)

        cases = [SyntheticCase(f"test_case_{idx:02d}") for idx in range(18)]
        # Make indices 0, 4, 8, 12 heavy — alphabetical rank % 4 would put ALL four in slice 0!
        case_timings: dict[str, float] = {}
        heavy_ids: set[str] = set()
        for idx, case in enumerate(cases[:16]):
            if idx in (0, 4, 8, 12):
                case_timings[case.id()] = 10.0 - (idx * 0.25)
                heavy_ids.add(case.id())
            else:
                case_timings[case.id()] = 0.5
        # Leave cases[16] and cases[17] unlisted to verify deterministic median fallback weight.

        buckets, loads = run_helper_tests.assign_cases_to_slices(
            cases,
            slice_count=4,
            case_timings=case_timings,
        )
        self.assertEqual(len(buckets), 4)
        self.assertEqual(len(loads), 4)

        # Each bucket must receive exactly one of the four heavy test cases.
        for bucket in buckets:
            bucket_heavy = {case.id() for case in bucket} & heavy_ids
            self.assertEqual(len(bucket_heavy), 1, f"Expected 1 heavy test per bucket, got {bucket_heavy}")

        # Union across buckets is a disjoint, complete partition of all 18 cases.
        all_assigned = [case.id() for bucket in buckets for case in bucket]
        self.assertEqual(len(all_assigned), len(cases))
        self.assertEqual(sorted(all_assigned), sorted(case.id() for case in cases))
        self.assertLessEqual(max(loads) / min(loads), 1.15)

        # Deterministic: repeated calls produce identical bucket assignments.
        buckets_again, loads_again = run_helper_tests.assign_cases_to_slices(
            cases,
            slice_count=4,
            case_timings=case_timings,
        )
        self.assertEqual(
            [[c.id() for c in b] for b in buckets],
            [[c.id() for c in b] for b in buckets_again],
        )
        self.assertEqual(loads, loads_again)

        # Fallback weight equals median of positive known timings (0.5).
        self.assertAlmostEqual(run_helper_tests.compute_fallback_case_weight(case_timings), 0.5)
        self.assertEqual(
            run_helper_tests.compute_fallback_case_weight(None),
            run_helper_tests.DEFAULT_FALLBACK_CASE_SECONDS,
        )

    def test_partition_modules_for_shard_weights_modules_and_slices_from_manifest(self) -> None:
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        modules = [
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / "tools/ci/test_guardrails.py",
                rel_path="tools/ci/test_guardrails.py",
                size_bytes=400_000,
                self_parallel=True,
                test_method_count=60,
            ),
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / "tools/ci/test_audit.py",
                rel_path="tools/ci/test_audit.py",
                size_bytes=450_000,
                self_parallel=False,
                test_method_count=60,
            ),
            # Small file size but slow runtime
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / "tools/ci/test_slow_small_a.py",
                rel_path="tools/ci/test_slow_small_a.py",
                size_bytes=2_000,
                self_parallel=False,
                test_method_count=10,
            ),
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / "tools/ci/test_slow_small_b.py",
                rel_path="tools/ci/test_slow_small_b.py",
                size_bytes=2_000,
                self_parallel=False,
                test_method_count=10,
            ),
            # Large file size but tiny runtime
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / "tools/ci/test_fast_big_a.py",
                rel_path="tools/ci/test_fast_big_a.py",
                size_bytes=90_000,
                self_parallel=False,
                test_method_count=10,
            ),
            run_helper_tests.DiscoveredModule(
                suite_dir=root / "tools/ci",
                file_path=root / "tools/ci/test_fast_big_b.py",
                rel_path="tools/ci/test_fast_big_b.py",
                size_bytes=90_000,
                self_parallel=False,
                test_method_count=10,
            ),
        ]
        manifest = run_helper_tests.TimingManifest(
            module_timings_seconds={
                "tools/ci/test_guardrails.py": 80.0,
                "tools/ci/test_audit.py": 40.0,
                "tools/ci/test_slow_small_a.py": 30.0,
                "tools/ci/test_slow_small_b.py": 30.0,
                "tools/ci/test_fast_big_a.py": 1.0,
                "tools/ci/test_fast_big_b.py": 1.0,
            },
            test_case_timings_seconds={
                "tools/ci/test_guardrails.py": {
                    f"test_guardrails.G.test_{i:02d}": 5.0 if i < 4 else 1.0 for i in range(12)
                },
                "tools/ci/test_audit.py": {
                    f"test_audit.A.test_{i:02d}": 4.0 if i < 4 else 1.0 for i in range(12)
                },
            },
        )

        shard_parts = [
            run_helper_tests.partition_modules_for_shard(
                modules,
                shard_index=idx,
                shard_count=4,
                timing_manifest=manifest,
            )
            for idx in range(4)
        ]

        # Both slow small modules must land on distinct shards (not stacked together).
        slow_a_shards = [
            idx for idx, part in enumerate(shard_parts)
            if any(m.rel_path == "tools/ci/test_slow_small_a.py" for m in part)
        ]
        slow_b_shards = [
            idx for idx, part in enumerate(shard_parts)
            if any(m.rel_path == "tools/ci/test_slow_small_b.py" for m in part)
        ]
        self.assertEqual(len(slow_a_shards), 1)
        self.assertEqual(len(slow_b_shards), 1)
        self.assertNotEqual(slow_a_shards[0], slow_b_shards[0])

        # Every split module has slices 0..3 assigned disjointly across the 4 shards.
        for split_rel in ("tools/ci/test_guardrails.py", "tools/ci/test_audit.py"):
            seen_slices = sorted(
                m.slice_index
                for part in shard_parts
                for m in part
                if m.rel_path == split_rel
            )
            self.assertEqual(seen_slices, [0, 1, 2, 3])

        # Every selected module has estimated_seconds populated and is sorted descending.
        for part in shard_parts:
            ests = [m.estimated_seconds for m in part]
            self.assertTrue(all(est is not None and est > 0.0 for est in ests))
            self.assertEqual(ests, sorted(ests, reverse=True))

    def test_sharded_cli_with_full_partial_and_missing_manifest_preserves_disjoint_coverage(self) -> None:
        import json
        import shutil

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        (root / "tools/ci").mkdir(parents=True, exist_ok=True)
        shutil.copy2(
            Path(__file__).resolve().parent / "parallel_unittest.py",
            root / "tools/ci/parallel_unittest.py",
        )

        # Self-parallel module (12 tests) + standard split module (52 tests) + 2 whole modules
        par_methods = "\n".join(
            f"    def test_p_{i:02d}(self):\n"
            f"        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
            f"            f.write(self.id() + '\\n')\n"
            for i in range(12)
        )
        self._write_module(
            root / "tools/ci/test_par_suite.py",
            (
                "from pathlib import Path\n"
                "import unittest\n"
                "import parallel_unittest\n"
                "class ParSuite(unittest.TestCase):\n"
                f"{par_methods}\n"
                "def load_tests(loader, tests, pattern):\n"
                "    del tests, pattern\n"
                "    return parallel_unittest.load_parallel_tests(loader, ParSuite)\n"
            ),
        )
        std_methods = "\n".join(
            f"    def test_s_{i:02d}(self):\n"
            f"        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
            f"            f.write(self.id() + '\\n')\n"
            for i in range(52)
        )
        self._write_module(
            root / "tools/ci/test_std_suite.py",
            f"from pathlib import Path\nimport unittest\nclass StdSuite(unittest.TestCase):\n{std_methods}\n",
        )
        for name in ("test_whole_a.py", "test_whole_b.py"):
            self._write_module(
                root / f"tools/ci/{name}",
                (
                    "from pathlib import Path\n"
                    "import unittest\n"
                    "class Whole(unittest.TestCase):\n"
                    "    def test_one(self):\n"
                    "        with Path('executed.log').open('a', encoding='utf-8') as f:\n"
                    "            f.write(self.id() + '\\n')\n"
                ),
            )

        log_path = root / "executed.log"
        unsharded = self._run_cli(root, "--suite", "tools/ci", "--workers", "2")
        self.assertEqual(unsharded.returncode, 0, msg=unsharded.stderr)
        expected_ids = sorted(log_path.read_text(encoding="utf-8").splitlines())
        self.assertEqual(len(expected_ids), 12 + 52 + 2)

        full_manifest = root / "tools/ci/full_timings.json"
        run_helper_tests.write_timing_manifest(
            full_manifest,
            module_timings={
                "tools/ci/test_par_suite.py": 40.0,
                "tools/ci/test_std_suite.py": 20.0,
                "tools/ci/test_whole_a.py": 5.0,
                "tools/ci/test_whole_b.py": 3.0,
            },
            test_case_timings={
                "tools/ci/test_par_suite.py": {
                    f"test_par_suite.ParSuite.test_p_{i:02d}": 10.0 if i % 4 == 0 else 0.5
                    for i in range(12)
                },
                "tools/ci/test_std_suite.py": {
                    f"test_std_suite.StdSuite.test_s_{i:02d}": 5.0 if i % 4 == 0 else 0.1
                    for i in range(52)
                },
            },
        )
        partial_manifest = root / "tools/ci/partial_timings.json"
        partial_doc = json.loads(full_manifest.read_text(encoding="utf-8"))
        # Drop several test IDs and one whole module to simulate newly added tests.
        for drop_idx in range(0, 12, 3):
            partial_doc["testCaseTimingsSeconds"]["tools/ci/test_par_suite.py"].pop(
                f"test_par_suite.ParSuite.test_p_{drop_idx:02d}", None
            )
        partial_doc["moduleTimingsSeconds"].pop("tools/ci/test_whole_b.py", None)
        partial_manifest.write_text(json.dumps(partial_doc, indent=2) + "\n", encoding="utf-8")

        missing_manifest = root / "tools/ci/does_not_exist.json"

        for label, manifest_arg in (
            ("full", str(full_manifest)),
            ("partial", str(partial_manifest)),
            ("missing", str(missing_manifest)),
        ):
            with self.subTest(manifest=label):
                collected: list[str] = []
                for shard_idx in range(4):
                    log_path.unlink(missing_ok=True)
                    res = self._run_cli(
                        root,
                        "--suite",
                        "tools/ci",
                        "--workers",
                        "2",
                        "--shard-index",
                        str(shard_idx),
                        "--shard-count",
                        "4",
                        "--timings-manifest",
                        manifest_arg,
                    )
                    self.assertEqual(res.returncode, 0, msg=f"{label} shard {shard_idx}: {res.stderr}")
                    collected.extend(log_path.read_text(encoding="utf-8").splitlines())
                self.assertEqual(len(collected), len(expected_ids))
                self.assertEqual(len(set(collected)), len(expected_ids))
                self.assertEqual(sorted(collected), expected_ids)

    def test_sharded_run_overlaps_self_parallel_and_standard_slices_without_oversubscribing(self) -> None:
        import threading
        import time
        from unittest import mock

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        par_slice = run_helper_tests.DiscoveredModule(
            suite_dir=root / "tools/ci",
            file_path=root / "tools/ci/test_check_repo_guardrails.py",
            rel_path="tools/ci/test_check_repo_guardrails.py",
            size_bytes=110_000,
            self_parallel=True,
            test_method_count=200,
            slice_index=0,
            slice_count=4,
            estimated_seconds=120.0,
        )
        std_slice = run_helper_tests.DiscoveredModule(
            suite_dir=root / "tools/ci",
            file_path=root / "tools/ci/test_audit_open_prs.py",
            rel_path="tools/ci/test_audit_open_prs.py",
            size_bytes=120_000,
            self_parallel=False,
            test_method_count=180,
            slice_index=0,
            slice_count=4,
            estimated_seconds=40.0,
        )
        small_mod = run_helper_tests.DiscoveredModule(
            suite_dir=root / "tools/ci",
            file_path=root / "tools/ci/test_small.py",
            rel_path="tools/ci/test_small.py",
            size_bytes=5_000,
            self_parallel=False,
            test_method_count=10,
            slice_index=None,
            slice_count=1,
            estimated_seconds=2.0,
        )

        workers = 4
        self_parallel_inner = 3
        barrier = threading.Barrier(2, timeout=5.0)
        lock = threading.Lock()
        active_slots = 0
        peak_slots = 0
        observed_overlap = False
        active_names: set[str] = set()
        recorded_budgets: dict[str, int] = {}

        def fake_run_module(mod, *, repo_root, inner_workers, timeout_seconds, python_executable, verbose=False):
            nonlocal active_slots, peak_slots, observed_overlap
            slot_cost = min(workers, inner_workers) if mod.self_parallel else 1
            with lock:
                active_slots += slot_cost
                peak_slots = max(peak_slots, active_slots)
                active_names.add(mod.rel_path)
                recorded_budgets[mod.rel_path] = inner_workers
                if {
                    "tools/ci/test_check_repo_guardrails.py",
                    "tools/ci/test_audit_open_prs.py",
                }.issubset(active_names):
                    observed_overlap = True
            if mod.rel_path in (
                "tools/ci/test_check_repo_guardrails.py",
                "tools/ci/test_audit_open_prs.py",
            ):
                barrier.wait()
            time.sleep(0.02)
            with lock:
                active_slots -= slot_cost
                active_names.discard(mod.rel_path)
            return run_helper_tests.ModuleResult(
                module=mod,
                returncode=0,
                duration_seconds=0.02,
                tests_run=1,
                stdout="",
                stderr="Ran 1 test in 0.02s\n\nOK\n",
            )

        with mock.patch.object(run_helper_tests, "run_module", side_effect=fake_run_module):
            results = run_helper_tests.run_all_modules(
                [par_slice, std_slice, small_mod],
                repo_root=root,
                workers=workers,
                inner_workers=1,
                self_parallel_inner_workers=self_parallel_inner,
                prefer_full_pool_for_largest_self_parallel=True,
            )

        self.assertEqual(len(results), 3)
        self.assertTrue(all(r.passed for r in results))
        self.assertTrue(
            observed_overlap,
            "Expected sliced self_parallel guardrails module and standard PR-audit slice to overlap concurrently",
        )
        self.assertEqual(recorded_budgets["tools/ci/test_check_repo_guardrails.py"], 3)
        self.assertEqual(recorded_budgets["tools/ci/test_audit_open_prs.py"], 1)
        self.assertEqual(recorded_budgets["tools/ci/test_small.py"], 1)
        self.assertLessEqual(peak_slots, workers)
        self.assertEqual(peak_slots, workers)

    def test_write_timings_manifest_cli_exports_deterministic_sorted_json(self) -> None:
        import json
        import shutil

        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        (root / "tools/ci").mkdir(parents=True, exist_ok=True)
        shutil.copy2(
            Path(__file__).resolve().parent / "parallel_unittest.py",
            root / "tools/ci/parallel_unittest.py",
        )
        self._write_module(
            root / "tools/ci/test_z_std.py",
            (
                "import unittest\n"
                "class ZStd(unittest.TestCase):\n"
                "    def test_b(self): self.assertTrue(True)\n"
                "    def test_a(self): self.assertTrue(True)\n"
            ),
        )
        self._write_module(
            root / "tools/ci/test_a_par.py",
            (
                "import unittest\n"
                "import parallel_unittest\n"
                "class APar(unittest.TestCase):\n"
                "    def test_two(self): self.assertTrue(True)\n"
                "    def test_one(self): self.assertTrue(True)\n"
                "def load_tests(loader, tests, pattern):\n"
                "    del tests, pattern\n"
                "    return parallel_unittest.load_parallel_tests(loader, APar)\n"
            ),
        )

        out_path = root / "tools/ci/exported_timings.json"
        res = self._run_cli(
            root,
            "--suite",
            "tools/ci",
            "--workers",
            "2",
            "--write-timings-manifest",
            str(out_path),
        )
        self.assertEqual(res.returncode, 0, msg=res.stderr)
        self.assertTrue(out_path.is_file())

        doc = json.loads(out_path.read_text(encoding="utf-8"))
        self.assertEqual(doc["schemaVersion"], run_helper_tests.TIMINGS_MANIFEST_SCHEMA_VERSION)
        self.assertEqual(doc["moduleCount"], 2)
        self.assertEqual(doc["testCaseCount"], 4)
        mod_keys = list(doc["moduleTimingsSeconds"].keys())
        self.assertEqual(mod_keys, ["tools/ci/test_a_par.py", "tools/ci/test_z_std.py"])
        case_mod_keys = list(doc["testCaseTimingsSeconds"].keys())
        self.assertEqual(case_mod_keys, ["tools/ci/test_a_par.py", "tools/ci/test_z_std.py"])
        self.assertEqual(
            list(doc["testCaseTimingsSeconds"]["tools/ci/test_a_par.py"].keys()),
            ["test_a_par.APar.test_one", "test_a_par.APar.test_two"],
        )
        self.assertEqual(
            list(doc["testCaseTimingsSeconds"]["tools/ci/test_z_std.py"].keys()),
            ["test_z_std.ZStd.test_a", "test_z_std.ZStd.test_b"],
        )

        loaded = run_helper_tests.load_timing_manifest(out_path)
        self.assertIsNotNone(loaded)
        assert loaded is not None
        self.assertEqual(sorted(loaded.module_timings_seconds.keys()), mod_keys)

    def test_committed_helper_test_shard_timings_manifest_balances_heavy_suites(self) -> None:
        import json

        repo_root = Path(__file__).resolve().parents[2]
        manifest_path = repo_root / run_helper_tests.DEFAULT_TIMINGS_MANIFEST_REL
        self.assertTrue(
            manifest_path.is_file(),
            f"Expected committed timing manifest at {manifest_path}",
        )
        doc = json.loads(manifest_path.read_text(encoding="utf-8"))
        self.assertEqual(doc.get("schemaVersion"), run_helper_tests.TIMINGS_MANIFEST_SCHEMA_VERSION)
        mod_keys = list(doc["moduleTimingsSeconds"].keys())
        self.assertEqual(mod_keys, sorted(mod_keys))
        case_mod_keys = list(doc["testCaseTimingsSeconds"].keys())
        self.assertEqual(case_mod_keys, sorted(case_mod_keys))

        manifest = run_helper_tests.load_timing_manifest(manifest_path)
        self.assertIsNotNone(manifest)
        assert manifest is not None

        for target in (
            "tools/ci/test_check_repo_guardrails.py",
            "tools/ci/test_audit_open_prs.py",
        ):
            self.assertIn(target, manifest.test_case_timings_seconds)
            loads = run_helper_tests.predict_slice_loads(
                manifest.test_case_timings_seconds[target],
                slice_count=4,
            )
            self.assertGreater(min(loads), 0.0)
            ratio = max(loads) / min(loads)
            self.assertLessEqual(
                ratio,
                1.15,
                f"Expected predicted 4-shard LPT balance <= 1.15x for {target}, got {ratio:.3f}x ({loads})",
            )


if __name__ == "__main__":
    unittest.main()
