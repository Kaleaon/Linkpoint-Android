"""Unit tests for tools/ci/check_polling_guardrail_coverage.py."""

from __future__ import annotations

from pathlib import Path
import tempfile
import unittest

import check_polling_guardrail_coverage as checker


REPO_ROOT = Path(__file__).resolve().parents[2]


def _write_file(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


class CheckPollingGuardrailCoverageTest(unittest.TestCase):
    def _create_minimal_repo(self, root: Path) -> None:
        _write_file(root / "tools/ci/wall_clock_polling_baseline.txt", "# baseline\n")
        _write_file(root / "tools/ci/real_dispatcher_test_baseline.txt", "# baseline\n")
        _write_file(
            root / "core/src/test/kotlin/app/linkpoint/core/NoWallClockPollingGuardrailTest.kt",
            """package app.linkpoint.core

import org.junit.Test

class NoWallClockPollingGuardrailTest {
    @Test
    fun coreGuardrail() {
        WallClockPollingScanner.verifyModuleAgainstBaseline(moduleName = "core")
        WallClockPollingScanner.verifyRealDispatcherBaseline(moduleName = "core")
    }
}
""",
        )

    def test_real_repository_passes(self) -> None:
        errors = checker.check_polling_guardrail_coverage(REPO_ROOT)
        self.assertEqual(errors, [])

    def test_fails_when_new_module_lacks_guardrail_test(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write_file(
                root / "new-module/src/test/kotlin/app/linkpoint/newmod/SampleTest.kt",
                "package app.linkpoint.newmod\nclass SampleTest\n",
            )
            errors = checker.check_polling_guardrail_coverage(root)
            self.assertEqual(len(errors), 2)
            self.assertTrue(
                any("new-module" in err and "verifyModuleAgainstBaseline" in err for err in errors),
                errors,
            )
            self.assertTrue(
                any("new-module" in err and "verifyRealDispatcherBaseline" in err for err in errors),
                errors,
            )

    def test_fails_when_module_guardrail_omits_real_dispatcher_check(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write_file(
                root / "mockgrid/src/test/kotlin/NoWallClockPollingGuardrailTest.kt",
                """import app.linkpoint.core.WallClockPollingScanner
import org.junit.Test

class NoWallClockPollingGuardrailTest {
    @Test
    fun check() {
        WallClockPollingScanner.verifyModuleAgainstBaseline(moduleName = "mockgrid")
    }
}
""",
            )
            errors = checker.check_polling_guardrail_coverage(root)
            self.assertEqual(len(errors), 1)
            self.assertIn("mockgrid", errors[0])
            self.assertIn("verifyRealDispatcherBaseline", errors[0])

    def test_passes_when_module_is_delegated_to_core_guardrail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write_file(
                root / "core/src/test/kotlin/app/linkpoint/core/NoWallClockPollingGuardrailTest.kt",
                """package app.linkpoint.core

import org.junit.Test

class NoWallClockPollingGuardrailTest {
    @Test
    fun coreGuardrail() {
        WallClockPollingScanner.verifyModuleAgainstBaseline(moduleName = "core")
        WallClockPollingScanner.verifyRealDispatcherBaseline(moduleName = "core")
        WallClockPollingScanner.verifyModuleAgainstBaseline(moduleName = "wear-contract")
        WallClockPollingScanner.verifyRealDispatcherBaseline(moduleName = "wear-contract")
    }
}
""",
            )
            _write_file(
                root / "wear-contract/src/test/kotlin/app/linkpoint/wear/ContractTest.kt",
                "package app.linkpoint.wear\nclass ContractTest\n",
            )
            errors = checker.check_polling_guardrail_coverage(root)
            self.assertEqual(errors, [])

    def test_ignores_commented_out_scanner_calls(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write_file(
                root / "wear/src/test/kotlin/app/linkpoint/wear/NoWallClockPollingGuardrailTest.kt",
                """package app.linkpoint.wear

import org.junit.Test

class NoWallClockPollingGuardrailTest {
    @Test
    fun check() {
        // WallClockPollingScanner.verifyModuleAgainstBaseline(moduleName = "wear")
        // WallClockPollingScanner.verifyRealDispatcherBaseline(moduleName = "wear")
    }
}
""",
            )
            errors = checker.check_polling_guardrail_coverage(root)
            self.assertEqual(len(errors), 2)


if __name__ == "__main__":
    unittest.main()
