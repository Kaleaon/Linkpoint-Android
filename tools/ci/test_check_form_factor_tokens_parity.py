#!/usr/bin/env python3
"""Unit tests for tools/ci/check_form_factor_tokens_parity.py."""

from __future__ import annotations

import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_form_factor_tokens_parity as parity  # noqa: E402
import ui_semantic_token_invariants as invariants  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]


def _copy_minimal_repo(tmp_root: Path) -> None:
    for rel in (
        parity.FORM_FACTOR_CONTRACT_REL,
        parity.GUARDRAIL_CONTRACT_REL,
        parity.WEAR_PALETTE_REL,
        parity.WEAR_TOKENS_REL,
        parity.EXEMPTION_MANIFEST_REL,
    ):
        src = REPO_ROOT / rel
        dst = tmp_root / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)


class FormFactorTokensParityTests(unittest.TestCase):
    def test_live_repo_passes_parity(self) -> None:
        errors = parity.check_repo(REPO_ROOT)
        self.assertEqual(errors, [], msg="\n".join(errors))

    def test_ui_semantic_token_invariants_loads_synced_guardrail_contract(self) -> None:
        contract = invariants.load_guardrail_contracts(REPO_ROOT)
        self.assertIsNotNone(contract)
        assert contract is not None
        self.assertEqual(contract.get("id"), "linkpoint-guardrail-contracts-v1")
        manifest, errors = invariants.load_ui_token_exemption_manifest(
            REPO_ROOT / parity.EXEMPTION_MANIFEST_REL
        )
        self.assertEqual(errors, [])
        self.assertEqual(
            manifest.inline_exemption_markers,
            contract["exemptionCommentPrefixes"]["android"]["inlineMarkers"],
        )

    def test_fails_when_wear_oled_constant_diverges(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _copy_minimal_repo(root)
            palette_path = root / parity.WEAR_PALETTE_REL
            palette_path.write_text(
                palette_path.read_text(encoding="utf-8").replace(
                    "MAX_CARD_LUMINANCE = 0.035",
                    "MAX_CARD_LUMINANCE = 0.099",
                ),
                encoding="utf-8",
            )
            errors = parity.check_repo(root)
            self.assertTrue(
                any("MAX_CARD_LUMINANCE" in err for err in errors),
                msg=f"Expected MAX_CARD_LUMINANCE error, got: {errors}",
            )

    def test_fails_when_wear_spacing_token_diverges(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _copy_minimal_repo(root)
            tokens_path = root / parity.WEAR_TOKENS_REL
            tokens_path.write_text(
                tokens_path.read_text(encoding="utf-8").replace(
                    "SCREEN_HORIZONTAL_PADDING_DP: Float = 10f",
                    "SCREEN_HORIZONTAL_PADDING_DP: Float = 18f",
                ),
                encoding="utf-8",
            )
            errors = parity.check_repo(root)
            self.assertTrue(
                any("SCREEN_HORIZONTAL_PADDING_DP" in err for err in errors),
                msg=f"Expected SCREEN_HORIZONTAL_PADDING_DP error, got: {errors}",
            )

    def test_fails_when_wear_foreground_contrast_drops_below_aa(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _copy_minimal_repo(root)
            ff_path = root / parity.FORM_FACTOR_CONTRACT_REL
            ff = json.loads(ff_path.read_text(encoding="utf-8"))
            for token in ff["wearOs"]["palette"]:
                if token["name"] == "online":
                    token["hex"] = "#334455"
                    token["argb"] = "0xFF334455"
            ff_path.write_text(json.dumps(ff, indent=2), encoding="utf-8")
            errors = parity.check_repo(root)
            self.assertTrue(
                any("online" in err and "cardSurface" in err for err in errors),
                msg=f"Expected contrast error, got: {errors}",
            )

    def test_fails_when_guardrail_exemption_markers_diverge(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _copy_minimal_repo(root)
            gr_path = root / parity.GUARDRAIL_CONTRACT_REL
            gr = json.loads(gr_path.read_text(encoding="utf-8"))
            gr["exemptionCommentPrefixes"]["android"]["inlineMarkers"]["hardcoded_color"] = (
                "guardrail-allow-renamed"
            )
            gr_path.write_text(json.dumps(gr, indent=2), encoding="utf-8")
            errors = parity.check_repo(root)
            self.assertTrue(
                any("inline_exemption_markers" in err for err in errors),
                msg=f"Expected inline_exemption_markers error, got: {errors}",
            )


if __name__ == "__main__":
    unittest.main()
