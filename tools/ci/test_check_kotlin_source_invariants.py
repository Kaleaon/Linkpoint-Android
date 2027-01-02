"""Unit tests for tools/ci/check_kotlin_source_invariants.py."""

from __future__ import annotations

import contextlib
import io
import re
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

import check_kotlin_source_invariants as invariants
from check_kotlin_source_invariants import (
    COMPOSE_STABILITY_CONF_REL_PATH,
    CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
    ICON_REGISTRY_REL_PATH,
    MAIN_KOTLIN_REL_PATH,
    MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH,
    NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS,
    ROBOLECTRIC_NATIVE_GRAPHICS_ALLOWLIST_REL_PATH,
    STABILITY_MODULE_MAIN_KOTLIN_REL_PATHS,
    UI_KOTLIN_REL_PATH,
    VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH,
    VIEWER_DATA_MAIN_KOTLIN_REL_PATH,
    VIEWER_HOST_MAIN_KOTLIN_REL_PATH,
    VIEWER_THEME_MAIN_KOTLIN_REL_PATH,
    WORLD_HUD_DRAWER_ALLOWED_FILES,
    WORLD_HUD_OVERLAY_WINDOW_CLASS_ALLOWLIST,
    WORLD_MAIN_KOTLIN_REL_PATH,
    check_repo,
    find_android10_version_code_violations,
    find_bounded_max_lines_text_without_ellipsis_violations,
    find_branded_loading_state_violations,
    find_collect_as_state_violations,
    find_compose_stability_config_violations,
    find_creative_studio_sheet_spec_usage_violations,
    find_dialog_properties_insets_violations,
    find_duplicate_app_and_library_kotlin_path_violations,
    find_fixed_dp_rounded_corner_shape_violations,
    find_inverted_fill_max_before_width_in,
    find_local_config_screen_dimension_violations,
    find_material_icon_family_and_direction_violations,
    find_migrated_radio_chip_picker_violations,
    find_nested_perform_ui_audio_violations,
    find_nearby_count_leaf_isolation_violations,
    find_non_ui_root_composable_violations,
    find_obsolete_compose_opt_in_violations,
    find_raw_compose_dialog_violations,
    find_raw_enum_label_or_routine_copy_violations,
    find_raw_icon_button_or_dropdown_violations,
    find_raw_material_icons_violations,
    find_raw_run_catching_in_ui_coroutines_violations,
    find_robolectric_layout_invariant_native_graphics_violations,
    find_scaffold_insets_violations,
    find_stale_robolectric_native_graphics_allowlist_notices,
    find_themed_bottom_sheet_archetype_violations,
    find_unguarded_compose_focus_requester_violations,
    find_wear_non_voice_live_token_violations,
    find_width_in_before_fractional_fill_max_width,
    find_world_hud_drawer_scope_violations,
    find_world_hud_pane_window_class_violations,
    is_package_level_wildcard,
    load_icon_registry_material_names,
    load_robolectric_native_graphics_allowlist,
    main as check_invariants_main,
    mask_kotlin_strings_and_comments,
    should_enable_strict_manifest_checks,
)
from kotlin_lexing_helpers import (  # noqa: E402
    strip_kotlin_comments_preserving_strings,
)



def _write_stability_conf(root: Path, content: str, *, encoding: str = "utf-8", filename: str = "core.conf") -> Path:
    cfg_dir = root / COMPOSE_STABILITY_CONF_REL_PATH
    cfg_dir.mkdir(parents=True, exist_ok=True)
    cfg_file = cfg_dir / filename
    cfg_file.write_text(content, encoding=encoding)
    return cfg_file


class CheckKotlinSourceInvariantsTest(unittest.TestCase):
    def test_branded_loader_migration_preserves_wrapper_and_secondary_contracts(self) -> None:
        prefix = UI_KOTLIN_REL_PATH.as_posix() + "/"
        wrapper = prefix + "components/ThemedControls.kt"
        sources = {
            wrapper: "DispatchThemedCircularProgressIndicator()",
            prefix + "InfoScreens.kt": "LinkpointLoadingState(",
            prefix + "InventoryScreen.kt": "R.string.loading_folder_contents",
            prefix + "GroupsScreen.kt": "LiveRegionMode.Polite",
            prefix + "InventoryHeaderAndBreadcrumbs.kt": "R.plurals.inventory_folder_item_count",
            prefix + "ProfileScreen.kt": "R.string.loading_profile AsyncLoadState.Loading(loadingProfileLabel)",
            prefix + "ProfileExtrasDialog.kt": "R.string.loading_profile",
            prefix + "ProfileExtrasCoreTabs.kt": "SkeletonDetail(",
            prefix + "ProfileExtrasPicksAndClassifiedsTabs.kt": "SkeletonCardList(",
            prefix + "ErrorRecoveryComponents.kt": (
                "LinkpointLoadingState( LinkpointLoadingLayout.Inline "
                "R.string.error_recovery_reconnecting R.string.error_recovery_retrying"
            ),
        }
        self.assertEqual([], find_branded_loading_state_violations(sources))

        variants = [
            (prefix + "Unexpected.kt", "CircularProgressIndicator()"),
            (prefix + "Unexpected.kt", "import androidx.compose.material3.CircularProgressIndicator as MaterialCircularProgressIndicator"),
            (prefix + "Unexpected.kt", "MaterialCircularProgressIndicator()"),
            (wrapper, "import androidx.compose.material3.CircularProgressIndicator as MaterialCircularProgressIndicator"),
            (prefix + "ProfileScreen.kt", "R.string.loading_profile"),
            (prefix + "ErrorRecoveryComponents.kt", "LinkpointLoadingState("),
        ]
        for path, replacement in variants:
            with self.subTest(path=path, replacement=replacement):
                changed = dict(sources)
                changed[path] = replacement
                self.assertTrue(find_branded_loading_state_violations(changed))
        missing = dict(sources)
        del missing[wrapper]
        self.assertTrue(find_branded_loading_state_violations(missing))

    def test_branded_loader_raw_call_is_rejected_in_sparse_fixture(self) -> None:
        path = UI_KOTLIN_REL_PATH.as_posix() + "/Synthetic.kt"
        self.assertTrue(find_branded_loading_state_violations({path: "CircularProgressIndicator()"}))
        self.assertEqual([], find_branded_loading_state_violations({path: "LinkpointLoadingState()"}))

    def test_direct_crystal_loader_calls_are_rejected_outside_wrappers(self) -> None:
        screen_path = UI_KOTLIN_REL_PATH.as_posix() + "/SyntheticScreen.kt"
        host_ui_path = "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticSheet.kt"
        wrapper_path = "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/LinkpointLoadingState.kt"
        call_snippet = "CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)"
        self.assertTrue(find_branded_loading_state_violations({screen_path: call_snippet}))
        self.assertTrue(find_branded_loading_state_violations({host_ui_path: call_snippet}))
        self.assertEqual([], find_branded_loading_state_violations({wrapper_path: call_snippet}))
        self.assertEqual(
            [],
            find_branded_loading_state_violations(
                {
                    screen_path: (
                        "// CrystalLoader(size = 16.dp)\n"
                        "ThemedCircularProgressIndicator(modifier = Modifier.size(16.dp), contentDescription = null)\n"
                    )
                }
            ),
        )

    # --- Invariant 1: Raw Compose Dialog ---

    def test_raw_compose_dialog_rejects_import_and_call_outside_wrappers(self) -> None:
        source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.ui.window.Dialog\n"
            "fun Sample() {\n"
            "    Dialog(onDismissRequest = {}) {}\n"
            "}\n"
        )
        violations = find_raw_compose_dialog_violations(source, "SampleScreen.kt")
        self.assertEqual(len(violations), 2)
        self.assertIn("SampleScreen.kt:2:", violations[0])
        self.assertIn("SampleScreen.kt:4:", violations[1])

    def test_raw_compose_dialog_allows_shared_modal_wrappers_and_ignores_comments_and_strings(self) -> None:
        raw_source = (
            "import androidx.compose.ui.window.Dialog\n"
            "fun Wrapper() { Dialog(onDismissRequest = {}) {} }\n"
        )
        self.assertEqual(
            find_raw_compose_dialog_violations(raw_source, "components/ThemedDialog.kt"),
            [],
        )
        self.assertEqual(
            find_raw_compose_dialog_violations(raw_source, "components/AccessibleModalOverlayHost.kt"),
            [],
        )

        commented_and_themed = (
            "// import androidx.compose.ui.window.Dialog\n"
            "/* Dialog(onDismissRequest = {}) */\n"
            'val note = "Dialog(onDismissRequest = {})"\n'
            "fun Safe() {\n"
            "    ThemedModalDialog(onDismissRequest = {}) {}\n"
            "}\n"
        )
        self.assertEqual(
            find_raw_compose_dialog_violations(commented_and_themed, "SafeScreen.kt"),
            [],
        )

    # --- Invariant 2: Raw IconButton and DropdownMenuItem ---

    def test_raw_icon_button_and_dropdown_menu_item_rejects_outside_themed_controls(self) -> None:
        source = (
            "fun Sample() {\n"
            "    IconButton(onClick = {}) {}\n"
            "    DropdownMenuItem(text = {}, onClick = {})\n"
            "}\n"
        )
        violations = find_raw_icon_button_or_dropdown_violations(source, "SampleScreen.kt")
        self.assertEqual(len(violations), 2)
        self.assertIn("SampleScreen.kt:2:", violations[0])
        self.assertIn("SampleScreen.kt:3:", violations[1])

    def test_raw_icon_button_and_dropdown_allows_themed_controls_and_prefixed_wrappers(self) -> None:
        raw_source = (
            "fun Wrapper() {\n"
            "    IconButton(onClick = {}) {}\n"
            "    DropdownMenuItem(text = {}, onClick = {})\n"
            "}\n"
        )
        self.assertEqual(
            find_raw_icon_button_or_dropdown_violations(raw_source, "components/ThemedControls.kt"),
            [],
        )

        safe_source = (
            "// IconButton(onClick = {}) {}\n"
            "/* DropdownMenuItem(text = {}, onClick = {}) */\n"
            'val label = "IconButton() DropdownMenuItem()"\n'
            "fun Safe() {\n"
            "    ThemedIconButton(onClick = {}) {}\n"
            "    ThemedDropdownMenuItem(text = {}, onClick = {})\n"
            "}\n"
        )
        self.assertEqual(
            find_raw_icon_button_or_dropdown_violations(safe_source, "SafeScreen.kt"),
            [],
        )

    # --- Invariant 3: Nested performUiAudio inside ThemedIconButton ---

    def test_nested_perform_ui_audio_rejects_missing_opt_out_and_handles_parens_in_strings(self) -> None:
        source = (
            "fun Toolbar() {\n"
            "    ThemedIconButton(\n"
            '        contentDescription = "Close ) button",\n'
            "        onClick = {\n"
            "            performUiAudio(UiInteractionSound.TOGGLE_ON)\n"
            "        },\n"
            "    ) {}\n"
            "}\n"
        )
        violations = find_nested_perform_ui_audio_violations(source, "Toolbar.kt")
        self.assertEqual(len(violations), 1)
        self.assertIn("Toolbar.kt:2:", violations[0])

    def test_nested_perform_ui_audio_allows_opt_out_fun_decl_and_commented_calls(self) -> None:
        source = (
            "fun ThemedIconButton(\n"
            "    onClick: () -> Unit,\n"
            ") {\n"
            "    performUiAudio(UiInteractionSound.BUTTON_TAP)\n"
            "}\n"
            "\n"
            "fun Toolbar() {\n"
            "    ThemedIconButton(\n"
            "        playInteractionSound = false,\n"
            "        onClick = { performUiAudio(UiInteractionSound.TOGGLE_ON) },\n"
            "    ) {}\n"
            "    ThemedIconButton(\n"
            "        // performUiAudio(UiInteractionSound.TOGGLE_ON)\n"
            '        contentDescription = "performUiAudio(x)",\n'
            "        onClick = { doWork() },\n"
            "    ) {}\n"
            "}\n"
        )
        self.assertEqual(
            find_nested_perform_ui_audio_violations(source, "Toolbar.kt"),
            [],
        )

    # --- Invariant 4: Inverted fillMaxSize / fillMaxWidth before widthIn(max = ...) ---

    def test_inverted_fill_max_before_width_in_catches_direct_intermediate_and_fill_max_size(self) -> None:
        direct_inverted = (
            "Modifier\n"
            "    .fillMaxWidth()\n"
            "    .widthIn(max = 460.dp)\n"
        )
        self.assertEqual(len(find_inverted_fill_max_before_width_in(direct_inverted)), 1)

        intermediate_inverted = (
            "Modifier\n"
            "    .fillMaxWidth()\n"
            "    .safeTopBarPadding()\n"
            "    .padding(horizontal = 16.dp, vertical = 12.dp)\n"
            "    // cap width on tablets\n"
            "    .widthIn(max = 460.dp)\n"
            '    .testTag("alert_toast_host")\n'
        )
        self.assertEqual(len(find_inverted_fill_max_before_width_in(intermediate_inverted)), 1)

        fill_max_size_inverted = (
            "Modifier\n"
            "    .fillMaxSize()\n"
            '    .testTag("contains ) paren")\n'
            "    .padding(8.dp)\n"
            "    .widthIn(min = 120.dp, max = 520.dp)\n"
        )
        self.assertEqual(len(find_inverted_fill_max_before_width_in(fill_max_size_inverted)), 1)

    def test_inverted_fill_max_before_width_in_allows_valid_order_min_only_and_comments(self) -> None:
        valid_order = (
            "Modifier\n"
            "    .safeTopBarPadding()\n"
            "    .widthIn(max = 460.dp)\n"
            "    .fillMaxWidth()\n"
            "    .padding(horizontal = 16.dp, vertical = 12.dp)\n"
        )
        self.assertEqual(find_inverted_fill_max_before_width_in(valid_order), [])

        min_only = (
            "Modifier\n"
            "    .fillMaxWidth()\n"
            "    .widthIn(min = 120.dp)\n"
        )
        self.assertEqual(find_inverted_fill_max_before_width_in(min_only), [])

        commented_and_string = (
            "// Modifier.fillMaxWidth().widthIn(max = 460.dp)\n"
            'val example = "Modifier.fillMaxSize().widthIn(max = 520.dp)"\n'
        )
        self.assertEqual(find_inverted_fill_max_before_width_in(commented_and_string), [])

    def test_inverted_fill_max_before_width_in_inspects_then_chains(self) -> None:
        inverted_then = (
            "Modifier\n"
            "    .align(Alignment.CenterEnd)\n"
            "    .fillMaxHeight()\n"
            "    .fillMaxWidth(effectiveWidthFraction)\n"
            "    .then(if (isFullWidth) Modifier else Modifier.widthIn(max = 420.dp))\n"
        )
        violations = find_inverted_fill_max_before_width_in(inverted_then)
        self.assertEqual(len(violations), 1)
        self.assertEqual(violations[0][0], 4)

        nested_parens_then = (
            "Modifier\n"
            "    .fillMaxWidth(if (compact) 0.9f else 0.8f)\n"
            "    .padding(horizontal = 8.dp)\n"
            "    .then(if (capEnabled && (width > 600.dp)) Modifier.widthIn(min = 280.dp, max = 420.dp) else Modifier)\n"
        )
        self.assertEqual(len(find_inverted_fill_max_before_width_in(nested_parens_then)), 1)

        valid_reversed_then = (
            "Modifier\n"
            "    .align(Alignment.CenterEnd)\n"
            "    .fillMaxHeight()\n"
            "    .then(if (isFullWidth) Modifier else Modifier.widthIn(max = 420.dp))\n"
            "    .fillMaxWidth(effectiveWidthFraction)\n"
        )
        self.assertEqual(find_inverted_fill_max_before_width_in(valid_reversed_then), [])

        min_only_and_masked_then = (
            "Modifier\n"
            "    .fillMaxWidth()\n"
            "    .then(if (minCap) Modifier.widthIn(min = 240.dp) else Modifier)\n"
            "    .then(\n"
            "        // Modifier.widthIn(max = 420.dp)\n"
            '        Modifier.testTag("widthIn(max = 420.dp)")\n'
            "    )\n"
        )
        self.assertEqual(find_inverted_fill_max_before_width_in(min_only_and_masked_then), [])

    def test_width_in_before_fractional_fill_max_width_catches_literals_variables_and_then(self) -> None:
        literal_fraction = (
            "Modifier\n"
            "    .align(Alignment.CenterEnd)\n"
            "    .fillMaxHeight()\n"
            "    .widthIn(max = 420.dp)\n"
            "    .fillMaxWidth(0.88f)\n"
        )
        violations = find_width_in_before_fractional_fill_max_width(literal_fraction)
        self.assertEqual(len(violations), 1)
        self.assertEqual(violations[0][0], 4)

        named_literal_fraction = (
            "Modifier.widthIn(max = 260.dp).fillMaxWidth(fraction = 0.62f)\n"
        )
        self.assertEqual(len(find_width_in_before_fractional_fill_max_width(named_literal_fraction)), 1)

        variable_fraction = (
            "Modifier\n"
            "    .widthIn(max = bounds.maxWidth)\n"
            "    .padding(horizontal = 8.dp)\n"
            "    .fillMaxWidth(widthFraction)\n"
        )
        self.assertEqual(len(find_width_in_before_fractional_fill_max_width(variable_fraction)), 1)

        then_width_in_before_variable_fraction = (
            "Modifier\n"
            "    .align(Alignment.CenterEnd)\n"
            "    .fillMaxHeight()\n"
            "    .then(if (isFullWidth) Modifier else Modifier.widthIn(max = maxWidth))\n"
            "    .fillMaxWidth(effectiveWidthFraction)\n"
        )
        then_violations = find_width_in_before_fractional_fill_max_width(
            then_width_in_before_variable_fraction
        )
        self.assertEqual(len(then_violations), 1)
        self.assertEqual(then_violations[0][0], 4)

        width_in_before_then_fractional = (
            "Modifier\n"
            "    .widthIn(max = 420.dp)\n"
            "    .then(if (compact) Modifier.fillMaxWidth(0.85f) else Modifier)\n"
        )
        self.assertEqual(
            len(find_width_in_before_fractional_fill_max_width(width_in_before_then_fractional)),
            1,
        )

    def test_width_in_before_fractional_fill_max_width_allows_full_width_min_only_and_comments(self) -> None:
        allowed_full_width = (
            "Modifier\n"
            "    .widthIn(max = 360.dp)\n"
            "    .fillMaxWidth()\n"
            "Modifier.widthIn(max = 360.dp).fillMaxWidth(1f)\n"
            "Modifier.widthIn(max = 360.dp).fillMaxWidth(1.0f)\n"
            "Modifier.widthIn(max = 360.dp).fillMaxWidth(fraction = 1.0F)\n"
            "Modifier\n"
            "    .then(if (bounds.maxWidth != Dp.Unspecified) Modifier.widthIn(max = bounds.maxWidth) else Modifier)\n"
            "    .fillMaxWidth()\n"
            "Modifier\n"
            "    .then(if (bounds.maxWidth != Dp.Unspecified) Modifier.widthIn(max = bounds.maxWidth) else Modifier)\n"
            "    .fillMaxSize()\n"
        )
        self.assertEqual(find_width_in_before_fractional_fill_max_width(allowed_full_width), [])

        min_only = (
            "Modifier\n"
            "    .widthIn(min = 120.dp)\n"
            "    .fillMaxWidth(0.88f)\n"
        )
        self.assertEqual(find_width_in_before_fractional_fill_max_width(min_only), [])

        commented_and_string = (
            "// Modifier.widthIn(max = 420.dp).fillMaxWidth(0.88f)\n"
            'val example = "Modifier.widthIn(max = 260.dp).fillMaxWidth(0.62f)"\n'
        )
        self.assertEqual(find_width_in_before_fractional_fill_max_width(commented_and_string), [])

    # --- Invariant 5: Android 10 baseline Build.VERSION_CODES ---

    def test_android10_version_codes_rejects_o_omr1_p_q_and_allows_r_plus_and_comments(self) -> None:
        bad_source = (
            "val a = Build.VERSION_CODES.O\n"
            "val b = Build.VERSION_CODES.O_MR1\n"
            "val c = Build.VERSION_CODES.P\n"
            "val d = Build.VERSION_CODES.Q\n"
        )
        violations = find_android10_version_code_violations(
            bad_source, "app/src/main/kotlin/app/linkpoint/viewer/Legacy.kt"
        )
        self.assertEqual(len(violations), 4)
        self.assertIn("Legacy.kt:1:", violations[0])
        self.assertIn("Legacy.kt:4:", violations[3])

        good_source = (
            "// Build.VERSION_CODES.O is below minSdk 29\n"
            "/* Build.VERSION_CODES.Q */\n"
            'val doc = "Build.VERSION_CODES.P"\n'
            "val r = Build.VERSION_CODES.R\n"
            "val s = Build.VERSION_CODES.S\n"
            "val t = Build.VERSION_CODES.TIRAMISU\n"
        )
        self.assertEqual(
            find_android10_version_code_violations(
                good_source, "app/src/main/kotlin/app/linkpoint/viewer/Modern.kt"
            ),
            [],
        )

    # --- Invariant 6: Direct localized enum .label/.shortLabel and routine Copy suffix ---

    def test_raw_enum_label_and_routine_copy_rejects_unlocalized_usage_and_allows_string_res(self) -> None:
        bad_source = (
            "fun Sample(routine: QuickRoutine) {\n"
            "    Text(CameraMode.ORBIT.label)\n"
            "    Text(VideoResolution.HD_720P.shortLabel)\n"
            '    val copyName = "${routine.name} Copy"\n'
            "}\n"
        )
        violations = find_raw_enum_label_or_routine_copy_violations(bad_source, "SampleScreen.kt")
        self.assertEqual(len(violations), 3)
        self.assertIn("SampleScreen.kt:2:", violations[0])
        self.assertIn("SampleScreen.kt:3:", violations[1])
        self.assertIn("SampleScreen.kt:4:", violations[2])

        good_source = (
            "// CameraMode.ORBIT.label\n"
            '/* "${routine.name} Copy" */\n'
            "fun Safe(routine: QuickRoutine) {\n"
            "    Text(stringResource(CameraMode.ORBIT.labelRes()))\n"
            "    Text(stringResource(VideoResolution.HD_720P.labelRes))\n"
            "    val copyName = context.getString(R.string.automation_routine_copy_name, routine.name)\n"
            "}\n"
        )
        self.assertEqual(
            find_raw_enum_label_or_routine_copy_violations(good_source, "SafeScreen.kt"),
            [],
        )

    # --- Invariant 7: Fixed-dp RoundedCornerShape literals in UI screen files ---

    def test_fixed_dp_rounded_corner_shape_rejects_literals_in_screens(self) -> None:
        bad_source = (
            "val a = RoundedCornerShape(12.dp)\n"
            "val b = RoundedCornerShape(topStart = 8.dp, bottomEnd = 4.5.dp)\n"
        )
        violations = find_fixed_dp_rounded_corner_shape_violations(
            bad_source, "QuickPrefsDrawer.kt"
        )
        self.assertEqual(len(violations), 2)
        self.assertIn("QuickPrefsDrawer.kt:1:", violations[0])
        self.assertIn("QuickPrefsDrawer.kt:2:", violations[1])

    def test_fixed_dp_rounded_corner_shape_allows_tokens_components_theme_style_and_comments(self) -> None:
        raw_fixed = "val a = RoundedCornerShape(12.dp)\n"
        self.assertEqual(
            find_fixed_dp_rounded_corner_shape_violations(raw_fixed, "components/ThemedControls.kt"),
            [],
        )
        self.assertEqual(
            find_fixed_dp_rounded_corner_shape_violations(raw_fixed, "SettingsThemeStyle.kt"),
            [],
        )

        token_and_comments = (
            "// RoundedCornerShape(12.dp)\n"
            "/* RoundedCornerShape(8.dp) */\n"
            'val doc = "RoundedCornerShape(12.dp)"\n'
            "val ok1 = RoundedCornerShape(layout.cornerMedium)\n"
            "val ok2 = look.tileShape\n"
        )
        self.assertEqual(
            find_fixed_dp_rounded_corner_shape_violations(token_and_comments, "QuickPrefsDrawer.kt"),
            [],
        )

    # --- Invariant 8: DialogProperties decorFitsSystemWindows = false ---

    def test_dialog_properties_insets_rejects_missing_or_true_decor_fits_including_multiline(self) -> None:
        bad_source = (
            "fun Modal() {\n"
            "    val a = DialogProperties()\n"
            "    val b = androidx.compose.ui.window.DialogProperties(\n"
            "        usePlatformDefaultWidth = false,\n"
            "        dismissOnBackPress = false,\n"
            "    )\n"
            "    val c = DialogProperties(\n"
            "        usePlatformDefaultWidth = false,\n"
            "        decorFitsSystemWindows = true,\n"
            "    )\n"
            "}\n"
        )
        violations = find_dialog_properties_insets_violations(
            bad_source, "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateGate.kt"
        )
        self.assertEqual(len(violations), 3)
        self.assertIn("UpdateGate.kt:2:", violations[0])
        self.assertIn("UpdateGate.kt:3:", violations[1])
        self.assertIn("UpdateGate.kt:7:", violations[2])

    def test_dialog_properties_insets_allows_valid_calls_comments_strings_and_prefixed_names(self) -> None:
        good_source = (
            "// DialogProperties()\n"
            "/* DialogProperties(usePlatformDefaultWidth = false) */\n"
            'val doc = "DialogProperties(dismissOnBackPress = false)"\n'
            "fun Safe() {\n"
            "    val a = DialogProperties(decorFitsSystemWindows = false)\n"
            "    val b = androidx.compose.ui.window.DialogProperties(\n"
            "        usePlatformDefaultWidth = false,\n"
            "        decorFitsSystemWindows = false,\n"
            "    )\n"
            "    val c = CustomDialogProperties(usePlatformDefaultWidth = false)\n"
            "}\n"
        )
        self.assertEqual(
            find_dialog_properties_insets_violations(
                good_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeDialog.kt"
            ),
            [],
        )

    # --- Invariant 9: Scaffold explicit contentWindowInsets ---

    def test_scaffold_insets_rejects_missing_content_window_insets_including_multiline_and_nested(self) -> None:
        bad_source = (
            "fun Screen() {\n"
            "    Scaffold(\n"
            "        modifier = Modifier.fillMaxSize(),\n"
            "        containerColor = cs.surface,\n"
            "        topBar = {\n"
            "            InnerHelper(contentWindowInsets = safeAreaChromeInsets())\n"
            "        },\n"
            "    ) {}\n"
            "    androidx.compose.material3.Scaffold(containerColor = cs.surface) {}\n"
            "}\n"
        )
        violations = find_scaffold_insets_violations(
            bad_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/BrokenScreen.kt"
        )
        self.assertEqual(len(violations), 2)
        self.assertIn("BrokenScreen.kt:2:", violations[0])
        self.assertIn("BrokenScreen.kt:9:", violations[1])

    def test_scaffold_insets_allows_explicit_insets_comments_strings_and_prefixed_wrappers(self) -> None:
        good_source = (
            "// Scaffold(containerColor = cs.surface) {}\n"
            "/* Scaffold(modifier = Modifier.fillMaxSize()) {} */\n"
            'val doc = "Scaffold(containerColor = cs.surface)"\n'
            "fun Safe() {\n"
            "    Scaffold(\n"
            "        modifier = Modifier.fillMaxSize(),\n"
            "        contentWindowInsets = safeAreaChromeInsets(),\n"
            "    ) {}\n"
            "    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0)) {}\n"
            "    ShellScaffold(containerColor = cs.surface) {}\n"
            "}\n"
        )
        self.assertEqual(
            find_scaffold_insets_violations(
                good_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeScreen.kt"
            ),
            [],
        )

    # --- Invariant 10: Lifecycle-aware collectAsStateWithLifecycle ---

    def test_collect_as_state_rejects_unlisted_calls_and_allows_lifecycle_comments_and_strings(
        self,
    ) -> None:
        bad_source = (
            "fun Screen(flow: StateFlow<Int>, cold: Flow<String>) {\n"
            "    val a by flow.collectAsState()\n"
            "    val b by cold.collectAsState(initial = \"x\")\n"
            "}\n"
        )
        violations = find_collect_as_state_violations(
            bad_source,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/NewScreen.kt",
        )
        self.assertEqual(len(violations), 2)
        self.assertIn("NewScreen.kt:2:", violations[0])
        self.assertIn("collectAsStateWithLifecycle()", violations[0])
        self.assertIn("NewScreen.kt:3:", violations[1])

        good_source = (
            "// val a by flow.collectAsState()\n"
            "/* val b by cold.collectAsState(initial = 0) */\n"
            'val doc = "flow.collectAsState()"\n'
            "fun Safe(flow: StateFlow<Int>, cold: Flow<String>) {\n"
            "    val a by flow.collectAsStateWithLifecycle()\n"
            '    val b by cold.collectAsStateWithLifecycle(initialValue = "x")\n'
            "}\n"
        )
        violations = find_collect_as_state_violations(
            good_source,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeScreen.kt",
        )
        self.assertEqual(violations, [])

    def test_check_repo_rejects_collect_as_state_in_test_sources_while_ignoring_string_literals(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            test_dir = root / "app/src/test/kotlin/app/linkpoint/viewer/ui"
            test_dir.mkdir(parents=True)
            android_test_dir = root / "app/src/androidTest/kotlin/app/linkpoint/viewer/ui"
            android_test_dir.mkdir(parents=True)

            (ui_dir / "GoodMain.kt").write_text(
                "fun goodMain(f: StateFlow<Int>, src: String) {\n"
                "    val a by f.collectAsStateWithLifecycle()\n"
                '    val ok = !src.contains(".collectAsState()")\n'
                "    // f.collectAsState() in comment\n"
                "}\n",
                encoding="utf-8",
            )
            (ui_dir / "BadMain.kt").write_text(
                "fun badMain(f: StateFlow<Int>) {\n"
                "    val a by f.collectAsState()\n"
                "}\n",
                encoding="utf-8",
            )
            (test_dir / "GoodTest.kt").write_text(
                "fun goodTest(f: StateFlow<Int>, src: String) {\n"
                "    val a by f.collectAsStateWithLifecycle()\n"
                '    val ok = !src.contains(".collectAsState()")\n'
                "    // f.collectAsState() in comment\n"
                "}\n",
                encoding="utf-8",
            )
            (test_dir / "BadUnitTest.kt").write_text(
                "fun badUnitTest(f: StateFlow<Int>) {\n"
                "    val a by f.collectAsState()\n"
                "}\n",
                encoding="utf-8",
            )
            (android_test_dir / "BadAndroidTest.kt").write_text(
                "fun badAndroidTest(f: StateFlow<Int>) {\n"
                "    val a by f.collectAsState()\n"
                "}\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 3)
            self.assertTrue(
                any(
                    "app/src/main/kotlin/app/linkpoint/viewer/ui/BadMain.kt:2:" in v
                    and "collectAsStateWithLifecycle()" in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "app/src/test/kotlin/app/linkpoint/viewer/ui/BadUnitTest.kt:2:" in v
                    and "collectAsStateWithLifecycle()" in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "app/src/androidTest/kotlin/app/linkpoint/viewer/ui/BadAndroidTest.kt:2:" in v
                    and "collectAsStateWithLifecycle()" in v
                    for v in violations
                )
            )
            self.assertFalse(any("GoodMain.kt" in v for v in violations))
            self.assertFalse(any("GoodTest.kt" in v for v in violations))

    # --- Invariant 11: ThemedBottomSheet explicit archetype ---

    def test_themed_bottom_sheet_archetype_rejects_missing_including_multiline_and_nested(self) -> None:
        bad_source = (
            "fun Screen() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        paneTitleText = "Details",\n'
            "        headerActions = {\n"
            "            InnerSheet(archetype = AdaptiveSheetArchetype.CONTENT_READER)\n"
            "        },\n"
            "    ) {}\n"
            "    app.linkpoint.viewer.ui.components.ThemedBottomSheet(onDismissRequest = {}, title = \"A\") {}\n"
            "}\n"
        )
        violations = find_themed_bottom_sheet_archetype_violations(
            bad_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/UnmappedSheet.kt"
        )
        self.assertEqual(len(violations), 2)
        self.assertIn("UnmappedSheet.kt:2:", violations[0])
        self.assertIn("archetype", violations[0])
        self.assertIn("UnmappedSheet.kt:9:", violations[1])

    def test_themed_bottom_sheet_archetype_allows_explicit_fun_decl_comments_strings_and_prefixed(
        self,
    ) -> None:
        good_source = (
            "// ThemedBottomSheet(onDismissRequest = {}, title = \"Comment\") {}\n"
            "/* ThemedBottomSheet(onDismissRequest = {}, paneTitleText = \"Block\") {} */\n"
            'val doc = "ThemedBottomSheet(onDismissRequest = {})"\n'
            "fun ThemedBottomSheet(\n"
            "    onDismissRequest: () -> Unit,\n"
            ") {}\n"
            "fun Safe() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        title = "World Tools",\n'
            "        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,\n"
            "    ) {}\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        paneTitleText = "Reader",\n'
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        paneTitleText = "Studio",\n'
            "        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,\n"
            "    ) {}\n"
            "    CustomThemedBottomSheet(onDismissRequest = {}) {}\n"
            "}\n"
        )
        self.assertEqual(
            find_themed_bottom_sheet_archetype_violations(
                good_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeSheet.kt"
            ),
            [],
        )

    def test_themed_bottom_sheet_archetype_rejects_default_value(self) -> None:
        bad_source = (
            "fun Screen() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        title = "Fallback",\n'
            "        archetype = AdaptiveSheetArchetype.DEFAULT,\n"
            "    ) {}\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        paneTitleText = "Qualified",\n'
            "        archetype =\n"
            "            app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype.DEFAULT,\n"
            "    ) {}\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            '        paneTitleText = "Imported",\n'
            "        archetype = DEFAULT,\n"
            "    ) {}\n"
            "}\n"
        )
        violations = find_themed_bottom_sheet_archetype_violations(
            bad_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/DefaultSheet.kt"
        )
        self.assertEqual(len(violations), 3)
        self.assertIn("DefaultSheet.kt:2:", violations[0])
        self.assertIn("AdaptiveSheetArchetype.DEFAULT", violations[0])
        self.assertIn("DefaultSheet.kt:7:", violations[1])
        self.assertIn("DefaultSheet.kt:13:", violations[2])

    def test_world_hud_drawer_scope_rejects_non_allowlisted_2d_sheets_and_callers(self) -> None:
        bad_sheet = (
            "fun Wishlist() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,\n"
            "    ) {}\n"
            "}\n"
        )
        violations = find_world_hud_drawer_scope_violations(
            bad_sheet,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ShoppingWishlistDrawer.kt",
        )
        self.assertEqual(len(violations), 1)
        self.assertIn("ShoppingWishlistDrawer.kt:4:", violations[0])
        self.assertIn("WORLD_HUD_DRAWER", violations[0])

        bad_caller = (
            "fun Composer() {\n"
            "    ChatEmojiPickerSheet(\n"
            "        recentShortcodes = emptyList(),\n"
            "        onSelectEmoji = {},\n"
            "        onDismiss = {},\n"
            "        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,\n"
            "    )\n"
            "}\n"
        )
        caller_violations = find_world_hud_drawer_scope_violations(
            bad_caller,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ChatComposer.kt",
        )
        self.assertEqual(len(caller_violations), 1)
        self.assertIn("ChatComposer.kt:6:", caller_violations[0])

    def test_world_hud_drawer_scope_allows_world_files_and_ignores_comments_or_strings(self) -> None:
        world_source = (
            "fun WorldTools() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,\n"
            "    ) {}\n"
            "}\n"
        )
        for allowed_path in (
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldToolsMenuSheet.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldOverlaySheetHost.kt",
        ):
            self.assertIn(allowed_path, WORLD_HUD_DRAWER_ALLOWED_FILES)
            self.assertEqual(
                find_world_hud_drawer_scope_violations(world_source, allowed_path),
                [],
            )

        comment_only = (
            "// AdaptiveSheetArchetype.WORLD_HUD_DRAWER is only for World HUD drawers\n"
            'val note = "WORLD_HUD_DRAWER"\n'
            "fun Reader() {\n"
            "    ThemedBottomSheet(onDismissRequest = {}, archetype = AdaptiveSheetArchetype.CONTENT_READER) {}\n"
            "}\n"
        )
        self.assertEqual(
            find_world_hud_drawer_scope_violations(
                comment_only,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/Some2DSheet.kt",
            ),
            [],
        )

    # --- Invariant 12: Non-AutoMirrored directional icons & non-Filled families ---

    def test_material_icon_guardrail_rejects_non_automirrored_directional_and_non_filled(self) -> None:
        source = (
            "import androidx.compose.material.icons.outlined.StarBorder\n"
            "fun Sample() {\n"
            "    val a = Icons.Filled.ChevronRight\n"
            "    val b = Icons.Default.Close\n"
            "    val c = Icons.Outlined.StarBorder\n"
            "    val d = Icons.Filled.Undo\n"
            "}\n"
        )
        violations = find_material_icon_family_and_direction_violations(source, "SampleScreen.kt")
        self.assertEqual(len(violations), 5)
        self.assertIn("SampleScreen.kt:1:", violations[0])
        self.assertIn("Icons.Filled.ChevronRight", violations[1])
        self.assertIn("Icons.Default.Close", violations[2])
        self.assertIn("Icons.Outlined.StarBorder", violations[3])
        self.assertIn("Icons.Filled.Undo", violations[4])

    def test_material_icon_guardrail_allows_automirrored_filled_and_ltr_spatial_controls(self) -> None:
        source = (
            "// Icons.Filled.ChevronRight\n"
            'val note = "Icons.Outlined.StarBorder"\n'
            "fun Safe() {\n"
            "    val a = LinkpointIcons.Nav.ChevronRight\n"
            "    val b = Icons.AutoMirrored.Filled.KeyboardArrowRight\n"
            "    val c = Icons.Filled.KeyboardDoubleArrowLeft\n"
            "    val d = Icons.Filled.KeyboardDoubleArrowRight\n"
            "    val e = Icons.Filled.SwapHoriz\n"
            "    val f = Icons.Filled.Folder\n"
            "}\n"
        )
        self.assertEqual(
            find_material_icon_family_and_direction_violations(source, "SafeScreen.kt"),
            [],
        )

    # --- Invariant 13: Unconditional raw Icons.* ban ---

    def test_check_repo_rejects_raw_material_icons_in_viewer_ui_state(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / UI_KOTLIN_REL_PATH).mkdir(parents=True)
            state_ui_dir = root / "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui"
            state_ui_dir.mkdir(parents=True)
            (state_ui_dir / "NavigationModel.kt").write_text(
                "val icon = LinkpointIcons.Avatar.People\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

            (state_ui_dir / "NavigationModel.kt").write_text(
                "val icon = Icons.Filled.SwapHoriz\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 1)
            self.assertIn(
                "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/NavigationModel.kt:1:",
                violations[0],
            )
            self.assertIn("LinkpointIcons", violations[0])

    def test_raw_material_icons_rejects_all_raw_icons_and_suggests_registry_targets(self) -> None:
        rel_path = "app/src/main/kotlin/app/linkpoint/viewer/ui/SampleScreen.kt"
        registry_names = {
            "Folder": ("LinkpointIcons.Inventory.Folder",),
            "Person": ("LinkpointIcons.Avatar.Profile", "LinkpointIcons.Avatar.ResidentRound"),
        }
        source_mixed = "val a = Icons.Filled.Folder\nval b = Icons.Filled.Place\n"
        violations = find_raw_material_icons_violations(
            source_mixed,
            rel_path,
            registry_material_names=registry_names,
        )
        self.assertEqual(len(violations), 2)
        self.assertIn("Icons.Filled.Folder", violations[0])
        self.assertIn("icon-registry.v1.json", violations[0])
        self.assertIn("LinkpointIcons.Inventory.Folder", violations[0])
        self.assertIn("Icons.Filled.Place", violations[1])
        self.assertIn("LinkpointIcons", violations[1])

        self.assertEqual(
            find_raw_material_icons_violations(
                "val a = LinkpointIcons.Inventory.Folder\n",
                rel_path,
                registry_material_names=registry_names,
            ),
            [],
        )

    def test_check_repo_rejects_raw_material_icons_with_registry_suggestions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            registry_file = root / ICON_REGISTRY_REL_PATH
            registry_file.parent.mkdir(parents=True)
            registry_file.write_text(
                '{"schemaVersion": 1, "icons": ['
                '{"key": "inventory.folder", "semanticRole": "inventory", '
                '"androidMaterial": {"family": "Filled", "name": "Folder", "autoMirrored": false}}'
                "]}\n",
                encoding="utf-8",
            )
            (ui_dir / "SampleScreen.kt").write_text(
                "val a = LinkpointIcons.Inventory.Folder\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

            (ui_dir / "SampleScreen.kt").write_text(
                "val a = Icons.Filled.Folder\nval b = Icons.Filled.Place\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 2)
            self.assertIn("SampleScreen.kt:1:", violations[0])
            self.assertIn("icon-registry.v1.json", violations[0])
            self.assertIn("LinkpointIcons.Inventory.Folder", violations[0])
            self.assertIn("SampleScreen.kt:2:", violations[1])
            self.assertIn("LinkpointIcons", violations[1])

    def test_load_icon_registry_material_names_reads_live_registry(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        registry_path = repo_root / ICON_REGISTRY_REL_PATH
        mapping, errors = load_icon_registry_material_names(registry_path)
        self.assertEqual(errors, [])
        self.assertIn("Folder", mapping)
        self.assertIn("LinkpointIcons.Inventory.Folder", mapping["Folder"])
        self.assertIn("Person", mapping)
        self.assertEqual(
            mapping["Person"],
            ("LinkpointIcons.Avatar.Profile", "LinkpointIcons.Avatar.ResidentRound"),
        )

    # --- End-to-end check_repo on temporary directory ---

    def test_check_repo_scans_ui_and_main_trees(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "CleanScreen.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "fun Clean() {\n"
                "    ThemedModalDialog(\n"
                "        onDismissRequest = {},\n"
                "        properties = DialogProperties(decorFitsSystemWindows = false),\n"
                "    ) {}\n"
                "    Scaffold(contentWindowInsets = safeAreaChromeInsets()) {}\n"
                "    ThemedBottomSheet(\n"
                "        onDismissRequest = {},\n"
                '        paneTitleText = "Clean",\n'
                "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
                "    ) {}\n"
                "    ThemedIconButton(onClick = {}) {}\n"
                "    Modifier.widthIn(max = 460.dp).fillMaxWidth()\n"
                "}\n",
                encoding="utf-8",
            )
            main_dir = root / MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer"
            main_dir.mkdir(parents=True, exist_ok=True)
            (main_dir / "ModernApi.kt").write_text(
                "val ok = Build.VERSION_CODES.R\n",
                encoding="utf-8",
            )

            violations, ui_count, main_count = check_repo(root)
            self.assertEqual(violations, [])
            self.assertEqual(ui_count, 1)
            self.assertEqual(main_count, 2)

            # Introduce violations in main tree (outside viewer/ui)
            (main_dir / "LegacyApi.kt").write_text(
                "val bad = Build.VERSION_CODES.Q\n"
                "val badDialog = DialogProperties(usePlatformDefaultWidth = false)\n"
                "fun badScaffold() { Scaffold(containerColor = cs.surface) {} }\n"
                'fun badSheet() { ThemedBottomSheet(onDismissRequest = {}, title = "Missing") {} }\n',
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 4)
            self.assertTrue(any("Build.VERSION_CODES.Q" in v for v in violations))
            self.assertTrue(any("decorFitsSystemWindows = false" in v for v in violations))
            self.assertTrue(any("contentWindowInsets" in v for v in violations))
            self.assertTrue(any("ThemedBottomSheet" in v and "archetype" in v for v in violations))

    # --- Invariant 14: compose_stability.conf hygiene & :world coverage ---

    def test_is_package_level_wildcard_distinguishes_package_and_nested_type_wildcards(self) -> None:
        self.assertTrue(is_package_level_wildcard("app.linkpoint.core.model.*"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.viewer.world.*"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.viewer.**"))
        self.assertTrue(is_package_level_wildcard("*"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.core.model.AppearanceSyncState.*"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.core.model.AppearanceUploadStage.*"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.viewer.world.WorldStats"))

    def test_compose_stability_rejects_package_wildcards_and_excluded_mutable_classes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            world_dir = root / WORLD_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/world"
            world_dir.mkdir(parents=True)
            (world_dir / "Models.kt").write_text(
                "package app.linkpoint.viewer.world\n"
                "data class ReplayMicroVideoClip(val mp4Bytes: ByteArray, val durationMs: Long)\n"
                "data class MutableCameraRig(var yaw: Float)\n"
                "class WorldRenderer { var active: Boolean = false }\n"
                "data class WorldStats(val fps: Float)\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "// comment\n"
                "app.linkpoint.viewer.world.*\n"
                "app.linkpoint.core.model.TerrainInfo\n"
                "app.linkpoint.viewer.world.ReplayMicroVideoClip\n"
                "app.linkpoint.viewer.world.MutableCameraRig\n"
                "app.linkpoint.viewer.world.WorldRenderer\n"
                "app.linkpoint.viewer.world.WorldStats\n"
                "app.linkpoint.core.model.AppearanceSyncState.*\n",
                encoding="utf-8",
            )

            violations = find_compose_stability_config_violations(root, main_sources={})
            self.assertEqual(len(violations), 5)
            self.assertTrue(any("forbidden package-level wildcard" in v and "world.*" in v for v in violations))
            self.assertTrue(any("TerrainInfo" in v for v in violations))
            self.assertTrue(any("ReplayMicroVideoClip" in v for v in violations))
            self.assertTrue(any("MutableCameraRig" in v for v in violations))
            self.assertTrue(any("WorldRenderer" in v for v in violations))

    def test_compose_stability_enforces_immutable_world_composable_coverage(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            world_dir = root / WORLD_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/world"
            world_dir.mkdir(parents=True)
            (world_dir / "WorldModels.kt").write_text(
                "package app.linkpoint.viewer.world\n"
                "data class WorldStats(val fps: Float)\n"
                "data class HudOption(val id: String)\n"
                "data class ReplayMicroVideoClip(val mp4Bytes: ByteArray)\n"
                "data class SavedVideoClip(val displayName: String)\n",
                encoding="utf-8",
            )
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "HudOverlay.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.viewer.world.HudOption\n"
                "import app.linkpoint.viewer.world.ReplayMicroVideoClip\n"
                "import app.linkpoint.viewer.world.SavedVideoClip\n"
                "import app.linkpoint.viewer.world.WorldStats\n"
                "@Composable\n"
                "fun HudOverlay(\n"
                "    stats: WorldStats,\n"
                "    options: List<HudOption>,\n"
                "    clip: ReplayMicroVideoClip?,\n"
                "    onShare: (SavedVideoClip) -> Unit = {},\n"
                ") {}\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "app.linkpoint.viewer.world.WorldStats\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 1)
            self.assertIn("missing immutable :world model 'app.linkpoint.viewer.world.HudOption'", violations[0])
            self.assertIn("HudOverlay.kt:9", violations[0])

            # Adding HudOption clears the violation; ReplayMicroVideoClip (array-backed) and
            # SavedVideoClip (only in lambda parameter) are not required.
            _write_stability_conf(root, 
                "app.linkpoint.viewer.world.WorldStats\n"
                "app.linkpoint.viewer.world.HudOption\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

    def test_compose_stability_enforces_viewer_data_and_media_audio_models_and_sealed_types(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            viewer_data_dir = root / VIEWER_DATA_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/data"
            viewer_data_dir.mkdir(parents=True)
            (viewer_data_dir / "DataModels.kt").write_text(
                "package app.linkpoint.viewer.data\n"
                "sealed interface GroupSilenceRule {\n"
                "    data object Indefinite : GroupSilenceRule\n"
                "    data class SnoozedUntil(val expiresAtMs: Long) : GroupSilenceRule\n"
                "}\n"
                "data class OutfitTag(val value: String) {\n"
                "    companion object {\n"
                "        fun normalizeList(tags: List<OutfitTag>): List<OutfitTag> {\n"
                "            val out = ArrayList<OutfitTag>()\n"
                "            val seen = HashSet<String>()\n"
                "            return out\n"
                "        }\n"
                "    }\n"
                "}\n"
                "data class HudOverlayLayoutSettings(val positions: Map<String, Float>) {\n"
                "    fun withPos(key: String, value: Float): HudOverlayLayoutSettings {\n"
                "        val updated = LinkedHashMap(positions)\n"
                "        updated[key] = value\n"
                "        return copy(positions = updated)\n"
                "    }\n"
                "    companion object {\n"
                "        fun decode(): Map<String, Float> = LinkedHashMap()\n"
                "    }\n"
                "}\n",
                encoding="utf-8",
            )
            media_audio_dir = root / MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer"
            (media_audio_dir / "audio").mkdir(parents=True)
            (media_audio_dir / "voice").mkdir(parents=True)
            (media_audio_dir / "audio/SpatialAudioSpatializer.kt").write_text(
                "package app.linkpoint.viewer.audio\n"
                "data class SpatializerStatus(val isEnabled: Boolean = false)\n",
                encoding="utf-8",
            )
            (media_audio_dir / "voice/ChatVoiceDictationController.kt").write_text(
                "package app.linkpoint.viewer.voice\n"
                "sealed class DictationState {\n"
                "    data object Idle : DictationState()\n"
                "    data class Result(val text: String) : DictationState()\n"
                "}\n",
                encoding="utf-8",
            )
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "SampleScreen.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.viewer.data.GroupSilenceRule\n"
                "import app.linkpoint.viewer.data.HudOverlayLayoutSettings\n"
                "import app.linkpoint.viewer.data.OutfitTag\n"
                "import app.linkpoint.viewer.voice.DictationState\n"
                "@Composable\n"
                "fun SampleScreen(\n"
                "    rule: GroupSilenceRule?,\n"
                "    tags: List<OutfitTag>,\n"
                "    layout: HudOverlayLayoutSettings,\n"
                "    dictation: DictationState,\n"
                "    spatializer: app.linkpoint.viewer.audio.SpatializerStatus,\n"
                ") {}\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "app.linkpoint.viewer.data.GroupSilenceRule\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 5)
            self.assertTrue(
                any(
                    "missing sealed subtype wildcard 'app.linkpoint.viewer.data.GroupSilenceRule.*'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :viewer-data model 'app.linkpoint.viewer.data.OutfitTag'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :viewer-data model 'app.linkpoint.viewer.data.HudOverlayLayoutSettings'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :media-audio model 'app.linkpoint.viewer.voice.DictationState'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :media-audio model 'app.linkpoint.viewer.audio.SpatializerStatus'"
                    in v
                    for v in violations
                )
            )

            # Listing all models plus sealed wildcards clears every violation.
            _write_stability_conf(root, 
                "app.linkpoint.viewer.data.GroupSilenceRule\n"
                "app.linkpoint.viewer.data.GroupSilenceRule.*\n"
                "app.linkpoint.viewer.data.HudOverlayLayoutSettings\n"
                "app.linkpoint.viewer.data.OutfitTag\n"
                "app.linkpoint.viewer.audio.SpatializerStatus\n"
                "app.linkpoint.viewer.voice.DictationState\n"
                "app.linkpoint.viewer.voice.DictationState.*\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

    def test_compose_stability_rejects_saf_document_read_result_and_decoded_map_tile(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            viewer_data_dir = root / VIEWER_DATA_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/data"
            viewer_data_dir.mkdir(parents=True)
            (viewer_data_dir / "ExcludedModels.kt").write_text(
                "package app.linkpoint.viewer.data\n"
                "sealed interface SafDocumentReadResult {\n"
                "    data class Success(val displayName: String, val bytes: ByteArray) : SafDocumentReadResult\n"
                "}\n"
                "data class DecodedMapTile(val bitmap: Bitmap, val byteSize: Long)\n",
                encoding="utf-8",
            )
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "PreviewScreen.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.viewer.data.DecodedMapTile\n"
                "import app.linkpoint.viewer.data.SafDocumentReadResult\n"
                "@Composable\n"
                "fun PreviewScreen(tile: DecodedMapTile?, doc: SafDocumentReadResult?) {}\n",
                encoding="utf-8",
            )
            # Leaving excluded types out of compose_stability.conf must not raise missing-model errors.
            _write_stability_conf(root, "// empty\n", encoding="utf-8")
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

            # Adding SafDocumentReadResult or DecodedMapTile must be rejected.
            _write_stability_conf(root, 
                "app.linkpoint.viewer.data.SafDocumentReadResult\n"
                "app.linkpoint.viewer.data.SafDocumentReadResult.*\n"
                "app.linkpoint.viewer.data.DecodedMapTile\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 3)
            self.assertTrue(any("SafDocumentReadResult'" in v for v in violations))
            self.assertTrue(any("SafDocumentReadResult.*'" in v for v in violations))
            self.assertTrue(any("DecodedMapTile'" in v for v in violations))

    def test_check_repo_scans_world_main_tree_for_android10_version_codes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "CleanScreen.kt").write_text(
                "package app.linkpoint.viewer.ui\nfun Clean() {}\n",
                encoding="utf-8",
            )
            world_dir = root / WORLD_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/world"
            world_dir.mkdir(parents=True)
            (world_dir / "ModernWorldApi.kt").write_text(
                "package app.linkpoint.viewer.world\n"
                "val ok = Build.VERSION_CODES.R\n",
                encoding="utf-8",
            )

            violations, ui_count, main_count = check_repo(root)
            self.assertEqual(violations, [])
            self.assertEqual(ui_count, 1)
            self.assertEqual(main_count, 2)

            for code in ("O", "O_MR1", "P", "Q"):
                with self.subTest(version_code=code):
                    legacy_file = world_dir / "LegacyWorldApi.kt"
                    legacy_file.write_text(
                        "package app.linkpoint.viewer.world\n"
                        f"val bad = Build.VERSION_CODES.{code}\n",
                        encoding="utf-8",
                    )
                    violations, _, scanned_main_count = check_repo(root)
                    self.assertEqual(scanned_main_count, 3)
                    self.assertEqual(len(violations), 1)
                    self.assertIn(
                        "world/src/main/kotlin/app/linkpoint/viewer/world/LegacyWorldApi.kt:2:",
                        violations[0],
                    )
                    self.assertIn(f"Build.VERSION_CODES.{code}", violations[0])

    def test_check_repo_scans_viewer_data_and_media_audio_for_android10_version_codes(self) -> None:
        module_cases = (
            (
                "viewer-data",
                VIEWER_DATA_MAIN_KOTLIN_REL_PATH,
                "app/linkpoint/viewer/data",
                "app.linkpoint.viewer.data",
            ),
            (
                "media-audio",
                MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH,
                "app/linkpoint/viewer/audio",
                "app.linkpoint.viewer.audio",
            ),
            (
                "viewer-host",
                VIEWER_HOST_MAIN_KOTLIN_REL_PATH,
                "app/linkpoint/viewer",
                "app.linkpoint.viewer",
            ),
        )
        for module_name, rel_root, pkg_dir, pkg_name in module_cases:
            with self.subTest(module=module_name):
                with tempfile.TemporaryDirectory() as tmp:
                    root = Path(tmp)
                    ui_dir = root / UI_KOTLIN_REL_PATH
                    ui_dir.mkdir(parents=True)
                    (ui_dir / "CleanScreen.kt").write_text(
                        "package app.linkpoint.viewer.ui\nfun Clean() {}\n",
                        encoding="utf-8",
                    )
                    mod_dir = root / rel_root / pkg_dir
                    mod_dir.mkdir(parents=True)
                    (mod_dir / "ModernApi.kt").write_text(
                        f"package {pkg_name}\n"
                        "val ok = Build.VERSION_CODES.R\n",
                        encoding="utf-8",
                    )

                    violations, ui_count, main_count = check_repo(root)
                    self.assertEqual(violations, [])
                    self.assertEqual(ui_count, 1)
                    self.assertEqual(main_count, 2)

                    for code in ("O", "O_MR1", "P", "Q"):
                        with self.subTest(module=module_name, version_code=code):
                            legacy_file = mod_dir / "LegacyApi.kt"
                            legacy_file.write_text(
                                f"package {pkg_name}\n"
                                f"val bad = Build.VERSION_CODES.{code}\n",
                                encoding="utf-8",
                            )
                            violations, _, scanned_main_count = check_repo(root)
                            self.assertEqual(scanned_main_count, 3)
                            self.assertEqual(len(violations), 1)
                            self.assertIn(
                                f"{rel_root.as_posix()}/{pkg_dir}/LegacyApi.kt:2:",
                                violations[0],
                            )
                            self.assertIn(f"Build.VERSION_CODES.{code}", violations[0])

    def test_compose_stability_rejects_mutable_viewer_data_and_media_audio_classes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            vd_dir = root / VIEWER_DATA_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/data"
            vd_dir.mkdir(parents=True)
            (vd_dir / "ViewerDataModels.kt").write_text(
                "package app.linkpoint.viewer.data\n"
                "data class StreamBookmark(val title: String)\n"
                "data class MutableDraft(var body: String)\n"
                "class InMemoryProfileLruStore { private var size: Int = 0 }\n",
                encoding="utf-8",
            )
            ma_dir = root / MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/audio"
            ma_dir.mkdir(parents=True)
            (ma_dir / "MediaAudioModels.kt").write_text(
                "package app.linkpoint.viewer.audio\n"
                "data class AudioSettings(val masterVolume: Float)\n"
                "data class RawPcmFrame(val samples: ByteArray)\n"
                "class ParcelAudioPlayer { var playing: Boolean = false }\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "app.linkpoint.viewer.data.StreamBookmark\n"
                "app.linkpoint.viewer.data.MutableDraft\n"
                "app.linkpoint.viewer.data.InMemoryProfileLruStore\n"
                "app.linkpoint.viewer.audio.AudioSettings\n"
                "app.linkpoint.viewer.audio.RawPcmFrame\n"
                "app.linkpoint.viewer.audio.ParcelAudioPlayer\n",
                encoding="utf-8",
            )

            violations = find_compose_stability_config_violations(root, main_sources={})
            self.assertEqual(len(violations), 4)
            self.assertTrue(any("MutableDraft" in v for v in violations))
            self.assertTrue(any("InMemoryProfileLruStore" in v for v in violations))
            self.assertTrue(any("RawPcmFrame" in v for v in violations))
            self.assertTrue(any("ParcelAudioPlayer" in v for v in violations))

    def test_compose_stability_enforces_immutable_viewer_data_and_media_audio_coverage(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            vd_dir = root / VIEWER_DATA_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/data"
            vd_dir.mkdir(parents=True)
            (vd_dir / "ViewerDataModels.kt").write_text(
                "package app.linkpoint.viewer.data\n"
                "data class StreamBookmark(val title: String)\n"
                "data class SavedAccountProfile(val handle: String)\n"
                "data class MutableDraft(var body: String)\n",
                encoding="utf-8",
            )
            ma_dir = root / MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/audio"
            ma_dir.mkdir(parents=True)
            (ma_dir / "MediaAudioModels.kt").write_text(
                "package app.linkpoint.viewer.audio\n"
                "data class AudioSettings(val masterVolume: Float)\n"
                "data class SoundRadarBlip(val bearingDeg: Float)\n"
                "data class RawPcmFrame(val samples: ByteArray)\n",
                encoding="utf-8",
            )
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "MediaAndDataPanel.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.viewer.audio.AudioSettings\n"
                "import app.linkpoint.viewer.audio.RawPcmFrame\n"
                "import app.linkpoint.viewer.audio.SoundRadarBlip\n"
                "import app.linkpoint.viewer.data.MutableDraft\n"
                "import app.linkpoint.viewer.data.SavedAccountProfile\n"
                "import app.linkpoint.viewer.data.StreamBookmark\n"
                "@Composable\n"
                "fun MediaAndDataPanel(\n"
                "    bookmark: StreamBookmark,\n"
                "    settings: AudioSettings,\n"
                "    blips: List<SoundRadarBlip>,\n"
                "    draft: MutableDraft,\n"
                "    pcm: RawPcmFrame?,\n"
                "    onSelectAccount: (SavedAccountProfile) -> Unit = {},\n"
                ") {}\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "app.linkpoint.viewer.audio.AudioSettings\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 2)
            self.assertIn(
                "missing immutable :media-audio model 'app.linkpoint.viewer.audio.SoundRadarBlip'",
                violations[0],
            )
            self.assertIn("MediaAndDataPanel.kt:12", violations[0])
            self.assertIn(
                "missing immutable :viewer-data model 'app.linkpoint.viewer.data.StreamBookmark'",
                violations[1],
            )
            self.assertIn("MediaAndDataPanel.kt:10", violations[1])

            _write_stability_conf(root, 
                "app.linkpoint.viewer.audio.AudioSettings\n"
                "app.linkpoint.viewer.audio.SoundRadarBlip\n"
                "app.linkpoint.viewer.data.StreamBookmark\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

    def test_compose_stability_enforces_viewer_contracts_models_and_excludes_byte_arrays(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            vc_world_dir = (
                root / VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/world"
            )
            vc_world_dir.mkdir(parents=True)
            (vc_world_dir / "GraphicsQualityContracts.kt").write_text(
                "package app.linkpoint.viewer.world\n"
                "data class GraphicsQualitySnapshot(val drawDistanceMeters: Float)\n"
                "data class SavedGraphicsPreset(val name: String, val snapshot: GraphicsQualitySnapshot)\n",
                encoding="utf-8",
            )
            (vc_world_dir / "MultiHudState.kt").write_text(
                "package app.linkpoint.viewer.world\n"
                "sealed interface HudStableKey {\n"
                "    data class Local(val localId: Long) : HudStableKey\n"
                "}\n",
                encoding="utf-8",
            )
            vc_data_dir = (
                root / VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/data"
            )
            vc_data_dir.mkdir(parents=True)
            (vc_data_dir / "OutfitAppearanceSnapshot.kt").write_text(
                "package app.linkpoint.viewer.data\n"
                "data class SnapshotVec3(val x: Float, val y: Float, val z: Float)\n"
                "data class SnapshotAttachment(val localId: Long, val textureEntryBytes: ByteArray = ByteArray(0))\n"
                "data class OutfitAppearanceSnapshot(val gridKey: String, val visualParams: ByteArray = ByteArray(0))\n",
                encoding="utf-8",
            )
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "ContractsPanel.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.viewer.data.OutfitAppearanceSnapshot\n"
                "import app.linkpoint.viewer.data.SnapshotAttachment\n"
                "import app.linkpoint.viewer.data.SnapshotVec3\n"
                "import app.linkpoint.viewer.world.GraphicsQualitySnapshot\n"
                "import app.linkpoint.viewer.world.HudStableKey\n"
                "import app.linkpoint.viewer.world.SavedGraphicsPreset\n"
                "@Composable\n"
                "fun ContractsPanel(\n"
                "    snapshot: GraphicsQualitySnapshot,\n"
                "    presets: List<SavedGraphicsPreset>,\n"
                "    hudKey: HudStableKey,\n"
                "    vec: SnapshotVec3,\n"
                "    outfit: OutfitAppearanceSnapshot?,\n"
                "    attachment: SnapshotAttachment?,\n"
                ") {}\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "app.linkpoint.viewer.world.HudStableKey\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 4)
            self.assertTrue(
                any(
                    "missing immutable :viewer-contracts model 'app.linkpoint.viewer.world.GraphicsQualitySnapshot'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :viewer-contracts model 'app.linkpoint.viewer.world.SavedGraphicsPreset'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :viewer-contracts model 'app.linkpoint.viewer.data.SnapshotVec3'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing sealed subtype wildcard 'app.linkpoint.viewer.world.HudStableKey.*'"
                    in v
                    for v in violations
                )
            )

            # Listing all immutable models + sealed wildcard clears every violation
            # while leaving ByteArray-backed OutfitAppearanceSnapshot & SnapshotAttachment excluded.
            _write_stability_conf(root, 
                "app.linkpoint.viewer.data.SnapshotVec3\n"
                "app.linkpoint.viewer.world.GraphicsQualitySnapshot\n"
                "app.linkpoint.viewer.world.HudStableKey\n"
                "app.linkpoint.viewer.world.HudStableKey.*\n"
                "app.linkpoint.viewer.world.SavedGraphicsPreset\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(violations, [])

            # Adding ByteArray-backed OutfitAppearanceSnapshot or SnapshotAttachment must be rejected.
            _write_stability_conf(root, 
                "app.linkpoint.viewer.data.OutfitAppearanceSnapshot\n"
                "app.linkpoint.viewer.data.SnapshotAttachment\n"
                "app.linkpoint.viewer.data.SnapshotVec3\n"
                "app.linkpoint.viewer.world.GraphicsQualitySnapshot\n"
                "app.linkpoint.viewer.world.HudStableKey\n"
                "app.linkpoint.viewer.world.HudStableKey.*\n"
                "app.linkpoint.viewer.world.SavedGraphicsPreset\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 2)
            self.assertTrue(any("OutfitAppearanceSnapshot'" in v for v in violations))
            self.assertTrue(any("SnapshotAttachment'" in v for v in violations))

    def test_world_modal_tool_sheet_scroll_contract(self) -> None:
        from check_kotlin_source_invariants import (
            find_world_modal_tool_sheet_scroll_contract_violations,
        )

        host_src = """
package app.linkpoint.viewer.ui

@Composable
fun WorldOverlaySheetHost() {
    WorldModalToolSheet(onDismissRequest = {}) {
        when (activeTool) {
            ActiveWorldTool.TOOLS_MENU -> WorldToolsMenuSheetContent()
            else -> Box {
                when (activeTool) {
                    ActiveWorldTool.SCROLLABLE -> ScrollableToolSheet(embeddedInSheet = true)
                    ActiveWorldTool.LAZY -> WeightedLazyToolSheet(embeddedInSheet = true)
                    ActiveWorldTool.ADAPTIVE_LAZY -> AdaptiveLazyToolSheet(embeddedInSheet = true)
                    ActiveWorldTool.VERTICAL -> VerticalScrollToolSheet()
                    ActiveWorldTool.DELEGATED -> DelegatedToolSheet(embeddedInSheet = true)
                    else -> Unit
                }
            }
        }
    }
}
"""
        valid_ui = {
            "WorldOverlaySheetHost.kt": host_src,
            "ScrollableToolSheet.kt": """
@Composable
fun ScrollableToolSheet(embeddedInSheet: Boolean = false) {
    ThemedToolPanel(title = "S", scrollableBody = true, embeddedInSheet = embeddedInSheet) {
        Text("ok")
    }
}
""",
            "WeightedLazyToolSheet.kt": """
@Composable
fun WeightedLazyToolSheet(embeddedInSheet: Boolean = false) {
    ThemedToolPanel(title = "L", embeddedInSheet = embeddedInSheet) {
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            item { Text("ok") }
        }
    }
}
""",
            "AdaptiveLazyToolSheet.kt": """
@Composable
fun AdaptiveLazyToolSheet(embeddedInSheet: Boolean = false) {
    ThemedToolPanel(title = "A", embeddedInSheet = embeddedInSheet) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveSheetListHeight(
                    columnScope = this,
                    phoneMaxHeight = 360.dp,
                    useWeightOnBottomSheet = true,
                ),
        ) {
            item { Text("ok") }
        }
    }
}
""",
            "VerticalScrollToolSheet.kt": """
@Composable
fun VerticalScrollToolSheet() {
    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Text("ok")
    }
}
""",
            "DelegatedToolSheet.kt": """
@Composable
fun DelegatedToolSheet(embeddedInSheet: Boolean = false) {
    DelegatedToolSheetContent(embeddedInSheet = embeddedInSheet)
}
@Composable
internal fun DelegatedToolSheetContent(embeddedInSheet: Boolean = false) {
    ThemedToolPanel(title = "D", scrollableBody = embeddedInSheet, embeddedInSheet = embeddedInSheet) {
        Text("ok")
    }
}
""",
        }
        self.assertEqual(find_world_modal_tool_sheet_scroll_contract_violations(valid_ui), [])

        # Omitting both scrollableBody = true and a weighted LazyColumn must fail.
        broken_ui = dict(valid_ui)
        broken_ui["ScrollableToolSheet.kt"] = """
@Composable
fun ScrollableToolSheet(embeddedInSheet: Boolean = false) {
    ThemedToolPanel(title = "S", embeddedInSheet = embeddedInSheet) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
            item { Text("unweighted") }
        }
    }
}
"""
        violations = find_world_modal_tool_sheet_scroll_contract_violations(broken_ui)
        self.assertEqual(len(violations), 1)
        self.assertIn("ActiveWorldTool.SCROLLABLE", violations[0])
        self.assertIn("ScrollableToolSheet", violations[0])

        # Relocating WorldModalToolSheet(...) into a companion host file must still enforce the contract
        # and must not be confused by a `fun WorldModalToolSheet(...)` declaration elsewhere.
        relocated_ui = {
            "WorldModalToolSheet.kt": """
@Composable
fun WorldModalToolSheet(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    content()
}
""",
            "WorldModalToolSheetHost.kt": host_src,
            **{k: v for k, v in broken_ui.items() if k != "WorldOverlaySheetHost.kt"},
        }
        relocated_violations = find_world_modal_tool_sheet_scroll_contract_violations(relocated_ui)
        self.assertEqual(len(relocated_violations), 1)
        self.assertIn("WorldModalToolSheetHost.kt", relocated_violations[0])
        self.assertIn("ActiveWorldTool.SCROLLABLE", relocated_violations[0])
        self.assertIn("ScrollableToolSheet", relocated_violations[0])

    def test_filament_effective_draw_distance_wiring_contract(self) -> None:
        from check_kotlin_source_invariants import (
            find_filament_effective_draw_distance_violations,
        )

        particle_rel = (
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererParticleDelegate.kt"
        )
        scene_sync_frame_rel = (
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncFrameUpdate.kt"
        )
        scene_sync_objects_rel = (
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncObjects.kt"
        )
        env_rel = (
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererEnvironmentDelegate.kt"
        )

        valid_sources = {
            particle_rel: """
fun stepParticles(dt: Float) {
    particleStepCoordinator.step(
        dt = dt,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
    )
}
""",
            scene_sync_frame_rel: """
fun sync() {
    gizmoController.updateFrame(
        nearPlane = CAMERA_NEAR,
        farPlane = effectiveDrawDistanceMeters(),
    )
}
""",
            scene_sync_objects_rel: """
fun syncPreload() {
    predictivePreloadCoordinator.scheduleAsync(
        drawDistanceMeters = effectiveDrawDistanceMeters(),
    )
    predictivePreloadCoordinator.run(
        drawDistanceMeters = effectiveDrawDistanceMeters(),
    )
}
""",
            env_rel: """
fun syncAuroraFog(aurora: AuroraAtmosphereFrame) {
    val effectiveDrawDistance = effectiveDrawDistanceMeters()
    FilamentRenderPolicy.resolveViewFog(
        auroraFrame = aurora,
        drawDistanceMeters = effectiveDrawDistance,
    )
    FilamentRenderPolicy.resolveAerialFog(
        auroraFrame = aurora,
        drawDistanceMeters = effectiveDrawDistance,
    )
}
""",
        }
        self.assertEqual(find_filament_effective_draw_distance_violations(valid_sources), [])

        # Regressing any of the four paths back to raw drawDistanceMeters must be flagged.
        broken_sources = {
            particle_rel: """
fun stepParticles(dt: Float) {
    particleStepCoordinator.step(
        dt = dt,
        drawDistanceMeters = drawDistanceMeters,
    )
}
""",
            scene_sync_frame_rel: """
fun sync() {
    gizmoController.updateFrame(
        nearPlane = CAMERA_NEAR,
        farPlane = drawDistanceMeters,
    )
}
""",
            scene_sync_objects_rel: """
fun syncPreload() {
    predictivePreloadCoordinator.scheduleAsync(
        drawDistanceMeters = drawDistanceMeters,
    )
    predictivePreloadCoordinator.run(
        drawDistanceMeters = drawDistanceMeters,
    )
}
""",
            env_rel: """
fun syncAuroraFog(aurora: AuroraAtmosphereFrame) {
    FilamentRenderPolicy.resolveViewFog(
        auroraFrame = aurora,
        drawDistanceMeters = drawDistanceMeters,
    )
    FilamentRenderPolicy.resolveAerialFog(
        auroraFrame = aurora,
        drawDistanceMeters = drawDistanceMeters,
    )
}
""",
        }
        violations = find_filament_effective_draw_distance_violations(broken_sources)
        self.assertEqual(len(violations), 6)
        self.assertTrue(any("particleStepCoordinator.step" in v for v in violations))
        self.assertTrue(any("gizmoController.updateFrame" in v for v in violations))
        self.assertTrue(any("predictivePreloadCoordinator.scheduleAsync" in v for v in violations))
        self.assertTrue(any("predictivePreloadCoordinator.run" in v for v in violations))
        self.assertTrue(any("FilamentRenderPolicy.resolveViewFog" in v for v in violations))
        self.assertTrue(any("FilamentRenderPolicy.resolveAerialFog" in v for v in violations))

    # --- Invariant 18: CREATIVE_STUDIO sheet LocalAdaptiveSheetSpec / allowlist ---

    def test_creative_studio_sheet_rejects_unallowlisted_single_column_sheet(self) -> None:
        sources = {
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PickerSheet.kt": (
                "fun PickerSheet() {\n"
                "    ThemedBottomSheet(\n"
                "        onDismissRequest = {},\n"
                "        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,\n"
                "    ) {\n"
                "        Text(\"Single column picker\")\n"
                "    }\n"
                "}\n"
            ),
        }
        violations = find_creative_studio_sheet_spec_usage_violations(
            sources,
            allowlist=frozenset(),
        )
        self.assertEqual(len(violations), 1)
        self.assertIn("PickerSheet.kt:2:", violations[0])
        self.assertIn("LocalAdaptiveSheetSpec.current", violations[0])

    def test_creative_studio_sheet_allows_spec_readers_and_explicit_allowlist_and_rejects_stale(
        self,
    ) -> None:
        spec_reader = "app/src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveStudioSheet.kt"
        allowlisted_studio = "app/src/main/kotlin/app/linkpoint/viewer/ui/AllowlistedStudioSheet.kt"
        stale_entry = "app/src/main/kotlin/app/linkpoint/viewer/ui/ReclassifiedPickerSheet.kt"
        sources = {
            spec_reader: (
                "fun AdaptiveStudioSheet() {\n"
                "    ThemedBottomSheet(\n"
                "        onDismissRequest = {},\n"
                "        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,\n"
                "    ) {\n"
                "        val spec = LocalAdaptiveSheetSpec.current\n"
                "    }\n"
                "}\n"
            ),
            allowlisted_studio: (
                "fun AllowlistedStudioSheet() {\n"
                "    ThemedBottomSheet(\n"
                "        onDismissRequest = {},\n"
                "        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,\n"
                "    ) {}\n"
                "}\n"
            ),
            stale_entry: (
                "fun ReclassifiedPickerSheet() {\n"
                "    ThemedBottomSheet(\n"
                "        onDismissRequest = {},\n"
                "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
                "    ) {}\n"
                "}\n"
            ),
        }
        self.assertEqual(
            find_creative_studio_sheet_spec_usage_violations(
                sources,
                allowlist=frozenset({allowlisted_studio}),
            ),
            [],
        )
        stale_violations = find_creative_studio_sheet_spec_usage_violations(
            sources,
            allowlist=frozenset({allowlisted_studio, spec_reader, stale_entry}),
        )
        self.assertEqual(len(stale_violations), 2)
        self.assertTrue(any(spec_reader in v and "stale" in v for v in stale_violations))
        self.assertTrue(any(stale_entry in v and "stale" in v for v in stale_violations))

    def test_creative_studio_reads_are_scoped_to_each_sheet_content(self) -> None:
        path = "app/src/main/kotlin/app/linkpoint/viewer/ui/Studio.kt"
        source = (
            "fun Unrelated() { val spec = LocalAdaptiveSheetSpec.current }\n"
            "fun Studio() {\n"
            "    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO) {\n"
            "        val spec = LocalAdaptiveSheetSpec.current\n"
            "    }\n"
            "    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,\n"
            "        onDismissRequest = { val spec = LocalAdaptiveSheetSpec.current }) {}\n"
            "}\n"
        )
        violations = find_creative_studio_sheet_spec_usage_violations(
            {path: source}, allowlist=frozenset()
        )
        self.assertEqual(len(violations), 1)
        self.assertIn(f"{path}:6:", violations[0])
        self.assertEqual(
            find_creative_studio_sheet_spec_usage_violations(
                {path: source}, allowlist=frozenset({path})
            ),
            [],
        )

    def test_creative_studio_accepts_named_content_and_rejects_deleted_allowlist(self) -> None:
        path = "app/src/main/kotlin/app/linkpoint/viewer/ui/Studio.kt"
        removed = "app/src/main/kotlin/app/linkpoint/viewer/ui/RemovedStudio.kt"
        source = (
            "ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,\n"
            "    content = { val spec = LocalAdaptiveSheetSpec.current })\n"
        )
        violations = find_creative_studio_sheet_spec_usage_violations(
            {path: source}, allowlist=frozenset({removed})
        )
        self.assertEqual(len(violations), 1)
        self.assertIn(removed, violations[0])
        self.assertIn("stale", violations[0])

    def test_nested_sheet_read_does_not_credit_enclosing_sheet(self) -> None:
        path = "app/src/main/kotlin/app/linkpoint/viewer/ui/Studio.kt"
        source = (
            "ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO) {\n"
            "    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO) {\n"
            "        val spec = LocalAdaptiveSheetSpec.current\n"
            "    }\n"
            "}\n"
        )
        violations = find_creative_studio_sheet_spec_usage_violations(
            {path: source}, allowlist=frozenset()
        )
        self.assertEqual(len(violations), 1)
        self.assertIn(f"{path}:1:", violations[0])

    def test_real_repo_overlay_archetype_reclassifications_and_allowlist_pass(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        self.assertNotIn(
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/ChangeThumbnailSheet.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )
        change_thumb = (
            repo_root / "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/ChangeThumbnailSheet.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveSheetArchetype.CONTENT_READER", change_thumb)
        self.assertNotIn("archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO", change_thumb)

        roleplay_ui = (
            repo_root / "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/RoleplayStudioUi.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO", roleplay_ui)
        self.assertIn("LocalAdaptiveSheetSpec.current", roleplay_ui)
        self.assertNotIn(
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/RoleplayStudioUi.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )

        routines = (
            repo_root / "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/RoutinesAndRulesScreen.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveSheetArchetype.CONTENT_READER", routines)
        self.assertNotIn("archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO", routines)
        self.assertNotIn(
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/RoutinesAndRulesScreen.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )

        shared_media = (
            repo_root / "app/src/main/kotlin/app/linkpoint/viewer/ui/SharedMediaSheet.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO", shared_media)
        self.assertIn("LocalAdaptiveSheetSpec.current", shared_media)
        self.assertNotIn(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/SharedMediaSheet.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )

        area_search = (
            repo_root / "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchPanel.kt"
        ).read_text(encoding="utf-8")
        self.assertIn(
            "AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE = AdaptiveSheetArchetype.CONTENT_READER",
            area_search,
        )
        self.assertNotIn("AdaptiveSheetArchetype.CREATIVE_STUDIO", area_search)
        self.assertNotIn(
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchPanel.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )

        area_search_dialogs_host = (
            repo_root / "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchDialogsHost.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE", area_search_dialogs_host)
        self.assertNotIn("AdaptiveSheetArchetype.CREATIVE_STUDIO", area_search_dialogs_host)
        self.assertNotIn(
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchDialogsHost.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )
        self.assertEqual(CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST, frozenset())

        link_manager = (
            repo_root / "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryLinkManagerSheet.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO", link_manager)
        self.assertIn("LocalAdaptiveSheetSpec.current", link_manager)
        self.assertNotIn(
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryLinkManagerSheet.kt",
            CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
        )

        pose_dialog = (
            repo_root / "app/src/main/kotlin/app/linkpoint/viewer/ui/poser/PoseCaptureDialog.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO", pose_dialog)

        backup_dialog = (
            repo_root / "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/ObjectBackupExportDialog.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO", backup_dialog)

    # --- Invariant 20: LocalConfiguration.current.screenWidthDp / screenHeightDp ---

    def test_local_config_screen_dimensions_rejected_and_comments_ignored(self) -> None:
        source = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            "    val w = LocalConfiguration.current.screenWidthDp\n"
            "    val h = LocalConfiguration.current.screenHeightDp\n"
            "    val windowClass = currentLinkpointWindowClass()\n"
            "    // LocalConfiguration.current.screenWidthDp\n"
            '    val doc = "LocalConfiguration.current.screenWidthDp"\n'
            "}\n"
        )
        violations = find_local_config_screen_dimension_violations(source, "SampleScreen.kt")
        self.assertEqual(len(violations), 2)
        self.assertIn("SampleScreen.kt:3:", violations[0])
        self.assertIn("SampleScreen.kt:4:", violations[1])

    def test_compose_stability_enforces_viewer_host_models_and_excludes_arrays(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            vh_dir = root / VIEWER_HOST_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer"
            vh_dir.mkdir(parents=True)
            (vh_dir / "ViewerHostModels.kt").write_text(
                "package app.linkpoint.viewer\n"
                "data class DisconnectNotice(val message: String)\n"
                "sealed interface CacheOperationState {\n"
                "    data object Idle : CacheOperationState\n"
                "}\n"
                "data class McpUiCaptureResult(val pngBytes: ByteArray)\n",
                encoding="utf-8",
            )
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "ViewerHostPanel.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.viewer.CacheOperationState\n"
                "import app.linkpoint.viewer.DisconnectNotice\n"
                "import app.linkpoint.viewer.McpUiCaptureResult\n"
                "@Composable\n"
                "fun ViewerHostPanel(\n"
                "    notice: DisconnectNotice,\n"
                "    cacheState: CacheOperationState,\n"
                "    capture: McpUiCaptureResult?,\n"
                ") {}\n",
                encoding="utf-8",
            )
            _write_stability_conf(root, 
                "app.linkpoint.viewer.CacheOperationState\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 2, msg="\n".join(violations))
            self.assertTrue(
                any(
                    "missing sealed subtype wildcard 'app.linkpoint.viewer.CacheOperationState.*'"
                    in v
                    for v in violations
                )
            )
            self.assertTrue(
                any(
                    "missing immutable :viewer-host model 'app.linkpoint.viewer.DisconnectNotice'"
                    in v
                    for v in violations
                )
            )

            _write_stability_conf(root, 
                "app.linkpoint.viewer.CacheOperationState\n"
                "app.linkpoint.viewer.CacheOperationState.*\n"
                "app.linkpoint.viewer.DisconnectNotice\n",
                encoding="utf-8",
            )
            violations_after, _, _ = check_repo(root)
            self.assertEqual(violations_after, [])

    def test_settings_gradle_non_compose_android_library_modules_are_registered(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        raw_settings = (repo_root / "settings.gradle.kts").read_text(encoding="utf-8")
        masked_settings = mask_kotlin_strings_and_comments(raw_settings)

        included_modules: list[str] = []
        for raw_line, masked_line in zip(raw_settings.splitlines(), masked_settings.splitlines()):
            if "include(" not in masked_line:
                continue
            for match in re.finditer(r'include\(\s*"(:[^"]+)"\s*\)', raw_line):
                included_modules.append(match.group(1))

        self.assertIn(":viewer-host", included_modules)

        non_library_modules = {":app", ":wear", ":mockgrid", ":macrobenchmark"}
        expected_android_libs: dict[str, Path] = {}
        pure_jvm_modules: set[str] = set()

        for module_name in included_modules:
            if module_name in non_library_modules:
                continue
            module_dir_name = module_name.lstrip(":").replace(":", "/")
            build_file = repo_root / module_dir_name / "build.gradle.kts"
            kotlin_src_rel = Path(module_dir_name) / "src/main/kotlin"
            if not build_file.is_file() or not (repo_root / kotlin_src_rel).is_dir():
                continue
            build_text = build_file.read_text(encoding="utf-8")
            build_masked = mask_kotlin_strings_and_comments(build_text)
            is_android_library = bool(
                re.search(
                    r"\b(?:libs\.plugins\.android\.library|com\.android\.library)\b",
                    build_masked,
                )
            )
            is_kotlin_jvm = bool(
                re.search(
                    r"\b(?:libs\.plugins\.kotlin\.jvm|org\.jetbrains\.kotlin\.jvm)\b",
                    build_masked,
                )
            )
            uses_compose = bool(
                re.search(
                    r"\b(?:libs\.plugins\.kotlin\.compose|org\.jetbrains\.kotlin\.plugin\.compose)\b"
                    r"|\bcompose\s*=\s*true\b",
                    build_masked,
                )
                # linkpoint.android-compose-library applies the Compose
                # compiler plugin itself; its id is a string literal, so
                # match it on comment-stripped, string-preserving text.
                or re.search(
                    r'(?<![A-Za-z0-9_])id\s*\(\s*"linkpoint\.android-compose-library"\s*\)',
                    strip_kotlin_comments_preserving_strings(build_text),
                )
            )
            if is_android_library and not uses_compose:
                expected_android_libs[module_name] = kotlin_src_rel
            elif is_kotlin_jvm:
                pure_jvm_modules.add(module_name)

        registered_paths = set(NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS)
        registered_stability = dict(STABILITY_MODULE_MAIN_KOTLIN_REL_PATHS)

        missing_paths = sorted(
            mod for mod, rel in expected_android_libs.items() if rel not in registered_paths
        )
        missing_stability = sorted(set(expected_android_libs) - set(registered_stability))

        self.assertEqual(
            missing_paths,
            [],
            msg=(
                f"Non-Compose android.library module(s) missing from "
                f"NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS: {missing_paths}"
            ),
        )
        self.assertEqual(
            missing_stability,
            [],
            msg=(
                f"Non-Compose android.library module(s) missing from "
                f"STABILITY_MODULE_MAIN_KOTLIN_REL_PATHS: {missing_stability}"
            ),
        )
        for module_name, expected_rel_path in expected_android_libs.items():
            self.assertEqual(registered_stability[module_name], expected_rel_path)

        # Pure kotlin.jvm modules (:wear-contract, :core) and non-library modules
        # (:app, :wear, :mockgrid, :macrobenchmark) must not be added to these tuples.
        for excluded_module in pure_jvm_modules | non_library_modules:
            self.assertNotIn(excluded_module, registered_stability)
            excluded_rel = Path(excluded_module.lstrip(":").replace(":", "/")) / "src/main/kotlin"
            self.assertNotIn(excluded_rel, registered_paths)


class PromotedUiSemanticTokenInvariantsTest(unittest.TestCase):
    """Positive & negative synthetic self-tests for promoted UI semantic token rules."""

    def test_hardcoded_color_literals_and_inline_exemption(self) -> None:
        from ui_semantic_token_invariants import find_hardcoded_color_violations

        bad = (
            "val a = Color.White\n"
            "val b = Color.Black\n"
            "val c = Color(0xFF123456)\n"
            "val d = Color.DarkGray\n"
            "val e = Color.Gray\n"
            "val f = Color.LightGray\n"
            "val g = Color.Red\n"
            "val h = Color.Green\n"
            "val i = Color.Blue\n"
            "val j = Color.Yellow\n"
            "val k = Color.Cyan\n"
            "val l = Color.Magenta\n"
            "val okTransparent = Color.Transparent\n"
            "val okUnspecified = Color.Unspecified\n"
            "// Color.White in comment\n"
            'val s = "Color.Black in string"\n'
            "val exempt = Color(0xFFABCDEF) // guardrail-allow-hardcoded-color: chart swatch\n"
            "val exemptNamed = Color.DarkGray // guardrail-allow-hardcoded-color: chart swatch\n"
        )
        hits = find_hardcoded_color_violations(bad, "Sample.kt")
        self.assertEqual(len(hits), 12)
        self.assertIn("Sample.kt:1:", hits[0])
        self.assertIn("Sample.kt:2:", hits[1])
        self.assertIn("Sample.kt:3:", hits[2])
        self.assertIn("Sample.kt:4:", hits[3])

        # Exempt file is skipped when rel_ui matches exempt_files
        self.assertEqual(
            find_hardcoded_color_violations(
                bad, "Sample.kt", exempt_files=frozenset({"logo/LinkpointLogo.kt"}), rel_ui="logo/LinkpointLogo.kt"
            ),
            [],
        )

    def test_unconditional_rounded_corner_shape_dp(self) -> None:
        from ui_semantic_token_invariants import find_unconditional_rounded_corner_shape_dp_violations

        bad = (
            "val s1 = RoundedCornerShape(12.dp)\n"
            "val s2 = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)\n"
            "val ok = RoundedCornerShape(layout.cornerMedium)\n"
            "// RoundedCornerShape(4.dp)\n"
        )
        hits = find_unconditional_rounded_corner_shape_dp_violations(bad, "Sample.kt")
        self.assertEqual(len(hits), 2)
        self.assertIn("Sample.kt:1:", hits[0])
        self.assertIn("Sample.kt:2:", hits[1])

    def test_themed_button_material_small_shape_override(self) -> None:
        from ui_semantic_token_invariants import find_themed_button_material_small_shape_violations

        bad = "ThemedButton(onClick = {}, shape = MaterialTheme.shapes.small) { Text(\"Go\") }\n"
        ok = "ThemedButton(onClick = {}) { Text(\"Go\") }\n"
        self.assertEqual(len(find_themed_button_material_small_shape_violations(bad, "Sample.kt")), 1)
        self.assertEqual(find_themed_button_material_small_shape_violations(ok, "Sample.kt"), [])

    def test_corner_large_clamp_and_percent_shape(self) -> None:
        from ui_semantic_token_invariants import find_corner_large_clamp_and_percent_shape_violations

        bad = (
            "val r = layout.cornerLarge.coerceAtLeast(12.dp)\n"
            "val s1 = RoundedCornerShape(50)\n"
            "val s2 = RoundedCornerShape(percent = 50)\n"
            "val ok = RoundedCornerShape(layout.cornerSmall)\n"
        )
        hits = find_corner_large_clamp_and_percent_shape_violations(bad, "Sample.kt")
        self.assertEqual(len(hits), 3)

    def test_unshaped_modals_and_function_circle_shape(self) -> None:
        from ui_semantic_token_invariants import (
            find_function_circle_shape_violations,
            find_unshaped_modal_violations,
        )

        bad_modal = (
            "AlertDialog(onDismissRequest = {}, confirmButton = {})\n"
            "ModalBottomSheet(onDismissRequest = {}, shape = look.panelShape) {}\n"
        )
        hits = find_unshaped_modal_violations(bad_modal, "Modal.kt")
        self.assertEqual(len(hits), 1)
        self.assertIn("AlertDialog", hits[0])

        fn_src = (
            "@Composable\n"
            "fun ThemedIconButton() {\n"
            "    Box(modifier = Modifier.clip(CircleShape))\n"
            "}\n"
        )
        fn_hits = find_function_circle_shape_violations(
            fn_src, "components/ThemedControls.kt", ("fun ThemedIconButton(",), require_functions=True
        )
        self.assertEqual(len(fn_hits), 1)
        self.assertIn("CircleShape", fn_hits[0])

    def test_unexempted_circle_shape_and_themed_control_overrides(self) -> None:
        from dataclasses import replace
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            find_themed_button_or_surface_circle_shape_violations,
            find_unexempted_circle_shape_violations,
        )

        # 1. Direct helper: flags unexempted CircleShape, ignores comments/strings/imports, allows exempt files.
        sample = (
            "import androidx.compose.foundation.shape.CircleShape\n"
            "// CircleShape in comment\n"
            'val label = "CircleShape"\n'
            "Box(modifier = Modifier.clip(CircleShape))\n"
        )
        hits = find_unexempted_circle_shape_violations(
            sample,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/FeatureScreen.kt",
            exempt_files=frozenset({"VirtualTouchJoystick.kt"}),
            rel_ui="FeatureScreen.kt",
        )
        self.assertEqual(len(hits), 1)
        self.assertIn("FeatureScreen.kt:4:", hits[0])
        self.assertIn("forbidden unexempted CircleShape literal", hits[0])

        exempt_hits = find_unexempted_circle_shape_violations(
            sample,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/VirtualTouchJoystick.kt",
            exempt_files=frozenset({"VirtualTouchJoystick.kt"}),
            rel_ui="VirtualTouchJoystick.kt",
        )
        self.assertEqual(exempt_hits, [])

        # 2. ThemedButton / ThemedSurface shape = CircleShape rejection (without blaming slot lambdas).
        bad_controls = (
            "ThemedButton(onClick = {}, shape = CircleShape) { Text(\"Buy\") }\n"
            "ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = CircleShape) { Text(\"2x\") }\n"
            "ThemedSurface(role = ThemedSurfaceRole.BADGE) { Box(modifier = Modifier.clip(CircleShape)) }\n"
            "ThemedButton(onClick = {}) { Text(\"Buy\") }\n"
        )
        ctrl_hits = find_themed_button_or_surface_circle_shape_violations(bad_controls, "Sample.kt")
        self.assertEqual(len(ctrl_hits), 2)
        self.assertIn("Sample.kt:1: ThemedButton overrides look.buttonShape with CircleShape", ctrl_hits[0])
        self.assertIn("Sample.kt:2: ThemedSurface overrides look.badgeShape", ctrl_hits[1])

        # 3. Orchestrator: rejects unexempted file, allows exempt file, and flags stale exempt entry under strict checks.
        base_manifest = default_ui_token_exemption_manifest()
        narrow_manifest = replace(
            base_manifest,
            raw_black_white_exempt_files=frozenset(),
            raw_dialog_exempt_files=frozenset(),
            raw_dropdown_menu_exempt_files=frozenset(),
            raw_material3_control_exempt_files=frozenset(),
            raw_snackbar_host_exempt_files=frozenset(),
            verified_container_alpha_exemption_files=frozenset(),
            decorative_or_glass_gated_surface_fill_counts={},
            core_chrome_wrapper_files=frozenset(),
            core_divider_wrapper_files=frozenset(),
            desktop_chrome_adaptive_height_files=(),
            viewport_overlay_guarded_files=(),
            circle_shape_exempt_files=frozenset({"ExemptOrb.kt", "StaleExempt.kt"}),
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_sources = {
                "ExemptOrb.kt": "val orbShape = CircleShape\n",
                "StaleExempt.kt": "val dotShape = look.hudStatusIndicatorShape\n",
                "RegressingScreen.kt": "Box(modifier = Modifier.clip(CircleShape))\n",
            }
            violations = check_ui_semantic_token_invariants(
                root,
                ui_sources,
                narrow_manifest,
                strict_manifest_checks=True,
            )
            self.assertTrue(
                any("RegressingScreen.kt:1: forbidden unexempted CircleShape literal" in v for v in violations),
                f"Expected unexempted CircleShape violation, got: {violations}",
            )
            self.assertFalse(
                any("ExemptOrb.kt" in v and "CircleShape" in v for v in violations),
                f"Expected ExemptOrb.kt to be allowed, got: {violations}",
            )
            self.assertTrue(
                any("StaleExempt.kt:1: stale circle_shape_exempt_files entry" in v for v in violations),
                f"Expected stale circle_shape_exempt_files violation, got: {violations}",
            )

    def test_raw_material3_controls_dropdown_snackbar_surface_border_divider(self) -> None:
        from ui_semantic_token_invariants import (
            find_raw_border_stroke_violations,
            find_raw_divider_violations,
            find_raw_dropdown_menu_violations,
            find_raw_material3_control_violations,
            find_raw_modifier_border_violations,
            find_raw_snackbar_host_violations,
            find_raw_surface_violations,
        )

        self.assertEqual(len(find_raw_material3_control_violations("Button(onClick = {}) {}\n", "Screen.kt")), 1)
        self.assertEqual(find_raw_material3_control_violations("ThemedButton(onClick = {}) {}\n", "Screen.kt"), [])
        self.assertEqual(len(find_raw_dropdown_menu_violations("DropdownMenu(expanded = true) {}\n", "Screen.kt")), 1)
        self.assertEqual(find_raw_dropdown_menu_violations("ThemedDropdownMenu(expanded = true) {}\n", "Screen.kt"), [])
        self.assertEqual(len(find_raw_snackbar_host_violations("SnackbarHost(hostState = s)\n", "Screen.kt")), 1)
        self.assertEqual(find_raw_snackbar_host_violations("LinkpointSnackbarHost(hostState = s)\n", "Screen.kt"), [])
        self.assertEqual(len(find_raw_surface_violations("Surface(modifier = Modifier) {}\n", "Screen.kt")), 1)
        self.assertEqual(find_raw_surface_violations("ThemedSurface(modifier = Modifier) {}\n", "Screen.kt"), [])
        self.assertEqual(len(find_raw_border_stroke_violations("val b = BorderStroke(1.dp, cs.outline)\n", "Screen.kt")), 1)
        self.assertEqual(
            len(find_raw_modifier_border_violations("Modifier.border(1.dp, cs.outline, shape)\n", "Screen.kt")), 1
        )
        self.assertEqual(
            find_raw_modifier_border_violations("Modifier.border(look.controlBorder, shape)\n", "Screen.kt"), []
        )
        self.assertEqual(len(find_raw_divider_violations("HorizontalDivider()\n", "Screen.kt")), 1)
        self.assertEqual(find_raw_divider_violations("ThemedHorizontalDivider()\n", "Screen.kt"), [])

    def test_safe_area_insets_and_redundant_sheet_insets(self) -> None:
        from ui_semantic_token_invariants import (
            find_raw_safe_area_inset_and_redundant_sheet_inset_violations,
        )

        bad = (
            "val m = Modifier.navigationBarsPadding()\n"
            "ThemedBottomSheet(onDismissRequest = {}) {\n"
            "    Column(modifier = Modifier.imePadding()) {}\n"
            "}\n"
        )
        hits = find_raw_safe_area_inset_and_redundant_sheet_inset_violations(bad, "Sheet.kt", rel_ui="Sheet.kt")
        self.assertEqual(len(hits), 2)

    def test_mid_alpha_container_fills_and_sub_floor_hud_fills(self) -> None:
        from ui_semantic_token_invariants import (
            find_mid_alpha_container_fill_violations,
            find_sub_floor_hud_surface_fill_violations,
        )

        mid_bad = (
            "val c1 = cs.primaryContainer.copy(alpha = 0.45f)\n"
            "val c2 = cs.secondaryContainer.copy(alpha = 0.5f) // guardrail-allow-container-alpha: verified HUD overlay\n"
            "val borderColor = cs.primaryContainer.copy(alpha = 0.5f)\n"
        )
        self.assertEqual(len(find_mid_alpha_container_fill_violations(mid_bad, "S.kt", allow_inline_exemption=False)), 2)
        self.assertEqual(len(find_mid_alpha_container_fill_violations(mid_bad, "S.kt", allow_inline_exemption=True)), 1)

        hud_bad = (
            "val h1 = cs.surfaceContainerHigh.copy(alpha = 0.6f)\n"
            "val h2 = cs.surface.copy(alpha = hudOverlaySurfaceAlpha)\n"
            "val ok = cs.hudOverlaySurface(look)\n"
        )
        self.assertEqual(len(find_sub_floor_hud_surface_fill_violations(hud_bad, "Hud.kt")), 2)

    def test_live_hud_container_alpha_violations(self) -> None:
        from ui_semantic_token_invariants import (
            find_live_hud_container_alpha_violations,
            is_live_hud_overlay_file,
        )

        self.assertTrue(is_live_hud_overlay_file("WorldHudTopOverlay.kt"))
        self.assertFalse(is_live_hud_overlay_file("components/WorldHudHelper.kt"))

        bad = (
            "Box(modifier = Modifier.alpha(0.5f)) {}\n"
            "Box(modifier = Modifier.alpha(1f)) {}\n"
        )
        hits = find_live_hud_container_alpha_violations(bad, "WorldHudTopOverlay.kt")
        self.assertEqual(len(hits), 1)

    def test_elevation_spacing_padding_and_typography_rules(self) -> None:
        from ui_semantic_token_invariants import (
            find_density_adoption_violations,
            find_hardcoded_font_size_violations,
            find_hardcoded_monospace_violations,
            find_literal_spaced_by_violations,
            find_non_zero_literal_elevation_assignment_violations,
            find_non_zero_shadow_elevation_literal_violations,
            find_non_zero_tonal_elevation_literal_violations,
            find_zero_content_padding_violations,
        )

        self.assertEqual(len(find_non_zero_shadow_elevation_literal_violations("shadowElevation = 4.dp\n", "S.kt")), 1)
        self.assertEqual(find_non_zero_shadow_elevation_literal_violations("shadowElevation = 0.dp\n", "S.kt"), [])
        self.assertEqual(len(find_non_zero_tonal_elevation_literal_violations("tonalElevation = 2.dp\n", "S.kt")), 1)
        self.assertEqual(len(find_non_zero_literal_elevation_assignment_violations("shadowElevation = 3.dp\n", "S.kt")), 1)

        self.assertEqual(len(find_density_adoption_violations("Row(Arrangement.spacedBy(8.dp)) {}\n", "S.kt")), 1)
        self.assertEqual(
            find_density_adoption_violations("val d = densityTokens\nRow(Arrangement.spacedBy(d.listSpacing)) {}\n", "S.kt"),
            [],
        )
        self.assertEqual(len(find_literal_spaced_by_violations("Arrangement.spacedBy(12.dp)\n", "S.kt")), 1)
        self.assertEqual(
            len(find_literal_spaced_by_violations("Arrangement.spacedBy(if (flag) 4.dp else 6.dp)\n", "S.kt")),
            1,
        )
        self.assertEqual(
            len(
                find_literal_spaced_by_violations(
                    "Arrangement.spacedBy(if (flag) 4.dp else density.listSpacing)\n", "S.kt"
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_literal_spaced_by_violations(
                    "Arrangement.spacedBy(if (flag) density.listSpacing else 6.dp)\n", "S.kt"
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_literal_spaced_by_violations(
                    "Arrangement.spacedBy(\n    if (compact) 2.dp else density.listSpacing,\n)\n", "S.kt"
                )
            ),
            1,
        )
        self.assertEqual(
            find_literal_spaced_by_violations(
                "Arrangement.spacedBy(if (flag) density.compactSpacing else density.listSpacing)\n", "S.kt"
            ),
            [],
        )
        self.assertEqual(
            find_literal_spaced_by_violations(
                "Arrangement.spacedBy(12.dp) // guardrail-allow-literal-spacing: fixed grid\n", "S.kt"
            ),
            [],
        )
        self.assertEqual(
            find_literal_spaced_by_violations(
                "Arrangement.spacedBy(if (flag) 4.dp else 6.dp) // guardrail-allow-literal-spacing: optical alignment\n", "S.kt"
            ),
            [],
        )
        self.assertEqual(len(find_zero_content_padding_violations("contentPadding = PaddingValues(0.dp)\n", "S.kt")), 1)
        self.assertEqual(
            find_zero_content_padding_violations(
                "contentPadding = PaddingValues(0.dp) // guardrail-allow-zero-padding: flush edge layout\n", "S.kt"
            ),
            [],
        )
        self.assertEqual(len(find_hardcoded_monospace_violations("fontFamily = FontFamily.Monospace\n", "S.kt")), 1)
        self.assertEqual(len(find_hardcoded_font_size_violations("fontSize = 14.sp\n", "S.kt")), 1)
        self.assertEqual(
            find_hardcoded_font_size_violations(
                "fontSize = 14.sp // guardrail-allow-hardcoded-font-size: badge glyph\n", "S.kt"
            ),
            [],
        )

    def test_lcars_and_font_weight_and_module_isolation_rules(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            collect_lcars_branch_lines,
            default_ui_token_exemption_manifest,
            find_excessive_font_weight_violations,
            find_lcars_isolation_import_violations,
            find_look_resolver_raw_color_black_violations,
            find_module_lcars_reference_violations,
        )

        lcars_src = (
            "when (pack) {\n"
            "    NavChrome.LCARS_SPLIT_FRAME -> {\n"
            "        val shape = RoundedCornerShape(999.dp)\n"
            "        Text(fontWeight = FontWeight.ExtraBold)\n"
            "    }\n"
            "}\n"
        )
        branch_lines = collect_lcars_branch_lines(lcars_src)
        self.assertTrue(len(branch_lines) >= 2)
        self.assertEqual(len(find_excessive_font_weight_violations(branch_lines, "Pack.kt")), 1)

        self.assertEqual(len(find_look_resolver_raw_color_black_violations("val bg = Color.Black\n", "LookResolver.kt")), 1)
        self.assertEqual(
            len(find_look_resolver_raw_color_black_violations("val bg = Color.Black\n", "LookFloaterChromeResolver.kt")),
            1,
        )
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            theme_dir = tmp_root / "app/src/main/kotlin/app/linkpoint/viewer/theme"
            theme_dir.mkdir(parents=True)
            (theme_dir / "LookResolver.kt").write_text("package app.linkpoint.viewer.theme\n", encoding="utf-8")
            (theme_dir / "LookFloaterChromeResolver.kt").write_text(
                "package app.linkpoint.viewer.theme\nval bad = Color.Black\n",
                encoding="utf-8",
            )
            (theme_dir / "LookSurfaceAndBorderResolver.kt").write_text(
                "package app.linkpoint.viewer.theme\nval bad2 = Color.Black\n",
                encoding="utf-8",
            )
            (theme_dir / "LookControlAndSegmentResolver.kt").write_text(
                "package app.linkpoint.viewer.theme\nval bad3 = Color.Black\n",
                encoding="utf-8",
            )
            theme_violations = check_ui_semantic_token_invariants(
                tmp_root,
                {},
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            self.assertEqual(len(theme_violations), 3)
            self.assertTrue(any("LookFloaterChromeResolver.kt" in v for v in theme_violations))
            self.assertTrue(any("LookSurfaceAndBorderResolver.kt" in v for v in theme_violations))
            self.assertTrue(any("LookControlAndSegmentResolver.kt" in v for v in theme_violations))
        self.assertEqual(
            len(find_lcars_isolation_import_violations("import app.linkpoint.core.Foo\n", "LcarsPrimitives.kt")), 1
        )
        self.assertEqual(
            find_lcars_isolation_import_violations(
                "import app.linkpoint.core.ViewerSession\n",
                "ShellChromePrimitives.kt",
                allowed_core_imports=frozenset({"app.linkpoint.core.ViewerSession"}),
            ),
            [],
        )
        self.assertEqual(
            len(find_module_lcars_reference_violations("val x = \"lcars\"\n// lcars in comment\n", "core/Foo.kt")), 1
        )

    def test_split_lcars_whole_file_scanning_import_isolation_and_import_line_exclusion(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            collect_lcars_branch_lines,
            default_ui_token_exemption_manifest,
            is_dedicated_lcars_ui_file,
        )

        # Dedicated LCARS UI file classification (case-insensitive, excluding components/LcarsPrimitives.kt)
        self.assertTrue(is_dedicated_lcars_ui_file("LcarsChromeColors.kt"))
        self.assertTrue(is_dedicated_lcars_ui_file("LcarsWorldChromeSizing.kt"))
        self.assertTrue(is_dedicated_lcars_ui_file("RootLcarsShell.kt"))
        self.assertTrue(is_dedicated_lcars_ui_file("components/SublcarsHelper.kt"))
        self.assertFalse(is_dedicated_lcars_ui_file("components/LcarsPrimitives.kt"))
        self.assertFalse(is_dedicated_lcars_ui_file("WorldScreen.kt"))

        # Import lines containing LCARS headers must not open a false 12-line branch window
        import_only_src = (
            "package app.linkpoint.viewer.ui\n"
            "import app.linkpoint.viewer.ui.components.LcarsElbowHeader\n"
            "val normalHelper = RoundedCornerShape(8.dp)\n"
        )
        self.assertEqual(collect_lcars_branch_lines(import_only_src), [])

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            ui_sources = {
                "LcarsChromeColors.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "import app.linkpoint.core.Foo\n"
                    "val badShape = RoundedCornerShape(\n"
                    "    topStart = 12.dp,\n"
                    "    topEnd = 999.dp,\n"
                    ")\n"
                    "val badWeight = FontWeight.ExtraBold\n"
                ),
                "LcarsWorldChromeSizing.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "import app.linkpoint.viewer.world.WorldState\n"
                    "val badGeometry = PaddingValues(12.dp)\n"
                    "val badSpacing = TextStyle(letterSpacing = 1.5.sp)\n"
                ),
                "RootLcarsShell.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "import app.linkpoint.core.Session\n"
                    "fun topLevelHelper() {\n"
                    "    val elbowPath = drawElbow()\n"
                    "}\n"
                ),
            }
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                ui_sources,
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("LcarsChromeColors.kt:2:" in v and "forbidden architecture import" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LcarsChromeColors.kt:3:" in v and "RoundedCornerShape(999.dp)" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LcarsChromeColors.kt:3:" in v and "inline RoundedCornerShape(...)" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LcarsChromeColors.kt:7:" in v and "fontWeight above" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LcarsWorldChromeSizing.kt:2:" in v and "forbidden architecture import" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LcarsWorldChromeSizing.kt:3:" in v and "hardcoded LCARS geometry dp literal" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LcarsWorldChromeSizing.kt:4:" in v and "hardcoded LCARS letterSpacing .sp literal" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("RootLcarsShell.kt:2:" in v and "forbidden architecture import" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("RootLcarsShell.kt:4:" in v and "inline LCARS Canvas elbow path" in v for v in violations),
                violations,
            )

    def test_look_token_models_color_black_and_multiline_lcars_shape_detection(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            extract_rounded_corner_shape_calls,
        )

        multiline_sample = (
            "val s = RoundedCornerShape(\n"
            "    topStart = 24.dp,\n"
            "    topEnd = 999.dp,\n"
            ")\n"
        )
        extracted = extract_rounded_corner_shape_calls(multiline_sample)
        self.assertEqual(len(extracted), 1)
        self.assertEqual(extracted[0][0], 1)
        self.assertIn("24.dp", extracted[0][2])
        self.assertIn("999.dp", extracted[0][2])

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            theme_dir = tmp_root / "app/src/main/kotlin/app/linkpoint/viewer/theme"
            theme_dir.mkdir(parents=True)
            # LookTokenModels.kt: Color.Black must fail, LcarsChromeTokens defaults are exempt,
            # while LCARS branch shape literals outside LcarsChromeTokens still fail.
            (theme_dir / "LookTokenModels.kt").write_text(
                "package app.linkpoint.viewer.theme\n"
                "val badBlack = Color.Black\n"
                "data class LcarsChromeTokens(\n"
                "    val pillShape: Shape = RoundedCornerShape(999.dp),\n"
                "    val panelShape: Shape = RoundedCornerShape(\n"
                "        topStart = 24.dp,\n"
                "        topEnd = 10.dp,\n"
                "    ),\n"
                ") {\n"
                "    fun helper(cap: Dp) = if (isSweepDesk) RoundedCornerShape(\n"
                "        topStart = 24.dp,\n"
                "    ) else RectangleShape\n"
                "}\n"
                "fun outsideTokens(card: CardStyle) = when (card) {\n"
                "    CardStyle.CAP -> RoundedCornerShape(\n"
                "        topStart = 12.dp,\n"
                "    )\n"
                "    else -> RectangleShape\n"
                "}\n",
                encoding="utf-8",
            )
            # Resolver file: multiline positional/named literals & 999.dp must report opening line;
            # 0.dp + layout token corners must have zero false positives.
            (theme_dir / "LookSurfaceAndBorderResolver.kt").write_text(
                "package app.linkpoint.viewer.theme\n"
                "fun resolveClean(card: CardStyle, layout: LayoutPack) = when (card) {\n"
                "    CardStyle.CAP -> RoundedCornerShape(\n"
                "        topStart = 0.dp,\n"
                "        topEnd = layout.cornerMedium,\n"
                "    )\n"
                "    else -> RectangleShape\n"
                "}\n"
                "fun resolveBadNamed(card: CardStyle) = when (card) {\n"
                "    CardStyle.CAP -> RoundedCornerShape(\n"
                "        topStart = 6.dp,\n"
                "        topEnd = 999.dp,\n"
                "    )\n"
                "    else -> RectangleShape\n"
                "}\n"
                "fun resolveBadPositional(card: CardStyle) = when (card) {\n"
                "    CardStyle.CAP -> RoundedCornerShape(\n"
                "        16.dp,\n"
                "    )\n"
                "    else -> RectangleShape\n"
                "}\n",
                encoding="utf-8",
            )
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                {},
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("LookTokenModels.kt:2:" in v and "raw Color.Black" in v for v in violations),
                violations,
            )
            # LcarsChromeTokens declarations (lines 3-13) must be exempt
            self.assertFalse(
                any(
                    "LookTokenModels.kt:" in v
                    and any(f":{ln}:" in v for ln in range(3, 14))
                    for v in violations
                ),
                violations,
            )
            # Outside LcarsChromeTokens (line 15) must be flagged
            self.assertTrue(
                any("LookTokenModels.kt:15:" in v and "inline literal RoundedCornerShape(...)" in v for v in violations),
                violations,
            )
            # Clean 0.dp + layout token branch (line 3) must not be flagged
            self.assertFalse(
                any("LookSurfaceAndBorderResolver.kt:3:" in v for v in violations),
                violations,
            )
            # Multiline named 6.dp + 999.dp (line 10) must report opening line 10
            self.assertTrue(
                any("LookSurfaceAndBorderResolver.kt:10:" in v and "RoundedCornerShape(999.dp)" in v for v in violations),
                violations,
            )
            self.assertTrue(
                any("LookSurfaceAndBorderResolver.kt:10:" in v and "inline literal RoundedCornerShape(...)" in v for v in violations),
                violations,
            )
            # Multiline positional 16.dp (line 17) must report opening line 17
            self.assertTrue(
                any("LookSurfaceAndBorderResolver.kt:17:" in v and "inline literal RoundedCornerShape(...)" in v for v in violations),
                violations,
            )

    def test_non_ui_module_lcars_scan_covers_viewer_data_contracts_and_wear_contract(self) -> None:
        from ui_semantic_token_invariants import (
            UiTokenExemptionManifest,
            check_ui_semantic_token_invariants,
        )

        manifest = UiTokenExemptionManifest(
            schema_version=1,
            inline_exemption_markers={},
            raw_black_white_exempt_files=frozenset(),
            raw_dialog_exempt_files=frozenset(),
            raw_dropdown_menu_exempt_files=frozenset(),
            raw_material3_control_exempt_files=frozenset(),
            raw_snackbar_host_exempt_files=frozenset(),
            core_chrome_wrapper_files=frozenset(),
            core_divider_wrapper_files=frozenset(),
            raw_font_scale_allowed_files=frozenset(),
            docked_sheet_and_canonical_shell_files=(),
            canonical_theme_registry_files=frozenset(),
            shell_chrome_allowed_core_imports=frozenset(),
            motion_tokens_allowed_world_imports=frozenset(),
            desktop_chrome_adaptive_height_files=(),
            viewport_overlay_guarded_files=(),
            viewport_overlay_tokens_file="ViewportOverlayTokens.kt",
            pip_boy_audited_shared_files=frozenset(),
            raw_disabled_modifier_alpha_exempt_files=frozenset(),
            self_tinted_semantic_fill_helper_exempt_files=frozenset(),
            verified_container_alpha_exemption_files=frozenset(),
            decorative_or_glass_gated_surface_fill_counts={},
        )

        non_ui_module_files = (
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/SampleData.kt",
            "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/contracts/SampleContract.kt",
            "wear-contract/src/main/kotlin/app/linkpoint/wear/contract/SampleWearContract.kt",
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for rel_path in non_ui_module_files:
                file_path = root / rel_path
                file_path.parent.mkdir(parents=True, exist_ok=True)
                file_path.write_text("package sample\n\n// lcars in comment is allowed\nval theme = \"default\"\n", encoding="utf-8")

            self.assertEqual(
                check_ui_semantic_token_invariants(root, {}, manifest, strict_manifest_checks=False),
                [],
            )

            for rel_path in non_ui_module_files:
                (root / rel_path).write_text("package sample\n\nval pack = \"lcars\"\n", encoding="utf-8")

            violations = check_ui_semantic_token_invariants(root, {}, manifest, strict_manifest_checks=False)
            self.assertEqual(len(violations), len(non_ui_module_files))
            for rel_path in non_ui_module_files:
                self.assertTrue(
                    any(v.startswith(f"{rel_path}:3: LCARS reference in non-UI module ") for v in violations),
                    f"Expected non-UI LCARS violation for {rel_path}, got: {violations}",
                )

            exempt_contract = "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/theme/NavChrome.kt"
            stale_contract = "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/theme/CleanContract.kt"
            (root / exempt_contract).parent.mkdir(parents=True, exist_ok=True)
            (root / exempt_contract).write_text("package app.linkpoint.viewer.theme\n\nenum class NavChrome { LCARS_SPLIT_FRAME }\n", encoding="utf-8")
            (root / stale_contract).write_text("package app.linkpoint.viewer.theme\n\nval ok = true\n", encoding="utf-8")
            contract_manifest = UiTokenExemptionManifest(
                schema_version=manifest.schema_version,
                inline_exemption_markers=manifest.inline_exemption_markers,
                raw_black_white_exempt_files=frozenset(),
                raw_dialog_exempt_files=frozenset(),
                raw_dropdown_menu_exempt_files=frozenset(),
                raw_material3_control_exempt_files=frozenset(),
                raw_snackbar_host_exempt_files=frozenset(),
                core_chrome_wrapper_files=frozenset(),
                core_divider_wrapper_files=frozenset(),
                raw_font_scale_allowed_files=frozenset(),
                docked_sheet_and_canonical_shell_files=(),
                canonical_theme_registry_files=frozenset(),
                shell_chrome_allowed_core_imports=frozenset(),
                motion_tokens_allowed_world_imports=frozenset(),
                desktop_chrome_adaptive_height_files=(),
                viewport_overlay_guarded_files=(),
                viewport_overlay_tokens_file="ViewportOverlayTokens.kt",
                pip_boy_audited_shared_files=frozenset(),
                raw_disabled_modifier_alpha_exempt_files=frozenset(),
                self_tinted_semantic_fill_helper_exempt_files=frozenset(),
                verified_container_alpha_exemption_files=frozenset(),
                decorative_or_glass_gated_surface_fill_counts={},
                non_ui_module_lcars_contract_files=frozenset({exempt_contract, stale_contract}),
            )
            contract_violations = check_ui_semantic_token_invariants(
                root, {}, contract_manifest, strict_manifest_checks=True
            )
            self.assertFalse(
                any(v.startswith(f"{exempt_contract}:") for v in contract_violations),
                f"Expected listed LCARS contract descriptor {exempt_contract} to be exempt, got: {contract_violations}",
            )
            self.assertTrue(
                any(
                    v.startswith(f"{stale_contract}:1: stale non_ui_module_lcars_contract_files entry")
                    for v in contract_violations
                ),
                f"Expected stale non_ui_module_lcars_contract_files violation for {stale_contract}, got: {contract_violations}",
            )
            for rel_path in non_ui_module_files:
                self.assertTrue(
                    any(v.startswith(f"{rel_path}:3: LCARS reference in non-UI module ") for v in contract_violations),
                    f"Expected unlisted non-UI file {rel_path} to still fail, got: {contract_violations}",
                )

    def test_adaptive_layout_font_scale_nav_chrome_borders_pipboy_and_modal_rules(self) -> None:
        from ui_semantic_token_invariants import (
            find_fixed_chunked_two_grid_violations,
            find_fixed_height_modifier_violations,
            find_fixed_size_text_container_violations,
            find_low_alpha_outline_variant_border_violations,
            find_low_alpha_semantic_border_violations,
            find_non_exhaustive_nav_chrome_when_violations,
            find_raw_font_scale_violations,
            find_root_panel_surface_override_violations,
            find_themed_button_on_container_low_alpha_text_violations,
            find_unclamped_pipboy_low_alpha_strokes,
            find_unweighted_max_height_scrollable_in_non_scrollable_modal_violations,
            find_viewport_overlay_violations,
        )

        self.assertEqual(len(find_fixed_height_modifier_violations("Modifier.height(48.dp)\n", "DesktopChrome.kt")), 1)
        self.assertEqual(find_fixed_height_modifier_violations("Modifier.height(1.dp)\n", "DesktopChrome.kt"), [])
        self.assertEqual(
            len(find_fixed_size_text_container_violations("Box(modifier = Modifier.size(32.dp)) { Text(\"A\") }\n", "S.kt")),
            1,
        )
        self.assertEqual(len(find_raw_font_scale_violations("val fs = LocalDensity.current.fontScale\n", "S.kt")), 1)
        self.assertEqual(
            len(
                find_non_exhaustive_nav_chrome_when_violations(
                    "when (chrome) {\n    NavChrome.LCARS -> 1\n    else -> 2\n}\n", "S.kt"
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_viewport_overlay_violations(
                    "Box {}\n",
                    "LookCompareOverlay.kt",
                    rel_ui="LookCompareOverlay.kt",
                    guarded_overlays=("LookCompareOverlay.kt",),
                )
            ),
            1,
        )
        self.assertEqual(
            len(find_low_alpha_outline_variant_border_violations("border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f))\n", "S.kt")),
            1,
        )
        self.assertEqual(
            len(find_low_alpha_semantic_border_violations("border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.35f))\n", "S.kt")),
            1,
        )
        self.assertEqual(
            len(
                find_unclamped_pipboy_low_alpha_strokes(
                    "val borderColor = cs.primary.copy(alpha = 0.2f)\n",
                    "PipBoyHud.kt",
                    rel_ui="PipBoyHud.kt",
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_unclamped_pipboy_low_alpha_strokes(
                    "ThemedHorizontalDivider(thickness = 1.dp, color = cs.primary.copy(alpha = 0.7f))\n",
                    "PipBoyInventoryTerminal.kt",
                    rel_ui="PipBoyInventoryTerminal.kt",
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_unclamped_pipboy_low_alpha_strokes(
                    "border = look.borderStroke(\n"
                    "    color = cs.primary.copy(alpha = if (enabled) 0.85f else 0.35f),\n"
                    "    width = 1.dp,\n"
                    ")\n",
                    "PipBoyInventoryParityHelpers.kt",
                    rel_ui="PipBoyInventoryParityHelpers.kt",
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_unclamped_pipboy_low_alpha_strokes(
                    "ThemedVerticalDivider(color = cs.primary.copy(alpha = if (selected) 1f else 0.7f))\n",
                    "PipBoyInventoryTerminal.kt",
                    rel_ui="PipBoyInventoryTerminal.kt",
                )
            ),
            1,
        )
        self.assertEqual(
            find_unclamped_pipboy_low_alpha_strokes(
                "ThemedHorizontalDivider(thickness = 1.dp, color = cs.primary.copy(alpha = 1f))\n",
                "PipBoyInventoryTerminal.kt",
                rel_ui="PipBoyInventoryTerminal.kt",
            ),
            [],
        )
        self.assertEqual(
            find_unclamped_pipboy_low_alpha_strokes(
                "val glowColor = cs.primary.copy(alpha = if (isLight) 0.03f else 0.045f)\n",
                "DesignPackShells.kt",
                rel_ui="DesignPackShells.kt",
            ),
            [],
        )
        self.assertEqual(
            len(
                find_unclamped_pipboy_low_alpha_strokes(
                    "SurfaceCornerFrame.PIP_BOY_BRACKETS -> treatmentModifier.pipBoyCornerBrackets(\n"
                    "    color = cs.primary.copy(alpha = 0.7f),\n"
                    ")\n",
                    "components/ThemedHudChrome.kt",
                    rel_ui="components/ThemedHudChrome.kt",
                )
            ),
            1,
        )
        import json

        manifest_path = Path(__file__).resolve().parent / "ui_token_exemption_manifest.json"
        manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
        self.assertIn("components/ThemedHudChrome.kt", manifest_data["pip_boy_audited_shared_files"])
        self.assertIn("components/ThemedHudChromeDecoration.kt", manifest_data["pip_boy_audited_shared_files"])
        self.assertEqual(
            len(
                find_root_panel_surface_override_violations(
                    "ThemedSurface(role = ThemedSurfaceRole.PANEL, shape = look.cardShape) {}\n",
                    "WardrobeHygieneDrawer.kt",
                    require_panel_role=True,
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_themed_button_on_container_low_alpha_text_violations(
                    "ThemedButton(onClick = {}) {\n    Text(\"x\", color = cs.onPrimaryContainer.copy(alpha = 0.6f))\n}\n",
                    "S.kt",
                )
            ),
            1,
        )
        self.assertEqual(
            len(
                find_unweighted_max_height_scrollable_in_non_scrollable_modal_violations(
                    "ThemedDialog(scrollableBody = false) {\n"
                    "    LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) { item { Text(\"a\") } }\n"
                    "    ThemedButton(onClick = {}) {}\n"
                    "}\n",
                    "S.kt",
                )
            ),
            1,
        )
        self.assertEqual(len(find_fixed_chunked_two_grid_violations("items.chunked(2).forEach {}\n", "S.kt")), 1)

    def test_studio_and_cast_regression_patterns_rejected_by_check_repo(self) -> None:
        """Introducing patterns from CastControls/TerrainSculptStudio/MaterialEditorDialog/SwatchTray fails check_repo."""
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_dir = root / UI_KOTLIN_REL_PATH
            ui_dir.mkdir(parents=True)
            (ui_dir / "NewStudioPanel.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "@Composable\n"
                "fun NewStudioPanel() {\n"
                "    Surface(border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f))) {\n"
                "        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {\n"
                "            HorizontalDivider()\n"
                "        }\n"
                "    }\n"
                "}\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            self.assertGreaterEqual(len(violations), 4)
            self.assertTrue(any("raw Surface(" in v for v in violations))
            self.assertTrue(any("raw BorderStroke(" in v for v in violations))
            self.assertTrue(any("Arrangement.spacedBy" in v for v in violations))
            self.assertTrue(any("HorizontalDivider" in v for v in violations))

    def test_sub_floor_hud_surface_fill_strict_manifest_no_ceiling_and_no_duplicate(self) -> None:
        from ui_semantic_token_invariants import (
            UiTokenExemptionManifest,
            check_ui_semantic_token_invariants,
        )

        manifest = UiTokenExemptionManifest(
            schema_version=1,
            inline_exemption_markers={},
            raw_black_white_exempt_files=frozenset(),
            raw_dialog_exempt_files=frozenset(),
            raw_dropdown_menu_exempt_files=frozenset(),
            raw_material3_control_exempt_files=frozenset(),
            raw_snackbar_host_exempt_files=frozenset(),
            core_chrome_wrapper_files=frozenset(),
            core_divider_wrapper_files=frozenset(),
            raw_font_scale_allowed_files=frozenset(),
            docked_sheet_and_canonical_shell_files=(),
            canonical_theme_registry_files=frozenset(),
            shell_chrome_allowed_core_imports=frozenset(),
            motion_tokens_allowed_world_imports=frozenset(),
            desktop_chrome_adaptive_height_files=(),
            viewport_overlay_guarded_files=(),
            viewport_overlay_tokens_file="ViewportOverlayTokens.kt",
            pip_boy_audited_shared_files=frozenset(),
            raw_disabled_modifier_alpha_exempt_files=frozenset(),
            self_tinted_semantic_fill_helper_exempt_files=frozenset(),
            verified_container_alpha_exemption_files=frozenset(),
            decorative_or_glass_gated_surface_fill_counts={
                "ExemptZeroHitsHud.kt": 2,
                "ExemptOverCountHud.kt": 1,
            },
        )

        clean_hud = "fun ExemptZeroHits() {\n    val ok = cs.hudOverlaySurface(look)\n}\n"
        two_hits_hud = (
            "fun ExemptOverCount() {\n"
            "    val h1 = cs.surfaceContainerHigh.copy(alpha = 0.6f)\n"
            "    val h2 = cs.surface.copy(alpha = hudOverlaySurfaceAlpha)\n"
            "}\n"
        )
        unlisted_one_hit = (
            "fun UnlistedHud() {\n"
            "    val h1 = cs.surfaceContainerHigh.copy(alpha = 0.6f)\n"
            "}\n"
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            violations = check_ui_semantic_token_invariants(
                root,
                {
                    "ExemptZeroHitsHud.kt": clean_hud,
                    "ExemptOverCountHud.kt": two_hits_hud,
                    "UnlistedHud.kt": unlisted_one_hit,
                },
                manifest,
                strict_manifest_checks=True,
            )

        # Listed files with fewer (or zero) hits must not raise NameError or emit stale-entry violations,
        # and listed files with more hits remain exempt (no count ceiling).
        self.assertFalse(
            any("decorative_or_glass_gated_surface_fill_counts" in v for v in violations),
            msg=f"Unexpected stale decorative_or_glass_gated_surface_fill_counts violation: {violations}",
        )
        self.assertEqual(
            [v for v in violations if "ExemptZeroHitsHud.kt" in v or "ExemptOverCountHud.kt" in v],
            [],
        )

        # Unlisted file with a single sub-floor HUD surface fill violation must produce exactly 1 violation (not 2).
        unlisted_hits = [v for v in violations if "UnlistedHud.kt" in v]
        self.assertEqual(
            len(unlisted_hits),
            1,
            msg=f"Expected exactly 1 violation for UnlistedHud.kt, got: {unlisted_hits}",
        )

    def test_repo_manifest_is_valid_and_all_listed_files_exist(self) -> None:
        from ui_semantic_token_invariants import (
            UI_KOTLIN_REL_PATH,
            UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
            load_ui_token_exemption_manifest,
        )

        repo_root = Path(__file__).resolve().parents[2]
        manifest, errors = load_ui_token_exemption_manifest(repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH)
        self.assertEqual(errors, [])
        self.assertEqual(manifest.schema_version, 1)
        self.assertEqual(
            manifest.ui_kotlin_source_roots,
            (
                "app/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui",
                "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui",
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui",
                "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui",
                "feature-social/src/main/kotlin/app/linkpoint/viewer/ui",
                "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui",
                "media-audio/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/ui",
                "viewer-data/src/main/kotlin/app/linkpoint/viewer/ui",
                "wear/src/main/kotlin/app/linkpoint/wear/ui",
            ),
        )
        for rel_root in manifest.ui_kotlin_source_roots:
            self.assertTrue((repo_root / rel_root).is_dir(), f"Missing UI root: {rel_root}")
        for rel_path in manifest.non_ui_module_lcars_contract_files:
            self.assertTrue((repo_root / rel_path).is_file(), f"Missing LCARS contract file: {rel_path}")
        for rel_ui in manifest.core_chrome_wrapper_files | manifest.verified_container_alpha_exemption_files:
            self.assertTrue(
                any((repo_root / root / rel_ui).is_file() for root in manifest.ui_kotlin_source_roots),
                f"Missing UI file: {rel_ui}",
            )
        self.assertIn("raw_bevel3d", manifest.inline_exemption_markers)
        self.assertIn("disabled_alpha", manifest.inline_exemption_markers)
        for marker, files in manifest.non_spacing_inline_exemption_allowlists.items():
            for rel_ui in files:
                self.assertTrue(
                    any((repo_root / root / rel_ui).is_file() for root in manifest.ui_kotlin_source_roots),
                    f"Missing non_spacing_inline_exemption_allowlists[{marker!r}] UI file: {rel_ui}",
                )
        for rel_ui in manifest.win95_chrome_bevel_guarded_files:
            self.assertTrue(
                any((repo_root / root / rel_ui).is_file() for root in manifest.ui_kotlin_source_roots),
                f"Missing win95_chrome_bevel_guarded_files UI file: {rel_ui}",
            )

    def test_trailing_inline_action_row_in_non_scrollable_modal_guardrail(self) -> None:
        from ui_semantic_token_invariants import (
            find_trailing_inline_action_row_in_non_scrollable_modal_violations,
        )

        sample = "\n".join(
            [
                "@Composable",
                "fun SampleModals() {",
                '    ThemedDialog(title = "InlineDialogFooter", onDismissRequest = {}, scrollableBody = false) {',
                "        Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {",
                '            Text("Body")',
                "        }",
                "        ThemedFlowActionRow(horizontalArrangement = Arrangement.End) {",
                '            ThemedButton(onClick = {}) { Text("Cancel") }',
                "        }",
                "    }",
                '    ThemedBottomSheet(onDismissRequest = {}, title = "InlineSheetFooter", scrollableBody = false) {',
                "        Column(modifier = Modifier.fillMaxWidth()) {",
                "            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {",
                '                item { Text("Item") }',
                "            }",
                "            Row(modifier = Modifier.fillMaxWidth()) {",
                '                ThemedButton(onClick = {}) { Text("Apply") }',
                "            }",
                "        }",
                "    }",
                "    ThemedDialog(",
                '        title = "SafePinnedFooter",',
                "        onDismissRequest = {},",
                "        scrollableBody = false,",
                '        confirmButton = { ThemedButton(onClick = {}) { Text("Done") } },',
                "    ) {",
                "        Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {",
                '            Text("Body")',
                "        }",
                "    }",
                "    ThemedBottomSheet(",
                "        onDismissRequest = {},",
                '        paneTitleText = "SafePinnedSheetFooter",',
                "        scrollableBody = false,",
                '        footer = { Row { ThemedButton(onClick = {}) { Text("Close") } } },',
                "    ) {",
                "        Column(modifier = Modifier.fillMaxWidth()) {",
                "            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {",
                '                item { Text("Item") }',
                "            }",
                "        }",
                "    }",
                '    ThemedDialog(title = "ScrollableOuter", onDismissRequest = {}, scrollableBody = true) {',
                "        Row(modifier = Modifier.fillMaxWidth()) {",
                '            ThemedButton(onClick = {}) { Text("Trailing") }',
                "        }",
                "    }",
                "}",
            ]
        )
        violations = find_trailing_inline_action_row_in_non_scrollable_modal_violations(
            sample,
            "SampleModals.kt",
        )
        self.assertEqual(
            violations,
            [
                "SampleModals.kt:7: trailing inline ThemedFlowActionRow action row containing ThemedButton inside ThemedDialog(scrollableBody = false) without pinned confirmButton/dismissButton/footer slot",
                "SampleModals.kt:16: trailing inline Row action row containing ThemedButton inside ThemedBottomSheet(scrollableBody = false) without pinned confirmButton/dismissButton/footer slot",
            ],
        )

    def test_promoted_zero_allowlist_corner_radius_and_fixed_width_checks(self) -> None:
        from ui_semantic_token_invariants import (
            find_fixed_width_container_violations,
            find_literal_corner_radius_violations,
        )

        corner_src = "\n".join(
            [
                "val ok = CornerRadius(cornerRad, cornerRad)",
                "// CornerRadius(6.dp.toPx(), 6.dp.toPx())",
                "* CornerRadius(4.dp.toPx(), 4.dp.toPx())",
                "/* CornerRadius(3.dp.toPx(), 3.dp.toPx()) */",
                "val bad = CornerRadius(6.dp.toPx(), 6.dp.toPx())",
            ]
        )
        corner_hits = find_literal_corner_radius_violations(corner_src, "CanvasOverlay.kt")
        self.assertEqual(len(corner_hits), 1)
        self.assertIn("CanvasOverlay.kt:5:", corner_hits[0])

        width_src = "\n".join(
            [
                "Modifier.width(48.dp)",
                "Modifier.widthIn(min = 136.dp, max = 240.dp)",
                "// Modifier.width(180.dp)",
                "Modifier.width(136.dp)",
            ]
        )
        width_hits = find_fixed_width_container_violations(width_src, "SampleCard.kt")
        self.assertEqual(len(width_hits), 1)
        self.assertIn("SampleCard.kt:4:", width_hits[0])

    def test_promoted_ratcheted_spacing_and_layout_checks_and_zero_slack(self) -> None:
        from ui_semantic_token_invariants import (
            UiTokenExemptionManifest,
            check_ui_semantic_token_invariants,
            find_ad_hoc_max_width_breakpoint_violations,
            find_fixed_height_container_violations,
            find_literal_content_padding_violations,
            find_literal_padding_violations,
            find_literal_spacer_violations,
            find_unguarded_draw_round_rect_violations,
        )

        # Literal padding, contentPadding, and Spacer (including MIME "*/*" string literal resilience)
        spacing_src = "\n".join(
            [
                'val mime = "*/*"',
                "Box(Modifier.padding(12.dp)) {}",
                "Box(Modifier.padding(8.dp)) {} // guardrail-allow-literal-padding: optical offset",
                "Box(Modifier.padding(2.dp)) {}",
                "ThemedButton(contentPadding = PaddingValues(8.dp)) {}",
                "Spacer(Modifier.height(12.dp))",
            ]
        )
        self.assertEqual(len(find_literal_padding_violations(spacing_src, "Sample.kt")), 1)
        self.assertEqual(len(find_literal_content_padding_violations(spacing_src, "Sample.kt")), 1)
        self.assertEqual(len(find_literal_spacer_violations(spacing_src, "Sample.kt")), 1)

        # drawRoundRect chamfer guard (enclosing when/if-else blocks, >35 lines apart, masked strings/comments)
        padding_lines = [f"            val spacer{i} = {i}" for i in range(40)]
        drr_src = "\n".join(
            [
                "Canvas(Modifier) {",
                "    drawRoundRect(color = cs.primary)",
                "    when (style) {",
                "        HudOverlayCornerStyle.CHAMFER -> drawPath(p, cs.primary)",
                *padding_lines,
                "        HudOverlayCornerStyle.ROUNDED -> drawRoundRect(color = cs.secondary)",
                "    }",
                "    when (trackStyle) {",
                "        SliderTrackStyle.ROUNDED -> {",
                "            drawRoundRect(color = cs.primary)",
                "        }",
                *padding_lines,
                "        SliderTrackStyle.CHAMFERED -> {",
                "            drawPath(p, cs.primary)",
                "        }",
                "        SliderTrackStyle.PILL -> {",
                "            drawRoundRect(color = cs.secondary)",
                "        }",
                "    }",
                "    when (meterStyle) {",
                "        SegmentedMeterCornerStyle.CHAMFER -> buildChamferedRectPath(p)",
                *padding_lines,
                "        SegmentedMeterCornerStyle.ROUNDED -> drawRoundRect(color = cs.tertiary)",
                "    }",
                "    when {",
                "        isCyber -> {",
                '            val fakeBrace = "}"',
                "            reusablePath.setChamferedRect(0f, 0f, w, h, 3f)",
                "            drawPath(reusablePath, cs.primary)",
                "        }",
                "        else -> drawRoundRect(color = cs.background)",
                "    }",
                "    if (isChamfered) {",
                "        drawChamferedRect(p)",
                "    } else {",
                "        drawRoundRect(color = cs.surface)",
                "    }",
                "    // CardStyle.CHAMFER in a comment must not guard an unguarded call",
                "    drawRoundRect(color = cs.error)",
                "}",
            ]
        )
        drr_hits = find_unguarded_draw_round_rect_violations(drr_src, "Card.kt")
        self.assertEqual(len(drr_hits), 2, f"Expected 2 unguarded drawRoundRect hits, got: {drr_hits}")
        self.assertIn("Card.kt:2:", drr_hits[0])
        self.assertIn("drawRoundRect(color = cs.error)", drr_hits[1])

        # ad-hoc maxWidth breakpoint & fixed height
        layout_src = "\n".join(
            [
                "if (maxWidth >= 360.dp) {}",
                "if (maxWidth > 0.dp) {}",
                "Modifier.height(48.dp)",
                "Modifier.height(24.dp)",
            ]
        )
        self.assertEqual(
            len(find_ad_hoc_max_width_breakpoint_violations(layout_src, "Panel.kt", rel_ui="Panel.kt")),
            1,
        )
        self.assertEqual(
            find_ad_hoc_max_width_breakpoint_violations(layout_src, "WindowPosture.kt", rel_ui="WindowPosture.kt"),
            [],
        )
        self.assertEqual(len(find_fixed_height_container_violations(layout_src, "Panel.kt")), 1)

        # ad-hoc maxHeight breakpoint & raw LocalWindowInfo.current.containerSize dp breakpoint
        from ui_semantic_token_invariants import (
            default_ui_token_exemption_manifest,
            find_ad_hoc_max_height_breakpoint_violations,
            find_raw_window_container_size_breakpoint_violations,
        )

        max_height_src = "\n".join(
            [
                "if (maxHeight < 480.dp) {}",
                "if (maxHeight > 0.dp) {}",
                "// if (maxHeight < 360.dp) {}",
            ]
        )
        self.assertEqual(
            len(find_ad_hoc_max_height_breakpoint_violations(max_height_src, "Sheet.kt", rel_ui="Sheet.kt")),
            1,
        )
        self.assertEqual(
            find_ad_hoc_max_height_breakpoint_violations(
                max_height_src, "WindowPosture.kt", rel_ui="WindowPosture.kt"
            ),
            [],
        )

        exempt_cs_files = default_ui_token_exemption_manifest().window_container_size_breakpoint_exempt_files
        container_size_bad_src = "\n".join(
            [
                "val density = LocalDensity.current",
                "val windowWidthDp = with(density) {",
                "    LocalWindowInfo.current.containerSize.width.toDp()",
                "}",
                "val isWide = windowWidthDp >= 600.dp",
                "val directWide = with(density) { LocalWindowInfo.current.containerSize.width.toDp() >= 840.dp }",
                "val positiveGuard = windowWidthDp > 0.dp",
                "// if (windowWidthDp >= 600.dp) {}",
            ]
        )
        self.assertEqual(
            len(
                find_raw_window_container_size_breakpoint_violations(
                    container_size_bad_src,
                    "Banner.kt",
                    rel_ui="Banner.kt",
                    exempt_files=exempt_cs_files,
                )
            ),
            2,
        )
        self.assertEqual(
            find_raw_window_container_size_breakpoint_violations(
                container_size_bad_src,
                "components/ThemedDialog.kt",
                rel_ui="components/ThemedDialog.kt",
                exempt_files=exempt_cs_files,
            ),
            [],
        )
        container_size_helper_src = "\n".join(
            [
                "val containerSize = LocalWindowInfo.current.containerSize",
                "val windowWidthDp = with(density) { containerSize.width.toDp() }",
                "val windowHeightDp = with(density) { containerSize.height.toDp() }",
                "val bounds = resolveTabletModalBounds(windowWidthDp, windowHeightDp)",
            ]
        )
        self.assertEqual(
            len(
                find_raw_window_container_size_breakpoint_violations(
                    container_size_helper_src,
                    "DialogHost.kt",
                    rel_ui="DialogHost.kt",
                    exempt_files=exempt_cs_files,
                )
            ),
            1,
        )
        self.assertEqual(
            find_raw_window_container_size_breakpoint_violations(
                container_size_helper_src,
                "components/ThemedDialog.kt",
                rel_ui="components/ThemedDialog.kt",
                exempt_files=exempt_cs_files,
            ),
            [],
        )

        # All retired ratcheted categories enforce strict zero-allowlist compliance.
        minimal_manifest = UiTokenExemptionManifest(
            schema_version=1,
            inline_exemption_markers={},
            raw_black_white_exempt_files=frozenset(),
            raw_dialog_exempt_files=frozenset(),
            raw_dropdown_menu_exempt_files=frozenset(),
            raw_material3_control_exempt_files=frozenset(),
            raw_snackbar_host_exempt_files=frozenset(),
            core_chrome_wrapper_files=frozenset(),
            core_divider_wrapper_files=frozenset(),
            raw_font_scale_allowed_files=frozenset(),
            docked_sheet_and_canonical_shell_files=(),
            canonical_theme_registry_files=frozenset(),
            shell_chrome_allowed_core_imports=frozenset(),
            motion_tokens_allowed_world_imports=frozenset(),
            desktop_chrome_adaptive_height_files=(),
            viewport_overlay_guarded_files=(),
            viewport_overlay_tokens_file="ViewportOverlayTokens.kt",
            pip_boy_audited_shared_files=frozenset(),
            raw_disabled_modifier_alpha_exempt_files=frozenset(),
            self_tinted_semantic_fill_helper_exempt_files=frozenset(),
            verified_container_alpha_exemption_files=frozenset(),
            decorative_or_glass_gated_surface_fill_counts={},
        )
        one_pad = "fun A() { Box(Modifier.padding(8.dp)) {} }\n"
        clean_src = "fun A() { Box(Modifier.padding(LocalLinkpointDensity.current.cardPadding)) {} }\n"
        two_content_pad = (
            "fun A() {\n"
            "    LazyColumn(contentPadding = PaddingValues(12.dp)) {}\n"
            "    LazyColumn(contentPadding = PaddingValues(16.dp)) {}\n"
            "}\n"
        )
        two_spacers = "fun A() { Spacer(Modifier.height(6.dp)); Spacer(Modifier.width(8.dp)) }\n"
        two_overrides = (
            "fun A() {\n"
            "    val a = 1 // guardrail-allow-literal-spacing: reason 1\n"
            "    val b = 2 // guardrail-allow-literal-spacing: reason 2\n"
            "}\n"
        )
        two_round_rects = (
            "fun A() {\n"
            "    drawRoundRect(color = c)\n"
            "    drawRoundRect(color = c)\n"
            "}\n"
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(
                check_ui_semantic_token_invariants(
                    root,
                    {"CleanScreen.kt": clean_src},
                    minimal_manifest,
                    strict_manifest_checks=False,
                ),
                [],
            )
            pad_violations = check_ui_semantic_token_invariants(
                root,
                {"ScreenB.kt": one_pad},
                minimal_manifest,
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("ScreenB.kt:1: literal >= 4.dp .padding(...)" in v for v in pad_violations),
                f"Expected strict padding violation, got: {pad_violations}",
            )
            cp_violations = check_ui_semantic_token_invariants(
                root,
                {"ScreenB.kt": two_content_pad},
                minimal_manifest,
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("ScreenB.kt:2: literal >= 4.dp contentPadding = PaddingValues(...)" in v for v in cp_violations),
                f"Expected strict contentPadding violation, got: {cp_violations}",
            )
            spacer_violations = check_ui_semantic_token_invariants(
                root,
                {"ScreenB.kt": two_spacers},
                minimal_manifest,
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("ScreenB.kt:1: literal >= 4.dp Spacer(...)" in v for v in spacer_violations),
                f"Expected strict spacer violation, got: {spacer_violations}",
            )
            override_violations = check_ui_semantic_token_invariants(
                root,
                {"ScreenB.kt": two_overrides},
                minimal_manifest,
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("ScreenB.kt:2: inline spacing override marker" in v for v in override_violations),
                f"Expected strict inline override violation, got: {override_violations}",
            )
            drr_violations = check_ui_semantic_token_invariants(
                root,
                {"ScreenA.kt": two_round_rects},
                minimal_manifest,
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("ScreenA.kt:2:" in v and "drawRoundRect" in v for v in drr_violations),
                f"Expected strict drawRoundRect violation, got: {drr_violations}",
            )

    def test_promoted_ungated_multi_button_row_high_risk_and_ratchet(self) -> None:
        from ui_semantic_token_invariants import find_ungated_multi_button_row_violations

        clamped_src = "\n".join(
            [
                "Row(modifier = Modifier.fillMaxWidth()) {",
                "    ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) {",
                '        Text("Confirm", maxLines = 1)',
                "    }",
                "    ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) {",
                '        Text("Cancel")',
                "    }",
                "}",
            ]
        )
        hr, leg = find_ungated_multi_button_row_violations(clamped_src, "Dialog.kt", rel_ui="Dialog.kt")
        self.assertEqual(len(hr), 1)
        self.assertEqual(leg, [])

        legacy_src = "\n".join(
            [
                "Row(modifier = Modifier.fillMaxWidth()) {",
                '    ThemedButton(onClick = {}) { Text("A") }',
                '    ThemedButton(onClick = {}) { Text("B") }',
                "}",
            ]
        )
        hr2, leg2 = find_ungated_multi_button_row_violations(legacy_src, "Card.kt", rel_ui="Card.kt")
        self.assertEqual(hr2, [])
        self.assertEqual(len(leg2), 1)

        gated_src = "\n".join(
            [
                "val isCompact = isCompactActionBarSpace(maxWidth, currentEffectiveFontScale())",
                "if (!isCompact) {",
                "    Row(modifier = Modifier.fillMaxWidth()) {",
                '        ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) { Text("A", maxLines = 1) }',
                '        ThemedButton(onClick = {}) { Text("B") }',
                "    }",
                "}",
            ]
        )
        self.assertEqual(
            find_ungated_multi_button_row_violations(gated_src, "Gated.kt", rel_ui="Gated.kt"),
            ([], []),
        )

    def test_removed_drained_ui_allowlists_enforce_zero_tolerance(self) -> None:
        import ui_semantic_token_invariants as ui_inv
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        self.assertFalse(hasattr(ui_inv, "UiRatchetedTokenAllowlists"))
        self.assertFalse(hasattr(ui_inv, "load_ui_ratcheted_token_allowlists"))
        self.assertFalse(hasattr(ui_inv, "_evaluate_ratcheted_count_map"))

        max_width_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun Panel() {\n"
            "    val isWide = maxWidth >= 600.dp\n"
            "}\n"
        )
        fixed_height_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun Card() {\n"
            "    Box(Modifier.height(48.dp)) {}\n"
            "}\n"
        )
        ungated_row_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun Actions() {\n"
            "    Row(modifier = Modifier.fillMaxWidth()) {\n"
            '        ThemedButton(onClick = {}) { Text("A") }\n'
            '        ThemedButton(onClick = {}) { Text("B") }\n'
            "    }\n"
            "}\n"
        )
        with tempfile.TemporaryDirectory() as tmp:
            violations = check_ui_semantic_token_invariants(
                Path(tmp),
                {
                    "MaxWidthScreen.kt": max_width_src,
                    "FixedHeightScreen.kt": fixed_height_src,
                    "UngatedRowScreen.kt": ungated_row_src,
                },
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("MaxWidthScreen.kt" in v and "maxWidth" in v for v in violations),
                f"Expected unconditional ad-hoc maxWidth breakpoint violation, got: {violations}",
            )
            self.assertTrue(
                any("FixedHeightScreen.kt" in v and ".height(" in v for v in violations),
                f"Expected unconditional fixed .height(>=40.dp) violation, got: {violations}",
            )
            self.assertTrue(
                any("UngatedRowScreen.kt" in v and "multi-button Row" in v for v in violations),
                f"Expected unconditional un-gated multi-button Row violation, got: {violations}",
            )

    def test_inline_spacing_override_marker_budget_enforcement(self) -> None:
        from ui_semantic_token_invariants import find_inline_spacing_override_markers

        src = "\n".join(
            [
                "// guardrail-allow-zero-padding: edge-to-edge canvas",
                "Box(Modifier.padding(8.dp)) {} // guardrail-allow-literal-padding: optical bezel",
                "Spacer(Modifier.width(6.dp)) // guardrail-allow-literal-spacer: hardware gap",
                "// guardrail-allow-hardcoded-color: unrelated marker",
            ]
        )
        hits = find_inline_spacing_override_markers(src, "Screen.kt")
        self.assertEqual(len(hits), 3)

    def test_check_repo_scans_wear_main_and_test_kotlin_roots(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / UI_KOTLIN_REL_PATH).mkdir(parents=True, exist_ok=True)
            (root / UI_KOTLIN_REL_PATH / "CleanScreen.kt").write_text(
                "package app.linkpoint.viewer.ui\nfun CleanScreen() = Unit\n",
                encoding="utf-8",
            )
            wear_main = root / "wear/src/main/kotlin/app/linkpoint/wear/WearSample.kt"
            wear_main.parent.mkdir(parents=True, exist_ok=True)
            wear_main.write_text(
                "package app.linkpoint.wear\nfun cleanWear() = Unit\n",
                encoding="utf-8",
            )
            wear_test = root / "wear/src/test/kotlin/app/linkpoint/wear/WearSampleTest.kt"
            wear_test.parent.mkdir(parents=True, exist_ok=True)
            wear_test.write_text(
                "package app.linkpoint.wear\nfun cleanWearTest() = Unit\n",
                encoding="utf-8",
            )

            violations, _, main_count = check_repo(root)
            self.assertEqual(violations, [])
            self.assertEqual(main_count, 2)

            # Obsolete Build.VERSION_CODES and forbidden collectAsState in wear/src/main/kotlin fail.
            wear_main.write_text(
                "package app.linkpoint.wear\n"
                "import android.os.Build\n"
                "fun badWear(flow: Any) {\n"
                "    val legacy = Build.VERSION_CODES.Q\n"
                "    val state = flow.collectAsState()\n"
                "}\n",
                encoding="utf-8",
            )
            main_violations, _, _ = check_repo(root)
            self.assertTrue(
                any("wear/src/main/kotlin/app/linkpoint/wear/WearSample.kt" in v and "Build.VERSION_CODES.Q" in v for v in main_violations),
                msg=f"Expected Build.VERSION_CODES.Q violation for wear main, got: {main_violations}",
            )
            self.assertTrue(
                any("wear/src/main/kotlin/app/linkpoint/wear/WearSample.kt" in v and "collectAsState" in v for v in main_violations),
                msg=f"Expected collectAsState violation for wear main, got: {main_violations}",
            )

            # Restore wear main and introduce forbidden collectAsState in wear/src/test/kotlin.
            wear_main.write_text(
                "package app.linkpoint.wear\nfun cleanWear() = Unit\n",
                encoding="utf-8",
            )
            wear_test.write_text(
                "package app.linkpoint.wear\n"
                "fun badWearTest(flow: Any) {\n"
                "    val state = flow.collectAsState()\n"
                "}\n",
                encoding="utf-8",
            )
            test_violations, _, _ = check_repo(root)
            self.assertTrue(
                any("wear/src/test/kotlin/app/linkpoint/wear/WearSampleTest.kt" in v and "collectAsState" in v for v in test_violations),
                msg=f"Expected collectAsState violation for wear test, got: {test_violations}",
            )

    def test_strict_manifest_checks_resolves_live_viewer_theme_and_skips_synthetic_tmp(
        self,
    ) -> None:
        from ui_semantic_token_invariants import (
            UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
            VIEWER_THEME_KOTLIN_REL_PATH,
        )

        repo_root = Path(__file__).resolve().parents[2]
        self.assertTrue(should_enable_strict_manifest_checks(repo_root))

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            self.assertFalse(should_enable_strict_manifest_checks(tmp_root))

            (tmp_root / UI_KOTLIN_REL_PATH).mkdir(parents=True, exist_ok=True)
            manifest_src = (repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH).read_text(
                encoding="utf-8"
            )
            manifest_dst = tmp_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
            manifest_dst.parent.mkdir(parents=True, exist_ok=True)
            manifest_dst.write_text(manifest_src, encoding="utf-8")

            with mock.patch(
                "check_kotlin_source_invariants.check_ui_semantic_token_invariants",
                return_value=[],
            ) as mocked_check:
                check_repo(tmp_root)
                mocked_check.assert_called_once()
                self.assertFalse(mocked_check.call_args.kwargs["strict_manifest_checks"])

            look_resolver = tmp_root / VIEWER_THEME_KOTLIN_REL_PATH / "LookResolver.kt"
            look_resolver.parent.mkdir(parents=True, exist_ok=True)
            look_resolver.write_text("package app.linkpoint.viewer.theme\n", encoding="utf-8")
            self.assertTrue(should_enable_strict_manifest_checks(tmp_root))

            with mock.patch(
                "check_kotlin_source_invariants.check_ui_semantic_token_invariants",
                return_value=[],
            ) as mocked_check:
                check_repo(tmp_root)
                mocked_check.assert_called_once()
                self.assertTrue(mocked_check.call_args.kwargs["strict_manifest_checks"])

    def test_viewer_theme_ui_directory_is_scanned_and_isolated(self) -> None:
        from ui_semantic_token_invariants import (
            VIEWER_THEME_UI_KOTLIN_REL_PATH,
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / UI_KOTLIN_REL_PATH).mkdir(parents=True, exist_ok=True)
            viewer_theme_ui = root / VIEWER_THEME_UI_KOTLIN_REL_PATH / "components"
            viewer_theme_ui.mkdir(parents=True, exist_ok=True)
            (root / VIEWER_THEME_UI_KOTLIN_REL_PATH / "ShellChromePrimitivesCore.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import app.linkpoint.core.ForbiddenCoreType\n"
                "val ok = 1\n",
                encoding="utf-8",
            )
            (viewer_theme_ui / "SampleSurface.kt").write_text(
                "package app.linkpoint.viewer.ui.components\n"
                "fun sample() {\n"
                "    val b = BorderStroke(1.dp, color)\n"
                "    val m = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)\n"
                "    drawRoundRect(color = color, cornerRadius = corner)\n"
                "}\n",
                encoding="utf-8",
            )

            violations, ui_count, _ = check_repo(root)
            self.assertEqual(ui_count, 2)
            self.assertTrue(
                any(
                    "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/ShellChromePrimitivesCore.kt" in v
                    and "ForbiddenCoreType" in v
                    for v in violations
                ),
                msg=f"Expected ShellChromePrimitivesCore import isolation violation, got: {violations}",
            )
            self.assertTrue(
                any(
                    "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/SampleSurface.kt" in v
                    and "BorderStroke" in v
                    for v in violations
                ),
                msg=f"Expected viewer-theme BorderStroke violation, got: {violations}",
            )
            self.assertTrue(
                any(
                    "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/SampleSurface.kt" in v
                    and "literal >= 4.dp .padding" in v
                    for v in violations
                ),
                msg=f"Expected viewer-theme literal padding violation, got: {violations}",
            )
            self.assertTrue(
                any(
                    "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/SampleSurface.kt" in v
                    and "unguarded drawRoundRect" in v
                    for v in violations
                ),
                msg=f"Expected viewer-theme unguarded drawRoundRect violation, got: {violations}",
            )

    def test_lcars_pill_and_checkbox_regexes_match_branches_and_flag_hardcoded_dp(self) -> None:
        from ui_semantic_token_invariants import (
            _HARDCODED_LCARS_GEOMETRY_DP_RE,
            _LCARS_CONTEXT_HEADER_RE,
            check_ui_semantic_token_invariants,
            collect_lcars_branch_lines,
            default_ui_token_exemption_manifest,
        )

        def _locate_anchor_lines(source: str, anchors: tuple[str, ...], label: str) -> set[int]:
            source_lines = source.splitlines()
            expected_lines: set[int] = set()
            for anchor in anchors:
                matched = {
                    idx for idx, line in enumerate(source_lines, start=1) if anchor in line
                }
                self.assertTrue(
                    matched,
                    msg=f"Expected anchor {anchor!r} in {label}",
                )
                expected_lines.update(matched)
            return expected_lines

        from ui_semantic_token_invariants import (
            UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
            load_ui_token_exemption_manifest,
        )

        repo_root = Path(__file__).resolve().parents[2]
        manifest, manifest_errors = load_ui_token_exemption_manifest(
            repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
        )
        self.assertEqual(manifest_errors, [])

        def _read_manifest_ui_file(rel_ui: str) -> str:
            for ui_root in manifest.ui_kotlin_source_roots:
                candidate = repo_root / ui_root / rel_ui
                if candidate.is_file():
                    return candidate.read_text(encoding="utf-8")
            self.fail(f"Missing UI file in manifest ui_kotlin_source_roots: {rel_ui}")

        settings_src = _read_manifest_ui_file("SettingsThemeStyleCards.kt")
        settings_lines = {
            line_no for line_no, _, _ in collect_lcars_branch_lines(settings_src, _LCARS_CONTEXT_HEADER_RE)
        }
        expected_settings_lines = _locate_anchor_lines(
            settings_src,
            (
                "PresetGroupHeaderIndicator.LCARS_PILL_CAP",
                "LcarsPillCap(",
                "shape = lcars.pillShape",
            ),
            "SettingsThemeStyleCards.kt",
        )
        self.assertTrue(
            settings_lines.issuperset(expected_settings_lines),
            msg=(
                f"Expected LCARS_PILL_CAP/LcarsPillCap lines {sorted(expected_settings_lines)} "
                f"in SettingsThemeStyleCards.kt, got: {sorted(settings_lines)}"
            ),
        )

        palettes_src = _read_manifest_ui_file("components/SkinNativeControlPalettes.kt")
        palettes_lines = {
            line_no for line_no, _, _ in collect_lcars_branch_lines(palettes_src, _LCARS_CONTEXT_HEADER_RE)
        }
        expected_palettes_lines = _locate_anchor_lines(
            palettes_src,
            (
                "data class LcarsCheckboxColors",
                "fun resolveLcarsCheckboxColors",
            ),
            "SkinNativeControlPalettes.kt",
        )
        self.assertTrue(
            palettes_lines.issuperset(expected_palettes_lines),
            msg=(
                f"Expected LcarsCheckboxColors/resolveLcarsCheckboxColors lines "
                f"{sorted(expected_palettes_lines)} in SkinNativeControlPalettes.kt, "
                f"got: {sorted(palettes_lines)}"
            ),
        )

        self.assertIsNotNone(
            _HARDCODED_LCARS_GEOMETRY_DP_RE.search("ControlStyle.LCARS_PILL -> 12.dp")
        )
        self.assertIsNotNone(
            _HARDCODED_LCARS_GEOMETRY_DP_RE.search("PresetGroupHeaderIndicator.LCARS_PILL_CAP -> 8.dp")
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            synthetic = {
                "SampleLcarsPill.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "fun sample(style: Style) {\n"
                    "    when (style) {\n"
                    "        Style.LCARS_PILL -> 12.dp\n"
                    "        Style.LCARS_PILL_CAP -> 8.dp\n"
                    "    }\n"
                    "}\n"
                ),
            }
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                synthetic,
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            dp_hits = [v for v in violations if "hardcoded LCARS geometry dp literal" in v]
            self.assertEqual(len(dp_hits), 2, msg=f"Expected 2 LCARS pill dp violations, got: {violations}")

    def test_lcars_adaptive_height_manifest_and_expanded_context_header_guardrails(self) -> None:
        from ui_semantic_token_invariants import (
            UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
            _LCARS_CONTEXT_HEADER_RE,
            check_ui_semantic_token_invariants,
            load_ui_token_exemption_manifest,
        )

        repo_root = Path(__file__).resolve().parents[2]
        manifest, manifest_errors = load_ui_token_exemption_manifest(
            repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
        )
        self.assertEqual(manifest_errors, [])
        self.assertIn("RootLcarsShell.kt", manifest.desktop_chrome_adaptive_height_files)
        self.assertIn("LcarsSplitFrameSections.kt", manifest.desktop_chrome_adaptive_height_files)

        for symbol in (
            "LcarsPanelSpine",
            "LcarsCodeBadge",
            "LcarsSweepBar",
            "LcarsDualCapsuleHandle",
            "LcarsDecorativeText",
            "look.lcars",
        ):
            self.assertIsNotNone(
                _LCARS_CONTEXT_HEADER_RE.search(symbol),
                msg=f"Expected _LCARS_CONTEXT_HEADER_RE to match {symbol}",
            )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            synthetic = {
                "RootLcarsShell.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "fun sampleRoot() {\n"
                    "    Box(Modifier.height(24.dp))\n"
                    "}\n"
                ),
                "LcarsSplitFrameSections.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "fun sampleSplit() {\n"
                    "    Box(Modifier.height(24.dp))\n"
                    "}\n"
                ),
                "FloaterWindowFrame.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "fun sampleFloater(look: Look) {\n"
                    "    val lcars = look.lcars\n"
                    "    val spineWidth = 14.dp\n"
                    "    LcarsDecorativeText(\n"
                    "        barHeight = 12.dp,\n"
                    "    )\n"
                    "}\n"
                ),
            }
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                synthetic,
                manifest,
                strict_manifest_checks=False,
            )
            fixed_height_hits = [v for v in violations if "fixed .height(...) modifier in desktop/shell chrome" in v]
            self.assertTrue(
                any("RootLcarsShell.kt" in v for v in fixed_height_hits),
                msg=f"Expected fixed .height() violation for RootLcarsShell.kt, got: {violations}",
            )
            self.assertTrue(
                any("LcarsSplitFrameSections.kt" in v for v in fixed_height_hits),
                msg=f"Expected fixed .height() violation for LcarsSplitFrameSections.kt, got: {violations}",
            )
            lcars_geom_hits = [
                v for v in violations if "FloaterWindowFrame.kt" in v and "hardcoded LCARS geometry dp literal" in v
            ]
            self.assertEqual(
                len(lcars_geom_hits),
                2,
                msg=f"Expected 2 hardcoded LCARS geometry violations in FloaterWindowFrame.kt, got: {violations}",
            )

    def test_wear_semantic_token_invariants_reject_raw_colors_bare_theme_and_dp_literals(self) -> None:
        from ui_semantic_token_invariants import find_wear_semantic_token_violations

        offending = (
            "package app.linkpoint.wear.ui\n"
            "fun Sample() {\n"
            "    MaterialTheme {\n"
            "        val c = Color(0xFF4CAF50)\n"
            "        val pad = 10.dp\n"
            "        materialScope(context = ctx, deviceConfiguration = params) {\n"
            "            DimensionBuilders.dp(6f)\n"
            "        }\n"
            "    }\n"
            "}\n"
        )
        violations = find_wear_semantic_token_violations(
            offending, "wear/src/main/kotlin/app/linkpoint/wear/ui/Sample.kt"
        )
        self.assertEqual(len(violations), 5, msg=f"Expected 5 Wear violations, got: {violations}")

        clean = (
            "package app.linkpoint.wear.ui\n"
            "fun Sample(palette: WearResolvedPalette) {\n"
            "    LinkpointWearTheme(paletteKey = palette.paletteKey) {\n"
            "        val pad = WearSpacingTokens.ListItemSpacing\n"
            "        materialScope(context = ctx, deviceConfiguration = params, defaultColorScheme = wearProtoLayoutColorScheme(palette)) {}\n"
            "    }\n"
            "}\n"
        )
        self.assertEqual(
            find_wear_semantic_token_violations(clean, "wear/src/main/kotlin/app/linkpoint/wear/ui/Sample.kt"),
            [],
        )
        self.assertEqual(
            find_wear_semantic_token_violations(
                offending, "wear/src/main/kotlin/app/linkpoint/wear/ui/GeneratedWearDesignTokens.kt"
            ),
            [],
        )
        self.assertEqual(
            find_wear_semantic_token_violations(
                offending,
                "wear/src/main/kotlin/app/linkpoint/wear/ui/palettes/GeneratedWearDesignTokensModernDark.kt",
            ),
            [],
        )
        self.assertTrue(
            find_wear_semantic_token_violations(
                offending,
                "wear/src/main/kotlin/app/linkpoint/wear/ui/palettes/HandwrittenWearPalette.kt",
            ),
            "Non-generated files under wear/.../palettes/ must not be exempted",
        )

    def test_raw_clickable_safe_list_item_and_surface_guardrails(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            find_raw_clickable_safe_list_item_violations,
            find_raw_clickable_themed_surface_or_card_violations,
            find_shared_component_missing_themed_interactive_state_violations,
        )

        offending_row = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            "    SafeListItem(\n"
            "        headlineContent = { Text(\"A\") },\n"
            "        modifier = Modifier.audioClickable(role = Role.Button) { },\n"
            "    )\n"
            "}\n"
        )
        self.assertEqual(len(find_raw_clickable_safe_list_item_violations(offending_row, "Sample.kt")), 1)

        clean_row = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            "    SafeListItem(\n"
            "        headlineContent = { Text(\"A\") },\n"
            "        role = Role.Button,\n"
            "        onClick = { },\n"
            "    )\n"
            "}\n"
        )
        self.assertEqual(find_raw_clickable_safe_list_item_violations(clean_row, "Sample.kt"), [])

        clean_toggle_row = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            "    SafeListItem(\n"
            "        headlineContent = { Text(\"A\") },\n"
            "        modifier = Modifier\n"
            "            .themedInteractiveState(interactionSource = src)\n"
            "            .audioToggleable(value = true, interactionSource = src, indication = null) { },\n"
            "    )\n"
            "}\n"
        )
        self.assertEqual(find_raw_clickable_safe_list_item_violations(clean_toggle_row, "Sample.kt"), [])

        offending_surface = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            "    ThemedSurface(\n"
            "        modifier = Modifier.audioClickable(role = Role.Button) { },\n"
            "    ) { }\n"
            "    ThemedCard(\n"
            "        modifier = Modifier.audioSelectable(selected = true) { },\n"
            "    ) { }\n"
            "}\n"
        )
        self.assertEqual(len(find_raw_clickable_themed_surface_or_card_violations(offending_surface, "Sample.kt")), 2)

        missing_shared = find_shared_component_missing_themed_interactive_state_violations(
            "package app.linkpoint.viewer.ui.components\nfun Bar() = Unit\n",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/components/ParcelAudioBar.kt",
            rel_ui="components/ParcelAudioBar.kt",
        )
        self.assertEqual(len(missing_shared), 1)

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                {
                    "LegacyScreen.kt": offending_surface,
                    "UnlistedScreen.kt": offending_surface,
                },
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            legacy_hits = [
                v
                for v in violations
                if "LegacyScreen.kt" in v and "attaches raw click/toggle/select modifier" in v
            ]
            self.assertEqual(
                len(legacy_hits),
                2,
                f"Expected raw clickable surfaces to fail unconditionally without allowlist exemptions: {violations}",
            )
            unlisted_hits = [
                v
                for v in violations
                if "UnlistedScreen.kt" in v and "attaches raw click/toggle/select modifier" in v
            ]
            self.assertEqual(
                len(unlisted_hits),
                2,
                f"Expected raw clickable surface violations, got: {violations}",
            )

    def test_viewer_ui_state_lcars_token_violations_fail_check_repo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            app_ui = tmp_root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            app_ui.mkdir(parents=True)
            (app_ui / "Clean.kt").write_text("package app.linkpoint.viewer.ui\n", encoding="utf-8")

            state_ui = tmp_root / "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui"
            state_ui.mkdir(parents=True)
            (state_ui / "LcarsRegressed.kt").write_text(
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "fun LcarsChip(chrome: NavChrome) {",
                        "    when (chrome) {",
                        "        NavChrome.LCARS_CONSOLE -> {",
                        "            val shape = RoundedCornerShape(12.dp)",
                        "            val weight = FontWeight.Black",
                        "        }",
                        "    }",
                        "}",
                        "",
                    ]
                ),
                encoding="utf-8",
            )

            violations, ui_count, _ = check_repo(tmp_root)
            self.assertEqual(ui_count, 2)
            state_rel = "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/LcarsRegressed.kt"
            self.assertTrue(
                any(state_rel in v and "RoundedCornerShape" in v for v in violations),
                msg=f"Expected RoundedCornerShape violation in viewer-ui-state, got: {violations}",
            )
            self.assertTrue(
                any(state_rel in v and "FontWeight" in v for v in violations),
                msg=f"Expected FontWeight violation in viewer-ui-state, got: {violations}",
            )

    def test_unregistered_ui_source_root_fails_completeness_invariant(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            app_ui = tmp_root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            app_ui.mkdir(parents=True)
            (app_ui / "Clean.kt").write_text("package app.linkpoint.viewer.ui\n", encoding="utf-8")

            extra_ui = tmp_root / "viewer-extra/src/main/kotlin/app/linkpoint/viewer/ui"
            extra_ui.mkdir(parents=True)
            (extra_ui / "Extra.kt").write_text("package app.linkpoint.viewer.ui\n", encoding="utf-8")

            violations, _, _ = check_repo(tmp_root)
            self.assertTrue(
                any(
                    "viewer-extra/src/main/kotlin/app/linkpoint/viewer/ui" in v
                    and "ui_kotlin_source_roots" in v
                    for v in violations
                ),
                msg=f"Expected unregistered UI source root violation, got: {violations}",
            )

    def test_duplicate_relative_filenames_across_ui_modules_are_both_scanned(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            app_comp = tmp_root / "app/src/main/kotlin/app/linkpoint/viewer/ui/components"
            theme_comp = tmp_root / "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components"
            app_comp.mkdir(parents=True)
            theme_comp.mkdir(parents=True)

            (app_comp / "XmbSilkWaveMath.kt").write_text(
                "package app.linkpoint.viewer.ui.components\nval appBad = Color(0xFF123456)\n",
                encoding="utf-8",
            )
            (theme_comp / "XmbSilkWaveMath.kt").write_text(
                "package app.linkpoint.viewer.ui.components\nval themeBad = Color(0xFF654321)\n",
                encoding="utf-8",
            )

            violations, ui_count, _ = check_repo(tmp_root)
            self.assertEqual(ui_count, 2)
            self.assertTrue(
                any(
                    "app/src/main/kotlin/app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt" in v
                    for v in violations
                ),
                msg=f"Expected app XmbSilkWaveMath.kt violation without overwrite, got: {violations}",
            )
            self.assertTrue(
                any(
                    "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt" in v
                    for v in violations
                ),
                msg=f"Expected viewer-theme XmbSilkWaveMath.kt violation, got: {violations}",
            )

    # --- Invariant 22: Duplicate Kotlin paths across :app and library modules ---

    def test_duplicate_app_and_library_kotlin_path_is_rejected_and_passes_when_removed(self) -> None:
        rel_kt = Path("app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            app_file = root / MAIN_KOTLIN_REL_PATH / rel_kt
            theme_file = root / VIEWER_THEME_MAIN_KOTLIN_REL_PATH / rel_kt
            app_file.parent.mkdir(parents=True, exist_ok=True)
            theme_file.parent.mkdir(parents=True, exist_ok=True)
            app_file.write_text(
                "package app.linkpoint.viewer.ui.components\n"
                "internal object XmbSilkWaveMath\n",
                encoding="utf-8",
            )
            theme_file.write_text(
                "package app.linkpoint.viewer.ui.components\n"
                "object XmbSilkWaveMath\n",
                encoding="utf-8",
            )

            direct_violations = find_duplicate_app_and_library_kotlin_path_violations(root)
            self.assertEqual(len(direct_violations), 1)
            self.assertIn(
                "app/src/main/kotlin/app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt",
                direct_violations[0],
            )
            self.assertIn(
                "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt",
                direct_violations[0],
            )

            repo_violations, _, _ = check_repo(root)
            self.assertTrue(
                any(
                    "duplicate Kotlin source path" in v
                    and "app/src/main/kotlin/app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt" in v
                    and "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/XmbSilkWaveMath.kt" in v
                    for v in repo_violations
                ),
                msg=f"Expected duplicate Kotlin path violation from check_repo, got: {repo_violations}",
            )

            app_file.unlink()
            self.assertEqual(find_duplicate_app_and_library_kotlin_path_violations(root), [])
            repo_violations_after, _, _ = check_repo(root)
            self.assertFalse(
                any("duplicate Kotlin source path" in v for v in repo_violations_after),
                msg=f"Expected no duplicate Kotlin path violation after removing :app copy, got: {repo_violations_after}",
            )

    # --- Invariant 23: Obsolete Compose @OptIn annotations ---

    def test_obsolete_compose_opt_in_rejects_stabilized_layout_and_text_apis(self) -> None:
        layout_source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.foundation.layout.ExperimentalLayoutApi\n"
            "import androidx.compose.foundation.layout.FlowRow\n"
            "@OptIn(ExperimentalLayoutApi::class)\n"
            "@Composable\n"
            "fun SampleFlow() {\n"
            "    FlowRow {}\n"
            "}\n"
        )
        layout_violations = find_obsolete_compose_opt_in_violations(
            layout_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/SampleFlow.kt"
        )
        self.assertEqual(len(layout_violations), 1)
        self.assertIn("SampleFlow.kt:4:", layout_violations[0])
        self.assertIn("ExperimentalLayoutApi::class", layout_violations[0])

        needed_layout_source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.foundation.layout.ExperimentalLayoutApi\n"
            "import androidx.compose.foundation.layout.WindowInsets\n"
            "import androidx.compose.foundation.layout.isImeVisible\n"
            "@OptIn(ExperimentalLayoutApi::class)\n"
            "@Composable\n"
            "fun sampleImeVisible(): Boolean = WindowInsets.isImeVisible\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                needed_layout_source,
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/SharedUiComponentPrimitives.kt",
            ),
            [],
        )

        text_source = (
            "package app.linkpoint.viewer.theme\n"
            "import androidx.compose.ui.text.ExperimentalTextApi\n"
            "import androidx.compose.ui.text.font.FontVariation\n"
            "@OptIn(ExperimentalTextApi::class)\n"
            "fun sampleFont() = FontVariation.Settings(FontVariation.weight(600))\n"
        )
        text_violations = find_obsolete_compose_opt_in_violations(
            text_source, "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/PackFontRegistry.kt"
        )
        self.assertEqual(len(text_violations), 1)
        self.assertIn("PackFontRegistry.kt:4:", text_violations[0])
        self.assertIn("ExperimentalTextApi::class", text_violations[0])

        needed_text_source = (
            "package app.linkpoint.viewer.theme\n"
            "import androidx.compose.ui.text.ExperimentalTextApi\n"
            "import androidx.compose.ui.text.font.Font\n"
            "import androidx.compose.ui.text.font.FontVariation\n"
            "@OptIn(ExperimentalTextApi::class)\n"
            "fun variableFont(resId: Int) = Font(resId = resId, variationSettings = FontVariation.Settings())\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                needed_text_source, "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/PackFontRegistry.kt"
            ),
            [],
        )

    def test_obsolete_compose_opt_in_flags_unused_material3_and_allows_genuine_usage(self) -> None:
        obsolete_m3_source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.ExperimentalMaterial3Api\n"
            "import androidx.compose.material3.MaterialTheme\n"
            "import androidx.compose.material3.Text\n"
            "@OptIn(ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun StableSheet() {\n"
            "    Text(\"Hello\", style = MaterialTheme.typography.bodyMedium)\n"
            "}\n"
        )
        violations = find_obsolete_compose_opt_in_violations(
            obsolete_m3_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/StableSheet.kt"
        )
        self.assertEqual(len(violations), 1)
        self.assertIn("StableSheet.kt:5:", violations[0])
        self.assertIn("ExperimentalMaterial3Api::class", violations[0])

        needed_m3_source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.ExperimentalMaterial3Api\n"
            "import androidx.compose.material3.rememberModalBottomSheetState\n"
            "@OptIn(ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun ModalSheet() {\n"
            "    val state = rememberModalBottomSheetState()\n"
            "}\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                needed_m3_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/ModalSheet.kt"
            ),
            [],
        )

        # Callers of internal wrappers exposing @ExperimentalMaterial3Api parameter types (e.g. SheetState)
        # must be allowed to opt in.
        wrapper_m3_source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.ExperimentalMaterial3Api\n"
            "import app.linkpoint.viewer.ui.components.ThemedBottomSheet\n"
            "@OptIn(ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun WrappedSheet() {\n"
            "    ThemedBottomSheet(onDismissRequest = {}, title = \"Hi\") {}\n"
            "}\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                wrapper_m3_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/WrappedSheet.kt"
            ),
            [],
        )

        # Comments, strings, and non-target experimental APIs (ExperimentalComposeUiApi, ExperimentalTestApi)
        # must not be flagged.
        safe_source = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.ui.ExperimentalComposeUiApi\n"
            "// @OptIn(ExperimentalLayoutApi::class)\n"
            "/* @OptIn(ExperimentalTextApi::class) */\n"
            "val doc = \"@OptIn(ExperimentalMaterial3Api::class)\"\n"
            "@OptIn(ExperimentalComposeUiApi::class)\n"
            "fun focusHelper() {}\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                safe_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/FocusHelper.kt"
            ),
            [],
        )

    def test_obsolete_compose_opt_in_handles_fully_qualified_wildcard_and_combined_opt_ins(self) -> None:
        # Fully qualified obsolete Material 3 opt-in
        fq_obsolete = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.Text\n"
            "@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun ParcelState() { Text(\"Parcel\") }\n"
        )
        fq_violations = find_obsolete_compose_opt_in_violations(
            fq_obsolete, "app/src/main/kotlin/app/linkpoint/viewer/ui/ParcelAdminStateUi.kt"
        )
        self.assertEqual(len(fq_violations), 1)
        self.assertIn("ParcelAdminStateUi.kt:3:", fq_violations[0])

        # Fully qualified needed Material 3 opt-in
        fq_needed = (
            "package app.linkpoint.viewer.ui\n"
            "@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun ParcelSheet() { androidx.compose.material3.rememberModalBottomSheetState() }\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                fq_needed, "app/src/main/kotlin/app/linkpoint/viewer/ui/ParcelSheet.kt"
            ),
            [],
        )

        # Wildcard import without experimental Material 3 symbol -> flagged
        wildcard_obsolete = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.*\n"
            "@OptIn(ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun WildcardStable() { Text(\"Hi\", color = MaterialTheme.colorScheme.onSurface) }\n"
        )
        wildcard_violations = find_obsolete_compose_opt_in_violations(
            wildcard_obsolete, "app/src/main/kotlin/app/linkpoint/viewer/ui/WildcardStable.kt"
        )
        self.assertEqual(len(wildcard_violations), 1)
        self.assertIn("WildcardStable.kt:3:", wildcard_violations[0])

        # Wildcard import with genuine experimental Material 3 symbol -> allowed
        wildcard_needed = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.*\n"
            "@OptIn(ExperimentalMaterial3Api::class)\n"
            "@Composable\n"
            "fun WildcardExperimental() { ExposedDropdownMenuBox(expanded = false, onExpandedChange = {}) {} }\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                wildcard_needed, "app/src/main/kotlin/app/linkpoint/viewer/ui/WildcardExperimental.kt"
            ),
            [],
        )

        # Combined @OptIn (single-line and multi-line) with ExperimentalTestApi / ExperimentalCoroutinesApi
        combined_obsolete = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.material3.ExperimentalMaterial3Api\n"
            "import androidx.compose.ui.test.ExperimentalTestApi\n"
            "@OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)\n"
            "fun testSingleLine() {}\n"
            "@OptIn(\n"
            "    kotlinx.coroutines.ExperimentalCoroutinesApi::class,\n"
            "    androidx.compose.material3.ExperimentalMaterial3Api::class,\n"
            ")\n"
            "fun testMultiLine() {}\n"
        )
        combined_violations = find_obsolete_compose_opt_in_violations(
            combined_obsolete, "app/src/test/kotlin/app/linkpoint/viewer/ui/CombinedOptInTest.kt"
        )
        self.assertEqual(len(combined_violations), 2)
        self.assertIn("CombinedOptInTest.kt:4:", combined_violations[0])
        self.assertIn("CombinedOptInTest.kt:8:", combined_violations[1])

        # Preserving ExperimentalTestApi alone passes
        combined_cleaned = (
            "package app.linkpoint.viewer.ui\n"
            "import androidx.compose.ui.test.ExperimentalTestApi\n"
            "@OptIn(ExperimentalTestApi::class)\n"
            "fun testCleaned() {}\n"
        )
        self.assertEqual(
            find_obsolete_compose_opt_in_violations(
                combined_cleaned, "app/src/test/kotlin/app/linkpoint/viewer/ui/CombinedOptInTest.kt"
            ),
            [],
        )

    def test_obsolete_compose_opt_in_wired_into_check_repo_for_main_theme_and_test_roots(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            app_ui_dir = root / UI_KOTLIN_REL_PATH
            theme_dir = root / VIEWER_THEME_MAIN_KOTLIN_REL_PATH / "app/linkpoint/viewer/theme"
            test_dir = root / "app/src/test/kotlin/app/linkpoint/viewer/ui"
            app_ui_dir.mkdir(parents=True, exist_ok=True)
            theme_dir.mkdir(parents=True, exist_ok=True)
            test_dir.mkdir(parents=True, exist_ok=True)

            (app_ui_dir / "BadLayout.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.foundation.layout.ExperimentalLayoutApi\n"
                "@OptIn(ExperimentalLayoutApi::class)\n"
                "fun BadLayout() {}\n",
                encoding="utf-8",
            )
            (theme_dir / "BadFont.kt").write_text(
                "package app.linkpoint.viewer.theme\n"
                "import androidx.compose.ui.text.ExperimentalTextApi\n"
                "@OptIn(ExperimentalTextApi::class)\n"
                "fun badFont() {}\n",
                encoding="utf-8",
            )
            (test_dir / "BadTest.kt").write_text(
                "package app.linkpoint.viewer.ui\n"
                "import androidx.compose.material3.ExperimentalMaterial3Api\n"
                "@OptIn(ExperimentalMaterial3Api::class)\n"
                "fun badTest() {}\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertTrue(
                any("BadLayout.kt:3:" in v and "ExperimentalLayoutApi::class" in v for v in violations),
                msg=f"Expected BadLayout.kt violation in check_repo, got: {violations}",
            )
            self.assertTrue(
                any("BadFont.kt:3:" in v and "ExperimentalTextApi::class" in v for v in violations),
                msg=f"Expected BadFont.kt violation in check_repo, got: {violations}",
            )
            self.assertTrue(
                any("BadTest.kt:3:" in v and "ExperimentalMaterial3Api::class" in v for v in violations),
                msg=f"Expected BadTest.kt violation in check_repo, got: {violations}",
            )

    def test_non_spacing_inline_waiver_allowlists_rationale_and_stale_entries(self) -> None:
        from ui_semantic_token_invariants import (
            UiTokenExemptionManifest,
            check_ui_semantic_token_invariants,
            find_non_spacing_inline_exemption_marker_violations,
        )

        allowlists = {
            "guardrail-allow-hardcoded-color": frozenset({"AllowedScreen.kt"}),
            "guardrail-allow-raw-bevel3d": frozenset({"AllowedScreen.kt"}),
            "guardrail-allow-disabled-alpha": frozenset(),
        }

        unlisted_src = (
            "val c = Color.Black // guardrail-allow-hardcoded-color: camera viewfinder backdrop\n"
            "val a = ThemedControlStateTokens.DISABLED_ALPHA // guardrail-allow-disabled-alpha: x\n"
        )
        unlisted_violations, seen = find_non_spacing_inline_exemption_marker_violations(
            unlisted_src,
            "UnlistedScreen.kt",
            rel_ui="UnlistedScreen.kt",
            allowlists_by_marker=allowlists,
        )
        self.assertEqual(seen, {"guardrail-allow-hardcoded-color", "guardrail-allow-disabled-alpha"})
        self.assertEqual(len(unlisted_violations), 3, msg=f"Got: {unlisted_violations}")

        # Listed files have no numeric count ceiling, but still reject trivial/single-word rationales.
        listed_src = (
            "val c1 = Color.Black // guardrail-allow-hardcoded-color: camera viewfinder backdrop\n"
            "val c2 = Color.White // guardrail-allow-hardcoded-color: framing grid overlay\n"
            "val c3 = Color.Gray // guardrail-allow-hardcoded-color: x\n"
            "val c4 = Color.Gray // guardrail-allow-hardcoded-color: ok\n"
            "val c5 = Color.Gray // guardrail-allow-hardcoded-color: a b\n"
            "val c6 = Color.Gray // guardrail-allow-hardcoded-color:\n"
        )
        listed_violations, _ = find_non_spacing_inline_exemption_marker_violations(
            listed_src,
            "AllowedScreen.kt",
            rel_ui="AllowedScreen.kt",
            allowlists_by_marker=allowlists,
        )
        self.assertEqual(len(listed_violations), 4, msg=f"Got: {listed_violations}")

        # Stale entry detection when strict_manifest_checks=True and an allowlisted file has 0 remaining hits.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manifest = UiTokenExemptionManifest(
                schema_version=1,
                inline_exemption_markers={},
                raw_black_white_exempt_files=frozenset(),
                raw_dialog_exempt_files=frozenset(),
                raw_dropdown_menu_exempt_files=frozenset(),
                raw_material3_control_exempt_files=frozenset(),
                raw_snackbar_host_exempt_files=frozenset(),
                core_chrome_wrapper_files=frozenset(),
                core_divider_wrapper_files=frozenset(),
                raw_font_scale_allowed_files=frozenset(),
                docked_sheet_and_canonical_shell_files=(),
                canonical_theme_registry_files=frozenset(),
                shell_chrome_allowed_core_imports=frozenset(),
                motion_tokens_allowed_world_imports=frozenset(),
                desktop_chrome_adaptive_height_files=(),
                viewport_overlay_guarded_files=(),
                viewport_overlay_tokens_file="ViewportOverlayTokens.kt",
                pip_boy_audited_shared_files=frozenset(),
                raw_disabled_modifier_alpha_exempt_files=frozenset(),
                self_tinted_semantic_fill_helper_exempt_files=frozenset(),
                verified_container_alpha_exemption_files=frozenset(),
                decorative_or_glass_gated_surface_fill_counts={},
                non_spacing_inline_exemption_allowlists={
                    "guardrail-allow-hardcoded-color": frozenset({"CleanedScreen.kt"}),
                },
            )
            violations = check_ui_semantic_token_invariants(
                root,
                {"CleanedScreen.kt": "package app.linkpoint.viewer.ui\nfun Clean() {}\n"},
                manifest,
                strict_manifest_checks=True,
            )
            self.assertTrue(
                any("stale non_spacing_inline_exemption_allowlists['guardrail-allow-hardcoded-color']" in v for v in violations),
                msg=f"Expected stale allowlist entry violation, got: {violations}",
            )

    def test_direct_disabled_alpha_and_raw_bevel3d_python_preflight_parity(self) -> None:
        from ui_semantic_token_invariants import (
            find_direct_disabled_alpha_violations,
            find_unexempted_raw_bevel3d_frame_violations,
        )

        disabled_alpha_src = "\n".join(
            [
                "fun sample(enabled: Boolean, highContrast: Boolean) {",
                "    val bad = if (enabled) 1f else ThemedControlStateTokens.DISABLED_ALPHA",
                "    val badTrivial = if (enabled) 1f else ThemedControlStateTokens.DISABLED_ALPHA // guardrail-allow-disabled-alpha: x",
                "    val allowed = if (enabled) 1f else ThemedControlStateTokens.DISABLED_ALPHA // guardrail-allow-disabled-alpha: intentional fallback",
                "    val spacer1 = 1",
                "    val spacer2 = 2",
                "    val spacer3 = 3",
                "    val spacer4 = 4",
                "    val spacer5 = 5",
                "    val good = if (highContrast) ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA else ThemedControlStateTokens.DISABLED_ALPHA",
                "}",
            ]
        )
        da_violations = find_direct_disabled_alpha_violations(
            disabled_alpha_src,
            "SampleControl.kt",
            rel_ui="SampleControl.kt",
        )
        self.assertEqual(len(da_violations), 2, msg=f"Got: {da_violations}")
        self.assertTrue(da_violations[0].startswith("SampleControl.kt:2:"))
        self.assertTrue(da_violations[1].startswith("SampleControl.kt:3:"))
        self.assertEqual(
            find_direct_disabled_alpha_violations(
                disabled_alpha_src,
                "components/ThemedControlStateTokens.kt",
                rel_ui="components/ThemedControlStateTokens.kt",
            ),
            [],
        )

        bevel_src = "\n".join(
            [
                "import app.linkpoint.viewer.ui.components.bevel3DFrame",
                "// Modifier.bevel3DFrame(sunken = false)",
                "Modifier.retroBevelChrome(look = state.look)",
                "Modifier.bevel3DFrame(sunken = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel",
                "Modifier.bevel3DFrame(sunken = false) // guardrail-allow-raw-bevel3d: x",
                "Modifier.bevel3DFrame(sunken = true)",
            ]
        )
        guarded = frozenset({"DesktopChrome.kt", "ClassicWinampShell.kt"})
        bevel_violations = find_unexempted_raw_bevel3d_frame_violations(
            bevel_src,
            "DesktopChrome.kt",
            rel_ui="DesktopChrome.kt",
            guarded_files=guarded,
        )
        self.assertEqual(len(bevel_violations), 2, msg=f"Got: {bevel_violations}")
        self.assertTrue(bevel_violations[0].startswith("DesktopChrome.kt:5:"))
        self.assertTrue(bevel_violations[1].startswith("DesktopChrome.kt:6:"))
        self.assertEqual(
            find_unexempted_raw_bevel3d_frame_violations(
                bevel_src,
                "OtherScreen.kt",
                rel_ui="OtherScreen.kt",
                guarded_files=guarded,
            ),
            [],
        )

    def test_helper_indirected_window_container_size_detection_and_benign_callers(self) -> None:
        from ui_semantic_token_invariants import find_raw_window_container_size_breakpoint_violations

        exempt = frozenset({"components/ThemedDialog.kt"})

        # Helper-indirected via containerSize -> dp vars -> computeWorldActionSheetMaxHeight
        sheet_src = "\n".join(
            [
                "val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }",
                "val maxSheetHeight = computeWorldActionSheetMaxHeight(windowHeightDp)",
            ]
        )
        sheet_violations = find_raw_window_container_size_breakpoint_violations(
            sheet_src,
            "WorldActionSheet.kt",
            rel_ui="WorldActionSheet.kt",
            exempt_files=exempt,
        )
        self.assertEqual(len(sheet_violations), 1, msg=f"Got: {sheet_violations}")
        self.assertIn("computeWorldActionSheetMaxHeight", sheet_violations[0])

        # Helper-indirected via scalar px var -> dp var -> resolveStableLoginWindowHeightDp
        login_src = "\n".join(
            [
                "val windowContainerHeightPx = LocalWindowInfo.current.containerSize.height",
                "val windowHeightDp = if (windowContainerHeightPx > 0) {",
                "    with(density) { windowContainerHeightPx.toDp().value }",
                "} else {",
                "    windowLayoutClass.heightDp",
                "}",
                "val stableHeight = resolveStableLoginWindowHeightDp(liveWindowHeightDp = windowHeightDp, preImeWindowHeightDp = 700f, imeVisible = false)",
            ]
        )
        login_violations = find_raw_window_container_size_breakpoint_violations(
            login_src,
            "LoginAuthAndLayoutHelpers.kt",
            rel_ui="LoginAuthAndLayoutHelpers.kt",
            exempt_files=exempt,
        )
        self.assertEqual(len(login_violations), 1, msg=f"Got: {login_violations}")
        self.assertIn("resolveStableLoginWindowHeightDp", login_violations[0])

        # Benign callers: WindowLayoutClass.DEFAULT fallback and Root.kt classifyWindowLayout / resolveSplitCockpitMode
        benign_src = "\n".join(
            [
                "val windowContainerSize = LocalWindowInfo.current.containerSize",
                "val structuralHeightDp = if (windowLayoutClass != WindowLayoutClass.DEFAULT) {",
                "    windowLayoutClass.heightDp",
                "} else if (windowContainerSize.height > 0) {",
                "    with(composeDensity) { windowContainerSize.height.toDp().value }",
                "} else {",
                "    windowLayoutClass.heightDp",
                "}",
                "val layoutClass = classifyWindowLayout(widthDp = windowContainerSize.width.toDp().value, heightDp = windowContainerSize.height.toDp().value)",
                "val splitMode = resolveSplitCockpitMode(availWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp().value })",
            ]
        )
        self.assertEqual(
            find_raw_window_container_size_breakpoint_violations(
                benign_src,
                "Root.kt",
                rel_ui="Root.kt",
                exempt_files=exempt,
            ),
            [],
        )

    def test_bounded_max_lines_text_without_ellipsis_flags_text_and_basic_text(self) -> None:
        offending = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            '    Text("Single", maxLines = 1)\n'
            '    Text("Double", maxLines = 2)\n'
            '    Text("Clipped", maxLines = 1, overflow = TextOverflow.Clip)\n'
            '    BasicText("BasicOne", maxLines = 1)\n'
            '    BasicText("BasicTwo", maxLines = 2)\n'
            '    androidx.compose.material3.Text("QualifiedM3", maxLines = 2)\n'
            '    androidx.compose.material.Text("QualifiedM2", maxLines = 1)\n'
            "    androidx.compose.foundation.text\n"
            '        .BasicText("QualifiedBasic", maxLines = 2)\n'
            "}\n"
        )
        violations = find_bounded_max_lines_text_without_ellipsis_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt"
        )
        self.assertEqual(len(violations), 8, msg=f"Unexpected violations: {violations}")
        self.assertIn("Sample.kt:3:", violations[0])
        self.assertIn("maxLines = 1", violations[0])
        self.assertIn("Sample.kt:4:", violations[1])
        self.assertIn("maxLines = 2", violations[1])
        self.assertIn("Sample.kt:5:", violations[2])
        self.assertIn("Sample.kt:6:", violations[3])
        self.assertIn("BasicText", violations[3])
        self.assertIn("Sample.kt:7:", violations[4])
        self.assertIn("Sample.kt:8:", violations[5])
        self.assertIn("Sample.kt:9:", violations[6])
        self.assertIn("Sample.kt:11:", violations[7])

    def test_bounded_max_lines_text_allows_ellipsis_variants_wrappers_textfields_and_comments(self) -> None:
        safe = (
            "package app.linkpoint.viewer.ui\n"
            "// Text(\"Commented\", maxLines = 1)\n"
            "/* BasicText(\"BlockComment\", maxLines = 2) */\n"
            'val literal = "Text(\\"Quoted\\", maxLines = 1)"\n'
            "fun Safe(overflow: TextOverflow = TextOverflow.Ellipsis) {\n"
            '    Text("Unbounded")\n'
            '    Text("MaxInt", maxLines = Int.MAX_VALUE)\n'
            '    Text("Ellipsis", maxLines = 1, overflow = TextOverflow.Ellipsis)\n'
            '    Text("Start", maxLines = 2, overflow = TextOverflow.StartEllipsis)\n'
            '    BasicText("Middle", maxLines = 3, overflow = TextOverflow.MiddleEllipsis)\n'
            '    Text(\n'
            '        text = ">",\n'
            '        maxLines = 1,\n'
            '        overflow = if (overflow == TextOverflow.Clip) TextOverflow.Ellipsis else overflow,\n'
            '    )\n'
            '    TextField(value = "", onValueChange = {}, maxLines = 1)\n'
            '    OutlinedTextField(value = "", onValueChange = {}, maxLines = 2)\n'
            '    BasicTextField(value = "", onValueChange = {}, maxLines = 2)\n'
            '    builder.Text("Receiver", maxLines = 1)\n'
            '    custom.androidx.compose.material3.Text("CustomReceiver", maxLines = 1)\n'
            '    custom.androidx.compose.foundation.text.BasicText("CustomBasic", maxLines = 2)\n'
            "}\n"
        )
        self.assertEqual(
            find_bounded_max_lines_text_without_ellipsis_violations(
                safe, "app/src/main/kotlin/app/linkpoint/viewer/ui/Safe.kt"
            ),
            [],
        )

    def test_bounded_max_lines_text_invariant_covers_all_five_ui_source_roots(self) -> None:
        roots = (
            "app/src/main/kotlin/app/linkpoint/viewer/ui",
            "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui",
            "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui",
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui",
            "media-audio/src/main/kotlin/app/linkpoint/viewer/ui",
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for idx, ui_root in enumerate(roots):
                target_dir = root / ui_root
                target_dir.mkdir(parents=True, exist_ok=True)
                call = (
                    'BasicText("Hover", maxLines = 2)'
                    if idx % 2 == 1
                    else 'Text("Label", maxLines = 1)'
                )
                (target_dir / f"SampleRoot{idx}.kt").write_text(
                    f"package app.linkpoint.viewer.ui\n"
                    f"fun Sample{idx}() {{\n"
                    f"    {call}\n"
                    f"}}\n",
                    encoding="utf-8",
                )

            violations, _, _ = check_repo(root)
            for idx, ui_root in enumerate(roots):
                expected = f"{ui_root}/SampleRoot{idx}.kt:3:"
                self.assertTrue(
                    any(expected in v and "omits explicit ellipsis overflow" in v for v in violations),
                    msg=f"Expected {expected} violation in check_repo, got: {violations}",
                )

    def test_unguarded_brutalist_ui_wash_flags_container_border_and_background_washes(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "fun Sample() {\n"
            "    ThemedSurface(\n"
            "        containerColor = cs.primary.copy(alpha = 0.2f),\n"
            "        borderColor = cs.secondary.copy(alpha = 0.45f),\n"
            "    ) {}\n"
            "    val stroke = look.borderStroke(color = accent.copy(alpha = 0.55f))\n"
            "    Box(Modifier.themedBorder(color = cs.outline.copy(alpha = 0.4f)))\n"
            "    Box(Modifier.background(cs.tertiary.copy(alpha = 0.16f)))\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt"
        )
        self.assertEqual(len(violations), 5, msg=f"Unexpected violations: {violations}")
        self.assertIn("Sample.kt:4:", violations[0])
        self.assertIn("Sample.kt:5:", violations[1])
        self.assertIn("Sample.kt:7:", violations[2])
        self.assertIn("Sample.kt:8:", violations[3])
        self.assertIn("Sample.kt:9:", violations[4])

    def test_unguarded_brutalist_ui_wash_flags_named_constants_local_vars_triples_resolvers_and_4dp_bars(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "private const val BADGE_TINT_ALPHA = 0.15f\n"
            "internal const val SPATIAL_PIN_BADGE_FILL_ALPHA: Float = 0.18f\n"
            "fun resolveSampleBadgeColors(cs: ColorScheme): Color {\n"
            "    val badgeContainerColor = cs.primary.copy(alpha = BADGE_TINT_ALPHA)\n"
            "    return badgeContainerColor\n"
            "}\n"
            "fun resolveSampleBorder(cs: ColorScheme, outgoing: Boolean): Color = when {\n"
            "    outgoing -> cs.primary.copy(alpha = 0.35f)\n"
            "    else -> cs.outlineVariant\n"
            "}\n"
            "fun SampleComposable(cs: ColorScheme, selected: Boolean, isFailed: Boolean) {\n"
            "    val rowBg = if (selected) cs.secondary.copy(alpha = 0.10f) else Color.Transparent\n"
            "    val heroBadgeContainerColor = if (isFailed) {\n"
            "        cs.error.copy(alpha = 0.14f)\n"
            "    } else {\n"
            "        cs.surfaceContainer\n"
            "    }\n"
            "    val (bg, fg, label) = Triple(\n"
            "        cs.secondary.copy(alpha = 0.16f),\n"
            "        cs.secondary,\n"
            "        \"Active\",\n"
            "    )\n"
            "    Box(Modifier.background(cs.primary.copy(alpha = SPATIAL_PIN_BADGE_FILL_ALPHA)))\n"
            "    Box(Modifier.background(cs.primaryContainer.copy(alpha = MAX_SUBTLE_CONTAINER_TINT_ALPHA)))\n"
            "    Box(\n"
            "        Modifier\n"
            "            .width(4.dp)\n"
            "            .height(36.dp)\n"
            "            .background(cs.error.copy(alpha = 0.4f))\n"
            "    )\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/HardenedSample.kt"
        )
        self.assertEqual(len(violations), 8, msg=f"Expected 8 violations, got: {violations}")
        self.assertIn("HardenedSample.kt:5:", violations[0])
        self.assertIn("BADGE_TINT_ALPHA", violations[0])
        self.assertIn("HardenedSample.kt:9:", violations[1])
        self.assertIn("HardenedSample.kt:13:", violations[2])
        self.assertIn("HardenedSample.kt:15:", violations[3])
        self.assertIn("HardenedSample.kt:20:", violations[4])
        self.assertIn("HardenedSample.kt:24:", violations[5])
        self.assertIn("SPATIAL_PIN_BADGE_FILL_ALPHA", violations[5])
        self.assertIn("HardenedSample.kt:25:", violations[6])
        self.assertIn("MAX_SUBTLE_CONTAINER_TINT_ALPHA", violations[6])
        self.assertIn("HardenedSample.kt:30:", violations[7])

        safe_hairline_and_guarded = (
            "package app.linkpoint.viewer.ui\n"
            "fun resolveGuardedColors(cs: ColorScheme, brutalist: Boolean = false): Color = when {\n"
            "    brutalist -> cs.surfaceVariant.copy(alpha = 1f)\n"
            "    else -> cs.surfaceVariant.copy(alpha = 0.5f)\n"
            "}\n"
            "fun HairlineDivider(cs: ColorScheme) {\n"
            "    Box(Modifier.width(1.dp).height(24.dp).background(cs.outline.copy(alpha = 0.3f)))\n"
            "    Box(Modifier.fillMaxWidth().height(2.dp).background(cs.outline.copy(alpha = 0.3f)))\n"
            "}\n"
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                safe_hairline_and_guarded,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeHairline.kt",
            ),
            [],
        )

    def test_unguarded_brutalist_ui_wash_flags_fraction_copy_and_unguarded_tinted_helpers(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "fun resolveCustomTintedColors(tintSource: Color, blendFraction: Float, highContrast: Boolean = false): Color {\n"
            "    val clampedFraction = blendFraction.coerceIn(0f, 1f)\n"
            "    val containerColor = if (highContrast) tintSource else tintSource.copy(alpha = clampedFraction)\n"
            "    return containerColor\n"
            "}\n"
            "@Composable\n"
            "fun RawBlockedBadge(cs: ColorScheme, lp: LinkpointColors) {\n"
            "    val badgeColors = AccessibleControlsDefaults.resolveStatusBadgeColors(\n"
            "        tone = StatusBadgeTone.WARNING,\n"
            "        surface = cs.surface,\n"
            "    )\n"
            "    Box(Modifier.size(36.dp).background(badgeColors.containerColor)) {}\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/BadBadge.kt"
        )
        self.assertEqual(len(violations), 3, msg=f"Expected 3 violations, got: {violations}")
        self.assertTrue(any("omits brutalist =" in v for v in violations), msg=violations)
        self.assertTrue(any("clampedFraction" in v for v in violations), msg=violations)
        self.assertTrue(any("instead of ThemedSurface" in v for v in violations), msg=violations)

        safe = (
            "package app.linkpoint.viewer.ui\n"
            "fun resolveGuardedTintedColors(tintSource: Color, blendFraction: Float, brutalist: Boolean = false): Color {\n"
            "    val clampedFraction = blendFraction.coerceIn(0f, 1f)\n"
            "    val containerColor = if (brutalist) tintSource else tintSource.copy(alpha = clampedFraction)\n"
            "    return containerColor\n"
            "}\n"
            "@Composable\n"
            "fun SafeBlockedBadge(cs: ColorScheme, look: ResolvedLook) {\n"
            "    val badgeColors = AccessibleControlsDefaults.resolveStatusBadgeColors(\n"
            "        tone = StatusBadgeTone.WARNING,\n"
            "        surface = cs.surface,\n"
            "        brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,\n"
            "    )\n"
            "    ThemedSurface(containerColor = badgeColors.containerColor, borderColor = badgeColors.borderColor) {}\n"
            "}\n"
            "fun resolveEffectiveOnly(cs: ColorScheme): Color = AccessibleControlsDefaults.resolveTintedSurfaceColors(\n"
            "    parentSurface = cs.surface,\n"
            "    tintSource = cs.primary,\n"
            "    blendFraction = 0.16f,\n"
            ").effectiveBackground.copy(alpha = 1f)\n"
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                safe, "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeBadge.kt"
            ),
            [],
        )

    def test_unguarded_brutalist_ui_wash_flags_camel_case_alpha_variables(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable\n"
            "fun SkeletonSample(cs: ColorScheme, shimmerAlpha: Float) {\n"
            "    Box(Modifier.background(cs.surfaceContainerHighest.copy(alpha = shimmerAlpha)))\n"
            "    Box(Modifier.background(cs.surfaceContainerHighest.copy(alpha = shimmerAlpha * 0.85f)))\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/SkeletonSample.kt"
        )
        self.assertEqual(len(violations), 2, msg=f"Expected 2 violations, got: {violations}")
        self.assertIn("SkeletonSample.kt:4:", violations[0])
        self.assertIn("shimmerAlpha", violations[0])
        self.assertIn("SkeletonSample.kt:5:", violations[1])
        self.assertIn("shimmerAlpha", violations[1])

        guarded = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable\n"
            "fun GuardedSkeletonSample(cs: ColorScheme, look: ResolvedLook, shimmerAlpha: Float) {\n"
            "    val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST\n"
            "    val fillColor = if (isBrutalist) cs.surfaceContainerHighest else cs.surfaceContainerHighest.copy(alpha = shimmerAlpha)\n"
            "    Box(Modifier.background(fillColor))\n"
            "}\n"
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                guarded, "app/src/main/kotlin/app/linkpoint/viewer/ui/GuardedSkeletonSample.kt"
            ),
            [],
        )

    def test_unguarded_brutalist_ui_wash_flags_hatch_stroke_drag_handle_and_pill_divider_washes(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "fun FallbackPanel(cs: ColorScheme) {\n"
            "    val hatchColor = cs.outlineVariant.copy(alpha = 0.22f)\n"
            "    val cardStrokeColor = cs.outline.copy(alpha = 0.4f)\n"
            "    Column(\n"
            "        modifier = Modifier.drawBehind {\n"
            "            drawLine(color = hatchColor, start = Offset.Zero, end = Offset(1f, 1f))\n"
            "            drawLine(color = cardStrokeColor, start = Offset.Zero, end = Offset(2f, 2f))\n"
            "        }\n"
            "    ) {}\n"
            "}\n"
            "fun DragHandleAndPillDivider(cs: ColorScheme, layout: LayoutPack, rangeOnAccent: Color) {\n"
            "    Box(\n"
            "        modifier = Modifier\n"
            "            .size(width = 32.dp, height = 4.dp)\n"
            "            .clip(layout.dragHandleShape())\n"
            "            .background(cs.outline.copy(alpha = 0.6f))\n"
            "    )\n"
            "    Box(\n"
            "        modifier = Modifier\n"
            "            .width(pillDividerWidth)\n"
            "            .height(14.dp)\n"
            "            .background(rangeOnAccent.copy(alpha = 0.35f))\n"
            "    )\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/RegressionSample.kt"
        )
        self.assertEqual(len(violations), 4, msg=f"Expected 4 violations, got: {violations}")
        self.assertIn("RegressionSample.kt:3:", violations[0])
        self.assertIn("RegressionSample.kt:4:", violations[1])
        self.assertIn("RegressionSample.kt:17:", violations[2])
        self.assertIn("RegressionSample.kt:23:", violations[3])

        canvas_overlay_draws = (
            "package app.linkpoint.viewer.ui\n"
            "fun SafeCanvasOverlay(cs: ColorScheme) {\n"
            "    val fingerRingStrokeColor = cs.primary.copy(alpha = 0.78f)\n"
            "    Canvas(modifier = Modifier.fillMaxSize()) {\n"
            "        drawCircle(color = fingerRingStrokeColor)\n"
            "    }\n"
            "    Modifier.background(cs.surface).drawBehind {\n"
            "        drawLine(color = cs.onSurface.copy(alpha = 0.24f))\n"
            "    }\n"
            "}\n"
        )
        unexempt_canvas_violations = find_unguarded_brutalist_ui_wash_violations(
            canvas_overlay_draws,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeCanvasOverlay.kt",
        )
        self.assertEqual(
            len(unexempt_canvas_violations),
            1,
            msg=f"Expected 1 violation for unexempt Canvas local wash, got: {unexempt_canvas_violations}",
        )
        self.assertIn("SafeCanvasOverlay.kt:3:", unexempt_canvas_violations[0])
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                canvas_overlay_draws,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/SafeCanvasOverlay.kt",
                exempt_line_ranges=((2, 10),),
            ),
            [],
        )

        offending_diagram_washes = (
            "package app.linkpoint.viewer.ui\n"
            "fun AlphaBodySilhouetteCanvas(contentCs: ColorScheme) {\n"
            "    val hiddenHatch = contentCs.primary.copy(alpha = 0.55f)\n"
            "    Canvas(modifier = Modifier.fillMaxSize()) {\n"
            "        drawLine(color = hiddenHatch, start = Offset.Zero, end = Offset(1f, 1f))\n"
            "    }\n"
            "}\n"
            "fun ControllerSilhouetteBackdrop(cs: ColorScheme) {\n"
            "    val bridge = cs.surfaceContainerHighest.copy(alpha = 0.35f)\n"
            "    val backdrop = cs.surfaceContainerHigh.copy(alpha = 0.30f)\n"
            "    val contour = cs.outline.copy(alpha = 0.40f)\n"
            "    val stroke = cs.primary.copy(alpha = 0.50f)\n"
            "    val fill = cs.secondary.copy(alpha = 0.25f)\n"
            "    Canvas(modifier = Modifier.fillMaxSize()) {\n"
            "        drawPath(path = bodyPath, color = bridge)\n"
            "    }\n"
            "}\n"
        )
        diagram_violations = find_unguarded_brutalist_ui_wash_violations(
            offending_diagram_washes,
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/DiagramWashRegressionSample.kt",
        )
        self.assertEqual(
            len(diagram_violations),
            6,
            msg=f"Expected 6 violations for non-exempt Canvas diagram washes, got: {diagram_violations}",
        )
        self.assertIn("DiagramWashRegressionSample.kt:3:", diagram_violations[0])
        self.assertIn("DiagramWashRegressionSample.kt:9:", diagram_violations[1])
        self.assertIn("DiagramWashRegressionSample.kt:10:", diagram_violations[2])
        self.assertIn("DiagramWashRegressionSample.kt:11:", diagram_violations[3])
        self.assertIn("DiagramWashRegressionSample.kt:12:", diagram_violations[4])
        self.assertIn("DiagramWashRegressionSample.kt:13:", diagram_violations[5])

        offending_label_frame = (
            "package app.linkpoint.viewer.ui\n"
            "fun OffendingLabelFrame(cs: ColorScheme) {\n"
            "    Canvas(modifier = Modifier.fillMaxSize()) {\n"
            "        drawCircle(color = cs.primary.copy(alpha = 0.78f))\n"
            "        drawProjectedLabelFrame(\n"
            "            borderColor = cs.primary.copy(alpha = 0.85f),\n"
            "        )\n"
            "    }\n"
            "}\n"
        )
        label_frame_violations = find_unguarded_brutalist_ui_wash_violations(
            offending_label_frame,
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/OffendingLabelFrame.kt",
        )
        self.assertEqual(
            len(label_frame_violations),
            1,
            msg=f"Expected 1 violation for drawProjectedLabelFrame, got: {label_frame_violations}",
        )
        self.assertIn("OffendingLabelFrame.kt:6:", label_frame_violations[0])

    def test_unguarded_brutalist_ui_wash_allows_helpers_opaque_scrims_and_exempt_overlays(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            find_unguarded_brutalist_ui_wash_violations,
        )

        safe = (
            "package app.linkpoint.viewer.ui\n"
            "fun Safe() {\n"
            "    ThemedSurface(\n"
            "        containerColor = cs.themedSurfaceTint(cs.primary, alpha = 0.2f),\n"
            "        borderColor = cs.themedBorderTint(cs.secondary, alpha = 0.45f),\n"
            "    ) {}\n"
            "    ThemedSurface(containerColor = cs.surface.copy(alpha = 1f)) {}\n"
            "    Box(Modifier.background(cs.scrim.copy(alpha = 0.45f)))\n"
            "    // containerColor = cs.primary.copy(alpha = 0.2f)\n"
            "}\n"
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                safe, "app/src/main/kotlin/app/linkpoint/viewer/ui/Safe.kt"
            ),
            [],
        )

        manifest = default_ui_token_exemption_manifest()
        self.assertEqual(
            set(manifest.brutalist_ui_wash_exempt_canvas_overlays.keys()),
            {
                "Hud2dSnapGridOverlay.kt",
                "HudOverlayLayoutControls.kt",
                "ProjectedWorldLabelOverlaySupport.kt",
                "ParcelBoundsSelector.kt",
                "WorldMinimapOverlay.kt",
                "WorldMinimapRadarRendering.kt",
            },
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ui_dir = root / "app/src/main/kotlin/app/linkpoint/viewer/ui"
            ui_dir.mkdir(parents=True, exist_ok=True)
            parcel_src = (
                "package app.linkpoint.viewer.ui\n"
                "fun CanvasOverlay() {\n"
                "    val borderColor = cs.onSurface.copy(alpha = 0.85f)\n"
                "}\n"
            )
            feature_src = (
                "package app.linkpoint.viewer.ui\n"
                "fun FeatureCard() {\n"
                "    ThemedSurface(containerColor = cs.primary.copy(alpha = 0.2f)) {}\n"
                "}\n"
            )
            (ui_dir / "ParcelBoundsSelector.kt").write_text(parcel_src, encoding="utf-8")
            (ui_dir / "FeatureCard.kt").write_text(feature_src, encoding="utf-8")
            from dataclasses import replace
            from ui_semantic_token_invariants import BrutalistUiWashCanvasExemption

            scoped_manifest = replace(
                manifest,
                brutalist_ui_wash_exempt_canvas_overlays={
                    "ParcelBoundsSelector.kt": BrutalistUiWashCanvasExemption(
                        line_ranges=((3, 3),),
                        rationale="L3: synthetic canvas border color",
                    ),
                },
            )
            violations = check_ui_semantic_token_invariants(
                root,
                {
                    "ParcelBoundsSelector.kt": parcel_src,
                    "FeatureCard.kt": feature_src,
                },
                scoped_manifest,
                strict_manifest_checks=False,
            )
            wash_violations = [v for v in violations if "unguarded sub-opaque .copy(alpha" in v]
            self.assertEqual(len(wash_violations), 1, msg=f"Unexpected wash violations: {wash_violations}")
            self.assertIn("FeatureCard.kt:3:", wash_violations[0])

    def test_brutalist_ui_wash_scoped_canvas_exemptions_enforce_outside_scope(self) -> None:
        from dataclasses import replace
        from ui_semantic_token_invariants import (
            BrutalistUiWashCanvasExemption,
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        hud_src = (
            "package app.linkpoint.viewer.ui\n"
            "fun SettingsControl() {\n"
            "    ThemedSurface(containerColor = cs.primary.copy(alpha = 0.25f)) {}\n"
            "}\n"
            "private fun HudOverlayLayoutPreview() {\n"
            "    val borderColor = cs.primary.copy(alpha = 0.65f)\n"
            "}\n"
        )
        nameplate_src = (
            "package app.linkpoint.viewer.ui\n"
            "fun resolveAvatarNameplateAccentColors(flag: Boolean): Any = when (flag) {\n"
            "    true -> Border(borderColor = cs.primary.copy(alpha = 0.65f))\n"
            "    false -> Border(borderColor = cs.secondary.copy(alpha = 0.50f))\n"
            "}\n"
            "fun OtherHelper() {\n"
            "    ThemedSurface(containerColor = cs.tertiary.copy(alpha = 0.30f)) {}\n"
            "}\n"
        )
        parcel_src = (
            "package app.linkpoint.viewer.ui\n"
            "fun ParcelBoundsSelector() {\n"
            "    ThemedSurface(containerColor = cs.primary.copy(alpha = 0.20f)) {}\n"
            "    val borderColor = cs.onSurface.copy(alpha = 0.85f)\n"
            "    val gridLineColor = cs.outlineVariant.copy(alpha = 0.35f)\n"
            "    ThemedSurface(containerColor = cs.secondary.copy(alpha = 0.40f)) {}\n"
            "}\n"
        )
        scoped_manifest = replace(
            default_ui_token_exemption_manifest(),
            brutalist_ui_wash_exempt_canvas_overlays={
                "HudOverlayLayoutControls.kt": BrutalistUiWashCanvasExemption(
                    functions=("HudOverlayLayoutPreview",),
                    rationale="Block-bodied canvas preview helper",
                ),
                "ProjectedWorldLabelOverlaySupport.kt": BrutalistUiWashCanvasExemption(
                    functions=("resolveAvatarNameplateAccentColors",),
                    rationale="Expression-bodied nameplate accent resolver",
                ),
                "ParcelBoundsSelector.kt": BrutalistUiWashCanvasExemption(
                    line_ranges=((4, 5),),
                    rationale="L4-L5: Parcel grid palette block",
                ),
            },
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            violations = check_ui_semantic_token_invariants(
                root,
                {
                    "HudOverlayLayoutControls.kt": hud_src,
                    "ProjectedWorldLabelOverlaySupport.kt": nameplate_src,
                    "ParcelBoundsSelector.kt": parcel_src,
                },
                scoped_manifest,
                strict_manifest_checks=False,
            )
        wash_violations = [v for v in violations if "unguarded sub-opaque .copy(alpha" in v]
        self.assertEqual(len(wash_violations), 4, msg=f"Unexpected wash violations: {wash_violations}")
        self.assertTrue(any("HudOverlayLayoutControls.kt:3:" in v for v in wash_violations))
        self.assertTrue(any("ProjectedWorldLabelOverlaySupport.kt:7:" in v for v in wash_violations))
        self.assertTrue(any("ParcelBoundsSelector.kt:3:" in v for v in wash_violations))
        self.assertTrue(any("ParcelBoundsSelector.kt:6:" in v for v in wash_violations))

    def test_brutalist_ui_wash_scoped_exemption_staleness_and_manifest_validation(self) -> None:
        import json
        from dataclasses import replace
        from ui_semantic_token_invariants import (
            BrutalistUiWashCanvasExemption,
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            load_ui_token_exemption_manifest,
        )

        # 1. Stale function name, function without sub-opaque alpha, out-of-bounds line range,
        #    and shifted line range without sub-opaque alpha must all fail strict validation.
        clean_fn_src = (
            "package app.linkpoint.viewer.ui\n"
            "fun EmptyPreview() {\n"
            "    val borderColor = cs.primary\n"
            "}\n"
        )
        shifted_range_src = (
            "package app.linkpoint.viewer.ui\n"
            "fun ParcelBoundsSelector() {\n"
            "    val a = cs.primary\n"
            "    val b = cs.secondary\n"
            "    val borderColor = cs.onSurface.copy(alpha = 0.85f)\n"
            "}\n"
        )
        stale_manifest = replace(
            default_ui_token_exemption_manifest(),
            raw_black_white_exempt_files=frozenset(),
            raw_dialog_exempt_files=frozenset(),
            raw_dropdown_menu_exempt_files=frozenset(),
            raw_material3_control_exempt_files=frozenset(),
            raw_snackbar_host_exempt_files=frozenset(),
            core_chrome_wrapper_files=frozenset(),
            core_divider_wrapper_files=frozenset(),
            raw_font_scale_allowed_files=frozenset(),
            desktop_chrome_adaptive_height_files=(),
            viewport_overlay_guarded_files=(),
            circle_shape_exempt_files=frozenset(),
            non_spacing_inline_exemption_allowlists={},
            non_ui_module_lcars_contract_files=frozenset(),
            verified_container_alpha_exemption_files=frozenset(),
            decorative_or_glass_gated_surface_fill_counts={},
            unshaped_modal_exempt_files=frozenset(),
            brutalist_ui_wash_exempt_canvas_overlays={
                "MissingFn.kt": BrutalistUiWashCanvasExemption(
                    functions=("DoesNotExist",),
                    rationale="Missing function test",
                ),
                "NoAlphaFn.kt": BrutalistUiWashCanvasExemption(
                    functions=("EmptyPreview",),
                    rationale="Function without alpha test",
                ),
                "OutOfBounds.kt": BrutalistUiWashCanvasExemption(
                    line_ranges=((2, 20),),
                    rationale="Out of bounds line range test",
                ),
                "ShiftedRange.kt": BrutalistUiWashCanvasExemption(
                    line_ranges=((3, 4),),
                    rationale="Shifted line range without alpha test",
                ),
            },
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            violations = check_ui_semantic_token_invariants(
                root,
                {
                    "MissingFn.kt": clean_fn_src,
                    "NoAlphaFn.kt": clean_fn_src,
                    "OutOfBounds.kt": shifted_range_src,
                    "ShiftedRange.kt": shifted_range_src,
                },
                stale_manifest,
                strict_manifest_checks=True,
            )
            stale_violations = [
                v for v in violations if "stale brutalist_ui_wash_exempt_canvas_overlays entry" in v
            ]
            self.assertEqual(len(stale_violations), 4, msg=f"Unexpected stale violations: {stale_violations}")
            self.assertTrue(any("MissingFn.kt" in v and "function 'DoesNotExist' not found" in v for v in stale_violations))
            self.assertTrue(any("NoAlphaFn.kt" in v and "function 'EmptyPreview' has 0 remaining" in v for v in stale_violations))
            self.assertTrue(any("OutOfBounds.kt" in v and "out of bounds" in v for v in stale_violations))
            self.assertTrue(any("ShiftedRange.kt" in v and "line range L3-L4 has 0 remaining" in v for v in stale_violations))

            # 2. Manifest JSON schema rejects legacy whole-file string, empty scope, and inverted range.
            repo_manifest_path = Path(__file__).resolve().parent / "ui_token_exemption_manifest.json"
            raw = json.loads(repo_manifest_path.read_text(encoding="utf-8"))
            raw["brutalist_ui_wash_exempt_canvas_overlays"] = {
                "LegacyString.kt": "whole file string",
                "EmptyScope.kt": {"rationale": "no functions or line_ranges"},
                "InvertedRange.kt": {"line_ranges": [[10, 5]], "rationale": "inverted"},
            }
            bad_manifest_path = root / "bad_manifest.json"
            bad_manifest_path.write_text(json.dumps(raw), encoding="utf-8")
            _, errors = load_ui_token_exemption_manifest(bad_manifest_path)
            self.assertTrue(any("LegacyString.kt" in e for e in errors), msg=f"Errors: {errors}")
            self.assertTrue(any("EmptyScope.kt" in e for e in errors), msg=f"Errors: {errors}")
            self.assertTrue(any("InvertedRange.kt" in e for e in errors), msg=f"Errors: {errors}")

    def test_unguarded_brutalist_ui_wash_flags_non_hud_modifier_alpha_and_allows_exemptions(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "fun UncheckedAlphaCards(isHidden: Boolean, isSkipped: Boolean, isListening: Boolean) {\n"
            "    ThemedSurface(\n"
            "        modifier = Modifier.fillMaxWidth().alpha(if (isHidden) 0.55f else 1f)\n"
            "    ) {}\n"
            "    ThemedCard(\n"
            "        modifier = Modifier.alpha(if (isSkipped) 0.78f else 1f)\n"
            "    ) {}\n"
            "    if (isListening) {\n"
            "        Box(modifier = Modifier.size(38.dp).alpha(0.4f).background(cs.primaryContainer))\n"
            "    }\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "app/src/main/kotlin/app/linkpoint/viewer/ui/NonHudAlphaWash.kt"
        )
        self.assertEqual(len(violations), 3, msg=f"Expected 3 violations, got: {violations}")
        self.assertIn("NonHudAlphaWash.kt:4:", violations[0])
        self.assertIn("NonHudAlphaWash.kt:7:", violations[1])
        self.assertIn("NonHudAlphaWash.kt:10:", violations[2])

        exempt = (
            "package app.linkpoint.viewer.ui\n"
            "fun ExemptAlphaUsages(\n"
            "    look: ResolvedLook,\n"
            "    enabled: Boolean,\n"
            "    visible: Boolean,\n"
            "    isListening: Boolean,\n"
            "    chrome: FloaterCaptionChrome,\n"
            "    stateTokens: ThemedControlStateTokens,\n"
            ") {\n"
            "    Box(modifier = Modifier.size(1.dp).alpha(0f))\n"
            "    Box(modifier = Modifier.alpha(1f))\n"
            "    Box(modifier = Modifier.alpha(if (visible) 1f else 0f))\n"
            "    Box(modifier = Modifier.alpha(stateTokens.disabledAlpha))\n"
            "    val buttonAlpha = if (enabled) chrome.actionButtonAlpha else stateTokens.disabledAlpha\n"
            "    Box(modifier = Modifier.alpha(buttonAlpha))\n"
            "    val fadeAlpha by animateFloatAsState(targetValue = if (visible) 1f else 0f)\n"
            "    val effectiveAlpha = if (motionCollapsed) 1f else fadeAlpha\n"
            "    Box(modifier = Modifier.alpha(effectiveAlpha))\n"
            "    if (isListening && look.chromeProfile != ChromeProfile.BRUTALIST && !look.highContrast) {\n"
            "        Box(modifier = Modifier.size(38.dp).alpha(0.4f).background(cs.primaryContainer))\n"
            "    }\n"
            "}\n"
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                exempt, "app/src/main/kotlin/app/linkpoint/viewer/ui/NonHudAlphaSafe.kt"
            ),
            [],
        )

    def test_unguarded_brutalist_ui_wash_flags_graphics_layer_alpha_and_allows_exemptions(self) -> None:
        from ui_semantic_token_invariants import find_unguarded_brutalist_ui_wash_violations

        offending = (
            "package app.linkpoint.viewer.ui\n"
            "const val BANNER_DIM_ALPHA: Float = 0.4f\n"
            "fun UncheckedGraphicsLayerAlpha(dimmed: Boolean) {\n"
            "    ThemedHudSurface(\n"
            "        modifier = Modifier.graphicsLayer {\n"
            "            alpha = 0.4f\n"
            "        }\n"
            "    ) {}\n"
            "    ThemedHudSurface(\n"
            "        modifier = Modifier.graphicsLayer {\n"
            "            this.alpha = if (dimmed) BANNER_DIM_ALPHA else 1f\n"
            "        }\n"
            "    ) {}\n"
            "}\n"
        )
        violations = find_unguarded_brutalist_ui_wash_violations(
            offending, "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/GraphicsLayerWash.kt"
        )
        self.assertEqual(len(violations), 2, msg=f"Expected 2 violations, got: {violations}")
        self.assertIn("GraphicsLayerWash.kt:6:", violations[0])
        self.assertIn("0.4f", violations[0])
        self.assertIn("GraphicsLayerWash.kt:11:", violations[1])
        self.assertIn("BANNER_DIM_ALPHA", violations[1])

        exempt = (
            "package app.linkpoint.viewer.ui\n"
            "const val BANNER_DIM_ALPHA: Float = 0.4f\n"
            "fun ExemptGraphicsLayerAlpha(\n"
            "    look: ResolvedLook,\n"
            "    visible: Boolean,\n"
            "    dimmed: Boolean,\n"
            "    progress: Float,\n"
            "    motion: DialogOverlayEntryMotion,\n"
            "    stateTokens: ThemedControlStateTokens,\n"
            ") {\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = 0f })\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = 1f })\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = if (visible) 1f else 0f })\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = stateTokens.disabledAlpha })\n"
            "    val fadeAlpha by animateFloatAsState(targetValue = if (visible) 1f else 0f)\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = fadeAlpha })\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = 1f - progress })\n"
            "    Box(modifier = Modifier.graphicsLayer {\n"
            "        alpha = motion.alpha\n"
            "        transformOrigin = TransformOrigin(0.5f, 1f)\n"
            "    })\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = if (progress > 0.5f) 1f else 0f })\n"
            "    Box(modifier = Modifier.graphicsLayer {\n"
            "        alpha = if (dimmed && !look.usesWireframeChromePolicy) BANNER_DIM_ALPHA else 1f\n"
            "    })\n"
            "    if (look.chromeProfile != ChromeProfile.BRUTALIST) {\n"
            "        Box(modifier = Modifier.graphicsLayer { alpha = 0.4f })\n"
            "    }\n"
            "}\n"
            "fun FrutigerAeroCard() {\n"
            "    Box(modifier = Modifier.graphicsLayer { alpha = 0.4f })\n"
            "}\n"
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(
                exempt, "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/GraphicsLayerSafe.kt"
            ),
            [],
        )

    def test_unguarded_brutalist_ui_wash_checks_extracted_non_app_ui_roots(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        manifest = default_ui_token_exemption_manifest()
        extracted_src = (
            "package app.linkpoint.viewer.ui.components\n"
            "fun ExtractedCard() {\n"
            "    val borderColor = primary.copy(alpha = 0.38f)\n"
            "}\n"
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            theme_dir = root / "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components"
            theme_dir.mkdir(parents=True, exist_ok=True)
            rel_repo = "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/ExtractedCard.kt"
            (root / rel_repo).write_text(extracted_src, encoding="utf-8")
            violations = check_ui_semantic_token_invariants(
                root,
                {rel_repo: extracted_src},
                manifest,
                strict_manifest_checks=False,
            )
            wash_violations = [v for v in violations if "unguarded sub-opaque .copy(alpha" in v]
            self.assertEqual(len(wash_violations), 1, msg=f"Unexpected wash violations: {wash_violations}")
            self.assertIn(rel_repo, wash_violations[0])

    def test_duplicate_app_and_compose_library_kotlin_path_is_flagged(self) -> None:
        from check_kotlin_source_invariants import (
            COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS,
            find_duplicate_app_and_library_kotlin_path_violations,
        )

        self.assertGreaterEqual(len(COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS), 3)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for rel_root in (
                Path("app/src/main/kotlin"),
                COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS[0],
            ):
                target = root / rel_root / "app/linkpoint/viewer/ui/DuplicateSample.kt"
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text("package app.linkpoint.viewer.ui\n", encoding="utf-8")
            violations = find_duplicate_app_and_library_kotlin_path_violations(root)
            self.assertEqual(len(violations), 1, msg=f"Unexpected violations: {violations}")
            self.assertIn("DuplicateSample.kt", violations[0])

    def test_extracted_module_test_roots_are_registered_in_test_kotlin_rel_paths(self) -> None:
        from check_kotlin_source_invariants import TEST_KOTLIN_REL_PATHS

        expected = {
            Path("world/src/test/kotlin"),
            Path("viewer-contracts/src/test/kotlin"),
            Path("viewer-data/src/test/kotlin"),
            Path("media-audio/src/test/kotlin"),
            Path("viewer-host/src/test/kotlin"),
            Path("viewer-theme/src/test/kotlin"),
            Path("viewer-ui-state/src/test/kotlin"),
            Path("viewer-ui-components/src/test/kotlin"),
            Path("feature-build-studio/src/test/kotlin"),
            Path("feature-settings/src/test/kotlin"),
        }
        missing = expected - set(TEST_KOTLIN_REL_PATHS)
        self.assertEqual(missing, set(), msg=f"Missing extracted test roots: {missing}")

    def test_themed_surface_material_shapes_scanner(self) -> None:
        from ui_semantic_token_invariants import find_themed_surface_material_shapes_violations

        src = "\n".join(
            [
                "ThemedSurface(role = ThemedSurfaceRole.CARD, shape = MaterialTheme.shapes.medium) {}",
                "ThemedSurface(role = ThemedSurfaceRole.TILE, shape = MaterialTheme.shapes.small) {}",
                "ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = MaterialTheme.shapes.extraSmall) {}",
                "ThemedClickableSurface(onClick = {}, shape = MaterialTheme.shapes.small) {}",
                "ThemedSurface(role = ThemedSurfaceRole.CARD) {}",
                "ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = look.tileShape) {}",
                "// ThemedSurface(shape = MaterialTheme.shapes.medium) {}",
            ]
        )
        hits = find_themed_surface_material_shapes_violations(src, "Sample.kt")
        self.assertEqual(len(hits), 4, msg=f"Unexpected hits: {hits}")
        self.assertIn("Sample.kt:1:", hits[0])
        self.assertIn("Sample.kt:4:", hits[3])

    def test_themed_surface_material_shapes_scanner_guards_status_card_overlay_border_and_local_vars(
        self,
    ) -> None:
        from ui_semantic_token_invariants import find_themed_surface_material_shapes_violations

        src = "\n".join(
            [
                "@Composable",
                "fun BadExamples() {",
                "    ThemedStatusCard(tone = StatusBadgeTone.WARNING, role = ThemedSurfaceRole.CARD, shape = MaterialTheme.shapes.small) {}",
                "    ThemedViewportOverlay(containerColor = cs.surface, shape = MaterialTheme.shapes.small) {}",
                "    Box(Modifier.themedBorder(color = cs.outlineVariant, shape = MaterialTheme.shapes.small))",
                "    val localShape = MaterialTheme.shapes.small",
                "    ThemedSurface(role = ThemedSurfaceRole.TILE, shape = localShape) {}",
                "    ThemedStatusCard(tone = StatusBadgeTone.INFO, shape = localShape) {}",
                "    ThemedViewportOverlay(containerColor = cs.surface, shape = localShape) {}",
                "    Box(Modifier.themedBorder(color = cs.primary, shape = localShape))",
                "}",
                "@Composable",
                "fun GoodExamples() {",
                "    val localShape = LocalLinkpointLook.current.tileShape",
                "    ThemedSurface(role = ThemedSurfaceRole.TILE, shape = localShape) {}",
                "    ThemedStatusCard(tone = StatusBadgeTone.WARNING, role = ThemedSurfaceRole.CARD) {}",
                "    ThemedViewportOverlay(containerColor = cs.surface) {}",
                "    Box(Modifier.themedBorder(color = cs.outlineVariant, shape = LocalLinkpointLook.current.tileShape))",
                "    Box(Modifier.themedBorder(color = cs.outlineVariant, role = ThemedSurfaceRole.TILE))",
                "    Surface(shape = MaterialTheme.shapes.small) {}",
                "    FilterChip(selected = true, onClick = {}, label = {}, shape = MaterialTheme.shapes.small)",
                "    // ThemedStatusCard(shape = MaterialTheme.shapes.small) {}",
                "    // Modifier.themedBorder(color = cs.outlineVariant, shape = MaterialTheme.shapes.small)",
                "}",
                "@Composable",
                "fun ShadowedScopeExample() {",
                "    val shape = MaterialTheme.shapes.small",
                "    run {",
                "        val shape = LocalLinkpointLook.current.tileShape",
                "        ThemedSurface(role = ThemedSurfaceRole.TILE, shape = shape) {}",
                "    }",
                "    ThemedSurface(role = ThemedSurfaceRole.TILE, shape = shape) {}",
                "}",
            ]
        )
        hits = find_themed_surface_material_shapes_violations(src, "Sample.kt")
        self.assertEqual(len(hits), 8, msg=f"Unexpected hits: {hits}")
        expected_lines = [3, 4, 5, 7, 8, 9, 10, 32]
        for hit, line_no in zip(hits, expected_lines):
            self.assertIn(f"Sample.kt:{line_no}:", hit)
        self.assertIn("ThemedStatusCard", hits[0])
        self.assertIn("ThemedViewportOverlay", hits[1])
        self.assertIn("themedBorder", hits[2])
        self.assertIn("ThemedSurface", hits[3])
        self.assertIn("ThemedStatusCard", hits[4])
        self.assertIn("ThemedViewportOverlay", hits[5])
        self.assertIn("themedBorder", hits[6])
        self.assertIn("ThemedSurface", hits[7])

    def test_themed_surface_outline_variant_border_scanner(self) -> None:
        from ui_semantic_token_invariants import (
            find_themed_surface_outline_variant_border_violations,
        )

        src = "\n".join(
            [
                "ThemedSurface(role = ThemedSurfaceRole.CARD, borderColor = cs.outlineVariant) {}",
                "ThemedSurface(role = ThemedSurfaceRole.TILE, borderColor = if (selected) cs.primary else cs.outlineVariant) {}",
                "ThemedClickableSurface(onClick = {}, border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant)) {}",
                "ThemedCard(borderColor = cs.outlineVariant) {}",
                "ThemedSurface(role = ThemedSurfaceRole.CARD) {}",
                "ThemedSurface(role = ThemedSurfaceRole.TILE, borderColor = if (selected) cs.primary else null) {}",
                "ThemedSurface(role = ThemedSurfaceRole.BADGE, borderColor = cs.primary) {}",
                "// ThemedSurface(borderColor = cs.outlineVariant) {}",
            ]
        )
        hits = find_themed_surface_outline_variant_border_violations(src, "Sample.kt")
        self.assertEqual(len(hits), 4, msg=f"Unexpected hits: {hits}")
        self.assertIn("Sample.kt:1:", hits[0])
        self.assertIn("Sample.kt:4:", hits[3])

    def test_clip_material_shapes_scanner(self) -> None:
        from ui_semantic_token_invariants import find_clip_material_shapes_violations

        src = "\n".join(
            [
                "Box(Modifier.clip(MaterialTheme.shapes.small))",
                "Box(Modifier.clip(MaterialTheme.shapes.medium))",
                "Box(Modifier.clip(if (compact) MaterialTheme.shapes.extraSmall else look.tileShape))",
                "Box(Modifier.clip(look.tileShape))",
                "Box(Modifier.clip(LocalLinkpointLook.current.cardShape))",
                "// Box(Modifier.clip(MaterialTheme.shapes.small))",
            ]
        )
        hits = find_clip_material_shapes_violations(src, "Sample.kt")
        self.assertEqual(len(hits), 3, msg=f"Unexpected hits: {hits}")
        self.assertIn("Sample.kt:1:", hits[0])
        self.assertIn("Sample.kt:3:", hits[2])

    def test_unconfigured_search_text_field_invariant(self) -> None:
        from check_kotlin_source_invariants import find_unconfigured_search_text_field_violations

        unconfigured_search = """
        ThemedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            placeholder = { Text("Search items") },
            modifier = Modifier.testTag("items_search_input"),
        )
        """
        hits = find_unconfigured_search_text_field_violations(unconfigured_search, "app/src/main/kotlin/Sample.kt")
        self.assertEqual(len(hits), 1, msg=f"Expected 1 violation, got: {hits}")
        self.assertIn("ThemedSearchTextField", hits[0])

        configured_search = """
        ThemedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            modifier = Modifier.testTag("items_search_input"),
        )
        """
        self.assertEqual(
            find_unconfigured_search_text_field_violations(configured_search, "app/src/main/kotlin/Sample.kt"),
            [],
        )

        migrated_preset = """
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search items") },
            modifier = Modifier.testTag("items_search_input"),
        )
        """
        self.assertEqual(
            find_unconfigured_search_text_field_violations(migrated_preset, "app/src/main/kotlin/Sample.kt"),
            [],
        )

        excluded_fields = """
        ThemedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            modifier = Modifier.testTag("area_filter_click_action"),
        )
        ThemedTextField(
            value = replaceQuery,
            onValueChange = onReplaceQueryChange,
            singleLine = true,
            modifier = Modifier.testTag("lsl_replace_input"),
        )
        ThemedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.shell_more_block_sound_name_optional)) },
            singleLine = true,
            modifier = Modifier.testTag("block_name_input"),
        )
        """
        self.assertEqual(
            find_unconfigured_search_text_field_violations(excluded_fields, "app/src/main/kotlin/Sample.kt"),
            [],
        )

    def test_motion_token_bypass_scanner_flags_bypasses_and_accepts_tokenized_patterns(self) -> None:
        from ui_semantic_token_invariants import find_motion_token_bypass_violations

        bypass_src = "\n".join(
            [
                "@Composable fun Demo(expanded: Boolean, active: Boolean) {",
                "    AnimatedVisibility(visible = expanded) {}",
                "    AnimatedVisibility(visible = expanded, enter = fadeIn(), exit = fadeOut()) {}",
                "    val v by animateFloatAsState(targetValue = if (active) 1f else 0f, label = \"v\")",
                "    val d by animateDpAsState(targetValue = 4.dp, animationSpec = tween(160), label = \"d\")",
                "    val t = rememberInfiniteTransition(label = \"pulse\")",
                "}",
            ]
        )
        hits = find_motion_token_bypass_violations(bypass_src, "Sample.kt")
        self.assertEqual(len(hits), 5, msg=f"Expected 5 motion bypass hits, got: {hits}")
        self.assertIn("Sample.kt:2: AnimatedVisibility bypasses LocalLinkpointMotion", hits[0])
        self.assertIn("Sample.kt:3: AnimatedVisibility bypasses LocalLinkpointMotion", hits[1])
        self.assertIn("Sample.kt:4: animate*AsState bypasses LocalLinkpointMotion", hits[2])
        self.assertIn("Sample.kt:5: animate*AsState bypasses LocalLinkpointMotion", hits[3])
        self.assertIn("Sample.kt:6: rememberInfiniteTransition is not gated", hits[4])

        missing_decorative_gate_src = "\n".join(
            [
                "@Composable fun Demo(active: Boolean) {",
                "    val motion = rememberEffectiveLinkpointMotion()",
                "    if (active && !motion.isMotionCollapsed) {",
                "        val t = rememberInfiniteTransition(label = \"pulse\")",
                "    }",
                "}",
            ]
        )
        decorative_hits = find_motion_token_bypass_violations(
            missing_decorative_gate_src,
            "MissingDecorativeGate.kt",
        )
        self.assertEqual(
            len(decorative_hits),
            1,
            msg=f"Expected 1 decorative motion gate hit, got: {decorative_hits}",
        )
        self.assertIn(
            "MissingDecorativeGate.kt:4: rememberInfiniteTransition is not gated",
            decorative_hits[0],
        )

        compliant_src = "\n".join(
            [
                "@Composable fun Demo(expanded: Boolean, active: Boolean) {",
                "    val motion = rememberEffectiveLinkpointMotion()",
                "    AnimatedVisibility(",
                "        visible = expanded,",
                "        enter = motion.expandEnterTransition(),",
                "        exit = motion.shrinkExitTransition(),",
                "    ) {}",
                "    val v by animateFloatAsState(",
                "        targetValue = if (active) 1f else 0f,",
                "        animationSpec = motion.toggleSlideSpec(),",
                "        label = \"v\",",
                "    )",
                "    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(",
                "        requested = active,",
                "        reducedMotion = motion.isMotionCollapsed,",
                "        decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,",
                "    )",
                "    if (shouldAnimate) {",
                "        val t = rememberInfiniteTransition(label = \"pulse\")",
                "    }",
                "}",
            ]
        )
        self.assertEqual(
            find_motion_token_bypass_violations(compliant_src, "Compliant.kt"),
            [],
        )

        param_fed_compliant_src = "\n".join(
            [
                "@Composable fun RadarDemo(decorativeMotionAllowed: Boolean) {",
                "    val motion = rememberEffectiveLinkpointMotion()",
                "    val pulseMotionActive = decorativeMotionAllowed && !motion.isMotionCollapsed",
                "    if (pulseMotionActive) {",
                "        val t = rememberInfiniteTransition(label = \"radar_pulse\")",
                "    }",
                "}",
            ]
        )
        self.assertEqual(
            find_motion_token_bypass_violations(param_fed_compliant_src, "RadarCompliant.kt"),
            [],
        )

        bad_switch_src = "val x by animateDpAsState(targetValue = 4.dp, animationSpec = tween(160), label = \"x\")\n"
        switch_hits = find_motion_token_bypass_violations(
            bad_switch_src,
            "components/SkinSwitchControl.kt",
            rel_ui="components/SkinSwitchControl.kt",
        )
        self.assertTrue(
            any("toggleSlideSpec" in h for h in switch_hits),
            msg=f"Expected toggleSlideSpec violation, got: {switch_hits}",
        )
        self.assertTrue(
            any("hardcoded tween/spring/keyframes" in h for h in switch_hits),
            msg=f"Expected hardcoded tween violation, got: {switch_hits}",
        )

    def test_motion_guardrail_enforces_strict_zero_allowlist_multi_module(self) -> None:
        from dataclasses import replace
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            settings_ui = root / "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui"
            settings_ui.mkdir(parents=True)
            unlisted_src = (
                "@Composable fun X(v: Boolean) {\n"
                "    AnimatedVisibility(visible = v) {}\n"
                "    AnimatedVisibility(visible = !v) {}\n"
                "}\n"
            )
            clean_src = (
                "@Composable fun Y(v: Boolean) {\n"
                "    val motion = rememberEffectiveLinkpointMotion()\n"
                "    AnimatedVisibility(visible = v, enter = motion.expandEnterTransition(), exit = motion.shrinkExitTransition()) {}\n"
                "}\n"
            )
            (settings_ui / "UnlistedMotion.kt").write_text(unlisted_src, encoding="utf-8")
            (settings_ui / "CleanMotion.kt").write_text(clean_src, encoding="utf-8")
            ui_sources = {
                "UnlistedMotion.kt": unlisted_src,
                "CleanMotion.kt": clean_src,
            }

            base_manifest = replace(
                default_ui_token_exemption_manifest(),
                ui_kotlin_source_roots=("feature-settings/src/main/kotlin/app/linkpoint/viewer/ui",),
            )
            violations = check_ui_semantic_token_invariants(
                root,
                ui_sources,
                manifest=base_manifest,
                strict_manifest_checks=False,
            )
            motion_violations = [v for v in violations if "LocalLinkpointMotion" in v]
            self.assertEqual(len(motion_violations), 2, msg=f"Unexpected motion violations: {motion_violations}")
            self.assertFalse(any("CleanMotion.kt" in v for v in motion_violations))

    def test_viewer_ui_components_theme_directory_is_scanned(self) -> None:
        from ui_semantic_token_invariants import (
            THEME_KOTLIN_REL_PATHS,
            VIEWER_UI_COMPONENTS_THEME_KOTLIN_REL_PATH,
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        self.assertIn(VIEWER_UI_COMPONENTS_THEME_KOTLIN_REL_PATH, THEME_KOTLIN_REL_PATHS)
        theme_src = (
            "package app.linkpoint.viewer.theme\n"
            "fun SampleTheme() {\n"
            "    if (resolvedLook.lcars.showElbowBar) {\n"
            "        val pad = PaddingValues(12.dp)\n"
            "    }\n"
            "    val weight = FontWeight.Black\n"
            "}\n"
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            theme_dir = root / VIEWER_UI_COMPONENTS_THEME_KOTLIN_REL_PATH
            theme_dir.mkdir(parents=True, exist_ok=True)
            sample_file = theme_dir / "Theme.kt"
            sample_file.write_text(theme_src, encoding="utf-8")
            violations = check_ui_semantic_token_invariants(
                root,
                {},
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            prefix = VIEWER_UI_COMPONENTS_THEME_KOTLIN_REL_PATH.as_posix() + "/Theme.kt"
            self.assertTrue(
                any(prefix in v and "hardcoded LCARS geometry dp literal" in v for v in violations),
                msg=f"Expected LCARS geometry violation in viewer-ui-components theme dir, got: {violations}",
            )
            self.assertTrue(
                any(prefix in v and "FontWeight" in v for v in violations),
                msg=f"Expected FontWeight > 700 violation in viewer-ui-components theme dir, got: {violations}",
            )

    def test_expanded_lcars_context_header_regex_matches_all_new_accessors_and_sweep_helpers(self) -> None:
        from ui_semantic_token_invariants import _LCARS_CONTEXT_HEADER_RE

        expected_matches = [
            "val tokens = resolved.lcars",
            "val tokens = resolvedLook.lcars",
            "val tokens = LocalLinkpointLook.current.lcars",
            "LcarsFloaterElbowRail(color = cs.primary)",
            "if (showLcarsSweep) {",
            "val sweep = lcarsSweepColors()",
            "val sweep = resolveLcarsDesktopSweepColors(cs, look)",
            "if (hudChrome.showElbowBar) {",
            "if (menuBarChrome.showElbowBar) {",
            "if (taskbarChrome.showElbowBar) {",
            "val colors = LcarsSwitchColors()",
            "val colors = LcarsRadioColors()",
            "val colors = LcarsSliderColors()",
            "val capWidth = lcarsLeadingCapWidth(look)",
            "val badgeLayout = FloaterElbowBadgeLayout()",
        ]
        for snippet in expected_matches:
            with self.subTest(snippet=snippet):
                self.assertIsNotNone(
                    _LCARS_CONTEXT_HEADER_RE.search(snippet),
                    msg=f"_LCARS_CONTEXT_HEADER_RE failed to match: {snippet}",
                )

    def test_default_ui_token_exemption_manifest_matches_repo_json(self) -> None:
        from ui_semantic_token_invariants import (
            DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
            UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
            default_ui_token_exemption_manifest,
            load_ui_token_exemption_manifest,
        )

        repo_root = Path(__file__).resolve().parents[2]
        loaded, errors = load_ui_token_exemption_manifest(repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH)
        self.assertEqual(errors, [])
        fallback = default_ui_token_exemption_manifest()
        self.assertEqual(DEFAULT_UI_KOTLIN_SOURCE_ROOTS, loaded.ui_kotlin_source_roots)
        self.assertEqual(fallback, loaded)
        self.assertIn("DesktopCameraHud.kt", loaded.desktop_chrome_adaptive_height_files)
        self.assertIn("DesktopOverflowStrip.kt", loaded.desktop_chrome_adaptive_height_files)
        self.assertIn("LcarsSplitFrameSections.kt", loaded.desktop_chrome_adaptive_height_files)
        self.assertIn("RootLcarsShell.kt", loaded.desktop_chrome_adaptive_height_files)

    def test_skin_control_hardcoded_border_width_scanner(self) -> None:
        from ui_semantic_token_invariants import (
            find_skin_control_hardcoded_border_width_violations,
        )

        clean_src = "\n".join(
            [
                "Box(Modifier.border(resolveSkinControlBorderWidth(resolved), cs.primary, shape))",
                "Box(Modifier.border(resolveSkinControlBorderWidth(resolved, 1.5.dp), cs.primary, shape))",
                "Box(Modifier.border(width = resolveSkinControlBorderWidth(resolved, 2.dp), color = cs.primary, shape = shape))",
                "Box(Modifier.border(resolved.controlBorderWidth.coerceAtLeast(1.25.dp), cs.primary, shape))",
                "Box(Modifier.border(width = resolveEditorialRadioBorderWidth(resolved, selected = selected), color = cs.primary, shape = shape))",
                "val sharpStrokePx = resolveSkinSliderTrackStrokeWidth(resolved, SliderTrackStyle.SHARP).toPx()",
                "drawRect(color = cs.primary, style = Stroke(width = sharpStrokePx))",
                "if (!highContrast) {",
                "    val innerShadowStrokePx = 1.dp.toPx()",
                "    drawLine(color = cs.scrim, start = Offset.Zero, end = Offset.Zero, strokeWidth = innerShadowStrokePx)",
                "}",
                "// Modifier.border(1.dp, cs.primary, shape)",
                "// drawRect(style = Stroke(width = 1.dp.toPx()))",
            ]
        )
        for rel_ui in (
            "components/SkinCheckboxControl.kt",
            "components/SkinRadioControl.kt",
            "components/SkinSliderControl.kt",
            "components/SkinSwitchControl.kt",
        ):
            self.assertEqual(
                find_skin_control_hardcoded_border_width_violations(clean_src, rel_ui, rel_ui=rel_ui),
                [],
            )

        bad_border_src = "\n".join(
            [
                "Box(Modifier.border(1.dp, cs.primary, shape))",
                "Box(Modifier.border(width = 1.5.dp, color = cs.primary, shape = shape))",
                "Box(Modifier.border(if (checked) 1.5.dp else resolved.controlBorderWidth, cs.primary, shape))",
                "val strokePx = 1.dp.toPx()",
                "drawRect(color = cs.primary, style = Stroke(width = strokePx))",
                "drawPath(path = chamferPath, color = cs.primary, style = Stroke(width = 1.dp.toPx()))",
            ]
        )
        hits = find_skin_control_hardcoded_border_width_violations(
            bad_border_src,
            "components/SkinSliderControl.kt",
            rel_ui="components/SkinSliderControl.kt",
        )
        self.assertEqual(len(hits), 5, msg=f"Unexpected hits: {hits}")
        self.assertIn("components/SkinSliderControl.kt:1:", hits[0])
        self.assertIn("components/SkinSliderControl.kt:2:", hits[1])
        self.assertIn("components/SkinSliderControl.kt:3:", hits[2])
        self.assertIn("components/SkinSliderControl.kt:5:", hits[3])
        self.assertIn("components/SkinSliderControl.kt:6:", hits[4])

        # Non-Skin*Control files are skipped by this targeted scanner.
        self.assertEqual(
            find_skin_control_hardcoded_border_width_violations(
                bad_border_src,
                "components/ThemedControls.kt",
                rel_ui="components/ThemedControls.kt",
            ),
            [],
        )

    # --- Invariant 24: Unguarded Compose FocusRequester calls ---

    def test_unguarded_compose_focus_requester_rejects_raw_calls(self) -> None:
        source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "import androidx.compose.ui.focus.FocusRequester",
                "fun Sample(focusRequester: FocusRequester, map: Map<String, FocusRequester>) {",
                "    focusRequester.requestFocus()",
                "    map[\"a\"]?.requestFocus()",
                "    focusRequester.restoreFocusedChild()",
                "    focusRequester.saveFocusedChild()",
                "}",
            ]
        )
        violations = find_unguarded_compose_focus_requester_violations(
            source, "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt"
        )
        self.assertEqual(len(violations), 4, msg=f"Unexpected violations: {violations}")
        self.assertIn("Sample.kt:4:", violations[0])
        self.assertIn("requestFocusSafely()", violations[0])
        self.assertIn("Sample.kt:5:", violations[1])
        self.assertIn("Sample.kt:6:", violations[2])
        self.assertIn("restoreFocusedChildSafely()", violations[2])
        self.assertIn("Sample.kt:7:", violations[3])
        self.assertIn("saveFocusedChildSafely()", violations[3])

    def test_unguarded_compose_focus_requester_allows_safe_helpers_guards_views_and_audio(self) -> None:
        safe_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "import android.media.AudioManager",
                "import android.view.SurfaceView",
                "import androidx.compose.ui.focus.FocusRequester",
                "fun Safe(focusRequester: FocusRequester, sv: SurfaceView, hostView: SurfaceView, audioManager: AudioManager) {",
                "    val _ = focusRequester.requestFocusSafely()",
                "    val _ = focusRequester.restoreFocusedChildSafely()",
                "    val _ = focusRequester.saveFocusedChildSafely()",
                "    val _ = runCatching { focusRequester.requestFocus() }",
                "    val _ = runCatching {",
                "        focusRequester.restoreFocusedChild()",
                "    }",
                "    try {",
                "        focusRequester.requestFocus()",
                "    } catch (_: IllegalStateException) {",
                "    }",
                "    sv.requestFocus()",
                "    hostView.requestFocus()",
                "    audioManager.requestAudioFocus(null)",
                "    // focusRequester.requestFocus()",
                '    val note = "focusRequester.restoreFocusedChild()"',
                "}",
            ]
        )
        self.assertEqual(
            find_unguarded_compose_focus_requester_violations(
                safe_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/Safe.kt"
            ),
            [],
        )

        # Files without FocusRequester references (pure Android View code) are exempt.
        view_only_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "import android.view.View",
                "fun focusTarget(target: View) { target.requestFocus() }",
            ]
        )
        self.assertEqual(
            find_unguarded_compose_focus_requester_violations(
                view_only_source, "app/src/main/kotlin/app/linkpoint/viewer/ui/ViewOnly.kt"
            ),
            [],
        )

        # AccessibleFocusAndTextField.kt is the canonical home of the safe wrappers.
        wrapper_source = "\n".join(
            [
                "import androidx.compose.ui.focus.FocusRequester",
                "fun FocusRequester.helper() { requestFocus() }",
            ]
        )
        self.assertEqual(
            find_unguarded_compose_focus_requester_violations(
                wrapper_source,
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/AccessibleFocusAndTextField.kt",
            ),
            [],
        )

    def test_world_hud_pane_window_class_guardrail_flags_direct_classification_and_respects_allowlist(
        self,
    ) -> None:
        self.assertEqual(WORLD_HUD_OVERLAY_WINDOW_CLASS_ALLOWLIST, frozenset())

        bad_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "import androidx.compose.foundation.layout.BoxWithConstraints",
                "@Composable",
                "fun WorldStandardHudOverlayHost() {",
                "    BoxWithConstraints {",
                "        val hudWindowClass = classifyLinkpointWindowClass(",
                "            widthDp = maxWidth.value,",
                "            heightDp = maxHeight.value,",
                "        )",
                "    }",
                "}",
            ]
        )
        target_path = "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldViewportOverlaySections.kt"
        violations = find_world_hud_pane_window_class_violations(bad_source, target_path)
        self.assertEqual(len(violations), 1)
        self.assertIn(f"{target_path}:6:", violations[0])
        self.assertIn("currentLinkpointWindowClass()", violations[0])

        # Explicit file-level allowlist exempts listed files.
        self.assertEqual(
            find_world_hud_pane_window_class_violations(
                bad_source,
                target_path,
                allowlist=frozenset({target_path}),
            ),
            [],
        )

        # Window-level currentLinkpointWindowClass(), comments, strings, and non-World UI files are allowed.
        good_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "// Never call classifyLinkpointWindowClass(maxWidth.value, maxHeight.value) here.",
                "@Composable",
                "fun WorldStandardHudOverlayHost() {",
                "    val windowClass = currentLinkpointWindowClass()",
                '    val note = "classifyLinkpointWindowClass(maxWidth.value, maxHeight.value)"',
                "}",
            ]
        )
        self.assertEqual(
            find_world_hud_pane_window_class_violations(good_source, target_path),
            [],
        )
        self.assertEqual(
            find_world_hud_pane_window_class_violations(
                bad_source,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveSplitCockpit.kt",
            ),
            [],
        )

    def test_hardcoded_aa_contrast_floor_invariant_rejects_literals_and_allows_threaded_floors(
        self,
    ) -> None:
        from ui_semantic_token_invariants import find_hardcoded_aa_contrast_floor_violations

        bad_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "import app.linkpoint.viewer.theme.ColorContrast",
                "fun resolveBadge(fg: Color, bg: Color): Color {",
                "    val text = ColorContrast.ensureMinContrast(fg, bg, ColorContrast.WCAG_AA_TEXT)",
                "    val border = ColorContrast.ensureMinContrast(fg, bg, minRatio = ColorContrast.WCAG_AA_CHROME)",
                "    if (ColorContrast.contrastRatio(text, bg) < ColorContrast.WCAG_AA_TEXT) return bg",
                "    return border",
                "}",
            ]
        )
        violations = find_hardcoded_aa_contrast_floor_violations(
            bad_source,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticBadge.kt",
        )
        self.assertEqual(len(violations), 3)
        self.assertIn("SyntheticBadge.kt:4:", violations[0])
        self.assertIn("SyntheticBadge.kt:5:", violations[1])
        self.assertIn("SyntheticBadge.kt:6:", violations[2])

        good_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui",
                "import app.linkpoint.viewer.theme.ColorContrast",
                "// Never pass ColorContrast.WCAG_AA_TEXT directly.",
                "fun resolveBadge(",
                "    fg: Color,",
                "    bg: Color,",
                "    look: ResolvedLook? = null,",
                "    highContrast: Boolean = false,",
                "    textFloor: Double = ColorContrast.WCAG_AA_TEXT,",
                "    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,",
                "): Color {",
                "    val resolvedText = look?.textFloor ?: ColorContrast.WCAG_AA_TEXT",
                "    val resolvedChrome = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME",
                "    val guarded = maxOf(resolvedText, ColorContrast.WCAG_AA_TEXT)",
                "    return ColorContrast.ensureMinContrast(fg, bg, guarded)",
                "}",
            ]
        )
        self.assertEqual(
            find_hardcoded_aa_contrast_floor_violations(
                good_source,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticBadge.kt",
            ),
            [],
        )

    def test_unthemed_audio_interactive_per_chain_scanner(self) -> None:
        from ui_semantic_token_invariants import find_unthemed_audio_interactive_violations

        rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/SampleControls.kt"

        # Mixed-file bypass: one paired control + three unpaired controls must flag all 3 unpaired sites.
        mixed_source = "\n".join(
            [
                "@Composable",
                "fun MixedScreen(onClick: () -> Unit) {",
                "    val pairedSrc = remember { MutableInteractionSource() }",
                "    val separateSrc = remember { MutableInteractionSource() }",
                "    Box(",
                "        modifier = Modifier",
                "            .themedInteractiveState(interactionSource = pairedSrc)",
                "            .audioClickable(interactionSource = pairedSrc, onClick = onClick),",
                "    ) {}",
                "    Box(modifier = Modifier.audioClickable(onClick = onClick)) {}",
                "    Box(modifier = Modifier.audioSelectable(selected = true, interactionSource = separateSrc, onClick = onClick)) {}",
                "    Box(modifier = Modifier.audioToggleable(value = false, onValueChange = {})) {}",
                "    Box(modifier = Modifier.audioCombinedClickable(onClickLabel = \"Open\", onClick = onClick)) {}",
                "}",
            ]
        )
        mixed_hits = find_unthemed_audio_interactive_violations(mixed_source, rel)
        self.assertEqual(len(mixed_hits), 4, msg=f"Expected 4 unpaired hits, got: {mixed_hits}")
        self.assertIn(f"{rel}:10: .audioClickable", mixed_hits[0])
        self.assertIn(f"{rel}:11: .audioSelectable", mixed_hits[1])
        self.assertIn(f"{rel}:12: .audioToggleable", mixed_hits[2])
        self.assertIn(f"{rel}:13: .audioCombinedClickable", mixed_hits[3])
        self.assertIn(".themedAudioCombinedClickable", mixed_hits[3])

        # Paired chains (before/after), themedAudio* helpers, split-wrapper shared interactionSource,
        # extension declarations, and comments/strings must all pass.
        clean_source = "\n".join(
            [
                "@Composable",
                "fun Modifier.audioClickable(onClick: () -> Unit): Modifier = this",
                "@Composable",
                "fun Modifier.audioCombinedClickable(onClickLabel: String, onClick: () -> Unit): Modifier = this",
                "@Composable",
                "fun CleanScreen(onClick: () -> Unit) {",
                "    val src = remember { MutableInteractionSource() }",
                "    Row(",
                "        modifier = Modifier",
                "            .themedInteractiveState(interactionSource = src)",
                "            .audioClickable(interactionSource = src, onClick = onClick),",
                "    ) {}",
                "    Row(",
                "        modifier = Modifier",
                "            .themedInteractiveState(interactionSource = src)",
                "            .audioCombinedClickable(onClickLabel = \"Open\", interactionSource = src, onClick = onClick),",
                "    ) {}",
                "    Row(",
                "        modifier = Modifier",
                "            .audioSelectable(selected = true, interactionSource = src, onClick = onClick)",
                "            .themedInteractiveState(interactionSource = src),",
                "    ) {}",
                "    val splitModifier = Modifier.audioToggleable(",
                "        value = true,",
                "        interactionSource = src,",
                "        onValueChange = {},",
                "    )",
                "    Box(modifier = Modifier.themedInteractiveState(src).then(splitModifier)) {}",
                "    Box(modifier = Modifier.themedAudioClickable(onClick = onClick)) {}",
                "    Box(modifier = Modifier.themedAudioSelectable(selected = true, onClick = onClick)) {}",
                "    Box(modifier = Modifier.themedAudioToggleable(value = true, onValueChange = {})) {}",
                "    Box(modifier = Modifier.themedAudioCombinedClickable(onClickLabel = \"Open\", onClick = onClick)) {}",
                "    // Box(modifier = Modifier.audioClickable(onClick = onClick)) {}",
                "    // Box(modifier = Modifier.audioCombinedClickable(onClickLabel = \"Open\", onClick = onClick)) {}",
                '    val literal = ".audioClickable(onClick = onClick)"',
                "}",
            ]
        )
        self.assertEqual(
            find_unthemed_audio_interactive_violations(clean_source, rel),
            [],
        )

        # Shared interactionSource name in a DIFFERENT function must NOT exempt an unpaired call.
        cross_fun_source = "\n".join(
            [
                "@Composable",
                "fun FirstControl(onClick: () -> Unit) {",
                "    val interactionSource = remember { MutableInteractionSource() }",
                "    Box(",
                "        modifier = Modifier",
                "            .themedInteractiveState(interactionSource = interactionSource)",
                "            .audioClickable(interactionSource = interactionSource, onClick = onClick),",
                "    ) {}",
                "}",
                "@Composable",
                "fun SecondControl(onClick: () -> Unit) {",
                "    val interactionSource = remember { MutableInteractionSource() }",
                "    Box(modifier = Modifier.audioClickable(interactionSource = interactionSource, onClick = onClick)) {}",
                "}",
            ]
        )
        cross_hits = find_unthemed_audio_interactive_violations(cross_fun_source, rel)
        self.assertEqual(len(cross_hits), 1, msg=f"Expected 1 cross-function hit, got: {cross_hits}")
        self.assertIn(f"{rel}:13: .audioClickable", cross_hits[0])

    def test_unthemed_audio_interactive_enforces_strict_zero_allowlist_multi_module(self) -> None:
        from dataclasses import replace
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            settings_ui = root / "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui"
            settings_ui.mkdir(parents=True)
            unlisted_src = (
                "@Composable fun Unlisted(onClick: () -> Unit) {\n"
                "    Box(modifier = Modifier.audioClickable(onClick = onClick)) {}\n"
                "    Box(modifier = Modifier.audioSelectable(selected = true, onClick = onClick)) {}\n"
                "}\n"
            )
            clean_src = (
                "@Composable fun Clean(onClick: () -> Unit) {\n"
                "    Box(modifier = Modifier.themedAudioClickable(onClick = onClick)) {}\n"
                "}\n"
            )
            (settings_ui / "UnlistedAudio.kt").write_text(unlisted_src, encoding="utf-8")
            (settings_ui / "CleanAudio.kt").write_text(clean_src, encoding="utf-8")
            ui_sources = {
                "UnlistedAudio.kt": unlisted_src,
                "CleanAudio.kt": clean_src,
            }

            base_manifest = replace(
                default_ui_token_exemption_manifest(),
                ui_kotlin_source_roots=("feature-settings/src/main/kotlin/app/linkpoint/viewer/ui",),
            )
            violations = check_ui_semantic_token_invariants(
                root,
                ui_sources,
                manifest=base_manifest,
                strict_manifest_checks=False,
            )
            audio_violations = [v for v in violations if "without .themedInteractiveState" in v]
            self.assertEqual(len(audio_violations), 2, msg=f"Unexpected audio violations: {audio_violations}")
            self.assertFalse(any("CleanAudio.kt" in v for v in audio_violations))

    def test_lcars_segmented_pills_progress_and_slider_branches_are_scanned_and_enforced(self) -> None:
        from ui_semantic_token_invariants import (
            UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
            _HARDCODED_LCARS_GEOMETRY_DP_RE,
            _LCARS_CONTEXT_HEADER_RE,
            check_ui_semantic_token_invariants,
            collect_lcars_branch_lines,
            default_ui_token_exemption_manifest,
            load_ui_token_exemption_manifest,
        )

        # 1. Regex directly matches SEGMENTED_PILLS and both LCARS progress renderers.
        for snippet in (
            "SliderTrackStyle.SEGMENTED_PILLS -> {",
            "SkinProgressStyle.SEGMENTED_PILLS -> SkinSegmentedPillsLinearProgressIndicator(",
            "internal fun SkinSegmentedPillsLinearProgressIndicator(",
            "internal fun SkinSegmentedPillsCircularProgressIndicator(",
        ):
            with self.subTest(header_snippet=snippet):
                self.assertIsNotNone(
                    _LCARS_CONTEXT_HEADER_RE.search(snippet),
                    msg=f"_LCARS_CONTEXT_HEADER_RE failed to match: {snippet}",
                )

        self.assertIsNotNone(
            _HARDCODED_LCARS_GEOMETRY_DP_RE.search("SkinProgressStyle.SEGMENTED_PILLS -> 4.dp"),
            msg="_HARDCODED_LCARS_GEOMETRY_DP_RE must flag hardcoded .dp on SEGMENTED_PILLS branch arrow",
        )

        # 2. Repo files SkinProgressFamilyRenderers.kt and SkinSliderControl.kt are actively scanned.
        repo_root = Path(__file__).resolve().parents[2]
        manifest, manifest_errors = load_ui_token_exemption_manifest(
            repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
        )
        self.assertEqual(manifest_errors, [])

        def _read_manifest_ui_file(rel_ui: str) -> str:
            for ui_root in manifest.ui_kotlin_source_roots:
                candidate = repo_root / ui_root / rel_ui
                if candidate.is_file():
                    return candidate.read_text(encoding="utf-8")
            self.fail(f"Missing UI file in manifest ui_kotlin_source_roots: {rel_ui}")

        progress_src = _read_manifest_ui_file("components/SkinProgressFamilyRenderers.kt")
        progress_lines = {
            line_no for line_no, _, _ in collect_lcars_branch_lines(progress_src, _LCARS_CONTEXT_HEADER_RE)
        }
        for anchor in (
            "internal fun SkinSegmentedPillsLinearProgressIndicator(",
            "resolveSegmentedPillTrackGeometry(",
            "internal fun SkinSegmentedPillsCircularProgressIndicator(",
            "progressCircularMinStrokeWidth",
        ):
            matched = {
                idx for idx, line in enumerate(progress_src.splitlines(), start=1) if anchor in line
            }
            self.assertTrue(matched, msg=f"Expected anchor {anchor!r} in SkinProgressFamilyRenderers.kt")
            self.assertTrue(
                progress_lines.issuperset(matched),
                msg=f"Expected LCARS branch scan to cover {anchor!r} lines {sorted(matched)}, got {sorted(progress_lines)}",
            )

        slider_src = _read_manifest_ui_file("components/SkinSliderControl.kt")
        slider_lines = {
            line_no for line_no, _, _ in collect_lcars_branch_lines(slider_src, _LCARS_CONTEXT_HEADER_RE)
        }
        slider_matched = {
            idx
            for idx, line in enumerate(slider_src.splitlines(), start=1)
            if "SliderTrackStyle.SEGMENTED_PILLS -> {" in line
        }
        self.assertTrue(slider_matched)
        self.assertTrue(slider_lines.issuperset(slider_matched))

        # 3. Hardcoded .dp literals inside segmented-pill progress renderers and branches fail invariants.
        bad_src = "\n".join(
            [
                "package app.linkpoint.viewer.ui.components",
                "@Composable",
                "internal fun SkinSegmentedPillsLinearProgressIndicator() {",
                "    val borderWidth = look.controlBorderWidth.coerceAtLeast(1.5.dp)",
                "}",
                "@Composable",
                "internal fun SkinSegmentedPillsCircularProgressIndicator() {",
                "    val stroke = BorderStroke(2.dp, cs.primary)",
                "}",
                "fun gapFor(style: SkinProgressStyle) = when (style) {",
                "    SkinProgressStyle.SEGMENTED_PILLS -> 4.dp",
                "    else -> 0.dp",
                "}",
            ]
        )
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp_root = Path(tmpdir)
            synthetic = {
                "components/SampleProgress.kt": bad_src + "\n",
            }
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                synthetic,
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            geom_violations = [
                v for v in violations if "hardcoded LCARS geometry dp literal outside LcarsPrimitives.kt" in v
            ]
            self.assertEqual(
                len(geom_violations),
                3,
                msg=f"Expected 3 hardcoded LCARS geometry dp violations, got: {geom_violations}",
            )

    def test_non_ui_root_composable_guardrail_rejects_unlisted_allows_allowlisted_and_flags_stale_entries(
        self,
    ) -> None:
        ui_roots = (
            "app/src/main/kotlin/app/linkpoint/viewer/ui",
            "wear/src/main/kotlin/app/linkpoint/wear/ui",
        )
        allowlist = frozenset(
            {
                "app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/update/DeletedOldScreen.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/ui/update/UpdateGate.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/host/NonComposableHelper.kt",
            }
        )
        main_sources = {
            # Inside ui_kotlin_source_roots -> always allowed (and stale if listed in allowlist)
            "app/src/main/kotlin/app/linkpoint/viewer/ui/update/UpdateGate.kt": (
                "package app.linkpoint.viewer.ui.update\n@Composable\nfun UpdateGate() {}\n"
            ),
            # Inside wear ui_kotlin_source_roots -> audited and allowed
            "wear/src/main/kotlin/app/linkpoint/wear/ui/WearHome.kt": (
                "package app.linkpoint.wear.ui\n@Composable\nfun WearHome() {}\n"
            ),
            # Under wear/ outside ui_kotlin_source_roots -> must fail unless allowlisted
            "wear/src/main/kotlin/app/linkpoint/wear/tile/RogueTileComposable.kt": (
                "package app.linkpoint.wear.tile\n@Composable\nfun RogueTileComposable() {}\n"
            ),
            # Allowlisted non-UI-root composable -> allowed
            "app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt": (
                "package app.linkpoint.viewer.widgets\n@Composable\nfun PresenceWidget() {}\n"
            ),
            # Unlisted non-UI-root composable -> must fail
            "app/src/main/kotlin/app/linkpoint/viewer/update/RogueDialog.kt": (
                "package app.linkpoint.viewer.update\n\n@Composable\nfun RogueDialog() {}\n"
            ),
            # Comments and strings mentioning @Composable outside UI roots -> ignored
            "app/src/main/kotlin/app/linkpoint/viewer/update/UpdateController.kt": (
                'package app.linkpoint.viewer.update\n// @Composable note\nval s = "@Composable"\n'
            ),
            # Listed in allowlist but no longer declares @Composable -> stale
            "app/src/main/kotlin/app/linkpoint/viewer/host/NonComposableHelper.kt": (
                "package app.linkpoint.viewer.host\nfun helper() = Unit\n"
            ),
        }

        violations = find_non_ui_root_composable_violations(
            main_sources,
            ui_roots,
            allowlist,
            check_stale_allowlist=True,
        )
        self.assertEqual(len(violations), 5)
        self.assertTrue(
            any(
                "app/src/main/kotlin/app/linkpoint/viewer/update/RogueDialog.kt:3:" in v
                and "outside ui_kotlin_source_roots" in v
                for v in violations
            ),
            violations,
        )
        self.assertTrue(
            any(
                "wear/src/main/kotlin/app/linkpoint/wear/tile/RogueTileComposable.kt:2:" in v
                and "outside ui_kotlin_source_roots" in v
                for v in violations
            ),
            violations,
        )
        self.assertTrue(
            any(
                "stale non_ui_root_composable_allowlist entry" in v
                and "DeletedOldScreen.kt" in v
                for v in violations
            ),
            violations,
        )
        self.assertTrue(
            any(
                "stale non_ui_root_composable_allowlist entry" in v
                and "ui/update/UpdateGate.kt" in v
                for v in violations
            ),
            violations,
        )
        self.assertTrue(
            any(
                "stale non_ui_root_composable_allowlist entry" in v
                and "NonComposableHelper.kt" in v
                for v in violations
            ),
            violations,
        )

        # When only active allowlisted files remain and rogue files are removed, zero violations.
        clean_sources = {
            k: v
            for k, v in main_sources.items()
            if k not in {
                "app/src/main/kotlin/app/linkpoint/viewer/update/RogueDialog.kt",
                "wear/src/main/kotlin/app/linkpoint/wear/tile/RogueTileComposable.kt",
            }
        }
        clean_allowlist = frozenset(
            {"app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt"}
        )
        self.assertEqual(
            find_non_ui_root_composable_violations(
                clean_sources,
                ui_roots,
                clean_allowlist,
                check_stale_allowlist=True,
            ),
            [],
        )

    def test_check_repo_rejects_new_unlisted_composable_outside_ui_source_roots(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo_root = Path(tmp)
            ui_file = repo_root / "app/src/main/kotlin/app/linkpoint/viewer/ui/HomeScreen.kt"
            ui_file.parent.mkdir(parents=True, exist_ok=True)
            ui_file.write_text("package app.linkpoint.viewer.ui\n@Composable\nfun HomeScreen() {}\n", encoding="utf-8")

            rogue_file = repo_root / "app/src/main/kotlin/app/linkpoint/viewer/update/UnlistedPopup.kt"
            rogue_file.parent.mkdir(parents=True, exist_ok=True)
            rogue_file.write_text(
                "package app.linkpoint.viewer.update\n@Composable\nfun UnlistedPopup() {}\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(repo_root)
            self.assertTrue(
                any(
                    "app/src/main/kotlin/app/linkpoint/viewer/update/UnlistedPopup.kt:2:" in v
                    and "@Composable declaration outside ui_kotlin_source_roots" in v
                    for v in violations
                ),
                violations,
            )

    # --- Invariant 28: Robolectric layout-invariant suites must use native GraphicsMode ---

    def test_robolectric_layout_invariant_native_graphics_accepts_compliant_and_unrelated_suites(
        self,
    ) -> None:
        target_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/SampleInvariantRobolectricTest.kt"
        for annotation_order in (
            (
                "@RunWith(RobolectricTestRunner::class)\n"
                "@GraphicsMode(GraphicsMode.Mode.NATIVE)\n"
                "@Config(qualifiers = \"w360dp-h800dp\")\n"
            ),
            (
                "@GraphicsMode(GraphicsMode.Mode.NATIVE)\n"
                "@RunWith(RobolectricTestRunner::class)\n"
            ),
            (
                "@OptIn(ExperimentalMaterial3Api::class)\n"
                "@RunWith(RobolectricTestRunner::class)\n"
                "@Config(qualifiers = \"w360dp-h800dp\")\n"
                "@GraphicsMode(GraphicsMode.Mode.NATIVE)\n"
            ),
        ):
            with self.subTest(annotation_order=annotation_order):
                compliant = (
                    "package app.linkpoint.viewer.ui\n"
                    "import org.junit.runner.RunWith\n"
                    "import org.robolectric.RobolectricTestRunner\n"
                    "import org.robolectric.annotation.GraphicsMode\n"
                    f"{annotation_order}"
                    "class SampleInvariantRobolectricTest {\n"
                    "    fun check() { LayoutInvariantChecker.assertLayoutInvariants() }\n"
                    "}\n"
                )
                self.assertEqual(
                    find_robolectric_layout_invariant_native_graphics_violations(
                        compliant, target_path
                    ),
                    [],
                )

        # Non-layout-invariant Robolectric tests remain allowed on fast legacy mode.
        unrelated_robolectric = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "// LayoutInvariantChecker mentioned only in comment\n"
            'val note = "assertLayoutInvariants Compact320dpLayoutInvariants"\n'
            "@RunWith(RobolectricTestRunner::class)\n"
            "class PlainUnitRobolectricTest {}\n"
        )
        self.assertEqual(
            find_robolectric_layout_invariant_native_graphics_violations(
                unrelated_robolectric, target_path
            ),
            [],
        )

        # Non-Robolectric tests referencing LayoutInvariantChecker are unaffected.
        non_robolectric = (
            "package app.linkpoint.viewer.ui\n"
            "class PureJvmLayoutHelperTest {\n"
            "    fun check() { LayoutInvariantChecker.toString() }\n"
            "}\n"
        )
        self.assertEqual(
            find_robolectric_layout_invariant_native_graphics_violations(
                non_robolectric, target_path
            ),
            [],
        )

    def test_robolectric_layout_invariant_native_graphics_rejects_missing_annotation(
        self,
    ) -> None:
        target_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/MissingNativeRobolectricTest.kt"
        for symbol in (
            "LayoutInvariantChecker.collectSurfaceViolations()",
            "assertLayoutInvariants()",
            "Compact320dpLayoutInvariants.assertAll()",
        ):
            with self.subTest(symbol=symbol):
                missing = (
                    "package app.linkpoint.viewer.ui\n"
                    "import org.junit.runner.RunWith\n"
                    "import org.robolectric.RobolectricTestRunner\n"
                    "@RunWith(RobolectricTestRunner::class)\n"
                    "class MissingNativeRobolectricTest {\n"
                    f"    fun check() {{ {symbol} }}\n"
                    "}\n"
                )
                violations = find_robolectric_layout_invariant_native_graphics_violations(
                    missing, target_path
                )
                self.assertEqual(len(violations), 1)
                self.assertIn(f"{target_path}:4:", violations[0])
                self.assertIn("@GraphicsMode(GraphicsMode.Mode.NATIVE)", violations[0])

    def test_robolectric_layout_invariant_native_graphics_rejects_legacy_mode_overrides(
        self,
    ) -> None:
        target_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/LegacyModeRobolectricTest.kt"
        class_level_legacy = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "import org.robolectric.annotation.GraphicsMode\n"
            "@RunWith(RobolectricTestRunner::class)\n"
            "@GraphicsMode(GraphicsMode.Mode.LEGACY)\n"
            "class LegacyModeRobolectricTest {\n"
            "    fun check() { LayoutInvariantChecker.collectSurfaceViolations() }\n"
            "}\n"
        )
        violations = find_robolectric_layout_invariant_native_graphics_violations(
            class_level_legacy, target_path
        )
        self.assertEqual(len(violations), 1)
        self.assertIn(f"{target_path}:6:", violations[0])
        self.assertIn("LEGACY", violations[0])

        method_level_legacy = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "import org.robolectric.annotation.GraphicsMode\n"
            "@RunWith(RobolectricTestRunner::class)\n"
            "@GraphicsMode(GraphicsMode.Mode.NATIVE)\n"
            "class MethodLegacyOverrideRobolectricTest {\n"
            "    @GraphicsMode(GraphicsMode.Mode.LEGACY)\n"
            "    fun check() { assertLayoutInvariants() }\n"
            "}\n"
        )
        method_violations = find_robolectric_layout_invariant_native_graphics_violations(
            method_level_legacy, target_path
        )
        self.assertEqual(len(method_violations), 1)
        self.assertIn(f"{target_path}:8:", method_violations[0])
        self.assertIn("LEGACY", method_violations[0])

    def test_check_repo_enforces_native_graphics_on_test_kotlin_roots(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / UI_KOTLIN_REL_PATH).mkdir(parents=True, exist_ok=True)
            test_file = (
                root
                / "app/src/test/kotlin/app/linkpoint/viewer/ui/UnannotatedInvariantRobolectricTest.kt"
            )
            test_file.parent.mkdir(parents=True, exist_ok=True)
            test_file.write_text(
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import org.junit.runner.RunWith",
                        "import org.robolectric.RobolectricTestRunner",
                        "@RunWith(RobolectricTestRunner::class)",
                        "class UnannotatedInvariantRobolectricTest {",
                        "    fun check() { LayoutInvariantChecker.collectSurfaceViolations() }",
                        "}",
                    ]
                )
                + "\n",
                encoding="utf-8",
            )
            violations, _, _ = check_repo(root)
            matching = [
                v for v in violations if "UnannotatedInvariantRobolectricTest.kt" in v
            ]
            self.assertEqual(len(matching), 1)
            self.assertIn("@GraphicsMode(GraphicsMode.Mode.NATIVE)", matching[0])

    def test_robolectric_native_graphics_enforces_compose_bounds_text_layout_and_font_scale(
        self,
    ) -> None:
        target_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/NewResponsiveComposeTest.kt"
        for signal in (
            "val bounds = composeRule.onNodeWithTag(\"row\").getUnclippedBoundsInRoot()",
            "composeRule.onNodeWithTag(\"btn\").assertWidthIsAtLeast(48.dp)",
            "val layouts = mutableListOf<TextLayoutResult>()",
            "assertFalse(layout.hasVisualOverflow)",
            "Density(density = baseDensity.density, fontScale = 2.0f)",
            "RuntimeEnvironment.setFontScale(1.5f)",
        ):
            with self.subTest(signal=signal):
                unlisted = (
                    "package app.linkpoint.viewer.ui\n"
                    "import org.junit.runner.RunWith\n"
                    "import org.robolectric.RobolectricTestRunner\n"
                    "@RunWith(RobolectricTestRunner::class)\n"
                    "class NewResponsiveComposeTest {\n"
                    "    val composeRule = createComposeRule()\n"
                    f"    fun check() {{ {signal} }}\n"
                    "}\n"
                )
                violations = find_robolectric_layout_invariant_native_graphics_violations(
                    unlisted, target_path
                )
                self.assertEqual(len(violations), 1)
                self.assertIn("@GraphicsMode(GraphicsMode.Mode.NATIVE)", violations[0])

        # Method-level-only NATIVE annotation is still rejected without class-level NATIVE.
        method_only_native = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "import org.robolectric.annotation.GraphicsMode\n"
            "@RunWith(RobolectricTestRunner::class)\n"
            "class MethodOnlyNativeComposeTest {\n"
            "    val composeRule = createComposeRule()\n"
            "    @GraphicsMode(GraphicsMode.Mode.NATIVE)\n"
            "    fun check() { composeRule.onNodeWithTag(\"a\").getUnclippedBoundsInRoot() }\n"
            "}\n"
        )
        method_only_violations = find_robolectric_layout_invariant_native_graphics_violations(
            method_only_native, target_path
        )
        self.assertEqual(len(method_only_violations), 1)
        self.assertIn("class-level @GraphicsMode(GraphicsMode.Mode.NATIVE)", method_only_violations[0])

        # Plain Compose Robolectric test without bounds/TextLayoutResult/fontScale stays allowed.
        plain_compose = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "@RunWith(RobolectricTestRunner::class)\n"
            "class PlainClickComposeTest {\n"
            "    val composeRule = createComposeRule()\n"
            "    fun check() { composeRule.onNodeWithTag(\"btn\").performClick() }\n"
            "}\n"
        )
        self.assertEqual(
            find_robolectric_layout_invariant_native_graphics_violations(
                plain_compose, target_path
            ),
            [],
        )

    def test_robolectric_native_graphics_allowlist_exempts_missing_and_legacy_overrides(
        self,
    ) -> None:
        allowlisted_path = "app/src/test/kotlin/app/linkpoint/viewer/ui/LegacyBoundsComposeTest.kt"
        missing_native = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "@RunWith(RobolectricTestRunner::class)\n"
            "class LegacyBoundsComposeTest {\n"
            "    val composeRule = createComposeRule()\n"
            "    fun check() { composeRule.onNodeWithTag(\"a\").getUnclippedBoundsInRoot() }\n"
            "}\n"
        )
        self.assertEqual(
            find_robolectric_layout_invariant_native_graphics_violations(
                missing_native,
                allowlisted_path,
                legacy_allowlist={allowlisted_path},
            ),
            [],
        )

        method_legacy = (
            "package app.linkpoint.viewer.ui\n"
            "import org.junit.runner.RunWith\n"
            "import org.robolectric.RobolectricTestRunner\n"
            "import org.robolectric.annotation.GraphicsMode\n"
            "@RunWith(RobolectricTestRunner::class)\n"
            "@GraphicsMode(GraphicsMode.Mode.NATIVE)\n"
            "class LegacyOverrideComposeTest {\n"
            "    val composeRule = createComposeRule()\n"
            "    @GraphicsMode(GraphicsMode.Mode.LEGACY)\n"
            "    fun check() { composeRule.onNodeWithTag(\"a\").getUnclippedBoundsInRoot() }\n"
            "}\n"
        )
        self.assertEqual(
            find_robolectric_layout_invariant_native_graphics_violations(
                method_legacy,
                allowlisted_path,
                legacy_allowlist={allowlisted_path},
            ),
            [],
        )
        self.assertEqual(
            len(
                find_robolectric_layout_invariant_native_graphics_violations(
                    method_legacy,
                    allowlisted_path,
                    legacy_allowlist=(),
                )
            ),
            1,
        )

    def test_load_robolectric_native_graphics_allowlist_enforces_paths_only(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            allowlist_file = Path(tmp) / "allowlist.txt"
            allowlist_file.write_text(
                "\n".join(
                    [
                        "# comment",
                        "",
                        "app/src/test/kotlin/app/linkpoint/viewer/ui/SuiteATest.kt",
                        "app/src/test/kotlin/app/linkpoint/viewer/ui/SuiteBTest.kt 3",
                        "app/src/test/kotlin/app/linkpoint/viewer/ui/SuiteATest.kt",
                    ]
                )
                + "\n",
                encoding="utf-8",
            )
            entries, errors = load_robolectric_native_graphics_allowlist(allowlist_file)
            self.assertEqual(
                entries,
                frozenset({"app/src/test/kotlin/app/linkpoint/viewer/ui/SuiteATest.kt"}),
            )
            self.assertEqual(len(errors), 2)
            self.assertIn("no numeric count ceilings", errors[0])
            self.assertIn("duplicate allowlist entry", errors[1])

    def test_robolectric_native_graphics_stale_allowlist_entries_fail_ci(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / UI_KOTLIN_REL_PATH).mkdir(parents=True, exist_ok=True)
            migrated_rel = (
                "app/src/test/kotlin/app/linkpoint/viewer/ui/MigratedNativeComposeTest.kt"
            )
            missing_rel = "app/src/test/kotlin/app/linkpoint/viewer/ui/DeletedLegacyTest.kt"
            active_rel = "app/src/test/kotlin/app/linkpoint/viewer/ui/StillLegacyComposeTest.kt"

            migrated_file = root / migrated_rel
            migrated_file.parent.mkdir(parents=True, exist_ok=True)
            migrated_file.write_text(
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import org.junit.runner.RunWith",
                        "import org.robolectric.RobolectricTestRunner",
                        "import org.robolectric.annotation.GraphicsMode",
                        "@RunWith(RobolectricTestRunner::class)",
                        "@GraphicsMode(GraphicsMode.Mode.NATIVE)",
                        "class MigratedNativeComposeTest {",
                        "    val composeRule = createComposeRule()",
                        '    fun check() { composeRule.onNodeWithTag("a").getUnclippedBoundsInRoot() }',
                        "}",
                    ]
                )
                + "\n",
                encoding="utf-8",
            )

            active_file = root / active_rel
            active_file.write_text(
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import org.junit.runner.RunWith",
                        "import org.robolectric.RobolectricTestRunner",
                        "@RunWith(RobolectricTestRunner::class)",
                        "class StillLegacyComposeTest {",
                        "    val composeRule = createComposeRule()",
                        '    fun check() { composeRule.onNodeWithTag("a").getUnclippedBoundsInRoot() }',
                        "}",
                    ]
                )
                + "\n",
                encoding="utf-8",
            )

            allowlist_file = root / ROBOLECTRIC_NATIVE_GRAPHICS_ALLOWLIST_REL_PATH
            allowlist_file.parent.mkdir(parents=True, exist_ok=True)
            allowlist_file.write_text(
                "\n".join([active_rel, migrated_rel, missing_rel]) + "\n",
                encoding="utf-8",
            )

            violations, _, _ = check_repo(root)
            self.assertEqual(len(violations), 2)
            self.assertTrue(any(missing_rel in v and "no longer exists" in v for v in violations))
            self.assertTrue(any(migrated_rel in v and "already compliant" in v for v in violations))
            self.assertFalse(any(active_rel in v for v in violations))

            stdout_buf = io.StringIO()
            stderr_buf = io.StringIO()
            with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
                rc = check_invariants_main(["--repo-root", str(root)])
            self.assertEqual(rc, 1)
            self.assertEqual(stdout_buf.getvalue(), "")
            stderr_text = stderr_buf.getvalue()
            self.assertIn("check_kotlin_source_invariants error:", stderr_text)
            self.assertIn(migrated_rel, stderr_text)
            self.assertIn(missing_rel, stderr_text)
            self.assertNotIn(active_rel, stderr_text)
            self.assertNotIn("::notice", stderr_text)
            self.assertNotIn("::warning", stderr_text)

    def test_untyped_core_system_chat_literal_violations(self) -> None:
        from check_kotlin_source_invariants import (
            find_untyped_core_system_chat_literal_violations,
        )

        source = "\n".join(
            [
                'system("Hardcoded English message")',
                'onSystemMessage("Hardcoded callback message")',
                'logSystem("Hardcoded health log")',
                '// system("Commented out")',
                "system(SystemChatReason.TeleportCompleted)",
                'systemRaw("Simulator text")',
                'internal fun system(text: String) {}',
            ]
        )
        violations = find_untyped_core_system_chat_literal_violations(
            source, "core/src/main/kotlin/app/linkpoint/core/SampleHandler.kt"
        )
        self.assertEqual(len(violations), 3)
        self.assertIn("SampleHandler.kt:1:", violations[0])
        self.assertIn("SampleHandler.kt:2:", violations[1])
        self.assertIn("SampleHandler.kt:3:", violations[2])

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / UI_KOTLIN_REL_PATH).mkdir(parents=True, exist_ok=True)
            core_file = (
                root / "core/src/main/kotlin/app/linkpoint/core/SyntheticHandler.kt"
            )
            core_file.parent.mkdir(parents=True, exist_ok=True)
            core_file.write_text(
                'package app.linkpoint.core\nfun demo() { system("Leak") }\n',
                encoding="utf-8",
            )
            repo_violations, _, _ = check_repo(root)
            core_hits = [v for v in repo_violations if "SyntheticHandler.kt" in v]
            self.assertEqual(len(core_hits), 1)
            self.assertIn("SystemChatReason", core_hits[0])

    def test_nearby_count_leaf_isolation_rejects_root_collection_and_accepts_leaf_delegation(
        self,
    ) -> None:
        people_path = "app/src/main/kotlin/app/linkpoint/viewer/ui/PeopleScreens.kt"
        split_path = "app/src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveNonWorldSplitHost.kt"

        bad_sources = {
            people_path: (
                "fun PeopleHubScreen(host: ViewerHost) {\n"
                "    val nearby by host.visibleNearby.collectAsStateWithLifecycle()\n"
                "}\n"
            ),
            split_path: (
                "internal fun NonWorldDetailSidePane(host: ViewerHost) {\n"
                "    val nearby by host.session.nearby.collectAsStateWithLifecycle()\n"
                "}\n"
                "internal fun PersistentRadarMapPane(host: ViewerHost) {\n"
                "    val nearby by host.visibleNearby.collectAsStateWithLifecycle()\n"
                "}\n"
            ),
        }
        bad_violations = find_nearby_count_leaf_isolation_violations(bad_sources)
        self.assertEqual(len(bad_violations), 6)
        self.assertTrue(any("PeopleHubScreen root must not directly collect" in v for v in bad_violations))
        self.assertTrue(any("NonWorldDetailSidePane root must not directly collect" in v for v in bad_violations))
        self.assertTrue(any("PersistentRadarMapPane root must not directly collect" in v for v in bad_violations))

        good_sources = {
            people_path: (
                "fun PeopleHubScreen(host: ViewerHost) {\n"
                "    PeopleHubTabBar(nearbyFlow = host.visibleNearby)\n"
                "}\n"
            ),
            split_path: (
                "internal fun NonWorldDetailSidePane(host: ViewerHost) {\n"
                "    NonWorldDetailSummaryLine(nearbyFlow = host.visibleNearby)\n"
                "}\n"
                "internal fun PersistentRadarMapPane(host: ViewerHost) {\n"
                "    PersistentRadarMapCensusLabel(nearbyFlow = host.visibleNearby)\n"
                "}\n"
            ),
        }
        self.assertEqual(find_nearby_count_leaf_isolation_violations(good_sources), [])

    def test_migrated_radio_chip_picker_guardrail_rejects_untyped_selected_chips(self) -> None:
        settings_path = (
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/"
            "SecurityBiometricSettingsPanel.kt"
        )
        marketplace_path = (
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/"
            "MarketplaceListingsView.kt"
        )
        bad_sources = {
            settings_path: (
                "FlowRow {\n"
                "    ThemedChip(selected = active == preset, onClick = {}, label = {})\n"
                "}\n"
            ),
            marketplace_path: (
                "FocusableHorizontalStrip {\n"
                "    ThemedChip(selected = active == f, onClick = {}, label = {})\n"
                "}\n"
            ),
        }
        bad_violations = find_migrated_radio_chip_picker_violations(bad_sources)
        self.assertEqual(len(bad_violations), 4)
        self.assertTrue(any("ungrouped untyped ThemedChip(selected = ...)" in v for v in bad_violations))

        good_sources = {
            settings_path: (
                "ThemedSingleSelectChipGroup(options = listOf(1), isSelected = { true }, "
                "onSelect = {}, optionLabel = {})\n"
            ),
            marketplace_path: (
                "Row(modifier = Modifier.selectableGroup()) {\n"
                "    ThemedChip(selected = active == f, role = Role.RadioButton, onClick = {}, label = {})\n"
                "}\n"
                "ThemedChip(selected = sort != NAME, onClick = {}, label = {}, "
                'modifier = Modifier.testTag("marketplace_sort_stock"))\n'
            ),
        }
        self.assertEqual(find_migrated_radio_chip_picker_violations(good_sources), [])

    def test_raw_run_catching_in_ui_coroutines_flags_launch_and_with_context_only(self) -> None:
        rel_path = "app/src/main/kotlin/app/linkpoint/viewer/ui/SampleDialog.kt"
        bad_source = (
            "fun SampleDialog(scope: CoroutineScope) {\n"
            "    scope.launch {\n"
            "        val x = runCatching { fetch() }.getOrNull()\n"
            "    }\n"
            "    scope.launch(Dispatchers.IO) {\n"
            "        val y = runCatching<Int> { compute() }.getOrNull()\n"
            "    }\n"
            "    suspend fun load() = withContext(Dispatchers.Default) {\n"
            "        runCatching { decode() }\n"
            "    }\n"
            "}\n"
        )
        violations = find_raw_run_catching_in_ui_coroutines_violations(bad_source, rel_path)
        self.assertEqual(len(violations), 3)
        self.assertIn(f"{rel_path}:3:", violations[0])
        self.assertIn(f"{rel_path}:6:", violations[1])
        self.assertIn(f"{rel_path}:9:", violations[2])
        self.assertTrue(all("runCatchingCancellable" in v for v in violations))

        good_source = (
            "fun SampleDialog(scope: CoroutineScope, rawId: String) {\n"
            "    val parsed = runCatching { UUID.fromString(rawId) }.getOrNull()\n"
            "    scope.launch {\n"
            "        // runCatching { ignoredInComment() }\n"
            '        val note = "runCatching { ignoredInString() }"\n'
            "        val x = runCatchingCancellable { fetch() }.getOrNull()\n"
            "    }\n"
            "    suspend fun load() = withContext(Dispatchers.Default) {\n"
            "        runCatchingCancellable { decode() }\n"
            "    }\n"
            "}\n"
        )
        self.assertEqual(
            find_raw_run_catching_in_ui_coroutines_violations(good_source, rel_path),
            [],
        )

    def test_broadened_lcars_geometry_dp_guardrails_reject_all_six_pattern_families(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            bad_sources = {
                "DesktopSampleBar.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "fun DesktopSampleBar(otherChrome: Boolean) {\n"
                    "    if (lcarsSweepColors != null) {\n"
                    "        LcarsSweepBar(\n"
                    "            height = 6.dp,\n"
                    "            width = 24.dp,\n"
                    "        )\n"
                    "    } else if (otherChrome) {\n"
                    "        OtherBar(\n"
                    "            height = 4.dp,\n"
                    "        )\n"
                    "    }\n"
                    "}\n"
                ),
                "SampleLcarsShell.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "internal val LCARS_BAD_CONST: Dp = 20.dp\n"
                    "private val LCARS_BAD_SEP = 1.5.dp\n"
                    "fun resolveSample(\n"
                    "    railWidth: Dp = 76.dp,\n"
                    "    railGap: Dp = 4.dp,\n"
                    "    topBarHeight: Dp = 50.dp,\n"
                    "    bottomBarHeight: Dp = 52.dp,\n"
                    "    activeIndicatorHeight: Dp = 3.dp,\n"
                    ") {\n"
                    "    val a = x.coerceAtMost(4.dp)\n"
                    "    val b = y.coerceIn(2.dp, 6.dp)\n"
                    "    Box(\n"
                    "        modifier = Modifier\n"
                    "            .width(24.dp)\n"
                    "            .height(4.dp)\n"
                    "            .heightIn(min = 18.dp, max = 18.dp)\n"
                    "            .size(16.dp)\n"
                    "            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),\n"
                    "    )\n"
                    "    Rail(\n"
                    "        iconSize = 18.dp,\n"
                    "        baseItemHeight = 58.dp,\n"
                    "        baseSubItemHeight = 48.dp,\n"
                    "        triggerMinSize = 48.dp,\n"
                    "    )\n"
                    "}\n"
                ),
            }
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                bad_sources,
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            geom_hits = [v for v in violations if "hardcoded LCARS geometry dp literal" in v]
            expected_lines = [
                "DesktopSampleBar.kt:5:",
                "DesktopSampleBar.kt:6:",
                "SampleLcarsShell.kt:2:",
                "SampleLcarsShell.kt:3:",
                "SampleLcarsShell.kt:5:",
                "SampleLcarsShell.kt:6:",
                "SampleLcarsShell.kt:7:",
                "SampleLcarsShell.kt:8:",
                "SampleLcarsShell.kt:9:",
                "SampleLcarsShell.kt:11:",
                "SampleLcarsShell.kt:12:",
                "SampleLcarsShell.kt:15:",
                "SampleLcarsShell.kt:16:",
                "SampleLcarsShell.kt:17:",
                "SampleLcarsShell.kt:18:",
                "SampleLcarsShell.kt:19:",
                "SampleLcarsShell.kt:22:",
                "SampleLcarsShell.kt:23:",
                "SampleLcarsShell.kt:24:",
                "SampleLcarsShell.kt:25:",
            ]
            for prefix in expected_lines:
                self.assertTrue(
                    any(prefix in hit for hit in geom_hits),
                    msg=f"Missing expected violation for {prefix}; got: {geom_hits}",
                )
            self.assertFalse(
                any("DesktopSampleBar.kt:10:" in hit for hit in geom_hits),
                msg=f"Sibling else-if branch must not leak LCARS geometry check: {geom_hits}",
            )

            clean_sources = {
                "DesktopSampleBar.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "fun DesktopSampleBar(lcarsSweepColors: Any?, look: ResolvedLook) {\n"
                    "    if (lcarsSweepColors != null) {\n"
                    "        LcarsSweepBar(\n"
                    "            height = look.lcars.desktopBarSweepHeight,\n"
                    "            width = 0.dp,\n"
                    "        )\n"
                    "    }\n"
                    "}\n"
                ),
                "SampleLcarsShell.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "internal val LCARS_GOOD_CONST: Dp = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).railMergedBadgeHeight\n"
                    "fun resolveSample(\n"
                    "    railWidth: Dp = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).compactSpineWidth,\n"
                    "    railGap: Dp = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).worldRailGap,\n"
                    ") {\n"
                    "    val a = x.coerceAtMost(look.lcars.terminatorMaxHeight)\n"
                    "    val b = y.coerceIn(0.dp, density.microSpacing)\n"
                    "    Box(\n"
                    "        modifier = Modifier\n"
                    "            .width(look.lcars.compactNavActiveIndicatorWidth)\n"
                    "            .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget),\n"
                    "    )\n"
                    "}\n"
                ),
            }
            clean_violations = check_ui_semantic_token_invariants(
                tmp_root,
                clean_sources,
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            clean_geom_hits = [v for v in clean_violations if "hardcoded LCARS geometry dp literal" in v]
            self.assertEqual(clean_geom_hits, [], msg=f"Unexpected violations on clean LCARS sources: {clean_geom_hits}")
            clean_unscaled_hits = [
                v for v in clean_violations if "unscaled LcarsChromeTokens.Default or LcarsChromeTokens()" in v
            ]
            self.assertEqual(
                clean_unscaled_hits,
                [],
                msg=f"Unexpected unscaled token violations on clean LCARS sources: {clean_unscaled_hits}",
            )

    def test_unified_lcars_token_and_geometry_guardrails_catch_all_four_bypass_classes(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            theme_dir = tmp_root / "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme"
            theme_dir.mkdir(parents=True, exist_ok=True)
            (theme_dir / "LookTokenModels.kt").write_text(
                "package app.linkpoint.viewer.theme\n"
                "data class LcarsChromeTokens(\n"
                "    val floaterElbowSeparatorWidth: Dp = 2.dp,\n"
                ") {\n"
                "    companion object {\n"
                "        val Default: LcarsChromeTokens = LcarsChromeTokens()\n"
                "    }\n"
                "}\n"
                "data class ResolvedLook(val lcars: LcarsChromeTokens = LcarsChromeTokens())\n",
                encoding="utf-8",
            )
            (theme_dir / "LookResolver.kt").write_text(
                "package app.linkpoint.viewer.theme\n"
                "object LookResolver {\n"
                "    fun lcarsTokensFor(layout: LayoutPack): LcarsChromeTokens {\n"
                "        return LcarsChromeTokens()\n"
                "    }\n"
                "    fun badHelper(lcars: LcarsChromeTokens = LcarsChromeTokens()): Dp = lcars.floaterElbowSeparatorWidth\n"
                "}\n",
                encoding="utf-8",
            )
            (theme_dir / "LookFloaterChromeResolver.kt").write_text(
                "package app.linkpoint.viewer.theme\n"
                "private val LCARS_ELBOW_SEPARATOR_WIDTH: Dp = 2.dp\n"
                "private const val LCARS_BAD_FLOAT_DP = 12f\n"
                "private val LCARS_ZERO_OK: Dp = 0.dp\n"
                "fun resolveBad(layout: LayoutPack) = LcarsChromeTokens.Default.multilineInputShape\n",
                encoding="utf-8",
            )
            bad_ui_sources = {
                "LcarsWorldChromeSizing.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "internal const val LCARS_WORLD_TOP_BAR_VERTICAL_PADDING_DP = 16f\n"
                    "internal const val LCARS_WORLD_BOTTOM_BAR_ICON_HEIGHT_DP = 18f\n"
                    "fun resolveBad(\n"
                    "    railGap: Dp = LcarsChromeTokens.Default.worldRailGap,\n"
                    "): Dp = LCARS_WORLD_BOTTOM_BAR_ICON_HEIGHT_DP.dp + (LCARS_WORLD_TOP_BAR_VERTICAL_PADDING_DP * 2).dp\n"
                ),
                "components/LcarsPrimitives.kt": (
                    "package app.linkpoint.viewer.ui.components\n"
                    "const val LCARS_WORLD_BADGE_BASE_TEXT_WIDTH_DP = 60\n"
                    "fun resolveBadge(verticalPadding: Dp = 2.dp): Dp {\n"
                    "    val path = Path()\n"
                    "    path.arcTo(rect, 0f, 90f, false)\n"
                    "    val zero = 0.dp\n"
                    "    return ceil(10f).dp + 2.dp + LCARS_WORLD_BADGE_BASE_TEXT_WIDTH_DP.dp + zero\n"
                    "}\n"
                ),
            }
            violations = check_ui_semantic_token_invariants(
                tmp_root,
                bad_ui_sources,
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )

            # 1. Unscaled LcarsChromeTokens.Default / LcarsChromeTokens() flagged outside LookTokenModels & lcarsTokensFor
            unscaled_hits = [
                v for v in violations if "unscaled LcarsChromeTokens.Default or LcarsChromeTokens()" in v
            ]
            for expected in (
                "LcarsWorldChromeSizing.kt:5:",
                "LookResolver.kt:6:",
                "LookFloaterChromeResolver.kt:5:",
            ):
                self.assertTrue(
                    any(expected in hit for hit in unscaled_hits),
                    msg=f"Missing unscaled token violation for {expected}; got: {unscaled_hits}",
                )
            self.assertFalse(
                any("LookTokenModels.kt" in hit for hit in unscaled_hits),
                msg=f"LookTokenModels.kt must be exempt from unscaled token check: {unscaled_hits}",
            )
            self.assertFalse(
                any("LookResolver.kt:4:" in hit for hit in unscaled_hits),
                msg=f"LookResolver.lcarsTokensFor must be exempt from unscaled token check: {unscaled_hits}",
            )

            # 2. Dedicated LCARS *_DP float constants & identifier-based .dp conversions flagged
            geom_hits = [v for v in violations if "hardcoded LCARS geometry dp literal" in v]
            for expected in (
                "LcarsWorldChromeSizing.kt:2:",
                "LcarsWorldChromeSizing.kt:3:",
                "LcarsWorldChromeSizing.kt:6:",
            ):
                self.assertTrue(
                    any(expected in hit for hit in geom_hits),
                    msg=f"Missing *_DP geometry violation for {expected}; got: {geom_hits}",
                )

            # 3. File-level LCARS_* geometry constants in non-canonical viewer-theme flagged (0.dp allowed)
            theme_const_hits = [
                v for v in violations if "hardcoded file-level LCARS geometry constant in viewer-theme" in v
            ]
            self.assertTrue(
                any("LookFloaterChromeResolver.kt:2:" in hit for hit in theme_const_hits),
                msg=f"Missing viewer-theme LCARS .dp constant violation: {theme_const_hits}",
            )
            self.assertTrue(
                any("LookFloaterChromeResolver.kt:3:" in hit for hit in theme_const_hits),
                msg=f"Missing viewer-theme LCARS *_DP constant violation: {theme_const_hits}",
            )
            self.assertFalse(
                any("LookFloaterChromeResolver.kt:4:" in hit for hit in theme_const_hits),
                msg=f"0.dp constant must not be flagged: {theme_const_hits}",
            )

            # 4. LcarsPrimitives.kt geometry literals flagged while Canvas/Path/arcTo and 0.dp stay allowed
            primitives_geom_hits = [
                v for v in violations if "hardcoded LCARS geometry dp literal in LcarsPrimitives.kt" in v
            ]
            for expected in (
                "components/LcarsPrimitives.kt:2:",
                "components/LcarsPrimitives.kt:3:",
                "components/LcarsPrimitives.kt:7:",
            ):
                self.assertTrue(
                    any(expected in hit for hit in primitives_geom_hits),
                    msg=f"Missing LcarsPrimitives.kt geometry violation for {expected}; got: {primitives_geom_hits}",
                )
            self.assertFalse(
                any("components/LcarsPrimitives.kt:6:" in hit for hit in primitives_geom_hits),
                msg=f"0.dp must be allowed in LcarsPrimitives.kt: {primitives_geom_hits}",
            )
            self.assertFalse(
                any("inline LCARS Canvas elbow path" in v and "LcarsPrimitives.kt" in v for v in violations),
                msg=f"Canvas/Path/arcTo must remain allowed in LcarsPrimitives.kt: {violations}",
            )

    def test_direct_control_state_tokens_resolve_in_composable_invariant(self) -> None:
        from ui_semantic_token_invariants import (
            find_direct_control_state_tokens_resolve_in_composable_violations,
        )

        display_path = "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/Sample.kt"
        bad_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui.components",
                "",
                "@Composable",
                "fun BadBodyControl() {",
                "    val tokens = ThemedControlStateTokens.resolve(look, cs)",
                "}",
                "",
                "@Composable",
                "fun BadDefaultParamHelper(",
                "    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, cs),",
                ") {",
                "    use(stateTokens)",
                "}",
                "",
                "@Composable",
                "fun BadExpressionBodyHelper(): Color =",
                "    ThemedControlStateTokens.resolve(look, cs).errorTextColor",
                "",
            ]
        )
        violations = find_direct_control_state_tokens_resolve_in_composable_violations(
            bad_source,
            display_path,
        )
        self.assertEqual(len(violations), 3)
        self.assertTrue(any("BadBodyControl()" in v and "body" in v for v in violations))
        self.assertTrue(any("BadDefaultParamHelper()" in v and "default parameter" in v for v in violations))
        self.assertTrue(any("BadExpressionBodyHelper()" in v and "body" in v for v in violations))

        good_source = "\n".join(
            [
                "package app.linkpoint.viewer.ui.components",
                "",
                "@Composable",
                "fun rememberThemedControlStateTokens(",
                "    look: ResolvedLook = LocalLinkpointLook.current,",
                "    colorScheme: ColorScheme = MaterialTheme.colorScheme,",
                "): ThemedControlStateTokens {",
                "    return remember(look, colorScheme) {",
                "        ThemedControlStateTokens.resolve(look = look, colorScheme = colorScheme)",
                "    }",
                "}",
                "",
                "@Composable",
                "fun GoodControl(",
                "    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),",
                ") {",
                "    val localTokens = rememberThemedControlStateTokens(look = look, colorScheme = cs)",
                "    use(stateTokens, localTokens)",
                "}",
                "",
                "fun pureNonComposableResolver(",
                "    look: ResolvedLook,",
                "    colorScheme: ColorScheme,",
                "    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme),",
                "): Color = ThemedControlStateTokens.resolve(look, colorScheme).disabledTextColor",
                "",
            ]
        )
        self.assertEqual(
            find_direct_control_state_tokens_resolve_in_composable_violations(
                good_source,
                display_path,
            ),
            [],
        )

    def test_wear_ui_shared_guardrails_catch_all_8_synthetic_regression_classes_and_stale_exemptions(
        self,
    ) -> None:
        from dataclasses import replace
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            find_density_adoption_violations,
        )

        wear_root = "wear/src/main/kotlin/app/linkpoint/wear/ui"
        base_manifest = replace(
            default_ui_token_exemption_manifest(),
            ui_kotlin_source_roots=(wear_root,),
            raw_black_white_exempt_files=frozenset(),
            raw_dialog_exempt_files=frozenset(),
            raw_dropdown_menu_exempt_files=frozenset(),
            raw_material3_control_exempt_files=frozenset({"WearUiAudio.kt"}),
            unshaped_modal_exempt_files=frozenset({"WearUiAudio.kt"}),
            raw_snackbar_host_exempt_files=frozenset(),
            core_chrome_wrapper_files=frozenset(),
            core_divider_wrapper_files=frozenset(),
            raw_font_scale_allowed_files=frozenset(),
            desktop_chrome_adaptive_height_files=(),
            viewport_overlay_guarded_files=(),
            circle_shape_exempt_files=frozenset(),
            non_spacing_inline_exemption_allowlists={},
            non_ui_module_lcars_contract_files=frozenset(),
            brutalist_ui_wash_exempt_canvas_overlays={},
            verified_container_alpha_exemption_files=frozenset(),
            decorative_or_glass_gated_surface_fill_counts={},
        )

        # 1. Verify WearSpacingTokens is accepted in density-adoption check only for wear/ files.
        spaced_src = (
            "Column(verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.ListItemSpacing)) {}\n"
        )
        self.assertEqual(
            find_density_adoption_violations(spaced_src, f"{wear_root}/WearSample.kt"),
            [],
        )
        self.assertNotEqual(
            find_density_adoption_violations(
                spaced_src,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/PhoneSample.kt",
            ),
            [],
        )

        # 2. Verify all 8 previously bypassed non-dp regression classes fail under wear/ui/.
        synthetic_regressions = {
            "LiteralSpRegression.kt": (
                "@Composable fun Bad() { Text(\"hi\", fontSize = 14.sp) }\n",
                "14.sp",
            ),
            "SubOpaqueCopyAlphaRegression.kt": (
                "@Composable fun Bad() { Box(Modifier.background(palette.cardSurface.copy(alpha = 0.5f))) }\n",
                "alpha",
            ),
            "ModifierAlphaRegression.kt": (
                "@Composable fun Bad() { Box(Modifier.alpha(0.38f)) }\n",
                "alpha",
            ),
            "BoundedMaxLinesWithoutEllipsisRegression.kt": (
                "@Composable fun Bad() { Text(text = \"hi\", maxLines = 2) }\n",
                "maxLines",
            ),
            "UngatedMultiButtonRowRegression.kt": (
                "@Composable fun Bad() {\n"
                "    Row {\n"
                "        WearAudioCompactButton(onClick = {}, label = { Text(\"Accept\") })\n"
                "        WearAudioCompactButton(onClick = {}, label = { Text(\"Decline\") })\n"
                "    }\n"
                "}\n",
                "multi-button Row",
            ),
            "PercentRoundedCornerShapeRegression.kt": (
                "@Composable fun Bad() { Box(Modifier.clip(RoundedCornerShape(50))) }\n",
                "RoundedCornerShape",
            ),
            "RawAnimationSpecRegression.kt": (
                "@Composable fun Bad(v: Float) { animateFloatAsState(targetValue = v, animationSpec = tween(250)) }\n",
                "animate*AsState",
            ),
            "RawFontScaleRegression.kt": (
                "@Composable fun Bad() { val scale = LocalDensity.current.fontScale }\n",
                "fontScale",
            ),
        }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for filename, (src, expected_substr) in synthetic_regressions.items():
                display_path = f"{wear_root}/{filename}"
                hits = check_ui_semantic_token_invariants(
                    root,
                    {filename: src},
                    base_manifest,
                    strict_manifest_checks=False,
                    ui_display_paths={filename: display_path},
                )
                self.assertTrue(
                    any(display_path in h and expected_substr in h for h in hits),
                    f"Expected synthetic regression {filename} ({expected_substr}) to fail, got: {hits}",
                )

            # 3. Verify WearUiAudio.kt exemptions trigger stale-entry errors when calls are removed.
            wear_audio_clean = "package app.linkpoint.wear.ui\nfun noRawMaterialControls() = Unit\n"
            wear_audio_display = f"{wear_root}/WearUiAudio.kt"
            stale_hits = check_ui_semantic_token_invariants(
                root,
                {"WearUiAudio.kt": wear_audio_clean},
                base_manifest,
                strict_manifest_checks=True,
                ui_display_paths={"WearUiAudio.kt": wear_audio_display},
            )
            self.assertTrue(
                any(
                    "WearUiAudio.kt:1: stale raw_material3_control_exempt_files entry" in h
                    for h in stale_hits
                ),
                f"Expected stale raw_material3_control_exempt_files violation, got: {stale_hits}",
            )
            self.assertTrue(
                any(
                    "WearUiAudio.kt:1: stale unshaped_modal_exempt_files entry" in h
                    for h in stale_hits
                ),
                f"Expected stale unshaped_modal_exempt_files violation, got: {stale_hits}",
            )

    def test_frosted_host_reset_requires_aero_gloss_host_reset(self) -> None:
        from check_kotlin_source_invariants import (
            find_frosted_host_reset_missing_aero_gloss_reset_violations,
        )

        missing_aero_src = """
            @Composable
            fun Example() {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides false,
                    LocalFrostedCompositeEnvelope provides emptyList(),
                ) {
                    Text("Hello")
                }
            }
        """
        violations = find_frosted_host_reset_missing_aero_gloss_reset_violations(
            missing_aero_src,
            "viewer-ui-components/src/main/kotlin/Example.kt",
        )
        self.assertEqual(len(violations), 1)
        self.assertIn("LocalAeroGlossHost provides false", violations[0])

        missing_envelope_src = """
            @Composable
            fun Example() {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides false,
                    LocalAeroGlossHost provides false,
                ) {
                    Text("Hello")
                }
            }
        """
        envelope_violations = find_frosted_host_reset_missing_aero_gloss_reset_violations(
            missing_envelope_src,
            "viewer-ui-components/src/main/kotlin/Example.kt",
        )
        self.assertEqual(len(envelope_violations), 1)
        self.assertIn("LocalFrostedCompositeEnvelope provides emptyList()", envelope_violations[0])

        full_parity_src = """
            @Composable
            fun Example() {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides false,
                    LocalAeroGlossHost provides false,
                    LocalFrostedCompositeEnvelope provides emptyList(),
                ) {
                    Text("Hello")
                }
            }
        """
        self.assertEqual(
            find_frosted_host_reset_missing_aero_gloss_reset_violations(
                full_parity_src,
                "viewer-ui-components/src/main/kotlin/Example.kt",
            ),
            [],
        )

        modal_missing_reset_src = """
            @Composable
            fun ModalExample() {
                CompositionLocalProvider(
                    LocalInsideModalWindow provides true,
                ) {
                    Text("Hello")
                }
            }
        """
        modal_violations = find_frosted_host_reset_missing_aero_gloss_reset_violations(
            modal_missing_reset_src,
            "viewer-ui-components/src/main/kotlin/ModalExample.kt",
        )
        self.assertEqual(len(modal_violations), 1)
        self.assertIn("ProvideStandaloneModalSurfaceScope", modal_violations[0])

        spread_modal_missing_reset_src = """
            @Composable
            fun SpreadModalExample() {
                val providedLocals = listOfNotNull(
                    LocalInsideModalWindow provides true,
                ).toTypedArray()
                CompositionLocalProvider(*providedLocals) {
                    Text("Hello")
                }
            }
        """
        spread_modal_violations = find_frosted_host_reset_missing_aero_gloss_reset_violations(
            spread_modal_missing_reset_src,
            "viewer-ui-components/src/main/kotlin/SpreadModalExample.kt",
        )
        self.assertEqual(len(spread_modal_violations), 1)
        self.assertIn("ProvideStandaloneModalSurfaceScope", spread_modal_violations[0])

        modal_with_scope_src = """
            @Composable
            fun CompliantModalExample() {
                CompositionLocalProvider(
                    LocalInsideModalWindow provides true,
                ) {
                    ProvideStandaloneModalSurfaceScope {
                        Text("Hello")
                    }
                }
            }
        """
        self.assertEqual(
            find_frosted_host_reset_missing_aero_gloss_reset_violations(
                modal_with_scope_src,
                "viewer-ui-components/src/main/kotlin/CompliantModalExample.kt",
            ),
            [],
        )

        spread_modal_with_scope_src = """
            @Composable
            fun CompliantSpreadModalExample() {
                val providedLocals = listOfNotNull(
                    LocalInsideModalWindow provides true,
                ).toTypedArray()
                CompositionLocalProvider(*providedLocals) {
                    ProvideStandaloneModalSurfaceScope {
                        Text("Hello")
                    }
                }
            }
        """
        self.assertEqual(
            find_frosted_host_reset_missing_aero_gloss_reset_violations(
                spread_modal_with_scope_src,
                "viewer-ui-components/src/main/kotlin/CompliantSpreadModalExample.kt",
            ),
            [],
        )

        modal_with_explicit_resets_src = """
            @Composable
            fun ExplicitModalExample() {
                CompositionLocalProvider(
                    LocalInsideModalWindow provides true,
                    LocalFrostedBackdropHost provides false,
                    LocalAeroGlossHost provides false,
                    LocalFrostedCompositeEnvelope provides emptyList(),
                ) {
                    Text("Hello")
                }
            }
        """
        self.assertEqual(
            find_frosted_host_reset_missing_aero_gloss_reset_violations(
                modal_with_explicit_resets_src,
                "viewer-ui-components/src/main/kotlin/ExplicitModalExample.kt",
            ),
            [],
        )

        non_reset_and_comment_src = """
            // CompositionLocalProvider(LocalFrostedBackdropHost provides false)
            // CompositionLocalProvider(LocalInsideModalWindow provides true)
            @Composable
            fun Example() {
                CompositionLocalProvider(
                    LocalFrostedBackdropHost provides true,
                ) {
                    Text("CompositionLocalProvider(LocalFrostedBackdropHost provides false)")
                    Text("CompositionLocalProvider(LocalInsideModalWindow provides true)")
                }
            }
        """
        self.assertEqual(
            find_frosted_host_reset_missing_aero_gloss_reset_violations(
                non_reset_and_comment_src,
                "viewer-ui-components/src/main/kotlin/Example.kt",
            ),
            [],
        )

    def test_wear_non_voice_live_token_invariant(self) -> None:
        bad_src = "val c = palette.voiceLive\nval onC = palette.onVoiceLive\n"
        self.assertEqual(
            [],
            find_wear_non_voice_live_token_violations(
                bad_src,
                "wear/src/main/kotlin/app/linkpoint/wear/ui/WearOverviewScreen.kt",
            ),
        )
        self.assertEqual(
            [],
            find_wear_non_voice_live_token_violations(
                bad_src,
                "wear/src/main/kotlin/app/linkpoint/wear/tile/LinkpointTileService.kt",
            ),
        )
        self.assertEqual(
            [],
            find_wear_non_voice_live_token_violations(
                bad_src,
                "wear/src/main/kotlin/app/linkpoint/wear/ui/WearStatusPalette.kt",
            ),
        )
        hits = find_wear_non_voice_live_token_violations(
            bad_src,
            "wear/src/main/kotlin/app/linkpoint/wear/ui/WearOffersScreen.kt",
        )
        self.assertEqual(2, len(hits))
        self.assertTrue(all("voiceLive" in h or "onVoiceLive" in h for h in hits))


class ModalScrollAndDismissGuardrailTests(unittest.TestCase):
    def test_double_scaled_compact_header_reserve_rejects_and_respects_allowlist(self) -> None:
        bad_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadSheet() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        paneTitleText = \"Test\",\n"
            "        compactBodyHeaderReserve = 200.dp * currentEffectiveFontScale().coerceAtLeast(1f),\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "}\n"
        )
        good_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodSheet() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        paneTitleText = \"Test\",\n"
            "        compactBodyHeaderReserve = 200.dp,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "}\n"
        )
        rel = "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticSheet.kt"
        hits = invariants.find_double_scaled_compact_header_reserve_violations(bad_src, rel)
        self.assertEqual(len(hits), 1)
        self.assertIn("currentEffectiveFontScale()", hits[0])
        self.assertEqual(
            invariants.find_double_scaled_compact_header_reserve_violations(good_src, rel),
            [],
        )
        # Allowlisted files are exempt regardless of count (no count ceiling).
        self.assertEqual(
            invariants.find_double_scaled_compact_header_reserve_violations(
                bad_src, rel, allowlist=frozenset({rel})
            ),
            [],
        )
        # DOUBLE_SCALED_COMPACT_HEADER_RESERVE_ALLOWLIST must stay empty now that all 13 sheets are migrated.
        self.assertEqual(
            invariants.DOUBLE_SCALED_COMPACT_HEADER_RESERVE_ALLOWLIST,
            frozenset(),
        )

    def test_unguarded_sheet_state_with_can_dismiss_rejects_and_allows_guarded(self) -> None:
        bad_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadBusySheet(busy: Boolean) {\n"
            "    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        paneTitleText = \"Busy\",\n"
            "        sheetState = sheetState,\n"
            "        canDismiss = !busy,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "}\n"
        )
        good_omitted_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodOmittedSheet(busy: Boolean) {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        paneTitleText = \"Busy\",\n"
            "        canDismiss = !busy,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "}\n"
        )
        good_guarded_helper_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodHelperSheet(busy: Boolean) {\n"
            "    val sheetState = rememberGuardedThemedBottomSheetState(canDismiss = !busy)\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        paneTitleText = \"Busy\",\n"
            "        sheetState = sheetState,\n"
            "        canDismiss = !busy,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "}\n"
        )
        good_confirm_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodConfirmSheet(busy: Boolean) {\n"
            "    val sheetState = rememberModalBottomSheetState(\n"
            "        skipPartiallyExpanded = true,\n"
            "        confirmValueChange = { !busy },\n"
            "    )\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        paneTitleText = \"Busy\",\n"
            "        sheetState = sheetState,\n"
            "        canDismiss = !busy,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {}\n"
            "}\n"
        )
        rel = "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticBusySheet.kt"
        hits = invariants.find_unguarded_sheet_state_with_can_dismiss_violations(bad_src, rel)
        self.assertEqual(len(hits), 1)
        self.assertIn("rememberGuardedThemedBottomSheetState", hits[0])
        self.assertEqual(
            invariants.find_unguarded_sheet_state_with_can_dismiss_violations(good_omitted_src, rel),
            [],
        )
        self.assertEqual(
            invariants.find_unguarded_sheet_state_with_can_dismiss_violations(good_guarded_helper_src, rel),
            [],
        )
        self.assertEqual(
            invariants.find_unguarded_sheet_state_with_can_dismiss_violations(good_confirm_src, rel),
            [],
        )
        self.assertEqual(
            invariants.find_unguarded_sheet_state_with_can_dismiss_violations(
                bad_src, rel, allowlist=frozenset({rel})
            ),
            [],
        )

    def test_adaptive_dialog_list_without_reserve_rejects_direct_and_delegated(self) -> None:
        bad_direct_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadPickerDialog() {\n"
            "    ThemedDialog(\n"
            "        title = \"Pick\",\n"
            "        onDismissRequest = {},\n"
            "        scrollableBody = false,\n"
            "    ) {\n"
            "        LazyColumn(modifier = Modifier.adaptiveDialogListHeight(columnScope = this)) {}\n"
            "    }\n"
            "}\n"
        )
        bad_delegated_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadDelegatedDialog() {\n"
            "    ThemedDialog(\n"
            "        title = \"Pick\",\n"
            "        onDismissRequest = {},\n"
            "        scrollableBody = false,\n"
            "        content = { DelegatedBody() },\n"
            "    )\n"
            "}\n"
            "@Composable private fun DelegatedBody() {\n"
            "    LazyColumn(modifier = Modifier.adaptiveDialogListHeight(columnScope = this)) {}\n"
            "}\n"
        )
        good_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodPickerDialog() {\n"
            "    ThemedDialog(\n"
            "        title = \"Pick\",\n"
            "        onDismissRequest = {},\n"
            "        scrollableBody = false,\n"
            "        compactBodyHeaderReserve = 96.dp,\n"
            "    ) {\n"
            "        LazyColumn(modifier = Modifier.adaptiveDialogListHeight(columnScope = this)) {}\n"
            "    }\n"
            "}\n"
        )
        rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticPickerDialog.kt"
        self.assertEqual(
            len(invariants.find_adaptive_dialog_list_without_reserve_violations(bad_direct_src, rel)),
            1,
        )
        self.assertEqual(
            len(invariants.find_adaptive_dialog_list_without_reserve_violations(bad_delegated_src, rel)),
            1,
        )
        self.assertEqual(
            invariants.find_adaptive_dialog_list_without_reserve_violations(good_src, rel),
            [],
        )
        self.assertEqual(
            invariants.find_adaptive_dialog_list_without_reserve_violations(
                bad_direct_src, rel, allowlist=frozenset({rel})
            ),
            [],
        )

    def test_non_adaptive_bottom_sheet_chrome_invariant_and_stale_allowlist_checks(self) -> None:
        bad_pinned_chrome_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadPinnedSheet() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        title = \"Properties\",\n"
            "        compactHeightScrollAdaptive = false,\n"
            "        footer = { ThemedButton(onClick = {}) {} },\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) { Text(\"Body\") }\n"
            "}\n"
        )
        bad_inner_scroll_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadInnerScrollSheet() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        title = \"Vault\",\n"
            "        scrollableBody = false,\n"
            "        compactHeightScrollAdaptive = false,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) {\n"
            "        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {}\n"
            "    }\n"
            "}\n"
        )
        good_adaptive_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodAdaptiveSheet() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        title = \"Properties\",\n"
            "        scrollableBody = true,\n"
            "        compactHeightScrollAdaptive = true,\n"
            "        footer = { ThemedButton(onClick = {}) {} },\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) { Column {} }\n"
            "}\n"
        )
        good_opt_out_lazy_src = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodOptOutLazySheet() {\n"
            "    ThemedBottomSheet(\n"
            "        onDismissRequest = {},\n"
            "        title = \"Lazy\",\n"
            "        scrollableBody = false,\n"
            "        compactHeightScrollAdaptive = false,\n"
            "        archetype = AdaptiveSheetArchetype.CONTENT_READER,\n"
            "    ) { LazyColumn {} }\n"
            "}\n"
        )
        rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticSheet.kt"
        pinned_hits = invariants.find_non_adaptive_bottom_sheet_chrome_violations(
            bad_pinned_chrome_src, rel
        )
        self.assertEqual(len(pinned_hits), 1)
        self.assertIn("pinned title + footer", pinned_hits[0])

        scroll_hits = invariants.find_non_adaptive_bottom_sheet_chrome_violations(
            bad_inner_scroll_src, rel
        )
        self.assertEqual(len(scroll_hits), 1)
        self.assertIn("inner verticalScroll", scroll_hits[0])

        self.assertEqual(
            invariants.find_non_adaptive_bottom_sheet_chrome_violations(good_adaptive_src, rel),
            [],
        )
        self.assertEqual(
            invariants.find_non_adaptive_bottom_sheet_chrome_violations(good_opt_out_lazy_src, rel),
            [],
        )
        # Allowlisted files are exempt regardless of count (no numeric count ceiling).
        self.assertEqual(
            invariants.find_non_adaptive_bottom_sheet_chrome_violations(
                bad_pinned_chrome_src + "\n" + bad_inner_scroll_src,
                rel,
                allowlist=frozenset({rel}),
            ),
            [],
        )
        # Stale allowlist entries fail when cleaned up or missing.
        self.assertEqual(
            invariants.find_stale_non_adaptive_bottom_sheet_chrome_allowlist_entries(
                {rel: bad_inner_scroll_src},
                {rel: rel},
                allowlist=frozenset({rel}),
            ),
            [],
        )
        stale_clean = invariants.find_stale_non_adaptive_bottom_sheet_chrome_allowlist_entries(
            {rel: good_adaptive_src},
            {rel: rel},
            allowlist=frozenset({rel}),
        )
        self.assertEqual(len(stale_clean), 1)
        self.assertIn("0 matching ThemedBottomSheet sites remaining", stale_clean[0])
        stale_missing = invariants.find_stale_non_adaptive_bottom_sheet_chrome_allowlist_entries(
            {},
            {},
            allowlist=frozenset({rel}),
        )
        self.assertEqual(len(stale_missing), 1)
        self.assertIn("file not found", stale_missing[0])
        # Migrated sheets must not remain in the allowlist.
        self.assertNotIn(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryDialogs.kt",
            invariants.NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST,
        )
        self.assertNotIn(
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ResidentVaultBackupSheets.kt",
            invariants.NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST,
        )

    def test_raw_modal_surface_container_high_rule_blocks_modal_subtrees_and_enforces_allowlist(
        self,
    ) -> None:
        from ui_semantic_token_invariants import (
            UiTokenExemptionManifest,
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            find_raw_modal_surface_container_high_violations,
        )

        rel = "app/src/main/kotlin/app/linkpoint/viewer/ui/SyntheticModalSheet.kt"
        bad_sheet = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadSheet() {\n"
            "    ThemedBottomSheet(onDismissRequest = {}) {\n"
            "        Box(Modifier.clip(look.cardShape).background(cs.surfaceContainerHigh)) {}\n"
            "    }\n"
            "}\n"
        )
        bad_dialog = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun BadDialog() {\n"
            "    ThemedDialog(title = \"Save\", onDismissRequest = {}) {\n"
            "        Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {}\n"
            "    }\n"
            "}\n"
        )
        bad_helper = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun SheetWithHelper() {\n"
            "    ThemedBottomSheet(onDismissRequest = {}) {\n"
            "        RowItem()\n"
            "    }\n"
            "}\n"
            "@Composable private fun RowItem() {\n"
            "    Box(Modifier.size(36.dp).background(cs.surfaceContainerHigh)) {}\n"
            "}\n"
        )
        good_migrated = (
            "package app.linkpoint.viewer.ui\n"
            "@Composable fun GoodSheet() {\n"
            "    ThemedBottomSheet(onDismissRequest = {}) {\n"
            "        ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = look.badgeShape) {\n"
            "            Box(Modifier.fillMaxSize()) {}\n"
            "        }\n"
            "        Box(Modifier.background(cs.surfaceContainerHighest)) {}\n"
            "        Box(Modifier.background(cs.themedSurfaceTint(cs.primary, 0.2f, ColorContrast.blend(cs.surfaceContainerHigh, cs.primary, 0.2f)))) {}\n"
            "    }\n"
            "}\n"
            "@Composable fun NonModalBox() {\n"
            "    Box(Modifier.background(cs.surfaceContainerHigh)) {}\n"
            "}\n"
        )

        self.assertEqual(len(find_raw_modal_surface_container_high_violations(bad_sheet, rel)), 1)
        self.assertEqual(len(find_raw_modal_surface_container_high_violations(bad_dialog, rel)), 1)
        self.assertEqual(len(find_raw_modal_surface_container_high_violations(bad_helper, rel)), 1)
        self.assertEqual(find_raw_modal_surface_container_high_violations(good_migrated, rel), [])
        self.assertEqual(
            find_raw_modal_surface_container_high_violations(
                bad_sheet,
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedBottomSheet.kt",
                rel_ui="components/ThemedBottomSheet.kt",
            ),
            [],
        )

        base_manifest = default_ui_token_exemption_manifest()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            allowlisted_manifest = UiTokenExemptionManifest(
                **{
                    **base_manifest.__dict__,
                    "raw_modal_surface_container_high_allowlist": {
                        "SyntheticModalSheet.kt": "Documented legacy exception.",
                    },
                }
            )
            allowed_hits = [
                v
                for v in check_ui_semantic_token_invariants(
                    root,
                    {"SyntheticModalSheet.kt": bad_sheet},
                    allowlisted_manifest,
                    strict_manifest_checks=False,
                )
                if "raw .background(...surfaceContainerHigh)" in v
            ]
            self.assertEqual(allowed_hits, [])

            stale_hits = [
                v
                for v in check_ui_semantic_token_invariants(
                    root,
                    {"SyntheticModalSheet.kt": good_migrated},
                    allowlisted_manifest,
                    strict_manifest_checks=True,
                )
                if "stale raw_modal_surface_container_high_allowlist entry" in v
            ]
            self.assertEqual(len(stale_hits), 1, msg=f"Expected stale allowlist violation, got: {stale_hits}")

    def test_raw_brutalist_wireframe_gating_guardrail(self) -> None:
        from ui_semantic_token_invariants import (
            find_raw_brutalist_wireframe_gating_violations,
            find_unguarded_brutalist_ui_wash_violations,
        )

        synthetic_bad = (
            "val c = AccessibleControlsDefaults.resolveStatusBadgeColors(\n"
            "    brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,\n"
            ")\n"
            "val forceOpaqueContainer = look.chromeProfile == ChromeProfile.BRUTALIST || look.highContrast\n"
            "val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST\n"
            "val allowHalo = look.chromeProfile != ChromeProfile.BRUTALIST\n"
        )
        hits = find_raw_brutalist_wireframe_gating_violations(synthetic_bad, "Synthetic.kt")
        self.assertEqual(len(hits), 4, hits)

        synthetic_clean = (
            "// brutalist = look.chromeProfile == ChromeProfile.BRUTALIST\n"
            "val doc = \"brutalist = look.chromeProfile == ChromeProfile.BRUTALIST\"\n"
            "val transform = if (chromeProfile == ChromeProfile.BRUTALIST) { s -> s } else { s -> s.uppercase() }\n"
            "val c = AccessibleControlsDefaults.resolveStatusBadgeColors(\n"
            "    tone = StatusBadgeTone.WARNING,\n"
            "    surface = parentSurface,\n"
            "    colorScheme = cs,\n"
            "    linkpointColors = lp,\n"
            "    look = look,\n"
            ")\n"
            "if (isListening && !look.usesWireframeChromePolicy) {\n"
            "    Box(modifier = Modifier.alpha(0.4f))\n"
            "}\n"
        )
        self.assertEqual(
            find_raw_brutalist_wireframe_gating_violations(synthetic_clean, "Clean.kt"),
            [],
        )
        self.assertEqual(
            find_unguarded_brutalist_ui_wash_violations(synthetic_clean, "Clean.kt"),
            [],
        )

    def test_filament_sun_shadow_far_tier_ceiling_wiring_contract(self) -> None:
        from check_kotlin_source_invariants import (
            find_filament_sun_shadow_far_tier_ceiling_violations,
        )

        env_rel = (
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererEnvironmentDelegate.kt"
        )
        scene_sync_rel = (
            "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncFrameUpdate.kt"
        )

        valid_sources = {
            env_rel: """
fun syncSunShadows() {
    syncSunShadows(host.viewportWidth, host.viewportHeight)
}
fun syncSunShadows(activeWidth: Int, activeHeight: Int) {
    val shadowFar = WorldRenderOptimization.resolveFilamentSunShadowFar(
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        deviceTier = deviceTier,
        budgetTier = budget.tier,
        batterySaverEnabled = effectiveBatterySaver,
        cameraFar = CAMERA_FAR,
    )
}
""",
            scene_sync_rel: """
private fun WorldRendererSceneSyncDelegate.collectSecondaryPassVisibilityVolumes(
    effectiveDrawDist: Float,
) {
    val sunShadowRange = WorldRenderOptimization.resolveFilamentSunShadowFar(
        drawDistanceMeters = effectiveDrawDist,
        deviceTier = deviceTier,
        budgetTier = currentBudget.tier,
        batterySaverEnabled = effectiveBatterySaver,
        cameraFar = CAMERA_FAR,
    )
}
""",
        }
        self.assertEqual(
            find_filament_sun_shadow_far_tier_ceiling_violations(valid_sources),
            [],
        )

        broken_sources = {
            env_rel: """
fun syncSunShadows(activeWidth: Int, activeHeight: Int) {
    val shadowFar = resolveSunShadowFar(
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        casterCeilingMeters = WorldRenderOptimization.SHADOW_MAX_CASTER_DISTANCE,
        cameraFar = CAMERA_FAR,
    )
}
""",
            scene_sync_rel: """
private fun WorldRendererSceneSyncDelegate.collectSecondaryPassVisibilityVolumes(
    effectiveDrawDist: Float,
) {
    val sunShadowRange = resolveSunShadowFar(
        drawDistanceMeters = effectiveDrawDist,
        casterCeilingMeters = WorldRenderOptimization.SHADOW_MAX_CASTER_DISTANCE,
        cameraFar = CAMERA_FAR,
    )
}
""",
        }
        violations = find_filament_sun_shadow_far_tier_ceiling_violations(broken_sources)
        self.assertEqual(len(violations), 4, violations)
        self.assertTrue(any(env_rel in v and "resolveFilamentSunShadowFar" in v for v in violations))
        self.assertTrue(any(env_rel in v and "resolveSunShadowFar" in v for v in violations))
        self.assertTrue(
            any(scene_sync_rel in v and "resolveFilamentSunShadowFar" in v for v in violations)
        )
        self.assertTrue(any(scene_sync_rel in v and "resolveSunShadowFar" in v for v in violations))

    def test_overlay_allowlist_parity_enforces_file_level_allowlist_and_stale_entries(self) -> None:
        from check_kotlin_source_invariants import find_overlay_allowlist_parity_violations

        app_ui = "app/src/main/kotlin/app/linkpoint/viewer/ui"
        wt_ui = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui"

        base_sources = {
            f"{app_ui}/qr/QrPairingSheet.kt": (
                "@Composable fun QrPairingSheet() {\n"
                "    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CONTENT_READER) {}\n"
                "}\n"
            ),
            f"{app_ui}/qr/ResidentPassSheet.kt": (
                "@Composable fun ResidentPassSheet() {\n"
                "    QrPairingSheet()\n"
                "}\n"
            ),
            f"{app_ui}/LegacyNoticeDialog.kt": (
                "@Composable fun LegacyNoticeDialog() {\n"
                "    LegacyNoticeContent(picker = { QrPairingSheet() })\n"
                "}\n"
            ),
            f"{app_ui}/ViewportHudOverlay.kt": "@Composable fun ViewportHudOverlay() {}\n",
            f"{wt_ui}/ScriptDebugConsoleSheet.kt": "@Composable fun ScriptDebugConsoleSheet() {}\n",
            f"{wt_ui}/LegacyWorldToolSheet.kt": "@Composable fun LegacyWorldToolSheet() {}\n",
        }
        base_catalog = {
            "androidOverlays": [
                {"id": "qr-pairing-sheet", "androidSource": "QrPairingSheet.kt"},
                {"id": "resident-pass-sheet", "androidSource": "ResidentPassSheet.kt"},
                {"id": "script-debug-console-sheet", "androidSource": "ScriptDebugConsoleSheet.kt"},
            ]
        }
        base_allowlist = {
            "viewportAndHudPrimitives": [
                {"androidSource": "ViewportHudOverlay.kt", "reason": "HUD overlay"},
            ],
            "legacyNonArchetypeOverlays": [
                {"androidSource": "LegacyNoticeDialog.kt", "reason": "Legacy dialog"},
            ],
            "legacyArchetypeExemptions": [
                {"androidSource": "ScriptDebugConsoleSheet.kt", "reason": "Pending migration"},
            ],
        }
        base_feature_allowlist = {
            "viewportAndHudPrimitives": [],
            "legacyNonArchetypeOverlays": [
                {
                    "androidSource": "LegacyWorldToolSheet.kt",
                    "repoPath": f"{wt_ui}/LegacyWorldToolSheet.kt",
                    "reason": "Pre-existing feature module overlay",
                }
            ],
        }

        with tempfile.TemporaryDirectory() as tmp:
            repo_root = Path(tmp)
            self.assertEqual(
                find_overlay_allowlist_parity_violations(
                    repo_root,
                    base_sources,
                    screen_catalog=base_catalog,
                    overlay_allowlist=base_allowlist,
                    feature_module_allowlist=base_feature_allowlist,
                ),
                [],
            )

            # 1. Un-allowlisted non-archetype overlays in app/ and feature-world-tools/ must fail.
            unallowlisted_sources = dict(base_sources)
            unallowlisted_sources[f"{app_ui}/SneakyNewSheet.kt"] = (
                "@Composable fun SneakyNewSheet() { ThemedDialog {} }\n"
            )
            unallowlisted_sources[f"{wt_ui}/SneakyFeatureDialog.kt"] = (
                "@Composable fun SneakyFeatureDialog() { ThemedDialog {} }\n"
            )
            unallowlisted_violations = find_overlay_allowlist_parity_violations(
                repo_root,
                unallowlisted_sources,
                screen_catalog=base_catalog,
                overlay_allowlist=base_allowlist,
                feature_module_allowlist=base_feature_allowlist,
            )
            self.assertTrue(
                any("SneakyNewSheet.kt" in v and "un-allowlisted" in v for v in unallowlisted_violations),
                unallowlisted_violations,
            )
            self.assertTrue(
                any("SneakyFeatureDialog.kt" in v and "un-allowlisted" in v for v in unallowlisted_violations),
                unallowlisted_violations,
            )

            # 2. Duplicate entry in both screen-catalog.json and android-overlay-allowlist.json must fail.
            dup_allowlist = {
                **base_allowlist,
                "legacyNonArchetypeOverlays": [
                    *base_allowlist["legacyNonArchetypeOverlays"],
                    {"androidSource": "ResidentPassSheet.kt", "reason": "Duplicate"},
                ],
            }
            dup_violations = find_overlay_allowlist_parity_violations(
                repo_root,
                base_sources,
                screen_catalog=base_catalog,
                overlay_allowlist=dup_allowlist,
                feature_module_allowlist=base_feature_allowlist,
            )
            self.assertTrue(
                any("ResidentPassSheet.kt" in v and "both" in v for v in dup_violations),
                dup_violations,
            )

            # 3. Missing allowlist file must fail.
            missing_allowlist = {
                **base_allowlist,
                "legacyNonArchetypeOverlays": [
                    *base_allowlist["legacyNonArchetypeOverlays"],
                    {"androidSource": "DeletedOverlayDialog.kt", "reason": "Missing"},
                ],
            }
            missing_violations = find_overlay_allowlist_parity_violations(
                repo_root,
                base_sources,
                screen_catalog=base_catalog,
                overlay_allowlist=missing_allowlist,
                feature_module_allowlist=base_feature_allowlist,
            )
            self.assertTrue(
                any("DeletedOverlayDialog.kt" in v and "not found" in v for v in missing_violations),
                missing_violations,
            )

            # 4. Stale legacyNonArchetypeOverlays and legacyArchetypeExemptions entries must fail.
            migrated_sources = dict(base_sources)
            migrated_sources[f"{app_ui}/LegacyNoticeDialog.kt"] = (
                "@Composable fun LegacyNoticeDialog() {\n"
                "    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CONTENT_READER) {}\n"
                "}\n"
            )
            migrated_sources[f"{wt_ui}/ScriptDebugConsoleSheet.kt"] = (
                "@Composable fun ScriptDebugConsoleSheet() {\n"
                "    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER) {}\n"
                "}\n"
            )
            stale_violations = find_overlay_allowlist_parity_violations(
                repo_root,
                migrated_sources,
                screen_catalog=base_catalog,
                overlay_allowlist=base_allowlist,
                feature_module_allowlist=base_feature_allowlist,
            )
            self.assertTrue(
                any("LegacyNoticeDialog.kt" in v and "stale legacyNonArchetypeOverlays" in v for v in stale_violations),
                stale_violations,
            )
            self.assertTrue(
                any(
                    "ScriptDebugConsoleSheet.kt" in v and "stale legacyArchetypeExemptions" in v
                    for v in stale_violations
                ),
                stale_violations,
            )

            # 5. migratedPendingUpstreamRemoval allows a migrated mirrored entry until upstream sync,
            #    but rejects unmigrated entries and stale entries once upstream removes them.
            ack_feature_allowlist = {
                **base_feature_allowlist,
                "migratedPendingUpstreamRemoval": [
                    {
                        "androidSource": "LegacyNoticeDialog.kt",
                        "repoPath": f"{app_ui}/LegacyNoticeDialog.kt",
                    },
                    {
                        "androidSource": "ScriptDebugConsoleSheet.kt",
                        "repoPath": f"{wt_ui}/ScriptDebugConsoleSheet.kt",
                    },
                ],
            }
            self.assertEqual(
                find_overlay_allowlist_parity_violations(
                    repo_root,
                    migrated_sources,
                    screen_catalog=base_catalog,
                    overlay_allowlist=base_allowlist,
                    feature_module_allowlist=ack_feature_allowlist,
                ),
                [],
            )
            unmigrated_ack_violations = find_overlay_allowlist_parity_violations(
                repo_root,
                base_sources,
                screen_catalog=base_catalog,
                overlay_allowlist=base_allowlist,
                feature_module_allowlist=ack_feature_allowlist,
            )
            self.assertTrue(
                any(
                    "LegacyNoticeDialog.kt" in v and "does not use AdaptiveSheetArchetype yet" in v
                    for v in unmigrated_ack_violations
                ),
                unmigrated_ack_violations,
            )
            upstream_synced_allowlist = {
                **base_allowlist,
                "legacyNonArchetypeOverlays": [],
            }
            stale_ack_violations = find_overlay_allowlist_parity_violations(
                repo_root,
                migrated_sources,
                screen_catalog=base_catalog,
                overlay_allowlist=upstream_synced_allowlist,
                feature_module_allowlist=ack_feature_allowlist,
            )
            self.assertTrue(
                any(
                    "LegacyNoticeDialog.kt" in v and "stale migratedPendingUpstreamRemoval" in v
                    for v in stale_ack_violations
                ),
                stale_ack_violations,
            )

    def test_rigid_adaptive_row_violations_flags_unwrapped_rows_and_allows_adaptive_primitives(
        self,
    ) -> None:
        from ui_semantic_token_invariants import find_rigid_adaptive_row_violations

        bad_source = """
package app.linkpoint.viewer.ui

@Composable
fun BadRows() {
    Row(modifier = Modifier.fillMaxWidth()) {
        ThemedTextField(value = "a", onValueChange = {}, modifier = Modifier.weight(1f))
        ThemedTextField(value = "b", onValueChange = {}, modifier = Modifier.weight(1f))
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        ThemedTextField(value = "a", onValueChange = {}, modifier = Modifier.weight(1f))
        ThemedButton(onClick = {}) { Text("Save") }
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        ThemedChip(label = "One", onClick = {}, modifier = Modifier.weight(1f))
        ThemedChip(label = "Two", onClick = {}, modifier = Modifier.weight(1f))
    }
}
"""
        violations = find_rigid_adaptive_row_violations(bad_source, "BadRows.kt")
        self.assertEqual(len(violations), 3, violations)
        self.assertTrue(any("AdaptiveTwoColumnFormRow" in v for v in violations))
        self.assertTrue(any("AdaptiveInputActionRow" in v for v in violations))
        self.assertTrue(any("AdaptiveActionButtonGroup" in v for v in violations))

        clean_source = """
package app.linkpoint.viewer.ui

@Composable
fun CleanRows(mode: Int) {
    AdaptiveTwoColumnFormRow(
        firstField = { mod -> ThemedTextField(value = "a", onValueChange = {}, modifier = mod) },
        secondField = { mod -> ThemedTextField(value = "b", onValueChange = {}, modifier = mod) },
    )
    AdaptiveInputActionRow(
        input = { mod -> ThemedTextField(value = "a", onValueChange = {}, modifier = mod) },
        action = { mod -> ThemedButton(onClick = {}, modifier = mod) { Text("Save") } },
    )
    AdaptiveActionButtonGroup { itemModifier ->
        ThemedChip(label = "One", onClick = {}, modifier = itemModifier)
        ThemedChip(label = "Two", onClick = {}, modifier = itemModifier)
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        when (mode) {
            0 -> ThemedChip(label = "Add", onClick = {}, modifier = Modifier.weight(1f))
            else -> ThemedChip(label = "Remove", onClick = {}, modifier = Modifier.weight(1f))
        }
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            ThemedTextField(value = "a", onValueChange = {})
            ThemedTextField(value = "b", onValueChange = {})
        }
    }
}
"""
        self.assertEqual(
            find_rigid_adaptive_row_violations(clean_source, "CleanRows.kt"),
            [],
        )

    def test_lcars_resolver_dp_scaling_coverage_rejects_omitted_and_unscaled_dp_tokens(self) -> None:
        from ui_semantic_token_invariants import (
            check_ui_semantic_token_invariants,
            default_ui_token_exemption_manifest,
            find_lcars_resolver_dp_scaling_coverage_violations,
        )

        models_source = (
            "package app.linkpoint.viewer.theme\n"
            "data class LcarsChromeTokens(\n"
            "    val elbowOuterRadius: Dp = 26.dp,\n"
            "    val dragHandleGap: Dp = 4.dp,\n"
            "    val progressCircularStrokeWidth: Dp = 4.dp,\n"
            "    val activeTabIndicatorHeight: Dp = 3.dp,\n"
            "    val hudChipInactiveAlpha: Float = 0.85f,\n"
            "    val labelLetterSpacing: TextUnit = 0.8.sp,\n"
            ")\n"
        )
        resolver_display = "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/LookLcarsTokenResolver.kt"

        valid_resolver = (
            "package app.linkpoint.viewer.theme\n"
            "internal fun resolveLcarsTokens(layout: LayoutPack): LcarsChromeTokens {\n"
            "    val density = LookResolver.densityTokensFor(layout)\n"
            "    val scale = 1.0f\n"
            "    return LcarsChromeTokens(\n"
            "        elbowOuterRadius = 26.dp * scale,\n"
            "        dragHandleGap = density.listSpacing * 0.5f,\n"
            "        progressCircularStrokeWidth = 4.dp * scale,\n"
            "        activeTabIndicatorHeight = 3.dp * scale,\n"
            "        labelLetterSpacing = 0.8.sp,\n"
            "    )\n"
            "}\n"
        )
        self.assertEqual(
            find_lcars_resolver_dp_scaling_coverage_violations(
                models_source, valid_resolver, resolver_display
            ),
            [],
        )

        broken_resolver = (
            "package app.linkpoint.viewer.theme\n"
            "internal fun resolveLcarsTokens(layout: LayoutPack): LcarsChromeTokens {\n"
            "    val density = LookResolver.densityTokensFor(layout)\n"
            "    val scale = 1.0f\n"
            "    return LcarsChromeTokens(\n"
            "        elbowOuterRadius = 26.dp * scale,\n"
            "        dragHandleGap = density.listSpacing * 0.5f,\n"
            "        activeTabIndicatorHeight = 3.dp,\n"
            "    )\n"
            "}\n"
        )
        violations = find_lcars_resolver_dp_scaling_coverage_violations(
            models_source, broken_resolver, resolver_display
        )
        self.assertEqual(len(violations), 2, violations)
        self.assertTrue(
            any("omits LcarsChromeTokens Dp token 'progressCircularStrokeWidth'" in v for v in violations),
            msg=f"Expected omitted Dp violation, got: {violations}",
        )
        self.assertTrue(
            any(
                f"{resolver_display}:8:" in v
                and "unscaled LcarsChromeTokens Dp token 'activeTabIndicatorHeight'" in v
                for v in violations
            ),
            msg=f"Expected unscaled Dp violation at line 8, got: {violations}",
        )

        # End-to-end check via check_ui_semantic_token_invariants.
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            theme_dir = tmp_root / "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme"
            theme_dir.mkdir(parents=True, exist_ok=True)
            (theme_dir / "LookTokenModels.kt").write_text(models_source, encoding="utf-8")
            (theme_dir / "LookLcarsTokenResolver.kt").write_text(broken_resolver, encoding="utf-8")

            e2e_violations = check_ui_semantic_token_invariants(
                tmp_root,
                {},
                default_ui_token_exemption_manifest(),
                strict_manifest_checks=False,
            )
            self.assertTrue(
                any("omits LcarsChromeTokens Dp token 'progressCircularStrokeWidth'" in v for v in e2e_violations),
                msg=f"Expected end-to-end omitted Dp violation, got: {e2e_violations}",
            )
            self.assertTrue(
                any("unscaled LcarsChromeTokens Dp token 'activeTabIndicatorHeight'" in v for v in e2e_violations),
                msg=f"Expected end-to-end unscaled Dp violation, got: {e2e_violations}",
            )

    def test_raw_ime_visibility_and_direct_remember_ime_visible_invariant(self) -> None:
        from check_kotlin_source_invariants import (
            IME_VISIBILITY_PRIMITIVE_REL_PATH,
            check_repo,
            find_raw_ime_visibility_violations,
        )

        # Positive violations: direct comparison, reversed comparison, local-var comparison,
        # and direct rememberImeVisible() calls across feature/app/ui modules.
        bad_direct = """
@Composable
fun Sample() {
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val imeActive = WindowInsets.ime.getBottom(LocalDensity.current) != 0
    val imeReversed = 0 < WindowInsets.ime.getBottom(LocalDensity.current)
    val imeViaHelper = rememberImeVisible()
}
"""
        hits = find_raw_ime_visibility_violations(
            bad_direct,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/Sample.kt",
        )
        self.assertEqual(len(hits), 4, hits)
        self.assertEqual(sum("rememberEffectiveImeVisible()" in h for h in hits), 4, hits)

        bad_local_var = """
@Composable
fun SearchHeader() {
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    val foldHeader = imeBottomPx > 0 || isCompactHeight
}
"""
        local_hits = find_raw_ime_visibility_violations(
            bad_local_var,
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/SearchHeader.kt",
        )
        self.assertEqual(len(local_hits), 1, local_hits)
        self.assertIn("imeBottomPx", local_hits[0])

        # Allowed: legitimate numeric pixel arithmetic (padding, hinge frames, snackbar clearance).
        legit_numeric = """
@Composable
fun LegitInsetMath(density: Density) {
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val imeBottomDp = with(density) { imeBottomPx.toDp() }
    val uncovered = (safeAreaChromeInsets().getBottom(density) - WindowInsets.ime.getBottom(density)).coerceAtLeast(0)
    val rawWindowImeBottomPx: Int = WindowInsets.ime.getBottom(LocalDensity.current)
    // WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val doc = "rememberImeVisible()"
    val imeVisible = rememberEffectiveImeVisible()
}
"""
        self.assertEqual(
            find_raw_ime_visibility_violations(
                legit_numeric,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/LegitInsetMath.kt",
            ),
            [],
        )

        # Allowed: SharedUiComponentPrimitives.kt defines rememberImeVisible() and rememberEffectiveImeVisible().
        self.assertEqual(
            find_raw_ime_visibility_violations(
                """
@Composable
fun rememberImeVisible(): Boolean {
    val density = LocalDensity.current
    return WindowInsets.isImeVisible || WindowInsets.ime.getBottom(density) > 0
}
@Composable
fun rememberEffectiveImeVisible(): Boolean {
    val localImeVisible = rememberImeVisible()
    return LocalHostImeVisible.current || localImeVisible
}
""",
                IME_VISIBILITY_PRIMITIVE_REL_PATH,
            ),
            [],
        )

        # End-to-end check_repo() verifies discovery across all production Kotlin roots
        # (including feature-inventory, feature-build-studio, feature-world-tools, viewer-host-ui).
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for rel, content in (
                (
                    "app/src/main/kotlin/app/linkpoint/viewer/ui/Ok.kt",
                    "package app.linkpoint.viewer.ui\nfun ok() = 1\n",
                ),
                (
                    "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/BadEditor.kt",
                    "package app.linkpoint.viewer.ui\nfun bad() { val x = rememberImeVisible() }\n",
                ),
                (
                    "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BadStudio.kt",
                    "package app.linkpoint.viewer.ui\nfun bad() { val x = WindowInsets.ime.getBottom(d) > 0 }\n",
                ),
                (
                    "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/BadOutbox.kt",
                    "package app.linkpoint.viewer.ui\nfun bad() { val px = WindowInsets.ime.getBottom(d); val b = px != 0 }\n",
                ),
                (
                    IME_VISIBILITY_PRIMITIVE_REL_PATH,
                    "package app.linkpoint.viewer.ui\nfun rememberImeVisible() = WindowInsets.ime.getBottom(d) > 0\n",
                ),
            ):
                p = root / rel
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_text(content, encoding="utf-8")

            repo_violations, _, _ = check_repo(root)
            ime_violations = [v for v in repo_violations if "rememberEffectiveImeVisible()" in v]
            self.assertEqual(len(ime_violations), 3, ime_violations)
            self.assertTrue(any("feature-inventory" in v for v in ime_violations))
            self.assertTrue(any("feature-build-studio" in v for v in ime_violations))
            self.assertTrue(any("feature-world-tools" in v for v in ime_violations))


if __name__ == "__main__":
    unittest.main()
