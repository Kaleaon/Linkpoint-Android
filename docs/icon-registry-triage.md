# Android Material Icon Registry Triage

This document catalogs Android Material icon names currently used under `app/src/main/kotlin/app/linkpoint/viewer/ui/` that sit outside `app/src/main/design-tokens/icon-registry.v1.json` (178 canonical semantic keys).

Before migrating a screen from the shrinking `tools/ci/raw_material_icons_allowlist/` shards to `LinkpointIcons`, triage any out-of-registry icon it uses into one of three buckets:

1. **Consolidate to an existing canonical `LinkpointIcons` key** (synonyms or non-Filled variants).
2. **Keep LTR-locked spatial controls** (`LayoutDirection.Ltr` strafe/axis controls that must never mirror in RTL).
3. **Propose an upstream addition to `linkpoint-design/docs/icon-registry.v1.json`** and re-sync `app/src/main/design-tokens/icon-registry.v1.json` + `./gradlew :app:generateDesignTokens`.

- **Remaining raw Material `Icons.*` sites in UI**: 520 across 167 allowlist shards (155 unique icons: 3 LTR-locked spatial icons [13 sites], 152 non-LTR icons [507 sites])
- **Wave 1 (Completed)**: Registered top 15 non-LTR icons (`Clear`, `Place`, `Stop`, `ExpandMore`, `ErrorOutline`, `ExpandLess`, `CloudUpload`, `Chat`, `CameraAlt`, `OpenInNew`, `CheckCircle`, `DeleteSweep`, `RemoveCircleOutline`, `QrCode2`, `Public`), migrating 342 sites, retiring 38 allowlist shards, and clearing the 2-site slack in `AssetUploadPreviewCards.kt`.
- **Highest remaining single-file concentrations**: `VoiceUi.kt` (24), `PeopleScreens.kt` (13), `WorldActionSheet.kt` (13), `WorldToolsMenuSheet.kt` (13), `WorldTouchCockpit.kt` (12), `AreaSearchPanel.kt` (11).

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

## 3. Wave 2 — Next 25 Non-LTR Icons Pending Upstream Registry Review (228 sites)

Registering these 25 icons expands cumulative burn-down coverage to 570 of 862 baseline sites (66.1%) and 73 retired allowlist shards.

| Material Icon | Call Sites | Triage Status |
| --- | ---: | --- |
| `Animation` | 12 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `ArrowDownward` | 12 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `ArrowDropDown` | 12 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `BugReport` | 12 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `RestartAlt` | 12 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `CenterFocusStrong` | 11 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `DeleteOutline` | 11 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `Security` | 11 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `TouchApp` | 11 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `ViewInAr` | 11 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `MicOff` | 10 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `AttachMoney` | 9 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `Call` | 9 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `PhotoLibrary` | 9 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `RecordVoiceOver` | 9 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `Gamepad` | 8 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `ArrowForward` | 7 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `ArrowUpward` | 7 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `GraphicEq` | 7 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `LockOpen` | 7 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `QrCodeScanner` | 7 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `BookmarkAdd` | 6 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `EventSeat` | 6 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `Gavel` | 6 | Wave 2 — pending `linkpoint-design` semantic key assignment |
| `Pause` | 6 | Wave 2 — pending `linkpoint-design` semantic key assignment |

## 4. Waves 3 & 4 — Remaining 127 Non-LTR Domain Icons (279 sites)

Organize remaining domain icons into feature-area batches (prioritizing high-concentration screens such as `PeopleScreens.kt`, `VoiceUi.kt`, and `WorldActionSheet.kt`), consolidating synonyms onto existing `LinkpointIcons` keys where appropriate.

| Material Icon | Call Sites | Triage Status |
| --- | ---: | --- |
| `ShoppingCart` | 6 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Badge` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Brush` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ContentPaste` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Face` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `MusicNote` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `NoteAdd` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SelectAll` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SmartToy` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Sort` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ViewList` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `WarningAmber` | 5 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AddBox` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AddCircleOutline` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AddLocationAlt` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Cameraswitch` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CloudDone` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `HealthAndSafety` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Landscape` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `OpenInFull` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Redo` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `TravelExplore` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Upload` | 4 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AutoFixHigh` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CalendarMonth` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Checklist` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Compare` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ControlCamera` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Dangerous` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `DirectionsRun` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `DocumentScanner` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FlightTakeoff` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `GroupAdd` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `HourglassEmpty` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Nfc` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `NotificationsActive` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Outbox` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `People` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `RadioButtonUnchecked` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Reply` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `RotateRight` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SwitchAccount` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Vibration` | 3 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CallEnd` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CenterFocusWeak` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ChatBubbleOutline` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Colorize` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Crop` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `DarkMode` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `DoNotDisturbOn` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Event` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FiberManualRecord` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FindReplace` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Hearing` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `HourglassBottom` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `KeyOff` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Language` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `LockReset` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ManageAccounts` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `OndemandVideo` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `PanoramaPhotosphere` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `PlayCircle` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `PlaylistAdd` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `RestoreFromTrash` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SkipNext` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SortByAlpha` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `StopCircle` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SwapVert` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SyncProblem` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Transform` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Unarchive` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Water` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Wifi` | 2 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AlignHorizontalCenter` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AlignHorizontalLeft` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AlignHorizontalRight` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Apps` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AudioFile` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Audiotrack` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `AutoFixNormal` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `BatterySaver` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `BluetoothAudio` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CallMade` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CallReceived` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Cancel` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Cast` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CastConnected` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CheckBoxOutlineBlank` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ClearAll` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CloseFullscreen` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ClosedCaption` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Cloud` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `CommentsDisabled` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ConfirmationNumber` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ContactPage` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `DragIndicator` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FilterList` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Fingerprint` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FlashOn` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FlipToFront` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FolderCopy` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Forum` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Fullscreen` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `FullscreenExit` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `GppBad` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Headphones` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Headset` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `HelpOutline` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `LabelOff` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `LightMode` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Lightbulb` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `MoreTime` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `NearMe` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `NetworkCheck` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `PauseCircle` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `PhoneMissed` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `PictureInPictureAlt` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ScreenRotation` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SdStorage` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Sell` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `SkipPrevious` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Smartphone` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `Straighten` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `VideocamOff` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ViewSidebar` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ZoomIn` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
| `ZoomOut` | 1 | Wave 3/4 — pending `linkpoint-design` review or synonym consolidation |
