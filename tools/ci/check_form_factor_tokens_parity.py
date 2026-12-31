#!/usr/bin/env python3
"""Verify Linkpoint-Android Wear OS and guardrail constants match synced linkpoint-design contracts."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import sys

FORM_FACTOR_CONTRACT_REL = Path("tools/ci/contracts/form-factor-tokens.v1.json")
GUARDRAIL_CONTRACT_REL = Path("tools/ci/contracts/guardrail-contracts.v1.json")
WEAR_PALETTE_REL = Path("wear/src/main/kotlin/app/linkpoint/wear/ui/WearStatusPalette.kt")
WEAR_TOKENS_REL = Path("wear/src/main/kotlin/app/linkpoint/wear/ui/GeneratedWearDesignTokens.kt")
EXEMPTION_MANIFEST_REL = Path("tools/ci/ui_token_exemption_manifest.json")


def _linearize_channel(channel: float) -> float:
    return channel / 12.92 if channel <= 0.03928 else ((channel + 0.055) / 1.055) ** 2.4


def _relative_luminance(hex_color: str) -> float:
    raw = hex_color.lstrip("#")
    r = _linearize_channel(int(raw[0:2], 16) / 255.0)
    g = _linearize_channel(int(raw[2:4], 16) / 255.0)
    b = _linearize_channel(int(raw[4:6], 16) / 255.0)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def _contrast_ratio(hex_a: str, hex_b: str) -> float:
    l1 = _relative_luminance(hex_a)
    l2 = _relative_luminance(hex_b)
    lighter = max(l1, l2)
    darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)


def _extract_kotlin_float_const(text: str, name: str) -> float | None:
    match = re.search(rf"\bconst\s+val\s+{re.escape(name)}\b[^=]*=\s*([0-9]+(?:\.[0-9]+)?)[fF]?\b", text)
    return float(match.group(1)) if match else None


def _extract_kotlin_string_const(text: str, name: str) -> str | None:
    match = re.search(rf'\bconst\s+val\s+{re.escape(name)}\b[^=]*=\s*"([^"]+)"', text)
    return match.group(1) if match else None


def _extract_kotlin_argb_hex(text: str, name: str) -> str | None:
    match = re.search(rf"\bconst\s+val\s+{re.escape(name)}\b[^=]*=\s*0xFF([0-9A-Fa-f]{{6}})\.toInt\(\)", text)
    return f"#{match.group(1).upper()}" if match else None


def check_repo(repo_root: Path) -> list[str]:
    errors: list[str] = []

    ff_path = repo_root / FORM_FACTOR_CONTRACT_REL
    gr_path = repo_root / GUARDRAIL_CONTRACT_REL
    wear_palette_path = repo_root / WEAR_PALETTE_REL
    wear_tokens_path = repo_root / WEAR_TOKENS_REL
    manifest_path = repo_root / EXEMPTION_MANIFEST_REL

    for rel, path in (
        (FORM_FACTOR_CONTRACT_REL, ff_path),
        (GUARDRAIL_CONTRACT_REL, gr_path),
        (WEAR_PALETTE_REL, wear_palette_path),
        (WEAR_TOKENS_REL, wear_tokens_path),
        (EXEMPTION_MANIFEST_REL, manifest_path),
    ):
        if not path.is_file():
            errors.append(f"Missing required file: {rel.as_posix()}")

    if errors:
        return errors

    try:
        ff = json.loads(ff_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return [f"{FORM_FACTOR_CONTRACT_REL.as_posix()}: invalid JSON: {exc}"]

    try:
        gr = json.loads(gr_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return [f"{GUARDRAIL_CONTRACT_REL.as_posix()}: invalid JSON: {exc}"]

    wear = ff.get("wearOs", {})
    palette = wear.get("palette", [])
    surfaces = wear.get("surfaces", {})
    min_contrast = float(wear.get("minForegroundContrastRatio", 4.5))
    card_hex = surfaces.get("cardSurface")
    tile_hex = surfaces.get("tileBackground")

    if len(palette) != 15:
        errors.append(
            f"{FORM_FACTOR_CONTRACT_REL.as_posix()}: expected 15 Wear OS palette tokens, found {len(palette)}"
        )

    wear_palette_text = wear_palette_path.read_text(encoding="utf-8")
    wear_tokens_text = wear_tokens_path.read_text(encoding="utf-8")

    # Verify Wear OS WCAG AA contrast for all foreground tokens against #171A21 and #000000
    for token in palette:
        const_name = token.get("androidConst", "")
        if const_name and not re.search(rf"\bval\s+{re.escape(const_name)}\b", wear_palette_text):
            errors.append(
                f"{WEAR_PALETTE_REL.as_posix()}: missing WearStatusPalette token property '{const_name}'"
            )
        if token.get("role") == "foreground":
            fg_hex = token.get("hex", "")
            for surface_name, bg_hex in (("cardSurface", card_hex), ("tileBackground", tile_hex)):
                if not fg_hex or not bg_hex:
                    errors.append(
                        f"{FORM_FACTOR_CONTRACT_REL.as_posix()}: missing hex for {token.get('name')} or {surface_name}"
                    )
                    continue
                ratio = _contrast_ratio(fg_hex, bg_hex)
                if ratio < min_contrast:
                    errors.append(
                        f"{FORM_FACTOR_CONTRACT_REL.as_posix()}: Wear OS foreground '{token.get('name')}' "
                        f"({fg_hex}) contrast vs {surface_name} ({bg_hex}) is {ratio:.2f}:1 < {min_contrast}:1"
                    )

    # Verify WearStatusPalette.kt OLED resolver constants match form-factor-tokens.v1.json
    resolver = wear.get("oledResolver", {})
    palette_float_checks = (
        ("MIN_AA_CONTRAST", resolver.get("minAaContrast")),
        ("MAX_CARD_LUMINANCE", resolver.get("maxCardLuminance")),
        ("MAX_CHIP_LUMINANCE", resolver.get("maxChipLuminance")),
        ("MAX_MUTED_LUMINANCE", resolver.get("maxMutedLuminance")),
    )
    for kotlin_name, expected in palette_float_checks:
        actual = _extract_kotlin_float_const(wear_palette_text, kotlin_name)
        if actual is None or expected is None or abs(actual - float(expected)) > 1e-6:
            errors.append(
                f"{WEAR_PALETTE_REL.as_posix()}: {kotlin_name}={actual!r} does not match "
                f"{FORM_FACTOR_CONTRACT_REL.as_posix()} oledResolver ({expected!r})"
            )

    # Verify GeneratedWearDesignTokens.kt defaults and 8 spacing constants
    actual_default_key = _extract_kotlin_string_const(wear_tokens_text, "DEFAULT_PALETTE_KEY")
    if actual_default_key != resolver.get("defaultPaletteKey"):
        errors.append(
            f"{WEAR_TOKENS_REL.as_posix()}: DEFAULT_PALETTE_KEY={actual_default_key!r} does not match "
            f"{FORM_FACTOR_CONTRACT_REL.as_posix()} ({resolver.get('defaultPaletteKey')!r})"
        )

    for kotlin_name, json_key in (
        ("OLED_BACKGROUND_ARGB", "oledBackgroundHex"),
        ("ON_LIGHT_ARGB", "onLightHex"),
        ("ON_DARK_ARGB", "onDarkHex"),
    ):
        actual_hex = _extract_kotlin_argb_hex(wear_tokens_text, kotlin_name)
        expected_hex = resolver.get(json_key)
        if actual_hex != expected_hex:
            errors.append(
                f"{WEAR_TOKENS_REL.as_posix()}: {kotlin_name}={actual_hex!r} does not match "
                f"{FORM_FACTOR_CONTRACT_REL.as_posix()} {json_key}={expected_hex!r}"
            )

    spacing = wear.get("spacingDp", {})
    spacing_map = (
        ("SCREEN_HORIZONTAL_PADDING_DP", "screenHorizontalPadding"),
        ("SCREEN_VERTICAL_PADDING_DP", "screenVerticalPadding"),
        ("LIST_ITEM_SPACING_DP", "listItemSpacing"),
        ("ACTION_ROW_SPACING_DP", "actionRowSpacing"),
        ("TILE_PILL_CORNER_RADIUS_DP", "tilePillCornerRadius"),
        ("TILE_PILL_HORIZONTAL_PADDING_DP", "tilePillHorizontalPadding"),
        ("TILE_PILL_VERTICAL_PADDING_DP", "tilePillVerticalPadding"),
        ("TILE_SPACER_DP", "tileSpacer"),
    )
    for kotlin_name, json_key in spacing_map:
        actual = _extract_kotlin_float_const(wear_tokens_text, kotlin_name)
        expected = spacing.get(json_key)
        if actual is None or expected is None or abs(actual - float(expected)) > 1e-6:
            errors.append(
                f"{WEAR_TOKENS_REL.as_posix()}: {kotlin_name}={actual!r} does not match "
                f"{FORM_FACTOR_CONTRACT_REL.as_posix()} spacingDp.{json_key}={expected!r}"
            )

    # Verify guardrail-contracts.v1.json inline exemption markers match ui_token_exemption_manifest.json
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    expected_markers = gr.get("exemptionCommentPrefixes", {}).get("android", {}).get("inlineMarkers")
    actual_markers = manifest.get("inline_exemption_markers")
    if expected_markers != actual_markers:
        errors.append(
            f"{EXEMPTION_MANIFEST_REL.as_posix()}: inline_exemption_markers diverges from "
            f"{GUARDRAIL_CONTRACT_REL.as_posix()}"
        )

    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify Wear OS form-factor tokens and guardrail contracts parity."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to repository root.",
    )
    args = parser.parse_args(argv)
    errors = check_repo(args.repo_root.resolve())
    if errors:
        print(
            f"[check_form_factor_tokens_parity] FAIL: {len(errors)} parity violation(s):",
            file=sys.stderr,
        )
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1
    print(
        "[check_form_factor_tokens_parity] OK: Wear OS dark-OLED palette (15 tokens), "
        "OLED resolver constants, 8 Wear spacing tokens, and guardrail exemption markers match synced contracts."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
