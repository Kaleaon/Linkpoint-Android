# Android Material Icon Registry Triage

This document catalogs Android Material icon names currently used under `app/src/main/kotlin/app/linkpoint/viewer/ui/` that sit outside `app/src/main/design-tokens/icon-registry.v1.json` (227 canonical semantic keys).

Before migrating a screen from the shrinking `tools/ci/raw_material_icons_allowlist/` shards to `LinkpointIcons`, triage any out-of-registry icon it uses into one of three buckets:

1. **Consolidate to an existing canonical `LinkpointIcons` key** (synonyms or non-Filled variants).
2. **Keep LTR-locked spatial controls** (`LayoutDirection.Ltr` strafe/axis controls that must never mirror in RTL).
3. **Propose an upstream addition to `linkpoint-design/docs/icon-registry.v1.json`** and re-sync `app/src/main/design-tokens/icon-registry.v1.json` + `./gradlew :app:generateDesignTokens`.

- **Remaining raw Material `Icons.*` sites in UI**: 153 across 89 allowlist shards (93 unique icons: 3 LTR-locked spatial icons [13 sites], 90 non-LTR icons [140 sites]; 3,066 `LinkpointIcons` references, 95.25% adoption, 0 allowlist slack; 0 raw sites in `:viewer-ui-state`)
- **Wave 1 (Completed)**: Registered top 15 non-LTR icons (`Clear`, `Place`, `Stop`, `ExpandMore`, `ErrorOutline`, `ExpandLess`, `CloudUpload`, `Chat`, `CameraAlt`, `OpenInNew`, `CheckCircle`, `DeleteSweep`, `RemoveCircleOutline`, `QrCode2`, `Public`), migrating 342 sites, retiring 38 allowlist shards, and clearing the 2-site slack in `AssetUploadPreviewCards.kt`.
- **Wave 2 (Completed)**: Registered 25 triaged non-LTR icons (`Animation`, `ArrowDownward`, `ArrowDropDown`, `BugReport`, `RestartAlt`, `CenterFocusStrong`, `DeleteOutline`, `Security`, `TouchApp`, `ViewInAr`, `MicOff`, `AttachMoney`, `Call`, `PhotoLibrary`, `RecordVoiceOver`, `Gamepad`, `ArrowForward` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `ArrowUpward`, `GraphicEq`, `LockOpen`, `QrCodeScanner`, `BookmarkAdd`, `EventSeat`, `Gavel`, `Pause`), migrating 228 sites across 111 UI files and retiring 38 allowlist shards (520 -> 292 raw sites, 170 -> 132 shards, 0 slack).
- **Wave 3 (Completed)**: Registered 24 triaged non-LTR icons (`ShoppingCart`, `Badge`, `Brush`, `ContentPaste`, `Face`, `MusicNote`, `NoteAdd` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `SelectAll`, `SmartToy`, `Sort` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `ViewList` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `WarningAmber`, `AddBox`, `AddCircleOutline`, `AddLocationAlt`, `Cameraswitch`, `CloudDone`, `HealthAndSafety`, `Landscape`, `OpenInFull`, `Redo` [`AutoMirrored.Filled`, `mirrorInRtl: true`], `TravelExplore`, `Upload`, `People`), migrating 95 sites across 61 `:app` UI files and all 4 sites in `:viewer-ui-state` (`NavigationModel.kt`, `SplitCockpitPane.kt`), retiring 28 allowlist shards (248 -> 153 raw `:app` sites, 117 -> 89 shards, 0 slack), and extending CI rule 13 in `tools/ci/check_kotlin_source_invariants.py` to enforce zero raw `Icons.*` in `:viewer-ui-state` and zero excess budget slack across all shards.
- **Highest remaining single-file concentrations**: `VoiceUi.kt` (6), `GroupNoticeCard.kt` (4), `McpControlCenterScreen.kt` (4), `MoreScreens.kt` (4), `PhototoolsDrawer.kt` (4), `PresenceAndLogsUi.kt` (4), `ProfileExtrasDialog.kt` (4), `AvatarHealthSheet.kt` (3), `BuildStudioAlignUi.kt` (3), `PlacesDrawer.kt` (3).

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

## 5. Wave 4 — Remaining 90 Non-LTR Domain Icons (140 sites)

Organize remaining domain icons into feature-area batches (prioritizing high-concentration screens such as `VoiceUi.kt`, `GroupNoticeCard.kt`, `McpControlCenterScreen.kt`, and `MoreScreens.kt`), consolidating synonyms onto existing `LinkpointIcons` keys where appropriate.

| Material Icon | Call Sites | Triage Status |
| --- | ---: | --- |
| `AutoFixHigh` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CalendarMonth` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Checklist` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Compare` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Dangerous` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `DocumentScanner` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FlightTakeoff` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `GroupAdd` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Outbox` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `RadioButtonUnchecked` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Reply` | 3 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CallEnd` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Colorize` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Crop` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `DarkMode` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `DoNotDisturbOn` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Event` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FiberManualRecord` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FindReplace` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Hearing` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `HourglassBottom` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `HourglassEmpty` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Language` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `LockReset` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ManageAccounts` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Nfc` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `OndemandVideo` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `PlayCircle` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `PlaylistAdd` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `RestoreFromTrash` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SkipNext` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SortByAlpha` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SwapVert` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SwitchAccount` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SyncProblem` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Transform` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Unarchive` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Water` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Wifi` | 2 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `AlignHorizontalCenter` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `AlignHorizontalLeft` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `AlignHorizontalRight` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `AudioFile` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Audiotrack` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `AutoFixNormal` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `BatterySaver` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `BluetoothAudio` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CallMade` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CallReceived` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CenterFocusWeak` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ChatBubbleOutline` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CheckBoxOutlineBlank` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ClearAll` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `CloseFullscreen` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ClosedCaption` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Cloud` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ConfirmationNumber` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ContactPage` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ControlCamera` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `DragIndicator` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FilterList` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Fingerprint` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FlashOn` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FlipToFront` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FolderCopy` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Fullscreen` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `FullscreenExit` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `GppBad` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Headphones` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Headset` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `HelpOutline` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `LabelOff` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `LightMode` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Lightbulb` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `MoreTime` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `NearMe` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `NotificationsActive` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `PanoramaPhotosphere` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `PauseCircle` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `RotateRight` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SdStorage` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Sell` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `SkipPrevious` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Smartphone` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `StopCircle` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Straighten` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `Vibration` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `VideocamOff` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ZoomIn` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
| `ZoomOut` | 1 | Wave 4 — pending `linkpoint-design` review or synonym consolidation |
