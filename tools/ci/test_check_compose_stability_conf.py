#!/usr/bin/env python3
"""Unit tests for tools/ci/check_compose_stability_conf.py."""

from __future__ import annotations

import io
from pathlib import Path
import re
import sys
import tempfile
import unittest
from unittest import mock

CI_DIR = Path(__file__).resolve().parent
REPO_ROOT = CI_DIR.parents[1]
if str(CI_DIR) not in sys.path:
    sys.path.insert(0, str(CI_DIR))

from check_compose_stability_conf import (  # noqa: E402
    COMPOSE_CONSUMER_MODULES,
    INTENTIONAL_EXCLUSIONS,
    NON_COMPOSE_LIBRARY_MODULES,
    check_compose_stability,
    discover_compose_consumer_modules,
    is_package_level_wildcard,
    load_compose_stability_config,
    main,
    mask_kotlin_strings_and_comments,
)
from kotlin_lexing_helpers import (  # noqa: E402
    load_compose_stability_configs,
    strip_kotlin_comments_preserving_strings,
)


def _write_file(root: Path, rel_path: str, content: str) -> Path:
    path = root / rel_path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


class CheckComposeStabilityConfTest(unittest.TestCase):
    def test_is_package_level_wildcard_classification(self) -> None:
        self.assertTrue(is_package_level_wildcard("app.linkpoint.core.scene.*"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.viewer.world.*"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.core.**"))
        self.assertTrue(is_package_level_wildcard("app.linkpoint.core.*Foo"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.core.scene.SimObject"))
        self.assertFalse(is_package_level_wildcard("app.linkpoint.core.net.AutoReconnectState.*"))

    def test_rejects_package_level_wildcards_and_duplicates(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/scene/Vec3.kt",
                "package app.linkpoint.core.scene\ndata class Vec3(val x: Float)\n",
            )
            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "// comment",
                        "app.linkpoint.core.scene.*",
                        "app.linkpoint.core.scene.Vec3",
                        "app.linkpoint.core.scene.Vec3",
                        "",
                    ]
                ),
            )

            violations, _ = check_compose_stability(root, consumer_sources={})
            self.assertEqual(len(violations), 2)
            self.assertIn("forbidden package-level wildcard 'app.linkpoint.core.scene.*'", violations[0])
            self.assertIn("duplicate entry 'app.linkpoint.core.scene.Vec3'", violations[1])

    def test_rejects_stale_entries_and_wildcard_on_non_sealed_type(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/scene/Vec3.kt",
                "package app.linkpoint.core.scene\ndata class Vec3(val x: Float)\n",
            )
            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.core.scene.DeletedModel",
                        "app.linkpoint.core.scene.Vec3",
                        "app.linkpoint.core.scene.Vec3.*",
                    ]
                )
                + "\n",
            )

            violations, _ = check_compose_stability(root, consumer_sources={})
            self.assertEqual(len(violations), 2)
            self.assertIn("stale entry 'app.linkpoint.core.scene.DeletedModel'", violations[0])
            self.assertIn("targets non-sealed type 'app.linkpoint.core.scene.Vec3'", violations[1])

    def test_enforces_immutable_models_across_all_five_modules_and_app_wear(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/scene/CoreModels.kt",
                "\n".join(
                    [
                        "package app.linkpoint.core.scene",
                        "data class Vec3(val x: Float, val y: Float, val z: Float)",
                        "sealed class PickOutcome {",
                        "    data object Empty : PickOutcome()",
                        "    data class Hit(val pos: Vec3) : PickOutcome()",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "world/src/main/kotlin/app/linkpoint/viewer/world/WorldModels.kt",
                "package app.linkpoint.viewer.world\ndata class SavedVideoClip(val path: String)\n",
            )
            _write_file(
                root,
                "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/contracts/ContractModels.kt",
                "package app.linkpoint.viewer.contracts\nsealed interface HudKey { data class Id(val v: String) : HudKey }\n",
            )
            _write_file(
                root,
                "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/DataModels.kt",
                "package app.linkpoint.viewer.data\ndata class Bookmark(val url: String)\n",
            )
            _write_file(
                root,
                "media-audio/src/main/kotlin/app/linkpoint/viewer/chat/MediaModels.kt",
                "package app.linkpoint.viewer.chat\ndata class TranslationNote(val text: String)\n",
            )
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/wear/WearModels.kt",
                "package app.linkpoint.core.wear\ndata class WearSnapshot(val online: Int)\n",
            )
            _write_file(
                root,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/Screen.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.scene.PickOutcome",
                        "import app.linkpoint.core.scene.Vec3 as Vector3",
                        "import app.linkpoint.viewer.world.SavedVideoClip",
                        "import app.linkpoint.viewer.contracts.*",
                        "import app.linkpoint.viewer.data.Bookmark",
                        "import app.linkpoint.viewer.chat.TranslationNote",
                        "@Composable",
                        "fun Screen(",
                        "    pos: Vector3,",
                        "    outcome: PickOutcome,",
                        "    onShare: (SavedVideoClip) -> Unit,",
                        "    keys: List<HudKey>,",
                        "    bookmark: Bookmark?,",
                        "    note: TranslationNote,",
                        ") {}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "wear/src/main/kotlin/app/linkpoint/wear/WearScreen.kt",
                "\n".join(
                    [
                        "package app.linkpoint.wear",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.wear.WearSnapshot",
                        "@Composable",
                        "fun WearScreen(snapshot: WearSnapshot) {}",
                    ]
                )
                + "\n",
            )
            # Only list PickOutcome without its wildcard, and omit all others.
            _write_file(
                root,
                "compose_stability.conf",
                "app.linkpoint.core.scene.PickOutcome\n",
            )

            violations, _ = check_compose_stability(root)
            joined = "\n".join(violations)
            self.assertIn("missing sealed subtype wildcard 'app.linkpoint.core.scene.PickOutcome.*'", joined)
            self.assertIn("missing immutable :core data class 'app.linkpoint.core.scene.Vec3'", joined)
            self.assertIn("missing immutable :world data class 'app.linkpoint.viewer.world.SavedVideoClip'", joined)
            self.assertIn("missing immutable :viewer-contracts sealed interface 'app.linkpoint.viewer.contracts.HudKey'", joined)
            self.assertIn("missing immutable :viewer-data data class 'app.linkpoint.viewer.data.Bookmark'", joined)
            self.assertIn("missing immutable :media-audio data class 'app.linkpoint.viewer.chat.TranslationNote'", joined)
            self.assertIn("missing immutable :core data class 'app.linkpoint.core.wear.WearSnapshot'", joined)

            # Now list all of them properly (including sealed wildcards) and verify clean pass.
            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.core.scene.PickOutcome",
                        "app.linkpoint.core.scene.PickOutcome.*",
                        "app.linkpoint.core.scene.Vec3",
                        "app.linkpoint.core.wear.WearSnapshot",
                        "app.linkpoint.viewer.world.SavedVideoClip",
                        "app.linkpoint.viewer.contracts.HudKey",
                        "app.linkpoint.viewer.contracts.HudKey.*",
                        "app.linkpoint.viewer.data.Bookmark",
                        "app.linkpoint.viewer.chat.TranslationNote",
                    ]
                )
                + "\n",
            )
            violations_after, stats = check_compose_stability(root)
            self.assertEqual(violations_after, [])
            self.assertEqual(stats["used_immutable_models"], 7)

    def test_rejects_unsound_mutable_array_flow_channel_and_bitmap_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/model/BadModels.kt",
                "\n".join(
                    [
                        "package app.linkpoint.core.model",
                        "data class VarModel(var count: Int)",
                        "data class ByteArrayModel(val bytes: ByteArray)",
                        "data class GenericArrayModel(val items: Array<String>)",
                        "data class MutableListModel(val items: MutableList<String>)",
                        "data class FlowModel(val stream: StateFlow<Int>)",
                        "data class ChannelModel(val ch: ReceiveChannel<Int>)",
                        "data class BitmapModel(val image: Bitmap)",
                        "sealed interface MutableSealed {",
                        "    data class BadSub(var flag: Boolean) : MutableSealed",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.core.model.VarModel",
                        "app.linkpoint.core.model.ByteArrayModel",
                        "app.linkpoint.core.model.GenericArrayModel",
                        "app.linkpoint.core.model.MutableListModel",
                        "app.linkpoint.core.model.FlowModel",
                        "app.linkpoint.core.model.ChannelModel",
                        "app.linkpoint.core.model.BitmapModel",
                        "app.linkpoint.core.model.MutableSealed",
                        "app.linkpoint.core.model.MutableSealed.*",
                    ]
                )
                + "\n",
            )

            violations, _ = check_compose_stability(root, consumer_sources={})
            self.assertEqual(len(violations), 9)
            joined = "\n".join(violations)
            self.assertIn("mutable 'var' property", joined)
            self.assertIn("'ByteArray' property", joined)
            self.assertIn("Array<...> property", joined)
            self.assertIn("'MutableList' property", joined)
            self.assertIn("'StateFlow' property", joined)
            self.assertIn("'ReceiveChannel' property", joined)
            self.assertIn("'Bitmap' property", joined)

    def test_ignores_helper_methods_companion_objects_and_comments_for_immutability(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/scene/ImmutableWithHelpers.kt",
                "\n".join(
                    [
                        "package app.linkpoint.core.scene",
                        "// var x: ByteArray Bitmap StateFlow",
                        "data class ImmutableWithHelpers(val id: String) {",
                        "    init {",
                        "        var local = 0",
                        "    }",
                        "    fun encode(): ByteArray {",
                        "        val out = ByteArray(4)",
                        "        return out",
                        "    }",
                        "    fun toBytesExpr(): ByteArray = ByteArray(0)",
                        "    companion object {",
                        "        var cache: MutableMap<String, Bitmap> = HashMap()",
                        "    }",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "compose_stability.conf",
                "app.linkpoint.core.scene.ImmutableWithHelpers\n",
            )

            violations, _ = check_compose_stability(root, consumer_sources={})
            self.assertEqual(violations, [])

    def test_intentional_exclusions_are_rejected_if_listed_and_skipped_when_used(self) -> None:
        # Preserve all 10 documented exclusions from compose_stability.conf
        for fqn in (
            "app.linkpoint.core.model.AbuseReportRequest",
            "app.linkpoint.core.model.TerrainInfo",
            "app.linkpoint.core.model.RegionInfo",
            "app.linkpoint.core.model.InventoryState",
            "app.linkpoint.core.model.ParcelOverlayGrid",
            "app.linkpoint.viewer.world.ReplayMicroVideoClip",
            "app.linkpoint.viewer.data.OutfitAppearanceSnapshot",
            "app.linkpoint.viewer.data.SnapshotAttachment",
            "app.linkpoint.viewer.data.SafDocumentReadResult",
            "app.linkpoint.viewer.data.DecodedMapTile",
        ):
            self.assertIn(fqn, INTENTIONAL_EXCLUSIONS)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/model/RegionInfo.kt",
                "package app.linkpoint.core.model\ndata class RegionInfo(val name: String)\n",
            )
            consumer = {
                "app/src/main/kotlin/app/linkpoint/viewer/ui/MapScreen.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "import androidx.compose.runtime.Composable\n"
                    "import app.linkpoint.core.model.RegionInfo\n"
                    "@Composable fun MapScreen(region: RegionInfo) {}\n"
                )
            }
            # Omitting RegionInfo from compose_stability.conf must pass cleanly.
            _write_file(root, "compose_stability.conf", "// empty\n")
            violations_omitted, _ = check_compose_stability(root, consumer_sources=consumer)
            self.assertEqual(violations_omitted, [])

            # Listing RegionInfo in compose_stability.conf must be rejected.
            _write_file(root, "compose_stability.conf", "app.linkpoint.core.model.RegionInfo\n")
            violations_listed, _ = check_compose_stability(root, consumer_sources=consumer)
            self.assertEqual(len(violations_listed), 1)
            self.assertIn("intentionally excluded class 'app.linkpoint.core.model.RegionInfo'", violations_listed[0])

    def test_detects_nested_immutable_models_and_qualified_references(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/scene/MediaPlayback.kt",
                "\n".join(
                    [
                        "package app.linkpoint.core.scene",
                        "object ObjectMediaPlayback {",
                        "    var internalCounter: Int = 0",
                        "    data class MediaImplState(val url: String, val playing: Boolean)",
                        "    sealed interface TapOutcome {",
                        "        data object Ignore : TapOutcome",
                        "        data class Focus(val face: Int) : TapOutcome",
                        "    }",
                        "    private data class HiddenState(val id: Int)",
                        "    internal data class InternalState(val id: Int)",
                        "}",
                        "class Container {",
                        "    data class DirectImportState(val label: String)",
                        "    data class WildcardState(val code: Int)",
                        "    data class AliasedState(val flag: Boolean)",
                        "}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/MediaSheet.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.scene.ObjectMediaPlayback",
                        "import app.linkpoint.core.scene.Container as Box",
                        "import app.linkpoint.core.scene.Container.DirectImportState",
                        "import app.linkpoint.core.scene.Container.*",
                        "@Composable",
                        "fun MediaSheet(",
                        "    mediaImpl: ObjectMediaPlayback.MediaImplState?,",
                        "    outcome: ObjectMediaPlayback.TapOutcome,",
                        "    direct: DirectImportState,",
                        "    wildcard: WildcardState,",
                        "    aliased: Box.AliasedState,",
                        ") {}",
                    ]
                )
                + "\n",
            )
            _write_file(root, "compose_stability.conf", "// empty\n")

            violations, _ = check_compose_stability(root)
            joined = "\n".join(violations)
            self.assertIn(
                "missing immutable :core data class 'app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState'",
                joined,
            )
            self.assertIn(
                "missing immutable :core sealed interface 'app.linkpoint.core.scene.ObjectMediaPlayback.TapOutcome'",
                joined,
            )
            self.assertIn(
                "missing immutable :core data class 'app.linkpoint.core.scene.Container.DirectImportState'",
                joined,
            )
            self.assertIn(
                "missing immutable :core data class 'app.linkpoint.core.scene.Container.WildcardState'",
                joined,
            )
            self.assertIn(
                "missing immutable :core data class 'app.linkpoint.core.scene.Container.AliasedState'",
                joined,
            )
            self.assertNotIn("HiddenState", joined)
            self.assertNotIn("InternalState", joined)

            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState",
                        "app.linkpoint.core.scene.ObjectMediaPlayback.TapOutcome",
                        "app.linkpoint.core.scene.ObjectMediaPlayback.TapOutcome.*",
                        "app.linkpoint.core.scene.Container.DirectImportState",
                        "app.linkpoint.core.scene.Container.WildcardState",
                        "app.linkpoint.core.scene.Container.AliasedState",
                    ]
                )
                + "\n",
            )
            violations_after, stats = check_compose_stability(root)
            self.assertEqual(violations_after, [])
            self.assertEqual(stats["used_immutable_models"], 5)

    def test_rejects_nested_unsound_models_if_listed_and_skips_when_omitted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/scene/NestedUnsound.kt",
                "\n".join(
                    [
                        "package app.linkpoint.core.scene",
                        "object Holder {",
                        "    data class MutableState(var playing: Boolean)",
                        "    data class ArrayPayload(val bytes: ByteArray)",
                        "    sealed interface BadNestedSealed {",
                        "        data class Dirty(var flag: Boolean) : BadNestedSealed",
                        "    }",
                        "}",
                    ]
                )
                + "\n",
            )
            consumer = {
                "app/src/main/kotlin/app/linkpoint/viewer/ui/HolderScreen.kt": (
                    "package app.linkpoint.viewer.ui\n"
                    "import androidx.compose.runtime.Composable\n"
                    "import app.linkpoint.core.scene.Holder\n"
                    "@Composable fun HolderScreen(\n"
                    "    s: Holder.MutableState,\n"
                    "    p: Holder.ArrayPayload,\n"
                    "    b: Holder.BadNestedSealed,\n"
                    ") {}\n"
                )
            }

            # Unsound nested models must not be required when omitted.
            _write_file(root, "compose_stability.conf", "// empty\n")
            violations_omitted, _ = check_compose_stability(root, consumer_sources=consumer)
            self.assertEqual(violations_omitted, [])

            # Listing unsound nested models must be rejected.
            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.core.scene.Holder.MutableState",
                        "app.linkpoint.core.scene.Holder.ArrayPayload",
                        "app.linkpoint.core.scene.Holder.BadNestedSealed",
                        "app.linkpoint.core.scene.Holder.BadNestedSealed.*",
                    ]
                )
                + "\n",
            )
            violations_listed, _ = check_compose_stability(root, consumer_sources=consumer)
            self.assertEqual(len(violations_listed), 4)
            joined = "\n".join(violations_listed)
            self.assertIn("app.linkpoint.core.scene.Holder.MutableState", joined)
            self.assertIn("mutable 'var' property", joined)
            self.assertIn("app.linkpoint.core.scene.Holder.ArrayPayload", joined)
            self.assertIn("'ByteArray' property", joined)
            self.assertIn("app.linkpoint.core.scene.Holder.BadNestedSealed", joined)

    def test_cli_main_and_live_repository_pass(self) -> None:
        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()
        with mock.patch("sys.stdout", stdout_buf), mock.patch("sys.stderr", stderr_buf):
            code = main(["--repo-root", str(REPO_ROOT)])
        self.assertEqual(code, 0, msg=stderr_buf.getvalue())
        self.assertIn("[check_compose_stability_conf] OK:", stdout_buf.getvalue())

        entries = {e for _, _, e in load_compose_stability_configs(REPO_ROOT)}
        for key_model in (
            "app.linkpoint.core.model.StarterOutfitEntry",
            "app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState",
            "app.linkpoint.core.scene.Vec3",
            "app.linkpoint.core.scene.SimObject",
            "app.linkpoint.core.login.Grid",
            "app.linkpoint.core.tools.SlurlDestination",
            "app.linkpoint.core.net.MapBlockInfo",
            "app.linkpoint.core.tools.ContactSet",
            "app.linkpoint.core.scene.PickHit",
            "app.linkpoint.core.mcp.QuickRoutine",
            "app.linkpoint.core.scene.AvatarComplexityReport",
            "app.linkpoint.viewer.world.BuildStudioPreFlightDecision",
            "app.linkpoint.viewer.world.SavedVideoClip",
            "app.linkpoint.viewer.CacheOperationState",
            "app.linkpoint.viewer.CacheOperationState.*",
            "app.linkpoint.viewer.ChatConversationKey",
            "app.linkpoint.viewer.ChatConversationKey.*",
            "app.linkpoint.viewer.ChatDraftKey",
            "app.linkpoint.viewer.ChatDraftKey.*",
            "app.linkpoint.viewer.CompanionStartResult",
            "app.linkpoint.viewer.CompanionStartResult.*",
            "app.linkpoint.viewer.LocalGridStatus",
            "app.linkpoint.viewer.LocalGridStatus.*",
            "app.linkpoint.viewer.theme.CustomTheme",
        ):
            self.assertIn(key_model, entries)

    def test_enforces_viewer_host_immutable_models_and_excludes_unsound_types(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "viewer-host/src/main/kotlin/app/linkpoint/viewer/ViewerHostModels.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer",
                        "data class DisconnectNotice(val message: String)",
                        "sealed interface LocalGridStatus {",
                        "    data object Idle : LocalGridStatus",
                        "    data class Ready(val name: String) : LocalGridStatus",
                        "}",
                        "data class McpUiCaptureResult(val pngBytes: ByteArray)",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "app/src/main/kotlin/app/linkpoint/viewer/ui/HostBanner.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.viewer.DisconnectNotice",
                        "import app.linkpoint.viewer.LocalGridStatus",
                        "import app.linkpoint.viewer.McpUiCaptureResult",
                        "@Composable",
                        "fun HostBanner(",
                        "    notice: DisconnectNotice,",
                        "    status: LocalGridStatus,",
                        "    capture: McpUiCaptureResult?,",
                        ") {}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "compose_stability.conf",
                "app.linkpoint.viewer.LocalGridStatus\n",
            )

            violations, _ = check_compose_stability(root)
            joined = "\n".join(violations)
            self.assertEqual(len(violations), 2, msg=joined)
            self.assertIn(
                "missing immutable :viewer-host data class 'app.linkpoint.viewer.DisconnectNotice'",
                joined,
            )
            self.assertIn(
                "missing sealed subtype wildcard 'app.linkpoint.viewer.LocalGridStatus.*'",
                joined,
            )
            self.assertNotIn("McpUiCaptureResult", joined)

            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.viewer.DisconnectNotice",
                        "app.linkpoint.viewer.LocalGridStatus",
                        "app.linkpoint.viewer.LocalGridStatus.*",
                    ]
                )
                + "\n",
            )
            violations_after, stats = check_compose_stability(root)
            self.assertEqual(violations_after, [])
            self.assertEqual(stats["used_immutable_models"], 2)

            # Listing array-backed :viewer-host model must be rejected.
            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.viewer.DisconnectNotice",
                        "app.linkpoint.viewer.LocalGridStatus",
                        "app.linkpoint.viewer.LocalGridStatus.*",
                        "app.linkpoint.viewer.McpUiCaptureResult",
                    ]
                )
                + "\n",
            )
            violations_unsound, _ = check_compose_stability(root)
            self.assertEqual(len(violations_unsound), 1)
            self.assertIn("app.linkpoint.viewer.McpUiCaptureResult", violations_unsound[0])
            self.assertIn("'ByteArray' property", violations_unsound[0])

    def test_settings_gradle_non_compose_library_modules_are_registered(self) -> None:
        settings_text = mask_kotlin_strings_and_comments(
            (REPO_ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
        )
        raw_settings = (REPO_ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
        # Extract included module names from non-commented lines.
        included_modules: list[str] = []
        for raw_line, masked_line in zip(raw_settings.splitlines(), settings_text.splitlines()):
            if "include(" not in masked_line:
                continue
            for match in re.finditer(r'include\(\s*"(:[^"]+)"\s*\)', raw_line):
                included_modules.append(match.group(1))

        self.assertIn(":viewer-host", included_modules)

        non_library_modules = {":app", ":wear", ":mockgrid", ":macrobenchmark"}
        expected_non_compose_libraries: dict[str, Path] = {}
        for module_name in included_modules:
            if module_name in non_library_modules:
                continue
            module_dir_name = module_name.lstrip(":").replace(":", "/")
            build_file = REPO_ROOT / module_dir_name / "build.gradle.kts"
            kotlin_src_rel = Path(module_dir_name) / "src/main/kotlin"
            if not build_file.is_file() or not (REPO_ROOT / kotlin_src_rel).is_dir():
                continue
            build_text = build_file.read_text(encoding="utf-8")
            build_masked = mask_kotlin_strings_and_comments(build_text)
            is_library = bool(
                re.search(
                    r"\b(?:libs\.plugins\.(?:android\.library|kotlin\.jvm)"
                    r"|com\.android\.library|org\.jetbrains\.kotlin\.jvm)\b",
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
            if is_library and not uses_compose:
                expected_non_compose_libraries[module_name] = kotlin_src_rel

        registered = dict(NON_COMPOSE_LIBRARY_MODULES)
        missing = sorted(set(expected_non_compose_libraries) - set(registered))
        self.assertEqual(
            missing,
            [],
            msg=(
                f"Non-Compose library module(s) from settings.gradle.kts missing from "
                f"NON_COMPOSE_LIBRARY_MODULES: {missing}"
            ),
        )
        for module_name, expected_rel_path in expected_non_compose_libraries.items():
            self.assertEqual(registered[module_name], expected_rel_path)
        for excluded_module in non_library_modules:
            self.assertNotIn(excluded_module, registered)

    def test_scans_extracted_and_discovered_compose_library_modules(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/model/ExtractedModels.kt",
                "\n".join(
                    [
                        "package app.linkpoint.core.model",
                        "data class ComponentBadgeModel(val label: String)",
                        "data class SettingsOptionModel(val key: String)",
                        "data class BuildStudioBrushModel(val radius: Float)",
                        "data class FutureModuleCardModel(val title: String)",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/BadgeChip.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui.components",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.model.ComponentBadgeModel",
                        "@Composable",
                        "fun BadgeChip(model: ComponentBadgeModel) {}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SettingsRow.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.model.SettingsOptionModel",
                        "@Composable",
                        "fun SettingsRow(option: SettingsOptionModel) {}",
                    ]
                )
                + "\n",
            )
            _write_file(
                root,
                "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BrushPanel.kt",
                "\n".join(
                    [
                        "package app.linkpoint.viewer.ui",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.model.BuildStudioBrushModel",
                        "@Composable",
                        "fun BrushPanel(brush: BuildStudioBrushModel) {}",
                    ]
                )
                + "\n",
            )
            # Also verify a newly added Compose module in settings.gradle.kts is discovered dynamically.
            _write_file(
                root,
                "settings.gradle.kts",
                'include(":core")\ninclude(":feature-future-ui")\n',
            )
            _write_file(
                root,
                "feature-future-ui/build.gradle.kts",
                "plugins {\n    alias(libs.plugins.android.library)\n    alias(libs.plugins.kotlin.compose)\n}\n",
            )
            _write_file(
                root,
                "feature-future-ui/src/main/kotlin/app/linkpoint/feature/future/FutureCard.kt",
                "\n".join(
                    [
                        "package app.linkpoint.feature.future",
                        "import androidx.compose.runtime.Composable",
                        "import app.linkpoint.core.model.FutureModuleCardModel",
                        "@Composable",
                        "fun FutureCard(card: FutureModuleCardModel) {}",
                    ]
                )
                + "\n",
            )
            _write_file(root, "compose_stability.conf", "// empty\n")

            discovered = dict(discover_compose_consumer_modules(root))
            self.assertIn(":feature-future-ui", discovered)

            violations, _ = check_compose_stability(root)
            joined = "\n".join(violations)
            self.assertEqual(len(violations), 4, msg=joined)
            self.assertIn("app.linkpoint.core.model.ComponentBadgeModel", joined)
            self.assertIn("app.linkpoint.core.model.SettingsOptionModel", joined)
            self.assertIn("app.linkpoint.core.model.BuildStudioBrushModel", joined)
            self.assertIn("app.linkpoint.core.model.FutureModuleCardModel", joined)

            _write_file(
                root,
                "compose_stability.conf",
                "\n".join(
                    [
                        "app.linkpoint.core.model.ComponentBadgeModel",
                        "app.linkpoint.core.model.SettingsOptionModel",
                        "app.linkpoint.core.model.BuildStudioBrushModel",
                        "app.linkpoint.core.model.FutureModuleCardModel",
                    ]
                )
                + "\n",
            )
            violations_after, stats = check_compose_stability(root)
            self.assertEqual(violations_after, [])
            self.assertEqual(stats["consumer_files"], 4)
            self.assertEqual(stats["used_immutable_models"], 4)

    def test_settings_gradle_compose_consumer_modules_are_registered(self) -> None:
        raw_settings = (REPO_ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
        settings_text = mask_kotlin_strings_and_comments(raw_settings)
        included_modules: list[str] = []
        for raw_line, masked_line in zip(raw_settings.splitlines(), settings_text.splitlines()):
            if "include(" not in masked_line:
                continue
            for match in re.finditer(r'include\(\s*"(:[^"]+)"\s*\)', raw_line):
                included_modules.append(match.group(1))

        expected_compose_consumers: dict[str, Path] = {}
        for module_name in included_modules:
            module_dir_name = module_name.lstrip(":").replace(":", "/")
            build_file = REPO_ROOT / module_dir_name / "build.gradle.kts"
            kotlin_src_rel = Path(module_dir_name) / "src/main/kotlin"
            if not build_file.is_file() or not (REPO_ROOT / kotlin_src_rel).is_dir():
                continue
            build_text = build_file.read_text(encoding="utf-8")
            build_masked = mask_kotlin_strings_and_comments(build_text)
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
            if uses_compose:
                expected_compose_consumers[module_name] = kotlin_src_rel

        registered = dict(COMPOSE_CONSUMER_MODULES)
        missing = sorted(set(expected_compose_consumers) - set(registered))
        self.assertEqual(
            missing,
            [],
            msg=(
                f"Compose consumer module(s) from settings.gradle.kts missing from "
                f"COMPOSE_CONSUMER_MODULES: {missing}"
            ),
        )
        for module_name, expected_rel_path in expected_compose_consumers.items():
            self.assertEqual(registered[module_name], expected_rel_path)

    def test_split_layout_enforces_module_ownership_and_cross_file_duplicates(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_file(
                root,
                "core/src/main/kotlin/app/linkpoint/core/model/CoreModel.kt",
                "package app.linkpoint.core.model\ndata class CoreModel(val id: Int)\n",
            )
            _write_file(
                root,
                "world/src/main/kotlin/app/linkpoint/viewer/world/WorldModel.kt",
                "package app.linkpoint.viewer.world\ndata class WorldModel(val label: String)\n",
            )
            _write_file(
                root,
                "config/compose-stability/core.conf",
                "app.linkpoint.core.model.CoreModel\napp.linkpoint.viewer.world.WorldModel\n",
            )
            _write_file(
                root,
                "config/compose-stability/world.conf",
                "app.linkpoint.viewer.world.WorldModel\n",
            )
            violations, _ = check_compose_stability(root, consumer_sources={})
            joined = "\n".join(violations)
            self.assertIn("module ownership mismatch", joined)
            self.assertIn("config/compose-stability/world.conf", joined)
            self.assertIn("duplicate entry 'app.linkpoint.viewer.world.WorldModel'", joined)


if __name__ == "__main__":
    unittest.main()
