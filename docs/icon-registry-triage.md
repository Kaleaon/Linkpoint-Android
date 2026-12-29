# Android Material Icon Registry Triage

This document catalogs Android Material icon names currently used under `app/src/main/kotlin/app/linkpoint/viewer/ui/` that sit outside `app/src/main/design-tokens/icon-registry.v1.json` (317 canonical semantic keys).

Before migrating a screen from the shrinking `tools/ci/raw_material_icons_allowlist/` shards to `LinkpointIcons`, triage any out-of-registry icon it uses into one of three buckets:

1. **Consolidate to an existing canonical `LinkpointIcons` key** (synonyms or non-Filled variants).
2. **Keep LTR-locked spatial controls** (`LayoutDirection.Ltr` strafe/axis controls that must never mirror in RTL).
3. **Propose an upstream addition to `linkpoint-design/docs/icon-registry.v1.json`** and re-sync `app/src/main/design-tokens/icon-registry.v1.json` + `./gradlew :app:generateDesignTokens`.

- **Remaining raw Material `Icons.*` sites in UI**: 13 across 9 allowlist shards (3 unique LTR-locked spatial icons [13 sites], 0 non-LTR icons; 3,314 `LinkpointIcons` references, 99.61% adoption, 0 allowlist slack; 0 raw sites in `:viewer-ui-state`)
- **Wave 1 (Completed)**: Registered top 15 non-LTR icons (`Clear`, `Place`, `Stop`, `ExpandMore`, `ErrorOutline`, `ExpandLess`, `CloudUpload`, `Chat`, `CameraAlt`, `OpenInNew`, `CheckCircle`, `DeleteSweep`, `RemoveCircleOutline`, `QrCode2`, `Public`), migrating 342 sites, retiring 38 allowlist shards, and clearing the 2-site slack in `AssetUploadPreviewCards.kt`.
- **Wave 2 (Completed)**: Registered 25 triaged non-LTR icons (`Animation`, `ArrowDownward`, `ArrowDropDown`, `BugReport`, `RestartAlt`, `CenterFocusStrong`, `DeleteOutline`, `Security`, `TouchApp`, `ViewInAr`, `MicOff`, `AttachMoney`, `Call`, `PhotoLibrary`, `RecordVoiceOver`, `Gamepad`, `ArrowForward` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `ArrowUpward`, `GraphicEq`, `LockOpen`, `QrCodeScanner`, `BookmarkAdd`, `EventSeat`, `Gavel`, `Pause`), migrating 228 sites across 111 UI files and retiring 38 allowlist shards (520 -> 292 raw sites, 170 -> 132 shards, 0 slack).
- **Wave 3 (Completed)**: Registered 24 triaged non-LTR icons (`ShoppingCart`, `Badge`, `Brush`, `ContentPaste`, `Face`, `MusicNote`, `NoteAdd` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `SelectAll`, `SmartToy`, `Sort` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `ViewList` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `WarningAmber`, `AddBox`, `AddCircleOutline`, `AddLocationAlt`, `Cameraswitch`, `CloudDone`, `HealthAndSafety`, `Landscape`, `OpenInFull`, `Redo` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `TravelExplore`, `Upload`, `People`), migrating 95 sites across 61 `:app` UI files and all 4 sites in `:viewer-ui-state` (`NavigationModel.kt`, `SplitCockpitPane.kt`), retiring 28 allowlist shards (248 -> 153 raw `:app` sites, 117 -> 89 shards, 0 slack), and extending CI rule 13 in `tools/ci/check_kotlin_source_invariants.py` to enforce zero raw `Icons.*` in `:viewer-ui-state` and zero excess budget slack across all shards.
- **Wave 4 (Completed)**: Registered all 90 remaining non-LTR icons (including 9 `AutoMirrored.Filled` icons with `mirrorInRtl: true`: `AlignHorizontalLeft`, `AlignHorizontalRight`, `CallMade`, `CallReceived`, `HelpOutline`, `LabelOff`, `PlaylistAdd`, `Reply`, `RotateRight`), migrating all 135 remaining non-LTR sites across 83 `:app` UI files (plus stale Material icon import cleanup in `VoiceAudioOutputSection.kt`), retiring 81 allowlist shards (148 -> 13 raw `:app` sites, 90 -> 9 shards, 0 slack, 99.61% adoption).
- **Highest remaining single-file concentrations (LTR-locked spatial controls only)**: `WorldMovementPadOverlay.kt` (3), `WorldTouchCockpit.kt` (3), `InventoryActionSheetRows.kt` (1), `InventoryLinkManagerSheet.kt` (1), `PhototoolsDrawer.kt` (1), `PresenceAndLogsUi.kt` (1), `WardrobeLayerPickerSheet.kt` (1), `WorldHudTopOverlay.kt` (1), `WornAttachmentActionSheet.kt` (1).

## 1. Synonyms & Non-Filled Variants (Consolidate Immediately)

All documented synonyms below are enforced by `DOCUMENTED_SYNONYM_MAP` in `tools/ci/migrate_linkpoint_icons.py` (0 remaining sites in UI).

| Material Icon | Remaining Call Sites | Triage Disposition |
| --- | ---: | --- |
| `ChevronRight` | 0 | Use `LinkpointIcons.Nav.ChevronRight` (`AutoMirrored.Filled.KeyboardArrowRight`) |
| `ExitToApp` | 0 | Use `LinkpointIcons.System.Logout` (`AutoMirrored.Filled.Logout`) |
| `OutlinedPerson` | 0 | Use `LinkpointIcons.Avatar.Profile` with surface/primary tint differentiation |
| `StarBorder` | 0 | Use `LinkpointIcons.Action.Favorite` with surface/primary tint differentiation |
| `StarOutline` | 0 | Use `LinkpointIcons.Action.Favorite` with surface/primary tint differentiation |

## 2. Spatial / LTR-Locked Controls (Final Disposition: Preserve `LayoutDirection.Ltr`)

Final disposition: keep these three spatial controls unmirrored in RTL locales (do not auto-mirror; if ever added to `icon-registry.v1.json`, they must explicitly set `mirrorInRtl: false` and `family: "Filled"`).

| Material Icon | Call Sites | Final Disposition |
| --- | ---: | --- |
| `KeyboardDoubleArrowLeft` | 2 | Preserve explicit `LayoutDirection.Ltr` spatial semantics (do not RTL-mirror) |
| `KeyboardDoubleArrowRight` | 2 | Preserve explicit `LayoutDirection.Ltr` spatial semantics (do not RTL-mirror) |
| `SwapHoriz` | 9 | Preserve explicit `LayoutDirection.Ltr` spatial semantics (do not RTL-mirror) |

## 3. Wave 2 — 25 Non-LTR Icons Migrated (Completed; 228 sites migrated, 38 shards retired)

All 25 triaged Wave 2 icons are registered in `app/src/main/design-tokens/icon-registry.v1.json` (178 -> 203 canonical semantic keys) and migrated to `LinkpointIcons` (0 remaining raw UI sites).

| Material Icon | Remaining Call Sites | Canonical `LinkpointIcons` Mapping |
| --- | ---: | --- |
| `Animation` | 0 | `LinkpointIcons.Avatar.Animation` (`Filled`, `mirrorInRtl: false`) |
| `ArrowDownward` | 0 | `LinkpointIcons.Nav.ArrowDownward` (`Filled`, `mirrorInRtl: false`) |
| `ArrowDropDown` | 0 | `LinkpointIcons.Nav.ArrowDropDown` (`Filled`, `mirrorInRtl: false`) |
| `BugReport` | 0 | `LinkpointIcons.System.BugReport` (`Filled`, `mirrorInRtl: false`) |
| `RestartAlt` | 0 | `LinkpointIcons.Action.Restart` (`Filled`, `mirrorInRtl: false`) |
| `CenterFocusStrong` | 0 | `LinkpointIcons.World.FocusCamera` (`Filled`, `mirrorInRtl: false`) |
| `DeleteOutline` | 0 | `LinkpointIcons.Action.DeleteOutline` (`Filled`, `mirrorInRtl: false`) |
| `Security` | 0 | `LinkpointIcons.System.Security` (`Filled`, `mirrorInRtl: false`) |
| `TouchApp` | 0 | `LinkpointIcons.Action.TouchInteract` (`Filled`, `mirrorInRtl: false`) |
| `ViewInAr` | 0 | `LinkpointIcons.World.Object3d` (`Filled`, `mirrorInRtl: false`) |
| `MicOff` | 0 | `LinkpointIcons.Media.VoiceMicOff` (`Filled`, `mirrorInRtl: false`) |
| `AttachMoney` | 0 | `LinkpointIcons.World.PayLinden` (`Filled`, `mirrorInRtl: false`) |
| `Call` | 0 | `LinkpointIcons.Comms.VoiceCall` (`Filled`, `mirrorInRtl: false`) |
| `PhotoLibrary` | 0 | `LinkpointIcons.Media.PhotoLibrary` (`Filled`, `mirrorInRtl: false`) |
| `RecordVoiceOver` | 0 | `LinkpointIcons.Comms.VoiceSpeaking` (`Filled`, `mirrorInRtl: false`) |
| `Gamepad` | 0 | `LinkpointIcons.System.Gamepad` (`Filled`, `mirrorInRtl: false`) |
| `ArrowForward` | 0 | `LinkpointIcons.Nav.Forward` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `ArrowUpward` | 0 | `LinkpointIcons.Nav.ArrowUpward` (`Filled`, `mirrorInRtl: false`) |
| `GraphicEq` | 0 | `LinkpointIcons.Media.AudioEqualizer` (`Filled`, `mirrorInRtl: false`) |
| `LockOpen` | 0 | `LinkpointIcons.System.Unlocked` (`Filled`, `mirrorInRtl: false`) |
| `QrCodeScanner` | 0 | `LinkpointIcons.Action.QrScan` (`Filled`, `mirrorInRtl: false`) |
| `BookmarkAdd` | 0 | `LinkpointIcons.World.BookmarkAdd` (`Filled`, `mirrorInRtl: false`) |
| `EventSeat` | 0 | `LinkpointIcons.Avatar.SitTarget` (`Filled`, `mirrorInRtl: false`) |
| `Gavel` | 0 | `LinkpointIcons.System.Moderation` (`Filled`, `mirrorInRtl: false`) |
| `Pause` | 0 | `LinkpointIcons.Media.Pause` (`Filled`, `mirrorInRtl: false`) |

## 4. Wave 3 — 24 Non-LTR Icons Migrated (Completed; 99 sites migrated, 28 shards retired)

All 24 triaged Wave 3 icons are registered in `app/src/main/design-tokens/icon-registry.v1.json` (203 -> 227 canonical semantic keys) and migrated to `LinkpointIcons` across `:app` UI (95 sites) and `:viewer-ui-state` (4 sites), with 0 remaining raw sites and 0 allowlist slack.

| Material Icon | Remaining Call Sites | Canonical `LinkpointIcons` Mapping |
| --- | ---: | --- |
| `ShoppingCart` | 0 | `LinkpointIcons.Inventory.ShoppingCart` (`Filled`, `mirrorInRtl: false`) |
| `Badge` | 0 | `LinkpointIcons.Avatar.Badge` (`Filled`, `mirrorInRtl: false`) |
| `Brush` | 0 | `LinkpointIcons.Action.Brush` (`Filled`, `mirrorInRtl: false`) |
| `ContentPaste` | 0 | `LinkpointIcons.Action.Paste` (`Filled`, `mirrorInRtl: false`) |
| `Face` | 0 | `LinkpointIcons.Avatar.Face` (`Filled`, `mirrorInRtl: false`) |
| `MusicNote` | 0 | `LinkpointIcons.Media.MusicNote` (`Filled`, `mirrorInRtl: false`) |
| `NoteAdd` | 0 | `LinkpointIcons.Inventory.NoteAdd` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `SelectAll` | 0 | `LinkpointIcons.Action.SelectAll` (`Filled`, `mirrorInRtl: false`) |
| `SmartToy` | 0 | `LinkpointIcons.System.AutomationBot` (`Filled`, `mirrorInRtl: false`) |
| `Sort` | 0 | `LinkpointIcons.Action.Sort` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `ViewList` | 0 | `LinkpointIcons.Layout.ViewList` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `WarningAmber` | 0 | `LinkpointIcons.Status.WarningAmber` (`Filled`, `mirrorInRtl: false`) |
| `AddBox` | 0 | `LinkpointIcons.Action.AddBox` (`Filled`, `mirrorInRtl: false`) |
| `AddCircleOutline` | 0 | `LinkpointIcons.Action.AddCircleOutline` (`Filled`, `mirrorInRtl: false`) |
| `AddLocationAlt` | 0 | `LinkpointIcons.World.AddLocation` (`Filled`, `mirrorInRtl: false`) |
| `Cameraswitch` | 0 | `LinkpointIcons.Media.CameraSwitch` (`Filled`, `mirrorInRtl: false`) |
| `CloudDone` | 0 | `LinkpointIcons.Status.CloudSynced` (`Filled`, `mirrorInRtl: false`) |
| `HealthAndSafety` | 0 | `LinkpointIcons.Status.HealthSafety` (`Filled`, `mirrorInRtl: false`) |
| `Landscape` | 0 | `LinkpointIcons.World.ParcelLandscape` (`Filled`, `mirrorInRtl: false`) |
| `OpenInFull` | 0 | `LinkpointIcons.Layout.OpenInFull` (`Filled`, `mirrorInRtl: false`) |
| `Redo` | 0 | `LinkpointIcons.Action.Redo` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `TravelExplore` | 0 | `LinkpointIcons.World.TravelExplore` (`Filled`, `mirrorInRtl: false`) |
| `Upload` | 0 | `LinkpointIcons.Action.Upload` (`Filled`, `mirrorInRtl: false`) |
| `People` | 0 | `LinkpointIcons.Avatar.People` (`Filled`, `mirrorInRtl: false`) |

## 5. Wave 4 — 90 Non-LTR Domain Icons Migrated (Completed; 135 sites migrated, 81 shards retired)

All 90 triaged Wave 4 non-LTR icons are registered in `app/src/main/design-tokens/icon-registry.v1.json` (227 -> 317 canonical semantic keys; 23 -> 32 RTL-mirrored icons) and migrated to `LinkpointIcons` across `:app` UI (135 remaining sites across 83 UI files, plus stale Material icon import cleanup in `VoiceAudioOutputSection.kt`), retiring 81 allowlist shards and leaving only the 9 LTR-locked spatial control shards (13 sites, 0 slack).

| Material Icon | Remaining Call Sites | Canonical `LinkpointIcons` Mapping |
| --- | ---: | --- |
| `AutoFixHigh` | 0 | `LinkpointIcons.Action.AutoFix` (`Filled`, `mirrorInRtl: false`) |
| `CalendarMonth` | 0 | `LinkpointIcons.World.Calendar` (`Filled`, `mirrorInRtl: false`) |
| `Checklist` | 0 | `LinkpointIcons.Action.Checklist` (`Filled`, `mirrorInRtl: false`) |
| `Compare` | 0 | `LinkpointIcons.Action.Compare` (`Filled`, `mirrorInRtl: false`) |
| `Dangerous` | 0 | `LinkpointIcons.Status.Dangerous` (`Filled`, `mirrorInRtl: false`) |
| `DocumentScanner` | 0 | `LinkpointIcons.Action.ScanDocument` (`Filled`, `mirrorInRtl: false`) |
| `FlightTakeoff` | 0 | `LinkpointIcons.World.TeleportTakeoff` (`Filled`, `mirrorInRtl: false`) |
| `GroupAdd` | 0 | `LinkpointIcons.Avatar.GroupAdd` (`Filled`, `mirrorInRtl: false`) |
| `Outbox` | 0 | `LinkpointIcons.Comms.Outbox` (`Filled`, `mirrorInRtl: false`) |
| `RadioButtonUnchecked` | 0 | `LinkpointIcons.Status.RadioUnchecked` (`Filled`, `mirrorInRtl: false`) |
| `Reply` | 0 | `LinkpointIcons.Comms.Reply` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `CallEnd` | 0 | `LinkpointIcons.Comms.VoiceCallEnd` (`Filled`, `mirrorInRtl: false`) |
| `Colorize` | 0 | `LinkpointIcons.Action.Eyedropper` (`Filled`, `mirrorInRtl: false`) |
| `Crop` | 0 | `LinkpointIcons.Action.Crop` (`Filled`, `mirrorInRtl: false`) |
| `DarkMode` | 0 | `LinkpointIcons.System.DarkMode` (`Filled`, `mirrorInRtl: false`) |
| `DoNotDisturbOn` | 0 | `LinkpointIcons.Status.DoNotDisturb` (`Filled`, `mirrorInRtl: false`) |
| `Event` | 0 | `LinkpointIcons.World.Event` (`Filled`, `mirrorInRtl: false`) |
| `FiberManualRecord` | 0 | `LinkpointIcons.Media.RecordDot` (`Filled`, `mirrorInRtl: false`) |
| `FindReplace` | 0 | `LinkpointIcons.Action.FindReplace` (`Filled`, `mirrorInRtl: false`) |
| `Hearing` | 0 | `LinkpointIcons.Media.HearingAid` (`Filled`, `mirrorInRtl: false`) |
| `HourglassBottom` | 0 | `LinkpointIcons.Status.HourglassBottom` (`Filled`, `mirrorInRtl: false`) |
| `HourglassEmpty` | 0 | `LinkpointIcons.Status.HourglassEmpty` (`Filled`, `mirrorInRtl: false`) |
| `Language` | 0 | `LinkpointIcons.System.Language` (`Filled`, `mirrorInRtl: false`) |
| `LockReset` | 0 | `LinkpointIcons.System.LockReset` (`Filled`, `mirrorInRtl: false`) |
| `ManageAccounts` | 0 | `LinkpointIcons.Avatar.ManageAccounts` (`Filled`, `mirrorInRtl: false`) |
| `Nfc` | 0 | `LinkpointIcons.System.Nfc` (`Filled`, `mirrorInRtl: false`) |
| `OndemandVideo` | 0 | `LinkpointIcons.Media.OndemandVideo` (`Filled`, `mirrorInRtl: false`) |
| `PlayCircle` | 0 | `LinkpointIcons.Media.PlayCircle` (`Filled`, `mirrorInRtl: false`) |
| `PlaylistAdd` | 0 | `LinkpointIcons.Action.PlaylistAdd` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `RestoreFromTrash` | 0 | `LinkpointIcons.Inventory.RestoreTrash` (`Filled`, `mirrorInRtl: false`) |
| `SkipNext` | 0 | `LinkpointIcons.Media.SkipNext` (`Filled`, `mirrorInRtl: false`) |
| `SortByAlpha` | 0 | `LinkpointIcons.Action.SortAlpha` (`Filled`, `mirrorInRtl: false`) |
| `SwapVert` | 0 | `LinkpointIcons.Action.SwapVertical` (`Filled`, `mirrorInRtl: false`) |
| `SwitchAccount` | 0 | `LinkpointIcons.Avatar.SwitchAccount` (`Filled`, `mirrorInRtl: false`) |
| `SyncProblem` | 0 | `LinkpointIcons.Status.SyncProblem` (`Filled`, `mirrorInRtl: false`) |
| `Transform` | 0 | `LinkpointIcons.Action.Transform` (`Filled`, `mirrorInRtl: false`) |
| `Unarchive` | 0 | `LinkpointIcons.Inventory.Unarchive` (`Filled`, `mirrorInRtl: false`) |
| `Water` | 0 | `LinkpointIcons.World.Water` (`Filled`, `mirrorInRtl: false`) |
| `Wifi` | 0 | `LinkpointIcons.System.Wifi` (`Filled`, `mirrorInRtl: false`) |
| `AlignHorizontalCenter` | 0 | `LinkpointIcons.Layout.AlignHorizontalCenter` (`Filled`, `mirrorInRtl: false`) |
| `AlignHorizontalLeft` | 0 | `LinkpointIcons.Layout.AlignHorizontalLeft` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `AlignHorizontalRight` | 0 | `LinkpointIcons.Layout.AlignHorizontalRight` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `AudioFile` | 0 | `LinkpointIcons.Inventory.AudioFile` (`Filled`, `mirrorInRtl: false`) |
| `Audiotrack` | 0 | `LinkpointIcons.Media.AudioTrack` (`Filled`, `mirrorInRtl: false`) |
| `AutoFixNormal` | 0 | `LinkpointIcons.Action.AutoFixNormal` (`Filled`, `mirrorInRtl: false`) |
| `BatterySaver` | 0 | `LinkpointIcons.System.BatterySaver` (`Filled`, `mirrorInRtl: false`) |
| `BluetoothAudio` | 0 | `LinkpointIcons.Media.BluetoothAudio` (`Filled`, `mirrorInRtl: false`) |
| `CallMade` | 0 | `LinkpointIcons.World.TxOutboundArrow` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `CallReceived` | 0 | `LinkpointIcons.World.TxInboundArrow` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `CenterFocusWeak` | 0 | `LinkpointIcons.World.FocusCameraSoft` (`Filled`, `mirrorInRtl: false`) |
| `ChatBubbleOutline` | 0 | `LinkpointIcons.Comms.ChatOutline` (`Filled`, `mirrorInRtl: false`) |
| `CheckBoxOutlineBlank` | 0 | `LinkpointIcons.Action.SelectUnchecked` (`Filled`, `mirrorInRtl: false`) |
| `ClearAll` | 0 | `LinkpointIcons.Action.ClearAll` (`Filled`, `mirrorInRtl: false`) |
| `CloseFullscreen` | 0 | `LinkpointIcons.Layout.CloseFullscreen` (`Filled`, `mirrorInRtl: false`) |
| `ClosedCaption` | 0 | `LinkpointIcons.Media.ClosedCaption` (`Filled`, `mirrorInRtl: false`) |
| `Cloud` | 0 | `LinkpointIcons.System.Cloud` (`Filled`, `mirrorInRtl: false`) |
| `ConfirmationNumber` | 0 | `LinkpointIcons.World.EstateTicket` (`Filled`, `mirrorInRtl: false`) |
| `ContactPage` | 0 | `LinkpointIcons.Avatar.ContactCard` (`Filled`, `mirrorInRtl: false`) |
| `ControlCamera` | 0 | `LinkpointIcons.World.ControlCamera` (`Filled`, `mirrorInRtl: false`) |
| `DragIndicator` | 0 | `LinkpointIcons.Layout.DragIndicator` (`Filled`, `mirrorInRtl: false`) |
| `FilterList` | 0 | `LinkpointIcons.Action.FilterList` (`Filled`, `mirrorInRtl: false`) |
| `Fingerprint` | 0 | `LinkpointIcons.System.Fingerprint` (`Filled`, `mirrorInRtl: false`) |
| `FlashOn` | 0 | `LinkpointIcons.Media.CameraFlash` (`Filled`, `mirrorInRtl: false`) |
| `FlipToFront` | 0 | `LinkpointIcons.Layout.BringToFront` (`Filled`, `mirrorInRtl: false`) |
| `FolderCopy` | 0 | `LinkpointIcons.Inventory.FolderCopy` (`Filled`, `mirrorInRtl: false`) |
| `Fullscreen` | 0 | `LinkpointIcons.Layout.Fullscreen` (`Filled`, `mirrorInRtl: false`) |
| `FullscreenExit` | 0 | `LinkpointIcons.Layout.FullscreenExit` (`Filled`, `mirrorInRtl: false`) |
| `GppBad` | 0 | `LinkpointIcons.Status.SecurityFailed` (`Filled`, `mirrorInRtl: false`) |
| `Headphones` | 0 | `LinkpointIcons.Media.Headphones` (`Filled`, `mirrorInRtl: false`) |
| `Headset` | 0 | `LinkpointIcons.Media.Headset` (`Filled`, `mirrorInRtl: false`) |
| `HelpOutline` | 0 | `LinkpointIcons.Status.HelpOutline` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `LabelOff` | 0 | `LinkpointIcons.Inventory.LabelOff` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `LightMode` | 0 | `LinkpointIcons.System.LightMode` (`Filled`, `mirrorInRtl: false`) |
| `Lightbulb` | 0 | `LinkpointIcons.World.LightSource` (`Filled`, `mirrorInRtl: false`) |
| `MoreTime` | 0 | `LinkpointIcons.System.ExtendTime` (`Filled`, `mirrorInRtl: false`) |
| `NearMe` | 0 | `LinkpointIcons.World.NearMe` (`Filled`, `mirrorInRtl: false`) |
| `NotificationsActive` | 0 | `LinkpointIcons.Comms.NotificationsActive` (`Filled`, `mirrorInRtl: false`) |
| `PanoramaPhotosphere` | 0 | `LinkpointIcons.Media.Panorama360` (`Filled`, `mirrorInRtl: false`) |
| `PauseCircle` | 0 | `LinkpointIcons.Media.PauseCircle` (`Filled`, `mirrorInRtl: false`) |
| `RotateRight` | 0 | `LinkpointIcons.Action.RotateRight` (`AutoMirrored.Filled`, `mirrorInRtl: true`) |
| `SdStorage` | 0 | `LinkpointIcons.System.SdStorage` (`Filled`, `mirrorInRtl: false`) |
| `Sell` | 0 | `LinkpointIcons.World.ForSale` (`Filled`, `mirrorInRtl: false`) |
| `SkipPrevious` | 0 | `LinkpointIcons.Media.SkipPrevious` (`Filled`, `mirrorInRtl: false`) |
| `Smartphone` | 0 | `LinkpointIcons.System.Smartphone` (`Filled`, `mirrorInRtl: false`) |
| `StopCircle` | 0 | `LinkpointIcons.Media.StopCircle` (`Filled`, `mirrorInRtl: false`) |
| `Straighten` | 0 | `LinkpointIcons.Action.Straighten` (`Filled`, `mirrorInRtl: false`) |
| `Vibration` | 0 | `LinkpointIcons.System.Haptics` (`Filled`, `mirrorInRtl: false`) |
| `VideocamOff` | 0 | `LinkpointIcons.Media.VideoOff` (`Filled`, `mirrorInRtl: false`) |
| `ZoomIn` | 0 | `LinkpointIcons.Action.ZoomIn` (`Filled`, `mirrorInRtl: false`) |
| `ZoomOut` | 0 | `LinkpointIcons.Action.ZoomOut` (`Filled`, `mirrorInRtl: false`) |
