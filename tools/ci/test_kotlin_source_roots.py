#!/usr/bin/env python3
"""Unit and repository-coverage tests for tools/ci/kotlin_source_roots.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

import check_kotlin_file_size
import check_source_scraping_tests
import check_test_fork_and_robolectric_guardrails
import check_unused_kotlin_imports
from kotlin_source_roots import (
    SOURCE_SCRAPING_EXCLUDED_ROOTS,
    UNIT_TEST_GUARDRAIL_EXCLUDED_MODULES,
    classify_kotlin_source_roots,
    cross_check_gradle_modules,
    discover_kotlin_source_roots,
    discover_production_kotlin_roots,
    discover_source_scraping_test_roots,
    discover_unit_test_module_dirs,
    find_unclassified_kotlin_roots,
    format_unclassified_roots_error,
    parse_settings_gradle_modules,
)

REPO_ROOT = Path(__file__).resolve().parents[2]


def _write(root: Path, rel_path: str, content: str) -> Path:
    path = root / rel_path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


def _assert_all_roots_classified(repo_root: Path) -> None:
    unclassified = find_unclassified_kotlin_roots(repo_root)
    if unclassified:
        raise AssertionError(format_unclassified_roots_error(unclassified))


class RepositoryKotlinSourceRootCoverageTest(unittest.TestCase):
    def test_every_repository_kotlin_root_is_classified_or_explicitly_excluded(self) -> None:
        classification = classify_kotlin_source_roots(REPO_ROOT)
        self.assertGreaterEqual(len(classification.all_roots), 34)
        self.assertEqual(
            classification.unclassified_roots,
            (),
            msg=format_unclassified_roots_error(classification.unclassified_roots),
        )

        discovered_paths = {root.rel_path for root in classification.all_roots}
        stale_exclusions = [
            rel.as_posix()
            for rel in sorted(SOURCE_SCRAPING_EXCLUDED_ROOTS, key=lambda p: p.as_posix())
            if rel not in discovered_paths
        ]
        self.assertEqual(
            stale_exclusions,
            [],
            msg=f"Stale SOURCE_SCRAPING_EXCLUDED_ROOTS entries: {stale_exclusions}",
        )

        for rel_path, reason in SOURCE_SCRAPING_EXCLUDED_ROOTS.items():
            self.assertTrue(
                reason.strip(),
                msg=f"Missing exclusion rationale for {rel_path.as_posix()}",
            )

        for module_name, reason in UNIT_TEST_GUARDRAIL_EXCLUDED_MODULES.items():
            self.assertTrue(
                (REPO_ROOT / module_name).is_dir(),
                msg=f"Stale UNIT_TEST_GUARDRAIL_EXCLUDED_MODULES entry: {module_name}",
            )
            self.assertTrue(
                reason.strip(),
                msg=f"Missing exclusion rationale for module {module_name}",
            )

    def test_production_roots_include_previously_omitted_roots(self) -> None:
        production = set(discover_production_kotlin_roots(REPO_ROOT))
        for expected in (
            Path("wear-contract/src/main/kotlin"),
            Path("core/src/mcpSchema/kotlin"),
            Path("build-logic/src/main/kotlin"),
            Path("macrobenchmark/src/main/kotlin"),
        ):
            self.assertIn(expected, production)

    def test_source_scraping_roots_include_build_logic_test_and_exclude_test_fixtures(self) -> None:
        scraping_roots = set(discover_source_scraping_test_roots(REPO_ROOT))
        self.assertIn(Path("build-logic/src/test/kotlin"), scraping_roots)
        self.assertIn(Path("macrobenchmark/src/main/kotlin"), scraping_roots)
        self.assertNotIn(Path("core/src/testFixtures/kotlin"), scraping_roots)
        self.assertNotIn(Path("world/src/testFixtures/kotlin"), scraping_roots)

    def test_unit_test_modules_include_wear_contract_and_exclude_build_logic_and_macrobenchmark(
        self,
    ) -> None:
        module_names = {d.name for d in discover_unit_test_module_dirs(REPO_ROOT)}
        self.assertIn("wear-contract", module_names)
        self.assertNotIn("build-logic", module_names)
        self.assertNotIn("macrobenchmark", module_names)

    def test_discovered_modules_match_settings_gradle_kts(self) -> None:
        result = cross_check_gradle_modules(REPO_ROOT)
        self.assertEqual(
            result.missing_from_settings,
            frozenset(),
            msg=f"Kotlin modules on disk missing from settings.gradle.kts: {sorted(result.missing_from_settings)}",
        )
        self.assertEqual(
            result.missing_from_disk,
            frozenset(),
            msg=f"Gradle modules in settings.gradle.kts with no Kotlin roots: {sorted(result.missing_from_disk)}",
        )


class SyntheticKotlinSourceRootDiscoveryTest(unittest.TestCase):
    def test_skips_build_gradle_and_git_directories(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(root, "alpha/src/main/kotlin/Alpha.kt", "class Alpha\n")
            _write(root, "build/generated/src/main/kotlin/Gen.kt", "class Gen\n")
            _write(root, "alpha/build/generated/src/main/kotlin/SubGen.kt", "class SubGen\n")
            _write(root, ".gradle/cache/src/main/kotlin/Cached.kt", "class Cached\n")
            _write(root, ".git/hooks/src/main/kotlin/Hook.kt", "class Hook\n")

            discovered = [r.rel_path for r in discover_kotlin_source_roots(root)]
            self.assertEqual(discovered, [Path("alpha/src/main/kotlin")])

    def test_unmapped_source_set_fails_with_clear_classification_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(root, "alpha/src/main/kotlin/Alpha.kt", "class Alpha\n")
            _write(root, "alpha/src/customSchema/kotlin/Custom.kt", "class Custom\n")
            _write(root, "alpha/src/testFixtures/kotlin/Fixture.kt", "class Fixture\n")

            with self.assertRaises(AssertionError) as ctx:
                _assert_all_roots_classified(root)

            message = str(ctx.exception)
            self.assertIn("Unclassified Kotlin source root(s)", message)
            self.assertIn("alpha/src/customSchema/kotlin", message)
            self.assertIn("alpha/src/testFixtures/kotlin", message)

    def test_new_module_roots_automatically_covered_by_all_four_guardrails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            # 1. File size guardrail picks up newmodule/src/main/kotlin without settings.gradle.kts.
            oversized = "\n".join(f"// line {i}" for i in range(1, 25)) + "\n"
            _write(root, "newmodule/src/main/kotlin/app/linkpoint/newmodule/Big.kt", oversized)
            _write(
                root,
                check_kotlin_file_size.ALLOWLIST_REL_PATH.as_posix(),
                check_kotlin_file_size.ALLOWLIST_HEADER,
            )
            size_violations, size_count, _ = check_kotlin_file_size.check_kotlin_file_sizes(
                root, max_lines=10
            )
            self.assertEqual(size_count, 1)
            self.assertEqual(len(size_violations), 1)
            self.assertIn("newmodule/src/main/kotlin/app/linkpoint/newmodule/Big.kt", size_violations[0])

            # 2. Unused imports guardrail picks up newmodule/src/main/kotlin.
            _write(
                root,
                "newmodule/src/main/kotlin/app/linkpoint/newmodule/Unused.kt",
                "package app.linkpoint.newmodule\nimport java.io.File\nfun noop() {}\n",
            )
            import_violations, import_count = check_unused_kotlin_imports.check_repo(root)
            self.assertEqual(import_count, 2)
            self.assertEqual(len(import_violations), 1)
            self.assertIn("newmodule/src/main/kotlin/app/linkpoint/newmodule/Unused.kt", import_violations[0])

            # 3. Source-scraping guardrail picks up newmodule/src/test/kotlin.
            _write(
                root,
                "newmodule/src/test/kotlin/app/linkpoint/newmodule/ScraperTest.kt",
                'val text = File("src/main/kotlin/Big.kt").readText()\n',
            )
            _write(
                root,
                check_source_scraping_tests.ALLOWLIST_REL_PATH.as_posix(),
                check_source_scraping_tests.ALLOWLIST_HEADER,
            )
            scraping_errors, _ = check_source_scraping_tests.verify_repo(root)
            self.assertTrue(
                any(
                    "newmodule/src/test/kotlin/app/linkpoint/newmodule/ScraperTest.kt" in err
                    for err in scraping_errors
                ),
                msg=f"Expected source-scraping violation for newmodule, got: {scraping_errors}",
            )

            # 4. Test fork guardrail picks up newmodule when it has build.gradle.kts and src/test.
            _write(
                root,
                "newmodule/build.gradle.kts",
                "plugins { alias(libs.plugins.kotlin.jvm) }\n",
            )
            _write(
                root,
                check_test_fork_and_robolectric_guardrails.TEST_CONFIG_HELPERS_REL,
                (
                    "fun resolveConfiguredTestForkEvery() {}\n"
                    'val prop = "linkpoint.testForkEvery"\n'
                    "fun configureTestWorkerIsolation() {\n"
                    "    test.forkEvery = forkEvery\n"
                    '    "-XX:MaxMetaspaceSize=$maxMetaspaceSize"\n'
                    '    "-XX:+UseG1GC"\n'
                    '    "-XX:SoftRefLRUPolicyMSPerMB=50"\n'
                    "}\n"
                ),
            )
            fork_errors, stats = check_test_fork_and_robolectric_guardrails.check_repository(root)
            self.assertEqual(stats["modules_checked"], 1)
            self.assertTrue(
                any("newmodule/build.gradle.kts" in err for err in fork_errors),
                msg=f"Expected fork policy violation for newmodule, got: {fork_errors}",
            )

    def test_parse_settings_gradle_modules_ignores_comments_and_parses_include_forms(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            settings = _write(
                Path(tmp),
                "settings.gradle.kts",
                """\
pluginManagement {
    includeBuild("build-logic")
    // includeBuild("commented-out-build")
}
/*
include(":commented-out-module")
*/
include(":core")
include(":viewer-contracts", ":wear-contract")
include(":libs:nested-mod")
""",
            )
            parsed = parse_settings_gradle_modules(settings)
            self.assertEqual(
                parsed,
                {"build-logic", "core", "viewer-contracts", "wear-contract", "libs/nested-mod"},
            )


if __name__ == "__main__":
    unittest.main()
