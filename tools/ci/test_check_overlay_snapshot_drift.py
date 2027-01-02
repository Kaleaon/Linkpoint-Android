#!/usr/bin/env python3
"""Unit tests for tools/ci/check_overlay_snapshot_drift.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

TOOLS_CI_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_CI_DIR.parents[1]
if str(TOOLS_CI_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_CI_DIR))

import check_overlay_snapshot_drift as checker  # noqa: E402


def _write_minimal_fixture(
    root: Path,
    *,
    concrete_entries: str,
    embedded_entries: str,
    create_pngs: bool = True,
    omit_pngs: set[str] | None = None,
) -> None:
    ui_dir = root / "app/src/test/kotlin/app/linkpoint/viewer/ui"
    ui_dir.mkdir(parents=True, exist_ok=True)
    snap_dir = root / "app/src/test/snapshots"
    snap_dir.mkdir(parents=True, exist_ok=True)

    (ui_dir / "OverlayRegistry.kt").write_text(
        """
        object OverlayRegistry {
            val CATALOG_ENTRIES = listOf(
                CatalogOverlayEntry(
                    catalogId = "places-drawer",
                    surfaceId = "places_drawer",
                    displayName = "Places Drawer",
                    archetype = OverlayArchetype.WORLD_HUD_DRAWER,
                    sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/PlacesDrawer.kt",
                    rootTag = "places_drawer",
                    content = { _ -> },
                ),
            )
        }
        """,
        encoding="utf-8",
    )
    (ui_dir / "OverlayRegistryConcreteEntries.kt").write_text(
        f"""
        internal fun buildConcreteOverlayEntries(): List<ConcreteOverlayEntry> = listOf(
            {concrete_entries}
        ) + OverlayRegistryEmbeddedEntries.ENTRIES
        """,
        encoding="utf-8",
    )
    (ui_dir / "OverlayRegistryEmbeddedEntries.kt").write_text(
        f"""
        internal object OverlayRegistryEmbeddedEntries {{
            val ENTRIES: List<ConcreteOverlayEntry> = listOf(
                {embedded_entries}
            )
        }}
        """,
        encoding="utf-8",
    )
    (ui_dir / "CatalogOverlayVisualSnapshotTest.kt").write_text(
        """
        object CatalogOverlayVisualSnapshotSpec {
            const val BUCKET_PHONE_360DP = "phone_360dp"
            const val BUCKET_PHONE_360DP_LIGHT = "phone_360dp_light"
            const val BUCKET_TABLET_768DP = "tablet_768dp"
            const val BUCKET_DESKTOP_1024DP = "desktop_1024dp"
            const val BUCKET_PHONE_320DP = "phone_320dp"
            const val BUCKET_PHONE_360DP_IME_OPEN = "phone_360dp_ime_open"
            const val BUCKET_RTL_360DP = "rtl_360dp"
            const val BUCKET_FONT_SCALE_1_5X = "font_scale_1.5x"
            const val BUCKET_FONT_SCALE_2_0X = "font_scale_2.0x"
            const val BUCKET_LANDSCAPE_640X360DP = "landscape_640x360dp"
            const val BUCKET_FOLDABLE_BOOK_600DP = "foldable_book_600dp"
            const val BUCKET_FOLDABLE_TABLETOP_600DP = "foldable_tabletop_600dp"

            val REQUIRED_FORM_FACTOR_BUCKETS: List<String> = listOf(
                BUCKET_PHONE_360DP,
                BUCKET_PHONE_360DP_LIGHT,
                BUCKET_TABLET_768DP,
                BUCKET_DESKTOP_1024DP,
            )
            val BASELINE_CONCRETE_OVERLAY_SURFACE_IDS: List<String> = listOf()
            val DENSE_CONCRETE_OVERLAY_SURFACE_IDS: List<String> = listOf()
            val REPRESENTATIVE_STRESS_SURFACE_IDS: List<String> = listOf("places_drawer")
            val CORE_CONCRETE_OVERLAY_BUCKETS: List<String> = listOf(
                BUCKET_PHONE_360DP,
                BUCKET_PHONE_360DP_LIGHT,
                BUCKET_TABLET_768DP,
                BUCKET_RTL_360DP,
                BUCKET_FONT_SCALE_1_5X,
                BUCKET_PHONE_320DP,
                BUCKET_FONT_SCALE_2_0X,
                BUCKET_LANDSCAPE_640X360DP,
            )
            val STRESS_BUCKETS: List<String> = listOf(
                BUCKET_PHONE_320DP,
                BUCKET_PHONE_360DP_IME_OPEN,
                BUCKET_RTL_360DP,
                BUCKET_FONT_SCALE_1_5X,
                BUCKET_FONT_SCALE_2_0X,
                BUCKET_LANDSCAPE_640X360DP,
                BUCKET_FOLDABLE_BOOK_600DP,
                BUCKET_FOLDABLE_TABLETOP_600DP,
            )
        }
        """,
        encoding="utf-8",
    )

    if create_pngs:
        primary_buckets = [
            "phone_360dp",
            "phone_360dp_light",
            "tablet_768dp",
            "desktop_1024dp",
            "phone_320dp",
            "phone_360dp_ime_open",
            "rtl_360dp",
            "font_scale_1.5x",
            "font_scale_2.0x",
            "landscape_640x360dp",
            "foldable_book_600dp",
            "foldable_tabletop_600dp",
        ]
        core_buckets = [
            "phone_360dp",
            "phone_360dp_light",
            "tablet_768dp",
            "rtl_360dp",
            "font_scale_1.5x",
            "phone_320dp",
            "font_scale_2.0x",
            "landscape_640x360dp",
        ]
        omit = omit_pngs or set()
        for sid, buckets in [
            ("places_drawer", primary_buckets),
            ("commerce_modal_sample", primary_buckets),
            ("wrapped_sheet_sample", primary_buckets),
            ("core_reader_sheet", core_buckets),
        ]:
            for bucket in buckets:
                name = f"overlay_catalog_{sid}_{bucket}.png"
                if name not in omit:
                    (snap_dir / name).write_bytes(checker.PNG_SIGNATURE + b"\x00\x00\x00\x00")


class CheckOverlaySnapshotDriftTest(unittest.TestCase):
    def test_passes_when_entries_unique_and_all_goldens_present(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_fixture(
                root,
                concrete_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "core_reader_sheet",
                    displayName = "Core Reader",
                    relativeFilePath = "CoreReaderSheet.kt",
                    archetype = OverlayArchetype.CONTENT_READER_SHEET,
                    content = { _ -> },
                ),
                """,
                embedded_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "commerce_modal_sample",
                    displayName = "Commerce Modal",
                    relativeFilePath = "CommerceUi.kt",
                    archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
                    content = { _ -> },
                ),
                ConcreteOverlayEntry(
                    surfaceId = "wrapped_sheet_sample",
                    displayName = "Wrapped Sheet",
                    relativeFilePath = "WrappedSheet.kt",
                    archetype = OverlayArchetype.CONTENT_READER_SHEET,
                    shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
                    content = { _ -> },
                ),
                """,
            )
            report = checker.check_overlay_snapshot_drift(root)
            self.assertEqual([], report.errors)
            self.assertEqual(3, report.primary_count)
            self.assertEqual(1, report.core_count)
            self.assertEqual(3 * 12 + 1 * 8, report.expected_snapshot_count)

    def test_fails_on_duplicate_surface_id_across_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_fixture(
                root,
                concrete_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "core_reader_sheet",
                    displayName = "Core Reader",
                    relativeFilePath = "CoreReaderSheet.kt",
                    archetype = OverlayArchetype.CONTENT_READER_SHEET,
                    content = { _ -> },
                ),
                """,
                embedded_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "core_reader_sheet",
                    displayName = "Core Reader Dup",
                    relativeFilePath = "CoreReaderSheet.kt",
                    archetype = OverlayArchetype.CONTENT_READER_SHEET,
                    content = { _ -> },
                ),
                """,
            )
            report = checker.check_overlay_snapshot_drift(root)
            self.assertTrue(
                any("Duplicate surfaceId 'core_reader_sheet'" in err for err in report.errors),
                f"Expected duplicate surfaceId error, got: {report.errors}",
            )

    def test_fails_on_missing_golden_png_and_prints_record_command(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            missing = "overlay_catalog_core_reader_sheet_landscape_640x360dp.png"
            _write_minimal_fixture(
                root,
                concrete_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "core_reader_sheet",
                    displayName = "Core Reader",
                    relativeFilePath = "CoreReaderSheet.kt",
                    archetype = OverlayArchetype.CONTENT_READER_SHEET,
                    content = { _ -> },
                ),
                """,
                embedded_entries="",
                omit_pngs={missing},
            )
            report = checker.check_overlay_snapshot_drift(root)
            self.assertTrue(
                any(
                    missing in err and checker.RECORD_COMMAND in err
                    for err in report.errors
                ),
                f"Expected missing PNG error with record command, got: {report.errors}",
            )

    def test_promotes_commerce_modal_to_12_buckets(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            missing = "overlay_catalog_commerce_modal_sample_desktop_1024dp.png"
            _write_minimal_fixture(
                root,
                concrete_entries="",
                embedded_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "commerce_modal_sample",
                    displayName = "Commerce Modal",
                    relativeFilePath = "CommerceUi.kt",
                    archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
                    content = { _ -> },
                ),
                """,
                omit_pngs={missing},
            )
            report = checker.check_overlay_snapshot_drift(root)
            self.assertTrue(
                any(missing in err for err in report.errors),
                f"Expected promoted COMMERCE_CONFIRMATION_MODAL to require desktop_1024dp, got: {report.errors}",
            )

    def test_ignores_extended_catalog_entries_outside_snapshot_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_fixture(
                root,
                concrete_entries="""
                ConcreteOverlayEntry(
                    surfaceId = "core_reader_sheet",
                    displayName = "Core Reader",
                    relativeFilePath = "CoreReaderSheet.kt",
                    archetype = OverlayArchetype.CONTENT_READER_SHEET,
                    content = { _ -> },
                ),
                """,
                embedded_entries="",
            )
            registry_path = root / checker.OVERLAY_REGISTRY_REL
            registry_path.write_text(
                """
                object OverlayRegistry {
                    val PRIMARY_CATALOG_ENTRIES = listOf(
                        CatalogOverlayEntry(
                            catalogId = "places-drawer",
                            surfaceId = "places_drawer",
                            displayName = "Places Drawer",
                            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
                            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/PlacesDrawer.kt",
                            rootTag = "places_drawer",
                            content = { _ -> },
                        ),
                    )
                    val EXTENDED_CATALOG_ENTRIES: List<CatalogOverlayEntry> by lazy {
                        listOf(
                            CatalogOverlayEntry(
                                catalogId = "extended-only-sheet",
                                surfaceId = "extended_only_sheet",
                                displayName = "Extended Only Sheet",
                                archetype = OverlayArchetype.CONTENT_READER_SHEET,
                                sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/ExtendedOnlySheet.kt",
                                rootTag = "extended_only_sheet",
                                content = { _ -> },
                            ),
                        )
                    }
                    val CATALOG_ENTRIES = PRIMARY_CATALOG_ENTRIES + EXTENDED_CATALOG_ENTRIES
                    val SNAPSHOT_ENTRIES = PRIMARY_CATALOG_ENTRIES
                }
                """,
                encoding="utf-8",
            )
            report = checker.check_overlay_snapshot_drift(root)
            self.assertEqual([], report.errors)
            self.assertEqual(1, report.primary_count)
            self.assertEqual(1, report.core_count)
            self.assertEqual(1 * 12 + 1 * 8, report.expected_snapshot_count)


if __name__ == "__main__":
    unittest.main()
