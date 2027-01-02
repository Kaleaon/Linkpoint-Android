#!/usr/bin/env python3
"""Unit tests for tools/ci/check_test_determinism_guardrails.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

import check_test_determinism_guardrails as guardrails


def _write(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


class CheckTestDeterminismGuardrailsTest(unittest.TestCase):
    def _create_minimal_repo(self, root: Path, allowlist: list[str] | None = None) -> None:
        allowlist_entries = ",\n".join(f'                "{entry}"' for entry in (allowlist or []))
        _write(
            root / "core/src/test/kotlin/app/linkpoint/core/TestViewerSessionGuardrailTest.kt",
            f"""
package app.linkpoint.core
class TestViewerSessionGuardrailTest {{
    companion object {{
        private val EXEMPT_FILES: Set<String> = setOf("TestViewerSessionFactory.kt", "TestViewerSessionGuardrailTest.kt")
        private val LEGACY_DIRECT_VIEWER_SESSION_ALLOWLIST: Set<String> = setOf(
{allowlist_entries}
        )
    }}
}}
""".strip()
            + "\n",
        )
        _write(
            root / "tools/ci/real_dispatcher_test_baseline.txt",
            "# Empty baseline\n",
        )
        _write(
            root / "settings.gradle.kts",
            'include(":core")\n',
        )

    def test_valid_helpers_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write(
                root / "core/src/test/kotlin/app/linkpoint/core/GoodDeterminismTest.kt",
                """
package app.linkpoint.core
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class GoodDeterminismTest {
    fun usesFactoryAndLiveIoScope() {
        val scope = liveIoTestScope()
        val session = createTestViewerSession(http, scope)
        val explicit = ViewerSession(http, scope, logoutTimeoutMs = 100L)
        val notices = session.notices.recordIn(scope)
        notices.awaitFirst()
    }

    fun usesRunTestWithIsolatedContext() = runTest {
        withContext(Dispatchers.Default) {
            session.connect()
        }
    }
}
""",
            )
            errors = guardrails.check_test_determinism_guardrails(root)
            self.assertEqual([], errors)

    def test_rejects_unlisted_direct_viewer_session_without_logout_timeout(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write(
                root / "core/src/test/kotlin/app/linkpoint/core/BadSessionTest.kt",
                """
package app.linkpoint.core
class BadSessionTest {
    fun bad() {
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
    }
}
""",
            )
            errors = guardrails.check_test_determinism_guardrails(root)
            self.assertEqual(1, len(errors))
            self.assertIn("BadSessionTest.kt", errors[0])
            self.assertIn("createTestViewerSession", errors[0])

    def test_rejects_unlisted_real_dispatcher(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write(
                root / "core/src/test/kotlin/app/linkpoint/core/BadDispatcherTest.kt",
                """
package app.linkpoint.core
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class BadDispatcherTest {
    fun bad() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
""",
            )
            errors = guardrails.check_test_determinism_guardrails(root)
            self.assertEqual(1, len(errors))
            self.assertIn("BadDispatcherTest.kt", errors[0])
            self.assertIn("Dispatchers.IO", errors[0])

    def test_rejects_wall_clock_polling_loop_and_thread_sleep(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root)
            _write(
                root / "core/src/test/kotlin/app/linkpoint/core/BadPollingTest.kt",
                """
package app.linkpoint.core
import kotlinx.coroutines.delay

class BadPollingTest {
    suspend fun badPoll() {
        val deadline = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < deadline) {
            delay(10L)
        }
        Thread.sleep(50L)
    }
}
""",
            )
            errors = guardrails.check_test_determinism_guardrails(root)
            self.assertEqual(1, len(errors))
            self.assertIn("BadPollingTest.kt", errors[0])
            self.assertIn("Thread.sleep", errors[0])
            self.assertIn("Wall-clock polling while-loop", errors[0])

    def test_rejects_stale_allowlist_and_stale_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_minimal_repo(root, allowlist=["app/linkpoint/core/MigratedTest.kt"])
            _write(
                root / "tools/ci/real_dispatcher_test_baseline.txt",
                "core/src/test/kotlin/app/linkpoint/core/MigratedTest.kt 1\n",
            )
            _write(
                root / "core/src/test/kotlin/app/linkpoint/core/MigratedTest.kt",
                """
package app.linkpoint.core
class MigratedTest {
    fun good() {
        val session = createTestViewerSession(http, scope)
    }
}
""",
            )
            errors = guardrails.check_test_determinism_guardrails(root)
            self.assertEqual(2, len(errors))
            self.assertTrue(any("LEGACY_DIRECT_VIEWER_SESSION_ALLOWLIST" in e for e in errors))
            self.assertTrue(any("Stale baseline entry" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
