#!/usr/bin/env python3
"""CI guardrail enforcing static Kotlin production source invariants.

Runs fast static checks across app/src/main/kotlin/, wear/src/main/kotlin/,
world/src/main/kotlin/, viewer-contracts/src/main/kotlin/,
viewer-data/src/main/kotlin/, media-audio/src/main/kotlin/, and
viewer-host/src/main/kotlin/ (plus app and wear Kotlin test roots) that previously
lived as source-scraping unit tests under app/src/test/kotlin/:

  1. Raw androidx.compose.ui.window.Dialog imports and Dialog(...) calls under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ outside
     components/ThemedDialog.kt and components/AccessibleModalOverlayHost.kt.
  2. Raw Material IconButton(...) and DropdownMenuItem(...) calls under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ outside
     components/ThemedControls.kt.
  3. Nested performUiAudio(...) inside ThemedIconButton(...) without
     playInteractionSound = false under
     app/src/main/kotlin/app/linkpoint/viewer/ui/.
  4. Inverted fillMaxSize(...) or fillMaxWidth(...) before widthIn(max = ...)
     in Compose modifier chains under
     app/src/main/kotlin/app/linkpoint/viewer/ui/.
  5. References to Build.VERSION_CODES.O, O_MR1, P, or Q under
     app/src/main/kotlin/, world/src/main/kotlin/,
     viewer-contracts/src/main/kotlin/, viewer-data/src/main/kotlin/,
     media-audio/src/main/kotlin/, and viewer-host/src/main/kotlin/ (enforcing
     the Android 10 / minSdk >= 29 baseline).
  6. Direct localized enum .label/.shortLabel reads and hardcoded
     "${routine.name} Copy" suffixes under
     app/src/main/kotlin/app/linkpoint/viewer/ui/.
  7. Hardcoded fixed-dp RoundedCornerShape(<n>.dp) literals in UI screen files
     under app/src/main/kotlin/app/linkpoint/viewer/ui/ (excluding components/
     wrappers and SettingsThemeStyle.kt NavChrome preview branches).
  8. DialogProperties(...) calls under app/src/main/kotlin/ missing
     decorFitsSystemWindows = false (enforcing Android 15-17 edge-to-edge modals).
  9. Scaffold(...) calls under app/src/main/kotlin/ missing an explicit
     contentWindowInsets argument (preventing default systemBars-only insets
     from clipping display cutouts and desktop caption bars).
 10. Legacy .collectAsState(...) calls under main and test Kotlin roots
     (forbids all .collectAsState(...) calls without exemptions; use
     .collectAsStateWithLifecycle(...) instead).
 11. ThemedBottomSheet(...) calls under app/src/main/kotlin/ missing an
     explicit archetype argument (preventing unmapped full-width tablet bottom
     sheets).
 12. Non-AutoMirrored directional Material icons and non-Filled Material icon
     families (Default, Outlined, Rounded, Sharp, TwoTone) under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ (enforcing RTL mirroring and
     single-family consistency via LinkpointIcons).
 13. Raw Icons.* references under any configured UI Kotlin source root
     (including app/src/main/kotlin/app/linkpoint/viewer/ui/ and
     viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/): unconditionally
     forbidden (zero allowed; registry-mapped icons report their canonical
     LinkpointIcons.* replacement from icon-registry.v1.json).
 14. compose_stability.conf hygiene and non-Compose library coverage (:world,
     :viewer-contracts, :viewer-data, :media-audio, and :viewer-host): forbids
     package-level wildcards, forbids excluded mutable, Bitmap-backed, or
     array-backed classes, and requires every immutable :world,
     :viewer-contracts, :viewer-data, :media-audio, and :viewer-host
     data/sealed model referenced as a direct parameter in :app @Composable
     functions to be allowlisted (including `Type.*` for sealed types).
 15. Parameterless hudOverlaySurface() declarations or calls under
     app/src/main/kotlin/ (enforcing look-aware hudOverlaySurface(look) usage
     so Brutalist overlays stay opaque).
 16. WorldOverlaySheetHost.kt modal tool sheet scroll contract: every
     ActiveWorldTool branch embedded in the non-menu WorldModalToolSheet host
     must explicitly declare a vertical scroll strategy (ThemedToolPanel
     scrollableBody = true, verticalScroll(...), or a weighted LazyColumn).
 17. Filament delegate effectiveDrawDistanceMeters() wiring:
     WorldRendererParticleDelegate.kt, WorldRendererSceneSyncDelegate.kt, and
     WorldRendererEnvironmentDelegate.kt must pass effectiveDrawDistanceMeters()
     (directly or via a local binding) rather than raw drawDistanceMeters to
     particleStepCoordinator.step(), gizmoController.updateFrame(),
     predictivePreloadCoordinator.scheduleAsync()/run(), and
     FilamentRenderPolicy.resolveViewFog()/resolveAerialFog().
 18. CREATIVE_STUDIO ThemedBottomSheet(...) calls under app/src/main/kotlin/
     must either read LocalAdaptiveSheetSpec.current in their own content or appear on the explicit
     CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST (preventing single-column
     action pickers like ChangeThumbnailSheet from stretching to studio widths).
 19. Branded loading-state contracts: only the skin-aware shared controls may
     import/call the Material fallback; inventory, profile and recovery
     adoption remains wired to the localized, accessible loading states.
 20. Direct LocalConfiguration.current.screenWidthDp / screenHeightDp reads
     under app/src/main/kotlin/app/linkpoint/viewer/ui/ (enforcing
     currentLinkpointWindowClass() / LocalWindowInfo / BoxWithConstraints).
 21. Promoted zero-allowlist UI semantic token invariants (47 zero-allowlist
     rules plus mid-alpha container and sub-floor HUD surface fill checks)
     backed by the shared exemption manifest at
     tools/ci/ui_token_exemption_manifest.json.
 22. Duplicate Kotlin relative source paths between :app
     (app/src/main/kotlin/) and library modules in
     NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS (preventing stale :app copies
     left behind after module extractions from colliding during DEX packaging).
 23. Obsolete Compose @OptIn annotations across production and test Kotlin
     roots: rejects any @OptIn referencing stabilized ExperimentalLayoutApi,
     flags @OptIn(ExperimentalTextApi::class) when the file references no
     known experimental Text API symbols, and flags
     @OptIn(ExperimentalMaterial3Api::class) when the file references no known
     experimental Material 3 symbols.
 24. Unguarded Compose FocusRequester.requestFocus(), restoreFocusedChild(),
     and saveFocusedChild() calls across production Kotlin roots outside
     AccessibleFocusAndTextField.kt and explicit runCatching/try guards
     (Android View.requestFocus() and audio focus calls remain exempt).
 25. Direct classifyLinkpointWindowClass(...) calls inside World HUD overlay
     host files (app/src/main/kotlin/app/linkpoint/viewer/ui/World*.kt) outside
     WORLD_HUD_OVERLAY_WINDOW_CLASS_ALLOWLIST (enforcing window-level
     currentLinkpointWindowClass() instead of classifying BoxWithConstraints
     pane bounds).
 26. Unconfigured search, filter, and find ThemedTextField inputs across UI
     roots (app, feature-settings, feature-inventory, feature-social, feature-world-tools, feature-build-studio, viewer-ui-components):
     editable single-line search/filter/find inputs must use
     ThemedSearchTextField or explicitly configure ImeAction.Search and
     KeyboardActions.
 27. Production @Composable declarations outside ui_kotlin_source_roots:
     every production Kotlin file declaring @Composable outside the
     audited UI source roots (including Wear OS) must be listed in
     non_ui_root_composable_allowlist in
     tools/ci/ui_token_exemption_manifest.json, with stale-entry rejection.
 28. Robolectric Compose layout, bounds, TextLayoutResult, and fontScale test
     suites across TEST_KOTLIN_REL_PATHS: every @RunWith(RobolectricTestRunner::class)
     class referencing LayoutInvariantChecker/assertLayoutInvariants/Compact320dpLayoutInvariants,
     or every Compose Robolectric suite asserting layout bounds/geometry, inspecting
     TextLayoutResult/visual overflow, or configuring fontScale, must declare
     class-level @GraphicsMode(GraphicsMode.Mode.NATIVE) and must not override
     @GraphicsMode to LEGACY unless listed in the file-path-only legacy allowlist
     at tools/ci/robolectric_native_graphics_allowlist.txt (zero numeric count
     ceilings; stale allowlist entries fail CI).
 29. Untyped system chat string literals under core/src/main/kotlin/:
     rejects system("..."), onSystemMessage("..."), and logSystem("...") calls
     so all :core system chat emissions use typed SystemChatReason values.
 30. Modal and frosted backdrop boundary-reset parity across configured UI Kotlin
     source roots:
     (a) every CompositionLocalProvider(...) that resets LocalFrostedBackdropHost
         provides false must also reset LocalAeroGlossHost provides false and
         LocalFrostedCompositeEnvelope provides emptyList();
     (b) every CompositionLocalProvider(...) that sets LocalInsideModalWindow
         provides true must either reset all three backdrop locals or wrap its
         body in ProvideStandaloneModalSurfaceScope.
 31. Filament sun shadowFar tier-ceiling wiring:
     WorldRendererEnvironmentDelegate.syncSunShadows and
     WorldRendererSceneSyncFrameUpdate.collectSecondaryPassVisibilityVolumes
     must resolve sun shadowFar via WorldRenderOptimization.resolveFilamentSunShadowFar
     instead of calling resolveSunShadowFar with hardcoded SHADOW_MAX_CASTER_DISTANCE.
 32. Effective IME visibility detection across all discovered production Kotlin
     roots: forbids boolean WindowInsets.ime.getBottom(...) visibility checks
     (e.g. > 0, != 0, == 0, >= 1, <= 0, < 1 directly or via a local binding)
     and direct rememberImeVisible() calls outside
     viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/SharedUiComponentPrimitives.kt
     (use rememberEffectiveImeVisible() instead so floating keyboards and
     LocalHostImeVisible propagation work consistently).
"""

from __future__ import annotations

import argparse
from collections.abc import Collection, Mapping
import json
import re
import sys
from pathlib import Path

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    COMPOSABLE_FUN_HEADER_RE as _COMPOSABLE_FUN_HEADER_RE,
    KOTLIN_TOKEN_RE,
    PACKAGE_DECL_RE as _PACKAGE_DECL_RE,
    extract_class_body_after as _extract_class_body_after,
    find_top_level_colon as _find_top_level_colon,
    is_package_level_wildcard,
    COMPOSE_STABILITY_CONF_DIR_REL_PATH,
    discover_compose_stability_config_files,
    load_compose_stability_config,
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_braces as _skip_balanced_braces,
    skip_balanced_parens as _skip_balanced_parens,
    split_top_level_commas as _split_top_level_commas,
    strip_class_body_noise,
    strip_top_level_default_value as _strip_top_level_default_value,
)
from kotlin_source_roots import discover_production_kotlin_roots  # noqa: E402
from ui_semantic_token_invariants import (  # noqa: E402
    THEME_KOTLIN_REL_PATHS,
    UI_KOTLIN_REL_PATHS,
    UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH,
    UiTokenExemptionManifest,
    check_ui_semantic_token_invariants,
    collect_lcars_branch_lines,
    default_ui_token_exemption_manifest,
    find_bounded_max_lines_text_without_ellipsis_violations,
    find_corner_large_clamp_and_percent_shape_violations,
    find_density_adoption_violations,
    find_docked_sheet_or_canonical_shell_rounded_corner_shape_violations,
    find_excessive_font_weight_violations,
    find_fixed_chunked_two_grid_violations,
    find_fixed_height_modifier_violations,
    find_fixed_size_text_container_violations,
    find_function_circle_shape_violations,
    find_hardcoded_color_violations,
    find_hardcoded_font_size_violations,
    find_hardcoded_monospace_violations,
    find_lcars_branch_violations,
    find_lcars_isolation_import_violations,
    find_literal_spaced_by_violations,
    find_live_hud_container_alpha_violations,
    find_look_resolver_raw_color_black_violations,
    find_low_alpha_outline_variant_border_violations,
    find_low_alpha_semantic_border_violations,
    find_mid_alpha_container_fill_violations,
    find_module_lcars_reference_violations,
    find_non_exhaustive_nav_chrome_when_violations,
    find_non_zero_literal_elevation_assignment_violations,
    find_non_zero_shadow_elevation_literal_violations,
    find_non_zero_tonal_elevation_literal_violations,
    find_raw_border_stroke_violations,
    find_raw_clickable_safe_list_item_violations,
    find_raw_clickable_themed_surface_or_card_violations,
    find_raw_divider_violations,
    find_raw_dropdown_menu_violations,
    find_raw_font_scale_violations,
    find_raw_material3_control_violations,
    find_raw_modifier_border_violations,
    find_raw_safe_area_inset_and_redundant_sheet_inset_violations,
    find_raw_snackbar_host_violations,
    find_raw_surface_violations,
    find_root_panel_surface_override_violations,
    find_shared_component_missing_themed_interactive_state_violations,
    find_sub_floor_hud_surface_fill_violations,
    find_themed_button_material_small_shape_violations,
    find_themed_button_on_container_low_alpha_text_violations,
    find_themed_button_or_surface_circle_shape_violations,
    find_unclamped_pipboy_low_alpha_strokes,
    find_unconditional_rounded_corner_shape_dp_violations,
    find_unexempted_circle_shape_violations,
    find_unshaped_modal_violations,
    find_unthemed_audio_interactive_violations,
    find_unweighted_max_height_scrollable_in_non_scrollable_modal_violations,
    find_viewport_overlay_violations,
    find_zero_content_padding_violations,
    is_live_hud_overlay_file,
    load_ui_token_exemption_manifest,
    strip_kotlin_comments_preserving_strings,
)

MAIN_KOTLIN_REL_PATH = Path("app/src/main/kotlin")
WEAR_MAIN_KOTLIN_REL_PATH = Path("wear/src/main/kotlin")
TEST_KOTLIN_REL_PATH = Path("app/src/test/kotlin")
ANDROID_TEST_KOTLIN_REL_PATH = Path("app/src/androidTest/kotlin")
WEAR_TEST_KOTLIN_REL_PATH = Path("wear/src/test/kotlin")
TEST_KOTLIN_REL_PATHS = (
    TEST_KOTLIN_REL_PATH,
    ANDROID_TEST_KOTLIN_REL_PATH,
    WEAR_TEST_KOTLIN_REL_PATH,
    Path("world/src/test/kotlin"),
    Path("viewer-contracts/src/test/kotlin"),
    Path("viewer-data/src/test/kotlin"),
    Path("media-audio/src/test/kotlin"),
    Path("viewer-host/src/test/kotlin"),
    Path("viewer-theme/src/test/kotlin"),
    Path("viewer-ui-state/src/test/kotlin"),
    Path("viewer-ui-components/src/test/kotlin"),
    Path("viewer-host-ui/src/test/kotlin"),
    Path("feature-build-studio/src/test/kotlin"),
    Path("feature-settings/src/test/kotlin"),
    Path("feature-inventory/src/test/kotlin"),
    Path("feature-social/src/test/kotlin"),
    Path("feature-world-tools/src/test/kotlin"),
)
APP_TEST_KOTLIN_REL_PATHS = TEST_KOTLIN_REL_PATHS
WORLD_MAIN_KOTLIN_REL_PATH = Path("world/src/main/kotlin")
VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH = Path("viewer-contracts/src/main/kotlin")
VIEWER_DATA_MAIN_KOTLIN_REL_PATH = Path("viewer-data/src/main/kotlin")
MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH = Path("media-audio/src/main/kotlin")
VIEWER_HOST_MAIN_KOTLIN_REL_PATH = Path("viewer-host/src/main/kotlin")
VIEWER_THEME_MAIN_KOTLIN_REL_PATH = Path("viewer-theme/src/main/kotlin")
VIEWER_UI_STATE_MAIN_KOTLIN_REL_PATH = Path("viewer-ui-state/src/main/kotlin")
VIEWER_UI_COMPONENTS_MAIN_KOTLIN_REL_PATH = Path("viewer-ui-components/src/main/kotlin")
VIEWER_HOST_UI_MAIN_KOTLIN_REL_PATH = Path("viewer-host-ui/src/main/kotlin")
FEATURE_BUILD_STUDIO_MAIN_KOTLIN_REL_PATH = Path("feature-build-studio/src/main/kotlin")
FEATURE_SETTINGS_MAIN_KOTLIN_REL_PATH = Path("feature-settings/src/main/kotlin")
FEATURE_INVENTORY_MAIN_KOTLIN_REL_PATH = Path("feature-inventory/src/main/kotlin")
FEATURE_SOCIAL_MAIN_KOTLIN_REL_PATH = Path("feature-social/src/main/kotlin")
FEATURE_WORLD_TOOLS_MAIN_KOTLIN_REL_PATH = Path("feature-world-tools/src/main/kotlin")
COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS = (
    VIEWER_UI_COMPONENTS_MAIN_KOTLIN_REL_PATH,
    VIEWER_HOST_UI_MAIN_KOTLIN_REL_PATH,
    FEATURE_BUILD_STUDIO_MAIN_KOTLIN_REL_PATH,
    FEATURE_SETTINGS_MAIN_KOTLIN_REL_PATH,
    FEATURE_INVENTORY_MAIN_KOTLIN_REL_PATH,
    FEATURE_SOCIAL_MAIN_KOTLIN_REL_PATH,
    FEATURE_WORLD_TOOLS_MAIN_KOTLIN_REL_PATH,
)
NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS = (
    WORLD_MAIN_KOTLIN_REL_PATH,
    VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH,
    VIEWER_DATA_MAIN_KOTLIN_REL_PATH,
    MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH,
    VIEWER_HOST_MAIN_KOTLIN_REL_PATH,
    VIEWER_THEME_MAIN_KOTLIN_REL_PATH,
    VIEWER_UI_STATE_MAIN_KOTLIN_REL_PATH,
)
MAIN_KOTLIN_REL_PATHS = (
    MAIN_KOTLIN_REL_PATH,
    WEAR_MAIN_KOTLIN_REL_PATH,
    *NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS,
    *COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS,
)
STABILITY_MODULE_MAIN_KOTLIN_REL_PATHS = (
    (":world", WORLD_MAIN_KOTLIN_REL_PATH),
    (":viewer-contracts", VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH),
    (":viewer-data", VIEWER_DATA_MAIN_KOTLIN_REL_PATH),
    (":media-audio", MEDIA_AUDIO_MAIN_KOTLIN_REL_PATH),
    (":viewer-host", VIEWER_HOST_MAIN_KOTLIN_REL_PATH),
    (":viewer-theme", VIEWER_THEME_MAIN_KOTLIN_REL_PATH),
    (":viewer-ui-state", VIEWER_UI_STATE_MAIN_KOTLIN_REL_PATH),
)
UI_KOTLIN_REL_PATH = Path("app/src/main/kotlin/app/linkpoint/viewer/ui")
VIEWER_THEME_UI_KOTLIN_REL_PATH = Path("viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui")
_UI_MODULE_SUBPATH = Path("src/main/kotlin/app/linkpoint/viewer/ui")
ROBOLECTRIC_NATIVE_GRAPHICS_ALLOWLIST_REL_PATH = Path(
    "tools/ci/robolectric_native_graphics_allowlist.txt"
)
ICON_REGISTRY_REL_PATH = Path("app/src/main/design-tokens/icon-registry.v1.json")
SCREEN_CATALOG_REL_PATH = Path("app/src/test/resources/screen-catalog.json")
OVERLAY_ALLOWLIST_REL_PATH = Path("app/src/test/resources/android-overlay-allowlist.json")
FEATURE_MODULE_OVERLAY_ALLOWLIST_REL_PATH = Path(
    "tools/ci/feature_module_overlay_allowlist.json"
)
COMPOSE_STABILITY_CONF_REL_PATH = COMPOSE_STABILITY_CONF_DIR_REL_PATH

_ICON_REGISTRY_ROLE_OBJECT_NAMES: dict[str, str] = {
    "action": "Action",
    "avatar": "Avatar",
    "communication": "Comms",
    "inventory": "Inventory",
    "layout": "Layout",
    "media": "Media",
    "navigation": "Nav",
    "status": "Status",
    "system": "System",
    "world": "World",
}

EXCLUDED_STABILITY_MUTABLE_CLASSES = frozenset(
    {
        "app.linkpoint.core.model.AbuseReportRequest",
        "app.linkpoint.core.model.InventoryState",
        "app.linkpoint.core.model.ParcelOverlayGrid",
        "app.linkpoint.core.model.RegionInfo",
        "app.linkpoint.core.model.TerrainInfo",
        "app.linkpoint.viewer.data.DecodedMapTile",
        "app.linkpoint.viewer.data.OutfitAppearanceSnapshot",
        "app.linkpoint.viewer.data.SafDocumentReadResult",
        "app.linkpoint.viewer.data.SnapshotAttachment",
        "app.linkpoint.viewer.world.ContactSheetTile",
        "app.linkpoint.viewer.world.ReplayMicroVideoClip",
    }
)

ALLOWED_RAW_DIALOG_FILES = frozenset(
    {
        "components/ThemedDialog.kt",
        "components/AccessibleModalOverlayHost.kt",
    }
)
ALLOWED_RAW_CONTROLS_FILES = frozenset(
    {
        "components/ThemedControls.kt",
        "components/ThemedDialogsAndMenus.kt",
    }
)

_RAW_DIALOG_IMPORT_RE = re.compile(r"^\s*import\s+androidx\.compose\.ui\.window\.Dialog\b")
_RAW_DIALOG_CALL_RE = re.compile(r"\bDialog\s*\(")

_RAW_ICON_BUTTON_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])IconButton\s*\(")
_RAW_DROPDOWN_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])DropdownMenuItem\s*\(")

_THEMED_ICON_BUTTON_CALL_RE = re.compile(r"\bThemedIconButton\s*\(")
_FUN_DECL_RE = re.compile(r"\bfun\s+$")
_PERFORM_UI_AUDIO_RE = re.compile(r"\bperformUiAudio\s*\(")
_OPT_OUT_RE = re.compile(r"\bplayInteractionSound\s*=\s*false\b")

_FILL_START_RE = re.compile(r"\b(?:fillMaxSize|fillMaxWidth)\s*\(")
_WIDTH_IN_CALL_RE = re.compile(r"\bwidthIn\s*\(")
_WIDTH_IN_OR_THEN_START_RE = re.compile(r"\b(?:widthIn|then)\s*\(")
_FILL_MAX_WIDTH_CALL_RE = re.compile(r"\bfillMaxWidth\s*\(")
_FULL_WIDTH_ONE_ARG_RE = re.compile(r"(?:fraction\s*=\s*)?1(?:\.0+)?[fF]")
_MAX_ARG_RE = re.compile(r"\bmax\s*=")
_LOCAL_CONFIG_SCREEN_DIM_RE = re.compile(
    r"\bLocalConfiguration\.current\.screen(?:Width|Height)Dp\b"
)

_FORBIDDEN_ANDROID10_VERSION_CODES_RE = re.compile(
    r"\bBuild\.VERSION_CODES\.(?:O(?:_MR1)?|P|Q)\b"
)

_RAW_MATERIAL_ICON_REF_RE = re.compile(
    r"\bIcons(?:\.(AutoMirrored))?\.(Default|Filled|Outlined|Rounded|Sharp|TwoTone)\.([A-Za-z0-9_]+)\b"
)
_NON_FILLED_ICON_IMPORT_RE = re.compile(
    r"^\s*import\s+androidx\.compose\.material\.icons\.(?:automirrored\.)?"
    r"(?:outlined|rounded|sharp|twotone)\.[A-Za-z0-9_]+\b"
)
# Directional Material icons that have AutoMirrored equivalents and must mirror in RTL layouts.
# Spatial LTR-locked strafe arrows (KeyboardDoubleArrowLeft/Right) and symmetric SwapHoriz are
# intentionally excluded so spatial movement pads preserve LayoutDirection.Ltr semantics.
_FORBIDDEN_NON_AUTOMIRRORED_DIRECTIONAL_ICONS = frozenset(
    {
        "ArrowBack",
        "ArrowForward",
        "Backspace",
        "ChevronLeft",
        "ChevronRight",
        "DriveFileMove",
        "ExitToApp",
        "FirstPage",
        "FormatAlignLeft",
        "FormatAlignRight",
        "FormatIndentDecrease",
        "FormatIndentIncrease",
        "FormatListBulleted",
        "KeyboardArrowLeft",
        "KeyboardArrowRight",
        "LastPage",
        "List",
        "Login",
        "Logout",
        "MenuOpen",
        "NavigateBefore",
        "NavigateNext",
        "OpenInNew",
        "Redo",
        "Reply",
        "ReplyAll",
        "Send",
        "Undo",
        "VolumeDown",
        "VolumeMute",
        "VolumeOff",
        "VolumeUp",
    }
)

_LOCALIZED_ENUM_NAMES = (
    "AbuseReportCategory",
    "AoSlot",
    "AssetBlacklistType",
    "BugReportSeverity",
    "BugReportStatus",
    "CacheBucket",
    "CameraMode",
    "CameraSnapPreset",
    "GridSearchLandType",
    "GridSearchPlaceCategory",
    "GridSearchSortOrder",
    "GridSearchTab",
    "MaturityRating",
    "McpAccessScope",
    "McpAuditDecision",
    "McpPermissionProfile",
    "McpToolCategory",
    "McpToolPermission",
    "MeshAnomalyType",
    "MeshAssetSourceKind",
    "MuteType",
    "PhotoLookFilter",
    "PoseBoneGroup",
    "PresenceStatus",
    "PrimPreset",
    "StudioBackdropMode",
    "StudioLightPlacement",
    "TerraformAction",
    "ToneMapperCurve",
    "WearableCategory",
    "WearableType",
    "WeatherPreset",
    "MovementControlStyle",
    "JoystickHorizontalMode",
    "ThumbstickPlacement",
    "DoubleTapLandAction",
    "ActionCategory",
    "WorldAction",
    "LeftStickMode",
    "GamepadPreset",
    "CornerProfile",
    "DensityProfile",
    "MotionProfile",
    "ShadowPolicy",
    "PaletteFamily",
    "AreaSearchBulkAction",
    "LayerManagerCategory",
    "BuildStudioTab",
    "LegacyMappingOption",
    "LegacyShininessOption",
    "LegacyBumpinessOption",
    "GridSplashTab",
    "InventoryViewMode",
    "RecentTimeWindow",
    "InventoryAssetFilter",
    "NotificationFilterTab",
    "PhototoolsTab",
    "ClassifiedCategory",
    "LocalChatRange",
    "TouchCockpitTab",
    "UiAudioProfile",
    "VSyncMode",
    "FrameRateCap",
    "GraphicsPreset",
    "SnapshotFormat",
    "SnapshotResolution",
    "SnapshotFramingMode",
    "VideoResolution",
    "FilamentBackendApi",
    "AntiAliasingMode",
    "SsaoQuality",
)

_DIRECT_ENUM_LABEL_RE = re.compile(
    r"\b(?:" + "|".join(_LOCALIZED_ENUM_NAMES) + r")\.[A-Z0-9_]+\.(?:label|shortLabel)\b"
)
_RAW_ROUTINE_COPY_RE = re.compile(r"\$\{routine\.name\}\s+Copy")

_FIXED_DP_ROUNDED_CORNER_SHAPE_RE = re.compile(
    r"(?<![A-Za-z0-9_.])RoundedCornerShape\s*\([^)]*\b\d+(?:\.\d+)?\.dp\b[^)]*\)"
)

_DECL_PREFIX_RE = re.compile(r"\b(?:fun|class)\s+$")
_DIALOG_PROPERTIES_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])DialogProperties\s*\(")
_DECOR_FITS_SYSTEM_WINDOWS_FALSE_RE = re.compile(r"\bdecorFitsSystemWindows\s*=\s*false\b")

_SCAFFOLD_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])Scaffold\s*\(")
_CONTENT_WINDOW_INSETS_ARG_RE = re.compile(r"\bcontentWindowInsets\s*=")

_COLLECT_AS_STATE_CALL_RE = re.compile(r"\.\s*collectAsState\s*\(")

_THEMED_BOTTOM_SHEET_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])ThemedBottomSheet\s*\(")
_ARCHETYPE_ARG_RE = re.compile(r"\barchetype\s*=\s*([^,]+)")
_DEFAULT_ARCHETYPE_VALUE_RE = re.compile(
    r"(?:\bAdaptiveSheetArchetype\s*\.\s*DEFAULT\b|\bDEFAULT\b)"
)
_CREATIVE_STUDIO_ARCHETYPE_VALUE_RE = re.compile(
    r"(?:\bAdaptiveSheetArchetype\s*\.\s*CREATIVE_STUDIO\b|\bCREATIVE_STUDIO\b)"
)
_WORLD_HUD_DRAWER_REF_RE = re.compile(r"\bWORLD_HUD_DRAWER\b")
_LOCAL_ADAPTIVE_SHEET_SPEC_READ_RE = re.compile(r"\bLocalAdaptiveSheetSpec\s*\.\s*current\b")

# Explicit allowlist of production files permitted to reference AdaptiveSheetArchetype.WORLD_HUD_DRAWER:
# the archetype definition/resolver, verified World-only HUD drawer sheets, and live 3D World callers
# of dual-context sheets. Strictly 2D or global screens must use CONTENT_READER or CREATIVE_STUDIO.
WORLD_HUD_DRAWER_ALLOWED_FILES: frozenset[str] = frozenset(
    {
        "app/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedBottomSheetSpec.kt",
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedBottomSheetSpec.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/CommandPaletteSheet.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/InspectAvatarAttachmentsSheet.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InspectAvatarAttachmentsSheet.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/LocalMeshManagerSheet.kt",
        "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/LocalMeshManagerSheet.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/SpatialPinSheets.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/SpatialPinSheets.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt",
        "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldHudBottomControlsOverlay.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldMapLegendSheet.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldMapLegendSheet.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldMapSearchAndControls.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldMapSearchAndControls.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldOverlaySheetHost.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldToolsMenuSheet.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldToolsMenuSheet.kt",
        "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldWornHudSheets.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldWornHudSheets.kt",
    }
)

# Explicit allowlist of wide CREATIVE_STUDIO sheets that do not yet read
# LocalAdaptiveSheetSpec.current directly (e.g. wide studio workspaces/rosters/tables).
# Single-column pickers and readers (such as ChangeThumbnailSheet) must use CONTENT_READER
# or WORLD_HUD_DRAWER instead of being added here.
CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST: frozenset[str] = frozenset()

_CLASSIFY_WINDOW_CLASS_CALL_RE = re.compile(r"\bclassifyLinkpointWindowClass\s*\(")

# Explicit file-level allowlist of World HUD overlay host files permitted to call
# classifyLinkpointWindowClass(...) directly. World HUD overlay hosts must read the
# authoritative window-level class via currentLinkpointWindowClass() instead of
# classifying BoxWithConstraints pane bounds.
WORLD_HUD_OVERLAY_WINDOW_CLASS_ALLOWLIST: frozenset[str] = frozenset()

_IMPORT_DECL_RE = re.compile(
    r"^\s*import\s+([A-Za-z_][A-Za-z0-9_.]*(?:\.\*)?)(?:\s+as\s+([A-Za-z_][A-Za-z0-9_]*))?",
    re.MULTILINE,
)
_WORLD_PUBLIC_DATA_CLASS_RE = re.compile(
    r"^(?:public\s+)?data\s+class\s+([A-Z][A-Za-z0-9_]*)\s*(?:<[^>]+>)?\s*\(",
    re.MULTILINE,
)
_PUBLIC_SEALED_TYPE_RE = re.compile(
    r"^(?:public\s+)?sealed\s+(?:class|interface)\s+([A-Z][A-Za-z0-9_]*)\b",
    re.MULTILINE,
)
_WORLD_CLASS_DECL_RE = re.compile(
    r"^(?:public\s+)?(?:(?:open|abstract|final)\s+)?class\s+([A-Z][A-Za-z0-9_]*)\b",
    re.MULTILINE,
)
_MUTABLE_OR_ARRAY_MEMBER_RE = re.compile(
    r"\b(?:"
    r"var\s+"
    r"|ByteArray|ShortArray|IntArray|LongArray|FloatArray|DoubleArray|BooleanArray|CharArray"
    r"|Array\s*<"
    r"|MutableList|MutableSet|MutableMap|MutableCollection"
    r"|ArrayList|HashMap|HashSet|LinkedHashMap|LinkedHashSet|ConcurrentHashMap"
    r"|ByteBuffer|FloatBuffer|IntBuffer"
    r"|AtomicBoolean|AtomicInteger|AtomicLong|AtomicReference"
    r"|MutableStateFlow|MutableSharedFlow"
    r")\b"
)
_TYPE_IDENT_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\b")
_FQN_TYPE_RE = re.compile(r"\b([a-z][A-Za-z0-9_]*(?:\.[a-z][A-Za-z0-9_]*)*\.[A-Z][A-Za-z0-9_]*)\b")

def mask_kotlin_strings_and_comments(source: str) -> str:
    """Replace comments and string/char literals with spaces while preserving line numbers and indices."""
    return mask_kotlin_strings_and_comments_fast(source)


def find_raw_compose_dialog_violations(source: str, rel_path: str) -> list[str]:
    """Find raw androidx.compose.ui.window.Dialog imports or Dialog(...) calls in a UI file."""
    if rel_path in ALLOWED_RAW_DIALOG_FILES:
        return []
    masked = mask_kotlin_strings_and_comments(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, masked_line in enumerate(masked_lines):
        if _RAW_DIALOG_IMPORT_RE.search(masked_line) or _RAW_DIALOG_CALL_RE.search(masked_line):
            trimmed = raw_lines[idx].strip() if idx < len(raw_lines) else masked_line.strip()
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{idx + 1}: "
                f"raw Compose Dialog must route through ThemedModalDialog: {trimmed}"
            )
    return violations


def find_raw_icon_button_or_dropdown_violations(source: str, rel_path: str) -> list[str]:
    """Find raw Material IconButton(...) or DropdownMenuItem(...) calls in a UI file."""
    if rel_path in ALLOWED_RAW_CONTROLS_FILES:
        return []
    masked = mask_kotlin_strings_and_comments(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, masked_line in enumerate(masked_lines):
        if _RAW_ICON_BUTTON_CALL_RE.search(masked_line) or _RAW_DROPDOWN_CALL_RE.search(
            masked_line
        ):
            trimmed = raw_lines[idx].strip() if idx < len(raw_lines) else masked_line.strip()
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{idx + 1}: "
                f"raw IconButton/DropdownMenuItem must route through ThemedIconButton/ThemedDropdownMenuItem: {trimmed}"
            )
    return violations


def find_nested_perform_ui_audio_violations(source: str, rel_path: str) -> list[str]:
    """Find ThemedIconButton(...) calls nesting performUiAudio(...) without playInteractionSound = false."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _THEMED_ICON_BUTTON_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _FUN_DECL_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        if call_end < 0:
            call_end = n
        call_masked = masked[match.start() : call_end]
        if (
            _PERFORM_UI_AUDIO_RE.search(call_masked) is not None
            and _OPT_OUT_RE.search(call_masked) is None
        ):
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
                f"nests performUiAudio inside ThemedIconButton without playInteractionSound = false"
            )

    return violations


def _contains_width_in_max(masked_expr: str) -> bool:
    """Return True if masked_expr contains a widthIn(...) call with a max = ... argument."""
    for width_match in _WIDTH_IN_CALL_RE.finditer(masked_expr):
        open_paren = width_match.end() - 1
        call_end = _skip_balanced_parens(masked_expr, open_paren)
        args = (
            masked_expr[open_paren + 1 :]
            if call_end < 0
            else masked_expr[open_paren + 1 : call_end - 1]
        )
        if _MAX_ARG_RE.search(args) is not None:
            return True
    return False


def find_inverted_fill_max_before_width_in(source: str) -> list[tuple[int, str]]:
    """Find Compose modifier chains placing fillMaxSize()/fillMaxWidth() before widthIn(max = ...)."""
    masked = mask_kotlin_strings_and_comments(source)
    results: list[tuple[int, str]] = []
    n = len(masked)

    for match in _FILL_START_RE.finditer(masked):
        open_paren_idx = match.end() - 1
        pos = _skip_balanced_parens(masked, open_paren_idx)
        while 0 <= pos < n:
            while pos < n and masked[pos].isspace():
                pos += 1
            if pos >= n or masked[pos] != ".":
                break
            pos += 1
            while pos < n and masked[pos].isspace():
                pos += 1
            name_start = pos
            while pos < n and (masked[pos].isalnum() or masked[pos] == "_"):
                pos += 1
            call_name = masked[name_start:pos]
            if not call_name:
                break
            while pos < n and masked[pos].isspace():
                pos += 1
            if pos >= n or masked[pos] != "(":
                break
            call_end = _skip_balanced_parens(masked, pos)
            if call_end < 0:
                break
            if call_name == "widthIn":
                args = masked[pos + 1 : call_end - 1]
                if _MAX_ARG_RE.search(args) is not None:
                    line = source.count("\n", 0, match.start()) + 1
                    snippet = re.sub(r"\s+", " ", source[match.start() : call_end])
                    results.append((line, snippet))
                    break
            elif call_name == "then":
                args = masked[pos + 1 : call_end - 1]
                if _contains_width_in_max(args):
                    line = source.count("\n", 0, match.start()) + 1
                    snippet = re.sub(r"\s+", " ", source[match.start() : call_end])
                    results.append((line, snippet))
                    break
            pos = call_end

    return results


def _is_fractional_fill_max_width_args(masked_args: str) -> bool:
    """Return True if fillMaxWidth(...) specifies a non-1f fraction argument."""
    stripped = masked_args.strip()
    if not stripped:
        return False
    return _FULL_WIDTH_ONE_ARG_RE.fullmatch(stripped) is None


def _contains_fractional_fill_max_width(masked_expr: str) -> bool:
    """Return True if masked_expr contains a fillMaxWidth(...) call with a non-1f fraction."""
    for fill_match in _FILL_MAX_WIDTH_CALL_RE.finditer(masked_expr):
        open_paren = fill_match.end() - 1
        call_end = _skip_balanced_parens(masked_expr, open_paren)
        args = (
            masked_expr[open_paren + 1 :]
            if call_end < 0
            else masked_expr[open_paren + 1 : call_end - 1]
        )
        if _is_fractional_fill_max_width_args(args):
            return True
    return False


def find_width_in_before_fractional_fill_max_width(source: str) -> list[tuple[int, str]]:
    """Find Compose modifier chains placing widthIn(max = ...) before fractional fillMaxWidth(fraction)."""
    masked = mask_kotlin_strings_and_comments(source)
    results: list[tuple[int, str]] = []
    n = len(masked)

    for match in _WIDTH_IN_OR_THEN_START_RE.finditer(masked):
        open_paren_idx = match.end() - 1
        pos = _skip_balanced_parens(masked, open_paren_idx)
        if pos < 0:
            continue
        start_args = masked[open_paren_idx + 1 : pos - 1]
        if match.group(0).startswith("widthIn"):
            if _MAX_ARG_RE.search(start_args) is None:
                continue
        else:
            if not _contains_width_in_max(start_args):
                continue

        while 0 <= pos < n:
            while pos < n and masked[pos].isspace():
                pos += 1
            if pos >= n or masked[pos] != ".":
                break
            pos += 1
            while pos < n and masked[pos].isspace():
                pos += 1
            name_start = pos
            while pos < n and (masked[pos].isalnum() or masked[pos] == "_"):
                pos += 1
            call_name = masked[name_start:pos]
            if not call_name:
                break
            while pos < n and masked[pos].isspace():
                pos += 1
            if pos >= n or masked[pos] != "(":
                break
            call_end = _skip_balanced_parens(masked, pos)
            if call_end < 0:
                break
            if call_name == "fillMaxWidth":
                args = masked[pos + 1 : call_end - 1]
                if _is_fractional_fill_max_width_args(args):
                    line = source.count("\n", 0, match.start()) + 1
                    snippet = re.sub(r"\s+", " ", source[match.start() : call_end])
                    results.append((line, snippet))
                    break
            elif call_name == "then":
                args = masked[pos + 1 : call_end - 1]
                if _contains_fractional_fill_max_width(args):
                    line = source.count("\n", 0, match.start()) + 1
                    snippet = re.sub(r"\s+", " ", source[match.start() : call_end])
                    results.append((line, snippet))
                    break
            pos = call_end

    return results


def find_android10_version_code_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find Build.VERSION_CODES.{O,O_MR1,P,Q} references in production Kotlin source."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for idx, masked_line in enumerate(masked.splitlines()):
        match = _FORBIDDEN_ANDROID10_VERSION_CODES_RE.search(masked_line)
        if match is not None:
            violations.append(
                f"{repo_rel_path}:{idx + 1}: "
                f"production Kotlin code must not reference {match.group(0)} under Android 10 (minSdk >= 29)"
            )
    return violations


def mask_kotlin_comments(source: str) -> str:
    """Replace // and /* ... */ comments with spaces while preserving strings, line numbers, and indices."""

    def _replace(match: re.Match[str]) -> str:
        token = match.group(0)
        if token.startswith(('"', "'")):
            return token
        return "".join("\n" if ch == "\n" else " " for ch in token)

    return KOTLIN_TOKEN_RE.sub(_replace, source)


def find_raw_enum_label_or_routine_copy_violations(source: str, rel_path: str) -> list[str]:
    """Find direct localized enum .label/.shortLabel reads or hardcoded routine Copy suffixes in viewer/ui."""
    masked = mask_kotlin_strings_and_comments(source)
    comments_masked = mask_kotlin_comments(source)
    violations: list[str] = []

    for match in _DIRECT_ENUM_LABEL_RE.finditer(masked):
        line = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
            f"direct raw enum label '{match.group(0)}' must resolve via stringResource(...labelRes)"
        )

    for match in _RAW_ROUTINE_COPY_RE.finditer(comments_masked):
        line = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
            f"hardcoded routine Copy suffix '{match.group(0)}' must use R.string.automation_routine_copy_name"
        )

    return violations


def find_fixed_dp_rounded_corner_shape_violations(source: str, rel_path: str) -> list[str]:
    """Find hardcoded fixed-dp RoundedCornerShape(<n>.dp) literals in UI screen files."""
    if rel_path.startswith("components/") or rel_path == "SettingsThemeStyle.kt":
        return []
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for match in _FIXED_DP_ROUNDED_CORNER_SHAPE_RE.finditer(masked):
        line = source.count("\n", 0, match.start()) + 1
        snippet = re.sub(r"\s+", " ", source[match.start() : match.end()])
        violations.append(
            f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
            f"screen files must use look/layout shape tokens instead of hardcoded fixed-dp shape '{snippet}'"
        )
    return violations


def _strip_nested_groups(masked_args: str) -> str:
    """Replace characters inside nested (...), {...}, or [...] groups with spaces."""
    out: list[str] = []
    depth = 0
    for ch in masked_args:
        if ch in "({[":
            depth += 1
            out.append(" ")
        elif ch in ")}]":
            depth = max(0, depth - 1)
            out.append(" ")
        elif depth == 0:
            out.append(ch)
        else:
            out.append("\n" if ch == "\n" else " ")
    return "".join(out)


def find_dialog_properties_insets_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find DialogProperties(...) calls missing decorFitsSystemWindows = false."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _DIALOG_PROPERTIES_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        args = masked[open_paren_idx + 1 : call_end - 1] if call_end > open_paren_idx else masked[open_paren_idx + 1 :]
        top_level_args = _strip_nested_groups(args)
        if _DECOR_FITS_SYSTEM_WINDOWS_FALSE_RE.search(top_level_args) is None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"DialogProperties(...) must explicitly set decorFitsSystemWindows = false"
            )

    return violations


def find_scaffold_insets_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find Scaffold(...) calls missing an explicit contentWindowInsets argument."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _SCAFFOLD_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        args = masked[open_paren_idx + 1 : call_end - 1] if call_end > open_paren_idx else masked[open_paren_idx + 1 :]
        top_level_args = _strip_nested_groups(args)
        if _CONTENT_WINDOW_INSETS_ARG_RE.search(top_level_args) is None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"Scaffold(...) must explicitly set contentWindowInsets (e.g. safeAreaChromeInsets() or WindowInsets(0, 0, 0, 0))"
            )

    return violations


def find_collect_as_state_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find forbidden .collectAsState(...) calls in a production or test Kotlin file."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for match in _COLLECT_AS_STATE_CALL_RE.finditer(masked):
        line = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{repo_rel_path}:{line}: Kotlin code must use "
            f"collectAsStateWithLifecycle() instead of collectAsState()"
        )
    return violations


def find_themed_bottom_sheet_archetype_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find ThemedBottomSheet(...) calls missing an explicit non-DEFAULT archetype argument."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _THEMED_BOTTOM_SHEET_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        args = (
            masked[open_paren_idx + 1 : call_end - 1]
            if call_end > open_paren_idx
            else masked[open_paren_idx + 1 :]
        )
        top_level_args = _strip_nested_groups(args)
        archetype_match = _ARCHETYPE_ARG_RE.search(top_level_args)
        if archetype_match is None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"ThemedBottomSheet(...) must explicitly set archetype "
                f"(e.g. AdaptiveSheetArchetype.WORLD_HUD_DRAWER, CONTENT_READER, or CREATIVE_STUDIO)"
            )
        elif _DEFAULT_ARCHETYPE_VALUE_RE.search(archetype_match.group(1)) is not None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"ThemedBottomSheet(...) must not use AdaptiveSheetArchetype.DEFAULT "
                f"(use WORLD_HUD_DRAWER, CONTENT_READER, or CREATIVE_STUDIO)"
            )

    return violations


def find_world_hud_drawer_scope_violations(
    source: str,
    repo_rel_path: str,
    allowlist: frozenset[str] = WORLD_HUD_DRAWER_ALLOWED_FILES,
) -> list[str]:
    """Reject AdaptiveSheetArchetype.WORLD_HUD_DRAWER outside allowlisted World HUD files/callers."""
    if repo_rel_path in allowlist:
        return []
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for line_idx, masked_line in enumerate(masked.splitlines()):
        if _WORLD_HUD_DRAWER_REF_RE.search(masked_line):
            violations.append(
                f"{repo_rel_path}:{line_idx + 1}: "
                f"AdaptiveSheetArchetype.WORLD_HUD_DRAWER is restricted to live 3D World HUD "
                f"drawers and World-only callers (use CONTENT_READER for 2D/global sheets)"
            )
    return violations


def find_world_hud_pane_window_class_violations(
    source: str,
    repo_rel_path: str,
    allowlist: frozenset[str] = WORLD_HUD_OVERLAY_WINDOW_CLASS_ALLOWLIST,
) -> list[str]:
    """Reject direct classifyLinkpointWindowClass(...) calls in World HUD overlay host files."""
    if repo_rel_path in allowlist:
        return []
    world_ui_prefix = f"{UI_KOTLIN_REL_PATH.as_posix()}/World"
    if not repo_rel_path.startswith(world_ui_prefix):
        return []
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for line_idx, masked_line in enumerate(masked.splitlines()):
        if _CLASSIFY_WINDOW_CLASS_CALL_RE.search(masked_line):
            violations.append(
                f"{repo_rel_path}:{line_idx + 1}: "
                f"World HUD overlay host files must not call classifyLinkpointWindowClass(...) "
                f"directly on pane bounds (read window-level currentLinkpointWindowClass() "
                f"instead and derive pane-scoped isCompactPane from BoxWithConstraints maxWidth)"
            )
    return violations


def _creative_sheet_content_reads_spec(content: str) -> bool:
    """Do not credit a nested sheet's own content to its enclosing sheet."""
    content_parts: list[str] = []
    cursor = 0
    while True:
        nested = _THEMED_BOTTOM_SHEET_CALL_RE.search(content, cursor)
        if nested is None:
            content_parts.append(content[cursor:])
            break
        content_parts.append(content[cursor:nested.start()])
        end = _skip_balanced_parens(content, nested.end() - 1)
        if end == -1:
            break
        body_open = end
        while body_open < len(content) and content[body_open].isspace():
            body_open += 1
        if body_open < len(content) and content[body_open] == "{":
            body_end = _skip_balanced_braces(content, body_open)
            end = len(content) if body_end == -1 else body_end
        # Replace the nested call with a separator, not a concatenation.
        content_parts.append(" ")
        cursor = end
    return _LOCAL_ADAPTIVE_SHEET_SPEC_READ_RE.search("".join(content_parts)) is not None


def find_creative_studio_sheet_spec_usage_violations(
    main_sources: Mapping[str, str],
    allowlist: frozenset[str] = CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST,
) -> list[str]:
    """Require a spec read in each creative sheet content or an explicit file allowlist."""
    violations: list[str] = []
    observed_allowlisted: set[str] = set()
    app_prefix = f"{MAIN_KOTLIN_REL_PATH.as_posix()}/"

    for rel_repo in sorted(main_sources):
        if not rel_repo.startswith(app_prefix):
            continue
        source = main_sources[rel_repo]
        masked = mask_kotlin_strings_and_comments(source)
        n = len(masked)
        search_from = 0
        creative_studio_calls: list[tuple[int, bool]] = []

        while search_from < n:
            match = _THEMED_BOTTOM_SHEET_CALL_RE.search(masked, search_from)
            if match is None:
                break
            search_from = match.end()
            prefix_start = max(0, match.start() - 12)
            if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
                continue

            open_paren_idx = match.end() - 1
            call_end = _skip_balanced_parens(masked, open_paren_idx)
            args = (
                masked[open_paren_idx + 1 : call_end - 1]
                if call_end > open_paren_idx
                else masked[open_paren_idx + 1 :]
            )
            top_level_args = _strip_nested_groups(args)
            archetype_match = _ARCHETYPE_ARG_RE.search(top_level_args)
            if (
                archetype_match is not None
                and _CREATIVE_STUDIO_ARCHETYPE_VALUE_RE.search(archetype_match.group(1))
                is not None
            ):
                # A read in an unrelated function, argument callback, or sibling
                # sheet is not evidence that this sheet's content adapts.
                content = ""
                if call_end > open_paren_idx:
                    trailing_open = call_end
                    while trailing_open < n and masked[trailing_open].isspace():
                        trailing_open += 1
                    if trailing_open < n and masked[trailing_open] == "{":
                        body_end = _skip_balanced_braces(masked, trailing_open)
                        if body_end != -1:
                            content = masked[trailing_open + 1 : body_end - 1]
                    else:
                        content_arg = re.search(r"\bcontent\s*=", top_level_args)
                        if content_arg is not None:
                            body_open = open_paren_idx + 1 + content_arg.end()
                            while body_open < call_end and masked[body_open].isspace():
                                body_open += 1
                            if body_open < call_end and masked[body_open] == "{":
                                body_end = _skip_balanced_braces(masked, body_open)
                                if body_end != -1 and body_end <= call_end:
                                    content = masked[body_open + 1 : body_end - 1]
                creative_studio_calls.append((
                    source.count("\n", 0, match.start()) + 1,
                    _creative_sheet_content_reads_spec(content),
                ))

        if not creative_studio_calls:
            continue

        unread_lines = [line for line, reads_spec in creative_studio_calls if not reads_spec]
        if not unread_lines:
            if rel_repo in allowlist:
                violations.append(
                    f"{rel_repo}: stale CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST entry "
                    f"(all creative sheet contents now read LocalAdaptiveSheetSpec.current; remove it)"
                )
            continue

        if rel_repo in allowlist:
            observed_allowlisted.add(rel_repo)
            continue

        for line in unread_lines:
            violations.append(
                f"{rel_repo}:{line}: ThemedBottomSheet(..., archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO) "
                f"does not read LocalAdaptiveSheetSpec.current and is not in "
                f"CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST "
                f"(use AdaptiveSheetArchetype.CONTENT_READER for single-column pickers/readers, "
                f"adapt via LocalAdaptiveSheetSpec.current, or explicitly allowlist wide studios)"
            )

    for rel_repo in sorted(allowlist):
        if rel_repo not in observed_allowlisted:
            already_reported = any(v.startswith(f"{rel_repo}: stale ") for v in violations)
            if not already_reported:
                violations.append(
                    f"{rel_repo}: stale CREATIVE_STUDIO_SINGLE_COLUMN_SHEET_ALLOWLIST entry "
                    f"(source missing or no CREATIVE_STUDIO ThemedBottomSheet call found; remove it from the allowlist)"
                )

    return violations


def collect_module_model_classes(
    module_dir: Path,
    module_rel_path: Path,
) -> tuple[dict[str, str], dict[str, str], set[str]]:
    """Scan a module's Kotlin source tree for public top-level data/sealed models and mutable classes.

    Returns ``(immutable_models, mutable_or_array_classes, sealed_models)`` where the first two
    map FQN -> relative path and ``sealed_models`` contains FQNs of immutable sealed types.
    """
    immutable_models: dict[str, str] = {}
    mutable_or_array_classes: dict[str, str] = {}
    sealed_models: set[str] = set()

    kt_files = sorted(
        (p for p in module_dir.rglob("*.kt") if p.is_file()),
        key=lambda p: p.relative_to(module_dir).as_posix(),
    )
    for kt_file in kt_files:
        rel_path = f"{module_rel_path.as_posix()}/{kt_file.relative_to(module_dir).as_posix()}"
        source = kt_file.read_text(encoding="utf-8")
        masked = mask_kotlin_strings_and_comments(source)
        pkg_match = _PACKAGE_DECL_RE.search(masked)
        if pkg_match is None:
            continue
        pkg = pkg_match.group(1)

        seen_model_types: set[str] = set()
        for match in _WORLD_PUBLIC_DATA_CLASS_RE.finditer(masked):
            name = match.group(1)
            fqn = f"{pkg}.{name}"
            seen_model_types.add(fqn)
            open_paren = match.end() - 1
            close_paren = _skip_balanced_parens(masked, open_paren)
            params = masked[open_paren + 1 : close_paren - 1] if close_paren > open_paren else ""
            raw_body = _extract_class_body_after(masked, close_paren) if close_paren > 0 else ""
            body = strip_class_body_noise(raw_body, strip_fun_declarations=False)
            if (
                _MUTABLE_OR_ARRAY_MEMBER_RE.search(params) is not None
                or _MUTABLE_OR_ARRAY_MEMBER_RE.search(body) is not None
            ):
                mutable_or_array_classes[fqn] = rel_path
            else:
                immutable_models[fqn] = rel_path

        for match in _PUBLIC_SEALED_TYPE_RE.finditer(masked):
            name = match.group(1)
            fqn = f"{pkg}.{name}"
            seen_model_types.add(fqn)
            header_slice = masked[match.end() : match.end() + 400].split("{", 1)[0]
            raw_body = _extract_class_body_after(masked, match.end())
            body = strip_class_body_noise(raw_body, strip_fun_declarations=False)
            if (
                _MUTABLE_OR_ARRAY_MEMBER_RE.search(header_slice) is not None
                or _MUTABLE_OR_ARRAY_MEMBER_RE.search(body) is not None
            ):
                mutable_or_array_classes[fqn] = rel_path
            else:
                immutable_models[fqn] = rel_path
                sealed_models.add(fqn)

        for match in _WORLD_CLASS_DECL_RE.finditer(masked):
            name = match.group(1)
            fqn = f"{pkg}.{name}"
            if fqn in seen_model_types:
                continue
            raw_body = _extract_class_body_after(masked, match.end())
            body = strip_class_body_noise(raw_body, strip_fun_declarations=False)
            header_slice = masked[match.end() : match.end() + 400]
            if (
                _MUTABLE_OR_ARRAY_MEMBER_RE.search(header_slice.split("{", 1)[0]) is not None
                or _MUTABLE_OR_ARRAY_MEMBER_RE.search(body) is not None
            ):
                mutable_or_array_classes[fqn] = rel_path

    return immutable_models, mutable_or_array_classes, sealed_models


def collect_library_model_classes(
    source_dir: Path,
    source_rel_path: Path,
) -> tuple[dict[str, str], dict[str, str]]:
    """Scan a non-Compose library Kotlin source tree for public top-level data/sealed and mutable classes.

    Returns ``(immutable_models, mutable_or_array_classes)`` mapping FQN -> repo-relative path.
    """
    immutable_models, mutable_or_array_classes, _ = collect_module_model_classes(
        source_dir, source_rel_path
    )
    return immutable_models, mutable_or_array_classes


def _is_function_type(type_expr: str) -> bool:
    """Return True if type_expr is a Kotlin function type (e.g. `(T) -> Unit` or `((T) -> R)?`)."""
    stripped = type_expr.strip()
    while stripped.endswith("?"):
        stripped = stripped[:-1].strip()
    while stripped.startswith("(") and stripped.endswith(")"):
        if _skip_balanced_parens(stripped, 0) == len(stripped):
            stripped = stripped[1:-1].strip()
        else:
            break
    paren = bracket = angle = 0
    i = 0
    n = len(stripped)
    while i < n:
        ch = stripped[i]
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif ch == "<":
            angle += 1
        elif ch == ">":
            angle = max(0, angle - 1)
        elif ch == "-" and i + 1 < n and stripped[i + 1] == ">" and paren == 0 and bracket == 0 and angle == 0:
            return True
        i += 1
    return False


def _find_composable_world_param_references(
    source: str,
    repo_rel_path: str,
    world_fqns: set[str],
) -> dict[str, list[tuple[str, int]]]:
    """Find immutable :world types referenced as direct parameters of @Composable functions."""
    masked = mask_kotlin_strings_and_comments(source)
    if "@Composable" not in masked:
        return {}

    pkg_match = _PACKAGE_DECL_RE.search(masked)
    file_pkg = pkg_match.group(1) if pkg_match is not None else ""

    local_to_fqn: dict[str, str] = {}
    world_by_pkg: dict[str, dict[str, str]] = {}
    for fqn in world_fqns:
        pkg, simple = fqn.rsplit(".", 1)
        world_by_pkg.setdefault(pkg, {})[simple] = fqn
        if pkg == file_pkg:
            local_to_fqn[simple] = fqn

    for imp in _IMPORT_DECL_RE.finditer(masked):
        target = imp.group(1)
        alias = imp.group(2)
        if target.endswith(".*"):
            imp_pkg = target[:-2]
            for simple, fqn in world_by_pkg.get(imp_pkg, {}).items():
                local_to_fqn[simple] = fqn
        elif target in world_fqns:
            simple = alias if alias is not None else target.rsplit(".", 1)[-1]
            local_to_fqn[simple] = target

    refs: dict[str, list[tuple[str, int]]] = {}
    for match in _COMPOSABLE_FUN_HEADER_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = _skip_balanced_parens(masked, open_paren)
        if close_paren <= open_paren:
            continue
        params_start = open_paren + 1
        params_text = masked[params_start : close_paren - 1]
        for seg_offset, seg in _split_top_level_commas(params_text):
            decl = _strip_top_level_default_value(seg)
            colon_idx = _find_top_level_colon(decl)
            if colon_idx < 0:
                continue
            type_expr = decl[colon_idx + 1 :].strip()
            if not type_expr or _is_function_type(type_expr):
                continue
            leading_ws = len(seg) - len(seg.lstrip())
            param_line = source.count("\n", 0, params_start + seg_offset + leading_ws) + 1
            matched_fqns: set[str] = set()
            for fqn_match in _FQN_TYPE_RE.finditer(type_expr):
                candidate_fqn = fqn_match.group(1)
                if candidate_fqn in world_fqns:
                    matched_fqns.add(candidate_fqn)
            for ident_match in _TYPE_IDENT_RE.finditer(type_expr):
                simple = ident_match.group(1)
                fqn = local_to_fqn.get(simple)
                if fqn is not None:
                    matched_fqns.add(fqn)
            for fqn in sorted(matched_fqns):
                refs.setdefault(fqn, []).append((repo_rel_path, param_line))

    return refs


def find_compose_stability_config_violations(
    repo_root: Path,
    *,
    main_sources: Mapping[str, str] | None = None,
) -> list[str]:
    """Validate Compose stability config hygiene and coverage of immutable library Composable models."""
    config_files = discover_compose_stability_config_files(repo_root)
    if not config_files:
        return []

    is_split_layout = (repo_root / COMPOSE_STABILITY_CONF_DIR_REL_PATH).is_dir()
    configured_types: set[str] = set()
    violations: list[str] = []

    immutable_models: dict[str, str] = {}
    mutable_models: dict[str, str] = {}
    sealed_models: set[str] = set()
    module_by_fqn: dict[str, str] = {}
    for module_name, rel_root in STABILITY_MODULE_MAIN_KOTLIN_REL_PATHS:
        module_dir = repo_root / rel_root
        if not module_dir.is_dir():
            continue
        mod_immutable, mod_mutable, mod_sealed = collect_module_model_classes(module_dir, rel_root)
        for fqn, rel_path in mod_immutable.items():
            immutable_models[fqn] = rel_path
            module_by_fqn[fqn] = module_name
        mutable_models.update(mod_mutable)
        sealed_models.update(mod_sealed)

    excluded_mutable = EXCLUDED_STABILITY_MUTABLE_CLASSES | set(mutable_models.keys())

    for config_path in config_files:
        config_rel = config_path.relative_to(repo_root).as_posix()
        entries = load_compose_stability_config(config_path)
        for line_no, entry in entries:
            configured_types.add(entry)
            if is_package_level_wildcard(entry):
                violations.append(
                    f"{config_rel}:{line_no}: forbidden package-level wildcard '{entry}' "
                    f"(list immutable model types explicitly instead)"
                )
                continue
            base_entry = entry[:-2] if entry.endswith(".*") else entry
            if entry in excluded_mutable or base_entry in excluded_mutable:
                violations.append(
                    f"{config_rel}:{line_no}: excluded mutable or array-backed class '{entry}' "
                    f"must not be listed in {config_rel}"
                )

    required_immutable_fqns = set(immutable_models.keys()) - excluded_mutable
    if required_immutable_fqns:
        sources: Mapping[str, str]
        if main_sources is not None:
            sources = main_sources
        else:
            main_dir = repo_root / MAIN_KOTLIN_REL_PATH
            loaded: dict[str, str] = {}
            if main_dir.is_dir():
                for kt_file in sorted(
                    (p for p in main_dir.rglob("*.kt") if p.is_file()),
                    key=lambda p: p.relative_to(repo_root).as_posix(),
                ):
                    loaded[kt_file.relative_to(repo_root).as_posix()] = kt_file.read_text(
                        encoding="utf-8"
                    )
            sources = loaded

        used_model_refs: dict[str, list[tuple[str, int]]] = {}
        for rel_repo, source in sources.items():
            file_refs = _find_composable_world_param_references(
                source, rel_repo, required_immutable_fqns
            )
            for fqn, sites in file_refs.items():
                used_model_refs.setdefault(fqn, []).extend(sites)

        for fqn in sorted(used_model_refs):
            first_file, first_line = used_model_refs[fqn][0]
            module_name = module_by_fqn.get(fqn, ":world")
            target_conf = (
                f"{COMPOSE_STABILITY_CONF_DIR_REL_PATH.as_posix()}/{module_name.lstrip(':')}.conf"
                if is_split_layout
                else config_files[0].relative_to(repo_root).as_posix()
            )
            if fqn not in configured_types:
                violations.append(
                    f"{target_conf}: missing immutable {module_name} model '{fqn}' referenced by "
                    f"@Composable parameter at {first_file}:{first_line}"
                )
            elif fqn in sealed_models and f"{fqn}.*" not in configured_types:
                violations.append(
                    f"{target_conf}: missing sealed subtype wildcard '{fqn}.*' for {module_name} "
                    f"model referenced by @Composable parameter at {first_file}:{first_line}"
                )

    return violations


def find_material_icon_family_and_direction_violations(source: str, rel_ui_path: str) -> list[str]:
    """Find non-Filled Material icon families and non-AutoMirrored directional icons in UI code."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    display_path = f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_ui_path}"

    for line_no, line in enumerate(masked.splitlines(), start=1):
        if _NON_FILLED_ICON_IMPORT_RE.match(line):
            violations.append(
                f"{display_path}:{line_no}: forbidden non-Filled Material icon import "
                f"(use LinkpointIcons from app.linkpoint.viewer.theme.LinkpointIcons)"
            )

    for match in _RAW_MATERIAL_ICON_REF_RE.finditer(masked):
        is_auto_mirrored = match.group(1) is not None
        family = match.group(2)
        icon_name = match.group(3)
        line = source.count("\n", 0, match.start()) + 1
        if family != "Filled":
            violations.append(
                f"{display_path}:{line}: forbidden non-Filled Material icon '{match.group(0)}' "
                f"(use canonical LinkpointIcons instead of Icons.{family}.*)"
            )
        elif not is_auto_mirrored and icon_name in _FORBIDDEN_NON_AUTOMIRRORED_DIRECTIONAL_ICONS:
            violations.append(
                f"{display_path}:{line}: forbidden non-AutoMirrored directional Material icon "
                f"'{match.group(0)}' (use LinkpointIcons backed by Icons.AutoMirrored.Filled.* "
                f"so directional icons mirror in RTL layouts)"
            )

    return violations


def _to_pascal_case(slug: str) -> str:
    return "".join(part[:1].upper() + part[1:] for part in slug.split("_") if part)


def load_icon_registry_material_names(
    icon_registry_path: Path,
) -> tuple[dict[str, tuple[str, ...]], list[str]]:
    """Parse icon-registry.v1.json into ({androidMaterial.name: (LinkpointIcons.*, ...)}, errors)."""
    rel_display = ICON_REGISTRY_REL_PATH.as_posix()
    try:
        parsed = json.loads(icon_registry_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return {}, [f"{rel_display}: failed to parse icon registry JSON ({exc})"]
    if not isinstance(parsed, dict) or not isinstance(parsed.get("icons"), list):
        return {}, [f"{rel_display}: missing or invalid 'icons' array"]

    mapping: dict[str, list[str]] = {}
    for entry in parsed["icons"]:
        if not isinstance(entry, dict):
            continue
        key = entry.get("key")
        role = entry.get("semanticRole")
        android_material = entry.get("androidMaterial")
        if not isinstance(android_material, dict):
            continue
        mat_name = android_material.get("name")
        if not isinstance(mat_name, str) or not mat_name.strip():
            continue
        mat_name = mat_name.strip()
        suggestion = "LinkpointIcons"
        if isinstance(key, str) and "." in key and isinstance(role, str):
            obj_name = _ICON_REGISTRY_ROLE_OBJECT_NAMES.get(role.strip())
            prop_name = _to_pascal_case(key.split(".", 1)[1].strip())
            if obj_name and prop_name:
                suggestion = f"LinkpointIcons.{obj_name}.{prop_name}"
        mapping.setdefault(mat_name, []).append(suggestion)

    return {name: tuple(sorted(set(targets))) for name, targets in mapping.items()}, []


def find_raw_material_icons_violations(
    source: str,
    repo_rel_path: str,
    registry_material_names: Mapping[str, tuple[str, ...]] | None = None,
) -> list[str]:
    """Find forbidden raw Icons.* references in a UI Kotlin file."""
    masked = mask_kotlin_strings_and_comments(source)
    matches = list(_RAW_MATERIAL_ICON_REF_RE.finditer(masked))
    if not matches:
        return []

    violations: list[str] = []
    for match in matches:
        line = source.count("\n", 0, match.start()) + 1
        icon_name = match.group(3)
        targets = registry_material_names.get(icon_name) if registry_material_names else None
        if targets is not None:
            suggestion = " or ".join(targets) if targets else "LinkpointIcons"
            violations.append(
                f"{repo_rel_path}:{line}: raw Material icon '{match.group(0)}' is already in "
                f"icon-registry.v1.json; use {suggestion} instead"
            )
        else:
            violations.append(
                f"{repo_rel_path}:{line}: new UI code must use LinkpointIcons instead of raw "
                f"'{match.group(0)}'"
            )

    return violations


_PARAMETERLESS_HUD_OVERLAY_SURFACE_RE = re.compile(r"\bhudOverlaySurface\s*\(\s*\)")


def find_parameterless_hud_overlay_surface_violations(
    source: str,
    rel_path: str,
) -> list[str]:
    """Reject parameterless hudOverlaySurface() declarations or calls."""
    if "hudOverlaySurface" not in source:
        return []
    code = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for match in _PARAMETERLESS_HUD_OVERLAY_SURFACE_RE.finditer(code):
        line_no = code.count("\n", 0, match.start()) + 1
        violations.append(
            f"{rel_path}:{line_no}: parameterless hudOverlaySurface() is forbidden "
            f"(pass ResolvedLook via hudOverlaySurface(look) so Brutalist overlays stay opaque)"
        )
    return violations


_WORLD_MODAL_TOOL_SHEET_CALL_RE = re.compile(r"\bWorldModalToolSheet\s*\(")
_ACTIVE_WORLD_TOOL_BRANCH_RE = re.compile(r"\bActiveWorldTool\.([A-Z0-9_]+)\s*->")
_COMPOSABLE_CALL_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\s*\(")
_THEMED_TOOL_PANEL_CALL_RE = re.compile(r"\bThemedToolPanel\s*\(")
_SCROLLABLE_BODY_TRUE_RE = re.compile(r"\bscrollableBody\s*=\s*true\b")
_SCROLLABLE_BODY_EMBEDDED_RE = re.compile(r"\bscrollableBody\s*=\s*embeddedInSheet\b")
_EMBEDDED_IN_SHEET_TRUE_RE = re.compile(r"\bembeddedInSheet\s*=\s*true\b")
_VERTICAL_SCROLL_CALL_RE = re.compile(r"\.\s*verticalScroll\s*\(")
_LAZY_COLUMN_CALL_RE = re.compile(r"\b(?:LazyColumn|CompactChromeAdaptiveList)\s*\(")
_WEIGHT_1F_RE = re.compile(r"\.\s*weight\s*\(\s*1(?:\.0*)?[fF]\b")
_ADAPTIVE_SHEET_LIST_HEIGHT_RE = re.compile(r"\.\s*adaptive(?:Sheet|Panel)ListHeight\s*\(")


def _extract_function_body(masked: str, func_name: str) -> str | None:
    """Return the masked body block `{ ... }` of `fun <func_name>(...)` if found."""
    pattern = re.compile(rf"\bfun\s+{re.escape(func_name)}\s*\(")
    match = pattern.search(masked)
    if match is None:
        return None
    open_paren = masked.find("(", match.start())
    if open_paren < 0:
        return None
    after_params = _skip_balanced_parens(masked, open_paren)
    open_brace = masked.find("{", after_params)
    if open_brace < 0:
        return None
    end_brace = _skip_balanced_braces(masked, open_brace)
    return masked[open_brace:end_brace]


def _body_declares_explicit_vertical_scroll(
    masked_body: str,
    *,
    embedded_in_sheet_true: bool = False,
) -> bool:
    """Return True if a sheet body sets ThemedToolPanel scrollableBody=true (or embeddedInSheet when true), verticalScroll, or weighted/adaptive LazyColumn."""
    if _VERTICAL_SCROLL_CALL_RE.search(masked_body):
        return True
    for panel_match in _THEMED_TOOL_PANEL_CALL_RE.finditer(masked_body):
        open_paren = masked_body.find("(", panel_match.start())
        if open_paren < 0:
            continue
        end_paren = _skip_balanced_parens(masked_body, open_paren)
        panel_args = masked_body[open_paren:end_paren]
        if _SCROLLABLE_BODY_TRUE_RE.search(panel_args):
            return True
        if embedded_in_sheet_true and _SCROLLABLE_BODY_EMBEDDED_RE.search(panel_args):
            return True
    for lazy_match in _LAZY_COLUMN_CALL_RE.finditer(masked_body):
        open_paren = masked_body.find("(", lazy_match.start())
        if open_paren < 0:
            continue
        end_paren = _skip_balanced_parens(masked_body, open_paren)
        lazy_args = masked_body[open_paren:end_paren]
        if _WEIGHT_1F_RE.search(lazy_args) or _ADAPTIVE_SHEET_LIST_HEIGHT_RE.search(lazy_args):
            return True
    return False


def find_world_modal_tool_sheet_scroll_contract_violations(
    ui_sources: Mapping[str, str],
) -> list[str]:
    """Verify every embedded ActiveWorldTool modal sheet hosted inside WorldModalToolSheet declares an explicit scroll strategy."""
    masked_ui: dict[str, str] = {
        rel: mask_kotlin_strings_and_comments(src) for rel, src in ui_sources.items()
    }

    violations: list[str] = []
    for host_rel in sorted(ui_sources):
        host_source = ui_sources[host_rel]
        masked_host = masked_ui[host_rel]
        for host_match in _WORLD_MODAL_TOOL_SHEET_CALL_RE.finditer(masked_host):
            # Skip function declarations such as `fun WorldModalToolSheet(`.
            if re.search(r"\bfun\s+$", masked_host[: host_match.start()]):
                continue
            open_paren = masked_host.find("(", host_match.start())
            after_args = _skip_balanced_parens(masked_host, open_paren)
            lambda_open = masked_host.find("{", after_args)
            if lambda_open < 0:
                continue
            lambda_end = _skip_balanced_braces(masked_host, lambda_open)
            modal_block = masked_host[lambda_open:lambda_end]

            # Locate the inner `when (activeTool)` inside the non-TOOLS_MENU `else ->` branch.
            else_idx = modal_block.find("else ->")
            if else_idx < 0:
                continue
            inner_when_idx = modal_block.find("when (activeTool)", else_idx)
            if inner_when_idx < 0:
                continue
            inner_open = modal_block.find("{", inner_when_idx)
            if inner_open < 0:
                continue
            inner_end = _skip_balanced_braces(modal_block, inner_open)
            inner_when_block = modal_block[inner_open:inner_end]
            inner_when_abs_offset = lambda_open + inner_open

            branches = list(_ACTIVE_WORLD_TOOL_BRANCH_RE.finditer(inner_when_block))
            for idx, branch in enumerate(branches):
                tool_name = branch.group(1)
                branch_start = branch.end()
                branch_end = (
                    branches[idx + 1].start()
                    if idx + 1 < len(branches)
                    else len(inner_when_block)
                )
                branch_slice = inner_when_block[branch_start:branch_end]
                # Skip non-composable helper tokens like `Modifier`, `ActiveWorldTool`, `Unit`, `SplitCockpitPane`.
                sheet_name: str | None = None
                for call_match in _COMPOSABLE_CALL_RE.finditer(branch_slice):
                    candidate = call_match.group(1)
                    if candidate not in {"Modifier", "ActiveWorldTool", "Unit", "SplitCockpitPane"}:
                        sheet_name = candidate
                        break
                if sheet_name is None:
                    continue

                line = host_source.count("\n", 0, inner_when_abs_offset + branch.start()) + 1
                found_rel: str | None = None
                found_body: str | None = None
                for rel, masked_src in masked_ui.items():
                    body = _extract_function_body(masked_src, sheet_name)
                    if body is not None:
                        found_rel = rel
                        found_body = body
                        break

                if found_rel is None or found_body is None:
                    violations.append(
                        f"{UI_KOTLIN_REL_PATH.as_posix()}/{host_rel}:{line}: "
                        f"ActiveWorldTool.{tool_name} references modal sheet '{sheet_name}' "
                        "whose definition was not found under app/src/main/kotlin/app/linkpoint/viewer/ui/"
                    )
                    continue

                embedded_in_sheet_true = bool(_EMBEDDED_IN_SHEET_TRUE_RE.search(branch_slice))
                has_scroll = _body_declares_explicit_vertical_scroll(
                    found_body,
                    embedded_in_sheet_true=embedded_in_sheet_true,
                )
                if not has_scroll:
                    # Follow single-hop `<SheetName>Content(...)` or `<SheetBase>Content(...)`
                    # delegation in the same file.
                    content_candidates = [f"{sheet_name}Content"]
                    if sheet_name.endswith("Sheet"):
                        content_candidates.append(f"{sheet_name[:-5]}Content")
                    for content_name in content_candidates:
                        if re.search(rf"\b{re.escape(content_name)}\s*\(", found_body):
                            content_body = _extract_function_body(masked_ui[found_rel], content_name)
                            if content_body is not None and _body_declares_explicit_vertical_scroll(
                                content_body,
                                embedded_in_sheet_true=embedded_in_sheet_true,
                            ):
                                has_scroll = True
                                break

                if not has_scroll:
                    violations.append(
                        f"{UI_KOTLIN_REL_PATH.as_posix()}/{host_rel}:{line}: "
                        f"ActiveWorldTool.{tool_name} embeds '{sheet_name}' ({found_rel}) inside "
                        "WorldModalToolSheet without an explicit vertical scroll strategy "
                        "(set ThemedToolPanel scrollableBody = true, apply verticalScroll(...), "
                        "or host a weighted LazyColumn)"
                    )

    return violations


_FILAMENT_EFFECTIVE_DRAW_DISTANCE_CALL_SPECS: tuple[tuple[str, str, str], ...] = (
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererParticleDelegate.kt",
        "particleStepCoordinator.step",
        "drawDistanceMeters",
    ),
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncFrameUpdate.kt",
        "gizmoController.updateFrame",
        "farPlane",
    ),
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncObjects.kt",
        "predictivePreloadCoordinator.scheduleAsync",
        "drawDistanceMeters",
    ),
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncObjects.kt",
        "predictivePreloadCoordinator.run",
        "drawDistanceMeters",
    ),
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererEnvironmentDelegate.kt",
        "FilamentRenderPolicy.resolveViewFog",
        "drawDistanceMeters",
    ),
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererEnvironmentDelegate.kt",
        "FilamentRenderPolicy.resolveAerialFog",
        "drawDistanceMeters",
    ),
)

_EFFECTIVE_DRAW_DISTANCE_LOCAL_RE = re.compile(
    r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*effectiveDrawDistanceMeters\s*\(\s*\)"
)


def find_filament_effective_draw_distance_violations(
    main_sources: Mapping[str, str],
) -> list[str]:
    """Verify Filament delegates pass effectiveDrawDistanceMeters() instead of raw drawDistanceMeters."""
    violations: list[str] = []
    for rel_path, call_name, arg_name in _FILAMENT_EFFECTIVE_DRAW_DISTANCE_CALL_SPECS:
        source = main_sources.get(rel_path)
        if source is None:
            continue
        masked = mask_kotlin_strings_and_comments(source)
        effective_locals = set(_EFFECTIVE_DRAW_DISTANCE_LOCAL_RE.findall(masked))
        call_re = re.compile(rf"\b{re.escape(call_name)}\s*\(")
        matches = list(call_re.finditer(masked))
        if not matches:
            violations.append(
                f"{rel_path}: expected call to {call_name}(...) passing "
                f"{arg_name} = effectiveDrawDistanceMeters()"
            )
            continue
        arg_re = re.compile(
            rf"\b{re.escape(arg_name)}\s*=\s*([A-Za-z_][A-Za-z0-9_]*(?:\s*\(\s*\))?)"
        )
        for match in matches:
            open_idx = match.end() - 1
            close_idx = _skip_balanced_parens(masked, open_idx)
            raw_args = masked[open_idx + 1 : close_idx - 1]
            top_level_args = _strip_nested_groups(raw_args)
            arg_match = arg_re.search(top_level_args)
            line = source.count("\n", 0, match.start()) + 1
            if arg_match is None:
                violations.append(
                    f"{rel_path}:{line}: {call_name}(...) must pass "
                    f"{arg_name} = effectiveDrawDistanceMeters()"
                )
                continue
            rhs_raw = raw_args[arg_match.start(1) :]
            if re.match(r"effectiveDrawDistanceMeters\s*\(\s*\)", rhs_raw):
                continue
            rhs = re.sub(r"\s+", "", arg_match.group(1))
            if rhs not in effective_locals:
                violations.append(
                    f"{rel_path}:{line}: {call_name}(...) passes {arg_name} = {rhs} "
                    "instead of effectiveDrawDistanceMeters() (breaks AdaptiveFrameGovernor scaling)"
                )
    return violations


def find_branded_loading_state_violations(main_sources: Mapping[str, str]) -> list[str]:
    """Migrate the legacy LinkpointLoadingStateTest repository checks without changing policy."""
    app_prefix = MAIN_KOTLIN_REL_PATH.as_posix() + "/"
    ui_prefix = UI_KOTLIN_REL_PATH.as_posix() + "/"
    wrapper_candidates = (
        ui_prefix + "components/ThemedControls.kt",
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedControls.kt",
    )
    wrapper = next((candidate for candidate in wrapper_candidates if candidate in main_sources), wrapper_candidates[0])
    checked_prefixes = (
        app_prefix,
        "viewer-ui-components/src/main/kotlin/",
        "viewer-host-ui/src/main/kotlin/",
        "feature-build-studio/src/main/kotlin/",
        "feature-settings/src/main/kotlin/",
        "feature-inventory/src/main/kotlin/",
        "feature-social/src/main/kotlin/",
        "feature-world-tools/src/main/kotlin/",
    )
    crystal_loader_exempt_suffixes = (
        "/crystal/CrystalLoader.kt",
        "/components/LinkpointLoadingState.kt",
        "/components/StatePrimitives.kt",
    )
    raw_call = re.compile(r"\bCircularProgressIndicator\s*\(")
    material_import = re.compile(r"(?m)^\s*import\s+[^\s]+\.CircularProgressIndicator\b[^\n]*")
    alias_call = re.compile(r"\bMaterialCircularProgressIndicator\s*\(")
    crystal_loader_call = re.compile(r"(?<![A-Za-z0-9_.])CrystalLoader\s*\(")
    declaration_line = re.compile(
        r"^\s*(?:(?:private|internal|public|protected|override|inline|data|sealed|abstract|open)\s+)*(?:fun|class)\b"
    )
    errors: list[str] = []
    for path, source in main_sources.items():
        if not path.startswith(checked_prefixes):
            continue
        if raw_call.search(source):
            errors.append(f"{path}: unbranded CircularProgressIndicator call")
        imports = [m.group(0).strip() for m in material_import.finditer(source)]
        if imports:
            errors.append(f"{path}: Material loading fallback import is forbidden (skin-native dispatch is exhaustive)")
        if alias_call.search(source):
            errors.append(f"{path}: Material loading fallback calls are forbidden (skin-native dispatch is exhaustive)")
        if not path.endswith(crystal_loader_exempt_suffixes):
            masked = mask_kotlin_strings_and_comments(source)
            for idx, line in enumerate(masked.splitlines(), start=1):
                if declaration_line.match(line):
                    continue
                if crystal_loader_call.search(line):
                    errors.append(
                        f"{path}:{idx}: direct CrystalLoader call outside approved loading wrappers "
                        "(use ThemedCircularProgressIndicator or LinkpointLoadingState instead)"
                    )

    def _resolve_ui_source(name: str, fallback_prefixes: tuple[str, ...] = ()) -> str:
        primary = ui_prefix + name
        if primary in main_sources:
            return primary
        for prefix in fallback_prefixes:
            candidate = prefix + name
            if candidate in main_sources:
                return candidate
        return primary

    ui_module_prefixes = (
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/",
        "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/",
    )
    info_paths = [
        _resolve_ui_source(name, ui_module_prefixes)
        for name in (
            "InfoScreens.kt", "InventoryScreen.kt", "GroupsScreen.kt", "InventoryHeaderAndBreadcrumbs.kt"
        )
    ]
    profile = _resolve_ui_source("ProfileScreen.kt", ui_module_prefixes)
    profile_extras_paths = [
        _resolve_ui_source(name, ui_module_prefixes)
        for name in (
            "ProfileExtrasDialog.kt",
            "ProfileExtrasCoreTabs.kt",
            "ProfileExtrasPicksAndClassifiedsTabs.kt",
        )
    ]
    recovery = _resolve_ui_source("ErrorRecoveryComponents.kt", ui_module_prefixes)
    secondary_paths = [*info_paths, profile, *profile_extras_paths, recovery]
    # A synthetic or sparse module fixture may contain none of these screens.
    # Once any is present, require the entire original secondary-view contract.
    if any(path in main_sources for path in secondary_paths):
        for path in [wrapper, *secondary_paths]:
            if path not in main_sources:
                errors.append(f"{path}: missing required loading contract source")
        info = "\n".join(main_sources.get(path, "") for path in info_paths)
        profile_extras = "\n".join(main_sources.get(path, "") for path in profile_extras_paths)
        required_groups: list[tuple[str, str, tuple[str | tuple[str, ...], ...]]] = [
            ("inventory/people screens", info, (
                "LinkpointLoadingState(",
                ("R.string.loading_folder_contents", 'stringResByName("loading_folder_contents"'),
                ("R.plurals.inventory_folder_item_count", 'pluralsResByName("inventory_folder_item_count"'),
                "LiveRegionMode.Polite",
            )),
            (profile, main_sources.get(profile, ""), (
                ("R.string.loading_profile", 'stringResByName("loading_profile"'),
                "AsyncLoadState.Loading(loadingProfileLabel)",
            )),
            ("profile extras dialog", profile_extras, (
                ("R.string.loading_profile", 'stringResByName("loading_profile"'),
                "SkeletonCardList(",
                "SkeletonDetail(",
            )),
            (recovery, main_sources.get(recovery, ""), (
                "LinkpointLoadingState(",
                "LinkpointLoadingLayout.Inline",
                ("R.string.error_recovery_reconnecting", 'stringResByName("error_recovery_reconnecting"'),
                ("R.string.error_recovery_retrying", 'stringResByName("error_recovery_retrying"'),
            )),
        ]
        for path, source, tokens in required_groups:
            for token in tokens:
                if isinstance(token, tuple):
                    if not any(alt in source for alt in token):
                        errors.append(f"{path}: required loading contract missing {token[0]!r}")
                elif token not in source:
                    errors.append(f"{path}: required loading contract missing {token!r}")
    return errors


def find_local_config_screen_dimension_violations(source: str, rel_ui_path: str) -> list[str]:
    """Invariant 20: reject direct LocalConfiguration.current.screenWidthDp/screenHeightDp reads."""
    masked = mask_kotlin_strings_and_comments(source)
    lines = source.splitlines()
    violations: list[str] = []
    for line_idx, masked_line in enumerate(masked.splitlines()):
        if _LOCAL_CONFIG_SCREEN_DIM_RE.search(masked_line):
            raw_line = lines[line_idx].strip() if line_idx < len(lines) else ""
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_ui_path}:{line_idx + 1}: "
                f"direct LocalConfiguration.current.screenWidthDp/screenHeightDp read "
                f"(use currentLinkpointWindowClass(), LocalWindowInfo.current.containerSize, "
                f"or BoxWithConstraints instead): {raw_line}"
            )
    return violations


def find_unregistered_ui_source_root_violations(
    repo_root: Path,
    configured_roots: Sequence[str | Path],
) -> list[str]:
    """Fail if any module's src/main/kotlin/app/linkpoint/viewer/ui directory is omitted from the shared manifest."""
    normalized_configured = {
        (root.as_posix() if isinstance(root, Path) else str(root)).strip("/")
        for root in configured_roots
    }
    violations: list[str] = []
    for child in sorted(repo_root.iterdir(), key=lambda p: p.name):
        if not child.is_dir() or child.name.startswith("."):
            continue
        candidate = child / _UI_MODULE_SUBPATH
        if not candidate.is_dir():
            continue
        rel_candidate = candidate.relative_to(repo_root).as_posix()
        if rel_candidate not in normalized_configured:
            violations.append(
                f"{rel_candidate}:1: unregistered UI Kotlin source root "
                f"(add '{rel_candidate}' to 'ui_kotlin_source_roots' in "
                f"{UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH.as_posix()})"
            )
    return violations


_COMPOSABLE_ANNOTATION_RE = re.compile(r"@Composable\b")


def find_non_ui_root_composable_violations(
    main_sources: Mapping[str, str],
    ui_kotlin_source_roots: Sequence[str | Path],
    allowlist: frozenset[str] | set[str] | Sequence[str],
    *,
    check_stale_allowlist: bool = True,
) -> list[str]:
    """Invariant 27: reject @Composable files outside ui_kotlin_source_roots unless allowlisted."""
    normalized_roots = tuple(
        (root.as_posix() if isinstance(root, Path) else str(root)).strip("/")
        for root in ui_kotlin_source_roots
    )
    normalized_allowlist = frozenset(entry.strip("/") for entry in allowlist)
    observed_allowlisted: set[str] = set()
    violations: list[str] = []

    for rel_repo, source in sorted(main_sources.items()):
        normalized_rel = rel_repo.strip("/")
        if any(normalized_rel.startswith(f"{root}/") for root in normalized_roots):
            continue
        if "@Composable" not in source:
            continue
        masked = mask_kotlin_strings_and_comments_fast(source)
        match = _COMPOSABLE_ANNOTATION_RE.search(masked)
        if match is None:
            continue
        if normalized_rel in normalized_allowlist:
            observed_allowlisted.add(normalized_rel)
            continue
        line_no = masked.count("\n", 0, match.start()) + 1
        violations.append(
            f"{normalized_rel}:{line_no}: @Composable declaration outside ui_kotlin_source_roots "
            f"(move into an audited ui_kotlin_source_roots directory or add a justified file entry "
            f"to 'non_ui_root_composable_allowlist' in {UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH.as_posix()})"
        )

    if check_stale_allowlist:
        for entry in sorted(normalized_allowlist):
            if entry not in observed_allowlisted:
                violations.append(
                    f"{UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH.as_posix()}:1: "
                    f"stale non_ui_root_composable_allowlist entry '{entry}' "
                    f"(file was deleted, moved into ui_kotlin_source_roots, or no longer declares @Composable)"
                )

    return violations


def find_duplicate_app_and_library_kotlin_path_violations(repo_root: Path) -> list[str]:
    """Invariant 22: reject duplicate relative .kt paths across :app and library modules."""
    app_main_dir = repo_root / MAIN_KOTLIN_REL_PATH
    if not app_main_dir.is_dir():
        return []

    app_rel_paths = {
        kt_file.relative_to(app_main_dir).as_posix()
        for kt_file in app_main_dir.rglob("*.kt")
        if kt_file.is_file()
    }
    violations: list[str] = []
    for lib_rel_root in (
        *NON_COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS,
        *COMPOSE_LIBRARY_MAIN_KOTLIN_REL_PATHS,
    ):
        lib_dir = repo_root / lib_rel_root
        if not lib_dir.is_dir():
            continue
        lib_rel_paths = {
            kt_file.relative_to(lib_dir).as_posix()
            for kt_file in lib_dir.rglob("*.kt")
            if kt_file.is_file()
        }
        for dup_rel_path in sorted(app_rel_paths & lib_rel_paths):
            app_repo_path = (MAIN_KOTLIN_REL_PATH / dup_rel_path).as_posix()
            lib_repo_path = (lib_rel_root / dup_rel_path).as_posix()
            violations.append(
                f"{app_repo_path}: duplicate Kotlin source path also exists in {lib_repo_path} "
                f"(remove the stale :app copy to prevent JVM/DEX class collisions)"
            )
    return violations


KNOWN_EXPERIMENTAL_MATERIAL3_SYMBOLS = frozenset(
    {
        # Bottom sheets
        "BottomSheetDefaults",
        "BottomSheetScaffold",
        "BottomSheetScaffoldState",
        "ModalBottomSheet",
        "ModalBottomSheetDefaults",
        "ModalBottomSheetProperties",
        "SheetState",
        "SheetValue",
        "rememberBottomSheetScaffoldState",
        "rememberModalBottomSheetState",
        "rememberStandardBottomSheetState",
        # Exposed dropdown menus
        "ExposedDropdownMenuBox",
        "ExposedDropdownMenuBoxScope",
        "ExposedDropdownMenuDefaults",
        "MenuAnchorType",
        # Date and time pickers
        "DatePicker",
        "DatePickerDefaults",
        "DatePickerDialog",
        "DatePickerState",
        "DateRangePicker",
        "DateRangePickerState",
        "DisplayMode",
        "SelectableDates",
        "TimeInput",
        "TimePicker",
        "TimePickerDefaults",
        "TimePickerLayoutType",
        "TimePickerState",
        "rememberDatePickerState",
        "rememberDateRangePickerState",
        "rememberTimePickerState",
        # Top app bars
        "CenterAlignedTopAppBar",
        "LargeTopAppBar",
        "MediumTopAppBar",
        "TopAppBar",
        "TopAppBarColors",
        "TopAppBarDefaults",
        "TopAppBarScrollBehavior",
        "TopAppBarState",
        "rememberTopAppBarState",
        # Primary / secondary tab rows
        "PrimaryScrollableTabRow",
        "PrimaryTabRow",
        "SecondaryScrollableTabRow",
        "SecondaryTabRow",
        "TabIndicatorScope",
        # Tooltips
        "PlainTooltip",
        "PlainTooltipBox",
        "RichTooltip",
        "RichTooltipBox",
        "TooltipBox",
        "TooltipDefaults",
        "TooltipScope",
        "TooltipState",
        "rememberTooltipState",
        # Search bars
        "DockedSearchBar",
        "SearchBar",
        "SearchBarColors",
        "SearchBarDefaults",
        # Pull-to-refresh
        "PullToRefreshBox",
        "PullToRefreshDefaults",
        "PullToRefreshState",
        "pullToRefresh",
        "rememberPullToRefreshState",
        # Segmented buttons
        "MultiChoiceSegmentedButtonRow",
        "MultiChoiceSegmentedButtonRowScope",
        "SegmentedButton",
        "SegmentedButtonColors",
        "SegmentedButtonDefaults",
        "SingleChoiceSegmentedButtonRow",
        "SingleChoiceSegmentedButtonRowScope",
        # Swipe-to-dismiss
        "SwipeToDismissBox",
        "SwipeToDismissBoxDefaults",
        "SwipeToDismissBoxState",
        "SwipeToDismissBoxValue",
        "rememberSwipeToDismissBoxState",
        # Dialogs, text field decoration boxes, sliders, carousels, ripple config
        "BasicAlertDialog",
        "Carousel",
        "CarouselDefaults",
        "CarouselState",
        "DecorationBox",
        "HorizontalMultiBrowseCarousel",
        "HorizontalUncontainedCarousel",
        "LocalRippleConfiguration",
        "RangeSlider",
        "RangeSliderState",
        "RippleConfiguration",
        "RippleDefaults",
        "Slider",
        "SliderDefaults",
        "SliderState",
        "rememberCarouselState",
        # Internal wrappers whose parameter types expose @ExperimentalMaterial3Api
        # (SheetState / ExposedDropdownMenuBoxScope), requiring call-site opt-in
        "ThemedBottomSheet",
        "ThemedBottomSheetImpl",
        "ThemedExposedDropdownMenuBox",
        "WorldModalToolSheet",
    }
)

KNOWN_EXPERIMENTAL_LAYOUT_SYMBOLS = frozenset(
    {
        "isImeVisible",
    }
)

KNOWN_EXPERIMENTAL_TEXT_SYMBOLS = frozenset(
    {
        "UrlAnnotation",
        "addUrlAnnotation",
        "getUrlAnnotations",
        "variationSettings",
    }
)

_OPT_IN_ANNOTATION_RE = re.compile(r"@(?:[A-Za-z_][A-Za-z0-9_]*:)?OptIn\s*\(")
_STABILIZED_LAYOUT_OPT_IN_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(?:androidx\.compose\.foundation\.layout\.)?ExperimentalLayoutApi\s*::\s*class"
)
_EXPERIMENTAL_TEXT_OPT_IN_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(?:androidx\.compose\.ui\.text\.)?ExperimentalTextApi\s*::\s*class"
)
_EXPERIMENTAL_MATERIAL3_OPT_IN_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(?:androidx\.compose\.material3\.)?ExperimentalMaterial3Api\s*::\s*class"
)
_KOTLIN_IMPORT_LINE_RE = re.compile(r"^[ \t]*import\s+[^\n]*$", re.MULTILINE)
_KNOWN_EXPERIMENTAL_LAYOUT_SYMBOL_RE = re.compile(
    r"\b(?:" + "|".join(sorted(KNOWN_EXPERIMENTAL_LAYOUT_SYMBOLS)) + r")\b"
)
_KNOWN_EXPERIMENTAL_TEXT_SYMBOL_RE = re.compile(
    r"\b(?:" + "|".join(sorted(KNOWN_EXPERIMENTAL_TEXT_SYMBOLS)) + r")\b"
)
_KNOWN_EXPERIMENTAL_MATERIAL3_SYMBOL_RE = re.compile(
    r"\b(?:" + "|".join(sorted(KNOWN_EXPERIMENTAL_MATERIAL3_SYMBOLS)) + r")\b"
)


def find_obsolete_compose_opt_in_violations(source: str, rel_path: str) -> list[str]:
    """Flag obsolete Compose @OptIn annotations across production and test Kotlin files."""
    if "OptIn" not in source:
        return []

    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    layout_opt_in_lines: list[int] = []
    text_opt_in_lines: list[int] = []
    material3_opt_in_lines: list[int] = []

    for opt_in_match in _OPT_IN_ANNOTATION_RE.finditer(masked):
        open_paren = opt_in_match.end() - 1
        close_paren = _skip_balanced_parens(masked, open_paren)
        args_start = open_paren + 1
        args_end = close_paren - 1 if close_paren > open_paren else len(masked)
        args_text = masked[args_start:args_end]

        for layout_match in _STABILIZED_LAYOUT_OPT_IN_RE.finditer(args_text):
            line = masked.count("\n", 0, args_start + layout_match.start()) + 1
            layout_opt_in_lines.append(line)

        for text_match in _EXPERIMENTAL_TEXT_OPT_IN_RE.finditer(args_text):
            line = masked.count("\n", 0, args_start + text_match.start()) + 1
            text_opt_in_lines.append(line)

        for m3_match in _EXPERIMENTAL_MATERIAL3_OPT_IN_RE.finditer(args_text):
            line = masked.count("\n", 0, args_start + m3_match.start()) + 1
            material3_opt_in_lines.append(line)

    if layout_opt_in_lines or text_opt_in_lines or material3_opt_in_lines:
        body_without_imports = _KOTLIN_IMPORT_LINE_RE.sub("", masked)
        if layout_opt_in_lines and not _KNOWN_EXPERIMENTAL_LAYOUT_SYMBOL_RE.search(body_without_imports):
            for line in layout_opt_in_lines:
                violations.append(
                    f"{rel_path}:{line}: obsolete Compose @OptIn(ExperimentalLayoutApi::class) "
                    f"(file references no known experimental Layout API symbols; remove the opt-in and unused import)"
                )
        if text_opt_in_lines and not _KNOWN_EXPERIMENTAL_TEXT_SYMBOL_RE.search(body_without_imports):
            for line in text_opt_in_lines:
                violations.append(
                    f"{rel_path}:{line}: obsolete Compose @OptIn(ExperimentalTextApi::class) "
                    f"(file references no known experimental Text API symbols; remove the opt-in and unused import)"
                )
        if material3_opt_in_lines and not _KNOWN_EXPERIMENTAL_MATERIAL3_SYMBOL_RE.search(body_without_imports):
            for line in material3_opt_in_lines:
                violations.append(
                    f"{rel_path}:{line}: obsolete Compose @OptIn(ExperimentalMaterial3Api::class) "
                    f"(file references no known experimental Material 3 symbols; remove the opt-in and unused import)"
                )

    return violations


# --- Invariant 24: Unguarded Compose FocusRequester calls ---

_SAFE_FOCUS_HELPER_BY_METHOD: Mapping[str, str] = {
    "requestFocus": "requestFocusSafely",
    "restoreFocusedChild": "restoreFocusedChildSafely",
    "saveFocusedChild": "saveFocusedChildSafely",
}
_COMPOSE_FOCUS_REQUESTER_REF_RE = re.compile(
    r"\bFocusRequester\b|androidx\.compose\.ui\.focus\.FocusRequester"
)
_COMPOSE_FOCUS_CALL_RE = re.compile(
    r"(?:\?\.|\.)\s*(requestFocus|restoreFocusedChild|saveFocusedChild)\s*\("
)
_RUN_CATCHING_BRACE_RE = re.compile(r"\brunCatching\b(?:\s*\([^)]*\))?\s*\{")
_RUN_CATCHING_PAREN_RE = re.compile(r"\brunCatching\s*\(")
_TRY_BRACE_RE = re.compile(r"\btry\s*\{")
_TRAILING_IDENT_RE = re.compile(r"([A-Za-z_][A-Za-z0-9_]*)\s*$")
_ANDROID_VIEW_RECEIVER_NAMES = frozenset(
    {
        "sv",
        "view",
        "surfaceView",
        "surfaceViewRef",
        "hostView",
        "rootView",
        "decorView",
        "itemView",
        "windowView",
        "webView",
        "editText",
    }
)


def _extract_focus_call_receiver_ident(masked: str, call_start: int) -> str:
    """Return the trailing receiver identifier before a `.requestFocus(` call."""
    line_start = masked.rfind("\n", 0, call_start) + 1
    prefix = masked[line_start:call_start].rstrip()
    # Strip trailing non-null assertions, safe-call markers, and bracket subscripts
    # (e.g., `headerFocusRequesters[target]` -> `headerFocusRequesters`).
    while prefix:
        if prefix.endswith("!!") or prefix.endswith("?"):
            prefix = prefix.rstrip("!?").rstrip()
            continue
        if prefix.endswith("]"):
            depth = 0
            idx = len(prefix) - 1
            while idx >= 0:
                ch = prefix[idx]
                if ch == "]":
                    depth += 1
                elif ch == "[":
                    depth -= 1
                    if depth == 0:
                        prefix = prefix[:idx].rstrip()
                        break
                idx -= 1
            else:
                break
            continue
        break
    match = _TRAILING_IDENT_RE.search(prefix)
    return match.group(1) if match else ""


def _is_android_view_receiver(receiver_ident: str) -> bool:
    if not receiver_ident:
        return False
    lower = receiver_ident.lower()
    if "requester" in lower:
        return False
    return receiver_ident in _ANDROID_VIEW_RECEIVER_NAMES or lower.endswith(
        ("view", "viewref", "surfaceview")
    )


def _collect_guarded_focus_spans(masked: str) -> list[tuple[int, int]]:
    """Collect character spans covered by explicit `runCatching` or `try` blocks."""
    spans: list[tuple[int, int]] = []
    for match in _RUN_CATCHING_BRACE_RE.finditer(masked):
        open_brace = match.end() - 1
        close_brace = _skip_balanced_braces(masked, open_brace)
        spans.append((open_brace, close_brace))
    for match in _RUN_CATCHING_PAREN_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = _skip_balanced_parens(masked, open_paren)
        spans.append((open_paren, close_paren))
    for match in _TRY_BRACE_RE.finditer(masked):
        open_brace = match.end() - 1
        close_brace = _skip_balanced_braces(masked, open_brace)
        spans.append((open_brace, close_brace))
    return spans


def find_unguarded_compose_focus_requester_violations(
    source: str, rel_path: str
) -> list[str]:
    """Flag unguarded Compose FocusRequester calls outside AccessibleFocusAndTextField.kt."""
    if (
        "requestFocus(" not in source
        and "restoreFocusedChild(" not in source
        and "saveFocusedChild(" not in source
    ):
        return []
    if Path(rel_path).name == "AccessibleFocusAndTextField.kt":
        return []

    masked = mask_kotlin_strings_and_comments_fast(source)
    has_focus_requester_ref = bool(_COMPOSE_FOCUS_REQUESTER_REF_RE.search(masked))
    guarded_spans = _collect_guarded_focus_spans(masked)
    violations: list[str] = []

    for match in _COMPOSE_FOCUS_CALL_RE.finditer(masked):
        method = match.group(1)
        pos = match.start()
        if any(start <= pos < end for start, end in guarded_spans):
            continue

        if method == "requestFocus":
            receiver_ident = _extract_focus_call_receiver_ident(masked, pos)
            is_requester_receiver = "requester" in receiver_ident.lower()
            if not is_requester_receiver:
                if not has_focus_requester_ref or _is_android_view_receiver(receiver_ident):
                    continue

        line = masked.count("\n", 0, pos) + 1
        safe_helper = _SAFE_FOCUS_HELPER_BY_METHOD[method]
        violations.append(
            f"{rel_path}:{line}: unguarded Compose FocusRequester.{method}() call "
            f"(use {safe_helper}() from AccessibleFocusAndTextField.kt or wrap in runCatching/try)"
        )

    return violations


def should_enable_strict_manifest_checks(repo_root: Path) -> bool:
    """Return True when LookResolver.kt exists under any candidate theme source path."""
    return any((repo_root / p / "LookResolver.kt").is_file() for p in THEME_KOTLIN_REL_PATHS)


def check_repo(
    repo_root: Path,
    *,
    registry_material_names: Mapping[str, tuple[str, ...]] | None = None,
    ui_token_manifest: UiTokenExemptionManifest | None = None,
    robolectric_native_graphics_allowlist: Collection[str] | None = None,
    stale_notices: list[str] | None = None,
) -> tuple[list[str], int, int]:
    """Run all static Kotlin source invariants.

    Returns (violations, ui_files_scanned, main_files_scanned).
    """
    violations: list[str] = []

    ui_dir = repo_root / UI_KOTLIN_REL_PATH
    if not ui_dir.is_dir():
        return [f"missing UI Kotlin directory '{UI_KOTLIN_REL_PATH.as_posix()}'"], 0, 0

    main_dir = repo_root / MAIN_KOTLIN_REL_PATH
    if not main_dir.is_dir():
        return [f"missing production Kotlin directory '{MAIN_KOTLIN_REL_PATH.as_posix()}'"], 0, 0

    main_dirs = [
        repo_root / rel_path
        for rel_path in MAIN_KOTLIN_REL_PATHS
        if (repo_root / rel_path).is_dir()
    ]

    effective_registry_material_names: Mapping[str, tuple[str, ...]]
    if registry_material_names is not None:
        effective_registry_material_names = registry_material_names
    else:
        icon_registry_path = repo_root / ICON_REGISTRY_REL_PATH
        if icon_registry_path.is_file():
            parsed_registry_names, registry_errors = load_icon_registry_material_names(
                icon_registry_path
            )
            violations.extend(registry_errors)
            effective_registry_material_names = parsed_registry_names
        else:
            effective_registry_material_names = {}

    manifest_path = repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
    if ui_token_manifest is not None:
        effective_ui_token_manifest = ui_token_manifest
        strict_manifest_checks = True
    elif manifest_path.is_file():
        effective_ui_token_manifest, manifest_errors = load_ui_token_exemption_manifest(
            manifest_path
        )
        violations.extend(manifest_errors)
        strict_manifest_checks = should_enable_strict_manifest_checks(repo_root)
    else:
        effective_ui_token_manifest = default_ui_token_exemption_manifest()
        strict_manifest_checks = False

    configured_ui_rel_paths = tuple(
        Path(root) for root in effective_ui_token_manifest.ui_kotlin_source_roots
    )
    violations.extend(
        find_unregistered_ui_source_root_violations(
            repo_root,
            effective_ui_token_manifest.ui_kotlin_source_roots,
        )
    )
    if strict_manifest_checks:
        for rel_path in configured_ui_rel_paths:
            if not (repo_root / rel_path).is_dir():
                violations.append(
                    f"{UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH.as_posix()}:1: "
                    f"configured ui_kotlin_source_roots entry does not exist: {rel_path.as_posix()}"
                )

    ui_dirs = [
        (rel_path, repo_root / rel_path)
        for rel_path in configured_ui_rel_paths
        if (repo_root / rel_path).is_dir()
    ]
    ui_files = [
        (ui_rel_path, ui_root, kt_file)
        for ui_rel_path, ui_root in ui_dirs
        for kt_file in sorted(
            (p for p in ui_root.rglob("*.kt") if p.is_file()),
            key=lambda p: p.relative_to(ui_root).as_posix(),
        )
    ]
    ui_sources: dict[str, str] = {}
    ui_display_paths: dict[str, str] = {}
    viewer_ui_sources_by_repo_path: dict[str, str] = {}
    for ui_rel_path, ui_root, kt_file in ui_files:
        rel_ui = kt_file.relative_to(ui_root).as_posix()
        rel_repo = kt_file.relative_to(repo_root).as_posix()
        source = kt_file.read_text(encoding="utf-8")
        source_key = rel_ui if rel_ui not in ui_sources else rel_repo
        ui_sources[source_key] = source
        ui_display_paths[source_key] = rel_repo
        if not ui_rel_path.as_posix().startswith("wear/"):
            viewer_ui_sources_by_repo_path[rel_repo] = source
        violations.extend(find_raw_compose_dialog_violations(source, rel_ui))
        violations.extend(find_raw_icon_button_or_dropdown_violations(source, rel_ui))
        violations.extend(find_nested_perform_ui_audio_violations(source, rel_ui))
        violations.extend(find_raw_enum_label_or_routine_copy_violations(source, rel_ui))
        violations.extend(find_fixed_dp_rounded_corner_shape_violations(source, rel_ui))
        violations.extend(find_material_icon_family_and_direction_violations(source, rel_ui))
        violations.extend(find_local_config_screen_dimension_violations(source, rel_ui))
        violations.extend(find_unconfigured_search_text_field_violations(source, rel_repo))
        violations.extend(
            find_frosted_host_reset_missing_aero_gloss_reset_violations(source, rel_repo)
        )
        violations.extend(find_double_scaled_compact_header_reserve_violations(source, rel_repo))
        violations.extend(find_unguarded_sheet_state_with_can_dismiss_violations(source, rel_repo))
        violations.extend(find_adaptive_dialog_list_without_reserve_violations(source, rel_repo))
        violations.extend(find_non_adaptive_bottom_sheet_chrome_violations(source, rel_repo))
        if ui_rel_path.as_posix() in RAW_RUN_CATCHING_UI_COROUTINE_ROOTS:
            violations.extend(
                find_raw_run_catching_in_ui_coroutines_violations(source, rel_repo)
            )
        violations.extend(
            find_raw_material_icons_violations(
                source,
                rel_repo,
                registry_material_names=effective_registry_material_names,
            )
        )
        for line, snippet in find_inverted_fill_max_before_width_in(source):
            violations.append(
                f"{rel_repo}:{line}: "
                f"inverted fillMaxSize()/fillMaxWidth() before widthIn(max = ...) "
                f"(place widthIn(max = ...) first or use ResponsiveScreenContainer): {snippet}"
            )
        for line, snippet in find_width_in_before_fractional_fill_max_width(source):
            violations.append(
                f"{rel_repo}:{line}: "
                f"widthIn(max = ...) before fractional fillMaxWidth(...) shrinks the capped width "
                f"(use Modifier.cappedFractionalWidth(fraction, maxWidth) instead): {snippet}"
            )

    violations.extend(find_world_modal_tool_sheet_scroll_contract_violations(ui_sources))
    if strict_manifest_checks:
        violations.extend(
            find_stale_non_adaptive_bottom_sheet_chrome_allowlist_entries(
                ui_sources,
                ui_display_paths,
            )
        )

    violations.extend(
        check_ui_semantic_token_invariants(
            repo_root,
            ui_sources,
            effective_ui_token_manifest,
            strict_manifest_checks=strict_manifest_checks,
            ui_display_paths=ui_display_paths,
        )
    )

    main_files = sorted(
        (p for d in main_dirs for p in d.rglob("*.kt") if p.is_file()),
        key=lambda p: p.relative_to(repo_root).as_posix(),
    )
    main_sources: dict[str, str] = {}
    for kt_file in main_files:
        rel_repo = kt_file.relative_to(repo_root).as_posix()
        source = kt_file.read_text(encoding="utf-8")
        main_sources[rel_repo] = source
        violations.extend(find_android10_version_code_violations(source, rel_repo))
        violations.extend(find_dialog_properties_insets_violations(source, rel_repo))
        violations.extend(find_scaffold_insets_violations(source, rel_repo))
        violations.extend(find_themed_bottom_sheet_archetype_violations(source, rel_repo))
        violations.extend(find_world_hud_drawer_scope_violations(source, rel_repo))
        violations.extend(find_world_hud_pane_window_class_violations(source, rel_repo))
        violations.extend(find_parameterless_hud_overlay_surface_violations(source, rel_repo))
        violations.extend(find_obsolete_compose_opt_in_violations(source, rel_repo))
        violations.extend(find_unguarded_compose_focus_requester_violations(source, rel_repo))
        violations.extend(find_collect_as_state_violations(source, rel_repo))
        violations.extend(find_wear_non_voice_live_token_violations(source, rel_repo))
        violations.extend(find_world_raw_stereo_preview_violations(source, rel_repo))

    effective_native_graphics_allowlist: frozenset[str]
    if robolectric_native_graphics_allowlist is not None:
        effective_native_graphics_allowlist = frozenset(robolectric_native_graphics_allowlist)
    else:
        native_graphics_allowlist_path = (
            repo_root / ROBOLECTRIC_NATIVE_GRAPHICS_ALLOWLIST_REL_PATH
        )
        if native_graphics_allowlist_path.is_file():
            parsed_native_allowlist, native_allowlist_errors = (
                load_robolectric_native_graphics_allowlist(native_graphics_allowlist_path)
            )
            violations.extend(native_allowlist_errors)
            effective_native_graphics_allowlist = parsed_native_allowlist
        else:
            effective_native_graphics_allowlist = frozenset()

    test_dirs = [
        repo_root / rel_path
        for rel_path in APP_TEST_KOTLIN_REL_PATHS
        if (repo_root / rel_path).is_dir()
    ]
    test_files = sorted(
        (p for d in test_dirs for p in d.rglob("*.kt") if p.is_file()),
        key=lambda p: p.relative_to(repo_root).as_posix(),
    )
    test_sources: dict[str, str] = {}
    for kt_file in test_files:
        rel_repo = kt_file.relative_to(repo_root).as_posix()
        source = kt_file.read_text(encoding="utf-8")
        test_sources[rel_repo] = source
        violations.extend(find_obsolete_compose_opt_in_violations(source, rel_repo))
        violations.extend(find_collect_as_state_violations(source, rel_repo))
        violations.extend(
            find_robolectric_layout_invariant_native_graphics_violations(
                source,
                rel_repo,
                legacy_allowlist=effective_native_graphics_allowlist,
            )
        )
    if effective_native_graphics_allowlist:
        stale_allowlist_violations = find_stale_robolectric_native_graphics_allowlist_notices(
            repo_root,
            test_sources,
            effective_native_graphics_allowlist,
        )
        violations.extend(stale_allowlist_violations)
        if stale_notices is not None:
            stale_notices.extend(stale_allowlist_violations)

    violations.extend(
        find_compose_stability_config_violations(repo_root, main_sources=main_sources)
    )
    violations.extend(find_filament_effective_draw_distance_violations(main_sources))
    violations.extend(find_filament_sun_shadow_far_tier_ceiling_violations(main_sources))
    violations.extend(find_creative_studio_sheet_spec_usage_violations(main_sources))
    violations.extend(find_branded_loading_state_violations(main_sources))
    violations.extend(
        find_non_ui_root_composable_violations(
            main_sources,
            effective_ui_token_manifest.ui_kotlin_source_roots,
            effective_ui_token_manifest.non_ui_root_composable_allowlist,
            check_stale_allowlist=strict_manifest_checks,
        )
    )
    violations.extend(find_duplicate_app_and_library_kotlin_path_violations(repo_root))
    core_main_dir = repo_root / "core" / "src" / "main" / "kotlin"
    if core_main_dir.is_dir():
        for kt_file in sorted(core_main_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_repo = kt_file.relative_to(repo_root).as_posix()
            source = kt_file.read_text(encoding="utf-8")
            violations.extend(find_untyped_core_system_chat_literal_violations(source, rel_repo))
    violations.extend(find_nearby_count_leaf_isolation_violations(main_sources))
    violations.extend(find_migrated_radio_chip_picker_violations(main_sources))

    overlay_allowlist_path = repo_root / OVERLAY_ALLOWLIST_REL_PATH
    screen_catalog_path = repo_root / SCREEN_CATALOG_REL_PATH
    if overlay_allowlist_path.is_file() and screen_catalog_path.is_file():
        violations.extend(
            find_overlay_allowlist_parity_violations(
                repo_root=repo_root,
                viewer_ui_sources=viewer_ui_sources_by_repo_path,
                check_missing_entries=strict_manifest_checks,
            )
        )

    discovered_prod_roots = discover_production_kotlin_roots(repo_root)
    checked_ime_rel_paths: set[str] = set()
    for root in discovered_prod_roots:
        root_dir = root if root.is_absolute() else repo_root / root
        if not root_dir.is_dir():
            continue
        for kt_file in sorted(root_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_repo = kt_file.relative_to(repo_root).as_posix()
            if rel_repo in checked_ime_rel_paths:
                continue
            checked_ime_rel_paths.add(rel_repo)
            source = main_sources.get(rel_repo)
            if source is None:
                source = kt_file.read_text(encoding="utf-8")
            violations.extend(find_raw_ime_visibility_violations(source, rel_repo))

    return violations, len(ui_files), len(main_files)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce static Kotlin production source invariants."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, ui_count, main_count = check_repo(repo_root)
    if violations:
        for err in violations:
            sys.stderr.write(f"check_kotlin_source_invariants error: {err}\n")
        return 1

    test_count = sum(
        1
        for rel_path in TEST_KOTLIN_REL_PATHS
        if (repo_root / rel_path).is_dir()
        for p in (repo_root / rel_path).rglob("*.kt")
        if p.is_file()
    )
    print(
        f"[check_kotlin_source_invariants] OK: all 31 static Kotlin source invariant groups passed "
        f"({ui_count} UI file(s), {main_count} production file(s), {test_count} test file(s) scanned)."
    )
    return 0


_THEMED_TEXT_FIELD_CALL_RE = re.compile(r"(?<!fun )(?<![A-Za-z0-9_])ThemedTextField\s*\(")
_SEARCH_TEXT_FIELD_SIGNAL_RE = re.compile(
    r"(?:"
    r"LinkpointIcons\.Action\.Search"
    r"|Icons\.Filled\.Search"
    r"|\bvalue\s*=\s*[^\n,]*(?:search|filter|find|query)"
    r"|\btestTag\s*\([^)]*(?:search|filter|_find_)"
    r"|(?:label|placeholder|accessibilityLabel)\s*=\s*[^\n]*(?:search|filter|_find_)"
    r")",
    re.IGNORECASE,
)
_SEARCH_TEXT_FIELD_REPLACE_RE = re.compile(
    r"(?:replaceQuery|replace_input|replace_placeholder)",
    re.IGNORECASE,
)
_SEARCH_TEXT_FIELD_NON_SEARCH_QUERY_RE = re.compile(
    r"\bvalue\s*=\s*query\b",
)


def find_unconfigured_search_text_field_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Flag editable single-line search/filter/find ThemedTextField calls missing IME Search."""
    if rel_repo.endswith("/ThemedTextFields.kt") or rel_repo == "ThemedTextFields.kt":
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _THEMED_TEXT_FIELD_CALL_RE.finditer(masked):
        open_idx = masked.find("(", match.start())
        if open_idx < 0:
            continue
        end_idx = _skip_balanced_parens(masked, open_idx)
        if end_idx < 0:
            continue
        call_src = strip_kotlin_comments_preserving_strings(source[open_idx:end_idx])
        if re.search(r"\breadOnly\s*=\s*true\b", call_src):
            continue
        if not re.search(r"\bsingleLine\s*=\s*true\b", call_src):
            continue
        if "ImeAction.Search" in call_src and "KeyboardActions" in call_src:
            continue
        if re.search(r"\bkeyboardOptions\s*=", call_src):
            continue
        if _SEARCH_TEXT_FIELD_REPLACE_RE.search(call_src):
            continue
        cleaned = re.sub(r"\.filter(?:Not)?\s*\{[^}]*\}", "", call_src)
        # Bare `value = query` alone can be reused by non-search inputs (e.g., optional sound name);
        # require an additional search/filter/find signal when `value = query` is used.
        if _SEARCH_TEXT_FIELD_NON_SEARCH_QUERY_RE.search(cleaned):
            without_bare_query = _SEARCH_TEXT_FIELD_NON_SEARCH_QUERY_RE.sub("", cleaned)
            if not _SEARCH_TEXT_FIELD_SIGNAL_RE.search(without_bare_query):
                continue
        elif not _SEARCH_TEXT_FIELD_SIGNAL_RE.search(cleaned):
            continue
        line_no = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{rel_repo}:{line_no}: editable single-line search/filter/find ThemedTextField "
            "must use ThemedSearchTextField or configure KeyboardOptions(imeAction = ImeAction.Search) "
            "and KeyboardActions(onSearch = ...)"
        )
    return violations


_LAYOUT_INVARIANT_SYMBOL_RE = re.compile(
    r"\b(?:LayoutInvariantChecker|assertLayoutInvariants|Compact320dpLayoutInvariants)\b"
)
_COMPOSE_TEST_SIGNAL_RE = re.compile(
    r"\b(?:createComposeRule|createAndroidComposeRule|ComposeContentTestRule|ComposeTestRule|setContent)\b"
)
_COMPOSE_LAYOUT_BOUNDS_OR_FONT_SCALE_SIGNAL_RE = re.compile(
    r"\b(?:"
    r"getUnclippedBoundsInRoot|getBoundsInRoot|getBoundsInWindow|getAlignmentLinePosition|"
    r"assertWidthIsEqualTo|assertWidthIsAtLeast|assertHeightIsEqualTo|assertHeightIsAtLeast|"
    r"assertTouchHeightIsEqualTo|assertTouchWidthIsEqualTo|"
    r"assertTopPositionInRootIsEqualTo|assertLeftPositionInRootIsEqualTo|"
    r"assertRightPositionInRootIsEqualTo|assertBottomPositionInRootIsEqualTo|"
    r"assertPositionInRootIsEqualTo|"
    r"assertIsAbove|assertIsBelow|assertIsOnLeftOf|assertIsOnRightOf|"
    r"boundsInRoot|boundsInWindow|boundsInParent|positionInRoot|positionInWindow|"
    r"onGloballyPositioned|onSizeChanged|onPlaced|LayoutCoordinates|DpRect|"
    r"TextLayoutResult|GetTextLayoutResult|hasVisualOverflow|didOverflowWidth|"
    r"didOverflowHeight|isLineEllipsized|"
    r"fontScale|setFontScale"
    r")\b"
)
_ROBOLECTRIC_RUN_WITH_RE = re.compile(
    r"@(?:[\w.]+\.)?RunWith\s*\(\s*(?:[\w.]+\.)?(?:Parameterized)?RobolectricTestRunner::class\s*\)"
)
_NATIVE_GRAPHICS_MODE_RE = re.compile(
    r"@(?:[\w.]+\.)?GraphicsMode\s*\(\s*(?:(?:[\w.]+\.)?Mode\.)?NATIVE\s*\)"
)
_LEGACY_GRAPHICS_MODE_RE = re.compile(
    r"@(?:[\w.]+\.)?GraphicsMode\s*\([^)]*\bLEGACY\b[^)]*\)"
)
_CLASS_KEYWORD_RE = re.compile(r"\bclass\b")


def load_robolectric_native_graphics_allowlist(
    allowlist_path: Path,
) -> tuple[frozenset[str], list[str]]:
    """Load the file-path-only legacy allowlist for Robolectric native graphics mode."""
    entries: set[str] = set()
    errors: list[str] = []
    rel_display = ROBOLECTRIC_NATIVE_GRAPHICS_ALLOWLIST_REL_PATH.as_posix()
    for line_no, raw_line in enumerate(
        allowlist_path.read_text(encoding="utf-8").splitlines(),
        start=1,
    ):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        if any(ch.isspace() for ch in stripped):
            errors.append(
                f"{rel_display}:{line_no}: allowlist entries must be repo-relative file paths "
                f"only (no numeric count ceilings or whitespace): {stripped!r}"
            )
            continue
        normalized = Path(stripped).as_posix()
        if normalized in entries:
            errors.append(f"{rel_display}:{line_no}: duplicate allowlist entry: {normalized}")
            continue
        entries.add(normalized)
    return frozenset(entries), errors


def _requires_robolectric_native_graphics(masked: str) -> bool:
    """Return True if a masked Kotlin test source requires class-level NATIVE graphics mode."""
    if _LAYOUT_INVARIANT_SYMBOL_RE.search(masked):
        return True
    return bool(
        _COMPOSE_TEST_SIGNAL_RE.search(masked)
        and _COMPOSE_LAYOUT_BOUNDS_OR_FONT_SCALE_SIGNAL_RE.search(masked)
    )


def _annotation_block_start_before(masked: str, pos: int) -> int:
    """Return the start offset of contiguous class annotations immediately preceding pos."""
    block_start = pos
    cursor = pos
    while cursor > 0:
        line_start = masked.rfind("\n", 0, cursor)
        prev_line_end = cursor
        if line_start < 0:
            line_start = 0
        else:
            line_start += 1
        line_text = masked[line_start:prev_line_end].strip()
        if not line_text:
            if line_start == 0:
                break
            cursor = line_start - 1
            continue
        if line_text.startswith("@"):
            block_start = line_start
            if line_start == 0:
                break
            cursor = line_start - 1
            continue
        # Handle closing lines of multi-line annotations above @RunWith (e.g. @Config(\n...\n)).
        if line_text.endswith(")"):
            # Walk back to matching '('
            depth = 0
            idx = prev_line_end - 1
            while idx >= 0:
                ch = masked[idx]
                if ch == ")":
                    depth += 1
                elif ch == "(":
                    depth -= 1
                    if depth == 0:
                        break
                idx -= 1
            if depth == 0 and idx >= 0:
                open_line_start = masked.rfind("\n", 0, idx)
                open_line_start = 0 if open_line_start < 0 else open_line_start + 1
                if masked[open_line_start:idx].strip().startswith("@"):
                    block_start = open_line_start
                    if open_line_start == 0:
                        break
                    cursor = open_line_start - 1
                    continue
        break
    return block_start


def find_robolectric_layout_invariant_native_graphics_violations(
    source: str,
    rel_repo: str,
    *,
    legacy_allowlist: Collection[str] | None = None,
) -> list[str]:
    """Require class-level @GraphicsMode(GraphicsMode.Mode.NATIVE) on Robolectric layout/fontScale suites."""
    masked = mask_kotlin_strings_and_comments_fast(source)
    if not _requires_robolectric_native_graphics(masked):
        return []
    run_with_matches = list(_ROBOLECTRIC_RUN_WITH_RE.finditer(masked))
    if not run_with_matches:
        return []
    if legacy_allowlist and rel_repo in legacy_allowlist:
        return []

    violations: list[str] = []
    for legacy_match in _LEGACY_GRAPHICS_MODE_RE.finditer(masked):
        line_no = source.count("\n", 0, legacy_match.start()) + 1
        violations.append(
            f"{rel_repo}:{line_no}: Robolectric layout/bounds/fontScale test must not use "
            "@GraphicsMode(GraphicsMode.Mode.LEGACY) (use class-level @GraphicsMode(GraphicsMode.Mode.NATIVE) "
            "so real native font metrics are measured)"
        )

    for rw_match in run_with_matches:
        block_start = _annotation_block_start_before(masked, rw_match.start())
        class_match = _CLASS_KEYWORD_RE.search(masked, rw_match.end())
        header_end = class_match.start() if class_match else len(masked)
        header_masked = masked[block_start:header_end]
        if _NATIVE_GRAPHICS_MODE_RE.search(header_masked):
            continue
        if _LEGACY_GRAPHICS_MODE_RE.search(header_masked):
            continue
        line_no = source.count("\n", 0, rw_match.start()) + 1
        violations.append(
            f"{rel_repo}:{line_no}: Robolectric layout/bounds/fontScale test class must declare "
            "class-level @GraphicsMode(GraphicsMode.Mode.NATIVE) (add 'import org.robolectric.annotation.GraphicsMode' "
            "and '@GraphicsMode(GraphicsMode.Mode.NATIVE)' so real native font metrics are measured)"
        )

    return violations


def find_stale_robolectric_native_graphics_allowlist_notices(
    repo_root: Path,
    test_sources: Mapping[str, str],
    allowlist: Collection[str],
) -> list[str]:
    """Return violations for allowlisted files that were migrated or deleted."""
    notices: list[str] = []
    allowlist_rel = ROBOLECTRIC_NATIVE_GRAPHICS_ALLOWLIST_REL_PATH.as_posix()
    for rel_path in sorted(set(allowlist)):
        source = test_sources.get(rel_path)
        if source is None:
            file_path = repo_root / rel_path
            if not file_path.is_file():
                notices.append(
                    f"{rel_path}: stale native-graphics allowlist entry (file no longer exists); "
                    f"prune from {allowlist_rel}"
                )
                continue
            source = file_path.read_text(encoding="utf-8")
        if not find_robolectric_layout_invariant_native_graphics_violations(
            source,
            rel_path,
            legacy_allowlist=(),
        ):
            notices.append(
                f"{rel_path}: stale native-graphics allowlist entry (already compliant with "
                f"class-level @GraphicsMode(GraphicsMode.Mode.NATIVE)); prune from {allowlist_rel}"
            )
    return notices


_UNTYPED_CORE_SYSTEM_CHAT_LITERAL_RE = re.compile(
    r"(?<!fun )(?<![A-Za-z0-9_])(?:system|onSystemMessage|logSystem)\s*\(\s*\""
)


def find_untyped_core_system_chat_literal_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Reject untyped string-literal system chat emissions in core/src/main/kotlin/."""
    stripped = strip_kotlin_comments_preserving_strings(source)
    violations: list[str] = []
    for match in _UNTYPED_CORE_SYSTEM_CHAT_LITERAL_RE.finditer(stripped):
        line_no = stripped.count("\n", 0, match.start()) + 1
        violations.append(
            f"{rel_repo}:{line_no}: untyped system chat string literal is forbidden in :core; "
            "emit a typed SystemChatReason (or SystemChatReason.RawServerNotice for simulator text)"
        )
    return violations


_NEARBY_COLLECT_RE = re.compile(
    r"\b(?:visibleNearby|nearby)\s*\.\s*collectAsState(?:WithLifecycle)?\s*\("
)

_NEARBY_LEAF_ISOLATION_CONTRACTS: tuple[tuple[str, str, str], ...] = (
    (
        "app/src/main/kotlin/app/linkpoint/viewer/ui/PeopleScreens.kt",
        "PeopleHubScreen",
        "PeopleHubTabBar(",
    ),
    (
        "app/src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveNonWorldSplitHost.kt",
        "NonWorldDetailSidePane",
        "NonWorldDetailSummaryLine(",
    ),
    (
        "app/src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveNonWorldSplitHost.kt",
        "PersistentRadarMapPane",
        "PersistentRadarMapCensusLabel(",
    ),
)


def _extract_kotlin_fun_body(masked: str, fun_name: str) -> tuple[str, int] | None:
    """Return `(body_text, body_start_offset)` for a top-level Kotlin function block."""
    decl_re = re.compile(rf"\bfun\s+{re.escape(fun_name)}\s*\(")
    match = decl_re.search(masked)
    if not match:
        return None
    paren_depth = 0
    idx = match.end() - 1
    length = len(masked)
    while idx < length:
        ch = masked[idx]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            paren_depth -= 1
            if paren_depth == 0:
                idx += 1
                break
        idx += 1
    brace_start = masked.find("{", idx)
    if brace_start < 0:
        return None
    brace_depth = 0
    cursor = brace_start
    while cursor < length:
        ch = masked[cursor]
        if ch == "{":
            brace_depth += 1
        elif ch == "}":
            brace_depth -= 1
            if brace_depth == 0:
                return masked[brace_start : cursor + 1], brace_start
        cursor += 1
    return None


def find_nearby_count_leaf_isolation_violations(
    main_sources: dict[str, str],
) -> list[str]:
    """Ensure PeopleHubScreen, NonWorldDetailSidePane, and PersistentRadarMapPane isolate nearby reads in leaf composables."""
    violations: list[str] = []
    for rel_path, fun_name, required_delegate in _NEARBY_LEAF_ISOLATION_CONTRACTS:
        source = main_sources.get(rel_path)
        if source is None:
            continue
        masked = mask_kotlin_strings_and_comments_fast(source)
        extracted = _extract_kotlin_fun_body(masked, fun_name)
        if extracted is None:
            continue
        body_masked, body_start = extracted
        for collect_match in _NEARBY_COLLECT_RE.finditer(body_masked):
            line_no = source.count("\n", 0, body_start + collect_match.start()) + 1
            violations.append(
                f"{rel_path}:{line_no}: {fun_name} root must not directly collect nearby/visibleNearby "
                f"(delegate count reads to {required_delegate.rstrip('(')} with derivedStateOf)"
            )
        if required_delegate not in body_masked:
            line_no = source.count("\n", 0, body_start) + 1
            violations.append(
                f"{rel_path}:{line_no}: {fun_name} must delegate nearby count reads to {required_delegate.rstrip('(')}"
            )
    return violations


_THEMED_CHIP_CALL_RE = re.compile(r"\bThemedChip\s*\(")
_CHIP_SELECTED_ARG_RE = re.compile(r"\bselected\s*=")
_CHIP_SELECTED_FALSE_RE = re.compile(r"\bselected\s*=\s*false\b")
_CHIP_RADIO_ROLE_RE = re.compile(r"\brole\s*=\s*Role\.RadioButton\b")

_MIGRATED_RADIO_CHIP_PICKER_CONTRACTS: tuple[tuple[str, tuple[str, ...]], ...] = (
    (
        "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioLegacyMaterialSection.kt",
        ("ThemedSingleSelectChipGroup(",),
    ),
    (
        "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioPbrSection.kt",
        ("ThemedSingleSelectChipGroup(",),
    ),
    (
        "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioFoliageSection.kt",
        ("ThemedRadioChipGroup(", "selectableGroup("),
    ),
    (
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SecurityBiometricSettingsPanel.kt",
        ("ThemedSingleSelectChipGroup(",),
    ),
    (
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SettingsAvatarNameplatesSection.kt",
        ("ThemedSingleSelectChipGroup(",),
    ),
    (
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SettingsOverheadChatBubblesSection.kt",
        ("ThemedSingleSelectChipGroup(",),
    ),
    (
        "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/GroupRosterPanel.kt",
        ("ThemedRadioChipGroup(",),
    ),
    (
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldCameraControlsSheet.kt",
        ("ThemedRadioChipGroup(",),
    ),
    (
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldAoDanceDeckPane.kt",
        ("ThemedSingleSelectChipGroup(",),
    ),
    (
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/MarketplaceListingsView.kt",
        ("selectableGroup(",),
    ),
    (
        "app/src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsCaptureTab.kt",
        ("ThemedSingleSelectChipGroup(", "ThemedRadioChipGroup("),
    ),
)


def _extract_balanced_call_args(text: str, open_paren_index: int) -> tuple[str, int] | None:
    depth = 0
    idx = open_paren_index
    length = len(text)
    while idx < length:
        ch = text[idx]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return text[open_paren_index : idx + 1], idx + 1
        idx += 1
    return None


def find_migrated_radio_chip_picker_violations(
    main_sources: dict[str, str],
) -> list[str]:
    """Ensure migrated single-select chip pickers keep radio chip group semantics and do not regress to untyped ThemedChip(selected = ...)."""
    violations: list[str] = []
    for rel_path, required_primitives in _MIGRATED_RADIO_CHIP_PICKER_CONTRACTS:
        source = main_sources.get(rel_path)
        if source is None:
            continue
        masked = mask_kotlin_strings_and_comments_fast(source)
        if not any(primitive in masked for primitive in required_primitives):
            violations.append(
                f"{rel_path}:1: migrated radio chip picker file must use one of "
                f"{', '.join(p.rstrip('(') for p in required_primitives)}"
            )
        for match in _THEMED_CHIP_CALL_RE.finditer(masked):
            extracted = _extract_balanced_call_args(masked, match.end() - 1)
            if extracted is None:
                continue
            call_masked, call_end = extracted
            if not _CHIP_SELECTED_ARG_RE.search(call_masked):
                continue
            if _CHIP_SELECTED_FALSE_RE.search(call_masked):
                continue
            if _CHIP_RADIO_ROLE_RE.search(call_masked):
                continue
            raw_call = source[match.start() : call_end]
            if (
                rel_path.endswith("/MarketplaceListingsView.kt")
                and '"marketplace_sort_stock"' in raw_call
            ):
                continue
            line_no = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{rel_path}:{line_no}: ungrouped untyped ThemedChip(selected = ...) is forbidden in "
                "migrated radio picker files (use ThemedRadioChipGroup/ThemedSingleSelectChipGroup "
                "or pass role = Role.RadioButton inside Modifier.selectableGroup())"
            )
    return violations


RAW_RUN_CATCHING_UI_COROUTINE_ROOTS: frozenset[str] = frozenset(
    {
        "app/src/main/kotlin/app/linkpoint/viewer/ui",
        "feature-social/src/main/kotlin/app/linkpoint/viewer/ui",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui",
    }
)

_UI_COROUTINE_BLOCK_RE = re.compile(
    r"\b(?:[A-Za-z_]\w*Scope|scope)\s*\.\s*launch\b|\bwithContext\b"
)
_RAW_RUN_CATCHING_RE = re.compile(r"\brunCatching\b(?:\s*<[^>\n]+>)?\s*\{")


def find_raw_run_catching_in_ui_coroutines_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Flag raw Kotlin runCatching { ... } inside scope.launch or withContext blocks in UI modules."""
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "runCatching" not in masked:
        return []
    length = len(masked)
    coroutine_spans: list[tuple[int, int]] = []
    for match in _UI_COROUTINE_BLOCK_RE.finditer(masked):
        idx = match.end()
        while idx < length and masked[idx].isspace():
            idx += 1
        if idx < length and masked[idx] == "(":
            end_paren = _skip_balanced_parens(masked, idx)
            if end_paren < 0:
                continue
            idx = end_paren
            while idx < length and masked[idx].isspace():
                idx += 1
        if idx < length and masked[idx] == "{":
            depth = 0
            cursor = idx
            while cursor < length:
                ch = masked[cursor]
                if ch == "{":
                    depth += 1
                elif ch == "}":
                    depth -= 1
                    if depth == 0:
                        coroutine_spans.append((idx, cursor))
                        break
                cursor += 1
    if not coroutine_spans:
        return []

    violations: list[str] = []
    for rc_match in _RAW_RUN_CATCHING_RE.finditer(masked):
        pos = rc_match.start()
        if any(start <= pos <= end for start, end in coroutine_spans):
            line_no = source.count("\n", 0, pos) + 1
            violations.append(
                f"{rel_repo}:{line_no}: raw runCatching inside coroutine launch/withContext block "
                "swallows CancellationException (use app.linkpoint.core.util.runCatchingCancellable instead)"
            )
    return violations


_COMPOSITION_LOCAL_PROVIDER_CALL_RE = re.compile(
    r"(?<!fun )(?<![A-Za-z0-9_])CompositionLocalProvider\s*\("
)
_FROSTED_HOST_RESET_RE = re.compile(r"\bLocalFrostedBackdropHost\s+provides\s+false\b")
_AERO_GLOSS_HOST_RESET_RE = re.compile(r"\bLocalAeroGlossHost\s+provides\s+false\b")
_FROSTED_COMPOSITE_ENVELOPE_RESET_RE = re.compile(
    r"\bLocalFrostedCompositeEnvelope\s+provides\s+emptyList\s*(?:<[^>]*>\s*)?\(\s*\)"
)
_INSIDE_MODAL_WINDOW_TRUE_RE = re.compile(r"\bLocalInsideModalWindow\s+provides\s+true\b")
_STANDALONE_MODAL_SURFACE_SCOPE_CALL_RE = re.compile(
    r"(?<!fun )(?<![A-Za-z0-9_])ProvideStandaloneModalSurfaceScope\b"
)
_SPREAD_IDENT_RE = re.compile(r"\*\s*([A-Za-z_][A-Za-z0-9_]*)\b")


def _resolve_provider_effective_args(masked: str, match_start: int, call_args: str) -> str:
    parts = [call_args]
    prefix = masked[:match_start]
    for spread_match in _SPREAD_IDENT_RE.finditer(call_args):
        var_name = spread_match.group(1)
        decl_matches = list(
            re.finditer(rf"\b(?:val|var)\s+{re.escape(var_name)}\b", prefix)
        )
        if decl_matches:
            parts.append(prefix[decl_matches[-1].start() :])
    return "\n".join(parts)


def find_frosted_host_reset_missing_aero_gloss_reset_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Flag incomplete frosted backdrop resets and modal window providers missing backdrop resets."""
    if (
        "LocalFrostedBackdropHost" not in source
        and "LocalInsideModalWindow" not in source
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if (
        not _FROSTED_HOST_RESET_RE.search(masked)
        and not _INSIDE_MODAL_WINDOW_TRUE_RE.search(masked)
    ):
        return []
    violations: list[str] = []
    for match in _COMPOSITION_LOCAL_PROVIDER_CALL_RE.finditer(masked):
        open_idx = masked.find("(", match.start())
        if open_idx < 0:
            continue
        end_idx = _skip_balanced_parens(masked, open_idx)
        if end_idx < 0:
            continue
        call_args = masked[open_idx:end_idx]
        effective_args = _resolve_provider_effective_args(masked, match.start(), call_args)
        has_frosted_reset = bool(_FROSTED_HOST_RESET_RE.search(effective_args))
        has_aero_reset = bool(_AERO_GLOSS_HOST_RESET_RE.search(effective_args))
        has_envelope_reset = bool(_FROSTED_COMPOSITE_ENVELOPE_RESET_RE.search(effective_args))
        has_modal_window = bool(_INSIDE_MODAL_WINDOW_TRUE_RE.search(effective_args))
        line_no = source.count("\n", 0, match.start()) + 1

        if has_frosted_reset:
            missing: list[str] = []
            if not has_aero_reset:
                missing.append("LocalAeroGlossHost provides false")
            if not has_envelope_reset:
                missing.append("LocalFrostedCompositeEnvelope provides emptyList()")
            if missing:
                violations.append(
                    f"{rel_repo}:{line_no}: CompositionLocalProvider resets "
                    "LocalFrostedBackdropHost provides false without also resetting "
                    + " and ".join(missing)
                )

        if has_modal_window and not (
            has_frosted_reset and has_aero_reset and has_envelope_reset
        ):
            pos = end_idx
            while pos < len(masked) and masked[pos].isspace():
                pos += 1
            body = ""
            if pos < len(masked) and masked[pos] == "{":
                body_end = _skip_balanced_braces(masked, pos)
                if body_end > pos:
                    body = masked[pos:body_end]
            if not _STANDALONE_MODAL_SURFACE_SCOPE_CALL_RE.search(body):
                violations.append(
                    f"{rel_repo}:{line_no}: CompositionLocalProvider sets "
                    "LocalInsideModalWindow provides true without wrapping its body in "
                    "ProvideStandaloneModalSurfaceScope or resetting "
                    "LocalFrostedBackdropHost provides false, "
                    "LocalAeroGlossHost provides false, and "
                    "LocalFrostedCompositeEnvelope provides emptyList()"
                )
    return violations


DOUBLE_SCALED_COMPACT_HEADER_RESERVE_ALLOWLIST: frozenset[str] = frozenset()

UNGUARDED_SHEET_STATE_WITH_CAN_DISMISS_ALLOWLIST: frozenset[str] = frozenset()

NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST: frozenset[str] = frozenset(
    {
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/ChangeThumbnailSheet.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryCreateMenuSheet.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/PostUnpackTriageSheet.kt",
        "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/TryOnSandboxUi.kt",
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/BackupRestoreResetSection.kt",
        "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/PreTeleportReadinessSheet.kt",
    }
)

ADAPTIVE_DIALOG_LIST_WITHOUT_RESERVE_ALLOWLIST: frozenset[str] = frozenset(
    {
        "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioObjectTab.kt",
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/AltAccountSwitcherDialog.kt",
        "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ControllerMappingDiagram.kt",
    }
)

_COMPACT_BODY_HEADER_RESERVE_ARG_RE = re.compile(r"\bcompactBodyHeaderReserve\s*=")
_CURRENT_EFFECTIVE_FONT_SCALE_RE = re.compile(r"\bcurrentEffectiveFontScale\s*\(")
_THEMED_BOTTOM_SHEET_CALL_RE = re.compile(r"\bThemedBottomSheet\s*\(")
_THEMED_DIALOG_CALL_RE = re.compile(r"\bThemedDialog\s*\(")
_CAN_DISMISS_NAMED_ARG_RE = re.compile(r"^\s*canDismiss\s*=")
_SHEET_STATE_NAMED_ARG_RE = re.compile(r"^\s*sheetState\s*=\s*(.+?)\s*$", re.DOTALL)
_SCROLLABLE_BODY_FALSE_ARG_RE = re.compile(r"^\s*scrollableBody\s*=\s*false\b")
_COMPACT_RESERVE_NAMED_ARG_RE = re.compile(r"^\s*compactBodyHeaderReserve\s*=")
_REMEMBER_MODAL_SHEET_STATE_RE = re.compile(r"\brememberModalBottomSheetState\s*\(")
_CONFIRM_VALUE_CHANGE_ARG_RE = re.compile(r"\bconfirmValueChange\s*=")
_SIMPLE_IDENT_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")
_FUN_NAME_CALL_RE = re.compile(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*\(")
_COMPACT_HEIGHT_ADAPTIVE_FALSE_ARG_RE = re.compile(r"^\s*compactHeightScrollAdaptive\s*=\s*false\b")
_TITLE_NAMED_ARG_RE = re.compile(r"^\s*title\s*=\s*(?!null\b)")
_FOOTER_NAMED_ARG_RE = re.compile(r"^\s*footer\s*=\s*(?!null\b)")
_CONTENT_NAMED_ARG_RE = re.compile(r"^\s*content\s*=")
_INNER_VERTICAL_SCROLL_RE = re.compile(r"\bverticalScroll\s*\(")


def _extract_named_arg_value_end(text: str, value_start: int) -> int:
    """Return index of the top-level comma or closing paren ending a named argument value."""
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0
    idx = value_start
    length = len(text)
    while idx < length:
        ch = text[idx]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                return idx
            paren_depth -= 1
        elif ch == "{":
            brace_depth += 1
        elif ch == "}":
            brace_depth = max(0, brace_depth - 1)
        elif ch == "[":
            bracket_depth += 1
        elif ch == "]":
            bracket_depth = max(0, bracket_depth - 1)
        elif ch == "," and paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
            return idx
        idx += 1
    return length


def find_double_scaled_compact_header_reserve_violations(
    source: str,
    rel_repo: str,
    allowlist: Collection[str] = DOUBLE_SCALED_COMPACT_HEADER_RESERVE_ALLOWLIST,
) -> list[str]:
    """Flag compactBodyHeaderReserve arguments multiplied by currentEffectiveFontScale()."""
    if rel_repo in allowlist:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "compactBodyHeaderReserve" not in masked or "currentEffectiveFontScale" not in masked:
        return []
    violations: list[str] = []
    for match in _COMPACT_BODY_HEADER_RESERVE_ARG_RE.finditer(masked):
        value_end = _extract_named_arg_value_end(masked, match.end())
        expr = masked[match.end() : value_end]
        if _CURRENT_EFFECTIVE_FONT_SCALE_RE.search(expr):
            line_no = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{rel_repo}:{line_no}: compactBodyHeaderReserve must not be multiplied by "
                "currentEffectiveFontScale() (resolveEffectiveCompactMinBodyHeight already scales by fontScale)"
            )
    return violations


def _is_guarded_remember_modal_sheet_state_call(masked: str, call_match: re.Match[str]) -> bool:
    """Return True if a rememberModalBottomSheetState(...) call supplies confirmValueChange."""
    open_paren = call_match.end() - 1
    extracted = _extract_balanced_call_args(masked, open_paren)
    if extracted is None:
        return True
    call_args, call_end = extracted
    if _CONFIRM_VALUE_CHANGE_ARG_RE.search(call_args):
        return True
    # Also allow trailing lambda confirmValueChange: rememberModalBottomSheetState(...) { ... }
    pos = call_end
    while pos < len(masked) and masked[pos].isspace():
        pos += 1
    return pos < len(masked) and masked[pos] == "{"


def find_unguarded_sheet_state_with_can_dismiss_violations(
    source: str,
    rel_repo: str,
    allowlist: Collection[str] = UNGUARDED_SHEET_STATE_WITH_CAN_DISMISS_ALLOWLIST,
) -> list[str]:
    """Flag unguarded rememberModalBottomSheetState passed into ThemedBottomSheet when canDismiss is present."""
    if rel_repo in allowlist:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if (
        "ThemedBottomSheet" not in masked
        or "canDismiss" not in masked
        or "rememberModalBottomSheetState" not in masked
    ):
        return []
    violations: list[str] = []
    for match in _THEMED_BOTTOM_SHEET_CALL_RE.finditer(masked):
        extracted = _extract_balanced_call_args(masked, match.end() - 1)
        if extracted is None:
            continue
        call_args_wrapped, _ = extracted
        args_inner = call_args_wrapped[1:-1]
        top_args = [seg for _, seg in _split_top_level_commas(args_inner)]
        has_can_dismiss = any(_CAN_DISMISS_NAMED_ARG_RE.match(arg) for arg in top_args)
        if not has_can_dismiss:
            continue
        sheet_state_expr: str | None = None
        for arg in top_args:
            ss_match = _SHEET_STATE_NAMED_ARG_RE.match(arg)
            if ss_match:
                sheet_state_expr = ss_match.group(1).strip()
                break
        if not sheet_state_expr or sheet_state_expr == "null":
            continue
        inline_match = _REMEMBER_MODAL_SHEET_STATE_RE.search(sheet_state_expr)
        if inline_match is not None:
            if not _is_guarded_remember_modal_sheet_state_call(sheet_state_expr, inline_match):
                line_no = source.count("\n", 0, match.start()) + 1
                violations.append(
                    f"{rel_repo}:{line_no}: unguarded rememberModalBottomSheetState passed to "
                    "ThemedBottomSheet alongside canDismiss (omit sheetState or use "
                    "rememberGuardedThemedBottomSheetState)"
                )
            continue
        if _SIMPLE_IDENT_RE.match(sheet_state_expr):
            decl_re = re.compile(
                rf"\b(?:val|var)\s+{re.escape(sheet_state_expr)}\s*(?::[^=]+)?=\s*"
                r"rememberModalBottomSheetState\s*\("
            )
            decl_matches = list(decl_re.finditer(masked, 0, match.start()))
            if not decl_matches:
                continue
            latest_decl = decl_matches[-1]
            call_match = _REMEMBER_MODAL_SHEET_STATE_RE.search(masked, latest_decl.start())
            if call_match is not None and not _is_guarded_remember_modal_sheet_state_call(
                masked, call_match
            ):
                line_no = source.count("\n", 0, match.start()) + 1
                violations.append(
                    f"{rel_repo}:{line_no}: unguarded rememberModalBottomSheetState '{sheet_state_expr}' "
                    "passed to ThemedBottomSheet alongside canDismiss (omit sheetState or use "
                    "rememberGuardedThemedBottomSheetState)"
                )
    return violations


def find_adaptive_dialog_list_without_reserve_violations(
    source: str,
    rel_repo: str,
    allowlist: Collection[str] = ADAPTIVE_DIALOG_LIST_WITHOUT_RESERVE_ALLOWLIST,
) -> list[str]:
    """Flag scrollableBody = false ThemedDialog calls using adaptiveDialogListHeight without compactBodyHeaderReserve."""
    if rel_repo in allowlist:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "ThemedDialog" not in masked or "adaptiveDialogListHeight" not in masked:
        return []

    # Collect local function bodies in this file that reference adaptiveDialogListHeight
    # so delegated dialog content composables (e.g. UiSoundInventoryPickerUnlockedContent) are covered.
    helper_funs_using_adaptive_height: set[str] = set()
    for fun_match in re.finditer(r"\bfun\s+(?:<[^>]+>\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*\(", masked):
        fun_name = fun_match.group(1)
        extracted_fun = _extract_kotlin_fun_body(masked, fun_name)
        if extracted_fun is not None and "adaptiveDialogListHeight" in extracted_fun[0]:
            helper_funs_using_adaptive_height.add(fun_name)

    violations: list[str] = []
    for match in _THEMED_DIALOG_CALL_RE.finditer(masked):
        extracted = _extract_balanced_call_args(masked, match.end() - 1)
        if extracted is None:
            continue
        call_args_wrapped, call_end = extracted
        args_inner = call_args_wrapped[1:-1]
        top_args = [seg for _, seg in _split_top_level_commas(args_inner)]
        if not any(_SCROLLABLE_BODY_FALSE_ARG_RE.match(arg) for arg in top_args):
            continue
        if any(_COMPACT_RESERVE_NAMED_ARG_RE.match(arg) for arg in top_args):
            continue
        body_region = args_inner
        pos = call_end
        while pos < len(masked) and masked[pos].isspace():
            pos += 1
        if pos < len(masked) and masked[pos] == "{":
            brace_end = _skip_balanced_braces(masked, pos)
            if brace_end >= 0:
                body_region += "\n" + masked[pos:brace_end]
        uses_adaptive_height = "adaptiveDialogListHeight" in body_region or any(
            called_match.group(1) in helper_funs_using_adaptive_height
            for called_match in _FUN_NAME_CALL_RE.finditer(body_region)
        )
        if uses_adaptive_height:
            line_no = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{rel_repo}:{line_no}: ThemedDialog(scrollableBody = false) calling "
                "adaptiveDialogListHeight must declare compactBodyHeaderReserve so pinned chrome "
                "unpins before lists starve on compact or IME viewports"
            )
    return violations


def _find_non_adaptive_bottom_sheet_chrome_sites(source: str, rel_repo: str) -> list[str]:
    """Return violations for ThemedBottomSheet calls combining compactHeightScrollAdaptive = false with pinned title+footer or inner verticalScroll."""
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "ThemedBottomSheet" not in masked or "compactHeightScrollAdaptive" not in masked:
        return []
    violations: list[str] = []
    for match in _THEMED_BOTTOM_SHEET_CALL_RE.finditer(masked):
        extracted = _extract_balanced_call_args(masked, match.end() - 1)
        if extracted is None:
            continue
        call_args_wrapped, call_end = extracted
        args_inner = call_args_wrapped[1:-1]
        top_args = [seg for _, seg in _split_top_level_commas(args_inner)]
        if not any(_COMPACT_HEIGHT_ADAPTIVE_FALSE_ARG_RE.match(arg) for arg in top_args):
            continue
        has_title = any(_TITLE_NAMED_ARG_RE.match(arg) for arg in top_args)
        has_footer = any(_FOOTER_NAMED_ARG_RE.match(arg) for arg in top_args)
        body_parts = [arg for arg in top_args if _CONTENT_NAMED_ARG_RE.match(arg)]
        pos = call_end
        while pos < len(masked) and masked[pos].isspace():
            pos += 1
        if pos < len(masked) and masked[pos] == "{":
            brace_end = _skip_balanced_braces(masked, pos)
            if brace_end >= 0:
                body_parts.append(masked[pos:brace_end])
        body_region = "\n".join(body_parts)
        has_inner_vertical_scroll = _INNER_VERTICAL_SCROLL_RE.search(body_region) is not None
        if (has_title and has_footer) or has_inner_vertical_scroll:
            reasons: list[str] = []
            if has_title and has_footer:
                reasons.append("pinned title + footer")
            if has_inner_vertical_scroll:
                reasons.append("inner verticalScroll")
            line_no = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{rel_repo}:{line_no}: ThemedBottomSheet(compactHeightScrollAdaptive = false) "
                f"combines {' and '.join(reasons)} (use scrollableBody = true with "
                "compactHeightScrollAdaptive = true so compact/IME viewports unpin chrome)"
            )
    return violations


def find_non_adaptive_bottom_sheet_chrome_violations(
    source: str,
    rel_repo: str,
    allowlist: Collection[str] = NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST,
) -> list[str]:
    """Flag ThemedBottomSheet calls combining compactHeightScrollAdaptive = false with pinned title+footer or inner verticalScroll."""
    if rel_repo in allowlist:
        return []
    return _find_non_adaptive_bottom_sheet_chrome_sites(source, rel_repo)


def find_stale_non_adaptive_bottom_sheet_chrome_allowlist_entries(
    ui_sources: Mapping[str, str],
    ui_display_paths: Mapping[str, str],
    allowlist: Collection[str] = NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST,
) -> list[str]:
    """Flag allowlisted files that no longer exist or have zero non-adaptive bottom sheet chrome sites."""
    by_repo_path: dict[str, str] = {}
    for key, source in ui_sources.items():
        rel_repo = ui_display_paths.get(key, key)
        by_repo_path[rel_repo] = source
    violations: list[str] = []
    for rel_path in sorted(allowlist):
        source = by_repo_path.get(rel_path)
        if source is None:
            violations.append(
                f"{rel_path}: stale NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST entry "
                "(file not found under scanned UI roots; remove it)"
            )
        elif not _find_non_adaptive_bottom_sheet_chrome_sites(source, rel_path):
            violations.append(
                f"{rel_path}: stale NON_ADAPTIVE_BOTTOM_SHEET_CHROME_ALLOWLIST entry "
                "(0 matching ThemedBottomSheet sites remaining; remove it)"
            )
    return violations


WEAR_VOICE_LIVE_ALLOWED_FILES: frozenset[str] = frozenset(
    {
        "wear/src/main/kotlin/app/linkpoint/wear/ui/WearStatusPalette.kt",
        "wear/src/main/kotlin/app/linkpoint/wear/ui/WearOverviewScreen.kt",
        "wear/src/main/kotlin/app/linkpoint/wear/tile/LinkpointTileService.kt",
    }
)

_WEAR_VOICE_LIVE_TOKEN_RE = re.compile(
    r"\b(?:voiceLive|onVoiceLive|voiceLiveArgb|onVoiceLiveArgb|VOICE_LIVE_ARGB|ON_VOICE_LIVE_ARGB)\b"
)


def find_wear_non_voice_live_token_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Forbid voiceLive/onVoiceLive token usage in Wear production files outside voice-control surfaces."""
    if not rel_repo.startswith("wear/src/main/kotlin/"):
        return []
    if rel_repo in WEAR_VOICE_LIVE_ALLOWED_FILES:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _WEAR_VOICE_LIVE_TOKEN_RE.finditer(masked):
        line_no = source.count("\n", 0, match.start()) + 1
        token = match.group(0)
        violations.append(
            f"{rel_repo}:{line_no}: non-voice Wear surface must not reference `{token}` "
            "(use semantic `positive`/`confirm`/`active` palette roles instead)"
        )
    return violations


WORLD_STEREO_PREFERENCE_OWNER_FILES: frozenset[str] = frozenset(
    {
        "world/src/main/kotlin/app/linkpoint/viewer/world/BaseWorldRenderEngine.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRenderEngine.kt",
    }
)

WORLD_STEREO_PURE_POLICY_PARAM_FILES: frozenset[str] = frozenset(
    {
        "world/src/main/kotlin/app/linkpoint/viewer/world/CameraPassthroughPolicy.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/OffscreenHiResSnapshotCapture.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/RefractionPass.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldLookCompareDelegate.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererViewQualityHelpers.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesLocalProbeCapturePass.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesPlanarMirrorPass.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWaterPlanarReflectionPass.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/shared/CubemapCaptureCoordinator.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/shared/SharedProjectedWorldLabelCoordinator.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/shared/ViewportGizmoController.kt",
    }
)

_RAW_STEREO_VALUE_READ_RE = re.compile(r"(?<![\w.])stereoPreviewEnabled(?!\s*[:=])")
_QUALIFIED_STEREO_READ_RE = re.compile(r"\.\s*stereoPreviewEnabled\b")
_SELF_ASSIGN_STEREO_NAMED_ARG_RE = re.compile(r"stereoPreviewEnabled\s*=\s*stereoPreviewEnabled\b")


def find_world_raw_stereo_preview_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Forbid raw stereoPreviewEnabled reads in internal world renderer code outside BaseWorldRenderEngine."""
    prefix = "world/src/main/kotlin/app/linkpoint/viewer/world/"
    if not rel_repo.startswith(prefix):
        return []
    if rel_repo in WORLD_STEREO_PREFERENCE_OWNER_FILES:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "stereoPreviewEnabled" not in masked:
        return []
    violations: list[str] = []
    is_pure_policy = rel_repo in WORLD_STEREO_PURE_POLICY_PARAM_FILES
    lines = masked.splitlines()
    for idx, line in enumerate(lines, start=1):
        if _SELF_ASSIGN_STEREO_NAMED_ARG_RE.search(line):
            if not is_pure_policy:
                violations.append(
                    f"{rel_repo}:{idx}: internal renderer code must not pass raw `stereoPreviewEnabled` "
                    "(use frame-scoped `activeFrameEffectiveStereoActive` or `isEffectiveStereoPreviewActive()`)"
                )
            continue
        if _QUALIFIED_STEREO_READ_RE.search(line):
            violations.append(
                f"{rel_repo}:{idx}: internal renderer code must not read `.stereoPreviewEnabled` "
                "(use frame-scoped `activeFrameEffectiveStereoActive` or `isEffectiveStereoPreviewActive()`)"
            )
            continue
        if not is_pure_policy and _RAW_STEREO_VALUE_READ_RE.search(line):
            violations.append(
                f"{rel_repo}:{idx}: internal renderer code must not read raw `stereoPreviewEnabled` "
                "(use frame-scoped `activeFrameEffectiveStereoActive` or `isEffectiveStereoPreviewActive()`)"
            )
    if rel_repo == "world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWaterPlanarReflectionPass.kt":
        marker = "internal fun GlesWorldRenderer.renderWaterPlanarReflectionPass("
        if marker in masked:
            ext_body = masked.split(marker, 1)[1]
            if _SELF_ASSIGN_STEREO_NAMED_ARG_RE.search(ext_body):
                violations.append(
                    f"{rel_repo}: GlesWorldRenderer.renderWaterPlanarReflectionPass must pass "
                    "`activeFrameEffectiveStereoActive` rather than raw `stereoPreviewEnabled`"
                )
    return violations


_FILAMENT_SUN_SHADOW_FAR_CALL_SPECS: tuple[tuple[str, str], ...] = (
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererEnvironmentDelegate.kt",
        "syncSunShadows",
    ),
    (
        "world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncFrameUpdate.kt",
        "collectSecondaryPassVisibilityVolumes",
    ),
)

_FILAMENT_TIER_SHADOW_FAR_CALL_RE = re.compile(
    r"\bWorldRenderOptimization\.resolveFilamentSunShadowFar\s*\("
)
_RAW_SUN_SHADOW_FAR_CALL_RE = re.compile(r"\bresolveSunShadowFar\s*\(")


def find_filament_sun_shadow_far_tier_ceiling_violations(
    main_sources: Mapping[str, str],
) -> list[str]:
    """Verify Filament sun shadowFar call sites use tier-aware resolveFilamentSunShadowFar."""
    violations: list[str] = []
    for rel_path, fun_name in _FILAMENT_SUN_SHADOW_FAR_CALL_SPECS:
        source = main_sources.get(rel_path)
        if source is None:
            continue
        masked = mask_kotlin_strings_and_comments(source)
        # Match the overload with parameters (e.g. syncSunShadows(activeWidth, activeHeight)
        # or collectSecondaryPassVisibilityVolumes(...)) by inspecting all bodies of fun_name.
        fun_re = re.compile(rf"\bfun\s+(?:[A-Za-z0-9_.]+\.)?{re.escape(fun_name)}\s*\(")
        bodies: list[tuple[int, str]] = []
        for match in fun_re.finditer(masked):
            paren_end = _skip_balanced_parens(masked, match.end() - 1)
            if paren_end < 0:
                continue
            pos = paren_end
            while pos < len(masked) and masked[pos].isspace():
                pos += 1
            if pos < len(masked) and masked[pos] == "{":
                brace_end = _skip_balanced_braces(masked, pos)
                if brace_end >= 0:
                    bodies.append((match.start(), masked[pos:brace_end]))
        if not bodies:
            violations.append(
                f"{rel_path}: expected function {fun_name}(...) calling "
                "WorldRenderOptimization.resolveFilamentSunShadowFar(...)"
            )
            continue
        has_tier_helper = any(
            _FILAMENT_TIER_SHADOW_FAR_CALL_RE.search(body) is not None for _, body in bodies
        )
        if not has_tier_helper:
            line = source.count("\n", 0, bodies[0][0]) + 1
            violations.append(
                f"{rel_path}:{line}: {fun_name}(...) must call "
                "WorldRenderOptimization.resolveFilamentSunShadowFar(...) instead of "
                "hardcoding SHADOW_MAX_CASTER_DISTANCE"
            )
        for body_start, body in bodies:
            for raw_match in _RAW_SUN_SHADOW_FAR_CALL_RE.finditer(body):
                line = source.count("\n", 0, body_start + raw_match.start()) + 1
                violations.append(
                    f"{rel_path}:{line}: {fun_name}(...) must not call resolveSunShadowFar(...) "
                    "directly; use WorldRenderOptimization.resolveFilamentSunShadowFar(...)"
                )
    return violations


_OVERLAY_ALLOWLIST_FILENAME_RE = re.compile(r"(Sheet|Overlay|Dialog)\.kt$")
_NON_DEFAULT_ADAPTIVE_ARCHETYPE_RE = re.compile(
    r"\b(?:AdaptiveSheetArchetype\.(?:WORLD_HUD_DRAWER|CONTENT_READER|CREATIVE_STUDIO)"
    r"|LocalAdaptiveSheetSpec)\b"
)
_RAW_LEGACY_OVERLAY_SHELL_RE = re.compile(r"\b(?:ThemedDialog|ThemedToolPanel)\s*\(")
_EXPORTED_COMPOSABLE_FUN_RE = re.compile(
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z0-9_.]+\.)?([A-Z][A-Za-z0-9_]*)\s*\("
)
_UPPER_FUN_CALL_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]*)\s*\(")
_SHARED_OVERLAY_PRIMITIVE_PREFIX = (
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/"
)


def _collect_archetype_wrapper_funs(
    masked_sources: Mapping[str, str],
    direct_arch_files: frozenset[str],
) -> dict[str, set[str]]:
    """Collect UI functions whose own body references a non-DEFAULT AdaptiveSheetArchetype."""
    wrapper_funs: dict[str, set[str]] = {}
    for rel_path in sorted(direct_arch_files):
        masked = masked_sources[rel_path]
        n = len(masked)
        for match in _EXPORTED_COMPOSABLE_FUN_RE.finditer(masked):
            fn_name = match.group(1)
            paren_end = _skip_balanced_parens(masked, match.end() - 1)
            if paren_end < 0:
                continue
            pos = paren_end
            while pos < n and masked[pos] not in "{=":
                pos += 1
            if pos >= n:
                continue
            if masked[pos] == "{":
                brace_end = _skip_balanced_braces(masked, pos)
                body = masked[pos:brace_end] if brace_end >= 0 else masked[pos:]
            else:
                body = masked[pos : pos + 500]
            if _NON_DEFAULT_ADAPTIVE_ARCHETYPE_RE.search(body):
                wrapper_funs.setdefault(fn_name, set()).add(rel_path)
    return wrapper_funs


def _paren_depth_at(masked: str, offset: int) -> int:
    """Return parenthesis nesting depth at offset in masked Kotlin source."""
    return masked.count("(", 0, offset) - masked.count(")", 0, offset)


def _file_uses_archetype_direct_or_wrapper(
    rel_path: str,
    masked_sources: Mapping[str, str],
    direct_arch_files: frozenset[str],
    archetype_wrapper_funs: Mapping[str, set[str]],
) -> str | None:
    """Return usage reason ('direct' or 'wrapper:<Fn>') if rel_path uses AdaptiveSheetArchetype."""
    if rel_path in direct_arch_files:
        return "direct"
    masked = masked_sources[rel_path]
    # Files that render their own legacy ThemedDialog/ThemedToolPanel shell do not inherit
    # an archetype simply by opening a sub-sheet helper from inside a button callback.
    if _RAW_LEGACY_OVERLAY_SHELL_RE.search(masked):
        return None
    for call_match in _UPPER_FUN_CALL_RE.finditer(masked):
        callee = call_match.group(1)
        defining_files = archetype_wrapper_funs.get(callee)
        if not defining_files or not any(defn != rel_path for defn in defining_files):
            continue
        # Ignore sub-sheet helpers passed as callback/slot arguments inside another call's
        # parameter list (e.g. PostGroupNoticeDialogContent(..., attachmentPickerSheet = { ... })).
        if _paren_depth_at(masked, call_match.start()) > 0:
            continue
        return f"wrapper:{callee}"
    return None


def _extract_allowlist_sources(
    doc: Mapping[str, object],
    section: str,
    source_label: str,
    violations: list[str],
) -> tuple[list[str], dict[str, str]]:
    """Extract ordered androidSource filenames and optional repoPath hints from a JSON section."""
    raw_entries = doc.get(section)
    if raw_entries is None:
        return [], {}
    if not isinstance(raw_entries, list):
        violations.append(f"{source_label}: '{section}' must be a JSON array")
        return [], {}
    names: list[str] = []
    repo_paths: dict[str, str] = {}
    seen: set[str] = set()
    for entry in raw_entries:
        if not isinstance(entry, dict):
            violations.append(f"{source_label}: '{section}' contains non-object entry")
            continue
        android_source = entry.get("androidSource")
        if not isinstance(android_source, str) or not android_source.strip():
            violations.append(f"{source_label}: '{section}' entry missing non-blank 'androidSource'")
            continue
        name = android_source.strip()
        if name in seen:
            violations.append(f"{source_label}: duplicate entry '{name}' in '{section}'")
            continue
        seen.add(name)
        names.append(name)
        repo_path = entry.get("repoPath")
        if isinstance(repo_path, str) and repo_path.strip():
            repo_paths[name] = repo_path.strip()
    return names, repo_paths


def find_overlay_allowlist_parity_violations(
    repo_root: Path,
    viewer_ui_sources: Mapping[str, str],
    *,
    screen_catalog: Mapping[str, object] | None = None,
    overlay_allowlist: Mapping[str, object] | None = None,
    feature_module_allowlist: Mapping[str, object] | None = None,
    check_missing_entries: bool = True,
) -> list[str]:
    """Enforce file-level overlay allowlist parity and stale-entry checks across all viewer UI roots."""
    violations: list[str] = []

    if screen_catalog is None:
        catalog_path = repo_root / SCREEN_CATALOG_REL_PATH
        try:
            parsed_catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            return [f"{SCREEN_CATALOG_REL_PATH.as_posix()}: failed to parse JSON: {exc}"]
        if not isinstance(parsed_catalog, dict):
            return [f"{SCREEN_CATALOG_REL_PATH.as_posix()}: root JSON value must be an object"]
        screen_catalog = parsed_catalog

    if overlay_allowlist is None:
        allowlist_path = repo_root / OVERLAY_ALLOWLIST_REL_PATH
        try:
            parsed_allowlist = json.loads(allowlist_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            return [f"{OVERLAY_ALLOWLIST_REL_PATH.as_posix()}: failed to parse JSON: {exc}"]
        if not isinstance(parsed_allowlist, dict):
            return [f"{OVERLAY_ALLOWLIST_REL_PATH.as_posix()}: root JSON value must be an object"]
        overlay_allowlist = parsed_allowlist

    if feature_module_allowlist is None:
        feature_allowlist_path = repo_root / FEATURE_MODULE_OVERLAY_ALLOWLIST_REL_PATH
        if feature_allowlist_path.is_file():
            try:
                parsed_feature = json.loads(feature_allowlist_path.read_text(encoding="utf-8"))
            except (OSError, json.JSONDecodeError) as exc:
                return [
                    f"{FEATURE_MODULE_OVERLAY_ALLOWLIST_REL_PATH.as_posix()}: failed to parse JSON: {exc}"
                ]
            if not isinstance(parsed_feature, dict):
                return [
                    f"{FEATURE_MODULE_OVERLAY_ALLOWLIST_REL_PATH.as_posix()}: root JSON value must be an object"
                ]
            feature_module_allowlist = parsed_feature
        else:
            feature_module_allowlist = {}

    catalog_overlays_raw = screen_catalog.get("androidOverlays")
    catalog_sources: set[str] = set()
    if isinstance(catalog_overlays_raw, list):
        for item in catalog_overlays_raw:
            if isinstance(item, dict):
                src_name = item.get("androidSource")
                if isinstance(src_name, str) and src_name.strip():
                    catalog_sources.add(src_name.strip())

    allowlist_label = OVERLAY_ALLOWLIST_REL_PATH.as_posix()
    feature_label = FEATURE_MODULE_OVERLAY_ALLOWLIST_REL_PATH.as_posix()

    mirrored_viewport, _ = _extract_allowlist_sources(
        overlay_allowlist, "viewportAndHudPrimitives", allowlist_label, violations
    )
    mirrored_legacy, _ = _extract_allowlist_sources(
        overlay_allowlist, "legacyNonArchetypeOverlays", allowlist_label, violations
    )
    mirrored_exemptions, _ = _extract_allowlist_sources(
        overlay_allowlist, "legacyArchetypeExemptions", allowlist_label, violations
    )

    feature_viewport, feature_viewport_paths = _extract_allowlist_sources(
        feature_module_allowlist, "viewportAndHudPrimitives", feature_label, violations
    )
    feature_legacy, feature_legacy_paths = _extract_allowlist_sources(
        feature_module_allowlist, "legacyNonArchetypeOverlays", feature_label, violations
    )
    migrated_pending, migrated_pending_paths = _extract_allowlist_sources(
        feature_module_allowlist, "migratedPendingUpstreamRemoval", feature_label, violations
    )

    mirrored_viewport_set = set(mirrored_viewport)
    mirrored_legacy_set = set(mirrored_legacy)
    mirrored_exemptions_set = set(mirrored_exemptions)
    feature_viewport_set = set(feature_viewport)
    feature_legacy_set = set(feature_legacy)
    migrated_pending_set = set(migrated_pending)

    # 1. Section non-overlap checks.
    for name in sorted(mirrored_viewport_set & mirrored_legacy_set):
        violations.append(
            f"{allowlist_label}: '{name}' appears in both viewportAndHudPrimitives and legacyNonArchetypeOverlays"
        )
    for name in sorted((mirrored_viewport_set | mirrored_legacy_set) & mirrored_exemptions_set):
        violations.append(
            f"{allowlist_label}: '{name}' appears in legacyArchetypeExemptions and another allowlist section"
        )
    for name in sorted(feature_viewport_set & feature_legacy_set):
        violations.append(
            f"{feature_label}: '{name}' appears in both viewportAndHudPrimitives and legacyNonArchetypeOverlays"
        )
    for name in sorted((feature_viewport_set | feature_legacy_set) & migrated_pending_set):
        violations.append(
            f"{feature_label}: '{name}' appears in migratedPendingUpstreamRemoval and another allowlist section"
        )
    mirrored_all = mirrored_viewport_set | mirrored_legacy_set | mirrored_exemptions_set
    mirrored_legacy_or_exemption = mirrored_legacy_set | mirrored_exemptions_set
    feature_all = feature_viewport_set | feature_legacy_set
    for name in sorted(mirrored_all & feature_all):
        violations.append(
            f"{feature_label}: '{name}' is already listed in {allowlist_label} (remove duplicate entry)"
        )
    for name in sorted(migrated_pending_set - mirrored_legacy_or_exemption):
        violations.append(
            f"{feature_label}: stale migratedPendingUpstreamRemoval entry '{name}' is no longer in "
            f"{allowlist_label} legacyNonArchetypeOverlays/legacyArchetypeExemptions; remove it"
        )

    # 2. Catalog vs allowlist duplicate & exemption membership checks.
    non_catalog_mirrored = mirrored_viewport_set | mirrored_legacy_set
    for name in sorted(non_catalog_mirrored & catalog_sources):
        violations.append(
            f"{allowlist_label}: overlay '{name}' appears in both {SCREEN_CATALOG_REL_PATH.as_posix()} "
            f"androidOverlays and {allowlist_label}"
        )
    for name in sorted(feature_all & catalog_sources):
        violations.append(
            f"{feature_label}: overlay '{name}' appears in both {SCREEN_CATALOG_REL_PATH.as_posix()} "
            f"androidOverlays and {feature_label}"
        )
    for name in sorted(mirrored_exemptions_set - catalog_sources):
        violations.append(
            f"{allowlist_label}: legacyArchetypeExemptions entry '{name}' is not registered in "
            f"{SCREEN_CATALOG_REL_PATH.as_posix()} androidOverlays"
        )

    # Index all scanned viewer UI files by filename and compute archetype usage.
    files_by_name: dict[str, list[str]] = {}
    masked_sources: dict[str, str] = {}
    for rel_path, source in viewer_ui_sources.items():
        files_by_name.setdefault(Path(rel_path).name, []).append(rel_path)
        masked_sources[rel_path] = mask_kotlin_strings_and_comments_fast(source)

    direct_arch_files = frozenset(
        rel_path
        for rel_path, masked in masked_sources.items()
        if _NON_DEFAULT_ADAPTIVE_ARCHETYPE_RE.search(masked)
    )
    archetype_wrapper_funs = _collect_archetype_wrapper_funs(masked_sources, direct_arch_files)

    # 3. Missing-file and stale-entry checks for mirrored allowlist.
    for section_name, names, check_stale_archetype in (
        ("viewportAndHudPrimitives", mirrored_viewport, False),
        ("legacyNonArchetypeOverlays", mirrored_legacy, True),
        ("legacyArchetypeExemptions", mirrored_exemptions, True),
    ):
        for name in names:
            matches = files_by_name.get(name, [])
            if not matches:
                if check_missing_entries:
                    violations.append(
                        f"{allowlist_label}: stale {section_name} entry '{name}' not found under "
                        "production viewer UI source roots"
                    )
                continue
            if check_stale_archetype:
                for rel_path in sorted(matches):
                    usage = _file_uses_archetype_direct_or_wrapper(
                        rel_path, masked_sources, direct_arch_files, archetype_wrapper_funs
                    )
                    if usage is not None and name not in migrated_pending_set:
                        violations.append(
                            f"{allowlist_label}: stale {section_name} entry '{name}' ({rel_path}) "
                            f"already uses AdaptiveSheetArchetype ({usage}); remove it from {section_name}"
                        )

    for name in migrated_pending:
        matches = files_by_name.get(name, [])
        expected_path = migrated_pending_paths.get(name)
        if not matches or (expected_path and expected_path not in viewer_ui_sources):
            if check_missing_entries:
                violations.append(
                    f"{feature_label}: stale migratedPendingUpstreamRemoval entry '{name}' not found under "
                    "production viewer UI source roots"
                )
            continue
        candidate_paths = [expected_path] if expected_path else sorted(matches)
        if not any(
            _file_uses_archetype_direct_or_wrapper(
                rel_path, masked_sources, direct_arch_files, archetype_wrapper_funs
            )
            is not None
            for rel_path in candidate_paths
        ):
            violations.append(
                f"{feature_label}: invalid migratedPendingUpstreamRemoval entry '{name}' does not use "
                "AdaptiveSheetArchetype yet; remove it from migratedPendingUpstreamRemoval"
            )

    # 4. Missing-file and stale-entry checks for supplemental feature-module allowlist.
    for section_name, names, path_hints, check_stale_archetype in (
        ("viewportAndHudPrimitives", feature_viewport, feature_viewport_paths, False),
        ("legacyNonArchetypeOverlays", feature_legacy, feature_legacy_paths, True),
    ):
        for name in names:
            matches = files_by_name.get(name, [])
            expected_path = path_hints.get(name)
            if not matches or (expected_path and expected_path not in viewer_ui_sources):
                if check_missing_entries:
                    violations.append(
                        f"{feature_label}: stale {section_name} entry '{name}' not found under "
                        "production viewer UI source roots"
                    )
                continue
            if check_stale_archetype:
                for rel_path in sorted(matches):
                    usage = _file_uses_archetype_direct_or_wrapper(
                        rel_path, masked_sources, direct_arch_files, archetype_wrapper_funs
                    )
                    if usage is not None:
                        violations.append(
                            f"{feature_label}: stale {section_name} entry '{name}' ({rel_path}) "
                            f"already uses AdaptiveSheetArchetype ({usage}); remove it from {section_name}"
                        )

    # 5. Reverse discovery across all viewer UI roots (app + feature-* + viewer-*):
    #    any *(Sheet|Overlay|Dialog).kt file lacking AdaptiveSheetArchetype must be
    #    cataloged or explicitly allowlisted.
    allowed_non_archetype = mirrored_all | feature_all | catalog_sources
    for rel_path in sorted(viewer_ui_sources):
        if rel_path.startswith(_SHARED_OVERLAY_PRIMITIVE_PREFIX):
            continue
        name = Path(rel_path).name
        if not _OVERLAY_ALLOWLIST_FILENAME_RE.search(name):
            continue
        if name in allowed_non_archetype:
            continue
        usage = _file_uses_archetype_direct_or_wrapper(
            rel_path, masked_sources, direct_arch_files, archetype_wrapper_funs
        )
        if usage is None:
            violations.append(
                f"{rel_path}:1: un-allowlisted non-archetype overlay '{name}' lacks "
                "AdaptiveSheetArchetype (adopt ThemedBottomSheet with an explicit non-DEFAULT "
                f"AdaptiveSheetArchetype or register in {SCREEN_CATALOG_REL_PATH.as_posix()} / "
                f"{allowlist_label})"
            )

    return violations


IME_VISIBILITY_PRIMITIVE_REL_PATH = (
    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/SharedUiComponentPrimitives.kt"
)
_DIRECT_REMEMBER_IME_VISIBLE_RE = re.compile(r"\brememberImeVisible\s*\(")
_WINDOW_INSETS_IME_GET_BOTTOM_RE = re.compile(r"\bWindowInsets\s*\.\s*ime\s*\.\s*getBottom\s*\(")
_IME_BOTTOM_RHS_BOOL_CMP_RE = re.compile(
    r"^\s*(?:>\s*0[fFLl]?\b|>=\s*1[fFLl]?\b|!=\s*0[fFLl]?\b|==\s*0[fFLl]?\b|<=\s*0[fFLl]?\b|<\s*1[fFLl]?\b)"
)
_IME_BOTTOM_LHS_BOOL_CMP_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.])0[fFLl]?\s*(?:<|!=|==|>=)|(?<![A-Za-z0-9_.])1[fFLl]?\s*(?:<=|>))\s*$"
)
_IME_BOTTOM_LOCAL_DECL_RE = re.compile(
    r"\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*[A-Za-z0-9_.]+\s*)?=\s*$"
)


def _slice_enclosing_block_tail(masked: str, start: int) -> str:
    """Return the remainder of the current brace-delimited block starting at *start*."""
    depth = 0
    for idx in range(start, len(masked)):
        ch = masked[idx]
        if ch == "{":
            depth += 1
        elif ch == "}":
            if depth == 0:
                return masked[start:idx]
            depth -= 1
    return masked[start:]


def find_raw_ime_visibility_violations(
    source: str,
    rel_repo: str,
) -> list[str]:
    """Forbid boolean WindowInsets.ime.getBottom(...) checks and direct rememberImeVisible() calls.

    Allows legitimate numeric WindowInsets.ime.getBottom(...) pixel arithmetic (padding,
    hinge frames, snackbar clearance) and exempts SharedUiComponentPrimitives.kt where
    rememberImeVisible() and rememberEffectiveImeVisible() are defined.
    """
    if rel_repo == IME_VISIBILITY_PRIMITIVE_REL_PATH:
        return []
    if "rememberImeVisible" not in source and "WindowInsets" not in source:
        return []

    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []

    for match in _DIRECT_REMEMBER_IME_VISIBLE_RE.finditer(masked):
        line_no = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{rel_repo}:{line_no}: direct rememberImeVisible() call bypasses LocalHostImeVisible "
            "(use rememberEffectiveImeVisible() instead)"
        )

    for match in _WINDOW_INSETS_IME_GET_BOTTOM_RE.finditer(masked):
        open_paren = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren)
        if call_end < 0:
            continue
        call_start = match.start()
        if _IME_BOTTOM_RHS_BOOL_CMP_RE.match(masked[call_end:]) or _IME_BOTTOM_LHS_BOOL_CMP_RE.search(
            masked[:call_start]
        ):
            line_no = source.count("\n", 0, call_start) + 1
            violations.append(
                f"{rel_repo}:{line_no}: raw boolean WindowInsets.ime.getBottom(...) visibility check "
                "misses floating keyboards and LocalHostImeVisible "
                "(use rememberEffectiveImeVisible() instead)"
            )
            continue

        decl_match = _IME_BOTTOM_LOCAL_DECL_RE.search(masked[:call_start])
        if decl_match is None:
            continue
        var_name = decl_match.group(1)
        block_tail = _slice_enclosing_block_tail(masked, call_end)
        var_cmp_re = re.compile(
            rf"(?:\b{re.escape(var_name)}\s*(?:>\s*0[fFLl]?\b|>=\s*1[fFLl]?\b|!=\s*0[fFLl]?\b|"
            rf"==\s*0[fFLl]?\b|<=\s*0[fFLl]?\b|<\s*1[fFLl]?\b)|"
            rf"(?:(?<![A-Za-z0-9_.])0[fFLl]?\s*(?:<|!=|==|>=)|"
            rf"(?<![A-Za-z0-9_.])1[fFLl]?\s*(?:<=|>))\s*{re.escape(var_name)}\b)"
        )
        for cmp_match in var_cmp_re.finditer(block_tail):
            line_no = source.count("\n", 0, call_end + cmp_match.start()) + 1
            violations.append(
                f"{rel_repo}:{line_no}: raw boolean IME visibility check on '{var_name}' "
                "(from WindowInsets.ime.getBottom(...)) misses floating keyboards and "
                "LocalHostImeVisible (use rememberEffectiveImeVisible() instead)"
            )

    return violations


if __name__ == "__main__":
    raise SystemExit(main())
