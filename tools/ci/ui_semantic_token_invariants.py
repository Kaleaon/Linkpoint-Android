"""Promoted UI semantic token and responsive layout invariants for Python preflight.

Enforces the static semantic token and responsive layout rules promoted from
app/src/test/kotlin/app/linkpoint/viewer/ui/UiSemanticTokenGuardrailTest.kt
using only the Python standard library and precompiled regular expressions.
"""

from __future__ import annotations

from bisect import bisect_right
from dataclasses import dataclass
from functools import lru_cache
import json
from pathlib import Path
import re
import sys
from typing import Mapping, Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    COMPOSABLE_FUN_HEADER_RE,
    KOTLIN_TOKEN_RE,
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_braces,
    skip_balanced_parens,
    strip_kotlin_comments_preserving_strings,
)

UI_KOTLIN_REL_PATH = Path("app/src/main/kotlin/app/linkpoint/viewer/ui")
VIEWER_THEME_UI_KOTLIN_REL_PATH = Path("viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui")
DEFAULT_UI_KOTLIN_SOURCE_ROOTS: tuple[str, ...] = (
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
)
THEME_KOTLIN_REL_PATH = Path("app/src/main/kotlin/app/linkpoint/viewer/theme")
VIEWER_THEME_KOTLIN_REL_PATH = Path("viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme")
VIEWER_UI_COMPONENTS_THEME_KOTLIN_REL_PATH = Path("viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/theme")
THEME_KOTLIN_REL_PATHS = (
    THEME_KOTLIN_REL_PATH,
    VIEWER_THEME_KOTLIN_REL_PATH,
    VIEWER_UI_COMPONENTS_THEME_KOTLIN_REL_PATH,
)
WIDGETS_KOTLIN_REL_PATH = Path("app/src/main/kotlin/app/linkpoint/viewer/widgets")
CORE_MAIN_KOTLIN_REL_PATH = Path("core/src/main/kotlin")
WORLD_MAIN_KOTLIN_REL_PATH = Path("world/src/main/kotlin")
VIEWER_DATA_MAIN_KOTLIN_REL_PATH = Path("viewer-data/src/main/kotlin")
VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH = Path("viewer-contracts/src/main/kotlin")
WEAR_CONTRACT_MAIN_KOTLIN_REL_PATH = Path("wear-contract/src/main/kotlin")
NON_UI_MODULE_MAIN_KOTLIN_REL_PATHS = (
    CORE_MAIN_KOTLIN_REL_PATH,
    WORLD_MAIN_KOTLIN_REL_PATH,
    VIEWER_DATA_MAIN_KOTLIN_REL_PATH,
    VIEWER_CONTRACTS_MAIN_KOTLIN_REL_PATH,
    WEAR_CONTRACT_MAIN_KOTLIN_REL_PATH,
)
UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH = Path("tools/ci/ui_token_exemption_manifest.json")
GUARDRAIL_CONTRACTS_REL_PATH = Path("tools/ci/contracts/guardrail-contracts.v1.json")
FORM_FACTOR_TOKENS_REL_PATH = Path("tools/ci/contracts/form-factor-tokens.v1.json")

_FALLBACK_ANDROID_INLINE_EXEMPTION_MARKERS: dict[str, str] = {
    "hardcoded_color": "guardrail-allow-hardcoded-color",
    "container_alpha": "guardrail-allow-container-alpha",
    "self_tinted_fill": "guardrail-allow-self-tinted-fill",
    "literal_spacing": "guardrail-allow-literal-spacing",
    "zero_padding": "guardrail-allow-zero-padding",
    "hardcoded_font_size": "guardrail-allow-hardcoded-font-size",
    "pipboy_low_alpha_stroke": "guardrail-allow-pipboy-low-alpha-stroke",
    "modifier_alpha": "guardrail-allow-modifier-alpha",
    "disabled_border": "guardrail-allow-disabled-border",
    "contrast_clamped_border": "guardrail-allow-contrast-clamped-border",
    "raw_bevel3d": "guardrail-allow-raw-bevel3d",
    "disabled_alpha": "guardrail-allow-disabled-alpha",
}


def load_guardrail_contracts(repo_root: Path | None = None) -> dict[str, object] | None:
    """Load synced linkpoint-design guardrail-contracts.v1.json if present."""
    root = repo_root if repo_root is not None else Path(__file__).resolve().parents[2]
    contract_path = root / GUARDRAIL_CONTRACTS_REL_PATH
    if not contract_path.is_file():
        return None
    raw = json.loads(contract_path.read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise ValueError(f"{GUARDRAIL_CONTRACTS_REL_PATH.as_posix()}: root must be a JSON object")
    return raw


def _load_contract_inline_exemption_markers(repo_root: Path | None = None) -> dict[str, str]:
    try:
        contract = load_guardrail_contracts(repo_root)
    except (OSError, ValueError, json.JSONDecodeError):
        return dict(_FALLBACK_ANDROID_INLINE_EXEMPTION_MARKERS)
    if not isinstance(contract, dict):
        return dict(_FALLBACK_ANDROID_INLINE_EXEMPTION_MARKERS)
    prefixes = contract.get("exemptionCommentPrefixes")
    android = prefixes.get("android") if isinstance(prefixes, dict) else None
    markers = android.get("inlineMarkers") if isinstance(android, dict) else None
    if isinstance(markers, dict) and markers and all(
        isinstance(k, str) and isinstance(v, str) and v.strip() for k, v in markers.items()
    ):
        return dict(markers)
    return dict(_FALLBACK_ANDROID_INLINE_EXEMPTION_MARKERS)


def _load_configured_ui_kotlin_rel_paths() -> tuple[Path, ...]:
    manifest_path = Path(__file__).resolve().parents[2] / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
    try:
        raw = json.loads(manifest_path.read_text(encoding="utf-8"))
        roots = raw.get("ui_kotlin_source_roots") if isinstance(raw, dict) else None
        if isinstance(roots, list) and roots and all(isinstance(r, str) and r.strip() for r in roots):
            return tuple(Path(r) for r in roots)
    except (OSError, json.JSONDecodeError):
        pass
    return tuple(Path(r) for r in DEFAULT_UI_KOTLIN_SOURCE_ROOTS)


UI_KOTLIN_REL_PATHS: tuple[Path, ...] = _load_configured_ui_kotlin_rel_paths()

_UI_PREFIX = UI_KOTLIN_REL_PATH.as_posix() + "/"
_VIEWER_THEME_UI_PREFIX = VIEWER_THEME_UI_KOTLIN_REL_PATH.as_posix() + "/"
_THEME_PREFIX = THEME_KOTLIN_REL_PATH.as_posix() + "/"
_VIEWER_THEME_PREFIX = VIEWER_THEME_KOTLIN_REL_PATH.as_posix() + "/"
_WIDGETS_PREFIX = WIDGETS_KOTLIN_REL_PATH.as_posix() + "/"


@dataclass(frozen=True)
class BrutalistUiWashCanvasExemption:
    rationale: str
    functions: tuple[str, ...] = ()
    line_ranges: tuple[tuple[int, int], ...] = ()


@dataclass(frozen=True)
class UiTokenExemptionManifest:
    schema_version: int
    inline_exemption_markers: Mapping[str, str]
    raw_black_white_exempt_files: frozenset[str]
    raw_dialog_exempt_files: frozenset[str]
    raw_dropdown_menu_exempt_files: frozenset[str]
    raw_material3_control_exempt_files: frozenset[str]
    raw_snackbar_host_exempt_files: frozenset[str]
    core_chrome_wrapper_files: frozenset[str]
    core_divider_wrapper_files: frozenset[str]
    raw_font_scale_allowed_files: frozenset[str]
    docked_sheet_and_canonical_shell_files: tuple[str, ...]
    canonical_theme_registry_files: frozenset[str]
    shell_chrome_allowed_core_imports: frozenset[str]
    motion_tokens_allowed_world_imports: frozenset[str]
    desktop_chrome_adaptive_height_files: tuple[str, ...]
    viewport_overlay_guarded_files: tuple[str, ...]
    viewport_overlay_tokens_file: str
    pip_boy_audited_shared_files: frozenset[str]
    raw_disabled_modifier_alpha_exempt_files: frozenset[str]
    self_tinted_semantic_fill_helper_exempt_files: frozenset[str]
    verified_container_alpha_exemption_files: frozenset[str]
    decorative_or_glass_gated_surface_fill_counts: Mapping[str, int]
    window_container_size_breakpoint_exempt_files: frozenset[str] = frozenset()
    ui_kotlin_source_roots: tuple[str, ...] = DEFAULT_UI_KOTLIN_SOURCE_ROOTS
    circle_shape_exempt_files: frozenset[str] = frozenset()
    non_spacing_inline_exemption_allowlists: Mapping[str, frozenset[str]] = None  # type: ignore[assignment]
    win95_chrome_bevel_guarded_files: frozenset[str] = frozenset()
    non_ui_module_lcars_contract_files: frozenset[str] = frozenset()
    brutalist_ui_wash_exempt_canvas_overlays: Mapping[str, BrutalistUiWashCanvasExemption] = None  # type: ignore[assignment]
    non_ui_root_composable_allowlist: frozenset[str] = frozenset()
    unshaped_modal_exempt_files: frozenset[str] = frozenset()
    raw_modal_surface_container_high_allowlist: Mapping[str, str] = None  # type: ignore[assignment]
    brutalist_wireframe_chrome_identity_exempt_files: frozenset[str] = frozenset()
    rigid_adaptive_row_exempt_files: frozenset[str] = frozenset()

    def __post_init__(self) -> None:
        if self.non_spacing_inline_exemption_allowlists is None:
            object.__setattr__(self, "non_spacing_inline_exemption_allowlists", {})
        if self.brutalist_ui_wash_exempt_canvas_overlays is None:
            object.__setattr__(self, "brutalist_ui_wash_exempt_canvas_overlays", {})
        if self.raw_modal_surface_container_high_allowlist is None:
            object.__setattr__(self, "raw_modal_surface_container_high_allowlist", {})


_REQUIRED_MANIFEST_STRING_LIST_KEYS = (
    "ui_kotlin_source_roots",
    "win95_chrome_bevel_guarded_files",
    "raw_black_white_exempt_files",
    "raw_dialog_exempt_files",
    "raw_dropdown_menu_exempt_files",
    "raw_material3_control_exempt_files",
    "raw_snackbar_host_exempt_files",
    "core_chrome_wrapper_files",
    "core_divider_wrapper_files",
    "raw_font_scale_allowed_files",
    "docked_sheet_and_canonical_shell_files",
    "canonical_theme_registry_files",
    "shell_chrome_allowed_core_imports",
    "motion_tokens_allowed_world_imports",
    "desktop_chrome_adaptive_height_files",
    "viewport_overlay_guarded_files",
    "pip_boy_audited_shared_files",
    "raw_disabled_modifier_alpha_exempt_files",
    "self_tinted_semantic_fill_helper_exempt_files",
    "verified_container_alpha_exemption_files",
    "window_container_size_breakpoint_exempt_files",
    "circle_shape_exempt_files",
    "non_ui_module_lcars_contract_files",
    "non_ui_root_composable_allowlist",
)


def default_ui_token_exemption_manifest() -> UiTokenExemptionManifest:
    """Return built-in default manifest matching tools/ci/ui_token_exemption_manifest.json."""
    return UiTokenExemptionManifest(
        schema_version=1,
        inline_exemption_markers=_load_contract_inline_exemption_markers(),
        raw_black_white_exempt_files=frozenset(
            {
                "crystal/CrystalLoader.kt",
                "crystal/LinkpointCrystal.kt",
                "crystal/TeleportCrystalHero.kt",
                "logo/LinkpointLogo.kt",
            }
        ),
        raw_dialog_exempt_files=frozenset(
            {
                "components/AccessibleModalOverlayHost.kt",
                "components/ThemedDialog.kt",
            }
        ),
        raw_dropdown_menu_exempt_files=frozenset({"components/ThemedDialogsAndMenus.kt"}),
        raw_material3_control_exempt_files=frozenset(
            {
                "WearUiAudio.kt",
                "components/SkinSliderControl.kt",
                "components/ThemedBottomSheet.kt",
                "components/ThemedControls.kt",
                "components/ThemedDialogsAndMenus.kt",
                "components/ThemedSelectionControls.kt",
                "components/ThemedTextFields.kt",
                "components/UndoSnackbar.kt",
            }
        ),
        raw_snackbar_host_exempt_files=frozenset({"components/UndoSnackbar.kt"}),
        core_chrome_wrapper_files=frozenset(
            {
                "components/SkinCheckboxControl.kt",
                "components/SkinRadioControl.kt",
                "components/SkinSliderControl.kt",
                "components/SkinSwitchControl.kt",
                "components/ThemedCardsAndClickableSurfaces.kt",
                "components/ThemedControlStateTokens.kt",
                "components/ThemedControls.kt",
                "components/ThemedDialog.kt",
                "components/ThemedDockedSheetSurface.kt",
                "components/ThemedSurfacesAndCards.kt",
                "components/ThemedTextFields.kt",
                "components/UndoSnackbar.kt",
            }
        ),
        core_divider_wrapper_files=frozenset({"components/ThemedSelectionControls.kt"}),
        raw_font_scale_allowed_files=frozenset(
            {
                "VoiceUi.kt",
                "WearAccessibilityPrimitives.kt",
            }
        ),
        docked_sheet_and_canonical_shell_files=(
            "CanonicalPackShells.kt",
            "SystemDialogSheetHost.kt",
            "WorldScreen.kt",
        ),
        canonical_theme_registry_files=frozenset(
            {
                "GeneratedCanonicalLayoutPacks.kt",
                "GeneratedCanonicalPalettes.kt",
                "LayoutPackDesktopAdaptations.kt",
                "LayoutPackModels.kt",
                "LayoutPackTypographyAndShapes.kt",
                "LayoutPacks.kt",
                "Palettes.kt",
            }
        ),
        shell_chrome_allowed_core_imports=frozenset(
            {
                "app.linkpoint.core.ViewerSession",
                "app.linkpoint.core.model.ChatUnreadState",
                "app.linkpoint.core.model.ConnectionState",
                "app.linkpoint.core.model.SimTelemetry",
                "app.linkpoint.core.tools.MapTiles",
                "app.linkpoint.core.tools.RegionRatingKind",
            }
        ),
        motion_tokens_allowed_world_imports=frozenset(
            {"app.linkpoint.viewer.world.DevicePowerState"}
        ),
        desktop_chrome_adaptive_height_files=(
            "DesktopCameraHud.kt",
            "DesktopChrome.kt",
            "DesktopMenuBar.kt",
            "DesktopMenuTelemetryStrip.kt",
            "DesktopOverflowStrip.kt",
            "DesktopTaskbar.kt",
            "LcarsSplitFrameSections.kt",
            "RootLcarsShell.kt",
            "ShellBookBottomDockChrome.kt",
            "ShellChromePrimitives.kt",
            "ShellCyberpunkTelemetry.kt",
            "ShellHeaderFrames.kt",
            "ShellMetroCompactChrome.kt",
            "ShellNavigationRails.kt",
            "ShellTabLabelsAndBadges.kt",
            "components/DesktopChromeControls.kt",
            "components/DesktopInlineChatInput.kt",
            "components/DesktopMenuBarControls.kt",
            "components/DesktopTaskbarControls.kt",
        ),
        viewport_overlay_guarded_files=(
            "LookCompareOverlay.kt",
            "WorldCameraPassthroughOverlay.kt",
            "lens/VisualLensCropOverlay.kt",
            "lens/VisualLensHost.kt",
        ),
        viewport_overlay_tokens_file="ViewportOverlayTokens.kt",
        pip_boy_audited_shared_files=frozenset(
            {
                "DesignPackShells.kt",
                "PeopleScreens.kt",
                "PipBoyConsoleShell.kt",
                "components/ThemedHudChrome.kt",
                "components/ThemedHudChromeDecoration.kt",
                "components/ThemedSegmentedSubViewBar.kt",
            }
        ),
        raw_disabled_modifier_alpha_exempt_files=frozenset(
            {
                "components/SkinCheckboxControl.kt",
                "components/SkinRadioControl.kt",
                "components/SkinSwitchControl.kt",
                "components/ThemedControlStateTokens.kt",
            }
        ),
        self_tinted_semantic_fill_helper_exempt_files=frozenset(
            {
                "components/AccessibleControlDefaults.kt",
                "components/ThemedInlineStatusBanner.kt",
            }
        ),
        verified_container_alpha_exemption_files=frozenset(
            {
                "WorldMovementPadOverlay.kt",
            }
        ),
        decorative_or_glass_gated_surface_fill_counts={
            "ControllerMappingDiagram.kt": 1,
            "WorldPhototoolsOverlay.kt": 1,
            "components/SkinNativeControlPalettes.kt": 3,
        },
        window_container_size_breakpoint_exempt_files=frozenset(
            {
                "GridSplashPanel.kt",
                "ShellChromePrimitives.kt",
                "SystemDialogSheetHost.kt",
                "WindowPosture.kt",
                "components/HingeSafeModalFrame.kt",
                "components/ThemedBottomSheet.kt",
                "components/ThemedDialog.kt",
            }
        ),
        ui_kotlin_source_roots=DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
        circle_shape_exempt_files=frozenset(
            {
                "GamepadActionWheelOverlay.kt",
                "VirtualTouchJoystick.kt",
                "WorldChatBarSupport.kt",
                "WorldRadialPieMenu.kt",
                "WorldViewportLabelsAndReticle.kt",
                "components/LiquidGlassShaders.kt",
                "components/RetroBevelAndSurfaceModifiers.kt",
                "components/SkinRadioControl.kt",
                "components/SkinSliderControl.kt",
                "components/SkinSwitchControl.kt",
            }
        ),
        non_spacing_inline_exemption_allowlists={
            "guardrail-allow-hardcoded-color": frozenset(
                {
                    "CameraTextureCaptureDialog.kt",
                    "EepCameraLightingCaptureDialog.kt",
                    "LocalTextureSketchpadDialog.kt",
                    "RoutineStudioDryRunAndRecipeUi.kt",
                    "SharedFeaturePrimitives.kt",
                    "components/AccessibleControlDefaults.kt",
                    "qr/QrPairingSheet.kt",
                }
            ),
            "guardrail-allow-self-tinted-fill": frozenset(),
            "guardrail-allow-hardcoded-font-size": frozenset(),
            "guardrail-allow-pipboy-low-alpha-stroke": frozenset(),
            "guardrail-allow-modifier-alpha": frozenset(),
            "guardrail-allow-disabled-border": frozenset(),
            "guardrail-allow-contrast-clamped-border": frozenset({"components/DesktopTaskbarControls.kt"}),
            "guardrail-allow-raw-bevel3d": frozenset(
                {
                    "ClassicWinampShell.kt",
                    "components/DesktopInlineChatInput.kt",
                    "components/ParcelAudioBar.kt",
                    "components/ThemedToolChrome.kt",
                }
            ),
            "guardrail-allow-disabled-alpha": frozenset(),
        },
        win95_chrome_bevel_guarded_files=frozenset(
            {
                "ClassicFrutigerAeroShell.kt",
                "ClassicMacAquaShell.kt",
                "ClassicPspXmbShell.kt",
                "ClassicWin95Shell.kt",
                "ClassicWinampShell.kt",
                "DesktopChrome.kt",
                "DesktopMenuBar.kt",
                "DesktopMenuTelemetryStrip.kt",
                "DesktopTaskbar.kt",
                "components/DesktopChromeControls.kt",
                "components/DesktopInlineChatInput.kt",
                "components/DesktopMenuBarControls.kt",
                "components/DesktopTaskbarControls.kt",
                "components/ParcelAudioBar.kt",
                "components/SkinCheckboxControl.kt",
                "components/SkinSliderControl.kt",
                "components/ThemedSelectionControls.kt",
                "components/ThemedToolChrome.kt",
            }
        ),
        non_ui_module_lcars_contract_files=frozenset(
            {
                "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/host/ViewerHostResources.kt",
                "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/layout/LpLayoutPackDescriptors.kt",
                "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/theme/NavChrome.kt",
            }
        ),
        brutalist_ui_wash_exempt_canvas_overlays={
            "Hud2dSnapGridOverlay.kt": BrutalistUiWashCanvasExemption(
                line_ranges=((337, 337),),
                rationale=(
                    "L337: Hud2dSnapGridContrastColors.keepOutBandFill default translucent fill for "
                    "the 2D HUD snap grid overlay drawn over the live 3D viewport."
                ),
            ),
            "HudOverlayLayoutControls.kt": BrutalistUiWashCanvasExemption(
                functions=("HudOverlayLayoutPreview",),
                rationale=(
                    "HudOverlayLayoutPreview: 2D HUD layout safe-area and cluster schematic preview drawn "
                    "on a layered canvas; partial alpha preserves visibility of underlying HUD layout guides."
                ),
            ),
            "ProjectedWorldLabelOverlaySupport.kt": BrutalistUiWashCanvasExemption(
                functions=("resolveAvatarNameplateAccentColors",),
                rationale=(
                    "resolveAvatarNameplateAccentColors (L209/L223/L237): 3D world avatar nameplate overlay "
                    "border rendered over the live 3D viewport; partial alpha preserves underlying world visibility."
                ),
            ),
            "ParcelBoundsSelector.kt": BrutalistUiWashCanvasExemption(
                line_ranges=((388, 395),),
                rationale=(
                    "L388-L395: Interactive 256m x 256m 2D parcel grid canvas fills and borders; "
                    "partial alpha keeps parcel grid lines and map terrain legible."
                ),
            ),
            "WorldMinimapOverlay.kt": BrutalistUiWashCanvasExemption(
                functions=("WorldMinimapRadarCanvas",),
                rationale=(
                    "WorldMinimapRadarCanvas: 2D world minimap parcel for-sale and auction overlay fills "
                    "drawn over live terrain; partial alpha keeps underlying terrain and parcel lines legible."
                ),
            ),
            "WorldMinimapRadarRendering.kt": BrutalistUiWashCanvasExemption(
                functions=("resolveMinimapRadarContrastColors",),
                rationale=(
                    "resolveMinimapRadarContrastColors: 2D world minimap camera FOV cone translucent fill "
                    "drawn over live terrain; partial alpha keeps underlying terrain and avatars legible."
                ),
            ),
        },
        non_ui_root_composable_allowlist=frozenset(
            {
                "app/src/main/kotlin/app/linkpoint/viewer/host/AppFeatureBuildStudioHostBridge.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/host/AppFeatureInventoryHostBridge.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/host/AppFeatureSettingsHostBridge.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/host/AppFeatureSocialHostBridge.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/host/AppFeatureWorldToolsHostBridge.kt",
                "app/src/main/kotlin/app/linkpoint/viewer/widgets/PresenceGlanceWidget.kt",
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/PresenceLocalizationCompose.kt",
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/theme/SubtleContainerTint.kt",
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/theme/Theme.kt",
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/theme/ThemeCatalogLocalization.kt",
            }
        ),
        unshaped_modal_exempt_files=frozenset({"WearUiAudio.kt"}),
        raw_modal_surface_container_high_allowlist={
            "AltMonitorSheet.kt": "Legacy nested card/composer raw surfaceContainerHigh fills inside AltMonitorSheet (out of scope for initial 5-modal migration; migrate to ThemedSurface to remove).",
            "AppearanceEditorSupport.kt": "Legacy bordered texture preview swatch using conditional surfaceContainerHigh/surfaceContainerLow (out of scope for initial 5-modal migration; migrate to ThemedSurface to remove).",
            "BlockedListScreen.kt": "Legacy selected-suggestion highlight rows inside BlockedListScreen dialog list (out of scope for initial 5-modal migration; migrate to ThemedSurface to remove).",
            "LslScriptEditorDialog.kt": "Read-only lock badge rendered inside surfaceContainerLowest code pane rather than directly on the dialog surface.",
            "LslScriptRevisionHistorySheet.kt": "Legacy revision target badge inside RevisionRowItem card (out of scope for initial 5-modal migration; migrate to ThemedSurface to remove).",
        },
        brutalist_wireframe_chrome_identity_exempt_files=frozenset(
            {"components/ThemedDialogChromeTokens.kt"}
        ),
        rigid_adaptive_row_exempt_files=frozenset(),
    )


def load_ui_token_exemption_manifest(
    manifest_path: Path,
) -> tuple[UiTokenExemptionManifest, list[str]]:
    """Parse and validate tools/ci/ui_token_exemption_manifest.json."""
    rel = UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH.as_posix()
    errors: list[str] = []
    if not manifest_path.is_file():
        return default_ui_token_exemption_manifest(), [f"{rel}:1: missing shared UI token exemption manifest"]
    try:
        raw = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return default_ui_token_exemption_manifest(), [f"{rel}:1: invalid JSON in UI token exemption manifest: {exc}"]

    if not isinstance(raw, dict):
        return default_ui_token_exemption_manifest(), [f"{rel}:1: manifest root must be a JSON object"]

    schema_version = raw.get("schema_version")
    if schema_version != 1:
        errors.append(f"{rel}:1: expected schema_version == 1, got {schema_version!r}")

    markers = raw.get("inline_exemption_markers")
    if not isinstance(markers, dict) or not all(
        isinstance(k, str) and isinstance(v, str) and v.strip() for k, v in markers.items()
    ):
        errors.append(f"{rel}:1: inline_exemption_markers must be a non-empty string map")
        markers = {}
    else:
        contract_path = manifest_path.parent / "contracts" / "guardrail-contracts.v1.json"
        if contract_path.is_file():
            try:
                contract = json.loads(contract_path.read_text(encoding="utf-8"))
                android_cfg = (
                    contract.get("exemptionCommentPrefixes", {}).get("android", {})
                    if isinstance(contract, dict)
                    else {}
                )
                contract_prefix = android_cfg.get("prefix")
                contract_markers = android_cfg.get("inlineMarkers")
                if isinstance(contract_prefix, str) and contract_prefix:
                    for key, value in markers.items():
                        if not value.startswith(contract_prefix):
                            errors.append(
                                f"{rel}:1: inline_exemption_markers[{key!r}]={value!r} "
                                f"must start with synced contract prefix {contract_prefix!r}"
                            )
                if isinstance(contract_markers, dict) and contract_markers != markers:
                    errors.append(
                        f"{rel}:1: inline_exemption_markers diverges from "
                        f"{GUARDRAIL_CONTRACTS_REL_PATH.as_posix()}"
                    )
            except (OSError, json.JSONDecodeError) as exc:
                errors.append(
                    f"{GUARDRAIL_CONTRACTS_REL_PATH.as_posix()}:1: failed to parse synced guardrail contract: {exc}"
                )

    parsed_lists: dict[str, list[str]] = {}
    for key in _REQUIRED_MANIFEST_STRING_LIST_KEYS:
        val = raw.get(key)
        if not isinstance(val, list) or not all(isinstance(item, str) and item.strip() for item in val):
            errors.append(f"{rel}:1: '{key}' must be a list of non-empty strings")
            parsed_lists[key] = []
        else:
            parsed_lists[key] = list(val)

    tokens_file = raw.get("viewport_overlay_tokens_file")
    if not isinstance(tokens_file, str) or not tokens_file.strip():
        errors.append(f"{rel}:1: 'viewport_overlay_tokens_file' must be a non-empty string")
        tokens_file = "ViewportOverlayTokens.kt"

    counts_raw = raw.get("decorative_or_glass_gated_surface_fill_counts")
    counts: dict[str, int] = {}
    if not isinstance(counts_raw, dict):
        errors.append(f"{rel}:1: 'decorative_or_glass_gated_surface_fill_counts' must be an object")
    else:
        for k, v in counts_raw.items():
            if not isinstance(k, str) or not isinstance(v, int) or isinstance(v, bool) or v < 0:
                errors.append(
                    f"{rel}:1: invalid decorative_or_glass_gated_surface_fill_counts entry {k!r}: {v!r}"
                )
            else:
                counts[k] = v

    non_spacing_raw = raw.get("non_spacing_inline_exemption_allowlists")
    non_spacing_allowlists: dict[str, frozenset[str]] = {}
    if not isinstance(non_spacing_raw, dict):
        errors.append(f"{rel}:1: 'non_spacing_inline_exemption_allowlists' must be an object")
    else:
        for marker, files in non_spacing_raw.items():
            if (
                not isinstance(marker, str)
                or not marker.strip()
                or not isinstance(files, list)
                or not all(isinstance(item, str) and item.strip() for item in files)
            ):
                errors.append(
                    f"{rel}:1: invalid non_spacing_inline_exemption_allowlists entry {marker!r}: {files!r}"
                )
            else:
                non_spacing_allowlists[marker] = frozenset(files)

    brutalist_wash_exempt_raw = raw.get("brutalist_ui_wash_exempt_canvas_overlays", {})
    brutalist_wash_exempt: dict[str, BrutalistUiWashCanvasExemption] = {}
    if not isinstance(brutalist_wash_exempt_raw, dict):
        errors.append(f"{rel}:1: 'brutalist_ui_wash_exempt_canvas_overlays' must be an object")
    else:
        allowed_scope_keys = frozenset({"rationale", "functions", "line_ranges"})
        for k, v in brutalist_wash_exempt_raw.items():
            if not isinstance(k, str) or not k.strip() or not isinstance(v, dict):
                errors.append(
                    f"{rel}:1: invalid brutalist_ui_wash_exempt_canvas_overlays entry {k!r}: "
                    f"expected scoped object with 'rationale' and 'functions' and/or 'line_ranges', got {v!r}"
                )
                continue
            unknown_keys = sorted(set(v.keys()) - allowed_scope_keys)
            if unknown_keys:
                errors.append(
                    f"{rel}:1: invalid brutalist_ui_wash_exempt_canvas_overlays entry {k!r}: "
                    f"unknown keys {unknown_keys!r}"
                )
                continue
            rationale = v.get("rationale")
            if not isinstance(rationale, str) or not rationale.strip():
                errors.append(
                    f"{rel}:1: invalid brutalist_ui_wash_exempt_canvas_overlays entry {k!r}: "
                    f"'rationale' must be a non-empty string"
                )
                continue
            functions_raw = v.get("functions", [])
            if (
                not isinstance(functions_raw, list)
                or not all(
                    isinstance(fn, str) and re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", fn) is not None
                    for fn in functions_raw
                )
            ):
                errors.append(
                    f"{rel}:1: invalid brutalist_ui_wash_exempt_canvas_overlays entry {k!r}: "
                    f"'functions' must be a list of valid Kotlin function identifiers"
                )
                continue
            line_ranges_raw = v.get("line_ranges", [])
            parsed_line_ranges: list[tuple[int, int]] = []
            line_ranges_valid = isinstance(line_ranges_raw, list)
            if line_ranges_valid:
                for item in line_ranges_raw:
                    if (
                        not isinstance(item, list)
                        or len(item) != 2
                        or not isinstance(item[0], int)
                        or isinstance(item[0], bool)
                        or not isinstance(item[1], int)
                        or isinstance(item[1], bool)
                        or item[0] < 1
                        or item[1] < item[0]
                    ):
                        line_ranges_valid = False
                        break
                    parsed_line_ranges.append((item[0], item[1]))
            if not line_ranges_valid:
                errors.append(
                    f"{rel}:1: invalid brutalist_ui_wash_exempt_canvas_overlays entry {k!r}: "
                    f"'line_ranges' must be a list of [startLine, endLine] pairs with 1 <= startLine <= endLine"
                )
                continue
            if not functions_raw and not parsed_line_ranges:
                errors.append(
                    f"{rel}:1: invalid brutalist_ui_wash_exempt_canvas_overlays entry {k!r}: "
                    f"must declare at least one function name or line range"
                )
                continue
            brutalist_wash_exempt[k] = BrutalistUiWashCanvasExemption(
                rationale=rationale,
                functions=tuple(functions_raw),
                line_ranges=tuple(parsed_line_ranges),
            )

    unshaped_modal_exempt_raw = raw.get("unshaped_modal_exempt_files", [])
    unshaped_modal_exempt: list[str] = []
    if not isinstance(unshaped_modal_exempt_raw, list) or not all(
        isinstance(item, str) and item.strip() for item in unshaped_modal_exempt_raw
    ):
        errors.append(f"{rel}:1: 'unshaped_modal_exempt_files' must be a list of non-empty strings")
    else:
        unshaped_modal_exempt = list(unshaped_modal_exempt_raw)

    raw_modal_sch_raw = raw.get("raw_modal_surface_container_high_allowlist", {})
    raw_modal_sch_allowlist: dict[str, str] = {}
    if not isinstance(raw_modal_sch_raw, dict):
        errors.append(f"{rel}:1: 'raw_modal_surface_container_high_allowlist' must be an object")
    else:
        for k, v in raw_modal_sch_raw.items():
            if not isinstance(k, str) or not k.strip() or not isinstance(v, str) or not v.strip():
                errors.append(
                    f"{rel}:1: invalid raw_modal_surface_container_high_allowlist entry {k!r}: {v!r}"
                )
            else:
                raw_modal_sch_allowlist[k] = v

    brutalist_wireframe_exempt_raw = raw.get("brutalist_wireframe_chrome_identity_exempt_files", [])
    brutalist_wireframe_exempt: list[str] = []
    if not isinstance(brutalist_wireframe_exempt_raw, list) or not all(
        isinstance(item, str) and item.strip() for item in brutalist_wireframe_exempt_raw
    ):
        errors.append(
            f"{rel}:1: 'brutalist_wireframe_chrome_identity_exempt_files' must be a list of non-empty strings"
        )
    else:
        brutalist_wireframe_exempt = list(brutalist_wireframe_exempt_raw)

    rigid_adaptive_row_exempt_raw = raw.get("rigid_adaptive_row_exempt_files", [])
    rigid_adaptive_row_exempt: list[str] = []
    if not isinstance(rigid_adaptive_row_exempt_raw, list) or not all(
        isinstance(item, str) and item.strip() for item in rigid_adaptive_row_exempt_raw
    ):
        errors.append(
            f"{rel}:1: 'rigid_adaptive_row_exempt_files' must be a list of non-empty strings"
        )
    else:
        rigid_adaptive_row_exempt = list(rigid_adaptive_row_exempt_raw)

    manifest = UiTokenExemptionManifest(
        schema_version=schema_version if isinstance(schema_version, int) else 0,
        inline_exemption_markers=dict(markers),
        raw_black_white_exempt_files=frozenset(parsed_lists["raw_black_white_exempt_files"]),
        raw_dialog_exempt_files=frozenset(parsed_lists["raw_dialog_exempt_files"]),
        raw_dropdown_menu_exempt_files=frozenset(parsed_lists["raw_dropdown_menu_exempt_files"]),
        raw_material3_control_exempt_files=frozenset(parsed_lists["raw_material3_control_exempt_files"]),
        raw_snackbar_host_exempt_files=frozenset(parsed_lists["raw_snackbar_host_exempt_files"]),
        core_chrome_wrapper_files=frozenset(parsed_lists["core_chrome_wrapper_files"]),
        core_divider_wrapper_files=frozenset(parsed_lists["core_divider_wrapper_files"]),
        raw_font_scale_allowed_files=frozenset(parsed_lists["raw_font_scale_allowed_files"]),
        docked_sheet_and_canonical_shell_files=tuple(parsed_lists["docked_sheet_and_canonical_shell_files"]),
        canonical_theme_registry_files=frozenset(parsed_lists["canonical_theme_registry_files"]),
        shell_chrome_allowed_core_imports=frozenset(parsed_lists["shell_chrome_allowed_core_imports"]),
        motion_tokens_allowed_world_imports=frozenset(parsed_lists["motion_tokens_allowed_world_imports"]),
        desktop_chrome_adaptive_height_files=tuple(parsed_lists["desktop_chrome_adaptive_height_files"]),
        viewport_overlay_guarded_files=tuple(parsed_lists["viewport_overlay_guarded_files"]),
        viewport_overlay_tokens_file=tokens_file,
        pip_boy_audited_shared_files=frozenset(parsed_lists["pip_boy_audited_shared_files"]),
        raw_disabled_modifier_alpha_exempt_files=frozenset(
            parsed_lists["raw_disabled_modifier_alpha_exempt_files"]
        ),
        self_tinted_semantic_fill_helper_exempt_files=frozenset(
            parsed_lists["self_tinted_semantic_fill_helper_exempt_files"]
        ),
        verified_container_alpha_exemption_files=frozenset(
            parsed_lists["verified_container_alpha_exemption_files"]
        ),
        decorative_or_glass_gated_surface_fill_counts=counts,
        window_container_size_breakpoint_exempt_files=frozenset(
            parsed_lists["window_container_size_breakpoint_exempt_files"]
        ),
        ui_kotlin_source_roots=tuple(parsed_lists["ui_kotlin_source_roots"])
        or DEFAULT_UI_KOTLIN_SOURCE_ROOTS,
        circle_shape_exempt_files=frozenset(parsed_lists["circle_shape_exempt_files"]),
        non_spacing_inline_exemption_allowlists=non_spacing_allowlists,
        win95_chrome_bevel_guarded_files=frozenset(parsed_lists["win95_chrome_bevel_guarded_files"]),
        non_ui_module_lcars_contract_files=frozenset(
            parsed_lists["non_ui_module_lcars_contract_files"]
        ),
        brutalist_ui_wash_exempt_canvas_overlays=brutalist_wash_exempt,
        non_ui_root_composable_allowlist=frozenset(
            parsed_lists["non_ui_root_composable_allowlist"]
        ),
        unshaped_modal_exempt_files=frozenset(unshaped_modal_exempt),
        raw_modal_surface_container_high_allowlist=raw_modal_sch_allowlist,
        brutalist_wireframe_chrome_identity_exempt_files=frozenset(brutalist_wireframe_exempt),
        rigid_adaptive_row_exempt_files=frozenset(rigid_adaptive_row_exempt),
    )
    return manifest, errors


# --- Fast Comment / String Stripping & Offset Utilities ---


def _compute_line_starts(lines: Sequence[str]) -> list[int]:
    starts: list[int] = []
    offset = 0
    for line in lines:
        starts.append(offset)
        offset += len(line) + 1
    return starts


@lru_cache(maxsize=4)
def _get_raw_lines(source: str) -> tuple[str, ...]:
    return tuple(source.splitlines())


@lru_cache(maxsize=4)
def _get_masked_lines(source: str) -> tuple[str, ...]:
    return tuple(mask_kotlin_strings_and_comments_fast(source).splitlines())


@lru_cache(maxsize=4)
def _get_line_starts(source: str) -> tuple[int, ...]:
    return tuple(_compute_line_starts(_get_raw_lines(source)))


def _line_index_for_offset(line_starts: Sequence[int], offset: int) -> int:
    if not line_starts:
        return 0
    idx = bisect_right(line_starts, offset) - 1
    return idx if idx >= 0 else 0


def _find_matching_delimiter(code: str, open_idx: int, open_ch: str, close_ch: str) -> int:
    depth = 0
    n = len(code)
    i = open_idx
    while i < n:
        ch = code[i]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _extract_top_level_call_args_from_masked(masked: str, open_paren_idx: int) -> str:
    """Return top-level (parenDepth==1, braceDepth==0) text inside balanced (...) starting at open_paren_idx."""
    n = len(masked)
    paren_depth = 0
    brace_depth = 0
    out: list[str] = []
    i = open_paren_idx
    while i < n:
        ch = masked[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            paren_depth -= 1
            if paren_depth == 0:
                break
        elif ch == "{":
            brace_depth += 1
        elif ch == "}":
            if brace_depth > 0:
                brace_depth -= 1
        else:
            if paren_depth == 1 and brace_depth == 0:
                out.append(" " if ch == "\n" else ch)
        i += 1
    return "".join(out)


def _find_balanced_paren_ranges(masked: str, call_start_re: re.Pattern[str]) -> list[tuple[int, int]]:
    ranges: list[tuple[int, int]] = []
    for m in call_start_re.finditer(masked):
        open_idx = m.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        if close_idx > open_idx:
            ranges.append((m.start(), close_idx))
    return ranges


def _in_any_range(pos: int, ranges: Sequence[tuple[int, int]]) -> bool:
    for start, end in ranges:
        if start <= pos <= end:
            return True
    return False


def _extract_function_lines(raw_lines: Sequence[str], masked_lines: Sequence[str], signature_prefix: str) -> list[tuple[int, str, str]]:
    start_idx = -1
    for i, mline in enumerate(masked_lines):
        if mline.lstrip().startswith(signature_prefix):
            start_idx = i
            break
    if start_idx < 0:
        return []
    result: list[tuple[int, str, str]] = []
    brace_depth = 0
    saw_body = False
    for i in range(start_idx, len(raw_lines)):
        mline = masked_lines[i] if i < len(masked_lines) else ""
        result.append((i + 1, raw_lines[i], mline))
        for ch in mline:
            if ch == "{":
                brace_depth += 1
                saw_body = True
            elif ch == "}":
                brace_depth -= 1
        if saw_body and brace_depth == 0:
            break
    return result


# --- Precompiled Patterns ---

_DECLARATION_LINE_RE = re.compile(
    r"^(?:(?:private|internal|public|protected|override|inline|data|sealed|abstract|open)\s+)*(?:fun|class)\b"
)
# Shared descriptive multi-word rationale pattern (at least 2 words of >= 2 chars starting with alphanumeric).
_WAIVER_RATIONALE_RE_FRAGMENT = r"[A-Za-z0-9][A-Za-z0-9_./():-]+\s+[A-Za-z0-9][A-Za-z0-9_./():-]+"
_WAIVER_COLON_RATIONALE_RE = re.compile(rf"^\s*:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}")

_NON_SPACING_INLINE_WAIVER_MARKERS: tuple[str, ...] = (
    "guardrail-allow-hardcoded-color",
    "guardrail-allow-container-alpha",
    "guardrail-allow-self-tinted-fill",
    "guardrail-allow-hardcoded-font-size",
    "guardrail-allow-pipboy-low-alpha-stroke",
    "guardrail-allow-modifier-alpha",
    "guardrail-allow-disabled-border",
    "guardrail-allow-contrast-clamped-border",
    "guardrail-allow-raw-bevel3d",
    "guardrail-allow-disabled-alpha",
)
_NON_SPACING_INLINE_WAIVER_RE = re.compile(
    r"//\s*(" + "|".join(re.escape(m) for m in _NON_SPACING_INLINE_WAIVER_MARKERS) + r")\b([^\n]*)"
)

_RAW_BLACK_WHITE_RE = re.compile(
    r"\bColor\.(White|Black|DarkGray|Gray|LightGray|Red|Green|Blue|Yellow|Cyan|Magenta)\b"
)
_RAW_HEX_COLOR_RE = re.compile(r"\bColor\s*\(\s*0[xX][0-9A-Fa-f_]+[lL]?\s*\)")
_INLINE_COLOR_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-hardcoded-color:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)

_ROUNDED_CORNER_SHAPE_CALL_RE = re.compile(r"\bRoundedCornerShape\s*\(")
_LITERAL_DP_RE = re.compile(r"\b\d+(?:\.\d+)?\.dp\b")
_THEMED_BUTTON_CALL_RE = re.compile(r"\bThemedButton\s*\(")
_THEMED_BUTTON_OR_SURFACE_CALL_RE = re.compile(r"\b(ThemedButton|ThemedSurface)\s*\(")
_SMALL_SHAPE_OVERRIDE_RE = re.compile(r"\bshape\s*=\s*MaterialTheme\.shapes\.small\b")
_CIRCLE_SHAPE_OVERRIDE_RE = re.compile(r"\bshape\s*=\s*CircleShape\b")

_CORNER_LARGE_CLAMP_RE = re.compile(r"\bcornerLarge\.coerceAtLeast\b")
_ROUNDED_CORNER_PERCENT_NAMED_RE = re.compile(
    r"\b(?:percent|topStartPercent|topEndPercent|bottomStartPercent|bottomEndPercent)\s*="
)
_ROUNDED_CORNER_INT_PERCENT_ARG_RE = re.compile(r"^(?:[A-Za-z_][A-Za-z0-9_]*\s*=\s*)?\d+$")

_MODAL_CALL_RE = re.compile(r"\b(ModalBottomSheet|AlertDialog)\s*\(")
_TOP_LEVEL_SHAPE_ARG_RE = re.compile(r"\bshape\s*=")

_CIRCLE_SHAPE_RE = re.compile(r"\bCircleShape\b")

_RAW_MATERIAL3_CONTROLS = (
    "Button",
    "ElevatedButton",
    "FilledTonalButton",
    "OutlinedButton",
    "TextButton",
    "IconButton",
    "FilledIconButton",
    "FilledTonalIconButton",
    "OutlinedIconButton",
    "IconToggleButton",
    "FilledIconToggleButton",
    "FilledTonalIconToggleButton",
    "OutlinedIconToggleButton",
    "FloatingActionButton",
    "SmallFloatingActionButton",
    "LargeFloatingActionButton",
    "ExtendedFloatingActionButton",
    "Card",
    "ElevatedCard",
    "OutlinedCard",
    "AssistChip",
    "ElevatedAssistChip",
    "FilterChip",
    "ElevatedFilterChip",
    "InputChip",
    "SuggestionChip",
    "ElevatedSuggestionChip",
    "Checkbox",
    "TriStateCheckbox",
    "RadioButton",
    "Switch",
    "Slider",
    "RangeSlider",
    "TextField",
    "OutlinedTextField",
    "DropdownMenu",
    "ExposedDropdownMenu",
    "DropdownMenuItem",
    "Tab",
    "LeadingIconTab",
    "TabRow",
    "PrimaryTabRow",
    "SecondaryTabRow",
    "ScrollableTabRow",
    "PrimaryScrollableTabRow",
    "SecondaryScrollableTabRow",
    "ModalBottomSheet",
    "AlertDialog",
    "SnackbarHost",
    "CircularProgressIndicator",
    "LinearProgressIndicator",
    "SegmentedButton",
    "SingleChoiceSegmentedButtonRow",
    "MultiChoiceSegmentedButtonRow",
    "Badge",
    "BadgedBox",
    "ListItem",
)
_RAW_MATERIAL3_CONTROL_CALL_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(" + "|".join(_RAW_MATERIAL3_CONTROLS) + r")\s*[({]"
)
_RAW_DROPDOWN_MENU_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])(?:Exposed)?DropdownMenu\s*\(")
_RAW_SNACKBAR_HOST_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])SnackbarHost\s*\(")

_RAW_SAFE_AREA_INSET_RE = re.compile(
    r"\.(?:navigationBarsPadding|statusBarsPadding|systemBarsPadding)\s*\("
)
_REDUNDANT_SHEET_INSET_RE = re.compile(r"\.(navigationBarsPadding|imePadding)\s*\(")
_THEMED_BOTTOM_SHEET_CALL_RE = re.compile(r"\bThemedBottomSheet\s*\(")

_BORDER_LINE_RE = re.compile(r"\bBorderStroke\s*\(|\.borderStroke\s*\(|\.border\s*\(|\.themedBorder\s*\(")
_BORDER_ASSIGNMENT_LINE_RE = re.compile(
    r"\b(?:val|var)\s+[A-Za-z0-9_]*[Bb]order[A-Za-z0-9_]*\s*=|\bborder(?:Color)?\s*="
)
_SEMANTIC_CONTAINER_COPY_ALPHA_RE = re.compile(
    r"\b(?:primary|secondary|tertiary|error)Container\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b[^)]*\)"
)
_INLINE_CONTAINER_ALPHA_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-container-alpha:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_HUD_OVERLAY_SURFACE_COPY_ALPHA_RE = re.compile(
    r"\b(?:surface|surfaceContainer|surfaceContainerLowest|surfaceContainerLow|surfaceContainerHigh|surfaceContainerHighest)"
    r"\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b[^)]*\)"
)
_HUD_OVERLAY_SURFACE_TOKEN_COPY_ALPHA_RE = re.compile(
    r"\b(?:surface|surfaceContainer|surfaceContainerLowest|surfaceContainerLow|surfaceContainerHigh|surfaceContainerHighest)"
    r"\.copy\s*\([^)]*?\balpha\s*=\s*[A-Za-z0-9_.]*\b(?:hudOverlaySurfaceAlpha|hudMacroStripSurfaceAlpha)\b[^)]*\)"
)

_LIVE_HUD_OVERLAY_FILE_RE = re.compile(
    r"^(?:World.*|.*(?:Hud|Overlay).*|GroupsActiveTitleBanner\.kt|PrivacyShieldBanner\.kt|VirtualTouchJoystick\.kt|VoiceActionCoordinator\.kt)$"
)
_MODIFIER_ALPHA_CALL_START_RE = re.compile(r"\.alpha\s*\(")
_SIMPLE_IDENT_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")
_FLOAT_LITERAL_RE = re.compile(r"\b([0-9]+(?:\.[0-9]+)?)[fF]\b")

_RAW_SURFACE_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])Surface\s*\(")
_RAW_BORDER_STROKE_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])BorderStroke\s*\(")
_RAW_MODIFIER_BORDER_CALL_RE = re.compile(r"\.border\s*\(")
_TOKENIZED_LOOK_BORDER_DIRECT_ARG_RE = re.compile(
    r"^\s*(?:border\s*=\s*)?(?:LocalLinkpointLook\.current|look|resolved)\.[A-Za-z][A-Za-z0-9_]*Border\b\s*[,)]"
)
_MODIFIER_BORDER_FIRST_IDENT_ARG_RE = re.compile(
    r"^\s*(?:border\s*=\s*)?([A-Za-z_][A-Za-z0-9_]*)\s*[,)]"
)
_TOKENIZED_LOOK_BORDER_LET_PREFIX_RE = re.compile(
    r"\b(?:LocalLinkpointLook\.current|look|resolved)\.[A-Za-z][A-Za-z0-9_]*Border\??\.let\s*\{\s*(?:([A-Za-z_][A-Za-z0-9_]*)\s*->\s*)?([^{}]*)$"
)
_SHADOW_ELEVATION_LITERAL_RE = re.compile(r"\bshadowElevation\s*=\s*([0-9]+(?:\.[0-9]+)?)\.dp\b")
_TONAL_ELEVATION_LITERAL_RE = re.compile(r"\btonalElevation\s*=\s*([0-9]+(?:\.[0-9]+)?)\.dp\b")
_RAW_DIVIDER_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])(?:HorizontalDivider|VerticalDivider)\s*\(")

_ARRANGEMENT_SPACED_BY_RE = re.compile(r"\bArrangement\.spacedBy\s*\(")
_LITERAL_SPACED_BY_RE = re.compile(
    r"\bArrangement\.spacedBy\s*\(\s*(?:space\s*=\s*)?"
    r"(?:\d+(?:\.\d+)?\.dp\b"
    r"|if\s*\((?:[^()]|\([^()]*\))*\)\s*(?:\{\s*)?"
    r"(?:\d+(?:\.\d+)?\.dp\b|(?:[^,()]|\([^()]*\))+?\belse\s+(?:\{\s*)?\d+(?:\.\d+)?\.dp\b))"
)
_INLINE_LITERAL_SPACING_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-literal-spacing:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_DENSITY_TOKEN_REF_RE = re.compile(
    r"\b(?:LocalLinkpointDensity|densityTokens|microSpacing|compactSpacing|itemSpacing|listSpacing|sectionSpacing|spacingUnit)\b|layout\.look\.gap"
)
_WEAR_SPACING_TOKEN_REF_RE = re.compile(r"\bWearSpacingTokens\b")
_ZERO_CONTENT_PADDING_RE = re.compile(r"\bcontentPadding\s*=\s*PaddingValues\s*\(\s*0\.dp\s*\)")
_INLINE_ZERO_PADDING_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-zero-padding:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)

_HARDCODED_MONOSPACE_RE = re.compile(r"\bFontFamily\.Monospace\b")
_HARDCODED_FONT_SIZE_RE = re.compile(
    r"\b(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*(?:[Ff]ont[Ss]ize|[Ll]ine[Hh]eight|[Tt]ext[Ss]ize|[Ss]ize)(?:\s*:\s*[A-Za-z0-9_.<>?]+)?\s*=\s*(?:[^\n;]*?\b)?\d+(?:\.\d+)?\.sp\b"
    r"|\b(?:fontSize|lineHeight)\s*=\s*(?:(?:[^,\n;()]|\([^)\n]*\))*?\b)?\d+(?:\.\d+)?\.sp\b"
)
_INLINE_FONT_SIZE_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-hardcoded-font-size:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_NON_ZERO_LITERAL_ELEVATION_RE = re.compile(
    r"\b(?:shadowElevation|tonalElevation)\s*=[^,\n]*?\b(?!0(?:\.0+)?\.dp\b)\d+(?:\.\d+)?\.dp\b"
)

_RAW_COLOR_BLACK_RE = re.compile(r"\bColor\.Black\b")
_LCARS_CONTEXT_HEADER_RE = re.compile(
    r"\b(?:LcarsSplitFrameShell|LcarsElbowHeader|LcarsPillCap|LcarsPanelSpine|LcarsCodeBadge|LcarsSweepBar|LcarsDualCapsuleHandle|LcarsDecorativeText|LcarsFloaterElbowRail|LcarsCheckboxColors|resolveLcarsCheckboxColors|LcarsSwitchColors|LcarsRadioColors|LcarsSliderColors|showLcarsSweep|lcarsSweepColors|resolveLcarsDesktopSweepColors|lcarsLeadingCapWidth|FloaterElbowBadgeLayout|LCARS_SPLIT_FRAME|LCARS_PILL_CAP|LCARS_PILL|LCARS_ELBOW|LCARS_DUAL_CAPSULE|LCARS_CAP|SEGMENTED_PILLS|SkinSegmentedPillsLinearProgressIndicator|SkinSegmentedPillsCircularProgressIndicator|CardStyle\.CAP|HeadStyle\.SWEEP|isSweepDesk)\b"
    r"|\b(?:chrome\.(?:elbowBadge|showElbowBar)|(?:hudChrome|menuBarChrome|taskbarChrome)\.showElbowBar)\b"
    r"|\b(?:look|resolved|resolvedLook|LocalLinkpointLook\.current)\.lcars\b"
)
_LCARS_SHAPE_CONTEXT_HEADER_RE = _LCARS_CONTEXT_HEADER_RE
_LCARS_FLOATER_ELBOW_CONTEXT_HEADER_RE = re.compile(r"\bchrome\.(?:elbowBadge|showElbowBar)\b")
_LITERAL_PILL_999_RE = re.compile(r"\bRoundedCornerShape\s*\(\s*999(?:\.0)?\.dp\s*\)")
_INLINE_LCARS_SHAPE_RE = re.compile(r"\bRoundedCornerShape\s*\(")
_INLINE_LITERAL_LCARS_SHAPE_RE = re.compile(
    r"\bRoundedCornerShape\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
)
_PILL_999_DP_ARG_RE = re.compile(r"\b999(?:\.0+)?\.dp\b")
_NON_ZERO_DP_LITERAL_RE = re.compile(r"\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b")
_LCARS_CHROME_TOKENS_DECL_RE = re.compile(r"\bdata\s+class\s+LcarsChromeTokens\s*\(")
_LCARS_TOKENS_FOR_DECL_RE = re.compile(r"\bfun\s+(?:lcarsTokensFor|resolveLcarsTokens)\s*\(")
_RESOLVE_LCARS_TOKENS_DECL_RE = re.compile(r"\bfun\s+resolveLcarsTokens\s*\(")
_LCARS_CHROME_TOKENS_CALL_RE = re.compile(r"\bLcarsChromeTokens\s*\(")
_LCARS_DP_PARAM_RE = re.compile(r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*:\s*Dp\b")
_LCARS_NAMED_ARG_RE = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)$", re.DOTALL)
_LCARS_DP_SCALING_REF_RE = re.compile(r"\bscale\b|\bdensity\.")
_UNSCALED_LCARS_CHROME_TOKENS_RE = re.compile(r"\bLcarsChromeTokens(?:\s*\.\s*Default|\s*\(\s*\))")
_VIEWER_THEME_LCARS_CONST_DP_RE = re.compile(
    r"\b(?:const\s+)?(?:val|var)\s+LCARS_[A-Z0-9_]*\b[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\b(?:const\s+)?(?:val|var)\s+LCARS_[A-Z0-9_]*_DP\b\s*(?::\s*(?:Int|Float|Double|Long|Number))?\s*=\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)[fFdDlL]?\b"
)
_INLINE_LCARS_ELBOW_CANVAS_RE = re.compile(r"\b(?:elbowPath|Path\s*\(\s*\))\b|\barcTo\s*\(")
_HARDCODED_LCARS_GEOMETRY_DP_RE = re.compile(
    r"\b(?:spineWidth|barHeight|outerRadius|innerRadius|elbowOverhang|accentBlockWidth|endCapWidth"
    r"|iconSize|baseItemHeight|baseSubItemHeight|triggerMinSize|railWidth|railGap"
    r"|topBarHeight|bottomBarHeight|activeIndicatorHeight|frameHorizontalPadding|tabVerticalPadding"
    r"|overflowTriggerWidth|extraFixedHeight)\s*=\s*[^,\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|^\s*(?:height|width|minWidth|minHeight)\s*=\s*[^,\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\b(?:coerceAtLeast|coerceAtMost|coerceIn)\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\b(?:LCARS_ELBOW|LCARS_PILL_CAP|LCARS_PILL|LCARS_CAP|LCARS_DUAL_CAPSULE|LCARS_SPLIT_FRAME|SEGMENTED_PILLS|CardStyle\.CAP|HeadStyle\.SWEEP|isSweepDesk)\s*->\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\bPaddingValues\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\bBorderStroke\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\bborderStroke\s*\([^)\n]*?\bwidth\s*=\s*[^,\n)]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\.border\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\b(?:dialogPad|padding)\b[^)\n]*?[+\-]\s*(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
)
_HARDCODED_DEDICATED_LCARS_GEOMETRY_DP_RE = re.compile(
    r"\b(?:height|width|minWidth|minHeight)\s*=\s*[^,\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\.(?:width|height|heightIn|size|defaultMinSize|padding)\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\b(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*(?:\s*:\s*Dp)?\s*=\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|\b[A-Za-z_][A-Za-z0-9_]*\s*:\s*Dp\s*=\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|->\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
    r"|^\s*(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\s*,?\s*$"
    r"|\b(?:const\s+)?(?:val|var)\s+[A-Z][A-Z0-9_]*_DP\b\s*(?::\s*(?:Int|Float|Double|Long|Number))?\s*=\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)[fFdDlL]?\b"
    r"|\b[A-Z][A-Z0-9_]*_DP\b\s*\.\s*dp\b"
    r"|\([^)\n]*?\b[A-Z][A-Z0-9_]*_DP\b[^)\n]*?\)\s*\.\s*dp\b"
    r"|[+\-]\s*(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
)
_HARDCODED_LCARS_ELBOW_PADDING_RE = re.compile(
    r"\bpadding\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b"
)
_HARDCODED_LCARS_LETTER_SPACING_SP_RE = re.compile(
    r"\b(?:titleLetterSpacing|letterSpacing|labelLetterSpacing)\s*=\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.sp\b"
)
_NAMED_EXCESSIVE_FONT_WEIGHT_RE = re.compile(r"\bFontWeight\.(?:Black|ExtraBold|W800|W900)\b")
_NUMERIC_FONT_WEIGHT_RE = re.compile(r"\bFontWeight\s*\(\s*(?:weight\s*=\s*)?(\d+)\s*,?\s*\)")

_IMPORT_STATEMENT_RE = re.compile(r"^\s*import\s+([A-Za-z0-9_.*]+)")
_FORBIDDEN_LCARS_ARCH_IMPORT_RE = re.compile(
    r"^(?:app\.linkpoint\.core\.protocol|app\.linkpoint\.viewer\.net|com\.google\.android\.filament|app\.linkpoint\.viewer\.world)(?:\.|$)"
)
_CORE_PACKAGE_IMPORT_RE = re.compile(r"^app\.linkpoint\.core(?:\.|$)")
_LCARS_REFERENCE_WORD_RE = re.compile(r"lcars", re.IGNORECASE)

_FIXED_HEIGHT_MODIFIER_RE = re.compile(r"\.height\s*\(\s*(?!IntrinsicSize\.)[^)]+\)")
_HAIRLINE_FIXED_HEIGHT_MODIFIER_RE = re.compile(r"^\.height\s*\(\s*[0-4](?:\.0+)?\.dp\s*\)$")
_SPACER_FIXED_HEIGHT_LINE_RE = re.compile(r"\bSpacer\s*\([^)]*\.height\s*\(")

_FIXED_SIZE_TEXT_CONTAINER_HEADER_RE = re.compile(
    r"\b(?:Box|ThemedSurface|Surface|ThemedClickableSurface)\s*\("
)
_LITERAL_FIXED_SIZE_MODIFIER_RE = re.compile(
    r"\.size\s*\(\s*(?:(?:width\s*=\s*)?\d+(?:\.\d+)?\.dp(?:\s*,\s*height\s*=\s*\d+(?:\.\d+)?\.dp)?)\s*\)"
)
_COMPOSABLE_TEXT_CALL_RE = re.compile(r"\bText\s*\(")

_RAW_FONT_SCALE_READ_RE = re.compile(r"\.\s*fontScale\b")

_ANY_WHEN_HEADER_RE = re.compile(r"\bwhen\s*\([^)\n]*\)\s*\{")
_NAV_CHROME_BRANCH_VALUE_RE = re.compile(r"\bNavChrome\.[A-Z0-9_]+\b")
_ELSE_ARROW_BRANCH_RE = re.compile(r"\belse\s*->")

_VIEWPORT_SAFE_AREA_INSET_RE = re.compile(
    r"\b(?:viewportOverlay(?:Top|Bottom)?SafeAreaPadding|worldHudOverlayInsetPadding|WindowInsets\.safeDrawing)\b"
)
_RAW_CLICKABLE_RE = re.compile(r"\.clickable\s*\(")

_LOW_ALPHA_OUTLINE_VARIANT_RE = re.compile(
    r"\boutlineVariant\.copy\s*\([^)]*?\balpha\s*=\s*(?:[^)]*?\b)?(0(?:\.[0-9]+)?)f?\b"
)
_NON_BORDER_OUTLINE_VARIANT_CONTEXT_RE = re.compile(
    rf"\.background\s*\(|\bval\s+(?:contour|gridLineColor|hatchColor|unlitColor)\s*=|\bdisabledStroke\s*=|^\s*!(?:enabled|runEnabled)\s*->|\bif\s*\(\s*(?:enabled|itemEval\.isEligible|inScene)\s*\)|//\s*guardrail-allow-(?:disabled|contrast-clamped)-border:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_WINAMP_UNLIT_DOT_GUARD_RE = re.compile(
    r"\boutlineVariant\.copy\s*\(\s*alpha\s*=\s*if\s*\(\s*enabled\s*\)"
)
_DOT_BACKGROUND_RE = re.compile(r"\.background\s*\(")

_LOW_ALPHA_SEMANTIC_BORDER_TOKEN_RE = re.compile(
    r"\b(primary|secondary|tertiary|error|ok|warn|controlBorder)\.copy\s*\(\s*alpha\s*=\s*(?:if\s*\([^)]*\)\s*)?(0(?:\.[0-9]+)?)f?\b"
)
_SEMANTIC_BORDER_CONTEXT_RE = re.compile(
    r"\b(?:borderColor|border|badgeBorder|pillBorder|avatarBorder|statusBorder|headerBorder|cardBorder|modeBorderColor|borderStroke|themedBorder)\b|\.border\s*\("
)
_DECORATIVE_DIVIDER_CONTEXT_RE = re.compile(
    r"\b(?:ThemedHorizontalDivider|HorizontalDivider|VerticalDivider)\s*\("
)
_NON_BORDER_SEMANTIC_LINE_RE = re.compile(
    rf"\.background\s*\(|\b(?:containerColor|backgroundColor|contentColor|badgeBackground|trackColor|indicatorColor|disabledStroke|buttonOutlinedDisabledBorderColor|ThemedHorizontalDivider|HorizontalDivider|VerticalDivider)\b|\bval\s+(?:contour|gridLineColor|hatchColor|unlitColor|selectionFill|fingerRingFillColor|fingerRingStrokeColor|crosshairColor|reticleFillColor)\s*=|\b(?:drawLine|drawCircle|drawRect|drawArc|drawPath|RadarCrosshairStyle)\b|^\s*!(?:enabled|runEnabled)\s*->|\bif\s*\(\s*(?:enabled|itemEval\.isEligible)\s*\)|//\s*guardrail-allow-(?:disabled|contrast-clamped)-border:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_BORDER_BLOCK_START_RE = re.compile(
    r"\b(?:borderColor|border|badgeBorder|pillBorder|avatarBorder|statusBorder|headerBorder|cardBorder|modeBorderColor)\s*=|\bborderStroke\s*\(|\bthemedBorder\s*\(|\.border\s*\("
)
_DISABLED_ENFORCE_CONTRAST_RE = re.compile(r"\benforceContrast\s*=\s*(?:false|enabled|inScene)\b")
_ELSE_WORD_RE = re.compile(r"\belse\b")

_PIP_BOY_ACCENT_COPY_START_RE = re.compile(
    r"\b(?:(?:cs|colorScheme|MaterialTheme\.colorScheme)\.)?(?:primary|primaryContainer|resolvedAccent)\.copy\s*\("
)
_PIP_BOY_CHROME_STROKE_CONTEXT_RE = re.compile(
    r"\b(?:borderStroke|borderColor|themedBorder|ThemedHorizontalDivider|ThemedVerticalDivider|drawRect|drawLine|dimAccent|pipBoyCornerBrackets)\b"
)
_PIP_BOY_CONTEXT_MARKER_RE = re.compile(r"\b(?:isPipBoy|PipBoy\w*|PIP_BOY|pipBoy\w*)\b")
_PIP_BOY_LOW_ALPHA_STROKE_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-pipboy-low-alpha-stroke:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_PIP_BOY_LOW_ALPHA_STROKE_MIN_ALPHA = 1.0

_DIRECT_DISABLED_ALPHA_REF_RE = re.compile(r"\bThemedControlStateTokens\.DISABLED_ALPHA\b")
_HIGH_CONTRAST_DISABLED_ALPHA_REF_RE = re.compile(r"\bHIGH_CONTRAST_DISABLED_ALPHA\b")
_INLINE_DISABLED_ALPHA_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-disabled-alpha:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_RAW_BEVEL3D_FRAME_CALL_RE = re.compile(r"\bbevel3DFrame\s*\(")
_INLINE_RAW_BEVEL3D_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-raw-bevel3d:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)

_THEMED_SURFACE_CALL_RE = re.compile(r"\bThemedSurface\s*\(")
_PANEL_SURFACE_ROLE_RE = re.compile(r"\brole\s*=\s*ThemedSurfaceRole\.(?:PANEL|VIEWPORT_OVERLAY)\b")
_PANEL_SURFACE_OVERRIDE_ARG_RE = re.compile(r"\b(shape|borderColor)\s*=")

_ON_CONTAINER_COPY_CALL_START_RE = re.compile(
    r"\bon(?:Primary|Secondary|Tertiary|Error)Container\.copy\s*\("
)
_ALPHA_PARAM_START_RE = re.compile(r"\balpha\s*=\s*")
_FLOAT_NUMERIC_LITERAL_RE = re.compile(r"(?<![A-Za-z0-9_.])([0-9]+(?:\.[0-9]+)?)[fF]?\b")

_NON_SCROLLABLE_MODAL_CALL_START_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(ThemedDialog|ThemedBottomSheet)\s*\("
)
_SCROLLABLE_BODY_FALSE_ARG_RE = re.compile(r"\bscrollableBody\s*=\s*false\b")
_PINNED_MODAL_FOOTER_SLOT_ARG_RE = re.compile(r"\b(confirmButton|dismissButton|footer)\s*=")
_MODAL_SCROLLABLE_CONTAINER_CALL_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(Column|LazyColumn|LazyVerticalGrid|LazyVerticalStaggeredGrid)\s*\("
)
_VERTICAL_SCROLL_MODIFIER_RE = re.compile(r"\.verticalScroll\s*\(")
_HEIGHT_IN_MAX_MODIFIER_RE = re.compile(r"\.heightIn\s*\([^)]*\bmax\s*=")
_WEIGHT_MODIFIER_RE = re.compile(r"\.weight\s*\(")
_COMPOSABLE_CALL_OR_CONTROL_FLOW_START_RE = re.compile(r"[A-Z][A-Za-z0-9_]*\s*[({]")

_FIXED_CHUNKED_TWO_GRID_RE = re.compile(r"\.chunked\s*\(\s*2\s*\)")


# --- Individual Rule Helpers ---

def find_hardcoded_color_violations(
    source: str,
    display_path: str,
    *,
    exempt_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in exempt_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "Color" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if "Color" not in mline:
            continue
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        if _INLINE_COLOR_EXEMPTION_RE.search(raw_line) is not None:
            continue
        if _RAW_BLACK_WHITE_RE.search(mline) is not None or _RAW_HEX_COLOR_RE.search(mline) is not None:
            violations.append(
                f"{display_path}:{idx + 1}: forbidden raw Color.White / Color.Black / Color(0x...) literal "
                f"(use MaterialTheme.colorScheme or LocalLinkpoint.current): {raw_line.strip()}"
            )
    return violations


def find_unconditional_rounded_corner_shape_dp_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "RoundedCornerShape" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _ROUNDED_CORNER_SHAPE_CALL_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        snippet = masked[open_idx : close_idx + 1] if close_idx > open_idx else masked[open_idx : open_idx + 400]
        if _LITERAL_DP_RE.search(snippet) is not None:
            line_idx = _line_index_for_offset(line_starts, match.start())
            if line_idx not in reported:
                reported.add(line_idx)
                trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{line_idx + 1}: unconditional RoundedCornerShape(<literal>.dp) "
                    f"(use MaterialTheme.shapes or LocalLinkpointLayout.current shape helpers): {trimmed}"
                )
    return violations


def find_themed_button_material_small_shape_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "ThemedButton" not in masked or "shapes" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _THEMED_BUTTON_CALL_RE.finditer(masked):
        args = _extract_top_level_call_args_from_masked(masked, match.end() - 1)
        if _SMALL_SHAPE_OVERRIDE_RE.search(args) is not None:
            line_idx = _line_index_for_offset(line_starts, match.start())
            trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{line_idx + 1}: ThemedButton overrides look.buttonShape with "
                f"MaterialTheme.shapes.small: {trimmed}"
            )
    return violations


def find_themed_button_or_surface_circle_shape_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "CircleShape" not in masked or ("ThemedButton" not in masked and "ThemedSurface" not in masked):
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _THEMED_BUTTON_OR_SURFACE_CALL_RE.finditer(masked):
        args = _extract_top_level_call_args_from_masked(masked, match.end() - 1)
        if _CIRCLE_SHAPE_OVERRIDE_RE.search(args) is not None:
            control = match.group(1)
            line_idx = _line_index_for_offset(line_starts, match.start())
            trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            fallback_token = (
                "look.buttonShape"
                if control == "ThemedButton"
                else "look.badgeShape / look.tileShape / look.cardShape"
            )
            violations.append(
                f"{display_path}:{line_idx + 1}: {control} overrides {fallback_token} with "
                f"CircleShape: {trimmed}"
            )
    return violations


_THEMED_SURFACE_OR_CLICKABLE_CALL_RE = re.compile(
    r"(?<![A-Za-z0-9_])"
    r"(ThemedSurface|ThemedClickableSurface|ThemedStatusCard|ThemedViewportOverlay|themedBorder)\s*\("
)
_LOCAL_VAL_DECL_RE = re.compile(
    r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=\n]+)?=[ \t]*(\n[ \t]*[^\n]+|[^\n]+)"
)
_THEMED_SURFACE_BORDER_GUARDED_CALL_RE = re.compile(
    r"(?<![A-Za-z0-9_])(ThemedSurface|ThemedClickableSurface|ThemedCard)\s*\("
)
_MATERIAL_THEME_SHAPES_REF_RE = re.compile(r"\bMaterialTheme\s*\.\s*shapes\s*\.")
_OUTLINE_VARIANT_TOKEN_RE = re.compile(r"\boutlineVariant\b")
_CLIP_CALL_RE = re.compile(r"\.\s*clip\s*\(")


def _extract_named_arg_from_call(args_masked: str, param_name: str) -> str:
    """Extract the top-level named argument value for ``param_name = ...`` from masked call args."""
    depth_p = depth_b = depth_s = 0
    start = 0
    parts: list[str] = []
    for idx, ch in enumerate(args_masked):
        if ch == "(":
            depth_p += 1
        elif ch == ")":
            depth_p -= 1
        elif ch == "{":
            depth_b += 1
        elif ch == "}":
            depth_b -= 1
        elif ch == "[":
            depth_s += 1
        elif ch == "]":
            depth_s -= 1
        elif ch == "," and depth_p == 0 and depth_b == 0 and depth_s == 0:
            parts.append(args_masked[start:idx])
            start = idx + 1
    parts.append(args_masked[start:])
    named_re = re.compile(rf"^\s*{re.escape(param_name)}\s*=\s*(.*)$", re.DOTALL)
    for part in parts:
        match = named_re.match(part)
        if match is not None:
            return match.group(1)
    return ""


def find_themed_surface_material_shapes_violations(source: str, display_path: str) -> list[str]:
    """Flag themed container/border calls passing shape = MaterialTheme.shapes.* (directly or via local val)."""
    if "MaterialTheme.shapes" not in source and "shapes." not in source:
        return []
    if (
        "ThemedSurface" not in source
        and "ThemedClickableSurface" not in source
        and "ThemedStatusCard" not in source
        and "ThemedViewportOverlay" not in source
        and "themedBorder" not in source
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []

    events: list[tuple[int, int, object, object]] = []
    for idx, ch in enumerate(masked):
        if ch == "{":
            events.append((idx, 0, "{", None))
        elif ch == "}":
            events.append((idx, 0, "}", None))
    for vm in _LOCAL_VAL_DECL_RE.finditer(masked):
        is_material_shape = _MATERIAL_THEME_SHAPES_REF_RE.search(vm.group(2)) is not None
        events.append((vm.start(), 1, vm.group(1), is_material_shape))
    for cm in _THEMED_SURFACE_OR_CLICKABLE_CALL_RE.finditer(masked):
        events.append((cm.start(), 2, cm, None))
    events.sort(key=lambda item: (item[0], item[1]))

    scopes: list[dict[str, bool]] = [{}]
    for _, kind, payload, extra in events:
        if kind == 0:
            if payload == "{":
                scopes.append({})
            elif len(scopes) > 1:
                scopes.pop()
        elif kind == 1:
            scopes[-1][str(payload)] = bool(extra)
        else:
            match = payload
            assert isinstance(match, re.Match)
            close_idx = _find_matching_paren_masked(masked, match.end() - 1)
            if close_idx == -1:
                continue
            shape_arg = _extract_named_arg_from_call(masked[match.end() : close_idx], "shape")
            if not shape_arg.strip():
                continue
            matched_material_shape = _MATERIAL_THEME_SHAPES_REF_RE.search(shape_arg) is not None
            if not matched_material_shape:
                resolved_vars: dict[str, bool] = {}
                for scope in scopes:
                    resolved_vars.update(scope)
                for var_name, is_mat in resolved_vars.items():
                    if not is_mat:
                        continue
                    if (
                        re.search(
                            rf"(?<![A-Za-z0-9_.]){re.escape(var_name)}(?![A-Za-z0-9_])",
                            shape_arg,
                        )
                        is not None
                    ):
                        matched_material_shape = True
                        break
            if matched_material_shape:
                line_idx = _line_index_for_offset(line_starts, match.start())
                trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                control = match.group(1)
                violations.append(
                    f"{display_path}:{line_idx + 1}: {control} overrides layout-pack shape with "
                    f"MaterialTheme.shapes.* (omit shape to inherit ThemedSurfaceRole defaults or "
                    f"use look.*Shape): {trimmed}"
                )
    return violations


def find_themed_surface_outline_variant_border_violations(source: str, display_path: str) -> list[str]:
    """Flag ThemedSurface/ThemedClickableSurface/ThemedCard calls passing outlineVariant borders."""
    if "outlineVariant" not in source:
        return []
    if (
        "ThemedSurface" not in source
        and "ThemedClickableSurface" not in source
        and "ThemedCard" not in source
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _THEMED_SURFACE_BORDER_GUARDED_CALL_RE.finditer(masked):
        close_idx = _find_matching_paren_masked(masked, match.end() - 1)
        if close_idx == -1:
            continue
        args_text = masked[match.end() : close_idx]
        border_arg = _extract_named_arg_from_call(args_text, "border")
        border_color_arg = _extract_named_arg_from_call(args_text, "borderColor")
        if (
            _OUTLINE_VARIANT_TOKEN_RE.search(border_arg) is not None
            or _OUTLINE_VARIANT_TOKEN_RE.search(border_color_arg) is not None
        ):
            line_idx = _line_index_for_offset(line_starts, match.start())
            trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            control = match.group(1)
            violations.append(
                f"{display_path}:{line_idx + 1}: {control} overrides look.cardBorder with "
                f"outlineVariant (omit border/borderColor or pass null to inherit layout-pack "
                f"border tokens): {trimmed}"
            )
    return violations


def find_clip_material_shapes_violations(source: str, display_path: str) -> list[str]:
    """Flag .clip(MaterialTheme.shapes.*) calls that bypass layout-pack geometry."""
    if "clip" not in source or "shapes" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _CLIP_CALL_RE.finditer(masked):
        close_idx = _find_matching_paren_masked(masked, match.end() - 1)
        if close_idx == -1:
            continue
        inner = masked[match.end() : close_idx]
        if _MATERIAL_THEME_SHAPES_REF_RE.search(inner) is not None:
            line_idx = _line_index_for_offset(line_starts, match.start())
            trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{line_idx + 1}: .clip(MaterialTheme.shapes.*) bypasses "
                f"layout-pack geometry (use look.tileShape, look.cardShape, or look.badgeShape): "
                f"{trimmed}"
            )
    return violations


def find_corner_large_clamp_and_percent_shape_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    has_clamp = "cornerLarge" in masked
    has_rcs = "RoundedCornerShape" in masked
    if not has_clamp and not has_rcs:
        return []
    raw_lines = _get_raw_lines(source)
    violations: list[str] = []
    if has_clamp:
        masked_lines = _get_masked_lines(source)
        for idx, mline in enumerate(masked_lines):
            if "cornerLarge" in mline and _CORNER_LARGE_CLAMP_RE.search(mline) is not None:
                trimmed = raw_lines[idx].strip() if idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{idx + 1}: forbidden cornerLarge.coerceAtLeast clamp "
                    f"(use layout.cornerLarge directly): {trimmed}"
                )
    if has_rcs:
        line_starts = _get_line_starts(source)
        reported_percent: set[int] = set()
        for match in _ROUNDED_CORNER_SHAPE_CALL_RE.finditer(masked):
            top_args = _extract_top_level_call_args_from_masked(masked, match.end() - 1)
            has_named = _ROUNDED_CORNER_PERCENT_NAMED_RE.search(top_args) is not None
            has_int = any(
                _ROUNDED_CORNER_INT_PERCENT_ARG_RE.search(arg.strip()) is not None
                for arg in top_args.split(",")
                if arg.strip()
            )
            if has_named or has_int:
                line_idx = _line_index_for_offset(line_starts, match.start())
                if line_idx not in reported_percent:
                    reported_percent.add(line_idx)
                    trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                    violations.append(
                        f"{display_path}:{line_idx + 1}: forbidden RoundedCornerShape percent literal/param "
                        f"(use LocalLinkpointLook.current.badgeShape instead): {trimmed}"
                    )
    return violations


def find_unshaped_modal_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "ModalBottomSheet" not in masked and "AlertDialog" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _MODAL_CALL_RE.finditer(masked):
        top_args = _extract_top_level_call_args_from_masked(masked, match.end() - 1)
        if _TOP_LEVEL_SHAPE_ARG_RE.search(top_args) is None:
            line_idx = _line_index_for_offset(line_starts, match.start())
            trimmed = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{line_idx + 1}: {match.group(1)} omits explicit shape argument: {trimmed}"
            )
    return violations


def find_function_circle_shape_violations(
    source: str,
    display_path: str,
    function_prefixes: Sequence[str],
    *,
    require_functions: bool = False,
) -> list[str]:
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for fn_prefix in function_prefixes:
        fn_lines = _extract_function_lines(raw_lines, masked_lines, fn_prefix)
        if require_functions and not fn_lines:
            violations.append(f"{display_path}:1: expected to locate '{fn_prefix}'")
            continue
        for line_no, raw_line, mline in fn_lines:
            if "CircleShape" in mline and _CIRCLE_SHAPE_RE.search(mline) is not None:
                violations.append(
                    f"{display_path}:{line_no}: forbidden CircleShape inside {fn_prefix} "
                    f"(use LocalLinkpointLook.current.buttonShape / badgeShape): {raw_line.strip()}"
                )
    return violations


def find_unexempted_circle_shape_violations(
    source: str,
    display_path: str,
    *,
    exempt_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in exempt_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "CircleShape" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if "CircleShape" not in mline:
            continue
        if mline.lstrip().startswith("import "):
            continue
        if _CIRCLE_SHAPE_RE.search(mline) is not None:
            raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: forbidden unexempted CircleShape literal "
                f"(use LocalLinkpointLook.current.badgeShape / tileShape / buttonShape / "
                f"hudStatusIndicatorShape / progressTrackShape): {raw_line.strip()}"
            )
    return violations


def find_raw_material3_control_violations(
    source: str,
    display_path: str,
    *,
    exempt_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in exempt_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "(" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _RAW_MATERIAL3_CONTROL_CALL_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        mline = masked_lines[idx] if idx < len(masked_lines) else ""
        if _DECLARATION_LINE_RE.search(mline.strip()) is not None:
            continue
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: forbidden raw Material 3 control {match.group(1)} "
            f"(use Themed* controls, LinkpointSnackbarHost, or LinkpointLoadingState): {raw_line}"
        )
    return violations


def find_docked_sheet_or_canonical_shell_rounded_corner_shape_violations(
    source: str, display_path: str
) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "RoundedCornerShape" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if "RoundedCornerShape" in mline and _ROUNDED_CORNER_SHAPE_CALL_RE.search(mline) is not None:
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: hardcoded RoundedCornerShape( in docked sheet host / canonical shell "
                f"(use ThemedDockedSheetSurface, sheetTopShapeFor(pack), or look.panelShape): {raw_line}"
            )
    return violations


def find_raw_dropdown_menu_violations(
    source: str,
    display_path: str,
    *,
    exempt_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in exempt_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "DropdownMenu" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if "DropdownMenu" in mline and _RAW_DROPDOWN_MENU_CALL_RE.search(mline) is not None:
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: forbidden raw DropdownMenu/ExposedDropdownMenu "
                f"(use ThemedDropdownMenu or ThemedExposedDropdownMenu): {raw_line}"
            )
    return violations


def find_raw_snackbar_host_violations(
    source: str,
    display_path: str,
    *,
    exempt_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in exempt_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "SnackbarHost" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if "SnackbarHost" in mline and _RAW_SNACKBAR_HOST_CALL_RE.search(mline) is not None:
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: forbidden raw SnackbarHost( "
                f"(use LinkpointSnackbarHost instead): {raw_line}"
            )
    return violations


def find_raw_safe_area_inset_and_redundant_sheet_inset_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str = "",
) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    has_padding = "Padding" in masked
    has_sheet = rel_ui != "components/ThemedBottomSheet.kt" and "ThemedBottomSheet" in masked
    if not has_padding and not has_sheet:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    if has_padding:
        for match in _RAW_SAFE_AREA_INSET_RE.finditer(masked):
            idx = _line_index_for_offset(line_starts, match.start())
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: raw safe-area inset call "
                f"(use Modifier.safeBottomBarPadding() / Modifier.safeTopBarPadding()): {raw_line}"
            )

    if has_sheet:
        for match in _THEMED_BOTTOM_SHEET_CALL_RE.finditer(masked):
            open_paren = match.end() - 1
            close_paren = _find_matching_delimiter(masked, open_paren, "(", ")")
            if close_paren < 0:
                continue
            pos = close_paren + 1
            while pos < len(masked) and masked[pos].isspace():
                pos += 1
            if pos >= len(masked) or masked[pos] != "{":
                continue
            close_brace = _find_matching_delimiter(masked, pos, "{", "}")
            if close_brace < 0:
                continue
            body = masked[pos + 1 : close_brace]
            if "Padding" not in body and "Insets" not in body:
                continue
            for inset_m in _REDUNDANT_SHEET_INSET_RE.finditer(body):
                abs_offset = pos + 1 + inset_m.start()
                line_idx = _line_index_for_offset(line_starts, abs_offset)
                raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{line_idx + 1}: redundant {inset_m.group(1)} inside ThemedBottomSheet body "
                    f"(let ThemedBottomSheet own sheet insets): {raw_line}"
                )
    return violations


_MODAL_HOST_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])(?:ThemedBottomSheet|ThemedDialog)\s*\(")
_MODAL_NAMED_CONTENT_LAMBDA_RE = re.compile(r"\bcontent\s*=\s*\{")
_CAPITALIZED_FUN_DEF_RE = re.compile(r"\bfun\s+([A-Z][A-Za-z0-9_]*)\s*\(")
_CAPITALIZED_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])([A-Z][A-Za-z0-9_]*)\s*(?:<[^>]*>\s*)?\(")
_MODIFIER_BACKGROUND_CALL_RE = re.compile(r"\.background\s*\(")
_SURFACE_CONTAINER_HIGH_TOKEN_RE = re.compile(r"\bsurfaceContainerHigh\b")


def find_raw_modal_surface_container_high_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str = "",
) -> list[str]:
    """Reject raw .background(...surfaceContainerHigh) inside ThemedBottomSheet/ThemedDialog subtrees."""
    if rel_ui in ("components/ThemedBottomSheet.kt", "components/ThemedDialog.kt"):
        return []
    if "surfaceContainerHigh" not in source:
        return []
    if "ThemedBottomSheet" not in source and "ThemedDialog" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "ThemedBottomSheet" not in masked and "ThemedDialog" not in masked:
        return []
    if "surfaceContainerHigh" not in masked:
        return []

    fun_bodies: dict[str, list[tuple[int, int]]] = {}
    for fun_m in _CAPITALIZED_FUN_DEF_RE.finditer(masked):
        name = fun_m.group(1)
        open_p = fun_m.end() - 1
        close_p = _find_matching_delimiter(masked, open_p, "(", ")")
        if close_p < 0:
            continue
        pos = close_p + 1
        while pos < len(masked) and masked[pos] not in "{=":
            pos += 1
        if pos < len(masked) and masked[pos] == "{":
            close_b = _find_matching_delimiter(masked, pos, "{", "}")
            if close_b > pos:
                fun_bodies.setdefault(name, []).append((pos + 1, close_b))

    regions: list[tuple[int, int]] = []
    for modal_m in _MODAL_HOST_CALL_RE.finditer(masked):
        open_p = modal_m.end() - 1
        close_p = _find_matching_delimiter(masked, open_p, "(", ")")
        if close_p < 0:
            continue
        args_chunk = masked[open_p + 1 : close_p]
        for content_m in _MODAL_NAMED_CONTENT_LAMBDA_RE.finditer(args_chunk):
            abs_open_b = open_p + 1 + content_m.end() - 1
            abs_close_b = _find_matching_delimiter(masked, abs_open_b, "{", "}")
            if abs_close_b > abs_open_b:
                regions.append((abs_open_b + 1, abs_close_b))
        pos = close_p + 1
        while pos < len(masked) and masked[pos].isspace():
            pos += 1
        if pos < len(masked) and masked[pos] == "{":
            close_b = _find_matching_delimiter(masked, pos, "{", "}")
            if close_b > pos:
                regions.append((pos + 1, close_b))

    if not regions:
        return []

    visited_funs: set[str] = set()
    queue: list[tuple[int, int]] = list(regions)
    while queue:
        start, end = queue.pop()
        chunk = masked[start:end]
        for call_m in _CAPITALIZED_CALL_RE.finditer(chunk):
            callee = call_m.group(1)
            if callee in fun_bodies and callee not in visited_funs:
                visited_funs.add(callee)
                for fb in fun_bodies[callee]:
                    regions.append(fb)
                    queue.append(fb)

    line_starts = _get_line_starts(source)
    raw_lines = _get_raw_lines(source)
    seen_lines: set[int] = set()
    violations: list[str] = []
    for start, end in regions:
        chunk = masked[start:end]
        if "surfaceContainerHigh" not in chunk:
            continue
        for bg_m in _MODIFIER_BACKGROUND_CALL_RE.finditer(chunk):
            abs_open = start + bg_m.end() - 1
            abs_close = _find_matching_delimiter(masked, abs_open, "(", ")")
            if abs_close < 0:
                continue
            arg = masked[abs_open + 1 : abs_close]
            if (
                _SURFACE_CONTAINER_HIGH_TOKEN_RE.search(arg)
                and "themedSurfaceTint" not in arg
                and "ColorContrast.blend" not in arg
            ):
                line_idx = _line_index_for_offset(line_starts, start + bg_m.start())
                if line_idx in seen_lines:
                    continue
                seen_lines.add(line_idx)
                raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{line_idx + 1}: raw .background(...surfaceContainerHigh) inside "
                    f"ThemedBottomSheet/ThemedDialog subtree (use ThemedSurface so LocalTonalContainerTier "
                    f"steps fills automatically): {raw_line}"
                )
    return violations


def _is_inside_border_variable_declaration(raw_lines: Sequence[str], start_line_idx: int) -> bool:
    if _BORDER_ASSIGNMENT_LINE_RE.search(raw_lines[start_line_idx]) is not None:
        return True
    lookback_start = max(0, start_line_idx - 6)
    for idx in range(start_line_idx - 1, lookback_start - 1, -1):
        trimmed = raw_lines[idx].strip()
        if not trimmed or trimmed == "}":
            break
        if _BORDER_ASSIGNMENT_LINE_RE.search(trimmed) is not None:
            return True
    return False


def find_mid_alpha_container_fill_violations(
    source: str,
    display_path: str,
    *,
    allow_inline_exemption: bool = False,
) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".copy" not in masked or "Container" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    border_ranges = _find_balanced_paren_ranges(masked, _BORDER_LINE_RE)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _SEMANTIC_CONTAINER_COPY_ALPHA_RE.finditer(masked):
        try:
            alpha = float(match.group(1))
        except ValueError:
            continue
        if alpha <= 0.0 or alpha >= 1.0:
            continue
        if _in_any_range(match.start(), border_ranges):
            continue
        start_idx = _line_index_for_offset(line_starts, match.start())
        end_idx = _line_index_for_offset(line_starts, match.end() - 1)
        if _is_inside_border_variable_declaration(raw_lines, start_idx):
            continue
        if allow_inline_exemption and any(
            _INLINE_CONTAINER_ALPHA_EXEMPTION_RE.search(raw_lines[li]) is not None
            for li in range(start_idx, min(end_idx + 1, len(raw_lines)))
        ):
            continue
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: translucent *Container.copy(alpha = ...) fill "
                f"(use cs.opaqueContainerColors(...) or cs.subtleContainerTint(...)): {raw_lines[start_idx].strip()}"
            )
    return violations


def find_sub_floor_hud_surface_fill_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".copy" not in masked or "surface" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    border_ranges = _find_balanced_paren_ranges(masked, _BORDER_LINE_RE)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _HUD_OVERLAY_SURFACE_COPY_ALPHA_RE.finditer(masked):
        try:
            alpha = float(match.group(1))
        except ValueError:
            continue
        if alpha <= 0.0 or alpha >= 1.0:
            continue
        if _in_any_range(match.start(), border_ranges):
            continue
        start_idx = _line_index_for_offset(line_starts, match.start())
        if _is_inside_border_variable_declaration(raw_lines, start_idx):
            continue
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: hardcoded translucent surface*.copy(alpha < 1.0f) fill "
                f"(use cs.hudOverlaySurface(look) or cs.hudDisabledOverlaySurface(look)): {raw_lines[start_idx].strip()}"
            )
    for match in _HUD_OVERLAY_SURFACE_TOKEN_COPY_ALPHA_RE.finditer(masked):
        if _in_any_range(match.start(), border_ranges):
            continue
        start_idx = _line_index_for_offset(line_starts, match.start())
        if _is_inside_border_variable_declaration(raw_lines, start_idx):
            continue
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: raw surface*.copy(alpha = hudOverlaySurfaceAlpha/hudMacroStripSurfaceAlpha) "
                f"(use cs.hudOverlaySurface(look)): {raw_lines[start_idx].strip()}"
            )
    return violations


def is_live_hud_overlay_file(rel_ui: str) -> bool:
    return "/" not in rel_ui and _LIVE_HUD_OVERLAY_FILE_RE.match(rel_ui) is not None


def _is_verified_transient_alpha_animation(masked: str, arg_expr: str) -> bool:
    if _SIMPLE_IDENT_RE.match(arg_expr) is None:
        return False
    candidates: list[str] = [arg_expr]
    alias_re = re.compile(
        rf"\bval\s+{re.escape(arg_expr)}\s*=\s*if\s*\([^)]*\)\s*1(?:\.0+)?[fF]?\s*else\s+([A-Za-z_][A-Za-z0-9_]*)"
    )
    alias_m = alias_re.search(masked)
    if alias_m is not None and alias_m.group(1) not in candidates:
        candidates.append(alias_m.group(1))
    for candidate in candidates:
        decl_re = re.compile(rf"\bval\s+{re.escape(candidate)}\s+by\s+animateFloatAsState\s*\(")
        for decl_m in decl_re.finditer(masked):
            open_idx = decl_m.end() - 1
            close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
            anim_args = masked[open_idx + 1 : close_idx] if close_idx > open_idx else ""
            # Extract targetValue = ... or first arg up to top-level comma
            tv_m = re.search(r"\btargetValue\s*=", anim_args)
            if tv_m is not None:
                sub = anim_args[tv_m.end() :]
            else:
                sub = anim_args
            # Slice up to first top-level comma or newline
            depth = 0
            end_pos = len(sub)
            for idx_c, ch in enumerate(sub):
                if ch == "(":
                    depth += 1
                elif ch == ")":
                    if depth > 0:
                        depth -= 1
                elif depth == 0 and ch in (",\n"):
                    end_pos = idx_c
                    break
            target_expr = sub[:end_pos]
            has_sub_one = False
            for fl_m in _FLOAT_LITERAL_RE.finditer(target_expr):
                try:
                    val = float(fl_m.group(1))
                except ValueError:
                    continue
                if 0.0 < val < 1.0:
                    has_sub_one = True
                    break
            if not has_sub_one:
                return True
    return False


def find_live_hud_container_alpha_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".alpha" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _MODIFIER_ALPHA_CALL_START_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        if close_idx <= open_idx:
            continue
        raw_arg = masked[open_idx + 1 : close_idx].strip()
        stripped_num = raw_arg.rstrip("fF")
        try:
            literal_alpha = float(stripped_num)
        except ValueError:
            literal_alpha = None
        if literal_alpha is not None and literal_alpha >= 1.0:
            continue
        if _is_verified_transient_alpha_animation(masked, raw_arg):
            continue
        start_idx = _line_index_for_offset(line_starts, match.start())
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: steady-state Modifier.alpha(...) below 1.0f in live HUD overlay "
                f"(use hudRecessedOverlayColors(look) / hudRecessedOverlaySurface(look)): {raw_lines[start_idx].strip()}"
            )
    return violations


def find_raw_surface_violations(
    source: str,
    display_path: str,
    *,
    wrapper_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in wrapper_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "Surface" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _RAW_SURFACE_CALL_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        mline = masked_lines[idx] if idx < len(masked_lines) else ""
        if _DECLARATION_LINE_RE.search(mline.strip()) is not None:
            continue
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: raw Surface( call outside core chrome wrappers "
            f"(use ThemedSurface, ThemedCard, or ThemedInlineStatusBanner): {raw_line}"
        )
    return violations


def find_raw_border_stroke_violations(
    source: str,
    display_path: str,
    *,
    wrapper_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in wrapper_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "BorderStroke" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _RAW_BORDER_STROKE_CALL_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        mline = masked_lines[idx] if idx < len(masked_lines) else ""
        if _DECLARATION_LINE_RE.search(mline.strip()) is not None:
            continue
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: raw BorderStroke( call outside core chrome wrappers "
            f"(use ThemedSurface, ThemedCard, or LocalLinkpointLook.current border tokens): {raw_line}"
        )
    return violations


def _is_tokenized_look_border_call(masked_lines: Sequence[str], line_idx: int, match: re.Match[str]) -> bool:
    line = masked_lines[line_idx]
    after_open_paren = line[match.end() :]
    if _TOKENIZED_LOOK_BORDER_DIRECT_ARG_RE.search(after_open_paren) is not None:
        return True
    ident_m = _MODIFIER_BORDER_FIRST_IDENT_ARG_RE.search(after_open_paren)
    if ident_m is None:
        return False
    first_ident = ident_m.group(1)
    start_line = max(0, line_idx - 2)
    prefix = "\n".join(masked_lines[start_line:line_idx])
    if prefix:
        prefix += "\n"
    prefix += line[: match.start()]
    let_m = _TOKENIZED_LOOK_BORDER_LET_PREFIX_RE.search(prefix)
    if let_m is None:
        return False
    lambda_param = let_m.group(1) or "it"
    return first_ident == lambda_param


def find_raw_modifier_border_violations(
    source: str,
    display_path: str,
    *,
    wrapper_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in wrapper_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".border" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if ".border" not in mline:
            continue
        if _DECLARATION_LINE_RE.search(mline.strip()) is not None:
            continue
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        for match in _RAW_MODIFIER_BORDER_CALL_RE.finditer(mline):
            if not _is_tokenized_look_border_call(masked_lines, idx, match):
                violations.append(
                    f"{display_path}:{idx + 1}: raw Modifier.border( call outside core chrome wrappers "
                    f"(use ThemedSurface, ThemedCard, or LocalLinkpointLook.current.borderStroke): {raw_line}"
                )
    return violations


_SKIN_CONTROL_BORDER_FILES = frozenset(
    {
        "components/SkinCheckboxControl.kt",
        "components/SkinRadioControl.kt",
        "components/SkinSliderControl.kt",
        "components/SkinSwitchControl.kt",
    }
)
_SKIN_CONTROL_BORDER_CALL_RE = re.compile(r"\.\s*border\s*\(")
_SKIN_CONTROL_STROKE_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])Stroke\s*\(")
_SKIN_CONTROL_LITERAL_DP_RE = re.compile(r"\b\d+(?:\.\d+)?\s*\.\s*dp\b")
_SKIN_CONTROL_LITERAL_DP_TO_PX_RE = re.compile(r"\b\d+(?:\.\d+)?\s*\.\s*dp\s*\.\s*toPx\s*\(\s*\)")
_SKIN_CONTROL_LITERAL_STROKE_VAL_RE = re.compile(
    r"\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*Float\s*)?=\s*\d+(?:\.\d+)?\s*\.\s*dp\s*\.\s*toPx\s*\(\s*\)"
)
_SKIN_CONTROL_TOKENIZED_WIDTH_HELPER_RE = re.compile(
    r"(?:\bresolveSkinControlBorderWidth|\bresolveEditorialRadioBorderWidth|\.\s*coerceAtLeast)\s*\("
)


def _find_matching_paren(text: str, open_paren_idx: int) -> int:
    depth = 0
    for idx in range(open_paren_idx, len(text)):
        ch = text[idx]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return idx
    return -1


def _split_top_level_args(args_text: str) -> list[str]:
    parts: list[str] = []
    depth = 0
    start = 0
    for idx, ch in enumerate(args_text):
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            if depth > 0:
                depth -= 1
        elif ch == "," and depth == 0:
            parts.append(args_text[start:idx].strip())
            start = idx + 1
    tail = args_text[start:].strip()
    if tail:
        parts.append(tail)
    return parts


def _strip_tokenized_width_helper_calls(expr: str) -> str:
    result = expr
    while True:
        match = _SKIN_CONTROL_TOKENIZED_WIDTH_HELPER_RE.search(result)
        if match is None:
            return result
        open_idx = match.end() - 1
        close_idx = _find_matching_paren(result, open_idx)
        if close_idx < 0:
            return result
        result = result[: match.start()] + " " + result[close_idx + 1 :]


def _extract_named_or_first_arg(args_text: str, arg_name: str) -> str | None:
    parts = _split_top_level_args(args_text)
    if not parts:
        return None
    named_re = re.compile(rf"^{re.escape(arg_name)}\s*=\s*(.+)$", re.DOTALL)
    for part in parts:
        named_match = named_re.match(part)
        if named_match is not None:
            return named_match.group(1).strip()
    first = parts[0]
    if re.match(r"^[A-Za-z_][A-Za-z0-9_]*\s*=", first) is not None:
        return None
    return first


def find_skin_control_hardcoded_border_width_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str | None = None,
) -> list[str]:
    """Flag literal .dp widths in Modifier.border(...) and structural Stroke(...) calls in Skin*Control.kt files."""
    if rel_ui is not None and rel_ui not in _SKIN_CONTROL_BORDER_FILES:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".border" not in masked and "Stroke" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []

    for match in _SKIN_CONTROL_BORDER_CALL_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_paren(masked, open_idx)
        if close_idx < 0:
            continue
        args_text = masked[open_idx + 1 : close_idx]
        width_expr = _extract_named_or_first_arg(args_text, "width")
        if width_expr is None:
            continue
        stripped_expr = _strip_tokenized_width_helper_calls(width_expr)
        if _SKIN_CONTROL_LITERAL_DP_RE.search(stripped_expr) is not None:
            line_idx = _line_index_for_offset(line_starts, match.start())
            raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{line_idx + 1}: hardcoded literal .dp border width in Skin*Control "
                f"(use resolveSkinControlBorderWidth(resolved, ...)): {raw_line}"
            )

    literal_px_vars = {
        m.group(1) for m in _SKIN_CONTROL_LITERAL_STROKE_VAL_RE.finditer(masked)
    }
    for match in _SKIN_CONTROL_STROKE_CALL_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_paren(masked, open_idx)
        if close_idx < 0:
            continue
        args_text = masked[open_idx + 1 : close_idx]
        width_expr = _extract_named_or_first_arg(args_text, "width")
        if width_expr is None:
            continue
        has_literal_px = _SKIN_CONTROL_LITERAL_DP_TO_PX_RE.search(width_expr) is not None
        has_literal_var = any(
            re.search(rf"\b{re.escape(var_name)}\b", width_expr) is not None
            for var_name in literal_px_vars
        )
        if has_literal_px or has_literal_var:
            line_idx = _line_index_for_offset(line_starts, match.start())
            raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{line_idx + 1}: hardcoded literal .dp.toPx() Stroke width in Skin*Control "
                f"(use resolveSkinControlBorderWidth(resolved).toPx() / resolveSkinSliderTrackStrokeWidth): {raw_line}"
            )

    return violations


def find_non_zero_shadow_elevation_literal_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "shadowElevation" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _SHADOW_ELEVATION_LITERAL_RE.finditer(masked):
        try:
            val = float(match.group(1))
        except ValueError:
            val = 0.0
        if val > 0.0:
            idx = _line_index_for_offset(line_starts, match.start())
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: non-zero shadowElevation literal "
                f"(use ThemedSurface/ThemedCard elevation tokens or 0.dp reset): {raw_line}"
            )
    return violations


def find_non_zero_tonal_elevation_literal_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "tonalElevation" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _TONAL_ELEVATION_LITERAL_RE.finditer(masked):
        try:
            val = float(match.group(1))
        except ValueError:
            val = 0.0
        if val > 0.0:
            idx = _line_index_for_offset(line_starts, match.start())
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: non-zero tonalElevation literal "
                f"(use ThemedSurface/ThemedCard elevation tokens or 0.dp reset): {raw_line}"
            )
    return violations


def find_raw_divider_violations(
    source: str,
    display_path: str,
    *,
    wrapper_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if rel_ui is not None and rel_ui in wrapper_files:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "Divider" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _RAW_DIVIDER_CALL_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        mline = masked_lines[idx] if idx < len(masked_lines) else ""
        if _DECLARATION_LINE_RE.search(mline.strip()) is not None:
            continue
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: raw HorizontalDivider/VerticalDivider call "
            f"(use ThemedHorizontalDivider or ThemedVerticalDivider): {raw_line}"
        )
    return violations


def find_density_adoption_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "spacedBy" not in masked:
        return []
    is_wear_file = display_path.startswith("wear/")
    has_density_ref = _DENSITY_TOKEN_REF_RE.search(masked) is not None or (
        is_wear_file and _WEAR_SPACING_TOKEN_REF_RE.search(masked) is not None
    )
    if _ARRANGEMENT_SPACED_BY_RE.search(masked) is not None and not has_density_ref:
        return [
            f"{display_path}:1: calls Arrangement.spacedBy(...) without referencing "
            f"densityTokens, listSpacing, spacingUnit, or layout.look.gap"
        ]
    return []


def find_literal_spaced_by_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "spacedBy" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _LITERAL_SPACED_BY_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        prev_line = raw_lines[idx - 1] if idx > 0 else ""
        if (
            _INLINE_LITERAL_SPACING_EXEMPTION_RE.search(raw_line) is not None
            or _INLINE_LITERAL_SPACING_EXEMPTION_RE.search(prev_line) is not None
        ):
            continue
        violations.append(
            f"{display_path}:{idx + 1}: literal .dp Arrangement.spacedBy(...) "
            f"(use densityTokens.listSpacing/sectionSpacing or '// guardrail-allow-literal-spacing: <reason>'): "
            f"{raw_line.strip()}"
        )
    return violations


def find_zero_content_padding_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "contentPadding" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _ZERO_CONTENT_PADDING_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        if idx in reported:
            continue
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        prev_line = raw_lines[idx - 1] if idx > 0 else ""
        if (
            _INLINE_ZERO_PADDING_EXEMPTION_RE.search(raw_line) is not None
            or _INLINE_ZERO_PADDING_EXEMPTION_RE.search(prev_line) is not None
        ):
            continue
        reported.add(idx)
        violations.append(
            f"{display_path}:{idx + 1}: unexempted contentPadding = PaddingValues(0.dp) override "
            f"(use default density-scaled padding or '// guardrail-allow-zero-padding: <reason>'): "
            f"{raw_line.strip()}"
        )
    return violations


def find_hardcoded_monospace_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "Monospace" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _HARDCODED_MONOSPACE_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        if idx in reported:
            continue
        reported.add(idx)
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: hardcoded FontFamily.Monospace "
            f"(use LocalLinkpointLook.current.monoFontFamily): {raw_line}"
        )
    return violations


def find_hardcoded_font_size_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".sp" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _HARDCODED_FONT_SIZE_RE.finditer(masked):
        start_idx = _line_index_for_offset(line_starts, match.start())
        end_idx = _line_index_for_offset(line_starts, match.end() - 1)
        check_from = max(0, start_idx - 1)
        exempted = any(
            _INLINE_FONT_SIZE_EXEMPTION_RE.search(raw_lines[li]) is not None
            for li in range(check_from, min(end_idx + 1, len(raw_lines)))
        )
        if not exempted and start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: hardcoded literal .sp fontSize/lineHeight "
                f"(use MaterialTheme.typography tokens or '// guardrail-allow-hardcoded-font-size: <reason>'): "
                f"{raw_lines[start_idx].strip()}"
            )
    return violations


def find_non_zero_literal_elevation_assignment_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str = "",
) -> list[str]:
    if rel_ui in (
        "components/ThemedControls.kt",
        "components/ThemedSurfacesAndCards.kt",
        "components/ThemedCardsAndClickableSurfaces.kt",
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "Elevation" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _NON_ZERO_LITERAL_ELEVATION_RE.finditer(masked):
        idx = _line_index_for_offset(line_starts, match.start())
        if idx in reported:
            continue
        reported.add(idx)
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: non-zero literal shadowElevation/tonalElevation assignment "
            f"(use ThemedSurface / look.cardElevation tokens): {raw_line}"
        )
    return violations


# --- LCARS Branch Helpers ---

def _has_arrow_outside_parens(masked_line: str, initial_paren_depth: int) -> bool:
    paren_depth = initial_paren_depth
    n = len(masked_line)
    i = 0
    while i < n:
        ch = masked_line[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            if paren_depth > 0:
                paren_depth -= 1
        elif ch == "-" and paren_depth <= 0 and i + 1 < n and masked_line[i + 1] == ">":
            return True
        i += 1
    return False


def is_dedicated_lcars_ui_file(rel_ui: str) -> bool:
    """Return True for UI files whose filename contains 'Lcars' (case-insensitive), excluding components/LcarsPrimitives.kt."""
    if rel_ui == "components/LcarsPrimitives.kt":
        return False
    file_name = rel_ui.rsplit("/", 1)[-1]
    return "lcars" in file_name.lower()


def collect_non_comment_lines(source: str) -> list[tuple[int, str, str]]:
    """Return list of (1-based line_no, raw_line, masked_line) for all non-comment code lines."""
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    collected: list[tuple[int, str, str]] = []
    for idx, mline in enumerate(masked_lines):
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        trimmed_raw = raw_line.strip()
        if trimmed_raw.startswith("//") or trimmed_raw.startswith("*") or trimmed_raw.startswith("/*"):
            continue
        if not mline.strip():
            continue
        collected.append((idx + 1, raw_line, mline))
    return collected


def extract_rounded_corner_shape_calls(source: str) -> list[tuple[int, str, str]]:
    """Extract (1-based start_line, raw_opening_line, masked_args_text) for balanced RoundedCornerShape(...) calls."""
    if not source or "RoundedCornerShape" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "RoundedCornerShape" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    calls: list[tuple[int, str, str]] = []
    for match in _INLINE_LCARS_SHAPE_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        if close_idx <= open_idx:
            continue
        line_idx = _line_index_for_offset(line_starts, match.start())
        raw_line = raw_lines[line_idx] if line_idx < len(raw_lines) else ""
        args_text = masked[open_idx + 1 : close_idx]
        calls.append((line_idx + 1, raw_line, args_text))
    return calls


def _lcars_chrome_tokens_declaration_lines(source: str) -> set[int]:
    """Return 1-based line numbers belonging to `data class LcarsChromeTokens(...) { ... }`."""
    if not source or "LcarsChromeTokens" not in source:
        return set()
    masked = mask_kotlin_strings_and_comments_fast(source)
    line_starts = _get_line_starts(source)
    exempt_lines: set[int] = set()
    for match in _LCARS_CHROME_TOKENS_DECL_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        if close_idx <= open_idx:
            continue
        end_idx = close_idx
        cursor = close_idx + 1
        n = len(masked)
        while cursor < n and masked[cursor].isspace():
            cursor += 1
        if cursor < n and masked[cursor] == "{":
            brace_close = _find_matching_delimiter(masked, cursor, "{", "}")
            if brace_close > cursor:
                end_idx = brace_close
        start_line = _line_index_for_offset(line_starts, match.start()) + 1
        end_line = _line_index_for_offset(line_starts, end_idx) + 1
        exempt_lines.update(range(start_line, end_line + 1))
    return exempt_lines


def _lcars_tokens_for_function_lines(source: str) -> set[int]:
    """Return 1-based line numbers belonging to `fun lcarsTokensFor(...)` or `fun resolveLcarsTokens(...)`."""
    if not source or ("lcarsTokensFor" not in source and "resolveLcarsTokens" not in source):
        return set()
    masked = mask_kotlin_strings_and_comments_fast(source)
    line_starts = _get_line_starts(source)
    exempt_lines: set[int] = set()
    for match in _LCARS_TOKENS_FOR_DECL_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        if close_idx <= open_idx:
            continue
        brace_open = masked.find("{", close_idx + 1)
        if brace_open < 0:
            continue
        brace_close = _find_matching_delimiter(masked, brace_open, "{", "}")
        if brace_close <= brace_open:
            continue
        start_line = _line_index_for_offset(line_starts, match.start()) + 1
        end_line = _line_index_for_offset(line_starts, brace_close) + 1
        exempt_lines.update(range(start_line, end_line + 1))
    return exempt_lines


def find_unscaled_lcars_chrome_tokens_violations(
    source: str,
    display: str,
    *,
    exempt_lines: set[int] | frozenset[int] = frozenset(),
) -> list[str]:
    """Flag unscaled `LcarsChromeTokens.Default` and `LcarsChromeTokens()` calls in production code."""
    if not source or "LcarsChromeTokens" not in source:
        return []
    hits: list[str] = []
    for line_no, raw_line, mline in collect_non_comment_lines(source):
        if line_no in exempt_lines:
            continue
        if _UNSCALED_LCARS_CHROME_TOKENS_RE.search(mline) is not None:
            hits.append(
                f"{display}:{line_no}: unscaled LcarsChromeTokens.Default or LcarsChromeTokens() "
                f"bypasses DensityProfile scaling (use LookResolver.lcarsTokensFor or "
                f"LocalLinkpointLook.current.lcars): {raw_line.strip()}"
            )
    return hits


def _split_top_level_args_with_offsets(text: str, base_offset: int) -> list[tuple[int, str]]:
    """Split a Kotlin argument/parameter list on top-level commas, returning (abs_offset, segment)."""
    parts: list[tuple[int, str]] = []
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0
    seg_start = 0
    for idx, ch in enumerate(text):
        if ch == "(":
            paren_depth += 1
        elif ch == ")" and paren_depth > 0:
            paren_depth -= 1
        elif ch == "{":
            brace_depth += 1
        elif ch == "}" and brace_depth > 0:
            brace_depth -= 1
        elif ch == "[":
            bracket_depth += 1
        elif ch == "]" and bracket_depth > 0:
            bracket_depth -= 1
        elif ch == "," and paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
            seg = text[seg_start:idx]
            stripped = seg.strip()
            if stripped:
                leading = len(seg) - len(seg.lstrip())
                parts.append((base_offset + seg_start + leading, stripped))
            seg_start = idx + 1
    tail = text[seg_start:]
    stripped_tail = tail.strip()
    if stripped_tail:
        leading = len(tail) - len(tail.lstrip())
        parts.append((base_offset + seg_start + leading, stripped_tail))
    return parts


def _extract_lcars_chrome_tokens_dp_params(models_source: str) -> list[str]:
    """Return ordered list of `Dp` constructor parameter names on `data class LcarsChromeTokens`."""
    if not models_source or "LcarsChromeTokens" not in models_source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(models_source)
    match = _LCARS_CHROME_TOKENS_DECL_RE.search(masked)
    if match is None:
        return []
    open_idx = match.end() - 1
    close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
    if close_idx <= open_idx:
        return []
    params_text = masked[open_idx + 1 : close_idx]
    dp_params: list[str] = []
    for _, seg in _split_top_level_args_with_offsets(params_text, open_idx + 1):
        param_match = _LCARS_DP_PARAM_RE.search(seg)
        if param_match is not None:
            dp_params.append(param_match.group(1))
    return dp_params


def find_lcars_resolver_dp_scaling_coverage_violations(
    models_source: str,
    resolver_source: str,
    resolver_display: str,
) -> list[str]:
    """Verify `resolveLcarsTokens` assigns every `LcarsChromeTokens` Dp field using `scale` or `density.`."""
    dp_params = _extract_lcars_chrome_tokens_dp_params(models_source)
    if not dp_params:
        return []
    masked = mask_kotlin_strings_and_comments_fast(resolver_source)
    raw_lines = _get_raw_lines(resolver_source)
    line_starts = _get_line_starts(resolver_source)

    fn_match = _RESOLVE_LCARS_TOKENS_DECL_RE.search(masked)
    if fn_match is None:
        return [
            f"{resolver_display}:1: missing resolveLcarsTokens(...) function to scale "
            f"LcarsChromeTokens Dp tokens"
        ]
    fn_open_paren = fn_match.end() - 1
    fn_close_paren = _find_matching_delimiter(masked, fn_open_paren, "(", ")")
    if fn_close_paren <= fn_open_paren:
        return [
            f"{resolver_display}:1: malformed resolveLcarsTokens(...) parameter list"
        ]
    body_open = masked.find("{", fn_close_paren + 1)
    if body_open < 0:
        return [
            f"{resolver_display}:1: missing resolveLcarsTokens(...) function body"
        ]
    body_close = _find_matching_delimiter(masked, body_open, "{", "}")
    if body_close <= body_open:
        return [
            f"{resolver_display}:1: malformed resolveLcarsTokens(...) function body"
        ]

    call_match = _LCARS_CHROME_TOKENS_CALL_RE.search(masked, body_open, body_close)
    if call_match is None:
        fn_line = _line_index_for_offset(line_starts, fn_match.start()) + 1
        return [
            f"{resolver_display}:{fn_line}: resolveLcarsTokens(...) does not construct "
            f"LcarsChromeTokens(...)"
        ]
    call_open = call_match.end() - 1
    call_close = _find_matching_delimiter(masked, call_open, "(", ")")
    if call_close <= call_open or call_close > body_close:
        call_line = _line_index_for_offset(line_starts, call_match.start()) + 1
        return [
            f"{resolver_display}:{call_line}: malformed LcarsChromeTokens(...) call in resolveLcarsTokens"
        ]

    call_line = _line_index_for_offset(line_starts, call_match.start()) + 1
    args_text = masked[call_open + 1 : call_close]
    assigned: dict[str, tuple[int, str]] = {}
    for abs_offset, seg in _split_top_level_args_with_offsets(args_text, call_open + 1):
        arg_match = _LCARS_NAMED_ARG_RE.match(seg)
        if arg_match is None:
            continue
        arg_name = arg_match.group(1)
        arg_expr = arg_match.group(2).strip()
        arg_line = _line_index_for_offset(line_starts, abs_offset) + 1
        assigned[arg_name] = (arg_line, arg_expr)

    violations: list[str] = []
    for param_name in dp_params:
        if param_name not in assigned:
            violations.append(
                f"{resolver_display}:{call_line}: resolveLcarsTokens omits LcarsChromeTokens Dp token "
                f"'{param_name}' (must assign a DensityProfile-scaled value using scale or density.*)"
            )
            continue
        arg_line, arg_expr = assigned[param_name]
        if _LCARS_DP_SCALING_REF_RE.search(arg_expr) is None:
            raw_line = raw_lines[arg_line - 1].strip() if 0 <= arg_line - 1 < len(raw_lines) else arg_expr
            violations.append(
                f"{resolver_display}:{arg_line}: resolveLcarsTokens assigns unscaled LcarsChromeTokens "
                f"Dp token '{param_name}' without scale or density.*: {raw_line}"
            )
    return violations


def collect_lcars_branch_lines(
    source: str,
    context_header_re: re.Pattern[str] = _LCARS_CONTEXT_HEADER_RE,
) -> list[tuple[int, str, str]]:
    """Return list of (1-based line_no, raw_line, masked_line) inside LCARS branches."""
    masked = mask_kotlin_strings_and_comments_fast(source)
    if context_header_re.search(masked) is None:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    collected: list[tuple[int, str, str]] = []
    in_branch = False
    branch_brace_depth = 0
    branch_paren_depth = 0
    branch_saw_brace = False
    non_braced_remaining = 0

    for idx, mline in enumerate(masked_lines):
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        trimmed_raw = raw_line.strip()
        if trimmed_raw.startswith("//") or trimmed_raw.startswith("*") or trimmed_raw.startswith("/*"):
            continue
        if _IMPORT_STATEMENT_RE.search(mline) is not None:
            continue
        is_header = context_header_re.search(mline) is not None
        trimmed_code = mline.strip()
        if in_branch and not branch_saw_brace and not is_header and branch_paren_depth <= 0:
            if not trimmed_code or trimmed_code.startswith("}") or _has_arrow_outside_parens(mline, branch_paren_depth):
                in_branch = False

        if not in_branch and is_header:
            in_branch = True
            branch_brace_depth = 0
            branch_paren_depth = 0
            branch_saw_brace = False
            non_braced_remaining = 12

        if in_branch:
            collected.append((idx + 1, raw_line, mline))
            closed_mid_line = False
            for ch in mline:
                if ch == "{":
                    branch_brace_depth += 1
                    branch_saw_brace = True
                elif ch == "}":
                    branch_brace_depth -= 1
                    if branch_saw_brace and branch_brace_depth <= 0 and branch_paren_depth <= 0:
                        closed_mid_line = True
                elif ch == "(":
                    branch_paren_depth += 1
                elif ch == ")":
                    if branch_paren_depth > 0:
                        branch_paren_depth -= 1
            if closed_mid_line and not is_header:
                in_branch = False
                branch_brace_depth = 0
                branch_paren_depth = 0
                branch_saw_brace = False
            elif branch_saw_brace and branch_brace_depth <= 0 and branch_paren_depth <= 0:
                in_branch = False
            elif not branch_saw_brace and branch_paren_depth <= 0:
                non_braced_remaining -= 1
                if non_braced_remaining <= 0:
                    in_branch = False

    return collected


def find_lcars_branch_violations(
    source: str,
    display_path: str,
    forbidden_re: re.Pattern[str],
    *,
    message: str,
    context_header_re: re.Pattern[str] = _LCARS_CONTEXT_HEADER_RE,
) -> list[str]:
    violations: list[str] = []
    for line_no, raw_line, mline in collect_lcars_branch_lines(source, context_header_re):
        if forbidden_re.search(mline) is not None:
            violations.append(f"{display_path}:{line_no}: {message}: {raw_line.strip()}")
    return violations


def find_look_resolver_raw_color_black_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if _RAW_COLOR_BLACK_RE.search(mline) is not None:
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            file_name = display_path.rsplit("/", 1)[-1]
            violations.append(
                f"{display_path}:{idx + 1}: raw Color.Black literal in {file_name} "
                f"(derive LCARS and panel surfaces from colorScheme tokens): {raw_line}"
            )
    return violations


def find_excessive_font_weight_violations(
    numbered_lines: Sequence[tuple[int, str, str]],
    display_path: str,
    *,
    max_weight: int = 700,
) -> list[str]:
    violations: list[str] = []
    reported: set[int] = set()
    for line_no, raw_line, mline in numbered_lines:
        hit = _NAMED_EXCESSIVE_FONT_WEIGHT_RE.search(mline) is not None
        if not hit:
            for match in _NUMERIC_FONT_WEIGHT_RE.finditer(mline):
                if int(match.group(1)) > max_weight:
                    hit = True
                    break
        if hit and line_no not in reported:
            reported.add(line_no)
            violations.append(
                f"{display_path}:{line_no}: fontWeight above {max_weight} "
                f"(bundled antonio.ttf/nunito_sans.ttf cap wght at 700; use FontWeight.Bold or SemiBold): "
                f"{raw_line.strip()}"
            )
    return violations


def find_lcars_isolation_import_violations(
    source: str,
    display_path: str,
    *,
    allowed_core_imports: frozenset[str] = frozenset(),
    allowed_world_imports: frozenset[str] = frozenset(),
) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        match = _IMPORT_STATEMENT_RE.search(mline)
        if match is None:
            continue
        symbol = match.group(1)
        forbidden_arch = (
            _FORBIDDEN_LCARS_ARCH_IMPORT_RE.search(symbol) is not None
            and symbol not in allowed_world_imports
        )
        forbidden_core = (
            _CORE_PACKAGE_IMPORT_RE.search(symbol) is not None
            and symbol not in allowed_core_imports
        )
        if forbidden_arch or forbidden_core:
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: forbidden architecture import in LCARS/theme/shell chrome: {raw_line}"
            )
    return violations


def find_module_lcars_reference_violations(source: str, display_path: str) -> list[str]:
    if not source or "lcars" not in source.lower():
        return []
    raw_lines = _get_raw_lines(source)
    code = strip_kotlin_comments_preserving_strings(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _LCARS_REFERENCE_WORD_RE.finditer(code):
        idx = _line_index_for_offset(line_starts, match.start())
        if idx not in reported:
            reported.add(idx)
            violations.append(
                f"{display_path}:{idx + 1}: LCARS reference in non-UI module "
                f"(UI layout packs must not leak into non-UI modules): {raw_lines[idx].strip()}"
            )
    return violations


def find_fixed_height_modifier_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".height" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _FIXED_HEIGHT_MODIFIER_RE.finditer(masked):
        if _HAIRLINE_FIXED_HEIGHT_MODIFIER_RE.match(match.group(0).strip()) is not None:
            continue
        start_idx = _line_index_for_offset(line_starts, match.start())
        raw_trimmed = raw_lines[start_idx].strip()
        if _SPACER_FIXED_HEIGHT_LINE_RE.search(raw_trimmed) is not None:
            continue
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: fixed .height(...) modifier in desktop/shell chrome "
                f"(use .heightIn(min = ...) or .fillMaxHeight() inside IntrinsicSize.Min): {raw_trimmed}"
            )
    return violations


def find_fixed_size_text_container_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".size" not in masked or "Text" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    n = len(masked)
    for match in _FIXED_SIZE_TEXT_CONTAINER_HEADER_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = _find_matching_delimiter(masked, open_paren, "(", ")")
        if close_paren < 0:
            continue
        args = masked[open_paren : close_paren + 1]
        if _LITERAL_FIXED_SIZE_MODIFIER_RE.search(args) is None:
            continue
        brace_idx = close_paren + 1
        while brace_idx < n and masked[brace_idx].isspace():
            brace_idx += 1
        if brace_idx >= n or masked[brace_idx] != "{":
            continue
        close_brace = _find_matching_delimiter(masked, brace_idx, "{", "}")
        if close_brace < 0:
            continue
        body = masked[brace_idx + 1 : close_brace]
        if _COMPOSABLE_TEXT_CALL_RE.search(body) is None:
            continue
        start_idx = _line_index_for_offset(line_starts, match.start())
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: fixed .size(...) container wrapping Text(...) "
                f"(use ThemedInitialsBadge or Modifier.defaultMinSize(scaledAvatarSize(...))): "
                f"{raw_lines[start_idx].strip()}"
            )
    return violations


def find_raw_font_scale_violations(
    source: str,
    display_path: str,
    *,
    allowed_files: frozenset[str] = frozenset(),
    rel_ui: str | None = None,
) -> list[str]:
    if not source or (rel_ui is not None and rel_ui in allowed_files):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "fontScale" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _RAW_FONT_SCALE_READ_RE.finditer(masked):
        start_idx = _line_index_for_offset(line_starts, match.start())
        if start_idx not in reported:
            reported.add(start_idx)
            violations.append(
                f"{display_path}:{start_idx + 1}: raw .fontScale read "
                f"(use currentEffectiveFontScale() instead): {raw_lines[start_idx].strip()}"
            )
    return violations


def find_non_exhaustive_nav_chrome_when_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "NavChrome" not in masked or "when" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    n = len(masked)
    for match in _ANY_WHEN_HEADER_RE.finditer(masked):
        idx = match.end()
        depth = 1
        found_nav_chrome = False
        found_else = False
        while idx < n and depth > 0:
            ch = masked[idx]
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
            elif depth == 1:
                prev_ch = masked[idx - 1] if idx > 0 else " "
                if not (prev_ch.isalnum() or prev_ch == "_"):
                    if not found_nav_chrome and ch == "N" and _NAV_CHROME_BRANCH_VALUE_RE.match(masked, idx):
                        found_nav_chrome = True
                    if not found_else and ch == "e" and _ELSE_ARROW_BRANCH_RE.match(masked, idx):
                        found_else = True
                    if found_nav_chrome and found_else:
                        break
            idx += 1
        if found_nav_chrome and found_else:
            start_idx = _line_index_for_offset(line_starts, match.start())
            if start_idx not in reported:
                reported.add(start_idx)
                violations.append(
                    f"{display_path}:{start_idx + 1}: non-exhaustive NavChrome when block with else -> fallback "
                    f"(use exhaustive 21-pack resolvers in LookResolver.kt): {raw_lines[start_idx].strip()}"
                )
    return violations


def find_viewport_overlay_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
    guarded_overlays: Sequence[str],
) -> list[str]:
    violations: list[str] = []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if rel_ui in guarded_overlays:
        if _VIEWPORT_SAFE_AREA_INSET_RE.search(masked) is None:
            violations.append(
                f"{display_path}:1: missing viewport overlay safe-area inset handling "
                f"(expected viewportOverlayTopSafeAreaPadding/viewportOverlayBottomSafeAreaPadding/WindowInsets.safeDrawing)"
            )
    if rel_ui == "WorldCameraPassthroughOverlay.kt":
        if _RAW_CLICKABLE_RE.search(masked) is not None:
            violations.append(
                f"{display_path}:1: raw .clickable(...) call found (use audioClickable instead)"
            )
        if _LITERAL_SPACED_BY_RE.search(masked) is not None:
            violations.append(
                f"{display_path}:1: literal Arrangement.spacedBy(...) found (use densityTokens instead)"
            )
    return violations


def find_low_alpha_outline_variant_border_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "outlineVariant" not in masked or ".copy" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if "outlineVariant" not in mline:
            continue
        match = _LOW_ALPHA_OUTLINE_VARIANT_RE.search(mline)
        if match is None:
            continue
        try:
            alpha = float(match.group(1))
        except ValueError:
            continue
        if alpha >= 1.0:
            continue
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        if _NON_BORDER_OUTLINE_VARIANT_CONTEXT_RE.search(raw_line) is not None:
            continue
        if _WINAMP_UNLIT_DOT_GUARD_RE.search(mline) is not None and idx > 0:
            window_start = max(0, idx - 5)
            if any(_DOT_BACKGROUND_RE.search(masked_lines[k]) is not None for k in range(window_start, idx + 1)):
                continue
        violations.append(
            f"{display_path}:{idx + 1}: low-alpha outlineVariant.copy(alpha < 1f) interactive border "
            f"(use opaque cs.outlineVariant, look.controlBorder, or default ThemedSurface border): "
            f"{raw_line.strip()}"
        )
    return violations


def find_low_alpha_semantic_border_violations(source: str, display_path: str) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    if ".copy" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    n_lines = len(masked_lines)
    for idx, mline in enumerate(masked_lines):
        if ".copy" not in mline:
            continue
        match = _LOW_ALPHA_SEMANTIC_BORDER_TOKEN_RE.search(mline)
        if match is None:
            continue
        try:
            alpha = float(match.group(2))
        except ValueError:
            continue
        if alpha >= 1.0:
            continue
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        if _NON_BORDER_SEMANTIC_LINE_RE.search(raw_line) is not None:
            continue
        divider_start = max(0, idx - 3)
        if any(_DECORATIVE_DIVIDER_CONTEXT_RE.search(masked_lines[k]) is not None for k in range(divider_start, idx + 1)):
            continue
        has_border_on_line = _SEMANTIC_BORDER_CONTEXT_RE.search(mline) is not None
        lookback_start = max(0, idx - 10)
        lookback_has_border = any(
            _BORDER_BLOCK_START_RE.search(masked_lines[k]) is not None for k in range(lookback_start, idx + 1)
        )
        if not has_border_on_line and not lookback_has_border:
            continue
        lookahead_end = min(n_lines - 1, idx + 3)
        has_disabled_enforce = any(
            _DISABLED_ENFORCE_CONTRAST_RE.search(masked_lines[k]) is not None
            for k in range(lookback_start, lookahead_end + 1)
        )
        if has_disabled_enforce and _ELSE_WORD_RE.search(mline) is not None:
            continue
        violations.append(
            f"{display_path}:{idx + 1}: low-alpha semantic border token ({match.group(1)}.copy(alpha < 1f)) "
            f"(use opaque semantic tokens or ResolvedLook border helpers): {raw_line.strip()}"
        )
    return violations


def _extract_pipboy_copy_low_alpha_values(mline: str) -> list[float]:
    """Return numeric alpha literals < _PIP_BOY_LOW_ALPHA_STROKE_MIN_ALPHA inside primary.copy(alpha = ...)."""
    low_alphas: list[float] = []
    for match in _PIP_BOY_ACCENT_COPY_START_RE.finditer(mline):
        args_start = match.end()
        depth = 1
        pos = args_start
        while pos < len(mline) and depth > 0:
            ch = mline[pos]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
            pos += 1
        args_end = pos - 1 if depth == 0 else len(mline)
        args_text = mline[args_start:args_end]
        alpha_match = _ALPHA_PARAM_START_RE.search(args_text)
        if alpha_match is None:
            continue
        expr_start = alpha_match.end()
        expr_depth = 0
        expr_pos = expr_start
        while expr_pos < len(args_text):
            ch = args_text[expr_pos]
            if ch == "(":
                expr_depth += 1
            elif ch == ")":
                expr_depth = max(0, expr_depth - 1)
            elif ch == "," and expr_depth == 0:
                break
            expr_pos += 1
        alpha_expr = args_text[expr_start:expr_pos]
        for lit_match in _FLOAT_NUMERIC_LITERAL_RE.finditer(alpha_expr):
            try:
                alpha = float(lit_match.group(1))
            except ValueError:
                continue
            if alpha < _PIP_BOY_LOW_ALPHA_STROKE_MIN_ALPHA:
                low_alphas.append(alpha)
    return low_alphas


def find_unclamped_pipboy_low_alpha_strokes(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
) -> list[str]:
    is_dedicated = rel_ui.rsplit("/", 1)[-1].startswith("PipBoy")
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        raw_line = raw_lines[idx] if idx < len(raw_lines) else ""
        if _PIP_BOY_LOW_ALPHA_STROKE_EXEMPTION_RE.search(raw_line) is not None:
            continue
        if not _extract_pipboy_copy_low_alpha_values(mline):
            continue
        trimmed = mline.strip()
        if _PIP_BOY_CHROME_STROKE_CONTEXT_RE.search(mline) is not None:
            has_stroke_ctx = True
        elif trimmed.startswith("val ") or trimmed.startswith("var "):
            has_stroke_ctx = False
        else:
            stroke_start = max(0, idx - 3)
            has_stroke_ctx = False
            for ctx_idx in range(idx - 1, stroke_start - 1, -1):
                prev_trimmed = masked_lines[ctx_idx].strip()
                if prev_trimmed.endswith(")") and not prev_trimmed.endswith("),"):
                    break
                if _PIP_BOY_CHROME_STROKE_CONTEXT_RE.search(masked_lines[ctx_idx]) is not None:
                    has_stroke_ctx = True
                    break
        if not has_stroke_ctx:
            continue
        if not is_dedicated:
            ctx_start = max(0, idx - 12)
            if not any(_PIP_BOY_CONTEXT_MARKER_RE.search(masked_lines[k]) is not None for k in range(ctx_start, idx + 1)):
                continue
        violations.append(
            f"{display_path}:{idx + 1}: unclamped low-alpha (< {_PIP_BOY_LOW_ALPHA_STROKE_MIN_ALPHA}) "
            f"Pip-Boy stroke (use PipBoyRuntimeContrastTokens): {raw_line.strip()}"
        )
    return violations


def find_root_panel_surface_override_violations(
    source: str,
    display_path: str,
    *,
    require_panel_role: bool = False,
) -> list[str]:
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    if require_panel_role and _PANEL_SURFACE_ROLE_RE.search(masked) is None:
        violations.append(
            f"{display_path}:1: expected root ThemedSurface with ThemedSurfaceRole.PANEL"
        )
    line_starts = _compute_line_starts(raw_lines)
    for match in _THEMED_SURFACE_CALL_RE.finditer(masked):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
        if close_idx < 0:
            close_idx = len(masked) - 1
        start_line = _line_index_for_offset(line_starts, match.start())
        end_line = _line_index_for_offset(line_starts, close_idx)
        block_text = masked[match.start() : close_idx + 1]
        if _PANEL_SURFACE_ROLE_RE.search(block_text) is None:
            continue
        for li in range(start_line, min(end_line + 1, len(masked_lines))):
            ov_m = _PANEL_SURFACE_OVERRIDE_ARG_RE.search(masked_lines[li])
            if ov_m is not None:
                raw_trimmed = raw_lines[li].strip() if li < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{li + 1}: {ov_m.group(1)} override on PANEL ThemedSurface ({raw_trimmed})"
                )
    return violations


def _has_low_alpha_on_container_copy(masked_line: str) -> bool:
    for match in _ON_CONTAINER_COPY_CALL_START_RE.finditer(masked_line):
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(masked_line, open_idx, "(", ")")
        args = masked_line[open_idx + 1 : close_idx] if close_idx > open_idx else masked_line[open_idx + 1 :]
        alpha_m = _ALPHA_PARAM_START_RE.search(args)
        alpha_expr = args[alpha_m.end() :] if alpha_m is not None else args
        for num_m in _FLOAT_NUMERIC_LITERAL_RE.finditer(alpha_expr):
            try:
                val = float(num_m.group(1))
            except ValueError:
                continue
            if val < 1.0:
                return True
    return False


def find_themed_button_on_container_low_alpha_text_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "ThemedButton" not in masked or ".copy" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    n = len(masked)
    reported: set[int] = set()
    for match in _THEMED_BUTTON_CALL_RE.finditer(masked):
        open_paren = match.end() - 1
        close_paren = _find_matching_delimiter(masked, open_paren, "(", ")")
        if close_paren < 0:
            continue
        pos = close_paren + 1
        while pos < n and masked[pos].isspace():
            pos += 1
        if pos >= n or masked[pos] != "{":
            continue
        close_brace = _find_matching_delimiter(masked, pos, "{", "}")
        if close_brace < 0:
            continue
        start_line = _line_index_for_offset(line_starts, pos)
        end_line = _line_index_for_offset(line_starts, close_brace)
        for li in range(start_line, min(end_line + 1, len(masked_lines))):
            if _has_low_alpha_on_container_copy(masked_lines[li]) and li not in reported:
                reported.add(li)
                raw_trimmed = raw_lines[li].strip() if li < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{li + 1}: raw < 1.0f alpha override on on*Container inside ThemedButton ({raw_trimmed})"
                )
    return violations


def _extract_top_level_call_args(args_text: str) -> str:
    paren_depth = 0
    brace_depth = 0
    out: list[str] = []
    for ch in args_text:
        if ch == "(":
            paren_depth += 1
            out.append(" ")
        elif ch == ")":
            paren_depth -= 1
            out.append(" ")
        elif ch == "{":
            brace_depth += 1
            out.append(" ")
        elif ch == "}":
            brace_depth -= 1
            out.append(" ")
        else:
            out.append(ch if paren_depth == 0 and brace_depth == 0 else " ")
    return "".join(out)


def _has_top_level_scrollable_body_false(args_text: str) -> bool:
    return _SCROLLABLE_BODY_FALSE_ARG_RE.search(_extract_top_level_call_args(args_text)) is not None


def _has_top_level_pinned_footer_slot(args_text: str) -> bool:
    return _PINNED_MODAL_FOOTER_SLOT_ARG_RE.search(_extract_top_level_call_args(args_text)) is not None


def _find_last_top_level_composable_call(
    block_text: str,
) -> tuple[str, int, int, str] | None:
    """Return (name, start_offset, lambda_body_start_offset, lambda_body) for the last top-level call."""
    i = 0
    n = len(block_text)
    paren_depth = 0
    brace_depth = 0
    last_call: tuple[str, int, int, str] | None = None
    while i < n:
        ch = block_text[i]
        if ch == "(":
            paren_depth += 1
            i += 1
        elif ch == ")":
            if paren_depth > 0:
                paren_depth -= 1
            i += 1
        elif ch == "{":
            brace_depth += 1
            i += 1
        elif ch == "}":
            if brace_depth > 0:
                brace_depth -= 1
            i += 1
        elif (
            paren_depth == 0
            and brace_depth == 0
            and ch.isupper()
            and (i == 0 or (not block_text[i - 1].isalnum() and block_text[i - 1] not in ("_", ".")))
        ):
            ident_end = i + 1
            while ident_end < n and (block_text[ident_end].isalnum() or block_text[ident_end] == "_"):
                ident_end += 1
            name = block_text[i:ident_end]
            after_ident = ident_end
            while after_ident < n and block_text[after_ident].isspace():
                after_ident += 1
            if after_ident < n and block_text[after_ident] in ("(", "{"):
                cursor = after_ident
                if block_text[cursor] == "(":
                    close_paren = _find_matching_delimiter(block_text, cursor, "(", ")")
                    if close_paren > cursor:
                        cursor = close_paren + 1
                        while cursor < n and block_text[cursor].isspace():
                            cursor += 1
                    else:
                        i = ident_end
                        continue
                if cursor < n and block_text[cursor] == "{":
                    close_brace = _find_matching_delimiter(block_text, cursor, "{", "}")
                    if close_brace > cursor:
                        last_call = (
                            name,
                            i,
                            cursor + 1,
                            block_text[cursor + 1 : close_brace],
                        )
                        i = close_brace + 1
                        continue
                last_call = None
                i = cursor
                continue
            i += 1
        else:
            i += 1
    return last_call


def find_trailing_inline_action_row_in_non_scrollable_modal_violations(
    source: str, display_path: str
) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "scrollableBody" not in masked:
        return []
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    n = len(masked)
    for modal_m in _NON_SCROLLABLE_MODAL_CALL_START_RE.finditer(masked):
        modal_name = modal_m.group(1)
        open_paren = modal_m.end() - 1
        close_paren = _find_matching_delimiter(masked, open_paren, "(", ")")
        if close_paren <= open_paren:
            continue
        args_text = masked[open_paren + 1 : close_paren]
        if not _has_top_level_scrollable_body_false(args_text) or _has_top_level_pinned_footer_slot(args_text):
            continue
        after_paren = close_paren + 1
        while after_paren < n and masked[after_paren].isspace():
            after_paren += 1
        if after_paren >= n or masked[after_paren] != "{":
            continue
        close_body = _find_matching_delimiter(masked, after_paren, "{", "}")
        if close_body <= after_paren:
            continue
        body_start_offset = after_paren + 1
        body_text = masked[body_start_offset:close_body]
        top_level_trailing = _find_last_top_level_composable_call(body_text)
        candidate: tuple[int, tuple[str, int, int, str]] | None = None
        if top_level_trailing is not None:
            t_name, _t_start, t_lambda_start, t_lambda_body = top_level_trailing
            if t_name in ("Row", "ThemedFlowActionRow"):
                candidate = (body_start_offset, top_level_trailing)
            elif t_name == "Column":
                inner = _find_last_top_level_composable_call(t_lambda_body)
                if inner is not None:
                    candidate = (body_start_offset + t_lambda_start, inner)
        if candidate is not None:
            base_offset, (trailing_name, trailing_start, _trailing_lambda_start, trailing_lambda_body) = candidate
            if (
                trailing_name in ("Row", "ThemedFlowActionRow")
                and _THEMED_BUTTON_CALL_RE.search(trailing_lambda_body) is not None
            ):
                line_idx = _line_index_for_offset(line_starts, base_offset + trailing_start)
                violations.append(
                    f"{display_path}:{line_idx + 1}: trailing inline {trailing_name} action row "
                    f"containing ThemedButton inside {modal_name}(scrollableBody = false) "
                    "without pinned confirmButton/dismissButton/footer slot"
                )
    return violations


def _has_trailing_sibling_composable_in_same_block(body_text: str, after_container_end: int) -> bool:
    i = after_container_end
    n = len(body_text)
    while i < n and body_text[i].isspace():
        i += 1
    brace_depth = 0
    paren_depth = 0
    while i < n:
        ch = body_text[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            if paren_depth > 0:
                paren_depth -= 1
        elif ch == "{":
            brace_depth += 1
        elif ch == "}":
            if brace_depth == 0:
                return False
            brace_depth -= 1
        elif brace_depth == 0 and paren_depth == 0 and not ch.isspace() and ch != ";":
            if _COMPOSABLE_CALL_OR_CONTROL_FLOW_START_RE.match(body_text, i) is not None:
                return True
        i += 1
    return False


def find_unweighted_max_height_scrollable_in_non_scrollable_modal_violations(
    source: str, display_path: str
) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "scrollableBody" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    n = len(masked)
    for modal_m in _NON_SCROLLABLE_MODAL_CALL_START_RE.finditer(masked):
        modal_name = modal_m.group(1)
        open_paren = modal_m.end() - 1
        close_paren = _find_matching_delimiter(masked, open_paren, "(", ")")
        if close_paren <= open_paren:
            continue
        args_text = masked[open_paren + 1 : close_paren]
        if not _has_top_level_scrollable_body_false(args_text):
            continue
        after_paren = close_paren + 1
        while after_paren < n and masked[after_paren].isspace():
            after_paren += 1
        if after_paren >= n or masked[after_paren] != "{":
            continue
        close_body = _find_matching_delimiter(masked, after_paren, "{", "}")
        if close_body <= after_paren:
            continue
        body_text = masked[after_paren + 1 : close_body]
        b_len = len(body_text)
        for c_m in _MODAL_SCROLLABLE_CONTAINER_CALL_RE.finditer(body_text):
            container_name = c_m.group(1)
            c_open = c_m.end() - 1
            c_close = _find_matching_delimiter(body_text, c_open, "(", ")")
            if c_close <= c_open:
                continue
            c_args = body_text[c_open + 1 : c_close]
            is_scrollable = container_name != "Column" or _VERTICAL_SCROLL_MODIFIER_RE.search(c_args) is not None
            has_max_height = _HEIGHT_IN_MAX_MODIFIER_RE.search(c_args) is not None
            has_weight = _WEIGHT_MODIFIER_RE.search(c_args) is not None
            if is_scrollable and has_max_height and not has_weight:
                after_c = c_close + 1
                while after_c < b_len and body_text[after_c].isspace():
                    after_c += 1
                if after_c < b_len and body_text[after_c] == "{":
                    c_close_brace = _find_matching_delimiter(body_text, after_c, "{", "}")
                    container_end = c_close_brace + 1 if c_close_brace > after_c else c_close + 1
                else:
                    container_end = c_close + 1
                if _has_trailing_sibling_composable_in_same_block(body_text, container_end):
                    abs_offset = after_paren + 1 + c_m.start()
                    line_idx = _line_index_for_offset(line_starts, abs_offset)
                    violations.append(
                        f"{display_path}:{line_idx + 1}: unweighted heightIn(max = ...) {container_name} "
                        f"before trailing sibling inside {modal_name}(scrollableBody = false)"
                    )
    return violations


def find_fixed_chunked_two_grid_violations(source: str, display_path: str) -> list[str]:
    if not source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "chunked" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    reported: set[int] = set()
    for match in _FIXED_CHUNKED_TWO_GRID_RE.finditer(masked):
        line_idx = _line_index_for_offset(line_starts, match.start())
        if line_idx not in reported:
            reported.add(line_idx)
            violations.append(
                f"{display_path}:{line_idx + 1}: fixed .chunked(2) grid "
                f"(use AdaptiveTwoColumnGrid instead): {raw_lines[line_idx].strip()}"
            )
    return violations


# --- Promoted Zero-Allowlist & Ratcheted Spacing / Responsive Layout Checks ---

_LITERAL_CORNER_RADIUS_CALL_RE = re.compile(
    r"\bCornerRadius\s*\([^)]*\b\d+(?:\.\d+)?\.dp\.toPx\s*\(\s*\)"
)
_DECLARATION_LINE_RE = re.compile(
    r"^(?:(?:private|internal|public|protected|override|inline|data|sealed|abstract|open)\s+)*(?:fun|class)\b"
)
_FIXED_WIDTH_DP_MODIFIER_RE = re.compile(r"\.width\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)")
_FIXED_HEIGHT_DP_MODIFIER_RE = re.compile(r"\.height\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)")
_AD_HOC_MAX_WIDTH_BREAKPOINT_RE = re.compile(r"\bmaxWidth\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)\.dp\b")
_AD_HOC_MAX_HEIGHT_BREAKPOINT_RE = re.compile(r"\bmaxHeight\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)f?\.dp\b")
_WINDOW_CONTAINER_SIZE_VAR_RE = re.compile(
    r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*LocalWindowInfo\.current\.containerSize\b"
)
_WINDOW_CONTAINER_SIZE_DIRECT_DP_CMP_RE = re.compile(
    r"\bcontainerSize\.(?:width|height)\.toDp\(\)(?:\.value)?\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)(?:\.dp\b|f\b|\b)"
)
_VAL_DECL_RE = re.compile(r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=")

_PADDING_CALL_START_RE = re.compile(r"\.padding\s*\(")
_CONTENT_PADDING_CALL_START_RE = re.compile(r"\bcontentPadding\s*=\s*PaddingValues\s*\(")
_SPACER_CALL_START_RE = re.compile(r"(?<![A-Za-z0-9_.])Spacer\s*\(")
_DP_LITERAL_VALUE_RE = re.compile(r"(?<![A-Za-z0-9_.])(\d+(?:\.\d+)?)\.dp\b")
_INLINE_LITERAL_PADDING_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-literal-padding:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_INLINE_LITERAL_CONTENT_PADDING_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-literal-(?:content-)?padding:\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_INLINE_LITERAL_SPACER_EXEMPTION_RE = re.compile(
    rf"//\s*guardrail-allow-literal-(?:spacer|padding):\s*{_WAIVER_RATIONALE_RE_FRAGMENT}"
)
_WINDOW_SIZE_SIZING_HELPER_CALL_RE = re.compile(
    r"\b("
    r"resolveTabletModalBounds"
    r"|computeWorldActionSheetMaxHeight"
    r"|classifyLinkpointWindowClass"
    r"|centeredModalMaxHeightFor"
    r"|resolveStableLoginWindowHeightDp"
    r"|resolve(?:Tablet|Desktop|Sheet|Dialog|Modal)[A-Za-z0-9_]*(?:Bounds|Height|Width|Size)"
    r"|compute[A-Za-z0-9_]*(?:Sheet|Dialog|Modal|Window)[A-Za-z0-9_]*(?:MaxHeight|MaxWidth|Height|Width|Bounds)"
    r")\s*\("
)
_INLINE_SPACING_OVERRIDE_MARKER_RE = re.compile(
    r"//\s*(guardrail-allow-(?:zero-padding|literal-spacing|literal-content-padding|literal-padding|literal-spacer))\b"
)

_DRAW_ROUND_RECT_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])drawRoundRect\s*\(")
_CHAMFER_BRANCH_CONTEXT_RE = re.compile(
    r"\b(?:"
    r"HudOverlayCornerStyle\.(?:CHAMFER|ROUNDED)"
    r"|SegmentedMeterCornerStyle\.CHAMFER"
    r"|SliderTrackStyle\.CHAMFERED"
    r"|CardStyle\.CHAMFER"
    r"|isChamfered"
    r"|drawChamferedRect"
    r"|buildChamferedRectPath"
    r"|setChamferedRect"
    r")\b"
)
_WHEN_KEYWORD_RE = re.compile(r"\bwhen\b")
_IF_KEYWORD_PAREN_RE = re.compile(r"\bif\s*\(")
_ELSE_KEYWORD_RE = re.compile(r"\belse\b")

_ROW_CALL_START_RE = re.compile(r"(?<![A-Za-z0-9_.])Row\s*(?:\(|(?=\{))")
_HORIZONTAL_SCROLL_RE = re.compile(r"\bhorizontalScroll\b")
_THEMED_BUTTON_CALL_RE = re.compile(r"\bThemedButton\s*\(")
_MULTI_BUTTON_ROW_BUTTON_CALL_RE = re.compile(
    r"\b(?:ThemedButton|WearAudioButton|WearAudioCompactButton)\s*\("
)
_NESTED_LAYOUT_CALL_START_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(?:Column|Row|ThemedFlowActionRow)\s*(?:\(|(?=\{))"
)
_TEXT_CALL_RE = re.compile(r"(?<![A-Za-z0-9_.])Text\s*\(")
_MAX_LINES_ONE_RE = re.compile(r"\bmaxLines\s*=\s*1\b")
_MULTI_BUTTON_ROW_WEIGHT_MODIFIER_RE = re.compile(r"\.weight\s*\(")
_ELSE_BRANCH_BETWEEN_RE = re.compile(r"\}\s*else\b")
_IF_BRANCH_START_RE = re.compile(r"\bif\s*\([^)]*\)\s*\{\s*$")
_COMPACT_ROW_GATE_RE = re.compile(
    r"\b(?:isCompactActionBarSpace|isCompact|isCompactPhone|compactWidth|fontScale\s*>=|currentEffectiveFontScale|effectiveFontScale)\b"
)


def _has_dp_literal_at_least(text: str, threshold_dp: float = 4.0) -> bool:
    for match in _DP_LITERAL_VALUE_RE.finditer(text):
        try:
            if float(match.group(1)) >= threshold_dp:
                return True
        except ValueError:
            continue
    return False


def _find_density_token_call_violations(
    source: str,
    display_path: str,
    *,
    call_start_re: re.Pattern[str],
    exemption_re: re.Pattern[str],
    label: str,
) -> list[str]:
    raw_lines = _get_raw_lines(source)
    code_lines = mask_kotlin_strings_and_comments_fast(source).splitlines()
    if len(code_lines) < len(raw_lines):
        code_lines.extend("" for _ in range(len(raw_lines) - len(code_lines)))

    violations: list[str] = []
    num_lines = len(raw_lines)
    for idx, raw_line in enumerate(raw_lines):
        code_line = code_lines[idx]
        for match in call_start_re.finditer(code_line):
            arg_parts: list[str] = []
            depth = 0
            scan_idx = idx
            char_idx = match.end() - 1
            closed = False
            while scan_idx < num_lines and not closed:
                scan_code = code_lines[scan_idx]
                scan_len = len(scan_code)
                while char_idx < scan_len:
                    ch = scan_code[char_idx]
                    arg_parts.append(ch)
                    if ch == "(":
                        depth += 1
                    elif ch == ")":
                        depth -= 1
                        if depth == 0:
                            closed = True
                            break
                    char_idx += 1
                if not closed:
                    arg_parts.append(" ")
                    scan_idx += 1
                    char_idx = 0
            end_line_idx = scan_idx if scan_idx < num_lines else num_lines - 1
            if _has_dp_literal_at_least("".join(arg_parts), 4.0):
                check_start = idx - 1 if idx > 0 else idx
                exempted = any(
                    exemption_re.search(raw_lines[check_idx]) is not None
                    for check_idx in range(check_start, end_line_idx + 1)
                )
                if not exempted:
                    violations.append(f"{display_path}:{idx + 1}: {label}: {raw_line.strip()}")
    return violations


def find_literal_corner_radius_violations(source: str, display_path: str) -> list[str]:
    """Zero-allowlist check: disallow literal CornerRadius(<n>.dp.toPx()) calls."""
    if "CornerRadius" not in source:
        return []
    raw_lines = _get_raw_lines(source)
    violations: list[str] = []
    for idx, line in enumerate(raw_lines):
        trimmed = line.strip()
        if trimmed.startswith("//") or trimmed.startswith("*") or trimmed.startswith("/*"):
            continue
        if _DECLARATION_LINE_RE.search(trimmed) is not None:
            continue
        for _ in _LITERAL_CORNER_RADIUS_CALL_RE.finditer(line):
            violations.append(
                f"{display_path}:{idx + 1}: literal CornerRadius(<n>.dp.toPx()) call "
                f"(derive Canvas corner radii from LocalLinkpointLayout.current corner tokens): {trimmed}"
            )
    return violations


def find_fixed_width_container_violations(source: str, display_path: str) -> list[str]:
    """Zero-allowlist check: disallow fixed .width(>= 100.dp) container modifiers."""
    if ".width" not in source:
        return []
    code = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _FIXED_WIDTH_DP_MODIFIER_RE.finditer(code):
        try:
            width_dp = float(match.group(1))
        except ValueError:
            continue
        if width_dp < 100.0:
            continue
        line_idx = _line_index_for_offset(line_starts, match.start())
        trimmed = raw_lines[line_idx].strip()
        if not trimmed.startswith("//") and not trimmed.startswith("*"):
            violations.append(
                f"{display_path}:{line_idx + 1}: fixed .width(>=100.dp) container modifier "
                f"(use .widthIn(...) or proportional sizing): {trimmed}"
            )
    return violations


def find_literal_padding_violations(source: str, display_path: str) -> list[str]:
    """Find unexempted literal >= 4.dp .padding(...) calls."""
    if ".padding" not in source:
        return []
    return _find_density_token_call_violations(
        source,
        display_path,
        call_start_re=_PADDING_CALL_START_RE,
        exemption_re=_INLINE_LITERAL_PADDING_EXEMPTION_RE,
        label="literal >= 4.dp .padding(...) call (use LocalLinkpointDensity.current tokens)",
    )


def find_literal_content_padding_violations(source: str, display_path: str) -> list[str]:
    """Find unexempted literal >= 4.dp contentPadding = PaddingValues(...) calls."""
    if "contentPadding" not in source:
        return []
    return _find_density_token_call_violations(
        source,
        display_path,
        call_start_re=_CONTENT_PADDING_CALL_START_RE,
        exemption_re=_INLINE_LITERAL_CONTENT_PADDING_EXEMPTION_RE,
        label="literal >= 4.dp contentPadding = PaddingValues(...) call (use ResolvedDensityTokens contentPadding helpers)",
    )


def find_literal_spacer_violations(source: str, display_path: str) -> list[str]:
    """Find unexempted literal >= 4.dp Spacer(...) calls."""
    if "Spacer" not in source:
        return []
    return _find_density_token_call_violations(
        source,
        display_path,
        call_start_re=_SPACER_CALL_START_RE,
        exemption_re=_INLINE_LITERAL_SPACER_EXEMPTION_RE,
        label="literal >= 4.dp Spacer(...) call (use LocalLinkpointDensity.current spacing tokens)",
    )


def _collect_chamfer_guarded_spans(masked: str) -> list[tuple[int, int]]:
    """Return (start, end) character spans in masked Kotlin code that guard drawRoundRect with chamfer handling."""
    spans: list[tuple[int, int]] = []
    n = len(masked)

    for match in _WHEN_KEYWORD_RE.finditer(masked):
        idx = match.end()
        while idx < n and masked[idx].isspace():
            idx += 1
        if idx < n and masked[idx] == "(":
            idx = skip_balanced_parens(masked, idx)
            if idx < 0:
                continue
            while idx < n and masked[idx].isspace():
                idx += 1
        if idx >= n or masked[idx] != "{":
            continue
        end = skip_balanced_braces(masked, idx)
        if end < 0:
            continue
        if _CHAMFER_BRANCH_CONTEXT_RE.search(masked[idx:end]) is not None:
            spans.append((idx, end))

    for match in _IF_KEYWORD_PAREN_RE.finditer(masked):
        open_paren = match.end() - 1
        after_cond = skip_balanced_parens(masked, open_paren)
        if after_cond < 0:
            continue
        idx = after_cond
        while idx < n and masked[idx].isspace():
            idx += 1
        if idx >= n or masked[idx] != "{":
            continue
        then_end = skip_balanced_braces(masked, idx)
        if then_end < 0:
            continue
        if _CHAMFER_BRANCH_CONTEXT_RE.search(masked[open_paren:then_end]) is None:
            continue
        cursor = then_end
        while cursor < n:
            while cursor < n and masked[cursor].isspace():
                cursor += 1
            else_match = _ELSE_KEYWORD_RE.match(masked, cursor)
            if else_match is None:
                break
            cursor = else_match.end()
            while cursor < n and masked[cursor].isspace():
                cursor += 1
            if cursor < n and masked[cursor] == "{":
                else_end = skip_balanced_braces(masked, cursor)
                if else_end < 0:
                    break
                spans.append((cursor, else_end))
                break
            if_match = _IF_KEYWORD_PAREN_RE.match(masked, cursor)
            if if_match is None:
                break
            branch_after_cond = skip_balanced_parens(masked, if_match.end() - 1)
            if branch_after_cond < 0:
                break
            cursor = branch_after_cond
            while cursor < n and masked[cursor].isspace():
                cursor += 1
            if cursor >= n or masked[cursor] != "{":
                break
            branch_end = skip_balanced_braces(masked, cursor)
            if branch_end < 0:
                break
            spans.append((cursor, branch_end))
            cursor = branch_end

    return spans


def find_unguarded_draw_round_rect_violations(source: str, display_path: str) -> list[str]:
    """Find drawRoundRect(...) calls outside enclosing chamfer-aware when/if-else blocks."""
    if "drawRoundRect" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "drawRoundRect" not in masked:
        return []
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    guarded_spans = _collect_chamfer_guarded_spans(masked)
    violations: list[str] = []
    for match in _DRAW_ROUND_RECT_CALL_RE.finditer(masked):
        pos = match.start()
        if any(span_start <= pos < span_end for span_start, span_end in guarded_spans):
            continue
        line_idx = _line_index_for_offset(line_starts, pos)
        violations.append(
            f"{display_path}:{line_idx + 1}: unguarded drawRoundRect (missing CHAMFER handling): {raw_lines[line_idx].strip()}"
        )
    return violations


def find_ad_hoc_max_width_breakpoint_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
) -> list[str]:
    """Find ad-hoc maxWidth <op> <N>.dp breakpoint checks outside WindowPosture.kt."""
    if rel_ui == "WindowPosture.kt" or "maxWidth" not in source:
        return []
    code = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _AD_HOC_MAX_WIDTH_BREAKPOINT_RE.finditer(code):
        try:
            threshold = float(match.group(1))
        except ValueError:
            continue
        if threshold == 0.0:
            continue
        line_idx = _line_index_for_offset(line_starts, match.start())
        trimmed = raw_lines[line_idx].strip()
        if not trimmed.startswith("//") and not trimmed.startswith("*"):
            violations.append(
                f"{display_path}:{line_idx + 1}: ad-hoc maxWidth breakpoint "
                f"(use WindowPosture.kt helpers): {trimmed}"
            )
    return violations


def find_ad_hoc_max_height_breakpoint_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
) -> list[str]:
    """Find ad-hoc non-zero maxHeight <op> <N>.dp breakpoint checks outside WindowPosture.kt."""
    if rel_ui == "WindowPosture.kt" or "maxHeight" not in source:
        return []
    code = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _AD_HOC_MAX_HEIGHT_BREAKPOINT_RE.finditer(code):
        try:
            threshold = float(match.group(1))
        except ValueError:
            continue
        if threshold == 0.0:
            continue
        line_idx = _line_index_for_offset(line_starts, match.start())
        trimmed = raw_lines[line_idx].strip()
        if not trimmed.startswith("//") and not trimmed.startswith("*"):
            violations.append(
                f"{display_path}:{line_idx + 1}: ad-hoc maxHeight breakpoint "
                f"(use WindowLayoutClass / WindowPosture.kt helpers): {trimmed}"
            )
    return violations


def find_raw_window_container_size_breakpoint_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
    exempt_files: frozenset[str],
) -> list[str]:
    """Find raw LocalWindowInfo.current.containerSize dp threshold comparisons outside exempt primitives."""
    if rel_ui in exempt_files or "LocalWindowInfo" not in source or "containerSize" not in source:
        return []
    code = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    code_lines = code.splitlines()
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    seen_lines: set[int] = set()

    def _record(line_idx: int, message: str | None = None) -> None:
        if line_idx in seen_lines:
            return
        trimmed = raw_lines[line_idx].strip()
        if not trimmed.startswith("//") and not trimmed.startswith("*"):
            seen_lines.add(line_idx)
            detail = (
                message
                if message is not None
                else "raw LocalWindowInfo.current.containerSize dp breakpoint (use WindowLayoutClass / WindowPosture.kt helpers)"
            )
            violations.append(f"{display_path}:{line_idx + 1}: {detail}: {trimmed}")

    for match in _WINDOW_CONTAINER_SIZE_DIRECT_DP_CMP_RE.finditer(code):
        try:
            threshold = float(match.group(1))
        except ValueError:
            continue
        if threshold != 0.0:
            _record(_line_index_for_offset(line_starts, match.start()))

    size_vars = {m.group(1) for m in _WINDOW_CONTAINER_SIZE_VAR_RE.finditer(code)}
    size_var_group = "|".join(re.escape(v) for v in sorted(size_vars)) if size_vars else ""
    if size_var_group:
        size_var_direct_re = re.compile(
            rf"\b(?:{size_var_group})\.(?:width|height)\.toDp\(\)(?:\.value)?"
            rf"\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)(?:\.dp\b|f\b|\b)"
        )
        for match in size_var_direct_re.finditer(code):
            try:
                threshold = float(match.group(1))
            except ValueError:
                continue
            if threshold != 0.0:
                _record(_line_index_for_offset(line_starts, match.start()))

    container_ref = (
        rf"(?:LocalWindowInfo\.current\.containerSize|{size_var_group})"
        if size_var_group
        else r"LocalWindowInfo\.current\.containerSize"
    )
    px_var_re = re.compile(
        rf"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*{container_ref}\.(?:width|height)\b"
    )
    px_vars = {m.group(1) for m in px_var_re.finditer(code)}
    px_var_group = "|".join(re.escape(v) for v in sorted(px_vars)) if px_vars else ""
    if px_var_group:
        to_dp_re = re.compile(
            rf"\b(?:{container_ref}\.(?:width|height)|{px_var_group})\.toDp\(\)"
        )
    else:
        to_dp_re = re.compile(rf"\b{container_ref}\.(?:width|height)\.toDp\(\)")

    dp_vars: set[str] = set()
    for idx, line in enumerate(code_lines):
        decl = _VAL_DECL_RE.search(line)
        if not decl:
            continue
        window = "\n".join(code_lines[idx : min(len(code_lines), idx + 5)])
        # Skip explicit fallback reads guarded by WindowLayoutClass.DEFAULT.
        if "WindowLayoutClass.DEFAULT" in window:
            continue
        if to_dp_re.search(window):
            dp_vars.add(decl.group(1))

    if dp_vars:
        dp_var_group = "|".join(re.escape(v) for v in sorted(dp_vars))
        dp_cmp_re = re.compile(
            rf"\b(?:{dp_var_group})\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)(?:\.dp\b|f\b|\b)"
        )
        dp_rev_cmp_re = re.compile(
            rf"\b(\d+(?:\.\d+)?)(?:\.dp|f)\s*(?:>=|<=|<|>)\s*(?:{dp_var_group})\b"
        )
        for rx in (dp_cmp_re, dp_rev_cmp_re):
            for match in rx.finditer(code):
                try:
                    threshold = float(match.group(1))
                except ValueError:
                    continue
                if threshold != 0.0:
                    _record(_line_index_for_offset(line_starts, match.start()))

    # Detect helper-indirected sizing calls receiving containerSize-derived dp values.
    dp_var_ref_re = (
        re.compile(rf"\b(?:{'|'.join(re.escape(v) for v in sorted(dp_vars))})\b")
        if dp_vars
        else None
    )
    code_len = len(code)
    for match in _WINDOW_SIZE_SIZING_HELPER_CALL_RE.finditer(code):
        helper_name = match.group(1)
        open_paren_idx = match.end() - 1
        depth = 0
        pos = open_paren_idx
        while pos < code_len:
            ch = code[pos]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    break
            pos += 1
        args_text = code[open_paren_idx : pos + 1]
        if to_dp_re.search(args_text) is not None or (
            dp_var_ref_re is not None and dp_var_ref_re.search(args_text) is not None
        ):
            _record(
                _line_index_for_offset(line_starts, match.start()),
                message=(
                    f"raw LocalWindowInfo.current.containerSize passed to sizing helper '{helper_name}' "
                    "(use LocalWindowLayoutClass.current instead)"
                ),
            )

    return violations


def find_fixed_height_container_violations(source: str, display_path: str) -> list[str]:
    """Find fixed .height(>= 40.dp) container modifiers."""
    if ".height" not in source:
        return []
    code = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    for match in _FIXED_HEIGHT_DP_MODIFIER_RE.finditer(code):
        try:
            height_dp = float(match.group(1))
        except ValueError:
            continue
        if height_dp < 40.0:
            continue
        line_idx = _line_index_for_offset(line_starts, match.start())
        trimmed = raw_lines[line_idx].strip()
        if not trimmed.startswith("//") and not trimmed.startswith("*"):
            violations.append(
                f"{display_path}:{line_idx + 1}: fixed .height(>=40.dp) container modifier "
                f"(use .heightIn(min = ...) or .defaultMinSize(minHeight = ...)): {trimmed}"
            )
    return violations


def _find_matching_delimiter(text: str, open_index: int, open_char: str, close_char: str) -> int:
    depth = 0
    for idx in range(open_index, len(text)):
        ch = text[idx]
        if ch == open_char:
            depth += 1
        elif ch == close_char:
            depth -= 1
            if depth == 0:
                return idx
    return -1


def find_ungated_multi_button_row_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
) -> tuple[list[str], list[str]]:
    """Find ungated multi-button Row calls.

    Returns (high_risk_violations, legacy_violations) where high_risk_violations
    have maxLines = 1 or mixed weighted/unweighted buttons (zero tolerance).
    """
    if rel_ui == "components/AdaptiveActionBarPrimitives.kt":
        return [], []
    if "Row" not in source or (
        "ThemedButton" not in source
        and "WearAudioButton" not in source
        and "WearAudioCompactButton" not in source
    ):
        return [], []

    clean = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    high_risk: list[str] = []
    legacy: list[str] = []

    search_pos = 0
    clean_len = len(clean)
    while True:
        row_match = _ROW_CALL_START_RE.search(clean, search_pos)
        if row_match is None:
            break
        pos = row_match.end() - 1
        search_pos = row_match.end()
        header = ""
        if clean[pos] == "(":
            end_paren = _find_matching_delimiter(clean, pos, "(", ")")
            if end_paren == -1:
                continue
            header = clean[pos : end_paren + 1]
            k = end_paren + 1
            while k < clean_len and clean[k].isspace():
                k += 1
            brace_start = k if (k < clean_len and clean[k] == "{") else -1
        else:
            brace_start = pos

        if brace_start == -1 or _HORIZONTAL_SCROLL_RE.search(header) is not None:
            continue

        brace_end = _find_matching_delimiter(clean, brace_start, "{", "}")
        if brace_end == -1:
            continue

        body = clean[brace_start : brace_end + 1]
        buttons: list[tuple[int, bool, bool, bool]] = []
        btn_pos = 0
        body_len = len(body)
        while True:
            btn_match = _MULTI_BUTTON_ROW_BUTTON_CALL_RE.search(body, btn_pos)
            if btn_match is None:
                break
            bp = btn_match.end() - 1
            btn_pos = btn_match.end()
            be = _find_matching_delimiter(body, bp, "(", ")")
            if be == -1:
                continue
            b_header = body[bp : be + 1]
            bk = be + 1
            while bk < body_len and body[bk].isspace():
                bk += 1
            if bk < body_len and body[bk] == "{":
                bbe = _find_matching_delimiter(body, bk, "{", "}")
                b_body = body[bk : bbe + 1] if bbe != -1 else ""
            else:
                b_body = ""

            nested_in_layout = False
            if btn_match.start() > 1:
                prefix = body[1 : btn_match.start()]
                l_search = 0
                while True:
                    layout_match = _NESTED_LAYOUT_CALL_START_RE.search(prefix, l_search)
                    if layout_match is None:
                        break
                    l_search = layout_match.end()
                    lp = layout_match.end()  # +1 offset into body, -1 for last char -> layout_match.end()
                    if body[lp] == "(":
                        le = _find_matching_delimiter(body, lp, "(", ")")
                        if le != -1:
                            lk = le + 1
                            while lk < body_len and body[lk].isspace():
                                lk += 1
                            l_brace = lk if (lk < body_len and body[lk] == "{") else -1
                        else:
                            l_brace = -1
                    else:
                        l_brace = lp
                    if l_brace != -1:
                        lbe = _find_matching_delimiter(body, l_brace, "{", "}")
                        if lbe != -1 and (l_brace + 1) <= btn_match.start() < lbe:
                            nested_in_layout = True
                            break
            if not nested_in_layout:
                has_text = (
                    _TEXT_CALL_RE.search(b_body) is not None
                    or _TEXT_CALL_RE.search(b_header) is not None
                )
                has_clamp = (
                    _MAX_LINES_ONE_RE.search(b_body) is not None
                    or _MAX_LINES_ONE_RE.search(b_header) is not None
                )
                has_weight = _MULTI_BUTTON_ROW_WEIGHT_MODIFIER_RE.search(b_header) is not None
                buttons.append((btn_match.start(), has_text, has_clamp, has_weight))

        has_any_text = any(b[1] for b in buttons)
        is_mutually_exclusive_if_else = False
        if len(buttons) == 2:
            between = body[buttons[0][0] : buttons[1][0]]
            before_first = body[: buttons[0][0]].rstrip()
            if (
                _ELSE_BRANCH_BETWEEN_RE.search(between) is not None
                and _IF_BRANCH_START_RE.search(before_first) is not None
            ):
                is_mutually_exclusive_if_else = True

        if len(buttons) >= 2 and has_any_text and not is_mutually_exclusive_if_else:
            line_idx = _line_index_for_offset(line_starts, row_match.start())
            line_no = line_idx + 1
            ctx_start = max(0, line_no - 35)
            ctx = "\n".join(raw_lines[ctx_start : min(line_no, len(raw_lines))])
            if _COMPACT_ROW_GATE_RE.search(ctx) is None:
                is_clamped = any(b[2] for b in buttons)
                any_weighted = any(b[3] for b in buttons)
                all_weighted = all(b[3] for b in buttons)
                is_mixed_weight = any_weighted and not all_weighted
                snippet = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                if is_clamped or is_mixed_weight:
                    reasons = []
                    if is_clamped:
                        reasons.append("maxLines=1")
                    if is_mixed_weight:
                        reasons.append("mixed unweighted/weighted buttons")
                    high_risk.append(
                        f"{display_path}:{line_no}: high-risk un-gated multi-button Row "
                        f"({' + '.join(reasons)}): {snippet}"
                    )
                else:
                    legacy.append(
                        f"{display_path}:{line_no}: un-gated multi-button Row "
                        f"(use AdaptiveCardActionBar/AdaptiveContentActionRow/ThemedFlowActionRow): {snippet}"
                    )
    return high_risk, legacy


def find_inline_spacing_override_markers(source: str, display_path: str) -> list[str]:
    """Find inline spacing override guardrail comment markers."""
    if "guardrail-allow-" not in source:
        return []
    raw_lines = _get_raw_lines(source)
    hits: list[str] = []
    for idx, line in enumerate(raw_lines):
        for match in _INLINE_SPACING_OVERRIDE_MARKER_RE.finditer(line):
            hits.append(
                f"{display_path}:{idx + 1}: inline spacing override marker "
                f"'{match.group(1)}' (prefer densityTokens instead of adding new overrides): {line.strip()}"
            )
    return hits


def find_direct_disabled_alpha_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
) -> list[str]:
    """Flag direct ThemedControlStateTokens.DISABLED_ALPHA reads without paired HIGH_CONTRAST_DISABLED_ALPHA."""
    if rel_ui == "components/ThemedControlStateTokens.kt" or "DISABLED_ALPHA" not in source:
        return []
    raw_lines = _get_raw_lines(source)
    code_lines = mask_kotlin_strings_and_comments_fast(source).splitlines()
    if len(code_lines) < len(raw_lines):
        code_lines.extend("" for _ in range(len(raw_lines) - len(code_lines)))
    violations: list[str] = []
    num_lines = len(raw_lines)
    for idx, raw_line in enumerate(raw_lines):
        trimmed = raw_line.strip()
        if trimmed.startswith("//") or trimmed.startswith("*") or trimmed.startswith("/*"):
            continue
        if _DIRECT_DISABLED_ALPHA_REF_RE.search(code_lines[idx]) is None:
            continue
        if _INLINE_DISABLED_ALPHA_EXEMPTION_RE.search(raw_line) is not None:
            continue
        window_start = max(0, idx - 5)
        window_end = min(num_lines - 1, idx + 5)
        has_high_contrast = any(
            _HIGH_CONTRAST_DISABLED_ALPHA_REF_RE.search(code_lines[n]) is not None
            for n in range(window_start, window_end + 1)
        )
        if not has_high_contrast:
            violations.append(
                f"{display_path}:{idx + 1}: direct ThemedControlStateTokens.DISABLED_ALPHA without "
                f"HIGH_CONTRAST_DISABLED_ALPHA pairing (use stateTokens.disabledAlpha, "
                f"Modifier.themedEnabledState(enabled), or pair with HIGH_CONTRAST_DISABLED_ALPHA): {trimmed}"
            )
    return violations


def find_unexempted_raw_bevel3d_frame_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
    guarded_files: frozenset[str],
) -> list[str]:
    """Flag unexempted raw bevel3DFrame(...) calls in guarded Win95/classic chrome files."""
    if rel_ui not in guarded_files or "bevel3DFrame" not in source:
        return []
    raw_lines = _get_raw_lines(source)
    code_lines = mask_kotlin_strings_and_comments_fast(source).splitlines()
    if len(code_lines) < len(raw_lines):
        code_lines.extend("" for _ in range(len(raw_lines) - len(code_lines)))
    violations: list[str] = []
    for idx, raw_line in enumerate(raw_lines):
        trimmed = raw_line.strip()
        if trimmed.startswith("//") or trimmed.startswith("*") or trimmed.startswith("/*"):
            continue
        if (
            _RAW_BEVEL3D_FRAME_CALL_RE.search(code_lines[idx]) is not None
            and _INLINE_RAW_BEVEL3D_EXEMPTION_RE.search(raw_line) is None
        ):
            violations.append(
                f"{display_path}:{idx + 1}: unexempted raw bevel3DFrame(...) call "
                f"(use retroBevelChrome(look) or document an allowlisted "
                f"'// guardrail-allow-raw-bevel3d: <multi-word reason>'): {trimmed}"
            )
    return violations


def find_non_spacing_inline_exemption_marker_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str,
    allowlists_by_marker: Mapping[str, frozenset[str]],
) -> tuple[list[str], set[str]]:
    """Enforce file-level allowlists (no count ceiling) and descriptive rationales for non-spacing waivers."""
    if "guardrail-allow-" not in source:
        return [], set()
    raw_lines = _get_raw_lines(source)
    violations: list[str] = []
    observed_markers: set[str] = set()
    for idx, raw_line in enumerate(raw_lines):
        for match in _NON_SPACING_INLINE_WAIVER_RE.finditer(raw_line):
            marker = match.group(1)
            tail = match.group(2)
            observed_markers.add(marker)
            allowed_files = allowlists_by_marker.get(marker, frozenset())
            if rel_ui not in allowed_files:
                violations.append(
                    f"{display_path}:{idx + 1}: unallowlisted inline waiver '{marker}' "
                    f"(use semantic tokens or add '{rel_ui}' to "
                    f"{UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH.as_posix()} after review): {raw_line.strip()}"
                )
            if _WAIVER_COLON_RATIONALE_RE.search(tail) is None:
                violations.append(
                    f"{display_path}:{idx + 1}: inline waiver '{marker}' requires a descriptive "
                    f"multi-word rationale after ':' (at least 2 words of >=2 chars): {raw_line.strip()}"
                )
    return violations, observed_markers


_COMPOSE_TEXT_CALL_RE = re.compile(r"\b(BasicText|Text)\s*\(")
_COMPOSE_TEXT_QUALIFIER_RE = re.compile(
    r"(?:^|[^A-Za-z0-9_.])androidx\s*\.\s*compose\s*\.\s*(?:material3|material)\s*\.\s*$"
)
_COMPOSE_BASIC_TEXT_QUALIFIER_RE = re.compile(
    r"(?:^|[^A-Za-z0-9_.])androidx\s*\.\s*compose\s*\.\s*foundation\s*\.\s*text\s*\.\s*$"
)
_DECL_KEYWORD_BEFORE_CALL_RE = re.compile(r"\b(?:fun|class|interface|object)\s+$")
_BOUNDED_MAX_LINES_ARG_RE = re.compile(r"\bmaxLines\s*=\s*([1-9]\d*)(?!\d)")
_ELLIPSIS_OVERFLOW_ARG_RE = re.compile(
    r"\bTextOverflow\s*\.\s*(?:Ellipsis|StartEllipsis|MiddleEllipsis)\b"
)


def _extract_call_args_excluding_braces(masked: str, open_paren_idx: int, close_paren_idx: int) -> str:
    """Return text inside (...) excluding brace-delimited lambda bodies."""
    brace_depth = 0
    out: list[str] = []
    for ch in masked[open_paren_idx + 1 : close_paren_idx]:
        if ch == "{":
            brace_depth += 1
        elif ch == "}":
            if brace_depth > 0:
                brace_depth -= 1
        elif brace_depth == 0:
            out.append(" " if ch == "\n" else ch)
    return "".join(out)


def find_bounded_max_lines_text_without_ellipsis_violations(
    source: str,
    display_path: str,
) -> list[str]:
    """Flag Compose Text/BasicText calls with bounded maxLines >= 1 omitting ellipsis overflow.

    Excludes TextField, OutlinedTextField, BasicTextField, non-Compose receiver calls,
    and function declarations. Preserves wrapper composables that remap TextOverflow.Clip
    to TextOverflow.Ellipsis (such as PipBoyDecorativeGlyph).
    """
    if "maxLines" not in source:
        return []

    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = _get_raw_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []

    for match in _COMPOSE_TEXT_CALL_RE.finditer(masked):
        call_name = match.group(1)
        start = match.start()

        # Skip declarations like `fun Text(...)` or `fun BasicText(...)`.
        prefix = masked[:start]
        if _DECL_KEYWORD_BEFORE_CALL_RE.search(prefix) is not None:
            continue

        # If preceded by '.', allow only Compose text package qualifiers.
        prev = start - 1
        while prev >= 0 and masked[prev].isspace():
            prev -= 1
        if prev >= 0 and masked[prev] == ".":
            qual_re = (
                _COMPOSE_BASIC_TEXT_QUALIFIER_RE
                if call_name == "BasicText"
                else _COMPOSE_TEXT_QUALIFIER_RE
            )
            if qual_re.search(prefix) is None:
                continue

        open_paren_idx = match.end() - 1
        close_paren_idx = _find_matching_delimiter(masked, open_paren_idx, "(", ")")
        if close_paren_idx < 0:
            continue

        top_level_args = _extract_top_level_call_args_from_masked(masked, open_paren_idx)
        max_lines_match = _BOUNDED_MAX_LINES_ARG_RE.search(top_level_args)
        if max_lines_match is None:
            continue

        args_without_braces = _extract_call_args_excluding_braces(
            masked, open_paren_idx, close_paren_idx
        )
        if _ELLIPSIS_OVERFLOW_ARG_RE.search(args_without_braces) is not None:
            continue

        line_idx = _line_index_for_offset(line_starts, start)
        snippet = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{line_idx + 1}: {call_name}(..., maxLines = {max_lines_match.group(1)}) "
            f"omits explicit ellipsis overflow (set overflow = TextOverflow.Ellipsis, "
            f"TextOverflow.StartEllipsis, or TextOverflow.MiddleEllipsis): {snippet}"
        )

    return violations


# --- Single-Pass Repo Orchestrator ---

def _strip_ui_root_prefix(
    ui_key: str,
    ui_roots: Sequence[str | Path] | None = None,
) -> str:
    roots = ui_roots if ui_roots is not None else UI_KOTLIN_REL_PATHS
    for root in roots:
        prefix = (root.as_posix() if isinstance(root, Path) else str(root)).rstrip("/") + "/"
        if ui_key.startswith(prefix):
            return ui_key[len(prefix) :]
    return ui_key


def _resolve_ui_display_path(
    repo_root: Path,
    rel_ui: str,
    ui_display_paths: Mapping[str, str] | None = None,
    ui_roots: Sequence[str | Path] | None = None,
) -> str:
    if ui_display_paths is not None and rel_ui in ui_display_paths:
        return ui_display_paths[rel_ui]
    roots = ui_roots if ui_roots is not None else UI_KOTLIN_REL_PATHS
    stripped = _strip_ui_root_prefix(rel_ui, roots)
    if stripped != rel_ui:
        return rel_ui
    for ui_rel_path in roots:
        rel_path = ui_rel_path if isinstance(ui_rel_path, Path) else Path(ui_rel_path)
        if (repo_root / rel_path / rel_ui).is_file():
            return f"{rel_path.as_posix()}/{rel_ui}"
    return _UI_PREFIX + rel_ui


def check_ui_semantic_token_invariants(
    repo_root: Path,
    ui_sources: Mapping[str, str],
    manifest: UiTokenExemptionManifest,
    *,
    strict_manifest_checks: bool = True,
    ui_display_paths: Mapping[str, str] | None = None,
) -> list[str]:
    """Run all promoted semantic token invariants in a single pass."""
    violations: list[str] = []

    matched_raw_bw: set[str] = set()
    matched_raw_m3: set[str] = set()
    matched_unshaped_modal: set[str] = set()
    matched_raw_modal_surface_container_high: set[str] = set()
    matched_brutalist_wireframe_exempt: set[str] = set()
    matched_rigid_adaptive_row_exempt: set[str] = set()
    seen_rel_ui: set[str] = set()
    matched_raw_dropdown: set[str] = set()
    matched_raw_snackbar: set[str] = set()
    matched_circle_shape: set[str] = set()
    active_container_alpha_exemptions: set[str] = set()
    observed_non_spacing_waivers: dict[str, set[str]] = {}
    non_spacing_allowlists_by_marker: dict[str, frozenset[str]] = {
        **manifest.non_spacing_inline_exemption_allowlists,
        "guardrail-allow-container-alpha": manifest.verified_container_alpha_exemption_files,
    }

    for ui_key, source in ui_sources.items():
        display = _resolve_ui_display_path(
            repo_root,
            ui_key,
            ui_display_paths,
            ui_roots=manifest.ui_kotlin_source_roots,
        )
        rel_ui = _strip_ui_root_prefix(ui_key, manifest.ui_kotlin_source_roots)
        seen_rel_ui.add(rel_ui)

        # 1. Raw Color.White / Color.Black / Color(0x...)
        if rel_ui in manifest.raw_black_white_exempt_files:
            if find_hardcoded_color_violations(source, display):
                matched_raw_bw.add(rel_ui)
        else:
            violations.extend(find_hardcoded_color_violations(source, display))

        # 2. Unconditional RoundedCornerShape(<literal>.dp) across all viewer/ui/
        violations.extend(find_unconditional_rounded_corner_shape_dp_violations(source, display))

        # 3. ThemedButton overriding look.buttonShape with MaterialTheme.shapes.small
        #    and ThemedButton/ThemedSurface overriding pack shapes with CircleShape
        violations.extend(find_themed_button_material_small_shape_violations(source, display))
        violations.extend(find_themed_button_or_surface_circle_shape_violations(source, display))

        # 4. cornerLarge.coerceAtLeast and RoundedCornerShape percent literals/params
        violations.extend(find_corner_large_clamp_and_percent_shape_violations(source, display))

        # 5. ModalBottomSheet / AlertDialog omitting shape
        if rel_ui in manifest.unshaped_modal_exempt_files:
            if find_unshaped_modal_violations(source, display):
                matched_unshaped_modal.add(rel_ui)
        else:
            violations.extend(find_unshaped_modal_violations(source, display))

        # 5b. Raw ChromeProfile.BRUTALIST wireframe gating outside allowlisted chrome-identity files
        if rel_ui in manifest.brutalist_wireframe_chrome_identity_exempt_files:
            if find_raw_brutalist_wireframe_gating_violations(source, display):
                matched_brutalist_wireframe_exempt.add(rel_ui)
        else:
            violations.extend(find_raw_brutalist_wireframe_gating_violations(source, display))

        # 5c. Rigid unwrapped Row containers with side-by-side form inputs or weighted chip pairs
        if rel_ui in manifest.rigid_adaptive_row_exempt_files:
            if find_rigid_adaptive_row_violations(source, display):
                matched_rigid_adaptive_row_exempt.add(rel_ui)
        else:
            violations.extend(find_rigid_adaptive_row_violations(source, display))

        # 6 & 7. CircleShape inside shared badge/audio mute and icon button wrappers
        if rel_ui == "components/AccessibleToggleAndMenuControls.kt":
            violations.extend(
                find_function_circle_shape_violations(
                    source,
                    display,
                    ("fun MasterAudioMuteButton(",),
                    require_functions=strict_manifest_checks,
                )
            )
        if rel_ui == "components/AccessibleEntityStatusControls.kt":
            violations.extend(
                find_function_circle_shape_violations(
                    source,
                    display,
                    ("fun ThemedStatusBadge(",),
                    require_functions=strict_manifest_checks,
                )
            )
        if rel_ui == "components/ThemedControls.kt":
            violations.extend(
                find_function_circle_shape_violations(
                    source,
                    display,
                    ("fun ThemedIconButton(", "fun ThemedFilledTonalIconButton("),
                    require_functions=strict_manifest_checks,
                )
            )

        # 7b. Repo-wide CircleShape guard outside verified exempt files
        if rel_ui in manifest.circle_shape_exempt_files:
            if find_unexempted_circle_shape_violations(source, display):
                matched_circle_shape.add(rel_ui)
        else:
            violations.extend(find_unexempted_circle_shape_violations(source, display))

        # 8. Raw Material 3 controls (all 55) outside shared wrappers
        if rel_ui in manifest.raw_material3_control_exempt_files:
            if find_raw_material3_control_violations(source, display):
                matched_raw_m3.add(rel_ui)
        else:
            violations.extend(find_raw_material3_control_violations(source, display))

        # 9. Hardcoded RoundedCornerShape( in docked sheet hosts / canonical shells
        if rel_ui in manifest.docked_sheet_and_canonical_shell_files:
            violations.extend(
                find_docked_sheet_or_canonical_shell_rounded_corner_shape_violations(source, display)
            )

        # 10. Raw DropdownMenu / ExposedDropdownMenu outside wrappers
        if rel_ui in manifest.raw_dropdown_menu_exempt_files:
            if find_raw_dropdown_menu_violations(source, display):
                matched_raw_dropdown.add(rel_ui)
        else:
            violations.extend(find_raw_dropdown_menu_violations(source, display))

        # 11. Raw safe-area inset calls & redundant insets inside ThemedBottomSheet
        violations.extend(
            find_raw_safe_area_inset_and_redundant_sheet_inset_violations(
                source, display, rel_ui=rel_ui
            )
        )

        # 11b. Raw .background(...surfaceContainerHigh) inside ThemedBottomSheet / ThemedDialog subtrees
        if rel_ui in manifest.raw_modal_surface_container_high_allowlist:
            if find_raw_modal_surface_container_high_violations(source, display, rel_ui=rel_ui):
                matched_raw_modal_surface_container_high.add(rel_ui)
        else:
            violations.extend(
                find_raw_modal_surface_container_high_violations(source, display, rel_ui=rel_ui)
            )

        # 12. Mid-alpha container fills
        allow_inline_alpha = rel_ui in manifest.verified_container_alpha_exemption_files
        violations.extend(
            find_mid_alpha_container_fill_violations(
                source, display, allow_inline_exemption=allow_inline_alpha
            )
        )
        if allow_inline_alpha and find_mid_alpha_container_fill_violations(
            source, display, allow_inline_exemption=False
        ):
            active_container_alpha_exemptions.add(rel_ui)

        # 13. Sub-floor HUD surface fills
        sub_floor_hits = find_sub_floor_hud_surface_fill_violations(source, display)
        # Listed files are exempt regardless of count (no ceiling).
        if rel_ui not in manifest.decorative_or_glass_gated_surface_fill_counts:
            violations.extend(sub_floor_hits)

        # 14. Live HUD overlay and Wear UI steady-state Modifier.alpha
        if is_live_hud_overlay_file(rel_ui) or display.startswith("wear/"):
            violations.extend(find_live_hud_container_alpha_violations(source, display))

        # 15. Raw SnackbarHost outside UndoSnackbar
        if rel_ui in manifest.raw_snackbar_host_exempt_files:
            if find_raw_snackbar_host_violations(source, display):
                matched_raw_snackbar.add(rel_ui)
        else:
            violations.extend(find_raw_snackbar_host_violations(source, display))

        # 16, 17, 18. Raw Surface(, BorderStroke(, Modifier.border( outside coreChromeWrapperFiles
        violations.extend(
            find_raw_surface_violations(
                source, display, wrapper_files=manifest.core_chrome_wrapper_files, rel_ui=rel_ui
            )
        )
        violations.extend(
            find_raw_border_stroke_violations(
                source, display, wrapper_files=manifest.core_chrome_wrapper_files, rel_ui=rel_ui
            )
        )
        violations.extend(
            find_raw_modifier_border_violations(
                source, display, wrapper_files=manifest.core_chrome_wrapper_files, rel_ui=rel_ui
            )
        )
        violations.extend(
            find_skin_control_hardcoded_border_width_violations(
                source, display, rel_ui=rel_ui
            )
        )

        # 19 & 20. Non-zero shadowElevation / tonalElevation literals
        violations.extend(find_non_zero_shadow_elevation_literal_violations(source, display))
        violations.extend(find_non_zero_tonal_elevation_literal_violations(source, display))

        # 21. Raw HorizontalDivider / VerticalDivider outside coreDividerWrapperFiles
        violations.extend(
            find_raw_divider_violations(
                source, display, wrapper_files=manifest.core_divider_wrapper_files, rel_ui=rel_ui
            )
        )

        # 22, 23, 24. Density token adoption, literal Arrangement.spacedBy, zero contentPadding
        violations.extend(find_density_adoption_violations(source, display))
        violations.extend(find_literal_spaced_by_violations(source, display))
        violations.extend(find_zero_content_padding_violations(source, display))

        # 25, 26, 27. FontFamily.Monospace, hardcoded .sp fontSize, non-zero literal elevation assignments
        violations.extend(find_hardcoded_monospace_violations(source, display))
        violations.extend(find_hardcoded_font_size_violations(source, display))
        violations.extend(
            find_non_zero_literal_elevation_assignment_violations(source, display, rel_ui=rel_ui)
        )

        # 27b. Bounded maxLines Text/BasicText calls omitting explicit ellipsis overflow (zero allowlist)
        violations.extend(find_bounded_max_lines_text_without_ellipsis_violations(source, display))

        # 28-33. LCARS branch and unscaled token checks in UI files (including components/LcarsPrimitives.kt)
        violations.extend(find_unscaled_lcars_chrome_tokens_violations(source, display))
        if rel_ui != "components/LcarsPrimitives.kt":
            dedicated_lcars_module = is_dedicated_lcars_ui_file(rel_ui)
            lcars_branch_lines = (
                collect_non_comment_lines(source)
                if dedicated_lcars_module
                else collect_lcars_branch_lines(source, _LCARS_CONTEXT_HEADER_RE)
            )
            if lcars_branch_lines:
                lcars_line_numbers = {line_no for line_no, _, _ in lcars_branch_lines}
                for line_no, raw_line, mline in lcars_branch_lines:
                    trimmed = raw_line.strip()
                    if _INLINE_LCARS_ELBOW_CANVAS_RE.search(mline) is not None:
                        violations.append(
                            f"{display}:{line_no}: inline LCARS Canvas elbow path outside LcarsPrimitives.kt: {trimmed}"
                        )
                    if (
                        _HARDCODED_LCARS_GEOMETRY_DP_RE.search(mline) is not None
                        or (
                            dedicated_lcars_module
                            and _HARDCODED_DEDICATED_LCARS_GEOMETRY_DP_RE.search(mline) is not None
                        )
                    ):
                        violations.append(
                            f"{display}:{line_no}: hardcoded LCARS geometry dp literal outside LcarsPrimitives.kt: {trimmed}"
                        )
                    if _HARDCODED_LCARS_LETTER_SPACING_SP_RE.search(mline) is not None:
                        violations.append(
                            f"{display}:{line_no}: hardcoded LCARS letterSpacing .sp literal: {trimmed}"
                        )
                for start_line, raw_line, args_text in extract_rounded_corner_shape_calls(source):
                    if start_line not in lcars_line_numbers:
                        continue
                    trimmed = raw_line.strip()
                    if _PILL_999_DP_ARG_RE.search(args_text) is not None:
                        violations.append(
                            f"{display}:{start_line}: literal RoundedCornerShape(999.dp) in LCARS branch "
                            f"(use LcarsPrimitives / LcarsChromeTokens): {trimmed}"
                        )
                    violations.append(
                        f"{display}:{start_line}: inline RoundedCornerShape(...) in LCARS branch outside LcarsPrimitives.kt: {trimmed}"
                    )
                violations.extend(find_excessive_font_weight_violations(lcars_branch_lines, display))
            violations.extend(
                find_lcars_branch_violations(
                    source,
                    display,
                    _HARDCODED_LCARS_ELBOW_PADDING_RE,
                    message="hardcoded LCARS floater elbow padding dp literal outside LcarsPrimitives.kt",
                    context_header_re=_LCARS_FLOATER_ELBOW_CONTEXT_HEADER_RE,
                )
            )
            if dedicated_lcars_module:
                violations.extend(find_lcars_isolation_import_violations(source, display))
        else:
            # LcarsPrimitives.kt checks: hardcoded geometry .dp / *_DP, letterSpacing, FontWeight > 700, import isolation
            primitives_code_lines = collect_non_comment_lines(source)
            for line_no, raw_line, mline in primitives_code_lines:
                trimmed = raw_line.strip()
                if (
                    _HARDCODED_LCARS_GEOMETRY_DP_RE.search(mline) is not None
                    or _HARDCODED_DEDICATED_LCARS_GEOMETRY_DP_RE.search(mline) is not None
                ):
                    violations.append(
                        f"{display}:{line_no}: hardcoded LCARS geometry dp literal in LcarsPrimitives.kt: {trimmed}"
                    )
                if _HARDCODED_LCARS_LETTER_SPACING_SP_RE.search(mline) is not None:
                    violations.append(
                        f"{display}:{line_no}: hardcoded LCARS letterSpacing .sp literal: {trimmed}"
                    )
            raw_lines = source.splitlines()
            masked_lines = mask_kotlin_strings_and_comments_fast(source).splitlines()
            numbered = [
                (idx + 1, raw_lines[idx], masked_lines[idx])
                for idx in range(min(len(raw_lines), len(masked_lines)))
            ]
            violations.extend(find_excessive_font_weight_violations(numbered, display))
            violations.extend(find_lcars_isolation_import_violations(source, display))

        # ShellChromePrimitives.kt, ShellChromePrimitivesCore.kt, and extracted shell-chrome files import isolation
        if rel_ui in {
            "ShellBookBottomDockChrome.kt",
            "ShellChromePrimitives.kt",
            "ShellChromePrimitivesCore.kt",
            "ShellCyberpunkTelemetry.kt",
            "ShellHeaderFrames.kt",
            "ShellMetroCompactChrome.kt",
            "ShellNavigationRails.kt",
            "ShellTabLabelsAndBadges.kt",
        }:
            violations.extend(
                find_lcars_isolation_import_violations(
                    source,
                    display,
                    allowed_core_imports=manifest.shell_chrome_allowed_core_imports,
                )
            )

        # Desktop chrome adaptive heights
        if rel_ui in manifest.desktop_chrome_adaptive_height_files:
            violations.extend(find_fixed_height_modifier_violations(source, display))

        # Fixed square .size(...) wrapping Text(...)
        violations.extend(find_fixed_size_text_container_violations(source, display))

        # Raw .fontScale reads
        violations.extend(
            find_raw_font_scale_violations(
                source, display, allowed_files=manifest.raw_font_scale_allowed_files, rel_ui=rel_ui
            )
        )

        # Non-exhaustive NavChrome when switches
        violations.extend(find_non_exhaustive_nav_chrome_when_violations(source, display))

        # Viewport overlays
        if rel_ui in manifest.viewport_overlay_guarded_files or rel_ui == manifest.viewport_overlay_tokens_file:
            violations.extend(
                find_viewport_overlay_violations(
                    source,
                    display,
                    rel_ui=rel_ui,
                    guarded_overlays=manifest.viewport_overlay_guarded_files,
                )
            )

        # Low-alpha interactive borders (outlineVariant & 7 semantic tokens)
        violations.extend(find_low_alpha_outline_variant_border_violations(source, display))
        violations.extend(find_low_alpha_semantic_border_violations(source, display))

        # Unguarded sub-opaque Brutalist UI washes on containerColor, borderColor, borderStroke,
        # .themedBorder, .background, and bubbleBorder across all manifest ui_kotlin_source_roots
        if (
            rel_ui not in manifest.core_chrome_wrapper_files
            and rel_ui not in _BRUTALIST_UI_WASH_CLASSIC_SHELL_FILES
        ):
            canvas_exemption = manifest.brutalist_ui_wash_exempt_canvas_overlays.get(rel_ui)
            exempt_ranges = (
                _resolve_brutalist_wash_exempt_line_ranges(source, canvas_exemption)
                if canvas_exemption is not None
                else ()
            )
            violations.extend(
                find_unguarded_brutalist_ui_wash_violations(
                    source,
                    display,
                    exempt_line_ranges=exempt_ranges,
                )
            )

        # Pip-Boy unclamped low-alpha primary strokes
        is_dedicated_pipboy = rel_ui.rsplit("/", 1)[-1].startswith("PipBoy")
        if is_dedicated_pipboy or rel_ui in manifest.pip_boy_audited_shared_files:
            violations.extend(find_unclamped_pipboy_low_alpha_strokes(source, display, rel_ui=rel_ui))

        # WardrobeHygieneDrawer root PANEL ThemedSurface overrides
        if rel_ui == "WardrobeHygieneDrawer.kt":
            violations.extend(
                find_root_panel_surface_override_violations(
                    source, display, require_panel_role=strict_manifest_checks
                )
            )

        # ThemedButton low-alpha on*Container text overrides
        violations.extend(find_themed_button_on_container_low_alpha_text_violations(source, display))

        # Unweighted heightIn(max = ...) scrollable container before trailing siblings in non-scrollable modals
        violations.extend(
            find_unweighted_max_height_scrollable_in_non_scrollable_modal_violations(source, display)
        )
        violations.extend(
            find_trailing_inline_action_row_in_non_scrollable_modal_violations(source, display)
        )

        # Fixed .chunked(2) grid
        violations.extend(find_fixed_chunked_two_grid_violations(source, display))

        # Promoted zero-allowlist checks: direct DISABLED_ALPHA, raw bevel3DFrame, and non-spacing waiver allowlists
        violations.extend(
            find_direct_disabled_alpha_violations(source, display, rel_ui=rel_ui)
        )
        violations.extend(
            find_unexempted_raw_bevel3d_frame_violations(
                source,
                display,
                rel_ui=rel_ui,
                guarded_files=manifest.win95_chrome_bevel_guarded_files,
            )
        )
        waiver_violations, seen_markers = find_non_spacing_inline_exemption_marker_violations(
            source,
            display,
            rel_ui=rel_ui,
            allowlists_by_marker=non_spacing_allowlists_by_marker,
        )
        violations.extend(waiver_violations)
        for marker in seen_markers:
            observed_non_spacing_waivers.setdefault(marker, set()).add(rel_ui)

        # Promoted zero-allowlist checks: literal CornerRadius(<n>.dp.toPx()), fixed .width(>=100.dp),
        # ad-hoc maxWidth/maxHeight breakpoints, fixed .height(>=40.dp) containers, un-gated
        # multi-button Rows, and raw LocalWindowInfo.current.containerSize dp breakpoints
        violations.extend(find_literal_corner_radius_violations(source, display))
        violations.extend(find_fixed_width_container_violations(source, display))
        violations.extend(find_ad_hoc_max_width_breakpoint_violations(source, display, rel_ui=rel_ui))
        violations.extend(find_ad_hoc_max_height_breakpoint_violations(source, display, rel_ui=rel_ui))
        violations.extend(find_fixed_height_container_violations(source, display))
        hr_row_hits, legacy_row_hits = find_ungated_multi_button_row_violations(
            source, display, rel_ui=rel_ui
        )
        violations.extend(hr_row_hits)
        violations.extend(legacy_row_hits)
        violations.extend(
            find_raw_window_container_size_breakpoint_violations(
                source,
                display,
                rel_ui=rel_ui,
                exempt_files=manifest.window_container_size_breakpoint_exempt_files,
            )
        )

        # Strict zero-allowlist checks: spacing, drawRoundRect, inline overrides
        violations.extend(find_literal_padding_violations(source, display))
        violations.extend(find_literal_content_padding_violations(source, display))
        violations.extend(find_literal_spacer_violations(source, display))
        violations.extend(find_unguarded_draw_round_rect_violations(source, display))
        violations.extend(find_inline_spacing_override_markers(source, display))

        # Zero-exemption layout-pack shape, outlineVariant border, and .clip(MaterialTheme.shapes.*) bans
        violations.extend(find_themed_surface_material_shapes_violations(source, display))
        violations.extend(find_themed_surface_outline_variant_border_violations(source, display))
        violations.extend(find_clip_material_shapes_violations(source, display))

        # Interactive state guardrails: zero raw click modifiers on SafeListItem,
        # zero missing themedInteractiveState in audited shared component wrappers,
        # and ratcheted legacy raw clickable ThemedSurface / ThemedCard allowlist.
        violations.extend(find_raw_clickable_safe_list_item_violations(source, display))
        violations.extend(
            find_shared_component_missing_themed_interactive_state_violations(
                source, display, rel_ui=rel_ui
            )
        )
        violations.extend(
            find_raw_clickable_themed_surface_or_card_violations(source, display)
        )

        # Multi-module motion token guardrail: AnimatedVisibility, animate*AsState,
        # rememberInfiniteTransition, and SkinSwitchControl toggleSlideSpec compliance.
        violations.extend(find_motion_token_bypass_violations(source, display, rel_ui=rel_ui))

        # Zero-count-ceiling structural guardrail: no hardcoded ColorContrast.WCAG_AA_TEXT /
        # ColorContrast.WCAG_AA_CHROME literals passed to contrast resolvers or ratio checks.
        violations.extend(find_hardcoded_aa_contrast_floor_violations(source, display))

        # Zero-count-ceiling structural guardrail: @Composable functions and their default
        # parameters must use rememberThemedControlStateTokens(...) instead of calling
        # ThemedControlStateTokens.resolve(...) directly.
        violations.extend(
            find_direct_control_state_tokens_resolve_in_composable_violations(source, display)
        )

        # Multi-module per-modifier-chain unthemed audio-interactive guardrail:
        # every .audioClickable/.audioSelectable/.audioToggleable chain must pair
        # .themedInteractiveState (or use .themedAudio*).
        violations.extend(find_unthemed_audio_interactive_violations(source, display))

    # --- Widgets directory: raw Color.White / Color.Black / Color(0x...) & PresenceGlanceWidget density ---
    widgets_dir = repo_root / WIDGETS_KOTLIN_REL_PATH
    if widgets_dir.is_dir():
        for kt_file in sorted(widgets_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_widget = kt_file.relative_to(widgets_dir).as_posix()
            display = _WIDGETS_PREFIX + rel_widget
            widget_source = kt_file.read_text(encoding="utf-8")
            violations.extend(find_hardcoded_color_violations(widget_source, display))
            if rel_widget == "PresenceGlanceWidget.kt":
                violations.extend(find_literal_padding_violations(widget_source, display))
                violations.extend(find_literal_content_padding_violations(widget_source, display))
                violations.extend(find_literal_spacer_violations(widget_source, display))
                violations.extend(find_inline_spacing_override_markers(widget_source, display))

    # --- Theme directories: LookResolver, LCARS branch checks, FontWeight > 700, isolation, NavChrome when ---
    for theme_rel_path in THEME_KOTLIN_REL_PATHS:
        theme_dir = repo_root / theme_rel_path
        theme_prefix = theme_rel_path.as_posix() + "/"
        if not theme_dir.is_dir():
            continue
        look_token_models_source: str | None = None
        look_lcars_resolver_source: str | None = None
        look_lcars_resolver_display: str | None = None
        for kt_file in sorted(theme_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_theme = kt_file.relative_to(theme_dir).as_posix()
            display = theme_prefix + rel_theme
            source = kt_file.read_text(encoding="utf-8")
            if rel_theme == "LookTokenModels.kt":
                look_token_models_source = source
            elif rel_theme == "LookLcarsTokenResolver.kt":
                look_lcars_resolver_source = source
                look_lcars_resolver_display = display
            raw_lines = source.splitlines()
            masked_lines = mask_kotlin_strings_and_comments_fast(source).splitlines()

            theme_file_name = rel_theme.rsplit("/", 1)[-1]
            if theme_file_name.startswith("Look") and theme_file_name.endswith(".kt"):
                violations.extend(find_look_resolver_raw_color_black_violations(source, display))

            if (
                rel_theme not in manifest.canonical_theme_registry_files
                and not rel_theme.startswith("palettes/GeneratedCanonicalPalettes")
                and not rel_theme.startswith("layouts/GeneratedCanonicalLayoutPacks")
            ):
                if rel_theme != "LookTokenModels.kt":
                    unscaled_exempt_lines = (
                        _lcars_tokens_for_function_lines(source)
                        if rel_theme in ("LookResolver.kt", "LookLcarsTokenResolver.kt")
                        else frozenset()
                    )
                    violations.extend(
                        find_unscaled_lcars_chrome_tokens_violations(
                            source, display, exempt_lines=unscaled_exempt_lines
                        )
                    )
                    for line_no, raw_line, mline in collect_non_comment_lines(source):
                        if _VIEWER_THEME_LCARS_CONST_DP_RE.search(mline) is not None:
                            violations.append(
                                f"{display}:{line_no}: hardcoded file-level LCARS geometry constant "
                                f"in viewer-theme (move into LcarsChromeTokens): {raw_line.strip()}"
                            )
                lcars_branch_lines = collect_lcars_branch_lines(source, _LCARS_CONTEXT_HEADER_RE)
                lcars_line_numbers = {line_no for line_no, _, _ in lcars_branch_lines}
                exempt_shape_lines = (
                    _lcars_chrome_tokens_declaration_lines(source)
                    if rel_theme == "LookTokenModels.kt"
                    else frozenset()
                )
                for line_no, raw_line, mline in lcars_branch_lines:
                    trimmed = raw_line.strip()
                    if _INLINE_LCARS_ELBOW_CANVAS_RE.search(mline) is not None:
                        violations.append(
                            f"{display}:{line_no}: inline LCARS Canvas elbow path outside LcarsPrimitives.kt: {trimmed}"
                        )
                    if _HARDCODED_LCARS_GEOMETRY_DP_RE.search(mline) is not None:
                        violations.append(
                            f"{display}:{line_no}: hardcoded LCARS geometry dp literal outside LcarsPrimitives.kt: {trimmed}"
                        )
                    if _HARDCODED_LCARS_LETTER_SPACING_SP_RE.search(mline) is not None:
                        violations.append(
                            f"{display}:{line_no}: hardcoded LCARS letterSpacing .sp literal: {trimmed}"
                        )
                if lcars_line_numbers:
                    for start_line, raw_line, args_text in extract_rounded_corner_shape_calls(source):
                        if start_line not in lcars_line_numbers or start_line in exempt_shape_lines:
                            continue
                        trimmed = raw_line.strip()
                        if _PILL_999_DP_ARG_RE.search(args_text) is not None:
                            violations.append(
                                f"{display}:{start_line}: literal RoundedCornerShape(999.dp) in LCARS branch: {trimmed}"
                            )
                        if _NON_ZERO_DP_LITERAL_RE.search(args_text) is not None:
                            violations.append(
                                f"{display}:{start_line}: inline literal RoundedCornerShape(...) in LCARS branch: {trimmed}"
                            )
                violations.extend(
                    find_lcars_branch_violations(
                        source,
                        display,
                        _HARDCODED_LCARS_ELBOW_PADDING_RE,
                        message="hardcoded LCARS floater elbow padding dp literal outside LcarsPrimitives.kt",
                        context_header_re=_LCARS_FLOATER_ELBOW_CONTEXT_HEADER_RE,
                    )
                )

            numbered = [
                (idx + 1, raw_lines[idx], masked_lines[idx])
                for idx in range(min(len(raw_lines), len(masked_lines)))
            ]
            violations.extend(find_excessive_font_weight_violations(numbered, display))

            allowed_world = (
                manifest.motion_tokens_allowed_world_imports
                if rel_theme == "MotionTokens.kt"
                else frozenset()
            )
            violations.extend(
                find_lcars_isolation_import_violations(
                    source, display, allowed_world_imports=allowed_world
                )
            )
            violations.extend(find_non_exhaustive_nav_chrome_when_violations(source, display))
            violations.extend(find_hardcoded_aa_contrast_floor_violations(source, display))

        if (
            look_token_models_source is not None
            and look_lcars_resolver_source is not None
            and look_lcars_resolver_display is not None
        ):
            violations.extend(
                find_lcars_resolver_dp_scaling_coverage_violations(
                    look_token_models_source,
                    look_lcars_resolver_source,
                    look_lcars_resolver_display,
                )
            )

    # --- Non-UI modules: zero LCARS references (except explicit UI contract descriptor files) ---
    matched_non_ui_lcars_contracts: set[str] = set()
    for mod_rel in NON_UI_MODULE_MAIN_KOTLIN_REL_PATHS:
        mod_dir = repo_root / mod_rel
        if not mod_dir.is_dir():
            continue
        for kt_file in sorted(mod_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_repo = kt_file.relative_to(repo_root).as_posix()
            lcars_hits = find_module_lcars_reference_violations(
                kt_file.read_text(encoding="utf-8"), rel_repo
            )
            if rel_repo in manifest.non_ui_module_lcars_contract_files:
                if lcars_hits:
                    matched_non_ui_lcars_contracts.add(rel_repo)
                continue
            violations.extend(lcars_hits)

    # --- Wear OS module: synced theme, zero raw colors, zero inline dp literals ---
    wear_dir = repo_root / "wear/src/main/kotlin"
    if wear_dir.is_dir():
        for kt_file in sorted(wear_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_repo = kt_file.relative_to(repo_root).as_posix()
            violations.extend(
                find_wear_semantic_token_violations(kt_file.read_text(encoding="utf-8"), rel_repo)
            )

    # --- Stale exemption & required-file checks (when manifest is active on real repo) ---
    if strict_manifest_checks:
        for rel in sorted(manifest.raw_black_white_exempt_files - matched_raw_bw):
            violations.append(
                f"{_UI_PREFIX}{rel}:1: stale raw_black_white_exempt_files entry (0 remaining raw color literals; remove exemption)"
            )
        for rel in sorted(manifest.raw_material3_control_exempt_files - matched_raw_m3):
            stale_display = _resolve_ui_display_path(
                repo_root,
                rel,
                ui_display_paths,
                ui_roots=manifest.ui_kotlin_source_roots,
            )
            violations.append(
                f"{stale_display}:1: stale raw_material3_control_exempt_files entry (0 remaining raw Material 3 control calls; remove exemption)"
            )
        for rel in sorted(manifest.unshaped_modal_exempt_files - matched_unshaped_modal):
            stale_display = _resolve_ui_display_path(
                repo_root,
                rel,
                ui_display_paths,
                ui_roots=manifest.ui_kotlin_source_roots,
            )
            violations.append(
                f"{stale_display}:1: stale unshaped_modal_exempt_files entry (0 remaining unshaped modal calls; remove exemption)"
            )
        for rel in sorted(manifest.raw_modal_surface_container_high_allowlist):
            if rel not in seen_rel_ui:
                violations.append(
                    f"{_UI_PREFIX}{rel}:1: stale raw_modal_surface_container_high_allowlist entry (file not found)"
                )
            elif rel not in matched_raw_modal_surface_container_high:
                stale_display = _resolve_ui_display_path(
                    repo_root,
                    rel,
                    ui_display_paths,
                    ui_roots=manifest.ui_kotlin_source_roots,
                )
                violations.append(
                    f"{stale_display}:1: stale raw_modal_surface_container_high_allowlist entry "
                    f"(0 remaining raw .background(...surfaceContainerHigh) calls inside modal subtrees; remove exemption)"
                )
        for rel in sorted(
            manifest.brutalist_wireframe_chrome_identity_exempt_files
            - matched_brutalist_wireframe_exempt
        ):
            stale_display = _resolve_ui_display_path(
                repo_root,
                rel,
                ui_display_paths,
                ui_roots=manifest.ui_kotlin_source_roots,
            )
            violations.append(
                f"{stale_display}:1: stale brutalist_wireframe_chrome_identity_exempt_files entry (0 remaining raw ChromeProfile.BRUTALIST wireframe gating checks; remove exemption)"
            )
        for rel in sorted(
            manifest.rigid_adaptive_row_exempt_files - matched_rigid_adaptive_row_exempt
        ):
            stale_display = _resolve_ui_display_path(
                repo_root,
                rel,
                ui_display_paths,
                ui_roots=manifest.ui_kotlin_source_roots,
            )
            violations.append(
                f"{stale_display}:1: stale rigid_adaptive_row_exempt_files entry (0 remaining rigid Row form/chip layouts; remove exemption)"
            )
        for rel in sorted(manifest.raw_dropdown_menu_exempt_files - matched_raw_dropdown):
            violations.append(
                f"{_UI_PREFIX}{rel}:1: stale raw_dropdown_menu_exempt_files entry (0 remaining raw DropdownMenu calls; remove exemption)"
            )
        for rel in sorted(manifest.raw_snackbar_host_exempt_files - matched_raw_snackbar):
            violations.append(
                f"{_UI_PREFIX}{rel}:1: stale raw_snackbar_host_exempt_files entry (0 remaining raw SnackbarHost calls; remove exemption)"
            )
        for rel in sorted(manifest.circle_shape_exempt_files - matched_circle_shape):
            violations.append(
                f"{_UI_PREFIX}{rel}:1: stale circle_shape_exempt_files entry (0 remaining CircleShape references; remove exemption)"
            )
        for rel in sorted(manifest.verified_container_alpha_exemption_files - active_container_alpha_exemptions):
            stale_display = _resolve_ui_display_path(
                repo_root,
                rel,
                ui_display_paths,
                ui_roots=manifest.ui_kotlin_source_roots,
            )
            violations.append(
                f"{stale_display}:1: stale verified_container_alpha_exemption_files entry (remove to lock in progress)"
            )
        for marker, allowlisted_files in sorted(manifest.non_spacing_inline_exemption_allowlists.items()):
            observed_files = observed_non_spacing_waivers.get(marker, set())
            for rel in sorted(allowlisted_files - observed_files):
                stale_display = _resolve_ui_display_path(
                    repo_root,
                    rel,
                    ui_display_paths,
                    ui_roots=manifest.ui_kotlin_source_roots,
                )
                violations.append(
                    f"{stale_display}:1: stale non_spacing_inline_exemption_allowlists['{marker}'] entry "
                    f"(0 remaining '{marker}' occurrences; remove to lock in progress)"
                )
        for rel in sorted(manifest.non_ui_module_lcars_contract_files - matched_non_ui_lcars_contracts):
            violations.append(
                f"{rel}:1: stale non_ui_module_lcars_contract_files entry (0 remaining LCARS references; remove exemption)"
            )
        for rel in sorted(manifest.core_chrome_wrapper_files):
            if rel not in ui_sources:
                violations.append(
                    f"{_UI_PREFIX}{rel}:1: stale core_chrome_wrapper_files entry (file not found)"
                )
        for rel in sorted(manifest.core_divider_wrapper_files):
            if rel not in ui_sources:
                violations.append(
                    f"{_UI_PREFIX}{rel}:1: stale core_divider_wrapper_files entry (file not found)"
                )
        for rel, exemption in sorted(manifest.brutalist_ui_wash_exempt_canvas_overlays.items()):
            exempt_source = ui_sources.get(rel)
            if exempt_source is None:
                violations.append(
                    f"{_UI_PREFIX}{rel}:1: stale brutalist_ui_wash_exempt_canvas_overlays entry (file not found)"
                )
                continue
            total_lines = len(_get_raw_lines(exempt_source))
            for fn_name in exemption.functions:
                fn_ranges = _find_kotlin_function_line_ranges(exempt_source, fn_name)
                if not fn_ranges:
                    violations.append(
                        f"{_UI_PREFIX}{rel}:1: stale brutalist_ui_wash_exempt_canvas_overlays entry "
                        f"(function '{fn_name}' not found; refresh or remove exemption)"
                    )
                elif not _has_sub_opaque_copy_alpha_in_ranges(exempt_source, fn_ranges):
                    violations.append(
                        f"{_UI_PREFIX}{rel}:{fn_ranges[0][0]}: stale brutalist_ui_wash_exempt_canvas_overlays entry "
                        f"(function '{fn_name}' has 0 remaining sub-opaque .copy(alpha = ...) calls; "
                        f"refresh or remove exemption)"
                    )
            for start_line, end_line in exemption.line_ranges:
                if start_line < 1 or end_line > total_lines or start_line > end_line:
                    violations.append(
                        f"{_UI_PREFIX}{rel}:{start_line}: stale brutalist_ui_wash_exempt_canvas_overlays entry "
                        f"(line range L{start_line}-L{end_line} out of bounds for {total_lines}-line file; "
                        f"refresh or remove exemption)"
                    )
                elif not _has_sub_opaque_copy_alpha_in_ranges(exempt_source, ((start_line, end_line),)):
                    violations.append(
                        f"{_UI_PREFIX}{rel}:{start_line}: stale brutalist_ui_wash_exempt_canvas_overlays entry "
                        f"(line range L{start_line}-L{end_line} has 0 remaining sub-opaque .copy(alpha = ...) calls; "
                        f"refresh or remove exemption)"
                    )
        for rel in manifest.desktop_chrome_adaptive_height_files:
            if rel not in ui_sources:
                violations.append(
                    f"{_UI_PREFIX}{rel}:1: missing expected desktop_chrome_adaptive_height_files entry"
                )
        for rel in (*manifest.viewport_overlay_guarded_files, manifest.viewport_overlay_tokens_file):
            if rel not in ui_sources:
                violations.append(
                    f"{_UI_PREFIX}{rel}:1: missing expected viewport overlay file"
                )
        for req_ui in (
            "components/AccessibleToggleAndMenuControls.kt",
            "components/AccessibleEntityStatusControls.kt",
            "components/ThemedControls.kt",
            "components/LcarsPrimitives.kt",
            "ShellChromePrimitives.kt",
            "WardrobeHygieneDrawer.kt",
        ):
            if req_ui not in ui_sources:
                violations.append(f"{_UI_PREFIX}{req_ui}:1: missing expected UI guardrail target file")
        for req_viewer_theme_ui in (
            "ShellChromePrimitivesCore.kt",
            "components/PipBoyRuntimeContrastTokens.kt",
        ):
            if req_viewer_theme_ui not in ui_sources:
                violations.append(
                    f"{_VIEWER_THEME_UI_PREFIX}{req_viewer_theme_ui}:1: missing expected UI guardrail target file"
                )
        if not any((repo_root / p / "LookResolver.kt").is_file() for p in THEME_KOTLIN_REL_PATHS):
            violations.append(f"{_VIEWER_THEME_PREFIX}LookResolver.kt:1: missing expected LookResolver.kt")

    return violations


_WEAR_RAW_COLOR_RE = re.compile(
    r"\bColor\s*\(\s*0x[0-9A-Fa-f]{6,8}"
    r"|\bColor\.(?:Black|White|Red|Green|Blue|Yellow|Gray|Cyan|Magenta|DarkGray|LightGray)\b"
    r"|\b0xFF[0-9A-Fa-f]{6}\b"
)
_WEAR_BARE_MATERIAL_THEME_RE = re.compile(r"\bMaterialTheme\s*\{")
_WEAR_MATERIAL_SCOPE_START_RE = re.compile(r"\bmaterialScope\s*\(")
_WEAR_DP_LITERAL_RE = re.compile(r"\b\d+(?:\.\d+)?\.dp\b|DimensionBuilders\.dp\s*\(")
_WEAR_GENERATED_TOKEN_FILES = frozenset({"GeneratedWearDesignTokens.kt"})
_WEAR_SPACING_TOKEN_FILES = frozenset({"GeneratedWearDesignTokens.kt", "WearSpacingTokens.kt"})


def _is_wear_generated_token_file(rel_path: str) -> bool:
    normalized = rel_path.replace("\\", "/")
    file_name = Path(normalized).name
    if file_name in _WEAR_GENERATED_TOKEN_FILES:
        return True
    return (
        ("/palettes/" in normalized or normalized.startswith("palettes/"))
        and file_name.startswith("GeneratedWearDesignTokens")
        and file_name.endswith(".kt")
    )


def find_wear_semantic_token_violations(source: str, rel_path: str) -> list[str]:
    """Validate that `:wear` Kotlin sources use synced Wear tokens instead of raw literals."""
    file_name = Path(rel_path).name
    if _is_wear_generated_token_file(rel_path):
        return []

    violations: list[str] = []
    masked = mask_kotlin_strings_and_comments_fast(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()

    for idx in range(min(len(raw_lines), len(masked_lines))):
        line_no = idx + 1
        code = masked_lines[idx]
        raw = raw_lines[idx].strip()
        if not code.strip():
            continue
        if _WEAR_RAW_COLOR_RE.search(code):
            violations.append(
                f"{rel_path}:{line_no}: unexempted raw color literal in :wear "
                f"(use LocalWearStatusColors / WearStatusPalette / GeneratedWearDesignTokens): {raw}"
            )
        if _WEAR_BARE_MATERIAL_THEME_RE.search(code):
            violations.append(
                f"{rel_path}:{line_no}: bare MaterialTheme without colorScheme in :wear "
                f"(use LinkpointWearTheme): {raw}"
            )
        if file_name not in _WEAR_SPACING_TOKEN_FILES and _WEAR_DP_LITERAL_RE.search(code):
            violations.append(
                f"{rel_path}:{line_no}: literal dp/DimensionBuilders.dp in :wear "
                f"(use WearSpacingTokens): {raw}"
            )

    for match in _WEAR_MATERIAL_SCOPE_START_RE.finditer(masked):
        open_idx = match.end() - 1
        depth = 0
        close_idx: int | None = None
        for pos in range(open_idx, len(masked)):
            ch = masked[pos]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    close_idx = pos
                    break
        if close_idx is None:
            continue
        args = masked[open_idx + 1 : close_idx]
        if "defaultColorScheme" not in args and "colorScheme" not in args:
            line_no = masked.count("\n", 0, match.start()) + 1
            violations.append(
                f"{rel_path}:{line_no}: materialScope(...) without defaultColorScheme in :wear "
                f"(pass defaultColorScheme = wearProtoLayoutColorScheme(palette))"
            )

    return violations


_RAW_INTERACTIVE_MODIFIER_RE = re.compile(
    r"\.\s*(?:audioClickable|clickable|audioToggleable|toggleable|audioSelectable|selectable|audioCombinedClickable|combinedClickable)\s*\("
)
_SAFE_LIST_ITEM_CALL_RE = re.compile(r"\bSafeListItem\s*\(")
_THEMED_SURFACE_OR_CARD_CALL_RE = re.compile(r"\b(ThemedSurface|ThemedCard)\s*\(")
_MODIFIER_NAMED_ARG_RE = re.compile(r"^\s*modifier\s*=\s*(.*)$", re.DOTALL)

# Audited shared component wrappers that must wire themedInteractiveState (or clickable ThemedSurface).
SHARED_COMPONENT_THEMED_INTERACTIVE_STATE_FILES = frozenset(
    {
        "components/ThemedHairlineChipTab.kt",
        "components/ThemedSegmentedSubViewBar.kt",
        "components/AccessiblePrecisionSliders.kt",
        "components/AccessibleToggleAndMenuControls.kt",
        "components/ParcelAudioBar.kt",
        "components/ThemedToolChrome.kt",
        "components/TeleportHistoryDropdown.kt",
        "components/QuickReplyToastHost.kt",
        "components/PoseStandControlCard.kt",
    }
)


def _find_matching_paren_masked(masked: str, open_idx: int) -> int:
    depth = 0
    for pos in range(open_idx, len(masked)):
        ch = masked[pos]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return pos
    return -1


def _extract_modifier_arg_from_call(args_masked: str) -> str:
    depth_p = depth_b = depth_s = 0
    start = 0
    parts: list[str] = []
    for idx, ch in enumerate(args_masked):
        if ch == "(":
            depth_p += 1
        elif ch == ")":
            depth_p -= 1
        elif ch == "{":
            depth_b += 1
        elif ch == "}":
            depth_b -= 1
        elif ch == "[":
            depth_s += 1
        elif ch == "]":
            depth_s -= 1
        elif ch == "," and depth_p == 0 and depth_b == 0 and depth_s == 0:
            parts.append(args_masked[start:idx])
            start = idx + 1
    parts.append(args_masked[start:])
    for part in parts:
        match = _MODIFIER_NAMED_ARG_RE.match(part)
        if match is not None:
            return match.group(1)
    return ""


def find_raw_clickable_safe_list_item_violations(source: str, rel_path: str) -> list[str]:
    """Flag SafeListItem(...) calls attaching raw click/toggle/select modifiers without themedInteractiveState."""
    if "SafeListItem" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _SAFE_LIST_ITEM_CALL_RE.finditer(masked):
        close_idx = _find_matching_paren_masked(masked, match.end() - 1)
        if close_idx == -1:
            continue
        modifier_arg = _extract_modifier_arg_from_call(masked[match.end() : close_idx])
        if _RAW_INTERACTIVE_MODIFIER_RE.search(modifier_arg) and "themedInteractiveState" not in modifier_arg:
            line_no = masked.count("\n", 0, match.start()) + 1
            violations.append(
                f"{rel_path}:{line_no}: SafeListItem attaches raw click/toggle/select modifier without "
                f"themedInteractiveState (pass onClick = ... to SafeListItem or wire themedInteractiveState)"
            )
    return violations


def find_raw_clickable_themed_surface_or_card_violations(source: str, rel_path: str) -> list[str]:
    """Flag ThemedSurface/ThemedCard calls attaching raw click/toggle/select modifiers without themedInteractiveState."""
    if "ThemedSurface" not in source and "ThemedCard" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _THEMED_SURFACE_OR_CARD_CALL_RE.finditer(masked):
        close_idx = _find_matching_paren_masked(masked, match.end() - 1)
        if close_idx == -1:
            continue
        modifier_arg = _extract_modifier_arg_from_call(masked[match.end() : close_idx])
        if _RAW_INTERACTIVE_MODIFIER_RE.search(modifier_arg) and "themedInteractiveState" not in modifier_arg:
            line_no = masked.count("\n", 0, match.start()) + 1
            surface_name = match.group(1)
            violations.append(
                f"{rel_path}:{line_no}: {surface_name} attaches raw click/toggle/select modifier without "
                f"themedInteractiveState (use clickable {surface_name}(onClick = ...) or wire themedInteractiveState)"
            )
    return violations


def _has_interactive_themed_surface_call(masked: str) -> bool:
    if "ThemedClickableSurface(" in masked or "ThemedToggleableSurface(" in masked:
        return True
    for match in _THEMED_SURFACE_OR_CARD_CALL_RE.finditer(masked):
        if match.group(1) != "ThemedSurface":
            continue
        close_idx = _find_matching_paren_masked(masked, match.end() - 1)
        if close_idx == -1:
            continue
        args = masked[match.end() : close_idx]
        if (
            _extract_named_arg_from_call(args, "onClick").strip()
            or _extract_named_arg_from_call(args, "onCheckedChange").strip()
        ):
            return True
    return False


def find_shared_component_missing_themed_interactive_state_violations(
    source: str,
    rel_path: str,
    *,
    rel_ui: str,
) -> list[str]:
    """Verify audited shared interactive component wrappers wire themedInteractiveState or interactive ThemedSurface."""
    if rel_ui not in SHARED_COMPONENT_THEMED_INTERACTIVE_STATE_FILES:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if "themedInteractiveState(" not in masked and not _has_interactive_themed_surface_call(masked):
        return [
            f"{rel_path}:1: audited shared interactive component {rel_ui} must wire themedInteractiveState(...) "
            f"or interactive ThemedSurface(...)"
        ]
    return []


_UNTEMED_AUDIO_INTERACTIVE_CALL_RE = re.compile(
    r"\.\s*(audioClickable|audioSelectable|audioToggleable|audioCombinedClickable)\s*(?:\(|\{)"
)
_THEMED_INTERACTIVE_STATE_CALL_RE = re.compile(r"\.\s*themedInteractiveState\s*\(")
_FUN_MODIFIER_AUDIO_DECL_RE = re.compile(r"\bfun\s+(?:<[^>]+>\s+)?Modifier\s*$")
_INTERACTION_SOURCE_ARG_RE = re.compile(r"\binteractionSource\s*=\s*([A-Za-z_][A-Za-z0-9_]*)")
_FIRST_POS_IDENT_RE = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_]*)\s*(?:,|$)")
_AUDIO_ENCLOSING_FUN_HEADER_RE = re.compile(
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?[A-Za-z_][A-Za-z0-9_]*\s*\("
)


def _extract_modifier_chain_span(masked: str, dot_idx: int) -> tuple[int, int]:
    """Return the (start, end) slice of the dotted modifier call chain containing ``dot_idx``."""
    i = dot_idx - 1
    while i >= 0:
        while i >= 0 and masked[i].isspace():
            i -= 1
        if i < 0:
            break
        ch = masked[i]
        if ch in (")", "}", "]"):
            match_open = {")": "(", "}": "{", "]": "["}[ch]
            depth = 1
            i -= 1
            while i >= 0 and depth > 0:
                if masked[i] == ch:
                    depth += 1
                elif masked[i] == match_open:
                    depth -= 1
                i -= 1
            continue
        if ch.isalnum() or ch == "_":
            while i >= 0 and (masked[i].isalnum() or masked[i] == "_"):
                i -= 1
            j = i
            while j >= 0 and masked[j].isspace():
                j -= 1
            if j >= 0 and masked[j] == ".":
                i = j - 1
                continue
            break
        break
    start = i + 1

    n = len(masked)
    j = dot_idx
    while j < n:
        while j < n and masked[j].isspace():
            j += 1
        if j >= n or masked[j] != ".":
            break
        j += 1
        while j < n and masked[j].isspace():
            j += 1
        if j >= n or not (masked[j].isalpha() or masked[j] == "_"):
            break
        while j < n and (masked[j].isalnum() or masked[j] == "_"):
            j += 1
        k = j
        while k < n and masked[k].isspace():
            k += 1
        if k < n and masked[k] == "(":
            end_p = skip_balanced_parens(masked, k)
            if end_p == -1:
                break
            j = end_p
            k = j
            while k < n and masked[k].isspace():
                k += 1
        if k < n and masked[k] == "{":
            end_b = skip_balanced_braces(masked, k)
            if end_b == -1:
                break
            j = end_b
    return start, j


def _find_enclosing_fun_range(masked: str, pos: int) -> tuple[int, int]:
    """Return the (start, end) range of the innermost ``fun`` block enclosing ``pos``."""
    best = (0, len(masked))
    n = len(masked)
    for match in _AUDIO_ENCLOSING_FUN_HEADER_RE.finditer(masked):
        if match.start() > pos:
            break
        end_p = skip_balanced_parens(masked, match.end() - 1)
        if end_p == -1:
            continue
        k = end_p
        while k < n and masked[k] not in "{=":
            k += 1
        if k < n and masked[k] == "{":
            end_b = skip_balanced_braces(masked, k)
            if end_b != -1 and match.start() <= pos < end_b:
                best = (match.start(), end_b)
    return best


def find_unthemed_audio_interactive_violations(source: str, rel_path: str) -> list[str]:
    """Flag per-chain .audioClickable/.audioSelectable/.audioToggleable/.audioCombinedClickable calls lacking .themedInteractiveState."""
    if (
        "audioClickable" not in source
        and "audioSelectable" not in source
        and "audioToggleable" not in source
        and "audioCombinedClickable" not in source
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _UNTEMED_AUDIO_INTERACTIVE_CALL_RE.finditer(masked):
        dot_idx = match.start()
        prefix = masked[max(0, dot_idx - 80) : dot_idx]
        if _FUN_MODIFIER_AUDIO_DECL_RE.search(prefix) is not None:
            continue
        chain_start, chain_end = _extract_modifier_chain_span(masked, dot_idx)
        chain_text = masked[chain_start:chain_end]
        if _THEMED_INTERACTIVE_STATE_CALL_RE.search(chain_text) is not None:
            continue

        # Allow shared wrappers that split Modifier.audio*(interactionSource = src) into a local
        # variable and attach .themedInteractiveState(interactionSource = src) in the same function.
        call_open = match.end() - 1
        src_var: str | None = None
        if masked[call_open] == "(":
            call_close = skip_balanced_parens(masked, call_open)
            if call_close != -1:
                args = masked[call_open + 1 : call_close - 1]
                src_match = _INTERACTION_SOURCE_ARG_RE.search(args)
                if src_match is not None:
                    src_var = src_match.group(1)
        paired_by_src = False
        if src_var is not None:
            fun_start, fun_end = _find_enclosing_fun_range(masked, dot_idx)
            fun_slice = masked[fun_start:fun_end]
            for tm in _THEMED_INTERACTIVE_STATE_CALL_RE.finditer(fun_slice):
                t_open = tm.end() - 1
                t_close = skip_balanced_parens(fun_slice, t_open)
                if t_close == -1:
                    continue
                t_args = fun_slice[t_open + 1 : t_close - 1]
                tsm = _INTERACTION_SOURCE_ARG_RE.search(t_args)
                if tsm is not None and tsm.group(1) == src_var:
                    paired_by_src = True
                    break
                pm = _FIRST_POS_IDENT_RE.match(t_args)
                if pm is not None and pm.group(1) == src_var:
                    paired_by_src = True
                    break
        if paired_by_src:
            continue

        line_no = masked.count("\n", 0, dot_idx) + 1
        modifier_name = match.group(1)
        violations.append(
            f"{rel_path}:{line_no}: .{modifier_name} call without .themedInteractiveState in its "
            f"modifier chain (use .themedAudioClickable / .themedAudioSelectable / "
            f".themedAudioToggleable / .themedAudioCombinedClickable or pair .themedInteractiveState)"
        )
    return violations


_BRUTALIST_UI_WASH_CLASSIC_SHELL_FILES = frozenset(
    {
        "ClassicFrutigerAeroShell.kt",
        "ClassicMacAquaShell.kt",
        "ClassicPspXmbShell.kt",
        "ClassicWin95Shell.kt",
        "ClassicWinampShell.kt",
    }
)
_BRUTALIST_UI_WASH_ALPHA_CONST_DEF_RE = re.compile(
    r"\bval\s+([A-Z][A-Z0-9_]*_ALPHA)\s*(?::\s*Float)?\s*=\s*(0?\.\d+|1(?:\.0+)?|0(?:\.0+)?)[fF]?"
)
_BRUTALIST_UI_WASH_KNOWN_SUB_OPAQUE_ALPHAS = frozenset(
    {
        "MAX_SUBTLE_CONTAINER_TINT_ALPHA",
        "SPATIAL_PIN_BADGE_FILL_ALPHA",
        "COMPLEXITY_BADGE_TINT_ALPHA",
    }
)
_BRUTALIST_UI_WASH_COPY_ALPHA_RE = re.compile(
    r"\.copy\s*\(\s*alpha\s*=\s*(?:if\s*\([^)]*\)\s*)?"
    r"(?:(0?\.\d+)[fF]?|([A-Z][A-Z0-9_]*_ALPHA)\b|([a-z][A-Za-z0-9_]*(?:Fraction|Alpha))\b)"
)
_BRUTALIST_TINTED_HELPER_CALL_RE = re.compile(
    r"\b(resolve(?:TintedSurface|StatusBadge|StatusCard)Colors)\s*\("
)
_BRUTALIST_TINTED_HELPER_RAW_BG_RE = re.compile(
    r"\.\s*background\s*\([^)]*\b\w+\.containerColor\b"
)
_BRUTALIST_UI_WASH_LOCAL_VAL_RE = re.compile(
    r"\bval\s+(?!\w*Disabled\w*)(?:"
    r"\w*(?:Bg|Background|Backdrop|Bridge|Container|Contour|Border|Fill|Tint|Wash|Surface|Hatch|Stroke)"
    r"|(?:backdrop|bridge|contour|fill|hatch|stroke)"
    r")(?:Color)?\s*(?::\s*Color\??\s*)?="
)
_BRUTALIST_UI_WASH_PROPERTY_RE = re.compile(
    r"(?:\bcontainerColor\s*=|\bborderColor\s*=|\bbubbleBorder\s*=|"
    r"\bborderStroke\s*\(|\.\s*themedBorder\s*\(|\.\s*background\s*\(|"
    r"\b(?:Triple|Pair)\s*\()"
)
_BRUTALIST_UI_WASH_RESOLVER_FN_RE = re.compile(
    r"\bfun\s+(?:\w+\.)?resolve(?!FrutigerAero|MacAqua|Aqua|Win95|Winamp|PipBoy|Skeuomorph|Lcars|Orbital|Frosted|Disabled)\w*(?:Color|Colors|Border|Background|Container|Surface|Badge|Style)\b"
)
_BRUTALIST_UI_WASH_SKIN_ONLY_FN_RE = re.compile(
    r"\bfun\s+(?:\w+\.)?(?:resolve)?(?:FrutigerAero|MacAqua|Win95|Winamp|PipBoy|Skeuomorph|Lcars|Orbital|Frosted)\w*"
)
_BRUTALIST_UI_WASH_RESOLVER_RETURN_RE = re.compile(r"(?:->|\breturn\b)")
_BRUTALIST_UI_WASH_GUARD_RE = re.compile(
    r"(?:nonBrutalistBorderColor|ChromeProfile\.BRUTALIST|usesWireframeChromePolicy|\bbrutalist\b|NavChrome\.PIP_BOY|"
    r"isPipBoyInverted|clampOpaque\s*=\s*true|\bscrim\b|overlayScrim|recordIndicatorColor|"
    r"isOpaqueOverlay|opaqueBaseFill|forceOpaqueContainer|useOpaqueHudBorders|"
    r"useNestedFrostedInset|inFrostedHost|PanelLeadingBadge\.WINAMP_BAR|DisabledContainerColor)"
)
_BRUTALIST_UI_WASH_HAIRLINE_RE = re.compile(
    r"(?:\.width\s*\(\s*[12]\.dp\s*\)|\.height\s*\(\s*[12]\.dp\s*\)|width\s*=\s*6\.dp)"
)
_BRUTALIST_UI_WASH_LABEL_FRAME_CALL_RE = re.compile(r"\bdrawProjectedLabelFrame\s*\(")
_BRUTALIST_UI_WASH_CANVAS_DRAW_RE = re.compile(
    r"\bdraw(?!ProjectedLabelFrame\b)[A-Z]\w*\s*\("
)
_BRUTALIST_MODIFIER_ALPHA_DISABLED_RE = re.compile(
    r"(?:\bstateTokens\.disabledAlpha\b|\bdisabledAlpha\b|\bHIGH_CONTRAST_DISABLED_ALPHA\b|\bDISABLED_ALPHA\b)"
)
_BRUTALIST_MODIFIER_ALPHA_SKIN_PROP_RE = re.compile(
    r"\bchrome\.[A-Za-z_][A-Za-z0-9_]*Alpha\b"
)
_BRUTALIST_MODIFIER_ALPHA_PURE_BINARY_IF_RE = re.compile(
    r"^if\s*\([^)]*\)\s*(?:0(?:\.0+)?|1(?:\.0+)?)[fF]?\s+else\s+(?:0(?:\.0+)?|1(?:\.0+)?)[fF]?$"
)
_BRUTALIST_MODIFIER_ALPHA_INLINE_EXEMPTION_RE = re.compile(
    r"//\s*guardrail-allow-modifier-alpha:\s*\S"
)
_BRUTALIST_GRAPHICS_LAYER_BLOCK_START_RE = re.compile(r"\bgraphicsLayer\s*\{")
_BRUTALIST_GRAPHICS_LAYER_ALPHA_ASSIGN_RE = re.compile(
    r"(?<![.\w])(?:this\.)?\balpha\s*=(?!=)"
)
_BRUTALIST_GRAPHICS_LAYER_SUB_OPAQUE_FLOAT_RE = re.compile(
    r"(?<![A-Za-z0-9_.])(0?\.\d+)[fF]?\b"
)
_BRUTALIST_GRAPHICS_LAYER_ALPHA_CONST_RE = re.compile(
    r"\b([A-Z][A-Z0-9_]*_ALPHA)\b"
)


def _extract_graphics_layer_rhs(block_body: str, rhs_start: int) -> tuple[str, int]:
    """Extract the RHS expression of an `alpha = ...` assignment inside a `graphicsLayer` block."""
    n = len(block_body)
    idx = rhs_start
    p_depth = 0
    b_depth = 0
    k_depth = 0
    saw_token = False
    end_idx = n

    while idx < n:
        ch = block_body[idx]
        if ch == "(":
            p_depth += 1
            saw_token = True
        elif ch == ")":
            p_depth = max(0, p_depth - 1)
        elif ch == "{":
            b_depth += 1
            saw_token = True
        elif ch == "}":
            b_depth = max(0, b_depth - 1)
        elif ch == "[":
            k_depth += 1
            saw_token = True
        elif ch == "]":
            k_depth = max(0, k_depth - 1)
        elif p_depth == 0 and b_depth == 0 and k_depth == 0 and ch in ";\n":
            if ch == ";":
                end_idx = idx
                break
            if saw_token:
                cur_expr = block_body[rhs_start:idx].rstrip()
                next_idx = idx + 1
                while next_idx < n and block_body[next_idx] in " \t\r\n":
                    next_idx += 1
                next_line_end = block_body.find("\n", next_idx)
                next_line = (
                    block_body[next_idx:next_line_end].strip()
                    if next_line_end >= 0
                    else block_body[next_idx:].strip()
                )
                if (
                    _KOTLIN_EXPR_BODY_CONT_END_RE.search(cur_expr) is None
                    and _KOTLIN_EXPR_BODY_CONT_START_RE.match(next_line) is None
                ):
                    end_idx = idx
                    break
        elif not ch.isspace():
            saw_token = True
        idx += 1

    return block_body[rhs_start:end_idx].strip(), end_idx


def _strip_if_conditions(expr: str) -> str:
    """Strip parenthesized `if (...)` condition clauses so thresholds in conditions are not misread as alpha values."""
    out: list[str] = []
    pos = 0
    for match in re.finditer(r"\bif\s*\(", expr):
        if match.start() < pos:
            continue
        open_idx = match.end() - 1
        close_idx = _find_matching_delimiter(expr, open_idx, "(", ")")
        if close_idx < 0:
            continue
        out.append(expr[pos : open_idx + 1])
        out.append(")")
        pos = close_idx + 1
    out.append(expr[pos:])
    return "".join(out)


def _find_sub_opaque_graphics_layer_alpha_desc(
    rhs: str,
    file_alpha_constants: dict[str, float],
) -> str | None:
    """Return a description if `rhs` evaluates using a sub-opaque float literal or `*_ALPHA` constant."""
    value_expr = _strip_if_conditions(rhs)
    for const_match in _BRUTALIST_GRAPHICS_LAYER_ALPHA_CONST_RE.finditer(value_expr):
        const_name = const_match.group(1)
        if const_name in file_alpha_constants:
            alpha = file_alpha_constants[const_name]
            if 0.0 < alpha < 1.0:
                return f"{const_name} ({alpha}f)"
        elif const_name in _BRUTALIST_UI_WASH_KNOWN_SUB_OPAQUE_ALPHAS:
            return const_name
    for float_match in _BRUTALIST_GRAPHICS_LAYER_SUB_OPAQUE_FLOAT_RE.finditer(value_expr):
        literal = float_match.group(1)
        try:
            alpha = float(literal)
        except ValueError:
            continue
        if 0.0 < alpha < 1.0:
            return f"{literal}f"
    return None


def _extract_brutalist_wash_alpha_constants(masked: str) -> dict[str, float]:
    constants: dict[str, float] = {}
    for match in _BRUTALIST_UI_WASH_ALPHA_CONST_DEF_RE.finditer(masked):
        name = match.group(1)
        try:
            constants[name] = float(match.group(2))
        except ValueError:
            continue
    return constants


def _resolve_brutalist_wash_alpha(
    match: re.Match[str],
    file_alpha_constants: dict[str, float],
) -> str | None:
    literal = match.group(1)
    if literal is not None:
        try:
            alpha = float(literal)
        except ValueError:
            return None
        return f"{literal}f" if 0.0 < alpha < 1.0 else None
    const_name = match.group(2)
    if const_name is not None:
        if const_name in file_alpha_constants:
            alpha = file_alpha_constants[const_name]
            return f"{const_name} ({alpha}f)" if 0.0 < alpha < 1.0 else None
        if const_name in _BRUTALIST_UI_WASH_KNOWN_SUB_OPAQUE_ALPHAS:
            return const_name
        return None
    var_name = match.group(3)
    if var_name is not None:
        return var_name
    return None


def _find_matching_paren(text: str, open_paren_idx: int) -> int:
    depth = 0
    for i in range(open_paren_idx, len(text)):
        ch = text[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i
    return -1


_KOTLIN_EXPR_BODY_CONT_START_RE = re.compile(r"^(?:else\b|catch\b|finally\b|\?\.|\?:|\.|&&|\|\||[+\-*/])")
_KOTLIN_EXPR_BODY_CONT_END_RE = re.compile(r"(?:=|\?\.|\?:|\.|&&|\|\||[+\-*/,]|->|\belse)$")
_KOTLIN_TOP_LEVEL_DECL_START_RE = re.compile(
    r"^(?:@|fun\b|private\b|internal\b|public\b|protected\b|override\b|class\b|object\b|"
    r"interface\b|data\b|sealed\b|enum\b|val\b|var\b|typealias\b|\})"
)


def _is_line_in_ranges(line_no: int, ranges: Sequence[tuple[int, int]]) -> bool:
    return any(start <= line_no <= end for start, end in ranges)


def _find_kotlin_function_line_ranges(source: str, function_name: str) -> list[tuple[int, int]]:
    """Return 1-based inclusive (start_line, end_line) ranges for Kotlin functions named `function_name`."""
    masked = mask_kotlin_strings_and_comments_fast(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    n = len(masked)
    fn_re = re.compile(rf"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?{re.escape(function_name)}\s*\(")
    ranges: list[tuple[int, int]] = []

    for match in fn_re.finditer(masked):
        start_line_idx = _line_index_for_offset(line_starts, match.start())
        open_paren_idx = match.end() - 1
        close_paren_idx = _find_matching_delimiter(masked, open_paren_idx, "(", ")")
        if close_paren_idx < 0:
            continue

        # Scan past optional return type / where-clause to find body opener `{` or `=` at depth 0.
        idx = close_paren_idx + 1
        paren_depth = 0
        angle_depth = 0
        bracket_depth = 0
        body_kind: str | None = None
        body_idx = -1
        while idx < n:
            ch = masked[idx]
            if ch == "(":
                paren_depth += 1
            elif ch == ")":
                paren_depth = max(0, paren_depth - 1)
            elif ch == "<":
                angle_depth += 1
            elif ch == ">":
                angle_depth = max(0, angle_depth - 1)
            elif ch == "[":
                bracket_depth += 1
            elif ch == "]":
                bracket_depth = max(0, bracket_depth - 1)
            elif paren_depth == 0 and angle_depth == 0 and bracket_depth == 0:
                if ch == "{":
                    body_kind = "{"
                    body_idx = idx
                    break
                if ch == "=" and (idx + 1 >= n or masked[idx + 1] != "="):
                    body_kind = "="
                    body_idx = idx
                    break
            idx += 1

        if body_kind == "{":
            close_brace_idx = _find_matching_delimiter(masked, body_idx, "{", "}")
            if close_brace_idx < 0:
                continue
            end_line_idx = _line_index_for_offset(line_starts, close_brace_idx)
            ranges.append((start_line_idx + 1, end_line_idx + 1))
        elif body_kind == "=":
            fn_line_raw = masked_lines[start_line_idx] if start_line_idx < len(masked_lines) else ""
            fn_indent = len(fn_line_raw) - len(fn_line_raw.lstrip(" \t"))
            expr_start_line_idx = _line_index_for_offset(line_starts, body_idx)
            p_depth = 0
            b_depth = 0
            k_depth = 0
            saw_brace = False
            saw_token = False
            end_line_idx = expr_start_line_idx

            for line_i in range(expr_start_line_idx, len(masked_lines)):
                seg = (
                    masked_lines[line_i][body_idx - line_starts[line_i] + 1 :]
                    if line_i == expr_start_line_idx
                    else masked_lines[line_i]
                )
                stripped = seg.strip()
                if stripped:
                    saw_token = True
                for ch in seg:
                    if ch == "(":
                        p_depth += 1
                    elif ch == ")":
                        p_depth = max(0, p_depth - 1)
                    elif ch == "{":
                        b_depth += 1
                        saw_brace = True
                    elif ch == "}":
                        b_depth = max(0, b_depth - 1)
                    elif ch == "[":
                        k_depth += 1
                    elif ch == "]":
                        k_depth = max(0, k_depth - 1)
                end_line_idx = line_i
                if not saw_token or p_depth > 0 or b_depth > 0 or k_depth > 0:
                    continue

                # Look ahead to next non-blank line to determine if expression continues.
                next_non_blank_line = ""
                next_indent = 0
                for look_i in range(line_i + 1, len(masked_lines)):
                    cand = masked_lines[look_i]
                    if cand.strip():
                        next_non_blank_line = cand.strip()
                        next_indent = len(cand) - len(cand.lstrip(" \t"))
                        break
                if not next_non_blank_line:
                    break
                if _KOTLIN_EXPR_BODY_CONT_START_RE.match(next_non_blank_line) is not None:
                    continue
                if saw_brace:
                    break
                if next_indent <= fn_indent and _KOTLIN_TOP_LEVEL_DECL_START_RE.match(next_non_blank_line) is not None:
                    break
                if _KOTLIN_EXPR_BODY_CONT_END_RE.search(stripped) is None:
                    break

            ranges.append((start_line_idx + 1, end_line_idx + 1))

    return ranges


def _resolve_brutalist_wash_exempt_line_ranges(
    source: str,
    exemption: BrutalistUiWashCanvasExemption,
) -> list[tuple[int, int]]:
    ranges: list[tuple[int, int]] = list(exemption.line_ranges)
    for fn_name in exemption.functions:
        ranges.extend(_find_kotlin_function_line_ranges(source, fn_name))
    return ranges


def _has_sub_opaque_copy_alpha(source: str) -> bool:
    masked = mask_kotlin_strings_and_comments_fast(source)
    file_alpha_constants = _extract_brutalist_wash_alpha_constants(masked)
    for match in _BRUTALIST_UI_WASH_COPY_ALPHA_RE.finditer(masked):
        if _resolve_brutalist_wash_alpha(match, file_alpha_constants) is not None:
            return True
    return False


def _has_sub_opaque_copy_alpha_in_ranges(
    source: str,
    ranges: Sequence[tuple[int, int]],
) -> bool:
    if not ranges:
        return False
    masked = mask_kotlin_strings_and_comments_fast(source)
    file_alpha_constants = _extract_brutalist_wash_alpha_constants(masked)
    masked_lines = _get_masked_lines(source)
    n_lines = len(masked_lines)
    for start_line, end_line in ranges:
        lo = max(1, start_line)
        hi = min(n_lines, end_line)
        for line_no in range(lo, hi + 1):
            mline = masked_lines[line_no - 1]
            for match in _BRUTALIST_UI_WASH_COPY_ALPHA_RE.finditer(mline):
                if _resolve_brutalist_wash_alpha(match, file_alpha_constants) is not None:
                    return True
    return False


def find_unguarded_brutalist_ui_wash_violations(
    source: str,
    display_path: str,
    *,
    exempt_line_ranges: Sequence[tuple[int, int]] = (),
) -> list[str]:
    """Flag unguarded sub-opaque `.copy(alpha = ...)`, `Modifier.alpha(...)`, and tinted helper calls.

    Feature UI files under `app/src/main/kotlin/app/linkpoint/viewer/ui/` and shared UI component
    files must route translucent fills and borders through Brutalist-aware helpers
    (`themedSurfaceTint`, `themedBorderTint`, `themedSubtleContainerTint`,
    `brutalistAwareSurfaceTint`, `brutalistAwareBorderColor`), avoid unguarded sub-opaque
    `Modifier.alpha(...)` washes (using opaque semantic state styling,
    `Modifier.themedEnabledState(...)`, or explicit `ChromeProfile.BRUTALIST` guards), and pass
    `brutalist = ...` when calling `resolveTintedSurfaceColors` / `resolveStatusBadgeColors` /
    `resolveStatusCardColors`, rendering their `containerColor` through `ThemedSurface` rather than
    raw `.background(...)`.
    """
    has_copy_alpha = ".copy" in source and "alpha" in source
    has_tinted_helper = (
        "resolveTintedSurfaceColors" in source
        or "resolveStatusBadgeColors" in source
        or "resolveStatusCardColors" in source
    )
    has_modifier_alpha = ".alpha" in source
    has_graphics_layer_alpha = "graphicsLayer" in source and "alpha" in source
    if (
        not has_copy_alpha
        and not has_tinted_helper
        and not has_modifier_alpha
        and not has_graphics_layer_alpha
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    file_alpha_constants = _extract_brutalist_wash_alpha_constants(masked)
    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    line_starts = _get_line_starts(source)
    violations: list[str] = []
    n_lines = len(masked_lines)
    in_color_resolver_fn = False
    in_skin_only_fn = False
    fn_start_idx = 0
    fn_uses_tinted_helper = False
    fn_headers: list[tuple[int, bool]] = []
    projected_label_frame_ranges: list[tuple[int, int]] = []
    if "drawProjectedLabelFrame" in source:
        for frame_match in _BRUTALIST_UI_WASH_LABEL_FRAME_CALL_RE.finditer(masked):
            prefix_start = max(0, frame_match.start() - 16)
            if re.search(r"\bfun\s+(?:\w+\.)?$", masked[prefix_start : frame_match.start()]) is not None:
                continue
            open_paren_idx = frame_match.end() - 1
            close_paren_idx = _find_matching_paren(masked, open_paren_idx)
            if close_paren_idx < 0:
                continue
            start_line = masked.count("\n", 0, frame_match.start())
            end_line = masked.count("\n", 0, close_paren_idx)
            projected_label_frame_ranges.append((start_line, end_line))
    if has_tinted_helper:
        for match in _BRUTALIST_TINTED_HELPER_CALL_RE.finditer(masked):
            # Skip function declarations (`fun resolveTintedSurfaceColors(...)`).
            prefix_start = max(0, match.start() - 16)
            if re.search(r"\bfun\s+$", masked[prefix_start : match.start()]) is not None:
                continue
            open_paren_idx = match.end() - 1
            close_paren_idx = _find_matching_paren(masked, open_paren_idx)
            if close_paren_idx < 0:
                continue
            # Callers that immediately read `.effectiveBackground` (opaque) do not emit a wash.
            trailing = masked[close_paren_idx + 1 : close_paren_idx + 32].lstrip()
            if trailing.startswith(".effectiveBackground"):
                continue
            call_args = masked[open_paren_idx + 1 : close_paren_idx]
            if re.search(r"\b(?:brutalist|look)\s*=", call_args) is None:
                line_idx = masked.count("\n", 0, match.start())
                if exempt_line_ranges and _is_line_in_ranges(line_idx + 1, exempt_line_ranges):
                    continue
                raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{line_idx + 1}: {match.group(1)}(...) omits brutalist = ... "
                    f"opaque-fill guard: {raw_line}"
                )
    for idx, mline in enumerate(masked_lines):
        if re.search(r"\bfun\s+", mline) is not None:
            fn_start_idx = idx
            in_skin_only_fn = _BRUTALIST_UI_WASH_SKIN_ONLY_FN_RE.search(mline) is not None
            in_color_resolver_fn = (
                not in_skin_only_fn
                and _BRUTALIST_UI_WASH_RESOLVER_FN_RE.search(mline) is not None
            )
            fn_uses_tinted_helper = False
            fn_headers.append((idx, in_skin_only_fn))
        if has_tinted_helper and _BRUTALIST_TINTED_HELPER_CALL_RE.search(mline) is not None:
            if re.search(r"\bfun\s+resolve(?:TintedSurface|StatusBadge|StatusCard)Colors\s*\(", mline) is None:
                fn_uses_tinted_helper = True
        if fn_uses_tinted_helper and _BRUTALIST_TINTED_HELPER_RAW_BG_RE.search(mline) is not None:
            if not (exempt_line_ranges and _is_line_in_ranges(idx + 1, exempt_line_ranges)):
                raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{idx + 1}: tinted helper containerColor painted directly via "
                    f".background(...) instead of ThemedSurface: {raw_line}"
                )
        if not has_copy_alpha or in_skin_only_fn or ".copy" not in mline:
            continue
        if "==" in mline:
            continue
        for match in _BRUTALIST_UI_WASH_COPY_ALPHA_RE.finditer(mline):
            alpha_desc = _resolve_brutalist_wash_alpha(match, file_alpha_constants)
            if alpha_desc is None:
                continue
            prop_start = max(fn_start_idx, idx - 4)
            prop_window_masked = "\n".join(masked_lines[prop_start : idx + 1])
            win_start = max(fn_start_idx, idx - 4)
            win_end = min(n_lines, idx + 4)
            window_masked = "\n".join(masked_lines[win_start:win_end])
            window_raw = "\n".join(raw_lines[win_start:win_end])
            guard_start = max(fn_start_idx, idx - 24)
            guard_window_masked = "\n".join(masked_lines[guard_start:win_end])
            is_local_val_wash = _BRUTALIST_UI_WASH_LOCAL_VAL_RE.search(mline) is not None or (
                re.search(r"\bval\s+\w+\s*=", mline) is None
                and _BRUTALIST_UI_WASH_LOCAL_VAL_RE.search(prop_window_masked) is not None
            )
            is_property_wash = (
                _BRUTALIST_UI_WASH_PROPERTY_RE.search(prop_window_masked) is not None
                or is_local_val_wash
            )
            is_resolver_return_wash = (
                in_color_resolver_fn
                and _BRUTALIST_UI_WASH_RESOLVER_RETURN_RE.search(mline) is not None
            )
            if not (is_property_wash or is_resolver_return_wash):
                continue
            if re.search(r"\bcontentColor\s*=", "\n".join(masked_lines[max(0, idx - 3) : idx + 1])) is not None and _BRUTALIST_UI_WASH_PROPERTY_RE.search(mline) is None:
                continue
            if (
                _BRUTALIST_UI_WASH_GUARD_RE.search(guard_window_masked) is not None
                or _INLINE_CONTAINER_ALPHA_EXEMPTION_RE.search(window_raw) is not None
            ):
                continue
            if _BRUTALIST_UI_WASH_HAIRLINE_RE.search(window_masked) is not None:
                continue
            in_projected_label_frame_call = any(
                call_start <= idx <= call_end
                for call_start, call_end in projected_label_frame_ranges
            )
            if not in_projected_label_frame_call:
                canvas_start = max(fn_start_idx, idx - 12)
                if _BRUTALIST_UI_WASH_CANVAS_DRAW_RE.search("\n".join(masked_lines[canvas_start : idx + 1])) is not None:
                    continue
            if exempt_line_ranges and _is_line_in_ranges(idx + 1, exempt_line_ranges):
                break
            raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{idx + 1}: unguarded sub-opaque .copy(alpha = {alpha_desc}) UI wash "
                f"(use themedSurfaceTint, themedBorderTint, themedSubtleContainerTint, or "
                f"brutalistAwareBorderColor): {raw_line}"
            )
            break
    if has_modifier_alpha and ".alpha" in masked:
        reported_mod_alpha_lines: set[int] = set()
        for match in _MODIFIER_ALPHA_CALL_START_RE.finditer(masked):
            open_idx = match.end() - 1
            close_idx = _find_matching_delimiter(masked, open_idx, "(", ")")
            if close_idx <= open_idx:
                continue
            raw_arg = masked[open_idx + 1 : close_idx].strip()
            stripped_num = raw_arg.rstrip("fF")
            try:
                literal_alpha = float(stripped_num)
            except ValueError:
                literal_alpha = None
            if literal_alpha is not None and (literal_alpha <= 0.0 or literal_alpha >= 1.0):
                continue
            if _BRUTALIST_MODIFIER_ALPHA_PURE_BINARY_IF_RE.match(raw_arg) is not None:
                continue
            if _BRUTALIST_MODIFIER_ALPHA_DISABLED_RE.search(raw_arg) is not None:
                continue
            if _is_verified_transient_alpha_animation(masked, raw_arg):
                continue
            line_idx = _line_index_for_offset(line_starts, match.start())
            if line_idx in reported_mod_alpha_lines:
                continue
            enclosing_fn_start = 0
            enclosing_skin_only = False
            for hdr_idx, hdr_skin_only in fn_headers:
                if hdr_idx <= line_idx:
                    enclosing_fn_start = hdr_idx
                    enclosing_skin_only = hdr_skin_only
                else:
                    break
            if enclosing_skin_only:
                continue
            if _SIMPLE_IDENT_RE.match(raw_arg) is not None:
                fn_prefix = "\n".join(masked_lines[enclosing_fn_start:line_idx])
                val_m = re.search(rf"\bval\s+{re.escape(raw_arg)}\b[^=\n]*=([^\n]+)", fn_prefix)
                if val_m is not None:
                    rhs = val_m.group(1)
                    if (
                        _BRUTALIST_MODIFIER_ALPHA_DISABLED_RE.search(rhs) is not None
                        or _BRUTALIST_MODIFIER_ALPHA_SKIN_PROP_RE.search(rhs) is not None
                    ):
                        continue
            guard_start = max(enclosing_fn_start, line_idx - 24)
            win_start = max(enclosing_fn_start, line_idx - 4)
            win_end = min(n_lines, line_idx + 4)
            guard_window_masked = "\n".join(masked_lines[guard_start:win_end])
            window_raw = "\n".join(raw_lines[win_start:win_end])
            if (
                _BRUTALIST_UI_WASH_GUARD_RE.search(guard_window_masked) is not None
                or _INLINE_CONTAINER_ALPHA_EXEMPTION_RE.search(window_raw) is not None
                or _BRUTALIST_MODIFIER_ALPHA_INLINE_EXEMPTION_RE.search(window_raw) is not None
            ):
                continue
            if exempt_line_ranges and _is_line_in_ranges(line_idx + 1, exempt_line_ranges):
                continue
            reported_mod_alpha_lines.add(line_idx)
            raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
            violations.append(
                f"{display_path}:{line_idx + 1}: unguarded sub-opaque Modifier.alpha({raw_arg}) UI wash "
                f"(use opaque semantic state styling, Modifier.themedEnabledState(...), or guard against "
                f"ChromeProfile.BRUTALIST): {raw_line}"
            )
    if has_graphics_layer_alpha and "graphicsLayer" in masked:
        reported_gl_alpha_lines: set[int] = set()
        for gl_match in _BRUTALIST_GRAPHICS_LAYER_BLOCK_START_RE.finditer(masked):
            open_brace_idx = gl_match.end() - 1
            close_brace_idx = _find_matching_delimiter(masked, open_brace_idx, "{", "}")
            if close_brace_idx <= open_brace_idx:
                continue
            block_body = masked[open_brace_idx + 1 : close_brace_idx]
            if "alpha" not in block_body:
                continue
            for assign_match in _BRUTALIST_GRAPHICS_LAYER_ALPHA_ASSIGN_RE.finditer(block_body):
                prefix = block_body[max(0, assign_match.start() - 8) : assign_match.start()]
                if re.search(r"\b(?:val|var)\s+$", prefix) is not None:
                    continue
                rhs, rhs_end_rel = _extract_graphics_layer_rhs(block_body, assign_match.end())
                if not rhs:
                    continue
                if _BRUTALIST_MODIFIER_ALPHA_PURE_BINARY_IF_RE.match(rhs) is not None:
                    continue
                if _BRUTALIST_MODIFIER_ALPHA_DISABLED_RE.search(rhs) is not None:
                    continue
                if _is_verified_transient_alpha_animation(masked, rhs):
                    continue
                alpha_desc = _find_sub_opaque_graphics_layer_alpha_desc(rhs, file_alpha_constants)
                if alpha_desc is None:
                    continue
                abs_assign_start = open_brace_idx + 1 + assign_match.start()
                abs_rhs_end = open_brace_idx + 1 + rhs_end_rel
                line_idx = _line_index_for_offset(line_starts, abs_assign_start)
                rhs_end_line_idx = _line_index_for_offset(line_starts, abs_rhs_end)
                if line_idx in reported_gl_alpha_lines:
                    continue
                enclosing_fn_start = 0
                enclosing_skin_only = False
                for hdr_idx, hdr_skin_only in fn_headers:
                    if hdr_idx <= line_idx:
                        enclosing_fn_start = hdr_idx
                        enclosing_skin_only = hdr_skin_only
                    else:
                        break
                if enclosing_skin_only:
                    continue
                guard_start = max(enclosing_fn_start, line_idx - 24)
                win_start = max(enclosing_fn_start, line_idx - 4)
                win_end = min(n_lines, max(line_idx + 4, rhs_end_line_idx + 1))
                guard_window_masked = "\n".join(masked_lines[guard_start:win_end])
                window_raw = "\n".join(raw_lines[win_start:win_end])
                if (
                    _BRUTALIST_UI_WASH_GUARD_RE.search(guard_window_masked) is not None
                    or _INLINE_CONTAINER_ALPHA_EXEMPTION_RE.search(window_raw) is not None
                    or _BRUTALIST_MODIFIER_ALPHA_INLINE_EXEMPTION_RE.search(window_raw) is not None
                ):
                    continue
                if exempt_line_ranges and _is_line_in_ranges(line_idx + 1, exempt_line_ranges):
                    continue
                reported_gl_alpha_lines.add(line_idx)
                raw_line = raw_lines[line_idx].strip() if line_idx < len(raw_lines) else ""
                violations.append(
                    f"{display_path}:{line_idx + 1}: unguarded sub-opaque graphicsLayer alpha = {alpha_desc} UI wash "
                    f"(use opaque semantic state styling or guard with usesWireframeChromePolicy / "
                    f"ChromeProfile.BRUTALIST): {raw_line}"
                )
    return violations


_MOTION_ANIMATED_VISIBILITY_CALL_RE = re.compile(r"\bAnimatedVisibility\s*\(")
_MOTION_ANIMATE_AS_STATE_CALL_RE = re.compile(
    r"\banimate(?:Float|Dp|Color|Int|IntOffset|Offset|Size|Value|Rect|IntSize)AsState\s*\("
)
_MOTION_INFINITE_TRANSITION_CALL_RE = re.compile(r"\brememberInfiniteTransition\s*\(")
_MOTION_RAW_SPEC_CALL_RE = re.compile(r"\b(?:tween|spring|keyframes)\s*\(")
_MOTION_BARE_TRANSITION_CALL_RE = re.compile(
    r"\b(?:fadeIn|fadeOut|expandVertically|shrinkVertically|slideInVertically|slideOutVertically|scaleIn|scaleOut)\s*\(\s*\)"
)
_MOTION_TOKEN_SOURCE_REF_RE = re.compile(
    r"\b(?:LocalLinkpointMotion|rememberEffectiveLinkpointMotion|ResolvedMotionTokens)\b"
)
_MOTION_DECORATIVE_GATE_RE = re.compile(
    r"\b(?:LocalDecorativeMotionAllowed|decorativeMotionAllowed|shouldRunDecorativeAnimation)\b"
)


def find_motion_token_bypass_violations(
    source: str,
    display_path: str,
    *,
    rel_ui: str = "",
) -> list[str]:
    """Flag Compose animations and infinite transitions bypassing LocalLinkpointMotion tokens.

    Enforces across all `ui_kotlin_source_roots`:
    1. `AnimatedVisibility(...)` must pass explicit `enter =` and `exit =` transitions backed by
       `LocalLinkpointMotion` / `rememberEffectiveLinkpointMotion`, with no raw `tween`/`spring`/
       `keyframes` or bare `fadeIn()`/`fadeOut()`/`expandVertically()`/`shrinkVertically()` calls.
    2. `animate*AsState(...)` must pass an explicit `animationSpec =` backed by
       `LocalLinkpointMotion` / `rememberEffectiveLinkpointMotion`, with no raw `tween`/`spring`/
       `keyframes` literals.
    3. `rememberInfiniteTransition(...)` must be gated by `isMotionCollapsed` via
       `LocalLinkpointMotion` / `rememberEffectiveLinkpointMotion` AND by decorative motion policy
       (`LocalDecorativeMotionAllowed`, `decorativeMotionAllowed`, or
       `shouldRunDecorativeAnimation`).
    4. `components/SkinSwitchControl.kt` must resolve `toggleSlideSpec` from motion tokens and
       contain zero raw `tween(` calls.
    """
    has_av = "AnimatedVisibility" in source
    has_aas = "AsState" in source
    has_inf = "rememberInfiniteTransition" in source
    is_skin_switch = rel_ui == "components/SkinSwitchControl.kt"
    if not (has_av or has_aas or has_inf or is_skin_switch):
        return []

    masked = mask_kotlin_strings_and_comments_fast(source)
    masked_lines = masked.splitlines()
    has_motion_ref = _MOTION_TOKEN_SOURCE_REF_RE.search(masked) is not None
    violations: list[str] = []

    if has_av:
        for match in _MOTION_ANIMATED_VISIBILITY_CALL_RE.finditer(masked):
            close_idx = _find_matching_paren_masked(masked, match.end() - 1)
            if close_idx == -1:
                continue
            args = _extract_top_level_call_args_from_masked(masked, match.end() - 1)
            full_args = masked[match.end() : close_idx]
            line_no = masked.count("\n", 0, match.start()) + 1
            missing_enter_exit = (
                re.search(r"\benter\s*=", args) is None or re.search(r"\bexit\s*=", args) is None
            )
            has_raw_spec = _MOTION_RAW_SPEC_CALL_RE.search(full_args) is not None
            has_bare_transition = _MOTION_BARE_TRANSITION_CALL_RE.search(full_args) is not None
            if missing_enter_exit or has_raw_spec or has_bare_transition or not has_motion_ref:
                violations.append(
                    f"{display_path}:{line_no}: AnimatedVisibility bypasses LocalLinkpointMotion "
                    f"(use rememberEffectiveLinkpointMotion() with expandEnterTransition()/shrinkExitTransition() "
                    f"or bannerEnterTransition()/bannerExitTransition())"
                )

    if has_aas:
        for match in _MOTION_ANIMATE_AS_STATE_CALL_RE.finditer(masked):
            close_idx = _find_matching_paren_masked(masked, match.end() - 1)
            if close_idx == -1:
                continue
            args = _extract_top_level_call_args_from_masked(masked, match.end() - 1)
            full_args = masked[match.end() : close_idx]
            line_no = masked.count("\n", 0, match.start()) + 1
            missing_spec = re.search(r"\banimationSpec\s*=", args) is None
            has_raw_spec = _MOTION_RAW_SPEC_CALL_RE.search(full_args) is not None
            if missing_spec or has_raw_spec or not has_motion_ref:
                violations.append(
                    f"{display_path}:{line_no}: animate*AsState bypasses LocalLinkpointMotion "
                    f"(pass animationSpec from rememberEffectiveLinkpointMotion(), e.g. toggleSlideSpec()/pressSpec()/settleSpec()/reflowSpec())"
                )

    if has_inf:
        for match in _MOTION_INFINITE_TRANSITION_CALL_RE.finditer(masked):
            line_no = masked.count("\n", 0, match.start()) + 1
            ctx_start = max(0, line_no - 25)
            context = "\n".join(masked_lines[ctx_start:line_no])
            has_decorative_gate = _MOTION_DECORATIVE_GATE_RE.search(context) is not None
            if not has_motion_ref or "isMotionCollapsed" not in context or not has_decorative_gate:
                violations.append(
                    f"{display_path}:{line_no}: rememberInfiniteTransition is not gated on "
                    f"LocalLinkpointMotion isMotionCollapsed and decorative motion policy "
                    f"(use AccessibleControlsDefaults.shouldRunDecorativeAnimation with "
                    f"rememberEffectiveLinkpointMotion().isMotionCollapsed and LocalDecorativeMotionAllowed.current)"
                )

    if is_skin_switch:
        if not has_motion_ref or "toggleSlideSpec" not in masked:
            violations.append(
                f"{display_path}:1: SkinSwitchControl.kt must resolve toggleSlideSpec() from "
                f"LocalLinkpointMotion / rememberEffectiveLinkpointMotion()"
            )
        for match in _MOTION_RAW_SPEC_CALL_RE.finditer(masked):
            line_no = masked.count("\n", 0, match.start()) + 1
            violations.append(
                f"{display_path}:{line_no}: SkinSwitchControl.kt must not use hardcoded tween/spring/keyframes "
                f"(use motion.toggleSlideSpec())"
            )

    return violations


_HARDCODED_AA_CONTRAST_FLOOR_RE = re.compile(
    r"\bColorContrast\.WCAG_AA_(?:TEXT|CHROME)\b"
)
_HARDCODED_AA_DEFAULT_PARAM_RE = re.compile(
    r":\s*Double\s*=\s*(?:app\.linkpoint\.viewer\.theme\.)?ColorContrast\.WCAG_AA_(?:TEXT|CHROME)\b"
)
_HARDCODED_AA_NULLABLE_FALLBACK_RE = re.compile(
    r"\?:\s*(?:app\.linkpoint\.viewer\.theme\.)?ColorContrast\.WCAG_AA_(?:TEXT|CHROME)\b"
)
_HARDCODED_AA_HIGH_CONTRAST_BRANCH_RE = re.compile(
    r"\b(?:highContrast|effectiveHighContrast|HIGH_CONTRAST)\b"
)
_HARDCODED_AA_FLOOR_GUARD_RE = re.compile(
    r"(?:\bmaxOf\s*\(|\b(?:minRatio|textFloor|chromeFloor)\s*>)"
)
_HARDCODED_AA_CONTRAST_EXEMPT_FILENAMES = frozenset(
    {
        "ColorContrast.kt",
        "CustomTheme.kt",
        "LinkpointThemeDynamicColorBuilders.kt",
        "LinkpointThemeModel.kt",
        "LinkpointThemePaletteBuilders.kt",
    }
)


def find_hardcoded_aa_contrast_floor_violations(
    source: str,
    display_path: str,
) -> list[str]:
    """Flag hardcoded ColorContrast.WCAG_AA_TEXT / ColorContrast.WCAG_AA_CHROME floors in UI/theme code.

    Zero-count-ceiling structural invariant: production UI and theme contrast resolvers must thread
    `look.textFloor` / `look.chromeFloor` (or `ColorContrast.textFloor(highContrast)` /
    `ColorContrast.chromeFloor(highContrast)`) instead of hardcoding AA floor constants.

    Permits:
    - `ColorContrast.kt`, `CustomTheme.kt`, and `LinkpointThemeModel.kt` (definitions & palette builders).
    - Kotlin parameter/property default values (`textFloor: Double = ColorContrast.WCAG_AA_TEXT`).
    - Explicit `highContrast` conditional branches (`if (highContrast) ... else ColorContrast.WCAG_AA_*`).
    - Nullable `look`/policy fallbacks (`look?.textFloor ?: ColorContrast.WCAG_AA_TEXT`).
    - Floor-clamping guards (`maxOf(..., ColorContrast.WCAG_AA_*)` or `minRatio > ColorContrast.WCAG_AA_*`).
    """
    if "WCAG_AA_TEXT" not in source and "WCAG_AA_CHROME" not in source:
        return []
    filename = display_path.rsplit("/", 1)[-1]
    if filename in _HARDCODED_AA_CONTRAST_EXEMPT_FILENAMES:
        return []

    raw_lines = _get_raw_lines(source)
    masked_lines = _get_masked_lines(source)
    violations: list[str] = []
    for idx, mline in enumerate(masked_lines):
        if _HARDCODED_AA_CONTRAST_FLOOR_RE.search(mline) is None:
            continue
        if _HARDCODED_AA_DEFAULT_PARAM_RE.search(mline) is not None:
            continue
        if _HARDCODED_AA_NULLABLE_FALLBACK_RE.search(mline) is not None:
            continue
        if _HARDCODED_AA_FLOOR_GUARD_RE.search(mline) is not None:
            continue
        # Allow explicit `if (highContrast) ... else ColorContrast.WCAG_AA_*` (same-line or multi-line).
        ctx_start = max(0, idx - 4)
        branch_context = "\n".join(masked_lines[ctx_start : idx + 1])
        if (
            "else" in branch_context
            and _HARDCODED_AA_HIGH_CONTRAST_BRANCH_RE.search(branch_context) is not None
        ):
            continue
        raw_line = raw_lines[idx].strip() if idx < len(raw_lines) else ""
        violations.append(
            f"{display_path}:{idx + 1}: hardcoded ColorContrast.WCAG_AA_* floor bypasses High Contrast "
            f"mode (thread look.textFloor / look.chromeFloor or ColorContrast.textFloor(highContrast) / "
            f"ColorContrast.chromeFloor(highContrast)): {raw_line}"
        )
    return violations


_DIRECT_CONTROL_STATE_TOKENS_RESOLVE_RE = re.compile(
    r"\bThemedControlStateTokens\s*\.\s*resolve\s*\("
)
_COMPOSABLE_FUN_NAME_RE = re.compile(
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\($"
)
_EXPRESSION_BODY_NEXT_DECL_RE = re.compile(
    r"^[ \t]*(?:@|(?:(?:public|internal|private|protected|override|open|abstract|final|inline|suspend|expect|actual)\s+)*(?:fun|val|var|class|interface|object|data|sealed|enum|typealias)\b|\})"
)


def _find_kotlin_function_body_span(masked: str, after_params_idx: int) -> tuple[int, int]:
    """Return (start, end) offsets of a Kotlin function's block or expression body."""
    n = len(masked)
    i = after_params_idx
    paren_depth = 0
    angle_depth = 0
    bracket_depth = 0
    while i < n:
        ch = masked[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")" and paren_depth > 0:
            paren_depth -= 1
        elif ch == "<":
            angle_depth += 1
        elif ch == ">" and angle_depth > 0:
            angle_depth -= 1
        elif ch == "[":
            bracket_depth += 1
        elif ch == "]" and bracket_depth > 0:
            bracket_depth -= 1
        elif paren_depth == 0 and angle_depth == 0 and bracket_depth == 0:
            if ch == "{":
                body_end = skip_balanced_braces(masked, i)
                return (i, body_end if body_end > i else n)
            if ch == "=":
                expr_start = i + 1
                j = expr_start
                e_paren = 0
                e_brace = 0
                e_bracket = 0
                while j < n:
                    ec = masked[j]
                    if ec == "(":
                        e_paren += 1
                    elif ec == ")" and e_paren > 0:
                        e_paren -= 1
                    elif ec == "{":
                        e_brace += 1
                    elif ec == "}" and e_brace > 0:
                        e_brace -= 1
                    elif ec == "[":
                        e_bracket += 1
                    elif ec == "]" and e_bracket > 0:
                        e_bracket -= 1
                    elif ec == "\n" and e_paren == 0 and e_brace == 0 and e_bracket == 0:
                        k = j + 1
                        while k < n and masked[k] in " \t\r\n":
                            k += 1
                        line_end = masked.find("\n", k)
                        next_line = masked[k : line_end if line_end != -1 else n]
                        if k < n and _EXPRESSION_BODY_NEXT_DECL_RE.match(next_line):
                            return (expr_start, j)
                    j += 1
                return (expr_start, n)
            if ch == ";":
                return (i, i)
            if ch == "\n":
                k = i + 1
                while k < n and masked[k] in " \t\r\n":
                    k += 1
                line_end = masked.find("\n", k)
                next_line = masked[k : line_end if line_end != -1 else n]
                if k < n and _EXPRESSION_BODY_NEXT_DECL_RE.match(next_line):
                    return (i, i)
        i += 1
    return (after_params_idx, after_params_idx)


def find_direct_control_state_tokens_resolve_in_composable_violations(
    source: str,
    display_path: str,
) -> list[str]:
    """Flag direct ThemedControlStateTokens.resolve() calls inside @Composable functions.

    Zero-count-ceiling structural invariant: @Composable functions and their default parameter
    initializers must use rememberThemedControlStateTokens(...) so frosted-backdrop calibration,
    LocalGlassEffectsEnabled, trackFill, isLight, specularHighlight, and remember() memoization
    always propagate. Only rememberThemedControlStateTokens itself may call
    ThemedControlStateTokens.resolve() inside a @Composable scope.
    """
    if "ThemedControlStateTokens.resolve" not in source and "ThemedControlStateTokens" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    if _DIRECT_CONTROL_STATE_TOKENS_RESOLVE_RE.search(masked) is None:
        return []

    violations: list[str] = []
    seen_offsets: set[int] = set()

    for match in COMPOSABLE_FUN_HEADER_RE.finditer(masked):
        name_match = _COMPOSABLE_FUN_NAME_RE.search(match.group(0))
        fun_name = name_match.group(1) if name_match else "<anonymous>"
        if fun_name == "rememberThemedControlStateTokens":
            continue

        open_paren = match.end() - 1
        close_paren = skip_balanced_parens(masked, open_paren)
        if close_paren <= open_paren:
            continue

        params_start = open_paren + 1
        params_slice = masked[params_start : close_paren - 1]
        for resolve_match in _DIRECT_CONTROL_STATE_TOKENS_RESOLVE_RE.finditer(params_slice):
            abs_offset = params_start + resolve_match.start()
            if abs_offset in seen_offsets:
                continue
            seen_offsets.add(abs_offset)
            line_no = masked.count("\n", 0, abs_offset) + 1
            violations.append(
                f"{display_path}:{line_no}: direct ThemedControlStateTokens.resolve() in @Composable "
                f"{fun_name}() default parameter bypasses frosted-backdrop and reduced-transparency "
                f"calibration (use rememberThemedControlStateTokens(...))"
            )

        body_start, body_end = _find_kotlin_function_body_span(masked, close_paren)
        if body_end > body_start:
            body_slice = masked[body_start:body_end]
            for resolve_match in _DIRECT_CONTROL_STATE_TOKENS_RESOLVE_RE.finditer(body_slice):
                abs_offset = body_start + resolve_match.start()
                if abs_offset in seen_offsets:
                    continue
                seen_offsets.add(abs_offset)
                line_no = masked.count("\n", 0, abs_offset) + 1
                violations.append(
                    f"{display_path}:{line_no}: direct ThemedControlStateTokens.resolve() in @Composable "
                    f"{fun_name}() body bypasses frosted-backdrop and reduced-transparency calibration "
                    f"(use rememberThemedControlStateTokens(...))"
                )

    return violations


_RAW_BRUTALIST_WIREFRAME_GATING_RE = re.compile(
    r"\b(?:brutalist|forceOpaqueContainer|isBrutalist)\s*=\s*(?:\n\s*)?[^\n;)]*?\bChromeProfile\.BRUTALIST\b"
    r"|!=\s*ChromeProfile\.BRUTALIST\b"
    r"|\bChromeProfile\.BRUTALIST\s*!="
)


def find_raw_brutalist_wireframe_gating_violations(
    source: str,
    display_path: str,
) -> list[str]:
    """Flag raw ChromeProfile.BRUTALIST wireframe gating outside allowlisted chrome-identity files.

    UI surfaces must use ResolvedLook-aware resolver overloads, look.usesWireframeChromePolicy,
    and look.wireframeInactiveBorderColor(colorScheme) so TERMINAL_CRT packs (BOTTOM_TERMINAL,
    PIP_BOY) receive identical opaque wireframe fills, solid borders, and suppressed halos.
    """
    if "ChromeProfile.BRUTALIST" not in source:
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _RAW_BRUTALIST_WIREFRAME_GATING_RE.finditer(masked):
        line_no = masked.count("\n", 0, match.start()) + 1
        snippet = " ".join(match.group(0).split())
        violations.append(
            f"{display_path}:{line_no}: raw ChromeProfile.BRUTALIST wireframe gating ({snippet}); "
            f"use look.usesWireframeChromePolicy or a ResolvedLook-aware resolver overload"
        )
    return violations


_RIGID_ROW_START_RE = re.compile(r"\bRow\s*(?:\(|\{)")
_RIGID_ROW_CONTROL_CALL_RE = re.compile(r"\b(ThemedTextField|ThemedButton|ThemedChip)\s*\(")
_RIGID_ROW_WEIGHT_RE = re.compile(r"\.weight\s*\(")
_RIGID_ROW_NESTED_CONTAINER_RE = re.compile(r"\b(Row|Column|LazyColumn)\s*(?:\(|\{)")
_RIGID_ROW_WHEN_RE = re.compile(r"\bwhen\b")


def _find_matching_delimiter(text: str, start: int, open_ch: str, close_ch: str) -> int:
    depth = 0
    for idx in range(start, len(text)):
        ch = text[idx]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return idx
    return -1


def _find_trailing_brace_block(text: str, match_end: int) -> tuple[int, int] | None:
    pos = match_end - 1
    if text[pos] == "(":
        end_paren = _find_matching_delimiter(text, pos, "(", ")")
        if end_paren == -1:
            return None
        j = end_paren + 1
        while j < len(text) and text[j] in " \t\r\n":
            j += 1
        if j >= len(text) or text[j] != "{":
            return None
        brace_start = j
    else:
        brace_start = pos
    brace_end = _find_matching_delimiter(text, brace_start, "{", "}")
    if brace_end == -1:
        return None
    return brace_start, brace_end


def _split_top_level_when_branches(when_body: str) -> list[str]:
    """Split a masked `when { ... }` body into branch slices separated by top-level `->`."""
    arrow_positions: list[int] = []
    paren = 0
    brace = 0
    bracket = 0
    i = 0
    n = len(when_body)
    while i < n - 1:
        ch = when_body[i]
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif ch == "-" and when_body[i + 1] == ">" and paren == 0 and brace == 0 and bracket == 0:
            arrow_positions.append(i + 2)
            i += 2
            continue
        i += 1
    if not arrow_positions:
        return [when_body]
    branches: list[str] = []
    for idx, start in enumerate(arrow_positions):
        end = arrow_positions[idx + 1] - 2 if idx + 1 < len(arrow_positions) else n
        branches.append(when_body[start:end])
    return branches


def _count_concurrent_row_controls(body: str) -> tuple[int, int, int, int]:
    """Return `(text_fields, weighted_text_fields, buttons, weighted_chips)` concurrently visible in `body`.

    Skips nested `Row`/`Column`/`LazyColumn` bodies (nested `Row`s are checked on their own
    pass, and `Column`/`LazyColumn` stack children vertically) and takes the element-wise max
    across mutually exclusive `when (...) { ... }` branches.
    """
    tf_count = 0
    tf_weighted = 0
    btn_count = 0
    chip_weighted = 0
    skip_ranges: list[tuple[int, int]] = []

    for nm in _RIGID_ROW_NESTED_CONTAINER_RE.finditer(body):
        if nm.start() > 0 and body[nm.start() - 1] == ".":
            continue
        block = _find_trailing_brace_block(body, nm.end())
        if block is not None:
            skip_ranges.append((nm.start(), block[1] + 1))

    for wm in _RIGID_ROW_WHEN_RE.finditer(body):
        if any(s <= wm.start() < e for s, e in skip_ranges):
            continue
        j = wm.end()
        while j < len(body) and body[j] in " \t\r\n":
            j += 1
        if j < len(body) and body[j] == "(":
            end_paren = _find_matching_delimiter(body, j, "(", ")")
            if end_paren == -1:
                continue
            j = end_paren + 1
            while j < len(body) and body[j] in " \t\r\n":
                j += 1
        if j >= len(body) or body[j] != "{":
            continue
        brace_end = _find_matching_delimiter(body, j, "{", "}")
        if brace_end == -1:
            continue
        skip_ranges.append((wm.start(), brace_end + 1))
        when_body = body[j + 1 : brace_end]
        max_tf = max_tf_w = max_btn = max_chip_w = 0
        for branch in _split_top_level_when_branches(when_body):
            b_tf, b_tf_w, b_btn, b_chip_w = _count_concurrent_row_controls(branch)
            max_tf = max(max_tf, b_tf)
            max_tf_w = max(max_tf_w, b_tf_w)
            max_btn = max(max_btn, b_btn)
            max_chip_w = max(max_chip_w, b_chip_w)
        tf_count += max_tf
        tf_weighted += max_tf_w
        btn_count += max_btn
        chip_weighted += max_chip_w

    for cm in _RIGID_ROW_CONTROL_CALL_RE.finditer(body):
        if any(s <= cm.start() < e for s, e in skip_ranges):
            continue
        if cm.start() > 0 and body[cm.start() - 1] == ".":
            continue
        name = cm.group(1)
        cp_start = cm.end() - 1
        cp_end = _find_matching_delimiter(body, cp_start, "(", ")")
        args = body[cp_start : cp_end + 1] if cp_end != -1 else ""
        has_weight = bool(_RIGID_ROW_WEIGHT_RE.search(args))
        if name == "ThemedTextField":
            tf_count += 1
            if has_weight:
                tf_weighted += 1
        elif name == "ThemedButton":
            btn_count += 1
        elif name == "ThemedChip" and has_weight:
            chip_weighted += 1

    return tf_count, tf_weighted, btn_count, chip_weighted


def find_rigid_adaptive_row_violations(
    source: str,
    display_path: str,
) -> list[str]:
    """Flag unwrapped `Row { ... }` containers with side-by-side form inputs or weighted chips.

    UI surfaces must use shared adaptive row primitives (`AdaptiveTwoColumnFormRow`,
    `AdaptiveInputActionRow`, `AdaptiveActionButtonGroup`, or `MovableReflowRowOrColumn`) so
    paired inputs, input+button rows, and weighted chip pairs stack cleanly at narrow widths
    (`<= 320.dp`) and `2.0x` font scale without text collapse or IME focus loss.
    """
    if "Row" not in source or (
        "ThemedTextField" not in source and "ThemedChip" not in source
    ):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    violations: list[str] = []
    for match in _RIGID_ROW_START_RE.finditer(masked):
        if match.start() > 0 and masked[match.start() - 1] == ".":
            continue
        block = _find_trailing_brace_block(masked, match.end())
        if block is None:
            continue
        brace_start, brace_end = block
        body = masked[brace_start + 1 : brace_end]
        tf_count, tf_weighted, btn_count, chip_weighted = _count_concurrent_row_controls(body)
        line_no = masked.count("\n", 0, match.start()) + 1
        if tf_count >= 2:
            violations.append(
                f"{display_path}:{line_no}: rigid Row contains {tf_count} ThemedTextField inputs; "
                f"use AdaptiveTwoColumnFormRow instead"
            )
        elif tf_weighted >= 1 and btn_count >= 1:
            violations.append(
                f"{display_path}:{line_no}: rigid Row pairs weighted ThemedTextField with ThemedButton; "
                f"use AdaptiveInputActionRow instead"
            )
        elif chip_weighted >= 2:
            violations.append(
                f"{display_path}:{line_no}: rigid Row contains {chip_weighted} weighted ThemedChip items; "
                f"use AdaptiveActionButtonGroup or MovableReflowRowOrColumn instead"
            )
    return violations


def _collect_ui_sources(
    repo_root: Path,
    manifest: UiTokenExemptionManifest,
) -> tuple[dict[str, str], dict[str, str]]:
    ui_sources: dict[str, str] = {}
    ui_display_paths: dict[str, str] = {}
    for root_str in manifest.ui_kotlin_source_roots:
        root_dir = repo_root / root_str
        if not root_dir.is_dir():
            continue
        for kt_file in sorted(
            (p for p in root_dir.rglob("*.kt") if p.is_file()),
            key=lambda p: p.relative_to(root_dir).as_posix(),
        ):
            rel_ui = kt_file.relative_to(root_dir).as_posix()
            rel_repo = kt_file.relative_to(repo_root).as_posix()
            source_key = rel_ui if rel_ui not in ui_sources else rel_repo
            ui_sources[source_key] = kt_file.read_text(encoding="utf-8")
            ui_display_paths[source_key] = rel_repo
    return ui_sources, ui_display_paths


def main(argv: Sequence[str] | None = None) -> int:
    repo_root = Path(argv[0]).resolve() if argv else Path(__file__).resolve().parents[2]
    manifest, manifest_errors = load_ui_token_exemption_manifest(
        repo_root / UI_TOKEN_EXEMPTION_MANIFEST_REL_PATH
    )
    ui_sources, ui_display_paths = _collect_ui_sources(repo_root, manifest)
    violations = list(manifest_errors)
    violations.extend(
        check_ui_semantic_token_invariants(
            repo_root,
            ui_sources,
            manifest,
            ui_display_paths=ui_display_paths,
        )
    )
    if violations:
        for violation in violations:
            print(violation)
        print(f"UI semantic token invariants failed ({len(violations)} violation(s)).")
        return 1
    print(f"UI semantic token invariants passed ({len(ui_sources)} UI files checked).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))

