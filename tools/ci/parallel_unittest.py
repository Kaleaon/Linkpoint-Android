#!/usr/bin/env python3
"""Shared thread-safe parallel unittest suite helper for isolated CI test modules."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
import os
import threading
import unittest

INNER_WORKERS_ENV_VAR = "LINKPOINT_HELPER_TEST_INNER_WORKERS"


class SynchronizedTestResult:
    """Thread-safe proxy around a unittest.TestResult."""

    _LOCKED_METHODS = frozenset(
        {
            "startTest",
            "stopTest",
            "addSuccess",
            "addError",
            "addFailure",
            "addSkip",
            "addExpectedFailure",
            "addUnexpectedSuccess",
            "addSubTest",
        }
    )

    def __init__(self, result: unittest.TestResult, lock: threading.RLock) -> None:
        self._result = result
        self._lock = lock

    def __getattr__(self, name: str):
        attr = getattr(self._result, name)
        if name in self._LOCKED_METHODS and callable(attr):
            def _wrapped(*args, **kwargs):
                with self._lock:
                    return attr(*args, **kwargs)
            return _wrapped
        return attr


def resolve_parallel_test_workers(case_count: int) -> int:
    default_workers = min(os.cpu_count() or 4, 8)
    raw = os.environ.get(INNER_WORKERS_ENV_VAR, "").strip()
    if raw:
        try:
            parsed = int(raw)
        except ValueError:
            parsed = default_workers
        else:
            if parsed < 1:
                parsed = 1
    else:
        parsed = default_workers
    return max(1, min(parsed, case_count))


class ParallelTestSuite(unittest.TestSuite):
    """Run independent TestCase methods of a single TestCase class concurrently."""

    def run(self, result: unittest.TestResult, debug: bool = False) -> unittest.TestResult:
        cases = list(self)
        if debug or len(cases) <= 1:
            return super().run(result, debug=debug)

        test_cls = type(cases[0])
        if not all(type(case) is test_cls for case in cases):
            return super().run(result, debug=debug)

        try:
            test_cls.setUpClass()
        except Exception as exc:
            self._addClassOrModuleLevelException(result, exc, f"setUpClass ({test_cls.__qualname__})")
            return result

        lock = threading.RLock()
        sync_result = SynchronizedTestResult(result, lock)
        max_workers = resolve_parallel_test_workers(len(cases))
        try:
            if max_workers <= 1:
                for case in cases:
                    case.run(sync_result)
            else:
                with ThreadPoolExecutor(max_workers=max_workers) as executor:
                    futures = [executor.submit(case.run, sync_result) for case in cases]
                    for future in futures:
                        future.result()
        finally:
            test_cls.tearDownClass()
        return result


def load_parallel_tests(
    loader: unittest.TestLoader,
    *test_case_classes: type[unittest.TestCase],
) -> unittest.TestSuite:
    """Load one or more TestCase classes into ParallelTestSuite instances."""
    if len(test_case_classes) == 1:
        return ParallelTestSuite(loader.loadTestsFromTestCase(test_case_classes[0]))
    return unittest.TestSuite(
        ParallelTestSuite(loader.loadTestsFromTestCase(cls))
        for cls in test_case_classes
    )
