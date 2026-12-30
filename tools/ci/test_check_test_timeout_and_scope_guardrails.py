#!/usr/bin/env python3
"""Unit tests for tools/ci/check_test_timeout_and_scope_guardrails.py."""

from __future__ import annotations

import contextlib
import io
from pathlib import Path
import tempfile
import unittest

from check_test_timeout_and_scope_guardrails import (
    ANDROID_LIBRARY_PLUGIN_REL,
    TEST_CONFIG_HELPERS_REL,
    TIMEOUT_ALLOWLIST_REL,
    check_repository,
    check_unbounded_latch_awaits,
    check_uncancelled_coroutine_scopes,
    has_enforcing_per_method_timeout,
    main,
    strip_kotlin_comments_and_strings,
)


def _write(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def _seed_valid_repo(root: Path) -> None:
    _write(
        root / TEST_CONFIG_HELPERS_REL,
        """
        const val UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY = "linkpoint.unitTestMethodTimeoutSeconds"
        const val DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS = 30L
        const val DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS = 60L
        fun resolveConfiguredUnitTestMethodTimeoutSeconds(): Long = 30L
        fun configureUnitTestMethodTimeoutWatchdog() = Unit
        """,
    )
    _write(
        root / ANDROID_LIBRARY_PLUGIN_REL,
        """
        fun apply() {
            configureUnitTestMethodTimeoutWatchdog(testTask, 60L)
        }
        """,
    )
    _write(
        root / "core/build.gradle.kts",
        """
        plugins {
            kotlin("jvm")
        }
        tasks.withType<Test>().configureEach {
            configureUnitTestMethodTimeoutWatchdog(this, 30L)
        }
        """,
    )
    _write(
        root / "core/src/test/kotlin/SampleCoreTest.kt",
        """
        import app.linkpoint.core.TestTimeoutRule
        import java.util.concurrent.CountDownLatch
        import java.util.concurrent.TimeUnit
        import kotlinx.coroutines.CompletableDeferred
        import kotlinx.coroutines.CoroutineScope
        import kotlinx.coroutines.Dispatchers
        import kotlinx.coroutines.cancel
        import org.junit.Rule
        import org.junit.Test

        class SampleCoreTest {
            @get:Rule
            val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

            @Test
            fun ok() {
                val latch = CountDownLatch(1)
                assert(latch.await(5_000L, TimeUnit.MILLISECONDS))
                val deferred = CompletableDeferred<Unit>()
                deferred.await()
                val scope = CoroutineScope(Dispatchers.Unconfined)
                try {
                    // do work
                } finally {
                    scope.cancel()
                }
            }
        }
        """,
    )
    _write(
        root / "world/build.gradle.kts",
        """
        plugins {
            id("linkpoint.android-library")
        }
        """,
    )
    _write(
        root / "world/src/test/kotlin/SampleWorldTest.kt",
        """
        import app.linkpoint.core.TimedUnitTest
        import org.junit.Test

        class SampleWorldTest : TimedUnitTest() {
            @Test
            fun commentAndStringIgnored() {
                // val latch = CountDownLatch(1); latch.await()
                val doc = "CoroutineScope(Dispatchers.IO).launch {}"
            }
        }
        """,
    )


class TestCheckTestTimeoutAndScopeGuardrails(unittest.TestCase):
    def test_valid_synthetic_repo_passes_and_main_prints_ok(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            stdout = io.StringIO()
            stderr = io.StringIO()
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                exit_code = main(["--repo-root", str(root)])
            self.assertEqual(0, exit_code, stderr.getvalue())
            self.assertIn("[check_test_timeout_and_scope_guardrails] OK:", stdout.getvalue())

    def test_missing_watchdog_wiring_in_module_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(
                root / "mockgrid/build.gradle.kts",
                """
                plugins {
                    kotlin("jvm")
                }
                """,
            )
            _write(root / "mockgrid/src/test/kotlin/MockTest.kt", "class MockTest\n")
            errors, _ = check_repository(root)
            self.assertTrue(
                any("mockgrid/build.gradle.kts" in err for err in errors),
                f"Expected missing watchdog error for mockgrid, got {errors}",
            )

    def test_new_uncovered_test_file_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(
                root / "core/src/test/kotlin/UncoveredNewTest.kt",
                """
                import org.junit.Test

                class UncoveredNewTest {
                    @Test
                    fun fastCheck() = Unit
                }
                """,
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any("UncoveredNewTest.kt" in err and "lacks per-method timeout enforcement" in err for err in errors),
                f"Expected uncovered test error, got {errors}",
            )

    def test_hang_prone_test_without_timeout_is_rejected_even_if_allowlisted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            rel = "world/src/test/kotlin/HangProneRegressionTest.kt"
            _write(
                root / rel,
                """
                import kotlinx.coroutines.runBlocking
                import org.junit.Test

                class HangProneRegressionTest {
                    @Test
                    fun blocks() = runBlocking { }
                }
                """,
            )
            _write(root / TIMEOUT_ALLOWLIST_REL, f"{rel}\n")
            errors, _ = check_repository(root)
            self.assertTrue(
                any("HangProneRegressionTest.kt" in err and "hang-prone unit test" in err for err in errors),
                f"Expected hang-prone rejection even when allowlisted, got {errors}",
            )

    def test_stale_allowlist_entry_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(
                root / TIMEOUT_ALLOWLIST_REL,
                "core/src/test/kotlin/SampleCoreTest.kt\n",
            )
            errors, _ = check_repository(root)
            self.assertTrue(
                any("stale entry 'core/src/test/kotlin/SampleCoreTest.kt'" in err for err in errors),
                f"Expected stale allowlist error, got {errors}",
            )

    def test_allowlisted_legacy_non_hang_prone_test_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            rel = "core/src/test/kotlin/LegacyPureTest.kt"
            _write(
                root / rel,
                """
                import org.junit.Test

                class LegacyPureTest {
                    @Test
                    fun pureMath() = Unit
                }
                """,
            )
            _write(root / TIMEOUT_ALLOWLIST_REL, f"{rel}\n")
            errors, stats = check_repository(root)
            self.assertEqual([], errors)
            self.assertEqual(1, stats["timeout_allowlisted_test_files"])

    def test_timeout_detection_patterns(self) -> None:
        self.assertTrue(
            has_enforcing_per_method_timeout(
                """
                class RuleTest {
                    @get:Rule
                    val timeoutRule = TestTimeoutRule.fromSystemProperty()
                    @Test fun a() = Unit
                }
                """
            )
        )
        self.assertTrue(
            has_enforcing_per_method_timeout(
                """
                class JUnitTimeoutTest {
                    @get:Rule
                    val timeout = Timeout.seconds(30)
                    @Test fun a() = Unit
                }
                """
            )
        )
        self.assertTrue(
            has_enforcing_per_method_timeout(
                """
                class SubclassTest : TimedUnitTest() {
                    @Test fun a() = Unit
                }
                """
            )
        )
        self.assertTrue(
            has_enforcing_per_method_timeout(
                """
                class AnnotatedTest {
                    @Test(timeout = 5_000L) fun a() = Unit
                    @Test(expected = IllegalStateException::class, timeout = 5_000L) fun b() = Unit
                }
                """
            )
        )
        self.assertFalse(
            has_enforcing_per_method_timeout(
                """
                class PartiallyAnnotatedTest {
                    @Test(timeout = 5_000L) fun a() = Unit
                    @Test fun b() = Unit
                }
                """
            )
        )

    def test_unbounded_countdown_latch_await_fails(self) -> None:
        source = strip_kotlin_comments_and_strings(
            """
            fun testLatch() {
                val started = CountDownLatch(1)
                started.await()
            }
            """
        )
        errors = check_unbounded_latch_awaits("SampleTest.kt", source)
        self.assertEqual(1, len(errors))
        self.assertIn("started.await()", errors[0])

    def test_deferred_shadowing_same_name_as_latch_does_not_false_positive(self) -> None:
        source = strip_kotlin_comments_and_strings(
            """
            fun firstTest() {
                val releaseInitial = CompletableDeferred<Unit>()
                releaseInitial.await()
            }
            fun secondTest() {
                val releaseInitial = CountDownLatch(1)
                releaseInitial.await(5, TimeUnit.SECONDS)
            }
            """
        )
        errors = check_unbounded_latch_awaits("TextureFetcherRuntimeLimitsTest.kt", source)
        self.assertEqual([], errors)

    def test_uncancelled_coroutine_scope_without_cancel_in_file_fails(self) -> None:
        source = strip_kotlin_comments_and_strings(
            """
            fun testScope() {
                val scope = CoroutineScope(Dispatchers.Unconfined)
                use(scope)
            }
            """
        )
        errors = check_uncancelled_coroutine_scopes("LeakingTest.kt", source)
        self.assertEqual(1, len(errors))
        self.assertIn("without cancelling it", errors[0])

    def test_inline_uncaptured_coroutine_scope_launch_fails_even_if_file_cancels_other_scope(self) -> None:
        source = strip_kotlin_comments_and_strings(
            """
            fun goodTest() {
                val scope = CoroutineScope(Dispatchers.IO)
                scope.cancel()
            }
            fun badTest() {
                CoroutineScope(Dispatchers.IO).launch { work() }
            }
            """
        )
        errors = check_uncancelled_coroutine_scopes("MixedTest.kt", source)
        self.assertEqual(1, len(errors))
        self.assertIn("uncaptured `CoroutineScope(...).launch/async`", errors[0])

    def test_inline_named_arg_coroutine_scope_fails_even_if_file_cancels_other_scope(self) -> None:
        source = strip_kotlin_comments_and_strings(
            """
            fun tearDown() {
                managedScopes.forEach { it.cancel() }
            }
            fun badTest() {
                Controller(scope = CoroutineScope(Dispatchers.Unconfined))
            }
            """
        )
        errors = check_uncancelled_coroutine_scopes("NamedArgTest.kt", source)
        self.assertEqual(1, len(errors))
        self.assertIn("uncaptured named argument", errors[0])

    def test_before_field_assignment_cancelled_in_after_passes(self) -> None:
        source = strip_kotlin_comments_and_strings(
            """
            class FixtureTest {
                private lateinit var scope: CoroutineScope
                fun setUp() {
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                }
                fun tearDown() {
                    scope.cancel()
                }
            }
            """
        )
        errors = check_uncancelled_coroutine_scopes("FixtureTest.kt", source)
        self.assertEqual([], errors)

    def test_repository_passes_guardrail(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        errors, stats = check_repository(repo_root)
        self.assertEqual([], errors)
        self.assertGreaterEqual(stats["modules_checked"], 8)
        self.assertGreater(stats["test_files_scanned"], 100)
        self.assertGreater(stats["timeout_covered_test_files"], 1000)


if __name__ == "__main__":
    unittest.main()
